/* Magisk-compatible module framework (M3).
 *
 * Layout (matches Magisk so existing modules install unchanged):
 *   <root>/<id>/module.prop   metadata
 *   <root>/<id>/system/...    files to overlay where mounting is permitted
 *   <root>/<id>/service.sh    late_start script
 *   <root>/<id>/post-fs-data.sh
 *   <root>/<id>/disable       present while the module is disabled
 *   <root>/<id>/remove        present when removal is pending
 *
 * Nothing is mounted here: mounting needs a private mount namespace, which
 * stock firmware may deny (see docs/M1-environment-audit.md). The manager
 * reports that as unsupported instead of failing silently.
 */
#include "srm.h"

#include <ctype.h>
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>
#include <sys/stat.h>
#include <sys/wait.h>
#include <unistd.h>

static void set_err(char *err, size_t errlen, const char *msg) {
    if (err && errlen) snprintf(err, errlen, "%s", msg);
}

static int prop_metamodule_flag(const char *module_dir);
static void run_metauninstall_script(const char *meta_id, const char *script,
                                     const char *removed_id);

int srm_module_id_valid(const char *id) {
    if (!id || !*id) return 0;
    size_t n = strlen(id);
    if (n >= SRM_ID_MAX) return 0;
    if (!isalnum((unsigned char)id[0])) return 0;
    for (size_t i = 0; i < n; i++) {
        unsigned char c = (unsigned char)id[i];
        if (!(isalnum(c) || c == '.' || c == '_' || c == '-')) return 0;
    }
    if (strstr(id, "..")) return 0;
    return 1;
}

/* Trims a value: strips surrounding whitespace and one layer of quotes. */
static void trim_value(char *s) {
    while (*s == ' ' || *s == '\t') memmove(s, s + 1, strlen(s));
    size_t n = strlen(s);
    while (n && (s[n - 1] == '\n' || s[n - 1] == '\r' || s[n - 1] == ' ' ||
                 s[n - 1] == '\t'))
        s[--n] = 0;
    if (n >= 2 && s[0] == '"' && s[n - 1] == '"') {
        memmove(s, s + 1, n - 2);
        s[n - 2] = 0;
    }
}

int srm_module_prop_parse(const char *text, struct srm_module_prop *out) {
    if (!text || !out) return -1;
    memset(out, 0, sizeof(*out));
    const char *p = text;
    while (*p) {
        const char *nl = strchr(p, '\n');
        size_t len = nl ? (size_t)(nl - p) : strlen(p);
        if (len < sizeof(char) * SRM_MAX_LINE) {
            char line[SRM_MAX_LINE];
            size_t n = len < sizeof(line) - 1 ? len : sizeof(line) - 1;
            memcpy(line, p, n);
            line[n] = 0;
            char *eq = strchr(line, '=');
            if (eq) {
                *eq = 0;
                char *key = line;
                char *val = eq + 1;
                trim_value(key);
                trim_value(val);
                if (strcmp(key, "id") == 0)
                    snprintf(out->id, sizeof(out->id), "%s", val);
                else if (strcmp(key, "name") == 0)
                    snprintf(out->name, sizeof(out->name), "%s", val);
                else if (strcmp(key, "version") == 0)
                    snprintf(out->version, sizeof(out->version), "%s", val);
                else if (strcmp(key, "versionCode") == 0)
                    snprintf(out->version_code, sizeof(out->version_code), "%s", val);
                else if (strcmp(key, "author") == 0)
                    snprintf(out->author, sizeof(out->author), "%s", val);
                else if (strcmp(key, "description") == 0)
                    snprintf(out->description, sizeof(out->description), "%s", val);
                else if (strcmp(key, "webuiIcon") == 0)
                    snprintf(out->webui_icon, sizeof(out->webui_icon), "%s", val);
                else if (strcmp(key, "actionIcon") == 0)
                    snprintf(out->action_icon, sizeof(out->action_icon), "%s", val);
                else if (strcmp(key, "updateJson") == 0)
                    snprintf(out->update_json, sizeof(out->update_json), "%s", val);
            }
            memset(line, 0, sizeof(line));
        }
        if (!nl) break;
        p = nl + 1;
    }
    if (!srm_module_id_valid(out->id)) return -1;
    /* Magisk requires these too; an install without them cannot be described
     * in the manager and is rejected rather than half-accepted. */
    if (!out->name[0] || !out->version[0] || !out->version_code[0]) return -1;
    for (const char *c = out->version_code; *c; c++)
        if (!isdigit((unsigned char)*c)) return -1;
    return 0;
}

int srm_module_prop_read(const char *module_dir, struct srm_module_prop *out) {
    char path[SRM_PATH_MAX];
    snprintf(path, sizeof(path), "%s/module.prop", module_dir);
    char buf[SRM_MAX_LINE * 2];
    if (srm_read_file(path, buf, sizeof(buf)) != 0) return -1;
    return srm_module_prop_parse(buf, out);
}

static int copy_file(const char *src, const char *dst) {
    int in = open(src, O_RDONLY | O_CLOEXEC);
    if (in < 0) return -1;
    int out = open(dst, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0644);
    if (out < 0) { close(in); return -1; }
    char buf[8192];
    ssize_t n;
    int rc = 0;
    while ((n = read(in, buf, sizeof(buf))) > 0) {
        ssize_t off = 0;
        while (off < n) {
            ssize_t w = write(out, buf + off, (size_t)(n - off));
            if (w <= 0) { rc = -1; break; }
            off += w;
        }
        if (rc) break;
    }
    close(in);
    close(out);
    return rc;
}

static int copy_tree(const char *src, const char *dst, int depth) {
    if (depth > 16) return -1;
    struct stat st;
    if (lstat(src, &st) != 0) return -1;
    if (S_ISLNK(st.st_mode)) return 0; /* never follow module symlinks */
    if (S_ISDIR(st.st_mode)) {
        if (mkdir(dst, 0755) != 0 && errno != EEXIST) return -1;
        DIR *d = opendir(src);
        if (!d) return -1;
        struct dirent *e;
        int rc = 0;
        while ((e = readdir(d))) {
            if (strcmp(e->d_name, ".") == 0 || strcmp(e->d_name, "..") == 0) continue;
            char s[SRM_PATH_MAX], t[SRM_PATH_MAX];
            snprintf(s, sizeof(s), "%s/%s", src, e->d_name);
            snprintf(t, sizeof(t), "%s/%s", dst, e->d_name);
            if (copy_tree(s, t, depth + 1) != 0) { rc = -1; break; }
        }
        closedir(d);
        return rc;
    }
    if (S_ISREG(st.st_mode)) {
        if (copy_file(src, dst) != 0) return -1;
        chmod(dst, st.st_mode & 0777);
        return 0;
    }
    return 0;
}

