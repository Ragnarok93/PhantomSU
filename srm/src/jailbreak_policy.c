#ifndef _GNU_SOURCE
#define _GNU_SOURCE
#endif
#include "jailbreak_policy.h"

#include <errno.h>
#include <fcntl.h>
#include <sepol/handle.h>
#include <sepol/policydb.h>
#include <sepol/policydb/avtab.h>
#include <sepol/policydb/ebitmap.h>
#include <sepol/policydb/hashtab.h>
#include <sepol/policydb/policydb.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

#define JB_POLICY_MAGIC 0xF97CFF8Cu
#define JB_POLICY_MAPUNIT 64u
#define JB_POLICY_MAX_BYTES (64u * 1024u * 1024u)

static const char *const required_names[] = {
    "shell", "untrusted_app", "untrusted_app_25", "untrusted_app_27",
    "untrusted_app_29", "untrusted_app_30", "su", "adbd", "zygote",
    "system_server"
};
#define REQUIRED_COUNT (sizeof(required_names) / sizeof(required_names[0]))

struct block {
    uint32_t start;
    uint64_t map;
};

static void set_report(char *report, size_t cap, const char *fmt, ...) {
    if (!report || cap == 0) return;
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(report, cap, fmt, ap);
    va_end(ap);
}

static uint32_t le32(const unsigned char *p) {
    return (uint32_t)p[0] | ((uint32_t)p[1] << 8) |
           ((uint32_t)p[2] << 16) | ((uint32_t)p[3] << 24);
}

static uint64_t le64(const unsigned char *p) {
    return (uint64_t)le32(p) | ((uint64_t)le32(p + 4) << 32);
}

static int read_file(const char *path, unsigned char **data_out, size_t *len_out) {
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return -1;
    struct stat st;
    if (fstat(fd, &st) != 0) {
        int e = errno;
        close(fd);
        errno = e;
        return -2;
    }
    if (st.st_size <= 0 || (uint64_t)st.st_size > JB_POLICY_MAX_BYTES) {
        close(fd);
        errno = EFBIG;
        return -3;
    }
    size_t len = (size_t)st.st_size;
    unsigned char *buf = malloc(len + 1);
    if (!buf) {
        close(fd);
        errno = ENOMEM;
        return -4;
    }
    size_t off = 0;
    while (off < len) {
        ssize_t n = read(fd, buf + off, len - off);
        if (n < 0) {
            if (errno == EINTR) continue;
            int e = errno;
            free(buf);
            close(fd);
            errno = e;
            return -5;
        }
        if (n == 0) break;
        off += (size_t)n;
    }
    int e = off == len ? 0 : EIO;
    close(fd);
    if (e != 0) {
        free(buf);
        errno = e;
        return -6;
    }
    buf[len] = 0;
    *data_out = buf;
    *len_out = len;
    return 0;
}

static int read_policy(const char *path, sepol_policydb_t **out) {
    FILE *fp = fopen(path, "rb");
    if (!fp) return -1;
    sepol_policydb_t *sp = NULL;
    if (sepol_policydb_create(&sp) != 0) {
        fclose(fp);
        return -1;
    }
    sepol_policy_file_t *pf = NULL;
    if (sepol_policy_file_create(&pf) != 0) {
        sepol_policydb_free(sp);
        fclose(fp);
        return -1;
    }
    sepol_policy_file_set_fp(pf, fp);
    int rc = sepol_policydb_read(sp, pf);
    sepol_policy_file_free(pf);
    fclose(fp);
    if (rc != 0) {
        sepol_policydb_free(sp);
        return -1;
    }
    *out = sp;
    return 0;
}

static type_datum_t *find_type(policydb_t *p, const char *name) {
    hashtab_t h = p->p_types.table;
    if (!h) return NULL;
    for (unsigned int i = 0; i < h->size; i++) {
        for (hashtab_node_t *n = h->htable[i]; n; n = n->next) {
            if (n->key && strcmp((const char *)n->key, name) == 0)
                return (type_datum_t *)n->datum;
        }
    }
    return NULL;
}

static int eb_get(const ebitmap_t *e, unsigned int bit) {
    for (const ebitmap_node_t *n = e->node; n; n = n->next) {
        if (bit < n->startbit) break;
        if (bit < n->startbit + MAPSIZE)
            return (n->map & (MAPBIT << (bit - n->startbit))) ? 1 : 0;
    }
    return 0;
}

static const char *type_name(policydb_t *p, unsigned int value) {
    if (value == 0 || value > p->p_types.nprim || !p->p_type_val_to_name)
        return "?";
    const char *name = (const char *)p->p_type_val_to_name[value - 1];
    return name ? name : "?";
}

static int block_add(struct block **blocks, size_t *count, size_t *cap,
                     unsigned int value) {
    uint32_t start = value & ~(JB_POLICY_MAPUNIT - 1u);
    size_t pos = 0;
    while (pos < *count && (*blocks)[pos].start < start) pos++;
    if (pos == *count || (*blocks)[pos].start != start) {
        if (*count == *cap) {
            size_t ncap = *cap ? *cap * 2 : 8;
            struct block *nb = realloc(*blocks, ncap * sizeof(*nb));
            if (!nb) return -1;
            *blocks = nb;
            *cap = ncap;
        }
        memmove(&(*blocks)[pos + 1], &(*blocks)[pos],
                (*count - pos) * sizeof(**blocks));
        (*blocks)[pos].start = start;
        (*blocks)[pos].map = 0;
        (*count)++;
    }
    (*blocks)[pos].map |= (uint64_t)1u << (value - start);
    return 0;
}

static size_t block_bit_count(const struct block *blocks, size_t count) {
    size_t bits = 0;
    for (size_t i = 0; i < count; i++)
        bits += (size_t)__builtin_popcountll(blocks[i].map);
    return bits;
}

static unsigned int count_permissive(const ebitmap_t *e, unsigned int limit) {
    unsigned int count = 0;
    unsigned int high = e->highbit;
    if (high > limit + 64) high = limit + 64;
    for (unsigned int bit = 0; bit < high; bit++)
        if (bit <= limit && eb_get(e, bit)) count++;
    return count;
}

static void appendf(char *buf, size_t cap, size_t *off, const char *fmt, ...) {
    if (!buf || *off >= cap) return;
    va_list ap;
    va_start(ap, fmt);
    int n = vsnprintf(buf + *off, cap - *off, fmt, ap);
    va_end(ap);
    if (n > 0) {
        *off += (size_t)n;
        if (*off > cap) *off = cap;
    }
}

static void format_permissive_list(char *buf, size_t cap, policydb_t *p) {
    size_t off = 0;
    if (cap == 0) return;
    buf[0] = 0;
    unsigned int first = 1;
    unsigned int high = p->permissive_map.highbit;
    if (high > p->p_types.nprim + 64) high = p->p_types.nprim + 64;
    for (unsigned int bit = 0; bit < high; bit++) {
        if (bit == 0 || bit > p->p_types.nprim || !eb_get(&p->permissive_map, bit))
            continue;
        appendf(buf, cap, &off, "%s%u(%s)", first ? "" : ",", bit, type_name(p, bit));
        first = 0;
    }
}

