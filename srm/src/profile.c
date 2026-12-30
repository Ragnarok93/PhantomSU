/* Root profiles and su option payloads.
 *
 * KernelSU-Next applies a per-app root profile in the kernel when a process
 * escapes to root. PhantomSU has no kernel hook, so the same fields are kept in
 * a daemon-owned text store and applied in userspace by the trusted su_exec
 * helper right before it starts the requested shell. This file is shared by
 * srmd, the srm/su clients and the host tests; it never executes anything.
 */
#include "srm.h"

#include <ctype.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

#define SRM_SU_PAYLOAD_MAGIC "\x1eSRM_SU1\n"

uint64_t srm_caps_full(void) {
    int last = 40;
    FILE *f = fopen("/proc/sys/kernel/cap_last_cap", "re");
    if (f) {
        int v = -1;
        if (fscanf(f, "%d", &v) == 1 && v >= 0 && v < 64) last = v;
        fclose(f);
    }
    if (last >= 63) return ~(uint64_t)0;
    return ((uint64_t)1 << (last + 1)) - 1;
}

static const char *ns_name(int ns) {
    switch (ns) {
    case SRM_NS_INHERITED: return "inherit";
    case SRM_NS_GLOBAL: return "global";
    case SRM_NS_INDIVIDUAL: return "individual";
    default: return "?";
    }
}

int srm_profile_key_valid(const char *key) {
    if (!key || !*key) return 0;
    if (!strcmp(key, "default")) return 1;
    return srm_package_valid(key);
}

void srm_root_profile_defaults(struct srm_root_profile *out) {
    if (!out) return;
    memset(out, 0, sizeof(*out));
    out->uid = 0;
    out->gid = 0;
    out->groups_count = 1;
    out->groups[0] = 0;
    out->caps = srm_caps_full();
    snprintf(out->context, sizeof(out->context), "u:r:su:s0");
    out->namespaces = SRM_NS_INHERITED;
    out->flags = 0;
}

int srm_selinux_context_valid(const char *ctx) {
    if (!ctx || !*ctx || strlen(ctx) >= SRM_SELINUX_DOMAIN) return 0;
    int parts = 1;
    int len = 0;
    for (const char *p = ctx; *p; p++) {
        unsigned char c = (unsigned char)*p;
        if (c == ':') {
            if (len == 0) return 0;
            parts++;
            len = 0;
            continue;
        }
        if (!(isalnum(c) || c == '_' || c == '.' || c == '-')) return 0;
        len++;
    }
    if (len == 0) return 0;
    return parts == 3 || parts == 4;
}

static int parse_bounded_int(const char *s, int *out) {
    if (!s || !*s) return -1;
    long v = 0;
    for (const char *p = s; *p; p++) {
        if (*p < '0' || *p > '9') return -1;
        v = v * 10 + (*p - '0');
        if (v > 99999) return -1;
    }
    *out = (int)v;
    return 0;
}

static int parse_hex64(const char *s, uint64_t *out) {
    if (!s || !*s) return -1;
    if (!strcmp(s, "full")) {
        *out = srm_caps_full();
        return 0;
    }
    if (s[0] == '0' && (s[1] == 'x' || s[1] == 'X')) s += 2;
    if (!*s || strlen(s) > 16) return -1;
    uint64_t v = 0;
    for (const char *p = s; *p; p++) {
        unsigned char c = (unsigned char)*p;
        int d;
        if (c >= '0' && c <= '9') d = c - '0';
        else if (c >= 'a' && c <= 'f') d = c - 'a' + 10;
        else if (c >= 'A' && c <= 'F') d = c - 'A' + 10;
        else return -1;
        v = (v << 4) | (uint64_t)d;
    }
    *out = v;
    return 0;
}

