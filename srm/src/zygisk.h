/* Zygisk provider adapter layer for PhantomSU's late-load subsystem.
 *
 * The injector is a replaceable provider (initially NyaZygisk only). srmd
 * selects at most one enabled late-load provider, drives it through its own
 * late-load.sh, probes it through the delegated uid-0 client and supervises the
 * lifecycle. This module holds the pure, host-testable pieces: provider
 * detection, status parsing, the lifecycle state machine, persisted state and
 * the per-app module-unmount policy.
 */
#ifndef ZYGISK_H
#define ZYGISK_H

#include "srm.h"
#include <time.h>

#define ZYGISK_DEFAULT_RUNTIME_DIR "/data/system_de/nyazygisk"
#define ZYGISK_NEXT_RUNTIME_DIR "/data/adb/zygisksu"
#define ZYGISK_DEFAULT_FINGERPRINT \
    "samsung/y2quew/y2q:13/TP1A.220624.014/G986U1UESCHXL1:user/release-keys"
#define ZYGISK_DEFAULT_KERNEL "4.19.113-27095354"
#define ZYGISK_MAX_PACKAGES 64
#define ZYGISK_LIST_MAX 512

enum zygisk_state {
    ZYG_STATE_UNAVAILABLE = 0,
    ZYG_STATE_READY,
    ZYG_STATE_STARTING,
    ZYG_STATE_ACTIVE,
    ZYG_STATE_DEGRADED,
    ZYG_STATE_STOPPING
};

enum zygisk_event {
    ZYG_EV_DETECTED,
    ZYG_EV_START_REQUEST,
    ZYG_EV_START_OK,
    ZYG_EV_START_FAIL,
    ZYG_EV_HEALTH_OK,
    ZYG_EV_HEALTH_FAIL,
    ZYG_EV_ROOT_LOST,
    ZYG_EV_STOP_REQUEST,
    ZYG_EV_STOP_OK,
    ZYG_EV_STOP_FAIL,
    ZYG_EV_PROVIDER_GONE
};

enum zygisk_detect_result {
    ZYG_DETECT_OK = 0,       /* exactly one enabled compatible provider */
    ZYG_DETECT_NONE,         /* no zygisk provider found */
    ZYG_DETECT_DISABLED,     /* only disabled / pending-removal providers */
    ZYG_DETECT_CONFLICT,     /* more than one enabled late-load provider */
    ZYG_DETECT_LEGACY_ONLY,  /* only legacy providers (no late-load.sh) */
    ZYG_DETECT_UNSUPPORTED   /* enabled late-load provider without a verified adapter */
};

struct zygisk_provider {
    char id[SRM_ID_MAX];
    char adapter[32];
    char name[SRM_PKG_MAX];
    char version[SRM_PKG_MAX];
    char dir[SRM_PATH_MAX];
    char late_load[SRM_PATH_MAX];
    char status_binary[SRM_PATH_MAX];
    char runtime_dir[SRM_PATH_MAX];
    int supports_running_zygote;
    int supports_stop;
};

struct zygisk_detection {
    enum zygisk_detect_result result;
    int providers;      /* enabled late-load zygisk providers */
    int compatible;     /* enabled late-load providers with a verified adapter */
    int legacy;         /* enabled legacy zygisk providers */
    int disabled;       /* disabled / pending-removal late-load providers */
    char provider_ids[ZYGISK_LIST_MAX];
    char legacy_ids[ZYGISK_LIST_MAX];
    char unsupported_ids[ZYGISK_LIST_MAX];
    struct zygisk_provider provider; /* valid when result == ZYG_DETECT_OK */
    char reason[160];
};

struct zygisk_provider_status {
    int parsed;
    char provider_bin[SRM_PATH_MAX];
    char monitor_socket[32];
    char init_tracer_pid[32];
    char version[SRM_PKG_MAX];
    char description[SRM_PKG_MAX * 2];
    char monitor_status[64];
    char zygote_64_status[32];
    char zygote_32_status[32];
    char daemon_64_status[32];
    char daemon_32_status[32];
    char root_implementation[64];
    char modules_count[16];
    char modules_list[1024];
    char init_agent[16];
    char zygote64_pid[32];
    char zygote32_pid[32];
    char device_kernel[64];
};

