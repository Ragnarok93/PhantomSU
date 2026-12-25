/* PhantomSU scoped soft restart implementation. See soft_reboot.h. */
#define _GNU_SOURCE 1
#include "soft_reboot.h"
#include "srm.h"
#include "zygisk.h"

#include <ctype.h>
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

static void set_err(char *err, size_t errlen, const char *msg) {
    if (err && errlen) snprintf(err, errlen, "%s", msg);
}

static void append_line(char *dst, size_t cap, const char *text) {
    if (!dst || cap == 0 || !text) return;
    size_t used = strlen(dst);
    if (used + 1 >= cap) return;
    size_t n = strlen(text);
    if (used + n + 2 > cap) n = cap - used - 2;
    memcpy(dst + used, text, n);
    dst[used + n] = 0;
    if (used + n + 1 < cap) {
        dst[used + n] = '\n';
        dst[used + n + 1] = 0;
    }
}

static int path_join(char *out, size_t cap, const char *dir, const char *name) {
    size_t a = strlen(dir), b = strlen(name);
    if (a + b + 2 > cap) return -1;
    memcpy(out, dir, a);
    out[a] = '/';
    memcpy(out + a + 1, name, b + 1);
    return 0;
}

static int copy_str(char *out, size_t cap, const char *s) {
    size_t n = strlen(s);
    if (n >= cap) return -1;
    memcpy(out, s, n + 1);
    return 0;
}

static int has_name(const char *dir, const char *name) {
    char p[SRM_PATH_MAX * 2];
    return path_join(p, sizeof(p), dir, name) == 0 && access(p, F_OK) == 0;
}

static int script_count(const char *dir, const char *name) {
    return has_name(dir, name);
}

struct sr_plan {
    char scripts[SRM_SR_MAX_SCRIPTS][SRM_PATH_MAX * 2];
    int count;
    char meta[SRM_ID_MAX];
    char znext[SRM_ID_MAX];
    char znext_dir[SRM_PATH_MAX * 2];
    char znext_runtime[SRM_PATH_MAX * 2];
    char removals[16][SRM_ID_MAX];
    int removal_count;
    int total_modules;
};

static void znext_runtime_path(const char *adb_dir, char *out, size_t cap) {
    const char *override = getenv("SRM_ZYGISK_WORKDIR");
    if (override && override[0] == '/') {
        snprintf(out, cap, "%s", override);
        return;
    }
    if (path_join(out, cap, adb_dir, "zygisksu") != 0) out[0] = 0;
}

static int cmp_scripts(const void *a, const void *b) {
    return strcmp((const char *)a, (const char *)b);
}

static void add_script(struct sr_plan *p, const char *path) {
    if (p->count >= SRM_SR_MAX_SCRIPTS) return;
    snprintf(p->scripts[p->count], sizeof(p->scripts[0]), "%s", path);
    p->count++;
}