static int parse_groups_list(const char *s, int *groups, int *count,
                             char *err, size_t errlen) {
    *count = 0;
    if (!s || !*s || !strcmp(s, "-")) return 0;
    char buf[SRM_MAX_LINE];
    if (strlen(s) >= sizeof(buf)) {
        if (err && errlen) snprintf(err, errlen, "groups list too long");
        return -1;
    }
    snprintf(buf, sizeof(buf), "%s", s);
    char *save = NULL;
    for (char *t = strtok_r(buf, ",", &save); t; t = strtok_r(NULL, ",", &save)) {
        if (*count >= SRM_MAX_GROUPS) {
            if (err && errlen) snprintf(err, errlen, "too many groups (max %d)", SRM_MAX_GROUPS);
            return -1;
        }
        int g = 0;
        if (parse_bounded_int(t, &g) != 0) {
            if (err && errlen) snprintf(err, errlen, "invalid gid: %s", t);
            return -1;
        }
        groups[(*count)++] = g;
    }
    /* strtok skips empty fields; reject a trailing/double comma explicitly. */
    if (strstr(s, ",,") || s[0] == ',' || s[strlen(s) - 1] == ',') {
        if (err && errlen) snprintf(err, errlen, "empty group entry");
        return -1;
    }
    return 0;
}

static void sort_groups(struct srm_root_profile *p) {
    for (int i = 1; i < p->groups_count; i++) {
        int v = p->groups[i];
        int j = i - 1;
        while (j >= 0 && p->groups[j] > v) {
            p->groups[j + 1] = p->groups[j];
            j--;
        }
        p->groups[j + 1] = v;
    }
}

int srm_root_profile_validate(const struct srm_root_profile *p, char *err, size_t errlen) {
    if (!p) return -1;
    if (p->uid < 0 || p->uid > 99999 || p->gid < 0 || p->gid > 99999) {
        if (err && errlen) snprintf(err, errlen, "uid/gid out of range");
        return -1;
    }
    if (p->groups_count < 0 || p->groups_count > SRM_MAX_GROUPS) {
        if (err && errlen) snprintf(err, errlen, "groups count out of range");
        return -1;
    }
    for (int i = 0; i < p->groups_count; i++) {
        if (p->groups[i] < 0 || p->groups[i] > 99999) {
            if (err && errlen) snprintf(err, errlen, "group id out of range");
            return -1;
        }
    }
    uint64_t full = srm_caps_full();
    if (p->caps & ~full) {
        if (err && errlen) snprintf(err, errlen, "capability bits above kernel maximum");
        return -1;
    }
    if (!srm_selinux_context_valid(p->context)) {
        if (err && errlen) snprintf(err, errlen, "invalid SELinux context");
        return -1;
    }
    if (p->namespaces != SRM_NS_INHERITED && p->namespaces != SRM_NS_GLOBAL &&
        p->namespaces != SRM_NS_INDIVIDUAL) {
        if (err && errlen) snprintf(err, errlen, "invalid mount namespace mode");
        return -1;
    }
    if (p->flags & ~(uint64_t)SRM_PROFILE_FLAG_NO_NEW_PRIVS) {
        if (err && errlen) snprintf(err, errlen, "unknown profile flags");
        return -1;
    }
    return 0;
}