static int rm_tree(const char *path, int depth) {
    if (depth > 16) return -1;
    struct stat st;
    if (lstat(path, &st) != 0) return errno == ENOENT ? 0 : -1;
    if (S_ISDIR(st.st_mode)) {
        DIR *d = opendir(path);
        if (d) {
            struct dirent *e;
            while ((e = readdir(d))) {
                if (!strcmp(e->d_name, ".") || !strcmp(e->d_name, "..")) continue;
                char p[SRM_PATH_MAX];
                snprintf(p, sizeof(p), "%s/%s", path, e->d_name);
                rm_tree(p, depth + 1);
            }
            closedir(d);
        }
        return rmdir(path);
    }
    return unlink(path);
}

/* Single-quote one argument for /system/bin/sh. */
static void shq(const char *in, char *out, size_t cap) {
    size_t o = 0;
    if (o + 2 < cap) out[o++] = '\'';
    for (const char *c = in; *c; c++) {
        if (*c == '\'') {
            if (o + 5 > cap) break;
            memcpy(out + o, "'\\''", 4);
            o += 4;
        } else {
            if (o + 2 > cap) break;
            out[o++] = *c;
        }
    }
    if (o + 1 < cap) out[o++] = '\'';
    out[o] = 0;
}

/* One metamodule may be installed at a time (KernelSU-Next): installing a
 * second id is refused, while an upgrade of the same id is allowed. Disabled
 * and remove-pending modules still count as installed for this rule. */
static int find_other_metamodule(const char *modules_root, const char *self_id,
                                 char *out, size_t outcap) {
    char ids[64][SRM_ID_MAX];
    int n = srm_module_list(modules_root, ids, 64);
    for (int i = 0; i < n; i++) {
        if (self_id && strcmp(ids[i], self_id) == 0) continue;
        char dir[SRM_PATH_MAX];
        snprintf(dir, sizeof(dir), "%s/%s", modules_root, ids[i]);
        struct stat st;
        if (stat(dir, &st) != 0 || !S_ISDIR(st.st_mode)) continue;
        if (srm_module_is_metamodule(dir)) {
            if (out && outcap) snprintf(out, outcap, "%s", ids[i]);
            return 1;
        }
    }
    return 0;
}

static int source_is_metamodule(const char *src_dir) {
    char script[SRM_PATH_MAX];
    snprintf(script, sizeof(script), "%s/metamount.sh", src_dir);
    struct stat st;
    if (lstat(script, &st) == 0 && S_ISREG(st.st_mode)) return 1;
    return prop_metamodule_flag(src_dir);
}

static int check_single_metamodule(const char *modules_root, const char *src_dir,
                                   const char *id, char *err, size_t errlen) {
    if (!source_is_metamodule(src_dir)) return 0;
    char other[SRM_ID_MAX] = {0};
    if (!find_other_metamodule(modules_root, id, other, sizeof(other))) return 0;
    char msg[160];
    snprintf(msg, sizeof(msg), "another metamodule is installed: %s", other);
    set_err(err, errlen, msg);
    return -1;
}

/* PhantomSU install metadata lives beside <modules> in <db>/module_meta, never
 * inside a module directory: signed modules such as LSPosed verify their file
 * list and reject extra files. */
static int module_meta_root(const char *modules_root, char *out, size_t cap) {
    if (!out || cap == 0) return -1;
    char base[SRM_PATH_MAX];
    snprintf(base, sizeof(base), "%s", modules_root ? modules_root : "");
    size_t n = strlen(base);
    while (n > 1 && base[n - 1] == '/') base[--n] = 0;
    char *slash = strrchr(base, '/');
    int w;
    if (slash) {
        *slash = 0;
        if (base[0] == 0) snprintf(base, sizeof(base), "/");
        w = snprintf(out, cap, "%s/module_meta", base);
    } else {
        w = snprintf(out, cap, "module_meta");
    }
    return w >= 0 && (size_t)w < cap ? 0 : -1;
}

int srm_module_install_script(const char *modules_root, const char *src_dir,
                              const char *installer, char *cmd, size_t cap,
                              char *err, size_t errlen) {
    struct srm_module_prop prop;
    if (srm_module_prop_read(src_dir, &prop) != 0) {
        set_err(err, errlen, "module.prop missing or invalid");
        return -1;
    }
    if (!srm_module_id_valid(prop.id)) {
        set_err(err, errlen, "invalid module id");
        return -1;
    }
    if (check_single_metamodule(modules_root, src_dir, prop.id, err, errlen) != 0)
        return -1;
    char dest[SRM_PATH_MAX], staging[SRM_PATH_MAX];
    snprintf(dest, sizeof(dest), "%s/%s", modules_root, prop.id);
    struct srm_module_prop existing;
    if (srm_module_prop_read(dest, &existing) == 0) {
        long have = strtol(existing.version_code, NULL, 10);
        long want = strtol(prop.version_code, NULL, 10);
        if (want < have) {
            set_err(err, errlen, "module already installed (downgrade refused)");
            return -1;
        }
    }
    snprintf(staging, sizeof(staging), "%s/.staging-%s", modules_root, prop.id);
    char meta_root[SRM_PATH_MAX], meta_dir[SRM_PATH_MAX], marker[SRM_PATH_MAX];
    if (module_meta_root(modules_root, meta_root, sizeof(meta_root)) != 0) {
        set_err(err, errlen, "module metadata path too long");
        return -1;
    }
    snprintf(meta_dir, sizeof(meta_dir), "%s/%s", meta_root, prop.id);
    snprintf(marker, sizeof(marker), "%s/srm_install.txt", meta_dir);
    char qs[SRM_PATH_MAX * 2], qd[SRM_PATH_MAX * 2], qt[SRM_PATH_MAX * 2], qi[SRM_PKG_MAX * 2];
    char qm[SRM_PATH_MAX * 2], qmark[SRM_PATH_MAX * 2];
    shq(src_dir, qs, sizeof(qs));
    shq(dest, qd, sizeof(qd));
    shq(staging, qt, sizeof(qt));
    shq(installer ? installer : "unknown", qi, sizeof(qi));
    shq(meta_dir, qm, sizeof(qm));
    shq(marker, qmark, sizeof(qmark));
    /* cp -a would try to chown the copies and CAP_CHOWN is refused on this
     * firmware (measured), so the tree is copied with cp -R and modes are set
     * explicitly. Each step keeps its own rc and prints it with the uid and
     * CapEff of the process that ran it. */
    int n = snprintf(cmd, cap,
        "st=0; "
        "echo \"STEP begin uid=$(id -u) cap=$(grep CapEff /proc/self/status) ctx=$(cat /proc/self/attr/current)\"; "
        "rm -rf %s; c=$?; [ $c -eq 0 ] || st=1; echo \"STEP rm_staging rc=$c uid=$(id -u)\"; "
        "mkdir -p %s; c=$?; [ $c -eq 0 ] || st=1; echo \"STEP mkdir_staging rc=$c uid=$(id -u)\"; "
        "( cd %s && cp -R . %s ); c=$?; [ $c -eq 0 ] || st=1; "
        "echo \"STEP copy rc=$c uid=$(id -u) cap=$(grep CapEff /proc/self/status)\"; "
        "chmod -R u+rwX,go+rX %s; c=$?; [ $c -eq 0 ] || st=1; echo \"STEP chmod rc=$c uid=$(id -u)\"; "
        "mkdir -p %s; c=$?; [ $c -eq 0 ] || st=1; echo \"STEP meta_dir rc=$c\"; "
        "printf 'installer=%%s\\n' %s > %s; c=$?; [ $c -eq 0 ] || st=1; "
        "echo \"STEP marker rc=$c\"; "
        "chmod 0644 %s; c=$?; [ $c -eq 0 ] || st=1; echo \"STEP marker_chmod rc=$c\"; "
        "rm -rf %s; c=$?; [ $c -eq 0 ] || st=1; echo \"STEP rm_dest rc=$c uid=$(id -u)\"; "
        "mv %s %s; c=$?; [ $c -eq 0 ] || st=1; "
        "echo \"STEP rename rc=$c uid=$(id -u) cap=$(grep CapEff /proc/self/status)\"; "
        "[ -f %s/module.prop ] || st=1; ls -ld %s 2>&1; "
        "echo \"STEP done st=$st\"; exit $st",
        qt, qt, qs, qt, qt, qm, qi, qmark, qmark, qd, qt, qd, qd, qd);
    if (n < 0 || (size_t)n >= cap) {
        set_err(err, errlen, "install command too long");
        return -1;
    }
    return 0;
}

