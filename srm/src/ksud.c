/* ksud.c — KernelSU-compatible command surface over the SRM backend.
 *
 * Supported verbs (KernelSU names on the left, SRM client call on the right):
 *
 *   ksud su [ARGS...]                 -> srm su [ARGS...]
 *   ksud module install PATH          -> srm install PATH
 *   ksud module list                  -> srm modules
 *   ksud module show ID               -> srm moduleinfo ID
 *   ksud module enable ID             -> srm enable ID
 *   ksud module disable ID            -> srm disable ID
 *   ksud module remove ID [--keep-data]
 *   ksud module restore ID            -> srm restore ID
 *   ksud module action ID             -> srm action ID
 *   ksud module webroot ID [PATH]     -> srm webroot ID [PATH]
 *   (module action/webroot need a live session; ksud opens/closes it)
 *   ksud module uninstall ID          -> srm remove ID
 *   ksud module risk enable|disable|status
 *                                     -> local risk detection setting
 *   ksud policy allow UID PKG         -> srm grant UID PKG
 *   ksud policy deny UID PKG          -> srm deny UID PKG
 *   ksud policy revoke UID            -> srm revoke UID
 *   ksud status                       -> srm ping
 *   ksud diag                         -> srm diag
 *   ksud soft-reboot [--dry-run|--status]
 *                                     -> srm soft-reboot [dry-run|status]
 *   ksud late-load [--allow-shell] [--kmi KMI] [--package-name PKG]
 *                                     -> srm jailbreak activate [--allow-shell]
 *
 * Refused with a reason, because this firmware cannot provide them:
 *   post-fs-data / service / boot-completed  the stages are run by srmd from
 *                                            the late-load boot hook, not as
 *                                            standalone ksud verbs
 *
 * The plan is built without side effects, so the host tests exercise every
 * mapping. With KSUD_DRY_RUN=1 the binary prints the srm command it would run.
 */
#include "ksud.h"
#include "risk.h"

#include <ctype.h>
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <stdint.h>
#include <stdio.h>
#include <sys/stat.h>
#include <sys/wait.h>
#include <zlib.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#define KSUD_RELEASE "ksud-srm 1.0 (SRM1)"

const char *ksud_version(void) { return KSUD_RELEASE; }

static void fail(char *err, size_t errlen, const char *msg) {
    if (err && errlen)
        snprintf(err, errlen, "%s", msg);
}

static enum ksud_result plan(struct ksud_cmd *out, char *err, size_t errlen) {
    (void)err;
    (void)errlen;
    out->argv[out->argc] = NULL;
    return KSUD_RUN;
}

static int push(struct ksud_cmd *c, const char *s) {
    if (c->argc >= KSUD_MAX_ARGS - 1)
        return -1;
    c->argv[c->argc++] = s;
    return 0;
}

/* Copies the remaining arguments verbatim, e.g. everything after `su`. */
static int push_rest(struct ksud_cmd *c, int argc, char **argv) {
    for (int i = 0; i < argc; i++)
        if (push(c, argv[i]) != 0)
            return -1;
    return 0;
}

