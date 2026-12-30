/* Wire protocol and small file helpers.
 *
 * One request per line, one response block per request:
 *   -> SRM1 <token32> <uid> <op> [arg1] [arg2]
 *   <- OK <detail...>   |  ERR <detail...>
 *   <- END
 */
#include "srm.h"

#include <errno.h>
#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>

int srm_token_equal(const char *a, const char *b) {
    if (!a || !b) return 0;
    size_t la = strlen(a), lb = strlen(b);
    unsigned char diff = (unsigned char)(la ^ lb);
    for (size_t i = 0; i < SRM_TOKEN_LEN; i++) {
        unsigned char ca = i < la ? (unsigned char)a[i] : 0;
        unsigned char cb = i < lb ? (unsigned char)b[i] : 0;
        diff |= (unsigned char)(ca ^ cb);
    }
    return diff == 0 && la == SRM_TOKEN_LEN;
}

int srm_token_generate(char out[SRM_TOKEN_LEN + 1]) {
    unsigned char raw[SRM_TOKEN_LEN / 2];
    int fd = open("/dev/urandom", O_RDONLY | O_CLOEXEC);
    if (fd < 0) return -1;
    size_t got = 0;
    while (got < sizeof(raw)) {
        ssize_t n = read(fd, raw + got, sizeof(raw) - got);
        if (n <= 0) { close(fd); return -1; }
        got += (size_t)n;
    }
    close(fd);
    static const char hex[] = "0123456789abcdef";
    for (size_t i = 0; i < sizeof(raw); i++) {
        out[i * 2] = hex[raw[i] >> 4];
        out[i * 2 + 1] = hex[raw[i] & 0x0f];
    }
    out[SRM_TOKEN_LEN] = 0;
    return 0;
}

int srm_write_file_0600(const char *path, const char *text, size_t len) {
    int fd = open(path, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0600);
    if (fd < 0) return -1;
    size_t off = 0;
    while (off < len) {
        ssize_t n = write(fd, text + off, len - off);
        if (n <= 0) { close(fd); return -1; }
        off += (size_t)n;
    }
    if (fsync(fd) != 0) { close(fd); return -1; }
    close(fd);
    return 0;
}

int srm_read_file(const char *path, char *buf, size_t cap) {
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return -1;
    size_t got = 0;
    while (got + 1 < cap) {
        ssize_t n = read(fd, buf + got, cap - 1 - got);
        if (n < 0) { close(fd); return -1; }
        if (n == 0) break;
        got += (size_t)n;
    }
    close(fd);
    buf[got] = 0;
    return 0;
}

int srm_audit(const char *log_path, uid_t uid, pid_t pid, const char *op,
              const char *decision, const char *detail) {
    int fd = open(log_path, O_WRONLY | O_CREAT | O_APPEND | O_CLOEXEC, 0600);
    if (fd < 0) return -1;
    char line[SRM_MAX_LINE];
    time_t now = time(NULL);
    struct tm tm;
    gmtime_r(&now, &tm);
    char ts[32];
    strftime(ts, sizeof(ts), "%Y-%m-%dT%H:%M:%SZ", &tm);
    int n = snprintf(line, sizeof(line), "%s uid=%u pid=%d op=%s decision=%s %s\n",
                     ts, (unsigned)uid, (int)pid, op ? op : "-",
                     decision ? decision : "-", detail ? detail : "");
    if (n < 0) { close(fd); return -1; }
    size_t len = (size_t)n < sizeof(line) ? (size_t)n : sizeof(line) - 1;
    ssize_t w = write(fd, line, len);
    close(fd);
    return w == (ssize_t)len ? 0 : -1;
}

