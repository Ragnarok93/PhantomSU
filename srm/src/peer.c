/* Peer identity for unix-socket callers.
 *
 * The daemon must never believe a package name the caller typed. For an app
 * peer the kernel hands us the connecting process (SO_PEERCRED: uid, pid, gid);
 * Android app processes carry their package as argv[0], so the package is read
 * from that process's own /proc/<pid>/cmdline and cross-checked against the uid
 * the kernel reported. A caller cannot name a package it does not run as: the
 * cmdline belongs to its process, and a pid whose status uid differs from the
 * peer uid is refused (that would be a recycled pid, not the caller).
 *
 * SRM_PROC exists so host tests can point the same parser at a fake /proc tree;
 * on device it is always /proc.
 */
#include "srm.h"

#include <arpa/inet.h>
#include <ctype.h>
#include <fcntl.h>
#include <netinet/in.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <unistd.h>

static const char *proc_root(void) {
    const char *p = getenv("SRM_PROC");
    return p && *p ? p : "/proc";
}

static int read_small(const char *path, char *buf, size_t cap) {
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return -1;
    ssize_t n = read(fd, buf, cap - 1);
    close(fd);
    if (n <= 0) return -1;
    buf[n] = 0;
    return 0;
}

/* procfs seq_files (net/tcp) return their content in chunks, so one read()
 * can stop long before the row we need. Read until EOF or the buffer is full. */
static int read_all(const char *path, char *buf, size_t cap) {
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return -1;
    size_t off = 0;
    while (off + 1 < cap) {
        ssize_t n = read(fd, buf + off, cap - 1 - off);
        if (n <= 0) break;
        off += (size_t)n;
    }
    close(fd);
    if (off == 0) return -1;
    buf[off] = 0;
    return 0;
}

int srm_package_valid(const char *pkg) {
    if (!pkg || !*pkg || strlen(pkg) >= SRM_PKG_MAX) return 0;
    if (!strchr(pkg, '.')) return 0;              /* Android packages are reverse-DNS */
    if (pkg[0] == '.' || pkg[strlen(pkg) - 1] == '.') return 0;
    for (const char *p = pkg; *p; p++) {
        unsigned char c = (unsigned char)*p;
        if (!(isalnum(c) || c == '.' || c == '_' || c == '-')) return 0;
        if (c == '.' && p[1] == '.') return 0;
    }
    return 1;
}

/* Reads the uid the kernel reports for pid from /proc/<pid>/status. */
static int proc_uid(pid_t pid, uid_t *out) {
    char path[64], buf[1024];
    snprintf(path, sizeof(path), "%s/%d/status", proc_root(), (int)pid);
    if (read_small(path, buf, sizeof(buf)) != 0) return -1;
    char *line = strstr(buf, "\nUid:");
    if (!line) return -1;
    unsigned u = 0;
    if (sscanf(line + 5, "%u", &u) != 1) return -1;
    *out = (uid_t)u;
    return 0;
}

/* AF_INET carries no SO_PEERCRED, but the kernel still records which uid owns
 * each socket. Match the accepted connection's 4-tuple against /proc/net/tcp{,6}
 * and read the client socket's uid column: that is kernel data, not a claim. The
 * client's pid then has to agree with it (srm_peer_package). */
static int tcp_uid_in(const char *path, unsigned lport, unsigned rport, uid_t *out) {
    char buf[1 << 18];
    if (read_all(path, buf, sizeof(buf)) != 0) return -1;
    char *save = NULL;
    for (char *line = strtok_r(buf, "\n", &save); line; line = strtok_r(NULL, "\n", &save)) {
        unsigned l = 0, r = 0, u = 0;
        char la[80] = {0}, ra[80] = {0};
        /* sl local rem st tx:rx tr:when retrnsmt uid timeout inode */
        if (sscanf(line, "%*s %79s %79s %*s %*s %*s %*s %u", la, ra, &u) != 3) continue;
        const char *c = strrchr(la, ':');
        if (c) l = (unsigned)strtoul(c + 1, NULL, 16);
        c = strrchr(ra, ':');
        if (c) r = (unsigned)strtoul(c + 1, NULL, 16);
        if (l == lport && r == rport) { *out = (uid_t)u; return 0; }
    }
    return -1;
}