enum ksud_result ksud_translate(int argc, char **argv, struct ksud_cmd *out,
                                char *err, size_t errlen) {
    out->argc = 0;
    out->zip = NULL;
    out->decode_moduleinfo = 0;
    out->config_op = 0;
    out->config_temp = 0;
    out->config_stdin = 0;
    out->config_key = NULL;
    out->config_value = NULL;
    out->config_internal = NULL;
    out->metamodule = 0;
    out->risk_op = 0;

    if (argc <= 0) {
        fail(err, errlen,
             "usage: ksud <su|module|policy|status|diag|soft-reboot|--version> [args]");
        return KSUD_ERROR;
    }

    const char *verb = argv[0];

    if (!strcmp(verb, "--version") || !strcmp(verb, "-V") ||
        !strcmp(verb, "version"))
        return KSUD_VERSION;

    if (!strcmp(verb, "su")) {
        if (push(out, "srm") || push(out, "su") || push_rest(out, argc - 1, argv + 1)) {
            fail(err, errlen, "su: too many arguments");
            return KSUD_ERROR;
        }
        return plan(out, err, errlen);
    }

    if (!strcmp(verb, "info") || !strcmp(verb, "debug"))
        return KSUD_INFO;

    if (!strcmp(verb, "status")) {
        if (push(out, "srm") || push(out, "ping")) {
            fail(err, errlen, "status: too many arguments");
            return KSUD_ERROR;
        }
        return plan(out, err, errlen);
    }

    if (!strcmp(verb, "diag")) {
        if (push(out, "srm") || push(out, "diag")) {
            fail(err, errlen, "diag: too many arguments");
            return KSUD_ERROR;
        }
        return plan(out, err, errlen);
    }

    if (!strcmp(verb, "soft-reboot")) {
        const char *act = "start";
        if (argc == 2) {
            if (!strcmp(argv[1], "--dry-run")) act = "dry-run";
            else if (!strcmp(argv[1], "--status")) act = "status";
            else {
                fail(err, errlen, "usage: ksud soft-reboot [--dry-run|--status]");
                return KSUD_ERROR;
            }
        } else if (argc > 2) {
            fail(err, errlen, "usage: ksud soft-reboot [--dry-run|--status]");
            return KSUD_ERROR;
        }
        if (push(out, "srm") || push(out, "soft-reboot") || push(out, act)) {
            fail(err, errlen, "soft-reboot: too many arguments");
            return KSUD_ERROR;
        }
        return plan(out, err, errlen);
    }

    if (!strcmp(verb, "late-load")) {
        int allow_shell = 0;
        for (int i = 1; i < argc; i++) {
            if (!strcmp(argv[i], "--allow-shell")) {
                allow_shell = 1;
            } else if (!strcmp(argv[i], "--kmi") ||
                       !strcmp(argv[i], "--package-name")) {
                if (i + 1 >= argc) {
                    fail(err, errlen, "late-load: missing value after option");
                    return KSUD_ERROR;
                }
                i++;
            } else if (!strncmp(argv[i], "--kmi=", 6) ||
                       !strncmp(argv[i], "--package-name=", 15)) {
                /* KernelSU-Next selects an embedded LKM/KMI and manager package.
                 * PhantomSU has no LKM and a fixed manager package; accept the
                 * flags so the same late-load command line works. */
            } else {
                fail(err, errlen,
                     "usage: ksud late-load [--allow-shell] [--kmi KMI] [--package-name PKG]");
                return KSUD_ERROR;
            }
        }
        if (push(out, "srm") || push(out, "jailbreak") || push(out, "activate") ||
            (allow_shell && push(out, "--allow-shell"))) {
            fail(err, errlen, "late-load: too many arguments");
            return KSUD_ERROR;
        }
        return plan(out, err, errlen);
    }

    if (!strcmp(verb, "post-fs-data") || !strcmp(verb, "service") ||
        !strcmp(verb, "boot-completed")) {
        fail(err, errlen,
             "boot hooks are not available: this firmware gives an ephemeral "
             "uid 0 session started from the app, not a boot-time root daemon");
        return KSUD_ERROR;
    }

    if (!strcmp(verb, "module")) {
        if (argc < 2) {
            fail(err, errlen, "usage: ksud module <install|list|show|enable|disable|remove|restore|action|webroot|metamodule|config|risk> [args]");
            return KSUD_ERROR;
        }
        if (!strcmp(argv[1], "metamodule")) {
            if (argc > 2) {
                fail(err, errlen, "usage: ksud module metamodule");
                return KSUD_ERROR;
            }
            if (push(out, "srm") || push(out, "jailbreak") || push(out, "status")) {
                fail(err, errlen, "module metamodule: too many arguments");
                return KSUD_ERROR;
            }
            out->metamodule = 1;
            return KSUD_METAMODULE;
        }
        if (!strcmp(argv[1], "config")) {
            int op = 0, temp = 0, use_stdin = 0, have_value = 0;
            const char *key = NULL, *value = NULL, *internal = NULL;
            for (int i = 2; i < argc; i++) {
                const char *a = argv[i];
                if (!strcmp(a, "--internal")) {
                    if (i + 1 >= argc) {
                        fail(err, errlen, "module config: missing value after --internal");
                        return KSUD_ERROR;
                    }
                    internal = argv[++i];
                } else if (!strncmp(a, "--internal=", 11)) {
                    internal = a + 11;
                } else if (!strcmp(a, "--stdin")) {
                    use_stdin = 1;
                } else if (!strcmp(a, "--temp") || !strcmp(a, "-t")) {
                    temp = 1;
                } else if (a[0] == '-' && a[1]) {
                    fail(err, errlen, "module config: unknown option");
                    return KSUD_ERROR;
                } else if (op == 0) {
                    if (!strcmp(a, "get")) op = 1;
                    else if (!strcmp(a, "set")) op = 2;
                    else if (!strcmp(a, "list")) op = 3;
                    else if (!strcmp(a, "delete")) op = 4;
                    else if (!strcmp(a, "clear")) op = 5;
                    else {
                        fail(err, errlen, "usage: ksud module config <get|set|list|delete|clear> [--temp] [--stdin] [--internal NAME]");
                        return KSUD_ERROR;
                    }
                } else if ((op == 1 || op == 2 || op == 4) && key == NULL) {
                    key = a;
                } else if (op == 2 && !have_value && value == NULL) {
                    value = a;
                    have_value = 1;
                } else {
                    fail(err, errlen, "module config: too many arguments");
                    return KSUD_ERROR;
                }
            }
            if (op == 0) {
                fail(err, errlen, "usage: ksud module config <get|set|list|delete|clear> [--temp] [--stdin] [--internal NAME]");
                return KSUD_ERROR;
            }
            if ((op == 1 || op == 2 || op == 4) && key == NULL) {
                fail(err, errlen, "module config: missing key");
                return KSUD_ERROR;
            }
            if (internal && !*internal) {
                fail(err, errlen, "module config: empty --internal name");
                return KSUD_ERROR;
            }
            out->config_op = op;
            out->config_temp = temp;
            out->config_stdin = use_stdin;
            out->config_key = key;
            out->config_value = value;
            out->config_internal = internal;
            return KSUD_MODULE_CONFIG;
        }
        if (!strcmp(argv[1], "risk")) {
            if (argc != 3) {
                fail(err, errlen, "usage: ksud module risk <enable|disable|status>");
                return KSUD_ERROR;
            }
            if (!strcmp(argv[2], "enable")) out->risk_op = 1;
            else if (!strcmp(argv[2], "disable")) out->risk_op = 2;
            else if (!strcmp(argv[2], "status")) out->risk_op = 3;
            else {
                fail(err, errlen, "usage: ksud module risk <enable|disable|status>");
                return KSUD_ERROR;
            }
            return KSUD_RISK;
        }
        const char *sub = argv[1];
        if (!strcmp(sub, "list")) {
            if (push(out, "srm") || push(out, "modules")) {
                fail(err, errlen, "module list: too many arguments");
                return KSUD_ERROR;
            }
            return plan(out, err, errlen);
        }
        if (!strcmp(sub, "install")) {
            if (argc < 3) {
                fail(err, errlen, "usage: ksud module install PATH|ZIP");
                return KSUD_ERROR;
            }
            size_t zlen = strlen(argv[2]);
            if (zlen > 4 && !strcmp(argv[2] + zlen - 4, ".zip")) {
                out->zip = argv[2];
                return KSUD_INSTALL_ZIP;
            }
            if (push(out, "srm") || push(out, "install") || push(out, argv[2])) {
                fail(err, errlen, "module install: too many arguments");
                return KSUD_ERROR;
            }
            return plan(out, err, errlen);
        }
        if (!strcmp(sub, "enable") || !strcmp(sub, "disable")) {
            if (argc < 3) {
                fail(err, errlen, "usage: ksud module enable|disable ID");
                return KSUD_ERROR;
            }
            if (push(out, "srm") || push(out, sub) || push(out, argv[2])) {
                fail(err, errlen, "module enable/disable: too many arguments");
                return KSUD_ERROR;
            }
            return plan(out, err, errlen);
        }
        if (!strcmp(sub, "remove") || !strcmp(sub, "uninstall")) {
            if (argc < 3) {
                fail(err, errlen, "usage: ksud module remove ID [--keep-data]");
                return KSUD_ERROR;
            }
            /* KernelSU-Next `module uninstall` writes the remove marker and
             * leaves it restorable until the next boot sweep; srmd applies the
             * marker at its next start. `module remove` keeps the immediate
             * PhantomSU form for scripts that need the tree gone now. */
            if (push(out, "srm") || push(out, "remove") || push(out, argv[2]) ||
                (!strcmp(sub, "remove") && push(out, "now"))) {
                fail(err, errlen, "module remove: too many arguments");
                return KSUD_ERROR;
            }
            return plan(out, err, errlen);
        }
        if (!strcmp(sub, "restore")) {
            if (argc < 3) {
                fail(err, errlen, "usage: ksud module restore ID");
                return KSUD_ERROR;
            }
            if (push(out, "srm") || push(out, "restore") || push(out, argv[2])) {
                fail(err, errlen, "module restore: too many arguments");
                return KSUD_ERROR;
            }
            return plan(out, err, errlen);
        }
        if (!strcmp(sub, "action")) {
            if (argc < 3) {
                fail(err, errlen, "usage: ksud module action ID");
                return KSUD_ERROR;
            }
            if (push(out, "srm") || push(out, "action") || push(out, argv[2])) {
                fail(err, errlen, "module action: too many arguments");
                return KSUD_ERROR;
            }
            return plan(out, err, errlen);
        }
        if (!strcmp(sub, "webroot")) {
            if (argc < 3) {
                fail(err, errlen, "usage: ksud module webroot ID [PATH]");
                return KSUD_ERROR;
            }
            if (push(out, "srm") || push(out, "webroot") || push(out, argv[2]) ||
                (argc >= 4 && push(out, argv[3]))) {
                fail(err, errlen, "module webroot: too many arguments");
                return KSUD_ERROR;
            }
            return plan(out, err, errlen);
        }
        if (!strcmp(sub, "show") || !strcmp(sub, "status")) {
            if (argc < 3) {
                fail(err, errlen, "usage: ksud module show ID");
                return KSUD_ERROR;
            }
            if (push(out, "srm") || push(out, "moduleinfo") || push(out, argv[2])) {
                fail(err, errlen, "module show: too many arguments");
                return KSUD_ERROR;
            }
            out->decode_moduleinfo = 1;
            return plan(out, err, errlen);
        }
        fail(err, errlen, "unknown module subcommand");
        return KSUD_ERROR;
    }

    if (!strcmp(verb, "policy")) {
        if (argc < 2) {
            fail(err, errlen, "usage: ksud policy <allow|deny|revoke> [args]");
            return KSUD_ERROR;
        }
        const char *sub = argv[1];
        if (!strcmp(sub, "allow") || !strcmp(sub, "grant")) {
            if (argc < 4) {
                fail(err, errlen, "usage: ksud policy allow UID PKG");
                return KSUD_ERROR;
            }
            if (push(out, "srm") || push(out, "grant") || push(out, argv[2]) ||
                push(out, argv[3])) {
                fail(err, errlen, "policy allow: too many arguments");
                return KSUD_ERROR;
            }
            return plan(out, err, errlen);
        }
        if (!strcmp(sub, "deny")) {
            if (argc < 4) {
                fail(err, errlen, "usage: ksud policy deny UID PKG");
                return KSUD_ERROR;
            }
            if (push(out, "srm") || push(out, "deny") || push(out, argv[2]) ||
                push(out, argv[3])) {
                fail(err, errlen, "policy deny: too many arguments");
                return KSUD_ERROR;
            }
            return plan(out, err, errlen);
        }
        if (!strcmp(sub, "revoke")) {
            if (argc < 3) {
                fail(err, errlen, "usage: ksud policy revoke UID");
                return KSUD_ERROR;
            }
            if (push(out, "srm") || push(out, "revoke") || push(out, argv[2])) {
                fail(err, errlen, "policy revoke: too many arguments");
                return KSUD_ERROR;
            }
            return plan(out, err, errlen);
        }
        fail(err, errlen, "unknown policy subcommand");
        return KSUD_ERROR;
    }

    if (!strcmp(verb, "insmod") || !strcmp(verb, "umount") ||
        !strcmp(verb, "kallsyms")) {
        fail(err, errlen,
             "not available: this firmware enforces module signatures and "
             "denies kallsyms to the shell domain");
        return KSUD_ERROR;
    }

    fail(err, errlen, "unknown command");
    return KSUD_ERROR;
}