int jb_policy_validate(const char *path, const char *require_csv,
                       char *report, size_t cap) {
    if (!path || !*path) {
        set_report(report, cap, "JB_POLICY_CHECK result=failed error=missing-policy");
        return -1;
    }
    sepol_policydb_t *sp = NULL;
    if (read_policy(path, &sp) != 0) {
        set_report(report, cap, "JB_POLICY_CHECK result=failed error=libsepol-read");
        return -1;
    }
    policydb_t *p = &sp->p;
    unsigned int perm_count = count_permissive(&p->permissive_map, p->p_types.nprim);
    char bits[768];
    format_permissive_list(bits, sizeof(bits), p);

    int rc = 0;
    char detail[512];
    detail[0] = 0;
    size_t doff = 0;
    if (require_csv && *require_csv) {
        char names[256];
        snprintf(names, sizeof(names), "%s", require_csv);
        char *save = NULL;
        for (char *name = strtok_r(names, ",", &save); name; name = strtok_r(NULL, ",", &save)) {
            type_datum_t *t = find_type(p, name);
            if (!t || t->flavor != TYPE_TYPE || t->s.value == 0 ||
                t->s.value > p->p_types.nprim) {
                appendf(detail, sizeof(detail), &doff, "%stype-not-found:%s",
                        doff ? "," : "", name);
                rc = -1;
                continue;
            }
            if (!eb_get(&p->permissive_map, t->s.value)) {
                appendf(detail, sizeof(detail), &doff, "%stype-not-permissive:%s",
                        doff ? "," : "", name);
                rc = -1;
            }
        }
    }
    if (rc != 0) {
        set_report(report, cap,
                   "JB_POLICY_CHECK result=failed error=required-check detail=%s "
                   "policyvers=%u types_nprim=%u permissive_count=%u permissive_bits=%s",
                   detail, p->policyvers, p->p_types.nprim, perm_count, bits);
    } else {
        set_report(report, cap,
                   "JB_POLICY_CHECK result=ok policyvers=%u types_nprim=%u "
                   "permissive_count=%u permissive_bits=%s",
                   p->policyvers, p->p_types.nprim, perm_count, bits);
    }
    sepol_policydb_free(sp);
    return rc;
}

int jb_policy_prepare(const char *src, const char *dst, char *report, size_t cap) {
    if (!src || !*src || !dst || !*dst) {
        set_report(report, cap, "JB_POLICY result=failed error=missing-path");
        return -1;
    }
    unsigned char *data = NULL;
    size_t len = 0;
    if (read_file(src, &data, &len) != 0) {
        set_report(report, cap, "JB_POLICY result=failed error=read-stock errno=%d", errno);
        return -1;
    }
    if (len < 44) {
        set_report(report, cap, "JB_POLICY result=failed error=truncated-policy");
        free(data);
        return -1;
    }
    if (le32(data) != JB_POLICY_MAGIC || le32(data + 4) != 8 ||
        memcmp(data + 8, "SE Linux", 8) != 0) {
        set_report(report, cap, "JB_POLICY result=failed error=bad-policy-magic");
        free(data);
        return -1;
    }
    sepol_policydb_t *in = NULL;
    if (read_policy(src, &in) != 0) {
        free(data);
        set_report(report, cap, "JB_POLICY result=failed error=libsepol-read-stock");
        return -1;
    }
    policydb_t *pin = &in->p;
    if (pin->policyvers < 30 || pin->policyvers > 33) {
        set_report(report, cap,
                   "JB_POLICY result=failed error=unsupported-policyvers vers=%u",
                   pin->policyvers);
        sepol_policydb_free(in);
        free(data);
        return -1;
    }
    uint32_t vers = le32(data + 16);
    uint32_t config = le32(data + 20);
    uint32_t sym_num = le32(data + 24);
    uint32_t ocon_num = le32(data + 28);
    if (vers != pin->policyvers) {
        set_report(report, cap,
                   "JB_POLICY result=failed error=policyvers-mismatch header=%u libsepol=%u",
                   vers, pin->policyvers);
        sepol_policydb_free(in);
        free(data);
        return -1;
    }

    /* Header: policycaps ebitmap, then permissive_map ebitmap. */
    size_t off = 32;
    if (off + 12 > len) {
        set_report(report, cap, "JB_POLICY result=failed error=truncated-policycaps");
        sepol_policydb_free(in);
        free(data);
        return -1;
    }
    uint32_t pc_mapunit = le32(data + off);
    uint32_t pc_count = le32(data + off + 8);
    if (pc_mapunit != JB_POLICY_MAPUNIT ||
        (uint64_t)pc_count > (len - off - 12) / 12) {
        set_report(report, cap, "JB_POLICY result=failed error=bad-policycaps-ebitmap");
        sepol_policydb_free(in);
        free(data);
        return -1;
    }
    off += 12 + (size_t)pc_count * 12;
    size_t pm_off = off;
    if (pm_off + 12 > len) {
        set_report(report, cap, "JB_POLICY result=failed error=truncated-permissive-map");
        sepol_policydb_free(in);
        free(data);
        return -1;
    }
    uint32_t pm_mapunit = le32(data + pm_off);
    uint32_t pm_count = le32(data + pm_off + 8);
    if (pm_mapunit != JB_POLICY_MAPUNIT ||
        (uint64_t)pm_count > (len - pm_off - 12) / 12) {
        set_report(report, cap, "JB_POLICY result=failed error=bad-permissive-map");
        sepol_policydb_free(in);
        free(data);
        return -1;
    }
    size_t pm_old_size = 12 + (size_t)pm_count * 12;

    unsigned int stock_perm = count_permissive(&pin->permissive_map, pin->p_types.nprim);
    size_t binary_perm = 0;
    for (uint32_t i = 0; i < pm_count; i++) {
        const unsigned char *node = data + pm_off + 12 + (size_t)i * 12;
        binary_perm += (size_t)__builtin_popcountll(le64(node + 4));
    }
    if (binary_perm != stock_perm) {
        set_report(report, cap,
                   "JB_POLICY result=failed error=permissive-map-mismatch "
                   "binary=%zu libsepol=%u", binary_perm, stock_perm);
        sepol_policydb_free(in);
        free(data);
        return -1;
    }

    struct block *blocks = NULL;
    size_t nblocks = 0, blocks_cap = 0;
    unsigned int high = pin->permissive_map.highbit;
    if (high > pin->p_types.nprim + 64) high = pin->p_types.nprim + 64;
    for (unsigned int bit = 1; bit < high && bit <= pin->p_types.nprim; bit++) {
        if (eb_get(&pin->permissive_map, bit) &&
            block_add(&blocks, &nblocks, &blocks_cap, bit) != 0) {
            set_report(report, cap, "JB_POLICY result=failed error=out-of-memory");
            free(blocks);
            sepol_policydb_free(in);
            free(data);
            return -1;
        }
    }

    unsigned int type_values[REQUIRED_COUNT];
    for (size_t i = 0; i < REQUIRED_COUNT; i++) {
        type_datum_t *t = find_type(pin, required_names[i]);
        if (!t || t->flavor != TYPE_TYPE || t->s.value == 0 ||
            t->s.value > pin->p_types.nprim) {
            set_report(report, cap, "JB_POLICY result=failed error=missing-type name=%s",
                       required_names[i]);
            free(blocks);
            sepol_policydb_free(in);
            free(data);
            return -1;
        }
        type_values[i] = t->s.value;
        if (block_add(&blocks, &nblocks, &blocks_cap, t->s.value) != 0) {
            set_report(report, cap, "JB_POLICY result=failed error=out-of-memory");
            free(blocks);
            sepol_policydb_free(in);
            free(data);
            return -1;
        }
    }

    size_t new_map_size = 12 + nblocks * 12;
    if (len - pm_old_size > (size_t)-1 - new_map_size) {
        set_report(report, cap, "JB_POLICY result=failed error=size-overflow");
        free(blocks);
        sepol_policydb_free(in);
        free(data);
        return -1;
    }
    size_t out_len = len - pm_old_size + new_map_size;
    unsigned char *out = malloc(out_len);
    if (!out) {
        set_report(report, cap, "JB_POLICY result=failed error=out-of-memory");
        free(blocks);
        sepol_policydb_free(in);
        free(data);
        return -1;
    }
    memcpy(out, data, pm_off);
    unsigned char *mp = out + pm_off;
    uint32_t out_highbit = blocks[nblocks - 1].start + JB_POLICY_MAPUNIT;
    mp[0] = JB_POLICY_MAPUNIT & 0xff;
    mp[1] = (JB_POLICY_MAPUNIT >> 8) & 0xff;
    mp[2] = (JB_POLICY_MAPUNIT >> 16) & 0xff;
    mp[3] = (JB_POLICY_MAPUNIT >> 24) & 0xff;
    mp[4] = out_highbit & 0xff;
    mp[5] = (out_highbit >> 8) & 0xff;
    mp[6] = (out_highbit >> 16) & 0xff;
    mp[7] = (out_highbit >> 24) & 0xff;
    uint32_t out_count = (uint32_t)nblocks;
    mp[8] = out_count & 0xff;
    mp[9] = (out_count >> 8) & 0xff;
    mp[10] = (out_count >> 16) & 0xff;
    mp[11] = (out_count >> 24) & 0xff;
    for (size_t i = 0; i < nblocks; i++) {
        unsigned char *np = mp + 12 + i * 12;
        uint32_t start = blocks[i].start;
        uint64_t map = blocks[i].map;
        np[0] = start & 0xff;
        np[1] = (start >> 8) & 0xff;
        np[2] = (start >> 16) & 0xff;
        np[3] = (start >> 24) & 0xff;
        for (int b = 0; b < 8; b++)
            np[4 + b] = (unsigned char)(map >> (8 * b));
    }
    memcpy(mp + new_map_size, data + pm_off + pm_old_size,
           len - pm_off - pm_old_size);

    int wfd = open(dst, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0644);
    if (wfd < 0) {
        set_report(report, cap, "JB_POLICY result=failed error=open-output errno=%d", errno);
        free(out);
        free(blocks);
        sepol_policydb_free(in);
        free(data);
        return -1;
    }
    size_t written = 0;
    while (written < out_len) {
        ssize_t n = write(wfd, out + written, out_len - written);
        if (n < 0) {
            if (errno == EINTR) continue;
            int e = errno;
            close(wfd);
            unlink(dst);
            set_report(report, cap, "JB_POLICY result=failed error=write-output errno=%d", e);
            free(out);
            free(blocks);
            sepol_policydb_free(in);
            free(data);
            return -1;
        }
        written += (size_t)n;
    }
    (void)fchmod(wfd, 0644);
    if (fsync(wfd) != 0 || close(wfd) != 0) {
        unlink(dst);
        set_report(report, cap, "JB_POLICY result=failed error=close-output errno=%d", errno);
        free(out);
        free(blocks);
        sepol_policydb_free(in);
        free(data);
        return -1;
    }
    free(out);

    /* Parse the generated policy with libsepol and verify required bits. */
    sepol_policydb_t *vout = NULL;
    if (read_policy(dst, &vout) != 0) {
        unlink(dst);
        set_report(report, cap, "JB_POLICY result=failed error=libsepol-read-output");
        free(blocks);
        sepol_policydb_free(in);
        free(data);
        return -1;
    }
    policydb_t *pout = &vout->p;
    int ok = pout->policyvers == pin->policyvers &&
             pout->p_types.nprim == pin->p_types.nprim;
    for (size_t i = 0; i < REQUIRED_COUNT; i++) {
        type_datum_t *t = find_type(pout, required_names[i]);
        if (!t || t->flavor != TYPE_TYPE || t->s.value != type_values[i] ||
            !eb_get(&pout->permissive_map, t->s.value))
            ok = 0;
    }
    size_t expect_bits = block_bit_count(blocks, nblocks);
    unsigned int got_bits = count_permissive(&pout->permissive_map, pout->p_types.nprim);
    if (got_bits != expect_bits) ok = 0;
    if (!ok) {
        unlink(dst);
        set_report(report, cap,
                   "JB_POLICY result=failed error=libsepol-validation-failed "
                   "policyvers=%u types_nprim=%u permissive_count=%u expected=%zu",
                   pout->policyvers, pout->p_types.nprim, got_bits, expect_bits);
        sepol_policydb_free(vout);
        free(blocks);
        sepol_policydb_free(in);
        free(data);
        return -1;
    }

    char bits[768];
    format_permissive_list(bits, sizeof(bits), pout);
    char types[512];
    size_t toff = 0;
    types[0] = 0;
    for (size_t i = 0; i < REQUIRED_COUNT; i++)
        appendf(types, sizeof(types), &toff, "%s%s=%u", i ? "," : "",
                required_names[i], type_values[i]);
    set_report(report, cap,
               "JB_POLICY result=ok policyvers=%u config=%u sym_num=%u ocon_num=%u "
               "types_nprim=%u permissive_map_offset=0x%zx stock_permissive=%u "
               "permissive_count=%u highbit=%u permissive_bits=%s types=%s",
               pout->policyvers, config, sym_num, ocon_num, pout->p_types.nprim,
               pm_off, stock_perm, got_bits, pout->permissive_map.highbit, bits,
               types);

    sepol_policydb_free(vout);
    free(blocks);
    sepol_policydb_free(in);
    free(data);
    return 0;
}

