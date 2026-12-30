/* Inert explicit-termination fixture for provider metadata restoration.
 *
 * Runs the real production SR_ZN_ABORT command through a fake root callback in
 * a disposable /tmp tree. PATH wrappers delegate the real cp/mv and then
 * SIGKILL the command shell at controlled replacement points. This simulates
 * unexpected termination during metadata replacement. No device, root or real
 * module data is used.
 *
 * Expected to FAIL until the reviewed fix in
 * docs/development/pass40-reliability-fix-proposal.md is approved/applied.
 */
#include "soft_reboot.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/wait.h>
#include <unistd.h>

static int checks, failures;
static void ok(int cond, const char *what) {
    checks++;
    if (!cond) {
        failures++;
        printf("FAIL %s\n", what);
    } else {
        printf("PASS %s\n", what);
    }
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
    char tmp[1024];
    snprintf(tmp, sizeof(tmp), "%s", path);
    for (char *p = tmp + 1; *p; p++) {
        if (*p == '/') {
            *p = 0;
            mkdir(tmp, 0755);
            *p = '/';
        }
    }
    mkdir(tmp, 0755);
}

static unsigned long long file_hash(const char *path) {
    FILE *f = fopen(path, "rb");
    if (!f) return 0;
    unsigned long long h = 1469598103934665603ULL;
    int ch;
    while ((ch = fgetc(f)) != EOF) {
        h ^= (unsigned long long)(unsigned char)ch;
        h *= 1099511628211ULL;
    }
    fclose(f);
    return h;
}

struct gate {
    char out_cmd[256];
};

static int fake_stage(void *ctx, const char *stage, const char *env,
                      char *out, size_t cap) {
    (void)ctx;
    if (!strstr(env, "KSU_SOFT_REBOOT=1") ||
        !strstr(env, "SRM_SOFT_REBOOT_CGROUP=") ||
        !strstr(env, "SRM_SOFT_REBOOT_GUARD=")) {
        snprintf(out, cap, "env_missing\n");
        return 2;
    }
    snprintf(out, cap, "STAGE_BEGIN stage=%s\nSTAGE_END stage=%s rc=0\n", stage, stage);
    return 0;
}

static int fake_root_cmd(void *ctx, const char *cmd, char *out, size_t cap) {
    struct gate *g = ctx;
    out[0] = 0;
    if (!strncmp(cmd, "SR_PIDS=1", 9)) {
        snprintf(out, cap, "1\n2\n900\n");
        return 0;
    }
    if (!strncmp(cmd, "SR_CHECK=1", 10)) {
        snprintf(out, cap, "protected_ok=1\n");
        return 0;
    }
    if (!strncmp(cmd, "SR_PREP=1", 9)) {
        snprintf(out, cap, "track=ok\n");
        return 0;
    }
    if (!strncmp(cmd, "SR_CLEANUP=1", 12)) {
        snprintf(out, cap, "cleanup term=0 kill=0 left=0 guarded=none\n");
        return 0;
    }
    if (!strncmp(cmd, "SR_ZN_ABORT=1", 13)) {
        snprintf(g->out_cmd, sizeof(g->out_cmd), "%s", "real-znext-abort-command");
        FILE *p = popen(cmd, "r");
        if (!p) {
            snprintf(out, cap, "abort_marker=clear-failed\n");
            return 3;
        }
        size_t used = 0;
        char buf[512];
        while (fgets(buf, sizeof(buf), p)) {
            size_t n = strlen(buf);
            if (used + n < cap) {
                memcpy(out + used, buf, n);
                used += n;
                out[used] = 0;
            }
        }
        int st = pclose(p);
        if (WIFEXITED(st)) return WEXITSTATUS(st);
        return 128 + (WIFSIGNALED(st) ? WTERMSIG(st) : 0);
    }
    snprintf(out, cap, "unexpected command\n");
    return 1;
}

static int fake_removals(void *ctx, char *out, size_t cap) {
    (void)ctx;
    snprintf(out, cap, "removed=1\n");
    return 0;
}

