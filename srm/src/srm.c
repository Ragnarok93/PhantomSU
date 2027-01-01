/* srm — client for srmd.
 *
 * Talks to the daemon over its 0600 unix socket, presenting the shared token
 * and the caller's own uid. `srm su` opens an authorized session and has the
 * daemon run a uid-0 shell with this terminal's stdio passed over SCM_RIGHTS.
 */
#define _GNU_SOURCE 1
#include "srm.h"

#include <errno.h>
#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/un.h>
#include <netinet/in.h>
#include <arpa/inet.h>
#include <unistd.h>

struct conn {
    int fd;
    char token[SRM_TOKEN_LEN + 1];
    struct srm_paths paths;
    int tcp;
    uid_t as_uid;   /* uid this client speaks for; root may name another one */
    int last_errno; /* why the last connect attempt failed */
};

/* SRM_AS_UID lets a root-run client exercise the policy of another uid, which
 * is how the authorization gate is demonstrated without a second account. */
static uid_t requested_uid(void) {
    const char *s = getenv("SRM_AS_UID");
    if (s && *s) {
        char *end = NULL;
        long v = strtol(s, &end, 10);
        if (end && *end == 0 && v >= 0 && v < 100000) return (uid_t)v;
    }
    return getuid();
}


/* Connects to the daemon, honouring the abstract-socket note when the daemon
 * had to fall back (stock SELinux may deny socket files in shell directories). */
static int connect_daemon(struct conn *c) {
    /* Loopback TCP transport, used when the daemon could not create a unix
     * socket node (stock SELinux denies it in a shell-owned directory). */
    char ptxt[32];
    char pnote[SRM_PATH_MAX];
    snprintf(pnote, sizeof(pnote), "%s/sock.port", c->paths.db);
    if (srm_read_file(pnote, ptxt, sizeof(ptxt)) == 0) {
        int port = atoi(ptxt);
        if (port > 0) {
            if (c->fd >= 0 && !c->tcp) close(c->fd);
            c->fd = socket(AF_INET, SOCK_STREAM | SOCK_CLOEXEC, 0);
            if (c->fd < 0) return -1;
            c->tcp = 1;
            struct sockaddr_in in;
            memset(&in, 0, sizeof(in));
            in.sin_family = AF_INET;
            in.sin_addr.s_addr = htonl(0x7f000001u);
            in.sin_port = htons((uint16_t)port);
            return connect(c->fd, (struct sockaddr *)&in, sizeof(in));
        }
    }
    if (c->fd < 0) {
        c->fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
        if (c->fd < 0) { c->last_errno = errno; return -1; }
    }
    struct sockaddr_un addr;
    memset(&addr, 0, sizeof(addr));
    addr.sun_family = AF_UNIX;
    char note[SRM_PATH_MAX], name[64] = {0};
    int abstract = 0;
    snprintf(note, sizeof(note), "%s/sock.abstract", c->paths.db);
    if (srm_read_file(note, name, sizeof(name)) == 0) {
        size_t n = strlen(name);
        while (n && (name[n - 1] == '\n' || name[n - 1] == ' ')) name[--n] = 0;
        if (name[0] == '@') {
            abstract = 1;
            snprintf(addr.sun_path + 1, sizeof(addr.sun_path) - 1, "%s", name + 1);
        }
    }
    if (!abstract) snprintf(addr.sun_path, sizeof(addr.sun_path), "%s", c->paths.sock);
    socklen_t len = abstract
        ? (socklen_t)(offsetof(struct sockaddr_un, sun_path) + 1 + strlen(addr.sun_path + 1))
        : sizeof(addr);
    if (connect(c->fd, (struct sockaddr *)&addr, len) != 0) {
        c->last_errno = errno;
        return -1;
    }
    return 0;
}

static int rpc_read(struct conn *c, char *resp, size_t cap);

static int die(const char *msg) {
    fprintf(stderr, "srm: %s\n", msg);
    return 1;
}

/* A refusal by SELinux (EACCES) and a missing daemon (ENOENT) need different
 * fixes; the operator should not have to guess which one happened. */
static int die_connect(struct conn *c) {
    if (c->last_errno)
        fprintf(stderr, "srm: cannot connect to srmd: %s\n", strerror(c->last_errno));
    else
        fprintf(stderr, "srm: cannot connect to srmd: no transport note in the database directory\n");
    return 1;
}