int srm_root_profile_parse(struct srm_root_profile *p, const char *spec,
                           char *err, size_t errlen) {
    if (!p) return -1;
    srm_root_profile_defaults(p);
    if (!spec || !*spec) return 0;
    char buf[2048];
    if (strlen(spec) >= sizeof(buf)) {
        if (err && errlen) snprintf(err, errlen, "profile specification too long");
        return -1;
    }
    snprintf(buf, sizeof(buf), "%s", spec);
    char *save = NULL;
    for (char *tok = strtok_r(buf, "; \t\r\n", &save); tok;
         tok = strtok_r(NULL, "; \t\r\n", &save)) {
        if (!*tok) continue;
        char *eq = strchr(tok, '=');
        if (!eq || eq == tok) {
            if (err && errlen) snprintf(err, errlen, "expected key=value: %s", tok);
            return -1;
        }
        *eq = 0;
        const char *k = tok;
        const char *v = eq + 1;
        if (!strcmp(k, "uid")) {
            if (parse_bounded_int(v, &p->uid) != 0) {
                if (err && errlen) snprintf(err, errlen, "invalid uid: %s", v);
                return -1;
            }
        } else if (!strcmp(k, "gid")) {
            if (parse_bounded_int(v, &p->gid) != 0) {
                if (err && errlen) snprintf(err, errlen, "invalid gid: %s", v);
                return -1;
            }
        } else if (!strcmp(k, "groups")) {
            if (parse_groups_list(v, p->groups, &p->groups_count, err, errlen) != 0)
                return -1;
        } else if (!strcmp(k, "caps")) {
            if (parse_hex64(v, &p->caps) != 0) {
                if (err && errlen) snprintf(err, errlen, "invalid caps: %s", v);
                return -1;
            }
        } else if (!strcmp(k, "ctx") || !strcmp(k, "context")) {
            if (strlen(v) >= sizeof(p->context)) {
                if (err && errlen) snprintf(err, errlen, "SELinux context too long");
                return -1;
            }
            snprintf(p->context, sizeof(p->context), "%s", v);
        } else if (!strcmp(k, "ns") || !strcmp(k, "namespace")) {
            if (!strcmp(v, "inherit") || !strcmp(v, "0")) p->namespaces = SRM_NS_INHERITED;
            else if (!strcmp(v, "global") || !strcmp(v, "1")) p->namespaces = SRM_NS_GLOBAL;
            else if (!strcmp(v, "individual") || !strcmp(v, "2")) p->namespaces = SRM_NS_INDIVIDUAL;
            else {
                if (err && errlen) snprintf(err, errlen, "invalid namespace: %s", v);
                return -1;
            }
        } else if (!strcmp(k, "flags")) {
            if (!strcmp(v, "no_new_privs")) {
                p->flags = SRM_PROFILE_FLAG_NO_NEW_PRIVS;
            } else if (!strcmp(v, "none")) {
                p->flags = 0;
            } else {
                uint64_t f = 0;
                if (parse_hex64(v, &f) != 0) {
                    if (err && errlen) snprintf(err, errlen, "invalid flags: %s", v);
                    return -1;
                }
                p->flags = f;
            }
        } else {
            if (err && errlen) snprintf(err, errlen, "unknown profile field: %s", k);
            return -1;
        }
    }
    sort_groups(p);
    return srm_root_profile_validate(p, err, errlen);
}

static void groups_text(const struct srm_root_profile *p, char *out, size_t cap) {
    if (p->groups_count <= 0) {
        snprintf(out, cap, "-");
        return;
    }
    size_t off = 0;
    out[0] = 0;
    for (int i = 0; i < p->groups_count && off + 8 < cap; i++) {
        int n = snprintf(out + off, cap - off, "%s%d", i ? "," : "", p->groups[i]);
        if (n < 0) break;
        off += (size_t)n;
    }
}

int srm_root_profile_format(const struct srm_root_profile *p, char *out, size_t cap) {
    if (!p || !out || cap == 0) return -1;
    char groups[SRM_MAX_GROUPS * 8];
    groups_text(p, groups, sizeof(groups));
    int n = snprintf(out, cap,
                     "uid=%d;gid=%d;groups=%s;caps=%llx;ctx=%s;ns=%s;flags=%llx",
                     p->uid, p->gid, groups,
                     (unsigned long long)p->caps, p->context, ns_name(p->namespaces),
                     (unsigned long long)p->flags);
    return (n > 0 && (size_t)n < cap) ? 0 : -1;
}