int ksud_op_needs_session(const struct ksud_cmd *c) {
    if (c->argc < 2)
        return 0;
    const char *op = c->argv[1];
    return !strcmp(op, "install") || !strcmp(op, "modules") ||
           !strcmp(op, "moduleinfo") ||
           !strcmp(op, "enable") || !strcmp(op, "disable") ||
           !strcmp(op, "remove") || !strcmp(op, "restore") ||
           !strcmp(op, "action") || !strcmp(op, "webroot");
}

int ksud_parse_session(const char *reply, char *id, size_t cap) {
    const char *s = strstr(reply, "session=");
    if (!s)
        return -1;
    s += 8;
    size_t n = 0;
    while (s[n] >= '0' && s[n] <= '9' && n + 1 < cap)
        n++;
    if (n == 0)
        return -1;
    memcpy(id, s, n);
    id[n] = 0;
    return 0;
}

static int hexval(char c) {
    if (c >= '0' && c <= '9') return c - '0';
    if (c >= 'a' && c <= 'f') return c - 'a' + 10;
    if (c >= 'A' && c <= 'F') return c - 'A' + 10;
    return -1;
}

int ksud_decode_moduleinfo(const char *in, char *out, size_t cap) {
    if (!in || !out || cap == 0)
        return -1;
    size_t o = 0;
    const char *p = in;
    while (*p) {
        while (*p == ' ' || *p == '\t' || *p == '\r' || *p == '\n')
            p++;
        if (!*p)
            break;
        const char *start = p;
        while (*p && *p != ' ' && *p != '\t' && *p != '\r' && *p != '\n')
            p++;
        size_t len = (size_t)(p - start);
        const char *eq = memchr(start, '=', len);
        if (!eq)
            continue;
        size_t klen = (size_t)(eq - start);
        const char *v = eq + 1;
        size_t vlen = len - klen - 1;
        if (o + klen + 2 >= cap)
            break;
        memcpy(out + o, start, klen);
        o += klen;
        out[o++] = '=';
        for (size_t i = 0; i < vlen; i++) {
            char c = v[i];
            if (c == '%' && i + 2 < vlen) {
                int hi = hexval(v[i + 1]);
                int lo = hexval(v[i + 2]);
                if (hi >= 0 && lo >= 0) {
                    c = (char)((hi << 4) | lo);
                    i += 2;
                }
            }
            if (o + 2 >= cap)
                break;
            out[o++] = c;
        }
        if (o + 2 >= cap)
            break;
        out[o++] = '\n';
    }
    out[o] = 0;
    return 0;
}

/* ---- zip staging -------------------------------------------------------
 *
 * KernelSU-Next's `ksud module install` takes a zip.  `srm install` takes a
 * directory, so the shim unpacks the zip itself with zlib (no unzip binary is
 * guaranteed on this firmware) and then calls the daemon with the directory.
 * Absolute paths and ".." components are refused before any write.
 */

