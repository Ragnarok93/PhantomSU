/*
 * LD_PRELOAD exec translator for PhantomSU's uid-0 module scripts.
 *
 * Samsung DEFEX SafePlace kills a uid-0 execve unless the executed path is in
 * its static allowlist (/system/bin/sh, /system/bin/toybox, ...). A module
 * script must still run helper scripts and module binaries under /data:
 *
 *   - a script target is run as `/system/bin/sh <target> [args]` (the only
 *     executed path is the allowlisted shell);
 *   - an ELF target is bind-mounted over an allowlisted path
 *     (/system/bin/logcat) inside a private mount namespace, then that path
 *     is executed. DEFEX sees the allowlisted path; the module binary runs.
 *
 * The mount namespace is private to this process tree (unshare(CLONE_NEWNS)
 * is done once in the constructor, when effective permissive grants it), so
 * nothing in the system namespaces changes. The shim only acts at uid 0 and
 * only when JB_EXEC_SHIM=1 is set; every other process is untouched.
 */
#ifndef _GNU_SOURCE
#define _GNU_SOURCE
#endif
#define BIONIC_IOCTL_NO_SIGNEDNESS_OVERLOAD 1
#include <dlfcn.h>
#include <errno.h>
#include <sys/auxv.h>
#include <fcntl.h>
#include <limits.h>
#include <sched.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/mount.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <sys/types.h>
#include <time.h>
#include <unistd.h>

#define SHIM_TRAMPOLINE "/system/bin/logcat"

#if defined(__aarch64__)
#define SHIM_SELF_BITS 64
#elif defined(__arm__)
#define SHIM_SELF_BITS 32
#else
#error "libexecshim supports arm and arm64 only"
#endif

extern char **environ;

/* Modules that expect KernelSU's kernel interface (for example NyaZygisk's
 * zygiskd root detection) probe the KSU reboot-syscall secret knock and then
 * issue ioctls on the returned driver fd. PhantomSU has no kernel driver, so
 * answer that probe from this shim with a real /dev/null fd and a small set of
 * read-only answers. The fd is tracked so only our own KSU ioctls are handled;
 * every other syscall and ioctl is passed through unchanged. */
#define SHIM_KSU_MAX_FDS 8
#define SHIM_KSU_MAGIC1 0xDEADBEEFU
#define SHIM_KSU_MAGIC2 0xCAFEBABEU
#define SHIM_KSU_IOCTL_GET_INFO 0x80004B02u
#define SHIM_KSU_IOCTL_UID_GRANTED_ROOT 0xC0004B08u
#define SHIM_KSU_IOCTL_UID_SHOULD_UMOUNT 0xC0004B09u
#define SHIM_KSU_IOCTL_GET_MANAGER_UID 0x80004B0Au
#define SHIM_KSU_IOCTL_SET_FEATURE 0x40004B0Eu

struct shim_ksu_get_info {
    uint32_t version;
    uint32_t flags;
    uint32_t features;
};
struct shim_ksu_uid_flag {
    uint32_t uid;
    uint8_t flag;
};
struct shim_ksu_manager_uid {
    uint32_t uid;
};
struct shim_ksu_set_feature {
    uint32_t feature_id;
    uint32_t pad;
    uint64_t value;
};

static int shim_ksu_fds[SHIM_KSU_MAX_FDS];
static int shim_ksu_manager_uid_cached = -1;

static long shim_raw_syscall(long n, long a0, long a1, long a2, long a3, long a4, long a5) {
#if defined(__aarch64__)
    register long x0 __asm__("x0") = a0;
    register long x1 __asm__("x1") = a1;
    register long x2 __asm__("x2") = a2;
    register long x3 __asm__("x3") = a3;
    register long x4 __asm__("x4") = a4;
    register long x5 __asm__("x5") = a5;
    register long x8 __asm__("x8") = n;
    __asm__ volatile("svc #0"
                    : "+r"(x0)
                    : "r"(x1), "r"(x2), "r"(x3), "r"(x4), "r"(x5), "r"(x8)
                    : "memory");
    if ((unsigned long)x0 >= (unsigned long)-4095L) {
        errno = (int)(-x0);
        return -1;
    }
    return x0;
#elif defined(__arm__)
    register long r0 __asm__("r0") = a0;
    register long r1 __asm__("r1") = a1;
    register long r2 __asm__("r2") = a2;
    register long r3 __asm__("r3") = a3;
    register long r4 __asm__("r4") = a4;
    register long r5 __asm__("r5") = a5;
    register long r7 __asm__("r7") = n;
    __asm__ volatile("svc #0"
                     : "+r"(r0)
                     : "r"(r1), "r"(r2), "r"(r3), "r"(r4), "r"(r5), "r"(r7)
                     : "memory", "cc");
    if ((unsigned long)r0 >= (unsigned long)-4095L) {
        errno = (int)(-r0);
        return -1;
    }
    return r0;
#else
#error "libexecshim syscall forwarding is implemented for arm and arm64 only"
#endif
}

