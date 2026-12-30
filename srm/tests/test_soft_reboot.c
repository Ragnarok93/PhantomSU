/* Host tests for the scoped PhantomSU soft restart engine. No daemon, no root. */
#include "soft_reboot.h"
#include "srm.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

static int checks, failures;
static void ok(int cond, const char *what) {
    checks++;
    if (!cond) { failures++; printf("FAIL %s\n", what); }
}

static int write_file(const char *path, const char *text, mode_t mode) {
    FILE *f = fopen(path, "w");
    if (!f) return -1;
    fputs(text, f);
    fclose(f);
    chmod(path, mode);
    return 0;
}

static void mkdirs(const char *path) {
    char tmp[512];
    snprintf(tmp, sizeof(tmp), "%s", path);
    for (char *p = tmp + 1; *p; p++) {
        if (*p == '/') { *p = 0; mkdir(tmp, 0755); *p = '/'; }
    }
    mkdir(tmp, 0755);
}

struct fake {
    char stages[32][64];
    int nstages;
    char cmds[64][128];
    int ncmds;
    char order[256];
    char emulated_env[2048];
    int non_emulated_skip_env;
    char znext_rt[1024];
    char znext_mod[1024];
    int znext_abort_calls;
    int fail_znext_abort;
    int real_znext_abort;
    int create_marker_on_service;
    int fail_stage_at;
    int fail_protect;
    int fail_track;
    int fail_cleanup;
    int removals;
};

static void add_order(struct fake *f, const char *s) {
    if (strlen(f->order) + strlen(s) + 2 < sizeof(f->order)) {
        strcat(f->order, s);
        strcat(f->order, " ");
    }
}

static int fake_stage(void *ctx, const char *stage, const char *env,
                      char *out, size_t cap) {
    struct fake *f = ctx;
    if (f->nstages < 32) snprintf(f->stages[f->nstages++], 64, "%s", stage);
    add_order(f, stage);
    if (!strcmp(stage, "emulated-soft-reboot"))
        snprintf(f->emulated_env, sizeof(f->emulated_env), "%s", env);
    else if (strstr(env, "SRM_SOFT_REBOOT_SKIP_EMULATED="))
        f->non_emulated_skip_env = 1;
    if (f->fail_stage_at > 0 && f->nstages == f->fail_stage_at) {
        snprintf(out, cap, "STAGE_FAIL stage=%s\n", stage);
        return 1;
    }
    if (!strstr(env, "KSU_SOFT_REBOOT=1") ||
        !strstr(env, "SRM_SOFT_REBOOT_CGROUP=") ||
        !strstr(env, "SRM_SOFT_REBOOT_GUARD=")) {
        snprintf(out, cap, "env_missing\n");
        return 2;
    }
    if (!strcmp(stage, "emulated-soft-reboot") &&
        !strstr(env, "SRM_SOFT_REBOOT_EMULATED=1")) {
        snprintf(out, cap, "emulated_flag_missing\n");
        return 2;
    }
    if (f->create_marker_on_service && !strcmp(stage, "service") && f->znext_rt[0]) {
        char marker[1200], injecting[1200];
        snprintf(marker, sizeof(marker), "%s/.abort_msg", f->znext_rt);
        snprintf(injecting, sizeof(injecting), "%s/.injecting", f->znext_rt);
        write_file(marker, "late abort\n", 0644);
        write_file(injecting, "", 0644);
    }
    snprintf(out, cap, "STAGE_BEGIN stage=%s\nSTAGE_END stage=%s rc=0\n", stage, stage);
    return 0;
}