static int scan_plan(const char *adb_dir, const char *modules_dir,
                     struct sr_plan *plan, char *err, size_t errlen) {
    memset(plan, 0, sizeof(*plan));
    char cdir[SRM_PATH_MAX * 2];
    if (path_join(cdir, sizeof(cdir), adb_dir, "emulated-soft-reboot.d") != 0) {
        set_err(err, errlen, "emulated-soft-reboot.d path too long");
        return -1;
    }
    DIR *d = opendir(cdir);
    if (d) {
        char names[SRM_SR_MAX_SCRIPTS][SRM_PATH_MAX * 2];
        int nc = 0;
        struct dirent *e;
        while ((e = readdir(d)) && nc < SRM_SR_MAX_SCRIPTS) {
            if (e->d_name[0] == '.') continue;
            char p[SRM_PATH_MAX * 2];
            if (path_join(p, sizeof(p), cdir, e->d_name) != 0) continue;
            struct stat st;
            if (stat(p, &st) != 0 || !S_ISREG(st.st_mode)) continue;
            if (access(p, X_OK) != 0) continue;
            if (copy_str(names[nc], sizeof(names[0]), p) == 0) nc++;
        }
        closedir(d);
        if (nc > 1) qsort(names, (size_t)nc, sizeof(names[0]), cmp_scripts);
        for (int i = 0; i < nc; i++) add_script(plan, names[i]);
    }

    char ids[64][SRM_ID_MAX];
    int nm = srm_module_list(modules_dir, ids, 64);
    if (nm < 0) nm = 0;
    plan->total_modules = nm;

    /* The scoped restart keeps zygote alive. Zygisk Next's emulated cleanup
     * hook exits its daemon (and kills the live injection path) because a
     * full userspace soft reboot would restart zygote and post-fs-data. Keep
     * that hook out of this plan and remember the module/runtime paths so the
     * abort marker it writes can be cleared safely. */
    for (int i = 0; i < nm; i++) {
        char md[SRM_PATH_MAX * 2];
        if (path_join(md, sizeof(md), modules_dir, ids[i]) != 0) continue;
        if (has_name(md, "disable") || has_name(md, "remove")) continue;
        struct zygisk_provider prov;
        if (zygisk_provider_detect(ids[i], md, &prov) &&
            !strcmp(prov.adapter, "zygisknext")) {
            (void)copy_str(plan->znext, sizeof(plan->znext), ids[i]);
            (void)copy_str(plan->znext_dir, sizeof(plan->znext_dir), md);
            znext_runtime_path(adb_dir, plan->znext_runtime,
                               sizeof(plan->znext_runtime));
            break;
        }
    }

    /* One active metamodule: the first enabled, non-removed one in sorted order
     * that carries metamount.sh or metamodule=1. */
    for (int i = 0; i < nm; i++) {
        char md[SRM_PATH_MAX * 2];
        if (path_join(md, sizeof(md), modules_dir, ids[i]) != 0) continue;
        if (has_name(md, "disable") || has_name(md, "remove")) continue;
        if (!srm_module_is_metamodule(md)) continue;
        (void)copy_str(plan->meta, sizeof(plan->meta), ids[i]);
        char s[SRM_PATH_MAX * 2];
        if (path_join(s, sizeof(s), md, "emulated-soft-reboot.sh") == 0 &&
            script_count(md, "emulated-soft-reboot.sh") &&
            !(plan->znext[0] && !strcmp(ids[i], plan->znext)))
            add_script(plan, s);
        break;
    }

    for (int i = 0; i < nm; i++) {
        char md[SRM_PATH_MAX * 2];
        if (path_join(md, sizeof(md), modules_dir, ids[i]) != 0) continue;
        if (has_name(md, "remove")) {
            if (plan->removal_count < 16 &&
                copy_str(plan->removals[plan->removal_count], SRM_ID_MAX, ids[i]) == 0)
                plan->removal_count++;
            continue;
        }
        if (has_name(md, "disable")) continue;
        if (plan->meta[0] && !strcmp(ids[i], plan->meta)) continue;
        char s[SRM_PATH_MAX * 2];
        if (path_join(s, sizeof(s), md, "emulated-soft-reboot.sh") == 0 &&
            script_count(md, "emulated-soft-reboot.sh") &&
            !(plan->znext[0] && !strcmp(ids[i], plan->znext)))
            add_script(plan, s);
    }
    return 0;
}

int srm_sr_dry_run(const char *adb_dir, const char *modules_dir,
                   const char *cgroup, char *out, size_t cap,
                   char *err, size_t errlen) {
    if (!out || cap == 0) {
        set_err(err, errlen, "output buffer missing");
        return -1;
    }
    out[0] = 0;
    const char *adb = adb_dir && *adb_dir ? adb_dir : "/data/adb";
    const char *mods = modules_dir && *modules_dir ? modules_dir : "/data/adb/modules";
    struct sr_plan plan;
    if (scan_plan(adb, mods, &plan, err, errlen) != 0)
        return -1;
    char line[SRM_PATH_MAX * 2 + 128];
    append_line(out, cap, "soft-restart dry-run");
    append_line(out, cap, "scope=phantom");
    append_line(out, cap, "android_userspace=untouched");
    append_line(out, cap, "root_session=preserved");
    append_line(out, cap, "property_changes=none");
    append_line(out, cap, "cleanup=tracked-cgroup-only");
    snprintf(line, sizeof(line), "cgroup=%s",
             cgroup && *cgroup ? cgroup : "/sys/fs/cgroup/ksu_modules");
    append_line(out, cap, line);
    snprintf(line, sizeof(line), "metamodule=%s", plan.meta[0] ? plan.meta : "none");
    append_line(out, cap, line);
    if (plan.znext[0]) {
        snprintf(line, sizeof(line),
                 "zygisknext=preserve id=%s runtime=%s reason=zygote-alive",
                 plan.znext, plan.znext_runtime);
        append_line(out, cap, line);
        snprintf(line, sizeof(line),
                 "emulated_hook_skipped=%s/%s/emulated-soft-reboot.sh reason=zygote-alive",
                 mods, plan.znext);
        append_line(out, cap, line);
    }
    append_line(out, cap, "stage=emulated-soft-reboot");
    for (int i = 0; i < plan.count; i++) {
        size_t sl = strlen(plan.scripts[i]);
        if (sl + 8 < sizeof(line)) {
            memcpy(line, "script=", 7);
            memcpy(line + 7, plan.scripts[i], sl + 1);
            append_line(out, cap, line);
        }
    }
    const char *stages[] = { "prepare", "late-load", "metamount", "post-mount",
                             "service", "boot-completed" };
    for (size_t i = 0; i < sizeof(stages) / sizeof(stages[0]); i++) {
        snprintf(line, sizeof(line), "stage=%s", stages[i]);
        append_line(out, cap, line);
    }
    for (int i = 0; i < plan.removal_count; i++) {
        snprintf(line, sizeof(line), "pending_removal=%s", plan.removals[i]);
        append_line(out, cap, line);
    }
    append_line(out, cap, "actions=none (dry run)");
    return 0;
}

