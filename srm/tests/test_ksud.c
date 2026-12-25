/* Host tests for the ksud-compatible translation layer. No daemon, no device. */
#include "ksud.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

static void put16(unsigned char *p, unsigned v) {
    p[0] = (unsigned char)(v & 0xff);
    p[1] = (unsigned char)((v >> 8) & 0xff);
}

static void put32(unsigned char *p, unsigned long v) {
    p[0] = (unsigned char)(v & 0xff);
    p[1] = (unsigned char)((v >> 8) & 0xff);
    p[2] = (unsigned char)((v >> 16) & 0xff);
    p[3] = (unsigned char)((v >> 24) & 0xff);
}

/* Writes a one-entry, stored (method 0) zip, which is enough to exercise the
 * reader: header walk, path checks, module.prop rule, entry mode. Real zips put
 * the mode in the central directory; 0 leaves it out, as the old fixtures did. */
static int make_zip(const char *path, const char *name, const char *data,
                    unsigned mode) {
    unsigned char buf[1024];
    size_t nl = strlen(name), dl = strlen(data);
    size_t n;
    memset(buf, 0, sizeof buf);
    put32(buf + 0, 0x04034b50);
    put16(buf + 4, 20);
    put32(buf + 18, dl);
    put32(buf + 22, dl);
    put16(buf + 26, (unsigned)nl);
    n = 30;
    memcpy(buf + n, name, nl);
    n += nl;
    memcpy(buf + n, data, dl);
    n += dl;
    size_t cd_off = n;
    put32(buf + n, 0x02014b50);
    put16(buf + n + 4, 20);
    put16(buf + n + 6, 20);
    put32(buf + n + 20, dl);
    put32(buf + n + 24, dl);
    put16(buf + n + 28, (unsigned)nl);
    put32(buf + n + 38, (unsigned long)mode << 16);
    put32(buf + n + 42, 0);
    n += 46;
    memcpy(buf + n, name, nl);
    n += nl;
    size_t cd_size = n - cd_off;
    put32(buf + n, 0x06054b50);
    put16(buf + n + 8, 1);
    put16(buf + n + 10, 1);
    put32(buf + n + 12, (unsigned long)cd_size);
    put32(buf + n + 16, (unsigned long)cd_off);
    n += 22;
    FILE *f = fopen(path, "wb");
    if (!f)
        return -1;
    size_t w = fwrite(buf, 1, n, f);
    fclose(f);
    return w == n ? 0 : -1;
}

static int checks;
static int failures;

static void ok(int cond, const char *what) {
    checks++;
    if (!cond) {
        failures++;
        printf("FAIL %s\n", what);
    }
}

static void expect(int argc, char **argv, const char *const *want, int wantc,
                   const char *what) {
    struct ksud_cmd c;
    char err[256] = {0};
    enum ksud_result r = ksud_translate(argc, argv, &c, err, sizeof(err));
    int good = (r == KSUD_RUN) && c.argc == wantc;
    for (int i = 0; good && i < wantc; i++)
        if (strcmp(c.argv[i], want[i]) != 0)
            good = 0;
    if (!good)
        printf("  %s: got r=%d argc=%d first=%s\n", what, (int)r, c.argc,
               c.argc ? c.argv[0] : "(none)");
    ok(good, what);
}

static void expect_error(int argc, char **argv, const char *needle,
                         const char *what) {
    struct ksud_cmd c;
    char err[256] = {0};
    enum ksud_result r = ksud_translate(argc, argv, &c, err, sizeof(err));
    int good = (r == KSUD_ERROR) && strstr(err, needle) != NULL;
    if (!good)
        printf("  %s: r=%d err=%s\n", what, (int)r, err);
    ok(good, what);
}