static int fake_root_cmd(void *ctx, const char *cmd, char *out, size_t cap) {
    struct fake *f = ctx;
    if (f->ncmds < 64) snprintf(f->cmds[f->ncmds++], 128, "%.120s", cmd);
    out[0] = 0;
    if (!strncmp(cmd, "SR_PIDS=1", 9)) {
        snprintf(out, cap, "1\n2\n900\n901\n902\n");
        return 0;
    }
    if (!strncmp(cmd, "SR_CHECK=1", 10)) {
        add_order(f, "check");
        if (f->fail_protect) {
            snprintf(out, cap, "protected_gone=901\n");
            return 4;
        }
        snprintf(out, cap, "protected_ok=1\n");
        return 0;
    }
    if (!strncmp(cmd, "SR_PREP=1", 9)) {
        add_order(f, "prep");
        if (f->fail_track) {
            snprintf(out, cap, "track=unavailable\n");
            return 2;
        }
        snprintf(out, cap, "track=ok\n");
        return 0;
    }
    if (!strncmp(cmd, "SR_CLEANUP=1", 12)) {
        add_order(f, "cleanup");
        if (f->fail_cleanup) {
            snprintf(out, cap, "cleanup term=0 kill=0 left=1 guarded=none\n");
            return 1;
        }
        snprintf(out, cap, "cleanup term=2 kill=0 left=0 guarded=none\n");
        return 0;
    }
    if (!strncmp(cmd, "SR_ZN_ABORT=1", 13)) {
        add_order(f, "znext_abort");
        f->znext_abort_calls++;
        if (f->fail_znext_abort || !f->znext_rt[0] || !strstr(cmd, f->znext_rt)) {
            snprintf(out, cap, "abort_marker=clear-failed\n");
            return 3;
        }
        char marker[1200], injecting[1200];
        snprintf(marker, sizeof(marker), "%s/.abort_msg", f->znext_rt);
        snprintf(injecting, sizeof(injecting), "%s/.injecting", f->znext_rt);
        if (f->real_znext_abort) {
            int had_marker = access(marker, F_OK) == 0;
            int real_rc = system(cmd);
            if (real_rc != 0 || access(marker, F_OK) == 0) {
                snprintf(out, cap, "abort_marker=clear-failed\n");
                return 3;
            }
            snprintf(out, cap, had_marker ? "abort_marker=cleared\n" : "abort_marker=absent\n");
            return 0;
        }
        if (access(marker, F_OK) != 0) {
            snprintf(out, cap, "abort_marker=absent\n");
            return 0;
        }
        if (unlink(marker) != 0 ||
            (access(injecting, F_OK) == 0 && unlink(injecting) != 0)) {
            snprintf(out, cap, "abort_marker=clear-failed\n");
            return 3;
        }
        if (f->znext_mod[0]) {
            char orig[1200], prop[1200];
            snprintf(orig, sizeof(orig), "%s/module.prop.orig", f->znext_mod);
            snprintf(prop, sizeof(prop), "%s/module.prop", f->znext_mod);
            FILE *in = fopen(orig, "rb");
            FILE *to = fopen(prop, "wb");
            if (in && to) {
                char buf[256];
                size_t n;
                while ((n = fread(buf, 1, sizeof(buf), in)) > 0) fwrite(buf, 1, n, to);
            }
            if (in) fclose(in);
            if (to) fclose(to);
        }
        snprintf(out, cap, "abort_marker=cleared\n");
        return 0;
    }
    snprintf(out, cap, "unexpected command\n");
    return 1;
}

static int fake_removals(void *ctx, char *out, size_t cap) {
    struct fake *f = ctx;
    f->removals++;
    add_order(f, "removals");
    snprintf(out, cap, "removed=1\n");
    return 0;
}

