#include "zygisk.h"

#include <ctype.h>
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>
#include <sys/stat.h>
#include <unistd.h>

static void set_err(char *err, size_t errlen, const char *msg) {
    if (err && errlen) snprintf(err, errlen, "%s", msg ? msg : "");
}

static void trim_copy(char *dst, size_t cap, const char *src, size_t len) {
    if (!dst || cap == 0) return;
    if (!src) { dst[0] = 0; return; }
    while (len && isspace((unsigned char)*src)) { src++; len--; }
    while (len && isspace((unsigned char)src[len - 1])) len--;
    if (len >= cap) len = cap - 1;
    memcpy(dst, src, len);
    dst[len] = 0;
}

static int path_regular(const char *path) {
    struct stat st;
    return path && lstat(path, &st) == 0 && S_ISREG(st.st_mode);
}

static int path_resolves_regular(const char *path) {
    struct stat st;
    return path && stat(path, &st) == 0 && S_ISREG(st.st_mode);
}

/* Zygisk Next: post-fs-data.sh starts bin/zygiskd daemon from the module dir
 * (machikado/mazoku live at module root, no late-load.sh). */
static int is_zygisk_next(const struct srm_module_prop *prop, const char *module_dir,
                          char *binary, size_t bincap) {
    char p[SRM_PATH_MAX], q[SRM_PATH_MAX];
    snprintf(p, sizeof(p), "%s/bin/zygiskd64", module_dir);
    int have_bin = path_regular(p);
    if (!have_bin) {
        snprintf(p, sizeof(p), "%s/bin/zygiskd", module_dir);
        have_bin = path_resolves_regular(p);
    }
    if (!have_bin) return 0;
    snprintf(q, sizeof(q), "%s/post-fs-data.sh", module_dir);
    if (!path_regular(q)) return 0;
    snprintf(q, sizeof(q), "%s/machikado", module_dir);
    int have_machikado = path_regular(q);
    int named = strcasestr(prop->name, "zygisk next") != NULL ||
                strcasestr(prop->name, "zygisknext") != NULL ||
                strcasestr(prop->id, "zygisknext") != NULL ||
                strcasestr(prop->id, "zygisk_next") != NULL ||
                strcasestr(prop->id, "zygisk-next") != NULL;
    if (!named && !(have_machikado && !strcmp(prop->id, "zygisksu"))) return 0;
    if (binary && bincap) snprintf(binary, bincap, "%s", p);
    return 1;
}

const char *zygisk_state_name(enum zygisk_state state) {
    switch (state) {
    case ZYG_STATE_READY: return "READY";
    case ZYG_STATE_STARTING: return "STARTING";
    case ZYG_STATE_ACTIVE: return "ACTIVE";
    case ZYG_STATE_DEGRADED: return "DEGRADED";
    case ZYG_STATE_STOPPING: return "STOPPING";
    case ZYG_STATE_UNAVAILABLE:
    default: return "UNAVAILABLE";
    }
}

enum zygisk_state zygisk_state_parse(const char *name) {
    if (!name) return ZYG_STATE_UNAVAILABLE;
    if (!strcasecmp(name, "READY")) return ZYG_STATE_READY;
    if (!strcasecmp(name, "STARTING")) return ZYG_STATE_STARTING;
    if (!strcasecmp(name, "ACTIVE")) return ZYG_STATE_ACTIVE;
    if (!strcasecmp(name, "DEGRADED")) return ZYG_STATE_DEGRADED;
    if (!strcasecmp(name, "STOPPING")) return ZYG_STATE_STOPPING;
    return ZYG_STATE_UNAVAILABLE;
}

enum zygisk_state zygisk_state_next(enum zygisk_state current, enum zygisk_event event) {
    switch (event) {
    case ZYG_EV_DETECTED:
        return current == ZYG_STATE_UNAVAILABLE ? ZYG_STATE_READY : current;
    case ZYG_EV_PROVIDER_GONE:
        if (current == ZYG_STATE_STARTING || current == ZYG_STATE_ACTIVE ||
            current == ZYG_STATE_DEGRADED)
            return ZYG_STATE_DEGRADED;
        if (current == ZYG_STATE_READY) return ZYG_STATE_UNAVAILABLE;
        return current;
    case ZYG_EV_START_REQUEST:
        return (current == ZYG_STATE_READY || current == ZYG_STATE_DEGRADED)
                   ? ZYG_STATE_STARTING : current;
    case ZYG_EV_START_OK:
        return current == ZYG_STATE_STARTING ? ZYG_STATE_ACTIVE : current;
    case ZYG_EV_START_FAIL:
        return current == ZYG_STATE_STARTING ? ZYG_STATE_READY : current;
    case ZYG_EV_HEALTH_OK:
        return (current == ZYG_STATE_ACTIVE || current == ZYG_STATE_DEGRADED ||
                current == ZYG_STATE_STARTING)
                   ? ZYG_STATE_ACTIVE : current;
    case ZYG_EV_HEALTH_FAIL:
    case ZYG_EV_ROOT_LOST:
        return current == ZYG_STATE_ACTIVE ? ZYG_STATE_DEGRADED : current;
    case ZYG_EV_STOP_REQUEST:
        return (current == ZYG_STATE_ACTIVE || current == ZYG_STATE_DEGRADED ||
                current == ZYG_STATE_READY)
                   ? ZYG_STATE_STOPPING : current;
    case ZYG_EV_STOP_OK:
        return current == ZYG_STATE_STOPPING ? ZYG_STATE_READY : current;
    case ZYG_EV_STOP_FAIL:
        return current == ZYG_STATE_STOPPING ? ZYG_STATE_DEGRADED : current;
    }
    return current;
}