/* In-process fallback. srmd calls this only when no root executor is
 * configured (the unprivileged host test suite); the device path is the script
 * built by srm_module_install_script above, and both share the same validation,
 * staging name, marker text and modes. */
int srm_module_install(const char *modules_root, const char *src_dir,
                       const char *installer, char *err, size_t errlen) {
    struct srm_module_prop prop;
    if (srm_module_prop_read(src_dir, &prop) != 0) {
        set_err(err, errlen, "module.prop missing or invalid");
        return -1;
    }
    if (!srm_module_id_valid(prop.id)) {
        set_err(err, errlen, "invalid module id");
        return -1;
    }
    if (check_single_metamodule(modules_root, src_dir, prop.id, err, errlen) != 0)
        return -1;
    char dest[SRM_PATH_MAX], staging[SRM_PATH_MAX];
    snprintf(dest, sizeof(dest), "%s/%s", modules_root, prop.id);
    /* A second install of the same id is an upgrade only if it does not go
     * backwards in versionCode; equal or higher replaces the tree. */
    struct srm_module_prop existing;
    if (srm_module_prop_read(dest, &existing) == 0) {
        long have = strtol(existing.version_code, NULL, 10);
        long want = strtol(prop.version_code, NULL, 10);
        if (want < have) {
            set_err(err, errlen, "module already installed (downgrade refused)");
            return -1;
        }
    }
    snprintf(staging, sizeof(staging), "%s/.staging-%s", modules_root, prop.id);
    (void)rm_tree(staging, 0);
    if (copy_tree(src_dir, staging, 0) != 0) {
        set_err(err, errlen, "copy failed");
        return -1;
    }
    char meta_root[SRM_PATH_MAX], meta_dir[SRM_PATH_MAX], marker[SRM_PATH_MAX];
    if (module_meta_root(modules_root, meta_root, sizeof(meta_root)) != 0) {
        set_err(err, errlen, "module metadata path too long");
        (void)rm_tree(staging, 0);
        return -1;
    }
    snprintf(meta_dir, sizeof(meta_dir), "%s/%s", meta_root, prop.id);
    if (mkdir(meta_root, 0755) != 0 && errno != EEXIST) {
        set_err(err, errlen, "cannot create module metadata directory");
        (void)rm_tree(staging, 0);
        return -1;
    }
    if (mkdir(meta_dir, 0755) != 0 && errno != EEXIST) {
        set_err(err, errlen, "cannot create module metadata directory");
        (void)rm_tree(staging, 0);
        return -1;
    }
    snprintf(marker, sizeof(marker), "%s/srm_install.txt", meta_dir);
    char text[SRM_PKG_MAX + 64];
    int n = snprintf(text, sizeof(text), "installer=%s\n", installer ? installer : "unknown");
    if (srm_write_file_0600(marker, text, (size_t)n) != 0) {
        set_err(err, errlen, "cannot write install marker");
        (void)rm_tree(staging, 0);
        return -1;
    }
    chmod(marker, 0644);
    (void)rm_tree(dest, 0);
    if (rename(staging, dest) != 0) {
        set_err(err, errlen, "activate failed");
        return -1;
    }
    return 0;
}

/* KernelSU runs uninstall.sh before a module tree is removed. The host fallback
 * has no root child, so it runs the same script with the same late-load
 * environment in-process. */
static void run_uninstall_script(const char *module_dir, const char *id) {
    char script[SRM_PATH_MAX];
    snprintf(script, sizeof(script), "%s/uninstall.sh", module_dir);
    if (access(script, R_OK) != 0) return;
    pid_t pid = fork();
    if (pid == 0) {
        if (chdir(module_dir) != 0) _exit(127);
        setenv("KSU", "true", 1);
        setenv("KSU_LATE_LOAD", "1", 1);
        setenv("KSU_RUNTIME_MODE", "late-load", 1);
        setenv("KSU_MODULE", id, 1);
        setenv("MODPATH", module_dir, 1);
        setenv("KSU_VER", "3.3.1", 1);
        setenv("KSU_VER_CODE", "33000", 1);
        setenv("KSU_KERNEL_VER_CODE", "33000", 1);
        setenv("KSU_UAPI_VER", "2", 1);
        setenv("ASH_STANDALONE", "1", 1);
        execl("/system/bin/sh", "sh", script, (char *)NULL);
        execl("/bin/sh", "sh", script, (char *)NULL);
        _exit(127);
    }
    if (pid > 0) {
        int st = 0;
        while (waitpid(pid, &st, 0) < 0 && errno == EINTR) {}
    }
}

/* KernelSU-Next metauninstall.sh: the active metamodule gets MODULE_ID=<id>
 * and KSU_MODULE=<metamodule id>, runs with its own directory as cwd, and a
 * failed hook is best-effort (the module removal still continues). */