static int shim_ksu_fd_tracked(int fd) {
    for (int i = 0; i < SHIM_KSU_MAX_FDS; i++)
        if (shim_ksu_fds[i] == fd && fd >= 0) return 1;
    return 0;
}

static int shim_ksu_alloc_fd(void) {
    long fd = shim_raw_syscall(SYS_openat, AT_FDCWD, (long)"/dev/null",
                               O_RDONLY | O_CLOEXEC, 0, 0, 0);
    if (fd < 0) return -1;
    for (int i = 0; i < SHIM_KSU_MAX_FDS; i++) {
        if (shim_ksu_fds[i] < 0) {
            shim_ksu_fds[i] = (int)fd;
            return (int)fd;
        }
    }
    shim_raw_syscall(SYS_close, fd, 0, 0, 0, 0, 0);
    return -1;
}

static int shim_ksu_version(void) {
    const char *v = getenv("KSU_KERNEL_VER_CODE");
    if (v && *v) {
        char *end = NULL;
        long n = strtol(v, &end, 10);
        if (end && *end == 0 && n >= 10940 && n <= 50000) return (int)n;
    }
    return 33000;
}

static int shim_ksu_manager_uid(void) {
    if (shim_ksu_manager_uid_cached >= 0) return shim_ksu_manager_uid_cached;
    int found = 0;
    FILE *fp = fopen("/data/system/packages.list", "re");
    if (fp) {
        char line[512];
        while (fgets(line, sizeof(line), fp)) {
            if (strncmp(line, "com.phantomsu.app ", 18) == 0) {
                unsigned long uid = 0;
                if (sscanf(line + 18, "%lu", &uid) == 1) {
                    shim_ksu_manager_uid_cached = (int)uid;
                    found = 1;
                }
                break;
            }
        }
        fclose(fp);
    }
    if (!found) shim_ksu_manager_uid_cached = 0;
    return shim_ksu_manager_uid_cached;
}

/* ---- PhantomSU policy files consumed by the provider --------------------
 * NyaZygisk (and other providers) ask KernelSU two per-uid questions through
 * ioctls: is root granted, and should module mounts be hidden. PhantomSU has
 * no kernel driver, so the shim answers from the userspace policy the daemon
 * owns: <db>/policy.conf and <db>/zygisk/umount.conf. The files are parsed on
 * each query so a change in the manager takes effect for the next process. */
#define SHIM_MAX_PACKAGES 64
#define SHIM_PKG_LEN 128

static const char *shim_db_dir(void) {
    const char *db = getenv("SRM_DB");
    return (db && *db) ? db : "/data/local/tmp/srm/db";
}

static int shim_uid_granted_root(uint32_t uid) {
    if (uid == 0) return 1;
    char path[640];
    snprintf(path, sizeof(path), "%s/policy.conf", shim_db_dir());
    FILE *fp = fopen(path, "re");
    if (!fp) return 0;
    char allowed[32][SHIM_PKG_LEN];
    int nallowed = 0;
    char line[512];
    time_t now = time(NULL);
    while (fgets(line, sizeof(line), fp)) {
        unsigned rule_uid = 0;
        char pkg[SHIM_PKG_LEN] = {0}, decision[16] = {0}, extra[16] = {0};
        long until = 0;
        int n = sscanf(line, "uid %u pkg %127s %15s %15s %ld", &rule_uid, pkg,
                       decision, extra, &until);
        if (n < 3 || rule_uid != uid || strcmp(decision, "allow") != 0) continue;
        if (n >= 4 && strcmp(extra, "until") == 0 && until > 0 && until <= now) continue;
        if (nallowed < 32) {
            snprintf(allowed[nallowed], SHIM_PKG_LEN, "%s", pkg);
            nallowed++;
        }
    }
    if (nallowed == 0) {
        fclose(fp);
        return 0;
    }
    rewind(fp);
    while (fgets(line, sizeof(line), fp)) {
        unsigned rule_uid = 0;
        char pkg[SHIM_PKG_LEN] = {0}, decision[16] = {0};
        if (sscanf(line, "uid %u pkg %127s %15s", &rule_uid, pkg, decision) != 3) continue;
        if (rule_uid != uid || strcmp(decision, "deny") != 0) continue;
        for (int i = 0; i < nallowed; i++) {
            if (allowed[i][0] && strcmp(allowed[i], pkg) == 0) allowed[i][0] = 0;
        }
    }
    fclose(fp);
    for (int i = 0; i < nallowed; i++)
        if (allowed[i][0]) return 1;
    return 0;
}

