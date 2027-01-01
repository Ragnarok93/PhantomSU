/* su — app-facing PhantomSU client.
 *
 * Installed into the zygote mount namespace as /system/bin/su by the
 * jailbreak overlay. It connects to srmd without the shell token; the daemon
 * authenticates the connecting process by SO_PEERCRED and resolves the app
 * package from the process ancestry (peer.c). The policy rule for that
 * uid+package decides whether a session may be opened. An app with no rule
 * creates a pending request, waits for the manager decision, and runs the
 * command through the existing session/shell path when approved.
 */
#define _GNU_SOURCE 1
#include "srm.h"

#include <arpa/inet.h>
#include <errno.h>
#include <netinet/in.h>
#include <pwd.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/prctl.h>
#include <sys/socket.h>
#include <sys/types.h>
#include <sys/un.h>
#include <time.h>
#include <unistd.h>

#define SU_VERSION "PhantomSU su 1.0 (SRM1)"

struct su_conn {
    struct srm_paths paths;
    int last_errno;
    int tcp;
};

static int connect_daemon(int *fd_out, struct su_conn *c) {
    *fd_out = -1;
    c->last_errno = 0;
    c->tcp = 0;
    char pnote[SRM_PATH_MAX];
    snprintf(pnote, sizeof(pnote), "%s/sock.port", c->paths.db);
    char ptxt[32];
    if (srm_read_file(pnote, ptxt, sizeof(ptxt)) == 0) {
        int port = atoi(ptxt);
        if (port > 0) {
            int fd = socket(AF_INET, SOCK_STREAM | SOCK_CLOEXEC, 0);
            if (fd < 0) { c->last_errno = errno; return -1; }
            struct sockaddr_in in;
            memset(&in, 0, sizeof(in));
            in.sin_family = AF_INET;
            in.sin_addr.s_addr = htonl(0x7f000001u);
            in.sin_port = htons((uint16_t)port);
            if (connect(fd, (struct sockaddr *)&in, sizeof(in)) != 0) {
                c->last_errno = errno;
                close(fd);
                return -1;
            }
            c->tcp = 1;
            *fd_out = fd;
            return 0;
        }
    }
    int fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (fd < 0) { c->last_errno = errno; return -1; }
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
    if (connect(fd, (struct sockaddr *)&addr, len) != 0) {
        c->last_errno = errno;
        close(fd);
        return -1;
    }
    *fd_out = fd;
    return 0;
}

/* Reads the first response line and drains through the END line. */
static int read_reply(int fd, char *resp, size_t cap) {
    char line[SRM_MAX_LINE];
    size_t off = 0;
    int have_first = 0;
    resp[0] = 0;
    for (;;) {
        char ch;
        ssize_t n = recv(fd, &ch, 1, 0);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) {
            if (!have_first && off) {
                line[off] = 0;
                snprintf(resp, cap, "%s", line);
                return 0;
            }
            return -1;
        }
        if (ch == '\n') {
            line[off] = 0;
            if (!strcmp(line, "END")) {
                if (!have_first) snprintf(resp, cap, "%s", "");
                return 0;
            }
            if (!have_first) {
                snprintf(resp, cap, "%s", line);
                have_first = 1;
            }
            off = 0;
            continue;
        }
        if (off + 1 < sizeof(line)) line[off++] = ch;
    }
}

static int rpc_once(struct su_conn *c, const char *op, const char *a1,
                    const char *a2, char *resp, size_t cap) {
    int fd = -1;
    if (connect_daemon(&fd, c) != 0) return -1;
    char line[SRM_MAX_LINE];
    int n = snprintf(line, sizeof(line), "%s - %u %s %s %s S0 P%d\n",
                     SRM_PROTO_VERSION, (unsigned)getuid(), op,
                     (a1 && *a1) ? a1 : "-", (a2 && *a2) ? a2 : "-", (int)getpid());
    if (n <= 0 || (size_t)n >= sizeof(line)) {
        close(fd);
        errno = E2BIG;
        c->last_errno = errno;
        return -1;
    }
    ssize_t w = send(fd, line, (size_t)n, MSG_NOSIGNAL);
    if (w != n) {
        c->last_errno = errno;
        close(fd);
        return -1;
    }
    int rc = read_reply(fd, resp, cap);
    close(fd);
    if (rc != 0) c->last_errno = ECONNRESET;
    return rc;
}

static void print_reply_error(const char *what, const char *resp) {
    const char *msg = resp;
    if (!strncmp(resp, "ERR", 3)) msg = resp + 3;
    while (*msg == ' ') msg++;
    fprintf(stderr, "su: %s%s%s\n", what ? what : "", what ? ": " : "",
            *msg ? msg : "denied");
}

