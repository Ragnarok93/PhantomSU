/* libjailbreak.so — small uid-0 helper loaded with LD_PRELOAD into a system
 * binary (DEFEX kills standalone foreign ELF files at uid 0 on this image).
 *
 * Operations, selected with JB_OP:
 *   prop_show  print the value/serial of JB_KEY (default: the two adb props)
 *   prop_set   update a short property directly in /dev/__properties__ using
 *              the Android 13 prop_area serial protocol (bypasses the
 *              read-only-property check of property_service, like resetprop)
 *   context_probe  test setcon() transitions into adbd/su and a shell exec
 *   su_exec     enter the permissive su domain, then exec JB_CMD with sh -c
 *   policy_prepare  build the modified jailbreak policy from a stock policy
 *              with libsepol and validate the result
 *   policy_validate  validate a binary policy with libsepol and check that
 *              the required type names are permissive
 *   policy_apply  merge the module sepolicy.rule files listed in
 *              JB_RULES_FILE and the built-in platform_app->su rules on top
 *              of JB_POLICY_SRC into JB_POLICY_DST
 *   policy_check  query a binary policy (JB_POLICY) for an allow rule
 *              (JB_RULE) in its avtab
 *
 * This mirrors the property part of KernelSU-Next's late-load (Magica) setup:
 * returning adbd to root needs ro.debuggable=1 and service.adb.root=1. */
#ifndef _GNU_SOURCE
#define _GNU_SOURCE
#endif
#include <errno.h>
#include <fcntl.h>
#include <grp.h>
#include <limits.h>
#include <linux/capability.h>
#include <pwd.h>
#include <sched.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/mount.h>
#include <sys/prctl.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <unistd.h>

#ifndef PR_CAP_AMBIENT
#define PR_CAP_AMBIENT 47
#define PR_CAP_AMBIENT_RAISE 2
#define PR_CAP_AMBIENT_CLEAR_ALL 4
#endif
#ifndef PR_SET_NO_NEW_PRIVS
#define PR_SET_NO_NEW_PRIVS 38
#define PR_GET_NO_NEW_PRIVS 39
#endif

#include "jailbreak_policy.h"

/* Android 13 bionic prop_info / prop_area layout (see AOSP bionic
 * libc/system_properties/include/system_properties/{prop_info,prop_area}.h). */
#define PROP_VALUE_MAX 92
#define PROP_AREA_DATA_OFFSET 128       /* bytes_used(4) serial(4) magic(4) version(4) reserved(112) */
#define PROP_AREA_ROOT_BT_OFFSET (PROP_AREA_DATA_OFFSET)
#define PROP_AREA_ROOT_BT_SIZE 20       /* namelen(4)+prop(4)+left(4)+right(4)+children(4) */
#define PROP_AREA_DIRTY_BACKUP (PROP_AREA_DATA_OFFSET + PROP_AREA_ROOT_BT_SIZE)
#define PROP_AREA_SERIAL_OFFSET 4       /* bytes_used(4), serial(4) */
#define PROP_LONG_FLAG (1u << 16)

struct prop_info_a13 {
    volatile uint32_t serial;
    char value[PROP_VALUE_MAX];
    char name[];
};

extern const void *__system_property_find(const char *name);
extern int __system_property_get(const char *name, char *value);

static void say(const char *fmt, ...) __attribute__((format(printf, 1, 2)));
static void say(const char *fmt, ...) {
    va_list ap;
    va_start(ap, fmt);
    vfprintf(stderr, fmt, ap);
    va_end(ap);
    fflush(stderr);
}

static void read_ctx(char *out, size_t cap) {
    out[0] = 0;
    int fd = open("/proc/self/attr/current", O_RDONLY | O_CLOEXEC);
    if (fd < 0) return;
    ssize_t n = read(fd, out, cap - 1);
    close(fd);
    if (n <= 0) { out[0] = 0; return; }
    out[n] = 0;
    while (n > 0 && (out[n - 1] == '\n' || out[n - 1] == '\0' || out[n - 1] == ' ')) out[--n] = 0;
}

static int set_ctx(const char *ctx) {
    int fd = open("/proc/self/attr/current", O_WRONLY | O_CLOEXEC);
    if (fd < 0) return -1;
    errno = 0;
    ssize_t n = write(fd, ctx, strlen(ctx));
    int e = errno;
    close(fd);
    errno = e;
    return n == (ssize_t)strlen(ctx) ? 0 : -1;
}

/* Finds the mmap region containing ptr in /proc/self/maps and returns the file
 * path, mapping start and file offset. 0 on success. */
