/* srmd — session-bound root service.
 *
 * Runs as uid 0 (started from the ephemeral GhostLock root session), listens on
 * a 0600 unix socket, and only acts for callers that (a) present the shared
 * token, (b) present their own real uid (checked with SO_PEERCRED) and (c) hold
 * an allow rule in the policy for the package they claim. Every decision is
 * appended to audit.log. Sessions are written to <db>/sessions.state after every
 * change, so a daemon restart keeps them. Revocation, explicit close, policy
 * grant expiry, an explicit finite consent deadline or an optional --ttl
 * inactivity bound end a session; by default there is no inactivity expiry.
 */
#include "srm.h"
#include "zygisk.h"
#include "soft_reboot.h"
#include "risk.h"

#define _GNU_SOURCE 1
#include <ctype.h>
#include <errno.h>
#include <fcntl.h>
#include <grp.h>
#include <poll.h>
#include <signal.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <dirent.h>
#include <sched.h>
#include <sys/mount.h>
#include <sys/socket.h>
#include <netinet/in.h>
#include <arpa/inet.h>
#include <sys/stat.h>
#include <sys/xattr.h>
#include <sys/un.h>
#include <sys/wait.h>
#include <sys/utsname.h>
#include <time.h>
#include <unistd.h>
#include <pthread.h>
#ifdef __ANDROID__
#include <sys/system_properties.h>
#endif

static struct srm_paths g_paths;
static struct srm_policy g_policy;
static struct srm_session g_sessions[SRM_MAX_SESSIONS];
static size_t g_session_count;
static char g_token[SRM_TOKEN_LEN + 1];
static int g_unpriv_test;      /* test-only: relax the uid-0 start requirement */
static int g_app_clients = 1;  /* socket reachable by app peers; identity from SO_PEERCRED */
static const char *g_manager_pkg; /* consent UI package (--manager-pkg), peer-authenticated */
static int g_tcp_port = -1;
static int g_mount_modules = 1;
static const char *g_boot_hook = NULL;   /* --boot-hook SCRIPT: run at startup through the root executor */
static const char *g_boot_pfd = "/data/adb/post-fs-data.d";  /* --boot-pfd DIR */
static char g_soft_adb[SRM_PATH_MAX] = "/data/adb";
static char g_soft_cgroup[SRM_PATH_MAX] = "/sys/fs/cgroup/ksu_modules";
static pthread_mutex_t g_soft_lock = PTHREAD_MUTEX_INITIALIZER;
struct soft_job_state {
    int active;
    int done;
    int ok;
    char id[32];
    char state[24];
    char step[64];
    char error[256];
    char detail[1024];
    time_t started;
    time_t updated;
};
static struct soft_job_state g_soft_job;
static int g_zygisk_poll = 5;      /* --zygisk-poll SEC; 0 disables supervision */
static int g_zygisk_wait_ms = 10000; /* start confirmation window */
static int jb_helper_path(char *out, size_t cap);
static int jb_su_path(char *out, size_t cap);
static int jb_install_script_path(char *out, size_t cap);
static int jb_exec_shim_path(char *out, size_t cap);
static int jb_exec_shim32_path(char *out, size_t cap);
static int jb_tool_path(const char *name, const char *fallback, char *out, size_t cap);
static int zygisk_probe_provider(const struct zygisk_provider *p,
                                 struct zygisk_provider_status *out,
                                 char *err, size_t errlen);
static int zygisk_znext_start(const struct zygisk_provider *p, char *err, size_t errlen);
static int g_ttl = SRM_DEFAULT_TTL;  /* --ttl SEC; 0 = no inactivity expiry */
static int g_req_timeout = SRM_DEFAULT_REQUEST_TIMEOUT;  /* --request-timeout SEC */
static uint32_t g_next_session = 1;
static struct srm_pending g_pending[SRM_MAX_PENDING];
static size_t g_pending_count;
static uint32_t g_next_request = 1;

/* One recursive lock serialises the session table and the policy. Connection
 * workers take it for a whole request, except for `shell`: those release it while
 * the user's command runs, so one long root command cannot freeze the daemon (or
 * block the request that would terminate it). */
static pthread_mutex_t g_lock;
static void lock_state(void) { pthread_mutex_lock(&g_lock); }
static void unlock_state(void) { pthread_mutex_unlock(&g_lock); }

static void reply(int fd, const char *status, const char *fmt, ...) {
    char body[SRM_MAX_LINE];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(body, sizeof(body), fmt, ap);
    va_end(ap);
    char out[SRM_MAX_LINE + 16];
    int n = snprintf(out, sizeof(out), "%s %s\nEND\n", status, body);
    if (n > 0) (void)write(fd, out, (size_t)n);
}

/* Remembers which path failed and why, so main() can name both instead of a bare
 * "mkdir: Permission denied". */
static int dir_fail(char *bad, size_t badlen, int *bad_err, const char *path) {
    int e = errno;
    if (bad && badlen) snprintf(bad, badlen, "%s", path);
    if (bad_err) *bad_err = e;
    return -1;
}

static int make_dirs(char *bad, size_t badlen, int *bad_err) {
    /* Traversable but not listable (0711): the uid-0 payload that runs a session
     * command has no CAP_DAC_OVERRIDE on this firmware, so a 0700 directory stops
     * it from even stat()ing the cancellation file it must watch. Nothing in here
     * is group/other readable; the token and audit stay 0600. */
    if (mkdir(g_paths.db, 0711) != 0 && errno != EEXIST)
        return dir_fail(bad, badlen, bad_err, g_paths.db);
    (void)chmod(g_paths.db, 0711);
    /* The module root must let the root child list modules and the uid-2000
     * daemon read inventory, but must not give any access to other local uids.
     * 0770 with the daemon's own group (see make_dirs below) keeps read and
     * write for the daemon and root while removing them for everyone else. */
    if (mkdir(g_paths.modules, 0770) != 0 && errno != EEXIST)
        return dir_fail(bad, badlen, bad_err, g_paths.modules);
    (void)chown(g_paths.modules, (uid_t)-1, getgid());
    (void)chmod(g_paths.modules, 0770);
    /* Existing module dirs may be owned by root or by the daemon from older
     * installs. Keep their owner, move group ownership to the daemon's group,
     * and remove all access for other uids. Measurement needs read/search only;
     * disable/remove flags need write, so the group keeps rwx. */
    DIR *md = opendir(g_paths.modules);
    if (md) {
        struct dirent *e;
        while ((e = readdir(md))) {
            if (e->d_name[0] == '.') continue;
            char p[SRM_PATH_MAX];
            snprintf(p, sizeof(p), "%s/%s", g_paths.modules, e->d_name);
            struct stat st;
            if (lstat(p, &st) == 0 && S_ISDIR(st.st_mode)) {
                (void)chown(p, (uid_t)-1, getgid());
                (void)chmod(p, 0770);
            }
        }
        closedir(md);
    }
    /* The session view root is written by the uid-0 wrapper: every session's
     * view directory is created there by the trusted root shell (see
     * prepare_module_view). The wrapper is not the owner of <db> and has no
     * CAP_DAC_OVERRIDE, so it needs write on the view root itself; 0711 (the
     * <db> mode) denied that and every module view failed with "mkdir: <db>/ns:
     * Permission denied". 0733 gives write without read, like cancel/. The
     * staged views inside stay root:root 0700. */
    char ns[SRM_PATH_MAX];
    snprintf(ns, sizeof(ns), "%s/ns", g_paths.db);
    if (mkdir(ns, 0733) != 0 && errno != EEXIST)
        return dir_fail(bad, badlen, bad_err, ns);
    (void)chmod(ns, 0733);
    /* The BPF diagnostic helper runs in the uid-0 child, which has no usable
     * CAP_DAC_OVERRIDE on this firmware. It writes only its pid, log and
     * status files here; 0777 lets that child create them while the daemon
     * (uid 2000) can still read them. No kernel object is stored here. */
    char bpfdir[SRM_PATH_MAX];
    snprintf(bpfdir, sizeof(bpfdir), "%s/bpf", g_paths.db);
    if (mkdir(bpfdir, 0770) != 0 && errno != EEXIST)
        return dir_fail(bad, badlen, bad_err, bpfdir);
    (void)chown(bpfdir, (uid_t)-1, getgid());
    (void)chmod(bpfdir, 0770);
    return 0;
}

static int load_or_create_token(void) {
    char buf[SRM_TOKEN_LEN + 8] = {0};
    if (srm_read_file(g_paths.token, buf, sizeof(buf)) == 0) {
        size_t n = strlen(buf);
        while (n && (buf[n - 1] == '\n' || buf[n - 1] == ' ')) buf[--n] = 0;
        if (n == SRM_TOKEN_LEN) {
            memcpy(g_token, buf, SRM_TOKEN_LEN);
            g_token[SRM_TOKEN_LEN] = 0;
            return 0;
        }
    }
    if (srm_token_generate(g_token) != 0) return -1;
    if (srm_write_file_0600(g_paths.token, g_token, SRM_TOKEN_LEN) != 0) return -1;
    chmod(g_paths.token, 0600);
    return 0;
}

/* Kernel-provided identity of the caller. A request never supplies any of this;
 * uid, pid and gid come from the connected socket, and the package is derived
 * from the peer pid's own cmdline (peer.c). */
struct peer_id {
    uid_t uid;
    pid_t pid;
    gid_t gid;
    int ok;
};

static struct peer_id peer_of(int fd) {
    struct peer_id p = { (uid_t)-1, -1, (gid_t)-1, 0 };
    struct ucred cred;
    memset(&cred, 0xff, sizeof(cred));   /* AF_INET can "succeed" without filling it */
    socklen_t len = sizeof(cred);
    if (getsockopt(fd, SOL_SOCKET, SO_PEERCRED, &cred, &len) != 0) return p;
    if (cred.uid == (uid_t)-1 || cred.pid <= 0) return p;
    p.uid = cred.uid;
    p.pid = cred.pid;
    p.gid = cred.gid;
    p.ok = 1;
    return p;
}

static struct srm_session *session_find(uint32_t id) {
    lock_state();
    for (size_t i = 0; i < g_session_count; i++)
        if (g_sessions[i].id == id) { unlock_state(); return &g_sessions[i]; }
    unlock_state();
    return NULL;
}

/* Defined with the module view below; a session that ends must never leave its
 * staged view behind (that would outlive the root it was scoped to). */
static void drop_module_view(uint32_t sid);
/* Defined below; a session that ends must also leave the on-disk table. */
static void sessions_save_locked(void);

/* ---- ending a session's root work ---------------------------------------
 * A session's command runs as uid 0 inside the chain's root service, and this
 * daemon is uid 2000, so it cannot signal that shell (no CAP_KILL, different
 * uid). Every command is therefore wrapped in a shell that watches
 * `<db>/cancel/<sid>`: when that file appears, the wrapper — which *is* uid 0 and
 * owns its own process group — SIGKILLs the whole group and exits 137.
 *
 * The daemon writes the file, waits a short grace, then verifies through /proc
 * that the shell pid and process group it recorded are gone. So teardown does
 * not depend on a signal permission the daemon does not have, and the audit
 * states the measured outcome (`tree=gone` / `survived` / `none`). */

/* The wrapper polls once a second, so the grace only has to cover one poll plus
 * the SIGKILL round trip. */
#define SRM_CANCEL_GRACE_MS 3000

static void cancel_path(uint32_t sid, const char *suffix, char *out, size_t len) {
    snprintf(out, len, "%s/cancel/%u%s", g_paths.db, sid, suffix ? suffix : "");
}

/* The cancellation directory is the daemon's own (uid 2000). The root wrapper
 * has to create `<sid>.live` in it, and on this firmware the uid-0 payload has
 * no CAP_DAC_OVERRIDE (see make_dirs), so 0711 denied that create and left
 * "sh: can't create .../cancel/<n>.live: Permission denied" in every session.
 * 0733 gives write without giving read: the wrapper can create its marker and
 * still cannot list other sessions. */
static void cancel_dir_init(void) {
    char dir[SRM_PATH_MAX];
    snprintf(dir, sizeof(dir), "%s/cancel", g_paths.db);
    (void)mkdir(dir, 0733);
    (void)chmod(dir, 0733);
}

/* Whatever is left here belongs to a previous run of the daemon. */
static void clear_stale_cancel(void) {
    char dir[SRM_PATH_MAX];
    snprintf(dir, sizeof(dir), "%s/cancel", g_paths.db);
    DIR *d = opendir(dir);
    if (!d) return;
    struct dirent *e;
    while ((e = readdir(d))) {
        if (!strcmp(e->d_name, ".") || !strcmp(e->d_name, "..")) continue;
        char p[SRM_PATH_MAX];
        snprintf(p, sizeof(p), "%s/%s", dir, e->d_name);
        unlink(p);
    }
    closedir(d);
}

/* Reads /proc/<pid>/stat and reports the state and process group. A killed
 * child that its parent has not reaped yet is a zombie: it is not running work,
 * so teardown must not count it as "still alive" (doing so reported survived
 * for a tree that was already dead). */
static int proc_stat_of(pid_t pid, char *state, long *pgrp) {
    char path[64], buf[512];
    snprintf(path, sizeof(path), "/proc/%d/stat", (int)pid);
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return -1;
    ssize_t n = read(fd, buf, sizeof(buf) - 1);
    close(fd);
    if (n <= 0) return -1;
    buf[n] = 0;
    char *rp = strrchr(buf, ')');          /* comm may contain spaces and ')' */
    if (!rp || rp[1] != ' ') return -1;
    if (state) *state = rp[2];
    long pp = 0, g = 0;
    if (sscanf(rp + 3, "%ld %ld", &pp, &g) < 2) return -1;
    if (pgrp) *pgrp = g;
    return 0;
}

static int pid_alive(pid_t pid) {
    if (pid <= 0) return 0;
    char st = 0;
    if (proc_stat_of(pid, &st, NULL) != 0) return kill(pid, 0) == 0 || errno == EPERM;
    return st != 'Z' && st != 'X';
}

/* Any non-zombie process left in that process group? Scanned from /proc so the
 * answer is about processes, not about permission to signal them. */
static int group_alive(pid_t pgid) {
    if (pgid <= 0) return 0;
    DIR *d = opendir("/proc");
    if (!d) return 1;                      /* cannot tell: assume work remains */
    int live = 0;
    struct dirent *e;
    while (!live && (e = readdir(d))) {
        if (e->d_name[0] < '0' || e->d_name[0] > '9') continue;
        char st = 0;
        long g = 0;
        if (proc_stat_of((pid_t)atoi(e->d_name), &st, &g) != 0) continue;
        if (g != pgid) continue;
        if (st == 'Z' || st == 'X') continue;
        live = 1;
    }
    closedir(d);
    return live;
}

static void session_tag(uint32_t sid, char *out, size_t len);
static int tag_alive(const char *needle);

/* Returns 1 when nothing was running, 0 when the tree is verified gone, -1 when
 * it outlived the grace. detail always carries what was measured. */
static int cancel_session_shell(uint32_t sid, int wait_ms, char *detail, size_t dlen) {
    char cancel[SRM_PATH_MAX], live[SRM_PATH_MAX];
    cancel_path(sid, "", cancel, sizeof(cancel));
    cancel_path(sid, ".live", live, sizeof(live));
    long shell_pid = 0, pgid = 0;
    char buf[128];
    /* The wrapper records "shell_pid pgid" the moment it starts; give it a
     * moment if teardown lands in that window. */
    int have = 0;
    for (int waited = 0; waited < 500; waited += 50) {
        if (srm_read_file(live, buf, sizeof(buf)) == 0) { have = 1; break; }
        usleep(50000);
    }
    if (have) {
        long a = 0, b = 0;
        int got = sscanf(buf, "%ld %ld", &a, &b);
        if (got >= 1) { shell_pid = a; pgid = b > 0 ? b : a; }   /* the shell leads its group */
        else shell_pid = 0;
    }
    /* Match the session's own cancellation path, not the bare tag: the tag is
     * only unique inside one daemon's database, and matching it globally counted
     * processes of another daemon as this session's survivors. */
    char needle[SRM_PATH_MAX + 8];
    snprintf(needle, sizeof(needle), "%s'", cancel);
    int recorded = shell_pid > 0 || pgid > 0;
    /* Written before the decision below and left in place: a shell that starts
     * between the fork and its first poll must still find it and end itself. */
    (void)srm_write_file_0600(cancel, "", 0);
    /* Nothing recorded and nothing tagged: the session never got as far as running
     * a command, so there is no work to end. */
    if (!recorded && tag_alive(needle) == 0) {
        unlink(live);
        unlink(cancel);   /* no root work ever started: leave no marker behind */
        if (detail && dlen) snprintf(detail, dlen, "tree=none");
        return 1;
    }
    /* Teardown can land between the fork and the wrapper writing .live; the tag in
     * the command's argv still tells us whether the work is gone. */
    int gone = 0, left = 0, signalled = 0;
    for (int waited = 0;; waited += 100) {
        /* Same-uid transports (the host, and any run without a root delegation)
         * can end the group from here; on device this is EPERM and the in-session
         * watchdog does it instead. Never signal our own group. */
        if (pgid > 0 && pgid != (long)getpgrp() && pid_alive((pid_t)shell_pid)) {
            (void)kill(-(pid_t)pgid, SIGKILL);
            signalled = 1;
        }
        int pids_ok = !recorded ||
                      (!pid_alive((pid_t)shell_pid) && !group_alive((pid_t)pgid));
        left = tag_alive(needle);
        gone = pids_ok && left == 0;
        if (gone || waited >= wait_ms) break;
        usleep(100000);
    }
    unlink(cancel);
    unlink(live);
    if (detail && dlen)
        snprintf(detail, dlen, "shell_pid=%ld pgid=%ld tag_left=%d direct_kill=%d tree=%s",
                 shell_pid, pgid, left < 0 ? -1 : left, signalled, gone ? "gone" : "survived");
    return gone ? 0 : -1;
}

static void build_child_cmd(const char *command, int as_su,
                            const struct srm_su_exec *su, char *out, size_t cap);

/* Every session command carries this marker in its argv. The chain's root
 * service forks the uid-0 shell itself, so its pid is not something the daemon
 * can record when it starts the command; the marker is how teardown verifies
 * that *that* process is gone, not just the wrapper it can see. */
static void session_tag(uint32_t sid, char *out, size_t len) {
    snprintf(out, len, "srm-sess-%u", sid);
}

/* Non-zombie processes whose command line carries the tag. Returns -1 if /proc
 * cannot be scanned (then teardown does not claim a verified tree). */
static int tag_alive(const char *needle) {
    DIR *d = opendir("/proc");
    if (!d) return -1;
    int hits = 0;
    struct dirent *e;
    while ((e = readdir(d))) {
        if (e->d_name[0] < '0' || e->d_name[0] > '9') continue;
        pid_t pid = (pid_t)atoi(e->d_name);
        char st = 0;
        if (proc_stat_of(pid, &st, NULL) != 0) continue;
        if (st == 'Z' || st == 'X') continue;
        char path[64], buf[1024];
        snprintf(path, sizeof(path), "/proc/%d/cmdline", (int)pid);
        int fd = open(path, O_RDONLY | O_CLOEXEC);
        if (fd < 0) continue;
        ssize_t n = read(fd, buf, sizeof(buf) - 1);
        close(fd);
        if (n <= 0) continue;
        buf[n] = 0;
        for (ssize_t i = 0; i < n; i++) if (!buf[i]) buf[i] = ' ';
        if (strstr(buf, needle)) hits++;
    }
    closedir(d);
    return hits;
}

/* The body every session command runs as, composed so that the *root* shell can
 * end itself. It carries the session tag in its own argv (that is what teardown
 * verifies), records its pid (the daemon cannot see a shell the chain's root
 * service forks) and starts a watchdog that polls the cancellation file and
 * SIGKILLs the group. Only a uid-0 process can signal that group; keeping the
 * watchdog inside the root shell is what makes the kill reach it at all.
 * The watchdog also exits when its shell is gone, so a finished command leaves
 * nothing behind. */
static void build_watched_cmd(const char *command, uint32_t sid, int as_su,
                              const struct srm_su_exec *su, char *out, size_t cap) {
    char body[SRM_MAX_LINE * 2], tag[32];
    char cancel[SRM_PATH_MAX], live[SRM_PATH_MAX];
    session_tag(sid, tag, sizeof(tag));
    cancel_path(sid, "", cancel, sizeof(cancel));
    cancel_path(sid, ".live", live, sizeof(live));
    /* The command runs in the foreground, so the shell's exit status is the
     * command's. The watchdog kills only a group it has verified is its own
     * (field 5 of /proc/<pid>/stat): `kill -- -pid` on a pid that is not a leader
     * hits whatever group that pid belongs to, and with job control enabled by a
     * wrapper that was observed to be the caller's group. */
    snprintf(body, sizeof(body),
             "export SRM_SESSION_TAG='%s'; srm_spid=$$; "
             "echo \"$srm_spid\" > '%s' 2>/dev/null; "
             "( while kill -0 \"$srm_spid\" 2>/dev/null; do "
             "if [ -e '%s' ]; then "
             "set -- $(cat \"/proc/$srm_spid/stat\" 2>/dev/null) 2>/dev/null; "
             "if [ \"${5:-}\" = \"$srm_spid\" ]; then kill -9 -\"$srm_spid\" 2>/dev/null; fi; "
             "kill -9 \"$srm_spid\" 2>/dev/null; exit 0; fi; sleep 1; done ) "
             ">/dev/null 2>&1 & "
             "%s",
             tag, live, cancel, command);
    build_child_cmd(body, as_su, su, out, cap);
}

/* Ends one session: stops its root work, forgets it, deletes its module view and
 * audits why plus what the teardown measured. `tree_detail` carries an outcome
 * that was already established (the killed-client path); NULL means cancel here.
 * Returns 1 when the session existed. */
static int session_terminate_with(uint32_t id, const char *why, const char *tree_detail) {
    lock_state();
    uid_t owner = 0;
    size_t out = 0;
    int found = 0;
    for (size_t i = 0; i < g_session_count; i++) {
        if (g_sessions[i].id == id) {
            found = 1;
            owner = g_sessions[i].uid;
            continue;
        }
        if (out != i) g_sessions[out] = g_sessions[i];
        out++;
    }
    g_session_count = out;
    if (!found) { unlock_state(); return 0; }
    sessions_save_locked();
    unlock_state();
    /* Kill the root work first: the session is already out of the table, and the
     * command must not keep running while we remove its view. */
    char mine[160];
    const char *detail = tree_detail;
    int st = 0;
    if (!detail) {
        st = cancel_session_shell(id, SRM_CANCEL_GRACE_MS, mine, sizeof(mine));
        detail = mine;
    }
    char line[256];
    snprintf(line, sizeof(line), "%s %s", why, detail ? detail : "tree=none");
    /* Audit first, then remove the staged view: removing it needs the root slot,
     * which a long command may still be holding, and the session must look gone
     * the moment it is gone. */
    (void)srm_audit(g_paths.audit, owner, 0, "session-terminate", "allow", line);
    if (st < 0)
        (void)srm_audit(g_paths.audit, owner, 0, "session-shell-survived", "deny", line);
    drop_module_view(id);
    return 1;
}

static int session_terminate(uint32_t id, const char *why) {
    return session_terminate_with(id, why, NULL);
}

/* ---- session table persistence -----------------------------------------
 * A session is a root grant scoped to a client. It used to live only in the
 * daemon's memory, so a restart silently dropped every grant an app already
 * held, and nothing a client did could outlive one daemon run. The table is
 * small and flat: it is written to <db>/sessions.state after every change and
 * read back at startup.
 *
 * A restored session carries no live root work (its shell died with the previous
 * daemon), so sessions.state is a grant and an audit trail, not a promise that a
 * stale process is still there. Explicit approved and policy deadlines keep
 * working on the original timestamps, and an explicit --ttl inactivity bound
 * keeps sliding from last_used: a session whose deadline passed while the daemon
 * was down is gone by the next reaper tick (200 ms), with or without a request.
 * With the default unlimited policy only revocation, close, eviction or a
 * policy/consent deadline ends a restored session. */
static void sessions_path(char out[SRM_PATH_MAX + 32]) {
    snprintf(out, SRM_PATH_MAX + 32, "%s/sessions.state", g_paths.db);
}

static int write_loop(int fd, const char *p, size_t n) {
    while (n) {
        ssize_t w = write(fd, p, n);
        if (w < 0 && errno == EINTR) continue;
        if (w <= 0) return -1;
        p += w;
        n -= (size_t)w;
    }
    return 0;
}

/* Effective deadline and the reason that wins: an explicit consent window is
 * absolute (not renewed by traffic); a configured --ttl keeps the sliding idle
 * limit; default sessions have no inactivity expiry. A timed grant always caps
 * the session so it cannot outlive the policy. Deadline 0 means unlimited. */
static void session_expiry(const struct srm_session *s, time_t *deadline,
                           const char **reason) {
    time_t d = 0;
    const char *r = "unlimited";
    if (s->approved_until > 0) {
        d = s->approved_until;
        r = "approved";
    } else if (g_ttl > 0) {
        d = s->last_used + g_ttl;
        r = "idle";
    }
    if (s->grant_expires_at > 0 && (d == 0 || s->grant_expires_at <= d)) {
        d = s->grant_expires_at;
        r = "policy";
    }
    if (deadline) *deadline = d;
    if (reason) *reason = r;
}

static int session_is_expired(const struct srm_session *s, time_t now) {
    time_t d = 0;
    const char *r = "unlimited";
    session_expiry(s, &d, &r);
    if (d <= 0) return 0;   /* no deadline: unlimited default session */
    /* Keep the historical idle comparison (strictly greater than the TTL). */
    return !strcmp(r, "idle") ? now > d : now >= d;
}

/* Caller holds the lock: the table it writes must be the one it locked. */
static void sessions_save_locked(void) {
    char path[SRM_PATH_MAX + 32], tmp[SRM_PATH_MAX + 48];
    sessions_path(path);
    snprintf(tmp, sizeof(tmp), "%s.tmp", path);
    int fd = open(tmp, O_WRONLY | O_CREAT | O_TRUNC, 0600);
    if (fd < 0) return;
    char line[SRM_PKG_MAX + 128];
    int ok = 1;
    for (size_t i = 0; i < g_session_count; i++) {
        int n = snprintf(line, sizeof(line), "v1 %u %u %s %ld %ld %ld %ld\n",
                         g_sessions[i].id, (unsigned)g_sessions[i].uid,
                         g_sessions[i].pkg, (long)g_sessions[i].started,
                         (long)g_sessions[i].last_used, (long)g_sessions[i].approved_until,
                         (long)g_sessions[i].grant_expires_at);
        if (n <= 0 || (size_t)n >= sizeof(line) || write_loop(fd, line, (size_t)n) != 0) {
            ok = 0;
            break;
        }
    }
    close(fd);
    if (!ok || rename(tmp, path) != 0) { unlink(tmp); }
}

/* Returns the number of restored sessions, or 0 when there is no state yet. */
static int sessions_load(void) {
    char path[SRM_PATH_MAX + 32], buf[SRM_MAX_LINE * 4];
    sessions_path(path);
    if (srm_read_file(path, buf, sizeof(buf)) != 0) return 0;
    size_t n = 0;
    uint32_t maxid = 0;
    time_t now = time(NULL);
    for (char *line = buf; *line && n < SRM_MAX_SESSIONS; ) {
        char *nl = strchr(line, '\n');
        if (nl) *nl = 0;
        unsigned id = 0, uid = 0;
        char pkg[SRM_PKG_MAX] = {0};
        long started = 0, last = 0, approved = 0, grant_exp = 0;
        int fields = sscanf(line, "v1 %u %u %127s %ld %ld %ld %ld", &id, &uid, pkg,
                            &started, &last, &approved, &grant_exp);
        if (fields >= 5 && id > 0) {
            /* The id is used even when the rest of the line is refused: otherwise a
             * malformed high id could be handed out again to a live session. */
            if (id > maxid) maxid = id;
            int dup = 0;
            for (size_t i = 0; i < n; i++)
                if (g_sessions[i].id == id) dup = 1;
            if (!dup && srm_package_valid(pkg)) {
                struct srm_session *s = &g_sessions[n++];
                memset(s, 0, sizeof(*s));
                s->id = id;
                s->uid = (uid_t)uid;
                s->pid = 0;             /* the peer that opened it is gone */
                snprintf(s->pkg, sizeof(s->pkg), "%s", pkg);
                s->started = (time_t)started;
                /* A record stamped in the future would never expire. The clock is
                 * the authority here, so a future stamp counts from now instead. */
                s->last_used = (time_t)(last > (long)now ? now : last);
                s->approved_until = 0;
                s->grant_expires_at = 0;
                if (fields >= 6 && approved > 0) {
                    long cap = (long)now + SRM_MAX_SESSION_LIFETIME;
                    s->approved_until = (time_t)(approved > cap ? cap : approved);
                }
                if (fields >= 7 && grant_exp > 0) {
                    long cap = (long)now + SRM_MAX_SESSION_LIFETIME;
                    s->grant_expires_at = (time_t)(grant_exp > cap ? cap : grant_exp);
                }
            }
        }
        if (!nl) break;
        line = nl + 1;
    }
    g_session_count = n;
    if (maxid >= g_next_session) g_next_session = maxid + 1;
    return (int)n;
}

/* Sessions past a finite deadline are removed *and* torn down: an explicit
 * consent, policy grant or configured idle deadline is a lifetime for the root
 * grant, so both the running command and the staged view must go with it.
 * Collected under the lock, acted on after unlocking (cancellation and view
 * removal both sleep). */
static void sessions_reap(void) {
    uint32_t expired[SRM_MAX_SESSIONS];
    uid_t owners[SRM_MAX_SESSIONS];
    char pkgs[SRM_MAX_SESSIONS][SRM_PKG_MAX];
    char reasons[SRM_MAX_SESSIONS][16];
    size_t nexp = 0;
    lock_state();
    time_t now = time(NULL);
    size_t out = 0;
    for (size_t i = 0; i < g_session_count; i++) {
        if (session_is_expired(&g_sessions[i], now)) {
            if (nexp < SRM_MAX_SESSIONS) {
                expired[nexp] = g_sessions[i].id;
                owners[nexp] = g_sessions[i].uid;
                snprintf(pkgs[nexp], SRM_PKG_MAX, "%s", g_sessions[i].pkg);
                const char *why = "unlimited";
                (void)session_expiry(&g_sessions[i], NULL, &why);
                snprintf(reasons[nexp], sizeof(reasons[nexp]), "%s", why);
                nexp++;
            }
            continue;
        }
        if (out != i) g_sessions[out] = g_sessions[i];
        out++;
    }
    g_session_count = out;
    if (nexp) sessions_save_locked();
    unlock_state();
    for (size_t i = 0; i < nexp; i++) {
        char det[160];
        int st = cancel_session_shell(expired[i], SRM_CANCEL_GRACE_MS, det, sizeof(det));
        char line[SRM_PKG_MAX + 256];
        snprintf(line, sizeof(line), "%s reason=%s %s", pkgs[i], reasons[i], det);
        (void)srm_audit(g_paths.audit, owners[i], 0, "session-expired", "allow", line);
        if (st < 0)
            (void)srm_audit(g_paths.audit, owners[i], 0, "session-shell-survived", "deny",
                            line);
        drop_module_view(expired[i]);
    }
}

/* A finite deadline is a hard lifetime, not a check that happens when someone
 * next asks: a session with an approved, policy or configured idle deadline must
 * not hold uid 0 past it. This thread is the clock — it reaps expired sessions
 * even when no request ever arrives. Unlimited sessions have deadline 0 and are
 * never reaped for inactivity. Reaping from a thread is safe because the session
 * table is behind g_lock and the slow parts (cancelling the shell, dropping the
 * view) run outside it. */
#define SRM_REAPER_TICK_MS 200

/* A request that nobody answered inside the window is denied, and the denial is
 * audited: that is the whole point of the deadline, so it must not depend on a
 * later client arriving. Runs on the same tick as the session reaper. */
static void pending_reap(void) {
    uint32_t ids[SRM_MAX_PENDING];
    uid_t uids[SRM_MAX_PENDING];
    char pkgs[SRM_MAX_PENDING][SRM_PKG_MAX];
    size_t n = 0;
    lock_state();
    time_t now = time(NULL);
    size_t out = 0;
    for (size_t i = 0; i < g_pending_count; i++) {
        if (now >= g_pending[i].deadline) {
            ids[n] = g_pending[i].id;
            uids[n] = g_pending[i].uid;
            snprintf(pkgs[n], SRM_PKG_MAX, "%s", g_pending[i].pkg);
            n++;
            continue;
        }
        if (out != i) g_pending[out] = g_pending[i];
        out++;
    }
    g_pending_count = out;
    unlock_state();
    for (size_t i = 0; i < n; i++) {
        char det[SRM_PKG_MAX + 64];
        snprintf(det, sizeof(det), "%s id=%u timeout=%ds", pkgs[i], ids[i], g_req_timeout);
        (void)srm_audit(g_paths.audit, uids[i], 0, "request-timeout", "deny", det);
    }
}

/* An allow rule with a time bound is dropped by the daemon itself, not only by a
 * lookup: the grant must stop even if the app never asks again, and the removal
 * has to be on disk with an audit line. */
static void grants_reap(void) {
    uid_t uids[SRM_MAX_SESSIONS];
    char pkgs[SRM_MAX_SESSIONS][SRM_PKG_MAX];
    lock_state();
    int n = srm_policy_purge_expired(&g_policy, time(NULL), uids, pkgs, SRM_MAX_SESSIONS);
    int saverc = n > 0 ? srm_policy_save(&g_policy, g_paths.policy) : 0;
    unlock_state();
    for (int i = 0; i < n && i < SRM_MAX_SESSIONS; i++) {
        char det[SRM_PKG_MAX + 48];
        snprintf(det, sizeof(det), "%s uid=%u saved=%d", pkgs[i], (unsigned)uids[i],
                 saverc == 0);
        (void)srm_audit(g_paths.audit, uids[i], 0, "grant-expired", "deny", det);
    }
}

/* "once", "<seconds>", or empty (permanent). 0 on success, -1 on bad text. */
static int parse_duration(const char *s, long *secs, int *once) {
    *secs = 0;
    *once = 0;
    if (!s || !*s) return 0;
    if (!strcmp(s, "once")) { *once = 1; return 0; }
    char *end = NULL;
    long v = strtol(s, &end, 10);
    if (!end || *end || v <= 0 || v > 31536000L) return -1;
    *secs = v;
    return 0;
}

static void dur_text(long secs, int once, char *out, size_t len) {
    if (once) snprintf(out, len, "once");
    else if (secs > 0) snprintf(out, len, "%lds", secs);
    else snprintf(out, len, "permanent");
}

static void *reaper_main(void *arg) {
    (void)arg;
    for (;;) {
        struct timespec ts;
        ts.tv_sec = SRM_REAPER_TICK_MS / 1000;
        ts.tv_nsec = (long)(SRM_REAPER_TICK_MS % 1000) * 1000000L;
        while (nanosleep(&ts, &ts) != 0 && errno == EINTR) {}
        sessions_reap();
        pending_reap();
        grants_reap();
    }
    return NULL;
}

/* Root delegation.
 *
 * On this firmware DEFEX SIGKILLs any execve of a non-system ELF performed by a
 * uid-0 task (verified on device: /data/local/tmp/... -> SIGKILL, /system/bin/
 * toybox -> fine). The daemon therefore stays at uid 2000 and hands privileged
 * commands to a trusted root shell through SRM_ROOT_EXEC (the GhostLock A59
 * root service client). Nothing here escalates itself. */
static const char *g_root_exec = NULL;
static const char *g_root_env = SRM_DEFAULT_ROOT_ENV;
static int g_root_env_count;

/* The root executor only answers when the chain's handshake variables are in its
 * environment (without them the client exits 2 and the daemon refuses to start).
 * A caller should not have to source that file by hand on every start, so the
 * daemon reads it once and puts the variables in its own environment: every child
 * it spawns (root executor, boot hook, session shells) inherits them. Returns the
 * number applied; 0 when the file is absent, which is normal on a host. */
static int root_env_load(const char *path) {
    if (!path || !*path) return 0;
    char buf[4096];
    if (srm_read_file(path, buf, sizeof(buf)) != 0) return 0;
    int n = 0;
    char *line = buf;
    while (line && *line) {
        char *nl = strchr(line, '\n');
        if (nl) *nl = 0;
        /* A file edited or pushed with CRLF would otherwise hand the client a
         * value with a trailing \r, which the handshake does not match. */
        size_t ll = strlen(line);
        while (ll && (line[ll - 1] == '\r' || line[ll - 1] == ' ')) line[--ll] = 0;
        if (line[0] == '#') { line = nl ? nl + 1 : NULL; continue; }
        char *eq = strchr(line, '=');
        if (eq && eq != line) {
            *eq = 0;
            char *k = line, *v = eq + 1;
            size_t kl = strlen(k);
            int ok = kl > 0 && kl < 64;
            for (size_t i = 0; ok && i < kl; i++)
                if (!(isalnum((unsigned char)k[i]) || k[i] == '_')) ok = 0;
            if (ok && setenv(k, v, 1) == 0) n++;
        }
        line = nl ? nl + 1 : NULL;
    }
    return n;
}

/* Single-quote one argument for /system/bin/sh (paths may contain quotes). */
static void sh_quote(const char *in, char *out, size_t cap) {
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

/* ---- module mounts (M3) -------------------------------------------------
 * Magisk overlays <module>/system onto / inside a private mount namespace.
 * Both halves are attempted for real here: unshare(CLONE_NEWNS), then one bind
 * mount per top-level entry of <module>/system. Targets must already exist
 * (/system is read-only), so a module that ships a brand-new path is reported
 * as skipped rather than created. Nothing is ever mounted outside the child's
 * namespace, and the namespace dies with the command. */
static int bind_one(const char *src, const char *rel) {
    char dst[SRM_PATH_MAX];
    snprintf(dst, sizeof(dst), "/%s", rel);
    struct stat st;
    if (lstat(src, &st) != 0) return -1;
    if (S_ISLNK(st.st_mode)) return -1;      /* never follow module symlinks */
    if (lstat(dst, &st) != 0) return 1;      /* no target to overlay: skipped */
    if (mount(src, dst, NULL, MS_BIND, NULL) != 0) return -1;
    return 0;
}

/* Returns mounted count, fills skipped and why on failure. */
static int apply_module_mounts(int *skipped, char *why, size_t whylen) {
    if (skipped) *skipped = 0;
    if (why && whylen) why[0] = 0;
    if (!g_mount_modules) {
        if (why) snprintf(why, whylen, "disabled");
        return -1;
    }
    if (unshare(CLONE_NEWNS) != 0) {
        if (why) snprintf(why, whylen, "unshare: %s", strerror(errno));
        return -1;
    }
    if (mount(NULL, "/", NULL, MS_REC | MS_PRIVATE, NULL) != 0) {
        if (why) snprintf(why, whylen, "make-rprivate: %s", strerror(errno));
        return -1;
    }
    char ids[64][SRM_ID_MAX];
    int n = srm_module_list(g_paths.modules, ids, 64);
    int mounted = 0;
    for (int i = 0; i < n; i++) {
        char flag[SRM_PATH_MAX];
        snprintf(flag, sizeof(flag), "%s/%s/disable", g_paths.modules, ids[i]);
        if (access(flag, F_OK) == 0) continue;
        char sys[SRM_PATH_MAX];
        snprintf(sys, sizeof(sys), "%s/%s/system", g_paths.modules, ids[i]);
        DIR *d = opendir(sys);
        if (!d) continue;
        struct dirent *e;
        while ((e = readdir(d))) {
            if (!strcmp(e->d_name, ".") || !strcmp(e->d_name, "..")) continue;
            char src[SRM_PATH_MAX];
            snprintf(src, sizeof(src), "%s/%s", sys, e->d_name);
            int rc = bind_one(src, e->d_name);
            if (rc == 0) mounted++;
            else if (rc == 1 && skipped) (*skipped)++;
            else if (why && !why[0]) snprintf(why, whylen, "mount: %s", strerror(errno));
        }
        closedir(d);
    }
    return mounted;
}

static int spawn_capture(const char *command, char *out, size_t cap);
static int spawn_capture_ex(const char *command, char *out, size_t cap, int as_su);
static void sh_quote(const char *in, char *out, size_t cap);

static void child_module_mounts(void) {
    /* Module system entries are overlaid in the zygote namespace by the overlay
     * path. Session shells do not mount module trees: a bind mount done from a
     * namespace that inherited shared propagation leaks into init's namespace
     * (observed: /bin bind over /system/bin broke adbd and every shell). */
    (void)0;
}

/* Appends s to dst as a single-quoted shell word. Returns 0, or -1 if it does
 * not fit. */
static int append_sq(char *dst, size_t cap, size_t *off, const char *s) {
    if (*off + 1 >= cap) return -1;
    dst[(*off)++] = '\'';
    for (const char *c = s; *c; c++) {
        if (*c == '\'') {
            if (*off + 4 >= cap) return -1;
            memcpy(dst + *off, "'\\''", 4);
            *off += 4;
        } else {
            if (*off + 1 >= cap) return -1;
            dst[(*off)++] = *c;
        }
    }
    if (*off + 2 >= cap) return -1;
    dst[(*off)++] = '\'';
    dst[*off] = 0;
    return 0;
}

static int append_lit(char *dst, size_t cap, size_t *off, const char *s) {
    size_t n = strlen(s);
    if (*off + n + 1 > cap) return -1;
    memcpy(dst + *off, s, n);
    *off += n;
    dst[*off] = 0;
    return 0;
}

static int append_env_pair(char *dst, size_t cap, size_t *off, const char *name,
                           const char *val) {
    if (append_lit(dst, cap, off, " ") != 0 ||
        append_lit(dst, cap, off, name) != 0 ||
        append_lit(dst, cap, off, "=") != 0 ||
        append_sq(dst, cap, off, val) != 0)
        return -1;
    return 0;
}

/* Wrapper that carries the resolved profile and explicit su options to the
 * uid-0 helper. All values are shell-quoted; the helper reads them with getenv
 * after LD_PRELOAD loads it into /system/bin/true. */
static int build_su_profile_wrapper(const char *cmd, const struct srm_su_exec *su,
                                    const char *helper, char *out, size_t cap) {
    char groups[SRM_MAX_GROUPS * 8] = "-";
    if (su->groups_count > 0) {
        size_t go = 0;
        groups[0] = 0;
        for (int i = 0; i < su->groups_count && go + 8 < sizeof(groups); i++) {
            int n = snprintf(groups + go, sizeof(groups) - go, "%s%d",
                             i ? "," : "", su->groups[i]);
            if (n < 0) return -1;
            go += (size_t)n;
        }
    }
    char uid[24], gid[24], caps[24], ns[24], flags[24], login[4], preserve[4], cpid[24];
    snprintf(uid, sizeof(uid), "%d", su->uid);
    snprintf(gid, sizeof(gid), "%d", su->gid);
    snprintf(caps, sizeof(caps), "%llx", (unsigned long long)su->caps);
    snprintf(ns, sizeof(ns), "%d", su->namespaces);
    snprintf(flags, sizeof(flags), "%llx", (unsigned long long)su->flags);
    snprintf(login, sizeof(login), "%d", su->login ? 1 : 0);
    snprintf(preserve, sizeof(preserve), "%d", su->preserve_env ? 1 : 0);
    snprintf(cpid, sizeof(cpid), "%d", (int)su->caller_pid);
    size_t o = 0;
    out[0] = 0;
    if (append_lit(out, cap, &o, "JB_QUIET=1 JB_OP=su_exec JB_CMD=") != 0 ||
        append_sq(out, cap, &o, cmd) != 0 ||
        append_env_pair(out, cap, &o, "JB_SU_UID", uid) != 0 ||
        append_env_pair(out, cap, &o, "JB_SU_GID", gid) != 0 ||
        append_env_pair(out, cap, &o, "JB_SU_GROUPS", groups) != 0 ||
        append_env_pair(out, cap, &o, "JB_SU_CAPS", caps) != 0 ||
        append_env_pair(out, cap, &o, "JB_SU_CONTEXT", su->context) != 0 ||
        append_env_pair(out, cap, &o, "JB_SU_NS", ns) != 0 ||
        append_env_pair(out, cap, &o, "JB_SU_FLAGS", flags) != 0 ||
        append_env_pair(out, cap, &o, "JB_SU_SHELL", su->shell) != 0 ||
        append_env_pair(out, cap, &o, "JB_SU_LOGIN", login) != 0 ||
        append_env_pair(out, cap, &o, "JB_SU_PRESERVE", preserve) != 0 ||
        append_env_pair(out, cap, &o, "JB_SU_CALLER_PID", cpid) != 0 ||
        append_lit(out, cap, &o, " LD_PRELOAD=") != 0 ||
        append_sq(out, cap, &o, helper) != 0 ||
        append_lit(out, cap, &o, " /system/bin/true") != 0)
        return -1;
    return 0;
}

static void build_child_cmd(const char *command, int as_su,
                            const struct srm_su_exec *su, char *out, size_t cap) {
    const char *cmd = (command && *command) ? command : "id";
    if (!g_root_exec) { snprintf(out, cap, "%s", cmd); return; }
    /* Load libexecshim.so into the root shell so module scripts and session
     * commands can run /data helpers and module binaries despite DEFEX
     * SafePlace (see src/exec_shim.c). Unprivileged host tests skip this. */
    char wrapped[SRM_MAX_LINE * 4];
    char shim[SRM_PATH_MAX], shim32[SRM_PATH_MAX];
    if (jb_exec_shim_path(shim, sizeof(shim)) == 0 && access(shim, R_OK) == 0) {
        size_t wo = (size_t)snprintf(wrapped, sizeof(wrapped),
            "export JB_EXEC_SHIM=1; export SRM_EXECSHIM=");
        int ok = wo < sizeof(wrapped) &&
                 append_sq(wrapped, sizeof(wrapped), &wo, shim) == 0;
        if (ok) {
            if (jb_exec_shim32_path(shim32, sizeof(shim32)) == 0 &&
                access(shim32, R_OK) == 0) {
                ok = append_lit(wrapped, sizeof(wrapped), &wo, "; export SRM_EXECSHIM32=") == 0 &&
                     append_sq(wrapped, sizeof(wrapped), &wo, shim32) == 0;
            } else {
                ok = append_lit(wrapped, sizeof(wrapped), &wo, "; unset SRM_EXECSHIM32") == 0;
            }
        }
        if (ok)
            ok = append_lit(wrapped, sizeof(wrapped), &wo, "; export LD_PRELOAD=") == 0 &&
                 append_sq(wrapped, sizeof(wrapped), &wo, shim) == 0 &&
                 append_lit(wrapped, sizeof(wrapped), &wo, "; exec ") == 0;
        if (ok && su && su->login)
            ok = append_lit(wrapped, sizeof(wrapped), &wo, "-a - ") == 0;
        if (ok) {
            if (su && su->shell[0])
                ok = append_sq(wrapped, sizeof(wrapped), &wo, su->shell) == 0;
            else
                ok = append_lit(wrapped, sizeof(wrapped), &wo, "/system/bin/sh") == 0;
        }
        if (ok)
            ok = append_lit(wrapped, sizeof(wrapped), &wo, " -c ") == 0 &&
                 append_sq(wrapped, sizeof(wrapped), &wo, cmd) == 0;
        if (ok) cmd = wrapped;
    }
    /* App-facing su commands and module action/boot-stage shells enter the
     * permissive su domain before running their shell. The helper is loaded into
     * /system/bin/true, changes context with setcon(), removes LD_PRELOAD, and
     * execs /system/bin/sh -c JB_CMD. */
    char su_wrapped[SRM_MAX_LINE * 5];
    if (as_su) {
        char helper[SRM_PATH_MAX];
        if (jb_helper_path(helper, sizeof(helper)) != 0)
            snprintf(helper, sizeof(helper), "/data/local/tmp/srm/libjailbreak.so");
        if (access(helper, R_OK) == 0) {
            if (su) {
                if (build_su_profile_wrapper(cmd, su, helper, su_wrapped,
                                             sizeof(su_wrapped)) == 0)
                    cmd = su_wrapped;
            } else {
                size_t so = (size_t)snprintf(su_wrapped, sizeof(su_wrapped),
                                             "JB_QUIET=1 JB_OP=su_exec JB_CMD=");
                if (so < sizeof(su_wrapped) &&
                    append_sq(su_wrapped, sizeof(su_wrapped), &so, cmd) == 0 &&
                    append_lit(su_wrapped, sizeof(su_wrapped), &so, " LD_PRELOAD=") == 0 &&
                    append_sq(su_wrapped, sizeof(su_wrapped), &so, helper) == 0 &&
                    append_lit(su_wrapped, sizeof(su_wrapped), &so, " /system/bin/true") == 0)
                    cmd = su_wrapped;
            }
        }
    }
    char *q = malloc(SRM_MAX_LINE * 8);
    if (!q) { snprintf(out, cap, "exec %s -c '%s'", g_root_exec, cmd); return; }
    size_t o = 0;
    for (const char *c = cmd; *c && o + 8 < SRM_MAX_LINE * 8; c++) {
        if (*c == '\'') { memcpy(q + o, "'\\''", 4); o += 4; }
        else q[o++] = *c;
    }
    q[o] = 0;
    snprintf(out, cap, "exec %s -c '%s'", g_root_exec, q);
    free(q);
}

/* Drops to uid 0 only when the daemon itself is the privileged side. */
static void child_credentials(int escalate) {
    if (!escalate) return;
    if (setgroups(0, NULL) != 0) _exit(126);
    if (setgid(0) != 0) _exit(126);
    if (setuid(0) != 0) _exit(126);
}

/* Hands stdio to a uid-0 child and returns its exit status. The command is built
 * exactly like the TCP path (build_watched_cmd): same session tag, same `.live`
 * marker and its own process group, so a teardown can cancel the whole tree over
 * this transport too. Without it the spawn had nothing for teardown to record, so
 * close/revoke/eviction/deadline reported tree=none and left the command running.
 * Only stdio differs: the caller's fds are inherited instead of captured. */
static int spawn_with_fds(int fds[3], const char *command, uid_t peer, uint32_t sid,
                          int as_su, const struct srm_su_exec *su) {
    pid_t pid = fork();
    if (pid < 0) return -1;
    if (pid == 0) {
        /* Own process group: one group kill reaches the whole session tree, and a
         * group kill from here can never reach the daemon's own group. */
        (void)setpgid(0, 0);
        for (int i = 0; i < 3; i++) {
            if (fds[i] >= 0) {
                if (fds[i] != i) dup2(fds[i], i);
                if (fds[i] > 2) close(fds[i]);
            }
        }
        /* Delegate to the root service when configured; otherwise escalate
         * ourselves (the historical path, still used on hosts and by tests). */
        child_credentials(g_root_exec == NULL && !g_unpriv_test);
        (void)peer;
        child_module_mounts();
        /* Name the session so the wrapper's own tag/cancel paths are this one's. */
        char child_cmd[SRM_MAX_LINE * 4];
        build_watched_cmd(command, sid, as_su, su, child_cmd, sizeof(child_cmd));
        execl("/system/bin/sh", "sh", "-c", child_cmd, (char *)NULL);
        execl("/bin/sh", "sh", "-c", child_cmd, (char *)NULL);
        _exit(127);
    }
    int status = 0;
    while (waitpid(pid, &status, 0) < 0 && errno == EINTR) {}
    if (WIFEXITED(status)) return WEXITSTATUS(status);
    return -1;
}

/* What a watched `srm su` command ended with, beyond its exit status. */
struct shell_end {
    int client_gone;      /* the caller's socket closed or EOFed mid-command */
    int cancelled;        /* the in-session wrapper acknowledged cancellation */
    int forced;           /* the direct child had to be SIGKILLed here */
    size_t retained;      /* bytes kept in the reply buffer */
    unsigned long long total; /* all merged bytes drained from the pipe */
    int truncated;        /* total > retained: output was dropped deliberately */
    char detail[160];     /* "shell_pid=… pgid=… tree=gone|survived|none" */
};

/* Reads whatever is available from the non-blocking pipe. After the retained
 * buffer is full it keeps draining into a sink so the child never blocks on a
 * full pipe. EOF clears pipe_open; EAGAIN returns until poll reports more. */
static void drain_capture_pipe(int fd, char *out, size_t cap, size_t *off,
                               unsigned long long *total, int *pipe_open) {
    char sink[4096];
    /* Bound one drain pass so a fast writer cannot starve the child/client
     * checks in the poll loop. The next pass continues after those checks. */
    size_t budget = 64 * 1024;
    while (*pipe_open && budget > 0) {
        ssize_t n;
        if (*off + 1 < cap) n = read(fd, out + *off, cap - 1 - *off);
        else n = read(fd, sink, sizeof(sink));
        if (n > 0) {
            if (*off + 1 < cap) *off += (size_t)n;
            *total += (unsigned long long)n;
            budget = (size_t)n >= budget ? 0 : budget - (size_t)n;
            continue;
        }
        if (n == 0) { *pipe_open = 0; break; }
        if (errno == EINTR) continue;
        if (errno == EAGAIN || errno == EWOULDBLOCK) break;
        *pipe_open = 0;
        break;
    }
}

/* Runs the command and returns its exit status while watching the client
 * connection. A client that disappears (a killed `srm su`) takes its root work
 * with it: the wrapper is cancelled, given a short grace, and the result records
 * whether the session shell and its process group were verified gone. */
static int spawn_capture_watch(const char *command, char *out, size_t cap, int cfd,
                               uint32_t sid, int as_su, const struct srm_su_exec *su,
                               struct shell_end *end) {
    memset(end, 0, sizeof(*end));
    int p[2];
    if (pipe(p) != 0) return -1;
    pid_t pid = fork();
    if (pid == 0) {
        /* Its own process group: the session shell is then the group leader, so
         * cancelling can take the whole tree with one signal, and a group kill
         * from here can never reach the daemon's own group. */
        (void)setpgid(0, 0);
        close(p[0]);
        dup2(p[1], 1);
        dup2(p[1], 2);
        close(p[1]);
        int dn = open("/dev/null", O_RDONLY);
        if (dn >= 0) { dup2(dn, 0); close(dn); }
        child_credentials(g_root_exec == NULL && !g_unpriv_test);
        child_module_mounts();
        char child_cmd[SRM_MAX_LINE * 4];
        build_watched_cmd(command, sid, as_su, su, child_cmd, sizeof(child_cmd));
        execl("/system/bin/sh", "sh", "-c", child_cmd, (char *)NULL);
        execl("/bin/sh", "sh", "-c", child_cmd, (char *)NULL);
        _exit(127);
    }
    if (pid < 0) { close(p[0]); close(p[1]); return -1; }
    close(p[1]);
    (void)fcntl(p[0], F_SETFL, O_NONBLOCK);
    size_t off = 0;
    unsigned long long total = 0;
    int pipe_open = 1;
    int status = 0, child_done = 0;
    for (;;) {
        if (!child_done) {
            pid_t w = waitpid(pid, &status, WNOHANG);
            if (w == pid) child_done = 1;
            else if (w < 0 && errno != EINTR) child_done = 1;
        }
        if (child_done) {
            /* The shell is done; drain what it already wrote, then return. A
             * background process may still hold the write end, but it must not
             * keep the session open or make the daemon spin on POLLHUP. */
            drain_capture_pipe(p[0], out, cap, &off, &total, &pipe_open);
            break;
        }
        struct pollfd pf[2];
        int nfds = 0;
        int pipe_idx = -1;
        if (pipe_open) {
            pipe_idx = nfds;
            pf[nfds].fd = p[0];
            pf[nfds].events = POLLIN;
            pf[nfds].revents = 0;
            nfds++;
        }
        int cfd_idx = nfds;
        pf[nfds].fd = cfd;
        pf[nfds].events = POLLIN;
        pf[nfds].revents = 0;
        nfds++;
        int pr = poll(pf, (nfds_t)nfds, 200);
        if (pr < 0) { if (errno == EINTR) continue; break; }
        if (pr == 0) continue;
        if (pf[cfd_idx].revents & (POLLHUP | POLLERR | POLLNVAL)) {
            end->client_gone = 1;
            break;
        }
        if (pf[cfd_idx].revents & POLLIN) {
            char csink[64];
            for (;;) {
                ssize_t r = recv(cfd, csink, sizeof(csink), MSG_DONTWAIT);
                if (r > 0) continue;   /* ignore unexpected trailing bytes */
                if (r < 0 && errno == EINTR) continue;
                if (r == 0) end->client_gone = 1;
                else if (errno != EAGAIN && errno != EWOULDBLOCK) end->client_gone = 1;
                break;
            }
            if (end->client_gone) break;
        }
        if (pipe_idx >= 0 &&
            (pf[pipe_idx].revents & (POLLIN | POLLHUP | POLLERR | POLLNVAL))) {
            drain_capture_pipe(p[0], out, cap, &off, &total, &pipe_open);
            /* HUP/ERR means no writer remains; do not poll a dead descriptor. */
            if (pf[pipe_idx].revents & (POLLHUP | POLLERR | POLLNVAL)) pipe_open = 0;
        }
    }
    out[off] = 0;
    close(p[0]);
    end->total = total;
    end->retained = off;
    end->truncated = total > (unsigned long long)off;
    if (!end->client_gone) {
        if (!child_done) {
            pid_t w = waitpid(pid, &status, 0);
            while (w < 0 && errno == EINTR) w = waitpid(pid, &status, 0);
            child_done = (w == pid);
        }
        return child_done && WIFEXITED(status) ? WEXITSTATUS(status) : -1;
    }
    /* Client gone: stop the root work, not just the bookkeeping. */
    int st = cancel_session_shell(sid, SRM_CANCEL_GRACE_MS, end->detail,
                                  sizeof(end->detail));
    end->cancelled = st >= 0;
    if (pid_alive(pid)) {
        /* The direct child is our root client (same uid), so this one is ours to
         * kill; the uid-0 group above is what the in-session wrapper stops. */
        (void)kill(pid, SIGKILL);
        end->forced = 1;
        size_t n = strlen(end->detail);
        snprintf(end->detail + n, sizeof(end->detail) - n, " forced=1");
    }
    pid_t w;
    do { w = waitpid(pid, &status, 0); } while (w < 0 && errno == EINTR);
    return -1;
}

/* Runs the command without a terminal (TCP clients cannot pass fds) and returns
 * its combined output in out. */
static int spawn_capture_ex(const char *command, char *out, size_t cap, int as_su) {
    int p[2];
    if (pipe(p) != 0) return -1;
    pid_t pid = fork();
    if (pid == 0) {
        /* Its own process group: the session shell is then the group leader, so
         * cancelling can take the whole tree with one signal, and a group kill
         * from here can never reach the daemon's own group. */
        (void)setpgid(0, 0);
        close(p[0]);
        dup2(p[1], 1);
        dup2(p[1], 2);
        close(p[1]);
        int dn = open("/dev/null", O_RDONLY);
        if (dn >= 0) { dup2(dn, 0); close(dn); }
        child_credentials(g_root_exec == NULL && !g_unpriv_test);
        /* No child_module_mounts() here: mounts belong to session shells, and
         * this path is also used to run the privileged mount attempt itself. */
        char child_cmd[SRM_MAX_LINE * 4];
        build_child_cmd(command, as_su, NULL, child_cmd, sizeof(child_cmd));
        execl("/system/bin/sh", "sh", "-c", child_cmd, (char *)NULL);
        execl("/bin/sh", "sh", "-c", child_cmd, (char *)NULL);
        _exit(127);
    }
    close(p[1]);
    size_t off = 0;
    int status = 0, reaped = 0;
    for (;;) {
        pid_t w = waitpid(pid, &status, WNOHANG);
        if (w == pid) { reaped = 1; break; }
        if (w < 0 && errno != EINTR) break;
        if (off + 1 < cap) {
            struct pollfd pf = { .fd = p[0], .events = POLLIN, .revents = 0 };
            int pr = poll(&pf, 1, 50);
            if (pr > 0 && (pf.revents & (POLLIN | POLLHUP | POLLERR))) {
                ssize_t n = read(p[0], out + off, cap - 1 - off);
                if (n > 0) off += (size_t)n;
            }
        } else {
            usleep(20000);
        }
    }
    if (!reaped) {
        while (waitpid(pid, &status, 0) < 0 && errno == EINTR) {}
    }
    /* Collect bytes still buffered after the child exited. */
    (void)fcntl(p[0], F_SETFL, O_NONBLOCK);
    while (off + 1 < cap) {
        ssize_t n = read(p[0], out + off, cap - 1 - off);
        if (n <= 0) break;
        off += (size_t)n;
    }
    out[off] = 0;
    close(p[0]);
    return reaped && WIFEXITED(status) ? WEXITSTATUS(status) : -1;
}

static int spawn_capture(const char *command, char *out, size_t cap) {
    return spawn_capture_ex(command, out, cap, 0);
}

/* ---- module install risk gate -----------------------------------------
 * KernelSU-Next pauses Low/Medium installs until the volume-down key is read
 * within 5 seconds, and blocks High/Extreme installs. The scan and decision
 * are in userspace (risk.c). The command runs through the same root executor
 * as a session shell so getevent can read the input device at uid 0. */
/* The srm client and Manager read one response line, so multi-line risk
 * notices travel as one line with \n escapes; the client decodes install
 * replies back to real newlines. */
static void risk_escape_newlines(const char *in, char *out, size_t cap) {
    size_t o = 0;
    if (!out || cap == 0) return;
    for (const char *p = in ? in : ""; *p && o + 1 < cap; p++) {
        if (*p == '\n') {
            if (o + 2 >= cap) break;
            out[o++] = '\\';
            out[o++] = 'n';
        } else {
            out[o++] = *p;
        }
    }
    out[o] = 0;
}

static int risk_confirm_volume_down(void) {
    const char *hook = getenv("SRM_RISK_VOLUME_CMD");
    const char *cmd = (hook && *hook)
        ? hook
        : "timeout 5 /system/bin/getevent -ql 2>/dev/null | grep -q 'KEY_VOLUMEDOWN'";
    char out[64] = {0};
    int rc = spawn_capture(cmd, out, sizeof(out));
    return rc == 0;
}

/* Scans the module ZIP as the daemon. If the daemon cannot open it (for
 * example a file only root can read), copies it into <db> through the root
 * executor, scans the copy and removes it again. */
static int risk_scan_install_zip(const char *zip, struct srm_risk_match *m,
                                 char *err, size_t errlen) {
    int rc = srm_risk_scan_zip(zip, m, err, errlen);
    if (rc >= 0 || !g_root_exec || !err || strncmp(err, "cannot open", 11) != 0)
        return rc;
    char copy[SRM_PATH_MAX], qsrc[SRM_PATH_MAX * 2], qcopy[SRM_PATH_MAX * 2];
    snprintf(copy, sizeof(copy), "%s/risk-scan-%d.zip", g_paths.db, (int)getpid());
    sh_quote(zip, qsrc, sizeof(qsrc));
    sh_quote(copy, qcopy, sizeof(qcopy));
    char cmd[SRM_PATH_MAX * 4 + 64];
    int n = snprintf(cmd, sizeof(cmd), "cp %s %s && chmod 0644 %s", qsrc, qcopy, qcopy);
    if (n < 0 || (size_t)n >= sizeof(cmd))
        return rc;
    char log[256] = {0};
    if (spawn_capture(cmd, log, sizeof(log)) != 0)
        return rc; /* keep the original open error */
    int rc2 = srm_risk_scan_zip(copy, m, err, errlen);
    char rmcmd[SRM_PATH_MAX * 2 + 32];
    snprintf(rmcmd, sizeof(rmcmd), "rm -f %s", qcopy);
    char rmlog[64] = {0};
    (void)spawn_capture(rmcmd, rmlog, sizeof(rmlog));
    (void)unlink(copy);
    return rc2;
}

/* Sends a risk denial: audits the detail, escapes newlines and replies. */
static void risk_deny(int fd, uid_t peer, const char *detail, const char *body) {
    char escaped[SRM_MAX_LINE];
    (void)srm_audit(g_paths.audit, peer, 0, "module-install", "deny", detail);
    risk_escape_newlines(body, escaped, sizeof(escaped));
    reply(fd, "ERR", "%s", escaped);
}

static void risk_audit_detail(char *out, size_t cap, const char *what,
                              const struct srm_risk_match *rm) {
    snprintf(out, cap, "risk %s severity=%s reason=%s", what,
             srm_risk_severity_name(rm->severity), rm->reason ? rm->reason : "");
}

/* Applies the risk gate to one ZIP install. Returns 1 to continue, or 0 when
 * the reply has already been sent (blocked, timed out or scan error). */
static int risk_gate_zip(int fd, uid_t peer, const char *zip, char *pause_text,
                         size_t pause_cap, int *confirmed) {
    *confirmed = 0;
    struct srm_risk_match rm;
    char err[160] = {0};
    int rc = risk_scan_install_zip(zip, &rm, err, sizeof(err));
    if (rc < 0) {
        char det[320], msg[512];
        snprintf(det, sizeof(det), "risk scan failed: %s",
                 err[0] ? err : "unknown error");
        snprintf(msg, sizeof(msg), "Risk scan failed: %s",
                 err[0] ? err : "cannot scan zip");
        risk_deny(fd, peer, det, msg);
        return 0;
    }
    if (rc == 0) return 1;

    char det[320];
    if (rm.severity == SRM_RISK_HIGH || rm.severity == SRM_RISK_EXTREME) {
        char msg[1024];
        srm_risk_block_message(msg, sizeof(msg), &rm);
        risk_audit_detail(det, sizeof(det), "blocked", &rm);
        risk_deny(fd, peer, det, msg);
        return 0;
    }

    srm_risk_pause_message(pause_text, pause_cap, &rm);
    if (!risk_confirm_volume_down()) {
        char tmsg[512], combined[2048];
        srm_risk_timeout_message(tmsg, sizeof(tmsg));
        snprintf(combined, sizeof(combined), "%s%s", pause_text, tmsg);
        risk_audit_detail(det, sizeof(det), "timeout", &rm);
        risk_deny(fd, peer, det, combined);
        return 0;
    }
    *confirmed = 1;
    return 1;
}

/* ---- privileged module install -----------------------------------------
 * The copy, chmod and rename are done by the process that actually holds the
 * privilege: the root executor's uid-0 child, not this daemon (uid 2000,
 * CapEff=0). Every step prints the uid and CapEff of the process that ran it,
 * and the transcript is written to <db>/install.log and returned to the client.
 * The plan (validation, staging path, marker, modes) comes from module.c, so
 * there is one description of an install; this function only runs it in the
 * delegated child and records the transcript. */
static int priv_module_install(const char *src, const char *who, char *log, size_t logcap,
                               char *err, size_t errlen) {
    char cmd[SRM_MAX_LINE * 3];
    if (srm_module_install_script(g_paths.modules, src, who, cmd, sizeof(cmd), err, errlen) != 0)
        return -1;
    int rc = spawn_capture(cmd, log, logcap);
    char logp[SRM_PATH_MAX];
    snprintf(logp, sizeof(logp), "%s/install.log", g_paths.db);
    int fd = open(logp, O_WRONLY | O_CREAT | O_TRUNC, 0644);
    if (fd >= 0) {
        (void)!write(fd, log, strlen(log));
        close(fd);
    }
    if (rc != 0) {
        if (err && errlen) snprintf(err, errlen, "privileged install exit=%d", rc);
        return -1;
    }
    return 0;
}

/* ---- privileged ZIP module install --------------------------------------
 * KernelSU modules ship as ZIPs with customize.sh, SKIPUNZIP=1, TMPDIR,
 * MODPATH and the installer functions. The daemon keeps the original ZIP and
 * runs tools/module_install.sh in the uid-0 child; that script emulates the
 * KernelSU installer and installs into <modules>/<id>, preserving the disable
 * flag and refusing a downgrade. */
static int priv_module_install_zip(const char *zip, const char *who, char *log,
                                   size_t logcap, char *err, size_t errlen) {
    struct stat st;
    if (stat(zip, &st) != 0 || !S_ISREG(st.st_mode)) {
        if (err && errlen) snprintf(err, errlen, "module zip not found");
        return -1;
    }
    if (st.st_size <= 0 || st.st_size > 128L * 1024 * 1024) {
        if (err && errlen) snprintf(err, errlen, "zip size out of range");
        return -1;
    }
    char script[SRM_PATH_MAX], helper[SRM_PATH_MAX], su[SRM_PATH_MAX];
    if (jb_install_script_path(script, sizeof(script)) != 0) {
        if (err && errlen) snprintf(err, errlen, "install script path too long");
        return -1;
    }
    if (access(script, R_OK) != 0) {
        if (err && errlen) snprintf(err, errlen, "module_install.sh not found");
        return -1;
    }
    if (jb_helper_path(helper, sizeof(helper)) != 0)
        snprintf(helper, sizeof(helper), "/data/local/tmp/srm/libjailbreak.so");
    if (jb_su_path(su, sizeof(su)) != 0)
        snprintf(su, sizeof(su), "/data/local/tmp/srm/su");
    char qdb[SRM_PATH_MAX * 2], qmod[SRM_PATH_MAX * 2], qh[SRM_PATH_MAX * 2];
    char qs[SRM_PATH_MAX * 2], qscript[SRM_PATH_MAX * 2], qzip[SRM_PATH_MAX * 2];
    char qwho[SRM_PKG_MAX * 2], qhook[SRM_PATH_MAX * 2];
    sh_quote(g_paths.db, qdb, sizeof(qdb));
    sh_quote(g_paths.modules, qmod, sizeof(qmod));
    sh_quote(helper, qh, sizeof(qh));
    sh_quote(su, qs, sizeof(qs));
    sh_quote(script, qscript, sizeof(qscript));
    sh_quote(zip, qzip, sizeof(qzip));
    sh_quote(who ? who : "unknown", qwho, sizeof(qwho));
    sh_quote(g_boot_hook ? g_boot_hook : "", qhook, sizeof(qhook));
    char cmd[SRM_MAX_LINE * 4];
    int n = snprintf(cmd, sizeof(cmd),
        "SRM_DB=%s SRM_MODULES=%s SRM_HELPER=%s SRM_SU=%s SRM_BOOT_HOOK=%s sh %s %s %s 2>&1",
        qdb, qmod, qh, qs, qhook, qscript, qzip, qwho);
    if (n < 0 || (size_t)n >= sizeof(cmd)) {
        if (err && errlen) snprintf(err, errlen, "install command too long");
        return -1;
    }
    int rc = spawn_capture(cmd, log, logcap);
    char logp[SRM_PATH_MAX];
    snprintf(logp, sizeof(logp), "%s/install.log", g_paths.db);
    int fd = open(logp, O_WRONLY | O_CREAT | O_TRUNC, 0644);
    if (fd >= 0) {
        (void)!write(fd, log, strlen(log));
        close(fd);
    }
    if (rc != 0) {
        if (err && errlen) snprintf(err, errlen, "privileged install exit=%d", rc);
        return -1;
    }
    return 0;
}

/* ---- privileged module removal -----------------------------------------
 * An install writes the tree as the root executor's uid-0 child, so its files
 * are owned by root. The module directory itself is 0777, which lets this
 * uid-2000 daemon unlink its top entries, but a root-owned 0755 subdirectory
 * such as system/ is not writable for it: the in-process removal deleted
 * module.prop and then failed with "remove failed" (measured on the device,
 * audit `op=module-remove decision=deny remove failed`). The removal therefore
 * runs in the same uid-0 child the install used, and its transcript is written
 * to <db>/remove.log. */
static int priv_module_remove(const char *id, char *log, size_t logcap,
                              char *err, size_t errlen) {
    if (!srm_module_id_valid(id)) {
        if (err && errlen) snprintf(err, errlen, "invalid module id");
        return -1;
    }
    char dest[SRM_PATH_MAX];
    snprintf(dest, sizeof(dest), "%s/%s", g_paths.modules, id);
    if (access(dest, F_OK) != 0) {
        if (err && errlen) snprintf(err, errlen, "module not installed");
        return -1;
    }
    char qd[SRM_PATH_MAX * 2], qid[SRM_ID_MAX * 2], cmd[SRM_MAX_LINE * 3];
    char qmeta[SRM_PATH_MAX * 2] = {0}, qmetaid[SRM_ID_MAX * 2] = {0}, qscript[SRM_PATH_MAX * 2] = {0};
    char cfg_root[SRM_PATH_MAX], cfg_dir[SRM_PATH_MAX], qcfg[SRM_PATH_MAX * 2] = {0};
    int is_meta = srm_module_is_metamodule(dest);
    char meta_id[SRM_ID_MAX] = {0}, meta_script[SRM_PATH_MAX] = {0};
    int has_meta_hook = srm_module_removal_hook(g_paths.modules, id, meta_id,
                                                sizeof(meta_id), meta_script,
                                                sizeof(meta_script)) == 1;
    if (has_meta_hook) {
        char mdir[SRM_PATH_MAX];
        snprintf(mdir, sizeof(mdir), "%s/%s", g_paths.modules, meta_id);
        sh_quote(mdir, qmeta, sizeof(qmeta));
        sh_quote(meta_id, qmetaid, sizeof(qmetaid));
        sh_quote(meta_script, qscript, sizeof(qscript));
    }
    if (srm_module_config_root(g_paths.modules, cfg_root, sizeof(cfg_root)) == 0) {
        snprintf(cfg_dir, sizeof(cfg_dir), "%s/%s", cfg_root, id);
        sh_quote(cfg_dir, qcfg, sizeof(qcfg));
    }
    sh_quote(dest, qd, sizeof(qd));
    sh_quote(id, qid, sizeof(qid));
    char pre[SRM_MAX_LINE * 2] = "";
    size_t poff = 0;
    if (has_meta_hook) {
        int m = snprintf(pre + poff, sizeof(pre) - poff,
            "( cd %s && KSU=true KSU_LATE_LOAD=1 KSU_RUNTIME_MODE=late-load "
            "KSU_MODULE=%s MODULE_ID=%s MODPATH=%s KSU_VER=3.3.1 KSU_VER_CODE=33000 "
            "KSU_KERNEL_VER_CODE=33000 KSU_UAPI_VER=2 ASH_STANDALONE=1 sh %s ) 2>&1; "
            "mc=$?; echo \"STEP metauninstall rc=$mc\"; ",
            qmeta, qmetaid, qid, qmeta, qscript);
        if (m > 0 && poff + (size_t)m < sizeof(pre)) poff += (size_t)m;
    }
    if (is_meta) {
        int m = snprintf(pre + poff, sizeof(pre) - poff,
            "if [ -L /data/adb/metamodule ]; then t=$(readlink /data/adb/metamodule 2>/dev/null); "
            "case \"${t%%/}\" in */%s) rm -f /data/adb/metamodule; "
            "echo \"STEP metamodule-symlink removed\";; esac; fi; ",
            id);
        if (m > 0 && poff + (size_t)m < sizeof(pre)) poff += (size_t)m;
    }
    int n = snprintf(cmd, sizeof(cmd),
        "st=0; "
        "echo \"STEP begin uid=$(id -u) cap=$(grep CapEff /proc/self/status) ctx=$(cat /proc/self/attr/current)\"; "
        "%s"
        "[ -f %s/uninstall.sh ] && { "
        "( cd %s && KSU=true KSU_LATE_LOAD=1 KSU_RUNTIME_MODE=late-load KSU_MODULE=%s MODPATH=%s "
        "KSU_VER=3.3.1 KSU_VER_CODE=33000 KSU_KERNEL_VER_CODE=33000 KSU_UAPI_VER=2 "
        "ASH_STANDALONE=1 sh %s/uninstall.sh ) 2>&1; uc=$?; echo \"STEP uninstall rc=$uc\"; }; "
        "rm -rf %s %s; c=$?; [ $c -eq 0 ] || st=1; echo \"STEP rm rc=$c uid=$(id -u)\"; "
        "[ -e %s ] && { st=1; echo \"STEP still-present\"; }; "
        "echo \"STEP done st=$st\"; exit $st",
        pre, qd, qd, qid, qd, qd, qd, qcfg, qd);
    if (n < 0 || (size_t)n >= sizeof(cmd)) {
        if (err && errlen) snprintf(err, errlen, "remove command too long");
        return -1;
    }
    int rc = spawn_capture(cmd, log, logcap);
    char logp[SRM_PATH_MAX];
    snprintf(logp, sizeof(logp), "%s/remove.log", g_paths.db);
    int fd = open(logp, O_WRONLY | O_CREAT | O_TRUNC, 0644);
    if (fd >= 0) {
        (void)!write(fd, log, strlen(log));
        close(fd);
    }
    if (rc != 0) {
        if (err && errlen) snprintf(err, errlen, "privileged remove exit=%d", rc);
        return -1;
    }
    return 0;
}

/* ---- SELinux mode -------------------------------------------------------
 * kangtastic's CVE-2019-2215 temproot gets SELinux permissive with one 32-bit
 * store to the kernel's selinux_state.enforcing word, because it owns a kernel
 * write but no root. PhantomSU reaches the same end state from the other side:
 * the GhostLock chain already owns uid 0, so the write goes through the
 * kernel's own selinuxfs handler in the delegated uid-0 child (the file
 * /sys/fs/selinux/enforce is that word's user-visible handle). This daemon
 * stays uid 2000 and only runs the work, exactly as for module install.
 *
 * The caller's mode is validated here to 0/1, so the child command carries no
 * caller-supplied text. The child reads the file back, this daemon reads it
 * again, and the reply carries what the kernel actually reports — a refused
 * write returns the measured errno instead of claiming success. */
static int selinux_value(const char *mode, int *value) {
    if (!mode) return -1;
    if (!strcmp(mode, "permissive") || !strcmp(mode, "0") || !strcmp(mode, "off")) {
        *value = 0;
        return 0;
    }
    if (!strcmp(mode, "enforcing") || !strcmp(mode, "1") || !strcmp(mode, "on")) {
        *value = 1;
        return 0;
    }
    return -1;
}

/* /sys/fs/selinux/enforce is "1" or "0". Fills out with that text (or
 * "unavailable" when it cannot be read) and returns 0/-1. */
static int selinux_read(char *out, size_t cap) {
    if (srm_read_file("/sys/fs/selinux/enforce", out, cap) != 0) {
        snprintf(out, cap, "unavailable");
        return -1;
    }
    size_t n = strlen(out);
    while (n && (out[n - 1] == '\n' || out[n - 1] == '\r' || out[n - 1] == ' ')) out[--n] = 0;
    return 0;
}

static const char *selinux_mode_name(const char *value) {
    if (!strcmp(value, "1")) return "Enforcing";
    if (!strcmp(value, "0")) return "Permissive";
    return "unavailable";
}

/*
 * Safe effective-permissive probe for the R5 AVC-node allow.  Writing an
 * invalid single-token request to /sys/fs/selinux/create enters
 * sel_write_create(), which first calls avc_has_perm(current_sid, 2, 1,
 * COMPUTE_CREATE=0x02).  With the security node's permissive flag clear the
 * kernel returns EACCES; with the R5 flag set the check is granted and the
 * invalid request then fails parsing with EINVAL.  Nothing is stored.
 *
 * Returns: 1 = effective permissive (EINVAL), 0 = enforcing (EACCES),
 * -1 = unavailable/other.  *err_out receives the measured errno.
 */
static int selinux_avc_node_probe(int *err_out) {
    int fd = open("/sys/fs/selinux/create", O_WRONLY | O_CLOEXEC);
    if (fd < 0) {
        if (err_out) *err_out = errno;
        return -1;
    }
    errno = 0;
    ssize_t w = write(fd, "x", 1);
    int e = errno;
    close(fd);
    if (err_out) *err_out = e;
    if (w < 0 && e == EINVAL) return 1;
    if (w < 0 && e == EACCES) return 0;
    return -1;
}

static const char *selinux_effective_name(const char *value, int *probe_errno) {
    if (!strcmp(value, "0")) {
        if (probe_errno) *probe_errno = 0;
        return "permissive";
    }
    if (strcmp(value, "1") != 0) {
        if (probe_errno) *probe_errno = 0;
        return "unknown";
    }
    int e = 0;
    int p = selinux_avc_node_probe(&e);
    if (probe_errno) *probe_errno = e;
    if (p == 1) return "permissive";
    if (p == 0) return "enforcing";
    return "unknown";
}

/* Permissive is not reachable on this boot without risking a kernel panic,
 * and the daemon must not expose a store that is known to be unsafe.  Measured
 * on SM-G986 (4.19.113-27095354, SPL 2025-01-01) on 2026-12-12:
 *   - uid 0 in u:r:shell:s0 writing /sys/fs/selinux/enforce returns EPERM
 *     (rc=1) while Enforcing: the policy check refuses it.  That is why
 *     kangtastic's PoC stores one 32-bit zero into selinux_state.enforcing
 *     through its own kernel write primitive instead of calling setenforce.
 *   - The port's kernel store needs a live forged fops table, which exists
 *     only inside an arming punch.  Two guarded attempts were made to write
 *     the word during that window:
 *       ffffffc0025c5200  (runtime_data_alias: linear + kaslr_slide)
 *       ffffffc0024dd200  (data_addr: linear without the virtual slide)
 *     both faulted with "Internal error: Oops: 96000046", a level-2
 *     translation fault, and the phone panicked.  The linear alias recorded by
 *     the profile does not map this boot, and /proc/kallsyms and /proc/iomem
 *     are denied to the armed uid-0 session (u:r:shell:s0), so no verified
 *     kernel address exists to read the word back before writing it.
 *   - The fallback permitted-context route (copy pid 1's SELinux blob into our
 *     cred, then let the session setenforce) also ended in a kernel panic: the
 *     cred stage resolved task/cred/security pointers and reproduced our tsec
 *     and init's, then the next blob read faulted and the phone rebooted.
 * Permissive therefore stops here with the evidence, and this op refuses it
 * instead of guessing an address.  `enforcing` stays the ordinary sysfs write,
 * which is only accepted while the kernel is already permissive.
 */
static int priv_selinux_set(int value, char *log, size_t logcap,
                            char *err, size_t errlen) {
    char cmd[SRM_MAX_LINE];
    int n = snprintf(cmd, sizeof(cmd),
        "st=0; "
        "echo \"STEP begin uid=$(id -u) ctx=$(cat /proc/self/attr/current)\"; "
        "echo %d > /sys/fs/selinux/enforce; c=$?; echo \"STEP write rc=$c\"; "
        "[ $c -eq 0 ] || st=1; "
        "v=$(cat /sys/fs/selinux/enforce 2>/dev/null); echo \"STEP enforce=$v\"; "
        "echo \"STEP done st=$st\"; exit $st",
        value);
    if (n < 0 || (size_t)n >= sizeof(cmd)) {
        if (err && errlen) snprintf(err, errlen, "selinux command too long");
        return -1;
    }
    int rc = spawn_capture(cmd, log, logcap);
    char logp[SRM_PATH_MAX];
    snprintf(logp, sizeof(logp), "%s/selinux.log", g_paths.db);
    int fd = open(logp, O_WRONLY | O_CREAT | O_TRUNC, 0644);
    if (fd >= 0) {
        (void)!write(fd, log, strlen(log));
        close(fd);
    }
    if (rc != 0) {
        if (err && errlen) snprintf(err, errlen, "privileged selinux write exit=%d", rc);
        return -1;
    }
    return 0;
}

/* Completes deferred removals in the same child, for the same ownership
 * reason. A module stays listed only when its tree is still on disk. */
static int priv_module_remove_pending(char *log, size_t logcap) {
    char qm[SRM_PATH_MAX * 2], cmd[SRM_MAX_LINE * 4];
    char cfg_root[SRM_PATH_MAX], qcfg[SRM_PATH_MAX * 2] = {0};
    sh_quote(g_paths.modules, qm, sizeof(qm));
    if (srm_module_config_root(g_paths.modules, cfg_root, sizeof(cfg_root)) == 0)
        sh_quote(cfg_root, qcfg, sizeof(qcfg));
    int n = snprintf(cmd, sizeof(cmd),
        "st=0; "
        "is_meta() { [ -f \"$1/metamount.sh\" ] && return 0; [ -f \"$1/module.prop\" ] || return 1; "
        "mm=$(grep -i '^[ \\t]*metamodule[ \\t]*=' \"$1/module.prop\" 2>/dev/null | head -n 1 | cut -d= -f2- | tr -d ' \\t\\r\\\"'); "
        "case \"$mm\" in 1|true|TRUE|True) return 0;; esac; return 1; }; "
        "meta_dir=; mp=$(readlink /data/adb/metamodule 2>/dev/null); "
        "if [ -n \"$mp\" ] && [ -d \"$mp\" ] && [ ! -e \"$mp/disable\" ]; then meta_dir=$mp; else "
        "for md in %s/*; do [ -d \"$md\" ] || continue; [ -e \"$md/disable\" ] && continue; "
        "if is_meta \"$md\"; then meta_dir=$md; break; fi; done; fi; "
        "for d in %s/*; do [ -f \"$d/remove\" ] || continue; id=${d##*/}; "
        "this_meta=0; is_meta \"$d\" && this_meta=1; "
        "if [ \"$this_meta\" = 0 ] && [ -n \"$meta_dir\" ] && [ \"${meta_dir##*/}\" != \"$id\" ] && "
        "[ -f \"$meta_dir/metauninstall.sh\" ]; then "
        "( cd \"$meta_dir\" && KSU=true KSU_LATE_LOAD=1 KSU_RUNTIME_MODE=late-load "
        "KSU_MODULE=\"${meta_dir##*/}\" MODULE_ID=\"$id\" MODPATH=\"$meta_dir\" "
        "KSU_VER=3.3.1 KSU_VER_CODE=33000 KSU_KERNEL_VER_CODE=33000 KSU_UAPI_VER=2 "
        "ASH_STANDALONE=1 sh \"$meta_dir/metauninstall.sh\" ) 2>&1; "
        "echo \"metauninstall $id rc=$?\"; fi; "
        "if [ \"$this_meta\" = 1 ]; then t=$(readlink /data/adb/metamodule 2>/dev/null); "
        "case \"${t%%/}\" in */\"$id\") rm -f /data/adb/metamodule; echo \"metamodule-symlink removed\";; esac; fi; "
        "if [ -f \"$d/uninstall.sh\" ]; then "
        "( cd \"$d\" && KSU=true KSU_LATE_LOAD=1 KSU_RUNTIME_MODE=late-load KSU_MODULE=\"$id\" MODPATH=\"$d\" "
        "KSU_VER=3.3.1 KSU_VER_CODE=33000 KSU_KERNEL_VER_CODE=33000 KSU_UAPI_VER=2 ASH_STANDALONE=1 "
        "sh \"$d/uninstall.sh\" ) 2>&1; echo \"uninstall $id rc=$?\"; fi; "
        "rm -rf %s/\"$id\"; "
        "if rm -rf \"$d\"; then echo \"removed $id\"; else st=1; echo \"failed $id\"; fi; done; "
        "echo \"STEP done st=$st\"; exit $st",
        qm, qm, qcfg);
    if (n < 0 || (size_t)n >= sizeof(cmd)) return -1;
    int rc = spawn_capture(cmd, log, logcap);
    char logp[SRM_PATH_MAX];
    snprintf(logp, sizeof(logp), "%s/remove.log", g_paths.db);
    int fd = open(logp, O_WRONLY | O_CREAT | O_TRUNC, 0644);
    if (fd >= 0) {
        (void)!write(fd, log, strlen(log));
        close(fd);
    }
    return rc == 0 ? 0 : -1;
}

/* ---- approving another uid (M5) -----------------------------------------
 * Writing policy for a uid other than the caller's own (`grant <uid> <pkg>`,
 * `deny <uid> <pkg>`, `revoke <uid>`) is a decision the user makes in the
 * manager. The manager cannot present uid 0 — DEFEX kills our client at uid 0
 * (rc 137) — so the daemon performs that write itself, and only while its own
 * root delegation is live: it asks the trusted GhostLock root client for its
 * uid through SRM_ROOT_EXEC and requires exactly 0 back. That is the same
 * capability the daemon already uses for `su` and module work, so no new
 * privilege is created; without a live session the historical refusal stands,
 * and a caller never has to claim a uid it does not have. */
static char g_root_ctx[64];   /* SELinux context of the delegated child */

static int root_delegation_uid(int *uid_out, char *why, size_t whylen) {
    if (why && whylen) why[0] = 0;
    if (!g_root_exec) {
        if (why) snprintf(why, whylen, "no root executor");
        return -1;
    }
    char out[64] = {0};
    int code = spawn_capture("id -u; cat /proc/self/attr/current", out, sizeof(out));
    if (code != 0) {
        if (why) snprintf(why, whylen, "root client exit=%d", code);
        return -1;
    }
    char *p = out;
    while (*p == ' ' || *p == '\t' || *p == '\n' || *p == '\r') p++;
    char *end = p;
    while (*end >= '0' && *end <= '9') end++;
    if (end == p) {
        if (why) snprintf(why, whylen, "unexpected root client reply");
        return -1;
    }
    long v = strtol(p, NULL, 10);
    if (uid_out) *uid_out = (int)v;
    /* Second line of the reply is the child's SELinux context. Record it so the
     * startup proof and the manager can show which domain the harness's root
     * work really runs in, instead of assuming one. */
    while (*end == ' ' || *end == '\r') end++;
    if (*end == '\n') end++;
    char *c = g_root_ctx;
    while (*end && *end != '\n' && *end != '\r' && c < g_root_ctx + sizeof(g_root_ctx) - 1)
        *c++ = *end++;
    *c = 0;
    if (v != 0) {
        if (why) snprintf(why, whylen, "root client is uid %ld", v);
        return -1;
    }
    return 0;
}

/* The daemon, the GhostLock root service and any Zygisk provider daemon are
 * started from adb/Shizuku shells and inherit adbd's per-session cgroup
 * (/sys/fs/cgroup/uid_0/pid_<adbd>). A Zygote soft restart on this firmware
 * also restarts adbd, and the framework kills every process left in the old
 * adbd cgroup. Move them to the cgroup v2 root, which is not removed by that
 * cleanup, before a restart can kill the root chain or provider daemon.
 * Returns 0 on hosts without a root executor or cgroup v2 root. */
static int root_keep_cgroup(char *err, size_t errlen) {
    if (err && errlen) err[0] = 0;
    if (!g_root_exec) return 0;
    /* SRM_CGROUP_ROOT and SRM_CGROUP_PROC exist so host tests can point the same
     * checks at a fake cgroup/proc tree; on device they are unset. */
    const char *croot = getenv("SRM_CGROUP_ROOT");
    if (g_unpriv_test && (!croot || !*croot)) return 0;
    const char *svc_env = getenv("IONSTACK_A55_EXPECT_SERVICE_PID");
    char svc[24] = {0};
    if (svc_env && *svc_env) {
        size_t i = strlen(svc_env);
        int digits = i > 0 && i < sizeof(svc);
        for (size_t j = 0; digits && j < i; j++)
            if (!isdigit((unsigned char)svc_env[j])) digits = 0;
        if (digits) memcpy(svc, svc_env, i + 1);
    }
    char cmd[SRM_MAX_LINE * 2];
    int n = snprintf(cmd, sizeof(cmd),
        "C=${SRM_CGROUP_ROOT:-/sys/fs/cgroup}; P=${SRM_CGROUP_PROC:-/proc}; "
        "[ -d \"$C\" ] || { echo keep_result=no-cgroup; exit 2; }; "
        "[ -d \"$P\" ] || { echo keep_result=no-proc; exit 2; }; "
        "pids=\"%d%s%s $(pidof zn-daemon 2>/dev/null) $(pidof zygiskd64 2>/dev/null) "
        "$(pidof zygiskd32 2>/dev/null) $(pidof zygiskd 2>/dev/null)\"; "
        "for p in $pids; do "
        "case \"$p\" in ''|*[!0-9]*) continue;; esac; "
        "[ -d \"$P/$p\" ] || continue; "
        "echo \"$p\" > \"$C/cgroup.procs\" 2>/dev/null || true; "
        "done; "
        "ok=1; bad=; for p in $pids; do "
        "case \"$p\" in ''|*[!0-9]*) continue;; esac; "
        "[ -d \"$P/$p\" ] || continue; "
        "grep -q '^0::/$' \"$P/$p/cgroup\" 2>/dev/null || { ok=0; "
        "case \"$bad\" in '') bad=\"$p\";; *) bad=\"$bad $p\";; esac; }; "
        "done; echo \"keep_result=ok ok=$ok bad=${bad:-none}\"",
        (int)getpid(), svc[0] ? " " : "", svc);
    if (n <= 0 || (size_t)n >= sizeof(cmd)) {
        if (err && errlen) snprintf(err, errlen, "keep-cgroup-command-too-long");
        return -1;
    }
    char out[512] = {0};
    int rc = spawn_capture(cmd, out, sizeof(out));
    if (rc != 0 || !strstr(out, "keep_result=ok ok=1")) {
        if (err && errlen) {
            char *p = strstr(out, "keep_result=");
            if (p) {
                size_t len = strcspn(p, "\r\n");
                snprintf(err, errlen, "%.*s", (int)len, p);
            } else {
                snprintf(err, errlen, "keep-cgroup failed rc=%d", rc);
            }
        }
        return -1;
    }
    return 0;
}

/* 1 when this peer may write policy for another uid: a genuine uid-0 peer, or
 * the daemon's own root delegation is live (delegated reports which). */
static int may_authorize_other(uid_t peer, int *delegated, char *why, size_t whylen) {
    if (delegated) *delegated = 0;
    if (peer == 0) return 1;
    if (root_delegation_uid(NULL, why, whylen) == 0) {
        if (delegated) *delegated = 1;
        return 1;
    }
    return 0;
}

/* ---- session module view (M3) -------------------------------------------
 * Mount namespaces are refused on this firmware (unshare(CLONE_NEWNS) returns
 * EPERM for u:r:shell:s0 even at uid 0 — recorded by `srm probe`), so modules
 * cannot be overlaid onto /system. What the manager can still do without
 * touching kernel protections is give each session a private view: the enabled
 * modules' system trees are staged through the trusted root shell into
 * <db>/ns/<session>, owned by root and mode 0700. Commands run through `srm su`
 * therefore see the module's files, while anything running as the shell uid
 * outside the session cannot read them at all. The view is deleted when the
 * session is revoked or closed. */
static int enabled_module_ids(char ids[][SRM_ID_MAX], size_t max) {
    char all[64][SRM_ID_MAX];
    int n = srm_module_list(g_paths.modules, all, 64);
    int out = 0;
    for (int i = 0; i < n && (size_t)out < max; i++) {
        char flag[SRM_PATH_MAX];
        snprintf(flag, sizeof(flag), "%s/%s/disable", g_paths.modules, all[i]);
        if (access(flag, F_OK) == 0) continue;
        snprintf(ids[out++], SRM_ID_MAX, "%s", all[i]);
    }
    return out;
}

static void module_view_path(uint32_t sid, char *out, size_t len) {
    snprintf(out, len, "%s/ns/%u", g_paths.db, sid);
}

/* 1 = view ready, 0 = no modules to show, -1 = refused/failed (why filled). */
static int prepare_module_view(uint32_t sid, char *dir, size_t dirlen,
                               char *why, size_t whylen) {
    module_view_path(sid, dir, dirlen);
    if (why && whylen) why[0] = 0;
    char ids[64][SRM_ID_MAX];
    int n = enabled_module_ids(ids, 64);
    if (n <= 0) return 0;
    if (!g_root_exec) {
        if (why) snprintf(why, whylen, "no root executor");
        return -1;
    }
    char cmd[SRM_MAX_LINE * 2];
    size_t off = (size_t)snprintf(cmd, sizeof(cmd), "rm -rf '%s' && mkdir -p '%s'", dir, dir);
    for (int i = 0; i < n && off + 256 < sizeof(cmd); i++) {
        /* Every enabled module gets an entry, so the view lists what is
         * installed. A module with no system/ tree (both Zygisk modules keep
         * their payload in zygisk/ and bin/) used to stage nothing and the view
         * looked empty. module.prop is the one file every module has. */
        char prop[SRM_PATH_MAX];
        snprintf(prop, sizeof(prop), "%s/%s/module.prop", g_paths.modules, ids[i]);
        if (access(prop, R_OK) == 0)
            off += (size_t)snprintf(cmd + off, sizeof(cmd) - off,
                                    " && mkdir -p '%s/%s' && cp '%s' '%s/%s/'",
                                    dir, ids[i], prop, dir, ids[i]);
        char sysdir[SRM_PATH_MAX];
        snprintf(sysdir, sizeof(sysdir), "%s/%s/system", g_paths.modules, ids[i]);
        if (access(sysdir, R_OK) != 0) continue;   /* module ships no overlay */
        off += (size_t)snprintf(cmd + off, sizeof(cmd) - off,
                                " && mkdir -p '%s/%s' && cp -R '%s' '%s/%s/'",
                                dir, ids[i], sysdir, dir, ids[i]);
    }
    if (off + 64 < sizeof(cmd))
        snprintf(cmd + off, sizeof(cmd) - off, " && chmod -R 700 '%s' && chown -R 0:0 '%s'",
                 dir, dir);
    char out[256];
    int code = spawn_capture(cmd, out, sizeof(out));
    if (code != 0) {
        if (why) snprintf(why, whylen, "staging failed (%d) %s", code, out);
        return -1;
    }
    return 1;
}

static void drop_module_view(uint32_t sid) {
    char dir[SRM_PATH_MAX];
    module_view_path(sid, dir, sizeof(dir));
    /* Views are staged root-owned and mode 0700 by the trusted shell, so the
     * daemon's own uid cannot delete them; when no root delegation is configured
     * the daemon owns whatever it created and removes it itself. */
    char cmd[SRM_PATH_MAX + 32];
    snprintf(cmd, sizeof(cmd), "rm -rf '%s'", dir);
    char out[128];
    (void)spawn_capture(cmd, out, sizeof(out));
}

/* Sessions are in-memory only, so anything under <db>/ns at startup belongs to a
 * previous run (crash, daemon restart, reboot). Remove it so a stale view can
 * never be reachable by a later session, and record that it happened. */
static void clear_stale_views(void) {
    char dir[SRM_PATH_MAX];
    snprintf(dir, sizeof(dir), "%s/ns", g_paths.db);
    /* The view root is 0733 (write, not read, for other uids): the daemon owns it
     * and lists the session ids itself, then hands the root wrapper only the exact
     * paths to remove. A wildcard would need read on the view root, which the
     * wrapper does not have, and its error text used to reach the count. The
     * staged views inside are root:root 0700, so only root removes them. */
    char paths[SRM_MAX_LINE - 128];
    size_t off = 0;
    int listed = 0;
    DIR *d = opendir(dir);
    if (d) {
        struct dirent *e;
        while ((e = readdir(d))) {
            if (e->d_name[0] < '0' || e->d_name[0] > '9') continue;
            int m = snprintf(paths + off, sizeof(paths) - off, " '%s/%s'", dir, e->d_name);
            if (m < 0 || (size_t)m >= sizeof(paths) - off) break;
            off += (size_t)m;
            listed++;
        }
        closedir(d);
    }
    int left = 0;
    int code = 0;
    if (listed > 0) {
        char cmd[SRM_MAX_LINE];
        snprintf(cmd, sizeof(cmd), "rm -rf%s", paths);
        char out[160];
        code = spawn_capture(cmd, out, sizeof(out));
        left = 0;
        DIR *d2 = opendir(dir);
        if (!d2) {
            left = -1;
        } else {
            struct dirent *e2;
            while ((e2 = readdir(d2)))
                if (e2->d_name[0] >= '0' && e2->d_name[0] <= '9') left++;
            closedir(d2);
        }
    }
    char detail[64];
    snprintf(detail, sizeof(detail), "stale_views=%d code=%d", left, code);
    (void)srm_audit(g_paths.audit, geteuid(), 0, "session-view-cleanup",
                    (code == 0 && left == 0) ? "allow" : "deny", detail);
}

/* ---- jailbreak capabilities (effective-permissive shell route) ----------
 * KernelSU-Next's late-load (Magica) setup gets adbd back as root and runs
 * app work from zygote. On this image the uid-0 shell is effective permissive,
 * so the remaining pieces run through the existing root executor:
 *   - mount enabled modules' system trees in zygote's mount namespace with
 *     overlayfs (new app processes forked by zygote see /system/bin/... files);
 *   - set ro.debuggable/ro.adb.secure directly in /dev/__properties__ with a
 *     preloaded helper and restart adbd via ctl.restart (adbd and su are in
 *     the loaded policy's permissive_map; enforce stays 1).
 * The goal state is measured by `status`; writes are logged to <db>/jailbreak.log. */
static int jb_tool_path(const char *name, const char *fallback, char *out, size_t cap) {
    char exe[SRM_PATH_MAX];
    ssize_t n = readlink("/proc/self/exe", exe, sizeof(exe) - 1);
    if (n > 0) {
        exe[n] = 0;
        char *slash = strrchr(exe, '/');
        if (slash) {
            *slash = 0;
            int m = snprintf(out, cap, "%s/%s", exe, name);
            if (m > 0 && (size_t)m < cap) return 0;
        }
    }
    int m = snprintf(out, cap, "%s", fallback);
    return (m > 0 && (size_t)m < cap) ? 0 : -1;
}

static int jb_helper_path(char *out, size_t cap) {
    return jb_tool_path("libjailbreak.so", "/data/local/tmp/srm/libjailbreak.so", out, cap);
}

static int jb_su_path(char *out, size_t cap) {
    return jb_tool_path("su", "/data/local/tmp/srm/su", out, cap);
}

static int jb_install_script_path(char *out, size_t cap) {
    return jb_tool_path("module_install.sh", "/data/local/tmp/srm/module_install.sh", out, cap);
}

static int jb_exec_shim_path(char *out, size_t cap) {
    return jb_tool_path("libexecshim.so", "/data/local/tmp/srm/libexecshim.so", out, cap);
}

static int jb_exec_shim32_path(char *out, size_t cap) {
    return jb_tool_path("libexecshim32.so", "/data/local/tmp/srm/libexecshim32.so", out, cap);
}

static int jb_write_file(const char *path, const char *text, mode_t mode) {
    int fd = open(path, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, mode);
    if (fd < 0) return -1;
    size_t len = strlen(text);
    ssize_t w = write(fd, text, len);
    int e = errno;
    close(fd);
    errno = e;
    if (w != (ssize_t)len) return -1;
    (void)chmod(path, mode);
    return 0;
}

static const char *jb_script_template =
"#!/system/bin/sh\n"
"# generated by srmd for jailbreak capabilities; runs through the root executor\n"
"action=\"$1\"\n"
"DB=%s\n"
"MODULES=%s\n"
"HELPER=%s\n"
"SU=%s\n"
"R=\"$DB/zygote\"\n"
"L=\"$HELPER\"\n"
"J=\"$DB/jailbreak\"\n"
"P=\"$J/policy.bin\"\n"
"A=\"$J/policy.applied.bin\"\n"
"RL=\"$J/rules.list\"\n"
"ST=\"$J/applied.state\"\n"
"META=\"$J/meta\"\n"
"meta_get() {\n"
"  [ -f \"$META\" ] || return 0\n"
"  grep \"^$1=\" \"$META\" 2>/dev/null | head -n 1 | cut -d= -f2-\n"
"}\n"
"firmware_hash() {\n"
"  printf '%%s' \"$(getprop ro.build.fingerprint)\" | sha256sum | cut -d' ' -f1\n"
"}\n"
"policy_probe() {\n"
"  LD_PRELOAD=\"$L\" JB_OP=context_probe /system/bin/true 2>&1\n"
"}\n"
"policy_validate() {\n"
"  LD_PRELOAD=\"$L\" JB_OP=policy_validate JB_POLICY=\"$1\" JB_REQUIRE_PERMISSIVE=shell,untrusted_app,untrusted_app_25,untrusted_app_27,untrusted_app_29,untrusted_app_30,su,adbd,zygote,system_server /system/bin/true 2>&1\n"
"}\n"
"policy_rules_list() {\n"
"  : > \"$RL\" 2>/dev/null || return 1\n"
"  [ -d \"$MODULES\" ] || return 0\n"
"  for d in \"$MODULES\"/*; do\n"
"    [ -d \"$d\" ] || continue\n"
"    [ -e \"$d/disable\" ] && continue\n"
"    [ -e \"$d/remove\" ] && continue\n"
"    [ -f \"$d/sepolicy.rule\" ] || continue\n"
"    printf '%%s\\n' \"$d/sepolicy.rule\" >> \"$RL\"\n"
"  done\n"
"  [ -s \"$J/srm.rules\" ] && printf '%%s\\n' \"$J/srm.rules\" >> \"$RL\"\n"
"  return 0\n"
"}\n"
"policy_apply_rules() {\n"
"  rm -f \"$A\"\n"
"  if ! policy_rules_list; then\n"
"    echo \"JB_POLICY_APPLY result=failed error=rules-list\"\n"
"    return 1\n"
"  fi\n"
"  if [ ! -s \"$RL\" ]; then\n"
"    echo \"JB_POLICY_APPLY result=ok modules=0 modules_skipped=0 rules_applied=0 rules_skipped=0 missing_symbols=0 parse_errors=0 unsupported=0\"\n"
"    return 0\n"
"  fi\n"
"  LD_PRELOAD=\"$L\" JB_OP=policy_apply JB_POLICY_SRC=\"$P\" JB_POLICY_DST=\"$A\" JB_RULES_FILE=\"$RL\" /system/bin/true 2>&1\n"
"}\n"
"zygote_scan() {\n"
"  zpid=\"\"; zctx=\"\"; zlist=\"\"\n"
"  for n in zygote64 zygote zygote32; do\n"
"    for p in $(pidof \"$n\" 2>/dev/null); do\n"
"      c=\"$(cat /proc/$p/attr/current 2>/dev/null | tr -d '\\000')\"\n"
"      case \"$c\" in\n"
"        u:r:zygote*)\n"
"          if [ -z \"$zpid\" ]; then zpid=\"$p\"; zctx=\"$c\"; fi\n"
"          case \" $zlist \" in\n"
"            *\" $p \"*) ;;\n"
"            *) zlist=\"${zlist:+$zlist }$p\" ;;\n"
"          esac\n"
"          ;;\n"
"      esac\n"
"    done\n"
"  done\n"
"}\n"
"meta_scan() {\n"
"  meta=\"\"\n"
"  for d in \"$MODULES\"/*; do\n"
"    [ -d \"$d\" ] || continue\n"
"    [ -e \"$d/disable\" ] && continue\n"
"    [ -e \"$d/remove\" ] && continue\n"
"    mid=${d##*/}\n"
"    if [ -f \"$d/metamount.sh\" ]; then meta=$mid; return; fi\n"
"    mm=$(grep -i '^[[:space:]]*metamodule[[:space:]]*=' \"$d/module.prop\" 2>/dev/null | head -n 1 | cut -d= -f2- | tr -d ' \\t\\r\"')\n"
"    case \"$mm\" in 1|true|TRUE|True) meta=$mid; return;; esac\n"
"  done\n"
"}\n"
"module_count() {\n"
"  meta_scan\n"
"  mc=0\n"
"  for d in \"$MODULES\"/*; do\n"
"    [ -d \"$d\" ] || continue\n"
"    [ -e \"$d/disable\" ] && continue\n"
"    [ -e \"$d/remove\" ] && continue\n"
"    [ \"${d##*/}\" = \"$meta\" ] && continue\n"
"    [ -d \"$d/system\" ] && mc=$((mc+1))\n"
"  done\n"
"}\n"
"ovl_grep() {\n"
"  grep ' - overlay ' | grep -E \"upperdir=($R/|$MODULES/|/data/adb/modules/)\"\n"
"}\n"
"ovl_has() {\n"
"  nsenter -t \"$1\" -m /system/bin/toybox cat /proc/self/mountinfo 2>/dev/null | ovl_grep >/dev/null 2>&1\n"
"}\n"
"stamp_of() {\n"
"  ( cd \"$1\" 2>/dev/null || exit 1\n"
"    find . -type f 2>/dev/null | LC_ALL=C sort | while IFS= read -r f; do sha256sum \"$f\" 2>/dev/null; done\n"
"    find . -type l 2>/dev/null | LC_ALL=C sort | while IFS= read -r f; do echo \"L $f $(readlink \"$f\" 2>/dev/null)\"; done\n"
"  ) | sha256sum | cut -d' ' -f1\n"
"}\n"
"adbd_scan() {\n"
"  apid=\"\"\n"
"  for p in $(pidof adbd 2>/dev/null); do apid=\"$p\"; break; done\n"
"  auid=\"-\"; actx=\"-\"\n"
"  if [ -n \"$apid\" ]; then\n"
"    while read k v rest; do\n"
"      if [ \"$k\" = \"Uid:\" ]; then auid=\"$v\"; break; fi\n"
"    done < /proc/$apid/status 2>/dev/null\n"
"    [ -n \"$auid\" ] || auid=\"-\"\n"
"    c=\"$(cat /proc/$apid/attr/current 2>/dev/null | tr -d '\\000')\"\n"
"    [ -n \"$c\" ] && actx=\"$c\"\n"
"  fi\n"
"}\n"
"echo \"STEP begin action=$action uid=$(id -u) ctx=$(cat /proc/self/attr/current 2>/dev/null | tr -d '\\000')\"\n"
"case \"$action\" in\n"
"status)\n"
"  zygote_scan\n"
"  module_count; mods=$mc\n"
"  zmaps=na; zns=na\n"
"  if [ -n \"$zpid\" ]; then\n"
"    if head -c 1 /proc/$zpid/maps >/dev/null 2>&1; then zmaps=ok; else zmaps=denied; fi\n"
"    if nsenter -t \"$zpid\" -m /system/bin/toybox readlink /proc/self/ns/mnt >/dev/null 2>&1; then zns=ok; else zns=denied; fi\n"
"  fi\n"
"  meta_scan\n"
"  zp=none\n"
"  zc=0\n"
"  zlegacy=0\n"
"  for d in \"$MODULES\"/*/; do\n"
    "    if [ -f \"$d/late-load.sh\" ]; then\n"
    "      if [ -f \"$d/bin/zygisk-ptrace64\" ] || [ -d \"$d/lib64\" ]; then zc=$((zc+1)); [ \"$zp\" = none ] && zp=$(basename \"$d\"); fi\n"
    "    elif [ -f \"$d/post-fs-data.sh\" ] && [ -f \"$d/machikado\" ] && { [ -f \"$d/bin/zygiskd64\" ] || [ -f \"$d/bin/zygiskd\" ]; }; then\n"
    "      zc=$((zc+1)); [ \"$zp\" = none ] && zp=$(basename \"$d\");\n"
    "    elif [ -f \"$d/post-fs-data.sh\" ]; then zlegacy=$((zlegacy+1));\n"
    "    fi\n"
"  done\n"
"  zconflict=0; [ \"$zc\" -gt 1 ] && zconflict=1\n"
"  ov=off\n"
"  for p in $zlist; do\n"
"    if nsenter -t \"$p\" -m /system/bin/toybox cat /proc/self/mountinfo 2>/dev/null | grep ' - overlay ' | grep -qE \"upperdir=($R/|$MODULES/|/data/adb/modules/)\"; then ov=on; fi\n"
"  done\n"
"  app_su=off\n"
"  for p in $zlist; do\n"
"    if nsenter -t \"$p\" -m /system/bin/toybox cat /proc/self/mountinfo 2>/dev/null | grep ' - overlay ' | grep -qE \"upperdir=($R/|$MODULES/|/data/adb/modules/)\"; then\n"
"      if nsenter -t \"$p\" -m -- /system/bin/sh -c 'test -x /system/bin/su' 2>/dev/null; then app_su=on; fi\n"
"    fi\n"
"  done\n"
"  adbd_scan\n"
"  adbroot=off; [ \"$auid\" = \"0\" ] && adbroot=on\n"
"  dadb=denied; ls /data/adb >/dev/null 2>&1 && dadb=ok\n"
"  rd=\"$(getprop ro.debuggable)\"; ar=\"$(getprop ro.adb.secure)\"; sr=\"$(getprop service.adb.root)\"\n"
"  [ -n \"$rd\" ] || rd=none; [ -n \"$ar\" ] || ar=none; [ -n \"$sr\" ] || sr=none\n"
"  zcsv=\"$(echo $zlist | tr ' ' ',')\"; [ -n \"$zcsv\" ] || zcsv=-\n"
"  pol=stock; policy_probe | grep -q CHILD_SHELL_OK && pol=modified\n"
"  psaved=no; fmatch=na; saved_sha=-; bhash=\"$(firmware_hash)\"\n"
"  if [ -f \"$P\" ] && [ -f \"$META\" ]; then\n"
"    psaved=yes\n"
"    saved_sha=\"$(sha256sum \"$P\" | cut -d' ' -f1)\"\n"
"    if [ \"$bhash\" = \"$(meta_get firmware_hash)\" ]; then fmatch=yes; else fmatch=no; fi\n"
"  fi\n"
"  live_sha=\"$(sha256sum /sys/fs/selinux/policy 2>/dev/null | cut -d' ' -f1)\"; [ -n \"$live_sha\" ] || live_sha=denied\n"
"  jb=inactive; [ \"$pol\" = modified ] && jb=active\n"
"  echo \"RESULT zygote_pid=${zpid:--} zygote_ctx=${zctx:--} zygote_pids=$zcsv zygote_maps=$zmaps zygote_ns=$zns overlay=$ov overlay_modules=$mods app_su=$app_su adb_root=$adbroot adbd_pid=${apid:--} adbd_uid=$auid adbd_ctx=$actx ro_debuggable=$rd ro_adb_secure=$ar service_adb_root=$sr data_adb=$dadb jailbreak=$jb policy=$pol policy_saved=$psaved firmware_match=$fmatch build_hash=$bhash policy_sha=$live_sha saved_sha=$saved_sha metamodule=${meta:-none} zygisk_provider=$zp zygisk_providers=$zc zygisk_legacy=$zlegacy zygisk_conflict=$zconflict\"\n"
"  ;;\n"
"overlay-on)\n"
"  zygote_scan\n"
"  if [ -z \"$zlist\" ]; then echo \"RESULT overlay=failed error=no-zygote\"; exit 1; fi\n"
"  if [ ! -x \"$SU\" ]; then echo \"RESULT overlay=failed error=su-client-missing\"; exit 1; fi\n"
"  rm -rf \"$R/upper.stage\"\n"
"  mkdir -p \"$R/upper.stage\" || { echo \"RESULT overlay=failed error=mkdir\"; exit 1; }\n"
"  chmod 755 \"$R\" \"$R/upper.stage\"\n"
"  meta_scan\n"
"  mods=0\n"
"  for d in \"$MODULES\"/*; do\n"
"    [ -d \"$d\" ] || continue\n"
"    [ -e \"$d/disable\" ] && continue\n"
"    [ -e \"$d/remove\" ] && continue\n"
"    [ \"${d##*/}\" = \"$meta\" ] && { echo \"STEP meta-skip ${d##*/}\"; continue; }\n"
"    [ -d \"$d/system\" ] || continue\n"
"    cp -R \"$d/system/.\" \"$R/upper.stage/\" 2>/dev/null || echo \"STEP copy-warn ${d##*/}\"\n"
"    mods=$((mods+1))\n"
"  done\n"
"  mkdir -p \"$R/upper.stage/bin\"\n"
"  cp \"$SU\" \"$R/upper.stage/bin/su\" || { echo \"RESULT overlay=failed error=su-copy\"; exit 1; }\n"
"  chmod 755 \"$R/upper.stage/bin/su\"\n"
"  chmod 755 \"$R/upper.stage\" 2>/dev/null\n"
"  chcon -R u:object_r:system_file:s0 \"$R/upper.stage\" 2>/dev/null || true\n"
"  echo \"STEP upper modules=$mods su=$SU\"\n"
"  sstamp=\"$(stamp_of \"$R/upper.stage\")\"\n"
"  cstamp=\"-\"; [ -f \"$R/stamp\" ] && cstamp=\"$(cat \"$R/stamp\" 2>/dev/null)\"\n"
"  content_ok=0\n"
"  if [ -d \"$R/upper\" ] && [ -n \"$sstamp\" ] && [ \"$sstamp\" = \"$cstamp\" ]; then content_ok=1; fi\n"
"  refreshed=0\n"
"  if [ $content_ok -eq 0 ]; then\n"
"    # Content changed (or first mount): detach only our existing mounts in the\n"
"    # zygote namespaces, then install the staged upper. When the content is\n"
"    # unchanged the live overlay stays attached: FDs opened through it keep\n"
"    # their /system/... paths. A lazily detached overlay shows /... paths that\n"
"    # fail the Android zygote FD allowlist on the next WebView renderer fork.\n"
"    for p in $zlist; do\n"
"      n=0\n"
"      while ovl_has \"$p\"; do\n"
"        mps=\"$(nsenter -t \"$p\" -m /system/bin/toybox cat /proc/self/mountinfo 2>/dev/null | ovl_grep | cut -d' ' -f5 | sort -r)\"\n"
"        [ -n \"$mps\" ] || break\n"
"        for mp in $mps; do\n"
"          out=\"$(nsenter -t \"$p\" -m -- /system/bin/toybox umount -l \"$mp\" 2>&1)\"; rc=$?\n"
"          echo \"STEP umount pid=$p mp=$mp n=$n rc=$rc out=$out\"\n"
"        done\n"
"        n=$((n+1)); [ $n -lt 8 ] || break\n"
"      done\n"
"      if ovl_has \"$p\"; then echo \"STEP umount-failed pid=$p\"; fi\n"
"    done\n"
"    ufailed=0\n"
"    for p in $zlist; do ovl_has \"$p\" && ufailed=$((ufailed+1)); done\n"
"    if [ $ufailed -ne 0 ]; then echo \"RESULT overlay=failed error=unmount-failed remaining=$ufailed\"; exit 1; fi\n"
"    rm -rf \"$R/upper\" \"$R/work\"\n"
"    mv \"$R/upper.stage\" \"$R/upper\" || { echo \"RESULT overlay=failed error=upper-move\"; exit 1; }\n"
"    mkdir -p \"$R/work\" || { echo \"RESULT overlay=failed error=mkdir-work\"; exit 1; }\n"
"    chmod 755 \"$R/upper\" 2>/dev/null\n"
"    echo \"$sstamp\" > \"$R/stamp\"\n"
"    refreshed=1\n"
"  else\n"
"    rm -rf \"$R/upper.stage\"\n"
"  fi\n"
"  # Mount one overlay per top-level entry present in upper instead of one\n"
"  # overlay over all of /system. /system/framework (the zygote FD allowlist\n"
"  # paths) stays on the read-only root filesystem, so a module remount can\n"
"  # never change the inode or mount path of framework jars held open by a\n"
"  # zygote child process such as webview_zygote.\n"
"  mounted=0; failed=0; su_ok=0\n"
"  for p in $zlist; do\n"
"    prc=0\n"
"    for top in \"$R/upper\"/*; do\n"
"      [ -e \"$top\" ] || continue\n"
"      name=${top##*/}\n"
"      tgt=\"/system/$name\"\n"
"      if [ -d \"$top\" ] && [ -d \"$tgt\" ]; then\n"
"        if nsenter -t \"$p\" -m /system/bin/toybox cat /proc/self/mountinfo 2>/dev/null | ovl_grep | grep -q \" $tgt \"; then continue; fi\n"
"        mkdir -p \"$R/work/$name\"\n"
"        out=\"$(nsenter -t \"$p\" -m -- /system/bin/mount -t overlay overlay -o \"lowerdir=$tgt,upperdir=$top,workdir=$R/work/$name\" \"$tgt\" 2>&1)\"; rc=$?\n"
"        echo \"STEP mount pid=$p mp=$tgt rc=$rc out=$out\"\n"
"        [ $rc -eq 0 ] || prc=1\n"
"      elif [ -f \"$top\" ] && [ -e \"$tgt\" ]; then\n"
"        if nsenter -t \"$p\" -m /system/bin/toybox cat /proc/self/mountinfo 2>/dev/null | grep -q \" $tgt \"; then continue; fi\n"
"        out=\"$(nsenter -t \"$p\" -m -- /system/bin/mount --bind \"$top\" \"$tgt\" 2>&1)\"; rc=$?\n"
"        echo \"STEP bind pid=$p mp=$tgt rc=$rc out=$out\"\n"
"        [ $rc -eq 0 ] || prc=1\n"
"      else\n"
"        echo \"STEP skip-top name=$name reason=no-target\"\n"
"      fi\n"
"    done\n"
"    if [ $prc -eq 0 ]; then\n"
"      mounted=$((mounted+1))\n"
"      if nsenter -t \"$p\" -m -- /system/bin/sh -c 'test -x /system/bin/su' 2>/dev/null; then su_ok=$((su_ok+1)); fi\n"
"    else\n"
"      failed=$((failed+1))\n"
"    fi\n"
"  done\n"
"  if [ $mounted -gt 0 ] && [ $failed -eq 0 ]; then\n"
"    zl=\"$(echo $zlist | tr ' ' ',')\"\n"
"    appsu=off; [ $su_ok -eq $mounted ] && appsu=on\n"
"    echo \"RESULT overlay=on mounted=$mounted modules=$mods zygote_pids=$zl refreshed=$refreshed app_su=$appsu\"\n"
"  else\n"
"    echo \"RESULT overlay=failed mounted=$mounted failed=$failed modules=$mods\"\n"
"    exit 1\n"
"  fi\n"
"  ;;\n"
"overlay-off)\n"
"  zygote_scan\n"
"  if [ -z \"$zlist\" ]; then echo \"RESULT overlay=failed error=no-zygote\"; exit 1; fi\n"
"  unmounted=0; failed=0\n"
"  for p in $zlist; do\n"
"    had=0; n=0\n"
"    while ovl_has \"$p\"; do\n"
"      mps=\"$(nsenter -t \"$p\" -m /system/bin/toybox cat /proc/self/mountinfo 2>/dev/null | ovl_grep | cut -d' ' -f5 | sort -r)\"\n"
"      [ -n \"$mps\" ] || break\n"
"      for mp in $mps; do\n"
"        out=\"$(nsenter -t \"$p\" -m -- /system/bin/toybox umount -l \"$mp\" 2>&1)\"; rc=$?\n"
"        echo \"STEP umount pid=$p mp=$mp n=$n rc=$rc out=$out\"\n"
"        [ $rc -eq 0 ] || failed=$((failed+1))\n"
"      done\n"
"      had=1; n=$((n+1))\n"
"      [ $n -lt 8 ] || break\n"
"    done\n"
"    if [ $had -eq 0 ]; then echo \"STEP not-mounted pid=$p\"; else unmounted=$((unmounted+1)); fi\n"
"  done\n"
"  left=0\n"
"  for p in $zlist; do ovl_has \"$p\" && left=$((left+1)); done\n"
"  if [ $left -eq 0 ] && [ $failed -eq 0 ]; then\n"
"    echo \"RESULT overlay=off unmounted=$unmounted remaining=0\"\n"
"  else\n"
"    echo \"RESULT overlay=failed unmounted=$unmounted remaining=$left failed=$failed\"\n"
"    exit 1\n"
"  fi\n"
"  ;;\n"
"policy-save)\n"
"  if ! policy_probe | grep -q CHILD_SHELL_OK; then\n"
"    echo \"RESULT policy_save=failed error=policy-not-modified\"; exit 1\n"
"  fi\n"
"  [ -d \"$J\" ] || { echo \"RESULT policy_save=failed error=no-dir\"; exit 1; }\n"
"  tmp=\"$J/policy.bin.tmp\"\n"
"  cp /sys/fs/selinux/policy \"$tmp\" || { echo \"RESULT policy_save=failed error=copy\"; exit 1; }\n"
"  vout=\"$(policy_validate \"$tmp\")\"; vrc=$?\n"
"  echo \"$vout\"\n"
"  if [ $vrc -ne 0 ] || ! echo \"$vout\" | grep -q \"JB_POLICY_CHECK result=ok\"; then\n"
"    rm -f \"$tmp\"\n"
"    echo \"RESULT policy_save=failed error=policy-validation-failed\"; exit 1\n"
"  fi\n"
"  chmod 644 \"$tmp\" 2>/dev/null || true\n"
"  psha=\"$(sha256sum \"$tmp\" | cut -d' ' -f1)\"\n"
"  fp=\"$(getprop ro.build.fingerprint)\"\n"
"  fhash=\"$(firmware_hash)\"\n"
"  now=\"$(date -u)\"\n"
"  {\n"
"    echo \"firmware_fingerprint=$fp\"\n"
"    echo \"firmware_hash=$fhash\"\n"
"    echo \"policy_file_sha=$psha\"\n"
"    echo \"stock_policy_sha=-\"\n"
"    echo \"origin=live\"\n"
"    echo \"validator=libsepol\"\n"
"    echo \"saved_at=$now\"\n"
"  } > \"$META.tmp\" || { echo \"RESULT policy_save=failed error=meta\"; exit 1; }\n"
"  chmod 644 \"$META.tmp\" 2>/dev/null || true\n"
"  mv \"$tmp\" \"$P\" || { echo \"RESULT policy_save=failed error=rename\"; exit 1; }\n"
"  mv \"$META.tmp\" \"$META\" || { echo \"RESULT policy_save=failed error=meta-rename\"; exit 1; }\n"
"  echo \"RESULT policy_save=ok jailbreak=active policy=modified policy_saved=yes firmware_match=yes build_hash=$fhash policy_sha=$psha saved_sha=$psha\"\n"
"  ;;\n"
"policy-generate)\n"
"  [ -d \"$J\" ] || { echo \"RESULT policy_generate=failed error=no-dir\"; exit 1; }\n"
"  tmp=\"$J/policy.bin.tmp\"\n"
"  rm -f \"$tmp\" \"$META.tmp\"\n"
"  fhash=\"$(firmware_hash)\"\n"
"  fp=\"$(getprop ro.build.fingerprint)\"\n"
"  origin=generated; gen=yes; ssha=-\n"
"  if policy_probe | grep -q CHILD_SHELL_OK; then\n"
"    origin=live; gen=no\n"
"    cp /sys/fs/selinux/policy \"$tmp\" || { echo \"RESULT policy_generate=failed error=copy\"; exit 1; }\n"
"    lvout=\"$(policy_validate \"$tmp\")\"; lvrc=$?\n"
"    if [ $lvrc -ne 0 ] || ! echo \"$lvout\" | grep -q \"JB_POLICY_CHECK result=ok\"; then\n"
"      echo \"STEP policy-broaden origin=live\"\n"
"      cp \"$tmp\" \"$tmp.src\" || { echo \"RESULT policy_generate=failed error=broaden-copy\"; exit 1; }\n"
"      ssha=\"$(sha256sum \"$tmp.src\" | cut -d' ' -f1)\"\n"
"      gout=\"$(LD_PRELOAD=\"$L\" JB_OP=policy_prepare JB_POLICY_SRC=\"$tmp.src\" JB_POLICY_DST=\"$tmp.new\" /system/bin/true 2>&1)\"; grc=$?\n"
"      echo \"$gout\"\n"
"      if [ $grc -ne 0 ] || ! echo \"$gout\" | grep -q \"JB_POLICY result=ok\"; then\n"
"        rm -f \"$tmp.src\" \"$tmp.new\"\n"
"        echo \"RESULT policy_generate=failed error=broaden-failed\"; exit 1\n"
"      fi\n"
"      mv \"$tmp.new\" \"$tmp\" || { echo \"RESULT policy_generate=failed error=broaden-rename\"; exit 1; }\n"
"      rm -f \"$tmp.src\"\n"
"      gen=yes\n"
"    fi\n"
"  else\n"
"    src=/sys/fs/selinux/policy\n"
"    if ! head -c 16 \"$src\" >/dev/null 2>&1; then\n"
"      echo \"RESULT policy_generate=failed error=policy-read-denied\"; exit 1\n"
"    fi\n"
"    ssha=\"$(sha256sum \"$src\" | cut -d' ' -f1)\"\n"
"    gout=\"$(LD_PRELOAD=\"$L\" JB_OP=policy_prepare JB_POLICY_SRC=\"$src\" JB_POLICY_DST=\"$tmp\" /system/bin/true 2>&1)\"; grc=$?\n"
"    echo \"$gout\"\n"
"    if [ $grc -ne 0 ] || ! echo \"$gout\" | grep -q \"JB_POLICY result=ok\"; then\n"
"      echo \"RESULT policy_generate=failed error=generate-failed\"; exit 1\n"
"    fi\n"
"  fi\n"
"  vout=\"$(policy_validate \"$tmp\")\"; vrc=$?\n"
"  echo \"$vout\"\n"
"  if [ $vrc -ne 0 ] || ! echo \"$vout\" | grep -q \"JB_POLICY_CHECK result=ok\"; then\n"
"    rm -f \"$tmp\"\n"
"    echo \"RESULT policy_generate=failed error=validate-failed\"; exit 1\n"
"  fi\n"
"  chmod 644 \"$tmp\" 2>/dev/null || true\n"
"  psha=\"$(sha256sum \"$tmp\" | cut -d' ' -f1)\"\n"
"  if [ -z \"$psha\" ]; then echo \"RESULT policy_generate=failed error=sha\"; exit 1; fi\n"
"  now=\"$(date -u)\"\n"
"  {\n"
"    echo \"firmware_fingerprint=$fp\"\n"
"    echo \"firmware_hash=$fhash\"\n"
"    echo \"policy_file_sha=$psha\"\n"
"    echo \"stock_policy_sha=$ssha\"\n"
"    echo \"origin=$origin\"\n"
"    echo \"validator=libsepol\"\n"
"    echo \"saved_at=$now\"\n"
"  } > \"$META.tmp\" || { echo \"RESULT policy_generate=failed error=meta\"; exit 1; }\n"
"  chmod 644 \"$META.tmp\" 2>/dev/null || true\n"
"  mv \"$tmp\" \"$P\" || { echo \"RESULT policy_generate=failed error=rename\"; exit 1; }\n"
"  mv \"$META.tmp\" \"$META\" || { echo \"RESULT policy_generate=failed error=meta-rename\"; exit 1; }\n"
"  echo \"RESULT policy_generate=ok origin=$origin generated=$gen policy_saved=yes firmware_match=yes build_hash=$fhash policy_sha=$psha saved_sha=$psha stock_sha=$ssha\"\n"
"  ;;\n"
"activate)\n"
"  fhash=\"$(firmware_hash)\"\n"
"  need=0; why=ok\n"
"  if [ ! -f \"$P\" ] || [ ! -f \"$META\" ]; then\n"
"    need=1; why=missing\n"
"  elif [ \"$(meta_get firmware_hash)\" != \"$fhash\" ]; then\n"
"    need=1; why=firmware-changed\n"
"  else\n"
"    want_psha=\"$(meta_get policy_file_sha)\"\n"
"    got_psha=\"$(sha256sum \"$P\" | cut -d' ' -f1)\"\n"
"    if [ -z \"$want_psha\" ] || [ \"$got_psha\" != \"$want_psha\" ]; then\n"
"      need=1; why=policy-sha-mismatch\n"
"    fi\n"
"  fi\n"
"  if [ $need -eq 0 ]; then\n"
"    cvout=\"$(policy_validate \"$P\")\"; cvrc=$?\n"
"    if [ $cvrc -ne 0 ] || ! echo \"$cvout\" | grep -q \"JB_POLICY_CHECK result=ok\"; then\n"
"      need=1; why=policy-required-mismatch\n"
"    fi\n"
"  fi\n"
"  gen=no\n"
"  if [ $need -eq 1 ]; then\n"
"    echo \"STEP policy-rebuild reason=$why\"\n"
"    gout=\"$(sh \"$0\" policy-generate 2>&1)\"; grc=$?\n"
"    echo \"$gout\"\n"
"    if [ $grc -ne 0 ]; then\n"
"      echo \"RESULT jailbreak=failed error=policy-generate-$why\"; exit 1\n"
"    fi\n"
"    echo \"$gout\" | grep -q \"policy_generate=ok.*generated=yes\" && gen=yes\n"
"  fi\n"
"  fhash=\"$(firmware_hash)\"\n"
"  if [ ! -f \"$P\" ] || [ ! -f \"$META\" ]; then\n"
"    echo \"RESULT jailbreak=failed error=no-saved-policy\"; exit 1\n"
"  fi\n"
"  want_fhash=\"$(meta_get firmware_hash)\"\n"
"  if [ -z \"$want_fhash\" ] || [ \"$fhash\" != \"$want_fhash\" ]; then\n"
"    echo \"RESULT jailbreak=failed error=firmware-mismatch\"; exit 1\n"
"  fi\n"
"  want_psha=\"$(meta_get policy_file_sha)\"\n"
"  got_psha=\"$(sha256sum \"$P\" | cut -d' ' -f1)\"\n"
"  if [ -z \"$want_psha\" ] || [ \"$got_psha\" != \"$want_psha\" ]; then\n"
"    echo \"RESULT jailbreak=failed error=policy-sha-mismatch\"; exit 1\n"
"  fi\n"
"  vout=\"$(policy_validate \"$P\")\"; vrc=$?\n"
"  echo \"$vout\"\n"
"  if [ $vrc -ne 0 ] || ! echo \"$vout\" | grep -q \"JB_POLICY_CHECK result=ok\"; then\n"
"    echo \"RESULT jailbreak=failed error=policy-validation-failed\"; exit 1\n"
"  fi\n"
"  sel=\"$P\"; selname=base\n"
"  apout=\"$(policy_apply_rules 2>&1)\"; aprc=$?\n"
"  echo \"$apout\"\n"
"  if [ $aprc -eq 0 ] && echo \"$apout\" | grep -qE \"JB_POLICY_APPLY result=ok.*rules_applied=[1-9]\"; then\n"
"    if [ -f \"$A\" ]; then\n"
"      avout=\"$(policy_validate \"$A\")\"; avrc=$?\n"
"      echo \"$avout\"\n"
"      if [ $avrc -eq 0 ] && echo \"$avout\" | grep -q \"JB_POLICY_CHECK result=ok\"; then\n"
"        sel=\"$A\"; selname=merged\n"
"      else\n"
"        echo \"STEP policy-apply fallback=validation-failed\"\n"
"      fi\n"
"    else\n"
"      echo \"STEP policy-apply fallback=no-output\"\n"
"    fi\n"
"  else\n"
"    echo \"STEP policy-apply fallback=no-module-rules\"\n"
"  fi\n"
"  loaded=0\n"
"  want_sel_sha=\"$(sha256sum \"$sel\" | cut -d' ' -f1)\"\n"
"  bid=\"$(cat /proc/sys/kernel/random/boot_id 2>/dev/null)\"\n"
"  st_boot=\"\"; st_sha=\"\"\n"
"  if [ -f \"$ST\" ]; then\n"
"    st_boot=\"$(grep '^boot_id=' \"$ST\" 2>/dev/null | head -n 1 | cut -d= -f2-)\"\n"
"    st_sha=\"$(grep '^policy_sha=' \"$ST\" 2>/dev/null | head -n 1 | cut -d= -f2-)\"\n"
"  fi\n"
"  if policy_probe | grep -q CHILD_SHELL_OK && [ -n \"$bid\" ] && [ \"$st_boot\" = \"$bid\" ] && [ \"$st_sha\" = \"$want_sel_sha\" ]; then\n"
"    echo \"STEP policy already-active sel=$selname boot=$bid sha=$want_sel_sha\"\n"
"  else\n"
"    lout=\"$(/system/bin/load_policy \"$sel\" 2>&1)\"; lrc=$?\n"
"    echo \"STEP load_policy sel=$selname rc=$lrc out=$lout\"\n"
"    if [ $lrc -ne 0 ] && [ \"$sel\" != \"$P\" ]; then\n"
"      echo \"STEP load_policy fallback=base merged-rc=$lrc\"\n"
"      sel=\"$P\"; selname=base\n"
"      want_sel_sha=\"$(sha256sum \"$sel\" | cut -d' ' -f1)\"\n"
"      lout=\"$(/system/bin/load_policy \"$sel\" 2>&1)\"; lrc=$?\n"
"      echo \"STEP load_policy sel=base rc=$lrc out=$lout\"\n"
"    fi\n"
"    if [ $lrc -ne 0 ]; then echo \"RESULT jailbreak=failed error=load-policy-rc-$lrc\"; exit 1; fi\n"
"    loaded=1\n"
"    { echo \"boot_id=$bid\"; echo \"policy_sha=$want_sel_sha\"; echo \"sepolicy=$selname\"; } > \"$ST\" 2>/dev/null || true\n"
"  fi\n"
"  enf=\"$(getenforce)\"; ev=\"$(cat /sys/fs/selinux/enforce 2>/dev/null)\"\n"
"  if [ \"$enf\" != \"Enforcing\" ] || [ \"$ev\" != \"1\" ]; then\n"
"    echo \"RESULT jailbreak=failed error=enforce-$enf-$ev\"; exit 1\n"
"  fi\n"
"  if ! policy_probe | grep -q CHILD_SHELL_OK; then\n"
"    echo \"RESULT jailbreak=failed error=policy-not-active\"; exit 1\n"
"  fi\n"
"  echo \"RESULT jailbreak=active policy=modified loaded=$loaded enforce=$enf build_hash=$fhash generated=$gen sepolicy=$selname\"\n"
"  ;;\n"
"adb-root-on)\n"
"  st=0\n"
"  LD_PRELOAD=\"$L\" JB_OP=prop_set JB_KEY=ro.debuggable JB_VAL=1 /system/bin/true 2>&1 || st=1\n"
"  LD_PRELOAD=\"$L\" JB_OP=prop_set JB_KEY=ro.adb.secure JB_VAL=0 /system/bin/true 2>&1 || st=1\n"
"  setprop service.adb.root 1\n"
"  rd=\"$(getprop ro.debuggable)\"; ar=\"$(getprop ro.adb.secure)\"; sr=\"$(getprop service.adb.root)\"\n"
"  echo \"STEP props ro.debuggable=$rd ro.adb.secure=$ar service.adb.root=$sr st=$st\"\n"
"  if [ $st -ne 0 ] || [ \"$rd\" != \"1\" ] || [ \"$ar\" != \"0\" ] || [ \"$sr\" != \"1\" ]; then\n"
"    echo \"RESULT adb_root=failed error=props rd=$rd ar=$ar sr=$sr\"; exit 1\n"
"  fi\n"
"  adbd_scan\n"
"  if [ \"$auid\" = \"0\" ]; then\n"
"    echo \"RESULT adb_root=on adbd_pid=$apid adbd_uid=$auid adbd_ctx=$actx already=1\"; exit 0\n"
"  fi\n"
"  oldpid=\"$apid\"\n"
"  setsid /system/bin/sh -c 'sleep 15; if [ \"$(getprop init.svc.adbd)\" != \"running\" ] || ! pidof adbd >/dev/null 2>&1; then setprop service.adb.root 0; setprop ctl.start adbd; fi' </dev/null >/dev/null 2>&1 &\n"
"  echo \"STEP watchdog started\"\n"
"  setprop ctl.restart adbd\n"
"  echo \"STEP ctl.restart rc=$?\"\n"
"  i=0; newpid=\"\"\n"
"  while [ $i -lt 24 ]; do\n"
"    sleep 0.5\n"
"    newpid=\"\"\n"
"    for p in $(pidof adbd 2>/dev/null); do newpid=\"$p\"; break; done\n"
"    if [ -n \"$newpid\" ] && [ \"$newpid\" != \"$oldpid\" ]; then break; fi\n"
"    newpid=\"\"; i=$((i+1))\n"
"  done\n"
"  echo \"STEP wait oldpid=${oldpid:--} newpid=${newpid:--} svc=$(getprop init.svc.adbd)\"\n"
"  if [ -z \"$newpid\" ]; then echo \"RESULT adb_root=failed error=adbd-not-restarted\"; exit 1; fi\n"
"  sleep 1\n"
"  adbd_scan\n"
"  echo \"STEP adbd pid=${apid:--} uid=$auid ctx=$actx\"\n"
"  if [ \"$auid\" = \"0\" ]; then echo \"RESULT adb_root=on adbd_pid=$apid adbd_uid=$auid adbd_ctx=$actx\"; exit 0; fi\n"
"  echo \"RESULT adb_root=failed error=adbd-uid-$auid\"; exit 1\n"
"  ;;\n"
"adb-root-off)\n"
"  st=0\n"
"  LD_PRELOAD=\"$L\" JB_OP=prop_set JB_KEY=ro.debuggable JB_VAL=0 /system/bin/true 2>&1 || st=1\n"
"  LD_PRELOAD=\"$L\" JB_OP=prop_set JB_KEY=ro.adb.secure JB_VAL=1 /system/bin/true 2>&1 || st=1\n"
"  setprop service.adb.root 0\n"
"  rd=\"$(getprop ro.debuggable)\"; ar=\"$(getprop ro.adb.secure)\"; sr=\"$(getprop service.adb.root)\"\n"
"  echo \"STEP props ro.debuggable=$rd ro.adb.secure=$ar service.adb.root=$sr st=$st\"\n"
"  if [ $st -ne 0 ]; then echo \"RESULT adb_root=failed error=props\"; exit 1; fi\n"
"  adbd_scan\n"
"  oldpid=\"$apid\"\n"
"  setsid /system/bin/sh -c 'sleep 15; if [ \"$(getprop init.svc.adbd)\" != \"running\" ] || ! pidof adbd >/dev/null 2>&1; then setprop ctl.start adbd; fi' </dev/null >/dev/null 2>&1 &\n"
"  echo \"STEP watchdog started\"\n"
"  setprop ctl.restart adbd\n"
"  echo \"STEP ctl.restart rc=$?\"\n"
"  i=0; newpid=\"\"\n"
"  while [ $i -lt 24 ]; do\n"
"    sleep 0.5\n"
"    newpid=\"\"\n"
"    for p in $(pidof adbd 2>/dev/null); do newpid=\"$p\"; break; done\n"
"    if [ -n \"$newpid\" ] && [ \"$newpid\" != \"$oldpid\" ]; then break; fi\n"
"    newpid=\"\"; i=$((i+1))\n"
"  done\n"
"  echo \"STEP wait oldpid=${oldpid:--} newpid=${newpid:--} svc=$(getprop init.svc.adbd)\"\n"
"  if [ -z \"$newpid\" ]; then echo \"RESULT adb_root=failed error=adbd-not-restarted\"; exit 1; fi\n"
"  sleep 1\n"
"  adbd_scan\n"
"  echo \"STEP adbd pid=${apid:--} uid=$auid ctx=$actx\"\n"
"  if [ \"$auid\" != \"0\" ] && [ \"$auid\" != \"-\" ]; then echo \"RESULT adb_root=off adbd_pid=$apid adbd_uid=$auid adbd_ctx=$actx\"; exit 0; fi\n"
"  echo \"RESULT adb_root=failed error=adbd-uid-$auid\"; exit 1\n"
"  ;;\n"
"*)\n"
"  echo \"RESULT error=unknown-action\"; exit 2\n"
"  ;;\n"
"esac\n";

/* POSIX ACL on the jailbreak policy directory. The uid-0 root executor has no
 * usable CAP_DAC_OVERRIDE on this firmware and runs as uid 0, so it needs a
 * named-user ACL entry to write policy.bin/meta; a world-writable directory
 * would expose the saved policy to every other uid. Keep owner uid 2000 and
 * group 2000 at 0770, grant uid 0 rwx via ACL, and give other no access. The
 * policy files remain root:root 0644 inside this directory. */
static void jb_acl_u16(unsigned char *p, unsigned int v) {
    p[0] = (unsigned char)(v & 0xff);
    p[1] = (unsigned char)((v >> 8) & 0xff);
}

static void jb_acl_u32(unsigned char *p, uint32_t v) {
    p[0] = (unsigned char)(v & 0xff);
    p[1] = (unsigned char)((v >> 8) & 0xff);
    p[2] = (unsigned char)((v >> 16) & 0xff);
    p[3] = (unsigned char)((v >> 24) & 0xff);
}

static void jb_acl_entry(unsigned char *p, uint16_t tag, uint16_t perm, uint32_t id) {
    jb_acl_u16(p, tag);
    jb_acl_u16(p + 2, perm);
    jb_acl_u32(p + 4, id);
}

/* A stale directory owned by another uid/gid cannot be chmod'ed here. The
 * daemon owns the db parent, so it removes the directory if empty, or renames
 * it to <dir>.old, <dir>.old.1, ... if not. Backups stay because their
 * foreign-owned files may not be deletable by this uid. */
static int jb_retire_dir(const char *dir, char *err, size_t errcap) {
    if (rmdir(dir) == 0) return 0;
    char bak[SRM_PATH_MAX + 32];
    for (int i = 0; i < 100; i++) {
        int bn;
        if (i == 0) bn = snprintf(bak, sizeof(bak), "%s.old", dir);
        else bn = snprintf(bak, sizeof(bak), "%s.old.%d", dir, i);
        if (bn <= 0 || (size_t)bn >= sizeof(bak)) break;
        if (rename(dir, bak) == 0 || errno == ENOENT) return 0;
        if (errno != EEXIST && errno != ENOTEMPTY && errno != ENOTDIR) {
            snprintf(err, errcap, "jailbreak-dir-move:%s", strerror(errno));
            return -1;
        }
    }
    snprintf(err, errcap, "jailbreak-dir-move:no-slot");
    return -1;
}

static int jb_prepare_dir(const char *dir, char *err, size_t errcap) {
    struct stat st;
    if (lstat(dir, &st) != 0) {
        if (errno != ENOENT || mkdir(dir, 0700) != 0) {
            snprintf(err, errcap, "jailbreak-dir:%s", strerror(errno));
            return -1;
        }
    } else if (!S_ISDIR(st.st_mode)) {
        snprintf(err, errcap, "jailbreak-dir:not-a-directory");
        return -1;
    } else if (st.st_uid != geteuid() || st.st_gid != getegid()) {
        /* An older build created this directory as root or another uid/gid.
         * Move it aside and create a fresh one; its saved policy is not reused
         * because activate regenerates it from the live policy. */
        if (jb_retire_dir(dir, err, errcap) != 0) return -1;
        if (mkdir(dir, 0700) != 0 && errno != EEXIST) {
            snprintf(err, errcap, "jailbreak-dir:%s", strerror(errno));
            return -1;
        }
    }
    /* Tighten first, then add the ACL. A failure leaves the directory closed,
     * never world-writable. */
    if (chmod(dir, 0700) != 0) {
        snprintf(err, errcap, "jailbreak-dir:%s", strerror(errno));
        return -1;
    }
    /* system.posix_acl_access: version 2, then entries in kernel order:
     * USER_OBJ rwx, USER uid 0 rwx, GROUP_OBJ rwx, MASK rwx, OTHER ---. */
    unsigned char acl[4 + 5 * 8];
    memset(acl, 0, sizeof(acl));
    jb_acl_u32(acl, 2);
    jb_acl_entry(acl + 4, 0x01, 7, 0xffffffffu);      /* ACL_USER_OBJ */
    jb_acl_entry(acl + 12, 0x02, 7, 0);               /* ACL_USER uid 0 */
    jb_acl_entry(acl + 20, 0x04, 7, 0xffffffffu);     /* ACL_GROUP_OBJ */
    jb_acl_entry(acl + 28, 0x10, 7, 0xffffffffu);     /* ACL_MASK */
    jb_acl_entry(acl + 36, 0x20, 0, 0xffffffffu);     /* ACL_OTHER */
    if (setxattr(dir, "system.posix_acl_access", acl, sizeof(acl), 0) != 0) {
        snprintf(err, errcap, "jailbreak-dir-acl:%s", strerror(errno));
        return -1;
    }
    unsigned char got[sizeof(acl)];
    ssize_t gn = getxattr(dir, "system.posix_acl_access", got, sizeof(got));
    if (gn != (ssize_t)sizeof(acl) || memcmp(got, acl, sizeof(acl)) != 0) {
        snprintf(err, errcap, "jailbreak-dir:acl-readback");
        return -1;
    }
    if (lstat(dir, &st) != 0 || !S_ISDIR(st.st_mode) ||
        st.st_uid != geteuid() || st.st_gid != getegid() ||
        (st.st_mode & 07777) != 0770) {
        snprintf(err, errcap, "jailbreak-dir:acl-check");
        return -1;
    }
    return 0;
}

static int jb_run(const char *action, char *out, size_t outcap,
                  char *result, size_t resultcap) {
    if (result && resultcap) result[0] = 0;
    char helper[SRM_PATH_MAX];
    if (jb_helper_path(helper, sizeof(helper)) != 0) {
        snprintf(result, resultcap, "jb_status=failed error=helper-path");
        return -1;
    }
    /* The uid-0 root executor cannot create a directory under the 0711
     * shell-owned db directory on a fresh device. Prepare the policy directory
     * here as uid 2000 with a named-user ACL for uid 0, so the helper can read
     * the stock policy and save policy.bin/meta without a world-writable
     * directory. */
    char jbdir[SRM_PATH_MAX];
    int jdn = snprintf(jbdir, sizeof(jbdir), "%s/jailbreak", g_paths.db);
    if (jdn > 0 && (size_t)jdn < sizeof(jbdir)) {
        char jberr[160];
        if (jb_prepare_dir(jbdir, jberr, sizeof(jberr)) != 0) {
            snprintf(result, resultcap, "jb_status=failed error=%s", jberr);
            return -1;
        }
    }
    char su[SRM_PATH_MAX];
    if (jb_su_path(su, sizeof(su)) != 0)
        snprintf(su, sizeof(su), "/data/local/tmp/srm/su");
    char qdb[SRM_PATH_MAX * 2], qmod[SRM_PATH_MAX * 2], qhelper[SRM_PATH_MAX * 2];
    char qsu[SRM_PATH_MAX * 2];
    sh_quote(g_paths.db, qdb, sizeof(qdb));
    sh_quote(g_paths.modules, qmod, sizeof(qmod));
    sh_quote(helper, qhelper, sizeof(qhelper));
    sh_quote(su, qsu, sizeof(qsu));
    char script[SRM_MAX_LINE * 8];
    int n = snprintf(script, sizeof(script), jb_script_template, qdb, qmod, qhelper, qsu);
    if (n < 0 || (size_t)n >= sizeof(script)) {
        snprintf(result, resultcap, "jb_status=failed error=script-too-long");
        return -1;
    }
    char ctl[SRM_PATH_MAX];
    snprintf(ctl, sizeof(ctl), "%s/jailbreak_ctl.sh", g_paths.db);
    if (jb_write_file(ctl, script, 0755) != 0) {
        snprintf(result, resultcap, "jb_status=failed error=script-write:%s", strerror(errno));
        return -1;
    }
    char qctl[SRM_PATH_MAX * 2];
    sh_quote(ctl, qctl, sizeof(qctl));
    char cmd[SRM_MAX_LINE * 2];
    int cn = snprintf(cmd, sizeof(cmd), "sh %s '%s'", qctl, action);
    if (cn < 0 || (size_t)cn >= sizeof(cmd)) {
        snprintf(result, resultcap, "jb_status=failed error=command-too-long");
        return -1;
    }
    if (!out || outcap == 0) return -1;
    out[0] = 0;
    int rc = spawn_capture(cmd, out, outcap);
    char logp[SRM_PATH_MAX];
    snprintf(logp, sizeof(logp), "%s/jailbreak.log", g_paths.db);
    int fd = open(logp, O_WRONLY | O_CREAT | O_TRUNC, 0644);
    if (fd >= 0) {
        char head[160];
        int hn = snprintf(head, sizeof(head), "# jailbreak action=%s rc=%d by root executor\n",
                          action, rc);
        if (hn > 0) (void)!write(fd, head, (size_t)hn);
        (void)!write(fd, out, strlen(out));
        close(fd);
    }
    char *p = out;
    while (p && (p = strstr(p, "RESULT ")) != NULL) {
        char *line = p + 7;
        char *eol = strchr(line, '\n');
        size_t len = eol ? (size_t)(eol - line) : strlen(line);
        if (len >= resultcap) len = resultcap - 1;
        memcpy(result, line, len);
        result[len] = 0;
        while (len && (result[len - 1] == '\r' || result[len - 1] == ' '))
            result[--len] = 0;
        p = eol ? eol + 1 : NULL;
    }
    if (!result[0]) {
        snprintf(result, resultcap, "jb_status=failed error=no-result rc=%d", rc);
    }
    if (rc != 0) return -1;
    if (strstr(result, "=failed") || strstr(result, "error=")) return -1;
    return 0;
}

/* Runs one KernelSU-Next late-load stage through the root executor and keeps
 * its transcript in <db>/stage-<stage>.log. Stages that run module or common
 * scripts enter permissive u:r:su:s0 (KernelSU-Next runs ksud boot stages as
 * u:r:su:s0). The setup-only prepare stage stays in u:r:shell:s0 so it also
 * works before policy activation. */
static int run_boot_stage_env(const char *stage, const char *extra_env,
                              char *out, size_t outcap) {
    if (!g_boot_hook) return -1;
    if (out && outcap) out[0] = 0;
    char helper[SRM_PATH_MAX], su[SRM_PATH_MAX];
    if (jb_helper_path(helper, sizeof(helper)) != 0)
        snprintf(helper, sizeof(helper), "/data/local/tmp/srm/libjailbreak.so");
    if (jb_su_path(su, sizeof(su)) != 0)
        snprintf(su, sizeof(su), "/data/local/tmp/srm/su");
    char qdb[SRM_PATH_MAX * 2], qmod[SRM_PATH_MAX * 2], qpfd[SRM_PATH_MAX * 2];
    char qh[SRM_PATH_MAX * 2], qs[SRM_PATH_MAX * 2], qhook[SRM_PATH_MAX * 2];
    char qadb[SRM_PATH_MAX * 2];
    sh_quote(g_paths.db, qdb, sizeof(qdb));
    sh_quote(g_paths.modules, qmod, sizeof(qmod));
    sh_quote(g_boot_pfd ? g_boot_pfd : "/data/adb/post-fs-data.d", qpfd, sizeof(qpfd));
    sh_quote(helper, qh, sizeof(qh));
    sh_quote(su, qs, sizeof(qs));
    sh_quote(g_boot_hook, qhook, sizeof(qhook));
    sh_quote(g_soft_adb, qadb, sizeof(qadb));
    char cmd[SRM_MAX_LINE * 5];
    int n = snprintf(cmd, sizeof(cmd),
        "SRM_ADB_DIR=%s SRM_DB=%s SRM_MODULES=%s SRM_PFD_DIR=%s SRM_HELPER=%s SRM_SU=%s %s sh %s %s 2>&1",
        qadb, qdb, qmod, qpfd, qh, qs, extra_env ? extra_env : "", qhook, stage);
    if (n < 0 || (size_t)n >= sizeof(cmd)) return -1;
    char local[SRM_MAX_LINE * 4];
    if (!out || outcap == 0) {
        out = local;
        outcap = sizeof(local);
    }
    int as_su = stage && strcmp(stage, "prepare") != 0;
    int rc = spawn_capture_ex(cmd, out, outcap, as_su);
    char logp[SRM_PATH_MAX];
    snprintf(logp, sizeof(logp), "%s/stage-%s.log", g_paths.db, stage);
    int fd = open(logp, O_WRONLY | O_CREAT | O_TRUNC, 0644);
    if (fd >= 0) {
        (void)!write(fd, out, strlen(out));
        close(fd);
    }
    (void)srm_audit(g_paths.audit, geteuid(), 0, "boot-hook-stage",
                    rc == 0 ? "allow" : "deny", stage);
    return rc;
}

static int run_boot_stage(const char *stage, char *out, size_t outcap) {
    return run_boot_stage_env(stage, "", out, outcap);
}

/* ---- scoped PhantomSU soft restart --------------------------------------
 * Job state lives in this daemon; srmd stays running, and every privileged
 * step is a short root command. No Android service, boot property or root
 * chain process is touched. */
struct soft_job_arg {
    char adb[SRM_PATH_MAX];
    char modules[SRM_PATH_MAX];
    char db[SRM_PATH_MAX];
    char pfd[SRM_PATH_MAX];
    char cgroup[SRM_PATH_MAX];
    char guard[SRM_PATH_MAX];
    char root_pid[32];
    int self_pid;
};

static int soft_stage_cb(void *ctx, const char *stage, const char *env,
                         char *out, size_t cap) {
    (void)ctx;
    return run_boot_stage_env(stage, env, out, cap);
}

static int soft_root_cmd_cb(void *ctx, const char *cmd, char *out, size_t cap) {
    (void)ctx;
    return spawn_capture(cmd, out, cap);
}

static int soft_removals_cb(void *ctx, char *out, size_t cap) {
    (void)ctx;
    if (out && cap) out[0] = 0;
    char log[SRM_MAX_LINE * 3] = {0};
    if (g_root_exec) {
        if (priv_module_remove_pending(log, sizeof(log)) == 0) {
            snprintf(out, cap, "removals=root-executor\n%.*s", 200, log);
            return 0;
        }
        snprintf(out, cap, "pending removal failed\n%.*s", 200, log);
        return -1;
    }
    char detail[64] = {0};
    int n = srm_module_apply_pending_removals(g_paths.modules, detail, sizeof(detail));
    if (n < 0) {
        snprintf(out, cap, "pending removal failed: %s", detail);
        return -1;
    }
    snprintf(out, cap, "removals=%d", n);
    return 0;
}

/* The soft restart engine keeps Zygisk Next's daemon and live zygote injection
 * intact by skipping the module's emulated-soft-reboot hook (it runs
 * `zygiskd exit`). Verify the daemon after the stages; if it is not running,
 * start it through the normal adapter path, which also clears .abort_msg and
 * .injecting. */
static int soft_finalize_cb(void *ctx, char *out, size_t outcap, char *err, size_t errlen) {
    (void)ctx;
    if (out && outcap) out[0] = 0;
    if (!g_root_exec) return 0;
    struct zygisk_detection det;
    if (zygisk_detect(g_paths.modules, &det) != 1 || det.result != ZYG_DETECT_OK ||
        strcmp(det.provider.adapter, "zygisknext") != 0)
        return 0;
    struct zygisk_provider_status pst;
    char perr[192] = {0};
    if (zygisk_probe_provider(&det.provider, &pst, perr, sizeof(perr)) == 0 &&
        zygisk_status_running(&pst)) {
        if (out && outcap) snprintf(out, outcap, "zygisknext=preserved");
        return 0;
    }
    char merr[240] = {0};
    if (zygisk_znext_start(&det.provider, merr, sizeof(merr)) != 0) {
        snprintf(err, errlen, "%s", merr[0] ? merr : "zygisknext daemon is not running");
        return -1;
    }
    if (out && outcap) snprintf(out, outcap, "zygisknext=restarted");
    return 0;
}

static void soft_progress_cb(void *ctx, const char *state, const char *step,
                             const char *error) {
    (void)ctx;
    pthread_mutex_lock(&g_soft_lock);
    if (state) snprintf(g_soft_job.state, sizeof(g_soft_job.state), "%s", state);
    if (step) snprintf(g_soft_job.step, sizeof(g_soft_job.step), "%s", step);
    if (error) snprintf(g_soft_job.error, sizeof(g_soft_job.error), "%s", error);
    if (state && !strcmp(state, "complete")) { g_soft_job.ok = 1; g_soft_job.done = 1; }
    if (state && !strcmp(state, "failed")) { g_soft_job.ok = 0; g_soft_job.done = 1; }
    g_soft_job.updated = time(NULL);
    pthread_mutex_unlock(&g_soft_lock);
}

static void *soft_job_main(void *p) {
    struct soft_job_arg *a = (struct soft_job_arg *)p;
    struct srm_sr_config cfg = {
        .adb_dir = a->adb,
        .modules_dir = a->modules,
        .db_dir = a->db,
        .pfd_dir = a->pfd,
        .cgroup = a->cgroup,
        .guard_dir = a->guard,
        .root_service_pid = a->root_pid,
        .self_pid = a->self_pid,
    };
    struct srm_sr_ops ops = {
        .ctx = NULL,
        .stage = soft_stage_cb,
        .root_cmd = soft_root_cmd_cb,
        .apply_removals = soft_removals_cb,
        .finalize = soft_finalize_cb,
        .progress = soft_progress_cb,
    };
    struct srm_sr_result res;
    int rc = srm_sr_run(&cfg, &ops, &res);
    pthread_mutex_lock(&g_soft_lock);
    g_soft_job.done = 1;
    g_soft_job.ok = rc == 0 && res.ok;
    snprintf(g_soft_job.step, sizeof(g_soft_job.step), "%s", res.step);
    snprintf(g_soft_job.detail, sizeof(g_soft_job.detail), "%s", res.detail);
    if (g_soft_job.ok) {
        snprintf(g_soft_job.state, sizeof(g_soft_job.state), "complete");
        snprintf(g_soft_job.error, sizeof(g_soft_job.error), "%s", "");
    } else {
        snprintf(g_soft_job.state, sizeof(g_soft_job.state), "failed");
        snprintf(g_soft_job.error, sizeof(g_soft_job.error), "%s",
                 res.error[0] ? res.error : "soft restart failed");
    }
    g_soft_job.updated = time(NULL);
    char jobid[32];
    snprintf(jobid, sizeof(jobid), "%s", g_soft_job.id);
    pthread_mutex_unlock(&g_soft_lock);
    int job_ok = rc == 0 && res.ok;
    (void)srm_audit(g_paths.audit, geteuid(), 0, "soft-reboot",
                    job_ok ? "allow" : "deny", jobid);
    free(a);
    return NULL;
}

static void soft_paths_init(void) {
    const char *v = getenv("SRM_ADB_DIR");
    if (v && *v && strlen(v) < sizeof(g_soft_adb))
        snprintf(g_soft_adb, sizeof(g_soft_adb), "%s", v);
    v = getenv("SRM_SOFT_REBOOT_CGROUP");
    if (v && *v && strlen(v) < sizeof(g_soft_cgroup))
        snprintf(g_soft_cgroup, sizeof(g_soft_cgroup), "%s", v);
}

static void soft_status_format(char *out, size_t cap) {
    pthread_mutex_lock(&g_soft_lock);
    if (!g_soft_job.started) {
        snprintf(out, cap, "state=idle scope=phantom android_userspace=untouched "
                           "root_session=preserved");
        pthread_mutex_unlock(&g_soft_lock);
        return;
    }
    char detail[sizeof(g_soft_job.detail)];
    snprintf(detail, sizeof(detail), "%s", g_soft_job.detail);
    for (char *q = detail; *q; q++)
        if (*q == '\n' || *q == '\r') *q = ';';
    char error[sizeof(g_soft_job.error)];
    snprintf(error, sizeof(error), "%s", g_soft_job.error);
    for (char *q = error; *q; q++)
        if (*q == '\n' || *q == '\r') *q = ';';
    snprintf(out, cap,
             "job=%s state=%s step=%s ok=%d error=%s scope=phantom "
             "android_userspace=untouched root_session=preserved detail=%s",
             g_soft_job.id, g_soft_job.state, g_soft_job.step, g_soft_job.ok,
             error[0] ? error : "none", detail);
    pthread_mutex_unlock(&g_soft_lock);
}

static int soft_start_job(char *out, size_t cap, char *err, size_t errlen) {
    if (!g_root_exec) {
        snprintf(err, errlen, "soft restart needs the root executor (start srmd with --root-exec)");
        return -1;
    }
    if (!g_boot_hook) {
        snprintf(err, errlen, "soft restart needs the boot hook (start srmd with --boot-hook)");
        return -1;
    }
    char why[160] = {0};
    if (root_delegation_uid(NULL, why, sizeof(why)) != 0) {
        snprintf(err, errlen, "root session is not live: %s", why[0] ? why : "no root");
        return -1;
    }
    const char *svc = getenv("IONSTACK_A55_EXPECT_SERVICE_PID");
    char root_pid[32];
    if (!srm_sr_pid_valid(svc, root_pid, sizeof(root_pid))) {
        snprintf(err, errlen, "root service pid is unknown; refusing soft restart");
        return -1;
    }
    pthread_mutex_lock(&g_soft_lock);
    if (g_soft_job.active && !g_soft_job.done) {
        snprintf(out, cap, "job=%s state=%s", g_soft_job.id, g_soft_job.state);
        pthread_mutex_unlock(&g_soft_lock);
        return 0;
    }
    struct soft_job_arg *a = calloc(1, sizeof(*a));
    if (!a) {
        pthread_mutex_unlock(&g_soft_lock);
        snprintf(err, errlen, "out of memory");
        return -1;
    }
    snprintf(a->adb, sizeof(a->adb), "%s", g_soft_adb);
    snprintf(a->modules, sizeof(a->modules), "%s", g_paths.modules);
    snprintf(a->db, sizeof(a->db), "%s", g_paths.db);
    snprintf(a->pfd, sizeof(a->pfd), "%s", g_boot_pfd ? g_boot_pfd : "/data/adb/post-fs-data.d");
    snprintf(a->cgroup, sizeof(a->cgroup), "%s", g_soft_cgroup);
    snprintf(a->guard, sizeof(a->guard), "%s/soft-reboot-guard", g_paths.db);
    snprintf(a->root_pid, sizeof(a->root_pid), "%s", root_pid);
    a->self_pid = (int)getpid();
    memset(&g_soft_job, 0, sizeof(g_soft_job));
    g_soft_job.active = 1;
    snprintf(g_soft_job.id, sizeof(g_soft_job.id), "%ld-%d", (long)time(NULL), a->self_pid);
    snprintf(g_soft_job.state, sizeof(g_soft_job.state), "running");
    snprintf(g_soft_job.step, sizeof(g_soft_job.step), "preflight");
    g_soft_job.started = time(NULL);
    g_soft_job.updated = g_soft_job.started;
    pthread_t tid;
    if (pthread_create(&tid, NULL, soft_job_main, a) != 0) {
        pthread_mutex_unlock(&g_soft_lock);
        free(a);
        snprintf(err, errlen, "cannot start soft restart worker");
        return -1;
    }
    pthread_detach(tid);
    snprintf(out, cap,
             "job=%s state=running scope=phantom android_userspace=untouched "
             "root_session=preserved", g_soft_job.id);
    pthread_mutex_unlock(&g_soft_lock);
    return 0;
}

/* Runs a complete `jailbreak activate` transaction through the root executor:
 * policy activation, prepare, provider late-load, overlay, metamount and the
 * remaining boot stages. `overlay_first` places the module overlay mount
 * before the provider late-load stage (the Zygisk transaction order). */
static int jb_activate_sequence(int overlay_first, char *result, size_t resultcap) {
    if (result && resultcap) result[0] = 0;
    char out[SRM_MAX_LINE * 4] = {0};
    int rc = jb_run("activate", out, sizeof(out), result, resultcap);
    if (rc != 0) return rc;
    char actres[SRM_MAX_LINE];
    snprintf(actres, sizeof(actres), "%s", result);
    char sout[SRM_MAX_LINE * 2] = {0};
    int prc = run_boot_stage("prepare", sout, sizeof(sout));
    int lrc = -1, orc = -1;
    char ovout[SRM_MAX_LINE * 4] = {0};
    char ovres[SRM_MAX_LINE] = {0};
    if (overlay_first) {
        orc = jb_run("overlay-on", ovout, sizeof(ovout), ovres, sizeof(ovres));
        lrc = run_boot_stage("late-load", sout, sizeof(sout));
    } else {
        lrc = run_boot_stage("late-load", sout, sizeof(sout));
        orc = jb_run("overlay-on", ovout, sizeof(ovout), ovres, sizeof(ovres));
    }
    int metarc = -1, mrc = -1, src = -1, brc = -1;
    const char *metares = "none";
    char metaout[SRM_MAX_LINE * 2] = {0};
    if (orc == 0) {
        metarc = run_boot_stage("metamount", metaout, sizeof(metaout));
        if (strstr(metaout, "META_SKIP none")) metares = "none";
        else if (metarc == 0) metares = "ok";
        else metares = "failed";
        if (metarc == 0) {
            mrc = run_boot_stage("post-mount", sout, sizeof(sout));
            src = run_boot_stage("service", sout, sizeof(sout));
            brc = run_boot_stage("boot-completed", sout, sizeof(sout));
        }
    }
    if (orc != 0) {
        snprintf(result, resultcap, "%s", ovres[0] ? ovres : "overlay mount failed");
        return -1;
    }
    if (metarc != 0) {
        snprintf(result, resultcap,
                 "late_load=%s metamount=failed post_mount=skipped %s",
                 (prc == 0 && lrc == 0) ? "ok" : "failed",
                 ovres[0] ? ovres : "metamount failed");
        return -1;
    }
    snprintf(result, resultcap,
             "%s late_load=%s post_mount=%s service=%s boot_completed=%s %s metamount=%s",
             actres, (prc == 0 && lrc == 0) ? "ok" : "failed",
             mrc == 0 ? "ok" : "failed", src == 0 ? "ok" : "failed",
             brc == 0 ? "ok" : "failed", ovres, metares);
    return 0;
}

/* Runs one module's action.sh on demand through the uid-0 root executor and
 * boot_hook stage `action`, in the permissive su domain. Output is kept in
 * <db>/stage-action.log. */
static int run_boot_action(const char *id, char *out, size_t outcap) {
    if (!g_boot_hook || !srm_module_id_valid(id)) return -1;
    if (out && outcap) out[0] = 0;
    char helper[SRM_PATH_MAX], su[SRM_PATH_MAX];
    if (jb_helper_path(helper, sizeof(helper)) != 0)
        snprintf(helper, sizeof(helper), "/data/local/tmp/srm/libjailbreak.so");
    if (jb_su_path(su, sizeof(su)) != 0)
        snprintf(su, sizeof(su), "/data/local/tmp/srm/su");
    char qdb[SRM_PATH_MAX * 2], qmod[SRM_PATH_MAX * 2], qpfd[SRM_PATH_MAX * 2];
    char qh[SRM_PATH_MAX * 2], qs[SRM_PATH_MAX * 2], qhook[SRM_PATH_MAX * 2];
    char qid[SRM_ID_MAX * 2];
    sh_quote(g_paths.db, qdb, sizeof(qdb));
    sh_quote(g_paths.modules, qmod, sizeof(qmod));
    sh_quote(g_boot_pfd ? g_boot_pfd : "/data/adb/post-fs-data.d", qpfd, sizeof(qpfd));
    sh_quote(helper, qh, sizeof(qh));
    sh_quote(su, qs, sizeof(qs));
    sh_quote(g_boot_hook, qhook, sizeof(qhook));
    sh_quote(id, qid, sizeof(qid));
    char cmd[SRM_MAX_LINE * 3];
    int n = snprintf(cmd, sizeof(cmd),
        "SRM_DB=%s SRM_MODULES=%s SRM_PFD_DIR=%s SRM_HELPER=%s SRM_SU=%s "
        "SRM_ACTION_MODULE=%s sh %s action 2>&1",
        qdb, qmod, qpfd, qh, qs, qid, qhook);
    if (n < 0 || (size_t)n >= sizeof(cmd)) return -1;
    char local[SRM_MAX_LINE * 3];
    if (!out || outcap == 0) {
        out = local;
        outcap = sizeof(local);
    }
    int rc = spawn_capture_ex(cmd, out, outcap, 1);
    char logp[SRM_PATH_MAX];
    snprintf(logp, sizeof(logp), "%s/stage-action.log", g_paths.db);
    int fd = open(logp, O_WRONLY | O_CREAT | O_TRUNC, 0644);
    if (fd >= 0) {
        (void)!write(fd, out, strlen(out));
        close(fd);
    }
    (void)srm_audit(g_paths.audit, geteuid(), 0, "boot-hook-stage",
                    rc == 0 ? "allow" : "deny", "action");
    return rc;
}

/* Decodes the base64 command the app-facing su client sends (`__B64__ <b64>`),
 * so commands with newlines or quotes cross the one-line protocol intact. */
static int b64_decode(const char *in, char *out, size_t cap) {
    if (!in || !out || cap == 0) return -1;
    size_t o = 0;
    unsigned acc = 0;
    int bits = 0;
    for (const unsigned char *p = (const unsigned char *)in; *p; p++) {
        unsigned char c = *p;
        int v;
        if (c >= 'A' && c <= 'Z') v = c - 'A';
        else if (c >= 'a' && c <= 'z') v = c - 'a' + 26;
        else if (c >= '0' && c <= '9') v = c - '0' + 52;
        else if (c == '+') v = 62;
        else if (c == '/') v = 63;
        else if (c == '=') break;
        else if (c == '\n' || c == '\r' || c == ' ') continue;
        else return -1;
        acc = (acc << 6) | (unsigned)v;
        bits += 6;
        if (bits >= 8) {
            bits -= 8;
            if (o + 1 >= cap) return -1;
            out[o++] = (char)((acc >> bits) & 0xff);
        }
    }
    out[o] = 0;
    return 0;
}

/* Percent-encodes one reply field so module.prop values with spaces, quotes or
 * '=' cannot be split or confused when the manager parses `module-info`. */
static void url_encode(const char *in, char *out, size_t cap) {
    static const char hex[] = "0123456789ABCDEF";
    if (!out || cap == 0) return;
    if (!in) { out[0] = 0; return; }
    size_t o = 0;
    for (const unsigned char *p = (const unsigned char *)in; *p; p++) {
        unsigned char c = *p;
        if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') ||
            (c >= '0' && c <= '9') || c == '-' || c == '_' || c == '.' || c == ':') {
            if (o + 2 > cap) break;
            out[o++] = (char)c;
        } else {
            if (o + 4 > cap) break;
            out[o++] = '%';
            out[o++] = hex[c >> 4];
            out[o++] = hex[c & 15];
        }
    }
    out[o] = 0;
}

/* ---- read-only BPF trace diagnostic ------------------------------------
 * The helper attaches a tracepoint program on CPU 0 and drains a perf ring
 * buffer. It is a transient process: start launches it through the root
 * executor, stop sends SIGTERM and waits for it to close every fd. The only
 * files are pid/log/status under <db>/bpf; no BPF object is pinned. */
static void bpf_diag_paths(char *dir, size_t dirlen, char *pidf, size_t pidlen,
                           char *logf, size_t loglen, char *statf, size_t statlen) {
    if (dir && dirlen) snprintf(dir, dirlen, "%s/bpf", g_paths.db);
    if (pidf && pidlen) snprintf(pidf, pidlen, "%s/bpf/bpf_diag.pid", g_paths.db);
    if (logf && loglen) snprintf(logf, loglen, "%s/bpf/bpf_diag.log", g_paths.db);
    if (statf && statlen) snprintf(statf, statlen, "%s/bpf/bpf_diag.status", g_paths.db);
}

static int bpf_diag_kv(const char *text, const char *key, char *out, size_t cap) {
    if (!text || !key || !out || cap == 0) return 0;
    size_t klen = strlen(key);
    const char *p = text;
    while ((p = strstr(p, key)) != NULL) {
        if ((p == text || p[-1] == ' ' || p[-1] == '\n' || p[-1] == '\t') && p[klen] == '=') {
            p += klen + 1;
            size_t n = strcspn(p, " \t\r\n");
            if (n >= cap) n = cap - 1;
            memcpy(out, p, n);
            out[n] = 0;
            return 1;
        }
        p += klen;
    }
    return 0;
}

static void bpf_diag_one_line(char *s) {
    if (!s) return;
    for (char *p = s; *p; p++) {
        if (*p == '\n' || *p == '\r' || *p == '\t') *p = ' ';
    }
    char *p = s;
    while (*p == ' ') p++;
    if (p != s) memmove(s, p, strlen(p) + 1);
    size_t n = strlen(s);
    while (n > 0 && s[n - 1] == ' ') s[--n] = 0;
}

static void bpf_diag_status(char *out, size_t cap) {
    char pidf[SRM_PATH_MAX + 32], statf[SRM_PATH_MAX + 32];
    bpf_diag_paths(NULL, 0, pidf, sizeof(pidf), NULL, 0, statf, sizeof(statf));
    char status[1024] = {0};
    (void)srm_read_file(statf, status, sizeof(status));
    char state[32] = "stopped", pidtxt[32] = "-1", samples[32] = "0",
         matches[32] = "0", last_sys[32] = "0", last_pid[32] = "0",
         last_tid[32] = "0", last_comm[64] = "-", err[64] = "-";
    (void)bpf_diag_kv(status, "state", state, sizeof(state));
    if (!bpf_diag_kv(status, "pid", pidtxt, sizeof(pidtxt))) {
        char pidbuf[64] = {0};
        if (srm_read_file(pidf, pidbuf, sizeof(pidbuf)) == 0) {
            char *p = strstr(pidbuf, "pid=");
            p = p ? p + 4 : pidbuf;
            while (*p == ' ' || *p == '\t') p++;
            size_t n = strcspn(p, " \t\r\n");
            if (n > 0 && n < sizeof(pidtxt)) {
                memcpy(pidtxt, p, n);
                pidtxt[n] = 0;
            }
        }
    }
    (void)bpf_diag_kv(status, "samples", samples, sizeof(samples));
    (void)bpf_diag_kv(status, "matches", matches, sizeof(matches));
    (void)bpf_diag_kv(status, "last_syscall", last_sys, sizeof(last_sys));
    (void)bpf_diag_kv(status, "last_pid", last_pid, sizeof(last_pid));
    (void)bpf_diag_kv(status, "last_tid", last_tid, sizeof(last_tid));
    (void)bpf_diag_kv(status, "last_comm", last_comm, sizeof(last_comm));
    (void)bpf_diag_kv(status, "error", err, sizeof(err));
    int pid = atoi(pidtxt);
    if (pid <= 0) pid = -1;
    if (!strcmp(state, "running") && !pid_alive((pid_t)pid))
        snprintf(state, sizeof(state), "stopped");
    if (strcmp(state, "error") != 0) snprintf(err, sizeof(err), "-");
    int helper = access("/data/local/tmp/srm/bpf_diag", X_OK) == 0;
    snprintf(out, cap,
             "state=%s pid=%d samples=%s matches=%s last_syscall=%s last_pid=%s "
             "last_tid=%s last_comm=%s error=%s helper=%s",
             state, pid, samples, matches, last_sys, last_pid, last_tid,
             last_comm, err, helper ? "present" : "missing");
}

static int bpf_diag_start(char *out, size_t cap, char *err, size_t errlen) {
    const char *helper = "/data/local/tmp/srm/bpf_diag";
    if (access(helper, X_OK) != 0) {
        snprintf(err, errlen, "bpf diagnostic helper is not installed");
        return -1;
    }
    char dir[SRM_PATH_MAX + 32], pidf[SRM_PATH_MAX + 32], logf[SRM_PATH_MAX + 32],
         statf[SRM_PATH_MAX + 32];
    bpf_diag_paths(dir, sizeof(dir), pidf, sizeof(pidf), logf, sizeof(logf), statf, sizeof(statf));
    char qdir[SRM_PATH_MAX * 2], qpid[SRM_PATH_MAX * 2], qlog[SRM_PATH_MAX * 2],
         qstat[SRM_PATH_MAX * 2], qhelper[SRM_PATH_MAX * 2];
    sh_quote(dir, qdir, sizeof(qdir));
    sh_quote(pidf, qpid, sizeof(qpid));
    sh_quote(logf, qlog, sizeof(qlog));
    sh_quote(statf, qstat, sizeof(qstat));
    sh_quote(helper, qhelper, sizeof(qhelper));
    char cmd[SRM_MAX_LINE * 4];
    int n = snprintf(cmd, sizeof(cmd),
        "alive() { [ -n \"$1\" ] && [ -r \"/proc/$1/status\" ] && "
        "! grep -q '^State:.*Z' \"/proc/$1/status\" 2>/dev/null; }; "
        "mkdir -p %s && chmod 777 %s; "
        "pidf=%s; logf=%s; statf=%s; "
        "if [ -f \"$pidf\" ]; then p=$(cat \"$pidf\" 2>/dev/null); "
        "if alive \"$p\"; then echo \"already running pid=$p\"; exit 0; fi; fi; "
        "rm -f \"$pidf\" \"$statf\" \"$logf\"; "
        "setsid %s --log \"$logf\" --pidfile \"$pidf\" --status \"$statf\" >/dev/null 2>&1 & "
        "i=0; while [ $i -lt 40 ]; do "
        "if [ -f \"$pidf\" ]; then p=$(cat \"$pidf\" 2>/dev/null); "
        "if alive \"$p\"; then echo \"started pid=$p\"; exit 0; fi; fi; "
        "if [ -f \"$statf\" ] && grep -q '^state=error' \"$statf\" 2>/dev/null; then "
        "echo \"failed: $(cat \"$statf\")\"; exit 1; fi; "
        "i=$((i+1)); sleep 0.1; done; "
        "echo \"failed: helper did not become ready\"; exit 1",
        qdir, qdir, qpid, qlog, qstat, qhelper);
    if (n <= 0 || (size_t)n >= sizeof(cmd)) {
        snprintf(err, errlen, "bpf diagnostic command too long");
        return -1;
    }
    char result[SRM_MAX_LINE * 2] = {0};
    int rc = spawn_capture(cmd, result, sizeof(result));
    bpf_diag_one_line(result);
    if (rc != 0) {
        snprintf(err, errlen, "%s", result[0] ? result : "bpf diagnostic start failed");
        return -1;
    }
    snprintf(out, cap, "%s", result[0] ? result : "started");
    return 0;
}

static int bpf_diag_stop(char *out, size_t cap, char *err, size_t errlen) {
    char pidf[SRM_PATH_MAX + 32];
    bpf_diag_paths(NULL, 0, pidf, sizeof(pidf), NULL, 0, NULL, 0);
    char qpid[SRM_PATH_MAX * 2];
    sh_quote(pidf, qpid, sizeof(qpid));
    char cmd[SRM_MAX_LINE * 2];
    int n = snprintf(cmd, sizeof(cmd),
        "alive() { [ -n \"$1\" ] && [ -r \"/proc/$1/status\" ] && "
        "! grep -q '^State:.*Z' \"/proc/$1/status\" 2>/dev/null; }; "
        "pidf=%s; p=$(cat \"$pidf\" 2>/dev/null); "
        "if [ -z \"$p\" ]; then rm -f \"$pidf\"; echo \"stopped=already\"; exit 0; fi; "
        "if ! alive \"$p\"; then rm -f \"$pidf\"; echo \"stopped=stale pid=$p\"; exit 0; fi; "
        "kill -TERM \"$p\" 2>/dev/null; "
        "i=0; while [ $i -lt 40 ] && alive \"$p\"; do i=$((i+1)); sleep 0.1; done; "
        "if alive \"$p\"; then kill -KILL \"$p\" 2>/dev/null; sleep 0.1; echo \"stopped=forced pid=$p\"; "
        "else echo \"stopped=pid=$p\"; fi; rm -f \"$pidf\"",
        qpid);
    if (n <= 0 || (size_t)n >= sizeof(cmd)) {
        snprintf(err, errlen, "bpf diagnostic command too long");
        return -1;
    }
    char result[SRM_MAX_LINE * 2] = {0};
    int rc = spawn_capture(cmd, result, sizeof(result));
    bpf_diag_one_line(result);
    if (rc != 0) {
        snprintf(err, errlen, "%s", result[0] ? result : "bpf diagnostic stop failed");
        return -1;
    }
    snprintf(out, cap, "%s", result[0] ? result : "stopped");
    return 0;
}

/* ---- Zygisk provider-driven late-load subsystem ------------------------
 * The app is a UI/controller: every transaction runs here through the
 * delegated uid-0 client. The provider (NyaZygisk) owns injection; srmd owns
 * provider selection, firmware/session/policy checks, confirmation, rollback
 * and the persistent supervisor. */
static pthread_mutex_t g_zygisk_lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_mutex_t g_jb_lock = PTHREAD_MUTEX_INITIALIZER;

static void zygisk_state_path(char *out, size_t cap) {
    snprintf(out, cap, "%s/zygisk/state", g_paths.db);
}

static void zygisk_umount_path(char *out, size_t cap) {
    snprintf(out, cap, "%s/zygisk/umount.conf", g_paths.db);
}

static int zygisk_dir_prepare(void) {
    char dir[SRM_PATH_MAX + 16];
    snprintf(dir, sizeof(dir), "%s/zygisk", g_paths.db);
    if (mkdir(dir, 0755) != 0 && errno != EEXIST) return -1;
    struct stat st;
    if (lstat(dir, &st) != 0 || !S_ISDIR(st.st_mode)) {
        errno = ENOTDIR;
        return -1;
    }
    return 0;
}

static void zygisk_trim_lf(char *s) {
    size_t n = s ? strlen(s) : 0;
    while (n && (s[n - 1] == '\n' || s[n - 1] == '\r' || s[n - 1] == ' ' || s[n - 1] == '\t'))
        s[--n] = 0;
}

static void zygisk_boot_id(char *out, size_t cap) {
    char b[96] = {0};
    if (srm_read_file("/proc/sys/kernel/random/boot_id", b, sizeof(b)) == 0) {
        zygisk_trim_lf(b);
        if (b[0]) {
            snprintf(out, cap, "%s", b);
            return;
        }
    }
    snprintf(out, cap, "host");
}

static void zygisk_selinux_effective(int *effective, char *mode, size_t modecap) {
    char value[32] = {0};
    (void)selinux_read(value, sizeof(value));
    int probe_errno = 0;
    const char *eff = selinux_effective_name(value, &probe_errno);
    if (effective) *effective = eff && !strcmp(eff, "permissive");
    if (mode && modecap) snprintf(mode, modecap, "%s", selinux_mode_name(value));
}

/* Exact S20+ profile check: kernel release and firmware fingerprint. */
static int zygisk_firmware_validate(char *err, size_t errlen) {
    if (g_unpriv_test) return 0;
    const char *want_kernel = getenv("SRM_ZYGISK_KERNEL");
    if (!want_kernel || !*want_kernel) want_kernel = ZYGISK_DEFAULT_KERNEL;
    struct utsname u;
    if (uname(&u) != 0) {
        snprintf(err, errlen, "firmware-kernel-unreadable");
        return -1;
    }
    if (strcmp(u.release, want_kernel) != 0) {
        snprintf(err, errlen, "firmware-kernel-mismatch got=%s want=%s", u.release, want_kernel);
        return -1;
    }
    const char *want_fp = getenv("SRM_ZYGISK_FINGERPRINT");
    if (!want_fp || !*want_fp) want_fp = ZYGISK_DEFAULT_FINGERPRINT;
    static const char *const props[] = {
        "/system/build.prop", "/vendor/build.prop", "/product/build.prop", NULL
    };
    char got[256] = {0};
#ifdef __ANDROID__
    /* build.prop is 0600 root and SELinux denies the shell domain even at
     * uid 0; the property service is the supported way to read it. */
    {
        char prop[PROP_VALUE_MAX] = {0};
        if (__system_property_get("ro.build.fingerprint", prop) > 0) {
            snprintf(got, sizeof(got), "%s", prop);
            zygisk_trim_lf(got);
        }
    }
#endif
    if (!got[0]) {
        char *buf = malloc(262144);
        if (!buf) {
            snprintf(err, errlen, "firmware-check-out-of-memory");
            return -1;
        }
        for (int i = 0; props[i] && !got[0]; i++) {
            if (srm_read_file(props[i], buf, 262144) != 0) continue;
            buf[262143] = 0;
            char *line = buf;
            while (line && *line) {
                char *eol = strchr(line, '\n');
                if (eol) *eol = 0;
                zygisk_trim_lf(line);
                if (!strncmp(line, "ro.build.fingerprint=", 21)) {
                    snprintf(got, sizeof(got), "%s", line + 21);
                    zygisk_trim_lf(got);
                    break;
                }
                line = eol ? eol + 1 : NULL;
            }
        }
        free(buf);
    }
    if (!got[0]) {
        snprintf(err, errlen, "firmware-fingerprint-unreadable");
        return -1;
    }
    if (strcmp(got, want_fp) != 0) {
        snprintf(err, errlen, "firmware-mismatch got=%s", got);
        return -1;
    }
    return 0;
}

static int zygisk_root_session(char *err, size_t errlen) {
    if (g_unpriv_test) return 0;
    if (!g_root_exec) {
        snprintf(err, errlen, "no-root-executor");
        return -1;
    }
    char why[160] = {0};
    if (root_delegation_uid(NULL, why, sizeof(why)) != 0) {
        snprintf(err, errlen, "root-session-lost: %s", why[0] ? why : "client unavailable");
        return -1;
    }
    return 0;
}

/* Probes the provider through the delegated uid-0 client: its own `status`
 * command, runtime module.prop/config.prop and the live Zygote PIDs. */
static int zygisk_probe_provider(const struct zygisk_provider *p,
                                 struct zygisk_provider_status *out,
                                 char *err, size_t errlen) {
    memset(out, 0, sizeof(*out));
    if (err && errlen) err[0] = 0;
    if (!p || !p->status_binary[0]) {
        snprintf(err, errlen, "provider-binary-missing");
        return -1;
    }
    if (!g_root_exec) {
        snprintf(err, errlen, "no-root-executor");
        return -1;
    }
    char qdir[SRM_PATH_MAX * 2], qbin[SRM_PATH_MAX * 2], qrt[SRM_PATH_MAX * 2];
    sh_quote(p->dir, qdir, sizeof(qdir));
    sh_quote(p->status_binary, qbin, sizeof(qbin));
    sh_quote(p->runtime_dir, qrt, sizeof(qrt));
    char cmd[SRM_MAX_LINE * 4];
    int n = snprintf(cmd, sizeof(cmd),
        "M=%s; B=%s; RT=%s; "
        "cd \"$M\" 2>/dev/null || { echo probe_error=chdir; exit 2; }; "
        "[ -x \"$B\" ] || { echo probe_error=missing-binary; exit 2; }; "
        "echo provider_bin=$B; "
        "o=$(timeout -k 1 3 \"$B\" status 2>&1); sr=$?; printf '%%s\\n' \"$o\"; echo status_rc=$sr; "
        "for f in \"$RT/module.prop\" \"$RT/config.prop\"; do "
        "[ -r \"$f\" ] && { echo \"--- $f\"; cat \"$f\"; }; done; "
        "for z in zygote64 zygote32 zygote; do "
        "zpid=$(pidof \"$z\" 2>/dev/null | tr ' ' '\\n' | head -n 1); "
        "[ -n \"$zpid\" ] && echo \"${z}_pid=$zpid\"; done; echo probe_ok=1",
        qdir, qbin, qrt);
    if (n <= 0 || (size_t)n >= sizeof(cmd)) {
        snprintf(err, errlen, "probe-command-too-long");
        return -1;
    }
    char text[SRM_MAX_LINE * 4] = {0};
    int rc = spawn_capture(cmd, text, sizeof(text));
    char *pe = strstr(text, "probe_error=");
    if (pe) {
        pe += 12;
        size_t len = strcspn(pe, " \t\r\n");
        snprintf(err, errlen, "probe-%.*s", (int)len, pe);
        return -1;
    }
    if (!strstr(text, "probe_ok=1")) {
        snprintf(err, errlen, "probe-failed rc=%d", rc);
        return -1;
    }
    /* A status command killed by timeout may have printed partial fields such
     * as inject_state:1 before blocking. Do not treat that as a live provider. */
    if (strstr(text, "status_rc=124") || strstr(text, "status_rc=137")) {
        snprintf(err, errlen, "provider-status-timeout");
        return -1;
    }
    zygisk_status_parse(text, out);
    out->parsed = 1;
    return 0;
}

/* Zygisk Next daemon launcher: daemon is a foreground-respawn loop that the
 * module normally starts from post-fs-data.sh. PhantomSU runs it from the
 * module directory (machikado/mazoku integrity files), with the KernelSU
 * environment it expects, after the late-load activation sequence. */
static int zygisk_znext_start(const struct zygisk_provider *p, char *err, size_t errlen) {
    if (err && errlen) err[0] = 0;
    if (!g_root_exec) {
        snprintf(err, errlen, "no-root-executor");
        return -1;
    }
    struct zygisk_provider_status pst;
    char perr[128] = {0};
    if (zygisk_probe_provider(p, &pst, perr, sizeof(perr)) == 0 &&
        zygisk_status_running(&pst))
        return 0;
    char qdir[SRM_PATH_MAX * 2], qbin[SRM_PATH_MAX * 2], qrt[SRM_PATH_MAX * 2], qid[SRM_ID_MAX * 2];
    sh_quote(p->dir, qdir, sizeof(qdir));
    sh_quote(p->status_binary, qbin, sizeof(qbin));
    sh_quote(p->runtime_dir, qrt, sizeof(qrt));
    sh_quote(p->id, qid, sizeof(qid));
    char cmd[SRM_MAX_LINE * 4];
    int n = snprintf(cmd, sizeof(cmd),
        "M=%s; B=%s; RT=%s; ID=%s; "
        "cd \"$M\" 2>/dev/null || { echo znext_start_error=chdir; exit 2; }; "
        "mkdir -p \"$RT\" 2>/dev/null; "
        "rm -f \"$RT/.injecting\" \"$RT/.abort_msg\"; "
        "[ -x \"$B\" ] || { echo znext_start_error=missing-binary; exit 2; }; "
        "setsid env KSU=true KSU_LATE_LOAD=1 KSU_RUNTIME_MODE=late-load "
        "KSU_MODULE=\"$ID\" MODPATH=\"$M\" KSU_VER=3.3.1 KSU_VER_CODE=33000 "
        "KSU_KERNEL_VER_CODE=33000 KSU_UAPI_VER=2 "
        "\"$B\" daemon </dev/null >>\"$RT/phantom-daemon.log\" 2>&1 & "
        "sleep 0.6; echo znext_start_command=1",
        qdir, qbin, qrt, qid);
    if (n <= 0 || (size_t)n >= sizeof(cmd)) {
        snprintf(err, errlen, "start-command-too-long");
        return -1;
    }
    char text[SRM_MAX_LINE] = {0};
    int rc = spawn_capture(cmd, text, sizeof(text));
    char *se = strstr(text, "znext_start_error=");
    if (se) {
        se += 17;
        size_t len = strcspn(se, " \t\r\n");
        snprintf(err, errlen, "zygisknext start error: %.*s", (int)len, se);
        return -1;
    }
    if (rc != 0 || !strstr(text, "znext_start_command=1")) {
        snprintf(err, errlen, "zygisknext start command failed rc=%d", rc);
        return -1;
    }
    int running = 0;
    for (int i = 0; i < 25; i++) {
        if (zygisk_probe_provider(p, &pst, perr, sizeof(perr)) == 0 &&
            zygisk_status_running(&pst)) {
            running = 1;
            break;
        }
        usleep(150000);
    }
    if (!running) {
        if (pst.description[0])
            snprintf(err, errlen, "zygisknext daemon did not start: %.180s", pst.description);
        else
            snprintf(err, errlen, "zygisknext daemon did not start");
        return -1;
    }
    return 0;
}

/* Zygisk Next injects only freshly started Zygotes, so after starting the
 * daemon one soft restart of zygote64 (and zygote_secondary when present) is
 * needed. init restarts both services through ctl.restart. */
static int zygisk_znext_restart_zygote(char *err, size_t errlen) {
    if (err && errlen) err[0] = 0;
    if (!g_root_exec) {
        snprintf(err, errlen, "no-root-executor");
        return -1;
    }
    char cmd[SRM_MAX_LINE * 2];
    int n = snprintf(cmd, sizeof(cmd),
        "rs=$(getprop init.svc.zygote_secondary); "
        "if [ \"$rs\" = running ]; then "
        "if ! setprop ctl.restart zygote_secondary >/dev/null 2>&1; then "
        "p=$(pidof zygote 2>/dev/null); [ -n \"$p\" ] && kill -9 $p 2>/dev/null || true; echo secondary_kill=1; fi; "
        "fi; "
        "if ! setprop ctl.restart zygote >/dev/null 2>&1; then "
        "p=$(pidof zygote64 2>/dev/null); [ -n \"$p\" ] && kill -9 $p 2>/dev/null || true; echo primary_kill=1; fi; "
        "echo restart_triggered=1");
    if (n <= 0 || (size_t)n >= sizeof(cmd)) {
        snprintf(err, errlen, "restart-command-too-long");
        return -1;
    }
    char text[SRM_MAX_LINE] = {0};
    int rc = spawn_capture(cmd, text, sizeof(text));
    if (rc != 0 || !strstr(text, "restart_triggered=1")) {
        snprintf(err, errlen, "zygote restart request failed rc=%d", rc);
        return -1;
    }
    return 0;
}

/* Stops the provider through its own control command, waits for the monitor
 * socket to disappear and falls back to killing the provider process names. */
static int zygisk_stop_provider(const struct zygisk_provider *p, char *err, size_t errlen) {
    if (err && errlen) err[0] = 0;
    if (!p || !p->status_binary[0]) return 0;
    if (!g_root_exec) {
        snprintf(err, errlen, "no-root-executor");
        return -1;
    }
    char qdir[SRM_PATH_MAX * 2], qbin[SRM_PATH_MAX * 2];
    sh_quote(p->dir, qdir, sizeof(qdir));
    sh_quote(p->status_binary, qbin, sizeof(qbin));
    char cmd[SRM_MAX_LINE * 4];
    int n;
    if (!strcmp(p->adapter, "zygisknext")) {
        char qrt[SRM_PATH_MAX * 2];
        sh_quote(p->runtime_dir, qrt, sizeof(qrt));
        n = snprintf(cmd, sizeof(cmd),
            "cd %s 2>/dev/null || exit 2; B=%s; RT=%s; "
            "if [ -x \"$B\" ]; then timeout -k 1 3 \"$B\" exit >/dev/null 2>&1 || true; fi; "
            "for n in zn-daemon zygiskd zn-nsdaemon-zygote zn-zygisk-companion64 zn-zygisk-companion32; do "
            "for p in $(pidof \"$n\" 2>/dev/null); do kill \"$p\" 2>/dev/null || true; done; done; "
            "i=0; while [ $i -lt 20 ]; do "
            "[ -x \"$B\" ] || break; "
            "o=$(timeout -k 1 3 \"$B\" status 2>/dev/null); sr=$?; "
            "[ $sr -eq 124 ] && break; "
            "if echo \"$o\" | grep -q '^inject_state:1'; then "
            "i=$((i+1)); sleep 0.1; else break; fi; done; "
            "echo stop_done=1",
            qdir, qbin, qrt);
    } else {
        n = snprintf(cmd, sizeof(cmd),
            "cd %s 2>/dev/null || exit 2; B=%s; "
            "if [ -x \"$B\" ]; then timeout -k 1 3 \"$B\" ctl exit >/dev/null 2>&1 || true; fi; "
            "i=0; while [ $i -lt 20 ]; do "
            "o=; sr=1; "
            "if [ -x \"$B\" ]; then o=$(timeout -k 1 3 \"$B\" status 2>/dev/null); sr=$?; fi; "
            "[ $sr -eq 124 ] && break; "
            "if echo \"$o\" | grep -q 'monitor_socket=alive'; then "
            "i=$((i+1)); sleep 0.1; else break; fi; done; "
            "o=; sr=1; "
            "if [ -x \"$B\" ]; then o=$(timeout -k 1 3 \"$B\" status 2>/dev/null); sr=$?; fi; "
            "if [ $sr -ne 124 ] && echo \"$o\" | grep -q 'monitor_socket=alive'; then "
            "for n in zygisk-ptrace64 zygisk-ptrace32; do "
            "for p in $(pidof \"$n\" 2>/dev/null); do kill \"$p\" 2>/dev/null || true; done; done; "
            "sleep 0.2; fi; "
            "for n in zygiskd64 zygiskd32; do "
            "for p in $(pidof \"$n\" 2>/dev/null); do kill \"$p\" 2>/dev/null || true; done; done; "
            "echo stop_done=1",
            qdir, qbin);
    }
    if (n <= 0 || (size_t)n >= sizeof(cmd)) {
        snprintf(err, errlen, "stop-command-too-long");
        return -1;
    }
    char text[SRM_MAX_LINE] = {0};
    int rc = spawn_capture(cmd, text, sizeof(text));
    if (rc != 0) {
        snprintf(err, errlen, "provider-stop-rc=%d", rc);
        return -1;
    }
    return 0;
}

static void zygisk_prepare_state(struct zygisk_state_file *sf,
                                 const struct zygisk_detection *det) {
    char path[SRM_PATH_MAX], bid[96];
    zygisk_state_path(path, sizeof(path));
    memset(sf, 0, sizeof(*sf));
    int loaded = zygisk_state_load(path, sf) == 0;
    zygisk_boot_id(bid, sizeof(bid));
    if (!loaded || strcmp(sf->boot_id, bid) != 0) {
        memset(sf, 0, sizeof(*sf));
        sf->state = (det && det->result == ZYG_DETECT_OK) ? ZYG_STATE_READY
                                                          : ZYG_STATE_UNAVAILABLE;
        snprintf(sf->boot_id, sizeof(sf->boot_id), "%s", bid);
        if (det && det->result == ZYG_DETECT_OK)
            snprintf(sf->provider, sizeof(sf->provider), "%s", det->provider.id);
        sf->updated = time(NULL);
    }
}

/* Builds the one-line normalized `srm zygisk status` reply. */
static int zygisk_status_line(char *out, size_t cap, char *err, size_t errlen) {
    struct zygisk_detection det;
    zygisk_detect(g_paths.modules, &det);
    int se_eff = 0;
    char se_mode[32] = "unavailable";
    zygisk_selinux_effective(&se_eff, se_mode, sizeof(se_mode));
    struct zygisk_state_file sf;
    zygisk_prepare_state(&sf, &det);
    struct zygisk_provider_status pst;
    memset(&pst, 0, sizeof(pst));
    int probe_ok = 0;
    char perr[192] = {0};
    const char *phase = "unsupported";
    char detail[300] = {0};
    snprintf(detail, sizeof(detail), "%s", det.reason);
    enum zygisk_state report_state = sf.state;

    if (det.result != ZYG_DETECT_OK) {
        switch (det.result) {
        case ZYG_DETECT_CONFLICT: phase = "conflict"; break;
        case ZYG_DETECT_LEGACY_ONLY: phase = "legacy-only"; break;
        case ZYG_DETECT_DISABLED: phase = "disabled"; break;
        case ZYG_DETECT_UNSUPPORTED: phase = "unsupported"; break;
        case ZYG_DETECT_NONE:
        default: phase = "unsupported"; break;
        }
        if (sf.state == ZYG_STATE_ACTIVE || sf.state == ZYG_STATE_STARTING ||
            sf.state == ZYG_STATE_DEGRADED)
            report_state = ZYG_STATE_DEGRADED;
        else
            report_state = ZYG_STATE_UNAVAILABLE;
    } else {
        if (g_root_exec) {
            if (zygisk_probe_provider(&det.provider, &pst, perr, sizeof(perr)) == 0)
                probe_ok = 1;
            else
                snprintf(detail, sizeof(detail), "%s", perr[0] ? perr : "provider probe failed");
        } else {
            snprintf(detail, sizeof(detail), "probe unavailable: no root executor");
        }
        int injected = probe_ok && zygisk_status_injected(&pst, se_eff);
        if (injected) {
            phase = "active";
            report_state = ZYG_STATE_ACTIVE;
            snprintf(detail, sizeof(detail), "provider %s injected zygote64", det.provider.id);
        } else if (sf.state == ZYG_STATE_STARTING) {
            phase = "starting";
            report_state = ZYG_STATE_STARTING;
            if (!detail[0]) snprintf(detail, sizeof(detail), "start in progress");
        } else if (sf.state == ZYG_STATE_STOPPING) {
            phase = "stopping";
            report_state = ZYG_STATE_STOPPING;
            if (!detail[0]) snprintf(detail, sizeof(detail), "stop in progress");
        } else if (sf.state == ZYG_STATE_ACTIVE || sf.state == ZYG_STATE_DEGRADED) {
            phase = "degraded";
            report_state = ZYG_STATE_DEGRADED;
            if (!se_eff) snprintf(detail, sizeof(detail), "selinux effective permission lost");
            else if (!probe_ok) snprintf(detail, sizeof(detail), "%s", perr[0] ? perr : "provider probe failed");
            else if (!zygisk_monitor_alive(&pst)) snprintf(detail, sizeof(detail), "provider monitor not alive");
            else if (!zygisk_daemon_alive(&pst)) snprintf(detail, sizeof(detail), "provider daemon not alive");
            else if (!pst.zygote_64_status[0]) snprintf(detail, sizeof(detail), "zygote64 status unavailable");
            else snprintf(detail, sizeof(detail), "zygote64 not injected");
        } else if (!se_eff) {
            phase = "needs-permissive";
            report_state = ZYG_STATE_READY;
            snprintf(detail, sizeof(detail), "SELinux effective permission is not permissive for zygote");
        } else {
            phase = "ready";
            report_state = ZYG_STATE_READY;
            snprintf(detail, sizeof(detail), "%s", det.reason);
        }
    }

    struct zygisk_umount_policy up;
    char upath[SRM_PATH_MAX], ucsv[1024] = {0};
    zygisk_umount_path(upath, sizeof(upath));
    (void)zygisk_umount_load(upath, &up);
    zygisk_umount_list(&up, ucsv, sizeof(ucsv));
    if (zygisk_format_status(out, cap, &det,
                             det.result == ZYG_DETECT_OK ? &pst : NULL,
                             phase, zygisk_state_name(report_state), detail, se_eff,
                             se_mode, (g_root_exec != NULL) || g_unpriv_test, probe_ok,
                             ucsv) != 0) {
        snprintf(err, errlen, "status reply too long");
        return -1;
    }
    return 0;
}

/* Remounts the jailbreak/module overlay into the current Zygote mount
 * namespaces and requires the app-facing su client to be visible there.
 * Needed after a Zygote restart (new mount namespace); never touches
 * policy.conf or authorization decisions. */
static int zygisk_remount_overlay(char *result, size_t resultcap) {
    if (result && resultcap) result[0] = 0;
    if (!g_root_exec) {
        if (result && resultcap) snprintf(result, resultcap, "no-root-executor");
        return -1;
    }
    char out[SRM_MAX_LINE * 4] = {0};
    int rc = jb_run("overlay-on", out, sizeof(out), result, resultcap);
    if (rc != 0 || !result || !strstr(result, "overlay=on") || !strstr(result, "app_su=on")) {
        if (result && resultcap && !result[0])
            snprintf(result, resultcap, "overlay-on failed");
        return -1;
    }
    return 0;
}

static int zygisk_start_transaction(char *out, size_t cap, char *err, size_t errlen) {
    if (zygisk_dir_prepare() != 0) {
        snprintf(err, errlen, "zygisk-state-dir: %s", strerror(errno));
        return -1;
    }
    struct zygisk_detection det;
    zygisk_detect(g_paths.modules, &det);
    if (det.result != ZYG_DETECT_OK) {
        switch (det.result) {
        case ZYG_DETECT_CONFLICT:
            snprintf(err, errlen, "Zygisk conflict: %s", det.reason);
            break;
        case ZYG_DETECT_LEGACY_ONLY:
            snprintf(err, errlen, "legacy Zygisk provider skipped: %s", det.reason);
            break;
        case ZYG_DETECT_DISABLED:
            snprintf(err, errlen, "Zygisk late-load provider is disabled or pending removal");
            break;
        case ZYG_DETECT_UNSUPPORTED:
            snprintf(err, errlen, "Zygisk provider has no verified adapter: %s", det.reason);
            break;
        case ZYG_DETECT_NONE:
        default:
            snprintf(err, errlen, "no late-load Zygisk provider installed");
            break;
        }
        return -1;
    }
    if (!g_root_exec) {
        snprintf(err, errlen, "Zygisk start needs the root executor (start srmd with --root-exec)");
        return -1;
    }
    if (g_root_exec) {
        char ferr[256] = {0};
        if (zygisk_firmware_validate(ferr, sizeof(ferr)) != 0) {
            snprintf(err, errlen, "%s", ferr[0] ? ferr : "firmware validation failed");
            return -1;
        }
    }
    {
        char rerr[192] = {0};
        if (zygisk_root_session(rerr, sizeof(rerr)) != 0) {
            snprintf(err, errlen, "%s", rerr);
            return -1;
        }
    }
    {
        char kerr[160] = {0};
        if (root_keep_cgroup(kerr, sizeof(kerr)) != 0) {
            snprintf(err, errlen, "cannot protect root chain from Zygote restart: %s", kerr);
            return -1;
        }
    }

    char spath[SRM_PATH_MAX], bid[96];
    zygisk_state_path(spath, sizeof(spath));
    zygisk_boot_id(bid, sizeof(bid));
    struct zygisk_state_file sf;
    zygisk_prepare_state(&sf, &det);
    snprintf(sf.boot_id, sizeof(sf.boot_id), "%s", bid);
    snprintf(sf.provider, sizeof(sf.provider), "%s", det.provider.id);

    int se_eff = 0;
    char se_mode[32] = "unavailable";
    zygisk_selinux_effective(&se_eff, se_mode, sizeof(se_mode));
    struct zygisk_provider_status pst;
    memset(&pst, 0, sizeof(pst));
    char perr[192] = {0};
    int already = g_root_exec &&
                  zygisk_probe_provider(&det.provider, &pst, perr, sizeof(perr)) == 0 &&
                  zygisk_status_injected(&pst, se_eff);
    struct zygisk_umount_policy up;
    char upath[SRM_PATH_MAX], ucsv[1024] = {0};
    zygisk_umount_path(upath, sizeof(upath));
    (void)zygisk_umount_load(upath, &up);
    zygisk_umount_list(&up, ucsv, sizeof(ucsv));
    if (already) {
        sf.state = ZYG_STATE_ACTIVE;
        snprintf(sf.zygote64_pid, sizeof(sf.zygote64_pid), "%s", pst.zygote64_pid);
        snprintf(sf.last_transaction, sizeof(sf.last_transaction), "start");
        snprintf(sf.detail, sizeof(sf.detail), "already-active");
        sf.updated = time(NULL);
        (void)zygisk_state_save(spath, &sf);
        if (zygisk_format_status(out, cap, &det, &pst, "active", "ACTIVE",
                                 "already active: provider confirmed zygote64 injected",
                                 se_eff, se_mode, 1, 1, ucsv) != 0) {
            snprintf(err, errlen, "status reply too long");
            return -1;
        }
        return 0;
    }

    char rulepath[SRM_PATH_MAX];
    snprintf(rulepath, sizeof(rulepath), "%s/sepolicy.rule", det.provider.dir);
    int wants_rules = access(rulepath, R_OK) == 0;

    sf.state = ZYG_STATE_STARTING;
    sf.zygote64_pid[0] = 0;
    snprintf(sf.last_transaction, sizeof(sf.last_transaction), "start");
    snprintf(sf.detail, sizeof(sf.detail), "starting provider %s", det.provider.id);
    sf.updated = time(NULL);
    (void)zygisk_state_save(spath, &sf);

    /* Zygisk Next passes its payload through a socket to init. On Samsung's
     * stock policy init cannot use an fd opened by the shell domain, so the
     * receive ends with MSG_CTRUNC and "Failed to inject init". Add the fd-use
     * rule in PhantomSU's generated policy instead of editing the checked
     * module files. */
    {
        char jdir[SRM_PATH_MAX], rpath[SRM_PATH_MAX];
        snprintf(jdir, sizeof(jdir), "%s/jailbreak", g_paths.db);
        (void)mkdir(jdir, 0700);
        snprintf(rpath, sizeof(rpath), "%s/jailbreak/srm.rules", g_paths.db);
        if (!strcmp(det.provider.adapter, "zygisknext"))
            (void)jb_write_file(rpath, "allow init shell fd use\n", 0644);
        else
            (void)unlink(rpath);
    }

    char result[SRM_MAX_LINE] = {0};
    int rc = jb_activate_sequence(1, result, sizeof(result));
    char fail[300] = {0};
    if (rc != 0) {
        snprintf(fail, sizeof(fail), "activate failed: %s", result[0] ? result : "unknown error");
    } else if (wants_rules && !strstr(result, "sepolicy=merged")) {
        snprintf(fail, sizeof(fail), "sepolicy merge failed for %s/sepolicy.rule", det.provider.id);
    } else if (!strstr(result, "overlay=on")) {
        snprintf(fail, sizeof(fail), "module overlay was not mounted");
    } else if (!strstr(result, "late_load=ok")) {
        snprintf(fail, sizeof(fail), "late-load stage failed");
    } else if (!strstr(result, "post_mount=ok")) {
        snprintf(fail, sizeof(fail), "post-mount stage failed");
    }

    if (!fail[0] && !strcmp(det.provider.adapter, "zygisknext")) {
        char merr[240] = {0};
        if (zygisk_znext_start(&det.provider, merr, sizeof(merr)) != 0) {
            snprintf(fail, sizeof(fail), "%s", merr[0] ? merr : "zygisknext daemon start failed");
        } else {
            char kerr[160] = {0};
            if (root_keep_cgroup(kerr, sizeof(kerr)) != 0) {
                snprintf(fail, sizeof(fail),
                         "cannot protect daemon before Zygote restart: %s", kerr);
            } else {
                struct zygisk_provider_status zst;
                char zperr[192] = {0};
                zygisk_selinux_effective(&se_eff, se_mode, sizeof(se_mode));
                int need_restart = 1;
                if (zygisk_probe_provider(&det.provider, &zst, zperr, sizeof(zperr)) == 0 &&
                    zygisk_status_injected(&zst, se_eff))
                    need_restart = 0;
                if (need_restart) {
                    char rerr[240] = {0};
                    if (zygisk_znext_restart_zygote(rerr, sizeof(rerr)) != 0)
                        snprintf(fail, sizeof(fail), "%s", rerr[0] ? rerr : "zygote restart failed");
                }
            }
        }
    }

    int injected = 0;
    if (!fail[0]) {
        int waitms = g_zygisk_wait_ms > 0 ? g_zygisk_wait_ms : 10000;
        if (!strcmp(det.provider.adapter, "zygisknext") && waitms < 20000) waitms = 20000;
        int attempts = waitms / 500;
        if (attempts < 1) attempts = 1;
        if (attempts > 120) attempts = 120;
        for (int i = 0; i < attempts; i++) {
            zygisk_selinux_effective(&se_eff, se_mode, sizeof(se_mode));
            if (zygisk_probe_provider(&det.provider, &pst, perr, sizeof(perr)) == 0) {
                char *end = NULL;
                long zp = strtol(pst.zygote64_pid, &end, 10);
                int pid_ok = end && end != pst.zygote64_pid && zp > 1 && pid_alive((pid_t)zp);
                if (zygisk_status_injected(&pst, se_eff) && pid_ok) {
                    injected = 1;
                    break;
                }
            }
            if (i + 1 < attempts) usleep(500000);
        }
        if (!injected)
            snprintf(fail, sizeof(fail), "provider did not confirm injection: %s",
                     perr[0] ? perr : "zygote64 not injected");
    }

    if (injected) {
        /* Zygisk Next restarts Zygote after the overlay was first mounted, so
         * the new Zygote mount namespace has no /system overlay or app-facing
         * su. Restore the overlay in the restarted namespace before reporting
         * the start as active. */
        char ovres[SRM_MAX_LINE] = {0};
        if (zygisk_remount_overlay(ovres, sizeof(ovres)) != 0) {
            injected = 0;
            snprintf(fail, sizeof(fail), "overlay restore failed after Zygote restart: %.220s",
                     ovres[0] ? ovres : "overlay-on failed");
        } else {
            sf.state = ZYG_STATE_ACTIVE;
            snprintf(sf.zygote64_pid, sizeof(sf.zygote64_pid), "%s", pst.zygote64_pid);
            snprintf(sf.last_transaction, sizeof(sf.last_transaction), "start");
            snprintf(sf.detail, sizeof(sf.detail), "injected; overlay restored app_su=on");
            sf.updated = time(NULL);
            (void)zygisk_state_save(spath, &sf);
            if (zygisk_format_status(out, cap, &det, &pst, "active", "ACTIVE",
                                     "started: provider confirmed zygote64 injected; overlay restored app_su=on",
                                     se_eff, se_mode, 1, 1, ucsv) != 0) {
                snprintf(err, errlen, "status reply too long");
                return -1;
            }
            return 0;
        }
    }

    /* Roll back what can be reversed in this boot. A modified policy that was
     * already loaded into the kernel cannot be unloaded without a reboot; the
     * reply names that so the caller does not assume otherwise. */
    char serr[160] = {0};
    int src = zygisk_stop_provider(&det.provider, serr, sizeof(serr));
    char rbout[SRM_MAX_LINE * 2] = {0}, rbresult[SRM_MAX_LINE] = {0};
    int rbrc = g_root_exec ? jb_run("overlay-off", rbout, sizeof(rbout),
                                     rbresult, sizeof(rbresult)) : -1;
    int policy_loaded = strstr(result, "loaded=1") != NULL;
    sf.state = ZYG_STATE_READY;
    sf.zygote64_pid[0] = 0;
    snprintf(sf.last_transaction, sizeof(sf.last_transaction), "start-failed");
    snprintf(sf.detail, sizeof(sf.detail), "%.*s", 240, fail);
    sf.updated = time(NULL);
    (void)zygisk_state_save(spath, &sf);
    snprintf(err, errlen, "%s; rollback=%s%s%s", fail,
             rbrc == 0 ? "overlay-off" : "overlay-failed",
             src == 0 ? ",provider-stop" : ",provider-stop-failed",
             policy_loaded ? " policy-loaded-reboot-required" : "");
    return -1;
}

static int zygisk_stop_transaction(char *out, size_t cap, char *err, size_t errlen) {
    if (zygisk_dir_prepare() != 0) {
        snprintf(err, errlen, "zygisk-state-dir: %s", strerror(errno));
        return -1;
    }
    struct zygisk_detection det;
    zygisk_detect(g_paths.modules, &det);
    if (!g_root_exec) {
        snprintf(err, errlen, "Zygisk stop needs the root executor (start srmd with --root-exec)");
        return -1;
    }
    char spath[SRM_PATH_MAX], bid[96];
    zygisk_state_path(spath, sizeof(spath));
    zygisk_boot_id(bid, sizeof(bid));
    struct zygisk_state_file sf;
    zygisk_prepare_state(&sf, &det);
    snprintf(sf.boot_id, sizeof(sf.boot_id), "%s", bid);
    sf.state = ZYG_STATE_STOPPING;
    snprintf(sf.last_transaction, sizeof(sf.last_transaction), "stop");
    snprintf(sf.detail, sizeof(sf.detail), "stopping provider");
    sf.updated = time(NULL);
    (void)zygisk_state_save(spath, &sf);

    char serr[192] = {0};
    int src = 0;
    if (det.result == ZYG_DETECT_OK) src = zygisk_stop_provider(&det.provider, serr, sizeof(serr));
    char rbout[SRM_MAX_LINE * 2] = {0}, rbresult[SRM_MAX_LINE] = {0};
    int rbrc = g_root_exec ? jb_run("overlay-off", rbout, sizeof(rbout),
                                     rbresult, sizeof(rbresult)) : -1;
    struct zygisk_provider_status pst;
    memset(&pst, 0, sizeof(pst));
    int still_running = 0;
    if (det.result == ZYG_DETECT_OK && g_root_exec) {
        char perr[192] = {0};
        if (zygisk_probe_provider(&det.provider, &pst, perr, sizeof(perr)) == 0 &&
            zygisk_status_running(&pst))
            still_running = 1;
    }
    int ok = !still_running && (det.result != ZYG_DETECT_OK || src == 0) &&
             (!g_root_exec || rbrc == 0 || g_unpriv_test);
    int se_eff = 0;
    char se_mode[32] = "unavailable";
    zygisk_selinux_effective(&se_eff, se_mode, sizeof(se_mode));
    struct zygisk_umount_policy up;
    char upath[SRM_PATH_MAX], ucsv[1024] = {0};
    zygisk_umount_path(upath, sizeof(upath));
    (void)zygisk_umount_load(upath, &up);
    zygisk_umount_list(&up, ucsv, sizeof(ucsv));
    if (ok) {
        sf.state = ZYG_STATE_READY;
        sf.zygote64_pid[0] = 0;
        sf.last_transaction[0] = 0;
        snprintf(sf.last_transaction, sizeof(sf.last_transaction), "stop");
        snprintf(sf.detail, sizeof(sf.detail), "provider stopped");
        sf.updated = time(NULL);
        (void)zygisk_state_save(spath, &sf);
        if (zygisk_format_status(out, cap, &det,
                                 det.result == ZYG_DETECT_OK ? &pst : NULL,
                                 "ready", "READY",
                                 "provider stopped; zygote restart clears the already-injected runtime",
                                 se_eff, se_mode, g_root_exec ? 1 : 0, 0, ucsv) != 0) {
            snprintf(err, errlen, "status reply too long");
            return -1;
        }
        return 0;
    }
    sf.state = ZYG_STATE_DEGRADED;
    snprintf(sf.detail, sizeof(sf.detail), "stop incomplete%s", still_running ? ": provider running" : "");
    sf.updated = time(NULL);
    (void)zygisk_state_save(spath, &sf);
    snprintf(err, errlen, "Zygisk stop incomplete: %s%s",
             serr[0] ? serr : (still_running ? "provider still running" : "overlay rollback failed"),
             rbrc != 0 ? " (overlay rollback failed)" : "");
    return -1;
}

/* Persistent supervisor: one tick per poll interval. Reattaches after a Zygote
 * restart, marks DEGRADED when the monitor/daemon, SELinux effective permission
 * or the GhostLock root session is lost, and stops reporting ACTIVE. */
static void zygisk_supervise_once(void) {
    if (!g_root_exec) return;
    char spath[SRM_PATH_MAX];
    zygisk_state_path(spath, sizeof(spath));
    struct zygisk_state_file sf;
    if (zygisk_state_load(spath, &sf) != 0) return;
    struct zygisk_detection det;
    zygisk_detect(g_paths.modules, &det);
    char bid[96];
    zygisk_boot_id(bid, sizeof(bid));
    if (strcmp(sf.boot_id, bid) != 0) {
        struct zygisk_state_file nsf;
        zygisk_prepare_state(&nsf, &det);
        snprintf(nsf.boot_id, sizeof(nsf.boot_id), "%s", bid);
        (void)zygisk_state_save(spath, &nsf);
        return;
    }
    if (sf.state != ZYG_STATE_ACTIVE && sf.state != ZYG_STATE_DEGRADED &&
        sf.state != ZYG_STATE_STARTING)
        return;
    if (sf.state == ZYG_STATE_STARTING && time(NULL) - sf.updated > 300) {
        sf.state = ZYG_STATE_READY;
        snprintf(sf.detail, sizeof(sf.detail), "stale start cleared");
        sf.updated = time(NULL);
        (void)zygisk_state_save(spath, &sf);
        return;
    }
    if (det.result != ZYG_DETECT_OK) {
        sf.state = ZYG_STATE_DEGRADED;
        snprintf(sf.detail, sizeof(sf.detail), "%.*s", 240, det.reason);
        sf.updated = time(NULL);
        (void)zygisk_state_save(spath, &sf);
        return;
    }
    char rerr[192] = {0};
    if (zygisk_root_session(rerr, sizeof(rerr)) != 0) {
        sf.state = ZYG_STATE_DEGRADED;
        snprintf(sf.zygote64_pid, sizeof(sf.zygote64_pid), "%s", "");
        snprintf(sf.detail, sizeof(sf.detail), "%.*s", 240, rerr);
        sf.updated = time(NULL);
        (void)zygisk_state_save(spath, &sf);
        return;
    }
    int se_eff = 0;
    char se_mode[32] = "unavailable";
    zygisk_selinux_effective(&se_eff, se_mode, sizeof(se_mode));
    if (!se_eff) {
        sf.state = ZYG_STATE_DEGRADED;
        snprintf(sf.detail, sizeof(sf.detail), "selinux effective permission lost");
        sf.updated = time(NULL);
        (void)zygisk_state_save(spath, &sf);
        return;
    }
    struct zygisk_provider_status pst;
    char perr[192] = {0};
    if (zygisk_probe_provider(&det.provider, &pst, perr, sizeof(perr)) != 0) {
        sf.state = ZYG_STATE_DEGRADED;
        snprintf(sf.detail, sizeof(sf.detail), "provider probe failed: %s", perr);
        sf.updated = time(NULL);
        (void)zygisk_state_save(spath, &sf);
        return;
    }
    long zp = strtol(pst.zygote64_pid, NULL, 10);
    int pid_ok = zp > 1 && pid_alive((pid_t)zp);
    int injected = zygisk_status_injected(&pst, se_eff) && pid_ok;
    if (!injected && zygisk_monitor_alive(&pst) && zygisk_daemon_alive(&pst) &&
        strcmp(det.provider.adapter, "zygisknext") != 0) {
        /* A restarted Zygote is reattached by the provider's rearm stage. */
        char reout[SRM_MAX_LINE * 2] = {0};
        (void)run_boot_stage("post-mount", reout, sizeof(reout));
        if (zygisk_probe_provider(&det.provider, &pst, perr, sizeof(perr)) == 0) {
            zp = strtol(pst.zygote64_pid, NULL, 10);
            pid_ok = zp > 1 && pid_alive((pid_t)zp);
            injected = zygisk_status_injected(&pst, se_eff) && pid_ok;
        }
    }
    if (injected) {
        int changed = strcmp(sf.zygote64_pid, pst.zygote64_pid) != 0;
        char ovres[SRM_MAX_LINE] = {0};
        int overlay_ok = 1;
        if (changed && zygisk_remount_overlay(ovres, sizeof(ovres)) != 0)
            overlay_ok = 0;
        if (!overlay_ok) {
            sf.state = ZYG_STATE_DEGRADED;
            snprintf(sf.zygote64_pid, sizeof(sf.zygote64_pid), "%s", pst.zygote64_pid);
            snprintf(sf.last_transaction, sizeof(sf.last_transaction), "supervise");
            snprintf(sf.detail, sizeof(sf.detail),
                     "overlay restore failed after zygote64 restart: %.200s",
                     ovres[0] ? ovres : "overlay-on failed");
            sf.updated = time(NULL);
            (void)zygisk_state_save(spath, &sf);
            return;
        }
        sf.state = ZYG_STATE_ACTIVE;
        snprintf(sf.zygote64_pid, sizeof(sf.zygote64_pid), "%s", pst.zygote64_pid);
        snprintf(sf.last_transaction, sizeof(sf.last_transaction), "supervise");
        if (changed && sf.zygote64_pid[0])
            snprintf(sf.detail, sizeof(sf.detail),
                     "reattached zygote64 pid=%s; overlay restored app_su=on", pst.zygote64_pid);
        else
            snprintf(sf.detail, sizeof(sf.detail), "healthy");
        sf.updated = time(NULL);
        (void)zygisk_state_save(spath, &sf);
    } else {
        sf.state = ZYG_STATE_DEGRADED;
        const char *why = !zygisk_monitor_alive(&pst) ? "provider-monitor-down" :
                          !zygisk_daemon_alive(&pst) ? "provider-daemon-down" :
                          !pst.zygote_64_status[0] ? "zygote64-status-unknown" :
                          "zygote64-not-injected";
        snprintf(sf.zygote64_pid, sizeof(sf.zygote64_pid), "%s", pst.zygote64_pid);
        snprintf(sf.detail, sizeof(sf.detail), "%s", why);
        sf.updated = time(NULL);
        (void)zygisk_state_save(spath, &sf);
    }
}

static void *zygisk_supervisor_main(void *arg) {
    (void)arg;
    for (;;) {
        int interval = g_zygisk_poll;
        if (interval < 1) interval = 5;
        for (int s = 0; s < interval; s++) sleep(1);
        if (!g_root_exec) continue;
        pthread_mutex_lock(&g_zygisk_lock);
        zygisk_supervise_once();
        pthread_mutex_unlock(&g_zygisk_lock);
    }
    return NULL;
}

static void append_profile_entry(char *entries, size_t cap, size_t *eo, int *count,
                                 const char *key, const struct srm_root_profile *root,
                                 int custom, int *truncated) {
    char line[1024];
    if (srm_profile_line(key, root, custom, line, sizeof(line)) != 0) return;
    size_t ll = strlen(line);
    size_t need = ll + (*count > 0 ? 1 : 0) + 1;
    if (*eo + need > cap) {
        *truncated = 1;
        return;
    }
    if (*count > 0) entries[(*eo)++] = '|';
    memcpy(entries + *eo, line, ll + 1);
    *eo += ll;
    (*count)++;
}

static void handle_locked(int fd, const struct srm_request *req, int fds[3]) {
    struct peer_id pr = peer_of(fd);
    int app_peer = 0;
    int tcp_peer = 0;
    char peer_pkg[SRM_PKG_MAX] = {0};
    if (!pr.ok) {
        /* AF_INET has no SO_PEERCRED, so the loopback transport derives the uid
         * from the kernel's own socket record (/proc/net/tcp) and then requires
         * the caller's pid to belong to that uid and to carry a package argv[0].
         * Still an explicit development transport (--tcp), but no longer a
         * claimed identity. */
        if (g_tcp_port < 0) { reply(fd, "ERR", "no peer credentials"); return; }
        uid_t tcp_uid = 0;
        if (srm_tcp_peer_uid(fd, &tcp_uid) != 0) {
            (void)srm_audit(g_paths.audit, req->uid, 0, req->op, "deny", "no_socket_record");
            reply(fd, "ERR", "cannot identify caller: the connection has no kernel socket record");
            return;
        }
        tcp_peer = 1;
        pr.uid = tcp_uid;
        pr.pid = 0;
        pr.gid = (gid_t)-1;
        app_peer = tcp_uid != 0 && tcp_uid != geteuid();
        if (app_peer) {
            /* The application attaches its pid; it is accepted only if that
             * process really runs as the socket's uid (srm_peer_package checks
             * /proc/<pid>/status) and names a package. */
            if (req->pid <= 0) {
                (void)srm_audit(g_paths.audit, tcp_uid, 0, req->op, "deny", "missing_pid");
                reply(fd, "ERR",
                      "cannot authenticate caller uid=%u: the request carries no pid to verify",
                      (unsigned)tcp_uid);
                return;
            }
            pr.pid = req->pid;
        }
    } else {
        /* The daemon's own uid (shell on device) and root are the administrative
         * path; every other uid is an app and must prove its package. */
        app_peer = pr.ok && pr.uid != 0 && pr.uid != geteuid();
    }
    if (tcp_peer && app_peer && req->uid != pr.uid) {
        (void)srm_audit(g_paths.audit, pr.uid, pr.pid, req->op, "deny", "uid_mismatch");
        reply(fd, "ERR", "uid mismatch: connection is uid %u", (unsigned)pr.uid);
        return;
    }
    if (app_peer) {
        if (!g_app_clients) {
            (void)srm_audit(g_paths.audit, pr.uid, pr.pid, req->op, "deny", "app_clients_disabled");
            reply(fd, "ERR", "app clients are disabled on this daemon (it was started with --no-app-clients)");
            return;
        }
        if (srm_peer_package(pr.pid, pr.uid, peer_pkg, sizeof(peer_pkg)) != 0 &&
            srm_peer_package_ancestor(pr.pid, pr.uid, peer_pkg, sizeof(peer_pkg)) != 0) {
            (void)srm_audit(g_paths.audit, pr.uid, pr.pid, req->op, "deny", "unauthenticated_peer");
            reply(fd, "ERR",
                  "cannot authenticate caller uid=%u: no package is bound to this connection "
                  "(the peer process argv[0] is not a package name)",
                  (unsigned)pr.uid);
            return;
        }
        /* A request that names a package must name the one the kernel showed us;
         * anything else is a spoof and is refused instead of quietly ignored. */
        if (req->arg1[0] && !strcmp(req->op, "open") && strcmp(req->arg1, peer_pkg) != 0) {
            (void)srm_audit(g_paths.audit, pr.uid, pr.pid, req->op, "deny", "package_mismatch");
            reply(fd, "ERR",
                  "denied uid=%u: request names '%s' but this process is '%s'",
                  (unsigned)pr.uid, req->arg1, peer_pkg);
            return;
        }
    } else {
        if (!srm_token_equal(req->token, g_token)) {
            (void)srm_audit(g_paths.audit, pr.uid, pr.pid, req->op, "deny", "bad_token");
            reply(fd, "ERR", "authentication failed");
            return;
        }
        /* A client may only speak for itself unless it is root. */
        if (pr.ok && pr.uid != 0 && pr.uid != req->uid) {
            (void)srm_audit(g_paths.audit, pr.uid, pr.pid, req->op, "deny", "uid_mismatch");
            reply(fd, "ERR", "uid mismatch: connection is uid %u", (unsigned)pr.uid);
            return;
        }
    }
    const char *pkg = app_peer ? peer_pkg : req->arg1;
    int consent_ui = app_peer && g_manager_pkg && *g_manager_pkg &&
                     !strcmp(peer_pkg, g_manager_pkg);
    uid_t peer = pr.uid;                 /* kernel identity, never the request */
    uid_t actor = app_peer ? pr.uid : req->uid;   /* whose authority is used */
    sessions_reap();
    pending_reap();
    grants_reap();

    if (!strcmp(req->op, "ping")) {
        reply(fd, "OK", "pong uid=%u sessions=%zu", (unsigned)peer, g_session_count);
        return;
    }
    if (!strcmp(req->op, "diag")) {
        char tok_state[32];
        snprintf(tok_state, sizeof(tok_state), "token=present");
        reply(fd, "OK", "db=%s euid=%u sessions=%zu ttl=%d %s", g_paths.db,
              (unsigned)geteuid(), g_session_count, g_ttl, tok_state);
        (void)srm_audit(g_paths.audit, peer, 0, "diag", "allow", "read");
        return;
    }
    if (!strcmp(req->op, "soft-reboot")) {
        const char *act = req->arg1[0] ? req->arg1 : "start";
        int known = !strcmp(act, "start") || !strcmp(act, "status") ||
                    !strcmp(act, "dry-run");
        if (!known) {
            reply(fd, "ERR", "usage: srm soft-reboot [status|dry-run]");
            return;
        }
        int mutating = !strcmp(act, "start");
        if (mutating && app_peer && !consent_ui) {
            (void)srm_audit(g_paths.audit, peer, pr.pid, "soft-reboot", "deny",
                            "manager_only");
            reply(fd, "ERR", "soft restart is started by the manager app or an administrative shell");
            return;
        }
        if (!strcmp(act, "status")) {
            char line[SRM_MAX_LINE * 2] = {0};
            soft_status_format(line, sizeof(line));
            (void)srm_audit(g_paths.audit, peer, pr.pid, "soft-reboot", "allow", "status");
            reply(fd, "OK", "%s", line);
            return;
        }
        if (!strcmp(act, "dry-run")) {
            char plan[SRM_MAX_LINE * 2] = {0}, derr[256] = {0};
            if (srm_sr_dry_run(g_soft_adb, g_paths.modules, g_soft_cgroup,
                               plan, sizeof(plan), derr, sizeof(derr)) != 0) {
                (void)srm_audit(g_paths.audit, peer, pr.pid, "soft-reboot", "deny", "dry-run");
                reply(fd, "ERR", "%s", derr[0] ? derr : "dry run failed");
                return;
            }
            char one[SRM_MAX_LINE * 2] = {0};
            size_t o = 0;
            for (const char *q = plan; *q && o + 3 < sizeof(one); q++) {
                if (*q == '\n') { one[o++] = '\\'; one[o++] = 'n'; }
                else if (*q == '\r') continue;
                else one[o++] = *q;
            }
            one[o] = 0;
            (void)srm_audit(g_paths.audit, peer, pr.pid, "soft-reboot", "allow", "dry-run");
            reply(fd, "OK", "%s", one);
            return;
        }
        char sout[SRM_MAX_LINE] = {0}, serr[256] = {0};
        int src = soft_start_job(sout, sizeof(sout), serr, sizeof(serr));
        (void)srm_audit(g_paths.audit, peer, pr.pid, "soft-reboot",
                        src == 0 ? "allow" : "deny", "start");
        if (src != 0)
            reply(fd, "ERR", "%s", serr[0] ? serr : "soft restart failed to start");
        else
            reply(fd, "OK", "%s", sout);
        return;
    }
    if (!strcmp(req->op, "bpf-diag")) {
        const char *act = req->arg1[0] ? req->arg1 : "status";
        if (strcmp(act, "start") && strcmp(act, "stop") && strcmp(act, "status")) {
            reply(fd, "ERR", "usage: srm bpf-diag [start|stop|status]");
            return;
        }
        int mutating = strcmp(act, "status") != 0;
        if (mutating && app_peer && !consent_ui) {
            (void)srm_audit(g_paths.audit, peer, pr.pid, "bpf-diag", "deny", "manager_only");
            reply(fd, "ERR", "bpf diagnostic actions are performed by the manager app");
            return;
        }
        if (!mutating) {
            char status[SRM_MAX_LINE] = {0};
            bpf_diag_status(status, sizeof(status));
            (void)srm_audit(g_paths.audit, peer, pr.pid, "bpf-diag", "allow", "status");
            reply(fd, "OK", "%s", status);
            return;
        }
        if (!g_root_exec) {
            (void)srm_audit(g_paths.audit, peer, pr.pid, "bpf-diag", "deny", "no_root_exec");
            reply(fd, "ERR", "bpf diagnostic needs the root executor (start srmd with --root-exec)");
            return;
        }
        char out[SRM_MAX_LINE * 2] = {0};
        char err[256] = {0};
        int rc = !strcmp(act, "start")
                     ? bpf_diag_start(out, sizeof(out), err, sizeof(err))
                     : bpf_diag_stop(out, sizeof(out), err, sizeof(err));
        (void)srm_audit(g_paths.audit, peer, pr.pid, "bpf-diag", rc == 0 ? "allow" : "deny", act);
        if (rc != 0)
            reply(fd, "ERR", "%s", err[0] ? err : "bpf diagnostic action failed");
        else
            reply(fd, "OK", "%s", out[0] ? out : "ok");
        return;
    }
    if (!strcmp(req->op, "zygisk")) {
        const char *act = req->arg1[0] ? req->arg1 : "status";
        int known = !strcmp(act, "status") || !strcmp(act, "start") || !strcmp(act, "stop") ||
                    !strcmp(act, "umount-status") || !strcmp(act, "umount-on") ||
                    !strcmp(act, "umount-off");
        if (!known) {
            reply(fd, "ERR", "usage: srm zygisk [start|stop|status|umount [PKG on|off]]");
            return;
        }
        int mutating = strcmp(act, "status") != 0 && strcmp(act, "umount-status") != 0;
        if (mutating && app_peer && !consent_ui) {
            (void)srm_audit(g_paths.audit, peer, pr.pid, "zygisk", "deny", "manager_only");
            reply(fd, "ERR", "Zygisk actions are performed by the manager app");
            return;
        }
        if (!strcmp(act, "umount-status") || !strcmp(act, "umount-on") ||
            !strcmp(act, "umount-off")) {
            if (zygisk_dir_prepare() != 0) {
                reply(fd, "ERR", "cannot create zygisk state directory: %s", strerror(errno));
                return;
            }
            char upath[SRM_PATH_MAX];
            zygisk_umount_path(upath, sizeof(upath));
            struct zygisk_umount_policy up;
            if (!strcmp(act, "umount-status")) {
                if (zygisk_umount_load(upath, &up) != 0) {
                    reply(fd, "ERR", "cannot read per-app unmount policy: %s", strerror(errno));
                    return;
                }
                char csv[1024] = {0};
                int count = zygisk_umount_list(&up, csv, sizeof(csv));
                (void)srm_audit(g_paths.audit, peer, pr.pid, "zygisk", "allow", "umount-status");
                reply(fd, "OK", "umount=status count=%d apps=%s", count, csv[0] ? csv : "-");
                return;
            }
            const char *pkg = req->arg2;
            if (!srm_package_valid(pkg)) {
                reply(fd, "ERR", "invalid package name");
                return;
            }
            char uerr[192] = {0};
            int on = !strcmp(act, "umount-on");
            if (zygisk_umount_set(upath, pkg, on, uerr, sizeof(uerr)) != 0) {
                reply(fd, "ERR", "%s", uerr[0] ? uerr : "cannot write per-app unmount policy");
                return;
            }
            (void)zygisk_umount_load(upath, &up);
            char csv[1024] = {0};
            int count = zygisk_umount_list(&up, csv, sizeof(csv));
            (void)srm_audit(g_paths.audit, peer, pr.pid, "zygisk", "allow",
                            on ? "umount-on" : "umount-off");
            reply(fd, "OK", "umount=%s pkg=%s count=%d apps=%s", on ? "on" : "off", pkg,
                  count, csv[0] ? csv : "-");
            return;
        }
        if (zygisk_dir_prepare() != 0) {
            reply(fd, "ERR", "cannot create zygisk state directory: %s", strerror(errno));
            return;
        }
        /* The transaction runs privileged work through the root executor and
         * can wait for provider confirmation; release the global state lock so
         * status, ping and session requests stay responsive. */
        unlock_state();
        pthread_mutex_lock(&g_zygisk_lock);
        char zout[SRM_MAX_LINE] = {0};
        char zerr[512] = {0};
        int zrc;
        if (!strcmp(act, "status"))
            zrc = zygisk_status_line(zout, sizeof(zout), zerr, sizeof(zerr));
        else if (!strcmp(act, "start"))
            zrc = zygisk_start_transaction(zout, sizeof(zout), zerr, sizeof(zerr));
        else
            zrc = zygisk_stop_transaction(zout, sizeof(zout), zerr, sizeof(zerr));
        pthread_mutex_unlock(&g_zygisk_lock);
        lock_state();
        (void)srm_audit(g_paths.audit, peer, pr.pid, "zygisk", zrc == 0 ? "allow" : "deny", act);
        if (zrc != 0)
            reply(fd, "ERR", "%s", zerr[0] ? zerr : "zygisk action failed");
        else
            reply(fd, "OK", "%s", zout[0] ? zout : "ok");
        return;
    }
    if (!strcmp(req->op, "grant") || !strcmp(req->op, "deny")) {
        /* Forms: "grant <pkg>" acts on the caller; "grant <uid> <pkg>" needs
         * consent authority — root (or the daemon's root delegation) and the
         * configured manager package, which is itself authenticated by peer
         * credentials. An ordinary app can never grant itself root: consent is
         * an explicit act by the user through the manager. */
        uid_t target = actor;
        const char *gpkg = pkg;
        int delegated = 0;
        char *end = NULL;
        long maybe_uid = strtol(req->arg1, &end, 10);
        int for_other = end && *end == 0 && req->arg2[0];
        if (for_other) {
            target = (uid_t)maybe_uid;
            gpkg = req->arg2;
        }
        if (for_other || app_peer) {
            char root_why[96] = {0};
            if (app_peer ? !consent_ui
                         : !may_authorize_other(peer, &delegated, root_why, sizeof(root_why))) {
                const char *why = app_peer ? "consent_required" : "not_root";
                (void)srm_audit(g_paths.audit, peer, pr.pid, req->op, "deny", why);
                reply(fd, "ERR",
                      app_peer
                          ? "denied: granting root needs explicit user consent in the manager app"
                          : "only uid 0 may authorize other uids (%s)",
                      root_why[0] ? root_why : "denied");
                return;
            }
        }
        if (!srm_package_valid(gpkg)) {
            reply(fd, "ERR", "invalid package");
            return;
        }
        enum srm_decision d = !strcmp(req->op, "grant") ? SRM_ALLOW : SRM_DENY;
        if (srm_policy_set(&g_policy, target, gpkg, d) != 0 ||
            srm_policy_save(&g_policy, g_paths.policy) != 0) {
            reply(fd, "ERR", "policy write failed");
            return;
        }
        lock_state();
        int veto = srm_policy_veto(&g_policy, target, gpkg);
        unlock_state();
        char detail[SRM_PKG_MAX + 64];
        snprintf(detail, sizeof(detail), "%s%s%s%s", gpkg,
                 delegated ? " via=root-delegation" : "",
                 consent_ui ? " via=manager-ui" : "",
                 veto ? " veto=deny-in-force" : "");
        (void)srm_audit(g_paths.audit, peer, pr.pid, req->op, "allow", detail);
        reply(fd, "OK", "%s uid=%u pkg=%s%s%s%s", req->op, (unsigned)target, gpkg,
              delegated ? " via=root-delegation" : "",
              consent_ui ? " via=manager-ui" : "",
              veto ? " (deny veto still in force)" : "");
        return;
    }
    if (!strcmp(req->op, "revoke")) {
        uid_t target = actor;
        int delegated = 0;
        char *end = NULL;
        int named = 0;
        if (req->arg1[0]) {
            long maybe_uid = strtol(req->arg1, &end, 10);
            if (end && *end == 0) {
                named = 1;
                target = (uid_t)maybe_uid;
            }
        }
        if (named || app_peer) {
            char root_why[96] = {0};
            if (app_peer ? !consent_ui
                         : !may_authorize_other(peer, &delegated, root_why, sizeof(root_why))) {
                (void)srm_audit(g_paths.audit, peer, pr.pid, "revoke", "deny",
                                app_peer ? "consent_required" : "not_root");
                reply(fd, "ERR",
                      app_peer ? "denied: revocation needs explicit user consent in the manager app"
                               : "only uid 0 may revoke other uids (%s)",
                      root_why[0] ? root_why : "denied");
                return;
            }
        }
        /* Policy and session rows are state: change them under the lock. */
        lock_state();
        int removed = srm_policy_revoke(&g_policy, target);
        int saverc = srm_policy_save(&g_policy, g_paths.policy);
        /* Revocation also tears down live sessions for that uid: drop their rows
         * here, then stop their root work outside the lock. */
        size_t closed = 0, out = 0;
        uint32_t closed_ids[SRM_MAX_SESSIONS];
        if (saverc == 0) {
            for (size_t i = 0; i < g_session_count; i++) {
                if (g_sessions[i].uid == target) {
                    if (closed < SRM_MAX_SESSIONS) closed_ids[closed] = g_sessions[i].id;
                    closed++;
                    continue;
                }
                if (out != i) g_sessions[out] = g_sessions[i];
                out++;
            }
            g_session_count = out;
        }
        if (closed) sessions_save_locked();
        unlock_state();
        if (saverc != 0) {
            reply(fd, "ERR", "policy write failed");
            return;
        }
        /* Revocation also stops whatever those sessions were running. */
        for (size_t i = 0; i < closed && i < SRM_MAX_SESSIONS; i++) {
            char det[160];
            int st = cancel_session_shell(closed_ids[i], SRM_CANCEL_GRACE_MS, det, sizeof(det));
            char line[192];
            snprintf(line, sizeof(line), "revoked %s", det);
            (void)srm_audit(g_paths.audit, target, 0, "session-terminate", "allow", line);
            if (st < 0)
                (void)srm_audit(g_paths.audit, target, 0, "session-shell-survived", "deny",
                                line);
            drop_module_view(closed_ids[i]);
        }
        char detail[SRM_PATH_MAX + 32];
        snprintf(detail, sizeof(detail), "%s%s", req->arg1,
                 delegated ? " via=root-delegation" : "");
        (void)srm_audit(g_paths.audit, peer, 0, "revoke", "allow", detail);
        reply(fd, "OK", "revoked uid=%u rules=%d sessions_closed=%zu%s",
              (unsigned)target, removed, closed,
              delegated ? " via=root-delegation" : "");
        return;
    }
    if (!strcmp(req->op, "auth")) {
        struct srm_rule rule;
        char dur[40] = "permanent";
        lock_state();
        int have = srm_policy_rule(&g_policy, actor, pkg, &rule) == 0;
        enum srm_decision d = srm_policy_lookup(&g_policy, actor, pkg);
        unlock_state();
        if (have && d == SRM_ALLOW) {
            if (rule.once) snprintf(dur, sizeof(dur), "once");
            else if (rule.expires_at > 0)
                snprintf(dur, sizeof(dur), "until %ld", (long)rule.expires_at);
        }
        (void)srm_audit(g_paths.audit, peer, pr.pid, "auth",
                        d == SRM_ALLOW ? "allow" : "deny", pkg);
        int veto = 0;
        if (d != SRM_ALLOW) {
            lock_state();
            veto = srm_policy_veto(&g_policy, actor, pkg);
            unlock_state();
        }
        if (d == SRM_ALLOW)
            reply(fd, "OK", "allow uid=%u pkg=%s %s", (unsigned)actor, pkg, dur);
        else if (veto)
            reply(fd, "OK", "deny uid=%u pkg=%s veto=deny", (unsigned)actor, pkg);
        else
            reply(fd, "OK", "deny uid=%u pkg=%s", (unsigned)actor, pkg);
        return;
    }
    if (!strcmp(req->op, "undeny")) {
        /* Removing the veto is the only way back to an unexpired grant below it.
         * It acts on the caller's own uid, so it cannot lift anyone else's. */
        const char *upkg = app_peer ? peer_pkg : req->arg1;
        if (!srm_package_valid(upkg)) {
            reply(fd, "ERR", "invalid package");
            return;
        }
        lock_state();
        int removed = srm_policy_clear_deny(&g_policy, actor, upkg);
        int saverc = removed ? srm_policy_save(&g_policy, g_paths.policy) : 0;
        enum srm_decision after = srm_policy_lookup(&g_policy, actor, upkg);
        unlock_state();
        if (saverc != 0) { reply(fd, "ERR", "policy write failed"); return; }
        char det[SRM_PKG_MAX + 48];
        snprintf(det, sizeof(det), "%s removed=%d now=%s", upkg, removed,
                 after == SRM_ALLOW ? "allow" : "deny");
        (void)srm_audit(g_paths.audit, peer, pr.pid, "undeny", "allow", det);
        reply(fd, "OK", "undeny uid=%u pkg=%s removed=%d now=%s", (unsigned)actor, upkg,
              removed, after == SRM_ALLOW ? "allow" : "deny");
        return;
    }
    if (!strcmp(req->op, "open")) {
        lock_state();
        enum srm_decision d = srm_policy_lookup(&g_policy, actor, pkg);
        unlock_state();
        int veto = 0;
        if (d != SRM_ALLOW) {
            lock_state();
            veto = srm_policy_veto(&g_policy, actor, pkg);
            unlock_state();
            char det[SRM_PKG_MAX + 32];
            snprintf(det, sizeof(det), "%s%s", pkg, veto ? " veto=deny" : "");
            (void)srm_audit(g_paths.audit, peer, pr.pid, "open", "deny", det);
            if (veto)
                reply(fd, "ERR",
                      "denied uid=%u pkg=%s: a deny rule for this package is in force and "
                      "it overrides any grant",
                      (unsigned)actor, pkg);
            else
                reply(fd, "ERR",
                      "denied uid=%u pkg=%s: no grant for this app. Approve it in the manager "
                      "(Superuser) and try again.",
                      (unsigned)actor, pkg);
            return;
        }
        /* Every `srm su` opens its own session, so a busy chain can reach the
         * table limit. Evict the least recently used session (and
         * its staged view) instead of refusing new root requests; the eviction is
         * audited like any other teardown. The victim is picked and dropped under
         * the lock; its cancellation runs outside it. The check-and-append is one
         * critical section, so two opens racing on a full table cannot both append
         * and overrun it. */
        uint32_t newid = 0;
        for (int tries = 0; tries <= SRM_MAX_SESSIONS && !newid; tries++) {
            lock_state();
            if (g_session_count < SRM_MAX_SESSIONS) {
                struct srm_session *s = &g_sessions[g_session_count++];
                newid = s->id = g_next_session++;
                s->uid = actor;
                /* The kernel's peer pid is the identity the caller cannot forge;
                 * the root child pid is transient and is not what a session is. */
                s->pid = pr.pid;
                snprintf(s->pkg, sizeof(s->pkg), "%s", pkg);
                time_t open_now = time(NULL);
                s->started = s->last_used = open_now;
                s->approved_until = 0;
                s->grant_expires_at = 0;
                struct srm_rule open_rule;
                if (srm_policy_rule(&g_policy, actor, pkg, &open_rule) == 0 &&
                    open_rule.expires_at > open_now)
                    s->grant_expires_at = open_rule.expires_at;
                sessions_save_locked();
                unlock_state();
                break;
            }
            size_t oldest = 0;
            for (size_t i = 1; i < g_session_count; i++)
                if (g_sessions[i].last_used < g_sessions[oldest].last_used) oldest = i;
            uint32_t victim = g_sessions[oldest].id;
            unlock_state();
            /* Gone already means another request took it; the next pass sees the
             * real count and either appends or evicts the next oldest. */
            (void)session_terminate(victim, "evicted (table full)");
        }
        if (!newid) {
            (void)srm_audit(g_paths.audit, peer, pr.pid, "open", "deny", "no slot");
            reply(fd, "ERR", "no session slot");
            return;
        }
        /* A one-shot grant is spent by the first session it produces: the rule
         * goes to disk without an allow, so the next open is refused. */
        int consumed = 0;
        lock_state();
        struct srm_rule rule;
        if (srm_policy_rule(&g_policy, actor, pkg, &rule) == 0 && rule.once) {
            if (srm_policy_consume(&g_policy, actor, pkg) &&
                srm_policy_save(&g_policy, g_paths.policy) == 0)
                consumed = 1;
        }
        unlock_state();
        if (consumed) {
            char cdet[SRM_PKG_MAX + 32];
            snprintf(cdet, sizeof(cdet), "%s uid=%u session=%u", pkg, (unsigned)actor, newid);
            (void)srm_audit(g_paths.audit, peer, pr.pid, "grant-consumed", "allow", cdet);
        }
        (void)srm_audit(g_paths.audit, peer, pr.pid, "open", "allow", pkg);
        reply(fd, "OK", "session=%u uid=%u pkg=%s pid=%d%s", newid, (unsigned)actor, pkg,
              (int)pr.pid, consumed ? " consumed=once" : "");
        return;
    }
    if (!strcmp(req->op, "session-extend")) {
        /* Explicit, finite consent for one session. Only the manager app (or an
         * administrative shell) may ask; ordinary app peers cannot extend their
         * own lifetime, and traffic never extends anything implicitly. The new
         * deadline never shortens an existing deadline and is always capped by
         * the current allow-rule expiry and the maximum consent window. */
        if (app_peer && !consent_ui) {
            (void)srm_audit(g_paths.audit, peer, pr.pid, req->op, "deny", "manager_only");
            reply(fd, "ERR", "session extension is performed by the manager app");
            return;
        }
        char *end = NULL;
        unsigned long sid_ul = strtoul(req->arg1, &end, 10);
        if (!req->arg1[0] || !end || *end || sid_ul == 0 || sid_ul > 0xffffffffUL) {
            (void)srm_audit(g_paths.audit, peer, pr.pid, req->op, "deny", "bad_session");
            reply(fd, "ERR", "invalid session id");
            return;
        }
        uint32_t id = (uint32_t)sid_ul;
        long secs = 0;
        int once = 0;
        if (parse_duration(req->arg2, &secs, &once) != 0 || once || secs <= 0) {
            (void)srm_audit(g_paths.audit, peer, pr.pid, req->op, "deny", "bad_duration");
            reply(fd, "ERR", "duration must be a positive number of seconds");
            return;
        }
        if (secs > SRM_MAX_SESSION_LIFETIME) {
            (void)srm_audit(g_paths.audit, peer, pr.pid, req->op, "deny", "too_long");
            reply(fd, "ERR", "duration exceeds maximum session lifetime (%lds)",
                  (long)SRM_MAX_SESSION_LIFETIME);
            return;
        }
        time_t now = time(NULL);
        lock_state();
        struct srm_session *s = NULL;
        for (size_t i = 0; i < g_session_count; i++)
            if (g_sessions[i].id == id) { s = &g_sessions[i]; break; }
        if (!s || (app_peer && s->uid != actor)) {
            unlock_state();
            (void)srm_audit(g_paths.audit, peer, pr.pid, req->op, "deny", "not_owner");
            reply(fd, "ERR", "no such session");
            return;
        }
        if (session_is_expired(s, now)) {
            unlock_state();
            (void)srm_audit(g_paths.audit, peer, pr.pid, req->op, "deny", "expired");
            reply(fd, "ERR", "session expired");
            return;
        }
        struct srm_rule rule;
        int have_rule = srm_policy_rule(&g_policy, s->uid, s->pkg, &rule) == 0;
        enum srm_decision d = srm_policy_lookup(&g_policy, s->uid, s->pkg);
        if (!have_rule || d != SRM_ALLOW || (rule.expires_at > 0 && now >= rule.expires_at)) {
            unlock_state();
            (void)srm_audit(g_paths.audit, peer, pr.pid, req->op, "deny", "no_grant");
            reply(fd, "ERR", "session has no active grant");
            return;
        }
        time_t requested = now + secs;
        time_t approved = s->approved_until > requested ? s->approved_until : requested;
        s->grant_expires_at = rule.expires_at > 0 ? rule.expires_at : 0;
        if (s->grant_expires_at > 0 && approved >= s->grant_expires_at)
            approved = s->grant_expires_at;
        s->approved_until = approved;
        sessions_save_locked();
        time_t deadline = 0;
        const char *reason = "approved";
        session_expiry(s, &deadline, &reason);
        long remaining = (long)(deadline - now);
        if (remaining < 0) remaining = 0;
        char why[16];
        snprintf(why, sizeof(why), "%s", reason);
        uid_t owner = s->uid;
        char spkg[SRM_PKG_MAX];
        snprintf(spkg, sizeof(spkg), "%s", s->pkg);
        unlock_state();
        char detail[SRM_PKG_MAX + 128];
        snprintf(detail, sizeof(detail), "%s session=%u seconds=%ld remaining=%ld reason=%s",
                 spkg, id, secs, remaining, why);
        (void)srm_audit(g_paths.audit, owner, pr.pid, "session-extend", "allow", detail);
        reply(fd, "OK", "session=%u expires_at=%ld remaining=%ld reason=%s capped=%d", id,
              (long)deadline, remaining, why, strcmp(why, "approved") != 0);
        return;
    }
    if (!strcmp(req->op, "request")) {
        /* KernelSU-Next shape: a package with no rule asks and waits for the user
         * for --request-timeout seconds. A request is not a session and grants
         * nothing; it is a row the manager can approve or reject, and the reaper
         * denies it with an audit line when the deadline passes. */
        if (!srm_package_valid(pkg)) {
            reply(fd, "ERR", "invalid package");
            return;
        }
        long want = 0;
        int want_once = 0;
        if (parse_duration(req->arg2, &want, &want_once) != 0) {
            reply(fd, "ERR", "duration must be 'once' or a number of seconds");
            return;
        }
        lock_state();
        enum srm_decision d = srm_policy_lookup(&g_policy, actor, pkg);
        unlock_state();
        if (d == SRM_ALLOW) {
            (void)srm_audit(g_paths.audit, peer, pr.pid, "request", "allow", pkg);
            reply(fd, "OK", "approved uid=%u pkg=%s", (unsigned)actor, pkg);
            return;
        }
        /* A vetoed package is not prompted at all: a deny rule outranks a request
         * the same way it outranks a grant. */
        lock_state();
        int veto = srm_policy_veto(&g_policy, actor, pkg);
        unlock_state();
        if (veto) {
            (void)srm_audit(g_paths.audit, peer, pr.pid, "request", "deny", "veto=deny");
            reply(fd, "ERR",
                  "denied uid=%u pkg=%s: a deny rule for this package is in force; remove it "
                  "before asking again",
                  (unsigned)actor, pkg);
            return;
        }
        uint32_t id = 0;
        long left = 0;
        lock_state();
        for (size_t i = 0; i < g_pending_count; i++) {
            if (g_pending[i].uid == actor && !strcmp(g_pending[i].pkg, pkg)) {
                id = g_pending[i].id;
                left = (long)(g_pending[i].deadline - time(NULL));
                break;
            }
        }
        if (!id) {
            if (g_pending_count >= SRM_MAX_PENDING) {
                /* A full table must not block a new app: the oldest row goes. */
                memmove(&g_pending[0], &g_pending[1],
                        (g_pending_count - 1) * sizeof(g_pending[0]));
                g_pending_count--;
            }
            struct srm_pending *p = &g_pending[g_pending_count++];
            memset(p, 0, sizeof(*p));
            p->id = g_next_request++;
            p->uid = actor;
            snprintf(p->pkg, sizeof(p->pkg), "%s", pkg);
            p->asked = time(NULL);
            p->deadline = p->asked + g_req_timeout;
            id = p->id;
            left = g_req_timeout;
        }
        for (size_t i = 0; i < g_pending_count; i++) {
            if (g_pending[i].id != id) continue;
            g_pending[i].want_secs = want;
            g_pending[i].want_once = want_once;
            break;
        }
        unlock_state();
        char dt[24];
        dur_text(want, want_once, dt, sizeof(dt));
        char det[SRM_PKG_MAX + 80];
        snprintf(det, sizeof(det), "%s id=%u timeout=%ds want=%s", pkg, id, g_req_timeout, dt);
        (void)srm_audit(g_paths.audit, peer, pr.pid, "request", "pending", det);
        reply(fd, "OK", "pending=%u left=%lds timeout=%ds want=%s uid=%u pkg=%s", id, left,
              g_req_timeout, dt, (unsigned)actor, pkg);
        return;
    }
    if (!strcmp(req->op, "pending")) {
        char line[SRM_MAX_LINE] = {0};
        size_t off = 0;
        lock_state();
        size_t n = g_pending_count;
        time_t now = time(NULL);
        for (size_t i = 0; i < n && off < sizeof(line); i++) {
            long l = (long)(g_pending[i].deadline - now);
            if (l < 0) l = 0;
            char dt[24];
            dur_text(g_pending[i].want_secs, g_pending[i].want_once, dt, sizeof(dt));
            int w = snprintf(line + off, sizeof(line) - off, "%u:%u:%s:%lds:%s ",
                             g_pending[i].id, (unsigned)g_pending[i].uid, g_pending[i].pkg, l, dt);
            if (w < 0) break;
            off += (size_t)w;
        }
        unlock_state();
        reply(fd, "OK", "count=%zu %s", n, line);
        return;
    }
    if (!strcmp(req->op, "approve") || !strcmp(req->op, "reject")) {
        /* The decision on a request. Approval writes an allow rule, rejection a
         * deny rule: both are policy, so both outlive this daemon. */
        uint32_t id = (uint32_t)strtoul(req->arg1, NULL, 10);
        lock_state();
        struct srm_pending *p = NULL;
        for (size_t i = 0; i < g_pending_count; i++)
            if (g_pending[i].id == id) { p = &g_pending[i]; break; }
        if (!p) { unlock_state(); reply(fd, "ERR", "no such request"); return; }
        uid_t target = p->uid;
        char rpkg[SRM_PKG_MAX];
        snprintf(rpkg, sizeof(rpkg), "%s", p->pkg);
        unlock_state();
        int delegated = 0;
        if (target != actor) {
            char root_why[96] = {0};
            if (app_peer ? !consent_ui
                         : !may_authorize_other(peer, &delegated, root_why, sizeof(root_why))) {
                (void)srm_audit(g_paths.audit, peer, pr.pid, req->op, "deny",
                                app_peer ? "consent_required" : "not_root");
                reply(fd, "ERR",
                      app_peer
                          ? "denied: deciding another uid's request needs the manager app"
                          : "only uid 0 may decide another uid's request (%s)",
                      root_why[0] ? root_why : "denied");
                return;
            }
        }
        int approve = !strcmp(req->op, "approve");
        long dur = 0;
        int once = 0;
        if (parse_duration(req->arg2, &dur, &once) != 0) {
            reply(fd, "ERR", "duration must be 'once' or a number of seconds");
            return;
        }
        time_t expires = dur > 0 ? time(NULL) + dur : 0;
        if (srm_policy_set_full(&g_policy, target, rpkg, approve ? SRM_ALLOW : SRM_DENY,
                                expires, once) != 0 ||
            srm_policy_save(&g_policy, g_paths.policy) != 0) {
            reply(fd, "ERR", "policy write failed");
            return;
        }
        lock_state();
        size_t out = 0;
        for (size_t i = 0; i < g_pending_count; i++) {
            if (g_pending[i].id == id) continue;
            if (out != i) g_pending[out] = g_pending[i];
            out++;
        }
        g_pending_count = out;
        unlock_state();
        char dt[24];
        dur_text(approve ? dur : 0, approve ? once : 0, dt, sizeof(dt));
        char det[SRM_PKG_MAX + 96];
        snprintf(det, sizeof(det), "%s uid=%u request=%u %s%s", rpkg, (unsigned)target, id, dt,
                 delegated ? " via=root-delegation" : "");
        (void)srm_audit(g_paths.audit, peer, pr.pid, approve ? "approve" : "request-rejected",
                        "allow", det);
        reply(fd, "OK", "%s uid=%u pkg=%s request=%u %s", approve ? "approved" : "rejected",
              (unsigned)target, rpkg, id, dt);
        return;
    }
    if (!strcmp(req->op, "selinux")) {
        char before[32] = {0};
        (void)selinux_read(before, sizeof(before));
        const char *mode = req->arg1[0] ? req->arg1 : "get";
        int before_probe_errno = 0;
        const char *before_eff = selinux_effective_name(before, &before_probe_errno);
        if (!strcmp(mode, "-") || !strcmp(mode, "get")) {
            (void)srm_audit(g_paths.audit, peer, pr.pid, "selinux", "allow", "get");
            reply(fd, "OK", "mode=%s value=%s effective=%s probe_errno=%d",
                  selinux_mode_name(before), before, before_eff,
                  before_probe_errno);
            return;
        }
        int value = 0;
        if (selinux_value(mode, &value) != 0) {
            (void)srm_audit(g_paths.audit, peer, pr.pid, "selinux", "deny", "bad mode");
            reply(fd, "ERR", "usage: srm selinux [get|permissive|enforcing]");
            return;
        }
        /* Changing the device-wide mode is a manager decision, like a module
         * action or an approval: an app peer must come through the manager UI. */
        if (app_peer && !consent_ui) {
            (void)srm_audit(g_paths.audit, peer, pr.pid, "selinux", "deny", "manager_only");
            reply(fd, "ERR", "SELinux mode is changed by the manager app");
            return;
        }
        char log[SRM_MAX_LINE * 3] = {0};
        char err[160] = {0};
        int rc = 0;
        int have_before = strcmp(before, "unavailable") != 0;
        int already = have_before && (before[0] == '1') == value;
        int effective_allowed = value == 0 && have_before && before[0] == '1' &&
                                !strcmp(before_eff, "permissive");
        if (already) {
            /* Already in the requested mode: do not run a store for nothing. */
            snprintf(log, sizeof(log), "STEP already %s\n", selinux_mode_name(before));
        } else if (effective_allowed) {
            /* The R5 AVC-node allow is active: report it instead of refusing
             * or touching the unsafe kernel enforcing word. */
            snprintf(log, sizeof(log),
                     "STEP effective permissive active: AVC node allow (probe_errno=%d)\n",
                     before_probe_errno);
        } else if (value == 0) {
            /* See the note above: no safe permissive write exists yet. */
            snprintf(log, sizeof(log),
                     "STEP permissive refused: kernel word route unsafe on this image; "
                     "no effective AVC-node allow active (probe_errno=%d)\n",
                     before_probe_errno);
            snprintf(err, sizeof(err),
                     "permissive needs the kernel word or an active AVC-node allow; see evidence/phantom");
            rc = -1;
        } else if (!g_root_exec) {
            snprintf(err, sizeof(err),
                     "no root executor: the mode write needs the uid-0 child");
            rc = -1;
        } else {
            /* Permissive -> enforcing is the ordinary sysfs write: the policy
             * check cannot refuse it while the kernel is permissive. */
            rc = priv_selinux_set(value, log, sizeof(log), err, sizeof(err));
        }
        char after[32] = {0};
        (void)selinux_read(after, sizeof(after));
        int after_probe_errno = 0;
        const char *after_eff = selinux_effective_name(after, &after_probe_errno);
        (void)srm_audit(g_paths.audit, peer, pr.pid, "selinux", rc == 0 ? "allow" : "deny", mode);
        if (rc != 0) {
            reply(fd, "ERR", "%s mode=%s value=%s effective=%s probe_errno=%d\n%s",
                  err[0] ? err : "write failed", selinux_mode_name(after), after,
                  after_eff, after_probe_errno, log);
            return;
        }
        reply(fd, "OK", "requested=%s mode=%s value=%s effective=%s probe_errno=%d\n%s",
              mode, selinux_mode_name(after), after, after_eff,
              after_probe_errno, log);
        return;
    }
    if (!strcmp(req->op, "jailbreak")) {
        const char *act = req->arg1[0] ? req->arg1 : "status";
        int known = !strcmp(act, "status") || !strcmp(act, "overlay-on") ||
                    !strcmp(act, "overlay-off") || !strcmp(act, "adb-root-on") ||
                    !strcmp(act, "adb-root-off") || !strcmp(act, "activate") ||
                    !strcmp(act, "policy-save") || !strcmp(act, "policy-generate");
        if (!known) {
            reply(fd, "ERR", "usage: srm jailbreak [status|activate|generate|save|overlay on|off|adb-root on|off]");
            return;
        }
        int mutating = strcmp(act, "status") != 0;
        if (mutating && app_peer && !consent_ui) {
            (void)srm_audit(g_paths.audit, peer, pr.pid, "jailbreak", "deny", "manager_only");
            reply(fd, "ERR", "jailbreak actions are performed by the manager app");
            return;
        }
        if (!g_root_exec) {
            (void)srm_audit(g_paths.audit, peer, pr.pid, "jailbreak", "deny", "no_root_exec");
            reply(fd, "ERR", "jailbreak needs the root executor (start srmd with --root-exec)");
            return;
        }
        char out[SRM_MAX_LINE * 4] = {0};
        char result[SRM_MAX_LINE] = {0};
        int rc;
        /* The root executor is single-slot: a status call can wait for a long
         * authorized session's shell. Release the global session lock so ping,
         * sessions, extend and close stay responsive while that call runs. */
        unlock_state();
        pthread_mutex_lock(&g_jb_lock);
        if (!strcmp(act, "activate"))
            rc = jb_activate_sequence(0, result, sizeof(result));
        else
            rc = jb_run(act, out, sizeof(out), result, sizeof(result));
        pthread_mutex_unlock(&g_jb_lock);
        lock_state();
        if (rc == 0 && !strcmp(act, "activate") && !strcmp(req->arg2, "allow-shell")) {
            size_t rl = strlen(result);
            if (rl + 16 < sizeof(result))
                snprintf(result + rl, sizeof(result) - rl, " allow_shell=on");
        }
        (void)srm_audit(g_paths.audit, peer, pr.pid, "jailbreak", rc == 0 ? "allow" : "deny", act);
        if (rc != 0)
            reply(fd, "ERR", "%s", result[0] ? result : "jailbreak action failed");
        else
            reply(fd, "OK", "%s", result[0] ? result : "ok");
        return;
    }
    if (!strcmp(req->op, "profile-list") || !strcmp(req->op, "profile-get") ||
        !strcmp(req->op, "profile-set") || !strcmp(req->op, "profile-reset")) {
        if (app_peer && !consent_ui) {
            (void)srm_audit(g_paths.audit, peer, pr.pid, req->op, "deny", "manager_only");
            reply(fd, "ERR", "root profiles are managed by the manager app or an administrative shell");
            return;
        }
        char ppath[SRM_PATH_MAX];
        snprintf(ppath, sizeof(ppath), "%s/profiles.conf", g_paths.db);
        struct srm_profiles profs;
        srm_profiles_init(&profs);
        char perr[192] = {0};
        if (srm_profiles_load(&profs, ppath, perr, sizeof(perr)) != 0) {
            srm_profiles_free(&profs);
            (void)srm_audit(g_paths.audit, peer, pr.pid, req->op, "deny", "bad_profile_store");
            reply(fd, "ERR", "root profile store is invalid: %s",
                  perr[0] ? perr : "parse error");
            return;
        }
        if (!strcmp(req->op, "profile-list")) {
            char entries[SRM_MAX_LINE - 32] = {0};
            size_t eo = 0;
            int count = 0, truncated = 0;
            struct srm_root_profile defroot;
            srm_profiles_resolve(&profs, "default", &defroot);
            int defcustom = srm_profiles_find(&profs, "default") != NULL;
            append_profile_entry(entries, sizeof(entries), &eo, &count, "default",
                                 &defroot, defcustom, &truncated);
            for (size_t i = 0; i < profs.count; i++) {
                if (!strcmp(profs.items[i].key, "default")) continue;
                append_profile_entry(entries, sizeof(entries), &eo, &count,
                                     profs.items[i].key, &profs.items[i].root, 1,
                                     &truncated);
            }
            srm_profiles_free(&profs);
            (void)srm_audit(g_paths.audit, peer, pr.pid, "profile-list", "allow", "read");
            reply(fd, "OK", "count=%d truncated=%d %s", count, truncated, entries);
            return;
        }
        if (!srm_profile_key_valid(req->arg1)) {
            srm_profiles_free(&profs);
            reply(fd, "ERR", "invalid profile key (use 'default' or a package name)");
            return;
        }
        const char *key = req->arg1;
        if (!strcmp(req->op, "profile-get")) {
            struct srm_root_profile root;
            srm_profiles_resolve(&profs, key, &root);
            int custom = srm_profiles_find(&profs, key) != NULL;
            srm_profiles_free(&profs);
            char line[1024];
            if (srm_profile_line(key, &root, custom, line, sizeof(line)) != 0) {
                reply(fd, "ERR", "cannot format profile");
                return;
            }
            (void)srm_audit(g_paths.audit, peer, pr.pid, "profile-get", "allow", key);
            reply(fd, "OK", "%s", line);
            return;
        }
        if (!strcmp(req->op, "profile-set")) {
            if (!req->cmd[0]) {
                srm_profiles_free(&profs);
                reply(fd, "ERR", "missing profile specification");
                return;
            }
            struct srm_root_profile root;
            char ierr[160] = {0};
            if (srm_root_profile_parse(&root, req->cmd, ierr, sizeof(ierr)) != 0) {
                srm_profiles_free(&profs);
                (void)srm_audit(g_paths.audit, peer, pr.pid, "profile-set", "deny",
                                ierr[0] ? ierr : "invalid profile");
                reply(fd, "ERR", "invalid profile: %s", ierr[0] ? ierr : "bad value");
                return;
            }
            if (srm_profiles_set(&profs, key, &root) != 0 ||
                srm_profiles_save(&profs, ppath) != 0) {
                srm_profiles_free(&profs);
                (void)srm_audit(g_paths.audit, peer, pr.pid, "profile-set", "deny", "save_failed");
                reply(fd, "ERR", "cannot save root profile store");
                return;
            }
            srm_profiles_free(&profs);
            char line[1024];
            if (srm_profile_line(key, &root, 1, line, sizeof(line)) != 0) {
                reply(fd, "ERR", "cannot format profile");
                return;
            }
            (void)srm_audit(g_paths.audit, peer, pr.pid, "profile-set", "allow", key);
            reply(fd, "OK", "%s", line);
            return;
        }
        /* profile-reset */
        int removed = srm_profiles_remove(&profs, key);
        if (removed && srm_profiles_save(&profs, ppath) != 0) {
            srm_profiles_free(&profs);
            (void)srm_audit(g_paths.audit, peer, pr.pid, "profile-reset", "deny", "save_failed");
            reply(fd, "ERR", "cannot save root profile store");
            return;
        }
        srm_profiles_free(&profs);
        char det[SRM_PKG_MAX + 16];
        snprintf(det, sizeof(det), "%s removed=%d", key, removed);
        (void)srm_audit(g_paths.audit, peer, pr.pid, "profile-reset", "allow", det);
        reply(fd, "OK", "reset key=%s removed=%d", key, removed);
        return;
    }
    if (!strcmp(req->op, "shell")) {
        uint32_t id = (uint32_t)strtoul(req->arg1, NULL, 10);
        const char *command = req->cmd[0] ? req->cmd : req->arg2;
        char decoded_cmd[SRM_MAX_LINE * 2];
        if (!strncmp(command, "__B64__ ", 8)) {
            if (b64_decode(command + 8, decoded_cmd, sizeof(decoded_cmd)) != 0) {
                (void)srm_audit(g_paths.audit, peer, pr.pid, "shell", "deny", "bad_b64");
                reply(fd, "ERR", "bad command encoding");
                return;
            }
            command = decoded_cmd;
        }
        struct srm_su_opts su_opts;
        const char *su_cmd = command;
        int spp = srm_su_decode_payload(command, &su_opts, &su_cmd);
        if (spp < 0) {
            (void)srm_audit(g_paths.audit, peer, pr.pid, "shell", "deny", "bad_su_options");
            reply(fd, "ERR", "bad su options");
            return;
        }
        if (spp == 0) srm_su_opts_init(&su_opts);
        command = su_cmd;
        pid_t caller_pid = pr.pid > 0 ? pr.pid : req->pid;
        lock_state();
        struct srm_session *s = session_find(id);
        if (!s || s->uid != actor) {
            unlock_state();
            (void)srm_audit(g_paths.audit, peer, pr.pid, "shell", "deny", "no_session");
            reply(fd, "ERR", "no session");
            return;
        }
        s->last_used = time(NULL);
        s->pid = pr.pid;
        char session_pkg[SRM_PKG_MAX];
        snprintf(session_pkg, sizeof(session_pkg), "%s", s->pkg[0] ? s->pkg : peer_pkg);
        unlock_state();
        char ppath[SRM_PATH_MAX];
        snprintf(ppath, sizeof(ppath), "%s/profiles.conf", g_paths.db);
        struct srm_profiles profs;
        srm_profiles_init(&profs);
        char perr[192] = {0};
        if (srm_profiles_load(&profs, ppath, perr, sizeof(perr)) != 0) {
            srm_profiles_free(&profs);
            (void)srm_audit(g_paths.audit, peer, pr.pid, "shell", "deny", "bad_profile_store");
            reply(fd, "ERR", "root profile store is invalid: %s",
                  perr[0] ? perr : "parse error");
            return;
        }
        struct srm_su_exec su_exec;
        srm_su_resolve(&profs, session_pkg, &su_opts, caller_pid, &su_exec);
        srm_profiles_free(&profs);
        char viewdir[SRM_PATH_MAX];
        char why[160];
        int view = prepare_module_view(id, viewdir, sizeof(viewdir), why, sizeof(why));
        char full[SRM_MAX_LINE * 2];
        if (view == 1) {
            char ids[64][SRM_ID_MAX];
            int n = enabled_module_ids(ids, 64);
            size_t off = (size_t)snprintf(full, sizeof(full),
                                          "export SRM_MODULE_ROOT='%s'; export PATH=", viewdir);
            /* Each entry must be separated by ':' — without it the entries merge
             * into one bogus path and a module's own executables are unreachable. */
            for (int i = 0; i < n && off + 64 < sizeof(full); i++) {
                /* Only modules that ship system/bin get a PATH entry: a module
                 * without a system/ tree stages nothing, so an entry for it would
                 * point at a directory that does not exist (seen with bindhosts and
                 * Tricky Store, which keep their files at the module root). */
                char bindir[SRM_PATH_MAX];
                snprintf(bindir, sizeof(bindir), "%s/%s/system/bin", g_paths.modules, ids[i]);
                if (access(bindir, X_OK) != 0) continue;
                off += (size_t)snprintf(full + off, sizeof(full) - off,
                                        "'%s/%s/system/bin':", viewdir, ids[i]);
            }
            if (off + 32 < sizeof(full))
                snprintf(full + off, sizeof(full) - off, "\"$PATH\"; %s",
                         command && *command ? command : "id");
            command = full;
        } else if (view < 0) {
            (void)srm_audit(g_paths.audit, peer, 0, "module-view", "deny", why);
            reply(fd, "ERR", "module view unavailable: %s", why);
            return;
        }
        /* Staging the view is a root round trip; the session can expire (or be
         * revoked, or evicted) while it runs. Re-check before any root work
         * starts, otherwise the command would run with no session left to stop
         * it — a session that expired before start would silently leak a uid-0
         * process. */
        lock_state();
        struct srm_session *live_s = session_find(id);
        int still = live_s && live_s->uid == actor;
        if (still) live_s->last_used = time(NULL);
        unlock_state();
        if (!still) {
            (void)srm_audit(g_paths.audit, peer, 0, "shell", "deny",
                            "session gone before start");
            reply(fd, "ERR", "session expired");
            return;
        }

        int code;
        if (fds[0] < 0 && fds[1] < 0 && fds[2] < 0) {
            /* No SCM_RIGHTS (TCP transport): run it and return the output.
             * Per-connection buffer: workers run concurrently. Retain at most
             * SRM_SHELL_CAPTURE_MAX bytes so the escaped reply always fits the
             * 4096-byte protocol body, but keep draining the pipe to EOF. */
            char outbuf[1537] = {0};
            struct shell_end end;
            code = spawn_capture_watch(command, outbuf, sizeof(outbuf), fd, id, 1,
                                       &su_exec, &end);
            if (end.client_gone) {
                /* The client that owns this session was killed: end the session
                 * and its root work rather than keep a grant nobody holds. The
                 * teardown detail already carries the measured tree outcome. */
                (void)srm_audit(g_paths.audit, peer, 0, "shell", "deny", "client disconnected");
                session_terminate_with(id, "client disconnected", end.detail);
                return;
            }
            char esc[sizeof(outbuf) * 2];
            size_t o = 0;
            for (size_t i = 0; i < end.retained && o + 3 < sizeof(esc); i++) {
                unsigned char c = (unsigned char)outbuf[i];
                if (c == '\n') { esc[o++] = '\\'; esc[o++] = 'n'; }
                else if (c == 0) esc[o++] = '?';
                else esc[o++] = (char)c;
            }
            esc[o] = 0;
            char adet[160];
            snprintf(adet, sizeof(adet), "session=%u exit=%d truncated=%d bytes=%llu", id, code,
                     end.truncated, end.total);
            (void)srm_audit(g_paths.audit, peer, 0, "shell", "allow", adet);
            /* A root shell that had to be killed is not a session any more: the
             * grant dies with it, so the staged module view goes too. */
            int killed = code < 0 && session_terminate(id, "shell child killed");
            reply(fd, "OK", "exit=%d session=%u terminated=%d truncated=%d total=%llu out=%s",
                  code, id, killed ? 1 : 0, end.truncated, end.total, esc);
            return;
        }
        code = spawn_with_fds(fds, command, peer, id, 1, &su_exec);
        char fdet[80];
        snprintf(fdet, sizeof(fdet), "session=%u exit=%d", id, code);
        (void)srm_audit(g_paths.audit, peer, 0, "shell", "allow", fdet);
        int killed = code < 0 && session_terminate(id, "shell child killed");
        reply(fd, "OK", "exit=%d session=%u terminated=%d", code, id, killed ? 1 : 0);
        return;
    }
    if (!strcmp(req->op, "sessions")) {
        /* Old clients read only "id:uid:pkg" rows. Remaining time and the reason
         * ride in separate "meta:<id>:left=<sec>:reason=<why>" tokens that an
         * old parser ignores. Unlimited sessions report left=0 and
         * reason=unlimited. */
        char line[SRM_MAX_LINE] = {0};
        size_t off = 0, listed = 0;
        time_t now = time(NULL);
        for (size_t i = 0; i < g_session_count; i++) {
            /* An app sees only its own sessions; the administrative path sees all. */
            if (app_peer && g_sessions[i].uid != actor) continue;
            int n = snprintf(line + off, sizeof(line) - off, "%u:%u:%s ",
                             g_sessions[i].id, (unsigned)g_sessions[i].uid,
                             g_sessions[i].pkg);
            if (n < 0 || (size_t)n >= sizeof(line) - off) break;
            off += (size_t)n;
            listed++;
        }
        size_t metas = 0;
        for (size_t i = 0; i < g_session_count && metas < listed; i++) {
            if (app_peer && g_sessions[i].uid != actor) continue;
            time_t deadline = 0;
            const char *reason = "unlimited";
            session_expiry(&g_sessions[i], &deadline, &reason);
            long left = (long)(deadline - now);
            if (left < 0) left = 0;
            int n = snprintf(line + off, sizeof(line) - off, "meta:%u:left=%ld:reason=%s ",
                             g_sessions[i].id, left, reason);
            if (n < 0 || (size_t)n >= sizeof(line) - off) break;
            off += (size_t)n;
            metas++;
        }
        reply(fd, "OK", "count=%zu %s", g_session_count, line);
        return;
    }
    if (!strcmp(req->op, "close")) {
        uint32_t id = (uint32_t)strtoul(req->arg1, NULL, 10);
        if (app_peer) {
            struct srm_session *own = session_find(id);
            if (!own || own->uid != actor) {
                (void)srm_audit(g_paths.audit, peer, pr.pid, "close", "deny", "not_owner");
                reply(fd, "ERR", "no such session");
                return;
            }
        }
        int found = session_terminate(id, "closed");   /* stops its root work too */
        (void)srm_audit(g_paths.audit, peer, 0, "close", found ? "allow" : "deny", req->arg1);
        if (!found) { reply(fd, "ERR", "no such session"); return; }
        reply(fd, "OK", "closed=%u", id);
        return;
    }
    if (!strncmp(req->op, "module-", 7)) {
        /* Module actions are authorized session actions: the manager opens a
         * session first and names it in the request (srm sends SRM_SESSION). */
        if (app_peer && !consent_ui) {
            (void)srm_audit(g_paths.audit, peer, pr.pid, req->op, "deny", "manager_only");
            reply(fd, "ERR", "module actions are performed by the manager app");
            return;
        }
        uint32_t sid = (uint32_t)strtoul(req->arg3, NULL, 10);
        struct srm_session *ms = session_find(sid);
        if (!ms || ms->uid != actor) {
            (void)srm_audit(g_paths.audit, peer, 0, req->op, "deny", "no_session");
            reply(fd, "ERR", "module actions need an authorized session (SRM_SESSION)");
            return;
        }
    }
    if (!strcmp(req->op, "module-list")) {
        char ids[32][SRM_ID_MAX];
        int n = srm_module_list(g_paths.modules, ids, 32);
        if (n < 0) { reply(fd, "ERR", "cannot list modules"); return; }
        char line[SRM_MAX_LINE] = {0};
        size_t off = 0;
        for (int i = 0; i < n && off < sizeof(line); i++) {
            struct srm_module_prop prop;
            char dir[SRM_PATH_MAX];
            snprintf(dir, sizeof(dir), "%s/%s", g_paths.modules, ids[i]);
            const char *state = "enabled";
            char flag[SRM_PATH_MAX], remove_flag[SRM_PATH_MAX];
            snprintf(flag, sizeof(flag), "%s/disable", dir);
            snprintf(remove_flag, sizeof(remove_flag), "%s/remove", dir);
            if (access(flag, F_OK) == 0) state = "disabled";
            if (access(remove_flag, F_OK) == 0) state = "remove-pending";
            int ok = srm_module_prop_read(dir, &prop) == 0;
            char flags[64] = {0};
            if (srm_module_is_metamodule(dir)) strncat(flags, ":metamodule", sizeof(flags) - strlen(flags) - 1);
            if (srm_module_has_action(dir)) strncat(flags, ":action", sizeof(flags) - strlen(flags) - 1);
            if (srm_module_has_webroot(dir)) strncat(flags, ":webroot", sizeof(flags) - strlen(flags) - 1);
            if (srm_module_has_zygisk(dir)) strncat(flags, ":zygisk", sizeof(flags) - strlen(flags) - 1);
            if (srm_module_has_zygisk_legacy(dir)) strncat(flags, ":zygisk-legacy", sizeof(flags) - strlen(flags) - 1);
            /* Versions such as "v2.7 (439-release)" contain spaces; encode the
             * field so the space-separated row keeps its trailing flags. */
            char ev[1024];
            url_encode(ok ? prop.version : "?", ev, sizeof(ev));
            int m = snprintf(line + off, sizeof(line) - off, "%s:%s:%s%s ", ids[i],
                             state, ev, flags);
            if (m < 0) break;
            off += (size_t)m;
        }
                    reply(fd, "OK", "count=%d %s", n, line);
        return;
    }
    if (!strcmp(req->op, "module-info")) {
        const char *id = req->arg1;
        if (!srm_module_id_valid(id)) {
            reply(fd, "ERR", "invalid module id");
            return;
        }
        char dir[SRM_PATH_MAX];
        snprintf(dir, sizeof(dir), "%s/%s", g_paths.modules, id);
        struct stat st;
        if (stat(dir, &st) != 0 || !S_ISDIR(st.st_mode)) {
            reply(fd, "ERR", "module not installed");
            return;
        }
        struct srm_module_prop prop;
        if (srm_module_prop_read(dir, &prop) != 0) {
            reply(fd, "ERR", "module.prop missing or invalid");
            return;
        }
        const char *state = "enabled";
        char flag[SRM_PATH_MAX];
        snprintf(flag, sizeof(flag), "%s/disable", dir);
        if (access(flag, F_OK) == 0) state = "disabled";
        snprintf(flag, sizeof(flag), "%s/remove", dir);
        if (access(flag, F_OK) == 0) state = "remove-pending";
        char ev[1024], en[1024], ea[1024], ed[1024], edir[SRM_PATH_MAX * 3];
        char eicon[SRM_PATH_MAX * 3] = {0};
        char eactionicon[SRM_PATH_MAX * 3] = {0};
        char eupdatejson[SRM_PATH_MAX * 3] = {0};
        url_encode(prop.version, ev, sizeof(ev));
        url_encode(prop.name, en, sizeof(en));
        url_encode(prop.author, ea, sizeof(ea));
        url_encode(prop.description, ed, sizeof(ed));
        url_encode(dir, edir, sizeof(edir));
        if (prop.webui_icon[0]) {
            char icon_path[SRM_PATH_MAX];
            if (srm_module_webui_icon_path(dir, prop.webui_icon, icon_path,
                                           sizeof(icon_path)) == 0)
                url_encode(icon_path, eicon, sizeof(eicon));
        }
        if (prop.action_icon[0]) {
            char icon_path[SRM_PATH_MAX];
            if (srm_module_webui_icon_path(dir, prop.action_icon, icon_path,
                                           sizeof(icon_path)) == 0)
                url_encode(icon_path, eactionicon, sizeof(eactionicon));
        }
        if (prop.update_json[0])
            url_encode(prop.update_json, eupdatejson, sizeof(eupdatejson));
        char metrics[96] = {0};
        long long dir_size = 0, dir_mtime = 0;
        if (srm_module_dir_metrics(dir, &dir_size, &dir_mtime) == 0) {
            char updated[32] = {0};
            if (dir_mtime > 0) {
                time_t t = (time_t)dir_mtime;
                struct tm tmv;
                if (gmtime_r(&t, &tmv) != NULL)
                    (void)strftime(updated, sizeof(updated), "%Y-%m-%dT%H:%M:%SZ", &tmv);
            }
            if (updated[0])
                snprintf(metrics, sizeof(metrics), " size=%lld updatedAt=%s", dir_size, updated);
            else
                snprintf(metrics, sizeof(metrics), " size=%lld", dir_size);
        }
        reply(fd, "OK",
              "id=%s state=%s version=%s versionCode=%s name=%s author=%s description=%s "
              "dir=%s metamodule=%d action=%d web=%d zygisk=%d zygisk_legacy=%d "
              "webuiIcon=%s actionIcon=%s updateJson=%s%s",
              id, state, ev, prop.version_code, en, ea, ed, edir,
              srm_module_is_metamodule(dir), srm_module_has_action(dir),
              srm_module_has_webroot(dir),
              srm_module_has_zygisk(dir), srm_module_has_zygisk_legacy(dir), eicon,
              eactionicon, eupdatejson, metrics);
        return;
    }
    if (!strcmp(req->op, "module-install")) {
        char err[128] = {0};
        char who[SRM_PKG_MAX];
        snprintf(who, sizeof(who), "uid=%u", (unsigned)peer);
        struct stat mst;
        int is_zip = stat(req->arg1, &mst) == 0 && S_ISREG(mst.st_mode);
        if (g_root_exec) {
            /* Copy, chmod and rename run in the uid-0 child; a ZIP goes through
             * tools/module_install.sh (KernelSU installer semantics). */
            char risk_pause[1024] = {0};
            int risk_confirmed = 0;
            if (is_zip) {
                char cfg_root[SRM_PATH_MAX];
                if (srm_module_config_root(g_paths.modules, cfg_root,
                                           sizeof(cfg_root)) == 0 &&
                    srm_risk_enabled(cfg_root) &&
                    !risk_gate_zip(fd, peer, req->arg1, risk_pause,
                                   sizeof(risk_pause), &risk_confirmed))
                    return;
            }
            char log[SRM_MAX_LINE * 3] = {0};
            int irc = is_zip
                ? priv_module_install_zip(req->arg1, who, log, sizeof(log), err, sizeof(err))
                : priv_module_install(req->arg1, who, log, sizeof(log), err, sizeof(err));
            if (irc != 0) {
                (void)srm_audit(g_paths.audit, peer, 0, "module-install", "deny", err);
                reply(fd, "ERR", "%s\n%s", err[0] ? err : "install failed", log);
                return;
            }
            char okbody[SRM_MAX_LINE], eokbody[SRM_MAX_LINE];
            if (risk_confirmed) {
                char det[SRM_PATH_MAX + 64];
                snprintf(det, sizeof(det), "%s risk=confirmed", req->arg1);
                (void)srm_audit(g_paths.audit, peer, 0, "module-install", "allow", det);
                snprintf(okbody, sizeof(okbody),
                         "installed from=%s\n%s\n"
                         "✅ Installation allowed after user confirmation.\n%s",
                         req->arg1, risk_pause, log);
            } else {
                (void)srm_audit(g_paths.audit, peer, 0, "module-install", "allow", req->arg1);
                snprintf(okbody, sizeof(okbody), "installed from=%s\n%s", req->arg1, log);
            }
            risk_escape_newlines(okbody, eokbody, sizeof(eokbody));
            reply(fd, "OK", "%s", eokbody);
            return;
        }
        if (is_zip) {
            reply(fd, "ERR", "zip install needs the root executor (start srmd with --root-exec)");
            return;
        }
        if (srm_module_install(g_paths.modules, req->arg1, who, err, sizeof(err)) != 0) {
            (void)srm_audit(g_paths.audit, peer, 0, "module-install", "deny", err);
            reply(fd, "ERR", "%s", err[0] ? err : "install failed");
            return;
        }
        (void)srm_audit(g_paths.audit, peer, 0, "module-install", "allow", req->arg1);
        reply(fd, "OK", "installed from=%s", req->arg1);
        return;
    }
    if (!strcmp(req->op, "module-action")) {
        const char *id = req->arg1;
        if (!srm_module_id_valid(id)) {
            (void)srm_audit(g_paths.audit, peer, 0, "module-action", "deny", "invalid id");
            reply(fd, "ERR", "invalid module id");
            return;
        }
        char dir[SRM_PATH_MAX];
        snprintf(dir, sizeof(dir), "%s/%s", g_paths.modules, id);
        struct stat st;
        if (stat(dir, &st) != 0 || !S_ISDIR(st.st_mode)) {
            (void)srm_audit(g_paths.audit, peer, 0, "module-action", "deny", "module not installed");
            reply(fd, "ERR", "module not installed");
            return;
        }
        char flag[SRM_PATH_MAX];
        snprintf(flag, sizeof(flag), "%s/disable", dir);
        if (access(flag, F_OK) == 0) {
            (void)srm_audit(g_paths.audit, peer, 0, "module-action", "deny", "disabled");
            reply(fd, "ERR", "module %s is disabled", id);
            return;
        }
        snprintf(flag, sizeof(flag), "%s/remove", dir);
        if (access(flag, F_OK) == 0) {
            (void)srm_audit(g_paths.audit, peer, 0, "module-action", "deny", "remove-pending");
            reply(fd, "ERR", "module %s is pending removal", id);
            return;
        }
        if (!srm_module_has_action(dir)) {
            (void)srm_audit(g_paths.audit, peer, 0, "module-action", "deny", "no action.sh");
            reply(fd, "ERR", "module %s has no action.sh", id);
            return;
        }
        char log[SRM_MAX_LINE * 4] = {0};
        int arc;
        if (g_root_exec) {
            if (!g_boot_hook) {
                reply(fd, "ERR", "action.sh needs the boot hook (start srmd with --boot-hook)");
                return;
            }
            arc = run_boot_action(id, log, sizeof(log));
            if (arc < 0) {
                (void)srm_audit(g_paths.audit, peer, 0, "module-action", "deny", "root action failed");
                reply(fd, "ERR", "privileged action failed");
                return;
            }
        } else {
            char aerr[160] = {0};
            arc = srm_module_action_run(g_paths.modules, id, log, sizeof(log), aerr, sizeof(aerr));
            if (arc < 0) {
                (void)srm_audit(g_paths.audit, peer, 0, "module-action", "deny", aerr);
                reply(fd, "ERR", "%s", aerr[0] ? aerr : "action failed");
                return;
            }
        }
        char logp[SRM_PATH_MAX];
        snprintf(logp, sizeof(logp), "%s/action.log", g_paths.db);
        int lfd = open(logp, O_WRONLY | O_CREAT | O_TRUNC, 0644);
        if (lfd >= 0) {
            (void)!write(lfd, log, strlen(log));
            close(lfd);
            chmod(logp, 0644);
        }
        char det[SRM_ID_MAX + 48];
        snprintf(det, sizeof(det), "%s rc=%d", id, arc);
        (void)srm_audit(g_paths.audit, peer, 0, "module-action", "allow", det);
        reply(fd, "OK", "action=%s rc=%d log=%s", id, arc, logp);
        return;
    }
    if (!strcmp(req->op, "module-webroot")) {
        const char *id = req->arg1;
        const char *rel = req->arg2[0] ? req->arg2 : "index.html";
        char staged[SRM_PATH_MAX] = {0};
        char werr[160] = {0};
        size_t size = 0;
        if (srm_module_webroot_stage(g_paths.modules, id, rel, g_paths.db,
                                     staged, sizeof(staged), &size,
                                     werr, sizeof(werr)) != 0) {
            char det[256];
            snprintf(det, sizeof(det), "%s %s: %s", id[0] ? id : "-", rel, werr[0] ? werr : "failed");
            (void)srm_audit(g_paths.audit, peer, 0, "module-webroot", "deny", det);
            reply(fd, "ERR", "%s", werr[0] ? werr : "webroot failed");
            return;
        }
        char det[SRM_PATH_MAX + 48];
        snprintf(det, sizeof(det), "%s %s size=%zu", id, rel, size);
        (void)srm_audit(g_paths.audit, peer, 0, "module-webroot", "allow", det);
        reply(fd, "OK", "id=%s path=%s size=%zu staged=%s", id, rel, size, staged);
        return;
    }
    if (!strcmp(req->op, "module-remove") || !strcmp(req->op, "module-restore") ||
        !strcmp(req->op, "module-enable") || !strcmp(req->op, "module-disable")) {
        char err[128] = {0};
        int rc;
        if (!strcmp(req->op, "module-remove")) {
            int immediate = !strcmp(req->arg2, "now");
            if (immediate && g_root_exec) {
                /* The tree is root-owned; see priv_module_remove. */
                char log[SRM_MAX_LINE * 3] = {0};
                rc = priv_module_remove(req->arg1, log, sizeof(log), err, sizeof(err));
            } else {
                rc = srm_module_remove(g_paths.modules, req->arg1, immediate, err, sizeof(err));
            }
        } else if (!strcmp(req->op, "module-restore")) {
            rc = srm_module_restore(g_paths.modules, req->arg1, err, sizeof(err));
        } else
            rc = srm_module_enable(g_paths.modules, req->arg1,
                                   !strcmp(req->op, "module-enable"), err, sizeof(err));
        if (rc != 0) {
            (void)srm_audit(g_paths.audit, peer, 0, req->op, "deny", err);
            reply(fd, "ERR", "%s", err[0] ? err : "operation failed");
            return;
        }
        (void)srm_audit(g_paths.audit, peer, 0, req->op, "allow", req->arg1);
        reply(fd, "OK", "%s %s", req->op, req->arg1);
        return;
    }
    if (!strcmp(req->op, "mount-probe")) {
        /* Runs the same code path a session child uses and reports what the
         * firmware allowed, so "unsupported" is evidence rather than a guess. */
        int pfd[2];
        if (pipe(pfd) != 0) { reply(fd, "ERR", "pipe"); return; }
        pid_t pid = fork();
        if (pid == 0) {
            close(pfd[0]);
            int skipped = 0;
            char why[128];
            int mounted = apply_module_mounts(&skipped, why, sizeof(why));
            char msg[256];
            int n = snprintf(msg, sizeof(msg), "mounted=%d skipped=%d ok=%d why=%s",
                             mounted, skipped, mounted >= 0, why);
            (void)write(pfd[1], msg, (size_t)n);
            close(pfd[1]);
            _exit(0);
        }
        close(pfd[1]);
        char msg[256] = {0};
        ssize_t n = read(pfd[0], msg, sizeof(msg) - 1);
        close(pfd[0]);
        while (waitpid(pid, NULL, 0) < 0 && errno == EINTR) {}
        (void)srm_audit(g_paths.audit, peer, 0, "mount-probe", "allow", msg);
        reply(fd, "OK", "%s", n > 0 ? msg : "no result");
        return;
    }
    (void)srm_audit(g_paths.audit, peer, 0, req->op, "deny", "unknown_op");
    reply(fd, "ERR", "unknown op");
}

/* Requests that may tear a session down. The teardown itself - cancel the root
 * work, remove the staged view through the root delegation - takes a real window
 * (on device up to the wrapper's one-second poll), so those requests are
 * dispatched outside the lock and take it only for their own bookkeeping.
 * Holding it across the teardown would stop every other request, including the
 * one that reports the session list, for the whole cancellation. */
static int op_may_teardown(const char *op) {
    return !strcmp(op, "open") || !strcmp(op, "close") || !strcmp(op, "revoke");
}

/* Soft-restart status/start use their own job lock and must not block the
 * daemon's session lock while the worker runs short root commands. */
static int op_soft_reboot(const char *op) { return !strcmp(op, "soft-reboot"); }

/* State-only requests run fully serialised. `shell` runs a user command that may
 * take minutes, and `open`/`close`/`revoke` may tear a session down, so those are
 * dispatched outside the lock (their own critical sections take it). */
static void handle(int fd, const struct srm_request *req, int fds[3]) {
    if (!strcmp(req->op, "shell") || op_may_teardown(req->op) || op_soft_reboot(req->op)) {
        handle_locked(fd, req, fds);
        return;
    }
    lock_state();
    handle_locked(fd, req, fds);
    unlock_state();
}

/* One connection per worker thread: a long `srm su` must not block the manager's
 * refresh, the session list, or the request that terminates it. */
struct worker_arg {
    int fd;
    int fds[3];
    char line[SRM_MAX_LINE];
};

static void *worker_main(void *p) {
    struct worker_arg *a = (struct worker_arg *)p;
    struct srm_request req;
    if (srm_request_parse(a->line, &req) != 0) {
        reply(a->fd, "ERR", "malformed request");
    } else {
        handle(a->fd, &req, a->fds);
    }
    for (int i = 0; i < 3; i++) if (a->fds[i] >= 0) close(a->fds[i]);
    close(a->fd);
    free(a);
    return NULL;
}

/* Reads one request line with recvmsg so SCM_RIGHTS stdio is never lost:
 * the control message travels with the first data byte of the connection. */
static int read_request(int fd, char *line, size_t cap, int fds[3], int *nfd) {
    *nfd = 0;
    fds[0] = fds[1] = fds[2] = -1;
    size_t off = 0;
    while (off + 1 < cap) {
        char c = 0;
        char ctrl[CMSG_SPACE(sizeof(int) * 3)];
        struct iovec iov = { &c, 1 };
        struct msghdr msg = {0};
        msg.msg_iov = &iov;
        msg.msg_iovlen = 1;
        msg.msg_control = ctrl;
        msg.msg_controllen = sizeof(ctrl);
        ssize_t n;
        do { n = recvmsg(fd, &msg, 0); } while (n < 0 && errno == EINTR);
        if (n <= 0) return -1;
        for (struct cmsghdr *cm = CMSG_FIRSTHDR(&msg); cm;
             cm = CMSG_NXTHDR(&msg, cm)) {
            if (cm->cmsg_level == SOL_SOCKET && cm->cmsg_type == SCM_RIGHTS) {
                int count = (int)((cm->cmsg_len - CMSG_LEN(0)) / sizeof(int));
                int *got = (int *)CMSG_DATA(cm);
                for (int i = 0; i < count && *nfd < 3; i++) fds[(*nfd)++] = got[i];
            }
        }
        if (c == '\n') break;
        line[off++] = c;
    }
    line[off] = 0;
    return 0;
}

static void on_signal(int sig) { (void)sig; }

int main(int argc, char **argv) {
    const char *db = NULL;
    for (int i = 1; i < argc; i++) {
        if (!strcmp(argv[i], "--db") && i + 1 < argc) db = argv[++i];
        else if (!strcmp(argv[i], "--ttl") && i + 1 < argc) {
            g_ttl = atoi(argv[++i]);
            if (g_ttl < 0) g_ttl = 0;   /* 0 = no inactivity expiry */
        }
        else if (!strcmp(argv[i], "--request-timeout") && i + 1 < argc)
            g_req_timeout = atoi(argv[++i]);
        else if (!strcmp(argv[i], "--allow-unpriv")) g_unpriv_test = 1;
        else if (!strcmp(argv[i], "--no-app-clients")) g_app_clients = 0;
        else if (!strcmp(argv[i], "--manager-pkg") && i + 1 < argc) g_manager_pkg = argv[++i];
        else if (!strcmp(argv[i], "--tcp") && i + 1 < argc) g_tcp_port = atoi(argv[++i]);
        else if (!strcmp(argv[i], "--root-exec") && i + 1 < argc) g_root_exec = argv[++i];
        else if (!strcmp(argv[i], "--root-env") && i + 1 < argc) g_root_env = argv[++i];
        else if (!strcmp(argv[i], "--no-mounts")) g_mount_modules = 0;
        else if (!strcmp(argv[i], "--boot-hook") && i + 1 < argc) g_boot_hook = argv[++i];
        else if (!strcmp(argv[i], "--boot-pfd") && i + 1 < argc) g_boot_pfd = argv[++i];
        else if (!strcmp(argv[i], "--zygisk-poll") && i + 1 < argc) g_zygisk_poll = atoi(argv[++i]);
        else if (!strcmp(argv[i], "--zygisk-wait-ms") && i + 1 < argc) g_zygisk_wait_ms = atoi(argv[++i]);
        else if (!strcmp(argv[i], "--version")) { puts("srmd " SRM_VERSION); return 0; }
        else { fprintf(stderr, "usage: srmd [--db DIR] [--ttl SEC|0] [--request-timeout SEC] "
                             "[--allow-unpriv] "
                             "[--no-app-clients] [--manager-pkg PKG] "
                             "[--tcp PORT] [--root-exec CLIENT] [--root-env FILE]\n"
                             "                            [--boot-hook SCRIPT] [--boot-pfd DIR]\n"
                             "                            [--zygisk-poll SEC] [--zygisk-wait-ms MS]\n");
            return 2; }
    }
    pthread_mutexattr_t mattr;
    pthread_mutexattr_init(&mattr);
    pthread_mutexattr_settype(&mattr, PTHREAD_MUTEX_RECURSIVE);
    pthread_mutex_init(&g_lock, &mattr);
    srm_paths_default(&g_paths, db);
    soft_paths_init();
    if (g_root_exec) {
        g_root_env_count = root_env_load(g_root_env);
        fprintf(stderr, "srmd: root executor environment: %d variable(s) from %s\n",
                g_root_env_count, g_root_env);
    }
    if (geteuid() != 0 && !g_unpriv_test) {
        /* The delegated root executor is the authorization. An unprivileged
         * start is allowed only when the client just now executed and reported
         * uid 0 itself, so the daemon never trusts a claim and never escalates.
         * `--allow-unpriv` stays for the unprivileged host test suite only. */
        char why[160] = {0};
        if (!g_root_exec) {
            fprintf(stderr,
                    "srmd: started at uid %u; needs uid 0, or --root-exec CLIENT "
                    "that proves uid 0\n",
                    (unsigned)geteuid());
            return 1;
        }
        if (root_delegation_uid(NULL, why, sizeof(why)) != 0) {
            fprintf(stderr,
                    "srmd: --root-exec %s did not prove uid 0 (%s); refusing to "
                    "start at uid %u\n",
                    g_root_exec, why[0] ? why : "no uid", (unsigned)geteuid());
            return 1;
        }
        fprintf(stderr, "srmd: root executor %s proved uid 0 context=%s; running at uid %u\n",
                g_root_exec, g_root_ctx[0] ? g_root_ctx : "?", (unsigned)geteuid());
    }
    if (g_root_exec && !g_unpriv_test) {
        char kerr[160] = {0};
        if (root_keep_cgroup(kerr, sizeof(kerr)) == 0)
            fprintf(stderr, "srmd: root service and daemon moved out of adbd cgroup\n");
        else
            fprintf(stderr, "srmd: warning: cannot move root chain out of adbd cgroup (%s)\n", kerr);
    }
    char bad[SRM_PATH_MAX] = {0};
    int bad_err = 0;
    if (make_dirs(bad, sizeof(bad), &bad_err) != 0) {
        /* Name the path, the errno, and who has no access to it. A bare
         * "mkdir: Permission denied" gives none of that, and on this firmware the
         * refusal is the SELinux domain, not the mode. */
        const char *path = bad[0] ? bad : g_paths.db;
        int e = bad_err ? bad_err : errno;
        fprintf(stderr, "srmd: cannot create state directory %s: %s (errno %d)\n", path,
                strerror(e), e);
        if (g_root_ctx[0])
            fprintf(stderr, "srmd: the delegated domain (%s) has no access to %s\n",
                    g_root_ctx, path);
        else
            fprintf(stderr, "srmd: this process has no access to %s\n", path);
        fprintf(stderr,
                "srmd: start with --db DIR pointing at a directory that domain can write "
                "(default is %s), or grant it access there\n",
                SRM_DEFAULT_DB);
        return 1;
    }
    if (g_root_ctx[0])
        fprintf(stderr, "srmd: state directory %s is writable by the delegated domain (%s)\n",
                g_paths.db, g_root_ctx);
    int restored = sessions_load();
    if (restored > 0)
        fprintf(stderr, "srmd: restored %d session(s) from %s/sessions.state\n", restored,
                g_paths.db);
    if (load_or_create_token() != 0) { perror("srmd: token"); return 1; }
    srm_policy_init(&g_policy);
    if (srm_policy_load(&g_policy, g_paths.policy) != 0) {
        fprintf(stderr, "srmd: bad policy file %s\n", g_paths.policy);
        return 1;
    }
    /* A grant that ran out while the daemon was down is dropped and audited at
     * this start, not at the first request that happens to arrive. */
    grants_reap();
    /* Nothing that belonged to a previous run may be reachable now: staged views,
     * and the cancellation records of shells whose daemon is gone. */
    cancel_dir_init();
    clear_stale_cancel();
    clear_stale_views();
    /* A deferred `module-remove` (Magisk semantics: the flag is written while a
     * session may still hold the module view) completes here, at the next start.
     * A tree written by the privileged install is root-owned, so the deletion
     * runs through the same root child; the in-process path below stays for
     * builds without a root executor (host integration tests). */
    if (g_root_exec) {
        char rlog[SRM_MAX_LINE * 3] = {0};
        if (priv_module_remove_pending(rlog, sizeof(rlog)) == 0 &&
            strstr(rlog, "\nremoved ") != NULL)
            (void)srm_audit(g_paths.audit, geteuid(), 0, "module-remove-pending", "allow",
                            "root-executor");
    }
    char pending[64];
    if (srm_module_apply_pending_removals(g_paths.modules, pending, sizeof(pending)) > 0)
        (void)srm_audit(g_paths.audit, geteuid(), 0, "module-remove-pending", "allow",
                        pending);
    /* Boot hook: the harness has no init service, so the hook runs here at
     * every start through the root executor. KernelSU-Next late-load mode has
     * no post-fs-data stage: startup only runs `prepare` (/data/adb paths and
     * helper scripts). The late-load/post-mount/service/boot-completed stages
     * run after policy activation (see the jailbreak activate handler). */
    if (g_boot_hook) {
        char out[SRM_MAX_LINE * 4] = {0};
        int hrc = run_boot_stage("prepare", out, sizeof(out));
        char logp[SRM_PATH_MAX];
        snprintf(logp, sizeof(logp), "%s/boot_hook.log", g_paths.db);
        int fd = open(logp, O_WRONLY | O_CREAT | O_TRUNC, 0644);
        if (fd >= 0) {
            (void)!write(fd, out, strlen(out));
            char tail[64];
            int tn = snprintf(tail, sizeof(tail), "BOOT_HOOK rc=%d\n", hrc);
            if (tn > 0) (void)!write(fd, tail, (size_t)tn);
            close(fd);
        }
        (void)srm_audit(g_paths.audit, geteuid(), 0, "boot-hook", hrc == 0 ? "allow" : "deny",
                        g_boot_hook);
        fprintf(stderr, "srmd: boot hook %s stage=prepare pfd=%s exit=%d log=%s\n",
                g_boot_hook, g_boot_pfd, hrc, logp);
    }
    signal(SIGPIPE, SIG_IGN);
    signal(SIGCHLD, on_signal);

    /* Started before either transport is set up: the TCP path jumps to the accept
     * loop, and skipping this there is exactly how an idle session used to keep
     * uid 0 past its TTL. */
    pthread_t reaper;
    if (pthread_create(&reaper, NULL, reaper_main, NULL) == 0)
        pthread_detach(reaper);
    else
        fprintf(stderr, "srmd: warning: no TTL reaper thread; TTL enforced on next request\n");

    if (g_zygisk_poll > 0) {
        pthread_t zsup;
        if (pthread_create(&zsup, NULL, zygisk_supervisor_main, NULL) == 0)
            pthread_detach(zsup);
        else
            fprintf(stderr, "srmd: warning: no Zygisk supervisor thread\n");
    }

    int ls;
    if (g_tcp_port >= 0) {
        /* Loopback TCP transport: SELinux denies creating a socket node in a
         * shell-owned directory on stock firmware, and the token file stays the
         * authentication gate (0600, owner-only). */
        ls = socket(AF_INET, SOCK_STREAM | SOCK_CLOEXEC, 0);
        if (ls < 0) { perror("srmd: tcp socket"); return 1; }
        struct sockaddr_in in = {0};
        in.sin_family = AF_INET;
        in.sin_addr.s_addr = htonl(0x7f000001u);
        in.sin_port = htons((uint16_t)g_tcp_port);
        if (bind(ls, (struct sockaddr *)&in, sizeof(in)) != 0) {
            perror("srmd: tcp bind");
            return 1;
        }
        socklen_t il = sizeof(in);
        if (getsockname(ls, (struct sockaddr *)&in, &il) != 0) { perror("srmd: getsockname"); return 1; }
        char note[32];
        snprintf(note, sizeof(note), "%u\n", (unsigned)ntohs(in.sin_port));
        char note_path[SRM_PATH_MAX];
        snprintf(note_path, sizeof(note_path), "%s/sock.port", g_paths.db);
        /* Loopback port note: readable by an app peer (it is a port on 127.0.0.1,
         * and identity is still checked per connection), never the token. */
        if (srm_write_file_0600(note_path, note, strlen(note)) == 0) chmod(note_path, 0644);
        if (listen(ls, 8) != 0) { perror("srmd: listen"); return 1; }
        fprintf(stderr, "srmd: ready tcp=127.0.0.1:%u db=%s uid=%u policy_rules=%zu\n",
                (unsigned)ntohs(in.sin_port), g_paths.db, (unsigned)geteuid(), g_policy.count);
        goto accept_loop;
    }
    ls = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (ls < 0) { perror("srmd: socket"); return 1; }
    struct sockaddr_un addr = {0};
    addr.sun_family = AF_UNIX;
    snprintf(addr.sun_path, sizeof(addr.sun_path), "%s", g_paths.sock);
    unlink(g_paths.sock);
    int bound = bind(ls, (struct sockaddr *)&addr, sizeof(addr)) == 0;
    if (bound) {
        /* App peers must be able to reach the socket; their identity comes from
         * the kernel, and the policy denies them by default. `--no-app-clients`
         * restores the old owner-only socket. */
        chmod(g_paths.sock, g_app_clients ? 0666 : 0600);
        /* A previous run may have fallen back to the abstract namespace (the
         * shell domain was denied socket creation before the policy change).
         * The client prefers that note, so remove it when the filesystem bind
         * works or it keeps connecting to the dead abstract name. */
        char stale_note[SRM_PATH_MAX];
        snprintf(stale_note, sizeof(stale_note), "%s/sock.abstract", g_paths.db);
        unlink(stale_note);
    } else {
        /* Stock firmware may deny creating a socket file in a shell-owned
         * directory (observed: EACCES from the shell domain). Fall back to the
         * abstract namespace, which needs no filesystem entry; the shared token
         * file remains the authentication gate. */
        unsigned int h = 2166136261u;
        for (const char *p = g_paths.db; *p; p++) h = (h ^ (unsigned char)*p) * 16777619u;
        struct sockaddr_un a2 = {0};
        a2.sun_family = AF_UNIX;
        snprintf(a2.sun_path + 1, sizeof(a2.sun_path) - 1, "srmd-%08x", h);
        if (bind(ls, (struct sockaddr *)&a2,
                 (socklen_t)(offsetof(struct sockaddr_un, sun_path) + 1 +
                             strlen(a2.sun_path + 1))) != 0) {
            perror("srmd: bind");
            return 1;
        }
        char note[64];
        snprintf(note, sizeof(note), "@srmd-%08x\n", h);
        char note_path[SRM_PATH_MAX];
        snprintf(note_path, sizeof(note_path), "%s/sock.abstract", g_paths.db);
        if (srm_write_file_0600(note_path, note, strlen(note)) == 0) chmod(note_path, 0644);
        fprintf(stderr, "srmd: using abstract socket %s\n", note);
    }
    if (listen(ls, 8) != 0) { perror("srmd: listen"); return 1; }
    fprintf(stderr,
            "srmd: ready db=%s uid=%u policy_rules=%zu app_clients=%d manager=%s domain=%s "
            "sessions=%zu\n",
            g_paths.db, (unsigned)geteuid(), g_policy.count, g_app_clients,
            g_manager_pkg && *g_manager_pkg ? g_manager_pkg : "-",
            g_root_ctx[0] ? g_root_ctx : "process", g_session_count);

accept_loop:
    for (;;) {
        int cfd = accept4(ls, NULL, NULL, SOCK_CLOEXEC);
        if (cfd < 0) { if (errno == EINTR) continue; break; }
        struct worker_arg *a = calloc(1, sizeof(*a));
        if (!a) { close(cfd); continue; }
        a->fd = cfd;
        a->fds[0] = a->fds[1] = a->fds[2] = -1;
        int fds[3], nfd = 0;
        if (read_request(cfd, a->line, sizeof(a->line), fds, &nfd) != 0) {
            close(cfd);
            free(a);
            continue;
        }
        for (int i = 0; i < nfd; i++) a->fds[i] = fds[i];
        pthread_t t;
        if (pthread_create(&t, NULL, worker_main, a) != 0) {
            worker_main(a);   /* no thread available: run it inline */
            continue;
        }
        pthread_detach(t);
    }
    close(ls);
    unlink(g_paths.sock);
    return 0;
}