static int conn_open(struct conn *c) {
    const char *db = getenv("SRM_DB");
    srm_paths_default(&c->paths, db);
    /* An app peer cannot read the daemon's 0600 token; it authenticates with the
     * kernel's peer credentials instead, so a missing token is not fatal here. */
    c->token[0] = 0;
    if (srm_read_file(c->paths.token, c->token, sizeof(c->token)) == 0) {
        size_t n = strlen(c->token);
        while (n && (c->token[n - 1] == '\n' || c->token[n - 1] == ' ')) c->token[--n] = 0;
    }
    c->fd = -1;
    c->tcp = 0;
    c->last_errno = 0;
    c->as_uid = requested_uid();
    if (connect_daemon(c) != 0) return die_connect(c);
    return 0;
}

/* Sends one request; returns 0 and fills resp with the first response line. */
static int rpc(struct conn *c, const char *op, const char *arg1, const char *arg2,
               char *resp, size_t cap) {
    char line[SRM_MAX_LINE];
    const char *sess = getenv("SRM_SESSION");
    /* The pid rides along in every request: over TCP the daemon cannot read it
     * from the socket, so it verifies this pid against the socket's uid and
     * this process's own cmdline. Over unix sockets the kernel pid wins. */
    int n = snprintf(line, sizeof(line), "%s %s %u %s %s %s S%s P%d\n", SRM_PROTO_VERSION,
                     c->token[0] ? c->token : "-", (unsigned)c->as_uid, op,
                     arg1 ? arg1 : "-", arg2 ? arg2 : "-",
                     (sess && *sess) ? sess : "0", (int)getpid());
    if (n <= 0 || (size_t)n >= sizeof(line)) return -1;
    if (send(c->fd, line, (size_t)n, 0) != n) return -1;
    return rpc_read(c, resp, cap);
}

static int rpc_read(struct conn *c, char *resp, size_t cap) {
    size_t off = 0;
    while (off + 1 < cap) {
        char ch;
        ssize_t r = recv(c->fd, &ch, 1, 0);
        if (r <= 0) break;
        if (ch == '\n') break;
        resp[off++] = ch;
    }
    resp[off] = 0;
    /* Drain the END line so the next call starts clean. */
    char rest[8];
    (void)recv(c->fd, rest, sizeof(rest), 0);
    return 0;
}

/* profile-set carries a free-form key=value spec after the key; no trailing
 * S/P tokens are appended so the daemon reads the rest of the line as spec. */
static int rpc_profile_set(struct conn *c, const char *key, const char *spec,
                           char *resp, size_t cap) {
    if (!key || !*key || !spec || !*spec) return -1;
    if (strchr(key, ' ') || strchr(key, '\n') || strchr(spec, '\n') ||
        strchr(spec, '\r'))
        return -1;
    char line[SRM_MAX_LINE];
    int n = snprintf(line, sizeof(line), "%s %s %u profile-set %s %s\n",
                     SRM_PROTO_VERSION, c->token[0] ? c->token : "-",
                     (unsigned)c->as_uid, key, spec);
    if (n <= 0 || (size_t)n >= sizeof(line)) return -1;
    if (send(c->fd, line, (size_t)n, 0) != n) return -1;
    return rpc_read(c, resp, cap);
}

/* Ends the session this one `su` opened. The command already returned, so the
 * session has no work left; leaving it open made every su add a live session to
 * the daemon. A fresh connection is used because the shell reply may have closed
 * the previous one. */
static void end_session(struct conn *c, unsigned session) {
    if (!session) return;
    char sid[16];
    snprintf(sid, sizeof(sid), "%u", session);
    char prev[SRM_MAX_LINE];
    const char *old = getenv("SRM_SESSION");
    if (old) snprintf(prev, sizeof(prev), "%s", old);
    if (c->fd >= 0) { close(c->fd); c->fd = -1; }
    if (connect_daemon(c) == 0) {
        setenv("SRM_SESSION", sid, 1);
        char resp[SRM_MAX_LINE];
        (void)rpc(c, "close", sid, "-", resp, sizeof(resp));
        if (c->fd >= 0) { close(c->fd); c->fd = -1; }
    }
    if (old) setenv("SRM_SESSION", prev, 1);
    else unsetenv("SRM_SESSION");
}

static const char b64tab[] =
    "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";