int srm_sr_pid_valid(const char *text, char *out, size_t cap) {
    if (!text || !*text || !out || cap == 0) return 0;
    size_t n = strlen(text);
    if (n >= cap) return 0;
    for (size_t i = 0; i < n; i++)
        if (!isdigit((unsigned char)text[i])) return 0;
    long v = strtol(text, NULL, 10);
    if (v < 1 || v > 4194304) return 0;
    memcpy(out, text, n + 1);
    return 1;
}

int srm_sr_write_guard(const char *guard_dir, char *err, size_t errlen) {
    if (!guard_dir || !*guard_dir) {
        set_err(err, errlen, "guard directory missing");
        return -1;
    }
    if (mkdir(guard_dir, 0755) != 0 && errno != EEXIST) {
        set_err(err, errlen, "cannot create guard directory");
        return -1;
    }
    const char *names[] = { "stop", "start", "reboot", "svc", "setprop", "resetprop" };
    const char body[] =
        "#!/system/bin/sh\n"
        "# PhantomSU soft restart guard: never control Android from a cleanup script.\n"
        "echo \"SRM_SOFT_REBOOT_GUARD blocked ${0##*/} $*\" >&2\n"
        "exit 126\n";
    for (size_t i = 0; i < sizeof(names) / sizeof(names[0]); i++) {
        char p[SRM_PATH_MAX];
        int n = snprintf(p, sizeof(p), "%s/%s", guard_dir, names[i]);
        if (n <= 0 || (size_t)n >= sizeof(p)) {
            set_err(err, errlen, "guard path too long");
            return -1;
        }
        int fd = open(p, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0755);
        if (fd < 0) {
            set_err(err, errlen, "cannot write guard stub");
            return -1;
        }
        ssize_t w = write(fd, body, sizeof(body) - 1);
        close(fd);
        if (w != (ssize_t)(sizeof(body) - 1)) {
            set_err(err, errlen, "short write for guard stub");
            return -1;
        }
        (void)chmod(p, 0755);
    }
    return 0;
}

static int quote(const char *in, char *out, size_t cap) {
    size_t o = 0;
    if (!out || cap < 3) return -1;
    out[o++] = '\'';
    for (const char *p = in ? in : ""; *p; p++) {
        if (*p == '\'') {
            if (o + 5 >= cap) return -1;
            memcpy(out + o, "'\\''", 4);
            o += 4;
        } else {
            if (o + 2 >= cap) return -1;
            out[o++] = *p;
        }
    }
    if (o + 2 > cap) return -1;
    out[o++] = '\'';
    out[o] = 0;
    return 0;
}

static int add_protect(char pids[][16], int *count, const char *text) {
    if (!text || !*text || *count >= SRM_SR_MAX_PROTECT) return 0;
    char checked[16];
    if (!srm_sr_pid_valid(text, checked, sizeof(checked))) return 0;
    for (int i = 0; i < *count; i++)
        if (!strcmp(pids[i], checked)) return 0;
    snprintf(pids[(*count)++], 16, "%s", checked);
    return 1;
}