static void run_metauninstall_script(const char *meta_id, const char *script,
                                     const char *removed_id) {
    if (!meta_id || !script || !removed_id || access(script, R_OK) != 0) return;
    char dir[SRM_PATH_MAX];
    snprintf(dir, sizeof(dir), "%s", script);
    char *slash = strrchr(dir, '/');
    if (slash) *slash = 0;
    else snprintf(dir, sizeof(dir), ".");
    pid_t pid = fork();
    if (pid == 0) {
        if (chdir(dir) != 0) _exit(127);
        setenv("KSU", "true", 1);
        setenv("KSU_LATE_LOAD", "1", 1);
        setenv("KSU_RUNTIME_MODE", "late-load", 1);
        setenv("KSU_MODULE", meta_id, 1);
        setenv("MODULE_ID", removed_id, 1);
        setenv("MODPATH", dir, 1);
        setenv("KSU_VER", "3.3.1", 1);
        setenv("KSU_VER_CODE", "33000", 1);
        setenv("KSU_KERNEL_VER_CODE", "33000", 1);
        setenv("KSU_UAPI_VER", "2", 1);
        setenv("ASH_STANDALONE", "1", 1);
        execl("/system/bin/sh", "sh", script, (char *)NULL);
        execl("/bin/sh", "sh", script, (char *)NULL);
        _exit(127);
    }
    if (pid > 0) {
        int st = 0;
        while (waitpid(pid, &st, 0) < 0 && errno == EINTR) {}
    }
}

int srm_module_remove(const char *modules_root, const char *id, int immediate,
                      char *err, size_t errlen) {
    if (!srm_module_id_valid(id)) {
        set_err(err, errlen, "invalid module id");
        return -1;
    }
    char dir[SRM_PATH_MAX], flag[SRM_PATH_MAX];
    snprintf(dir, sizeof(dir), "%s/%s", modules_root, id);
    if (access(dir, F_OK) != 0) {
        set_err(err, errlen, "module not installed");
        return -1;
    }
    if (!immediate) {
        /* Magisk semantics: removal completes on the next boot. */
        snprintf(flag, sizeof(flag), "%s/remove", dir);
        if (srm_write_file_0600(flag, "", 0) != 0) {
            set_err(err, errlen, "cannot mark for removal");
            return -1;
        }
        chmod(flag, 0644);
        return 0;
    }
    char meta_id[SRM_ID_MAX] = {0}, meta_script[SRM_PATH_MAX] = {0};
    if (srm_module_removal_hook(modules_root, id, meta_id, sizeof(meta_id),
                                meta_script, sizeof(meta_script)) == 1)
        run_metauninstall_script(meta_id, meta_script, id);
    run_uninstall_script(dir, id);
    char cfg_root[SRM_PATH_MAX], cfg_dir[SRM_PATH_MAX];
    if (srm_module_config_root(modules_root, cfg_root, sizeof(cfg_root)) == 0) {
        snprintf(cfg_dir, sizeof(cfg_dir), "%s/%s", cfg_root, id);
        (void)rm_tree(cfg_dir, 0);
    }
    if (rm_tree(dir, 0) != 0) {
        set_err(err, errlen, "remove failed");
        return -1;
    }
    return 0;
}

/* KernelSU-Next `module restore`: undo a deferred uninstall by removing the
 * `remove` marker before the next daemon start sweeps it. */
int srm_module_restore(const char *modules_root, const char *id,
                       char *err, size_t errlen) {
    if (!srm_module_id_valid(id)) {
        set_err(err, errlen, "invalid module id");
        return -1;
    }
    char dir[SRM_PATH_MAX], flag[SRM_PATH_MAX];
    snprintf(dir, sizeof(dir), "%s/%s", modules_root, id);
    if (access(dir, F_OK) != 0) {
        set_err(err, errlen, "module not installed");
        return -1;
    }
    snprintf(flag, sizeof(flag), "%s/remove", dir);
    if (unlink(flag) != 0) {
        if (errno == ENOENT) {
            set_err(err, errlen, "module is not pending removal");
            return -1;
        }
        set_err(err, errlen, "restore failed");
        return -1;
    }
    return 0;
}

int srm_module_enable(const char *modules_root, const char *id, int enable,
                      char *err, size_t errlen) {
    if (!srm_module_id_valid(id)) {
        set_err(err, errlen, "invalid module id");
        return -1;
    }
    char flag[SRM_PATH_MAX];
    snprintf(flag, sizeof(flag), "%s/%s/disable", modules_root, id);
    if (enable) {
        if (unlink(flag) != 0 && errno != ENOENT) {
            set_err(err, errlen, "enable failed");
            return -1;
        }
        return 0;
    }
    if (srm_write_file_0600(flag, "", 0) != 0) {
        set_err(err, errlen, "disable failed");
        return -1;
    }
    chmod(flag, 0644);
    return 0;
}

/* Completes a removal that was requested with Magisk's deferred semantics
 * (`module-remove` without "now"): the flag is written while a session may still
 * hold the module view, so the tree goes away when the service next starts.
 * Returns the number removed, or -1 if the registry cannot be listed. */
int srm_module_apply_pending_removals(const char *modules_root, char *detail,
                                      size_t detail_len) {
    char ids[64][SRM_ID_MAX];
    int n = srm_module_list(modules_root, ids, 64);
    if (n < 0) {
        if (detail && detail_len) snprintf(detail, detail_len, "list_failed");
        return -1;
    }
    int removed = 0;
    for (int i = 0; i < n; i++) {
        char dir[SRM_PATH_MAX], flag[SRM_PATH_MAX];
        snprintf(dir, sizeof(dir), "%s/%s", modules_root, ids[i]);
        snprintf(flag, sizeof(flag), "%s/remove", dir);
        if (access(flag, F_OK) != 0) continue;
        char meta_id[SRM_ID_MAX] = {0}, meta_script[SRM_PATH_MAX] = {0};
        if (srm_module_removal_hook(modules_root, ids[i], meta_id, sizeof(meta_id),
                                    meta_script, sizeof(meta_script)) == 1)
            run_metauninstall_script(meta_id, meta_script, ids[i]);
        run_uninstall_script(dir, ids[i]);
        char cfg_root[SRM_PATH_MAX], cfg_dir[SRM_PATH_MAX];
        if (srm_module_config_root(modules_root, cfg_root, sizeof(cfg_root)) == 0) {
            snprintf(cfg_dir, sizeof(cfg_dir), "%s/%s", cfg_root, ids[i]);
            (void)rm_tree(cfg_dir, 0);
        }
        if (rm_tree(dir, 0) == 0) removed++;
    }
    if (detail && detail_len) snprintf(detail, detail_len, "removed=%d", removed);
    return removed;
}