static uint32_t g32(const unsigned char *p) {
    return (uint32_t)p[0] | ((uint32_t)p[1] << 8) | ((uint32_t)p[2] << 16) |
           ((uint32_t)p[3] << 24);
}

static uint16_t g16(const unsigned char *p) {
    return (uint16_t)((uint16_t)p[0] | ((uint16_t)p[1] << 8));
}

static int mkdirs(const char *path) {
    char tmp[PATH_MAX];
    size_t n = strlen(path);
    if (n == 0 || n >= sizeof(tmp))
        return -1;
    memcpy(tmp, path, n + 1);
    for (size_t i = 1; i < n; i++) {
        if (tmp[i] != '/')
            continue;
        tmp[i] = 0;
        if (mkdir(tmp, 0755) != 0 && errno != EEXIST)
            return -1;
        tmp[i] = '/';
    }
    if (mkdir(tmp, 0755) != 0 && errno != EEXIST)
        return -1;
    return 0;
}

static int name_is_safe(const char *name, size_t len) {
    if (len == 0 || name[0] == '/')
        return 0;
    size_t start = 0;
    for (size_t i = 0; i <= len; i++) {
        if (i == len || name[i] == '/') {
            size_t seg = i - start;
            if (seg == 2 && name[start] == '.' && name[start + 1] == '.')
                return 0;
            start = i + 1;
        }
    }
    return 1;
}

static int inflate_raw(const unsigned char *src, size_t slen, int fd) {
    z_stream zs;
    memset(&zs, 0, sizeof zs);
    if (inflateInit2(&zs, -15) != Z_OK)
        return -1;
    zs.next_in = (Bytef *)src;
    zs.avail_in = (uInt)slen;
    unsigned char out[16384];
    int rc = Z_OK;
    while (rc == Z_OK) {
        zs.next_out = out;
        zs.avail_out = sizeof out;
        rc = inflate(&zs, Z_NO_FLUSH);
        if (rc != Z_OK && rc != Z_STREAM_END) {
            inflateEnd(&zs);
            return -1;
        }
        size_t have = sizeof out - zs.avail_out;
        if (have && write(fd, out, have) != (ssize_t)have) {
            inflateEnd(&zs);
            return -1;
        }
        if (rc == Z_STREAM_END)
            break;
    }
    inflateEnd(&zs);
    return 0;
}

int ksud_unzip(const char *zip_path, const char *dest, char *err,
               size_t errlen) {
    FILE *f = fopen(zip_path, "rb");
    if (!f) {
        snprintf(err, errlen, "cannot open %s: %s", zip_path, strerror(errno));
        return -1;
    }
    if (fseek(f, 0, SEEK_END) != 0) {
        fclose(f);
        snprintf(err, errlen, "cannot size %s", zip_path);
        return -1;
    }
    long sz = ftell(f);
    rewind(f);
    if (sz <= 0 || sz > 128L * 1024 * 1024) {
        fclose(f);
        snprintf(err, errlen, "zip size out of range");
        return -1;
    }
    unsigned char *buf = malloc((size_t)sz);
    if (!buf || fread(buf, 1, (size_t)sz, f) != (size_t)sz) {
        free(buf);
        fclose(f);
        snprintf(err, errlen, "cannot read %s", zip_path);
        return -1;
    }
    fclose(f);

    long eocd = -1;
    for (long i = sz - 22; i >= 0 && i > sz - 22 - 65535; i--) {
        if (g32(buf + i) == 0x06054b50u) {
            eocd = i;
            break;
        }
    }
    if (eocd < 0) {
        free(buf);
        snprintf(err, errlen, "not a zip: no end-of-central-directory record");
        return -1;
    }

    unsigned entries = g16(buf + eocd + 10);
    long cd = (long)g32(buf + eocd + 16);
    int written = 0;

    for (unsigned k = 0; k < entries; k++) {
        if (cd < 0 || cd + 46 > sz || g32(buf + cd) != 0x02014b50u) {
            free(buf);
            snprintf(err, errlen, "corrupt central directory at entry %u", k);
            return -1;
        }
        const unsigned char *e = buf + cd;
        unsigned method = g16(e + 10);
        uint32_t csize = g32(e + 20);
        unsigned nlen = g16(e + 28);
        unsigned elen = g16(e + 30);
        unsigned clen = g16(e + 32);
        long lho = (long)g32(e + 42);
        const char *name = (const char *)(e + 46);

        if (cd + 46 + (long)nlen > sz || !name_is_safe(name, nlen)) {
            free(buf);
            snprintf(err, errlen, "unsafe or truncated entry name");
            return -1;
        }

        char nm[129];
        snprintf(nm, sizeof nm, "%.*s", nlen > 128 ? 128 : (int)nlen, name);

        char full[PATH_MAX];
        if (snprintf(full, sizeof full, "%s/%.*s", dest, (int)nlen, name) >=
            (int)sizeof full) {
            free(buf);
            snprintf(err, errlen, "entry path too long");
            return -1;
        }

        if (name[nlen - 1] == '/') {
            mkdirs(full);
            cd += 46 + (long)nlen + (long)elen + (long)clen;
            continue;
        }

        if (lho < 0 || lho + 30 > sz || g32(buf + lho) != 0x04034b50u) {
            free(buf);
            snprintf(err, errlen, "bad local header for %s", nm);
            return -1;
        }
        long data = lho + 30 + (long)g16(buf + lho + 26) + (long)g16(buf + lho + 28);
        if (data < 0 || data + (long)csize > sz) {
            free(buf);
            snprintf(err, errlen, "entry data out of range for %s", nm);
            return -1;
        }

        char parent[PATH_MAX];
        snprintf(parent, sizeof parent, "%s", full);
        char *slash = strrchr(parent, '/');
        if (slash)
            *slash = 0;
        if (mkdirs(parent) != 0) {
            free(buf);
            snprintf(err, errlen, "cannot create %s: %s", parent, strerror(errno));
            return -1;
        }

        int fd = open(full, O_WRONLY | O_CREAT | O_TRUNC, 0644);
        if (fd < 0) {
            free(buf);
            snprintf(err, errlen, "cannot write %s: %s", full, strerror(errno));
            return -1;
        }
        int rc = 0;
        if (method == 0) {
            if (csize && write(fd, buf + data, csize) != (ssize_t)csize)
                rc = -1;
        } else if (method == 8) {
            rc = inflate_raw(buf + data, csize, fd);
        } else {
            rc = -1;
            snprintf(err, errlen, "%s: unsupported compression method %u", nm,
                     method);
        }
        close(fd);
        if (rc != 0) {
            free(buf);
            if (!err[0])
                snprintf(err, errlen, "cannot extract %s", nm);
            return -1;
        }
        /* The zip records the entry's mode in the high half of its external
         * attributes; without this every extracted file stayed 0644 and a
         * module's own daemon could not run. The file is fully written by now,
         * so no partial or refused entry reaches this line. */
        if ((g32(e + 38) & (0111u << 16)) != 0) chmod(full, 0755);

        written++;
        cd += 46 + (long)nlen + (long)elen + (long)clen;
    }

    free(buf);
    return written;
}