static int b64_encode_cmd(const unsigned char *in, size_t n, char *out, size_t cap) {
    if (!out || cap == 0) return -1;
    size_t o = 0;
    for (size_t i = 0; i < n; i += 3) {
        unsigned v = (unsigned)in[i] << 16;
        if (i + 1 < n) v |= (unsigned)in[i + 1] << 8;
        if (i + 2 < n) v |= (unsigned)in[i + 2];
        if (o + 5 > cap) { out[0] = 0; return -1; }
        out[o++] = b64tab[(v >> 18) & 63];
        out[o++] = b64tab[(v >> 12) & 63];
        out[o++] = (i + 1 < n) ? b64tab[(v >> 6) & 63] : '=';
        out[o++] = (i + 2 < n) ? b64tab[v & 63] : '=';
    }
    out[o] = 0;
    return 0;
}

static int cmd_su(struct conn *c, int argc, char **argv) {
    const char *pkg = getenv("SRM_PKG");
    if (!pkg) {
        /* No package hint: fall back to a self-declared name; the daemon still
         * checks the policy rule for this uid+name pair. */
        pkg = "shell";
    }
    char resp[SRM_MAX_LINE];
    if (rpc(c, "open", pkg, "-", resp, sizeof(resp)) != 0) return die("ipc");
    if (strncmp(resp, "OK", 2) != 0) {
        fprintf(stderr, "srm: %s\n", resp);
        return 1;
    }
    unsigned session = 0;
    char *s = strstr(resp, "session=");
    if (s) session = (unsigned)strtoul(s + 8, NULL, 10);

    char command[SRM_MAX_LINE] = {0};
    if (argc == 0) {
        snprintf(command, sizeof(command), "exec /system/bin/sh -i");
    } else if (!strcmp(argv[0], "-c") && argc >= 2) {
        snprintf(command, sizeof(command), "%s", argv[1]);
    } else {
        size_t off = 0;
        for (int i = 0; i < argc && off < sizeof(command); i++) {
            int m = snprintf(command + off, sizeof(command) - off, "%s%s", i ? " " : "", argv[i]);
            if (m < 0) break;
            off += (size_t)m;
        }
    }

    /* Base64 keeps newlines and quotes intact on the one-line protocol (srmd's
     * shell op understands `__B64__`). Refuse a command that cannot fit instead
     * of sending a silently shortened root command. */
    char b64[SRM_MAX_LINE];
    if (b64_encode_cmd((const unsigned char *)command, strlen(command), b64, sizeof(b64)) != 0) {
        fprintf(stderr, "srm: command too long (%zu bytes)\n", strlen(command));
        return 2;
    }

    close(c->fd);
    c->fd = -1;
    if (connect_daemon(c) != 0) return die_connect(c);

    char line[SRM_MAX_LINE];
    int n = snprintf(line, sizeof(line), "%s %s %u shell %u __B64__ %s P%d\n", SRM_PROTO_VERSION,
                     c->token[0] ? c->token : "-", (unsigned)c->as_uid, session, b64,
                     (int)getpid());
    if (n <= 0 || (size_t)n >= sizeof(line)) {
        fprintf(stderr, "srm: command too long for the request line (%zu bytes)\n", strlen(command));
        end_session(c, session);
        return 2;
    }
    if (c->tcp) {
        /* No SCM_RIGHTS over TCP: the daemon returns the command output. */
        if (send(c->fd, line, (size_t)n, 0) != n) return die("send");
        if (rpc_read(c, resp, sizeof(resp)) != 0) return die("ipc");
        if (strncmp(resp, "OK", 2) != 0) {
            fprintf(stderr, "srm: %s\n", resp);
            return 1;
        }
        char *out = strstr(resp, "out=");
        int code = 0;
        char *ex = strstr(resp, "exit=");
        if (ex) code = atoi(ex + 5);
        if (out) {
            for (char *q = out + 4; *q; q++) {
                if (q[0] == '\\' && q[1] == 'n') { fputc('\n', stdout); q++; }
                else fputc(*q, stdout);
            }
            fflush(stdout);
        }
        const char *tr = strstr(resp, "truncated=1");
        if (tr && (!out || tr < out)) fprintf(stderr, "srm: output truncated\n");
        end_session(c, session);
        return code;
    }
    int fdlist[3] = {0, 1, 2};
    char ctrl[CMSG_SPACE(sizeof(int) * 3)];
    memset(ctrl, 0, sizeof(ctrl));
    struct iovec iov = { line, (size_t)n };
    struct msghdr msg = {0};
    msg.msg_iov = &iov;
    msg.msg_iovlen = 1;
    msg.msg_control = ctrl;
    msg.msg_controllen = sizeof(ctrl);
    struct cmsghdr *cm = CMSG_FIRSTHDR(&msg);
    cm->cmsg_level = SOL_SOCKET;
    cm->cmsg_type = SCM_RIGHTS;
    cm->cmsg_len = CMSG_LEN(sizeof(fdlist));
    memcpy(CMSG_DATA(cm), fdlist, sizeof(fdlist));
    if (sendmsg(c->fd, &msg, 0) < 0) return die("sendmsg");
    if (rpc_read(c, resp, sizeof(resp)) != 0) return die("ipc");
    if (strncmp(resp, "OK", 2) != 0) {
        fprintf(stderr, "srm: %s\n", resp);
        return 1;
    }
    int code = 0;
    char *ex = strstr(resp, "exit=");
    if (ex) code = atoi(ex + 5);
    end_session(c, session);
    return code < 0 ? 1 : code;
}

