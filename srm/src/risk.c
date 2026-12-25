/* risk.c — KernelSU-Next-compatible module install risk detection.
 *
 * The rule set is the KernelSU-Next bundled catalog (hash 2606fd6d...).
 * Matching follows KernelSU-Next: every ASCII letter is lowercased, every
 * byte outside [A-Za-z0-9] separates tokens, and a rule pattern matches when
 * its token sequence occurs contiguously in the text. The first matching rule
 * in catalog order wins, and the first matching file in archive order wins.
 *
 * Deliberate limits (also in docs/PARITY_MATRIX.md):
 *   - ASCII tokenization only; Unicode NFKC folding is not applied.
 *   - The bundled catalog is used; the remote risk.json refresh is absent.
 *   - ZIP64, encrypted entries and non-store/deflate methods fail closed.
 *   - No more than 4096 entries and 256 MiB of scanned data are inspected.
 */
#include "risk.h"

#include <errno.h>
#include <fcntl.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>
#include <zlib.h>

#define RISK_MAX_FILE_BYTES (8u * 1024u * 1024u)
#define RISK_MAX_ZIP_BYTES (128L * 1024L * 1024L)
#define RISK_MAX_CD_BYTES (16u * 1024u * 1024u)
#define RISK_MAX_ENTRIES 4096u
#define RISK_MAX_TOTAL_BYTES (256u * 1024u * 1024u)
#define RISK_MAX_PATTERN_TOKENS 8u
#define RISK_MAX_TOKEN_LEN 32u

struct risk_pattern {
    const char *tok[RISK_MAX_PATTERN_TOKENS]; /* NULL-terminated within bound */
};

struct risk_rule {
    const char *reason;
    enum srm_risk_severity severity;
    const struct risk_pattern *patterns;
    size_t pattern_count;
};

/* Catalog patterns, tokenized by ASCII alphanumeric runs like KernelSU-Next:
 * spaces, '_' and '-' only separate tokens. */
static const struct risk_pattern k_integrity_patterns[] = {
    { { "integrity", "box", NULL } },
};
static const struct risk_pattern k_spyware_patterns[] = {
    { { "root", "phantom", "fateh", NULL } },
    { { "fateh7", NULL } },
    { { "professorroot", "dz", NULL } },
};
static const struct risk_pattern k_resusfs_patterns[] = {
    { { "resusfs", NULL } },
};
static const struct risk_pattern k_backdoor_patterns[] = {
    { { "zygisk", "floating", "overlay", "menu", NULL } },
    { { "zygisk", "floating", "menu", NULL } },
};
static const struct risk_pattern k_brick_patterns[] = {
    { { "fakelook1337", NULL } },
    { { "superpupermodule", NULL } },
};
static const struct risk_pattern k_vfs_patterns[] = {
    { { "zeromount", NULL } },
    { { "meta", "zeromount", NULL } },
};

static const struct risk_rule k_rules[] = {
    {
        "Possible bootloop | Break other modules | Signs of ai-generated code",
        SRM_RISK_MEDIUM,
        k_integrity_patterns,
        sizeof(k_integrity_patterns) / sizeof(k_integrity_patterns[0]),
    },
    {
        "Possible spyware | Closed-source binaries",
        SRM_RISK_HIGH,
        k_spyware_patterns,
        sizeof(k_spyware_patterns) / sizeof(k_spyware_patterns[0]),
    },
    {
        "Possible bootloop | Signs of ai-generated code",
        SRM_RISK_LOW,
        k_resusfs_patterns,
        sizeof(k_resusfs_patterns) / sizeof(k_resusfs_patterns[0]),
    },
    {
        "Root-level backdoor | Spyware | SMS OTP grabber | Bank data hijacking",
        SRM_RISK_EXTREME,
        k_backdoor_patterns,
        sizeof(k_backdoor_patterns) / sizeof(k_backdoor_patterns[0]),
    },
    {
        "Brick-level commands | Destroys system partitions",
        SRM_RISK_EXTREME,
        k_brick_patterns,
        sizeof(k_brick_patterns) / sizeof(k_brick_patterns[0]),
    },
    {
        "Possible unexpected behaviour on VFS mode | Possible bootloop | Signs of ai-generated code",
        SRM_RISK_MEDIUM,
        k_vfs_patterns,
        sizeof(k_vfs_patterns) / sizeof(k_vfs_patterns[0]),
    },
};