int ksud_zip_stage(const char *zip_path, char *stage, size_t cap, char *err,
                   size_t errlen) {
    const char *base = getenv("KSUD_STAGE_DIR");
    if (!base || !*base)
        base = getenv("TMPDIR");
    if (!base || !*base)
        base = "/data/local/tmp";

    if (snprintf(stage, cap, "%s/ksud-inst-XXXXXX", base) >= (int)cap) {
        snprintf(err, errlen, "staging path too long");
        return -1;
    }
    if (!mkdtemp(stage)) {
        snprintf(err, errlen, "cannot create staging dir in %s: %s", base,
                 strerror(errno));
        return -1;
    }

    err[0] = 0;
    if (ksud_unzip(zip_path, stage, err, errlen) < 0) {
        char cmd[PATH_MAX + 16];
        snprintf(cmd, sizeof cmd, "rm -rf '%s'", stage);
        if (system(cmd) != 0) { /* nothing to do */ }
        return -1;
    }

    char prop[PATH_MAX];
    snprintf(prop, sizeof prop, "%s/module.prop", stage);
    struct stat st;
    if (stat(prop, &st) != 0 || !S_ISREG(st.st_mode)) {
        char cmd[PATH_MAX + 16];
        snprintf(cmd, sizeof cmd, "rm -rf '%s'", stage);
        if (system(cmd) != 0) { /* nothing to do */ }
        snprintf(err, errlen,
                 "zip has no module.prop at its root; not a module zip");
        return -1;
    }
    return 0;
}

#ifndef KSUD_NO_MAIN
/* Path of the srm client: KSUD_SRM, else next to this binary, else PATH. */
static void srm_path(const char *argv0, char *out, size_t cap) {
    const char *env = getenv("KSUD_SRM");
    if (env && *env) {
        snprintf(out, cap, "%s", env);
        return;
    }
    /* Leave room for "/srm" so the append cannot truncate. */
    char self[PATH_MAX - 8];
    ssize_t n = readlink("/proc/self/exe", self, sizeof(self) - 1);
    if (n > 0) {
        self[n] = 0;
        char *slash = strrchr(self, '/');
        if (slash) {
            *slash = 0;
            snprintf(out, cap, "%s/srm", self);
            if (access(out, X_OK) == 0)
                return;
        }
    }
    if (argv0 && strchr(argv0, '/')) {
        snprintf(out, cap, "%s", argv0);
        char *slash = strrchr(out, '/');
        if (slash) {
            snprintf(slash + 1, cap - (size_t)(slash + 1 - out), "srm");
            if (access(out, X_OK) == 0)
                return;
        }
    }
    snprintf(out, cap, "srm");
}

/* Session minted by auto_session(), so the shim can close it again instead of
 * leaving it open after the module call. */
static char g_session[32];

/* Opens a session for this uid+package and exports SRM_SESSION, because srmd
 * gates module work on a live session while KernelSU has no such concept. */
static int auto_session(const char *argv0) {
    if (getenv("SRM_SESSION"))
        return 0;
    char srmp[PATH_MAX];
    srm_path(argv0, srmp, sizeof(srmp));
    const char *pkg = getenv("SRM_PKG");
    if (!pkg || !*pkg)
        pkg = "com.example.ksud";
    char cmd[PATH_MAX * 2];
    snprintf(cmd, sizeof cmd, "%s open '%s' 2>/dev/null", srmp, pkg);
    FILE *pf = popen(cmd, "r");
    char line[512] = {0};
    char sid[32] = {0};
    int got = 0;
    if (pf) {
        if (fgets(line, sizeof line, pf))
            got = (ksud_parse_session(line, sid, sizeof sid) == 0);
        pclose(pf);
    }
    if (!got) {
        fprintf(stderr,
                "ksud: no session for %s; approve this app in the manager "
                "(Superuser) and try again\n",
                pkg);
        return -1;
    }
    setenv("SRM_SESSION", sid, 1);
    snprintf(g_session, sizeof g_session, "%s", sid);
    return 0;
}

static void close_session(const char *srm) {
    if (!g_session[0])
        return;
    char cmd[PATH_MAX + 64];
    snprintf(cmd, sizeof cmd, "%s close '%s' >/dev/null 2>&1", srm, g_session);
    if (system(cmd) != 0) { /* a failed close leaves the session for later cleanup */ }
}

/* Runs the plan in a child and closes the session the shim opened, so a module
 * call leaves no live session behind. */
static int run_and_close(const char *srm, char *const *argv) {
    pid_t pid = fork();
    if (pid == 0) {
        execv(srm, argv);
        _exit(127);
    }
    int st = 0;
    if (pid < 0 || waitpid(pid, &st, 0) < 0)
        return 127;
    close_session(srm);
    return WIFEXITED(st) ? WEXITSTATUS(st) : 1;
}

/* Same as run_and_close, but captures stdout for `ksud module show|status`. */
static int run_capture_and_close(const char *srm, char *const *argv,
                                 char *out, size_t cap) {
    int pfd[2];
    if (pipe(pfd) != 0)
        return 127;
    pid_t pid = fork();
    if (pid == 0) {
        close(pfd[0]);
        dup2(pfd[1], STDOUT_FILENO);
        close(pfd[1]);
        execv(srm, argv);
        _exit(127);
    }
    close(pfd[1]);
    size_t used = 0;
    char buf[4096];
    ssize_t n;
    while ((n = read(pfd[0], buf, sizeof buf)) > 0) {
        if (used + 1 < cap) {
            size_t take = (size_t)n;
            if (take > cap - 1 - used)
                take = cap - 1 - used;
            memcpy(out + used, buf, take);
            used += take;
        }
    }
    close(pfd[0]);
    if (cap)
        out[used] = 0;
    int st = 0;
    if (pid < 0 || waitpid(pid, &st, 0) < 0)
        return 127;
    close_session(srm);
    return WIFEXITED(st) ? WEXITSTATUS(st) : 1;
}

#define KCFG_MAX_VALUE (1024 * 1024)
#define KCFG_MAX_COUNT 32

