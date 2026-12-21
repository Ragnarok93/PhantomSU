/* Host unit tests for the Zygisk provider adapter and supervision state. */
#include "zygisk.h"
#include "srm.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

static int failures;
static int checks;

#define CHECK(cond, what) do { \
    checks++; \
    if (!(cond)) { failures++; printf("FAIL %s:%d %s\n", __FILE__, __LINE__, what); } \
} while (0)

static void write_text(const char *path, const char *text) {
    FILE *f = fopen(path, "we");
    if (f) { fputs(text, f); fclose(f); }
}

static void mkdir_p(const char *path) {
    char cmd[1024];
    snprintf(cmd, sizeof(cmd), "mkdir -p '%s'", path);
    if (system(cmd) != 0) { /* fixture setup is best effort */ }
}

static void make_provider(const char *root, const char *id, const char *name,
                          int late_load, int ptrace_bin, int legacy_bin, int disabled) {
    char dir[512], path[768], cmd[1200];
    snprintf(dir, sizeof(dir), "%s/%s", root, id);
    mkdir_p(dir);
    snprintf(path, sizeof(path), "%s/module.prop", dir);
    char prop[512];
    snprintf(prop, sizeof(prop), "id=%s\nname=%s\nversion=v2.7\nversionCode=207\n", id, name);
    write_text(path, prop);
    if (late_load) {
        snprintf(path, sizeof(path), "%s/late-load.sh", dir);
        write_text(path, "#!/system/bin/sh\nexec \"${0%/*}/bin/zygisk-ptrace64\" stage late-load \"$@\"\n");
    } else {
        snprintf(path, sizeof(path), "%s/post-fs-data.sh", dir);
        write_text(path, "#!/system/bin/sh\necho legacy\n");
    }
    if (ptrace_bin) {
        snprintf(cmd, sizeof(cmd), "mkdir -p '%s/bin' && printf '#!/bin/sh\\n' > '%s/bin/zygisk-ptrace64' && chmod 755 '%s/bin/zygisk-ptrace64'", dir, dir, dir);
        if (system(cmd) != 0) { /* best effort */ }
    }
    if (legacy_bin) {
        snprintf(cmd, sizeof(cmd), "mkdir -p '%s/lib64' && : > '%s/lib64/libzygisk.so'", dir, dir);
        if (system(cmd) != 0) { /* best effort */ }
    }
    if (disabled) {
        snprintf(path, sizeof(path), "%s/disable", dir);
        write_text(path, "");
    }
}

static void make_znext_provider(const char *root, const char *id, const char *name) {
    char dir[512], path[768], cmd[1400];
    snprintf(dir, sizeof(dir), "%s/%s", root, id);
    mkdir_p(dir);
    snprintf(path, sizeof(path), "%s/module.prop", dir);
    char prop[512];
    snprintf(prop, sizeof(prop), "id=%s\nname=%s\nversion=1.5.3-880-22a1bf5-release\nversionCode=880\n", id, name);
    write_text(path, prop);
    snprintf(path, sizeof(path), "%s/post-fs-data.sh", dir);
    write_text(path, "#!/system/bin/sh\nexec \"${0%/*}/bin/zygiskd\" daemon\n");
    snprintf(path, sizeof(path), "%s/machikado", dir);
    write_text(path, "./bin/zygiskd\n");
    snprintf(cmd, sizeof(cmd), "mkdir -p '%s/bin' && printf '#!/bin/sh\\n' > '%s/bin/zygiskd64' && chmod 755 '%s/bin/zygiskd64'", dir, dir, dir);
    if (system(cmd) != 0) { /* best effort */ }
}