static int shim_uid_should_umount(uint32_t uid) {
    if (uid < 10000 || uid > 19999) return 0;
    char path[640];
    snprintf(path, sizeof(path), "%s/zygisk/umount.conf", shim_db_dir());
    FILE *uf = fopen(path, "re");
    if (!uf) return 0;
    static char on[SHIM_MAX_PACKAGES][SHIM_PKG_LEN];
    int non = 0;
    char line[512];
    while (fgets(line, sizeof(line), uf) && non < SHIM_MAX_PACKAGES) {
        char kind[16], pkg[SHIM_PKG_LEN], mode[16];
        if (sscanf(line, "%15s %127s %15s", kind, pkg, mode) == 3 &&
            strcmp(kind, "pkg") == 0 && strcmp(mode, "on") == 0) {
            int dup = 0;
            for (int i = 0; i < non; i++)
                if (strcmp(on[i], pkg) == 0) { dup = 1; break; }
            if (!dup) snprintf(on[non++], SHIM_PKG_LEN, "%s", pkg);
        }
    }
    fclose(uf);
    if (non == 0) return 0;
    FILE *pf = fopen("/data/system/packages.list", "re");
    if (!pf) return 0;
    int matched = 0;
    while (fgets(line, sizeof(line), pf)) {
        char name[SHIM_PKG_LEN];
        unsigned long pkg_uid = 0;
        if (sscanf(line, "%127s %lu", name, &pkg_uid) != 2) continue;
        if (pkg_uid != uid) continue;
        matched++;
        int listed = 0;
        for (int i = 0; i < non; i++)
            if (strcmp(on[i], name) == 0) { listed = 1; break; }
        if (!listed) {
            fclose(pf);
            return 0;
        }
    }
    fclose(pf);
    return matched > 0 ? 1 : 0;
}

static int shim_ksu_ioctl(int fd, unsigned int request, void *arg) {
    (void)fd;
    if (!arg) {
        errno = EFAULT;
        return -1;
    }
    switch (request) {
    case SHIM_KSU_IOCTL_GET_INFO: {
        struct shim_ksu_get_info *info = arg;
        info->version = (uint32_t)shim_ksu_version();
        info->flags = 0;
        info->features = 0;
        return 0;
    }
    case SHIM_KSU_IOCTL_UID_GRANTED_ROOT: {
        struct shim_ksu_uid_flag *cmd = arg;
        cmd->flag = (uint8_t)shim_uid_granted_root(cmd->uid);
        return 0;
    }
    case SHIM_KSU_IOCTL_UID_SHOULD_UMOUNT: {
        struct shim_ksu_uid_flag *cmd = arg;
        cmd->flag = (uint8_t)shim_uid_should_umount(cmd->uid);
        return 0;
    }
    case SHIM_KSU_IOCTL_GET_MANAGER_UID: {
        struct shim_ksu_manager_uid *cmd = arg;
        cmd->uid = (uint32_t)shim_ksu_manager_uid();
        return 0;
    }
    case SHIM_KSU_IOCTL_SET_FEATURE:
        return 0;
    default:
        errno = ENOTTY;
        return -1;
    }
}

/* Linux resets cwd to / when setns() joins a mount namespace that does not
 * contain the cwd's vfsmount. The shim runs module ELFs from a private clone
 * of init's mount table, so a daemon that switches to /proc/1/ns/mnt and then
 * keeps opening files relative to its module directory (Zygisk Next's
 * zygiskd does this for machikado verification) loses its cwd and sees ENOENT.
 * Preserve cwd across a successful mount-namespace switch for trampolined
 * module ELFs, matching the real KernelSU post-fs-data environment where no
 * private mount clone exists. */
