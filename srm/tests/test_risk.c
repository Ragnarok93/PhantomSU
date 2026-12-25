/* Host tests for the KernelSU-Next-compatible module risk engine. No device. */
#include "risk.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <zlib.h>

static int checks;
static int failures;

static void ok(int cond, const char *what) {
    checks++;
    if (!cond) {
        failures++;
        printf("FAIL %s\n", what);
    }
}

static void w16(unsigned char *p, unsigned v) {
    p[0] = (unsigned char)(v & 0xff);
    p[1] = (unsigned char)((v >> 8) & 0xff);
}

static void w32(unsigned char *p, unsigned long v) {
    p[0] = (unsigned char)(v & 0xff);
    p[1] = (unsigned char)((v >> 8) & 0xff);
    p[2] = (unsigned char)((v >> 16) & 0xff);
    p[3] = (unsigned char)((v >> 24) & 0xff);
}

struct zent {
    const char *name;
    const unsigned char *data;
    size_t len;
    int deflate;
};

static unsigned char *raw_deflate(const unsigned char *data, size_t len,
                                  size_t *outlen) {
    z_stream zs;
    memset(&zs, 0, sizeof(zs));
    if (deflateInit2(&zs, Z_DEFAULT_COMPRESSION, Z_DEFLATED, -MAX_WBITS, 8,
                     Z_DEFAULT_STRATEGY) != Z_OK)
        return NULL;
    uLong bound = deflateBound(&zs, (uLong)len) + 32;
    unsigned char *out = malloc((size_t)bound);
    if (!out) {
        deflateEnd(&zs);
        return NULL;
    }
    zs.next_in = (Bytef *)data;
    zs.avail_in = (uInt)len;
    zs.next_out = out;
    zs.avail_out = (uInt)bound;
    int rc = deflate(&zs, Z_FINISH);
    *outlen = (size_t)zs.total_out;
    deflateEnd(&zs);
    if (rc != Z_STREAM_END) {
        free(out);
        return NULL;
    }
    return out;
}

/* Builds a standard ZIP with stored or raw-deflated entries. */
static int make_zip(const char *path, const struct zent *e, size_t n) {
    if (n > 64) return -1;
    unsigned char *comp[64] = {0};
    size_t csize[64] = {0};
    unsigned long crc[64] = {0};
    size_t total = 22;
    for (size_t i = 0; i < n; i++) {
        size_t nl = strlen(e[i].name);
        if (e[i].deflate) {
            comp[i] = raw_deflate(e[i].data, e[i].len, &csize[i]);
            if (!comp[i]) goto fail;
        } else {
            csize[i] = e[i].len;
        }
        crc[i] = crc32(0L, Z_NULL, 0);
        if (e[i].len) crc[i] = crc32(crc[i], e[i].data, (uInt)e[i].len);
        total += 30 + nl + (e[i].deflate ? csize[i] : e[i].len);
        total += 46 + nl;
    }
    unsigned char *buf = calloc(1, total);
    if (!buf) goto fail;
    size_t off = 0;
    unsigned long local_off[64] = {0};
    for (size_t i = 0; i < n; i++) {
        size_t nl = strlen(e[i].name);
        unsigned char *h = buf + off;
        local_off[i] = (unsigned long)off;
        w32(h + 0, 0x04034b50u);
        w16(h + 4, 20);
        w16(h + 8, e[i].deflate ? 8 : 0);
        w32(h + 14, crc[i]);
        w32(h + 18, (unsigned long)csize[i]);
        w32(h + 22, (unsigned long)e[i].len);
        w16(h + 26, (unsigned)nl);
        memcpy(h + 30, e[i].name, nl);
        off += 30 + nl;
        if (e[i].deflate) {
            memcpy(buf + off, comp[i], csize[i]);
        } else if (e[i].len) {
            memcpy(buf + off, e[i].data, e[i].len);
        }
        off += e[i].deflate ? csize[i] : e[i].len;
    }
    size_t cd_off = off;
    for (size_t i = 0; i < n; i++) {
        size_t nl = strlen(e[i].name);
        unsigned char *h = buf + off;
        w32(h + 0, 0x02014b50u);
        w16(h + 4, 20);
        w16(h + 6, 20);
        w16(h + 10, e[i].deflate ? 8 : 0);
        w32(h + 16, crc[i]);
        w32(h + 20, (unsigned long)csize[i]);
        w32(h + 24, (unsigned long)e[i].len);
        w16(h + 28, (unsigned)nl);
        w32(h + 42, local_off[i]);
        memcpy(h + 46, e[i].name, nl);
        off += 46 + nl;
    }
    size_t cd_size = off - cd_off;
    unsigned char *t = buf + off;
    w32(t + 0, 0x06054b50u);
    w16(t + 8, (unsigned)n);
    w16(t + 10, (unsigned)n);
    w32(t + 12, (unsigned long)cd_size);
    w32(t + 16, (unsigned long)cd_off);
    off += 22;

    FILE *f = fopen(path, "wb");
    if (!f) {
        free(buf);
        goto fail;
    }
    size_t wrote = fwrite(buf, 1, off, f);
    fclose(f);
    free(buf);
    for (size_t i = 0; i < n; i++) free(comp[i]);
    return wrote == off ? 0 : -1;

fail:
    for (size_t i = 0; i < n; i++) free(comp[i]);
    return -1;
}