int srm_tcp_peer_uid(int fd, uid_t *out) {
    if (!out) return -1;
    struct sockaddr_storage me, peer;
    socklen_t ml = sizeof(me), pl = sizeof(peer);
    if (getsockname(fd, (struct sockaddr *)&me, &ml) != 0) return -1;
    if (getpeername(fd, (struct sockaddr *)&peer, &pl) != 0) return -1;
    unsigned lport, rport;
    if (me.ss_family == AF_INET) {
        lport = ntohs(((struct sockaddr_in *)&peer)->sin_port);
        rport = ntohs(((struct sockaddr_in *)&me)->sin_port);
    } else if (me.ss_family == AF_INET6) {
        lport = ntohs(((struct sockaddr_in6 *)&peer)->sin6_port);
        rport = ntohs(((struct sockaddr_in6 *)&me)->sin6_port);
    } else {
        return -1;
    }
    char path[300];
    snprintf(path, sizeof(path), "%s/net/tcp", proc_root());
    if (tcp_uid_in(path, lport, rport, out) == 0) return 0;
    snprintf(path, sizeof(path), "%s/net/tcp6", proc_root());
    return tcp_uid_in(path, lport, rport, out);
}

static int proc_ppid(pid_t pid, pid_t *out) {
    char path[64], buf[1024];
    snprintf(path, sizeof(path), "%s/%d/status", proc_root(), (int)pid);
    if (read_small(path, buf, sizeof(buf)) != 0) return -1;
    for (char *p = buf; *p; ) {
        if (!strncmp(p, "PPid:", 5)) {
            long v = strtol(p + 5, NULL, 10);
            if (v <= 0) return -1;
            *out = (pid_t)v;
            return 0;
        }
        char *nl = strchr(p, '\n');
        if (!nl) break;
        p = nl + 1;
    }
    return -1;
}

static int proc_arg0(pid_t pid, char *out, size_t cap) {
    char path[64], buf[SRM_PKG_MAX * 2];
    snprintf(path, sizeof(path), "%s/%d/cmdline", proc_root(), (int)pid);
    if (read_small(path, buf, sizeof(buf)) != 0) return -1;
    size_t n = strnlen(buf, sizeof(buf));
    if (n == 0) return -1;
    const char *base = strrchr(buf, '/');
    base = base ? base + 1 : buf;
    if (!*base) return -1;
    snprintf(out, cap, "%s", base);
    return 0;
}

static void pkg_from_arg0(const char *arg0, char *out, size_t cap) {
    snprintf(out, cap, "%s", arg0);
    char *colon = strchr(out, ':');   /* Android remote process name pkg:proc */
    if (colon) *colon = 0;
}

int srm_peer_package(pid_t pid, uid_t uid, char *out, size_t cap) {
    if (!out || cap == 0 || pid <= 0) return -1;
    out[0] = 0;
    uid_t puid = 0;
    if (proc_uid(pid, &puid) != 0 || puid != uid) return -1;

    char arg0[SRM_PKG_MAX * 2], pkg[SRM_PKG_MAX];
    if (proc_arg0(pid, arg0, sizeof(arg0)) != 0) return -1;
    pkg_from_arg0(arg0, pkg, sizeof(pkg));
    if (!srm_package_valid(pkg)) return -1;
    snprintf(out, cap, "%s", pkg);
    return 0;
}

/* The app-facing su client is a child (or a child of a shell child) of an app
 * process, so its own argv[0] is "su", not the package name. Walk the parent
 * chain inside the same uid and accept the first ancestor whose argv[0] is a
 * package name. Only a process whose own argv[0] is "su" may use this path,
 * so normal peer checks stay as strict as before. */
int srm_peer_package_ancestor(pid_t pid, uid_t uid, char *out, size_t cap) {
    if (!out || cap == 0 || pid <= 0) return -1;
    out[0] = 0;
    uid_t puid = 0;
    if (proc_uid(pid, &puid) != 0 || puid != uid) return -1;
    char self[SRM_PKG_MAX * 2];
    if (proc_arg0(pid, self, sizeof(self)) != 0 || strcmp(self, "su") != 0)
        return -1;
    pid_t cur = pid;
    for (int depth = 0; depth < 8; depth++) {
        pid_t ppid = 0;
        if (proc_ppid(cur, &ppid) != 0 || ppid <= 1 || ppid == cur) break;
        uid_t auid = 0;
        if (proc_uid(ppid, &auid) != 0 || auid != uid) break;
        char arg0[SRM_PKG_MAX * 2], pkg[SRM_PKG_MAX];
        if (proc_arg0(ppid, arg0, sizeof(arg0)) == 0) {
            pkg_from_arg0(arg0, pkg, sizeof(pkg));
            if (srm_package_valid(pkg)) {
                snprintf(out, cap, "%s", pkg);
                return 0;
            }
        }
        cur = ppid;
    }
    return -1;
}