static void make_tree(char *root, size_t cap, char *adb, size_t acap,
                      char *mods, size_t mcap) {
    snprintf(root, cap, "/tmp/srtestXXXXXX");
    if (!mkdtemp(root)) { perror("mkdtemp"); exit(1); }
    snprintf(adb, acap, "%s/adb", root);
    snprintf(mods, mcap, "%s/modules", root);
    char p[1024];
    mkdirs(adb); mkdirs(mods);
    snprintf(p, sizeof(p), "%s/emulated-soft-reboot.d", adb); mkdirs(p);
    snprintf(p, sizeof(p), "%s/emulated-soft-reboot.d/10-first.sh", adb);
    write_file(p, "#!/system/bin/sh\necho common\n", 0755);
    snprintf(p, sizeof(p), "%s/emulated-soft-reboot.d/20-nonexec.sh", adb);
    write_file(p, "#!/system/bin/sh\necho skip\n", 0644);

    snprintf(p, sizeof(p), "%s/softmeta", mods); mkdirs(p);
    snprintf(p, sizeof(p), "%s/softmeta/module.prop", mods);
    write_file(p, "id=softmeta\nname=Meta\nversion=1\nversionCode=1\n", 0644);
    snprintf(p, sizeof(p), "%s/softmeta/metamount.sh", mods);
    write_file(p, "#!/system/bin/sh\nexit 0\n", 0755);
    snprintf(p, sizeof(p), "%s/softmeta/emulated-soft-reboot.sh", mods);
    write_file(p, "#!/system/bin/sh\necho meta\n", 0755);

    snprintf(p, sizeof(p), "%s/alpha", mods); mkdirs(p);
    snprintf(p, sizeof(p), "%s/alpha/module.prop", mods);
    write_file(p, "id=alpha\nname=Alpha\nversion=1\nversionCode=1\n", 0644);
    snprintf(p, sizeof(p), "%s/alpha/emulated-soft-reboot.sh", mods);
    write_file(p, "#!/system/bin/sh\necho alpha\n", 0644);

    snprintf(p, sizeof(p), "%s/beta", mods); mkdirs(p);
    snprintf(p, sizeof(p), "%s/beta/module.prop", mods);
    write_file(p, "id=beta\nname=Beta\nversion=1\nversionCode=1\n", 0644);
    snprintf(p, sizeof(p), "%s/beta/emulated-soft-reboot.sh", mods);
    write_file(p, "#!/system/bin/sh\necho beta\n", 0755);
    snprintf(p, sizeof(p), "%s/beta/disable", mods);
    write_file(p, "", 0644);

    snprintf(p, sizeof(p), "%s/gamma", mods); mkdirs(p);
    snprintf(p, sizeof(p), "%s/gamma/module.prop", mods);
    write_file(p, "id=gamma\nname=Gamma\nversion=1\nversionCode=1\n", 0644);
    snprintf(p, sizeof(p), "%s/gamma/emulated-soft-reboot.sh", mods);
    write_file(p, "#!/system/bin/sh\necho gamma\n", 0755);
    snprintf(p, sizeof(p), "%s/gamma/remove", mods);
    write_file(p, "", 0644);
}

static void add_znext_module(const char *adb, const char *mods,
                             char *mdir, size_t dcap,
                             char *rt, size_t rcap) {
    char p[2048];
    snprintf(mdir, dcap, "%s/zygisksu", mods);
    mkdirs(mdir);
    snprintf(p, sizeof(p), "%s/bin", mdir); mkdirs(p);
    snprintf(p, sizeof(p), "%s/module.prop", mdir);
    write_file(p, "id=zygisksu\nname=Zygisk Next\nversion=1.5.3 (880)\nversionCode=880\n"
                  "description=Standalone implementation of Zygisk.\n", 0644);
    snprintf(p, sizeof(p), "%s/module.prop.orig", mdir);
    write_file(p, "id=zygisksu\nname=Zygisk Next\nversion=1.5.3 (880)\nversionCode=880\n"
                  "description=Original.\n", 0644);
    snprintf(p, sizeof(p), "%s/post-fs-data.sh", mdir);
    write_file(p, "#!/system/bin/sh\n./bin/zygiskd daemon\n", 0644);
    snprintf(p, sizeof(p), "%s/machikado", mdir);
    write_file(p, "./bin/zygiskd\n", 0644);
    snprintf(p, sizeof(p), "%s/bin/zygiskd64", mdir);
    write_file(p, "#!/bin/sh\n", 0755);
    snprintf(p, sizeof(p), "%s/emulated-soft-reboot.sh", mdir);
    write_file(p, "#!/system/bin/sh\n$MODDIR/bin/zygiskd exit\n", 0644);
    snprintf(rt, rcap, "%s/zygisksu", adb);
    mkdirs(rt);
}

static struct srm_sr_config base_cfg(char *db, size_t cap, const char *root,
                                     const char *adb, const char *mods,
                                     char *guard, size_t gcap) {
    snprintf(db, cap, "%s/db", root);
    char p[1024];
    snprintf(p, sizeof(p), "%s/db", root); mkdirs(p);
    snprintf(p, sizeof(p), "%s/db/pfd", root); mkdirs(p);
    snprintf(p, sizeof(p), "%s/db/guard", root); mkdirs(p);
    snprintf(guard, gcap, "%s/db/guard", root);
    struct srm_sr_config c = {
        .adb_dir = adb, .modules_dir = mods, .db_dir = db,
        .pfd_dir = "/tmp/pfd-marker", .cgroup = "/sys/fs/cgroup/ksu_modules",
        .guard_dir = guard, .root_service_pid = "900", .self_pid = 2,
    };
    /* pfd_dir must be nonempty; the fake does not touch it. */
    c.pfd_dir = "/data/local/tmp/srm-soft-test/pfd";
    return c;
}