/* ------------------------------------------------------------------------- */
/* KernelSU/Magisk-style module sepolicy.rule parsing and policy merging.    */
/* ------------------------------------------------------------------------- */

#define JB_RULE_MAX_TOK 64
#define JB_RULE_TOK_LEN 128
#define JB_RULE_MAX_OBJ 64
#define JB_RULES_MAX_BYTES (4u * 1024u * 1024u)

struct rule_tokens {
    char tok[JB_RULE_MAX_TOK][JB_RULE_TOK_LEN];
    int n;
};

struct rule_objs {
    const char *item[JB_RULE_MAX_OBJ];
    int n;
    int star;
};

struct rule_stats {
    int modules;
    int modules_skipped;
    int rules_applied;
    int rules_skipped;
    int missing_symbols;
    int parse_errors;
    int unsupported;
    int new_types;
    int new_attrs;
    int type_attrs_added;
    int permissive_changes;
    int type_rules_added;
};

static class_datum_t *find_class(policydb_t *p, const char *name) {
    hashtab_t h = p->p_classes.table;
    if (!h) return NULL;
    for (unsigned int i = 0; i < h->size; i++) {
        for (hashtab_node_t *n = h->htable[i]; n; n = n->next) {
            if (n->key && strcmp((const char *)n->key, name) == 0)
                return (class_datum_t *)n->datum;
        }
    }
    return NULL;
}

static int read_text_file(const char *path, char **out, size_t *len_out,
                          size_t maxbytes) {
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return -1;
    struct stat st;
    if (fstat(fd, &st) != 0 || !S_ISREG(st.st_mode)) {
        close(fd);
        errno = EINVAL;
        return -2;
    }
    if (st.st_size < 0 || (uint64_t)st.st_size > maxbytes) {
        close(fd);
        errno = EFBIG;
        return -3;
    }
    size_t len = (size_t)st.st_size;
    char *buf = malloc(len + 1);
    if (!buf) {
        close(fd);
        errno = ENOMEM;
        return -4;
    }
    size_t off = 0;
    while (off < len) {
        ssize_t n = read(fd, buf + off, len - off);
        if (n < 0) {
            if (errno == EINTR) continue;
            int e = errno;
            close(fd);
            free(buf);
            errno = e;
            return -5;
        }
        if (n == 0) break;
        off += (size_t)n;
    }
    close(fd);
    buf[off] = 0;
    *out = buf;
    *len_out = off;
    return 0;
}

