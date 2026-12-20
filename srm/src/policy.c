/* Policy store: per-app authorization, persisted as text so it is reviewable
 * and never inherits stale permissions across a reboot by accident.
 *
 * A rule is one line: `uid <n> pkg <pkg> <allow|deny>` plus an optional duration
 * for allow rules — `once` (consumed by the first successful use) or
 * `until <epoch>`. The absolute epoch, not a countdown, is what is stored, so the
 * remaining duration survives a daemon restart and a reboot unchanged; the clock
 * decides, not the uptime of any process. */
#include "srm.h"

#include <ctype.h>
#include <errno.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

void srm_policy_init(struct srm_policy *p) {
    p->rules = NULL;
    p->count = 0;
    p->cap = 0;
}

void srm_policy_free(struct srm_policy *p) {
    free(p->rules);
    p->rules = NULL;
    p->count = p->cap = 0;
}

static int policy_grow(struct srm_policy *p) {
    if (p->count < p->cap) return 0;
    size_t cap = p->cap ? p->cap * 2 : 8;
    struct srm_rule *r = realloc(p->rules, cap * sizeof(*r));
    if (!r) return -1;
    p->rules = r;
    p->cap = cap;
    return 0;
}

static int parse_decision(const char *s, enum srm_decision *out) {
    if (strcmp(s, "allow") == 0) { *out = SRM_ALLOW; return 0; }
    if (strcmp(s, "deny") == 0) { *out = SRM_DENY; return 0; }
    return -1;
}

int srm_policy_parse_line(struct srm_policy *p, const char *line) {
    /* Format: uid <number> pkg <package> <allow|deny> [once|until <epoch>] */
    if (!line || line[0] == '#' || line[0] == '\n' || line[0] == '\0') return 0;
    char buf[SRM_MAX_LINE];
    snprintf(buf, sizeof(buf), "%s", line);
    char *save = NULL;
    char *t1 = strtok_r(buf, " \t\r\n", &save);
    char *t2 = strtok_r(NULL, " \t\r\n", &save);
    char *t3 = strtok_r(NULL, " \t\r\n", &save);
    char *t4 = strtok_r(NULL, " \t\r\n", &save);
    char *t5 = strtok_r(NULL, " \t\r\n", &save);
    if (!t1 || !t2 || !t3 || !t4 || !t5) return -1;
    if (strcmp(t1, "uid") || strcmp(t3, "pkg")) return -1;
    const char *pkg = t4;
    if (strlen(pkg) >= SRM_PKG_MAX) return -1;
    char *end = NULL;
    long uid = strtol(t2, &end, 10);
    if (!end || *end || uid < 0 || uid > 99999) return -1;
    enum srm_decision d;
    if (parse_decision(t5, &d) != 0) return -1;
    for (size_t i = 0; i < strlen(pkg); i++) {
        unsigned char c = (unsigned char)pkg[i];
        if (!(isalnum(c) || c == '.' || c == '_' || c == '-')) return -1;
    }
    time_t expires = 0;
    int once = 0;
    char *t6 = strtok_r(NULL, " \t\r\n", &save);
    if (t6) {
        if (!strcmp(t6, "once")) {
            if (strtok_r(NULL, " \t\r\n", &save)) return -1;
            once = 1;
        } else if (!strcmp(t6, "until")) {
            char *t7 = strtok_r(NULL, " \t\r\n", &save);
            if (!t7 || strtok_r(NULL, " \t\r\n", &save)) return -1;
            char *e2 = NULL;
            long long v = strtoll(t7, &e2, 10);
            if (!e2 || *e2 || v <= 0) return -1;
            expires = (time_t)v;
        } else {
            return -1;
        }
    }
    /* A duration only means something for a grant; a deny rule is permanent. */
    if ((once || expires) && d != SRM_ALLOW) return -1;
    /* Later lines win: a reloaded policy never keeps a stale duplicate. */
    return srm_policy_set_full(p, (uid_t)uid, pkg, d, expires, once);
}

int srm_policy_load(struct srm_policy *p, const char *path) {
    FILE *f = fopen(path, "re");
    if (!f) return errno == ENOENT ? 0 : -1; /* missing policy = empty policy */
    char line[SRM_MAX_LINE];
    int rc = 0;
    while (fgets(line, sizeof(line), f)) {
        if (srm_policy_parse_line(p, line) != 0) { rc = -1; break; }
    }
    fclose(f);
    return rc;
}

int srm_policy_save(const struct srm_policy *p, const char *path) {
    char tmp[SRM_PATH_MAX];
    snprintf(tmp, sizeof(tmp), "%s.tmp", path);
    FILE *f = fopen(tmp, "we");
    if (!f) return -1;
    fprintf(f, "# srm policy: generated, one rule per line\n");
    for (size_t i = 0; i < p->count; i++) {
        const struct srm_rule *r = &p->rules[i];
        fprintf(f, "uid %u pkg %s %s", (unsigned)r->uid, r->pkg,
                r->decision == SRM_ALLOW ? "allow" : "deny");
        if (r->once) fprintf(f, " once");
        else if (r->expires_at > 0) fprintf(f, " until %ld", (long)r->expires_at);
        fprintf(f, "\n");
    }
    if (fflush(f) != 0) { fclose(f); return -1; }
    fclose(f);
    if (rename(tmp, path) != 0) { unlink(tmp); return -1; }
    return 0;
}