static void test_state_machine(void) {
    CHECK(!strcmp(zygisk_state_name(ZYG_STATE_UNAVAILABLE), "UNAVAILABLE"), "name UNAVAILABLE");
    CHECK(zygisk_state_parse("active") == ZYG_STATE_ACTIVE, "parse active");
    CHECK(zygisk_state_parse("bogus") == ZYG_STATE_UNAVAILABLE, "parse unknown");
    CHECK(zygisk_state_next(ZYG_STATE_UNAVAILABLE, ZYG_EV_DETECTED) == ZYG_STATE_READY,
          "UNAVAILABLE -> READY");
    CHECK(zygisk_state_next(ZYG_STATE_READY, ZYG_EV_START_REQUEST) == ZYG_STATE_STARTING,
          "READY -> STARTING");
    CHECK(zygisk_state_next(ZYG_STATE_STARTING, ZYG_EV_START_OK) == ZYG_STATE_ACTIVE,
          "STARTING -> ACTIVE");
    CHECK(zygisk_state_next(ZYG_STATE_STARTING, ZYG_EV_START_FAIL) == ZYG_STATE_READY,
          "STARTING -> READY on fail");
    CHECK(zygisk_state_next(ZYG_STATE_ACTIVE, ZYG_EV_HEALTH_FAIL) == ZYG_STATE_DEGRADED,
          "ACTIVE -> DEGRADED on health fail");
    CHECK(zygisk_state_next(ZYG_STATE_ACTIVE, ZYG_EV_ROOT_LOST) == ZYG_STATE_DEGRADED,
          "ACTIVE -> DEGRADED on root loss");
    CHECK(zygisk_state_next(ZYG_STATE_DEGRADED, ZYG_EV_HEALTH_OK) == ZYG_STATE_ACTIVE,
          "DEGRADED -> ACTIVE on recovery");
    CHECK(zygisk_state_next(ZYG_STATE_ACTIVE, ZYG_EV_STOP_REQUEST) == ZYG_STATE_STOPPING,
          "ACTIVE -> STOPPING");
    CHECK(zygisk_state_next(ZYG_STATE_STOPPING, ZYG_EV_STOP_OK) == ZYG_STATE_READY,
          "STOPPING -> READY");
    CHECK(zygisk_state_next(ZYG_STATE_STOPPING, ZYG_EV_STOP_FAIL) == ZYG_STATE_DEGRADED,
          "STOPPING -> DEGRADED on fail");
    CHECK(zygisk_state_next(ZYG_STATE_READY, ZYG_EV_PROVIDER_GONE) == ZYG_STATE_UNAVAILABLE,
          "READY -> UNAVAILABLE when provider gone");
    /* Unhandled events keep the current state. */
    CHECK(zygisk_state_next(ZYG_STATE_UNAVAILABLE, ZYG_EV_START_REQUEST) == ZYG_STATE_UNAVAILABLE,
          "no start from UNAVAILABLE");
    CHECK(zygisk_state_next(ZYG_STATE_ACTIVE, ZYG_EV_START_OK) == ZYG_STATE_ACTIVE,
          "stray START_OK ignored");
}