const char *zygisk_detect_name(enum zygisk_detect_result result) {
    switch (result) {
    case ZYG_DETECT_OK: return "ok";
    case ZYG_DETECT_NONE: return "none";
    case ZYG_DETECT_DISABLED: return "disabled";
    case ZYG_DETECT_CONFLICT: return "conflict";
    case ZYG_DETECT_LEGACY_ONLY: return "legacy-only";
    case ZYG_DETECT_UNSUPPORTED: return "unsupported";
    }
    return "unknown";
}

void zygisk_ids_add(char *dst, size_t cap, const char *id) {
    if (!dst || cap == 0 || !id || !*id) return;
    if (zygisk_ids_has(dst, id)) return;
    size_t cur = strlen(dst);
    if (cur && cur + 2 < cap) {
        dst[cur++] = ',';
        dst[cur] = 0;
    }
    if (cur + strlen(id) + 1 > cap) return;
    strcpy(dst + cur, id);
}

int zygisk_ids_has(const char *list, const char *id) {
    if (!list || !id || !*id) return 0;
    size_t n = strlen(id);
    const char *p = list;
    while (*p) {
        const char *e = strchr(p, ',');
        size_t len = e ? (size_t)(e - p) : strlen(p);
        if (len == n && strncmp(p, id, n) == 0) return 1;
        if (!e) break;
        p = e + 1;
    }
    return 0;
}

static int is_nyazygisk(const struct srm_module_prop *prop) {
    if (strcasestr(prop->name, "zygisk next") || strcasestr(prop->name, "zygisknext"))
        return 0;
    if (!strcmp(prop->id, "zygisksu")) return 1;
    if (strcasestr(prop->name, "nyazygisk")) return 1;
    return 0;
}

int zygisk_provider_detect(const char *module_id, const char *module_dir,
                           struct zygisk_provider *out) {
    if (!module_dir || !out) return 0;
    memset(out, 0, sizeof(*out));
    struct srm_module_prop prop;
    if (srm_module_prop_read(module_dir, &prop) != 0) return 0;
    char p[SRM_PATH_MAX];
    char znext_bin[SRM_PATH_MAX] = {0};
    if (is_zygisk_next(&prop, module_dir, znext_bin, sizeof(znext_bin))) {
        snprintf(out->id, sizeof(out->id), "%s",
                 srm_module_id_valid(prop.id) ? prop.id : (module_id ? module_id : ""));
        if (!out->id[0]) return 0;
        snprintf(out->adapter, sizeof(out->adapter), "zygisknext");
        snprintf(out->name, sizeof(out->name), "%s", prop.name[0] ? prop.name : "Zygisk Next");
        snprintf(out->version, sizeof(out->version), "%s", prop.version);
        snprintf(out->dir, sizeof(out->dir), "%s", module_dir);
        snprintf(out->status_binary, sizeof(out->status_binary), "%s", znext_bin);
        snprintf(out->runtime_dir, sizeof(out->runtime_dir), "%s", ZYGISK_NEXT_RUNTIME_DIR);
        const char *override = getenv("SRM_ZYGISK_WORKDIR");
        if (override && override[0] == '/')
            snprintf(out->runtime_dir, sizeof(out->runtime_dir), "%s", override);
        out->supports_running_zygote = 0;
        out->supports_stop = 1;
        return 1;
    }
    if (!is_nyazygisk(&prop)) return 0;

    snprintf(p, sizeof(p), "%s/bin/zygisk-ptrace64", module_dir);
    int have_status = path_regular(p);
    char status_bin[SRM_PATH_MAX] = {0};
    if (have_status) snprintf(status_bin, sizeof(status_bin), "%s", p);
    if (!have_status) {
        snprintf(p, sizeof(p), "%s/bin/zygiskd64", module_dir);
        if (path_regular(p)) {
            have_status = 1;
            snprintf(status_bin, sizeof(status_bin), "%s", p);
        }
    }
    if (!have_status) return 0;

    snprintf(out->id, sizeof(out->id), "%s",
             srm_module_id_valid(prop.id) ? prop.id : (module_id ? module_id : ""));
    if (!out->id[0]) return 0;
    snprintf(out->adapter, sizeof(out->adapter), "nyazygisk");
    snprintf(out->name, sizeof(out->name), "%s", prop.name[0] ? prop.name : "NyaZygisk");
    snprintf(out->version, sizeof(out->version), "%s", prop.version);
    snprintf(out->dir, sizeof(out->dir), "%s", module_dir);
    snprintf(out->status_binary, sizeof(out->status_binary), "%s", status_bin);
    snprintf(out->runtime_dir, sizeof(out->runtime_dir), "%s", ZYGISK_DEFAULT_RUNTIME_DIR);
    const char *override = getenv("SRM_ZYGISK_WORKDIR");
    if (override && override[0] == '/') snprintf(out->runtime_dir, sizeof(out->runtime_dir), "%s", override);
    snprintf(p, sizeof(p), "%s/late-load.sh", module_dir);
    if (path_regular(p)) snprintf(out->late_load, sizeof(out->late_load), "%s", p);
    out->supports_running_zygote = 1;
    out->supports_stop = 1;
    return 1;
}