static void protect_csv(char pids[][16], int count, char *out, size_t cap) {
    size_t o = 0;
    out[0] = 0;
    for (int i = 0; i < count && o + 20 < cap; i++) {
        int n = snprintf(out + o, cap - o, "%s%s", i ? " " : "", pids[i]);
        if (n < 0) break;
        o += (size_t)n;
    }
}

static int build_env(const struct srm_sr_config *cfg, const char *stage,
                     const char *skip_emulated, char *out, size_t cap) {
    char qadb[SRM_PATH_MAX * 2], qmod[SRM_PATH_MAX * 2], qpfd[SRM_PATH_MAX * 2];
    char qcgroup[SRM_PATH_MAX * 2], qguard[SRM_PATH_MAX * 2];
    char qskip[SRM_ID_MAX * 2] = {0};
    if (quote(cfg->adb_dir, qadb, sizeof(qadb)) != 0 ||
        quote(cfg->modules_dir, qmod, sizeof(qmod)) != 0 ||
        quote(cfg->pfd_dir, qpfd, sizeof(qpfd)) != 0 ||
        quote(cfg->cgroup, qcgroup, sizeof(qcgroup)) != 0 ||
        quote(cfg->guard_dir, qguard, sizeof(qguard)) != 0)
        return -1;
    if (skip_emulated && *skip_emulated &&
        quote(skip_emulated, qskip, sizeof(qskip)) != 0)
        return -1;
    int n = snprintf(out, cap,
        "KSU_SOFT_REBOOT=1 SRM_SOFT_REBOOT=1 SRM_ADB_DIR=%s SRM_MODULES=%s "
        "SRM_PFD_DIR=%s SRM_SOFT_REBOOT_CGROUP=%s SRM_SOFT_REBOOT_GUARD=%s%s%s%s",
        qadb, qmod, qpfd, qcgroup, qguard,
        stage && !strcmp(stage, "emulated-soft-reboot")
            ? " SRM_SOFT_REBOOT_EMULATED=1 SRM_SOFT_REBOOT_TIMEOUT=5" : "",
        skip_emulated && *skip_emulated ? " SRM_SOFT_REBOOT_SKIP_EMULATED=" : "",
        skip_emulated && *skip_emulated ? qskip : "");
    return n > 0 && (size_t)n < cap ? 0 : -1;
}

static void progress(const struct srm_sr_ops *ops, const char *state,
                     const char *step, const char *error) {
    if (ops->progress) ops->progress(ops->ctx, state, step, error ? error : "");
}

static int check_protected(const struct srm_sr_config *cfg,
                           const struct srm_sr_ops *ops,
                           const char *prot, char *step, char *err, size_t errlen) {
    char cmd[SRM_MAX_LINE];
    /* prot contains only validated decimal PIDs and spaces, so it is safe as a
     * shell word list. Quoting it would make the whole list one path name. */
    int n = snprintf(cmd, sizeof(cmd),
        "SR_CHECK=1; P=${SRM_CGROUP_PROC:-/proc}; for p in %s; do "
        "[ -d \"$P/$p\" ] || { echo protected_gone=$p; exit 4; }; done; "
        "echo protected_ok=1", prot);
    if (n <= 0 || (size_t)n >= sizeof(cmd)) {
        set_err(err, errlen, "protected check command too long");
        return -1;
    }
    char out[512] = {0};
    int rc = ops->root_cmd(ops->ctx, cmd, out, sizeof(out));
    if (rc != 0 || !strstr(out, "protected_ok=1") || strstr(out, "protected_gone=")) {
        snprintf(step, 64, "verify-protected");
        set_err(err, errlen, "a protected process disappeared; restart stopped");
        return -1;
    }
    return 0;
}