static int kcfg_valid(const char *s) {
    if (!s || !*s) return 0;
    size_t n = strlen(s);
    if (n < 2 || !isalnum((unsigned char)s[0])) return 0;
    for (size_t i = 0; i < n; i++) {
        unsigned char ch = (unsigned char)s[i];
        if (!(isalnum(ch) || ch == '.' || ch == '_' || ch == '-')) return 0;
    }
    if (strstr(s, "..")) return 0;
    return 1;
}

static void kcfg_root(const char *argv0, char *out, size_t cap) {
    (void)argv0;
    const char *env = getenv("KSUD_MODULE_CONFIG_DIR");
    if (env && *env) {
        snprintf(out, cap, "%s", env);
        return;
    }
    env = getenv("SRM_DB");
    if (env && *env) {
        snprintf(out, cap, "%s/module_configs", env);
        return;
    }
    char self[PATH_MAX];
    ssize_t n = readlink("/proc/self/exe", self, sizeof(self) - 1);
    if (n > 0) {
        self[n] = 0;
        char *slash = strrchr(self, '/');
        if (slash) {
            *slash = 0;
            char db[PATH_MAX];
            struct stat st;
            snprintf(db, sizeof(db), "%s/db", self);
            if (stat(db, &st) == 0 && S_ISDIR(st.st_mode)) {
                snprintf(out, cap, "%s/module_configs", db);
                return;
            }
        }
    }
    snprintf(out, cap, "/data/adb/ksu/module_configs");
}

static int kcfg_count(const char *dir) {
    DIR *d = opendir(dir);
    if (!d) return 0;
    struct dirent *e;
    int n = 0;
    while ((e = readdir(d))) {
        if (e->d_name[0] == '.') continue;
        n++;
    }
    closedir(d);
    return n;
}

static int kcfg_read(const char *path, unsigned char **buf, size_t *len) {
    *buf = NULL;
    *len = 0;
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return -1;
    struct stat st;
    if (fstat(fd, &st) != 0 || st.st_size < 0 || st.st_size > KCFG_MAX_VALUE) {
        close(fd);
        return -2;
    }
    size_t sz = (size_t)st.st_size;
    unsigned char *p = malloc(sz + 1);
    if (!p) {
        close(fd);
        return -1;
    }
    size_t off = 0;
    while (off < sz) {
        ssize_t r = read(fd, p + off, sz - off);
        if (r < 0 && errno == EINTR) continue;
        if (r <= 0) break;
        off += (size_t)r;
    }
    close(fd);
    p[off] = 0;
    *buf = p;
    *len = off;
    return 0;
}

static int kcfg_rm_rf(const char *path) {
    struct stat st;
    if (lstat(path, &st) != 0) return errno == ENOENT ? 0 : -1;
    if (!S_ISDIR(st.st_mode)) return unlink(path);
    DIR *d = opendir(path);
    if (!d) return -1;
    struct dirent *e;
    while ((e = readdir(d))) {
        if (!strcmp(e->d_name, ".") || !strcmp(e->d_name, "..")) continue;
        char child[PATH_MAX];
        if (snprintf(child, sizeof(child), "%s/%s", path, e->d_name) >= (int)sizeof(child)) continue;
        (void)kcfg_rm_rf(child);
    }
    closedir(d);
    return rmdir(path);
}

static int kcfg_print_value(const char *path) {
    unsigned char *buf = NULL;
    size_t len = 0;
    if (kcfg_read(path, &buf, &len) != 0) return -1;
    if (len && fwrite(buf, 1, len, stdout) != len) {
        free(buf);
        return -1;
    }
    putchar('\n');
    free(buf);
    return 0;
}

/* Local `ksud module config` backend. The shell wrapper in /data/adb/ksud
 * (run by module scripts at uid 0) uses the same directory layout:
 *   <root>/<module>/persist/<key>  and  <root>/<module>/tmp/<key>
 * with the exact value bytes in the file, tmp overriding persist on reads. */