int zygisk_detect(const char *modules_root, struct zygisk_detection *out) {
    if (!out) return -1;
    memset(out, 0, sizeof(*out));
    out->result = ZYG_DETECT_NONE;
    if (!modules_root) {
        snprintf(out->reason, sizeof(out->reason), "module root is unavailable");
        return -1;
    }
    char ids[64][SRM_ID_MAX];
    int n = srm_module_list(modules_root, ids, 64);
    if (n < 0) n = 0;
    int first_supported = 0;
    for (int i = 0; i < n; i++) {
        char dir[SRM_PATH_MAX], flag[SRM_PATH_MAX];
        snprintf(dir, sizeof(dir), "%s/%s", modules_root, ids[i]);
        snprintf(flag, sizeof(flag), "%s/disable", dir);
        int disabled = access(flag, F_OK) == 0;
        snprintf(flag, sizeof(flag), "%s/remove", dir);
        if (access(flag, F_OK) == 0) disabled = 1;
        if (srm_module_has_zygisk(dir)) {
            if (disabled) {
                out->disabled++;
                continue;
            }
            out->providers++;
            zygisk_ids_add(out->provider_ids, sizeof(out->provider_ids), ids[i]);
            struct zygisk_provider prov;
            if (zygisk_provider_detect(ids[i], dir, &prov)) {
                out->compatible++;
                if (!first_supported) {
                    out->provider = prov;
                    first_supported = 1;
                }
            } else {
                zygisk_ids_add(out->unsupported_ids, sizeof(out->unsupported_ids), ids[i]);
            }
        } else if (!disabled && srm_module_has_zygisk_legacy(dir)) {
            out->legacy++;
            zygisk_ids_add(out->legacy_ids, sizeof(out->legacy_ids), ids[i]);
        }
    }
    if (out->providers > 1) {
        out->result = ZYG_DETECT_CONFLICT;
        snprintf(out->reason, sizeof(out->reason),
                 "more than one enabled late-load Zygisk provider: %s", out->provider_ids);
    } else if (out->providers == 1) {
        if (out->compatible == 1) {
            out->result = ZYG_DETECT_OK;
            snprintf(out->reason, sizeof(out->reason), "provider %s adapter %s",
                     out->provider.id, out->provider.adapter);
        } else {
            out->result = ZYG_DETECT_UNSUPPORTED;
            snprintf(out->reason, sizeof(out->reason),
                     "provider %s has no verified PhantomSU adapter", out->provider_ids);
            memset(&out->provider, 0, sizeof(out->provider));
        }
    } else if (out->disabled > 0) {
        out->result = ZYG_DETECT_DISABLED;
        snprintf(out->reason, sizeof(out->reason),
                 "late-load Zygisk provider is disabled or pending removal");
    } else if (out->legacy > 0) {
        out->result = ZYG_DETECT_LEGACY_ONLY;
        snprintf(out->reason, sizeof(out->reason),
                 "legacy Zygisk provider (%s) has no late-load.sh", out->legacy_ids);
    } else {
        out->result = ZYG_DETECT_NONE;
        snprintf(out->reason, sizeof(out->reason),
                 "no enabled late-load Zygisk provider installed");
    }
    return out->result == ZYG_DETECT_OK ? 1 : 0;
}

static void set_field(char *dst, size_t cap, const char *src, size_t len) {
    if (!dst || cap == 0) return;
    trim_copy(dst, cap, src, len);
}

static char *trim_inplace(char *s) {
    if (!s) return NULL;
    while (*s && isspace((unsigned char)*s)) s++;
    size_t n = strlen(s);
    while (n && isspace((unsigned char)s[n - 1])) s[--n] = 0;
    return s;
}

/* Zygisk Next per-zygote record: status,kind,pid,name,... where kind 0 is the
 * primary 64-bit zygote and 1 (or a secondary/32 name) is the 32-bit one. */
static int parse_zygote_record(const char *val, char *status, size_t scap,
                               char *kind, size_t kcap, char *pid, size_t pcap,
                               char *name, size_t ncap) {
    char buf[256];
    trim_copy(buf, sizeof(buf), val, val ? strlen(val) : 0);
    char *fields[6];
    int nf = 0;
    char *cur = buf;
    while (nf < 6) {
        fields[nf++] = cur;
        char *comma = strchr(cur, ',');
        if (!comma) break;
        *comma = 0;
        cur = comma + 1;
    }
    if (nf < 3) return -1;
    snprintf(status, scap, "%s", trim_inplace(fields[0]));
    snprintf(kind, kcap, "%s", nf > 1 ? trim_inplace(fields[1]) : "0");
    snprintf(pid, pcap, "%s", trim_inplace(fields[2]));
    snprintf(name, ncap, "%s", nf > 3 ? trim_inplace(fields[3]) : "");
    return 0;
}

static void parse_modules_csv(const char *val, struct zygisk_provider_status *out) {
    char buf[1024];
    trim_copy(buf, sizeof(buf), val, val ? strlen(val) : 0);
    char count[16] = {0};
    char *names = NULL;
    char *paren = strchr(buf, '(');
    if (paren) {
        *paren = 0;
        names = paren + 1;
        char *close = strrchr(names, ')');
        if (close) *close = 0;
        snprintf(count, sizeof(count), "%s", trim_inplace(buf));
    } else {
        char *comma = strchr(buf, ',');
        if (comma) {
            *comma = 0;
            snprintf(count, sizeof(count), "%s", trim_inplace(buf));
            names = comma + 1;
        } else {
            snprintf(count, sizeof(count), "%s", trim_inplace(buf));
        }
    }
    if (!count[0]) snprintf(count, sizeof(count), "0");
    char json[1024];
    size_t off = 0;
    json[off++] = '[';
    int cnt = 0;
    if (names) {
        char *cur = names;
        while (*cur) {
            while (*cur == ',' || isspace((unsigned char)*cur)) cur++;
            if (!*cur) break;
            char *start = cur;
            while (*cur && *cur != ',' && !isspace((unsigned char)*cur)) cur++;
            size_t len = (size_t)(cur - start);
            if (len == 0 || off + len + 32 >= sizeof(json)) continue;
            int wn = snprintf(json + off, sizeof(json) - off, "%s{\"name\":\"%.*s\"}",
                              cnt ? "," : "", (int)len, start);
            if (wn < 0 || (size_t)wn >= sizeof(json) - off) break;
            off += (size_t)wn;
            cnt++;
        }
    }
    snprintf(json + off, sizeof(json) - off, "]");
    snprintf(out->modules_count, sizeof(out->modules_count), "%s", count);
    snprintf(out->modules_list, sizeof(out->modules_list), "%s", json);
}