int srm_module_list(const char *modules_root, char ids[][SRM_ID_MAX], size_t max) {
    DIR *d = opendir(modules_root);
    if (!d) return -1;
    struct dirent *e;
    int n = 0;
    while ((e = readdir(d))) {
        if (strcmp(e->d_name, ".") == 0 || strcmp(e->d_name, "..") == 0) continue;
        if (e->d_name[0] == '.') continue; /* staging dirs */
        if (!srm_module_id_valid(e->d_name)) continue;
        if ((size_t)n >= max) break;
        snprintf(ids[n], SRM_ID_MAX, "%s", e->d_name);
        n++;
    }
    closedir(d);
    /* Stable order: metamodule selection and module lists must not depend on
     * readdir order. */
    for (int i = 1; i < n; i++) {
        char tmp[SRM_ID_MAX];
        snprintf(tmp, sizeof(tmp), "%s", ids[i]);
        int j = i - 1;
        while (j >= 0 && strcmp(ids[j], tmp) > 0) {
            snprintf(ids[j + 1], SRM_ID_MAX, "%s", ids[j]);
            j--;
        }
        snprintf(ids[j + 1], SRM_ID_MAX, "%s", tmp);
    }
    return n;
}

/* ---- metamodule / action / webroot helpers ------------------------------- */
static int path_is_regular(const char *path) {
    struct stat st;
    return lstat(path, &st) == 0 && S_ISREG(st.st_mode);
}

static int prop_metamodule_flag(const char *module_dir) {
    char path[SRM_PATH_MAX];
    snprintf(path, sizeof(path), "%s/module.prop", module_dir);
    char buf[SRM_MAX_LINE * 2];
    if (srm_read_file(path, buf, sizeof(buf)) != 0) return 0;
    char *line = buf;
    while (line && *line) {
        char *nl = strchr(line, '\n');
        if (nl) *nl = 0;
        char *p = line;
        while (*p == ' ' || *p == '\t') p++;
        if (!strncmp(p, "metamodule", 10)) {
            char *q = p + 10;
            while (*q == ' ' || *q == '\t') q++;
            if (*q == '=') {
                q++;
                while (*q == ' ' || *q == '\t') q++;
                char *v = q;
                size_t n = strlen(v);
                while (n && (v[n - 1] == ' ' || v[n - 1] == '\t' ||
                             v[n - 1] == '\r' || v[n - 1] == '"'))
                    v[--n] = 0;
                if (*v == '"') { v++; n = strlen(v); }
                if (n && (strcmp(v, "1") == 0 || strcasecmp(v, "true") == 0)) return 1;
            }
        }
        if (!nl) break;
        line = nl + 1;
    }
    return 0;
}

int srm_module_is_metamodule(const char *module_dir) {
    if (!module_dir) return 0;
    char script[SRM_PATH_MAX];
    snprintf(script, sizeof(script), "%s/metamount.sh", module_dir);
    if (path_is_regular(script)) return 1;
    return prop_metamodule_flag(module_dir);
}

int srm_module_find_metamodule(const char *modules_root, char *id, size_t idlen) {
    if (id && idlen) id[0] = 0;
    char ids[64][SRM_ID_MAX];
    int n = srm_module_list(modules_root, ids, 64);
    if (n <= 0) return -1;
    for (int i = 0; i < n; i++) {
        char dir[SRM_PATH_MAX], flag[SRM_PATH_MAX];
        snprintf(dir, sizeof(dir), "%s/%s", modules_root, ids[i]);
        snprintf(flag, sizeof(flag), "%s/disable", dir);
        if (access(flag, F_OK) == 0) continue;
        snprintf(flag, sizeof(flag), "%s/remove", dir);
        if (access(flag, F_OK) == 0) continue;
        if (!srm_module_is_metamodule(dir)) continue;
        if (id && idlen) snprintf(id, idlen, "%s", ids[i]);
        return 0;
    }
    return -1;
}

int srm_module_webui_icon_path(const char *module_dir, const char *rel,
                               char *out, size_t outcap) {
    if (out && outcap) out[0] = 0;
    if (!module_dir || !rel || !out || outcap == 0) return -1;
    while (*rel == ' ' || *rel == '\t') rel++;
    size_t n = strlen(rel);
    while (n && (rel[n - 1] == ' ' || rel[n - 1] == '\t' ||
                 rel[n - 1] == '\r' || rel[n - 1] == '\n'))
        n--;
    if (n == 0 || rel[0] == '/') return -1;
    for (size_t i = 0; i < n; i++) {
        unsigned char c = (unsigned char)rel[i];
        if (c < 0x20) return -1;
        if (rel[i] == '.' && i + 1 < n && rel[i + 1] == '.') {
            int at_start = (i == 0 || rel[i - 1] == '/');
            int at_end = (i + 2 == n || rel[i + 2] == '/');
            if (at_start && at_end) return -1;
        }
    }
    char path[SRM_PATH_MAX];
    int m = snprintf(path, sizeof(path), "%s/%.*s", module_dir, (int)n, rel);
    if (m < 0 || (size_t)m >= sizeof(path)) return -1;
    struct stat st;
    if (lstat(path, &st) != 0 || !S_ISREG(st.st_mode)) return -1;
    snprintf(out, outcap, "%s", path);
    return 0;
}

int srm_module_config_root(const char *modules_root, char *out, size_t cap) {
    if (!out || cap == 0) return -1;
    const char *env = getenv("SRM_MODULE_CONFIG_DIR");
    if (env && *env) {
        snprintf(out, cap, "%s", env);
        return 0;
    }
    env = getenv("SRM_DB");
    if (env && *env) {
        snprintf(out, cap, "%s/module_configs", env);
        return 0;
    }
    char base[SRM_PATH_MAX];
    snprintf(base, sizeof(base), "%s", modules_root ? modules_root : "");
    size_t n = strlen(base);
    while (n > 1 && base[n - 1] == '/') base[--n] = 0;
    char *slash = strrchr(base, '/');
    if (slash) {
        *slash = 0;
        if (base[0] == 0) snprintf(base, sizeof(base), "/");
        snprintf(out, cap, "%s/module_configs", base);
    } else {
        snprintf(out, cap, "module_configs");
    }
    return 0;
}

int srm_module_removal_hook(const char *modules_root, const char *id,
                            char *meta_id, size_t meta_id_cap,
                            char *script, size_t script_cap) {
    if (meta_id && meta_id_cap) meta_id[0] = 0;
    if (script && script_cap) script[0] = 0;
    if (!modules_root || !id) return 0;
    char dir[SRM_PATH_MAX];
    snprintf(dir, sizeof(dir), "%s/%s", modules_root, id);
    if (!srm_module_id_valid(id)) return 0;
    if (srm_module_is_metamodule(dir)) return 0; /* the metamodule itself */
    char ids[64][SRM_ID_MAX];
    int n = srm_module_list(modules_root, ids, 64);
    for (int i = 0; i < n; i++) {
        if (strcmp(ids[i], id) == 0) continue;
        char mdir[SRM_PATH_MAX], disable[SRM_PATH_MAX], s[SRM_PATH_MAX];
        snprintf(mdir, sizeof(mdir), "%s/%s", modules_root, ids[i]);
        snprintf(disable, sizeof(disable), "%s/disable", mdir);
        if (access(disable, F_OK) == 0) continue;
        if (!srm_module_is_metamodule(mdir)) continue;
        snprintf(s, sizeof(s), "%s/metauninstall.sh", mdir);
        struct stat st;
        if (lstat(s, &st) != 0 || !S_ISREG(st.st_mode)) continue;
        if (meta_id && meta_id_cap) snprintf(meta_id, meta_id_cap, "%s", ids[i]);
        if (script && script_cap) snprintf(script, script_cap, "%s", s);
        return 1;
    }
    return 0;
}

