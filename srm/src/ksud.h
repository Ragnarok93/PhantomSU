/* ksud.h — KernelSU-compatible command surface over the SRM backend.
 *
 * The shim translates the KernelSU `ksud` verbs a manager or script uses into
 * the `srm` client's verbs. It adds no privilege path of its own: every action
 * still goes through srmd, the token check, SO_PEERCRED and the per-uid policy.
 */
#ifndef KSUD_H
#define KSUD_H

#include <stddef.h>

#define KSUD_MAX_ARGS 12

struct ksud_cmd {
    const char *argv[KSUD_MAX_ARGS];
    int argc;
    const char *zip;   /* set for KSUD_INSTALL_ZIP */
    int decode_moduleinfo; /* set for `module show|status` human output */
    /* Parsed `module config` request (KSUD_MODULE_CONFIG). config_op:
     * 1=get 2=set 3=list 4=delete 5=clear. */
    int config_op;
    int config_temp;
    int config_stdin;
    const char *config_key;
    const char *config_value;
    const char *config_internal; /* --internal NAME, or NULL for KSU_MODULE */
    int metamodule; /* set for `module metamodule` (KSUD_METAMODULE) */
    /* Parsed `module risk` request (KSUD_RISK). risk_op: 1=enable 2=disable 3=status. */
    int risk_op;
};

enum ksud_result {
    KSUD_RUN = 0,          /* argv holds the srm command to run */
    KSUD_VERSION = 1,      /* print the version banner, run nothing */
    KSUD_INFO = 2,         /* print the KernelSU-Next-style status block */
    KSUD_INSTALL_ZIP = 3,  /* run `srm install <zip>` with a live session */
    KSUD_MODULE_CONFIG = 4, /* local module config get/set/list/delete/clear */
    KSUD_METAMODULE = 5,   /* report metamodule state via srm jailbreak status */
    KSUD_RISK = 6,         /* local module install risk enable/disable/status */
    KSUD_ERROR = -1,       /* unsupported or malformed; err holds the reason */
};

/* Translates ksud arguments (argv[0..argc-1], without the program name).
 * Returns a ksud_result. err is filled on KSUD_ERROR. */
enum ksud_result ksud_translate(int argc, char **argv, struct ksud_cmd *out,
                                char *err, size_t errlen);

/* Release string, e.g. "ksud-srm 1.0 (SRM1)". */
const char *ksud_version(void);

/* True when argv holds an srm call that srmd only allows inside a session
 * (module install/list/enable/disable/remove). */
int ksud_op_needs_session(const struct ksud_cmd *c);

/* Extracts the decimal session id from a reply such as
 * "OK session=7 ...". Returns 0 and fills id on success, -1 otherwise. */
int ksud_parse_session(const char *reply, char *id, size_t cap);

/* Decodes URL-encoded values in `srm moduleinfo` output for human-facing
 * `ksud module show|status`. Prints one `key=value` line per field. Returns 0
 * on success, -1 on bad arguments. */
int ksud_decode_moduleinfo(const char *in, char *out, size_t cap);

/* Extracts a zip into dest, refusing absolute paths and "..". Returns the
 * number of files written, or -1 with err set. */
int ksud_unzip(const char *zip_path, const char *dest, char *err, size_t errlen);

/* Legacy helper kept for host tests: unpacks a KernelSU/Magisk module zip into
 * a fresh staging directory and checks that module.prop is at its root. The
 * runtime install path passes the original zip to srmd. */
int ksud_zip_stage(const char *zip_path, char *stage, size_t cap, char *err,
                   size_t errlen);

#endif /* KSUD_H */