static int run_module_config(const struct ksud_cmd *c, const char *argv0) {
    char module_id[256];
    if (c->config_internal) {
        if (!kcfg_valid(c->config_internal)) {
            fprintf(stderr, "Error: Invalid module ID: 'internal.%s'\n", c->config_internal);
            return 1;
        }
        snprintf(module_id, sizeof(module_id), "internal.%s", c->config_internal);
    } else {
        const char *env = getenv("KSU_MODULE");
        if (!env || !*env) {
            fprintf(stderr, "Error: This command must be run in the context of a module or passed --internal <name>\n");
            return 1;
        }
        snprintf(module_id, sizeof(module_id), "%s", env);
    }
    if (!kcfg_valid(module_id)) {
        fprintf(stderr, "Error: Invalid module ID: '%s'\n", module_id);
        return 1;
    }
    if ((c->config_op == 1 || c->config_op == 2 || c->config_op == 4) &&
        !kcfg_valid(c->config_key ? c->config_key : "")) {
        fprintf(stderr, "Error: Invalid config key: '%s'\n", c->config_key ? c->config_key : "");
        return 1;
    }
    char root[PATH_MAX], pdir[PATH_MAX], tdir[PATH_MAX];
    kcfg_root(argv0, root, sizeof(root));
    if (snprintf(pdir, sizeof(pdir), "%s/%s/persist", root, module_id) >= (int)sizeof(pdir) ||
        snprintf(tdir, sizeof(tdir), "%s/%s/tmp", root, module_id) >= (int)sizeof(tdir)) {
        fprintf(stderr, "Error: config path too long\n");
        return 1;
    }
    char keyp[PATH_MAX], tp[PATH_MAX];
    switch (c->config_op) {
    case 1: { /* get: merged, tmp wins over persist */
        if (snprintf(keyp, sizeof(keyp), "%s/%s", tdir, c->config_key) < (int)sizeof(keyp) &&
            access(keyp, F_OK) == 0) {
            if (kcfg_print_value(keyp) != 0) { fprintf(stderr, "Error: Failed to read config file\n"); return 1; }
            return 0;
        }
        if (snprintf(keyp, sizeof(keyp), "%s/%s", pdir, c->config_key) < (int)sizeof(keyp) &&
            access(keyp, F_OK) == 0) {
            if (kcfg_print_value(keyp) != 0) { fprintf(stderr, "Error: Failed to read config file\n"); return 1; }
            return 0;
        }
        fprintf(stderr, "Error: Key '%s' not found\n", c->config_key);
        return 1;
    }
    case 2: { /* set */
        unsigned char *value = NULL;
        size_t vlen = 0;
        int owned = 0;
        if (c->config_stdin || c->config_value == NULL) {
            size_t cap = 4096, used = 0;
            unsigned char *buf = malloc(cap);
            if (!buf) { fprintf(stderr, "Error: out of memory\n"); return 1; }
            for (;;) {
                if (used == cap) {
                    if (cap > KCFG_MAX_VALUE) break;
                    size_t ncap = cap * 2;
                    if (ncap > KCFG_MAX_VALUE + 1) ncap = KCFG_MAX_VALUE + 1;
                    unsigned char *nb = realloc(buf, ncap);
                    if (!nb) { free(buf); fprintf(stderr, "Error: out of memory\n"); return 1; }
                    buf = nb; cap = ncap;
                }
                ssize_t r = read(STDIN_FILENO, buf + used, cap - used);
                if (r < 0 && errno == EINTR) continue;
                if (r <= 0) break;
                used += (size_t)r;
                if (used > KCFG_MAX_VALUE) break;
            }
            if (used > KCFG_MAX_VALUE) {
                free(buf);
                fprintf(stderr, "Error: Config value too long (max 1MB)\n");
                return 1;
            }
            value = buf;
            vlen = used;
            owned = 1;
        } else {
            value = (unsigned char *)c->config_value;
            vlen = strlen(c->config_value);
            if (vlen > KCFG_MAX_VALUE) {
                fprintf(stderr, "Error: Config value too long (max 1MB)\n");
                return 1;
            }
        }
        (void)owned;
        const char *dest = c->config_temp ? tdir : pdir;
        if (snprintf(keyp, sizeof(keyp), "%s/%s", dest, c->config_key) >= (int)sizeof(keyp)) {
            free(owned ? value : NULL);
            fprintf(stderr, "Error: config path too long\n");
            return 1;
        }
        if (access(keyp, F_OK) != 0 && kcfg_count(dest) >= KCFG_MAX_COUNT) {
            free(owned ? value : NULL);
            fprintf(stderr, "Error: Too many config entries: max 32\n");
            return 1;
        }
        if (mkdirs(dest) != 0) {
            free(owned ? value : NULL);
            fprintf(stderr, "Error: Failed to create config directory\n");
            return 1;
        }
        char tmp[PATH_MAX];
        snprintf(tmp, sizeof(tmp), "%s/.ksud-tmp-%d", root, (int)getpid());
        int fd = open(tmp, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0660);
        if (fd < 0) {
            free(owned ? value : NULL);
            fprintf(stderr, "Error: Failed to write config: %s\n", strerror(errno));
            return 1;
        }
        size_t off = 0;
        while (off < vlen) {
            ssize_t w = write(fd, value + off, vlen - off);
            if (w < 0 && errno == EINTR) continue;
            if (w <= 0) { close(fd); unlink(tmp); free(owned ? value : NULL); fprintf(stderr, "Error: Failed to write config\n"); return 1; }
            off += (size_t)w;
        }
        close(fd);
        free(owned ? value : NULL);
        (void)chmod(tmp, 0660);
        if (rename(tmp, keyp) != 0) {
            unlink(tmp);
            fprintf(stderr, "Error: Failed to write config: %s\n", strerror(errno));
            return 1;
        }
        return 0;
    }
    case 3: { /* list: merged keys, tmp wins */
        char keys[KCFG_MAX_COUNT * 2][260];
        int n = 0;
        const char *dirs[2] = { pdir, tdir };
        for (int di = 0; di < 2; di++) {
            DIR *d = opendir(dirs[di]);
            if (!d) continue;
            struct dirent *e;
            while ((e = readdir(d)) && n < (int)(sizeof(keys) / sizeof(keys[0]))) {
                if (e->d_name[0] == '.') continue;
                int dup = 0;
                for (int i = 0; i < n; i++)
                    if (!strcmp(keys[i], e->d_name)) { dup = 1; break; }
                if (dup) continue;
                snprintf(keys[n], sizeof(keys[n]), "%s", e->d_name);
                n++;
            }
            closedir(d);
        }
        if (n == 0) {
            puts("No config entries found");
            return 0;
        }
        for (int i = 1; i < n; i++) {
            char tmpk[260];
            snprintf(tmpk, sizeof(tmpk), "%s", keys[i]);
            int j = i - 1;
            while (j >= 0 && strcmp(keys[j], tmpk) > 0) {
                snprintf(keys[j + 1], sizeof(keys[j + 1]), "%s", keys[j]);
                j--;
            }
            snprintf(keys[j + 1], sizeof(keys[j + 1]), "%s", tmpk);
        }
        for (int i = 0; i < n; i++) {
            const char *path = NULL;
            if (snprintf(tp, sizeof(tp), "%s/%s", tdir, keys[i]) < (int)sizeof(tp) &&
                access(tp, F_OK) == 0) path = tp;
            else if (snprintf(keyp, sizeof(keyp), "%s/%s", pdir, keys[i]) < (int)sizeof(keyp) &&
                     access(keyp, F_OK) == 0) path = keyp;
            if (!path) continue;
            printf("%s=", keys[i]);
            if (kcfg_print_value(path) != 0) return 1;
        }
        return 0;
    }
    case 4: { /* delete */
        const char *dir = c->config_temp ? tdir : pdir;
        snprintf(keyp, sizeof(keyp), "%s/%s", dir, c->config_key);
        if (access(keyp, F_OK) != 0) {
            fprintf(stderr, "Error: Key '%s' not found in config\n", c->config_key);
            return 1;
        }
        if (unlink(keyp) != 0) {
            fprintf(stderr, "Error: Failed to delete config key\n");
            return 1;
        }
        return 0;
    }
    case 5: { /* clear */
        const char *dir = c->config_temp ? tdir : pdir;
        if (kcfg_rm_rf(dir) != 0) {
            fprintf(stderr, "Error: Failed to clear config\n");
            return 1;
        }
        return 0;
    }
    default:
        fprintf(stderr, "Error: unknown config action\n");
        return 1;
    }
}

/* Local `ksud module risk enable|disable|status` backend. The setting is the
 * KernelSU-Next internal module config key:
 *   <root>/internal.ksud.risk/persist/risk.enabled
 * with "true" or "false". srmd reads the same file with srm_risk_enabled(). */