int srm_profile_line(const char *key, const struct srm_root_profile *p, int custom,
                     char *out, size_t cap) {
    if (!key || !p || !out || cap == 0) return -1;
    char groups[SRM_MAX_GROUPS * 8];
    groups_text(p, groups, sizeof(groups));
    int n = snprintf(out, cap,
                     "%s custom=%d uid=%d gid=%d groups=%s caps=%llx ctx=%s ns=%s flags=%llx",
                     key, custom ? 1 : 0, p->uid, p->gid, groups,
                     (unsigned long long)p->caps, p->context, ns_name(p->namespaces),
                     (unsigned long long)p->flags);
    return (n > 0 && (size_t)n < cap) ? 0 : -1;
}

void srm_profiles_init(struct srm_profiles *ps) {
    if (!ps) return;
    ps->items = NULL;
    ps->count = 0;
    ps->cap = 0;
}

void srm_profiles_free(struct srm_profiles *ps) {
    if (!ps) return;
    free(ps->items);
    ps->items = NULL;
    ps->count = ps->cap = 0;
}

static int profiles_grow(struct srm_profiles *ps) {
    if (ps->count < ps->cap) return 0;
    size_t cap = ps->cap ? ps->cap * 2 : 8;
    struct srm_profile_entry *items = realloc(ps->items, cap * sizeof(*items));
    if (!items) return -1;
    ps->items = items;
    ps->cap = cap;
    return 0;
}

const struct srm_profile_entry *srm_profiles_find(const struct srm_profiles *ps,
                                                  const char *key) {
    if (!ps || !key) return NULL;
    for (size_t i = 0; i < ps->count; i++)
        if (!strcmp(ps->items[i].key, key)) return &ps->items[i];
    return NULL;
}

int srm_profiles_set(struct srm_profiles *ps, const char *key,
                     const struct srm_root_profile *root) {
    if (!ps || !srm_profile_key_valid(key) || !root) return -1;
    char err[128] = {0};
    if (srm_root_profile_validate(root, err, sizeof(err)) != 0) return -1;
    for (size_t i = 0; i < ps->count; i++) {
        if (!strcmp(ps->items[i].key, key)) {
            ps->items[i].root = *root;
            return 0;
        }
    }
    if (profiles_grow(ps) != 0) return -1;
    struct srm_profile_entry *e = &ps->items[ps->count++];
    memset(e, 0, sizeof(*e));
    snprintf(e->key, sizeof(e->key), "%s", key);
    e->root = *root;
    return 0;
}

int srm_profiles_remove(struct srm_profiles *ps, const char *key) {
    if (!ps || !key) return 0;
    size_t out = 0;
    int removed = 0;
    for (size_t i = 0; i < ps->count; i++) {
        if (!strcmp(ps->items[i].key, key)) {
            removed = 1;
            continue;
        }
        if (out != i) ps->items[out] = ps->items[i];
        out++;
    }
    ps->count = out;
    return removed;
}

int srm_profiles_load(struct srm_profiles *ps, const char *path,
                      char *err, size_t errlen) {
    if (!ps || !path) return -1;
    FILE *f = fopen(path, "re");
    if (!f) return errno == ENOENT ? 0 : -1;
    char line[SRM_MAX_LINE];
    int lineno = 0;
    while (fgets(line, sizeof(line), f)) {
        lineno++;
        char *p = line;
        while (*p == ' ' || *p == '\t') p++;
        if (*p == '#' || *p == '\n' || *p == '\r' || *p == 0) continue;
        if (strncmp(p, "profile", 7) != 0 || !(p[7] == ' ' || p[7] == '\t')) {
            if (err && errlen) snprintf(err, errlen, "line %d: expected profile", lineno);
            fclose(f);
            return -1;
        }
        p += 7;
        while (*p == ' ' || *p == '\t') p++;
        char *key = p;
        while (*p && *p != ' ' && *p != '\t' && *p != '\n' && *p != '\r') p++;
        size_t klen = (size_t)(p - key);
        if (klen == 0 || klen >= SRM_PKG_MAX) {
            if (err && errlen) snprintf(err, errlen, "line %d: invalid key", lineno);
            fclose(f);
            return -1;
        }
        char keybuf[SRM_PKG_MAX];
        memcpy(keybuf, key, klen);
        keybuf[klen] = 0;
        if (!srm_profile_key_valid(keybuf)) {
            if (err && errlen) snprintf(err, errlen, "line %d: invalid profile key", lineno);
            fclose(f);
            return -1;
        }
        while (*p == ' ' || *p == '\t') p++;
        size_t rl = strlen(p);
        while (rl && (p[rl - 1] == '\n' || p[rl - 1] == '\r' || p[rl - 1] == ' ' ||
                      p[rl - 1] == '\t')) p[--rl] = 0;
        struct srm_root_profile root;
        char perr[128] = {0};
        if (srm_root_profile_parse(&root, p, perr, sizeof(perr)) != 0) {
            if (err && errlen)
                snprintf(err, errlen, "line %d: %s", lineno, perr[0] ? perr : "invalid profile");
            fclose(f);
            return -1;
        }
        if (srm_profiles_set(ps, keybuf, &root) != 0) {
            if (err && errlen) snprintf(err, errlen, "line %d: cannot store profile", lineno);
            fclose(f);
            return -1;
        }
    }
    fclose(f);
    return 0;
}