static int parse_uint_field(const char *resp, const char *key, unsigned *out) {
    const char *p = strstr(resp, key);
    if (!p) return -1;
    p += strlen(key);
    int v = atoi(p);
    if (v < 0) return -1;
    *out = (unsigned)v;
    return 0;
}

static int parse_timeout_field(const char *resp) {
    const char *p = strstr(resp, "timeout=");
    if (!p) return SRM_DEFAULT_REQUEST_TIMEOUT;
    p += 8;
    int v = atoi(p);
    if (v <= 0 || v > 300) v = SRM_DEFAULT_REQUEST_TIMEOUT;
    return v;
}

static const char b64tab[] =
    "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";

static int b64_encode(const unsigned char *in, size_t n, char *out, size_t cap) {
    size_t o = 0;
    for (size_t i = 0; i < n; i += 3) {
        unsigned v = (unsigned)in[i] << 16;
        if (i + 1 < n) v |= (unsigned)in[i + 1] << 8;
        if (i + 2 < n) v |= in[i + 2];
        int groups = (i + 2 < n) ? 4 : (i + 1 < n) ? 3 : 2;
        for (int g = 0; g < 4; g++) {
            if (g < groups) {
                if (o + 1 >= cap) return -1;
                out[o++] = b64tab[(v >> (18 - g * 6)) & 0x3f];
            } else {
                if (o + 1 >= cap) return -1;
                out[o++] = '=';
            }
        }
    }
    if (o >= cap) return -1;
    out[o] = 0;
    return (int)o;
}

static void quote_append(const char *arg, char *out, size_t cap) {
    size_t o = strlen(out);
    if (o + 2 < cap) out[o++] = '\'';
    for (const char *p = arg; *p && o + 5 < cap; p++) {
        if (*p == '\'') {
            memcpy(out + o, "'\\''", 4);
            o += 4;
        } else {
            out[o++] = *p;
        }
    }
    if (o + 1 < cap) out[o++] = '\'';
    out[o] = 0;
}

static void usage(FILE *f) {
    fprintf(f,
            "usage: su [options] [-] [user [command [args...]]]\n"
            "  -c, --command CMD        run CMD with the root shell\n"
            "  -s, --shell SHELL        use SHELL for command/interactive mode\n"
            "  -g, --group GID          set primary group GID\n"
            "  -G, --supp-group GID     add supplementary group (comma list or repeated)\n"
            "  -Z, --context CONTEXT    set the SELinux context\n"
            "  -M, -mm, --mount-master  use the init mount namespace\n"
            "  -l, --login, -          login shell\n"
            "  -p, --preserve-environment  keep HOME/USER/LOGNAME/SHELL\n"
            "      --ksu-no-new-privs   set no_new_privs for the shell (and children)\n"
            "  -v, --version            show version\n");
}