int srm_request_parse(const char *line, struct srm_request *out) {
    if (!line || !out) return -1;
    memset(out, 0, sizeof(*out));
    char ver[8] = {0}, tok[SRM_TOKEN_LEN + 1] = {0}, uid_s[16] = {0};
    char op[32] = {0}, a1[SRM_PATH_MAX] = {0}, a2[SRM_PKG_MAX] = {0};
    int consumed = 0;
    int fields = sscanf(line, "%7s %32s %15s %31s %511s%n", ver, tok, uid_s,
                        op, a1, &consumed);
    if (fields < 4) return -1;
    if (strcmp(ver, SRM_PROTO_VERSION) != 0) return -1;
    /* "-" is the wire placeholder for "no token": app peers are authenticated by
     * the kernel's SO_PEERCRED, not by the daemon's 0600 token file. */
    if (strcmp(tok, "-") != 0 && strlen(tok) != SRM_TOKEN_LEN) return -1;
    char *end = NULL;
    long uid = strtol(uid_s, &end, 10);
    if (!end || *end || uid < 0 || uid > 99999) return -1;
    if (strcmp(tok, "-") != 0) snprintf(out->token, sizeof(out->token), "%s", tok);
    out->uid = (uid_t)uid;
    snprintf(out->op, sizeof(out->op), "%s", op);
    if (!strcmp(op, "shell")) {
        /* shell: <session> <command...>, where the command is the rest of the
         * line so it may contain spaces. */
        if (fields >= 5 && strcmp(a1, "-") != 0)
            snprintf(out->arg1, sizeof(out->arg1), "%s", a1);
        const char *rest = line + (consumed > 0 ? consumed : 0);
        while (*rest == ' ' || *rest == '\t') rest++;
        size_t n = strlen(rest);
        while (n && (rest[n - 1] == '\n' || rest[n - 1] == '\r' || rest[n - 1] == ' '))
            n--;
        /* A TCP app shell also carries its pid in a trailing P<pid> token. */
        if (n > 2) {
            size_t sp = n;
            while (sp > 0 && rest[sp - 1] != ' ') sp--;
            if (sp > 0 && n - sp >= 2 && rest[sp] == 'P') {
                long pid = 0;
                int ok = 1;
                for (size_t k = sp + 1; k < n; k++) {
                    if (rest[k] < '0' || rest[k] > '9' || pid >= 10000000) {
                        ok = 0;
                        break;
                    }
                    pid = pid * 10 + (rest[k] - '0');
                }
                if (ok && pid > 0) {
                    out->pid = (pid_t)pid;
                    n = sp - 1;
                    while (n > 0 && rest[n - 1] == ' ') n--;
                }
            }
        }
        /* The command keeps its own buffer: arg2 is SRM_PKG_MAX and used to cut
         * every shell command at 127 bytes, so `srm su -c '<long script>'` ran a
         * truncated line with no error. arg2 stays filled for older readers. */
        size_t full = n < sizeof(out->cmd) - 1 ? n : sizeof(out->cmd) - 1;
        memcpy(out->cmd, rest, full);
        out->cmd[full] = 0;
        if (n >= sizeof(out->arg2)) n = sizeof(out->arg2) - 1;
        memcpy(out->arg2, rest, n);
        out->arg2[n] = 0;
        return 0;
    }
    if (!strcmp(op, "profile-set")) {
        /* profile-set: <key> <spec...>. The spec is free-form (semicolon or
         * whitespace separated key=value pairs), so it occupies the rest of
         * the line like a shell command. */
        if (fields < 5) return -1;
        if (strcmp(a1, "-") != 0) snprintf(out->arg1, sizeof(out->arg1), "%s", a1);
        const char *rest = line + (consumed > 0 ? consumed : 0);
        while (*rest == ' ' || *rest == '\t') rest++;
        size_t n = strlen(rest);
        while (n && (rest[n - 1] == '\n' || rest[n - 1] == '\r' ||
                     rest[n - 1] == ' ' || rest[n - 1] == '\t'))
            n--;
        if (n >= sizeof(out->cmd)) n = sizeof(out->cmd) - 1;
        memcpy(out->cmd, rest, n);
        out->cmd[n] = 0;
        if (!out->cmd[0]) return -1;
        return 0;
    }
    /* "-" is the wire placeholder for "no argument". */
    if (fields >= 5 && strcmp(a1, "-") != 0) snprintf(out->arg1, sizeof(out->arg1), "%s", a1);
    if (consumed > 0) {
        const char *rest = line + consumed;
        while (*rest == ' ' || *rest == '\t') rest++;
        size_t n = strlen(rest);
        while (n && (rest[n - 1] == '\n' || rest[n - 1] == '\r' || rest[n - 1] == ' '))
            n--;
        if (n && !(n == 1 && rest[0] == '-')) {
            if (n >= sizeof(out->arg2)) n = sizeof(out->arg2) - 1;
            memcpy(out->arg2, rest, n);
            out->arg2[n] = 0;
        }
    }
    /* Trailing "P<pid>" carries the caller's own pid: over TCP the daemon cannot
     * read it from the socket, so it is offered here and then verified against
     * the socket uid and the process's cmdline. */
    if (out->arg2[0]) {
        char *sp = strrchr(out->arg2, ' ');
        char *tok = sp ? sp + 1 : out->arg2;
        if (tok[0] == 'P' && tok[1]) {
            char *end = NULL;
            long pid = strtol(tok + 1, &end, 10);
            if (end && *end == 0 && pid > 0 && pid < 100000000) {
                out->pid = (pid_t)pid;
                if (sp) *sp = 0;
                else out->arg2[0] = 0;
            }
        }
    }
    /* A trailing "S<id>" token carries the calling session id (module actions
     * are only performed inside an authorized session). */
    (void)a2;
    if (out->arg2[0]) {
        char *sp = strrchr(out->arg2, ' ');
        char *tok = sp ? sp + 1 : out->arg2;
        if (tok[0] == 'S' && tok[1]) {
            char *end = NULL;
            long sid = strtol(tok + 1, &end, 10);
            /* "S0" means "no session": the token must still be stripped, or a
             * package name written outside a session would keep a " S0" tail
             * and never match the policy lookup it was meant for. */
            if (end && *end == 0 && sid >= 0 && sid < 1000000) {
                if (sid > 0) snprintf(out->arg3, sizeof(out->arg3), "%ld", sid);
                if (sp) *sp = 0;
                else out->arg2[0] = 0;
            }
        }
    }
    /* A lone "-" left after stripping the trailing tokens is "no argument". */
    if (!strcmp(out->arg2, "-")) out->arg2[0] = 0;
    return 0;
}

void srm_paths_default(struct srm_paths *p, const char *db_override) {
    const char *db = db_override && *db_override ? db_override : SRM_DEFAULT_DB;
    memset(p, 0, sizeof(*p));
    snprintf(p->db, sizeof(p->db), "%s", db);
    snprintf(p->sock, sizeof(p->sock), "%s/srmd.sock", db);
    snprintf(p->token, sizeof(p->token), "%s/srmd.token", db);
    snprintf(p->policy, sizeof(p->policy), "%s/policy.conf", db);
    snprintf(p->audit, sizeof(p->audit), "%s/audit.log", db);
    snprintf(p->modules, sizeof(p->modules), "%s/modules", db);
}
