/* Host test for on-device jailbreak policy generation/validation.
 *
 * Reads the compressed device stock policy fixture, builds the modified
 * policy with the same libsepol code that runs inside libjailbreak.so, and
 * checks that the output is byte-identical to the host-built policy (SHA-256
 * 82ecf081...). Also checks validation failure on the stock policy and
 * rejection of truncated/corrupt inputs.
 */
#ifndef _GNU_SOURCE
#define _GNU_SOURCE
#endif
#include "jailbreak_policy.h"

#include <errno.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>
#include <zlib.h>

#define STOCK_SHA "90199d3b5693e11d743b2930d0c209d82528469e6ac4b2d88e9c3861bf66fe3f"
#define MODIFIED_SHA "82ecf08107e203cf8125a3767a7929751719753de1531b62e3b475c37e92d61c"

static int failures;

#define CHECK(cond, ...) do { \
    if (!(cond)) { \
        fprintf(stderr, "FAIL %s:%d: ", __FILE__, __LINE__); \
        fprintf(stderr, __VA_ARGS__); \
        fprintf(stderr, "\n"); \
        failures++; \
    } \
} while (0)

static int sha256_file(const char *path, char *out, size_t cap) {
    char cmd[512];
    snprintf(cmd, sizeof(cmd), "sha256sum '%s' 2>/dev/null", path);
    FILE *p = popen(cmd, "r");
    if (!p) return -1;
    char line[256] = {0};
    int ok = fgets(line, sizeof(line), p) != NULL;
    int rc = pclose(p);
    if (!ok || rc != 0) return -1;
    char *space = strchr(line, ' ');
    if (space) *space = 0;
    snprintf(out, cap, "%s", line);
    return 0;
}

static int decompress_fixture(const char *gzpath, const char *dst) {
    gzFile gz = gzopen(gzpath, "rb");
    if (!gz) return -1;
    FILE *out = fopen(dst, "wb");
    if (!out) {
        gzclose(gz);
        return -1;
    }
    char buf[65536];
    int n;
    int ok = 0;
    while ((n = gzread(gz, buf, sizeof(buf))) > 0) {
        if (fwrite(buf, 1, (size_t)n, out) != (size_t)n) {
            ok = -1;
            break;
        }
    }
    if (n < 0) ok = -1;
    if (fclose(out) != 0) ok = -1;
    if (gzclose(gz) != Z_OK) ok = -1;
    return ok;
}

static int write_bytes(const char *path, const unsigned char *data, size_t len) {
    FILE *f = fopen(path, "wb");
    if (!f) return -1;
    int ok = fwrite(data, 1, len, f) == len && fclose(f) == 0;
    return ok ? 0 : -1;
}

static int write_text(const char *path, const char *text) {
    return write_bytes(path, (const unsigned char *)text, strlen(text));
}

/* Real sepolicy.rule shipped by NyaZygisk v2.7 (late-load provider module). */
static const char nyazygisk_rules[] =
    "allow zygote zygote_socket sock_file {read write getattr}\n"
    "allow system_server zygote_socket sock_file {read write getattr}\n"
    "allow system_server zygote unix_stream_socket connectto\n"
    "allow zygote magisk lnk_file read\n"
    "allow zygote unlabeled file {read open}\n"
    "allow zygote zygote capability sys_chroot\n"
    "allow zygote su dir search\n"
    "allow zygote su {lnk_file file} read\n"
    "allow zygote zygote process execmem\n"
    "allow zygote tmpfs file *\n"
    "allow zygote appdomain_tmpfs file *\n"
    "allow zygote magisk memfd_file {getattr read write map execute}\n"
    "allow zygote su memfd_file {getattr read write map execute}\n"
    "allow zygote proc file *\n"
    "allow zygote nsfs file *\n"
    "allow system_server tmpfs file {getattr read write map execute}\n"
    "allow system_server magisk memfd_file {getattr read write map execute}\n"
    "allow system_server su memfd_file {getattr read write map execute}\n"
    "allow system_server system_server process execmem\n"
    "allow system_server system_server_tmpfs file {getattr read write map execute}\n"
    "allow system_server system_server memfd_file {getattr read write map execute}\n"
    "allow init init unix_dgram_socket sendto\n";