static int write_bytes_file(const char *path, const void *data, size_t len) {
    int fd = open(path, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0644);
    if (fd < 0) return -1;
    const unsigned char *p = (const unsigned char *)data;
    size_t off = 0;
    while (off < len) {
        ssize_t n = write(fd, p + off, len - off);
        if (n < 0) {
            if (errno == EINTR) continue;
            int e = errno;
            close(fd);
            unlink(path);
            errno = e;
            return -2;
        }
        off += (size_t)n;
    }
    (void)fchmod(fd, 0644);
    if (fsync(fd) != 0 || close(fd) != 0) {
        unlink(path);
        return -3;
    }
    return 0;
}

static int tokenize_statement(const char *s, size_t len, struct rule_tokens *t) {
    t->n = 0;
    size_t i = 0;
    while (i < len) {
        while (i < len && (s[i] == ' ' || s[i] == '\t' || s[i] == '\r' || s[i] == '\n'))
            i++;
        if (i >= len) break;
        if (t->n >= JB_RULE_MAX_TOK) return -1;
        char *dst = t->tok[t->n];
        size_t k = 0;
        if (s[i] == '{' || s[i] == '}') {
            dst[k++] = s[i++];
        } else {
            while (i < len && s[i] != ' ' && s[i] != '\t' && s[i] != '\r' &&
                   s[i] != '\n' && s[i] != '{' && s[i] != '}') {
                if (k + 1 >= JB_RULE_TOK_LEN) return -1;
                dst[k++] = s[i++];
            }
        }
        dst[k] = 0;
        t->n++;
    }
    return 0;
}

static int parse_object(const struct rule_tokens *t, int *idx,
                        struct rule_objs *out) {
    memset(out, 0, sizeof(*out));
    int i = *idx;
    if (i >= t->n) return -1;
    if (!strcmp(t->tok[i], "{")) {
        i++;
        while (i < t->n && strcmp(t->tok[i], "}") != 0) {
            if (!strcmp(t->tok[i], "{")) return -1;
            if (!strcmp(t->tok[i], "*")) {
                out->star = 1;
            } else {
                if (out->n >= JB_RULE_MAX_OBJ) return -1;
                out->item[out->n++] = t->tok[i];
            }
            i++;
        }
        if (i >= t->n) return -1;
        i++;
    } else if (!strcmp(t->tok[i], "*")) {
        out->star = 1;
        i++;
    } else if (!strcmp(t->tok[i], "}")) {
        return -1;
    } else {
        out->item[0] = t->tok[i++];
        out->n = 1;
    }
    if (out->n == 0 && !out->star) return -1;
    *idx = i;
    return 0;
}

static type_datum_t *create_symbol_type(policydb_t *p, const char *name,
                                        uint32_t flavor, struct rule_stats *st) {
    type_datum_t *ex = find_type(p, name);
    if (ex) {
        if (ex->flavor == flavor || (flavor == TYPE_TYPE && ex->flavor == TYPE_ALIAS))
            return ex;
        return NULL;
    }
    unsigned int oldn = p->p_types.nprim;
    unsigned int newval = oldn + 1;
    if (newval > 0xffffu) return NULL;
    type_datum_t *t = calloc(1, sizeof(*t));
    if (!t) return NULL;
    ebitmap_init(&t->types);
    t->primary = 1;
    t->flavor = flavor;
    t->s.value = newval;
    char *key = strdup(name);
    if (!key) {
        ebitmap_destroy(&t->types);
        free(t);
        return NULL;
    }
    ebitmap_t *nta = realloc(p->type_attr_map, newval * sizeof(ebitmap_t));
    if (!nta) {
        free(key);
        ebitmap_destroy(&t->types);
        free(t);
        return NULL;
    }
    p->type_attr_map = nta;
    memset(&nta[oldn], 0, sizeof(ebitmap_t));
    ebitmap_t *nat = realloc(p->attr_type_map, newval * sizeof(ebitmap_t));
    if (!nat) {
        free(key);
        ebitmap_destroy(&t->types);
        free(t);
        return NULL;
    }
    p->attr_type_map = nat;
    memset(&nat[oldn], 0, sizeof(ebitmap_t));
    if (hashtab_insert(p->p_types.table, (hashtab_key_t)key, t) != 0) {
        free(key);
        ebitmap_destroy(&t->types);
        free(t);
        return NULL;
    }
    p->p_types.nprim = newval;
    if (ebitmap_set_bit(&p->type_attr_map[oldn], oldn, 1) != 0) return NULL;
    if (flavor != TYPE_ATTRIB) {
        if (ebitmap_set_bit(&p->attr_type_map[oldn], oldn, 1) != 0) return NULL;
        st->new_types++;
    } else {
        st->new_attrs++;
    }
    return t;
}

static int add_type_attribute(policydb_t *p, type_datum_t *type,
                              type_datum_t *attr) {
    if (!type || !attr || type->flavor != TYPE_TYPE || attr->flavor != TYPE_ATTRIB)
        return -1;
    if (type->s.value == 0 || attr->s.value == 0 ||
        type->s.value > p->p_types.nprim || attr->s.value > p->p_types.nprim)
        return -1;
    unsigned int tv = type->s.value - 1;
    unsigned int av = attr->s.value - 1;
    if (ebitmap_set_bit(&p->type_attr_map[tv], av, 1) != 0) return -1;
    if (ebitmap_set_bit(&p->attr_type_map[av], tv, 1) != 0) return -1;
    return 0;
}

static uint32_t perm_tab_mask(hashtab_t h) {
    uint32_t mask = 0;
    if (!h) return 0;
    for (unsigned int i = 0; i < h->size; i++) {
        for (hashtab_node_t *n = h->htable[i]; n; n = n->next) {
            perm_datum_t *d = (perm_datum_t *)n->datum;
            if (d && d->s.value >= 1 && d->s.value <= 32)
                mask |= 1u << (d->s.value - 1);
        }
    }
    return mask;
}

static uint32_t class_all_perm_mask(class_datum_t *cls) {
    uint32_t mask = perm_tab_mask(cls->permissions.table);
    if (cls->comdatum)
        mask |= perm_tab_mask(cls->comdatum->permissions.table);
    return mask;
}

static int perm_lookup_tab(hashtab_t h, const char *name, uint32_t *bit) {
    if (!h) return -1;
    for (unsigned int i = 0; i < h->size; i++) {
        for (hashtab_node_t *n = h->htable[i]; n; n = n->next) {
            if (!n->key || strcmp((const char *)n->key, name) != 0) continue;
            perm_datum_t *d = (perm_datum_t *)n->datum;
            if (!d || d->s.value < 1 || d->s.value > 32) return -1;
            *bit = 1u << (d->s.value - 1);
            return 0;
        }
    }
    return -1;
}

static int perm_lookup(class_datum_t *cls, const char *name, uint32_t *bit) {
    if (perm_lookup_tab(cls->permissions.table, name, bit) == 0) return 0;
    if (cls->comdatum &&
        perm_lookup_tab(cls->comdatum->permissions.table, name, bit) == 0)
        return 0;
    return -1;
}