#define RISK_RULE_COUNT (sizeof(k_rules) / sizeof(k_rules[0]))

static int ascii_alnum(unsigned char c) {
    return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') ||
           (c >= '0' && c <= '9');
}

static char ascii_lower(unsigned char c) {
    return (c >= 'A' && c <= 'Z') ? (char)(c - 'A' + 'a') : (char)c;
}

const char *srm_risk_severity_name(enum srm_risk_severity severity) {
    switch (severity) {
    case SRM_RISK_LOW: return "Low";
    case SRM_RISK_MEDIUM: return "Medium";
    case SRM_RISK_HIGH: return "High";
    case SRM_RISK_EXTREME: return "Extreme";
    }
    return "Unknown";
}

struct risk_token {
    char text[RISK_MAX_TOKEN_LEN];
    size_t len;
};

static int pattern_ntok(const struct risk_pattern *p) {
    int n = 0;
    while (n < (int)RISK_MAX_PATTERN_TOKENS && p->tok[n]) n++;
    return n;
}

static int token_is(const struct risk_token *t, const char *word) {
    size_t n = strlen(word);
    return t->len == n && memcmp(t->text, word, n) == 0;
}

/* Checks the last n tokens in the ring against one catalog pattern. */
static int pattern_matches(const struct risk_pattern *p,
                           const struct risk_token *ring, size_t ring_count,
                           size_t next) {
    int n = pattern_ntok(p);
    if (n <= 0 || ring_count < (size_t)n) return 0;
    size_t start = (next + RISK_MAX_PATTERN_TOKENS - (size_t)n) %
                   RISK_MAX_PATTERN_TOKENS;
    for (int i = 0; i < n; i++) {
        const struct risk_token *t =
            &ring[(start + (size_t)i) % RISK_MAX_PATTERN_TOKENS];
        if (!token_is(t, p->tok[i])) return 0;
    }
    return 1;
}

static int rule_matches(const struct risk_rule *r,
                        const struct risk_token *ring, size_t ring_count,
                        size_t next) {
    for (size_t i = 0; i < r->pattern_count; i++)
        if (pattern_matches(&r->patterns[i], ring, ring_count, next)) return 1;
    return 0;
}

int srm_risk_match_text(const char *text, size_t len, struct srm_risk_match *out) {
    if (out) memset(out, 0, sizeof(*out));
    if (!text || !out) return -1;
    if (len == 0) return 0;

    struct risk_token ring[RISK_MAX_PATTERN_TOKENS];
    size_t ring_count = 0, next = 0;
    unsigned hits = 0;
    size_t i = 0;
    while (i < len) {
        unsigned char c = (unsigned char)text[i];
        if (!ascii_alnum(c)) {
            i++;
            continue;
        }
        size_t start = i;
        while (i < len && ascii_alnum((unsigned char)text[i])) i++;
        size_t tlen = i - start;

        struct risk_token *t = &ring[next];
        next = (next + 1) % RISK_MAX_PATTERN_TOKENS;
        if (ring_count < RISK_MAX_PATTERN_TOKENS) ring_count++;
        if (tlen >= RISK_MAX_TOKEN_LEN) {
            t->text[0] = 0;
            t->len = 0; /* too long for any catalog token: cannot match */
        } else {
            for (size_t k = 0; k < tlen; k++)
                t->text[k] = ascii_lower((unsigned char)text[start + k]);
            t->text[tlen] = 0;
            t->len = tlen;
        }

        for (size_t ri = 0; ri < RISK_RULE_COUNT; ri++) {
            if (!(hits & (1u << ri)) &&
                rule_matches(&k_rules[ri], ring, ring_count, next))
                hits |= 1u << ri;
        }
    }

    for (size_t ri = 0; ri < RISK_RULE_COUNT; ri++) {
        if (hits & (1u << ri)) {
            out->matched = 1;
            out->severity = k_rules[ri].severity;
            out->reason = k_rules[ri].reason;
            return 1;
        }
    }
    return 0;
}