static void test_detection(void) {
    char root[256], cmd[512];
    snprintf(root, sizeof(root), "/tmp/srm-zyg-test-%d", (int)getpid());
    snprintf(cmd, sizeof(cmd), "rm -rf '%s' && mkdir -p '%s'", root, root);
    if (system(cmd) != 0) { CHECK(0, "fixture setup"); return; }

    struct zygisk_detection det;
    CHECK(zygisk_detect(root, &det) == 0 && det.result == ZYG_DETECT_NONE, "none detected");
    CHECK(det.providers == 0 && det.legacy == 0, "none counts");

    make_provider(root, "zygisksu", "NyaZygisk", 1, 1, 0, 0);
    CHECK(zygisk_detect(root, &det) == 1, "NyaZygisk accepted");
    CHECK(det.result == ZYG_DETECT_OK, "result OK");
    CHECK(!strcmp(det.provider.id, "zygisksu"), "provider id");
    CHECK(!strcmp(det.provider.adapter, "nyazygisk"), "adapter name");
    CHECK(strstr(det.provider.status_binary, "zygisk-ptrace64") != NULL, "status binary");
    CHECK(det.provider.supports_running_zygote == 1, "supports running zygote");
    CHECK(det.provider.supports_stop == 1, "supports stop");

    /* Disabled late-load provider is reported as DISABLED, not conflict. */
    char dis[512];
    snprintf(dis, sizeof(dis), "%s/zygisksu/disable", root);
    write_text(dis, "");
    CHECK(zygisk_detect(root, &det) == 0 && det.result == ZYG_DETECT_DISABLED,
          "disabled detected");
    CHECK(det.disabled == 1 && det.providers == 0, "disabled counts");
    unlink(dis);

    /* Second enabled provider => conflict. */
    make_provider(root, "othernyaz", "NyaZygisk Fork", 1, 1, 0, 0);
    CHECK(zygisk_detect(root, &det) == 0 && det.result == ZYG_DETECT_CONFLICT,
          "conflict detected");
    CHECK(det.providers == 2, "conflict count");
    CHECK(zygisk_ids_has(det.provider_ids, "zygisksu") &&
          zygisk_ids_has(det.provider_ids, "othernyaz"), "conflict ids");
    CHECK(!strcmp(zygisk_detect_name(ZYG_DETECT_CONFLICT), "conflict"), "conflict name");

    /* One disabled + one enabled is not a conflict. */
    char dis2[512];
    snprintf(dis2, sizeof(dis2), "%s/othernyaz/disable", root);
    write_text(dis2, "");
    CHECK(zygisk_detect(root, &det) == 1 && det.result == ZYG_DETECT_OK,
          "disabled sibling does not conflict");
    unlink(dis2);
    snprintf(cmd, sizeof(cmd), "rm -rf '%s/othernyaz'", root);
    if (system(cmd) != 0) { /* cleanup */ }

    /* Enabled late-load provider without a verified adapter => unsupported. */
    make_provider(root, "zygisknext", "Zygisk Next", 1, 0, 1, 0);
    snprintf(cmd, sizeof(cmd), "rm -rf '%s/zygisksu'", root);
    if (system(cmd) != 0) { /* cleanup */ }
    CHECK(zygisk_detect(root, &det) == 0 && det.result == ZYG_DETECT_UNSUPPORTED,
          "unsupported provider detected");
    CHECK(zygisk_ids_has(det.unsupported_ids, "zygisknext"), "unsupported id listed");
    snprintf(cmd, sizeof(cmd), "rm -rf '%s/zygisknext'", root);
    if (system(cmd) != 0) { /* cleanup */ }

    /* Zygisk Next: supported adapter, no late-load.sh. */
    make_znext_provider(root, "zygisksu", "Zygisk Next");
    CHECK(zygisk_detect(root, &det) == 1 && det.result == ZYG_DETECT_OK,
          "Zygisk Next accepted");
    CHECK(!strcmp(det.provider.id, "zygisksu"), "znext provider id");
    CHECK(!strcmp(det.provider.adapter, "zygisknext"), "znext adapter");
    CHECK(strstr(det.provider.status_binary, "/bin/zygiskd64") != NULL, "znext status binary");
    CHECK(!strcmp(det.provider.runtime_dir, "/data/adb/zygisksu"), "znext runtime dir");
    CHECK(det.provider.supports_running_zygote == 0, "znext needs zygote restart");
    CHECK(det.provider.supports_stop == 1, "znext supports stop");
    char zdir[512];
    snprintf(zdir, sizeof(zdir), "%s/zygisksu", root);
    CHECK(srm_module_has_zygisk(zdir) == 1, "znext module has zygisk flag");
    CHECK(srm_module_has_zygisk_legacy(zdir) == 0, "znext module is not legacy");
    snprintf(cmd, sizeof(cmd), "rm -rf '%s/zygisksu'", root);
    if (system(cmd) != 0) { /* cleanup */ }

    /* Legacy ReZygisk-style provider (post-fs-data.sh + lib64, no late-load). */
    make_provider(root, "rezygisk", "ReZygisk", 0, 0, 1, 0);
    CHECK(zygisk_detect(root, &det) == 0 && det.result == ZYG_DETECT_LEGACY_ONLY,
          "legacy only detected");
    CHECK(zygisk_ids_has(det.legacy_ids, "rezygisk"), "legacy id listed");

    /* Ordinary module with post-fs-data.sh is not a legacy provider. */
    make_provider(root, "ordinarymod", "Ordinary Module", 0, 0, 0, 0);
    CHECK(zygisk_detect(root, &det) == 0 && det.result == ZYG_DETECT_LEGACY_ONLY,
          "ordinary module not counted as legacy");
    CHECK(!zygisk_ids_has(det.legacy_ids, "ordinarymod"), "ordinary module excluded");

    snprintf(cmd, sizeof(cmd), "rm -rf '%s'", root);
    if (system(cmd) != 0) { /* cleanup */ }
}