int srm_profiles_save(const struct srm_profiles *ps, const char *path) {
    if (!ps || !path) return -1;
    char tmp[SRM_PATH_MAX + 8];
    if (snprintf(tmp, sizeof(tmp), "%s.tmp", path) >= (int)sizeof(tmp)) return -1;
    int fd = open(tmp, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0600);
    if (fd < 0) return -1;
    FILE *f = fdopen(fd, "we");
    if (!f) {
        close(fd);
        unlink(tmp);
        return -1;
    }
    int ok = fprintf(f, "# srm root profiles: generated, one profile per line\n") >= 0;
    for (size_t i = 0; ok && i < ps->count; i++) {
        char spec[1024];
        if (srm_root_profile_format(&ps->items[i].root, spec, sizeof(spec)) != 0 ||
            fprintf(f, "profile %s %s\n", ps->items[i].key, spec) < 0)
            ok = 0;
    }
    if (ok && fflush(f) != 0) ok = 0;
    if (ok && fsync(fileno(f)) != 0) ok = 0;
    if (fclose(f) != 0) ok = 0;
    if (!ok) {
        unlink(tmp);
        return -1;
    }
    if (rename(tmp, path) != 0) {
        unlink(tmp);
        return -1;
    }
    (void)chmod(path, 0600);
    return 0;
}

void srm_profiles_resolve(const struct srm_profiles *ps, const char *key,
                          struct srm_root_profile *out) {
    if (!out) return;
    srm_root_profile_defaults(out);
    if (!ps) return;
    const struct srm_profile_entry *def = srm_profiles_find(ps, "default");
    if (def) *out = def->root;
    if (key && *key && strcmp(key, "default") != 0) {
        const struct srm_profile_entry *e = srm_profiles_find(ps, key);
        if (e) *out = e->root;
    }
}

void srm_su_opts_init(struct srm_su_opts *o) {
    if (!o) return;
    memset(o, 0, sizeof(*o));
    snprintf(o->shell, sizeof(o->shell), "/system/bin/sh");
}

int srm_su_opts_valid(const struct srm_su_opts *o, char *err, size_t errlen) {
    if (!o) return -1;
    if (o->identity) {
        if (o->has_uid && (o->uid < 0 || o->uid > 99999)) {
            if (err && errlen) snprintf(err, errlen, "invalid uid");
            return -1;
        }
        if (o->has_gid && (o->gid < 0 || o->gid > 99999)) {
            if (err && errlen) snprintf(err, errlen, "invalid gid");
            return -1;
        }
        if (o->groups_count < 0 || o->groups_count > SRM_MAX_GROUPS) {
            if (err && errlen) snprintf(err, errlen, "too many supplementary groups");
            return -1;
        }
        for (int i = 0; i < o->groups_count; i++) {
            if (o->groups[i] < 0 || o->groups[i] > 99999) {
                if (err && errlen) snprintf(err, errlen, "invalid supplementary group");
                return -1;
            }
        }
    }
    if (o->has_context && !srm_selinux_context_valid(o->context)) {
        if (err && errlen) snprintf(err, errlen, "invalid SELinux context");
        return -1;
    }
    if (!o->shell[0] || strlen(o->shell) >= SRM_PATH_MAX) {
        if (err && errlen) snprintf(err, errlen, "invalid shell path");
        return -1;
    }
    for (const char *p = o->shell; *p; p++) {
        unsigned char c = (unsigned char)*p;
        if (c <= 0x20 || c == 0x7f) {
            if (err && errlen) snprintf(err, errlen, "invalid shell path");
            return -1;
        }
    }
    return 0;
}