static int shim_setns_preserve(int fd, int nstype) {
    const char *real = getenv("JB_EXEC_REAL");
    char saved[PATH_MAX];
    saved[0] = 0;
    int preserve = 0;
    if (real && *real && (nstype == 0 || nstype == CLONE_NEWNS)) {
        char link[64], target[64];
        snprintf(link, sizeof(link), "/proc/self/fd/%d", fd);
        long n = shim_raw_syscall(SYS_readlinkat, AT_FDCWD, (long)link,
                                  (long)target, sizeof(target) - 1, 0, 0);
        if (n > 0 && (size_t)n < sizeof(target)) {
            target[n] = 0;
            if (strncmp(target, "mnt:[", 5) == 0 && getcwd(saved, sizeof(saved)))
                preserve = 1;
        }
    }
    long rc = shim_raw_syscall(SYS_setns, fd, nstype, 0, 0, 0, 0);
    if (rc == 0 && preserve && saved[0]) {
        char now[PATH_MAX];
        if (!getcwd(now, sizeof(now)) || strcmp(now, saved) != 0)
            (void)chdir(saved);
    }
    if (rc < 0) return -1;
    return 0;
}

long syscall(long number, ...) {
    va_list ap;
    va_start(ap, number);
    long a0 = va_arg(ap, long);
    long a1 = va_arg(ap, long);
    long a2 = va_arg(ap, long);
    long a3 = va_arg(ap, long);
    long a4 = va_arg(ap, long);
    long a5 = va_arg(ap, long);
    va_end(ap);
    if (number == SYS_reboot && (unsigned long)a0 == SHIM_KSU_MAGIC1 &&
        (unsigned long)a1 == SHIM_KSU_MAGIC2 && a2 == 0 && a3 != 0) {
        int fd = shim_ksu_alloc_fd();
        if (fd < 0) {
            errno = EMFILE;
            return -1;
        }
        *(int *)(uintptr_t)a3 = fd;
        return 0;
    }
    if (number == SYS_setns) return shim_setns_preserve((int)a0, (int)a1);
    return shim_raw_syscall(number, a0, a1, a2, a3, a4, a5);
}

int ioctl(int fd, int request, ...) {
    va_list ap;
    va_start(ap, request);
    unsigned long arg = va_arg(ap, unsigned long);
    va_end(ap);
    if (shim_ksu_fd_tracked(fd))
        return shim_ksu_ioctl(fd, (unsigned int)request, (void *)arg);
    return (int)shim_raw_syscall(SYS_ioctl, fd, (unsigned int)request, (long)arg, 0, 0, 0);
}

int close(int fd) {
    for (int i = 0; i < SHIM_KSU_MAX_FDS; i++) {
        if (shim_ksu_fds[i] == fd && fd >= 0) shim_ksu_fds[i] = -1;
    }
    return (int)shim_raw_syscall(SYS_close, fd, 0, 0, 0, 0, 0);
}

__attribute__((constructor)) static void shim_ksu_init(void) {
    for (int i = 0; i < SHIM_KSU_MAX_FDS; i++) shim_ksu_fds[i] = -1;
}

/* Returns 0 only when this process is in a mount namespace whose mounts are all
 * private (no propagation to peers). Sets JB_EXEC_NS=1 on success. */
static int shim_ensure_ns(void) {
    const char *on = getenv("JB_EXEC_SHIM");
    if (!on || !*on || strcmp(on, "0") == 0) return -1;
    if (geteuid() != 0) return -1;
    /* A su shell enters the namespace selected by its root profile. Keep that
     * namespace exactly (caller/global/individual) instead of making a copy;
     * shim_exec still unshares privately before any trampoline bind mount. */
    const char *keep = getenv("JB_EXEC_KEEP_NS");
    if (keep && *keep && strcmp(keep, "0") != 0) return -1;
    const char *done = getenv("JB_EXEC_NS");
    if (done && strcmp(done, "1") == 0) return 0;
    if (syscall(SYS_unshare, CLONE_NEWNS) != 0) return -1;
    if (syscall(SYS_mount, NULL, "/", NULL, MS_REC | MS_PRIVATE, NULL) != 0)
        return -1;
    setenv("JB_EXEC_NS", "1", 1);
    return 0;
}

__attribute__((constructor)) static void shim_ctor(void) { (void)shim_ensure_ns(); }