int main(void) {
    unsetenv("SRM_ZYGISK_WORKDIR");
    char root[128], adb[768], mods[768], db[768], guard[768];
    make_tree(root, sizeof(root), adb, sizeof(adb), mods, sizeof(mods));

    char out[8192], err[256] = {0};
    ok(srm_sr_dry_run(adb, mods, "/sys/fs/cgroup/ksu_modules", out, sizeof(out), err, sizeof(err)) == 0,
       "dry run succeeds");
    ok(strstr(out, "scope=phantom") != NULL && strstr(out, "android_userspace=untouched") != NULL &&
       strstr(out, "property_changes=none") != NULL, "dry run states the safety scope");
    ok(strstr(out, "cleanup=tracked-cgroup-only") != NULL, "dry run names cgroup-only cleanup");
    ok(strstr(out, "metamodule=softmeta") != NULL, "dry run finds metamodule");
    const char *p_common = strstr(out, "script="), *p_meta = NULL, *p_alpha = NULL, *p_beta = NULL, *p_gamma = NULL;
    /* Locate each script line separately; order must be common, meta, alpha. */
    char *line = out;
    int stage_count = 0;
    while ((line = strstr(line, "script=")) != NULL) {
        stage_count++;
        line += 7;
    }
    ok(stage_count == 3, "dry run lists three executable/enabled scripts");
    p_meta = strstr(out, "softmeta/emulated-soft-reboot.sh");
    p_alpha = strstr(out, "alpha/emulated-soft-reboot.sh");
    p_beta = strstr(out, "beta/emulated-soft-reboot.sh");
    p_gamma = strstr(out, "gamma/emulated-soft-reboot.sh");
    ok(stage_count == 3 && p_common && p_meta && p_alpha &&
       p_common < p_meta && p_meta < p_alpha,
       "script order is common, metamodule, enabled regular module");
    ok(!p_beta && !p_gamma, "disabled and pending-removal scripts are excluded");
    ok(strstr(out, "script=") && !strstr(out, "20-nonexec.sh"),
       "non-executable common script is excluded");
    ok(strstr(out, "pending_removal=gamma") != NULL, "dry run reports pending removal");
    ok(access("/data/local/tmp/srm-soft-test", F_OK) != 0,
       "dry run creates no test/runtime directory");

    struct fake f;
    memset(&f, 0, sizeof(f));
    struct srm_sr_ops ops = { .ctx = &f, .stage = fake_stage,
        .root_cmd = fake_root_cmd, .apply_removals = fake_removals, .progress = NULL };
    struct srm_sr_config cfg = base_cfg(db, sizeof(db), root, adb, mods, guard, sizeof(guard));
    struct srm_sr_result res;
    ok(srm_sr_run(&cfg, &ops, &res) == 0 && res.ok, "full fake job succeeds");
    ok(f.removals == 1, "pending removals applied exactly once");
    ok(f.nstages == 7 && !strcmp(f.stages[0], "emulated-soft-reboot") &&
       !strcmp(f.stages[1], "prepare") && !strcmp(f.stages[2], "late-load") &&
       !strcmp(f.stages[3], "metamount") && !strcmp(f.stages[4], "post-mount") &&
       !strcmp(f.stages[5], "service") && !strcmp(f.stages[6], "boot-completed"),
       "stage order is emulated then late-load stages");
    ok(!strstr(f.emulated_env, "SRM_SOFT_REBOOT_SKIP_EMULATED=") &&
       !f.non_emulated_skip_env,
       "non-Zygisk-Next job does not set a hook skip list");
    ok(f.znext_abort_calls == 0, "non-Zygisk-Next job runs no abort-marker command");
    if (!strstr(f.order, "check prep emulated-soft-reboot check cleanup check removals check prepare"))
        printf("  order: %s\n", f.order);
    ok(strstr(f.order, "check prep emulated-soft-reboot check cleanup check removals check prepare") != NULL,
       "cleanup and removals run between emulated stage and reload");
    int saw_check = 0, saw_cleanup = 0, saw_prep = 0;
    for (int i = 0; i < f.ncmds; i++) {
        if (!strncmp(f.cmds[i], "SR_CLEANUP=1", 12)) {
            saw_cleanup = 1;
            ok(strstr(f.cmds[i], "PROT='1 2 900 901 902'") != NULL,
               "cleanup command carries protected PIDs");
            ok(strstr(f.cmds[i], "stop") == NULL && strstr(f.cmds[i], "reboot") == NULL &&
               strstr(f.cmds[i], "sys.boot_completed") == NULL,
               "cleanup command has no Android stop/reboot/property write");
        }
        if (!strncmp(f.cmds[i], "SR_CHECK=1", 10)) {
            saw_check = 1;
            ok(strstr(f.cmds[i], "for p in 1 2 900 901 902; do") != NULL,
               "protected check iterates each PID as a word list");
        }
        if (!strncmp(f.cmds[i], "SR_PREP=1", 9)) saw_prep = 1;
    }
    ok(saw_prep && saw_cleanup && saw_check, "preflight, cleanup and protected checks ran");
    ok(access("/data/local/tmp/srm-soft-test/stop", F_OK) != 0,
       "fake run did not execute guard commands");

    /* Guard stubs exist and refuse. */
    char gp[1024];
    snprintf(gp, sizeof(gp), "%s/stop", guard);
    ok(access(gp, X_OK) == 0, "guard stop stub exists and is executable");
    snprintf(gp, sizeof(gp), "%s/reboot", guard);
    ok(access(gp, X_OK) == 0, "guard reboot stub exists and is executable");

    /* Missing protected process stops before the first mutating stage. */
    memset(&f, 0, sizeof(f));
    f.fail_protect = 1;
    res.ok = 0; err[0] = 0;
    ok(srm_sr_run(&cfg, &ops, &res) != 0 && !res.ok, "missing protected PID fails the job");
    ok(f.nstages == 0, "no stage runs after a protected PID is gone");
    ok(strstr(res.error, "protected") != NULL, "failure names the protected PID check");

    /* Unavailable tracking refuses before mutating anything. */
    memset(&f, 0, sizeof(f));
    f.fail_track = 1;
    ok(srm_sr_run(&cfg, &ops, &res) != 0, "missing cgroup tracking refuses restart");
    ok(f.nstages == 0, "no stage runs when tracking is unavailable");
    ok(strstr(res.error, "tracking") != NULL, "failure names process tracking");

    /* Cleanup failure stops before removals and reload. */
    memset(&f, 0, sizeof(f));
    f.fail_cleanup = 1;
    ok(srm_sr_run(&cfg, &ops, &res) != 0, "cleanup failure fails the job");
    ok(f.removals == 0 && f.nstages == 1, "cleanup failure stops before removals/reload");

    /* Missing root service PID fails closed. */
    struct srm_sr_config bad = cfg;
    bad.root_service_pid = NULL;
    memset(&f, 0, sizeof(f));
    ok(srm_sr_run(&bad, &ops, &res) != 0, "missing root service PID refuses restart");

    /* Zygisk Next: the emulated hook is skipped while zygote stays alive, and
     * a stale abort marker is cleared without losing the daemon path. */
    char zdir[1024], zrt[1024];
    add_znext_module(adb, mods, zdir, sizeof(zdir), zrt, sizeof(zrt));
    memset(out, 0, sizeof(out));
    err[0] = 0;
    ok(srm_sr_dry_run(adb, mods, "/sys/fs/cgroup/ksu_modules", out, sizeof(out), err, sizeof(err)) == 0,
       "znext dry run succeeds");
    ok(strstr(out, "zygisknext=preserve id=zygisksu") != NULL &&
       strstr(out, "reason=zygote-alive") != NULL,
       "dry run reports Zygisk Next is preserved while zygote stays alive");
    ok(strstr(out, "emulated_hook_skipped=") != NULL &&
       strstr(out, "zygisksu/emulated-soft-reboot.sh") != NULL &&
       strstr(out, "reason=zygote-alive") != NULL,
       "dry run reports the skipped Zygisk Next emulated hook");
    {
        char *linep = out;
        int scripts = 0, listed_znext = 0;
        while ((linep = strstr(linep, "\nscript=")) != NULL) {
            linep += 8;
            scripts++;
            char *eol = strchr(linep, '\n');
            char *hit = strstr(linep, "/zygisksu/emulated-soft-reboot.sh");
            if (hit && (!eol || hit < eol)) listed_znext = 1;
        }
        ok(scripts == 3 && !listed_znext,
           "Zygisk Next hook is excluded from the runnable script list");
    }

    char zprop[1024], zorig[1024], zmark[1024], zinj[1024];
    snprintf(zprop, sizeof(zprop), "%s/module.prop", zdir);
    snprintf(zorig, sizeof(zorig), "%s/module.prop.orig", zdir);
    snprintf(zmark, sizeof(zmark), "%s/.abort_msg", zrt);
    snprintf(zinj, sizeof(zinj), "%s/.injecting", zrt);
    write_file(zprop, "id=zygisksu\nname=Zygisk Next\nversion=1.5.3 (880)\nversionCode=880\n"
                      "description=[User requested to exit!]\n", 0644);
    write_file(zmark, "exit requested\n", 0644);
    write_file(zinj, "", 0644);
    memset(&f, 0, sizeof(f));
    snprintf(f.znext_rt, sizeof(f.znext_rt), "%s", zrt);
    snprintf(f.znext_mod, sizeof(f.znext_mod), "%s", zdir);
    ok(srm_sr_run(&cfg, &ops, &res) == 0 && res.ok,
       "znext job succeeds with an abort marker present");
    ok(f.znext_abort_calls == 2, "abort-marker cleanup runs after hooks and after reloads");
    ok(strstr(res.detail, "abort_marker=cleared") != NULL,
       "result reports the abort marker was cleared");
    ok(access(zmark, F_OK) != 0 && access(zinj, F_OK) != 0,
       "abort marker and stale injecting marker are removed");
    {
        char prop[512] = {0};
        FILE *pf = fopen(zprop, "rb");
        if (pf) { size_t n = fread(prop, 1, sizeof(prop) - 1, pf); prop[n] = 0; fclose(pf); }
        ok(strstr(prop, "description=Original.") != NULL &&
           strstr(prop, "User requested to exit") == NULL,
           "module.prop is restored from module.prop.orig");
    }
    ok(strstr(f.emulated_env, "SRM_SOFT_REBOOT_SKIP_EMULATED='zygisksu'") != NULL,
       "emulated stage env tells boot_hook to skip the Zygisk Next hook");
    ok(!f.non_emulated_skip_env, "later stages do not carry the emulated skip list");
    ok(strstr(f.order, "emulated-soft-reboot check znext_abort cleanup") != NULL,
       "abort-marker cleanup runs after the emulated stage and before cgroup cleanup");
    ok(strstr(f.order, "boot-completed check znext_abort") != NULL,
       "abort-marker cleanup runs again after the last reload stage");
    ok(f.nstages == 7 && f.removals == 1,
       "znext job still runs all reload stages and pending removals");

    /* Execute the real Zygisk Next abort-cleanup shell command against an
     * isolated temporary tree. No Android device or root is involved. */
    char zsentinel[1024];
    snprintf(zsentinel, sizeof(zsentinel), "%s/unrelated-data.txt", zdir);
    write_file(zsentinel, "keep this provider data\n", 0644);
    char zorig_before[512] = {0};
    {
        FILE *pf = fopen(zorig, "rb");
        if (pf) { size_t n = fread(zorig_before, 1, sizeof(zorig_before) - 1, pf); zorig_before[n] = 0; fclose(pf); }
    }
    write_file(zprop, "id=zygisksu\nname=Zygisk Next\nversion=1.5.3 (880)\nversionCode=880\n"
                      "description=[User requested to exit!]\n", 0644);
    write_file(zmark, "exit requested\n", 0644);
    write_file(zinj, "", 0644);
    memset(&f, 0, sizeof(f));
    snprintf(f.znext_rt, sizeof(f.znext_rt), "%s", zrt);
    snprintf(f.znext_mod, sizeof(f.znext_mod), "%s", zdir);
    f.real_znext_abort = 1;
    res.ok = 0; err[0] = 0;
    ok(srm_sr_run(&cfg, &ops, &res) == 0 && res.ok,
       "real abort-cleanup command succeeds in the isolated fixture");
    ok(access(zmark, F_OK) != 0 && access(zinj, F_OK) != 0,
       "real abort-cleanup command removes the marker and injecting flag");
    {
        char prop[512] = {0};
        FILE *pf = fopen(zprop, "rb");
        if (pf) { size_t n = fread(prop, 1, sizeof(prop) - 1, pf); prop[n] = 0; fclose(pf); }
        ok(strstr(prop, "description=Original.") != NULL &&
           strstr(prop, "User requested to exit") == NULL,
           "real abort-cleanup command restores module.prop from module.prop.orig");
    }
    {
        char prop[512] = {0};
        FILE *pf = fopen(zorig, "rb");
        if (pf) { size_t n = fread(prop, 1, sizeof(prop) - 1, pf); prop[n] = 0; fclose(pf); }
        ok(strcmp(prop, zorig_before) == 0,
           "real abort-cleanup command keeps module.prop.orig unchanged");
    }
    {
        char sentinel[64] = {0};
        FILE *pf = fopen(zsentinel, "rb");
        if (pf) { size_t n = fread(sentinel, 1, sizeof(sentinel) - 1, pf); sentinel[n] = 0; fclose(pf); }
        ok(strcmp(sentinel, "keep this provider data\n") == 0,
           "real abort-cleanup command preserves unrelated provider files");
    }

    /* A missing marker is a no-op, not a failure. */
    memset(&f, 0, sizeof(f));
    snprintf(f.znext_rt, sizeof(f.znext_rt), "%s", zrt);
    snprintf(f.znext_mod, sizeof(f.znext_mod), "%s", zdir);
    ok(srm_sr_run(&cfg, &ops, &res) == 0 && res.ok,
       "znext job succeeds with no abort marker");
    ok(f.znext_abort_calls == 2 && strstr(res.detail, "abort_marker=absent") != NULL,
       "missing abort marker is reported as absent");
    ok(f.nstages == 7 && f.removals == 1,
       "no-marker znext job runs all stages and removals");

    /* A marker recreated during the reload stages is cleared by the final check. */
    memset(&f, 0, sizeof(f));
    snprintf(f.znext_rt, sizeof(f.znext_rt), "%s", zrt);
    snprintf(f.znext_mod, sizeof(f.znext_mod), "%s", zdir);
    f.create_marker_on_service = 1;
    res.ok = 0;
    ok(srm_sr_run(&cfg, &ops, &res) == 0 && res.ok,
       "znext job succeeds when a later stage recreates the abort marker");
    ok(f.znext_abort_calls == 2 && access(zmark, F_OK) != 0 && access(zinj, F_OK) != 0,
       "post-reload cleanup removes a late abort marker");
    ok(strstr(res.detail, "abort_marker=cleared") != NULL,
       "result reports the late abort marker was cleared");

    /* A failed marker cleanup stops before cleanup and reload. */
    write_file(zmark, "exit requested\n", 0644);
    write_file(zinj, "", 0644);
    memset(&f, 0, sizeof(f));
    snprintf(f.znext_rt, sizeof(f.znext_rt), "%s", zrt);
    snprintf(f.znext_mod, sizeof(f.znext_mod), "%s", zdir);
    f.fail_znext_abort = 1;
    res.ok = 0; err[0] = 0;
    ok(srm_sr_run(&cfg, &ops, &res) != 0 && !res.ok,
       "abort-marker cleanup failure fails the job");
    ok(f.nstages == 1 && f.removals == 0 && f.znext_abort_calls == 1,
       "abort-marker cleanup failure stops before cgroup cleanup and reload");
    ok(strstr(res.error, "abort marker") != NULL,
       "failure names the abort-marker cleanup");
    ok(access(zmark, F_OK) == 0,
       "failed abort-marker cleanup leaves the marker in place");
    unlink(zorig);

    char cleanup[1024];
    snprintf(cleanup, sizeof(cleanup), "rm -rf '%s'", root);
    if (system(cleanup) != 0) { /* best effort */ }
    printf("test_soft_reboot: %d checks, %d failures\n", checks, failures);
    return failures ? 1 : 0;
}