static const char *sample_status =
    "provider_bin=/data/adb/modules/zygisksu/bin/zygisk-ptrace64\n"
    "NyaZygisk v2.7 (439-1bb0d70-release)\n"
    "monitor_socket=alive\n"
    "init_tracer_pid=932\n"
    "monitor_status=bridge\n"
    "zygote_64_status=injected\n"
    "zygote_32_status=injected\n"
    "daemon_64_status=running\n"
    "daemon_32_status=running\n"
    "status_rc=0\n"
    "--- /data/system_de/nyazygisk/module.prop\n"
    "id=zygisksu\n"
    "name=NyaZygisk\n"
    "version=v2.7 (439-1bb0d70-release)\n"
    "description=[Monitor: OK, NyaZygisk 64-bit: OK] Zygote injection with ptrace.\n"
    "zygote_64_status=injected\n"
    "daemon_64_status=running\n"
    "root_implementation=KernelSU\n"
    "modules_count=2\n"
    "modules_list=[{\"name\":\"zygisk-assistant\",\"companion\":false},{\"name\":\"lash\",\"companion\":false}]\n"
    "--- /data/system_de/nyazygisk/config.prop\n"
    "init_agent=0\n"
    "--- zygote\n"
    "zygote64_pid=931\n"
    "zygote32_pid=942\n"
    "zygote_pid=942\n"
    "probe_ok=1\n";

static void test_status(void) {
    struct zygisk_provider_status st;
    zygisk_status_parse(sample_status, &st);
    CHECK(st.parsed == 1, "status parsed");
    CHECK(!strcmp(st.monitor_socket, "alive"), "monitor socket");
    CHECK(!strcmp(st.monitor_status, "bridge"), "monitor status");
    CHECK(!strcmp(st.zygote_64_status, "injected"), "zygote64 status");
    CHECK(!strcmp(st.daemon_64_status, "running"), "daemon64 status");
    CHECK(!strcmp(st.zygote64_pid, "931"), "zygote64 pid");
    CHECK(!strcmp(st.zygote32_pid, "942"), "zygote32 pid not overwritten");
    CHECK(!strcmp(st.init_agent, "0"), "init agent");
    CHECK(!strcmp(st.modules_count, "2"), "modules count");
    CHECK(strstr(st.modules_list, "zygisk-assistant") != NULL, "modules list");
    CHECK(!strcmp(st.zygote_32_status, "injected"), "zygote32 status");
    CHECK(!strcmp(st.daemon_32_status, "running"), "daemon32 status");
    CHECK(zygisk_status_injected32(&st, 1) == 1, "injected32 with selinux");
    CHECK(zygisk_status_injected32(&st, 0) == 0, "not injected32 without selinux");
    CHECK(zygisk_monitor_alive(&st) == 1, "bridge monitor alive");
    CHECK(zygisk_daemon_alive(&st) == 1, "daemon alive");
    CHECK(zygisk_status_running(&st) == 1, "running");
    CHECK(zygisk_status_injected(&st, 1) == 1, "injected with selinux");
    CHECK(zygisk_status_injected(&st, 0) == 0, "not injected without selinux");

    struct zygisk_provider_status st2 = st;
    snprintf(st2.monitor_socket, sizeof(st2.monitor_socket), "dead");
    snprintf(st2.monitor_status, sizeof(st2.monitor_status), "exited");
    CHECK(zygisk_status_injected(&st2, 1) == 0, "monitor dead blocks injection");

    st2 = st;
    snprintf(st2.daemon_64_status, sizeof(st2.daemon_64_status), "exited");
    CHECK(zygisk_status_injected(&st2, 1) == 0, "daemon dead blocks injection");

    st2 = st;
    snprintf(st2.zygote_64_status, sizeof(st2.zygote_64_status), "not_injected");
    CHECK(zygisk_status_injected(&st2, 1) == 0, "zygote not injected blocks");

    st2 = st;
    snprintf(st2.zygote64_pid, sizeof(st2.zygote64_pid), "");
    CHECK(zygisk_status_injected(&st2, 1) == 0, "missing zygote64 pid blocks");

    st2 = st;
    snprintf(st2.zygote64_pid, sizeof(st2.zygote64_pid), "0");
    CHECK(zygisk_status_injected(&st2, 1) == 0, "zero zygote64 pid blocks");

    /* A 64-bit-only provider reports no 32-bit status fields. The 64-bit gate
     * stays active while 32-bit injection stays false. */
    zygisk_status_parse("monitor_socket=alive\nmonitor_status=tracing\n"
                        "zygote_64_status=injected\ndaemon_64_status=running\n"
                        "zygote64_pid=931\nzygote32_pid=932\n", &st);
    CHECK(st.parsed == 1, "64-bit-only status parsed");
    CHECK(zygisk_status_injected(&st, 1) == 1, "64-bit-only provider still injected");
    CHECK(zygisk_status_injected32(&st, 1) == 0, "64-bit-only provider does not inject 32-bit");

    /* 32-bit state needs a valid zygote32 pid. */
    zygisk_status_parse("monitor_socket=alive\nmonitor_status=tracing\n"
                        "zygote_64_status=injected\nzygote_32_status=injected\n"
                        "daemon_32_status=running\nzygote64_pid=931\nzygote32_pid=-\n", &st);
    CHECK(zygisk_status_injected32(&st, 1) == 0, "missing zygote32 pid blocks 32-bit injection");

    /* v2.7 tracing monitor variant. */
    zygisk_status_parse("monitor_socket=alive\nmonitor_status=tracing\nzygote_64_status=injected\n"
                        "daemon_64_status=running\nzygote64_pid=931\n", &st);
    CHECK(st.parsed == 1 && zygisk_status_injected(&st, 1) == 1, "tracing variant injected");

    /* Stale runtime files after the monitor died must not look active. */
    zygisk_status_parse("monitor_socket=dead\nmonitor_status=tracing\nzygote_64_status=injected\n"
                        "daemon_64_status=running\nzygote64_pid=17662\ninit_tracer_pid=0\n", &st);
    CHECK(st.parsed == 1, "stale status parsed");
    CHECK(zygisk_monitor_alive(&st) == 0, "dead socket blocks monitor");
    CHECK(zygisk_status_injected(&st, 1) == 0, "dead socket blocks injection");
}