/* Give the exec'ing process its own copy of the mount table before replacing
 * the trampoline mount. The process tree shares one private mount namespace,
 * so mounting over /system/bin/logcat in place races with every other process
 * (a busybox pipeline can exec /proc/self/exe in several children at once). */
static int shim_unshare_exec_ns(void) {
    if (syscall(SYS_unshare, CLONE_NEWNS) != 0) return -1;
    if (syscall(SYS_mount, NULL, "/", NULL, MS_REC | MS_PRIVATE, NULL) != 0)
        return -1;
    return 0;
}

/* Module ELF helpers locate their module directory from /proc/self/exe (for
 * example NyaZygisk derives $MODDIR from .../bin/zygisk-ptrace64). The
 * trampoline runs the real file through /system/bin/logcat, so without this
 * readlink returns /system/bin/logcat and the module directory becomes
 * /system. JB_EXEC_REAL carries the real module path across the trampoline
 * exec; readlink reports it only when the current executable is that same
 * inode, so a leaked value cannot misreport another binary. */
static int shim_is_self_exe(const char *path) {
    if (!path) return 0;
    if (strcmp(path, "/proc/self/exe") == 0 ||
        strcmp(path, "/proc/thread-self/exe") == 0)
        return 1;
    if (strncmp(path, "/proc/", 6) == 0) {
        char self_path[64];
        snprintf(self_path, sizeof(self_path), "/proc/%ld/exe", (long)getpid());
        if (strcmp(path, self_path) == 0) return 1;
    }
    return 0;
}

static int shim_self_exe_matches(const char *real) {
    if (!real || !*real) return 0;
    struct stat cur, target;
    return stat("/proc/self/exe", &cur) == 0 && stat(real, &target) == 0 &&
           cur.st_dev == target.st_dev && cur.st_ino == target.st_ino;
}

static ssize_t shim_readlink_common(int dirfd, const char *path, char *buf, size_t bufsiz) {
    const char *real = getenv("JB_EXEC_REAL");
    if (real && *real && buf && bufsiz > 0 && shim_is_self_exe(path) &&
        shim_self_exe_matches(real)) {
        size_t len = strlen(real);
        if (len > bufsiz) len = bufsiz;
        memcpy(buf, real, len);
        return (ssize_t)len;
    }
    return (ssize_t)syscall(SYS_readlinkat, dirfd, path, buf, bufsiz);
}

ssize_t readlink(const char *path, char *buf, size_t bufsiz) {
    return shim_readlink_common(AT_FDCWD, path, buf, bufsiz);
}

ssize_t readlinkat(int dirfd, const char *path, char *buf, size_t bufsiz) {
    return shim_readlink_common(dirfd, path, buf, bufsiz);
}

/* Zygisk Next resolves its module directory with std::fs::canonicalize on
 * /proc/self/exe (libc realpath) and then opens machikado, mazoku and every
 * signed file relative to that directory. Under the trampoline the kernel
 * reports /system/bin/logcat, so realpath yielded /system/bin/logcat and the
 * daemon looked for /system/machikado, aborted with "Module files corrupted"
 * and self-disabled. Rewrite realpath for this executable's own /proc exe
 * magic links to the real module path, with the same inode guard as readlink
 * so a leaked JB_EXEC_REAL cannot misreport another binary. */
typedef char *(*shim_realpath_fn)(const char *, char *);
char *realpath(const char *path, char *resolved) {
    static shim_realpath_fn next;
    const char *real = getenv("JB_EXEC_REAL");
    if (real && *real && path && shim_is_self_exe(path) && shim_self_exe_matches(real)) {
        size_t len = strlen(real);
        if (len + 1 > PATH_MAX) {
            errno = ENAMETOOLONG;
            return NULL;
        }
        if (!resolved) {
            resolved = malloc(len + 1);
            if (!resolved) {
                errno = ENOMEM;
                return NULL;
            }
        }
        memcpy(resolved, real, len + 1);
        return resolved;
    }
    if (!next) next = (shim_realpath_fn)dlsym(RTLD_NEXT, "realpath");
    if (next) return next(path, resolved);
    errno = ENOENT;
    return NULL;
}

/* AT_EXECFN is the kernel's exec filename and also points at the trampoline
 * (/system/bin/logcat) for the same reason as /proc/self/exe. Zygisk Next
 * reads it while preparing the init payload; report the real module binary. */