int zygisk_status_parse(const char *text, struct zygisk_provider_status *out) {
    if (!out) return -1;
    memset(out, 0, sizeof(*out));
    if (!text) return -1;
    int seen = 0;
    int znext_inject_seen = 0, znext_inject_on = 0, znext_err = 0, znext_modules64 = 0;
    char line[2048];
    const char *p = text;
    while (*p) {
        const char *eol = strchr(p, '\n');
        size_t len = eol ? (size_t)(eol - p) : strlen(p);
        if (len >= sizeof(line)) len = sizeof(line) - 1;
        memcpy(line, p, len);
        line[len] = 0;
        size_t ll = strlen(line);
        while (ll && (line[ll - 1] == '\r' || line[ll - 1] == ' ' || line[ll - 1] == '\t'))
            line[--ll] = 0;
        const char *s = line;
        while (*s == ' ' || *s == '\t') s++;
        if (*s && *s != '#' && strncmp(s, "---", 3) != 0) {
            const char *sep = NULL;
            for (const char *c = s; *c && !isspace((unsigned char)*c); c++) {
                if (*c == '=' || *c == ':') { sep = c; break; }
            }
            if (sep && sep > s) {
                char key[64];
                size_t klen = (size_t)(sep - s);
                while (klen && isspace((unsigned char)s[klen - 1])) klen--;
                if (klen > 0 && klen < sizeof(key)) {
                    memcpy(key, s, klen);
                    key[klen] = 0;
                    int valid = 1;
                    for (size_t i = 0; i < klen; i++)
                        if (!(isalnum((unsigned char)key[i]) || key[i] == '_')) valid = 0;
                    const char *val = sep + 1;
                    if (valid) {
                        int known = 1;
                        if (!strcmp(key, "provider_bin")) set_field(out->provider_bin, sizeof(out->provider_bin), val, strlen(val));
                        else if (!strcmp(key, "monitor_socket")) set_field(out->monitor_socket, sizeof(out->monitor_socket), val, strlen(val));
                        else if (!strcmp(key, "init_tracer_pid")) set_field(out->init_tracer_pid, sizeof(out->init_tracer_pid), val, strlen(val));
                        else if (!strcmp(key, "version") || !strcmp(key, "version_local")) {
                            char vbuf[SRM_PKG_MAX];
                            trim_copy(vbuf, sizeof(vbuf), val, strlen(val));
                            if (vbuf[0]) snprintf(out->version, sizeof(out->version), "%s", vbuf);
                        }
                        else if (!strcmp(key, "description")) set_field(out->description, sizeof(out->description), val, strlen(val));
                        else if (!strcmp(key, "err")) {
                            char ebuf[SRM_PKG_MAX * 2];
                            trim_copy(ebuf, sizeof(ebuf), val, strlen(val));
                            if (!out->description[0] && ebuf[0])
                                snprintf(out->description, sizeof(out->description), "%s", ebuf);
                            znext_err = 1;
                        }
                        else if (!strcmp(key, "monitor_status")) set_field(out->monitor_status, sizeof(out->monitor_status), val, strlen(val));
                        else if (!strcmp(key, "zygote_64_status") || !strcmp(key, "zygote64_status"))
                            set_field(out->zygote_64_status, sizeof(out->zygote_64_status), val, strlen(val));
                        else if (!strcmp(key, "zygote_32_status"))
                            set_field(out->zygote_32_status, sizeof(out->zygote_32_status), val, strlen(val));
                        else if (!strcmp(key, "daemon_64_status") || !strcmp(key, "daemon64_status"))
                            set_field(out->daemon_64_status, sizeof(out->daemon_64_status), val, strlen(val));
                        else if (!strcmp(key, "daemon_32_status"))
                            set_field(out->daemon_32_status, sizeof(out->daemon_32_status), val, strlen(val));
                        else if (!strcmp(key, "root_implementation") || !strcmp(key, "root_status"))
                            set_field(out->root_implementation, sizeof(out->root_implementation), val, strlen(val));
                        else if (!strcmp(key, "modules_count")) set_field(out->modules_count, sizeof(out->modules_count), val, strlen(val));
                        else if (!strcmp(key, "modules_list")) set_field(out->modules_list, sizeof(out->modules_list), val, strlen(val));
                        else if (!strcmp(key, "modules64") || !strcmp(key, "modules32")) {
                            if (!strcmp(key, "modules64") || !znext_modules64) {
                                parse_modules_csv(val, out);
                                if (!strcmp(key, "modules64")) znext_modules64 = 1;
                            }
                        }
                        else if (!strcmp(key, "inject_state")) {
                            char ibuf[32];
                            trim_copy(ibuf, sizeof(ibuf), val, strlen(val));
                            znext_inject_seen = 1;
                            znext_inject_on = !strcmp(ibuf, "1");
                            if (!out->monitor_socket[0]) snprintf(out->monitor_socket, sizeof(out->monitor_socket), "alive");
                            if (!out->monitor_status[0]) snprintf(out->monitor_status, sizeof(out->monitor_status), "daemon");
                            const char *daemon_state = znext_inject_on ? "running" : "stopped";
                            snprintf(out->daemon_64_status, sizeof(out->daemon_64_status), "%s", daemon_state);
                            snprintf(out->daemon_32_status, sizeof(out->daemon_32_status), "%s", daemon_state);
                        }
                        else if (!strncmp(key, "zygote_state_", 13)) {
                            char rs[32], kind[32], pid[32], name[64];
                            if (parse_zygote_record(val, rs, sizeof(rs), kind, sizeof(kind),
                                                    pid, sizeof(pid), name, sizeof(name)) == 0) {
                                int secondary = !strcmp(kind, "1") ||
                                                strcasestr(name, "secondary") != NULL ||
                                                strcasestr(name, "zygote32") != NULL ||
                                                strstr(name, "32") != NULL;
                                if (!strcmp(rs, "1")) {
                                    if (secondary) {
                                        if (strcasecmp(out->zygote_32_status, "injected") != 0) {
                                            snprintf(out->zygote_32_status, sizeof(out->zygote_32_status), "injected");
                                            snprintf(out->zygote32_pid, sizeof(out->zygote32_pid), "%s", pid);
                                        }
                                    } else if (strcasecmp(out->zygote_64_status, "injected") != 0) {
                                        snprintf(out->zygote_64_status, sizeof(out->zygote_64_status), "injected");
                                        snprintf(out->zygote64_pid, sizeof(out->zygote64_pid), "%s", pid);
                                    } else if (strcasecmp(out->zygote_32_status, "injected") != 0) {
                                        snprintf(out->zygote_32_status, sizeof(out->zygote_32_status), "injected");
                                        snprintf(out->zygote32_pid, sizeof(out->zygote32_pid), "%s", pid);
                                    }
                                } else if (!out->zygote_64_status[0]) {
                                    snprintf(out->zygote_64_status, sizeof(out->zygote_64_status), "failed");
                                    snprintf(out->zygote64_pid, sizeof(out->zygote64_pid), "%s", pid);
                                }
                            }
                        }
                        else if (!strcmp(key, "zygote_states")) {
                            /* count line; per-zygote records carry the confirmed state */
                        }
                        else if (!strcmp(key, "init_agent")) set_field(out->init_agent, sizeof(out->init_agent), val, strlen(val));
                        else if (!strcmp(key, "zygote64_pid") || !strcmp(key, "zygote64")) {
                            if (!(strcasecmp(out->zygote_64_status, "injected") == 0 && out->zygote64_pid[0]))
                                set_field(out->zygote64_pid, sizeof(out->zygote64_pid), val, strlen(val));
                        }
                        else if (!strcmp(key, "zygote32_pid") || !strcmp(key, "zygote32") ||
                                 !strcmp(key, "zygote_pid")) {
                            if (!(strcasecmp(out->zygote_32_status, "injected") == 0 && out->zygote32_pid[0]))
                                set_field(out->zygote32_pid, sizeof(out->zygote32_pid), val, strlen(val));
                        }
                        else if (!strcmp(key, "device_kernel")) set_field(out->device_kernel, sizeof(out->device_kernel), val, strlen(val));
                        else known = 0;
                        if (known) seen = 1;
                    }
                }
            }
        }
        if (!eol) break;
        p = eol + 1;
    }
    if (znext_err && !znext_inject_seen) {
        /* Daemon absent: do not trust stale monitor/zygote fields. */
        out->monitor_socket[0] = 0;
        out->monitor_status[0] = 0;
        out->daemon_64_status[0] = 0;
        out->daemon_32_status[0] = 0;
    }
    if (seen) out->parsed = 1;
    /* zygote pids may carry a space-separated list: keep the first number. */
    char *sp = strpbrk(out->zygote64_pid, " \t");
    if (sp) *sp = 0;
    sp = strpbrk(out->zygote32_pid, " \t");
    if (sp) *sp = 0;
    return 0;
}