static int module_metrics_walk(const char *path, int depth, long long *total,
                               long long *latest, int *entries) {
    DIR *d = opendir(path);
    if (!d) return -1;
    struct dirent *e;
    while ((e = readdir(d))) {
        if (!strcmp(e->d_name, ".") || !strcmp(e->d_name, "..")) continue;
        if (++*entries > 20000) break;
        char child[SRM_PATH_MAX];
        int n = snprintf(child, sizeof(child), "%s/%s", path, e->d_name);
        if (n < 0 || (size_t)n >= sizeof(child)) continue;
        struct stat st;
        if (lstat(child, &st) != 0) continue;
        if (S_ISDIR(st.st_mode)) {
            if (depth < 16) (void)module_metrics_walk(child, depth + 1, total, latest, entries);
        } else if (S_ISREG(st.st_mode)) {
            if (st.st_size > 0) {
                if (*total > LLONG_MAX - st.st_size) *total = LLONG_MAX;
                else *total += (long long)st.st_size;
            }
            if ((long long)st.st_mtime > *latest) *latest = (long long)st.st_mtime;
        }
    }
    closedir(d);
    return 0;
}

int srm_module_dir_metrics(const char *module_dir, long long *size_out, long long *mtime_out) {
    if (size_out) *size_out = 0;
    if (mtime_out) *mtime_out = 0;
    if (!module_dir) return -1;
    struct stat st;
    if (lstat(module_dir, &st) != 0 || !S_ISDIR(st.st_mode)) return -1;
    long long total = 0, latest = 0;
    int entries = 0;
    if (module_metrics_walk(module_dir, 0, &total, &latest, &entries) != 0) return -1;
    if (size_out) *size_out = total;
    if (mtime_out) *mtime_out = latest;
    return 0;
}

int srm_module_has_action(const char *module_dir) {
    if (!module_dir) return 0;
    char script[SRM_PATH_MAX];
    snprintf(script, sizeof(script), "%s/action.sh", module_dir);
    return path_is_regular(script);
}

int srm_module_has_webroot(const char *module_dir) {
    if (!module_dir) return 0;
    /* KernelSU-Next exposes a module WebUI only when webroot/index.html is a
     * regular file: a bare webroot/ directory has no page to open. */
    char index[SRM_PATH_MAX];
    snprintf(index, sizeof(index), "%s/webroot/index.html", module_dir);
    return path_is_regular(index);
}

int srm_module_has_zygisk(const char *module_dir) {
    if (!module_dir) return 0;
    char p[SRM_PATH_MAX];
    struct stat st;
    /* Zygisk Next has no late-load.sh: its post-fs-data.sh starts
     * bin/zygiskd daemon and the module root carries machikado/mazoku
     * integrity files. It is a supported provider adapter, not a legacy
     * post-fs-data-only module. */
    snprintf(p, sizeof(p), "%s/machikado", module_dir);
    if (lstat(p, &st) == 0 && S_ISREG(st.st_mode)) {
        snprintf(p, sizeof(p), "%s/post-fs-data.sh", module_dir);
        int post_ok = lstat(p, &st) == 0 && S_ISREG(st.st_mode);
        snprintf(p, sizeof(p), "%s/bin/zygiskd64", module_dir);
        int bin64_ok = lstat(p, &st) == 0 && S_ISREG(st.st_mode);
        if (!bin64_ok) {
            snprintf(p, sizeof(p), "%s/bin/zygiskd", module_dir);
            bin64_ok = stat(p, &st) == 0 && S_ISREG(st.st_mode);
        }
        if (post_ok && bin64_ok) return 1;
    }
    /* Late-load Zygisk provider: ships a late-load.sh that execs a
     * zygisk-ptrace64 binary (and/or lib64/). Userspace-only; no kernel hook. */
    snprintf(p, sizeof(p), "%s/late-load.sh", module_dir);
    if (lstat(p, &st) != 0 || !S_ISREG(st.st_mode)) return 0;
    snprintf(p, sizeof(p), "%s/bin/zygisk-ptrace64", module_dir);
    if (lstat(p, &st) == 0 && S_ISREG(st.st_mode)) return 1;
    snprintf(p, sizeof(p), "%s/lib64", module_dir);
    DIR *d = opendir(p);
    if (d) {
        struct dirent *e;
        while ((e = readdir(d))) {
            if (e->d_name[0] == '.') continue;
            closedir(d);
            return 1;
        }
        closedir(d);
    }
    return 0;
}

int srm_module_has_zygisk_legacy(const char *module_dir) {
    if (!module_dir) return 0;
    if (srm_module_has_zygisk(module_dir)) return 0;
    /* ReZygisk-style provider that only ships post-fs-data.sh: not started in
     * late-load mode (KernelSU-Next parity), reported as incompatible/skipped.
     * Require a provider payload marker as well, so an ordinary module that
     * merely has a post-fs-data.sh script is not reported as a Zygisk provider. */
    char p[SRM_PATH_MAX];
    snprintf(p, sizeof(p), "%s/late-load.sh", module_dir);
    struct stat st;
    if (lstat(p, &st) == 0 && S_ISREG(st.st_mode)) return 0;
    snprintf(p, sizeof(p), "%s/post-fs-data.sh", module_dir);
    if (lstat(p, &st) != 0 || !S_ISREG(st.st_mode)) return 0;
    static const char *const markers[] = {
        "bin/zygiskd", "bin/zygiskd64", "bin/zygiskd32",
        "bin/zygisk-ptrace64", "bin/zygisk-ptrace32", "lib64", "lib", NULL
    };
    for (int i = 0; markers[i]; i++) {
        snprintf(p, sizeof(p), "%s/%s", module_dir, markers[i]);
        if (lstat(p, &st) == 0) return 1;
    }
    return 0;
}

/* Aliases for compatibility with alternate naming. */
int srm_module_is_zygisk_provider(const char *module_dir) { return srm_module_has_zygisk(module_dir); }
int srm_module_is_zygisk_legacy(const char *module_dir) { return srm_module_has_zygisk_legacy(module_dir); }

