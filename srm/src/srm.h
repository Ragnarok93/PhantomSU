/* SRM — Samsung Root Manager userspace backend.
 *
 * Session-bound root service for an ephemeral uid=0 obtained by GhostLock.
 * Nothing here touches the kernel: every privileged action is performed by a
 * process that already runs as uid 0 (the GhostLock root session) on behalf of
 * an authorized client, and everything is scoped to one boot.
 */
#ifndef SRM_H
#define SRM_H

#include <stddef.h>
#include <stdint.h>
#include <sys/types.h>

#define SRM_VERSION "0.4.0"
#define SRM_PROTO_VERSION "SRM1"
#define SRM_TOKEN_LEN 32          /* hex characters */
#define SRM_MAX_LINE 4096
#define SRM_ID_MAX 64
#define SRM_PKG_MAX 128
#define SRM_PATH_MAX 512
#define SRM_MAX_SESSIONS 64
#define SRM_DEFAULT_TTL 0         /* seconds of inactivity; 0 = no inactivity expiry */
#define SRM_MAX_SESSION_LIFETIME 86400L /* max explicit consent window per extension */

/* Paths. SRM_DB_DIR may be overridden for tests and for devices without /data/adb.
 *
 * The default is a path the delegated domain can actually use. On this firmware
 * the trusted uid-0 child runs as u:r:shell:s0 and SELinux denies it even
 * `getattr` on /data/adb (measured: mkdir/stat/chmod/chown EACCES at uid 0 with
 * CapEff=3fffffffff), so /data/adb/srm is not a usable default: a bare start
 * would fail. /data/local/tmp is writable by that domain and is where the
 * harness already keeps its state. */
#define SRM_DEFAULT_DB "/data/local/tmp/srm/db"

/* The root executor is the chain's client, and it only answers when the chain's
 * handshake variables are in its environment. The daemon reads this file and
 * exports the variables itself, so a start needs no pre-sourced environment. */
#define SRM_DEFAULT_ROOT_ENV "/data/local/tmp/gl/service.env"

struct srm_paths {
    char db[SRM_PATH_MAX];      /* database root */
    char sock[SRM_PATH_MAX];    /* daemon socket */
    char token[SRM_PATH_MAX];   /* shared secret file (0600) */
    char policy[SRM_PATH_MAX];  /* policy file */
    char audit[SRM_PATH_MAX];   /* audit log */
    char modules[SRM_PATH_MAX]; /* module root */
};

void srm_paths_default(struct srm_paths *p, const char *db_override);

/* ---- policy ------------------------------------------------------------ */
enum srm_decision {
    SRM_DENY = 0,
    SRM_ALLOW = 1,
};

struct srm_policy {
    struct srm_rule {
        uid_t uid;
        char pkg[SRM_PKG_MAX];
        enum srm_decision decision;
        /* Duration of an allow rule. expires_at is absolute (epoch), so what is
         * left survives a restart; once is consumed by the first successful use. */
        time_t expires_at;   /* 0 = no time bound */
        int once;            /* 1 = single use */
    } *rules;
    size_t count;
    size_t cap;
};

void srm_policy_init(struct srm_policy *p);
void srm_policy_free(struct srm_policy *p);
int srm_policy_load(struct srm_policy *p, const char *path);
int srm_policy_save(const struct srm_policy *p, const char *path);
int srm_policy_set(struct srm_policy *p, uid_t uid, const char *pkg,
                   enum srm_decision decision);
/* Same, with a duration: expires_at is absolute (0 = permanent), once = 1 use. */
int srm_policy_set_full(struct srm_policy *p, uid_t uid, const char *pkg,
                        enum srm_decision decision, time_t expires_at, int once);
int srm_policy_revoke(struct srm_policy *p, uid_t uid);
enum srm_decision srm_policy_lookup(const struct srm_policy *p, uid_t uid,
                                    const char *pkg);
/* Lookup at a given clock: an allow rule past expires_at reads as deny. */
enum srm_decision srm_policy_lookup_at(const struct srm_policy *p, uid_t uid,
                                      const char *pkg, time_t now);
/* Copies the matching *allow* rule (duration included). 0 = found, -1 = none. */
int srm_policy_rule(const struct srm_policy *p, uid_t uid, const char *pkg,
                    struct srm_rule *out);
/* 1 when a deny rule for (uid, pkg) is in force. A deny rule is a veto: it lives
 * beside any grant for the same package and wins regardless of that grant's
 * duration or of which line was written last. */