static void test_zygisknext_status(void) {
    struct zygisk_provider_status st;
    const char *ready =
        "failed to connect to server\n"
        "version_local:1.5.3-880-22a1bf5-release\n"
        "abi:arm64-v8a (primary), armeabi-v7a\n"
        "uname:4.19.113-27095354 aarch64\n"
        "android_sdk:33\n"
        "version:1.5.3-880-22a1bf5-release\n"
        "zygote_states:0\n"
        "inject_state:1\n"
        "root_status:\xE2\x9C\x85KernelSU (33000)\n"
        "denylist_policy:0\n"
        "modules64:1,zygisk-assistant\n"
        "modules32:1,zygisk-assistant\n"
        "modules_with_issue:0\n"
        "--- zygote\n"
        "zygote64_pid=27552\n"
        "zygote_pid=27553\n"
        "probe_ok=1\n";
    zygisk_status_parse(ready, &st);
    CHECK(st.parsed == 1, "znext ready parsed");
    CHECK(!strcmp(st.version, "1.5.3-880-22a1bf5-release"), "znext version");
    CHECK(strstr(st.root_implementation, "KernelSU (33000)") != NULL, "znext root status");
    CHECK(zygisk_monitor_alive(&st) == 1, "znext monitor alive");
    CHECK(zygisk_daemon_alive(&st) == 1, "znext daemon alive");
    CHECK(zygisk_status_running(&st) == 1, "znext running");
    CHECK(zygisk_status_injected(&st, 1) == 0, "znext zygote_states 0 not injected");
    CHECK(!strcmp(st.modules_count, "1"), "znext modules count");
    CHECK(strstr(st.modules_list, "\"name\":\"zygisk-assistant\"") != NULL,
          "znext modules json");
    CHECK(!strcmp(st.zygote64_pid, "27552"), "znext probe pid retained when not injected");

    const char *injected =
        "version_local:1.5.3-880-22a1bf5-release\n"
        "zygote_states:1\n"
        "zygote_state_0:1,0,27552,zygote,3,0\n"
        "inject_state:1\n"
        "root_status:\xE2\x9C\x85KernelSU (33000)\n"
        "modules64:1,zygisk-assistant\n"
        "modules32:1,zygisk-assistant\n"
        "zygote64_pid=27552\n"
        "zygote_pid=27553\n"
        "probe_ok=1\n";
    zygisk_status_parse(injected, &st);
    CHECK(st.parsed == 1, "znext injected parsed");
    CHECK(!strcmp(st.zygote_64_status, "injected"), "znext zygote64 injected");
    CHECK(!strcmp(st.zygote64_pid, "27552"), "znext zygote64 pid");
    CHECK(st.zygote_32_status[0] == 0, "znext single record leaves 32-bit unknown");
    CHECK(zygisk_status_injected(&st, 1) == 1, "znext injected with selinux");
    CHECK(zygisk_status_injected(&st, 0) == 0, "znext not injected without selinux");
    CHECK(zygisk_status_injected32(&st, 1) == 0, "znext no 32-bit record not injected32");

    const char *both =
        "version_local:1.5.3-880-22a1bf5-release\n"
        "zygote_states:2\n"
        "zygote_state_0:1,0,301,zygote,3,0\n"
        "zygote_state_1:1,1,302,zygote_secondary,32,0\n"
        "inject_state:1\n"
        "root_status:\xE2\x9C\x85KernelSU (33000)\n"
        "modules64:2,zygisk-assistant,other-mod\n"
        "modules32:1,zygisk-assistant\n"
        "zygote64_pid=301\n"
        "zygote_pid=301\n"
        "probe_ok=1\n";
    zygisk_status_parse(both, &st);
    CHECK(zygisk_status_injected(&st, 1) == 1, "znext both 64 injected");
    CHECK(zygisk_status_injected32(&st, 1) == 1, "znext both 32 injected");
    CHECK(!strcmp(st.zygote64_pid, "301"), "znext primary pid");
    CHECK(!strcmp(st.zygote32_pid, "302"), "znext secondary pid not overwritten by pidof");
    CHECK(!strcmp(st.modules_count, "2"), "znext modules64 count wins");
    CHECK(strstr(st.modules_list, "other-mod") != NULL, "znext modules64 list wins");

    const char *down =
        "failed to connect to server\n"
        "version_local:1.5.3-880-22a1bf5-release\n"
        "abi:arm64-v8a (primary), armeabi-v7a\n"
        "uname:4.19.113-27095354 aarch64\n"
        "android_sdk:33\n"
        "err:Module files corrupted\n";
    zygisk_status_parse(down, &st);
    CHECK(st.parsed == 1, "znext down parsed");
    CHECK(zygisk_monitor_alive(&st) == 0, "znext down monitor dead");
    CHECK(zygisk_daemon_alive(&st) == 0, "znext down daemon dead");
    CHECK(zygisk_status_running(&st) == 0, "znext down not running");
    CHECK(strstr(st.description, "Module files corrupted") != NULL, "znext down error kept");

    char line[4096];
    zygisk_status_parse(both, &st);
    CHECK(zygisk_format_status(line, sizeof(line), NULL, &st, "active", "ACTIVE",
                               "znext injected", 1, "Enforcing", 1, 1, "") == 0,
          "znext format status");
    CHECK(strstr(line, "phase=active") != NULL, "znext format phase");
    CHECK(strstr(line, "monitor_alive=1") != NULL, "znext format monitor");
    CHECK(strstr(line, "daemon_alive=1") != NULL, "znext format daemon");
    CHECK(strstr(line, "zygote64_status=injected") != NULL, "znext format zygote64");
    CHECK(strstr(line, "zygote32_status=injected") != NULL, "znext format zygote32");
    CHECK(strstr(line, "module_names=zygisk-assistant%2Cother-mod") != NULL,
          "znext format module names");
    const char *rp = strstr(line, "root_implementation=");
    CHECK(rp != NULL, "znext format root field");
    if (rp) {
        rp += strlen("root_implementation=");
        const char *end = strchr(rp, ' ');
        CHECK(end && strstr(rp, "%20") && strstr(rp, "KernelSU"), "znext root field encoded");
    }
    CHECK(strchr(line, '\n') == NULL, "znext status single line");
}