#define JB_AV_MAX_PAIRS 1000000u

struct concrete_types {
    uint16_t *vals;
    size_t n;
    size_t cap;
};

static void concrete_types_free(struct concrete_types *s) {
    free(s->vals);
    s->vals = NULL;
    s->n = 0;
    s->cap = 0;
}

static int concrete_types_add(struct concrete_types *s, uint16_t value) {
    if (s->n == s->cap) {
        size_t ncap = s->cap ? s->cap * 2 : 8;
        uint16_t *nv = realloc(s->vals, ncap * sizeof(*nv));
        if (!nv) return -1;
        s->vals = nv;
        s->cap = ncap;
    }
    s->vals[s->n++] = value;
    return 0;
}

/* Resolve one rule source/target token into concrete type values. An attribute
 * expands through attr_type_map to its member types; a concrete type or alias
 * is a one-element set. Returns 0 on success (possibly zero members for an
 * empty attribute), 1 for an unknown symbol, and -1 on allocation failure. */
static int resolve_type_token(policydb_t *p, const char *name,
                              struct concrete_types *out) {
    type_datum_t *dt = find_type(p, name);
    if (!dt || dt->s.value == 0 || dt->s.value > p->p_types.nprim ||
        dt->s.value > 0xffffu)
        return 1;
    if (dt->flavor != TYPE_ATTRIB)
        return concrete_types_add(out, (uint16_t)dt->s.value) == 0 ? 0 : -1;
    if (!p->attr_type_map)
        return 0;
    ebitmap_t *members = &p->attr_type_map[dt->s.value - 1];
    ebitmap_node_t *node = NULL;
    unsigned int bit;
    ebitmap_for_each_positive_bit(members, node, bit) {
        unsigned int val = bit + 1;
        if (val == 0 || val == dt->s.value || val > p->p_types.nprim ||
            val > 0xffffu)
            continue;
        if (concrete_types_add(out, (uint16_t)val) != 0)
            return -1;
    }
    return 0;
}

static void apply_av_statement(policydb_t *p, const struct rule_tokens *t,
                               uint32_t effect, int clear, struct rule_stats *st) {
    struct rule_objs srcs, tgts, clss, perms;
    int idx = 1;
    if (parse_object(t, &idx, &srcs) != 0 ||
        parse_object(t, &idx, &tgts) != 0 ||
        parse_object(t, &idx, &clss) != 0 ||
        parse_object(t, &idx, &perms) != 0 || idx != t->n) {
        st->parse_errors++;
        return;
    }
    if (srcs.star || tgts.star || clss.star) {
        st->unsupported++;
        return;
    }
    int applied = 0;
    for (int si = 0; si < srcs.n; si++) {
        struct concrete_types srcs_c = {0};
        int sr = resolve_type_token(p, srcs.item[si], &srcs_c);
        if (sr != 0) {
            concrete_types_free(&srcs_c);
            if (sr > 0) st->missing_symbols++;
            else st->rules_skipped++;
            continue;
        }
        for (int ti = 0; ti < tgts.n; ti++) {
            const char *tname = tgts.item[ti];
            int self_target = !strcmp(tname, "self");
            struct concrete_types tgts_c = {0};
            if (!self_target) {
                int tr = resolve_type_token(p, tname, &tgts_c);
                if (tr != 0) {
                    concrete_types_free(&tgts_c);
                    if (tr > 0) st->missing_symbols++;
                    else st->rules_skipped++;
                    continue;
                }
            }
            size_t tcount = self_target ? srcs_c.n : tgts_c.n;
            if (srcs_c.n == 0 || tcount == 0) {
                concrete_types_free(&tgts_c);
                continue;
            }
            if (srcs_c.n > JB_AV_MAX_PAIRS ||
                srcs_c.n > JB_AV_MAX_PAIRS / tcount) {
                st->unsupported++;
                concrete_types_free(&tgts_c);
                continue;
            }
            for (int ci = 0; ci < clss.n; ci++) {
                class_datum_t *cls = find_class(p, clss.item[ci]);
                if (!cls || cls->s.value == 0 || cls->s.value > 0xffffu ||
                    cls->s.value > p->p_classes.nprim) {
                    st->missing_symbols++;
                    continue;
                }
                uint32_t mask = 0;
                int had_perm_error = 0;
                if (perms.star) {
                    mask = class_all_perm_mask(cls);
                } else {
                    for (int pi = 0; pi < perms.n; pi++) {
                        uint32_t bit = 0;
                        if (perm_lookup(cls, perms.item[pi], &bit) != 0) {
                            st->missing_symbols++;
                            had_perm_error = 1;
                            continue;
                        }
                        mask |= bit;
                    }
                }
                if (mask == 0) {
                    if (!had_perm_error) st->missing_symbols++;
                    continue;
                }
                size_t tn = self_target ? 1 : tgts_c.n;
                for (size_t s = 0; s < srcs_c.n; s++) {
                    uint16_t sv = srcs_c.vals[s];
                    for (size_t x = 0; x < tn; x++) {
                        uint16_t tv = self_target ? sv : tgts_c.vals[x];
                        avtab_key_t key;
                        memset(&key, 0, sizeof(key));
                        key.source_type = sv;
                        key.target_type = tv;
                        key.target_class = (uint16_t)cls->s.value;
                        key.specified = (uint16_t)effect;
                        avtab_ptr_t node = avtab_search_node(&p->te_avtab, &key);
                        if (!node) {
                            avtab_datum_t d;
                            memset(&d, 0, sizeof(d));
                            if (effect == AVTAB_AUDITDENY) d.data = ~0u;
                            node = avtab_insert_nonunique(&p->te_avtab, &key, &d);
                            if (!node) {
                                st->rules_skipped++;
                                continue;
                            }
                        }
                        if (clear) node->datum.data &= ~mask;
                        else node->datum.data |= mask;
                        applied++;
                    }
                }
            }
            concrete_types_free(&tgts_c);
        }
        concrete_types_free(&srcs_c);
    }
    if (applied) st->rules_applied += applied;
    else st->rules_skipped++;
}

static void apply_type_statement(policydb_t *p, const struct rule_tokens *t,
                                 struct rule_stats *st) {
    if (t->n < 2 || !strcmp(t->tok[1], "{") || !strcmp(t->tok[1], "}") ||
        !strcmp(t->tok[1], "*")) {
        st->parse_errors++;
        return;
    }
    type_datum_t *type = create_symbol_type(p, t->tok[1], TYPE_TYPE, st);
    if (!type) {
        st->rules_skipped++;
        return;
    }
    st->rules_applied++;
    for (int i = 2; i < t->n; i++) {
        if (!strcmp(t->tok[i], "{") || !strcmp(t->tok[i], "}")) continue;
        if (!strcmp(t->tok[i], "*")) {
            st->unsupported++;
            continue;
        }
        type_datum_t *attr = find_type(p, t->tok[i]);
        if (!attr || attr->flavor != TYPE_ATTRIB) {
            st->missing_symbols++;
            continue;
        }
        if (add_type_attribute(p, type, attr) == 0) st->type_attrs_added++;
        else st->rules_skipped++;
    }
}

static void apply_attribute_statement(policydb_t *p, const struct rule_tokens *t,
                                      struct rule_stats *st) {
    if (t->n != 2 || !strcmp(t->tok[1], "{") || !strcmp(t->tok[1], "}") ||
        !strcmp(t->tok[1], "*")) {
        st->parse_errors++;
        return;
    }
    type_datum_t *attr = create_symbol_type(p, t->tok[1], TYPE_ATTRIB, st);
    if (!attr) {
        st->rules_skipped++;
        return;
    }
    st->rules_applied++;
}