int srm_module_zygisk_provider_count(const char *modules_root) {
    if (!modules_root) return 0;
    char ids[64][SRM_ID_MAX];
    int n = srm_module_list(modules_root, ids, 64);
    if (n <= 0) return 0;
    int c = 0;
    for (int i = 0; i < n; i++) {
        char dir[SRM_PATH_MAX], flag[SRM_PATH_MAX];
        snprintf(dir, sizeof(dir), "%s/%s", modules_root, ids[i]);
        snprintf(flag, sizeof(flag), "%s/disable", dir);
        if (access(flag, F_OK) == 0) continue;
        snprintf(flag, sizeof(flag), "%s/remove", dir);
        if (access(flag, F_OK) == 0) continue;
        if (srm_module_has_zygisk(dir)) c++;
    }
    return c;
}

int srm_module_zygisk_legacy_count(const char *modules_root) {
    if (!modules_root) return 0;
    char ids[64][SRM_ID_MAX];
    int n = srm_module_list(modules_root, ids, 64);
    if (n <= 0) return 0;
    int c = 0;
    for (int i = 0; i < n; i++) {
        char dir[SRM_PATH_MAX], flag[SRM_PATH_MAX];
        snprintf(dir, sizeof(dir), "%s/%s", modules_root, ids[i]);
        snprintf(flag, sizeof(flag), "%s/disable", dir);
        if (access(flag, F_OK) == 0) continue;
        snprintf(flag, sizeof(flag), "%s/remove", dir);
        if (access(flag, F_OK) == 0) continue;
        if (srm_module_has_zygisk_legacy(dir)) c++;
    }
    return c;
}

int srm_module_zygisk_conflict(const char *modules_root) {
    return srm_module_zygisk_provider_count(modules_root) > 1;
}

/* Userspace-only zygote injection verification: count libzygisk.so mappings in
 * /proc/<pid>/maps. Returns -1 when the maps cannot be read. */
int srm_zygote_libzygisk_count(pid_t pid) {
    if (pid <= 0) return -1;
    char path[64];
    snprintf(path, sizeof(path), "/proc/%d/maps", (int)pid);
    FILE *f = fopen(path, "r");
    if (!f) return -1;
    char line[512];
    int c = 0;
    while (fgets(line, sizeof(line), f)) {
        if (strstr(line, "libzygisk")) c++;
    }
    fclose(f);
    return c;
}

int srm_module_action_run(const char *modules_root, const char *id,
                          char *out, size_t outcap, char *err, size_t errlen) {
    if (out && outcap) out[0] = 0;
    if (!srm_module_id_valid(id)) {
        set_err(err, errlen, "invalid module id");
        return -1;
    }
    char dir[SRM_PATH_MAX];
    snprintf(dir, sizeof(dir), "%s/%s", modules_root, id);
    struct stat st;
    if (stat(dir, &st) != 0 || !S_ISDIR(st.st_mode)) {
        set_err(err, errlen, "module not installed");
        return -1;
    }
    char flag[SRM_PATH_MAX];
    snprintf(flag, sizeof(flag), "%s/disable", dir);
    if (access(flag, F_OK) == 0) {
        set_err(err, errlen, "module is disabled");
        return -1;
    }
    snprintf(flag, sizeof(flag), "%s/remove", dir);
    if (access(flag, F_OK) == 0) {
        set_err(err, errlen, "module is pending removal");
        return -1;
    }
    if (!srm_module_has_action(dir)) {
        set_err(err, errlen, "module has no action.sh");
        return -1;
    }
    char script[SRM_PATH_MAX];
    snprintf(script, sizeof(script), "%s/action.sh", dir);
    int pfd[2];
    if (pipe(pfd) != 0) {
        set_err(err, errlen, "pipe failed");
        return -1;
    }
    pid_t pid = fork();
    if (pid < 0) {
        close(pfd[0]); close(pfd[1]);
        set_err(err, errlen, "fork failed");
        return -1;
    }
    if (pid == 0) {
        close(pfd[0]);
        dup2(pfd[1], 1);
        dup2(pfd[1], 2);
        close(pfd[1]);
        if (chdir(dir) != 0) _exit(127);
        setenv("KSU", "true", 1);
        setenv("KSU_LATE_LOAD", "1", 1);
        setenv("KSU_RUNTIME_MODE", "late-load", 1);
        setenv("KSU_MODULE", id, 1);
        setenv("MODPATH", dir, 1);
        setenv("KSU_VER", "3.3.1", 1);
        setenv("KSU_VER_CODE", "33000", 1);
        setenv("KSU_KERNEL_VER_CODE", "33000", 1);
        setenv("KSU_UAPI_VER", "2", 1);
        setenv("ASH_STANDALONE", "1", 1);
        execl("/system/bin/sh", "sh", script, (char *)NULL);
        execl("/bin/sh", "sh", script, (char *)NULL);
        _exit(127);
    }
    close(pfd[1]);
    size_t off = 0;
    for (;;) {
        char buf[512];
        ssize_t n = read(pfd[0], buf, sizeof(buf));
        if (n > 0) {
            if (out && off + 1 < outcap) {
                size_t copy = (size_t)n;
                if (copy > outcap - 1 - off) copy = outcap - 1 - off;
                memcpy(out + off, buf, copy);
                off += copy;
                out[off] = 0;
            }
        } else if (n == 0) break;
        else if (errno != EINTR) break;
    }
    close(pfd[0]);
    int wst = 0;
    while (waitpid(pid, &wst, 0) < 0 && errno == EINTR) {}
    return WIFEXITED(wst) ? WEXITSTATUS(wst) : -1;
}

static int path_component_ok(const char *s, size_t n) {
    if (n == 0 || n > 127) return 0;
    if (n == 1 && s[0] == '.') return 0;
    if (n == 2 && s[0] == '.' && s[1] == '.') return 0;
    for (size_t i = 0; i < n; i++)
        if ((unsigned char)s[i] < 0x20 || s[i] == '\\') return 0;
    return 1;
}