static void test_state_file(void) {
    char path[256];
    snprintf(path, sizeof(path), "/tmp/srm-zyg-state-%d", (int)getpid());
    struct zygisk_state_file in, out;
    memset(&in, 0, sizeof(in));
    in.state = ZYG_STATE_ACTIVE;
    snprintf(in.provider, sizeof(in.provider), "zygisksu");
    snprintf(in.zygote64_pid, sizeof(in.zygote64_pid), "931");
    snprintf(in.last_transaction, sizeof(in.last_transaction), "start");
    snprintf(in.detail, sizeof(in.detail), "injected");
    snprintf(in.boot_id, sizeof(in.boot_id), "boot-1234");
    in.updated = 1700000000;
    CHECK(zygisk_state_save(path, &in) == 0, "state save");
    CHECK(zygisk_state_load(path, &out) == 0, "state load");
    CHECK(out.state == ZYG_STATE_ACTIVE, "state roundtrip phase");
    CHECK(!strcmp(out.provider, "zygisksu"), "state roundtrip provider");
    CHECK(!strcmp(out.zygote64_pid, "931"), "state roundtrip pid");
    CHECK(!strcmp(out.boot_id, "boot-1234"), "state roundtrip boot id");
    CHECK(out.updated == (time_t)1700000000, "state roundtrip time");
    unlink(path);
}