static void apply_typeattribute_statement(policydb_t *p, const struct rule_tokens *t,
                                          struct rule_stats *st) {
    struct rule_objs types, attrs;
    int idx = 1;
    if (parse_object(t, &idx, &types) != 0 ||
        parse_object(t, &idx, &attrs) != 0 || idx != t->n ||
        types.star || attrs.star) {
        st->parse_errors++;
        return;
    }
    int applied = 0;
    for (int ti = 0; ti < types.n; ti++) {
        type_datum_t *type = find_type(p, types.item[ti]);
        if (!type || type->flavor != TYPE_TYPE || type->s.value == 0 ||
            type->s.value > p->p_types.nprim) {
            st->missing_symbols++;
            continue;
        }
        for (int ai = 0; ai < attrs.n; ai++) {
            type_datum_t *attr = find_type(p, attrs.item[ai]);
            if (!attr || attr->flavor != TYPE_ATTRIB || attr->s.value == 0 ||
                attr->s.value > p->p_types.nprim) {
                st->missing_symbols++;
                continue;
            }
            if (add_type_attribute(p, type, attr) == 0) {
                applied++;
                st->type_attrs_added++;
            } else {
                st->rules_skipped++;
            }
        }
    }
    if (applied) st->rules_applied += applied;
    else st->rules_skipped++;
}

static void apply_permissive_statement(policydb_t *p, const struct rule_tokens *t,
                                       int value, struct rule_stats *st) {
    struct rule_objs objs;
    int idx = 1;
    if (parse_object(t, &idx, &objs) != 0 || idx != t->n || objs.star) {
        st->parse_errors++;
        return;
    }
    int applied = 0;
    for (int i = 0; i < objs.n; i++) {
        type_datum_t *type = find_type(p, objs.item[i]);
        if (!type || type->flavor != TYPE_TYPE || type->s.value == 0 ||
            type->s.value > p->p_types.nprim) {
            st->missing_symbols++;
            continue;
        }
        if (ebitmap_set_bit(&p->permissive_map, type->s.value, value) != 0) {
            st->rules_skipped++;
            continue;
        }
        applied++;
        st->permissive_changes++;
    }
    if (applied) st->rules_applied += applied;
    else st->rules_skipped++;
}

static void apply_type_rule_statement(policydb_t *p, const struct rule_tokens *t,
                                      uint32_t effect, struct rule_stats *st) {
    if (t->n != 5 && t->n != 6) {
        st->parse_errors++;
        return;
    }
    if (t->n == 6) {
        /* Filename transitions need filename_trans and are not needed by the
         * late-load modules here; skip them without failing activation. */
        st->unsupported++;
        return;
    }
    for (int i = 1; i < 5; i++) {
        if (!strcmp(t->tok[i], "{") || !strcmp(t->tok[i], "}") ||
            !strcmp(t->tok[i], "*")) {
            st->parse_errors++;
            return;
        }
    }
    type_datum_t *src = find_type(p, t->tok[1]);
    type_datum_t *tgt = find_type(p, t->tok[2]);
    class_datum_t *cls = find_class(p, t->tok[3]);
    type_datum_t *def = find_type(p, t->tok[4]);
    if (!src || !tgt || !cls || !def || src->s.value == 0 || tgt->s.value == 0 ||
        cls->s.value == 0 || def->s.value == 0 ||
        src->s.value > p->p_types.nprim || tgt->s.value > p->p_types.nprim ||
        def->s.value > p->p_types.nprim || cls->s.value > p->p_classes.nprim) {
        st->missing_symbols++;
        st->rules_skipped++;
        return;
    }
    avtab_key_t key;
    memset(&key, 0, sizeof(key));
    key.source_type = (uint16_t)src->s.value;
    key.target_type = (uint16_t)tgt->s.value;
    key.target_class = (uint16_t)cls->s.value;
    key.specified = (uint16_t)effect;
    avtab_ptr_t node = avtab_search_node(&p->te_avtab, &key);
    if (!node) {
        avtab_datum_t d;
        memset(&d, 0, sizeof(d));
        d.data = def->s.value;
        node = avtab_insert_nonunique(&p->te_avtab, &key, &d);
        if (!node) {
            st->rules_skipped++;
            return;
        }
    } else {
        node->datum.data = def->s.value;
    }
    st->type_rules_added++;
    st->rules_applied++;
}

static void apply_statement(policydb_t *p, const char *stmt, size_t len,
                            struct rule_stats *st) {
    struct rule_tokens t;
    if (tokenize_statement(stmt, len, &t) != 0 || t.n == 0) {
        st->parse_errors++;
        return;
    }
    const char *op = t.tok[0];
    if (!strcmp(op, "allow")) {
        apply_av_statement(p, &t, AVTAB_ALLOWED, 0, st);
    } else if (!strcmp(op, "deny")) {
        apply_av_statement(p, &t, AVTAB_ALLOWED, 1, st);
    } else if (!strcmp(op, "auditallow")) {
        apply_av_statement(p, &t, AVTAB_AUDITALLOW, 0, st);
    } else if (!strcmp(op, "dontaudit")) {
        apply_av_statement(p, &t, AVTAB_AUDITDENY, 1, st);
    } else if (!strcmp(op, "type")) {
        apply_type_statement(p, &t, st);
    } else if (!strcmp(op, "attribute")) {
        apply_attribute_statement(p, &t, st);
    } else if (!strcmp(op, "typeattribute") || !strcmp(op, "attradd")) {
        apply_typeattribute_statement(p, &t, st);
    } else if (!strcmp(op, "permissive")) {
        apply_permissive_statement(p, &t, 1, st);
    } else if (!strcmp(op, "enforce")) {
        apply_permissive_statement(p, &t, 0, st);
    } else if (!strcmp(op, "type_transition")) {
        apply_type_rule_statement(p, &t, AVTAB_TRANSITION, st);
    } else if (!strcmp(op, "type_change")) {
        apply_type_rule_statement(p, &t, AVTAB_CHANGE, st);
    } else if (!strcmp(op, "type_member")) {
        apply_type_rule_statement(p, &t, AVTAB_MEMBER, st);
    } else if (!strcmp(op, "name_transition")) {
        /* Name transitions include a filename; skip for now. */
        st->unsupported++;
    } else {
        st->unsupported++;
    }
}

static void parse_rule_text(policydb_t *p, const char *text, size_t len,
                            struct rule_stats *st) {
    char *stmt = malloc(len + 1);
    if (!stmt) {
        st->parse_errors++;
        return;
    }
    size_t i = 0;
    while (i < len) {
        while (i < len && (text[i] == '\n' || text[i] == '\r' ||
                           text[i] == ';' || text[i] == ' ' || text[i] == '\t'))
            i++;
        if (i >= len) break;
        if (text[i] == '#') {
            while (i < len && text[i] != '\n') i++;
            continue;
        }
        size_t sl = 0;
        int depth = 0;
        while (i < len) {
            char c = text[i];
            if (c == '#') {
                while (i < len && text[i] != '\n') i++;
                c = '\n';
            } else {
                i++;
            }
            if (c == '\r') continue;
            if (c == '{') depth++;
            else if (c == '}' && depth > 0) depth--;
            if ((c == '\n' || c == ';') && depth == 0) break;
            if (sl < len) stmt[sl++] = c;
        }
        while (sl > 0 && (stmt[sl - 1] == ' ' || stmt[sl - 1] == '\t')) sl--;
        stmt[sl] = 0;
        if (sl > 0) apply_statement(p, stmt, sl, st);
    }
    free(stmt);
}