/* Writes a daemon-staged file to stdout, raw or base64 encoded. */
static int emit_staged_file(const char *path, int b64) {
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) {
        fprintf(stderr, "srm: cannot read staged file %s: %s\n", path, strerror(errno));
        return 1;
    }
    if (!b64) {
        char buf[8192];
        ssize_t n;
        while ((n = read(fd, buf, sizeof(buf))) > 0) {
            ssize_t off = 0;
            while (off < n) {
                ssize_t w = write(1, buf + off, (size_t)(n - off));
                if (w <= 0) { close(fd); return 1; }
                off += w;
            }
        }
        close(fd);
        return n < 0 ? 1 : 0;
    }
    unsigned char in[3072 + 2];
    size_t rem = 0;
    char out[4096 + 8];
    ssize_t n;
    while ((n = read(fd, in + rem, 3072)) > 0) {
        size_t total = rem + (size_t)n;
        size_t full = (total / 3) * 3;
        size_t o = 0;
        for (size_t i = 0; i < full; i += 3) {
            unsigned v = ((unsigned)in[i] << 16) | ((unsigned)in[i + 1] << 8) | in[i + 2];
            out[o++] = b64tab[(v >> 18) & 63];
            out[o++] = b64tab[(v >> 12) & 63];
            out[o++] = b64tab[(v >> 6) & 63];
            out[o++] = b64tab[v & 63];
        }
        if (o && write(1, out, o) != (ssize_t)o) { close(fd); return 1; }
        rem = total - full;
        if (rem) memmove(in, in + full, rem);
    }
    if (n < 0) { close(fd); return 1; }
    close(fd);
    if (rem) {
        unsigned v = (unsigned)in[0] << 16;
        if (rem == 2) v |= (unsigned)in[1] << 8;
        char tail[4];
        tail[0] = b64tab[(v >> 18) & 63];
        tail[1] = b64tab[(v >> 12) & 63];
        tail[2] = rem == 2 ? b64tab[(v >> 6) & 63] : '=';
        tail[3] = '=';
        if (write(1, tail, 4) != 4) return 1;
    }
    (void)write(1, "\n", 1);
    return 0;
}

/* Prints reply text that carries escaped newlines from the daemon. */
static void print_escaped(FILE *out, const char *s) {
    for (; *s; s++) {
        if (s[0] == '\\' && s[1] == 'n') {
            fputc('\n', out);
            s++;
        } else {
            fputc(*s, out);
        }
    }
}