static void test_umount_policy(void) {
    char path[256], err[128] = {0};
    snprintf(path, sizeof(path), "/tmp/srm-zyg-umount-%d.conf", (int)getpid());
    unlink(path);
    struct zygisk_umount_policy p;
    CHECK(zygisk_umount_load(path, &p) == 0 && p.count == 0, "missing policy is empty");
    CHECK(zygisk_umount_set(path, "com.example.app", 1, err, sizeof(err)) == 0, "enable pkg");
    CHECK(zygisk_umount_set(path, "com.example.two", 1, err, sizeof(err)) == 0, "enable pkg 2");
    CHECK(zygisk_umount_set(path, "bad/pkg", 1, err, sizeof(err)) == -1, "bad package rejected");
    CHECK(zygisk_umount_load(path, &p) == 0 && p.count == 2, "reload count");
    CHECK(zygisk_umount_enabled(&p, "com.example.app"), "pkg enabled");
    CHECK(!zygisk_umount_enabled(&p, "com.example.other"), "other not enabled");

    const char *pkglist =
        "com.example.app 10100 0 /data/user/0/com.example.app default:targetSdkVersion=33 1 1 0 1 1 0 1\n"
        "com.example.shared 10100 0 /data/user/0/com.example.shared default:targetSdkVersion=33 1 1 0 1 1 0 1\n"
        "com.example.two 10101 0 /data/user/0/com.example.two default:targetSdkVersion=33 1 1 0 1 1 0 1\n"
        "com.other.app 10102 0 /data/user/0/com.other.app default:targetSdkVersion=33 1 1 0 1 1 0 1\n";
    CHECK(zygisk_umount_should_umount(&p, pkglist, 10100) == 0,
          "shared uid with one unlisted package is not unmounted");
    CHECK(zygisk_umount_should_umount(&p, pkglist, 10101) == 1,
          "listed single-package uid is unmounted");
    CHECK(zygisk_umount_should_umount(&p, pkglist, 10102) == 0,
          "unlisted uid is not unmounted");
    CHECK(zygisk_umount_should_umount(&p, pkglist, 2000) == 0, "shell uid never unmounted");
    CHECK(zygisk_umount_should_umount(&p, pkglist, 1000) == 0, "system uid never unmounted");

    CHECK(zygisk_umount_set(path, "com.example.shared", 1, err, sizeof(err)) == 0, "add shared pkg");
    CHECK(zygisk_umount_should_umount(&p, pkglist, 10100) == 0, "old policy snapshot unchanged");
    CHECK(zygisk_umount_load(path, &p) == 0, "reload after add");
    CHECK(zygisk_umount_should_umount(&p, pkglist, 10100) == 1,
          "shared uid with all packages listed is unmounted");
    CHECK(zygisk_umount_set(path, "com.example.two", 0, err, sizeof(err)) == 0, "disable pkg");
    CHECK(zygisk_umount_load(path, &p) == 0 && p.count == 2, "disable removed pkg");
    CHECK(zygisk_umount_should_umount(&p, pkglist, 10101) == 0, "disabled pkg no longer unmounts");
    char csv[512];
    CHECK(zygisk_umount_list(&p, csv, sizeof(csv)) == 2, "umount list count");
    CHECK(strstr(csv, "com.example.app") != NULL, "umount list csv");
    unlink(path);
}