int srm_module_webroot_stage(const char *modules_root, const char *id,
                             const char *rel, const char *dbroot,
                             char *staged, size_t stagedcap, size_t *out_size,
                             char *err, size_t errlen) {
    if (staged && stagedcap) staged[0] = 0;
    if (out_size) *out_size = 0;
    if (!srm_module_id_valid(id)) {
        set_err(err, errlen, "invalid module id");
        return -1;
    }
    char dir[SRM_PATH_MAX], wroot[SRM_PATH_MAX];
    snprintf(dir, sizeof(dir), "%s/%s", modules_root, id);
    struct stat st;
    if (stat(dir, &st) != 0 || !S_ISDIR(st.st_mode)) {
        set_err(err, errlen, "module not installed");
        return -1;
    }
    char flag[SRM_PATH_MAX];
    snprintf(flag, sizeof(flag), "%s/disable", dir);
    if (access(flag, F_OK) == 0) {
        set_err(err, errlen, "module is disabled");
        return -1;
    }
    snprintf(flag, sizeof(flag), "%s/remove", dir);
    if (access(flag, F_OK) == 0) {
        set_err(err, errlen, "module is pending removal");
        return -1;
    }
    snprintf(wroot, sizeof(wroot), "%s/webroot", dir);
    if (lstat(wroot, &st) != 0 || !S_ISDIR(st.st_mode)) {
        set_err(err, errlen, "module has no webroot");
        return -1;
    }
    if (!rel || !*rel) rel = "index.html";
    size_t rlen = strlen(rel);
    if (rlen >= 240 || rel[0] == '/' || rel[0] == '\\') {
        set_err(err, errlen, "invalid webroot path");
        return -1;
    }
    char norm[256];
    size_t noff = 0;
    /* Normalize components and append index.html for a directory request. */
    char work[256];
    snprintf(work, sizeof(work), "%s%s", rel, rel[rlen - 1] == '/' ? "index.html" : "");
    const char *p = work;
    while (*p) {
        const char *slash = strchr(p, '/');
        size_t clen = slash ? (size_t)(slash - p) : strlen(p);
        if (!path_component_ok(p, clen)) {
            set_err(err, errlen, "invalid webroot path");
            return -1;
        }
        if (noff + clen + 2 >= sizeof(norm)) {
            set_err(err, errlen, "invalid webroot path");
            return -1;
        }
        if (noff) norm[noff++] = '/';
        memcpy(norm + noff, p, clen);
        noff += clen;
        norm[noff] = 0;
        p += clen;
        if (*p == '/') p++;
    }
    if (!norm[0]) {
        set_err(err, errlen, "invalid webroot path");
        return -1;
    }
    int rootfd = open(wroot, O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC);
    if (rootfd < 0) {
        set_err(err, errlen, "cannot open webroot");
        return -1;
    }
    int cur = rootfd;
    int src = -1;
    char walk[256];
    snprintf(walk, sizeof(walk), "%s", norm);
    for (;;) {
        char *slash = strchr(walk, '/');
        if (slash) {
            *slash = 0;
            int next = openat(cur, walk, O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC);
            if (next < 0) { close(cur); set_err(err, errlen, "webroot path not found"); return -1; }
            if (cur != rootfd) close(cur);
            cur = next;
            memmove(walk, slash + 1, strlen(slash + 1) + 1);
            continue;
        }
        src = openat(cur, walk, O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
        if (src < 0) { close(cur); set_err(err, errlen, "webroot file not found"); return -1; }
        if (fstat(src, &st) != 0) { close(src); close(cur); set_err(err, errlen, "webroot stat failed"); return -1; }
        if (S_ISDIR(st.st_mode)) {
            close(src);
            int idxdir = openat(cur, walk, O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC);
            if (idxdir < 0) { close(cur); set_err(err, errlen, "webroot dir failed"); return -1; }
            src = openat(idxdir, "index.html", O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
            close(idxdir);
            if (src < 0) { close(cur); set_err(err, errlen, "webroot index.html not found"); return -1; }
            if (fstat(src, &st) != 0) { close(src); close(cur); set_err(err, errlen, "webroot stat failed"); return -1; }
            size_t bl = strlen(norm);
            if (bl + 12 >= sizeof(norm)) { close(src); close(cur); set_err(err, errlen, "invalid webroot path"); return -1; }
            snprintf(norm + bl, sizeof(norm) - bl, "/index.html");
        } else if (!S_ISREG(st.st_mode)) {
            close(src); close(cur);
            set_err(err, errlen, "webroot not regular");
            return -1;
        }
        break;
    }
    if (cur != rootfd) close(cur);
    close(rootfd);
    if (st.st_size < 0 || (uint64_t)st.st_size > 8ULL * 1024 * 1024) {
        close(src);
        set_err(err, errlen, "webroot file too large");
        return -1;
    }
    char base[SRM_PATH_MAX], target[SRM_PATH_MAX];
    int bn = snprintf(base, sizeof(base), "%s/webroot", dbroot);
    if (bn < 0 || (size_t)bn >= sizeof(base)) {
        close(src); set_err(err, errlen, "webroot cache path too long"); return -1;
    }
    if (mkdir(base, 0755) != 0 && errno != EEXIST) {
        close(src); set_err(err, errlen, "webroot cache mkdir failed"); return -1;
    }
    chmod(base, 0755);
    char idbase[SRM_PATH_MAX];
    bn = snprintf(idbase, sizeof(idbase), "%s/%s", base, id);
    if (bn < 0 || (size_t)bn >= sizeof(idbase)) {
        close(src); set_err(err, errlen, "webroot cache path too long"); return -1;
    }
    if (mkdir(idbase, 0755) != 0 && errno != EEXIST) {
        close(src); set_err(err, errlen, "webroot cache mkdir failed"); return -1;
    }
    chmod(idbase, 0755);
    char dpath[SRM_PATH_MAX];
    snprintf(dpath, sizeof(dpath), "%s", idbase);
    char walkpath[256];
    snprintf(walkpath, sizeof(walkpath), "%s", norm);
    for (char *q = walkpath;;) {
        char *sl = strchr(q, '/');
        if (!sl) break;
        *sl = 0;
        size_t dl = strlen(dpath);
        size_t cl = strlen(q);
        if (dl + cl + 2 >= sizeof(dpath)) {
            close(src); set_err(err, errlen, "webroot cache path too long"); return -1;
        }
        dpath[dl] = '/';
        memcpy(dpath + dl + 1, q, cl + 1);
        if (mkdir(dpath, 0755) != 0 && errno != EEXIST) {
            close(src); set_err(err, errlen, "webroot cache mkdir failed"); return -1;
        }
        q = sl + 1;
    }
    bn = snprintf(target, sizeof(target), "%s/%s", idbase, norm);
    if (bn < 0 || (size_t)bn >= sizeof(target)) {
        close(src); set_err(err, errlen, "webroot cache path too long"); return -1;
    }
    (void)unlink(target);
    int outfd = open(target, O_WRONLY | O_CREAT | O_TRUNC | O_NOFOLLOW | O_CLOEXEC, 0644);
    if (outfd < 0) {
        close(src);
        set_err(err, errlen, "webroot cache write failed");
        return -1;
    }
    char buf[8192];
    size_t total = 0;
    ssize_t n;
    int copy_rc = 0;
    while ((n = read(src, buf, sizeof(buf))) > 0) {
        total += (size_t)n;
        if (total > 8ULL * 1024 * 1024) { copy_rc = -1; break; }
        ssize_t off = 0;
        while (off < n) {
            ssize_t w = write(outfd, buf + off, (size_t)(n - off));
            if (w <= 0) { copy_rc = -1; break; }
            off += w;
        }
        if (copy_rc) break;
    }
    if (n < 0) copy_rc = -1;
    close(src);
    close(outfd);
    if (copy_rc != 0) {
        unlink(target);
        set_err(err, errlen, "webroot copy failed");
        return -1;
    }
    chmod(target, 0644);
    if (staged && stagedcap) snprintf(staged, stagedcap, "%s", target);
    if (out_size) *out_size = total;
    return 0;
}