typedef unsigned long (*shim_getauxval_fn)(unsigned long);
unsigned long getauxval(unsigned long type) {
    static shim_getauxval_fn next;
    const char *real = getenv("JB_EXEC_REAL");
    if (!next) next = (shim_getauxval_fn)dlsym(RTLD_NEXT, "getauxval");
    if (type == AT_EXECFN && real && *real && shim_self_exe_matches(real))
        return (unsigned long)(uintptr_t)real;
    return next ? next(type) : 0;
}

int setns(int fd, int nstype) {
    return shim_setns_preserve(fd, nstype);
}

static int shim_elf_bits(const char *path) {
    unsigned char hdr[5];
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return 0;
    ssize_t n = read(fd, hdr, sizeof(hdr));
    close(fd);
    if (n != (ssize_t)sizeof(hdr) || memcmp(hdr, "\x7f" "ELF", 4) != 0) return 0;
    if (hdr[4] == 1) return 32;
    if (hdr[4] == 2) return 64;
    return 0;
}

/* srmd exports both shim paths; keep the deployed default for direct use. */
static const char *shim_preload_path(int bits) {
    const char *env = bits == 32 ? getenv("SRM_EXECSHIM32") : getenv("SRM_EXECSHIM");
    if (env && *env) return env;
    return bits == 32 ? "/data/local/tmp/srm/libexecshim32.so"
                      : "/data/local/tmp/srm/libexecshim.so";
}

struct shim_env_owned {
    char *items[8];
    int count;
};

static char *shim_owned_alloc(struct shim_env_owned *owned, size_t n) {
    if (owned->count >= 8) return NULL;
    char *p = malloc(n);
    if (p) owned->items[owned->count++] = p;
    return p;
}

static void shim_owned_free(struct shim_env_owned *owned) {
    for (int i = 0; i < owned->count; i++) free(owned->items[i]);
    owned->count = 0;
}

/* Returns the ELF class a libexecshim preload name belongs to, or 0. */
static int shim_preload_bits(const char *s, size_t len) {
    const char *base = s;
    for (size_t i = 0; i < len; i++)
        if (s[i] == '/') base = s + i + 1;
    size_t blen = (size_t)(s + len - base);
    if (blen == sizeof("libexecshim32.so") - 1 &&
        memcmp(base, "libexecshim32.so", blen) == 0)
        return 32;
    if (blen == sizeof("libexecshim.so") - 1 &&
        memcmp(base, "libexecshim.so", blen) == 0)
        return 64;
    return 0;
}

static int shim_preload_append(char *out, size_t cap, size_t *off,
                               const char *s, size_t len) {
    size_t sep = *off ? 1 : 0;
    if (*off + sep + len + 1 > cap) return -1;
    if (sep) out[(*off)++] = ':';
    memcpy(out + *off, s, len);
    *off += len;
    return 0;
}

/* Rewrites only libexecshim entries whose ELF class differs from `bits`.
 * A mismatched entry becomes `replacement` (or is removed when replacement is
 * NULL). Other preload entries, such as libjailbreak.so, are kept. */
static int shim_rewrite_preload(const char *val, int bits, const char *replacement,
                                char *out, size_t cap, int *changed) {
    *changed = 0;
    size_t o = 0;
    const char *p = val;
    while (*p) {
        while (*p == ':' || *p == ' ' || *p == '\t') p++;
        if (!*p) break;
        const char *start = p;
        while (*p && *p != ':' && *p != ' ' && *p != '\t') p++;
        size_t len = (size_t)(p - start);
        int entry_bits = shim_preload_bits(start, len);
        if (entry_bits && entry_bits != bits) {
            *changed = 1;
            if (replacement &&
                shim_preload_append(out, cap, &o, replacement, strlen(replacement)) != 0)
                return -1;
        } else if (shim_preload_append(out, cap, &o, start, len) != 0) {
            return -1;
        }
    }
    out[o] = 0;
    return 0;
}

/* Copies envp, replacing JB_EXEC_REAL with `real` (or removing it when real
 * is NULL) and fixing any LD_PRELOAD shim that does not match `bits`. */