int main(void) {
    {
        char *a[] = {"su", "-c", "id"};
        const char *w[] = {"srm", "su", "-c", "id"};
        expect(3, a, w, 4, "su -c forwards to srm su");
    }
    {
        char *a[] = {"su"};
        const char *w[] = {"srm", "su"};
        expect(1, a, w, 2, "bare su forwards");
    }
    {
        char *a[] = {"module", "list"};
        const char *w[] = {"srm", "modules"};
        expect(2, a, w, 2, "module list -> srm modules");
    }
    {
        char *a[] = {"soft-reboot"};
        const char *w[] = {"srm", "soft-reboot", "start"};
        expect(1, a, w, 3, "soft-reboot -> srm soft-reboot start");
    }
    {
        char *a[] = {"soft-reboot", "--dry-run"};
        const char *w[] = {"srm", "soft-reboot", "dry-run"};
        expect(2, a, w, 3, "soft-reboot --dry-run -> dry-run plan");
    }
    {
        char *a[] = {"soft-reboot", "--status"};
        const char *w[] = {"srm", "soft-reboot", "status"};
        expect(2, a, w, 3, "soft-reboot --status -> job status");
    }
    {
        char *a[] = {"soft-reboot", "--bogus"};
        expect_error(2, a, "usage", "soft-reboot rejects an unknown flag");
    }
    {
        char *a[] = {"soft-reboot", "extra", "args"};
        expect_error(3, a, "usage", "soft-reboot rejects extra arguments");
    }
    {
        char *a[] = {"module", "install", "/data/local/tmp/mod"};
        const char *w[] = {"srm", "install", "/data/local/tmp/mod"};
        expect(3, a, w, 3, "module install -> srm install");
    }
    {
        char *a[] = {"module", "enable", "m3probe"};
        const char *w[] = {"srm", "enable", "m3probe"};
        expect(3, a, w, 3, "module enable -> srm enable");
    }
    {
        char *a[] = {"module", "disable", "m3probe"};
        const char *w[] = {"srm", "disable", "m3probe"};
        expect(3, a, w, 3, "module disable -> srm disable");
    }
    {
        char *a[] = {"module", "remove", "m3probe"};
        const char *w[] = {"srm", "remove", "m3probe", "now"};
        expect(3, a, w, 4, "module remove -> srm remove ID now");
    }
    {
        char *a[] = {"module", "uninstall", "m3probe"};
        const char *w[] = {"srm", "remove", "m3probe"};
        expect(3, a, w, 3, "module uninstall marks removal for the next sweep");
    }
    {
        char *a[] = {"module", "restore", "m3probe"};
        const char *w[] = {"srm", "restore", "m3probe"};
        expect(3, a, w, 3, "module restore -> srm restore");
    }
    {
        char *a[] = {"module", "action", "webprobe"};
        const char *w[] = {"srm", "action", "webprobe"};
        expect(3, a, w, 3, "module action -> srm action");
    }
    {
        char *a[] = {"module", "webroot", "webprobe", "index.html"};
        const char *w[] = {"srm", "webroot", "webprobe", "index.html"};
        expect(4, a, w, 4, "module webroot -> srm webroot");
    }
    {
        char *a[] = {"policy", "allow", "10123", "com.example.other"};
        const char *w[] = {"srm", "grant", "10123", "com.example.other"};
        expect(4, a, w, 4, "policy allow -> srm grant");
    }
    {
        char *a[] = {"policy", "deny", "10123", "com.example.other"};
        const char *w[] = {"srm", "deny", "10123", "com.example.other"};
        expect(4, a, w, 4, "policy deny -> srm deny");
    }
    {
        char *a[] = {"policy", "revoke", "10123"};
        const char *w[] = {"srm", "revoke", "10123"};
        expect(3, a, w, 3, "policy revoke -> srm revoke");
    }
    {
        char *a[] = {"status"};
        const char *w[] = {"srm", "ping"};
        expect(1, a, w, 2, "status -> srm ping");
    }
    {
        char *a[] = {"diag"};
        const char *w[] = {"srm", "diag"};
        expect(1, a, w, 2, "diag -> srm diag");
    }

    {
        struct ksud_cmd c;
        char err[256] = {0};
        char *a[] = {"--version"};
        ok(ksud_translate(1, a, &c, err, sizeof(err)) == KSUD_VERSION,
           "--version reports the version");
        ok(strstr(ksud_version(), "SRM1") != NULL, "version names the protocol");
    }

    {
        struct ksud_cmd c;
        char err[256] = {0};
        char *a[] = {"info"};
        ok(ksud_translate(1, a, &c, err, sizeof(err)) == KSUD_INFO,
           "info prints the status block");
        char *b[] = {"debug"};
        ok(ksud_translate(1, b, &c, err, sizeof(err)) == KSUD_INFO,
           "debug is an alias of info");
    }

    {
        char *a[] = {"late-load"};
        const char *w[] = {"srm", "jailbreak", "activate"};
        expect(1, a, w, 3, "late-load -> srm jailbreak activate");
    }
    {
        char *a[] = {"late-load", "--allow-shell", "--kmi", "android12-5.10", "--package-name=com.phantomsu.app"};
        const char *w[] = {"srm", "jailbreak", "activate", "--allow-shell"};
        expect(5, a, w, 4, "late-load accepts KernelSU-Next flags");
    }
    {
        char *a[] = {"late-load", "--kmi"};
        expect_error(2, a, "missing value", "late-load rejects a missing option value");
    }
    {
        char *a[] = {"post-fs-data"};
        expect_error(1, a, "boot hooks", "post-fs-data is refused with a reason");
    }
    {
        char *a[] = {"service"};
        expect_error(1, a, "boot hooks", "service is refused with a reason");
    }
    {
        char *a[] = {"module", "show", "m3probe"};
        const char *w[] = {"srm", "moduleinfo", "m3probe"};
        expect(3, a, w, 3, "module show -> srm moduleinfo");
        struct ksud_cmd c;
        char err[256] = {0};
        ksud_translate(3, a, &c, err, sizeof err);
        ok(c.decode_moduleinfo == 1, "module show decodes metadata for humans");
        char *b[] = {"module", "status", "m3probe"};
        ksud_translate(3, b, &c, err, sizeof err);
        ok(c.decode_moduleinfo == 1, "module status decodes metadata for humans");
        char *l[] = {"module", "list"};
        ksud_translate(2, l, &c, err, sizeof err);
        ok(c.decode_moduleinfo == 0, "module list stays raw");
    }
    {
        char *a[] = {"module", "status"};
        expect_error(2, a, "usage", "module status needs a module id");
    }
    {
        const char *raw =
            "id=zygisksu state=enabled "
            "version=v2.7%20%28439-1bb0d70-release%29 versionCode=439 "
            "name=NyaZygisk author=JingMatrix%2C%20NkBe "
            "description=%5BMonitor%3A%20OK%2C%20NyaZygisk%2064-bit%3A%20OK%5D%20"
            "Zygote%20injection%20with%20ptrace. "
            "dir=%2Fdata%2Flocal%2Ftmp%2Fsrm%2Fdb%2Fmodules%2Fzygisksu "
            "metamodule=0 action=0 web=1";
        char decoded[2048];
        ok(ksud_decode_moduleinfo(raw, decoded, sizeof decoded) == 0,
           "moduleinfo decode succeeds");
        ok(strstr(decoded, "version=v2.7 (439-1bb0d70-release)\n") != NULL,
           "module show decodes version");
        ok(strstr(decoded, "name=NyaZygisk\n") != NULL,
           "module show decodes name");
        ok(strstr(decoded, "author=JingMatrix, NkBe\n") != NULL,
           "module show decodes author");
        ok(strstr(decoded, "description=[Monitor: OK, NyaZygisk 64-bit: OK] Zygote injection with ptrace.\n") != NULL,
           "module show decodes description");
        ok(strstr(decoded, "dir=/data/local/tmp/srm/db/modules/zygisksu\n") != NULL,
           "module show decodes dir");
        ok(strstr(decoded, "%20") == NULL && strstr(decoded, "%2F") == NULL,
           "module show leaves no URL escapes");
        ok(ksud_decode_moduleinfo(NULL, decoded, sizeof decoded) == -1,
           "moduleinfo decode rejects null input");
    }
    {
        char *a[] = {"policy", "allow", "10123"};
        expect_error(3, a, "usage", "policy allow needs uid and package");
    }
    {
        char *a[] = {"module", "metamodule"};
        struct ksud_cmd c;
        char err[256] = {0};
        enum ksud_result r = ksud_translate(2, a, &c, err, sizeof(err));
        ok(r == KSUD_METAMODULE && c.argc == 3 &&
               !strcmp(c.argv[0], "srm") && !strcmp(c.argv[1], "jailbreak") &&
               !strcmp(c.argv[2], "status") && c.metamodule == 1,
           "module metamodule queries jailbreak status");
        ok(ksud_op_needs_session(&c) == 0, "module metamodule needs no session");
        char *bad[] = {"module", "metamodule", "extra"};
        expect_error(3, bad, "usage", "module metamodule rejects arguments");
    }
    {
        struct ksud_cmd c;
        char err[256] = {0};
        char *g[] = {"module", "config", "get", "alpha"};
        ok(ksud_translate(4, g, &c, err, sizeof(err)) == KSUD_MODULE_CONFIG &&
               c.config_op == 1 && !strcmp(c.config_key, "alpha") &&
               c.config_temp == 0 && c.config_stdin == 0 && c.config_internal == NULL,
           "module config get parses key");
        char *s[] = {"module", "config", "--internal", "demo", "set", "alpha", "one", "--temp"};
        ok(ksud_translate(8, s, &c, err, sizeof(err)) == KSUD_MODULE_CONFIG &&
               c.config_op == 2 && !strcmp(c.config_key, "alpha") &&
               !strcmp(c.config_value, "one") && c.config_temp == 1 &&
               c.config_internal && !strcmp(c.config_internal, "demo"),
           "module config --internal set --temp parses");
        char *si[] = {"module", "config", "set", "beta", "--stdin", "--internal=x"};
        ok(ksud_translate(6, si, &c, err, sizeof(err)) == KSUD_MODULE_CONFIG &&
               c.config_op == 2 && c.config_value == NULL && c.config_stdin == 1 &&
               c.config_internal && !strcmp(c.config_internal, "x"),
           "module config set --stdin has no value");
        char *l[] = {"module", "config", "list"};
        ok(ksud_translate(3, l, &c, err, sizeof(err)) == KSUD_MODULE_CONFIG &&
               c.config_op == 3, "module config list parses");
        char *d[] = {"module", "config", "delete", "alpha", "--temp"};
        ok(ksud_translate(5, d, &c, err, sizeof(err)) == KSUD_MODULE_CONFIG &&
               c.config_op == 4 && c.config_temp == 1 && !strcmp(c.config_key, "alpha"),
           "module config delete --temp parses");
        char *cl[] = {"module", "config", "clear", "-t"};
        ok(ksud_translate(4, cl, &c, err, sizeof(err)) == KSUD_MODULE_CONFIG &&
               c.config_op == 5 && c.config_temp == 1, "module config clear -t parses");
        char *mk[] = {"module", "config", "get"};
        expect_error(3, mk, "missing key", "module config get needs a key");
        char *badsub[] = {"module", "config", "frobnicate"};
        expect_error(3, badsub, "usage", "module config rejects unknown action");
        char *badopt[] = {"module", "config", "set", "a1", "v", "--bogus"};
        expect_error(6, badopt, "unknown option", "module config rejects unknown option");
        char *internal_missing[] = {"module", "config", "--internal"};
        expect_error(3, internal_missing, "--internal", "module config --internal needs a name");
    }
    {
        struct ksud_cmd c;
        char err[256] = {0};
        char *en[] = {"module", "risk", "enable"};
        ok(ksud_translate(3, en, &c, err, sizeof(err)) == KSUD_RISK &&
               c.risk_op == 1 && c.argc == 0,
           "module risk enable parses");
        ok(ksud_op_needs_session(&c) == 0, "module risk enable needs no session");
        char *dis[] = {"module", "risk", "disable"};
        ok(ksud_translate(3, dis, &c, err, sizeof(err)) == KSUD_RISK &&
               c.risk_op == 2, "module risk disable parses");
        char *st[] = {"module", "risk", "status"};
        ok(ksud_translate(3, st, &c, err, sizeof(err)) == KSUD_RISK &&
               c.risk_op == 3, "module risk status parses");
        char *missing[] = {"module", "risk"};
        expect_error(2, missing, "usage: ksud module risk", "module risk needs an action");
        char *bogus[] = {"module", "risk", "toggle"};
        expect_error(3, bogus, "usage: ksud module risk", "module risk rejects unknown action");
        char *extra[] = {"module", "risk", "status", "extra"};
        expect_error(4, extra, "usage: ksud module risk", "module risk rejects extra arguments");
        char *cfg[] = {"module", "config", "get", "alpha"};
        ok(ksud_translate(4, cfg, &c, err, sizeof(err)) == KSUD_MODULE_CONFIG &&
               c.risk_op == 0, "module config leaves risk_op clear");
    }
    {
        char tmpdir[] = "/tmp/ksudtestXXXXXX";
        ok(mkdtemp(tmpdir) != NULL, "temp dir for zip tests");
        char zip[256], bad[256], trav[256], stage[256], prop[320], err[256] = {0};
        const char *propbody = "id=ktest\nname=Kernel test\nversion=1.0\nversionCode=1\n";
        snprintf(zip, sizeof zip, "%s/good.zip", tmpdir);
        snprintf(bad, sizeof bad, "%s/bad.zip", tmpdir);
        snprintf(trav, sizeof trav, "%s/trav.zip", tmpdir);
        ok(make_zip(zip, "module.prop", propbody, 0) == 0,
           "writes a stored module zip");
        ok(make_zip(bad, "readme.txt", "hello", 0) == 0,
           "writes a zip without module.prop");
        ok(make_zip(trav, "../evil.txt", "x", 0100755) == 0,
           "writes a traversal zip whose entry is 0755");
        setenv("KSUD_STAGE_DIR", tmpdir, 1);

        char *za[] = {"module", "install", zip};
        struct ksud_cmd zc;
        ok(ksud_translate(3, za, &zc, err, sizeof err) == KSUD_INSTALL_ZIP,
           "module install .zip selects the zip path");
        ok(zc.zip == za[2], "zip path is carried in the plan");

        ok(ksud_zip_stage(zip, stage, sizeof stage, err, sizeof err) == 0,
           "a module zip stages");
        snprintf(prop, sizeof prop, "%s/module.prop", stage);
        ok(access(prop, R_OK) == 0, "module.prop landed in the stage dir");

        /* The recorded mode decides the exec bit, and only for a file that was
         * fully extracted: the refused traversal entry below is also 0755. */
        char exezip[256], exestage[256], tool[320];
        snprintf(exezip, sizeof exezip, "%s/exec.zip", tmpdir);
        ok(make_zip(exezip, "module.prop", propbody, 0100755) == 0,
           "writes a module zip whose entry is 0755");
        ok(ksud_zip_stage(exezip, exestage, sizeof exestage, err, sizeof err) == 0,
           "the 0755 module zip stages");
        snprintf(tool, sizeof tool, "%s/module.prop", exestage);
        ok(access(tool, X_OK) == 0, "the exec bit of a zip entry survives");
        snprintf(tool, sizeof tool, "%s/module.prop", stage);
        ok(access(tool, X_OK) != 0, "an entry with no recorded mode stays 0644");

        err[0] = 0;
        ok(ksud_zip_stage(bad, stage, sizeof stage, err, sizeof err) == -1,
           "a zip without module.prop is rejected");
        ok(strstr(err, "module.prop") != NULL, "rejection names module.prop");

        err[0] = 0;
        ok(ksud_zip_stage(trav, stage, sizeof stage, err, sizeof err) == -1,
           "a traversal entry is refused");
        snprintf(tool, sizeof tool, "%s/evil.txt", tmpdir);
        ok(access(tool, F_OK) != 0,
           "a refused entry is never written, so it is never made executable");

        char *da[] = {"module", "install", "/data/local/tmp/mod"};
        struct ksud_cmd dc;
        err[0] = 0;
        ok(ksud_translate(3, da, &dc, err, sizeof err) == KSUD_RUN,
           "a directory install still maps to srm install");
        ok(dc.argc == 3 && !strcmp(dc.argv[1], "install") &&
               !strcmp(dc.argv[2], "/data/local/tmp/mod"),
           "directory install argv is srm install DIR");

        char cleanup[320];
        snprintf(cleanup, sizeof cleanup, "rm -rf '%s'", tmpdir);
        if (system(cleanup) != 0) { /* best effort */ }
    }

    {
        struct ksud_cmd c;
        char err[256] = {0};
        char *m[] = {"module", "remove", "ksunprobe"};
        ksud_translate(3, m, &c, err, sizeof err);
        ok(ksud_op_needs_session(&c) == 1, "module remove needs a session");
        char *restore[] = {"module", "restore", "m3probe"};
        ksud_translate(3, restore, &c, err, sizeof err);
        ok(ksud_op_needs_session(&c) == 1, "module restore needs a session");
        char *p[] = {"policy", "revoke", "10123"};
        ksud_translate(3, p, &c, err, sizeof err);
        ok(ksud_op_needs_session(&c) == 0, "policy needs no session");
        char *cfg[] = {"module", "config", "get", "alpha"};
        ksud_translate(4, cfg, &c, err, sizeof err);
        ok(ksud_op_needs_session(&c) == 0, "module config needs no session");
        char *risk[] = {"module", "risk", "status"};
        ksud_translate(3, risk, &c, err, sizeof err);
        ok(ksud_op_needs_session(&c) == 0, "module risk needs no session");
        char id[16] = {0};
        ok(ksud_parse_session("OK session=7 uid=2000", id, sizeof id) == 0 &&
               !strcmp(id, "7"),
           "parses the session id from an open reply");
        ok(ksud_parse_session("OK uid=2000", id, sizeof id) == -1,
           "rejects a reply without a session");
        ok(ksud_parse_session("OK session=12 uid=2000", id, sizeof id) == 0 &&
               !strcmp(id, "12"),
           "parses a two-digit session id");
        ok(ksud_parse_session("OK pong uid=2000 sessions=12", id, sizeof id) == -1,
           "does not mistake sessions= for session=");
    }

    {
        char *a[] = {"insmod", "/system/lib/modules/x.ko"};
        expect_error(2, a, "signatures", "insmod is refused with a reason");
    }
    {
        char *a[] = {"frobnicate"};
        expect_error(1, a, "unknown command", "unknown verb is refused");
    }
    expect_error(0, NULL, "usage", "no arguments prints usage");

    printf("test_ksud: %d checks, %d failures\n", checks, failures);
    return failures ? 1 : 0;
}