int srm_policy_veto(const struct srm_policy *p, uid_t uid, const char *pkg);
/* Removes the deny rules for (uid, pkg); an unexpired grant below them is then
 * honoured again. Returns how many veto rules went away. */
int srm_policy_clear_deny(struct srm_policy *p, uid_t uid, const char *pkg);
/* Removes the matching rule. Returns 1 when one was there. */
int srm_policy_consume(struct srm_policy *p, uid_t uid, const char *pkg);
/* Drops allow rules whose time has passed; fills the first max names for audit.
 * Returns how many were removed (which may exceed max). */
int srm_policy_purge_expired(struct srm_policy *p, time_t now, uid_t *uids,
                            char pkgs[][SRM_PKG_MAX], size_t max);
/* Parses one policy line. Returns 0 on success, -1 on malformed input. */
int srm_policy_parse_line(struct srm_policy *p, const char *line);

/* ---- root profiles and su options (KernelSU-Next userspace parity) ------- */
#define SRM_MAX_GROUPS 32
#define SRM_SELINUX_DOMAIN 64
#define SRM_PROFILE_FLAG_NO_NEW_PRIVS (1ULL << 0)

enum srm_namespace_mode {
    SRM_NS_INHERITED = 0,
    SRM_NS_GLOBAL = 1,
    SRM_NS_INDIVIDUAL = 2,
};

struct srm_root_profile {
    int uid;
    int gid;
    int groups_count;
    int groups[SRM_MAX_GROUPS];
    uint64_t caps;
    char context[SRM_SELINUX_DOMAIN];
    int namespaces;      /* enum srm_namespace_mode */
    uint64_t flags;      /* SRM_PROFILE_FLAG_* */
};

struct srm_profile_entry {
    char key[SRM_PKG_MAX];
    struct srm_root_profile root;
};

struct srm_profiles {
    struct srm_profile_entry *items;
    size_t count;
    size_t cap;
};

struct srm_su_opts {
    int identity;        /* any of user / -g / -G was given */
    int has_uid;
    int uid;
    int has_gid;
    int gid;
    int groups_count;
    int groups[SRM_MAX_GROUPS];
    int has_context;
    char context[SRM_SELINUX_DOMAIN];
    int login;
    int preserve_env;
    int mount_master;
    int no_new_privs;
    char shell[SRM_PATH_MAX];
};

/* Fully resolved execution description handed to the uid-0 helper. */
struct srm_su_exec {
    int uid;
    int gid;
    int groups_count;
    int groups[SRM_MAX_GROUPS];
    uint64_t caps;
    char context[SRM_SELINUX_DOMAIN];
    int namespaces;
    uint64_t flags;
    int login;
    int preserve_env;
    char shell[SRM_PATH_MAX];
    pid_t caller_pid;
};

uint64_t srm_caps_full(void);
int srm_profile_key_valid(const char *key);
void srm_root_profile_defaults(struct srm_root_profile *out);
int srm_selinux_context_valid(const char *ctx);
int srm_root_profile_validate(const struct srm_root_profile *p, char *err, size_t errlen);
/* Parses "k=v;k=v..." (semicolons or whitespace separators) over defaults. */
int srm_root_profile_parse(struct srm_root_profile *p, const char *spec,
                           char *err, size_t errlen);
int srm_root_profile_format(const struct srm_root_profile *p, char *out, size_t cap);
/* "<key> custom=<0|1> uid=... gid=... groups=... caps=... ctx=... ns=... flags=..." */
int srm_profile_line(const char *key, const struct srm_root_profile *p, int custom,
                     char *out, size_t cap);
void srm_profiles_init(struct srm_profiles *ps);
void srm_profiles_free(struct srm_profiles *ps);
int srm_profiles_load(struct srm_profiles *ps, const char *path, char *err, size_t errlen);
int srm_profiles_save(const struct srm_profiles *ps, const char *path);
int srm_profiles_set(struct srm_profiles *ps, const char *key,
                     const struct srm_root_profile *root);
int srm_profiles_remove(struct srm_profiles *ps, const char *key);
const struct srm_profile_entry *srm_profiles_find(const struct srm_profiles *ps,
                                                  const char *key);
void srm_profiles_resolve(const struct srm_profiles *ps, const char *key,
                          struct srm_root_profile *out);
void srm_su_opts_init(struct srm_su_opts *o);
int srm_su_opts_valid(const struct srm_su_opts *o, char *err, size_t errlen);
int srm_su_encode_payload(const struct srm_su_opts *o, const char *cmd,
                          char *out, size_t cap);