static char **shim_env_build(char *const envp[], const char *real, int bits,
                             struct shim_env_owned *owned) {
    int fix_preload = bits == 32 || bits == 64;
    const char *preload = NULL;
    if (fix_preload) {
        preload = shim_preload_path(bits);
        if (access(preload, R_OK) != 0) preload = NULL;
    }
    int count = 0, has_real = 0;
    for (; envp && envp[count]; count++) {
        if (strncmp(envp[count], "JB_EXEC_REAL=", 13) == 0) has_real = 1;
    }
    if (!fix_preload && !real && !has_real) return (char **)envp;
    char **out = calloc((size_t)count + 2, sizeof(char *));
    if (!out) return NULL;
    int j = 0;
    for (int i = 0; i < count; i++) {
        if (strncmp(envp[i], "JB_EXEC_REAL=", 13) == 0) continue;
        if (fix_preload && strncmp(envp[i], "LD_PRELOAD=", 11) == 0) {
            char buf[PATH_MAX];
            int changed = 0;
            if (shim_rewrite_preload(envp[i] + 11, bits, preload, buf, sizeof(buf), &changed) != 0) {
                free(out);
                return NULL;
            }
            if (changed) {
                if (buf[0]) {
                    size_t n = 11 + strlen(buf) + 1;
                    char *entry = shim_owned_alloc(owned, n);
                    if (!entry) { free(out); return NULL; }
                    snprintf(entry, n, "LD_PRELOAD=%s", buf);
                    out[j++] = entry;
                }
                continue;
            }
        }
        out[j++] = envp[i];
    }
    if (real) {
        size_t n = 13 + strlen(real) + 1;
        char *entry = shim_owned_alloc(owned, n);
        if (!entry) { free(out); return NULL; }
        snprintf(entry, n, "JB_EXEC_REAL=%s", real);
        out[j++] = entry;
    }
    out[j] = NULL;
    return out;
}

static int shim_exec_env(const char *path, char *const argv[], char *const envp[],
                         const char *real, int bits) {
    extern char **environ;
    struct shim_env_owned owned = {0};
    char **orig = envp ? (char **)envp : environ;
    char **env = shim_env_build(orig, real, bits, &owned);
    if (!env) {
        shim_owned_free(&owned);
        errno = ENOMEM;
        return -1;
    }
    syscall(SYS_execve, path, argv, env);
    int saved = errno;
    if (env != orig) {
        free(env);
        shim_owned_free(&owned);
    }
    errno = saved;
    return -1;
}

/* True only for executables DEFEX SafePlace allows a uid-0 task to exec.
 * Symlinks are resolved first: toybox applets (/system/bin/sed, ...) resolve
 * to /system/bin/toybox and pass through untouched. A standalone system ELF
 * that is not on the list (ziptool/unzip, awk, ...) is translated through the
 * trampoline like a module ELF. */
static int is_defex_allowed(const char *path) {
    static const char *const allowed[] = {
        "/system/bin/sh", "/system/bin/toybox", "/system/bin/logcat",
        "/system/bin/dumpstate", "/system/bin/app_process64",
        "/system/bin/app_process32", NULL
    };
    char resolved[4096];
    const char *real = realpath(path, resolved) ? resolved : path;
    for (int i = 0; allowed[i]; i++)
        if (strcmp(real, allowed[i]) == 0) return 1;
    return 0;
}

static int is_script(const char *path) {
    char buf[2] = {0, 0};
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return 0;
    ssize_t n = read(fd, buf, 2);
    close(fd);
    return n == 2 && buf[0] == '#' && buf[1] == '!';
}

/* Builds argv for `/system/bin/sh <path> [args...]`. */
static char **script_argv(const char *path, char *const argv[]) {
    size_t argc = 0;
    while (argv && argv[argc]) argc++;
    char **out = calloc(argc + 3, sizeof(char *));
    if (!out) return NULL;
    out[0] = (char *)"sh";
    out[1] = (char *)path;
    for (size_t i = 1; i < argc; i++) out[i + 1] = argv[i];
    out[argc + 1] = NULL;
    return out;
}