static int run_module_risk(const struct ksud_cmd *c, const char *argv0) {
    char root[PATH_MAX], dir[PATH_MAX], file[PATH_MAX], tmp[PATH_MAX];
    kcfg_root(argv0, root, sizeof(root));
    if (snprintf(dir, sizeof(dir), "%s/internal.ksud.risk/persist", root) >= (int)sizeof(dir) ||
        snprintf(file, sizeof(file), "%s/risk.enabled", dir) >= (int)sizeof(file)) {
        fprintf(stderr, "Error: risk config path too long\n");
        return 1;
    }
    if (c->risk_op == 3) {
        puts(srm_risk_enabled(root) ? "Enabled" : "Disabled");
        return 0;
    }
    if (c->risk_op != 1 && c->risk_op != 2) {
        fprintf(stderr, "Error: unknown risk action\n");
        return 1;
    }
    if (mkdirs(dir) != 0) {
        fprintf(stderr, "Error: Failed to create risk config directory: %s\n", strerror(errno));
        return 1;
    }
    int enable = c->risk_op == 1;
    const char *value = enable ? "true" : "false";
    size_t vlen = strlen(value);
    if (snprintf(tmp, sizeof(tmp), "%s/.ksud-risk-tmp-%d", dir, (int)getpid()) >= (int)sizeof(tmp)) {
        fprintf(stderr, "Error: risk config path too long\n");
        return 1;
    }
    int fd = open(tmp, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0660);
    if (fd < 0) {
        fprintf(stderr, "Error: Failed to write risk config: %s\n", strerror(errno));
        return 1;
    }
    size_t off = 0;
    while (off < vlen) {
        ssize_t w = write(fd, value + off, vlen - off);
        if (w < 0 && errno == EINTR) continue;
        if (w <= 0) {
            close(fd);
            unlink(tmp);
            fprintf(stderr, "Error: Failed to write risk config\n");
            return 1;
        }
        off += (size_t)w;
    }
    close(fd);
    (void)chmod(tmp, 0660);
    if (rename(tmp, file) != 0) {
        unlink(tmp);
        fprintf(stderr, "Error: Failed to write risk config: %s\n", strerror(errno));
        return 1;
    }
    puts(enable ? "Enabled" : "Disabled");
    return 0;
}

int main(int argc, char **argv) {
    struct ksud_cmd plan_cmd;
    char err[256] = {0};

    enum ksud_result r =
        ksud_translate(argc - 1, argv + 1, &plan_cmd, err, sizeof(err));

    if (r == KSUD_VERSION) {
        puts(ksud_version());
        return 0;
    }
    if (r == KSUD_INFO) {
        /* KernelSU-Next prints a line such as
         *   Working · LKM (GKI2) · Jailbreak mode · Hook mode: Tracepoint
         * Here the driver does not exist: the uid 0 comes from an ephemeral
         * GhostLock session, so the mode and hook lines say exactly that. */
        char srm[PATH_MAX];
        srm_path(argv[0], srm, sizeof(srm));
        const char *tail = " ping 2>/dev/null";
        char *probe = malloc(strlen(srm) + strlen(tail) + 1);
        FILE *f = NULL;
        if (probe) {
            strcpy(probe, srm);
            strcat(probe, tail);
            f = popen(probe, "r");
        }
        int live = 0;
        char line[256];
        while (f && fgets(line, sizeof(line), f))
            if (strncmp(line, "OK", 2) == 0 || strstr(line, "uid="))
                live = 1;
        if (f)
            pclose(f);
        free(probe);
        printf("Working: %s\n", live ? "yes" : "no");
        puts("Mode: Jailbreak (userspace, no kernel driver, no boot image change)");
        puts("Hook mode: ephemeral uid-0 session (GhostLock) · protocol SRM1");
        puts("su path: /system/bin/su in the jailbreak overlay for approved apps; `ksud su` works through a live session");
        return live ? 0 : 1;
    }
    if (r == KSUD_ERROR) {
        fprintf(stderr, "ksud: %s\n", err);
        return 3;
    }
    if (r == KSUD_MODULE_CONFIG)
        return run_module_config(&plan_cmd, argv[0]);
    if (r == KSUD_RISK)
        return run_module_risk(&plan_cmd, argv[0]);
    if (r == KSUD_METAMODULE) {
        char srm[PATH_MAX];
        srm_path(argv[0], srm, sizeof(srm));
        char raw[8192] = {0};
        char *metamod_argv[] = { srm, (char *)"jailbreak", (char *)"status", NULL };
        int mrc = run_capture_and_close(srm, metamod_argv, raw, sizeof(raw));
        if (mrc == 0) {
            char *p = strstr(raw, "metamodule=");
            if (p) {
                p += 11;
                char *e = p;
                while (*e && *e != ' ' && *e != '\n' && *e != '\r' && *e != '\t') e++;
                if (e > p && !(e - p == 4 && !strncmp(p, "none", 4))) {
                    puts("Installed");
                    return 0;
                }
            }
        }
        fprintf(stderr, "Error: Unsupported\n");
        return 1;
    }

    if (ksud_op_needs_session(&plan_cmd) && auto_session(argv[0]) != 0)
        return 3;

    const char *dry = getenv("KSUD_DRY_RUN");
    if (dry && *dry && strcmp(dry, "0")) {
        for (int i = 0; i < plan_cmd.argc; i++)
            printf("%s%s", i ? " " : "", plan_cmd.argv[i]);
        putchar('\n');
        return 0;
    }

    if (r == KSUD_INSTALL_ZIP) {
        if (auto_session(argv[0]) != 0)
            return 3;
        /* The original zip goes straight to the daemon: srmd runs the
         * KernelSU-compatible installer (customize.sh and friends) in its
         * privileged child, so no local staging or extraction is needed. */
        char srm[PATH_MAX];
        srm_path(argv[0], srm, sizeof(srm));
        char *install_argv[] = { srm, (char *)"install", (char *)plan_cmd.zip, NULL };
        return run_and_close(srm, install_argv);
    }

    char srm[PATH_MAX];
    srm_path(argv[0], srm, sizeof(srm));

    /* argv[0] becomes the resolved srm path so the child reports itself right. */
    char *exec_argv[KSUD_MAX_ARGS + 1];
    exec_argv[0] = srm;
    int n = 1;
    for (int i = 1; i < plan_cmd.argc && n < KSUD_MAX_ARGS; i++)
        exec_argv[n++] = (char *)plan_cmd.argv[i];
    exec_argv[n] = NULL;

    if (plan_cmd.decode_moduleinfo) {
        char raw[8192];
        char decoded[16384];
        int rc = run_capture_and_close(srm, exec_argv, raw, sizeof raw);
        if (rc == 0 && ksud_decode_moduleinfo(raw, decoded, sizeof decoded) == 0)
            fputs(decoded, stdout);
        return rc;
    }

    if (g_session[0])
        return run_and_close(srm, exec_argv);

    execvp(srm, exec_argv);
    fprintf(stderr, "ksud: cannot run %s: %s\n", srm, strerror(errno));
    return 127;
}
#endif /* KSUD_NO_MAIN */