/* 1 = su payload decoded, 0 = legacy command, -1 = malformed payload. */
int srm_su_decode_payload(const char *payload, struct srm_su_opts *o,
                          const char **cmd_out);
void srm_su_resolve(const struct srm_profiles *ps, const char *profile_key,
                    const struct srm_su_opts *o, pid_t caller_pid,
                    struct srm_su_exec *out);

/* ---- modules (Magisk-compatible metadata, M3) -------------------------- */
struct srm_module_prop {
    char id[SRM_ID_MAX];
    char name[SRM_PKG_MAX];
    char version[SRM_PKG_MAX];
    char version_code[32];
    char author[SRM_PKG_MAX];
    char description[SRM_PKG_MAX * 2];
    char webui_icon[SRM_PATH_MAX]; /* raw module.prop webuiIcon value */
    char action_icon[SRM_PATH_MAX]; /* raw module.prop actionIcon value */
    char update_json[SRM_PATH_MAX]; /* raw module.prop updateJson URL */
};

/* Returns 0 if the id is a safe Magisk-style module id. */
int srm_module_id_valid(const char *id);
/* Parses module.prop text. Returns 0 on success, -1 on malformed content. */
int srm_module_prop_parse(const char *text, struct srm_module_prop *out);
int srm_module_prop_read(const char *module_dir, struct srm_module_prop *out);

/* Installs a module tree from src_dir into <modules>/<id>. Returns 0 on success.
 * Test fallback only: srmd runs the script from srm_module_install_script
 * whenever a root executor is configured. The two share one plan. */
int srm_module_install(const char *modules_root, const char *src_dir,
                       const char *installer, char *err, size_t errlen);

/* Builds the shell command that installs a module from src_dir into
 * <modules>/<id>. Validation (module.prop, id, downgrade) happens here, so this
 * is the single source of the plan: staging path, metadata marker path and text
 * (<db>/module_meta/<id>/srm_install.txt, outside the module directory) and modes
 * are the same as the in-process fallback above. Returns 0 and fills cmd. */
int srm_module_install_script(const char *modules_root, const char *src_dir,
                              const char *installer, char *cmd, size_t cap,
                              char *err, size_t errlen);
int srm_module_remove(const char *modules_root, const char *id, int immediate,
                      char *err, size_t errlen);
int srm_module_restore(const char *modules_root, const char *id,
                       char *err, size_t errlen);
int srm_module_enable(const char *modules_root, const char *id, int enable,
                      char *err, size_t errlen);

/* Late-load module contract helpers (KernelSU-Next metamodules, action.sh,
 * webroot). A metamodule is marked by metamount.sh (meta-overlayfs) or by
 * metamodule=1/true in module.prop; metamodule ids are excluded from the normal
 * module stage list and exposed as a flag in `srm modules`. */
int srm_module_is_metamodule(const char *module_dir);
int srm_module_find_metamodule(const char *modules_root, char *id, size_t idlen);
/* Resolves a module.prop webuiIcon/actionIcon value to an absolute regular
 * file inside module_dir. Absolute paths, ".." components and symlinks are
 * refused. Returns 0 and fills out, or -1 when the icon is not usable. */
int srm_module_webui_icon_path(const char *module_dir, const char *rel,
                               char *out, size_t outcap);
/* Fills meta_id and script when removing <id> must run the active enabled
 * metamodule's metauninstall.sh first. Returns 1 and fills both, or 0. */
int srm_module_removal_hook(const char *modules_root, const char *id,
                            char *meta_id, size_t meta_id_cap,
                            char *script, size_t script_cap);
/* Module config root: $SRM_MODULE_CONFIG_DIR, else $SRM_DB/module_configs,
 * else the directory next to the modules root. Returns 0 and fills out. */
int srm_module_config_root(const char *modules_root, char *out, size_t cap);
int srm_module_has_action(const char *module_dir);
int srm_module_has_webroot(const char *module_dir);
int srm_module_has_zygisk(const char *module_dir);
int srm_module_has_zygisk_legacy(const char *module_dir);
/* Apparent byte size of regular files and newest mtime under a module dir.
 * Symlinks are not followed; returns -1 when the module root cannot be read. */
int srm_module_dir_metrics(const char *module_dir, long long *size_out, long long *mtime_out);
int srm_module_is_zygisk_provider(const char *module_dir);
int srm_module_is_zygisk_legacy(const char *module_dir);
int srm_module_zygisk_provider_count(const char *modules_root);
int srm_module_zygisk_legacy_count(const char *modules_root);
int srm_module_zygisk_conflict(const char *modules_root);
int srm_zygote_libzygisk_count(pid_t pid);