static int equals_any(const char *v, const char *a, const char *b, const char *c) {
    if (!v || !*v) return 0;
    return (a && !strcasecmp(v, a)) || (b && !strcasecmp(v, b)) || (c && !strcasecmp(v, c));
}

int zygisk_monitor_alive(const struct zygisk_provider_status *st) {
    if (!st) return 0;
    if (!strcasecmp(st->monitor_socket, "alive")) return 1;
    /* An explicit dead/missing socket means no monitor, even if the provider
     * left stale monitor_status/zygote status text in its runtime files. */
    if (st->monitor_socket[0] && strcasecmp(st->monitor_socket, "unknown")) return 0;
    return equals_any(st->monitor_status, "tracing", "bridge", "agent");
}

int zygisk_daemon_alive(const struct zygisk_provider_status *st) {
    if (!st) return 0;
    return equals_any(st->daemon_64_status, "running", "alive", NULL);
}

static int injected_with(const struct zygisk_provider_status *st, int selinux_effective,
                         const char *zygote_status, const char *zygote_pid,
                         const char *daemon_status) {
    if (!st || !st->parsed || !selinux_effective) return 0;
    if (!zygisk_monitor_alive(st) || !equals_any(daemon_status, "running", "alive", NULL)) return 0;
    if (strcasecmp(zygote_status, "injected") != 0) return 0;
    char *end = NULL;
    long pid = strtol(zygote_pid, &end, 10);
    if (!end || end == zygote_pid || pid <= 1) return 0;
    return 1;
}

int zygisk_status_running(const struct zygisk_provider_status *st) {
    return zygisk_monitor_alive(st) && zygisk_daemon_alive(st);
}

int zygisk_status_injected(const struct zygisk_provider_status *st, int selinux_effective) {
    if (!st) return 0;
    return injected_with(st, selinux_effective, st->zygote_64_status, st->zygote64_pid,
                         st->daemon_64_status);
}