struct zygisk_state_file {
    enum zygisk_state state;
    char provider[SRM_ID_MAX];
    char zygote64_pid[32];
    char last_transaction[32];
    char detail[256];
    char boot_id[64];
    time_t updated;
};

struct zygisk_umount_policy {
    char pkgs[ZYGISK_MAX_PACKAGES][SRM_PKG_MAX];
    int count;
};

const char *zygisk_state_name(enum zygisk_state state);
enum zygisk_state zygisk_state_parse(const char *name);
/* Pure lifecycle transition: UNAVAILABLE -> READY -> STARTING -> ACTIVE ->
 * DEGRADED -> STOPPING -> READY. An unhandled event keeps the current state. */
enum zygisk_state zygisk_state_next(enum zygisk_state current, enum zygisk_event event);
const char *zygisk_detect_name(enum zygisk_detect_result result);

/* Verifies a module directory against the NyaZygisk adapter contract. Returns 1
 * and fills out when the module is a supported late-load provider. */
int zygisk_provider_detect(const char *module_id, const char *module_dir,
                           struct zygisk_provider *out);
/* Walks the module root: finds enabled late-load providers, legacy providers
 * and disabled ones. Selects exactly one compatible provider or explains why
 * activation is refused. */
int zygisk_detect(const char *modules_root, struct zygisk_detection *out);
/* Appends an id to a comma-separated list, ignoring duplicates. */
void zygisk_ids_add(char *dst, size_t cap, const char *id);
int zygisk_ids_has(const char *list, const char *id);

int zygisk_status_parse(const char *text, struct zygisk_provider_status *out);
int zygisk_monitor_alive(const struct zygisk_provider_status *st);
int zygisk_daemon_alive(const struct zygisk_provider_status *st);
int zygisk_status_running(const struct zygisk_provider_status *st);
/* All required 64-bit checks: monitor alive, daemon alive, zygote_64_status=injected,
 * a recorded zygote64 pid and SELinux effective permission. */
int zygisk_status_injected(const struct zygisk_provider_status *st, int selinux_effective);
/* 32-bit checks: monitor alive, daemon_32_status running/alive,
 * zygote_32_status=injected, a recorded zygote32 pid and SELinux effective
 * permission. */
int zygisk_status_injected32(const struct zygisk_provider_status *st, int selinux_effective);

int zygisk_state_load(const char *path, struct zygisk_state_file *out);
int zygisk_state_save(const char *path, const struct zygisk_state_file *in);

int zygisk_umount_load(const char *path, struct zygisk_umount_policy *out);
int zygisk_umount_set(const char *path, const char *pkg, int enabled,
                      char *err, size_t errlen);
int zygisk_umount_enabled(const struct zygisk_umount_policy *p, const char *pkg);
/* Shared-uid rule: every package for uid must be in the per-app unmount list. */
int zygisk_umount_should_umount(const struct zygisk_umount_policy *p,
                                const char *packages_list_text, uid_t uid);
int zygisk_umount_list(const struct zygisk_umount_policy *p, char *csv, size_t cap);

int zygisk_url_encode(const char *in, char *out, size_t cap);
int zygisk_url_decode(const char *in, char *out, size_t cap);

/* Builds the normalized single-line `srm zygisk status` reply. Free-text fields
 * are URL-encoded so the reply stays one key=value line. */
int zygisk_format_status(char *out, size_t cap,
                         const struct zygisk_detection *det,
                         const struct zygisk_provider_status *st,
                         const char *phase, const char *state_name,
                         const char *detail, int selinux_effective,
                         const char *selinux_mode, int root_exec, int probe_ok,
                         const char *umount_csv);

#endif /* ZYGISK_H */