/* Host fallback for `srm action ID`: runs action.sh with the late-load module
 * environment. On the device srmd uses the boot hook stage through the uid-0
 * root executor instead. Returns the script exit code, or -1 on setup error. */
int srm_module_action_run(const char *modules_root, const char *id,
                          char *out, size_t outcap, char *err, size_t errlen);

/* Validates a webroot-relative path under <modules_root>/<id>/webroot, copies
 * the regular file to <dbroot>/webroot/<id>/<path> and returns the staged path
 * plus its byte size. Directories end at index.html; symlinks and `..` are
 * rejected. Returns 0 on success, -1 on error. */
int srm_module_webroot_stage(const char *modules_root, const char *id,
                             const char *rel, const char *dbroot,
                             char *staged, size_t stagedcap, size_t *out_size,
                             char *err, size_t errlen);
/* Fills ids[] with up to max module ids. Returns count or -1. */
int srm_module_list(const char *modules_root, char ids[][SRM_ID_MAX], size_t max);
int srm_module_apply_pending_removals(const char *modules_root, char *detail,
                                      size_t detail_len);

/* ---- protocol ---------------------------------------------------------- */
struct srm_request {
    char token[SRM_TOKEN_LEN + 1];
    uid_t uid;
    char op[32];
    char arg1[SRM_PATH_MAX];
    char arg2[SRM_PKG_MAX];
    /* Free-form shell command (op=shell). arg2 is SRM_PKG_MAX (128) and silently
     * cut longer commands at 127 bytes; this field carries the whole line. */
    char cmd[SRM_MAX_LINE];
    char arg3[32];   /* session id for session-gated actions (srm sends "S<id>") */
    pid_t pid;       /* caller's own pid ("P<pid>"); verified, never trusted */
};

int srm_request_parse(const char *line, struct srm_request *out);

/* Peer identity (peer.c): the package a caller runs as, derived from the
 * kernel-reported peer pid and its own cmdline, never from a request field.
 * Returns 0 and fills out on success; -1 when the peer cannot be authenticated. */
int srm_peer_package(pid_t pid, uid_t uid, char *out, size_t cap);
/* Same, for the app-facing su client: walks same-uid ancestors when the peer
 * process argv[0] is "su". Returns 0 and fills out on success. */
int srm_peer_package_ancestor(pid_t pid, uid_t uid, char *out, size_t cap);
/* Kernel uid of the client socket behind an accepted AF_INET connection, from
 * /proc/net/tcp{,6}. 0 on success. */
int srm_tcp_peer_uid(int fd, uid_t *out);
int srm_package_valid(const char *pkg);
/* Constant-time comparison; returns 1 when equal. */
int srm_token_equal(const char *a, const char *b);
int srm_token_generate(char out[SRM_TOKEN_LEN + 1]);
int srm_write_file_0600(const char *path, const char *text, size_t len);
int srm_read_file(const char *path, char *buf, size_t cap);
int srm_audit(const char *log_path, uid_t uid, pid_t pid, const char *op,
              const char *decision, const char *detail);

/* Pending root requests (KernelSU-Next shape): a package with no rule asks, the
 * request waits for the user for SRM_DEFAULT_REQUEST_TIMEOUT seconds, and the user
 * approves or rejects it. A request grants nothing by itself and does not survive
 * a daemon restart; the decision it produces is a policy rule, which does. */
#define SRM_MAX_PENDING 16
#define SRM_DEFAULT_REQUEST_TIMEOUT 10

struct srm_pending {
    uint32_t id;
    uid_t uid;
    char pkg[SRM_PKG_MAX];
    time_t asked;
    time_t deadline;
    long want_secs;   /* duration the caller asked for; 0 with want_once = permanent */
    int want_once;    /* caller asked for a single use */
};

/* Sessions are persisted in sessions.state and restored after a daemon restart. */
struct srm_session {
    uint32_t id;
    uid_t uid;
    pid_t pid;
    char pkg[SRM_PKG_MAX];
    time_t started;
    time_t last_used;
    /* Explicit finite consent deadline (0 = no approved deadline; the optional
     * --ttl inactivity limit applies when configured, otherwise none). */
    time_t approved_until;
    /* Policy allow-rule deadline observed at open/extend (0 = permanent grant). */
    time_t grant_expires_at;
};

#endif /* SRM_H */