int zygisk_status_injected32(const struct zygisk_provider_status *st, int selinux_effective) {
    if (!st) return 0;
    return injected_with(st, selinux_effective, st->zygote_32_status, st->zygote32_pid,
                         st->daemon_32_status);
}

static int write_atomic(const char *path, const char *text, size_t len, mode_t mode) {
    char tmp[SRM_PATH_MAX + 8];
    snprintf(tmp, sizeof(tmp), "%s.tmp", path);
    int fd = open(tmp, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, mode);
    if (fd < 0) return -1;
    size_t off = 0;
    while (off < len) {
        ssize_t w = write(fd, text + off, len - off);
        if (w <= 0) {
            int e = errno;
            close(fd);
            unlink(tmp);
            errno = e;
            return -1;
        }
        off += (size_t)w;
    }
    if (close(fd) != 0) {
        unlink(tmp);
        return -1;
    }
    (void)chmod(tmp, mode);
    if (rename(tmp, path) != 0) {
        int e = errno;
        unlink(tmp);
        errno = e;
        return -1;
    }
    return 0;
}

int zygisk_state_load(const char *path, struct zygisk_state_file *out) {
    if (!path || !out) return -1;
    memset(out, 0, sizeof(*out));
    out->state = ZYG_STATE_UNAVAILABLE;
    FILE *f = fopen(path, "re");
    if (!f) return -1;
    char line[512];
    while (fgets(line, sizeof(line), f)) {
        size_t n = strlen(line);
        while (n && (line[n - 1] == '\n' || line[n - 1] == '\r')) line[--n] = 0;
        char *eq = strchr(line, '=');
        if (!eq) continue;
        *eq = 0;
        const char *k = line, *v = eq + 1;
        if (!strcmp(k, "phase")) out->state = zygisk_state_parse(v);
        else if (!strcmp(k, "provider")) snprintf(out->provider, sizeof(out->provider), "%s", v);
        else if (!strcmp(k, "zygote64_pid")) snprintf(out->zygote64_pid, sizeof(out->zygote64_pid), "%s", v);
        else if (!strcmp(k, "last_transaction")) snprintf(out->last_transaction, sizeof(out->last_transaction), "%s", v);
        else if (!strcmp(k, "detail")) snprintf(out->detail, sizeof(out->detail), "%s", v);
        else if (!strcmp(k, "boot_id")) snprintf(out->boot_id, sizeof(out->boot_id), "%s", v);
        else if (!strcmp(k, "updated")) out->updated = (time_t)strtoll(v, NULL, 10);
    }
    fclose(f);
    return 0;
}

int zygisk_state_save(const char *path, const struct zygisk_state_file *in) {
    if (!path || !in) return -1;
    char body[2048];
    int n = snprintf(body, sizeof(body),
                     "phase=%s\nprovider=%s\nzygote64_pid=%s\nlast_transaction=%s\n"
                     "detail=%s\nboot_id=%s\nupdated=%lld\n",
                     zygisk_state_name(in->state), in->provider, in->zygote64_pid,
                     in->last_transaction, in->detail, in->boot_id,
                     (long long)(in->updated ? in->updated : time(NULL)));
    if (n < 0 || (size_t)n >= sizeof(body)) return -1;
    return write_atomic(path, body, (size_t)n, 0644);
}

static void sort_packages(struct zygisk_umount_policy *p) {
    for (int i = 0; i < p->count; i++) {
        for (int j = i + 1; j < p->count; j++) {
            if (strcmp(p->pkgs[i], p->pkgs[j]) > 0) {
                char tmp[SRM_PKG_MAX];
                snprintf(tmp, sizeof(tmp), "%s", p->pkgs[i]);
                snprintf(p->pkgs[i], sizeof(p->pkgs[i]), "%s", p->pkgs[j]);
                snprintf(p->pkgs[j], sizeof(p->pkgs[j]), "%s", tmp);
            }
        }
    }
}

int zygisk_umount_enabled(const struct zygisk_umount_policy *p, const char *pkg) {
    if (!p || !pkg || !*pkg) return 0;
    for (int i = 0; i < p->count; i++)
        if (!strcmp(p->pkgs[i], pkg)) return 1;
    return 0;
}

int zygisk_umount_load(const char *path, struct zygisk_umount_policy *out) {
    if (!out) return -1;
    memset(out, 0, sizeof(*out));
    if (!path) return -1;
    FILE *f = fopen(path, "re");
    if (!f) return errno == ENOENT ? 0 : -1;
    char line[512];
    while (fgets(line, sizeof(line), f)) {
        char *save = NULL;
        char *kind = strtok_r(line, " \t\r\n", &save);
        if (!kind || kind[0] == '#') continue;
        if (strcmp(kind, "pkg") != 0) continue;
        char *pkg = strtok_r(NULL, " \t\r\n", &save);
        char *mode = strtok_r(NULL, " \t\r\n", &save);
        if (!pkg || !srm_package_valid(pkg)) continue;
        int on = mode && !strcasecmp(mode, "on");
        if (!on) continue;
        if (zygisk_umount_enabled(out, pkg)) continue;
        if (out->count >= ZYGISK_MAX_PACKAGES) break;
        snprintf(out->pkgs[out->count++], SRM_PKG_MAX, "%s", pkg);
    }
    fclose(f);
    sort_packages(out);
    return 0;
}