int srm_policy_set(struct srm_policy *p, uid_t uid, const char *pkg,
                   enum srm_decision decision) {
    return srm_policy_set_full(p, uid, pkg, decision, 0, 0);
}

int srm_policy_set_full(struct srm_policy *p, uid_t uid, const char *pkg,
                        enum srm_decision decision, time_t expires_at, int once) {
    /* One rule per (uid, package, decision): a deny is a veto that lives beside a
     * grant, so writing a grant never quietly clears a deny and writing a deny
     * never destroys the grant below it. The lookup resolves the pair. */
    for (size_t i = 0; i < p->count; i++) {
        if (p->rules[i].uid == uid && strcmp(p->rules[i].pkg, pkg) == 0 &&
            p->rules[i].decision == decision) {
            p->rules[i].expires_at = decision == SRM_ALLOW ? expires_at : 0;
            p->rules[i].once = decision == SRM_ALLOW ? once : 0;
            return 0;
        }
    }
    if (policy_grow(p) != 0) return -1;
    struct srm_rule *r = &p->rules[p->count++];
    r->uid = uid;
    snprintf(r->pkg, sizeof(r->pkg), "%s", pkg);
    r->decision = decision;
    r->expires_at = decision == SRM_ALLOW ? expires_at : 0;
    r->once = decision == SRM_ALLOW ? once : 0;
    return 0;
}

int srm_policy_veto(const struct srm_policy *p, uid_t uid, const char *pkg) {
    for (size_t i = 0; i < p->count; i++) {
        if (p->rules[i].uid != uid || strcmp(p->rules[i].pkg, pkg) != 0) continue;
        if (p->rules[i].decision == SRM_DENY) return 1;
    }
    return 0;
}

int srm_policy_clear_deny(struct srm_policy *p, uid_t uid, const char *pkg) {
    size_t out = 0;
    int removed = 0;
    for (size_t i = 0; i < p->count; i++) {
        if (p->rules[i].uid == uid && strcmp(p->rules[i].pkg, pkg) == 0 &&
            p->rules[i].decision == SRM_DENY) {
            removed++;
            continue;
        }
        if (out != i) p->rules[out] = p->rules[i];
        out++;
    }
    p->count = out;
    return removed;
}

int srm_policy_rule(const struct srm_policy *p, uid_t uid, const char *pkg,
                    struct srm_rule *out) {
    for (size_t i = 0; i < p->count; i++) {
        if (p->rules[i].uid != uid || strcmp(p->rules[i].pkg, pkg) != 0) continue;
        if (p->rules[i].decision != SRM_ALLOW) continue;
        if (out) *out = p->rules[i];
        return 0;
    }
    return -1;
}

int srm_policy_consume(struct srm_policy *p, uid_t uid, const char *pkg) {
    size_t out = 0;
    int found = 0;
    for (size_t i = 0; i < p->count; i++) {
        if (p->rules[i].uid == uid && strcmp(p->rules[i].pkg, pkg) == 0 &&
            p->rules[i].decision == SRM_ALLOW) {
            found = 1;
            continue;
        }
        if (out != i) p->rules[out] = p->rules[i];
        out++;
    }
    p->count = out;
    return found;
}

int srm_policy_purge_expired(struct srm_policy *p, time_t now, uid_t *uids,
                            char pkgs[][SRM_PKG_MAX], size_t max) {
    size_t out = 0;
    int purged = 0;
    for (size_t i = 0; i < p->count; i++) {
        if (p->rules[i].expires_at > 0 && now >= p->rules[i].expires_at) {
            if ((size_t)purged < max) {
                if (uids) uids[purged] = p->rules[i].uid;
                if (pkgs) snprintf(pkgs[purged], SRM_PKG_MAX, "%s", p->rules[i].pkg);
            }
            purged++;
            continue;
        }
        if (out != i) p->rules[out] = p->rules[i];
        out++;
    }
    p->count = out;
    return purged;
}

int srm_policy_revoke(struct srm_policy *p, uid_t uid) {
    size_t out = 0;
    for (size_t i = 0; i < p->count; i++) {
        if (p->rules[i].uid == uid) continue;
        if (out != i) p->rules[out] = p->rules[i];
        out++;
    }
    size_t removed = p->count - out;
    p->count = out;
    return (int)removed;
}

enum srm_decision srm_policy_lookup_at(const struct srm_policy *p, uid_t uid,
                                       const char *pkg, time_t now) {
    /* A deny veto decides first and alone: no duration, order of writing or
     * unexpired grant can override it. */
    for (size_t i = 0; i < p->count; i++) {
        if (p->rules[i].uid != uid || strcmp(p->rules[i].pkg, pkg) != 0) continue;
        if (p->rules[i].decision == SRM_DENY) return SRM_DENY;
    }
    for (size_t i = 0; i < p->count; i++) {
        if (p->rules[i].uid != uid || strcmp(p->rules[i].pkg, pkg) != 0) continue;
        if (p->rules[i].decision != SRM_ALLOW) continue;
        /* A bounded grant stops being honoured the moment its clock runs out,
         * even before the reaper has removed the line. */
        if (p->rules[i].expires_at > 0 && now >= p->rules[i].expires_at) return SRM_DENY;
        return SRM_ALLOW;
    }
    return SRM_DENY; /* deny by default */
}

enum srm_decision srm_policy_lookup(const struct srm_policy *p, uid_t uid,
                                    const char *pkg) {
    return srm_policy_lookup_at(p, uid, pkg, time(NULL));
}