int srm_su_encode_payload(const struct srm_su_opts *o, const char *cmd,
                          char *out, size_t cap) {
    if (!o || !out || cap == 0) return -1;
    char err[128] = {0};
    if (srm_su_opts_valid(o, err, sizeof(err)) != 0) return -1;
    char uid[24], gid[24], groups[SRM_MAX_GROUPS * 8];
    if (o->identity && o->has_uid) snprintf(uid, sizeof(uid), "%d", o->uid);
    else snprintf(uid, sizeof(uid), "-");
    if (o->identity && o->has_gid) snprintf(gid, sizeof(gid), "%d", o->gid);
    else snprintf(gid, sizeof(gid), "-");
    if (!o->identity || o->groups_count <= 0) {
        snprintf(groups, sizeof(groups), "-");
    } else {
        size_t go = 0;
        groups[0] = 0;
        for (int i = 0; i < o->groups_count && go + 8 < sizeof(groups); i++) {
            int n = snprintf(groups + go, sizeof(groups) - go, "%s%d",
                             i ? "," : "", o->groups[i]);
            if (n < 0) return -1;
            go += (size_t)n;
        }
    }
    int n = snprintf(out, cap,
                     SRM_SU_PAYLOAD_MAGIC
                     "identity=%d uid=%s gid=%s groups=%s ctx=%s shell=%s "
                     "login=%d preserve=%d mount_master=%d no_new_privs=%d\n",
                     o->identity ? 1 : 0, uid, gid, groups,
                     o->has_context ? o->context : "-", o->shell,
                     o->login ? 1 : 0, o->preserve_env ? 1 : 0,
                     o->mount_master ? 1 : 0, o->no_new_privs ? 1 : 0);
    if (n <= 0 || (size_t)n >= cap) return -1;
    size_t cl = cmd ? strlen(cmd) : 0;
    if ((size_t)n + cl >= cap) return -1;
    if (cl) memcpy(out + n, cmd, cl);
    out[n + cl] = 0;
    return 0;
}

/* Returns 1 when the payload was a su payload (cmd_out filled), 0 for a legacy
 * command, or -1 for a malformed su payload. */