static void test_format_and_encode(void) {
    char enc[256], dec[256];
    CHECK(zygisk_url_encode("NyaZygisk v2.7 (439) / [x]", enc, sizeof(enc)) == 0, "encode");
    CHECK(strchr(enc, ' ') == NULL, "encoded has no spaces");
    CHECK(zygisk_url_decode(enc, dec, sizeof(dec)) == 0 && !strcmp(dec, "NyaZygisk v2.7 (439) / [x]"),
          "encode/decode roundtrip");

    char root[256], cmd[512];
    snprintf(root, sizeof(root), "/tmp/srm-zyg-fmt-%d", (int)getpid());
    snprintf(cmd, sizeof(cmd), "rm -rf '%s' && mkdir -p '%s'", root, root);
    if (system(cmd) != 0) { CHECK(0, "fmt fixture setup"); return; }
    make_provider(root, "zygisksu", "NyaZygisk", 1, 1, 0, 0);
    struct zygisk_detection det;
    zygisk_detect(root, &det);
    struct zygisk_provider_status st;
    zygisk_status_parse(sample_status, &st);
    char line[4096];
    CHECK(zygisk_format_status(line, sizeof(line), &det, &st, "active", "ACTIVE",
                               "provider injected", 1, "Enforcing", 1, 1,
                               "com.example.app") == 0, "format status");
    CHECK(strstr(line, "phase=active") != NULL, "formatted phase");
    CHECK(strstr(line, "state=ACTIVE") != NULL, "formatted state");
    CHECK(strstr(line, "injected=1") != NULL, "formatted injected");
    CHECK(strstr(line, "monitor_alive=1") != NULL, "formatted monitor");
    CHECK(strstr(line, "daemon_alive=1") != NULL, "formatted daemon");
    CHECK(strstr(line, "zygote32_status=injected") != NULL, "formatted zygote32 status");
    CHECK(strstr(line, "daemon32_status=running") != NULL, "formatted daemon32 status");
    CHECK(strstr(line, "zygote32_injected=1") != NULL, "formatted zygote32 injected");
    CHECK(strstr(line, "zygote64_pid=931") != NULL, "formatted zygote pid");
    CHECK(strstr(line, "module_names=zygisk-assistant%2Clash") != NULL, "formatted module names");
    CHECK(strstr(line, "umount=com.example.app") != NULL, "formatted umount");
    CHECK(strchr(line, '\n') == NULL, "status reply is one line");
    struct zygisk_provider_status st64;
    zygisk_status_parse("monitor_socket=alive\nmonitor_status=tracing\n"
                        "zygote_64_status=injected\ndaemon_64_status=running\n"
                        "zygote64_pid=931\nzygote32_pid=932\n", &st64);
    CHECK(zygisk_format_status(line, sizeof(line), &det, &st64, "active", "ACTIVE",
                               "provider injected", 1, "Enforcing", 1, 1, "") == 0,
          "format 64-bit-only status");
    CHECK(strstr(line, "phase=active") != NULL, "64-bit-only status stays active");
    CHECK(strstr(line, "zygote32_status=-") != NULL, "64-bit-only zygote32 status is -");
    CHECK(strstr(line, "daemon32_status=-") != NULL, "64-bit-only daemon32 status is -");
    CHECK(strstr(line, "zygote32_injected=0") != NULL, "64-bit-only injected flag");
    snprintf(cmd, sizeof(cmd), "rm -rf '%s'", root);
    if (system(cmd) != 0) { /* cleanup */ }
}

static void test_ids(void) {
    char list[128] = {0};
    zygisk_ids_add(list, sizeof(list), "a");
    zygisk_ids_add(list, sizeof(list), "b");
    zygisk_ids_add(list, sizeof(list), "a");
    CHECK(!strcmp(list, "a,b"), "ids deduplicated");
    CHECK(zygisk_ids_has(list, "a") && zygisk_ids_has(list, "b"), "ids found");
    CHECK(!zygisk_ids_has(list, "c"), "missing id not found");
    CHECK(!strncmp(ZYGISK_DEFAULT_KERNEL, "4.19.113-27095354", 17), "default kernel profile");
    CHECK(strstr(ZYGISK_DEFAULT_FINGERPRINT, "G986U1UESCHXL1") != NULL, "default fingerprint profile");
}

int main(void) {
    test_state_machine();
    test_detection();
    test_status();
    test_zygisknext_status();
    test_state_file();
    test_umount_policy();
    test_format_and_encode();
    test_ids();
    printf("%s: %d checks, %d failures\n", failures ? "test_zygisk FAILED" : "test_zygisk ok",
           checks, failures);
    return failures ? 1 : 0;
}