/* ---- ZIP reader -------------------------------------------------------- */

static uint16_t rd16(const unsigned char *p) {
    return (uint16_t)((uint16_t)p[0] | ((uint16_t)p[1] << 8));
}

static uint32_t rd32(const unsigned char *p) {
    return (uint32_t)p[0] | ((uint32_t)p[1] << 8) |
           ((uint32_t)p[2] << 16) | ((uint32_t)p[3] << 24);
}

static void set_err(char *err, size_t errlen, const char *msg) {
    if (err && errlen) snprintf(err, errlen, "%s", msg);
}

static int read_at(int fd, void *buf, size_t len, off_t off) {
    unsigned char *p = (unsigned char *)buf;
    size_t done = 0;
    while (done < len) {
        ssize_t n = pread(fd, p + done, len - done, off + (off_t)done);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return -1;
        done += (size_t)n;
    }
    return 0;
}

int srm_risk_scan_zip(const char *zip_path, struct srm_risk_match *out,
                      char *err, size_t errlen) {
    if (out) memset(out, 0, sizeof(*out));
    if (err && errlen) err[0] = 0;
    if (!zip_path || !out) {
        set_err(err, errlen, "bad arguments");
        return -1;
    }

    int fd = open(zip_path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) {
        if (err && errlen)
            snprintf(err, errlen, "cannot open module zip: %s", strerror(errno));
        return -1;
    }

    int rc = -1;
    unsigned char *tail = NULL, *cd = NULL, *filebuf = NULL;
    struct stat st;
    if (fstat(fd, &st) != 0 || !S_ISREG(st.st_mode)) {
        set_err(err, errlen, "module zip is not a regular file");
        goto done;
    }
    if (st.st_size < 22 || st.st_size > RISK_MAX_ZIP_BYTES) {
        set_err(err, errlen, "module zip size out of range");
        goto done;
    }
    uint64_t file_size = (uint64_t)st.st_size;

    size_t tail_len = file_size > 65557u ? 65557u : (size_t)file_size;
    tail = malloc(tail_len);
    if (!tail) {
        set_err(err, errlen, "out of memory");
        goto done;
    }
    if (read_at(fd, tail, tail_len, (off_t)(file_size - tail_len)) != 0) {
        set_err(err, errlen, "cannot read module zip");
        goto done;
    }
    long eocd = -1;
    for (long i = (long)tail_len - 22; i >= 0; i--) {
        if (rd32(tail + i) == 0x06054b50u &&
            (size_t)i + 22u + rd16(tail + i + 20) == tail_len) {
            eocd = i;
            break;
        }
    }
    if (eocd < 0) {
        set_err(err, errlen, "not a zip archive (no end of central directory)");
        goto done;
    }

    unsigned count = rd16(tail + eocd + 10);
    uint32_t cd_size = rd32(tail + eocd + 12);
    uint32_t cd_off = rd32(tail + eocd + 16);
    if (count == 0xFFFFu || cd_size == 0xFFFFFFFFu || cd_off == 0xFFFFFFFFu) {
        set_err(err, errlen, "ZIP64 archive is not supported by risk scan");
        goto done;
    }
    if (count > RISK_MAX_ENTRIES) {
        set_err(err, errlen, "too many archive entries for risk scan");
        goto done;
    }
    if (count == 0) {
        rc = 0;
        goto done;
    }
    if ((uint64_t)cd_off + (uint64_t)cd_size > file_size ||
        (uint64_t)cd_size < (uint64_t)count * 46u ||
        cd_size > RISK_MAX_CD_BYTES) {
        set_err(err, errlen, "central directory out of range");
        goto done;
    }

    cd = malloc(cd_size);
    filebuf = malloc(RISK_MAX_FILE_BYTES);
    if (!cd || !filebuf) {
        set_err(err, errlen, "out of memory");
        goto done;
    }
    if (read_at(fd, cd, cd_size, (off_t)cd_off) != 0) {
        set_err(err, errlen, "cannot read central directory");
        goto done;
    }

    rc = 0;
    uint64_t total_scanned = 0;
    size_t pos = 0;
    for (unsigned n = 0; n < count; n++) {
        if (pos + 46 > cd_size || rd32(cd + pos) != 0x02014b50u) {
            set_err(err, errlen, "corrupt central directory entry");
            rc = -1;
            break;
        }
        const unsigned char *e = cd + pos;
        unsigned flags = rd16(e + 8);
        unsigned method = rd16(e + 10);
        uint32_t csize = rd32(e + 20);
        uint32_t usize = rd32(e + 24);
        unsigned nlen = rd16(e + 28);
        unsigned elen = rd16(e + 30);
        unsigned clen = rd16(e + 32);
        uint32_t lho = rd32(e + 42);
        if (pos + 46u + (size_t)nlen + (size_t)elen + (size_t)clen > cd_size) {
            set_err(err, errlen, "truncated central directory entry");
            rc = -1;
            break;
        }
        const unsigned char *name = e + 46;
        size_t next = pos + 46u + (size_t)nlen + (size_t)elen + (size_t)clen;

        if (nlen > 0 && name[nlen - 1] == '/') {
            pos = next;
            continue; /* directory entry: KernelSU-Next scans files only */
        }
        if (flags & 1u) {
            set_err(err, errlen, "encrypted archive entry is not supported by risk scan");
            rc = -1;
            break;
        }
        if (method != 0u && method != 8u) {
            set_err(err, errlen, "unsupported compression method in module zip");
            rc = -1;
            break;
        }
        if (csize == 0xFFFFFFFFu || usize == 0xFFFFFFFFu || lho == 0xFFFFFFFFu) {
            set_err(err, errlen, "ZIP64 entry is not supported by risk scan");
            rc = -1;
            break;
        }

        unsigned char lh[30];
        if ((uint64_t)lho + 30u > file_size ||
            read_at(fd, lh, sizeof(lh), (off_t)lho) != 0 ||
            rd32(lh) != 0x04034b50u) {
            set_err(err, errlen, "corrupt local file header");
            rc = -1;
            break;
        }
        uint64_t data_off = (uint64_t)lho + 30u + rd16(lh + 26) + rd16(lh + 28);
        if (data_off + csize > file_size) {
            set_err(err, errlen, "archive entry data out of range");
            rc = -1;
            break;
        }

        size_t got = 0;
        if (method == 0u) {
            got = csize < RISK_MAX_FILE_BYTES ? (size_t)csize : (size_t)RISK_MAX_FILE_BYTES;
            if (got && read_at(fd, filebuf, got, (off_t)data_off) != 0) {
                set_err(err, errlen, "cannot read archive entry");
                rc = -1;
                break;
            }
        } else {
            z_stream zs;
            memset(&zs, 0, sizeof(zs));
            if (inflateInit2(&zs, -MAX_WBITS) != Z_OK) {
                set_err(err, errlen, "cannot start decompressor");
                rc = -1;
                break;
            }
            unsigned char in[65536];
            size_t in_off = 0;
            int bad = 0;
            while (got < RISK_MAX_FILE_BYTES) {
                if (zs.avail_in == 0 && in_off < csize) {
                    size_t take = (size_t)csize - in_off;
                    if (take > sizeof(in)) take = sizeof(in);
                    if (read_at(fd, in, take, (off_t)(data_off + in_off)) != 0) {
                        bad = 1;
                        break;
                    }
                    in_off += take;
                    zs.next_in = in;
                    zs.avail_in = (uInt)take;
                }
                size_t room = RISK_MAX_FILE_BYTES - got;
                uInt chunk = (uInt)(room > sizeof(in) ? sizeof(in) : room);
                zs.next_out = filebuf + got;
                zs.avail_out = chunk;
                uLong before_out = zs.total_out;
                uInt before_in = zs.avail_in;
                int z = inflate(&zs, Z_NO_FLUSH);
                got += (size_t)(zs.total_out - before_out);
                if (z == Z_STREAM_END) break;
                if (z != Z_OK && z != Z_BUF_ERROR) {
                    bad = 1;
                    break;
                }
                if (zs.avail_out == chunk && zs.avail_in == before_in) {
                    bad = 1; /* no input consumed and no output produced */
                    break;
                }
                if (zs.avail_in == 0 && in_off >= csize && zs.avail_out != 0) {
                    bad = 1; /* compressed data ended before the deflate stream */
                    break;
                }
            }
            inflateEnd(&zs);
            if (bad) {
                set_err(err, errlen, "corrupt compressed archive entry");
                rc = -1;
                break;
            }
        }

        if (total_scanned + got > RISK_MAX_TOTAL_BYTES) {
            set_err(err, errlen, "risk scan limit exceeded");
            rc = -1;
            break;
        }
        total_scanned += got;

        if (got > 0 && srm_risk_match_text((const char *)filebuf, got, out) == 1) {
            rc = 1;
            break;
        }
        pos = next;
    }

done:
    free(tail);
    free(cd);
    free(filebuf);
    close(fd);
    return rc;
}