static void expect_text(const char *text, int want_matched,
                        enum srm_risk_severity severity, const char *reason_part,
                        const char *what) {
    struct srm_risk_match m;
    int r = srm_risk_match_text(text, strlen(text), &m);
    int good = (want_matched ? (r == 1 && m.matched) : (r == 0 && !m.matched));
    if (good && want_matched) {
        good = m.severity == severity &&
               (!reason_part || (m.reason && strstr(m.reason, reason_part)));
    }
    if (!good)
        printf("  %s: r=%d matched=%d sev=%d reason=%s\n", what, r, m.matched,
               (int)m.severity, m.reason ? m.reason : "(null)");
    ok(good, what);
}

static void upper_with_underscores(const char *in, char *out, size_t cap) {
    size_t o = 0;
    for (size_t i = 0; in[i] && o + 1 < cap; i++) {
        char c = in[i];
        if (c == ' ') c = '_';
        else if (c >= 'a' && c <= 'z') c = (char)(c - 'a' + 'A');
        out[o++] = c;
    }
    out[o] = 0;
}

static void test_matching(void) {
    struct {
        const char *pattern;
        enum srm_risk_severity severity;
        const char *reason_part;
    } rules[] = {
        { "integrity box", SRM_RISK_MEDIUM, "Break other modules" },
        { "root phantom fateh", SRM_RISK_HIGH, "Closed-source binaries" },
        { "fateh7", SRM_RISK_HIGH, "Closed-source binaries" },
        { "professorroot_dz", SRM_RISK_HIGH, "Closed-source binaries" },
        { "resusfs", SRM_RISK_LOW, "Signs of ai-generated code" },
        { "zygisk floating overlay menu", SRM_RISK_EXTREME, "Root-level backdoor" },
        { "zygisk_floating_menu", SRM_RISK_EXTREME, "Root-level backdoor" },
        { "fakelook1337", SRM_RISK_EXTREME, "Brick-level commands" },
        { "superpupermodule", SRM_RISK_EXTREME, "Brick-level commands" },
        { "zeromount", SRM_RISK_MEDIUM, "VFS mode" },
        { "meta-zeromount", SRM_RISK_MEDIUM, "VFS mode" },
    };
    for (size_t i = 0; i < sizeof(rules) / sizeof(rules[0]); i++) {
        char what[256];
        struct srm_risk_match m;
        int r = srm_risk_match_text(rules[i].pattern, strlen(rules[i].pattern), &m);
        snprintf(what, sizeof(what), "catalog pattern matched: %s", rules[i].pattern);
        ok(r == 1 && m.matched && m.severity == rules[i].severity &&
               m.reason && strstr(m.reason, rules[i].reason_part),
           what);

        char variant[128];
        upper_with_underscores(rules[i].pattern, variant, sizeof(variant));
        snprintf(what, sizeof(what), "case and separator variant matched: %s", variant);
        expect_text(variant, 1, rules[i].severity, rules[i].reason_part, what);
    }

    expect_text("integritybox", 0, SRM_RISK_LOW, NULL, "joined tokens do not match");
    expect_text("integrity boxes", 0, SRM_RISK_LOW, NULL, "different token does not match");
    expect_text("root phantomxyz fateh", 0, SRM_RISK_LOW, NULL, "non-contiguous tokens do not match");
    expect_text("fateh", 0, SRM_RISK_LOW, NULL, "partial pattern does not match");
    expect_text("resusfsx", 0, SRM_RISK_LOW, NULL, "pattern suffix does not match");
    expect_text("evil and payload", 0, SRM_RISK_LOW, NULL, "unknown text does not match");
    expect_text("\xef\xbd\x86\xef\xbd\x81\xef\xbd\x94\xef\xbd\x85\xef\xbd\x88\xef\xbc\x97", 0,
                SRM_RISK_HIGH, NULL, "ASCII-only tokenizer does not fold fullwidth text");

    expect_text("note: resusfs then integrity box", 1, SRM_RISK_MEDIUM,
                "Break other modules", "first catalog rule wins inside one file");
    expect_text("resusfs and FATEH7", 1, SRM_RISK_HIGH,
                "Closed-source binaries", "earlier catalog rule wins over a later file-order hit");
    expect_text("FATEH-7", 0, SRM_RISK_HIGH, NULL, "hyphen splits a single-token pattern");
    expect_text("xx zygisk floating overlay menu yy", 1, SRM_RISK_EXTREME,
                "Root-level backdoor", "multi-token overlay pattern matches");
    expect_text("xx zygisk_floating_menu yy", 1, SRM_RISK_EXTREME,
                "Root-level backdoor", "underscore pattern matches as tokens");
    expect_text("prefix-meta-zeromount-suffix", 1, SRM_RISK_MEDIUM,
                "VFS mode", "hyphenated suffix pattern matches");

    struct srm_risk_match m;
    ok(srm_risk_match_text("fateh7", 6, &m) == 1 && m.matched &&
           m.severity == SRM_RISK_HIGH && m.reason != NULL,
       "match_text accepts an explicit length without NUL");
    ok(srm_risk_match_text(NULL, 6, &m) == -1, "match_text rejects null text");
    ok(srm_risk_match_text("fateh7", 6, NULL) == -1, "match_text rejects null output");
    ok(srm_risk_severity_name(SRM_RISK_LOW) &&
           !strcmp(srm_risk_severity_name(SRM_RISK_LOW), "Low") &&
           !strcmp(srm_risk_severity_name(SRM_RISK_MEDIUM), "Medium") &&
           !strcmp(srm_risk_severity_name(SRM_RISK_HIGH), "High") &&
           !strcmp(srm_risk_severity_name(SRM_RISK_EXTREME), "Extreme"),
       "severity names use KernelSU-Next spelling");
}