int srm_su_decode_payload(const char *payload, struct srm_su_opts *o,
                          const char **cmd_out) {
    if (!payload || !o) return -1;
    size_t mlen = strlen(SRM_SU_PAYLOAD_MAGIC);
    if (strncmp(payload, SRM_SU_PAYLOAD_MAGIC, mlen) != 0) return 0;
    srm_su_opts_init(o);
    const char *p = payload + mlen;
    const char *nl = strchr(p, '\n');
    if (!nl) return -1;
    size_t hlen = (size_t)(nl - p);
    if (hlen >= 1024) return -1;
    char hdr[1024];
    memcpy(hdr, p, hlen);
    hdr[hlen] = 0;
    char *save = NULL;
    for (char *tok = strtok_r(hdr, " \t", &save); tok;
         tok = strtok_r(NULL, " \t", &save)) {
        char *eq = strchr(tok, '=');
        if (!eq || eq == tok) return -1;
        *eq = 0;
        const char *k = tok;
        const char *v = eq + 1;
        if (!strcmp(k, "identity")) {
            if (!strcmp(v, "1")) o->identity = 1;
            else if (!strcmp(v, "0")) o->identity = 0;
            else return -1;
        } else if (!strcmp(k, "uid")) {
            if (!strcmp(v, "-")) o->has_uid = 0;
            else if (parse_bounded_int(v, &o->uid) == 0) o->has_uid = 1;
            else return -1;
        } else if (!strcmp(k, "gid")) {
            if (!strcmp(v, "-")) o->has_gid = 0;
            else if (parse_bounded_int(v, &o->gid) == 0) o->has_gid = 1;
            else return -1;
        } else if (!strcmp(k, "groups")) {
            if (parse_groups_list(v, o->groups, &o->groups_count, NULL, 0) != 0)
                return -1;
        } else if (!strcmp(k, "ctx")) {
            if (!strcmp(v, "-")) {
                o->has_context = 0;
            } else {
                if (!srm_selinux_context_valid(v)) return -1;
                snprintf(o->context, sizeof(o->context), "%s", v);
                o->has_context = 1;
            }
        } else if (!strcmp(k, "shell")) {
            if (!v[0] || strlen(v) >= sizeof(o->shell)) return -1;
            snprintf(o->shell, sizeof(o->shell), "%s", v);
        } else if (!strcmp(k, "login") || !strcmp(k, "preserve") ||
                   !strcmp(k, "mount_master") || !strcmp(k, "no_new_privs")) {
            if (strcmp(v, "0") && strcmp(v, "1")) return -1;
            int b = v[0] == '1';
            if (!strcmp(k, "login")) o->login = b;
            else if (!strcmp(k, "preserve")) o->preserve_env = b;
            else if (!strcmp(k, "mount_master")) o->mount_master = b;
            else o->no_new_privs = b;
        } else {
            return -1;
        }
    }
    char err[128] = {0};
    if (srm_su_opts_valid(o, err, sizeof(err)) != 0) return -1;
    if (cmd_out) *cmd_out = nl + 1;
    return 1;
}

void srm_su_resolve(const struct srm_profiles *ps, const char *profile_key,
                    const struct srm_su_opts *o, pid_t caller_pid,
                    struct srm_su_exec *out) {
    if (!out) return;
    memset(out, 0, sizeof(*out));
    struct srm_root_profile root;
    srm_profiles_resolve(ps, profile_key, &root);
    out->uid = root.uid;
    out->gid = root.gid;
    out->groups_count = root.groups_count;
    for (int i = 0; i < root.groups_count && i < SRM_MAX_GROUPS; i++)
        out->groups[i] = root.groups[i];
    out->caps = root.caps;
    snprintf(out->context, sizeof(out->context), "%s", root.context);
    out->namespaces = root.namespaces;
    out->flags = root.flags;
    out->caller_pid = caller_pid > 0 ? caller_pid : 0;
    snprintf(out->shell, sizeof(out->shell), "/system/bin/sh");
    if (o) {
        if (o->identity) {
            int uid = o->has_uid ? o->uid : root.uid;
            int groups_count = o->groups_count;
            int gid = o->has_gid ? o->gid
                                 : (groups_count > 0 ? o->groups[0] : uid);
            out->uid = uid;
            out->gid = gid;
            out->groups_count = groups_count;
            for (int i = 0; i < groups_count && i < SRM_MAX_GROUPS; i++)
                out->groups[i] = o->groups[i];
        }
        if (o->has_context) snprintf(out->context, sizeof(out->context), "%s", o->context);
        if (o->mount_master) out->namespaces = SRM_NS_GLOBAL;
        if (o->no_new_privs) out->flags |= SRM_PROFILE_FLAG_NO_NEW_PRIVS;
        out->login = o->login ? 1 : 0;
        out->preserve_env = o->preserve_env ? 1 : 0;
        if (o->shell[0]) snprintf(out->shell, sizeof(out->shell), "%s", o->shell);
    }
}
