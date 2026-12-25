/* PhantomSU scoped soft restart.
 *
 * This is deliberately not an Android userspace reboot. It keeps init,
 * zygote, system_server, srmd and the GhostLock root service alive, and only
 * restarts module services and module state. Root-only actions are delegated
 * through short, bounded commands.
 */
#ifndef SRM_SOFT_REBOOT_H
#define SRM_SOFT_REBOOT_H

#include <stddef.h>

#define SRM_SR_MAX_SCRIPTS 128
#define SRM_SR_MAX_PROTECT 64

struct srm_sr_config {
    const char *adb_dir;        /* fake or real /data/adb */
    const char *modules_dir;    /* module root */
    const char *db_dir;         /* daemon state root */
    const char *pfd_dir;        /* post-fs-data.d path */
    const char *cgroup;         /* cgroup v2 leaf for module stage processes */
    const char *guard_dir;      /* stubs that refuse disruptive commands */
    const char *root_service_pid; /* GhostLock root service PID, decimal */
    int self_pid;               /* srmd PID */
};

struct srm_sr_ops {
    void *ctx;
    /* Run one boot_hook stage through the root executor. env is a trusted,
     * shell-quoted assignment prefix built by the engine. */
    int (*stage)(void *ctx, const char *stage, const char *env,
                 char *out, size_t cap);
    /* Run one short root command. Host tests can emulate it. */
    int (*root_cmd)(void *ctx, const char *cmd, char *out, size_t cap);
    /* Apply pending module removals. Called once per job. */
    int (*apply_removals)(void *ctx, char *out, size_t cap);
    /* Optional: after all stages, before success is reported. Append one
     * detail line to out or return non-zero with err. Used to verify that a
     * preserved Zygisk Next daemon is still alive. */
    int (*finalize)(void *ctx, char *out, size_t outcap,
                    char *err, size_t errlen);
    /* Optional live progress callback. */
    void (*progress)(void *ctx, const char *state, const char *step,
                     const char *error);
};

struct srm_sr_result {
    int ok;
    char step[64];
    char error[256];
    char detail[2048];
};

/* Create the refusing command stubs under guard_dir (0755). No root needed. */
int srm_sr_write_guard(const char *guard_dir, char *err, size_t errlen);

/* Print the plan without any root command, file write or module change. */
int srm_sr_dry_run(const char *adb_dir, const char *modules_dir,
                   const char *cgroup, char *out, size_t cap,
                   char *err, size_t errlen);

/* Run one serialized restart job. Stops at the first failed safety check or
 * stage. Does not touch Android userspace, boot properties or the root chain.
 * Zygisk Next's emulated hook is skipped because zygote stays alive; a stale
 * abort marker is cleared after the emulated stage. */
int srm_sr_run(const struct srm_sr_config *cfg, const struct srm_sr_ops *ops,
               struct srm_sr_result *res);

/* Extract a decimal protected PID into out if valid. Returns 1 and fills out,
 * or 0 when absent/invalid. */
int srm_sr_pid_valid(const char *text, char *out, size_t cap);

#endif /* SRM_SOFT_REBOOT_H */