static void test_messages(void) {
    struct srm_risk_match m = { 1, SRM_RISK_EXTREME,
        "Root-level backdoor | Spyware | SMS OTP grabber | Bank data hijacking" };
    char block[1024], pause[1024], timeout[1024];
    srm_risk_block_message(block, sizeof(block), &m);
    srm_risk_pause_message(pause, sizeof(pause), &m);
    srm_risk_timeout_message(timeout, sizeof(timeout));
    ok(strstr(block, "Installation Blocked") && strstr(block, "Severity: Extreme") &&
           strstr(block, "Root-level backdoor"),
       "block message names the rule and severity");
    ok(strstr(pause, "Installation Paused") && strstr(pause, "Severity: Extreme") &&
           strstr(pause, "volume-down key within 5 seconds"),
       "pause message asks for the volume-down key");
    ok(strstr(pause, "Module flagged by a security rule") &&
           strstr(pause, "Reason: Root-level backdoor"),
       "pause message repeats the rule reason");
    ok(strstr(timeout, "Installation Stopped") &&
           strstr(timeout, "Permission confirmation timed out") &&
           strstr(timeout, "not confirmed in time") &&
           strstr(timeout, "Severity:") == NULL && strstr(timeout, "Reason:") == NULL,
       "timeout message omits duplicate rule details");
}

