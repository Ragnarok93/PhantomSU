/* risk.h — KernelSU-Next-compatible module install risk detection.
 *
 * The catalog and matching rules follow the KernelSU-Next bundled risk
 * catalog (hash 2606fd6d...). Scan state is in userspace only: no kernel
 * interface and no device state are read or changed here.
 */
#ifndef SRM_RISK_H
#define SRM_RISK_H

#include <stddef.h>

#define SRM_RISK_CATALOG_HASH \
    "2606fd6ddbb8667523b25f37d7670a26741a9be51e67b957000f7d8270d02d79"

enum srm_risk_severity {
    SRM_RISK_LOW = 0,
    SRM_RISK_MEDIUM = 1,
    SRM_RISK_HIGH = 2,
    SRM_RISK_EXTREME = 3,
};

struct srm_risk_match {
    int matched;
    enum srm_risk_severity severity;
    const char *reason; /* static catalog string; not owned by the caller */
};

/* "Low", "Medium", "High" or "Extreme" (KernelSU-Next Debug spelling). */
const char *srm_risk_severity_name(enum srm_risk_severity severity);

/* Scans one ZIP archive with the bundled catalog and stops at the first
 * matching file, like KernelSU-Next. At most 8 MiB of each file is read.
 * Returns 1 and fills out on a match, 0 when no rule matched, and -1 on an
 * archive/safety error with a short reason in err. ZIP64 archives, encrypted
 * entries, unsupported compression methods, more than 4096 entries and more
 * than 256 MiB of scanned data are refused (fail closed).
 * out->reason is a static string from the bundled catalog. */
int srm_risk_scan_zip(const char *zip_path, struct srm_risk_match *out,
                      char *err, size_t errlen);

/* Matches already-read text with the bundled catalog. Returns 1 and fills out
 * on a match, 0 when no rule matched, -1 on bad arguments. The text does not
 * need a trailing NUL. */
int srm_risk_match_text(const char *text, size_t len, struct srm_risk_match *out);

/* Reads <config_root>/internal.ksud.risk/persist/risk.enabled.
 * Missing or unreadable file: enabled (KernelSU-Next default). The value is
 * trimmed and matches "true" or "1" (ASCII, case-insensitive) only; every
 * other stored value, including an empty file, means disabled. */
int srm_risk_enabled(const char *config_root);

/* KernelSU-Next-style install messages. */
void srm_risk_block_message(char *out, size_t cap,
                            const struct srm_risk_match *match);
void srm_risk_pause_message(char *out, size_t cap,
                            const struct srm_risk_match *match);
void srm_risk_timeout_message(char *out, size_t cap);

#endif /* SRM_RISK_H */
