/* Inert regression fixture for failed metadata restoration in soft reboot.
 *
 * Runs the real production SR_ZN_ABORT command through a fake root callback in
 * a disposable /tmp tree. The module directory is made read-only so the
 * nonprivileged copy fails. No device, root or real module is used.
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
        return WIFEXITED(st) ? WEXITSTATUS(st) : 1;
    }
    snprintf(out, cap, "unexpected command\n");
    return 1;
}

static int fake_removals(void *ctx, char *out, size_t cap) {
    (void)ctx;
    snprintf(out, cap, "removed=1\n");
    return 0;
}

int main(void) {
    unsetenv("SRM_ZYGISK_WORKDIR");
    char root[128];
    snprintf(root, sizeof(root), "/tmp/srrecoveryXXXXXX");
    if (!mkdtemp(root)) {
        perror("mkdtemp");
        return 2;
    }

    char adb[768], mods[768], db[768], guard[768], p[2048];
    snprintf(adb, sizeof(adb), "%s/adb", root);
    snprintf(mods, sizeof(mods), "%s/modules", root);
    snprintf(db, sizeof(db), "%s/db", root);
    snprintf(guard, sizeof(guard), "%s/db/guard", root);
    mkdirs(adb);
    mkdirs(mods);
    mkdirs(db);
    mkdirs(guard);
    snprintf(p, sizeof(p), "%s/emulated-soft-reboot.d", adb);
    mkdirs(p);
    snprintf(p, sizeof(p), "%s/pfd", root);
    mkdirs(p);

    char mdir[1024], rt[1024], prop[1200], orig[1200], sentinel[1200];
    char marker[1200], injecting[1200];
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

    snprintf(marker, sizeof(marker), "%s/.abort_msg", rt);
    snprintf(injecting, sizeof(injecting), "%s/.injecting", rt);
    write_file(marker, "User requested to exit!\n", 0644);
    write_file(injecting, "", 0644);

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

    /* Real metadata restoration must fail while the module directory is read-only. */
    chmod(prop, 0444);
    chmod(orig, 0444);
    chmod(mdir, 0555);
    struct srm_sr_result res1;
    int rc1 = srm_sr_run(&cfg, &ops, &res1);
    printf("failed-restore result: rc=%d step=%s error=%s\n", rc1, res1.step, res1.error);
    ok(rc1 != 0, "failed metadata restore makes the soft restart fail");
    ok(strstr(res1.error, "restore") != NULL || strstr(res1.error, "abort marker") != NULL,
       "failure error identifies metadata restore or abort-marker cleanup");
    ok(access(marker, F_OK) == 0, "abort marker retained after failed metadata restore");
    ok(access(injecting, F_OK) == 0, "injecting marker retained after failed metadata restore");
    ok(file_hash(prop) == abort_before, "module.prop untouched after failed metadata restore");
    ok(file_hash(orig) == orig_before, "module.prop.orig hash preserved after failed restore");
    ok(file_hash(sentinel) == data_before, "unrelated provider data hash preserved after failed restore");
    printf("after failed hashes: prop=%016llx orig=%016llx data=%016llx\n",
           file_hash(prop), file_hash(orig), file_hash(sentinel));

    /* Fix permissions and retry: recovery must finish, then clear the markers. */
    chmod(mdir, 0755);
    chmod(prop, 0644);
    chmod(orig, 0644);
    struct srm_sr_result res2;
    int rc2 = srm_sr_run(&cfg, &ops, &res2);
    printf("retry result: rc=%d step=%s error=%s\n", rc2, res2.step, res2.error);
    ok(rc2 == 0, "repeated recovery attempt succeeds after permissions are repaired");
    ok(access(marker, F_OK) != 0 && access(injecting, F_OK) != 0,
       "recovery markers removed only after verified restoration");
    ok(file_hash(prop) == orig_before, "module.prop content hash equals original after retry");
    ok(file_hash(orig) == orig_before, "module.prop.orig hash preserved after retry");
    ok(file_hash(sentinel) == data_before, "unrelated provider data hash preserved after retry");
    printf("after retry hashes: prop=%016llx orig=%016llx data=%016llx\n",
           file_hash(prop), file_hash(orig), file_hash(sentinel));

    /* A later repeated recovery attempt is idempotent. */
    struct srm_sr_result res3;
    int rc3 = srm_sr_run(&cfg, &ops, &res3);
    ok(rc3 == 0, "subsequent soft restart succeeds with no marker");
    ok(file_hash(prop) == orig_before && file_hash(orig) == orig_before &&
       file_hash(sentinel) == data_before,
       "subsequent recovery attempt preserves restored and unrelated data hashes");

    /* Missing original metadata must fail closed, keep markers and report it. */
    char saved_orig[1200];
    snprintf(saved_orig, sizeof(saved_orig), "%s.saved", orig);
    if (rename(orig, saved_orig) != 0) {
        ok(0, "test setup: rename module.prop.orig");
    } else {
        write_file(prop, abort_text, 0644);
        write_file(marker, "User requested to exit!\n", 0644);
        write_file(injecting, "", 0644);
        struct srm_sr_result res4;
        int rc4 = srm_sr_run(&cfg, &ops, &res4);
        printf("missing-orig result: rc=%d step=%s error=%s\n", rc4, res4.step, res4.error);
        ok(rc4 != 0, "missing module.prop.orig fails the soft restart");
        ok(strstr(res4.error, "restore") != NULL,
           "missing metadata backup reports a restore failure");
        ok(access(marker, F_OK) == 0 && access(injecting, F_OK) == 0,
           "missing metadata backup retains recovery markers");
        ok(file_hash(prop) == abort_before, "module.prop untouched when backup is missing");
        ok(file_hash(saved_orig) == orig_before && file_hash(sentinel) == data_before,
           "saved original metadata and unrelated data hashes preserved");
        if (rename(saved_orig, orig) != 0) {
            ok(0, "test setup: restore module.prop.orig");
        } else {
            struct srm_sr_result res5;
            int rc5 = srm_sr_run(&cfg, &ops, &res5);
            ok(rc5 == 0, "retry succeeds after module.prop.orig is made available");
            ok(access(marker, F_OK) != 0 && access(injecting, F_OK) != 0,
               "markers cleared after retry with restored metadata backup");
            ok(file_hash(prop) == orig_before && file_hash(orig) == orig_before &&
               file_hash(sentinel) == data_before,
               "retry restores metadata and preserves all content hashes");
        }
    }

    /* Interruption recovery: a stale restore temp file from an interrupted
     * attempt must not replace module.prop. The next run overwrites it,
     * restores module.prop from orig, then clears markers. */
    char restore_tmp[1400];
    snprintf(restore_tmp, sizeof(restore_tmp), "%s/.module.prop.srm-restore", mdir);
    write_file(prop, abort_text, 0644);
    write_file(orig, orig_text, 0644);
    write_file(restore_tmp, "partial interrupted copy\n", 0644);
    write_file(marker, "User requested to exit!\n", 0644);
    write_file(injecting, "", 0644);
    struct srm_sr_result res6;
    int rc6 = srm_sr_run(&cfg, &ops, &res6);
    printf("interrupted temp retry result: rc=%d step=%s error=%s\n", rc6, res6.step, res6.error);
    ok(rc6 == 0 && strstr(res6.detail, "abort_marker=cleared") != NULL,
       "interrupted restore retry succeeds and reports marker cleanup");
    ok(access(marker, F_OK) != 0 && access(injecting, F_OK) != 0,
       "interrupted restore retry clears markers after verified copy");
    ok(access(restore_tmp, F_OK) != 0,
       "stale restore temp file removed after verified recovery");
    ok(file_hash(prop) == orig_before,
       "interrupted restore retry restores module.prop hash");
    ok(file_hash(orig) == orig_before && file_hash(sentinel) == data_before,
       "interrupted restore retry preserves module.prop.orig and unrelated data");

    /* Interruption after module.prop was restored but before markers were
     * cleared: the next run verifies the same content and clears markers. */
    write_file(prop, orig_text, 0644);
    unlink(restore_tmp);
    write_file(marker, "User requested to exit!\n", 0644);
    write_file(injecting, "", 0644);
    struct srm_sr_result res7;
    int rc7 = srm_sr_run(&cfg, &ops, &res7);
    printf("interrupted marker retry result: rc=%d step=%s error=%s\n", rc7, res7.step, res7.error);
    ok(rc7 == 0 && strstr(res7.detail, "abort_marker=cleared") != NULL,
       "retry after prop restoration finishes with verified marker cleanup");
    ok(access(marker, F_OK) != 0 && access(injecting, F_OK) != 0,
       "markers cleared after interrupted pre-cleanup state");
    ok(file_hash(prop) == orig_before && file_hash(orig) == orig_before &&
       file_hash(sentinel) == data_before,
       "interrupted pre-cleanup recovery preserves all content hashes");

    /* Interruption plus failed retry: a stale temp file stays while the module
     * directory is read-only, markers remain, and the retry succeeds only
     * after permissions are repaired and verified restoration completes. */
    write_file(prop, abort_text, 0644);
    write_file(orig, orig_text, 0644);
    write_file(restore_tmp, "partial interrupted copy\n", 0644);
    write_file(marker, "User requested to exit!\n", 0644);
    write_file(injecting, "", 0644);
    chmod(prop, 0444);
    chmod(orig, 0444);
    chmod(mdir, 0555);
    struct srm_sr_result res8;
    int rc8 = srm_sr_run(&cfg, &ops, &res8);
    printf("interrupted read-only result: rc=%d step=%s error=%s\n", rc8, res8.step, res8.error);
    ok(rc8 != 0, "interrupted recovery fails while restore rename cannot complete");
    ok(strstr(res8.error, "restore") != NULL,
       "interrupted read-only failure reports metadata restore failure");
    ok(access(marker, F_OK) == 0 && access(injecting, F_OK) == 0,
       "interrupted read-only failure retains recovery markers");
    ok(file_hash(prop) == abort_before,
       "interrupted read-only failure leaves module.prop untouched");
    ok(file_hash(orig) == orig_before && file_hash(sentinel) == data_before,
       "interrupted read-only failure preserves orig and unrelated data hashes");

    chmod(mdir, 0755);
    chmod(prop, 0644);
    chmod(orig, 0644);
    struct srm_sr_result res9;
    int rc9 = srm_sr_run(&cfg, &ops, &res9);
    printf("interrupted retry result: rc=%d step=%s error=%s\n", rc9, res9.step, res9.error);
    ok(rc9 == 0 && strstr(res9.detail, "abort_marker=cleared") != NULL,
       "retry after interrupted failure succeeds and reports marker cleanup");
    ok(access(marker, F_OK) != 0 && access(injecting, F_OK) != 0,
       "retry after interrupted failure clears markers only after restore");
    ok(access(restore_tmp, F_OK) != 0,
       "retry after interrupted failure removes the stale restore temp file");
    ok(file_hash(prop) == orig_before && file_hash(orig) == orig_before &&
       file_hash(sentinel) == data_before,
       "retry after interrupted failure restores prop and preserves all hashes");

    printf("%d checks, %d failures\n", checks, failures);
    char cleanup[1024];
    snprintf(cleanup, sizeof(cleanup), "rm -rf '%s'", root);
    if (system(cleanup) != 0) printf("warning: cleanup failed\n");
    return failures ? 1 : 0;
}