static long shim_exec(const char *path, char *const argv[], char *const envp[]) {
    if (geteuid() != 0) return -1;
    const char *on = getenv("JB_EXEC_SHIM");
    if (!on || !*on || strcmp(on, "0") == 0) return -1;

    /* BusyBox ash standalone re-execs /proc/self/exe for every applet child.
     * When the trampoline path already is this executable's file (the common
     * case after the first trampoline exec), exec the allowlisted trampoline
     * path directly instead of unmounting and remounting it in every child. */
    if (shim_is_self_exe(path)) {
        struct stat self, tramp;
        if (stat("/proc/self/exe", &self) == 0 &&
            stat(SHIM_TRAMPOLINE, &tramp) == 0 &&
            self.st_dev == tramp.st_dev && self.st_ino == tramp.st_ino) {
            const char *real = getenv("JB_EXEC_REAL");
            shim_exec_env(SHIM_TRAMPOLINE, argv, envp,
                          (real && *real) ? real : NULL, SHIM_SELF_BITS);
            return -1;
        }
    }

    /* Allowlisted executables run as they are; drop any stale module path. */
    if (is_defex_allowed(path)) {
        shim_exec_env(path, argv, envp, NULL, shim_elf_bits(path));
        return -1;
    }

    /* Script: exec the allowlisted shell with the script as an argument. */
    if (is_script(path)) {
        char **sargv = script_argv(path, argv);
        if (sargv) {
            shim_exec_env("/system/bin/sh", sargv, envp, NULL,
                          shim_elf_bits("/system/bin/sh"));
            free(sargv);
            return -1;
        }
    }

    /* An ELF needs a bind mount in a mount namespace private to this exec, so
     * the trampoline mount never propagates into init's namespace and never
     * races with another process's trampoline mount. */
    if (shim_unshare_exec_ns() != 0) return -1;

    char abs[4096];
    if (path[0] == '/') {
        snprintf(abs, sizeof(abs), "%s", path);
    } else {
        char cwd[2048];
        if (!getcwd(cwd, sizeof(cwd))) return -1;
        snprintf(abs, sizeof(abs), "%s/%s", cwd, path);
    }

    /* Resolve symlinks (e.g. /system/bin/unzip -> ziptool) before binding. */
    char resolved[4096];
    if (realpath(abs, resolved)) snprintf(abs, sizeof(abs), "%s", resolved);

    /* Replace any previous trampoline mount in our private namespace. */
    (void)syscall(SYS_umount2, SHIM_TRAMPOLINE, MNT_DETACH);
    if (syscall(SYS_mount, abs, SHIM_TRAMPOLINE, NULL, MS_BIND, NULL) != 0)
        return -1;

    int target_bits = shim_elf_bits(abs);
    char **eargv = NULL;
    if (!argv || !argv[0]) {
        eargv = calloc(2, sizeof(char *));
        if (!eargv) return -1;
        eargv[0] = (char *)abs;
    }
    shim_exec_env(SHIM_TRAMPOLINE, eargv ? eargv : argv, envp, abs, target_bits);
    free(eargv);
    return -1;
}

int execve(const char *path, char *const argv[], char *const envp[]) {
    errno = 0;
    if (shim_exec(path, argv, envp) != -1) return -1;
    return (int)syscall(SYS_execve, path, argv, envp);
}

int execv(const char *path, char *const argv[]) {
    extern char **environ;
    int rc = execve(path, argv, environ);
    return rc;
}

int execvp(const char *file, char *const argv[]) {
    /* PATH resolution without libc helpers: try direct path, then $PATH. */
    if (strchr(file, '/')) return execv(file, argv);
    const char *path = getenv("PATH");
    if (!path) path = "/system/bin:/system/xbin";
    char cand[4096];
    const char *p = path;
    while (p && *p) {
        const char *colon = strchr(p, ':');
        size_t n = colon ? (size_t)(colon - p) : strlen(p);
        if (n > 0 && n + strlen(file) + 2 < sizeof(cand)) {
            memcpy(cand, p, n);
            cand[n] = '/';
            strcpy(cand + n + 1, file);
            execv(cand, argv);
            if (errno != ENOENT && errno != ENOTDIR) return -1;
        }
        p = colon ? colon + 1 : NULL;
    }
    errno = ENOENT;
    return -1;
}

int execvpe(const char *file, char *const argv[], char *const envp[]) {
    if (strchr(file, '/')) return execve(file, argv, envp);
    const char *path = getenv("PATH");
    if (!path) path = "/system/bin:/system/xbin";
    char cand[4096];
    const char *p = path;
    while (p && *p) {
        const char *colon = strchr(p, ':');
        size_t n = colon ? (size_t)(colon - p) : strlen(p);
        if (n > 0 && n + strlen(file) + 2 < sizeof(cand)) {
            memcpy(cand, p, n);
            cand[n] = '/';
            strcpy(cand + n + 1, file);
            execve(cand, argv, envp);
            if (errno != ENOENT && errno != ENOTDIR) return -1;
        }
        p = colon ? colon + 1 : NULL;
    }
    errno = ENOENT;
    return -1;
}