static int run_cleanup(const struct srm_sr_config *cfg,
                       const struct srm_sr_ops *ops, const char *prot,
                       char *out, size_t outcap, char *err, size_t errlen) {
    char qc[SRM_PATH_MAX * 2], qprot[512];
    if (quote(cfg->cgroup, qc, sizeof(qc)) != 0 ||
        quote(prot, qprot, sizeof(qprot)) != 0) {
        set_err(err, errlen, "cleanup command too long");
        return -1;
    }
    char cmd[SRM_MAX_LINE * 3];
    int n = snprintf(cmd, sizeof(cmd),
        "SR_CLEANUP=1; C=%s; P=${SRM_CGROUP_PROC:-/proc}; PROT=%s; "
        "term=0; guard=; "
        "for p in $(cat \"$C/cgroup.procs\" 2>/dev/null); do "
        "case \" $PROT \" in *\" $p \"*) guard=\"$guard $p\"; continue;; esac; "
        "[ -d \"$P/$p\" ] || continue; kill -TERM \"$p\" 2>/dev/null && term=$((term+1)); "
        "done; "
        "i=0; while [ $i -lt 20 ]; do alive=0; "
        "for p in $(cat \"$C/cgroup.procs\" 2>/dev/null); do "
        "case \" $PROT \" in *\" $p \"*) continue;; esac; "
        "[ -d \"$P/$p\" ] && alive=1; done; [ $alive -eq 0 ] && break; "
        "sleep 0.1; i=$((i+1)); done; "
        "killn=0; for p in $(cat \"$C/cgroup.procs\" 2>/dev/null); do "
        "case \" $PROT \" in *\" $p \"*) continue;; esac; "
        "[ -d \"$P/$p\" ] || continue; kill -KILL \"$p\" 2>/dev/null && killn=$((killn+1)); "
        "done; "
        "i=0; while [ $i -lt 20 ]; do alive=0; "
        "for p in $(cat \"$C/cgroup.procs\" 2>/dev/null); do "
        "case \" $PROT \" in *\" $p \"*) continue;; esac; "
        "[ -d \"$P/$p\" ] && alive=1; done; [ $alive -eq 0 ] && break; "
        "sleep 0.1; i=$((i+1)); done; "
        "left=0; for p in $(cat \"$C/cgroup.procs\" 2>/dev/null); do "
        "case \" $PROT \" in *\" $p \"*) continue;; esac; "
        "[ -d \"$P/$p\" ] && left=$((left+1)); done; "
        "echo \"cleanup term=$term kill=$killn left=$left guarded=${guard:-none}\"; "
        "[ $left -eq 0 ] && [ -z \"$guard\" ]", qc, qprot);
    if (n <= 0 || (size_t)n >= sizeof(cmd)) {
        set_err(err, errlen, "cleanup command too long");
        return -1;
    }
    int rc = ops->root_cmd(ops->ctx, cmd, out, outcap);
    if (rc != 0 || !strstr(out, "left=0") || !strstr(out, "guarded=none")) {
        set_err(err, errlen, out[0] ? out : "tracked process cleanup failed");
        return -1;
    }
    return 0;
}

static int clear_znext_abort(const struct sr_plan *plan,
                             const struct srm_sr_ops *ops,
                             char *out, size_t outcap,
                             char *err, size_t errlen) {
    if (out && outcap) out[0] = 0;
    if (!plan->znext[0]) return 0;
    if (!out || outcap == 0) {
        set_err(err, errlen, "zygisknext abort marker output buffer missing");
        return -1;
    }
    char qrt[SRM_MAX_LINE], qmod[SRM_MAX_LINE];
    if (quote(plan->znext_runtime, qrt, sizeof(qrt)) != 0 ||
        quote(plan->znext_dir, qmod, sizeof(qmod)) != 0) {
        set_err(err, errlen, "zygisknext runtime path too long");
        return -1;
    }
    char cmd[SRM_MAX_LINE * 3];
    int n = snprintf(cmd, sizeof(cmd),
        "SR_ZN_ABORT=1; RT=%s; MOD=%s; "
        "if [ -f \"$RT/.abort_msg\" ]; then "
        "rm -f \"$RT/.abort_msg\" \"$RT/.injecting\" || "
        "{ echo abort_marker=clear-failed; exit 3; }; "
        "if [ -s \"$MOD/module.prop.orig\" ]; then "
        "cp -f \"$MOD/module.prop.orig\" \"$MOD/module.prop\" >/dev/null 2>&1 || true; fi; "
        "echo abort_marker=cleared; "
        "else echo abort_marker=absent; fi",
        qrt, qmod);
    if (n <= 0 || (size_t)n >= sizeof(cmd)) {
        set_err(err, errlen, "zygisknext abort marker command too long");
        return -1;
    }
    int rc = ops->root_cmd(ops->ctx, cmd, out, outcap);
    if (rc != 0 || (!strstr(out, "abort_marker=cleared") &&
                    !strstr(out, "abort_marker=absent"))) {
        set_err(err, errlen, "zygisknext abort marker cleanup failed");
        return -1;
    }
    return 0;
}