static int ensure_required_bits_set(policydb_t *p, char *detail, size_t cap) {
    size_t off = 0;
    if (detail && cap) detail[0] = 0;
    int rc = 0;
    for (size_t i = 0; i < REQUIRED_COUNT; i++) {
        type_datum_t *t = find_type(p, required_names[i]);
        if (!t || t->flavor != TYPE_TYPE || t->s.value == 0 ||
            t->s.value > p->p_types.nprim) {
            appendf(detail, cap, &off, "%stype-not-found:%s",
                    off ? "," : "", required_names[i]);
            rc = -1;
            continue;
        }
        if (ebitmap_set_bit(&p->permissive_map, t->s.value, 1) != 0) {
            appendf(detail, cap, &off, "%sset-bit-failed:%s",
                    off ? "," : "", required_names[i]);
            rc = -1;
        }
    }
    return rc;
}

static unsigned int count_permissive_bits(const ebitmap_t *e, unsigned int limit) {
    unsigned int count = 0;
    unsigned int high = e->highbit;
    if (high > limit + 64) high = limit + 64;
    for (unsigned int bit = 1; bit < high && bit <= limit; bit++)
        if (eb_get(e, bit)) count++;
    return count;
}

/* Enable Screenshot (LSPosed) in SystemUI (platform_app) needs these rules to
 * call lspd (su) and use the file descriptors it returns. Every merged policy
 * must contain them. */
static const char jb_policy_builtin_rules[] =
    "allow platform_app su binder { call transfer }\n"
    "allow platform_app su fd use\n";

int jb_policy_apply_rules(const char *src, const char *dst,
                          const char *rules_list, char *report, size_t cap) {
    if (!src || !*src || !dst || !*dst) {
        set_report(report, cap, "JB_POLICY_APPLY result=failed error=missing-path");
        return -1;
    }
    sepol_policydb_t *sp = NULL;
    if (read_policy(src, &sp) != 0) {
        set_report(report, cap, "JB_POLICY_APPLY result=failed error=libsepol-read-base");
        return -1;
    }
    policydb_t *p = &sp->p;
    if (p->policy_type != POLICY_KERN) {
        set_report(report, cap, "JB_POLICY_APPLY result=failed error=not-kernel-policy type=%u",
                   (unsigned)p->policy_type);
        sepol_policydb_free(sp);
        return -1;
    }
    char detail[512];
    if (ensure_required_bits_set(p, detail, sizeof(detail)) != 0) {
        set_report(report, cap,
                   "JB_POLICY_APPLY result=failed error=base-missing-required detail=%s",
                   detail);
        sepol_policydb_free(sp);
        return -1;
    }

    struct rule_stats st;
    memset(&st, 0, sizeof(st));
    char *list = NULL;
    size_t listlen = 0;
    if (rules_list && *rules_list) {
        if (read_text_file(rules_list, &list, &listlen, JB_RULES_MAX_BYTES) != 0) {
            st.modules_skipped++;
        } else {
            char *lp = list;
            while (*lp) {
                char *nl = strchr(lp, '\n');
                if (nl) *nl = 0;
                size_t l = strlen(lp);
                while (l > 0 && (lp[l - 1] == '\r' || lp[l - 1] == ' ' ||
                                 lp[l - 1] == '\t'))
                    lp[--l] = 0;
                while (*lp == ' ' || *lp == '\t') lp++;
                if (*lp && *lp != '#') {
                    char *rules = NULL;
                    size_t ruleslen = 0;
                    if (read_text_file(lp, &rules, &ruleslen, JB_RULES_MAX_BYTES) != 0) {
                        st.modules_skipped++;
                    } else {
                        st.modules++;
                        parse_rule_text(p, rules, ruleslen, &st);
                        free(rules);
                    }
                }
                if (!nl) break;
                lp = nl + 1;
            }
            free(list);
        }
    }
    /* Apply after module rules so they cannot be removed, and count them so
     * activation selects the merged policy even when no module rules apply. */
    parse_rule_text(p, jb_policy_builtin_rules,
                    sizeof(jb_policy_builtin_rules) - 1, &st);
    /* Module rules must never remove the six jailbreak permissive domains. */
    if (ensure_required_bits_set(p, detail, sizeof(detail)) != 0) {
        set_report(report, cap,
                   "JB_POLICY_APPLY result=failed error=required-after-rules detail=%s",
                   detail);
        sepol_policydb_free(sp);
        return -1;
    }
    if ((st.new_types || st.new_attrs) && policydb_index_others(NULL, p, 0) != 0) {
        set_report(report, cap, "JB_POLICY_APPLY result=failed error=policydb-index-others");
        sepol_policydb_free(sp);
        return -1;
    }

    sepol_handle_t *handle = sepol_handle_create();
    if (!handle) {
        set_report(report, cap, "JB_POLICY_APPLY result=failed error=handle-create");
        sepol_policydb_free(sp);
        return -1;
    }
    void *outdata = NULL;
    size_t outlen = 0;
    int irc = sepol_policydb_to_image(handle, sp, &outdata, &outlen);
    sepol_handle_destroy(handle);
    if (irc != 0 || !outdata || outlen == 0) {
        free(outdata);
        set_report(report, cap,
                   "JB_POLICY_APPLY result=failed error=policydb-to-image rc=%d", irc);
        sepol_policydb_free(sp);
        return -1;
    }
    int wrc = write_bytes_file(dst, outdata, outlen);
    free(outdata);
    if (wrc != 0) {
        set_report(report, cap,
                   "JB_POLICY_APPLY result=failed error=write-output errno=%d", errno);
        sepol_policydb_free(sp);
        return -1;
    }

    char vrep[1024];
    if (jb_policy_validate(dst, JB_POLICY_REQUIRED_NAMES, vrep, sizeof(vrep)) != 0) {
        unlink(dst);
        set_report(report, cap,
                   "JB_POLICY_APPLY result=failed error=output-invalid detail=%s", vrep);
        sepol_policydb_free(sp);
        return -1;
    }
    sepol_policydb_t *vout = NULL;
    unsigned int vvers = 0, vnprim = 0, vperm = 0;
    if (read_policy(dst, &vout) == 0) {
        vvers = vout->p.policyvers;
        vnprim = vout->p.p_types.nprim;
        vperm = count_permissive_bits(&vout->p.permissive_map, vnprim);
        sepol_policydb_free(vout);
    }
    set_report(report, cap,
               "JB_POLICY_APPLY result=ok policyvers=%u types_nprim=%u "
               "permissive_count=%u modules=%d modules_skipped=%d "
               "rules_applied=%d rules_skipped=%d missing_symbols=%d "
               "parse_errors=%d unsupported=%d new_types=%d new_attrs=%d "
               "type_attrs_added=%d permissive_changes=%d type_rules_added=%d",
               vvers, vnprim, vperm, st.modules, st.modules_skipped,
               st.rules_applied, st.rules_skipped, st.missing_symbols,
               st.parse_errors, st.unsupported, st.new_types, st.new_attrs,
               st.type_attrs_added, st.permissive_changes, st.type_rules_added);
    sepol_policydb_free(sp);
    return 0;
}