int zygisk_umount_set(const char *path, const char *pkg, int enabled,
                      char *err, size_t errlen) {
    if (!path || !pkg || !srm_package_valid(pkg)) {
        set_err(err, errlen, "invalid package name");
        return -1;
    }
    struct zygisk_umount_policy p;
    if (zygisk_umount_load(path, &p) != 0) {
        set_err(err, errlen, "cannot read per-app unmount policy");
        return -1;
    }
    int found = -1;
    for (int i = 0; i < p.count; i++) if (!strcmp(p.pkgs[i], pkg)) { found = i; break; }
    if (enabled && found < 0) {
        if (p.count >= ZYGISK_MAX_PACKAGES) {
            set_err(err, errlen, "per-app unmount list is full");
            return -1;
        }
        snprintf(p.pkgs[p.count++], SRM_PKG_MAX, "%s", pkg);
    } else if (!enabled && found >= 0) {
        for (int i = found; i + 1 < p.count; i++)
            memcpy(p.pkgs[i], p.pkgs[i + 1], SRM_PKG_MAX);
        p.count--;
    }
    sort_packages(&p);
    char body[ZYGISK_MAX_PACKAGES * (SRM_PKG_MAX + 8) + 128];
    int n = snprintf(body, sizeof(body),
                     "# PhantomSU per-app module unmount policy\n"
                     "# consumed by libexecshim UID_SHOULD_UMOUNT and NyaZygisk\n");
    for (int i = 0; i < p.count; i++) {
        int m = snprintf(body + n, sizeof(body) - (size_t)n, "pkg %s on\n", p.pkgs[i]);
        if (m < 0 || (size_t)n + (size_t)m >= sizeof(body)) {
            set_err(err, errlen, "per-app unmount policy too large");
            return -1;
        }
        n += m;
    }
    if (write_atomic(path, body, (size_t)n, 0644) != 0) {
        snprintf(err, errlen, "write failed: %s", strerror(errno));
        return -1;
    }
    return 0;
}

int zygisk_umount_should_umount(const struct zygisk_umount_policy *p,
                                const char *packages_list_text, uid_t uid) {
    if (!p || !packages_list_text || uid < 10000 || uid > 19999) return 0;
    int matched = 0;
    const char *line = packages_list_text;
    while (line && *line) {
        const char *eol = strchr(line, '\n');
        size_t len = eol ? (size_t)(eol - line) : strlen(line);
        char buf[512];
        if (len >= sizeof(buf)) len = sizeof(buf) - 1;
        memcpy(buf, line, len);
        buf[len] = 0;
        char *save = NULL;
        char *name = strtok_r(buf, " \t\r", &save);
        char *uls = strtok_r(NULL, " \t\r\n", &save);
        if (name && uls) {
            unsigned long u = strtoul(uls, NULL, 10);
            if ((uid_t)u == uid) {
                matched++;
                if (!zygisk_umount_enabled(p, name)) return 0;
            }
        }
        line = eol ? eol + 1 : NULL;
    }
    return matched > 0 ? 1 : 0;
}

int zygisk_umount_list(const struct zygisk_umount_policy *p, char *csv, size_t cap) {
    if (!csv || cap == 0) return -1;
    csv[0] = 0;
    if (!p) return 0;
    size_t off = 0;
    for (int i = 0; i < p->count; i++) {
        int n = snprintf(csv + off, cap - off, "%s%s", i ? "," : "", p->pkgs[i]);
        if (n < 0 || off + (size_t)n >= cap) break;
        off += (size_t)n;
    }
    return p->count;
}

int zygisk_url_encode(const char *in, char *out, size_t cap) {
    static const char hex[] = "0123456789ABCDEF";
    if (!out || cap == 0) return -1;
    size_t o = 0;
    if (!in) { out[0] = 0; return 0; }
    for (const unsigned char *p = (const unsigned char *)in; *p; p++) {
        if (isalnum(*p) || *p == '-' || *p == '_' || *p == '.' || *p == '~') {
            if (o + 1 >= cap) break;
            out[o++] = (char)*p;
        } else {
            if (o + 3 >= cap) break;
            out[o++] = '%';
            out[o++] = hex[*p >> 4];
            out[o++] = hex[*p & 15];
        }
    }
    out[o] = 0;
    return 0;
}

static int hexval(int c) {
    if (c >= '0' && c <= '9') return c - '0';
    if (c >= 'a' && c <= 'f') return c - 'a' + 10;
    if (c >= 'A' && c <= 'F') return c - 'A' + 10;
    return -1;
}

int zygisk_url_decode(const char *in, char *out, size_t cap) {
    if (!out || cap == 0) return -1;
    size_t o = 0;
    if (!in) { out[0] = 0; return 0; }
    for (const char *p = in; *p && o + 1 < cap; p++) {
        if (*p == '%' && p[1] && p[2]) {
            int hi = hexval((unsigned char)p[1]), lo = hexval((unsigned char)p[2]);
            if (hi >= 0 && lo >= 0) {
                out[o++] = (char)((hi << 4) | lo);
                p += 2;
                continue;
            }
        }
        out[o++] = *p;
    }
    out[o] = 0;
    return 0;
}

static void json_module_names(const char *json, char *out, size_t cap) {
    out[0] = 0;
    if (!json) return;
    const char *p = json;
    while ((p = strstr(p, "\"name\"")) != NULL) {
        p += 6;
        while (*p == ' ' || *p == '\t') p++;
        if (*p != ':') continue;
        p++;
        while (*p == ' ' || *p == '\t') p++;
        if (*p != '"') continue;
        p++;
        char name[SRM_PKG_MAX];
        size_t n = 0;
        while (*p && *p != '"' && n + 2 < sizeof(name)) {
            if (*p == '\\' && p[1]) {
                p++;
                name[n++] = *p++;
            } else {
                name[n++] = *p++;
            }
        }
        name[n] = 0;
        if (n > 0) zygisk_ids_add(out, cap, name);
        if (*p == '"') p++;
    }
}