static int parse_su_uint(const char *s, int *out) {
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

static int add_supp_groups(struct srm_su_opts *o, const char *arg) {
    char buf[256];
    if (!arg || !*arg || strlen(arg) >= sizeof(buf)) return -1;
    snprintf(buf, sizeof(buf), "%s", arg);
    char *save = NULL;
    for (char *t = strtok_r(buf, ",", &save); t; t = strtok_r(NULL, ",", &save)) {
        if (o->groups_count >= SRM_MAX_GROUPS) return -1;
        int g = 0;
        if (parse_su_uint(t, &g) != 0) return -1;
        o->groups[o->groups_count++] = g;
    }
    if (strstr(arg, ",,") || arg[0] == ',' || arg[strlen(arg) - 1] == ',') return -1;
    return 0;
}

/* Returns 1 and fills uid when arg names a user, 0 when it is not a user
 * operand (old PhantomSU treated it as a command), -2 on an invalid numeric. */
static int resolve_user_arg(const char *arg, int *uid_out) {
    if (!arg || !*arg) return 0;
    if (!strcmp(arg, "0") || !strcmp(arg, "root")) {
        *uid_out = 0;
        return 1;
    }
    if (arg[0] >= '0' && arg[0] <= '9') {
        int v = 0;
        if (parse_su_uint(arg, &v) != 0) return -2;
        *uid_out = v;
        return 1;
    }
    struct passwd *pw = getpwnam(arg);
    if (pw) {
        if (pw->pw_uid > 99999) return -2;
        *uid_out = (int)pw->pw_uid;
        return 1;
    }
    return 0;
}

/* Waits for a user decision after creating a pending request. Returns 1 when
 * the package became allowed, 0 when rejected/timed out, -1 on transport error. */
static int wait_for_approval(struct su_conn *c, const char *initial_req,
                             char *resp, size_t cap) {
    int timeout = parse_timeout_field(initial_req);
    time_t deadline = time(NULL) + timeout + 1;
    for (;;) {
        struct timespec ts = { 0, 250000000L };
        nanosleep(&ts, NULL);
        if (rpc_once(c, "auth", NULL, NULL, resp, cap) != 0) return -1;
        if (!strncmp(resp, "OK allow", 8)) return 1;
        if (strstr(resp, "veto=deny")) return 0;
        if (time(NULL) >= deadline) return 0;
    }
}

int main(int argc, char **argv) {
    signal(SIGPIPE, SIG_IGN);
    const char *nns = getenv("KSU_NO_NEW_PRIVS");
    if ((nns && *nns && strcmp(nns, "0") != 0) ||
        prctl(PR_GET_NO_NEW_PRIVS, 0, 0, 0, 0) == 1) {
        fprintf(stderr, "su: no_new_privs is set; su cannot escalate\n");
        return 1;
    }
    struct srm_su_opts opts;
    srm_su_opts_init(&opts);
    const char *shell = "/system/bin/sh";
    const char *cmd = NULL;
    int login = 0, preserve = 0, mount_master = 0, nnp = 0;
    int identity = 0, has_uid = 0, uid = 0, has_gid = 0, gid = 0;
    int cmd_extra = -1;
    const char *freev[128];
    int nfree = 0;
    int stop_opts = 0;
    int i = 1;
    while (i < argc) {
        const char *a = argv[i];
        if (!stop_opts && !strcmp(a, "--")) { stop_opts = 1; i++; continue; }
        if (!stop_opts && a[0] == '-' && a[1]) {
            if (!strcmp(a, "-v") || !strcmp(a, "-V") || !strcmp(a, "--version")) {
                puts(SU_VERSION);
                return 0;
            }
            if (!strcmp(a, "-h") || !strcmp(a, "--help")) {
                usage(stdout);
                return 0;
            }
            if (!strcmp(a, "-l") || !strcmp(a, "--login")) { login = 1; i++; continue; }
            if (!strcmp(a, "-p") || !strcmp(a, "--preserve-environment")) {
                preserve = 1; i++; continue;
            }
            if (!strcmp(a, "-M") || !strcmp(a, "-mm") || !strcmp(a, "-m") ||
                !strcmp(a, "--mount-master")) {
                mount_master = 1; i++; continue;
            }
            if (!strcmp(a, "--ksu-no-new-privs")) { nnp = 1; i++; continue; }
            if (!strcmp(a, "-W") || !strcmp(a, "--no-wrapper")) { i++; continue; }
            char opt = 0;
            const char *val = NULL;
            if (a[0] == '-' && a[1] == '-' && a[2]) {
                static const struct { const char *name; char opt; } longv[] = {
                    {"--command", 'c'}, {"--shell", 's'}, {"--group", 'g'},
                    {"--supp-group", 'G'}, {"--context", 'Z'},
                };
                for (size_t k = 0; k < sizeof(longv) / sizeof(longv[0]); k++) {
                    size_t nl = strlen(longv[k].name);
                    if (!strncmp(a, longv[k].name, nl) && (a[nl] == 0 || a[nl] == '=')) {
                        opt = longv[k].opt;
                        if (a[nl] == '=') {
                            val = a + nl + 1;
                        } else {
                            if (i + 1 >= argc) { usage(stderr); return 1; }
                            val = argv[++i];
                        }
                        break;
                    }
                }
            } else if (strchr("csgGZ", a[1])) {
                opt = a[1];
                if (a[2]) val = a + 2;
                else {
                    if (i + 1 >= argc) { usage(stderr); return 1; }
                    val = argv[++i];
                }
            }
            if (!opt) {
                fprintf(stderr, "su: unknown option %s\n", a);
                return 1;
            }
            if (opt == 'c') {
                cmd = val;
                cmd_extra = i + 1;
                i = argc;
                break;
            } else if (opt == 's') {
                shell = val;
            } else if (opt == 'g') {
                if (parse_su_uint(val, &gid) != 0) {
                    fprintf(stderr, "su: invalid group '%s'\n", val);
                    return 1;
                }
                has_gid = 1;
                identity = 1;
            } else if (opt == 'G') {
                if (add_supp_groups(&opts, val) != 0) {
                    fprintf(stderr, "su: invalid supplementary group '%s'\n", val);
                    return 1;
                }
                identity = 1;
            } else if (opt == 'Z') {
                if (!srm_selinux_context_valid(val)) {
                    fprintf(stderr, "su: invalid SELinux context '%s'\n", val);
                    return 1;
                }
                snprintf(opts.context, sizeof(opts.context), "%s", val);
                opts.has_context = 1;
            }
            i++;
            continue;
        }
        if (nfree >= (int)(sizeof(freev) / sizeof(freev[0]))) {
            fprintf(stderr, "su: too many arguments\n");
            return 2;
        }
        freev[nfree++] = a;
        i++;
    }

    int uidx = 0;
    if (uidx < nfree && !strcmp(freev[uidx], "-")) {
        login = 1;
        uidx++;
    }
    int have_user = 0;
    if (uidx < nfree) {
        int u = 0;
        int ur = resolve_user_arg(freev[uidx], &u);
        if (ur == -2) {
            fprintf(stderr, "su: invalid user '%s'\n", freev[uidx]);
            return 1;
        }
        if (ur == 1) {
            has_uid = 1;
            uid = u;
            identity = 1;
            have_user = 1;
            uidx++;
        }
    }
    if (cmd && uidx < nfree && !have_user) {
        fprintf(stderr, "su: unknown user '%s'\n", freev[uidx]);
        return 1;
    }
    if (strlen(shell) >= sizeof(opts.shell)) {
        fprintf(stderr, "su: shell path too long\n");
        return 1;
    }
    opts.identity = identity;
    opts.has_uid = has_uid;
    opts.uid = uid;
    opts.has_gid = has_gid;
    opts.gid = gid;
    opts.login = login;
    opts.preserve_env = preserve;
    opts.mount_master = mount_master;
    opts.no_new_privs = nnp;
    snprintf(opts.shell, sizeof(opts.shell), "%s", shell);
    char verr[128] = {0};
    if (srm_su_opts_valid(&opts, verr, sizeof(verr)) != 0) {
        fprintf(stderr, "su: invalid option: %s\n", verr[0] ? verr : "bad value");
        return 1;
    }

    char command[SRM_MAX_LINE * 2];
    command[0] = 0;
    if (cmd) {
        if (strlen(cmd) + 3 >= sizeof(command)) {
            fprintf(stderr, "su: command too long\n");
            return 2;
        }
        snprintf(command, sizeof(command), "%s", cmd);
        for (int j = cmd_extra; j >= 0 && j < argc; j++) {
            if (strlen(command) + strlen(argv[j]) + 2 >= sizeof(command)) {
                fprintf(stderr, "su: command too long\n");
                return 2;
            }
            strncat(command, " ", sizeof(command) - strlen(command) - 1);
            strncat(command, argv[j], sizeof(command) - strlen(command) - 1);
        }
    } else if (uidx < nfree) {
        for (; uidx < nfree; uidx++) {
            if (strlen(command) + strlen(freev[uidx]) + 4 >= sizeof(command)) {
                fprintf(stderr, "su: command too long\n");
                return 2;
            }
            if (command[0]) strncat(command, " ", sizeof(command) - strlen(command) - 1);
            quote_append(freev[uidx], command, sizeof(command));
        }
    } else {
        snprintf(command, sizeof(command), "exec %s", login ? "-a - " : "");
        quote_append(shell, command, sizeof(command));
        strncat(command, " -i", sizeof(command) - strlen(command) - 1);
    }

    char payload[SRM_MAX_LINE - 1000];
    if (srm_su_encode_payload(&opts, command, payload, sizeof(payload)) != 0) {
        fprintf(stderr, "su: command or options too long\n");
        return 2;
    }
    char b64[SRM_MAX_LINE];
    if (b64_encode((const unsigned char *)payload, strlen(payload), b64, sizeof(b64)) < 0) {
        fprintf(stderr, "su: command too long (%zu bytes)\n", strlen(command));
        return 2;
    }

    struct su_conn c;
    memset(&c, 0, sizeof(c));
    srm_paths_default(&c.paths, getenv("SRM_DB"));
    char resp[SRM_MAX_LINE];
    unsigned session = 0;
    int pending_tried = 0;
    for (;;) {
        if (rpc_once(&c, "open", NULL, NULL, resp, sizeof(resp)) != 0) {
            fprintf(stderr, "su: cannot connect to srmd: %s\n", strerror(c.last_errno));
            return 1;
        }
        if (!strncmp(resp, "OK", 2)) {
            if (parse_uint_field(resp, "session=", &session) != 0 || session == 0) {
                fprintf(stderr, "su: open reply carried no session\n");
                return 1;
            }
            break;
        }
        if (!pending_tried && strstr(resp, "no grant")) {
            pending_tried = 1;
            char req[SRM_MAX_LINE];
            if (rpc_once(&c, "request", NULL, NULL, req, sizeof(req)) != 0) {
                fprintf(stderr, "su: cannot connect to srmd: %s\n", strerror(c.last_errno));
                return 1;
            }
            if (!strncmp(req, "OK approved", 11)) continue;
            if (strncmp(req, "OK", 2) != 0) {
                print_reply_error("su", req);
                return 1;
            }
            int approved = wait_for_approval(&c, req, resp, sizeof(resp));
            if (approved < 0) {
                fprintf(stderr, "su: cannot connect to srmd: %s\n", strerror(c.last_errno));
                return 1;
            }
            if (!approved) {
                fprintf(stderr, "su: permission request was denied or timed out\n");
                return 1;
            }
            continue;
        }
        print_reply_error("su", resp);
        return 1;
    }

    int fd = -1;
    if (connect_daemon(&fd, &c) != 0) {
        fprintf(stderr, "su: cannot connect to srmd: %s\n", strerror(c.last_errno));
        return 1;
    }
    char line[SRM_MAX_LINE];
    int n = snprintf(line, sizeof(line), "%s - %u shell %u __B64__ %s P%d\n",
                     SRM_PROTO_VERSION, (unsigned)getuid(), session, b64,
                     (int)getpid());
    if (n <= 0 || (size_t)n >= sizeof(line)) {
        close(fd);
        rpc_once(&c, "close", NULL, NULL, resp, sizeof(resp));
        fprintf(stderr, "su: command too long for the request line\n");
        return 2;
    }
    if (c.tcp) {
        if (send(fd, line, (size_t)n, MSG_NOSIGNAL) != n) {
            close(fd);
            fprintf(stderr, "su: send: %s\n", strerror(errno));
            return 1;
        }
        int r = read_reply(fd, resp, sizeof(resp));
        close(fd);
        if (r != 0) {
            fprintf(stderr, "su: no reply from srmd\n");
            return 1;
        }
        int code = 1;
        if (strncmp(resp, "OK", 2) != 0) {
            print_reply_error("su", resp);
        } else {
            const char *ex = strstr(resp, "exit=");
            if (ex) code = atoi(ex + 5);
            else code = 0;
            const char *out = strstr(resp, "out=");
            if (out) {
                for (const char *q = out + 4; *q; q++) {
                    if (q[0] == '\\' && q[1] == 'n') {
                        fputc('\n', stdout);
                        q++;
                    } else {
                        fputc(*q, stdout);
                    }
                }
                fflush(stdout);
            }
            const char *tr = strstr(resp, "truncated=1");
            if (tr && (!out || tr < out)) fprintf(stderr, "su: output truncated\n");
        }
        char sid[16];
        snprintf(sid, sizeof(sid), "%u", session);
        (void)rpc_once(&c, "close", sid, NULL, resp, sizeof(resp));
        return code;
    }
    int fdlist[3] = { 0, 1, 2 };
    char ctrl[CMSG_SPACE(sizeof(int) * 3)];
    memset(ctrl, 0, sizeof(ctrl));
    struct iovec iov = { line, (size_t)n };
    struct msghdr msg;
    memset(&msg, 0, sizeof(msg));
    msg.msg_iov = &iov;
    msg.msg_iovlen = 1;
    msg.msg_control = ctrl;
    msg.msg_controllen = sizeof(ctrl);
    struct cmsghdr *cm = CMSG_FIRSTHDR(&msg);
    cm->cmsg_level = SOL_SOCKET;
    cm->cmsg_type = SCM_RIGHTS;
    cm->cmsg_len = CMSG_LEN(sizeof(fdlist));
    memcpy(CMSG_DATA(cm), fdlist, sizeof(fdlist));
    if (sendmsg(fd, &msg, MSG_NOSIGNAL) < 0) {
        close(fd);
        fprintf(stderr, "su: sendmsg: %s\n", strerror(errno));
        return 1;
    }
    int r = read_reply(fd, resp, sizeof(resp));
    close(fd);
    if (r != 0) {
        fprintf(stderr, "su: no reply from srmd\n");
        return 1;
    }
    int code = 1;
    if (strncmp(resp, "OK", 2) != 0) {
        print_reply_error("su", resp);
    } else {
        const char *ex = strstr(resp, "exit=");
        if (ex) code = atoi(ex + 5);
        else code = 0;
    }
    char sid[16];
    snprintf(sid, sizeof(sid), "%u", session);
    (void)rpc_once(&c, "close", sid, NULL, resp, sizeof(resp));
    return code;
}