static void test_zip_scan(const char *tmpdir) {
    char path[512], err[256];
    struct srm_risk_match m;

    struct zent clean[] = {
        { "module.prop", (const unsigned char *)"id=clean\nname=Clean\nversion=1\nversionCode=1\n",
          sizeof("id=clean\nname=Clean\nversion=1\nversionCode=1\n") - 1, 0 },
        { "system/bin/tool", (const unsigned char *)"#!/system/bin/sh\necho hello\n",
          sizeof("#!/system/bin/sh\necho hello\n") - 1, 1 },
    };
    snprintf(path, sizeof(path), "%s/clean.zip", tmpdir);
    ok(make_zip(path, clean, 2) == 0, "builds a clean zip");
    ok(srm_risk_scan_zip(path, &m, err, sizeof(err)) == 0 && !m.matched,
       "clean zip has no risk match");

    struct zent stored[] = {
        { "module.prop", (const unsigned char *)"id=r1\nversion=1\nversionCode=1\n",
          sizeof("id=r1\nversion=1\nversionCode=1\n") - 1, 0 },
        { "system/etc/payload.txt", (const unsigned char *)"xx ROOT-PHANTOM-FATEH yy",
          sizeof("xx ROOT-PHANTOM-FATEH yy") - 1, 0 },
    };
    snprintf(path, sizeof(path), "%s/stored.zip", tmpdir);
    ok(make_zip(path, stored, 2) == 0, "builds a stored risky zip");
    ok(srm_risk_scan_zip(path, &m, err, sizeof(err)) == 1 && m.matched &&
           m.severity == SRM_RISK_HIGH && strstr(m.reason, "Closed-source binaries"),
       "stored entry matches the high spyware rule");

    struct zent deflated[] = {
        { "system/etc/deflated.sh", (const unsigned char *)"#!/system/bin/sh\n# xx ZeroMount yy\n",
          sizeof("#!/system/bin/sh\n# xx ZeroMount yy\n") - 1, 1 },
    };
    snprintf(path, sizeof(path), "%s/deflated.zip", tmpdir);
    ok(make_zip(path, deflated, 1) == 0, "builds a deflated risky zip");
    ok(srm_risk_scan_zip(path, &m, err, sizeof(err)) == 1 && m.matched &&
           m.severity == SRM_RISK_MEDIUM && strstr(m.reason, "VFS mode"),
       "deflated entry matches the medium VFS rule");

    struct zent dirs[] = {
        { "resusfs/", (const unsigned char *)"", 0, 0 },
        { "fateh7/", (const unsigned char *)"", 0, 0 },
        { "readme.txt", (const unsigned char *)"safe text", 9, 0 },
    };
    snprintf(path, sizeof(path), "%s/dirs.zip", tmpdir);
    ok(make_zip(path, dirs, 3) == 0, "builds a zip with risky directory names");
    ok(srm_risk_scan_zip(path, &m, err, sizeof(err)) == 0 && !m.matched,
       "directory entries are skipped");

    struct zent order[] = {
        { "a.txt", (const unsigned char *)"resusfs", 7, 0 },
        { "b.txt", (const unsigned char *)"fateh7", 6, 0 },
    };
    snprintf(path, sizeof(path), "%s/order.zip", tmpdir);
    ok(make_zip(path, order, 2) == 0, "builds a two-match zip");
    ok(srm_risk_scan_zip(path, &m, err, sizeof(err)) == 1 &&
           m.severity == SRM_RISK_LOW,
       "first matching file in archive order wins");

    struct zent empty_zip[1];
    snprintf(path, sizeof(path), "%s/empty.zip", tmpdir);
    ok(make_zip(path, empty_zip, 0) == 0, "builds an empty zip");
    ok(srm_risk_scan_zip(path, &m, err, sizeof(err)) == 0 && !m.matched,
       "empty zip has no risk match");

    size_t big_len = 8u * 1024u * 1024u + 6u;
    unsigned char *big = malloc(big_len);
    ok(big != NULL, "allocates the 8 MiB scan-limit fixture");
    if (big) {
        memset(big, 'a', big_len);
        memcpy(big + 8u * 1024u * 1024u, "fateh7", 6);
        struct zent late[] = {
            { "late.bin", big, big_len, 0 },
        };
        snprintf(path, sizeof(path), "%s/late.zip", tmpdir);
        ok(make_zip(path, late, 1) == 0, "builds a zip with a late match");
        ok(srm_risk_scan_zip(path, &m, err, sizeof(err)) == 0 && !m.matched,
           "text after the first 8 MiB of a file is not scanned");
        memcpy(big, "fateh7 ", 7);
        snprintf(path, sizeof(path), "%s/early.zip", tmpdir);
        ok(make_zip(path, late, 1) == 0, "builds a zip with an early match");
        ok(srm_risk_scan_zip(path, &m, err, sizeof(err)) == 1 &&
               m.severity == SRM_RISK_HIGH,
           "text inside the first 8 MiB is scanned");
        free(big);
    }

    snprintf(path, sizeof(path), "%s/notzip.zip", tmpdir);
    FILE *f = fopen(path, "wb");
    ok(f != NULL, "opens a non-zip fixture");
    if (f) {
        fputs("not a zip file at all", f);
        fclose(f);
    }
    err[0] = 0;
    ok(srm_risk_scan_zip(path, &m, err, sizeof(err)) == -1 && err[0] != 0,
       "a non-zip file is refused with a reason");
    err[0] = 0;
    ok(srm_risk_scan_zip("/tmp/no-such-module-risk.zip", &m, err, sizeof(err)) == -1 &&
           strstr(err, "cannot open"),
       "a missing zip is refused with a reason");

    /* A ZIP64 sentinel in the end record must fail closed, not scan as empty. */
    snprintf(path, sizeof(path), "%s/zip64sentinel.zip", tmpdir);
    ok(make_zip(path, order, 2) == 0, "builds the ZIP64 sentinel base");
    FILE *zf = fopen(path, "r+b");
    if (zf) {
        long sz = 0;
        if (fseek(zf, 0, SEEK_END) == 0) sz = ftell(zf);
        if (sz >= 22 && fseek(zf, sz - 22, SEEK_SET) == 0) {
            unsigned char eocd[22];
            if (fread(eocd, 1, 22, zf) == 22) {
                w16(eocd + 8, 0xffffu);
                w16(eocd + 10, 0xffffu);
                if (fseek(zf, sz - 22, SEEK_SET) == 0) {
                    size_t w = fwrite(eocd, 1, 22, zf);
                    (void)w;
                }
            }
        }
        fclose(zf);
    }
    err[0] = 0;
    ok(srm_risk_scan_zip(path, &m, err, sizeof(err)) == -1 &&
           strstr(err, "ZIP64"),
       "ZIP64 end record fails closed with a reason");

    /* More entries than the safety cap must also fail closed. */
    snprintf(path, sizeof(path), "%s/toomany.zip", tmpdir);
    ok(make_zip(path, order, 2) == 0, "builds the entry-limit base");
    zf = fopen(path, "r+b");
    if (zf) {
        long sz = 0;
        if (fseek(zf, 0, SEEK_END) == 0) sz = ftell(zf);
        if (sz >= 22 && fseek(zf, sz - 22, SEEK_SET) == 0) {
            unsigned char eocd[22];
            if (fread(eocd, 1, 22, zf) == 22) {
                w16(eocd + 8, 4097);
                w16(eocd + 10, 4097);
                if (fseek(zf, sz - 22, SEEK_SET) == 0) {
                    size_t w = fwrite(eocd, 1, 22, zf);
                    (void)w;
                }
            }
        }
        fclose(zf);
    }
    err[0] = 0;
    ok(srm_risk_scan_zip(path, &m, err, sizeof(err)) == -1 &&
           strstr(err, "too many archive entries"),
       "entry count above the safety cap fails closed");
}

