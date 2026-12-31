/* On-device builder/validator for the modified jailbreak SELinux policy.
 *
 * The input is the live stock policy read from /sys/fs/selinux/policy. The
 * builder finds the type values for shell, every untrusted_app targetSdk
 * domain, su, adbd, zygote and
 * system_server with libsepol, merges their values into the policy's
 * permissive_map ebitmap and copies every other policy byte unchanged. Both the
 * input and the output are parsed with libsepol; the output must parse cleanly
 * and have the six bits set before this function returns 0.
 *
 * Module sepolicy.rule support merges KernelSU/Magisk-style rules directly into
 * a parsed kernel policydb (avtab allow/auditallow/dontaudit/deny, type,
 * attribute, typeattribute, permissive/enforce and type_transition/change/
 * member) and serializes the result with libsepol. Source and target
 * typeattributes in allow/deny/audit rules expand to their concrete member
 * types so the kernel enforces the rule for each member (including correct
 * self-pair expansion). Missing symbols, malformed lines and oversized
 * attribute expansions are skipped/counted, matching KernelSU's non-strict
 * live patcher, so a bad module never makes the activation policy invalid.
 */
#ifndef SRM_JAILBREAK_POLICY_H
#define SRM_JAILBREAK_POLICY_H

#include <stddef.h>

/* Required permissive type names, in report order. */
#define JB_POLICY_REQUIRED_NAMES "shell,untrusted_app,untrusted_app_25,untrusted_app_27,untrusted_app_29,untrusted_app_30,su,adbd,zygote,system_server"

/* Build dst from the stock policy at src and validate both with libsepol.
 * Writes one line starting with "JB_POLICY result=ok" or "JB_POLICY result=failed"
 * into report. Returns 0 on success, -1 on failure. */
int jb_policy_prepare(const char *src, const char *dst, char *report, size_t cap);

/* Parse path with libsepol. If require_csv is non-empty, each comma-separated
 * type name must exist and its bit must be set in permissive_map. Writes one
 * line starting with "JB_POLICY_CHECK result=ok" or "JB_POLICY_CHECK result=failed"
 * into report. Returns 0 on success, -1 on failure. */
int jb_policy_validate(const char *path, const char *require_csv,
                       char *report, size_t cap);

/* Build dst by applying the sepolicy.rule files listed in rules_list (one path
 * per line) on top of the base policy at src. The required permissive domains
 * are always kept set; other module permissive statements are preserved. The
 * builder always adds its built-in allow rules for platform_app -> su binder
 * call/transfer and fd use (needed by LSPosed modules in SystemUI), after
 * module rules so they cannot be removed. Missing rule files, malformed lines
 * and rules with missing types/classes/permissions are skipped and counted.
 * Writes one line starting with "JB_POLICY_APPLY result=ok" or
 * "... result=failed" into report. Returns 0 on success, -1 on failure. */
int jb_policy_apply_rules(const char *src, const char *dst,
                          const char *rules_list, char *report, size_t cap);

/* Query path with libsepol for an allow/auditallow rule and check that every
 * requested permission bit is present in the avtab entry. Source/target
 * attributes expand to all concrete members, so present means every concrete
 * member pair has the requested bits. Writes one line starting with
 * "JB_POLICY_QUERY result=present", "... result=absent" or "... result=failed"
 * into report. Returns 0 if present, 1 if absent, 2 on read/parse/missing-symbol
 * or expansion-limit failure. */
int jb_policy_check_rule(const char *path, const char *rule,
                         char *report, size_t cap);

#endif