/* ---- persisted enable/disable setting ---------------------------------- */

int srm_risk_enabled(const char *config_root) {
    char path[1024];
    if (!config_root || !*config_root) return 1;
    int n = snprintf(path, sizeof(path),
                     "%s/internal.ksud.risk/persist/risk.enabled", config_root);
    if (n < 0 || (size_t)n >= sizeof(path)) return 1;
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return 1;
    char buf[64];
    ssize_t got = read(fd, buf, sizeof(buf) - 1);
    close(fd);
    if (got < 0) return 1;
    buf[got] = 0;
    char *s = buf;
    while (*s == ' ' || *s == '\t' || *s == '\r' || *s == '\n') s++;
    size_t len = strlen(s);
    while (len && (s[len - 1] == ' ' || s[len - 1] == '\t' ||
                   s[len - 1] == '\r' || s[len - 1] == '\n'))
        s[--len] = 0;
    if (!strcmp(s, "1")) return 1;
    if (len == 4) {
        char low[5];
        for (int i = 0; i < 4; i++) low[i] = ascii_lower((unsigned char)s[i]);
        low[4] = 0;
        if (!strcmp(low, "true")) return 1;
    }
    return 0;
}

/* ---- KernelSU-Next-style messages -------------------------------------- */

void srm_risk_block_message(char *out, size_t cap,
                            const struct srm_risk_match *match) {
    if (!out || cap == 0) return;
    snprintf(out, cap,
             "\n❌ Installation Blocked\n"
             "┌────────────────────────────────\n"
             "│ Module flagged by a security rule\n"
             "│\n"
             "│ Severity: %s\n"
             "│ Reason: %s\n"
             "└─────────────────────────────────\n",
             match ? srm_risk_severity_name(match->severity) : "Unknown",
             match && match->reason ? match->reason : "");
}

void srm_risk_pause_message(char *out, size_t cap,
                            const struct srm_risk_match *match) {
    if (!out || cap == 0) return;
    snprintf(out, cap,
             "\n⚠️  Installation Paused\n"
             "┌────────────────────────────────\n"
             "│ Module flagged by a security rule\n"
             "│\n"
             "│ Severity: %s\n"
             "│ Reason: %s\n"
             "│\n"
             "│ Press the volume-down key within 5 seconds to continue.\n"
             "└─────────────────────────────────\n",
             match ? srm_risk_severity_name(match->severity) : "Unknown",
             match && match->reason ? match->reason : "");
}

void srm_risk_timeout_message(char *out, size_t cap) {
    if (!out || cap == 0) return;
    snprintf(out, cap,
             "\n❌ Installation Stopped\n"
             "┌────────────────────────────────\n"
             "│ Permission confirmation timed out\n"
             "│ Module installation was not confirmed in time.\n"
             "└─────────────────────────────────\n");
}