static void test_config(const char *tmpdir) {
    char root[512], dir[600], file[700];
    snprintf(root, sizeof(root), "%s/cfg", tmpdir);
    snprintf(dir, sizeof(dir), "%s/internal.ksud.risk/persist", root);
    snprintf(file, sizeof(file), "%s/risk.enabled", dir);
    ok(srm_risk_enabled(root) == 1, "risk detection is enabled by default");
    ok(srm_risk_enabled(NULL) == 1, "missing config root keeps risk detection enabled");

    char cmd[700];
    snprintf(cmd, sizeof(cmd), "mkdir -p '%s'", dir);
    if (system(cmd) != 0) {
        ok(0, "creates the risk config directory");
        return;
    }

    const struct { const char *value; int want; const char *what; } cases[] = {
        { "true", 1, "stored true enables risk detection" },
        { "1", 1, "stored 1 enables risk detection" },
        { " TRUE\n", 1, "trimmed mixed-case TRUE enables risk detection" },
        { "false", 0, "stored false disables risk detection" },
        { "0", 0, "stored 0 disables risk detection" },
        { "yes", 0, "stored yes is not accepted as true" },
        { "", 0, "empty value disables risk detection" },
        { "truex", 0, "truex is not accepted as true" },
    };
    for (size_t i = 0; i < sizeof(cases) / sizeof(cases[0]); i++) {
        FILE *f = fopen(file, "wb");
        ok(f != NULL, "opens the risk config fixture");
        if (f) {
            fwrite(cases[i].value, 1, strlen(cases[i].value), f);
            fclose(f);
        }
        ok(srm_risk_enabled(root) == cases[i].want, cases[i].what);
    }
    ok(remove(file) == 0, "removes the risk config fixture");
    ok(srm_risk_enabled(root) == 1, "missing value returns to the enabled default");
}

int main(void) {
    test_matching();
    test_messages();

    char tmpdir[] = "/tmp/risk-test-XXXXXX";
    ok(mkdtemp(tmpdir) != NULL, "creates a temporary test directory");
    if (strncmp(tmpdir, "/tmp/risk-test-", 15) == 0) {
        test_zip_scan(tmpdir);
        test_config(tmpdir);
        char cleanup[600];
        snprintf(cleanup, sizeof(cleanup), "rm -rf '%s'", tmpdir);
        if (system(cleanup) != 0) { /* best effort */ }
    }

    printf("test_risk: %d checks, %d failures\n", checks, failures);
    return failures ? 1 : 0;
}