static void status_value(char *dst, size_t cap, const char *v) {
    snprintf(dst, cap, "%s", (v && *v) ? v : "-");
}

int zygisk_format_status(char *out, size_t cap,
                         const struct zygisk_detection *det,
                         const struct zygisk_provider_status *st,
                         const char *phase, const char *state_name,
                         const char *detail, int selinux_effective,
                         const char *selinux_mode, int root_exec, int probe_ok,
                         const char *umount_csv) {
    if (!out || cap == 0) return -1;
    static const struct zygisk_provider_status empty_status;
    if (!st) st = &empty_status;
    int have = st->parsed ? 1 : 0;
    int monitor = have && zygisk_monitor_alive(st);
    int daemon = have && zygisk_daemon_alive(st);
    int injected = zygisk_status_injected(st, selinux_effective);
    int injected32 = zygisk_status_injected32(st, selinux_effective);
    char enc_provider[SRM_ID_MAX], enc_adapter[SRM_PATH_MAX], enc_name[SRM_PKG_MAX * 2];
    char enc_version[SRM_PKG_MAX * 2], enc_modules[2048], enc_names[2048], enc_detail[1024];
    char enc_legacy[ZYGISK_LIST_MAX * 3], enc_unsupported[ZYGISK_LIST_MAX * 3];
    char enc_bin[SRM_PATH_MAX], enc_mode[64], enc_umount[1024], enc_root[256];
    zygisk_url_encode(det ? det->provider.id : "", enc_provider, sizeof(enc_provider));
    zygisk_url_encode(det ? det->provider.adapter : "", enc_adapter, sizeof(enc_adapter));
    zygisk_url_encode(det ? det->provider.name : "", enc_name, sizeof(enc_name));
    zygisk_url_encode(det ? det->provider.version : "", enc_version, sizeof(enc_version));
    char raw_names[1024];
    json_module_names(st->modules_list, raw_names, sizeof(raw_names));
    zygisk_url_encode(st->modules_list, enc_modules, sizeof(enc_modules));
    zygisk_url_encode(raw_names, enc_names, sizeof(enc_names));
    zygisk_url_encode(detail ? detail : "", enc_detail, sizeof(enc_detail));
    zygisk_url_encode(det ? det->legacy_ids : "", enc_legacy, sizeof(enc_legacy));
    zygisk_url_encode(det ? det->unsupported_ids : "", enc_unsupported, sizeof(enc_unsupported));
    zygisk_url_encode(st->provider_bin, enc_bin, sizeof(enc_bin));
    zygisk_url_encode(selinux_mode ? selinux_mode : "unavailable", enc_mode, sizeof(enc_mode));
    zygisk_url_encode(umount_csv ? umount_csv : "", enc_umount, sizeof(enc_umount));
    zygisk_url_encode(st->root_implementation, enc_root, sizeof(enc_root));

    char msock[40], mstat[72], z64[40], d64[40], z32[40], d32[40], zpid[40], z32pid[40], itpid[40];
    char init_agent[24], modcount[24];
    status_value(msock, sizeof(msock), st->monitor_socket);
    status_value(mstat, sizeof(mstat), st->monitor_status);
    status_value(z64, sizeof(z64), st->zygote_64_status);
    status_value(d64, sizeof(d64), st->daemon_64_status);
    status_value(z32, sizeof(z32), st->zygote_32_status);
    status_value(d32, sizeof(d32), st->daemon_32_status);
    status_value(zpid, sizeof(zpid), st->zygote64_pid);
    status_value(z32pid, sizeof(z32pid), st->zygote32_pid);
    status_value(itpid, sizeof(itpid), st->init_tracer_pid);
    status_value(init_agent, sizeof(init_agent), st->init_agent);
    status_value(modcount, sizeof(modcount), st->modules_count);

    int n = snprintf(out, cap,
        "phase=%s state=%s provider=%s adapter=%s provider_name=%s provider_version=%s "
        "providers=%d compatible=%d legacy=%s unsupported=%s conflict=%d disabled=%d "
        "selinux_effective=%s selinux_mode=%s monitor_alive=%d daemon_alive=%d running=%d "
        "injected=%d monitor_socket=%s monitor_status=%s zygote64_status=%s "
        "daemon64_status=%s zygote32_status=%s daemon32_status=%s "
        "zygote32_injected=%d "
        "zygote64_pid=%s zygote32_pid=%s init_tracer_pid=%s "
        "init_agent=%s root_implementation=%s modules_count=%s modules_list=%s "
        "module_names=%s provider_bin=%s root_exec=%d probe_ok=%d legacy_ids=%s "
        "unsupported_ids=%s umount=%s detail=%s",
        phase ? phase : "unsupported", state_name ? state_name : "UNAVAILABLE",
        enc_provider, enc_adapter, enc_name, enc_version,
        det ? det->providers : 0, det ? det->compatible : 0, enc_legacy, enc_unsupported,
        det && det->result == ZYG_DETECT_CONFLICT ? 1 : 0, det ? det->disabled : 0,
        selinux_effective ? "permissive" : "enforcing", enc_mode,
        monitor, daemon, monitor && daemon, injected,
        msock, mstat, z64, d64, z32, d32, injected32,
        zpid, z32pid, itpid, init_agent, enc_root[0] ? enc_root : "-", modcount,
        enc_modules, enc_names, enc_bin, root_exec ? 1 : 0, probe_ok ? 1 : 0,
        enc_legacy, enc_unsupported, enc_umount, enc_detail);
    if (n < 0 || (size_t)n >= cap) {
        if (cap) out[0] = 0;
        return -1;
    }
    return 0;
}