int srm_sr_run(const struct srm_sr_config *cfg, const struct srm_sr_ops *ops,
               struct srm_sr_result *res) {
    if (!cfg || !ops || !res) return -1;
    memset(res, 0, sizeof(*res));
    snprintf(res->step, sizeof(res->step), "preflight");
    char err[256] = {0};
    char detail[sizeof(res->detail)] = {0};

    progress(ops, "running", res->step, "");

    if (!cfg->adb_dir || !*cfg->adb_dir || !cfg->modules_dir || !*cfg->modules_dir ||
        !cfg->db_dir || !*cfg->db_dir || !cfg->pfd_dir || !*cfg->pfd_dir ||
        !cfg->cgroup || !*cfg->cgroup || !cfg->guard_dir || !*cfg->guard_dir) {
        set_err(err, sizeof(err), "soft restart paths are incomplete");
        goto fail;
    }
    if (srm_sr_write_guard(cfg->guard_dir, err, sizeof(err)) != 0) goto fail;
    if (!ops->stage || !ops->root_cmd || !ops->apply_removals) {
        set_err(err, sizeof(err), "soft restart callbacks missing");
        goto fail;
    }
    struct sr_plan plan;
    if (scan_plan(cfg->adb_dir, cfg->modules_dir, &plan, err, sizeof(err)) != 0) goto fail;

    char pids[SRM_SR_MAX_PROTECT][16];
    int pc = 0;
    add_protect(pids, &pc, "1");
    char self[16];
    if (cfg->self_pid > 1 && snprintf(self, sizeof(self), "%d", cfg->self_pid) > 0)
        add_protect(pids, &pc, self);
    if (!srm_sr_pid_valid(cfg->root_service_pid, self, sizeof(self))) {
        set_err(err, sizeof(err), "root service pid missing; refusing to guess");
        goto fail;
    }
    add_protect(pids, &pc, self);

    /* Capture the zygote and system_server PIDs before any stage can run. */
    char list[1024] = {0};
    int lrc = ops->root_cmd(
        ops->ctx,
        "SR_PIDS=1; for n in zygote64 zygote system_server; do "
        "pidof \"$n\" 2>/dev/null; done",
        list, sizeof(list));
    if (lrc == 0) {
        char *save = NULL;
        for (char *tok = strtok_r(list, " \t\r\n", &save); tok;
             tok = strtok_r(NULL, " \t\r\n", &save))
            add_protect(pids, &pc, tok);
    }
    char prot[512];
    protect_csv(pids, pc, prot, sizeof(prot));
    if (!strstr(prot, "1")) {
        set_err(err, sizeof(err), "protected pid list is empty");
        goto fail;
    }
    if (check_protected(cfg, ops, prot, res->step, err, sizeof(err)) != 0) goto fail;

    /* Preflight the dedicated cgroup before changing anything. */
    char qc[SRM_PATH_MAX * 2];
    if (quote(cfg->cgroup, qc, sizeof(qc)) != 0) {
        set_err(err, sizeof(err), "cgroup path too long");
        goto fail;
    }
    char prep[SRM_MAX_LINE];
    int pn = snprintf(prep, sizeof(prep),
        "SR_PREP=1; C=%s; mkdir -p \"$C\" 2>/dev/null || "
        "{ echo track=unavailable; exit 2; }; "
        "[ -w \"$C/cgroup.procs\" ] || { echo track=unavailable; exit 2; }; "
        "echo track=ok", qc);
    if (pn <= 0 || (size_t)pn >= sizeof(prep)) {
        set_err(err, sizeof(err), "preflight command too long");
        goto fail;
    }
    char out[SRM_MAX_LINE * 2] = {0};
    int rc = ops->root_cmd(ops->ctx, prep, out, sizeof(out));
    if (rc != 0 || !strstr(out, "track=ok")) {
        set_err(err, sizeof(err), "module process tracking is unavailable; refusing restart");
        goto fail;
    }
    append_line(detail, sizeof(detail), "preflight=ok");
    append_line(detail, sizeof(detail), out);

    /* 1. Emulated cleanup hooks, with guarded command stubs active. */
    snprintf(res->step, sizeof(res->step), "emulated-soft-reboot");
    progress(ops, "running", res->step, "");
    char env[SRM_MAX_LINE * 3] = {0};
    if (build_env(cfg, "emulated-soft-reboot", plan.znext, env, sizeof(env)) != 0) {
        set_err(err, sizeof(err), "stage environment too long");
        goto fail;
    }
    out[0] = 0;
    rc = ops->stage(ops->ctx, "emulated-soft-reboot", env, out, sizeof(out));
    append_line(detail, sizeof(detail), out);
    if (rc != 0) {
        set_err(err, sizeof(err), "emulated-soft-reboot stage failed");
        goto fail;
    }
    if (check_protected(cfg, ops, prot, res->step, err, sizeof(err)) != 0) goto fail;

    /* If a previous attempt left Zygisk Next's abort marker, clear it now so
     * the preserved daemon (or the daemon restarted by the finalizer) does not
     * treat the last injection as failed and self-disable. */
    if (plan.znext[0]) {
        snprintf(res->step, sizeof(res->step), "zygisknext-abort-marker");
        progress(ops, "running", res->step, "");
        out[0] = 0;
        if (clear_znext_abort(&plan, ops, out, sizeof(out), err, sizeof(err)) != 0)
            goto fail;
        append_line(detail, sizeof(detail), out);
    }

    /* 2. Stop only processes in this job's cgroup, excluding protected PIDs. */
    snprintf(res->step, sizeof(res->step), "cleanup-module-processes");
    progress(ops, "running", res->step, "");
    out[0] = 0;
    if (run_cleanup(cfg, ops, prot, out, sizeof(out), err, sizeof(err)) != 0) goto fail;
    append_line(detail, sizeof(detail), out);
    if (check_protected(cfg, ops, prot, res->step, err, sizeof(err)) != 0) goto fail;

    /* 3. Apply pending removals exactly once. */
    snprintf(res->step, sizeof(res->step), "apply-pending-removals");
    progress(ops, "running", res->step, "");
    out[0] = 0;
    rc = ops->apply_removals(ops->ctx, out, sizeof(out));
    append_line(detail, sizeof(detail), out[0] ? out : "removals=applied");
    if (rc != 0) {
        set_err(err, sizeof(err), out[0] ? out : "pending removal failed");
        goto fail;
    }
    if (check_protected(cfg, ops, prot, res->step, err, sizeof(err)) != 0) goto fail;

    /* 4. Re-enter the late-load boot stages. No Android stop/start happens. */
    const char *stages[] = { "prepare", "late-load", "metamount", "post-mount",
                             "service", "boot-completed" };
    for (size_t i = 0; i < sizeof(stages) / sizeof(stages[0]); i++) {
        snprintf(res->step, sizeof(res->step), "%s", stages[i]);
        progress(ops, "running", res->step, "");
        env[0] = 0;
        if (build_env(cfg, stages[i], "", env, sizeof(env)) != 0) {
            set_err(err, sizeof(err), "stage environment too long");
            goto fail;
        }
        out[0] = 0;
        rc = ops->stage(ops->ctx, stages[i], env, out, sizeof(out));
        append_line(detail, sizeof(detail), out);
        if (rc != 0) {
            snprintf(err, sizeof(err), "stage %s failed", stages[i]);
            goto fail;
        }
        if (check_protected(cfg, ops, prot, res->step, err, sizeof(err)) != 0) goto fail;
    }

    /* The service stage can run provider scripts; clear the marker again if
     * one appeared during the reload so the daemon is never self-disabled. */
    if (plan.znext[0]) {
        snprintf(res->step, sizeof(res->step), "zygisknext-abort-marker-final");
        progress(ops, "running", res->step, "");
        out[0] = 0;
        if (clear_znext_abort(&plan, ops, out, sizeof(out), err, sizeof(err)) != 0)
            goto fail;
        append_line(detail, sizeof(detail), out);
    }

    if (ops->finalize) {
        snprintf(res->step, sizeof(res->step), "finalize");
        progress(ops, "running", res->step, "");
        char fout[512] = {0};
        if (ops->finalize(ops->ctx, fout, sizeof(fout), err, sizeof(err)) != 0) {
            if (!err[0]) snprintf(err, sizeof(err), "finalize failed");
            goto fail;
        }
        if (fout[0]) append_line(detail, sizeof(detail), fout);
    }

    snprintf(res->step, sizeof(res->step), "done");
    res->ok = 1;
    snprintf(res->detail, sizeof(res->detail), "%s", detail);
    progress(ops, "complete", "done", "");
    return 0;

fail:
    res->ok = 0;
    snprintf(res->error, sizeof(res->error), "%s", err[0] ? err : "soft restart failed");
    snprintf(res->detail, sizeof(res->detail), "%s", detail);
    progress(ops, "failed", res->step, res->error);
    return -1;
}