static int call_abort(struct srm_sr_config *cfg, struct srm_sr_ops *ops,
                      struct srm_sr_result *res, const char *what) {
    int rc = srm_sr_run(cfg, ops, res);
    printf("%s: rc=%d step=%s error=%s\n", what, rc, res->step, res->error);
    return rc;
}

int main(void) {
    unsetenv("SRM_ZYGISK_WORKDIR");
    char root[128];
    snprintf(root, sizeof(root), "/tmp/srinterruptXXXXXX");
    if (!mkdtemp(root)) {
        perror("mkdtemp");
        return 2;
    }

    char adb[768], mods[768], db[768], guard[768], p[2048];
    char wrapper[1024], cp_path[1200], mv_path[1200];
    snprintf(adb, sizeof(adb), "%s/adb", root);
    snprintf(mods, sizeof(mods), "%s/modules", root);
    snprintf(db, sizeof(db), "%s/db", root);
    snprintf(guard, sizeof(guard), "%s/db/guard", root);
    snprintf(wrapper, sizeof(wrapper), "%s/wrapper", root);
    mkdirs(adb);
    mkdirs(mods);
    mkdirs(db);
    mkdirs(guard);
    mkdirs(wrapper);
    snprintf(p, sizeof(p), "%s/emulated-soft-reboot.d", adb);
    mkdirs(p);
    snprintf(p, sizeof(p), "%s/pfd", root);
    mkdirs(p);

    snprintf(cp_path, sizeof(cp_path), "%s/cp", wrapper);
    snprintf(mv_path, sizeof(mv_path), "%s/mv", wrapper);
    write_file(
        cp_path,
        "#!/bin/sh\n"
        "src=\"\"; dst=\"\"\n"
        "for arg in \"$@\"; do\n"
        "  case \"$arg\" in -*) ;; *)\n"
        "    if [ -z \"$src\" ]; then src=$arg; else dst=$arg; fi ;;\n"
        "  esac\n"
        "done\n"
        "/bin/cp \"$@\" || exit $?\n"
        "if [ \"${SRM_KILL_STAGE:-}\" = after-copy ]; then\n"
        "  case \"$src:$dst\" in\n"
        "    */module.prop.orig:*/.module.prop.srm-restore|*/module.prop.orig:*/module.prop)\n"
        "      kill -KILL \"$PPID\" 2>/dev/null\n"
        "      sleep 1\n"
        "      exit 0 ;;\n"
        "  esac\n"
        "fi\n"
        "exit 0\n",
        0755
    );
    write_file(
        mv_path,
        "#!/bin/sh\n"
        "src=\"\"; dst=\"\"\n"
        "for arg in \"$@\"; do\n"
        "  case \"$arg\" in -*) ;; *)\n"
        "    if [ -z \"$src\" ]; then src=$arg; else dst=$arg; fi ;;\n"
        "  esac\n"
        "done\n"
        "/bin/mv \"$@\" || exit $?\n"
        "if [ \"${SRM_KILL_STAGE:-}\" = after-rename ]; then\n"
        "  case \"$src:$dst\" in\n"
        "    */.module.prop.srm-restore:*/module.prop)\n"
        "      kill -KILL \"$PPID\" 2>/dev/null\n"
        "      sleep 1\n"
        "      exit 0 ;;\n"
        "  esac\n"
        "fi\n"
        "exit 0\n",
        0755
    );
    const char *old_path = getenv("PATH");
    char new_path[4096];
    snprintf(new_path, sizeof(new_path), "%s:/usr/bin:/bin", wrapper);
    if (old_path && *old_path) {
        size_t n = strlen(new_path);
        snprintf(new_path + n, sizeof(new_path) - n, ":%s", old_path);
    }
    setenv("PATH", new_path, 1);

    char mdir[1024], rt[1024], prop[1200], orig[1200], sentinel[1200];
    char marker[1200], injecting[1200], restore_tmp[1400];
    snprintf(mdir, sizeof(mdir), "%s/zygisksu", mods);
    mkdirs(mdir);
    snprintf(p, sizeof(p), "%s/bin", mdir);
    mkdirs(p);
    snprintf(rt, sizeof(rt), "%s/zygisksu", adb);
    mkdirs(rt);

    const char *orig_text =
        "id=zygisksu\nname=Zygisk Next\nversion=1.5.3 (880)\nversionCode=880\n"
        "description=Original.\n";
    const char *abort_text =
        "id=zygisksu\nname=Zygisk Next\nversion=1.5.3 (880)\nversionCode=880\n"
        "description=User requested to exit!\n";
    snprintf(prop, sizeof(prop), "%s/module.prop", mdir);
    snprintf(orig, sizeof(orig), "%s/module.prop.orig", mdir);
    snprintf(sentinel, sizeof(sentinel), "%s/user-data.txt", mdir);
    snprintf(marker, sizeof(marker), "%s/.abort_msg", rt);
    snprintf(injecting, sizeof(injecting), "%s/.injecting", rt);
    snprintf(restore_tmp, sizeof(restore_tmp), "%s/.module.prop.srm-restore", mdir);
    write_file(prop, abort_text, 0644);
    write_file(orig, orig_text, 0644);
    write_file(sentinel, "unrelated provider data v1\n", 0644);
    snprintf(p, sizeof(p), "%s/post-fs-data.sh", mdir);
    write_file(p, "#!/system/bin/sh\n./bin/zygiskd daemon\n", 0644);
    snprintf(p, sizeof(p), "%s/machikado", mdir);
    write_file(p, "./bin/zygiskd\n", 0644);
    snprintf(p, sizeof(p), "%s/bin/zygiskd64", mdir);
    write_file(p, "#!/bin/sh\n", 0755);
    snprintf(p, sizeof(p), "%s/emulated-soft-reboot.sh", mdir);
    write_file(p, "#!/system/bin/sh\n$MODDIR/bin/zygiskd exit\n", 0644);

    struct srm_sr_config cfg = {
        .adb_dir = adb,
        .modules_dir = mods,
        .db_dir = db,
        .pfd_dir = p,
        .cgroup = "/sys/fs/cgroup/ksu_modules",
        .guard_dir = guard,
        .root_service_pid = "900",
        .self_pid = 2,
    };
    struct gate g = {0};
    struct srm_sr_ops ops = {
        .ctx = &g,
        .stage = fake_stage,
        .root_cmd = fake_root_cmd,
        .apply_removals = fake_removals,
    };

    unsigned long long orig_before = file_hash(orig);
    unsigned long long data_before = file_hash(sentinel);
    unsigned long long abort_before = file_hash(prop);
    printf("before hashes: prop=%016llx orig=%016llx data=%016llx\n",
           abort_before, orig_before, data_before);

    /* Real cp copies metadata toward replacement, then the command shell dies
     * before marker removal. The unpatched code removed markers first and
     * overwrites module.prop directly, so this state is not recoverable there. */
    write_file(marker, "User requested to exit!\n", 0644);
    write_file(injecting, "", 0644);
    setenv("SRM_KILL_STAGE", "after-copy", 1);
    struct srm_sr_result res1;
    int rc1 = call_abort(&cfg, &ops, &res1, "termination-after-copy");
    ok(rc1 != 0, "termination after copy makes the soft restart fail");
    ok(res1.error[0] != 0, "termination after copy reports an error");
    ok(access(marker, F_OK) == 0, "abort marker retained after copy termination");
    ok(access(injecting, F_OK) == 0, "injecting marker retained after copy termination");
    ok(file_hash(prop) == abort_before, "module.prop untouched after copy termination");
    ok(file_hash(orig) == orig_before && file_hash(sentinel) == data_before,
       "orig and unrelated data hashes preserved after copy termination");
    ok(access(restore_tmp, F_OK) == 0,
       "replacement temp file retained after copy termination");

    /* Repeated termination without repair must keep the same recovery state. */
    struct srm_sr_result res2;
    int rc2 = call_abort(&cfg, &ops, &res2, "repeated-termination-after-copy");
    ok(rc2 != 0, "repeated copy termination still fails");
    ok(access(marker, F_OK) == 0 && access(injecting, F_OK) == 0,
       "repeated copy termination still retains recovery markers");
    ok(file_hash(prop) == abort_before && file_hash(orig) == orig_before &&
       file_hash(sentinel) == data_before,
       "repeated copy termination preserves all content hashes");

    /* Conflicting recovery data: a partial stale temp file with different bytes
     * must not be used as the source. The original backup remains authoritative. */
    write_file(restore_tmp, "conflicting stale temp content\n", 0644);
    setenv("SRM_KILL_STAGE", "", 1);
    struct srm_sr_result res3;
    int rc3 = call_abort(&cfg, &ops, &res3, "retry-after-copy-termination");
    ok(rc3 == 0 && strstr(res3.detail, "abort_marker=cleared") != NULL,
       "retry after copy termination completes with verified marker cleanup");
    ok(access(marker, F_OK) != 0 && access(injecting, F_OK) != 0,
       "markers cleared only after verified restoration retry");
    ok(access(restore_tmp, F_OK) != 0,
       "conflicting stale temp file removed after verified recovery");
    ok(file_hash(prop) == orig_before, "retry restores module.prop from original backup");
    ok(file_hash(orig) == orig_before && file_hash(sentinel) == data_before,
       "retry preserves original backup and unrelated provider data");

    /* Later idempotent pass changes nothing. */
    struct srm_sr_result res4;
    int rc4 = call_abort(&cfg, &ops, &res4, "idempotent-pass");
    ok(rc4 == 0 && strstr(res4.detail, "abort_marker=absent") != NULL,
       "later pass reports no recovery marker");
    ok(file_hash(prop) == orig_before && file_hash(orig) == orig_before &&
       file_hash(sentinel) == data_before,
       "later pass preserves restored and unrelated content hashes");

    /* Termination after the replacement rename but before markers are removed.
     * Recovery must retain both markers and finish on the next retry. */
    write_file(prop, abort_text, 0644);
    write_file(marker, "User requested to exit!\n", 0644);
    write_file(injecting, "", 0644);
    unlink(restore_tmp);
    setenv("SRM_KILL_STAGE", "after-rename", 1);
    struct srm_sr_result res5;
    int rc5 = call_abort(&cfg, &ops, &res5, "termination-after-rename");
    ok(rc5 != 0, "termination after replacement rename makes the soft restart fail");
    ok(res5.error[0] != 0, "termination after replacement rename reports an error");
    ok(access(marker, F_OK) == 0 && access(injecting, F_OK) == 0,
       "termination after replacement rename retains recovery markers");
    ok(file_hash(prop) == orig_before,
       "module.prop has restored content after replacement rename termination");
    ok(access(restore_tmp, F_OK) != 0,
       "replacement temp file is gone after rename termination");
    ok(file_hash(orig) == orig_before && file_hash(sentinel) == data_before,
       "orig and unrelated data hashes preserved after rename termination");

    setenv("SRM_KILL_STAGE", "", 1);
    struct srm_sr_result res6;
    int rc6 = call_abort(&cfg, &ops, &res6, "retry-after-rename-termination");
    ok(rc6 == 0 && strstr(res6.detail, "abort_marker=cleared") != NULL,
       "retry after rename termination verifies restoration and clears markers");
    ok(access(marker, F_OK) != 0 && access(injecting, F_OK) != 0,
       "markers removed after verified rename-termination retry");
    ok(file_hash(prop) == orig_before && file_hash(orig) == orig_before &&
       file_hash(sentinel) == data_before,
       "rename-termination retry preserves all content hashes");

    printf("%d checks, %d failures\n", checks, failures);
    char cleanup[1024];
    snprintf(cleanup, sizeof(cleanup), "rm -rf '%s'", root);
    if (system(cleanup) != 0) printf("warning: cleanup failed\n");
    return failures ? 1 : 0;
}