static int map_for_ptr(const void *ptr, char *path, size_t pathcap,
                       unsigned long *start_out, unsigned long *off_out) {
    FILE *f = fopen("/proc/self/maps", "re");
    if (!f) return -1;
    char line[1024];
    int found = -1;
    while (fgets(line, sizeof(line), f)) {
        unsigned long start = 0, end = 0, off = 0;
        char perms[8] = {0};
        int pos = 0;
        if (sscanf(line, "%lx-%lx %7s %lx %*x:%*x %*u %n",
                   &start, &end, perms, &off, &pos) < 4)
            continue;
        if ((unsigned long)ptr < start || (unsigned long)ptr >= end) continue;
        char *p = line + pos;
        while (*p == ' ' || *p == '\t') p++;
        size_t n = strlen(p);
        while (n && (p[n - 1] == '\n' || p[n - 1] == '\r' || p[n - 1] == ' ')) p[--n] = 0;
        if (n == 0 || p[0] != '/') continue;
        snprintf(path, pathcap, "%s", p);
        *start_out = start;
        *off_out = off;
        found = 0;
        break;
    }
    fclose(f);
    return found;
}

static int bump_global_serial(unsigned long *old_out, unsigned long *new_out) {
    int fd = open("/dev/__properties__/properties_serial", O_RDWR | O_CLOEXEC);
    if (fd < 0) return -1;
    struct stat st;
    if (fstat(fd, &st) != 0 || st.st_size < (off_t)PROP_AREA_DIRTY_BACKUP) {
        close(fd);
        return -1;
    }
    void *base = mmap(NULL, (size_t)st.st_size, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    close(fd);
    if (base == MAP_FAILED) return -1;
    volatile uint32_t *serial = (volatile uint32_t *)((char *)base + PROP_AREA_SERIAL_OFFSET);
    uint32_t old = __atomic_load_n(serial, __ATOMIC_RELAXED);
    __atomic_store_n(serial, old + 1, __ATOMIC_RELEASE);
    (void)syscall(SYS_futex, serial, 1 /* FUTEX_WAKE */, 0x7fffffff, NULL, NULL, 0);
    munmap(base, (size_t)st.st_size);
    if (old_out) *old_out = old;
    if (new_out) *new_out = old + 1;
    return 0;
}

static int op_prop_show(const char *key) {
    const struct prop_info_a13 *pi = (const struct prop_info_a13 *)__system_property_find(key);
    if (!pi) {
        say("PROP_SHOW key=%s found=0\n", key);
        return 1;
    }
    char val[PROP_VALUE_MAX + 1] = {0};
    if (__system_property_get(key, val) < 0) val[0] = 0;
    say("PROP_SHOW key=%s found=1 value=%s serial=0x%08x pi_off_guess_ok=%d\n",
        key, val[1] ? "<multiline>" : val, (unsigned)pi->serial,
        (int)(pi->name[0] == key[0]));
    return 0;
}

static int op_prop_set(const char *key, const char *val) {
    size_t len = strlen(val);
    if (len >= PROP_VALUE_MAX) {
        say("PROP_SET key=%s fail=value-too-long len=%zu\n", key, len);
        return 1;
    }
    const struct prop_info_a13 *pi = (const struct prop_info_a13 *)__system_property_find(key);
    if (!pi) {
        say("PROP_SET key=%s fail=not-found\n", key);
        return 1;
    }
    char path[512];
    unsigned long map_start = 0, map_off = 0;
    if (map_for_ptr(pi, path, sizeof(path), &map_start, &map_off) != 0) {
        say("PROP_SET key=%s fail=map-not-found\n", key);
        return 1;
    }
    if (strncmp(path, "/dev/__properties__/", 20) != 0) {
        say("PROP_SET key=%s fail=not-property-map path=%s\n", key, path);
        return 1;
    }
    int fd = open(path, O_RDWR | O_CLOEXEC);
    if (fd < 0) {
        say("PROP_SET key=%s fail=open-rw path=%s errno=%d (%s)\n",
            key, path, errno, strerror(errno));
        return 1;
    }
    struct stat st;
    if (fstat(fd, &st) != 0) {
        say("PROP_SET key=%s fail=fstat errno=%d\n", key, errno);
        close(fd);
        return 1;
    }
    void *base = mmap(NULL, (size_t)st.st_size, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    close(fd);
    if (base == MAP_FAILED) {
        say("PROP_SET key=%s fail=mmap-rw errno=%d (%s)\n", key, errno, strerror(errno));
        return 1;
    }
    unsigned long off = (unsigned long)pi - map_start + map_off;
    if (off < PROP_AREA_DIRTY_BACKUP || off + sizeof(struct prop_info_a13) + strlen(key) + 1 > (unsigned long)st.st_size) {
        say("PROP_SET key=%s fail=bad-offset off=0x%lx size=%ld\n", key, off, (long)st.st_size);
        munmap(base, (size_t)st.st_size);
        return 1;
    }
    struct prop_info_a13 *wpi = (struct prop_info_a13 *)((char *)base + off);
    if (strcmp(wpi->name, key) != 0) {
        say("PROP_SET key=%s fail=name-mismatch at-offset name=%s\n", key, wpi->name);
        munmap(base, (size_t)st.st_size);
        return 1;
    }
    uint32_t serial = __atomic_load_n(&wpi->serial, __ATOMIC_RELAXED);
    if (serial & PROP_LONG_FLAG) {
        say("PROP_SET key=%s fail=long-property serial=0x%08x\n", key, (unsigned)serial);
        munmap(base, (size_t)st.st_size);
        return 1;
    }
    unsigned old_len = serial >> 24;
    if (old_len >= PROP_VALUE_MAX) old_len = strnlen(wpi->value, PROP_VALUE_MAX - 1);
    char oldval[PROP_VALUE_MAX + 1];
    memcpy(oldval, wpi->value, old_len);
    oldval[old_len] = 0;
    if (old_len + 1 > PROP_VALUE_MAX) old_len = PROP_VALUE_MAX - 1;

    /* Android 13 SystemProperties::Update protocol. */
    char *backup = (char *)base + PROP_AREA_DIRTY_BACKUP;
    memcpy(backup, wpi->value, old_len + 1);
    __atomic_thread_fence(__ATOMIC_RELEASE);
    serial |= 1u;
    __atomic_store_n(&wpi->serial, serial, __ATOMIC_RELAXED);
    memcpy(wpi->value, val, len);
    wpi->value[len] = 0;
    __atomic_thread_fence(__ATOMIC_RELEASE);
    uint32_t new_serial = ((uint32_t)len << 24) | ((serial + 1u) & 0x00ffffffu);
    __atomic_store_n(&wpi->serial, new_serial, __ATOMIC_RELAXED);
    (void)syscall(SYS_futex, &wpi->serial, 1 /* FUTEX_WAKE */, 0x7fffffff, NULL, NULL, 0);

    unsigned long g_old = 0, g_new = 0;
    int g_rc = bump_global_serial(&g_old, &g_new);
    munmap(base, (size_t)st.st_size);

    char check[PROP_VALUE_MAX + 1] = {0};
    if (__system_property_get(key, check) < 0) check[0] = 0;
    int ok = strcmp(check, val) == 0;
    say("PROP_SET key=%s path=%s old=%s new=%s serial=0x%08x->0x%08x "
        "global_serial=%s old_g=%lu new_g=%lu readback=%s rc=%d\n",
        key, path, oldval, val, (unsigned)serial, (unsigned)new_serial,
        g_rc == 0 ? "bumped" : "unchanged", g_old, g_new, check, ok ? 0 : 1);
    return ok ? 0 : 1;
}

static int su_env_dec(const char *name, long min, long max, long *out) {
    const char *s = getenv(name);
    if (!s || !*s) return -1;
    char *end = NULL;
    errno = 0;
    long v = strtol(s, &end, 10);
    if (errno || !end || *end || v < min || v > max) return -1;
    *out = v;
    return 0;
}

static int su_env_hex(const char *name, uint64_t *out) {
    const char *s = getenv(name);
    if (!s || !*s) return -1;
    char *end = NULL;
    errno = 0;
    unsigned long long v = strtoull(s, &end, 16);
    if (errno || !end || *end) return -1;
    *out = (uint64_t)v;
    return 0;
}

static int su_env_ctx_valid(const char *ctx) {
    if (!ctx || !*ctx || strlen(ctx) >= 64) return 0;
    int parts = 1, len = 0;
    for (const char *p = ctx; *p; p++) {
        unsigned char c = (unsigned char)*p;
        if (c == ':') {
            if (len == 0) return 0;
            parts++;
            len = 0;
            continue;
        }
        if (!((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') ||
              (c >= '0' && c <= '9') || c == '_' || c == '.' || c == '-'))
            return 0;
        len++;
    }
    if (len == 0) return 0;
    return parts == 3 || parts == 4;
}

static int su_env_groups(gid_t *groups, int *count) {
    *count = 0;
    const char *s = getenv("JB_SU_GROUPS");
    if (!s || !*s || !strcmp(s, "-")) return 0;
    char buf[1024];
    if (strlen(s) >= sizeof(buf)) return -1;
    snprintf(buf, sizeof(buf), "%s", s);
    char *save = NULL;
    for (char *t = strtok_r(buf, ",", &save); t; t = strtok_r(NULL, ",", &save)) {
        if (*count >= 32) return -1;
        char *end = NULL;
        errno = 0;
        long g = strtol(t, &end, 10);
        if (errno || !end || *end || g < 0 || g > 99999) return -1;
        groups[(*count)++] = (gid_t)g;
    }
    if (strstr(s, ",,") || s[0] == ',' || s[strlen(s) - 1] == ',') return -1;
    return 0;
}

/* Reads the app-facing su process environment before namespace/credential
 * switches. The uid-0 helper cannot inherit it through the delegated root
 * executor, which starts with its own service environment. */
static char *su_read_caller_environ(long pid, size_t *len_out) {
    if (len_out) *len_out = 0;
    if (pid <= 0) return NULL;
    char path[64];
    snprintf(path, sizeof(path), "/proc/%ld/environ", pid);
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return NULL;
    size_t cap = 262144;
    char *buf = malloc(cap);
    if (!buf) { close(fd); return NULL; }
    size_t len = 0;
    while (len + 1 < cap) {
        ssize_t n = read(fd, buf + len, cap - len - 1);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) break;
        len += (size_t)n;
    }
    close(fd);
    if (len == 0) { free(buf); return NULL; }
    buf[len] = 0;
    if (len_out) *len_out = len;
    return buf;
}

static void su_strip_internal_env(void) {
    static const char *keys[] = {
        "JB_SU_UID", "JB_SU_GID", "JB_SU_GROUPS", "JB_SU_CAPS",
        "JB_SU_CONTEXT", "JB_SU_NS", "JB_SU_FLAGS", "JB_SU_SHELL",
        "JB_SU_LOGIN", "JB_SU_PRESERVE", "JB_SU_CALLER_PID",
        "JB_QUIET", "JB_OP", "JB_CMD",
    };
    for (size_t i = 0; i < sizeof(keys) / sizeof(keys[0]); i++)
        unsetenv(keys[i]);
}

/* Replaces the helper environment with the caller environment blob. Internal
 * PhantomSU variables are skipped; the wrapper re-exports its shim variables
 * after the profile shell starts. */
static void su_import_environ(char *buf, size_t len) {
    clearenv();
    size_t pos = 0;
    while (pos < len) {
        char *entry = buf + pos;
        size_t elen = strnlen(entry, len - pos);
        if (elen == 0) { pos++; continue; }
        char *eq = memchr(entry, '=', elen);
        if (eq && eq > entry) {
            *eq = 0;
            const char *k = entry;
            int skip = !strncmp(k, "JB_", 3) ||
                       !strcmp(k, "SRM_EXECSHIM") ||
                       !strcmp(k, "SRM_EXECSHIM32");
            if (!skip) setenv(k, eq + 1, 1);
        }
        pos += elen + 1;
    }
}

static int su_last_cap(void) {
    int last = 40;
    FILE *f = fopen("/proc/sys/kernel/cap_last_cap", "re");
    if (f) {
        int v = -1;
        if (fscanf(f, "%d", &v) == 1 && v >= 0 && v < 64) last = v;
        fclose(f);
    }
    return last;
}

static int su_set_ctx(const char *target) {
    if (set_ctx(target) == 0) return 0;
    int first = errno;
    /* The stock permissive map allows the two-step shell->adbd->su route for
     * the default root domain. A custom domain must transition directly. */
    if (!strcmp(target, "u:r:su:s0") && set_ctx("u:r:adbd:s0") == 0) {
        if (set_ctx(target) == 0) return 0;
        return errno ? errno : first;
    }
    return first ? first : EPERM;
}

static int op_su_exec_profile(const char *cmd) {
    long uid = 0, gid = 0, ns = 0, login = 0, preserve = 0, caller_pid = 0;
    uint64_t caps = 0, flags = 0;
    if (su_env_dec("JB_SU_UID", 0, 99999, &uid) != 0 ||
        su_env_dec("JB_SU_GID", 0, 99999, &gid) != 0 ||
        su_env_dec("JB_SU_NS", 0, 2, &ns) != 0 ||
        su_env_dec("JB_SU_LOGIN", 0, 1, &login) != 0 ||
        su_env_dec("JB_SU_PRESERVE", 0, 1, &preserve) != 0 ||
        su_env_dec("JB_SU_CALLER_PID", 0, 10000000, &caller_pid) != 0 ||
        su_env_hex("JB_SU_CAPS", &caps) != 0 ||
        su_env_hex("JB_SU_FLAGS", &flags) != 0) {
        fprintf(stderr, "JB_SU_EXEC result=failed error=bad-profile-env\n");
        return 2;
    }
    const char *ctx_env = getenv("JB_SU_CONTEXT");
    const char *shell_env = getenv("JB_SU_SHELL");
    if (!su_env_ctx_valid(ctx_env) || !shell_env || shell_env[0] != '/' ||
        strlen(shell_env) >= 512) {
        fprintf(stderr, "JB_SU_EXEC result=failed error=bad-context-or-shell\n");
        return 2;
    }
    char ctx_buf[128], shell_buf[512];
    snprintf(ctx_buf, sizeof(ctx_buf), "%s", ctx_env);
    snprintf(shell_buf, sizeof(shell_buf), "%s", shell_env);
    const char *ctx = ctx_buf;
    const char *shell = shell_buf;
    for (const char *p = shell; *p; p++) {
        unsigned char c = (unsigned char)*p;
        if (c <= 0x20 || c == 0x7f) {
            fprintf(stderr, "JB_SU_EXEC result=failed error=bad-shell\n");
            return 2;
        }
    }
    gid_t groups[32];
    int groups_count = 0;
    if (su_env_groups(groups, &groups_count) != 0) {
        fprintf(stderr, "JB_SU_EXEC result=failed error=bad-groups\n");
        return 2;
    }
    int last = su_last_cap();
    uint64_t full = last >= 63 ? ~(uint64_t)0 : (((uint64_t)1 << (last + 1)) - 1);
    caps &= full;

    /* Capture caller environment while still root in the delegated domain. */
    size_t caller_env_len = 0;
    char *caller_env = su_read_caller_environ(caller_pid, &caller_env_len);

    /* Resolve caller cwd and the target mount namespace before switching. */
    char caller_cwd[PATH_MAX] = {0};
    char daemon_cwd[PATH_MAX] = {0};
    if (!getcwd(daemon_cwd, sizeof(daemon_cwd))) daemon_cwd[0] = 0;
    if (caller_pid > 0) {
        char lnk[64];
        snprintf(lnk, sizeof(lnk), "/proc/%ld/cwd", caller_pid);
        ssize_t n = readlink(lnk, caller_cwd, sizeof(caller_cwd) - 1);
        if (n > 0) caller_cwd[n] = 0;
    }
    char nspath[64] = {0};
    if (ns == 1) {
        snprintf(nspath, sizeof(nspath), "/proc/1/ns/mnt");
    } else if (caller_pid > 0) {
        snprintf(nspath, sizeof(nspath), "/proc/%ld/ns/mnt", caller_pid);
    }
    if (nspath[0]) {
        int nsfd = open(nspath, O_RDONLY | O_CLOEXEC);
        if (nsfd < 0) {
            int e = errno;
            fprintf(stderr, "JB_SU_EXEC result=failed error=open-ns path=%s errno=%d (%s)\n",
                    nspath, e, strerror(e));
            return 4;
        }
        if (setns(nsfd, CLONE_NEWNS) != 0) {
            int e = errno;
            close(nsfd);
            fprintf(stderr, "JB_SU_EXEC result=failed error=setns path=%s errno=%d (%s)\n",
                    nspath, e, strerror(e));
            return 4;
        }
        close(nsfd);
    }
    if (ns == 2) {
        if (unshare(CLONE_NEWNS) != 0) {
            int e = errno;
            fprintf(stderr, "JB_SU_EXEC result=failed error=unshare errno=%d (%s)\n",
                    e, strerror(e));
            return 4;
        }
        if (mount(NULL, "/", NULL, MS_REC | MS_PRIVATE, NULL) != 0)
            fprintf(stderr, "JB_SU_EXEC warn=make-private errno=%d (%s)\n",
                    errno, strerror(errno));
    }
    if (caller_cwd[0] && chdir(caller_cwd) != 0) {
        if (daemon_cwd[0]) (void)chdir(daemon_cwd);
    } else if (!caller_cwd[0] && daemon_cwd[0]) {
        (void)chdir(daemon_cwd);
    }

    char before[128], now[128];
    read_ctx(before, sizeof(before));
    int ctx_err = su_set_ctx(ctx);
    read_ctx(now, sizeof(now));
    if (ctx_err != 0 || strcmp(now, ctx) != 0) {
        fprintf(stderr,
                "JB_SU_EXEC result=failed error=setcon target=%s errno=%d (%s) start=%s now=%s\n",
                ctx, ctx_err, strerror(ctx_err), before, now);
        return 3;
    }

    /* Passwd lookup and .ksurc presence are checked before dropping uid 0. */
    char pw_name[128] = {0}, pw_dir[512] = {0};
    int have_pw = 0;
    struct passwd *pw = getpwuid((uid_t)uid);
    if (pw) {
        have_pw = 1;
        snprintf(pw_name, sizeof(pw_name), "%s", pw->pw_name ? pw->pw_name : "");
        snprintf(pw_dir, sizeof(pw_dir), "%s", pw->pw_dir ? pw->pw_dir : "");
    }
    int have_ksurc = access("/data/adb/ksu/.ksurc", F_OK) == 0;

    /* Limit the bounding set to the profile caps while CAP_SETPCAP is held. */
    for (int cap = 0; cap <= last; cap++) {
        if (caps & ((uint64_t)1 << cap)) continue;
        if (prctl(PR_CAPBSET_DROP, (unsigned long)cap, 0, 0, 0) != 0 && errno != EINVAL) {
            int e = errno;
            fprintf(stderr, "JB_SU_EXEC result=failed error=capbset cap=%d errno=%d (%s)\n",
                    cap, e, strerror(e));
            return 5;
        }
    }
    if (uid != 0 && prctl(PR_SET_KEEPCAPS, 1, 0, 0, 0) != 0) {
        int e = errno;
        fprintf(stderr, "JB_SU_EXEC result=failed error=keepcaps errno=%d (%s)\n",
                e, strerror(e));
        return 5;
    }
    if (setgroups(groups_count, groups) != 0) {
        int e = errno;
        fprintf(stderr, "JB_SU_EXEC result=failed error=setgroups errno=%d (%s)\n",
                e, strerror(e));
        return 5;
    }
    if (setresgid((gid_t)gid, (gid_t)gid, (gid_t)gid) != 0 ||
        setresuid((uid_t)uid, (uid_t)uid, (uid_t)uid) != 0) {
        int e = errno;
        fprintf(stderr, "JB_SU_EXEC result=failed error=setresuid errno=%d (%s)\n",
                e, strerror(e));
        return 5;
    }
    struct __user_cap_header_struct hdr;
    struct __user_cap_data_struct data[2];
    memset(&hdr, 0, sizeof(hdr));
    memset(data, 0, sizeof(data));
    hdr.version = _LINUX_CAPABILITY_VERSION_3;
    uint64_t eff = caps, perm = caps, inh = uid != 0 ? caps : 0;
    data[0].effective = (uint32_t)(eff & 0xffffffffu);
    data[0].permitted = (uint32_t)(perm & 0xffffffffu);
    data[0].inheritable = (uint32_t)(inh & 0xffffffffu);
    data[1].effective = (uint32_t)(eff >> 32);
    data[1].permitted = (uint32_t)(perm >> 32);
    data[1].inheritable = (uint32_t)(inh >> 32);
    if (syscall(SYS_capset, &hdr, data) != 0) {
        int e = errno;
        fprintf(stderr, "JB_SU_EXEC result=failed error=capset errno=%d (%s)\n",
                e, strerror(e));
        return 5;
    }
    if (uid != 0) (void)prctl(PR_SET_KEEPCAPS, 0, 0, 0, 0);
    if (uid != 0) {
        if (prctl(PR_CAP_AMBIENT, PR_CAP_AMBIENT_CLEAR_ALL, 0, 0, 0) != 0) {
            int e = errno;
            fprintf(stderr, "JB_SU_EXEC result=failed error=ambient-clear errno=%d (%s)\n",
                    e, strerror(e));
            return 5;
        }
        for (int cap = 0; cap <= last; cap++) {
            if (!(caps & ((uint64_t)1 << cap))) continue;
            if (prctl(PR_CAP_AMBIENT, PR_CAP_AMBIENT_RAISE,
                      (unsigned long)cap, 0, 0) != 0) {
                int e = errno;
                fprintf(stderr,
                        "JB_SU_EXEC result=failed error=ambient-raise cap=%d errno=%d (%s)\n",
                        cap, e, strerror(e));
                return 5;
            }
        }
    }

    if (caller_env) {
        su_import_environ(caller_env, caller_env_len);
        free(caller_env);
        caller_env = NULL;
    } else {
        su_strip_internal_env();
    }
    if (!preserve && have_pw) {
        if (pw_dir[0]) setenv("HOME", pw_dir, 1);
        if (pw_name[0]) {
            setenv("USER", pw_name, 1);
            setenv("LOGNAME", pw_name, 1);
        }
        setenv("SHELL", shell, 1);
    }
    const char *oldpath = getenv("PATH");
    size_t need = (oldpath ? strlen(oldpath) : 0) + 32;
    char *newpath = malloc(need);
    if (newpath) {
        if (oldpath && *oldpath)
            snprintf(newpath, need, "%s:/data/adb/ksu/bin", oldpath);
        else
            snprintf(newpath, need, "/data/adb/ksu/bin");
        setenv("PATH", newpath, 1);
        free(newpath);
    }
    if (have_ksurc && !getenv("ENV"))
        setenv("ENV", "/data/adb/ksu/.ksurc", 1);
    if (flags & 1) {
        setenv("KSU_NO_NEW_PRIVS", "1", 1);
        setenv("SRM_NO_NEW_PRIVS", "1", 1);
        if (prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0) != 0)
            fprintf(stderr, "JB_SU_EXEC warn=no-new-privs errno=%d (%s)\n",
                    errno, strerror(errno));
    }
    umask(022);
    /* Tell the exec shim to keep the namespace chosen above (it still makes a
     * private copy before any module trampoline bind mount). */
    setenv("JB_EXEC_KEEP_NS", "1", 1);

    const char *argv0 = login ? "-" : shell;
    if (cmd && *cmd)
        execl(shell, argv0, "-c", cmd, (char *)NULL);
    else
        execl(shell, argv0, (char *)NULL);
    fprintf(stderr, "JB_SU_EXEC result=failed error=exec shell=%s errno=%d (%s)\n",
            shell, errno, strerror(errno));
    return 127;
}

static int op_su_exec(void) {
    const char *cmd = getenv("JB_CMD");
    if (getenv("JB_SU_UID")) return op_su_exec_profile(cmd ? cmd : "");
    if (!cmd || !*cmd) {
        fprintf(stderr, "JB_SU_EXEC result=failed error=missing-command\n");
        return 2;
    }
    char before[128];
    read_ctx(before, sizeof(before));
    int e = 0;
    int ok = 0;
    errno = 0;
    if (set_ctx("u:r:su:s0") == 0) {
        ok = 1;
    } else {
        e = errno;
        /* Some policies permit the two-step shell->adbd->su route instead. */
        if (set_ctx("u:r:adbd:s0") == 0) {
            errno = 0;
            if (set_ctx("u:r:su:s0") == 0) ok = 1;
            else e = errno;
        }
    }
    char now[128];
    read_ctx(now, sizeof(now));
    if (!ok || strncmp(now, "u:r:su:s0", 9) != 0) {
        fprintf(stderr,
                "JB_SU_EXEC result=failed error=setcon errno=%d (%s) start=%s now=%s\n",
                e, strerror(e), before, now);
        return 3;
    }
    execl("/system/bin/sh", "sh", "-c", cmd, (char *)NULL);
    execl("/bin/sh", "sh", "-c", cmd, (char *)NULL);
    fprintf(stderr, "JB_SU_EXEC result=failed error=exec errno=%d (%s)\n",
            errno, strerror(errno));
    return 127;
}

static int op_context_probe(void) {
    char ctx[128];
    read_ctx(ctx, sizeof(ctx));
    say("CTX start=%s uid=%d\n", ctx, (int)getuid());
    errno = 0;
    int rc = set_ctx("u:r:adbd:s0");
    int e = errno;
    read_ctx(ctx, sizeof(ctx));
    say("CTX shell->adbd rc=%d errno=%d (%s) now=%s\n", rc, e, strerror(e), ctx);
    if (rc == 0) {
        errno = 0;
        rc = set_ctx("u:r:su:s0");
        e = errno;
        read_ctx(ctx, sizeof(ctx));
        say("CTX adbd->su rc=%d errno=%d (%s) now=%s\n", rc, e, strerror(e), ctx);
        if (rc == 0) {
            pid_t ch = fork();
            if (ch == 0) {
                execl("/system/bin/sh", "sh", "-c",
                      "echo CHILD_SHELL_OK uid=$(id -u) ctx=$(cat /proc/self/attr/current)", (char *)NULL);
                _exit(127);
            }
            int st = 0;
            if (ch > 0) waitpid(ch, &st, 0);
            say("CTX su->shell exec child exited=%d\n", WIFEXITED(st) ? WEXITSTATUS(st) : -1);
            /* return to shell so later output is not blocked by su policy */
            errno = 0;
            int b = set_ctx("u:r:shell:s0");
            read_ctx(ctx, sizeof(ctx));
            say("CTX su->shell rc=%d errno=%d (%s) now=%s\n", b, errno, strerror(errno), ctx);
        }
    }
    return 0;
}

__attribute__((constructor)) static void jb_helper(void) {
    const char *op = getenv("JB_OP");
    if (!op || !*op) return;
    unsetenv("LD_PRELOAD");
    const char *quiet_env = getenv("JB_QUIET");
    int quiet = quiet_env && *quiet_env && strcmp(quiet_env, "0") != 0;
    char ctx[128];
    read_ctx(ctx, sizeof(ctx));
    if (!quiet) say("JB_HELPER op=%s uid=%d ctx=%s\n", op, (int)getuid(), ctx);
    int rc = 0;
    if (!strcmp(op, "prop_show")) {
        const char *keys = getenv("JB_KEYS");
        if (keys && *keys) {
            char buf[512];
            snprintf(buf, sizeof(buf), "%s", keys);
            char *save = NULL;
            for (char *k = strtok_r(buf, ",", &save); k; k = strtok_r(NULL, ",", &save)) {
                if (op_prop_show(k) != 0) rc = 1;
            }
        } else {
            rc |= op_prop_show("ro.debuggable");
            rc |= op_prop_show("ro.adb.secure");
            rc |= op_prop_show("service.adb.root");
        }
    } else if (!strcmp(op, "prop_set")) {
        const char *key = getenv("JB_KEY");
        const char *val = getenv("JB_VAL");
        if (!key || !*key || !val) {
            say("JB_HELPER prop_set missing JB_KEY/JB_VAL\n");
            rc = 2;
        } else {
            rc = op_prop_set(key, val);
        }
    } else if (!strcmp(op, "context_probe")) {
        rc = op_context_probe();
    } else if (!strcmp(op, "su_exec")) {
        rc = op_su_exec();
    } else if (!strcmp(op, "policy_prepare")) {
        const char *src = getenv("JB_POLICY_SRC");
        const char *dst = getenv("JB_POLICY_DST");
        if (!src || !*src) src = "/sys/fs/selinux/policy";
        if (!dst || !*dst) {
            say("JB_POLICY result=failed error=missing-dst\n");
            rc = 2;
        } else {
            char report[1024];
            rc = jb_policy_prepare(src, dst, report, sizeof(report)) == 0 ? 0 : 1;
            say("%s\n", report);
        }
    } else if (!strcmp(op, "policy_validate")) {
        const char *path = getenv("JB_POLICY");
        const char *require = getenv("JB_REQUIRE_PERMISSIVE");
        if (!path || !*path) {
            say("JB_POLICY_CHECK result=failed error=missing-policy\n");
            rc = 2;
        } else {
            char report[1024];
            rc = jb_policy_validate(path, require, report, sizeof(report)) == 0 ? 0 : 1;
            say("%s\n", report);
        }
    } else if (!strcmp(op, "policy_apply")) {
        const char *src = getenv("JB_POLICY_SRC");
        const char *dst = getenv("JB_POLICY_DST");
        const char *rules = getenv("JB_RULES_FILE");
        if (!src || !*src) src = "/sys/fs/selinux/policy";
        if (!dst || !*dst) {
            say("JB_POLICY_APPLY result=failed error=missing-dst\n");
            rc = 2;
        } else {
            char report[2048];
            rc = jb_policy_apply_rules(src, dst, rules, report, sizeof(report)) == 0 ? 0 : 1;
            say("%s\n", report);
        }
    } else if (!strcmp(op, "policy_check")) {
        const char *path = getenv("JB_POLICY");
        const char *rule = getenv("JB_RULE");
        if (!path || !*path || !rule || !*rule) {
            say("JB_POLICY_QUERY result=failed error=missing-arg\n");
            rc = 2;
        } else {
            char report[2048];
            rc = jb_policy_check_rule(path, rule, report, sizeof(report));
            say("%s\n", report);
        }
    } else {
        say("JB_HELPER unknown op=%s\n", op);
        rc = 2;
    }
    fflush(stdout);
    fflush(stderr);
    _exit(rc);
}