int main(int argc, char **argv) {
    if (argc < 2) {
        fprintf(stderr,
                "usage: srm <ping|diag|auth PKG|grant UID PKG|deny UID PKG|revoke UID|\n"
                "            request PKG [SEC|once]|pending|approve ID [SEC|once]|reject ID|\n"
                "            undeny PKG|\n"
                "            open PKG|sessions|close ID|extend ID SEC|modules|moduleinfo ID|install DIR|remove ID [now]|\n"
                "            restore ID|enable ID|disable ID|action ID|webroot [--base64] ID [PATH]|\n"
                "            selinux [get|permissive|enforcing]|\n"
                "            jailbreak [status|activate|generate|save|overlay on|off|adb-root on|off]|\n"
                "            zygisk [status|start|stop|umount [PKG on|off]]|\n"
                "            version|\n"
                "            bpf-diag [start|stop|status]|\n"
                "            soft-reboot [status|dry-run]|\n"
                "            profile [list|show KEY|set KEY SPEC|reset KEY]|\n"
                "            su [-c CMD]>\n"
                "env: SRM_DB (default %s), SRM_PKG (package name for su)\n",
                SRM_DEFAULT_DB);
        return 2;
    }
    if (!strcmp(argv[1], "version")) {
        printf("srm %s\n", SRM_VERSION);
        return 0;
    }
    struct conn c;
    if (conn_open(&c) != 0) return 1;
    const char *cmd = argv[1];

    if (!strcmp(cmd, "su")) return cmd_su(&c, argc - 2, argv + 2);

    char resp[SRM_MAX_LINE];
    int rc;
    if (!strcmp(cmd, "ping") || !strcmp(cmd, "diag") || !strcmp(cmd, "sessions") ||
        !strcmp(cmd, "pending") || !strcmp(cmd, "modules"))
        rc = rpc(&c, !strcmp(cmd, "modules") ? "module-list" : cmd, NULL, NULL,
                 resp, sizeof(resp));
    else if (!strcmp(cmd, "auth") && argc >= 3)
        rc = rpc(&c, "auth", argv[2], NULL, resp, sizeof(resp));
    else if ((!strcmp(cmd, "grant") || !strcmp(cmd, "deny")) && argc >= 3)
        rc = rpc(&c, cmd, argv[2], argc >= 4 ? argv[3] : NULL, resp, sizeof(resp));
    else if (!strcmp(cmd, "revoke"))
        rc = rpc(&c, "revoke", argc >= 3 ? argv[2] : NULL, NULL, resp, sizeof(resp));
    else if (!strcmp(cmd, "probe"))
        rc = rpc(&c, "mount-probe", NULL, NULL, resp, sizeof(resp));
    else if (!strcmp(cmd, "selinux"))
        rc = rpc(&c, "selinux", argc >= 3 ? argv[2] : "get", NULL, resp, sizeof(resp));
    else if (!strcmp(cmd, "profile")) {
        const char *act = argc >= 3 ? argv[2] : "list";
        if (!strcmp(act, "list")) {
            rc = rpc(&c, "profile-list", NULL, NULL, resp, sizeof(resp));
        } else if (!strcmp(act, "show") && argc >= 4) {
            rc = rpc(&c, "profile-get", argv[3], NULL, resp, sizeof(resp));
        } else if (!strcmp(act, "reset") && argc >= 4) {
            rc = rpc(&c, "profile-reset", argv[3], NULL, resp, sizeof(resp));
        } else if (!strcmp(act, "set") && argc >= 5) {
            char spec[1024] = {0};
            size_t off = 0;
            for (int i = 4; i < argc; i++) {
                int m = snprintf(spec + off, sizeof(spec) - off, "%s%s",
                                 i > 4 ? ";" : "", argv[i]);
                if (m < 0 || (size_t)m >= sizeof(spec) - off) {
                    fprintf(stderr, "srm: profile specification too long\n");
                    return 2;
                }
                off += (size_t)m;
            }
            if (off == 0) return die("usage: srm profile set KEY SPEC");
            rc = rpc_profile_set(&c, argv[3], spec, resp, sizeof(resp));
        } else {
            return die("usage: srm profile list|show KEY|set KEY SPEC|reset KEY");
        }
    }
    else if (!strcmp(cmd, "jailbreak")) {
        const char *act = "status";
        int allow_shell = 0;
        if (argc >= 3) {
            if (!strcmp(argv[2], "status")) {
                act = "status";
            } else if (!strcmp(argv[2], "overlay") && argc >= 4) {
                if (!strcmp(argv[3], "on")) act = "overlay-on";
                else if (!strcmp(argv[3], "off")) act = "overlay-off";
                else return die("usage: srm jailbreak overlay on|off");
            } else if (!strcmp(argv[2], "adb-root") && argc >= 4) {
                if (!strcmp(argv[3], "on")) act = "adb-root-on";
                else if (!strcmp(argv[3], "off")) act = "adb-root-off";
                else return die("usage: srm jailbreak adb-root on|off");
            } else if (!strcmp(argv[2], "activate") || !strcmp(argv[2], "policy-save") ||
                       !strcmp(argv[2], "policy-generate") ||
                       !strcmp(argv[2], "overlay-on") || !strcmp(argv[2], "overlay-off") ||
                       !strcmp(argv[2], "adb-root-on") || !strcmp(argv[2], "adb-root-off")) {
                act = argv[2];
                if (!strcmp(argv[2], "activate") && argc >= 4) {
                    if (strcmp(argv[3], "--allow-shell") != 0)
                        return die("usage: srm jailbreak activate [--allow-shell]");
                    allow_shell = 1;
                }
            } else if (!strcmp(argv[2], "save")) {
                act = "policy-save";
            } else if (!strcmp(argv[2], "generate")) {
                act = "policy-generate";
            } else {
                return die("usage: srm jailbreak [status|activate|generate|save|overlay on|off|adb-root on|off]");
            }
        }
        rc = rpc(&c, "jailbreak", act, allow_shell ? "allow-shell" : NULL, resp, sizeof(resp));
    }
    else if (!strcmp(cmd, "zygisk")) {
        const char *act = argc >= 3 ? argv[2] : "status";
        if (!strcmp(act, "status") || !strcmp(act, "start") || !strcmp(act, "stop"))
            rc = rpc(&c, "zygisk", act, NULL, resp, sizeof(resp));
        else if (!strcmp(act, "umount")) {
            if (argc < 4 || !strcmp(argv[3], "status"))
                rc = rpc(&c, "zygisk", "umount-status", NULL, resp, sizeof(resp));
            else if (argc >= 5 && (!strcmp(argv[4], "on") || !strcmp(argv[4], "off")))
                rc = rpc(&c, "zygisk", !strcmp(argv[4], "on") ? "umount-on" : "umount-off",
                         argv[3], resp, sizeof(resp));
            else
                return die("usage: srm zygisk umount [PKG on|off]");
        } else
            return die("usage: srm zygisk [status|start|stop|umount [PKG on|off]]");
    }
    else if (!strcmp(cmd, "bpf-diag")) {
        const char *act = argc >= 3 ? argv[2] : "status";
        if (strcmp(act, "start") && strcmp(act, "stop") && strcmp(act, "status"))
            return die("usage: srm bpf-diag [start|stop|status]");
        rc = rpc(&c, "bpf-diag", act, NULL, resp, sizeof(resp));
    }
    else if (!strcmp(cmd, "soft-reboot")) {
        const char *act = argc >= 3 ? argv[2] : "start";
        if (strcmp(act, "status") && strcmp(act, "dry-run") && strcmp(act, "start"))
            return die("usage: srm soft-reboot [status|dry-run]");
        rc = rpc(&c, "soft-reboot", act, NULL, resp, sizeof(resp));
        if (rc != 0) return die("ipc failure");
        if (strncmp(resp, "OK", 2) != 0) {
            fprintf(stderr, "srm: %s\n", resp[0] ? resp : "request failed");
            return 1;
        }
        if (!strcmp(act, "dry-run")) {
            for (const char *q = resp + 3; *q; q++) {
                if (q[0] == '\\' && q[1] == 'n') { fputc('\n', stdout); q++; }
                else fputc(*q, stdout);
            }
            if (strchr(resp + 3, '\\') == NULL || resp[strlen(resp) - 1] != 'n')
                fputc('\n', stdout);
            fflush(stdout);
            return 0;
        }
        puts(resp + 3);
        return 0;
    }
    else if (!strcmp(cmd, "request") && argc >= 3)
        rc = rpc(&c, "request", argv[2], argc >= 4 ? argv[3] : NULL, resp, sizeof(resp));
    else if (!strcmp(cmd, "approve") && argc >= 3)
        rc = rpc(&c, "approve", argv[2], argc >= 4 ? argv[3] : NULL, resp, sizeof(resp));
    else if (!strcmp(cmd, "reject") && argc >= 3)
        rc = rpc(&c, "reject", argv[2], NULL, resp, sizeof(resp));
    else if (!strcmp(cmd, "undeny") && argc >= 3)
        rc = rpc(&c, "undeny", argv[2], NULL, resp, sizeof(resp));
    else if (!strcmp(cmd, "open") && argc >= 3)
        rc = rpc(&c, "open", argv[2], NULL, resp, sizeof(resp));
    else if (!strcmp(cmd, "close") && argc >= 3)
        rc = rpc(&c, "close", argv[2], NULL, resp, sizeof(resp));
    else if (!strcmp(cmd, "extend") && argc >= 4)
        rc = rpc(&c, "session-extend", argv[2], argv[3], resp, sizeof(resp));
    else if (!strcmp(cmd, "moduleinfo") && argc >= 3)
        rc = rpc(&c, "module-info", argv[2], NULL, resp, sizeof(resp));
    else if (!strcmp(cmd, "install") && argc >= 3) {
        rc = rpc(&c, "module-install", argv[2], NULL, resp, sizeof(resp));
        if (rc != 0) return die("ipc failure");
        /* Risk notices carry escaped newlines so they survive the one-line
         * reply; decode them so the Manager and terminal show the full text. */
        if (strncmp(resp, "OK", 2) != 0) {
            fputs("srm: ", stderr);
            print_escaped(stderr, resp[0] ? resp : "request failed");
            fputc('\n', stderr);
            return 1;
        }
        print_escaped(stdout, resp + 3);
        fputc('\n', stdout);
        fflush(stdout);
        return 0;
    }
    else if (!strcmp(cmd, "remove") && argc >= 3)
        rc = rpc(&c, "module-remove", argv[2], argc >= 4 ? argv[3] : NULL, resp, sizeof(resp));
    else if (!strcmp(cmd, "restore") && argc >= 3)
        rc = rpc(&c, "module-restore", argv[2], NULL, resp, sizeof(resp));
    else if (!strcmp(cmd, "enable") && argc >= 3)
        rc = rpc(&c, "module-enable", argv[2], NULL, resp, sizeof(resp));
    else if (!strcmp(cmd, "disable") && argc >= 3)
        rc = rpc(&c, "module-disable", argv[2], NULL, resp, sizeof(resp));
    else if (!strcmp(cmd, "action") && argc >= 3) {
        rc = rpc(&c, "module-action", argv[2], NULL, resp, sizeof(resp));
        if (rc != 0) return die("ipc failure");
        if (strncmp(resp, "OK", 2) != 0) {
            fprintf(stderr, "srm: %s\n", resp[0] ? resp : "request failed");
            return 1;
        }
        puts(resp + 3);
        char *lp = strstr(resp, "log=");
        if (lp) {
            lp += 4;
            size_t ln = strcspn(lp, " \t\r\n");
            char path[SRM_PATH_MAX];
            if (ln < sizeof(path)) {
                memcpy(path, lp, ln);
                path[ln] = 0;
                int fd = open(path, O_RDONLY | O_CLOEXEC);
                if (fd >= 0) {
                    char b[4096];
                    ssize_t n;
                    while ((n = read(fd, b, sizeof(b))) > 0) (void)!write(1, b, (size_t)n);
                    close(fd);
                }
            }
        }
        char *rp = strstr(resp, " rc=");
        return rp ? atoi(rp + 4) : 0;
    }
    else if (!strcmp(cmd, "webroot")) {
        int b64 = 0;
        int ai = 2;
        if (argc >= 3 && !strcmp(argv[2], "--base64")) { b64 = 1; ai = 3; }
        if (argc <= ai) return die("usage: srm webroot [--base64] ID [PATH]");
        rc = rpc(&c, "module-webroot", argv[ai], argc > ai + 1 ? argv[ai + 1] : NULL,
                 resp, sizeof(resp));
        if (rc != 0) return die("ipc failure");
        if (strncmp(resp, "OK", 2) != 0) {
            fprintf(stderr, "srm: %s\n", resp[0] ? resp : "request failed");
            return 1;
        }
        char *st = strstr(resp, "staged=");
        if (!st) return die("webroot reply has no staged path");
        st += 7;
        size_t n = strcspn(st, " \t\r\n");
        char path[SRM_PATH_MAX];
        if (n == 0 || n >= sizeof(path)) return die("staged path invalid");
        memcpy(path, st, n);
        path[n] = 0;
        return emit_staged_file(path, b64);
    }
    else if (!strcmp(cmd, "probe"))
        rc = rpc(&c, "mount-probe", NULL, NULL, resp, sizeof(resp));
    else
        return die("bad arguments");

    if (rc != 0) return die("ipc failure");
    if (strncmp(resp, "OK", 2) == 0) {
        puts(resp + 3);
        return 0;
    }
    fprintf(stderr, "srm: %s\n", resp[0] ? resp : "request failed");
    return 1;
}