int jb_policy_check_rule(const char *path, const char *rule,
                         char *report, size_t cap) {
    if (!path || !*path || !rule || !*rule) {
        set_report(report, cap, "JB_POLICY_QUERY result=failed error=missing-arg");
        return 2;
    }
    sepol_policydb_t *sp = NULL;
    if (read_policy(path, &sp) != 0) {
        set_report(report, cap, "JB_POLICY_QUERY result=failed error=libsepol-read");
        return 2;
    }
    char clean[1024];
    size_t cl = 0;
    const char *q = rule;
    while (*q == ' ' || *q == '\t' || *q == '\r' || *q == '\n') q++;
    while (*q && cl + 1 < sizeof(clean)) {
        char c = *q++;
        if (c == '\r' || c == '\n' || c == '\t') c = ' ';
        clean[cl++] = c;
    }
    while (cl > 0 && clean[cl - 1] == ' ') cl--;
    clean[cl] = 0;
    if (cl == 0) {
        set_report(report, cap, "JB_POLICY_QUERY result=failed error=empty-rule");
        sepol_policydb_free(sp);
        return 2;
    }
    struct rule_tokens t;
    if (tokenize_statement(clean, cl, &t) != 0 || t.n < 5) {
        set_report(report, cap, "JB_POLICY_QUERY result=failed error=parse");
        sepol_policydb_free(sp);
        return 2;
    }
    uint32_t effect = 0;
    if (!strcmp(t.tok[0], "allow")) effect = AVTAB_ALLOWED;
    else if (!strcmp(t.tok[0], "auditallow")) effect = AVTAB_AUDITALLOW;
    else {
        set_report(report, cap,
                   "JB_POLICY_QUERY result=failed error=unsupported-op op=%s", t.tok[0]);
        sepol_policydb_free(sp);
        return 2;
    }
    struct rule_objs srcs, tgts, clss, perms;
    int idx = 1;
    if (parse_object(&t, &idx, &srcs) != 0 || parse_object(&t, &idx, &tgts) != 0 ||
        parse_object(&t, &idx, &clss) != 0 || parse_object(&t, &idx, &perms) != 0 ||
        idx != t.n) {
        set_report(report, cap, "JB_POLICY_QUERY result=failed error=parse-objects");
        sepol_policydb_free(sp);
        return 2;
    }
    if (srcs.star || tgts.star || clss.star) {
        set_report(report, cap,
                   "JB_POLICY_QUERY result=failed error=unsupported-wildcard");
        sepol_policydb_free(sp);
        return 2;
    }
    policydb_t *p = &sp->p;
    int atoms = 0, present = 0, absent = 0;
    int failed = 0;
    const char *errtag = "missing-symbol";
    char errsym[256] = "";
    uint32_t last_mask = 0;
    uint32_t mismatch = 0;
    for (int si = 0; si < srcs.n && !failed; si++) {
        struct concrete_types srcs_c = {0};
        int sr = resolve_type_token(p, srcs.item[si], &srcs_c);
        if (sr != 0) {
            concrete_types_free(&srcs_c);
            if (sr > 0) errtag = "missing-symbol";
            else errtag = "internal";
            snprintf(errsym, sizeof(errsym), "src:%s", srcs.item[si]);
            failed = 1;
            break;
        }
        for (int ti = 0; ti < tgts.n && !failed; ti++) {
            const char *tname = tgts.item[ti];
            int self_target = !strcmp(tname, "self");
            struct concrete_types tgts_c = {0};
            if (!self_target) {
                int tr = resolve_type_token(p, tname, &tgts_c);
                if (tr != 0) {
                    concrete_types_free(&tgts_c);
                    if (tr > 0) errtag = "missing-symbol";
                    else errtag = "internal";
                    snprintf(errsym, sizeof(errsym), "tgt:%s", tname);
                    failed = 1;
                    break;
                }
            }
            size_t tcount = self_target ? srcs_c.n : tgts_c.n;
            if (srcs_c.n > JB_AV_MAX_PAIRS ||
                (tcount && srcs_c.n > JB_AV_MAX_PAIRS / tcount)) {
                concrete_types_free(&tgts_c);
                errtag = "too-many-pairs";
                snprintf(errsym, sizeof(errsym), "src:%s tgt:%s",
                         srcs.item[si], tname);
                failed = 1;
                break;
            }
            for (int ci = 0; ci < clss.n && !failed; ci++) {
                class_datum_t *cls = find_class(p, clss.item[ci]);
                if (!cls || cls->s.value == 0 || cls->s.value > p->p_classes.nprim) {
                    errtag = "missing-symbol";
                    snprintf(errsym, sizeof(errsym), "class:%s", clss.item[ci]);
                    failed = 1;
                    break;
                }
                uint32_t mask = 0;
                int perm_missing = 0;
                if (perms.star) {
                    mask = class_all_perm_mask(cls);
                } else {
                    for (int pi = 0; pi < perms.n; pi++) {
                        uint32_t bit = 0;
                        if (perm_lookup(cls, perms.item[pi], &bit) != 0) {
                            errtag = "missing-symbol";
                            snprintf(errsym, sizeof(errsym), "perm:%s", perms.item[pi]);
                            perm_missing = 1;
                            break;
                        }
                        mask |= bit;
                    }
                }
                if (perm_missing || mask == 0) {
                    if (mask == 0 && !perm_missing) {
                        errtag = "missing-symbol";
                        snprintf(errsym, sizeof(errsym), "class:%s", clss.item[ci]);
                    }
                    failed = 1;
                    break;
                }
                last_mask = mask;
                size_t tn = self_target ? 1 : tgts_c.n;
                for (size_t s = 0; s < srcs_c.n; s++) {
                    uint16_t sv = srcs_c.vals[s];
                    for (size_t x = 0; x < tn; x++) {
                        uint16_t tv = self_target ? sv : tgts_c.vals[x];
                        avtab_key_t key;
                        memset(&key, 0, sizeof(key));
                        key.source_type = sv;
                        key.target_type = tv;
                        key.target_class = (uint16_t)cls->s.value;
                        key.specified = (uint16_t)effect;
                        avtab_ptr_t node = avtab_search_node(&p->te_avtab, &key);
                        uint32_t got = node ? node->datum.data : 0;
                        atoms++;
                        if ((got & mask) == mask) {
                            present++;
                        } else {
                            absent++;
                            mismatch |= mask & ~got;
                        }
                    }
                }
            }
            concrete_types_free(&tgts_c);
        }
        concrete_types_free(&srcs_c);
    }
    int rc;
    if (failed) {
        set_report(report, cap,
                   "JB_POLICY_QUERY result=failed error=%s symbol=%s policyvers=%u",
                   errtag, errsym, p->policyvers);
        rc = 2;
    } else if (atoms > 0 && absent == 0) {
        set_report(report, cap,
                   "JB_POLICY_QUERY result=present policyvers=%u src=%s tgt=%s class=%s "
                   "mask=0x%x atoms=%d present=%d absent=%d rule=\"%s\"",
                   p->policyvers, srcs.item[0], tgts.item[0], clss.item[0],
                   last_mask, atoms, present, absent, clean);
        rc = 0;
    } else {
        set_report(report, cap,
                   "JB_POLICY_QUERY result=absent policyvers=%u src=%s tgt=%s class=%s "
                   "mask=0x%x missing=0x%x atoms=%d present=%d absent=%d rule=\"%s\"",
                   p->policyvers, srcs.item[0], tgts.item[0], clss.item[0],
                   last_mask, mismatch, atoms, present, absent, clean);
        rc = 1;
    }
    sepol_policydb_free(sp);
    return rc;
}