static int copy_prefix(const char *src, const char *dst, size_t len) {
    FILE *in = fopen(src, "rb");
    if (!in) return -1;
    unsigned char *buf = malloc(len);
    if (!buf) {
        fclose(in);
        return -1;
    }
    size_t n = fread(buf, 1, len, in);
    fclose(in);
    int rc = n == len ? write_bytes(dst, buf, len) : -1;
    free(buf);
    return rc;
}

static int read_all(const char *path, unsigned char **out, size_t *len_out) {
    FILE *f = fopen(path, "rb");
    if (!f) return -1;
    if (fseek(f, 0, SEEK_END) != 0) {
        fclose(f);
        return -1;
    }
    long sz = ftell(f);
    if (sz < 0 || fseek(f, 0, SEEK_SET) != 0) {
        fclose(f);
        return -1;
    }
    unsigned char *buf = malloc((size_t)sz);
    if (!buf) {
        fclose(f);
        return -1;
    }
    if (fread(buf, 1, (size_t)sz, f) != (size_t)sz) {
        free(buf);
        fclose(f);
        return -1;
    }
    fclose(f);
    *out = buf;
    *len_out = (size_t)sz;
    return 0;
}

int main(void) {
    char dir[] = "/tmp/jb-policy-test-XXXXXX";
    if (!mkdtemp(dir)) {
        perror("mkdtemp");
        return 2;
    }
    char stock[512], out1[512], out2[512], report[2048], sha[128];
    snprintf(stock, sizeof(stock), "%s/stock.bin", dir);
    snprintf(out1, sizeof(out1), "%s/out1.bin", dir);
    snprintf(out2, sizeof(out2), "%s/out2.bin", dir);
    const char *fixture = getenv("JB_POLICY_TEST_FIXTURE");
    if (!fixture || !*fixture) fixture = "tests/fixtures/device-stock-policy.bin.gz";

    if (decompress_fixture(fixture, stock) != 0) {
        fprintf(stderr, "cannot decompress fixture %s: %s\n", fixture, strerror(errno));
        rmdir(dir);
        return 2;
    }
    CHECK(sha256_file(stock, sha, sizeof(sha)) == 0 && strcmp(sha, STOCK_SHA) == 0,
          "stock fixture SHA mismatch: %s", sha);

    int rc = jb_policy_prepare(stock, out1, report, sizeof(report));
    CHECK(rc == 0, "prepare stock failed: %s", report);
    CHECK(strstr(report, "JB_POLICY result=ok") != NULL, "missing result=ok: %s", report);
    CHECK(strstr(report, "policyvers=30") != NULL, "policyvers: %s", report);
    CHECK(strstr(report, "stock_permissive=0") != NULL, "stock_permissive: %s", report);
    CHECK(strstr(report, "permissive_count=10") != NULL, "permissive_count: %s", report);
    CHECK(strstr(report, "highbit=1536") != NULL, "highbit: %s", report);
    CHECK(strstr(report, "permissive_bits=173(adbd),1412(shell),1420(su),1425(system_server),1444(untrusted_app),1445(untrusted_app_30),1446(untrusted_app_29),1447(untrusted_app_27),1448(untrusted_app_25),1482(zygote)") != NULL,
          "permissive_bits: %s", report);
    CHECK(strstr(report, "types=shell=1412,untrusted_app=1444,untrusted_app_25=1448,untrusted_app_27=1447,untrusted_app_29=1446,untrusted_app_30=1445,su=1420,adbd=173,zygote=1482,system_server=1425") != NULL,
          "type values: %s", report);
    CHECK(sha256_file(out1, sha, sizeof(sha)) == 0 && strcmp(sha, MODIFIED_SHA) == 0,
          "modified policy SHA mismatch: %s", sha);

    rc = jb_policy_validate(out1, JB_POLICY_REQUIRED_NAMES, report, sizeof(report));
    CHECK(rc == 0, "validate generated policy failed: %s", report);
    CHECK(strstr(report, "JB_POLICY_CHECK result=ok") != NULL, "validate result: %s", report);
    CHECK(strstr(report, "permissive_count=10") != NULL, "validate count: %s", report);

    rc = jb_policy_validate(stock, JB_POLICY_REQUIRED_NAMES, report, sizeof(report));
    CHECK(rc != 0, "stock policy should not validate as modified");
    CHECK(strstr(report, "JB_POLICY_CHECK result=failed") != NULL, "validate stock result: %s", report);
    CHECK(strstr(report, "type-not-permissive:shell") != NULL, "validate stock detail: %s", report);

    /* Rebuilding from an already-modified policy must merge idempotently. */
    rc = jb_policy_prepare(out1, out2, report, sizeof(report));
    CHECK(rc == 0, "prepare modified input failed: %s", report);
    CHECK(strstr(report, "stock_permissive=10") != NULL, "merge stock_permissive: %s", report);
    CHECK(strstr(report, "permissive_count=10") != NULL, "merge permissive_count: %s", report);
    CHECK(sha256_file(out2, sha, sizeof(sha)) == 0 && strcmp(sha, MODIFIED_SHA) == 0,
          "idempotent policy SHA mismatch: %s", sha);

    /* Module sepolicy.rule merging: real NyaZygisk rules, a module that
     * declares a new type/attribute, a missing rule file, malformed rules and
     * a file with only garbage. None of these may break policy building. */
    char merged[512], nyrules[512], rezyrules[512], badrules[512],
         garbagerules[512], ruleslist[512], missingrules[512],
         existingrules[512], existinglist[512], reserializelist[512];
    char merged_sha[128], reserialized_sha[128], existing_sha[128], builtin_sha[128];
    snprintf(nyrules, sizeof(nyrules), "%s/nyazygisk.sepolicy.rule", dir);
    snprintf(rezyrules, sizeof(rezyrules), "%s/rezygisk.sepolicy.rule", dir);
    snprintf(badrules, sizeof(badrules), "%s/bad.sepolicy.rule", dir);
    snprintf(garbagerules, sizeof(garbagerules), "%s/garbage.sepolicy.rule", dir);
    snprintf(ruleslist, sizeof(ruleslist), "%s/rules.list", dir);
    snprintf(missingrules, sizeof(missingrules), "%s/missing.sepolicy.rule", dir);
    snprintf(merged, sizeof(merged), "%s/merged.bin", dir);
    CHECK(write_text(nyrules, nyazygisk_rules) == 0, "write nyazygisk rules");
    CHECK(write_text(rezyrules,
                     "# disabled ReZygisk-style type declaration\n"
                     "attribute phantomsu_test_attr\n"
                     "type zygisk_rezygisk_file file_type\n"
                     "typeattribute zygisk_rezygisk_file phantomsu_test_attr\n"
                     "typeattribute zygisk_rezygisk_file mlstrustedobject\n"
                     "allow zygote zygisk_rezygisk_file sock_file { read write }\n"
                     "allow phantomsu_test_attr zygote sock_file read\n"
                     "allow zygote phantomsu_test_attr file read\n"
                     "allow phantomsu_test_attr self file read\n"
                     "allow charger_type zygote sock_file read\n"
                     "allow zygote charger_type file read\n") == 0,
          "write rezygisk-like rules");
    CHECK(write_text(badrules,
                     "# malformed and unsupported lines must be skipped\n"
                     "this is not a valid rule\n"
                     "allow\n"
                     "allow zygote does_not_exist sock_file read\n"
                     "dontaudit zygote zygote unix_stream_socket connectto\n"
                     "permissive zygote\n"
                     "type_transition zygote water_app app_data_file water_app\n"
                     "unknowncmd foo bar\n") == 0,
          "write bad rules");
    CHECK(write_text(garbagerules, "%%%not a valid statement%%%\n") == 0,
          "write garbage rules");
    CHECK(write_text(ruleslist, "") == 0, "create rules list");
    {
        FILE *rl = fopen(ruleslist, "wb");
        CHECK(rl != NULL, "open rules list");
        if (rl) {
            fprintf(rl, "%s\n%s\n%s\n%s\n", nyrules, missingrules, rezyrules, badrules);
            fclose(rl);
        }
    }

    /* Check base is absent for rules the NyaZygisk module adds. */
    rc = jb_policy_check_rule(out1, "allow zygote zygote_socket sock_file {read write getattr}",
                              report, sizeof(report));
    CHECK(rc == 1, "base should not contain zygote_socket read/write/getattr: %s", report);
    rc = jb_policy_check_rule(out1, "allow zygote su dir search", report, sizeof(report));
    CHECK(rc == 1, "base should not contain zygote su dir search: %s", report);
    rc = jb_policy_check_rule(out1, "allow zygote tmpfs file *", report, sizeof(report));
    CHECK(rc == 1, "base should not contain zygote tmpfs file *: %s", report);
    rc = jb_policy_check_rule(out1, "allow platform_app su binder { call transfer }",
                              report, sizeof(report));
    CHECK(rc == 1, "base should not contain built-in platform_app binder rule: %s", report);
    rc = jb_policy_check_rule(out1, "allow platform_app su fd use", report, sizeof(report));
    CHECK(rc == 1, "base should not contain built-in platform_app fd rule: %s", report);

    rc = jb_policy_apply_rules(out1, merged, ruleslist, report, sizeof(report));
    CHECK(rc == 0, "policy_apply_rules failed: %s", report);
    CHECK(strstr(report, "JB_POLICY_APPLY result=ok") != NULL, "apply result: %s", report);
    CHECK(strstr(report, "permissive_count=10") != NULL, "apply permissive count: %s", report);
    CHECK(strstr(report, "modules=3") != NULL, "apply modules count: %s", report);
    CHECK(strstr(report, "modules_skipped=1") != NULL, "apply skipped module count: %s", report);
    CHECK(strstr(report, "new_types=1") != NULL, "apply new type count: %s", report);
    CHECK(strstr(report, "new_attrs=1") != NULL, "apply new attribute count: %s", report);
    CHECK(strstr(report, "missing_symbols=") != NULL &&
          strstr(report, "missing_symbols=0") == NULL, "apply missing symbols: %s", report);
    CHECK(strstr(report, "parse_errors=") != NULL &&
          strstr(report, "parse_errors=0") == NULL, "apply parse errors: %s", report);
    CHECK(strstr(report, "unsupported=") != NULL &&
          strstr(report, "unsupported=0") == NULL, "apply unsupported: %s", report);
    CHECK(strstr(report, "rules_applied=0") == NULL, "apply rules applied: %s", report);

    rc = jb_policy_validate(merged, JB_POLICY_REQUIRED_NAMES, report, sizeof(report));
    CHECK(rc == 0, "merged policy validation failed: %s", report);
    CHECK(strstr(report, "permissive_count=10") != NULL, "merged permissive count: %s", report);
    CHECK(strstr(report, "types_nprim=4152") != NULL, "merged new type+attr count: %s", report);

    rc = jb_policy_check_rule(merged, "allow zygote zygote_socket sock_file {read write getattr}",
                              report, sizeof(report));
    CHECK(rc == 0, "merged should contain zygote_socket rule: %s", report);
    CHECK(strstr(report, "JB_POLICY_QUERY result=present") != NULL, "query result: %s", report);
    rc = jb_policy_check_rule(merged, "allow zygote su dir search", report, sizeof(report));
    CHECK(rc == 0, "merged should contain zygote su dir search: %s", report);
    rc = jb_policy_check_rule(merged, "allow zygote tmpfs file *", report, sizeof(report));
    CHECK(rc == 0, "merged should contain zygote tmpfs wildcard rule: %s", report);
    rc = jb_policy_check_rule(merged, "allow platform_app su binder { call transfer }",
                              report, sizeof(report));
    CHECK(rc == 0, "merged should contain built-in platform_app binder rule: %s", report);
    rc = jb_policy_check_rule(merged, "allow platform_app su fd use", report, sizeof(report));
    CHECK(rc == 0, "merged should contain built-in platform_app fd rule: %s", report);
    rc = jb_policy_check_rule(merged, "allow zygote zygisk_rezygisk_file sock_file { read write }",
                              report, sizeof(report));
    CHECK(rc == 0, "merged should contain new-type rule: %s", report);
    rc = jb_policy_check_rule(merged, "allow phantomsu_test_attr zygote process sigchld",
                              report, sizeof(report));
    CHECK(rc == 1, "merged should resolve new attribute symbol: %s", report);
    rc = jb_policy_check_rule(out1, "allow phantomsu_test_attr zygote process sigchld",
                              report, sizeof(report));
    CHECK(rc == 2, "base should not contain new attribute symbol: %s", report);
    rc = jb_policy_check_rule(merged, "allow zygote magisk lnk_file read", report, sizeof(report));
    CHECK(rc == 2, "missing type magisk should be skipped, query failed: %s", report);
    CHECK(strstr(report, "symbol=tgt:magisk") != NULL, "missing magisk symbol: %s", report);
    rc = jb_policy_check_rule(merged, "allow zygote", report, sizeof(report));
    CHECK(rc == 2, "malformed query should fail: %s", report);

    /* Attribute expansion: source/target attributes, including a new attribute
     * and a base-policy attribute with concrete members, must produce concrete
     * avtab rules and query as present only when all members are present. */
    rc = jb_policy_check_rule(merged, "allow phantomsu_test_attr zygote sock_file read",
                              report, sizeof(report));
    CHECK(rc == 0, "merged should contain new-attribute source rule: %s", report);
    CHECK(strstr(report, "atoms=1 present=1 absent=0") != NULL,
          "new-attribute source atoms: %s", report);
    rc = jb_policy_check_rule(merged, "allow zygisk_rezygisk_file zygote sock_file read",
                              report, sizeof(report));
    CHECK(rc == 0, "merged should contain concrete source member rule: %s", report);
    rc = jb_policy_check_rule(merged, "allow zygote zygisk_rezygisk_file file read",
                              report, sizeof(report));
    CHECK(rc == 0, "merged should contain concrete target member rule: %s", report);
    rc = jb_policy_check_rule(merged, "allow phantomsu_test_attr self file read",
                              report, sizeof(report));
    CHECK(rc == 0, "merged should contain attribute self rule: %s", report);
    rc = jb_policy_check_rule(merged, "allow zygisk_rezygisk_file zygisk_rezygisk_file file read",
                              report, sizeof(report));
    CHECK(rc == 0, "merged should contain self member rule: %s", report);

    rc = jb_policy_check_rule(merged, "allow charger_type zygote sock_file read",
                              report, sizeof(report));
    CHECK(rc == 0, "merged should contain base-attribute source rule: %s", report);
    CHECK(strstr(report, "atoms=2 present=2 absent=0") != NULL,
          "base-attribute source atoms: %s", report);
    rc = jb_policy_check_rule(out1, "allow charger_type zygote sock_file read",
                              report, sizeof(report));
    CHECK(rc == 1, "base should not contain base-attribute source rule: %s", report);
    CHECK(strstr(report, "atoms=2 present=0 absent=2") != NULL,
          "base-attribute source base atoms: %s", report);
    rc = jb_policy_check_rule(merged, "allow charger zygote sock_file read",
                              report, sizeof(report));
    CHECK(rc == 0, "merged should contain charger source member rule: %s", report);
    rc = jb_policy_check_rule(merged, "allow charger_vendor zygote sock_file read",
                              report, sizeof(report));
    CHECK(rc == 0, "merged should contain charger_vendor source member rule: %s", report);
    rc = jb_policy_check_rule(out1, "allow charger zygote sock_file read",
                              report, sizeof(report));
    CHECK(rc == 1, "base should not contain charger source member rule: %s", report);
    rc = jb_policy_check_rule(out1, "allow charger_vendor zygote sock_file read",
                              report, sizeof(report));
    CHECK(rc == 1, "base should not contain charger_vendor source member rule: %s", report);

    rc = jb_policy_check_rule(merged, "allow zygote charger_type file read",
                              report, sizeof(report));
    CHECK(rc == 0, "merged should contain base-attribute target rule: %s", report);
    CHECK(strstr(report, "atoms=2 present=2 absent=0") != NULL,
          "base-attribute target atoms: %s", report);
    rc = jb_policy_check_rule(out1, "allow zygote charger_type file read",
                              report, sizeof(report));
    CHECK(rc == 1, "base should not contain base-attribute target rule: %s", report);
    CHECK(strstr(report, "atoms=2 present=0 absent=2") != NULL,
          "base-attribute target base atoms: %s", report);
    rc = jb_policy_check_rule(merged, "allow zygote charger file read",
                              report, sizeof(report));
    CHECK(rc == 0, "merged should contain charger target member rule: %s", report);
    rc = jb_policy_check_rule(merged, "allow zygote charger_vendor file read",
                              report, sizeof(report));
    CHECK(rc == 0, "merged should contain charger_vendor target member rule: %s", report);
    rc = jb_policy_check_rule(out1, "allow zygote charger file read",
                              report, sizeof(report));
    CHECK(rc == 1, "base should not contain charger target member rule: %s", report);
    rc = jb_policy_check_rule(out1, "allow zygote charger_vendor file read",
                              report, sizeof(report));
    CHECK(rc == 1, "base should not contain charger_vendor target member rule: %s", report);

    /* Re-applying the same expanded rules to the merged policy must be
     * idempotent and must not create duplicate avtab entries. libsepol
     * canonicalizes a policy that contains newly added symbols on read/write,
     * so compare against a pure read/write of the same merged policy. */
    CHECK(sha256_file(merged, merged_sha, sizeof(merged_sha)) == 0, "sha merged");
    snprintf(reserializelist, sizeof(reserializelist), "%s/reserialize.list", dir);
    {
        FILE *rl = fopen(reserializelist, "wb");
        CHECK(rl != NULL, "open reserialize list");
        if (rl) {
            fprintf(rl, "%s\n", garbagerules);
            fclose(rl);
        }
    }
    rc = jb_policy_apply_rules(merged, out2, reserializelist, report, sizeof(report));
    CHECK(rc == 0, "canonical reserialize of merged policy failed: %s", report);
    CHECK(sha256_file(out2, reserialized_sha, sizeof(reserialized_sha)) == 0,
          "sha reserialized merged");
    rc = jb_policy_apply_rules(merged, out2, ruleslist, report, sizeof(report));
    CHECK(rc == 0, "re-apply expanded rules failed: %s", report);
    CHECK(strstr(report, "new_types=0") != NULL, "re-apply new_types: %s", report);
    CHECK(strstr(report, "new_attrs=0") != NULL, "re-apply new_attrs: %s", report);
    CHECK(sha256_file(out2, sha, sizeof(sha)) == 0 && strcmp(sha, reserialized_sha) == 0,
          "re-apply changed canonical policy/duplicated entries: %s vs %s",
          sha, reserialized_sha);
    rc = jb_policy_validate(out2, JB_POLICY_REQUIRED_NAMES, report, sizeof(report));
    CHECK(rc == 0, "re-applied merged validation failed: %s", report);
    rc = jb_policy_check_rule(out2, "allow phantomsu_test_attr zygote sock_file read",
                              report, sizeof(report));
    CHECK(rc == 0, "re-applied policy lost new-attribute source rule: %s", report);
    rc = jb_policy_check_rule(out2, "allow zygote charger_type file read",
                              report, sizeof(report));
    CHECK(rc == 0, "re-applied policy lost base-attribute target rule: %s", report);

    /* A rule already present in the base policy must not add a duplicate or
     * change the serialized policy. */
    snprintf(existingrules, sizeof(existingrules), "%s/existing.sepolicy.rule", dir);
    snprintf(existinglist, sizeof(existinglist), "%s/existing.list", dir);
    CHECK(write_text(existingrules, "allow init init unix_dgram_socket sendto\n") == 0,
          "write existing rule");
    {
        FILE *el = fopen(existinglist, "wb");
        CHECK(el != NULL, "open existing list");
        if (el) {
            fprintf(el, "%s\n", existingrules);
            fclose(el);
        }
    }
    rc = jb_policy_apply_rules(out1, out2, existinglist, report, sizeof(report));
    CHECK(rc == 0, "existing-rule apply failed: %s", report);
    CHECK(strstr(report, "rules_applied=3") != NULL,
          "existing-rule apply should count built-in plus present rule: %s", report);
    CHECK(sha256_file(out2, existing_sha, sizeof(existing_sha)) == 0, "sha existing rule");

    /* Garbage-only module rules must still apply cleanly and keep the built-in
     * platform_app rules. */
    CHECK(write_text(ruleslist, "") == 0, "truncate rules list");
    {
        FILE *rl = fopen(ruleslist, "wb");
        CHECK(rl != NULL, "reopen rules list");
        if (rl) {
            fprintf(rl, "%s\n", garbagerules);
            fclose(rl);
        }
    }
    rc = jb_policy_apply_rules(out1, merged, ruleslist, report, sizeof(report));
    CHECK(rc == 0, "garbage-only apply should not fail: %s", report);
    CHECK(strstr(report, "JB_POLICY_APPLY result=ok") != NULL, "garbage apply result: %s", report);
    CHECK(strstr(report, "rules_applied=2") != NULL,
          "garbage apply should apply only the built-in rules: %s", report);
    CHECK(sha256_file(merged, builtin_sha, sizeof(builtin_sha)) == 0,
          "sha built-in-only policy");
    CHECK(strcmp(existing_sha, builtin_sha) == 0,
          "rule already in base changed policy/duplicated entries: %s vs %s",
          existing_sha, builtin_sha);
    rc = jb_policy_check_rule(merged, "allow init init unix_dgram_socket sendto",
                              report, sizeof(report));
    CHECK(rc == 0, "existing base rule should remain present: %s", report);
    rc = jb_policy_check_rule(merged, "allow platform_app su binder { call transfer }",
                              report, sizeof(report));
    CHECK(rc == 0, "garbage-only apply lost built-in platform_app binder rule: %s", report);
    rc = jb_policy_check_rule(merged, "allow platform_app su fd use", report, sizeof(report));
    CHECK(rc == 0, "garbage-only apply lost built-in platform_app fd rule: %s", report);

    /* Rebuilding from already-merged input must stay valid and keep rules. */
    rc = jb_policy_apply_rules(merged, out2, ruleslist, report, sizeof(report));
    CHECK(rc == 0, "apply on merged input failed: %s", report);

    char shortp[512], badp[512];
    snprintf(shortp, sizeof(shortp), "%s/short.bin", dir);
    snprintf(badp, sizeof(badp), "%s/bad.bin", dir);
    CHECK(copy_prefix(stock, shortp, 64) == 0, "copy prefix");
    rc = jb_policy_prepare(shortp, out2, report, sizeof(report));
    CHECK(rc != 0, "truncated policy should fail");
    CHECK(strstr(report, "JB_POLICY result=failed") != NULL, "truncated result: %s", report);

    unsigned char *raw = NULL;
    size_t rawlen = 0;
    CHECK(read_all(stock, &raw, &rawlen) == 0 && rawlen > 32, "read stock bytes");
    if (raw && rawlen > 32) {
        raw[0] ^= 0xff;
        CHECK(write_bytes(badp, raw, rawlen) == 0, "write bad magic policy");
        rc = jb_policy_prepare(badp, out2, report, sizeof(report));
        CHECK(rc != 0, "bad magic policy should fail");
        CHECK(strstr(report, "error=bad-policy-magic") != NULL, "bad magic result: %s", report);
    }
    free(raw);

    unlink(stock);
    unlink(out1);
    unlink(out2);
    unlink(shortp);
    unlink(badp);
    unlink(merged);
    unlink(nyrules);
    unlink(rezyrules);
    unlink(badrules);
    unlink(garbagerules);
    unlink(ruleslist);
    unlink(existingrules);
    unlink(existinglist);
    unlink(reserializelist);
    rmdir(dir);

    if (failures) {
        fprintf(stderr, "%d policy test(s) failed\n", failures);
        return 1;
    }
    printf("test_jailbreak_policy: all checks passed\n");
    return 0;
}
