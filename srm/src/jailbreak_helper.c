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
 *              JB_RULES_FILE on top of JB_POLICY_SRC into JB_POLICY_DST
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
#include <stdarg.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <unistd.h>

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

static int op_su_exec(void) {
    const char *cmd = getenv("JB_CMD");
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
