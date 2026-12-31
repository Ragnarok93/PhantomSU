/* Host unit tests for the SRM backend pieces that do not need uid 0. */
#include "srm.h"

#include <arpa/inet.h>
#include <netinet/in.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <unistd.h>

static int failures;
static int checks;

#define CHECK(cond, what) do { \
    checks++; \
    if (!(cond)) { failures++; printf("FAIL %s:%d %s\n", __FILE__, __LINE__, what); } \
} while (0)

static void test_token(void) {
    char a[SRM_TOKEN_LEN + 1], b[SRM_TOKEN_LEN + 1];
    CHECK(srm_token_generate(a) == 0, "token generate");
    CHECK(strlen(a) == SRM_TOKEN_LEN, "token length");
    CHECK(srm_token_equal(a, a) == 1, "token equal self");
    snprintf(b, sizeof(b), "%s", a);
    b[0] = (b[0] == 'a') ? 'b' : 'a';
    CHECK(srm_token_equal(a, b) == 0, "token mismatch detected");
    CHECK(srm_token_equal(a, "short") == 0, "short token rejected");
    CHECK(srm_token_equal(a, "") == 0, "empty token rejected");
    char tok2[SRM_TOKEN_LEN + 1];
    CHECK(srm_token_generate(tok2) == 0 && !srm_token_equal(a, tok2), "tokens differ");
}

static void test_policy(void) {
    struct srm_policy p;
    srm_policy_init(&p);
    CHECK(srm_policy_lookup(&p, 10001, "com.example.app") == SRM_DENY, "default deny");
    CHECK(srm_policy_parse_line(&p, "uid 10001 pkg com.example.app allow") == 0, "parse allow");
    CHECK(srm_policy_lookup(&p, 10001, "com.example.app") == SRM_ALLOW, "lookup allow");
    CHECK(srm_policy_lookup(&p, 10002, "com.example.app") == SRM_DENY, "other uid denied");
    CHECK(srm_policy_parse_line(&p, "uid 10001 pkg com.example.app deny") == 0, "parse deny");
    CHECK(srm_policy_lookup(&p, 10001, "com.example.app") == SRM_DENY, "deny overrides");
    CHECK(srm_policy_parse_line(&p, "uid xx pkg a.b allow") == -1, "bad uid rejected");
    CHECK(srm_policy_parse_line(&p, "uid 5 pkg bad/pkg allow") == -1, "bad pkg rejected");
    CHECK(srm_policy_parse_line(&p, "uid 5 pkg a.b maybe") == -1, "bad decision rejected");
    CHECK(srm_policy_parse_line(&p, "# comment") == 0, "comment skipped");

    /* Duration: `until` and `once` parse, an expired grant reads as deny, and a
     * one-shot rule is gone after the first successful use. */
    CHECK(srm_policy_parse_line(&p, "uid 5 pkg a.timed allow until 1000") == 0, "parse until");
    CHECK(srm_policy_lookup_at(&p, 5, "a.timed", 999) == SRM_ALLOW, "honoured before expiry");
    CHECK(srm_policy_lookup_at(&p, 5, "a.timed", 1000) == SRM_DENY, "refused at expiry");
    CHECK(srm_policy_parse_line(&p, "uid 5 pkg a.once allow once") == 0, "parse once");
    CHECK(srm_policy_lookup(&p, 5, "a.once") == SRM_ALLOW, "once allows until used");
    CHECK(srm_policy_consume(&p, 5, "a.once") == 1, "consume finds the rule");
    CHECK(srm_policy_lookup(&p, 5, "a.once") == SRM_DENY, "consumed grant denies");
    CHECK(srm_policy_parse_line(&p, "uid 5 pkg a.deny deny once") == -1, "duration on deny rejected");
    /* Deny + timed grant + once grant on the same package: deny wins, and neither
     * grant is spent, expired or otherwise consumed while it does. */
    CHECK(srm_policy_parse_line(&p, "uid 9 pkg a.both allow until 2000") == 0, "timed grant");
    CHECK(srm_policy_lookup_at(&p, 9, "a.both", 1500) == SRM_ALLOW, "grant honoured alone");
    CHECK(srm_policy_parse_line(&p, "uid 9 pkg a.both deny") == 0, "veto written last");
    CHECK(srm_policy_lookup_at(&p, 9, "a.both", 1500) == SRM_DENY, "veto outranks the timed grant");
    CHECK(srm_policy_veto(&p, 9, "a.both") == 1, "a.both vetoed");
    CHECK(srm_policy_clear_deny(&p, 9, "a.both") == 1, "veto removed");
    CHECK(srm_policy_lookup_at(&p, 9, "a.both", 1500) == SRM_ALLOW, "unexpired grant restored");
    CHECK(srm_policy_parse_line(&p, "uid 5 pkg a.bad allow until soon") == -1, "bad expiry rejected");
    CHECK(srm_policy_parse_line(&p, "uid 7 pkg a.long allow until 4000000000") == 0, "long grant");

    char path[256];
    snprintf(path, sizeof(path), "/tmp/srm-test-policy-%d.conf", (int)getpid());
    CHECK(srm_policy_save(&p, path) == 0, "policy save");
    struct srm_policy q;
    srm_policy_init(&q);
    CHECK(srm_policy_load(&q, path) == 0, "policy load");
    CHECK(q.count == p.count, "roundtrip count");
    CHECK(srm_policy_lookup(&q, 10001, "com.example.app") == SRM_DENY, "roundtrip value");
    struct srm_rule rr;
    CHECK(srm_policy_rule(&q, 7, "a.long", &rr) == 0 && rr.expires_at == (time_t)4000000000,
          "duration roundtrips");

    /* A deny is a veto that lives beside a grant: writing the grant does not
     * lift it, and only removing the deny rule does. */
    CHECK(srm_policy_veto(&p, 10001, "com.example.app") == 1, "deny veto is in force");
    CHECK(srm_policy_set_full(&p, 10001, "com.example.app", SRM_ALLOW, 0, 0) == 0,
          "grant written beside the veto");
    CHECK(srm_policy_lookup(&p, 10001, "com.example.app") == SRM_DENY, "veto outranks the grant");
    CHECK(srm_policy_rule(&p, 10001, "com.example.app", NULL) == 0, "the grant is still stored");
    CHECK(srm_policy_clear_deny(&p, 10001, "com.example.app") == 1, "clear_deny count");
    CHECK(srm_policy_lookup(&p, 10001, "com.example.app") == SRM_ALLOW, "grant restored");
    CHECK(srm_policy_veto(&p, 10001, "com.example.app") == 0, "veto gone");
    CHECK(srm_policy_revoke(&p, 10001) == 1, "revoke count");
    CHECK(srm_policy_lookup(&p, 10001, "com.example.app") == SRM_DENY, "revoked");
    CHECK(srm_policy_rule(&p, 10001, "com.example.app", NULL) == -1, "revoke removed the grant");
    uid_t pu[4];
    char pp[4][SRM_PKG_MAX];
    CHECK(srm_policy_purge_expired(&p, 2000, pu, pp, 4) == 2, "purge drops the expired grants");
    CHECK(strcmp(pp[0], "a.timed") == 0, "purge names the grant");
    CHECK(srm_policy_lookup(&p, 5, "a.timed") == SRM_DENY, "purged grant is gone");
    unlink(path);
    srm_policy_free(&p);
    srm_policy_free(&q);
}

static void test_module_meta(void) {
    CHECK(srm_module_id_valid("example-module") == 1, "valid id");
    CHECK(srm_module_id_valid("../evil") == 0, "traversal rejected");
    CHECK(srm_module_id_valid("") == 0, "empty rejected");
    CHECK(srm_module_id_valid("bad/id") == 0, "slash rejected");

    const char *prop =
        "#MAGISK\nid=demo_module\nname=Demo Module\nversion=v1.2\n"
        "versionCode=3\nauthor=tester\ndescription=\"A demo module\"\n";
    struct srm_module_prop p;
    CHECK(srm_module_prop_parse(prop, &p) == 0, "prop parse");
    CHECK(!strcmp(p.id, "demo_module"), "prop id");
    CHECK(!strcmp(p.name, "Demo Module"), "prop name");
    CHECK(!strcmp(p.version, "v1.2"), "prop version");
    CHECK(!strcmp(p.version_code, "3"), "prop versionCode");
    CHECK(!strcmp(p.description, "A demo module"), "prop quoted description");
    struct srm_module_prop bad;
    CHECK(srm_module_prop_parse("name=NoId\n", &bad) == -1, "missing id rejected");
    CHECK(srm_module_prop_parse("id=../x\n", &bad) == -1, "bad id rejected");

    /* Every field Magisk requires must be present and well formed. */
    CHECK(srm_module_prop_parse("id=a1\nversion=1\nversionCode=1\n", &bad) == -1,
          "missing name rejected");
    CHECK(srm_module_prop_parse("id=a1\nname=A\nversionCode=1\n", &bad) == -1,
          "missing version rejected");
    CHECK(srm_module_prop_parse("id=a1\nname=A\nversion=1\n", &bad) == -1,
          "missing versionCode rejected");
    CHECK(srm_module_prop_parse("id=a1\nname=A\nversion=1\nversionCode=v2\n", &bad) == -1,
          "non-numeric versionCode rejected");
    CHECK(srm_module_prop_parse("id=a1\nname=A\nversion=1\nversionCode=7\n", &bad) == 0,
          "minimal valid module accepted");
    CHECK(!strcmp(bad.version_code, "7"), "versionCode kept as text");
}

static void test_module_props_extra(void) {
    int pid = (int)getpid();
    char root[128], cmd[1024], out[SRM_PATH_MAX];
    snprintf(root, sizeof(root), "/tmp/srm-prop-extra-%d", pid);
    snprintf(cmd, sizeof(cmd),
             "rm -rf %s && mkdir -p %s/icon && "
             "printf 'id=extrameta\\nname=Extra Meta\\nversion=1.0\\nversionCode=2\\n"
             "author=A\\ndescription=D\\nwebuiIcon=icon/webui.png\\n"
             "actionIcon=icon/action.png\\nupdateJson=https://example.org/update.json\\n' "
             "> %s/module.prop && printf 'w' > %s/icon/webui.png && "
             "printf 'a' > %s/icon/action.png && ln -s icon/action.png %s/icon/link.png",
             root, root, root, root, root, root);
    if (system(cmd) != 0) { CHECK(0, "icon fixture setup"); return; }
    struct srm_module_prop p;
    CHECK(srm_module_prop_read(root, &p) == 0, "prop with icons parses");
    CHECK(!strcmp(p.webui_icon, "icon/webui.png"), "webuiIcon parsed");
    CHECK(!strcmp(p.action_icon, "icon/action.png"), "actionIcon parsed");
    CHECK(!strcmp(p.update_json, "https://example.org/update.json"), "updateJson parsed");
    CHECK(srm_module_webui_icon_path(root, p.webui_icon, out, sizeof(out)) == 0 &&
              strstr(out, "/icon/webui.png") != NULL,
          "webuiIcon resolves inside module dir");
    CHECK(srm_module_webui_icon_path(root, p.action_icon, out, sizeof(out)) == 0 &&
              strstr(out, "/icon/action.png") != NULL,
          "actionIcon resolves inside module dir");
    CHECK(srm_module_webui_icon_path(root, "../module.prop", out, sizeof(out)) == -1,
          "icon traversal refused");
    CHECK(srm_module_webui_icon_path(root, "/etc/passwd", out, sizeof(out)) == -1,
          "absolute icon refused");
    CHECK(srm_module_webui_icon_path(root, "icon/link.png", out, sizeof(out)) == -1,
          "symlink icon refused");
    snprintf(cmd, sizeof(cmd), "rm -rf %s", root);
    if (system(cmd) != 0) { /* cleanup is best effort */ }
}

static void test_module_lifecycle(void) {
    char base[256], root[300], src[256];
    snprintf(base, sizeof(base), "/tmp/srm-mods-%d", (int)getpid());
    snprintf(root, sizeof(root), "%s/modules", base);
    snprintf(src, sizeof(src), "/tmp/srm-src-%d", (int)getpid());
    char cmd[1024];
    snprintf(cmd, sizeof(cmd), "rm -rf %s %s %s && mkdir -p %s %s/system/bin %s",
             base, src, root, root, src, src);
    if (system(cmd) != 0) { CHECK(0, "fixture setup"); return; }
    char prop_path[512];
    snprintf(prop_path, sizeof(prop_path), "%s/module.prop", src);
    FILE *f = fopen(prop_path, "we");
    if (f) {
        fputs("id=fixture\nname=Fixture\nversion=1.0\nversionCode=1\n", f);
        fclose(f);
    }
    snprintf(cmd, sizeof(cmd), "printf '#!/bin/sh\\necho fixture\\n' > %s/system/bin/fixture.sh", src);
    if (system(cmd) != 0) { CHECK(0, "fixture script"); return; }
    char uninstall_marker[256];
    snprintf(uninstall_marker, sizeof(uninstall_marker), "/tmp/srm-uninstall-ran-%d", (int)getpid());
    unlink(uninstall_marker);
    snprintf(cmd, sizeof(cmd),
             "printf '#!/bin/sh\\ntouch %s\\n' > %s/uninstall.sh", uninstall_marker, src);
    if (system(cmd) != 0) { CHECK(0, "fixture uninstall script"); return; }

    char err[128] = {0};
    CHECK(srm_module_install(root, src, "uid=2000", err, sizeof(err)) == 0, "install");
    char ids[8][SRM_ID_MAX];
    int n = srm_module_list(root, ids, 8);
    CHECK(n == 1 && !strcmp(ids[0], "fixture"), "list after install");

    char dir[512], flag[512];
    snprintf(dir, sizeof(dir), "%s/fixture", root);
    char meta_marker[512], internal_marker[512];
    snprintf(meta_marker, sizeof(meta_marker), "%s/module_meta/fixture/srm_install.txt", base);
    snprintf(internal_marker, sizeof(internal_marker), "%s/srm_install.txt", dir);
    CHECK(access(meta_marker, F_OK) == 0, "install marker stored outside module directory");
    CHECK(access(internal_marker, F_OK) != 0, "module directory has no install marker");
    struct srm_module_prop p;
    CHECK(srm_module_prop_read(dir, &p) == 0 && !strcmp(p.id, "fixture"), "read installed prop");
    snprintf(cmd, sizeof(cmd), "test -f %s/system/bin/fixture.sh", dir);
    CHECK(system(cmd) == 0, "payload copied");
    char data_file[512];
    snprintf(data_file, sizeof(data_file), "%s/data.bin", dir);
    FILE *df = fopen(data_file, "we");
    if (df) { fputs("keep", df); fclose(df); }
    CHECK(access(data_file, F_OK) == 0, "fixture data present");

    CHECK(srm_module_enable(root, "fixture", 0, err, sizeof(err)) == 0, "disable");
    snprintf(flag, sizeof(flag), "%s/disable", dir);
    CHECK(access(flag, F_OK) == 0, "disable flag present");
    CHECK(access(data_file, F_OK) == 0, "disable keeps module data");
    CHECK(access(uninstall_marker, F_OK) != 0, "disable does not run uninstall.sh");
    CHECK(srm_module_enable(root, "fixture", 1, err, sizeof(err)) == 0, "enable");
    CHECK(access(flag, F_OK) != 0, "disable flag removed");
    CHECK(access(data_file, F_OK) == 0, "re-enable keeps module data");
    CHECK(access(uninstall_marker, F_OK) != 0, "re-enable does not run uninstall.sh");

    CHECK(srm_module_remove(root, "fixture", 0, err, sizeof(err)) == 0, "mark removal");
    snprintf(flag, sizeof(flag), "%s/remove", dir);
    CHECK(access(flag, F_OK) == 0, "remove flag present");
    CHECK(access(data_file, F_OK) == 0, "pending removal keeps module data");
    CHECK(srm_module_restore(root, "fixture", err, sizeof(err)) == 0, "restore pending removal");
    CHECK(access(flag, F_OK) != 0, "remove flag cleared by restore");
    CHECK(access(data_file, F_OK) == 0, "restore keeps module data");
    CHECK(access(uninstall_marker, F_OK) != 0, "restore does not run uninstall.sh");
    CHECK(srm_module_restore(root, "fixture", err, sizeof(err)) == -1, "restore without marker refused");
    CHECK(srm_module_remove(root, "fixture", 0, err, sizeof(err)) == 0, "mark removal again");
    CHECK(srm_module_remove(root, "fixture", 1, err, sizeof(err)) == 0, "remove now");
    CHECK(access(dir, F_OK) != 0, "module dir gone");
    CHECK(access(uninstall_marker, F_OK) == 0, "remove now runs uninstall.sh");
    unlink(uninstall_marker);

    /* Duplicate id: blocked when it would downgrade, allowed as an upgrade. */
    snprintf(cmd, sizeof(cmd),
             "printf 'id=fixture\\nname=Fixture\\nversion=1.0\\nversionCode=1\\n' > %s/module.prop", src);
    if (system(cmd) != 0) CHECK(0, "reinstall fixture");
    CHECK(srm_module_install(root, src, "uid=2000", err, sizeof(err)) == 0,
          "reinstall for duplicate test");
    snprintf(cmd, sizeof(cmd),
             "printf 'id=fixture\\nname=Fixture\\nversion=0.5\\nversionCode=0\\n' > %s/module.prop", src);
    if (system(cmd) != 0) CHECK(0, "downgrade fixture");
    CHECK(srm_module_install(root, src, "uid=2000", err, sizeof(err)) == -1,
          "downgrade refused");
    CHECK(strstr(err, "downgrade") != NULL, "downgrade reason reported");
    snprintf(cmd, sizeof(cmd),
             "printf 'id=fixture\\nname=Fixture\\nversion=1.1\\nversionCode=2\\n' > %s/module.prop", src);
    if (system(cmd) != 0) CHECK(0, "upgrade fixture");
    CHECK(srm_module_install(root, src, "uid=2000", err, sizeof(err)) == 0,
          "upgrade accepted");
    CHECK(srm_module_prop_read(dir, &p) == 0 && !strcmp(p.version, "1.1"), "upgrade applied");

    CHECK(srm_module_remove(root, "../etc", 1, err, sizeof(err)) == -1, "traversal remove rejected");
    CHECK(srm_module_install(root, "/tmp/does-not-exist", "x", err, sizeof(err)) == -1,
          "missing source rejected");
    snprintf(cmd, sizeof(cmd), "rm -rf %s %s %s", base, src, root);
    if (system(cmd) != 0) CHECK(0, "fixture cleanup");
}

static void test_proto(void) {
    struct srm_request r;
    char line[512];
    snprintf(line, sizeof(line), "SRM1 %s 10001 auth com.example.app\n",
             "0123456789abcdef0123456789abcdef");
    CHECK(srm_request_parse(line, &r) == 0, "parse request");
    CHECK(r.uid == 10001, "uid parsed");
    CHECK(!strcmp(r.op, "auth"), "op parsed");
    CHECK(!strcmp(r.arg1, "com.example.app"), "arg parsed");

    /* The wire always ends with a session token; "S0" means "no session" and
     * must not end up inside arg2 (it would corrupt a written package name). */
    snprintf(line, sizeof(line), "SRM1 %s 2000 grant 10123 com.example.other S0\n",
             "0123456789abcdef0123456789abcdef");
    CHECK(srm_request_parse(line, &r) == 0, "parse grant request");
    CHECK(!strcmp(r.arg2, "com.example.other"), "package arg has no session tail");
    CHECK(r.arg3[0] == 0, "no session id for S0");
    snprintf(line, sizeof(line), "SRM1 %s 2000 modules - - S7\n",
             "0123456789abcdef0123456789abcdef");
    CHECK(srm_request_parse(line, &r) == 0, "parse module request");
    CHECK(!strcmp(r.arg3, "7"), "session id parsed from S7");
    /* The caller's pid rides in a trailing P<pid> token (the TCP transport
     * cannot read it from the socket) and must not leak into a package name. */
    snprintf(line, sizeof(line), "SRM1 %s 2000 open com.example.app - S0 P4242\n",
             "0123456789abcdef0123456789abcdef");
    CHECK(srm_request_parse(line, &r) == 0, "parse request with pid");
    CHECK(r.pid == 4242, "caller pid parsed");
    CHECK(!strcmp(r.arg2, "com.example.app") || r.arg2[0] == 0, "pid not kept in arg2");
    CHECK(!strcmp(r.arg1, "com.example.app"), "package arg intact with pid present");

    /* A shell command keeps its full length: arg2 is SRM_PKG_MAX (128) and used
     * to cut every `su -c '<long script>'` at 127 bytes without an error. */
    char longline[1024];
    char longcmd[700];
    memset(longcmd, 'x', sizeof(longcmd));
    longcmd[0] = 'e';
    longcmd[sizeof(longcmd) - 1] = 0;
    snprintf(longline, sizeof(longline), "SRM1 %s 2000 shell 5 %s\n",
             "0123456789abcdef0123456789abcdef", longcmd);
    CHECK(srm_request_parse(longline, &r) == 0, "parse long shell command");
    CHECK(strlen(r.cmd) == strlen(longcmd), "shell command is not truncated");
    CHECK(!strcmp(r.cmd, longcmd), "shell command kept whole");
    CHECK(strlen(r.arg2) == 127, "arg2 stays bounded for old readers");

    /* The TCP su shell request appends P<pid>; it must authenticate the caller
     * without becoming part of the decoded command. */
    snprintf(line, sizeof(line), "SRM1 - 10414 shell 7 __B64__ aWQ= P4242\n");
    CHECK(srm_request_parse(line, &r) == 0, "parse tcp app shell request");
    CHECK(r.pid == 4242, "shell caller pid parsed");
    CHECK(!strcmp(r.cmd, "__B64__ aWQ="), "shell pid not kept in command");
    CHECK(!strcmp(r.arg1, "7"), "shell session arg intact");

    CHECK(srm_request_parse("SRM2 0123 5 ping", &r) == -1, "wrong version rejected");
    CHECK(srm_request_parse("SRM1 short 5 ping", &r) == -1, "short token rejected");
    CHECK(srm_request_parse("SRM1 0123456789abcdef0123456789abcdef abc ping", &r) == -1,
          "bad uid rejected");
    CHECK(srm_request_parse("", &r) == -1, "empty rejected");
}

/* TCP has no SO_PEERCRED; the uid must come from the kernel's socket table.
 * This exercises the real parser over a real loopback connection, with the
 * table path redirected through SRM_PROC. */
static void test_tcp_peer_uid(void) {
    int ls = socket(AF_INET, SOCK_STREAM, 0);
    CHECK(ls >= 0, "tcp test listener");
    if (ls < 0) return;
    struct sockaddr_in a = {0};
    a.sin_family = AF_INET;
    a.sin_addr.s_addr = htonl(0x7f000001u);
    CHECK(bind(ls, (struct sockaddr *)&a, sizeof(a)) == 0, "tcp test bind");
    CHECK(listen(ls, 4) == 0, "tcp test listen");
    socklen_t al = sizeof(a);
    CHECK(getsockname(ls, (struct sockaddr *)&a, &al) == 0, "tcp test port");
    int cf = socket(AF_INET, SOCK_STREAM, 0);
    CHECK(connect(cf, (struct sockaddr *)&a, sizeof(a)) == 0, "tcp test connect");
    int sf = accept(ls, NULL, NULL);
    CHECK(sf >= 0, "tcp test accept");
    struct sockaddr_in ca = {0};
    socklen_t cl = sizeof(ca);
    CHECK(getsockname(cf, (struct sockaddr *)&ca, &cl) == 0, "tcp client port");

    char root[256], dir[300], path[340];
    snprintf(root, sizeof(root), "/tmp/srm-tcp-%d", (int)getpid());
    snprintf(dir, sizeof(dir), "%s/net", root);
    char cmd[420];
    snprintf(cmd, sizeof(cmd), "rm -rf %s && mkdir -p %s", root, dir);
    if (system(cmd) != 0) { CHECK(0, "tcp fixture setup"); return; }
    snprintf(path, sizeof(path), "%s/tcp", dir);
    FILE *f = fopen(path, "we");
    if (f) {
        fprintf(f, "  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode\n");
        fprintf(f, "   0: 0100007F:%04X 0100007F:%04X 01 00000000:00000000 00:00000000 00000000 10123 0 1 1\n",
                (unsigned)ntohs(ca.sin_port), (unsigned)ntohs(a.sin_port));
        fprintf(f, "   1: 0100007F:0001 0100007F:%04X 01 00000000:00000000 00:00000000 00000000 10099 0 2 1\n",
                (unsigned)ntohs(a.sin_port));
        fclose(f);
    }
    setenv("SRM_PROC", root, 1);
    uid_t u = (uid_t)-1;
    CHECK(srm_tcp_peer_uid(sf, &u) == 0 && u == 10123, "tcp uid from socket table");

    /* No row for this connection: refuse rather than fall back to the claim. */
    snprintf(cmd, sizeof(cmd), "rm -f %s", path);
    if (system(cmd) != 0) { /* best effort */ }
    u = (uid_t)-1;
    CHECK(srm_tcp_peer_uid(sf, &u) != 0, "tcp uid missing when table has no row");
    unsetenv("SRM_PROC");
    snprintf(cmd, sizeof(cmd), "rm -rf %s", root);
    if (system(cmd) != 0) { /* best effort */ }
    close(sf); close(cf); close(ls);
}

/* The package a caller is authorized as comes from its own process, never from
 * the request. These checks pin that resolution against a fake /proc tree. */
static void write_file_bytes(const char *path, const void *data, size_t n) {
    FILE *f = fopen(path, "we");
    if (!f) return;
    fwrite(data, 1, n, f);
    fclose(f);
}

static void test_peer_identity(void) {
    char root[256], cmdline[300], status[300], cmd[600];
    snprintf(root, sizeof(root), "/tmp/srm-proc-%d", (int)getpid());
    snprintf(cmd, sizeof(cmd), "rm -rf %s && mkdir -p %s/4242 %s/4243 %s/4244 %s/4245",
             root, root, root, root, root);
    if (system(cmd) != 0) { CHECK(0, "peer fixture setup"); return; }

    snprintf(cmdline, sizeof(cmdline), "%s/4242/cmdline", root);
    snprintf(status, sizeof(status), "%s/4242/status", root);
    write_file_bytes(cmdline, "com.example.app\0", 16);
    write_file_bytes(status, "Name:\tcom.example.app\nUid:\t10123\t10123\t10123\t10123\n", 57);

    snprintf(cmdline, sizeof(cmdline), "%s/4243/cmdline", root);
    snprintf(status, sizeof(status), "%s/4243/status", root);
    write_file_bytes(cmdline, "/system/bin/sh\0", 14);
    write_file_bytes(status, "Uid:\t10123\t10123\t10123\t10123\n", 34);

    snprintf(cmdline, sizeof(cmdline), "%s/4244/cmdline", root);
    snprintf(status, sizeof(status), "%s/4244/status", root);
    write_file_bytes(cmdline, "/data/local/tmp/gl/a55_root_client\0", 34);
    write_file_bytes(status, "Uid:\t2000\t2000\t2000\t2000\n", 30);

    snprintf(cmdline, sizeof(cmdline), "%s/4245/cmdline", root);
    snprintf(status, sizeof(status), "%s/4245/status", root);
    write_file_bytes(cmdline, "/data/app/~~x/com.example.other-y/base.apk\0", 44);
    write_file_bytes(status, "Uid:\t10124\t10124\t10124\t10124\n", 34);

    setenv("SRM_PROC", root, 1);
    char pkg[SRM_PKG_MAX];
    CHECK(srm_peer_package(4242, 10123, pkg, sizeof(pkg)) == 0 &&
          !strcmp(pkg, "com.example.app"), "package resolves from peer cmdline");
    CHECK(srm_peer_package(4242, 10124, pkg, sizeof(pkg)) == -1,
          "pid whose status uid differs is refused");
    CHECK(srm_peer_package(4243, 10123, pkg, sizeof(pkg)) == -1,
          "a shell cmdline is not a package");
    CHECK(srm_peer_package(4244, 2000, pkg, sizeof(pkg)) == -1,
          "a binary path is not a package");
    CHECK(srm_peer_package(4245, 10124, pkg, sizeof(pkg)) == -1,
          "an apk path is not a package");
    CHECK(srm_peer_package(9999, 10123, pkg, sizeof(pkg)) == -1,
          "unknown pid is refused");
    unsetenv("SRM_PROC");

    CHECK(srm_package_valid("com.example.app") == 1, "package accepted");
    CHECK(srm_package_valid("shell") == 0, "dotless name rejected");
    CHECK(srm_package_valid("com..example") == 0, "double dot rejected");
    CHECK(srm_package_valid("com.example/bad") == 0, "slash rejected");
    CHECK(srm_package_valid("") == 0, "empty rejected");
    snprintf(cmd, sizeof(cmd), "rm -rf %s", root);
    if (system(cmd) != 0) { /* fixture cleanup is best effort */ }
}

/* The device path (a shell script run by the delegated child) and the test
 * fallback (in-process C) must produce the same tree. This pins that: same
 * destination, same files, same modes, same marker text, same downgrade rule. */
static void test_module_metrics(void) {
    char root[256], module[320], cmd[512];
    snprintf(root, sizeof(root), "/tmp/srm-metrics-%d", (int)getpid());
    snprintf(module, sizeof(module), "%s/mod", root);
    snprintf(cmd, sizeof(cmd),
             "rm -rf %s && mkdir -p %s/sub %s/empty && "
             "printf 'abc' > %s/a.bin && printf '12345' > %s/sub/b.bin && "
             "ln -s a.bin %s/link && touch -t 202401010000.00 %s/a.bin && "
             "touch -t 202401020304.05 %s/sub/b.bin",
             root, module, module, module, module, module, module, module);
    if (system(cmd) != 0) { CHECK(0, "metrics fixture setup"); return; }
    char newest[384];
    snprintf(newest, sizeof(newest), "%s/sub/b.bin", module);
    struct stat nst;
    long long bytes = -1, mtime = -1;
    CHECK(srm_module_dir_metrics(module, &bytes, &mtime) == 0, "metrics read");
    CHECK(bytes == 8, "metrics counts regular files only and skips symlinks");
    CHECK(stat(newest, &nst) == 0 && mtime == (long long)nst.st_mtime,
          "metrics reports newest file mtime");
    char empty[320];
    snprintf(empty, sizeof(empty), "%s/empty", module);
    bytes = -1; mtime = -1;
    CHECK(srm_module_dir_metrics(empty, &bytes, &mtime) == 0 && bytes == 0 && mtime == 0,
          "metrics empty module");
    snprintf(cmd, sizeof(cmd), "chmod 000 %s", module);
    if (system(cmd) == 0 && geteuid() != 0) {
        CHECK(srm_module_dir_metrics(module, &bytes, &mtime) == -1,
              "metrics unreadable module root is not reported as zero");
    }
    snprintf(cmd, sizeof(cmd), "chmod 755 %s && rm -rf %s", module, root);
    if (system(cmd) != 0) { /* cleanup is best effort */ }
}

static void test_module_install_parity(void) {
    char base_c[256], base_s[256], root_c[300], root_s[300], src[256], cmd[1024], err[128] = {0};
    int pid = (int)getpid();
    snprintf(base_c, sizeof(base_c), "/tmp/srm-par-c-%d", pid);
    snprintf(base_s, sizeof(base_s), "/tmp/srm-par-s-%d", pid);
    snprintf(root_c, sizeof(root_c), "%s/modules", base_c);
    snprintf(root_s, sizeof(root_s), "%s/modules", base_s);
    snprintf(src, sizeof(src), "/tmp/srm-par-src-%d", pid);
    snprintf(cmd, sizeof(cmd), "rm -rf %s %s %s && mkdir -p %s/system/bin %s %s %s",
             base_c, base_s, src, src, src, root_c, root_s);
    if (system(cmd) != 0) { CHECK(0, "parity fixture setup"); return; }
    snprintf(cmd, sizeof(cmd),
             "printf 'id=parity\\nname=Parity\\nversion=1.0\\nversionCode=1\\n' > %s/module.prop",
             src);
    if (system(cmd) != 0) { CHECK(0, "parity prop"); return; }
    snprintf(cmd, sizeof(cmd), "printf 'payload\\n' > %s/system/bin/p", src);
    if (system(cmd) != 0) { CHECK(0, "parity payload"); return; }

    /* Fallback: in-process copy. */
    CHECK(srm_module_install(root_c, src, "uid=2000", err, sizeof(err)) == 0,
          "parity: fallback install");

    /* Device path: the exact script srmd runs, executed by a shell. */
    char script[SRM_MAX_LINE * 3];
    err[0] = 0;
    CHECK(srm_module_install_script(root_s, src, "uid=2000", script, sizeof(script), err,
                                    sizeof(err)) == 0,
          "parity: script built");
    CHECK(system(script) == 0, "parity: script install");

    char dir_c[512], dir_s[512];
    snprintf(dir_c, sizeof(dir_c), "%s/parity", root_c);
    snprintf(dir_s, sizeof(dir_s), "%s/parity", root_s);
    struct srm_module_prop pc, ps;
    CHECK(srm_module_prop_read(dir_c, &pc) == 0, "parity: fallback prop");
    CHECK(srm_module_prop_read(dir_s, &ps) == 0, "parity: script prop");
    CHECK(!strcmp(pc.id, ps.id) && !strcmp(pc.version, ps.version), "parity: prop matches");

    char f_c[600], f_s[600];
    snprintf(f_c, sizeof(f_c), "%s/system/bin/p", dir_c);
    snprintf(f_s, sizeof(f_s), "%s/system/bin/p", dir_s);
    struct stat st_c, st_s;
    CHECK(stat(f_c, &st_c) == 0 && stat(f_s, &st_s) == 0, "parity: payload present both ways");
    CHECK((st_c.st_mode & 07777) == (st_s.st_mode & 07777), "parity: payload mode matches");
    snprintf(f_c, sizeof(f_c), "%s/module.prop", dir_c);
    snprintf(f_s, sizeof(f_s), "%s/module.prop", dir_s);
    CHECK(stat(f_c, &st_c) == 0 && stat(f_s, &st_s) == 0, "parity: prop present both ways");
    CHECK((st_c.st_mode & 07777) == (st_s.st_mode & 07777), "parity: prop mode matches");

    char m_c[700], m_s[700], body_c[64] = {0}, body_s[64] = {0};
    snprintf(f_c, sizeof(f_c), "%s/srm_install.txt", dir_c);
    snprintf(f_s, sizeof(f_s), "%s/srm_install.txt", dir_s);
    CHECK(access(f_c, F_OK) != 0 && access(f_s, F_OK) != 0,
          "parity: marker is not inside the module directory");
    snprintf(m_c, sizeof(m_c), "%s/module_meta/parity/srm_install.txt", base_c);
    snprintf(m_s, sizeof(m_s), "%s/module_meta/parity/srm_install.txt", base_s);
    FILE *fc = fopen(m_c, "re");
    FILE *fs = fopen(m_s, "re");
    CHECK(fc && fs, "parity: marker present outside module directory both ways");
    if (fc) { if (!fgets(body_c, sizeof(body_c), fc)) body_c[0] = 0; fclose(fc); }
    if (fs) { if (!fgets(body_s, sizeof(body_s), fs)) body_s[0] = 0; fclose(fs); }
    CHECK(!strcmp(body_c, body_s), "parity: marker text matches");
    struct stat mst_c, mst_s;
    CHECK(stat(m_c, &mst_c) == 0 && stat(m_s, &mst_s) == 0 &&
              (mst_c.st_mode & 07777) == 0644 && (mst_s.st_mode & 07777) == 0644,
          "parity: marker mode matches");

    /* Same downgrade rule on both paths. */
    snprintf(cmd, sizeof(cmd),
             "printf 'id=parity\\nname=Parity\\nversion=0.5\\nversionCode=0\\n' > %s/module.prop",
             src);
    if (system(cmd) != 0) CHECK(0, "parity downgrade fixture");
    err[0] = 0;
    CHECK(srm_module_install(root_c, src, "uid=2000", err, sizeof(err)) == -1,
          "parity: fallback refuses downgrade");
    CHECK(strstr(err, "downgrade") != NULL, "parity: fallback downgrade reason");
    err[0] = 0;
    CHECK(srm_module_install_script(root_s, src, "uid=2000", script, sizeof(script), err,
                                    sizeof(err)) == -1,
          "parity: script refuses downgrade");
    CHECK(strstr(err, "downgrade") != NULL, "parity: script downgrade reason");

    /* Empty id is refused by both before any write. */
    snprintf(cmd, sizeof(cmd), "printf 'id=bad/../x\\nname=B\\nversion=1\\nversionCode=1\\n' > %s/module.prop",
             src);
    if (system(cmd) != 0) CHECK(0, "parity bad-id fixture");
    err[0] = 0;
    CHECK(srm_module_install(root_c, src, "uid=2000", err, sizeof(err)) == -1,
          "parity: fallback refuses bad id");
    err[0] = 0;
    CHECK(srm_module_install_script(root_s, src, "uid=2000", script, sizeof(script), err,
                                    sizeof(err)) == -1,
          "parity: script refuses bad id");

    snprintf(cmd, sizeof(cmd), "rm -rf %s %s %s", base_c, base_s, src);
    if (system(cmd) != 0) { /* cleanup is best effort */ }
}

static void write_fixture_file(const char *path, const char *text) {
    FILE *f = fopen(path, "w");
    if (f) {
        fputs(text, f);
        fclose(f);
    }
}

static void test_module_metamodule_hooks(void) {
    int pid = (int)getpid();
    char base[128], root[160], cfg[128], meta_src[128], reg_src[128];
    char meta_marker[128], reg_marker[128], cmd[1024], err[128] = {0};
    char path[512], script[512];
    snprintf(base, sizeof(base), "/tmp/srm-meta-root-%d", pid);
    snprintf(root, sizeof(root), "%s/modules", base);
    snprintf(cfg, sizeof(cfg), "/tmp/srm-meta-cfg-%d", pid);
    snprintf(meta_src, sizeof(meta_src), "/tmp/srm-meta-src-%d", pid);
    snprintf(reg_src, sizeof(reg_src), "/tmp/srm-reg-src-%d", pid);
    snprintf(meta_marker, sizeof(meta_marker), "/tmp/srm-meta-hook-%d", pid);
    snprintf(reg_marker, sizeof(reg_marker), "/tmp/srm-reg-uninst-%d", pid);
    snprintf(cmd, sizeof(cmd),
             "rm -rf %s %s %s %s %s %s %s && mkdir -p %s %s/metaone %s %s %s/regtwo/persist",
             base, root, cfg, meta_src, reg_src, meta_marker, reg_marker,
             root, root, meta_src, reg_src, cfg);
    if (system(cmd) != 0) { CHECK(0, "metamodule fixture setup"); return; }
    snprintf(path, sizeof(path), "%s/metaone/module.prop", root);
    write_fixture_file(path, "id=metaone\nname=Meta One\nversion=1.0\nversionCode=1\nmetamodule=1\n");
    snprintf(script, sizeof(script),
             "#!/bin/sh\nprintf '%%s:%%s\\n' \"$KSU_MODULE\" \"$MODULE_ID\" >> %s\n", meta_marker);
    snprintf(path, sizeof(path), "%s/metaone/metauninstall.sh", root);
    write_fixture_file(path, script);
    snprintf(path, sizeof(path), "%s/module.prop", meta_src);
    write_fixture_file(path, "id=metathree\nname=Meta Three\nversion=1.0\nversionCode=1\nmetamodule=1\n");
    snprintf(path, sizeof(path), "%s/module.prop", reg_src);
    write_fixture_file(path, "id=regtwo\nname=Reg Two\nversion=1.0\nversionCode=1\n");
    snprintf(script, sizeof(script), "#!/bin/sh\ntouch %s\n", reg_marker);
    snprintf(path, sizeof(path), "%s/uninstall.sh", reg_src);
    write_fixture_file(path, script);
    snprintf(path, sizeof(path), "%s/regtwo/persist/key1", cfg);
    write_fixture_file(path, "v");
    setenv("SRM_MODULE_CONFIG_DIR", cfg, 1);

    char found[SRM_ID_MAX] = {0};
    CHECK(srm_module_find_metamodule(root, found, sizeof(found)) == 0 &&
              !strcmp(found, "metaone"),
          "find active metamodule");
    CHECK(srm_module_is_metamodule((snprintf(cmd, sizeof(cmd), "%s/metaone", root), cmd)) == 1,
          "module.prop metamodule=1 marks a metamodule");

    err[0] = 0;
    CHECK(srm_module_install(root, meta_src, "uid=2000", err, sizeof(err)) == -1,
          "second metamodule install refused");
    CHECK(strstr(err, "metamodule") != NULL, "second metamodule reason names metamodule");
    CHECK(access("/tmp/srm-meta-nope", F_OK) != 0, "sanity");
    snprintf(cmd, sizeof(cmd), "%s/metaone/metauninstall.sh", root);
    char meta_script[SRM_PATH_MAX] = {0}, meta_id[SRM_ID_MAX] = {0};
    CHECK(srm_module_removal_hook(root, "regtwo", meta_id, sizeof(meta_id),
                                  meta_script, sizeof(meta_script)) == 1,
          "removal hook resolves while regular module is absent");

    /* Regular module installs next to the metamodule and its removal runs the
     * metamodule's metauninstall.sh with KSU_MODULE/MODULE_ID before uninstall. */
    err[0] = 0;
    CHECK(srm_module_install(root, reg_src, "uid=2000", err, sizeof(err)) == 0,
          "regular module installs with metamodule present");
    CHECK(srm_module_removal_hook(root, "regtwo", meta_id, sizeof(meta_id),
                                  meta_script, sizeof(meta_script)) == 1 &&
              !strcmp(meta_id, "metaone") &&
              !strcmp(meta_script, (snprintf(cmd, sizeof(cmd), "%s/metaone/metauninstall.sh", root), cmd)),
          "removal hook resolves active metamodule script");
    CHECK(srm_module_remove(root, "regtwo", 1, err, sizeof(err)) == 0,
          "regular module removal succeeds");
    char buf[256] = {0};
    FILE *mf = fopen(meta_marker, "r");
    if (mf) {
        if (!fgets(buf, sizeof(buf), mf)) buf[0] = 0;
        fclose(mf);
    }
    CHECK(!strcmp(buf, "metaone:regtwo\n"), "metauninstall.sh got KSU_MODULE and MODULE_ID");
    CHECK(access(reg_marker, F_OK) == 0, "module uninstall.sh still runs after metauninstall");
    snprintf(cmd, sizeof(cmd), "%s/regtwo", cfg);
    CHECK(access(cmd, F_OK) != 0, "module configs cleared on removal");

    /* Removing the metamodule itself does not run its metauninstall.sh. */
    CHECK(srm_module_remove(root, "metaone", 1, err, sizeof(err)) == 0,
          "metamodule removal succeeds");
    memset(buf, 0, sizeof(buf));
    mf = fopen(meta_marker, "r");
    if (mf) {
        if (!fgets(buf, sizeof(buf), mf)) buf[0] = 0;
        fclose(mf);
    }
    CHECK(!strcmp(buf, "metaone:regtwo\n"), "metauninstall.sh not run for the metamodule itself");
    CHECK(srm_module_install(root, meta_src, "uid=2000", err, sizeof(err)) == 0,
          "first metamodule installs after the old one is removed");

    unsetenv("SRM_MODULE_CONFIG_DIR");
    snprintf(cmd, sizeof(cmd), "rm -rf %s %s %s %s %s %s", base, cfg, meta_src, reg_src,
             meta_marker, reg_marker);
    if (system(cmd) != 0) { /* cleanup is best effort */ }
}

static void test_profiles(void) {
    struct srm_root_profile p;
    srm_root_profile_defaults(&p);
    CHECK(p.uid == 0 && p.gid == 0 && p.groups_count == 1 && p.groups[0] == 0,
          "default profile identity");
    CHECK(p.caps == srm_caps_full(), "default profile caps");
    CHECK(!strcmp(p.context, "u:r:su:s0"), "default profile context");
    CHECK(p.namespaces == SRM_NS_INHERITED && p.flags == 0, "default profile ns/flags");
    CHECK(srm_profile_key_valid("default") == 1 && srm_profile_key_valid("com.termux") == 1,
          "profile keys valid");
    CHECK(srm_profile_key_valid("shell") == 0 && srm_profile_key_valid("") == 0 &&
              srm_profile_key_valid("a/b") == 0,
          "invalid profile keys rejected");

    char err[160] = {0};
    CHECK(srm_root_profile_parse(&p,
          "uid=2000;gid=2000;groups=3003,2000;caps=ff;ctx=u:r:su:s0;ns=individual;flags=no_new_privs",
          err, sizeof(err)) == 0, "parse full profile spec");
    CHECK(p.uid == 2000 && p.gid == 2000 && p.groups_count == 2 &&
              p.groups[0] == 2000 && p.groups[1] == 3003,
          "groups sorted");
    CHECK(p.caps == 0xff && p.namespaces == SRM_NS_INDIVIDUAL &&
              p.flags == SRM_PROFILE_FLAG_NO_NEW_PRIVS,
          "profile caps/ns/flags parsed");
    CHECK(srm_root_profile_parse(&p, "uid=1 gid=2 groups=- ns=global ctx=u:r:su:s0",
                                 err, sizeof(err)) == 0 &&
              p.groups_count == 0 && p.namespaces == SRM_NS_GLOBAL,
          "space-separated spec and empty groups");
    CHECK(srm_root_profile_parse(&p, "caps=full", err, sizeof(err)) == 0 &&
              p.caps == srm_caps_full(),
          "caps=full accepted");
    CHECK(srm_root_profile_parse(&p, "uid=100000", err, sizeof(err)) != 0,
          "uid out of range rejected");
    CHECK(srm_root_profile_parse(&p, "gid=100000", err, sizeof(err)) != 0,
          "gid out of range rejected");
    CHECK(srm_root_profile_parse(&p, "groups=1,x", err, sizeof(err)) != 0,
          "bad group rejected");
    CHECK(srm_root_profile_parse(&p,
          "groups=0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25,26,27,28,29,30,31,32",
          err, sizeof(err)) != 0, "too many groups rejected");
    CHECK(srm_root_profile_parse(&p, "caps=10000000000000000", err, sizeof(err)) != 0,
          "caps overflow rejected");
    CHECK(srm_root_profile_parse(&p, "ctx=u:su", err, sizeof(err)) != 0,
          "short context rejected");
    CHECK(srm_root_profile_parse(&p, "ctx=u:r:bad ctx", err, sizeof(err)) != 0,
          "context with space rejected");
    CHECK(srm_root_profile_parse(&p, "ns=host", err, sizeof(err)) != 0,
          "bad namespace rejected");
    CHECK(srm_root_profile_parse(&p, "flags=2", err, sizeof(err)) != 0,
          "unknown flag rejected");
    CHECK(srm_root_profile_parse(&p, "other=1", err, sizeof(err)) != 0,
          "unknown field rejected");

    CHECK(srm_root_profile_parse(&p,
          "uid=2000 gid=2000 groups=3003,2000 caps=ff ctx=u:r:su:s0 ns=individual flags=1",
          err, sizeof(err)) == 0, "profile for line format");
    char line[512];
    CHECK(srm_profile_line("com.termux", &p, 1, line, sizeof(line)) == 0 &&
              strstr(line, "com.termux custom=1 uid=2000 gid=2000 groups=2000,3003 ") &&
              strstr(line, "caps=ff ctx=u:r:su:s0 ns=individual flags=1"),
          "profile line format");

    char path[256], badpath[256];
    int pid = (int)getpid();
    snprintf(path, sizeof(path), "/tmp/srm-test-profiles-%d.conf", pid);
    snprintf(badpath, sizeof(badpath), "/tmp/srm-test-profiles-bad-%d.conf", pid);
    unlink(path);
    unlink(badpath);
    struct srm_profiles ps;
    srm_profiles_init(&ps);
    CHECK(srm_profiles_load(&ps, path, err, sizeof(err)) == 0 && ps.count == 0,
          "missing profile store loads empty");
    struct srm_root_profile defp;
    srm_root_profile_defaults(&defp);
    defp.uid = 2000;
    defp.gid = 2000;
    defp.groups_count = 1;
    defp.groups[0] = 2000;
    defp.caps = 0xff;
    CHECK(srm_profiles_set(&ps, "default", &defp) == 0, "set default profile");
    struct srm_root_profile appp;
    CHECK(srm_root_profile_parse(&appp,
          "uid=0 gid=0 groups=0 caps=ff ctx=u:r:su:s0 ns=global flags=no_new_privs",
          err, sizeof(err)) == 0, "parse app profile");
    CHECK(srm_profiles_set(&ps, "com.termux", &appp) == 0, "set app profile");
    CHECK(srm_profiles_save(&ps, path) == 0, "save profile store");
    struct stat st;
    CHECK(stat(path, &st) == 0 && (st.st_mode & 0777) == 0600, "profile store mode 0600");
    struct srm_profiles q;
    srm_profiles_init(&q);
    CHECK(srm_profiles_load(&q, path, err, sizeof(err)) == 0 && q.count == 2,
          "reload profile store");
    struct srm_root_profile rp;
    srm_profiles_resolve(&q, "com.termux", &rp);
    CHECK(rp.namespaces == SRM_NS_GLOBAL &&
              (rp.flags & SRM_PROFILE_FLAG_NO_NEW_PRIVS) && rp.caps == 0xff,
          "profile reload value");
    srm_profiles_resolve(&q, "com.unknown", &rp);
    CHECK(rp.uid == 2000 && rp.gid == 2000, "unknown app falls back to stored default");
    CHECK(srm_profiles_remove(&q, "com.termux") == 1, "remove app profile");
    CHECK(srm_profiles_remove(&q, "com.termux") == 0, "remove missing profile");
    srm_profiles_resolve(&q, "com.termux", &rp);
    CHECK(rp.uid == 2000, "removed profile falls back to default");
    srm_profiles_free(&q);
    srm_profiles_free(&ps);
    FILE *bf = fopen(badpath, "w");
    if (bf) {
        fputs("profile com.termux uid=2000;bad-field=1\n", bf);
        fclose(bf);
    }
    srm_profiles_init(&q);
    CHECK(srm_profiles_load(&q, badpath, err, sizeof(err)) != 0 && err[0],
          "corrupt profile store rejected with error");
    srm_profiles_free(&q);
    unlink(path);
    unlink(badpath);

    struct srm_su_opts o;
    srm_su_opts_init(&o);
    CHECK(!strcmp(o.shell, "/system/bin/sh") && !o.identity && !o.login,
          "su opts defaults");
    o.identity = 1;
    o.has_uid = 1;
    o.uid = 0;
    o.groups_count = 2;
    o.groups[0] = 100;
    o.groups[1] = 101;
    o.has_context = 1;
    snprintf(o.context, sizeof(o.context), "u:r:su:s0");
    o.login = 1;
    o.preserve_env = 1;
    o.mount_master = 1;
    o.no_new_privs = 1;
    snprintf(o.shell, sizeof(o.shell), "/system/bin/sh");
    char payload[2048];
    const char *cmd_in = "printf '%s\\n' hi; echo line2";
    CHECK(srm_su_encode_payload(&o, cmd_in, payload, sizeof(payload)) == 0,
          "su payload encode");
    struct srm_su_opts d;
    const char *cmd_out = NULL;
    CHECK(srm_su_decode_payload(payload, &d, &cmd_out) == 1 &&
              !strcmp(cmd_out, cmd_in),
          "su payload decode and command");
    CHECK(d.identity && d.has_uid && d.uid == 0 && d.groups_count == 2 &&
              d.groups[0] == 100 && d.groups[1] == 101 && d.has_context &&
              d.login && d.preserve_env && d.mount_master && d.no_new_privs &&
              !strcmp(d.context, "u:r:su:s0"),
          "su payload fields roundtrip");
    CHECK(srm_su_decode_payload("echo legacy", &d, &cmd_out) == 0,
          "legacy command is not a su payload");
    CHECK(srm_su_decode_payload("\x1eSRM_SU1\nidentity=1 uid=999999\nid", &d, &cmd_out) == -1,
          "malformed su payload rejected");
    struct srm_su_opts bad = o;
    snprintf(bad.shell, sizeof(bad.shell), "/system/bin/sh -i");
    CHECK(srm_su_opts_valid(&bad, err, sizeof(err)) != 0, "shell with whitespace rejected");
    snprintf(bad.shell, sizeof(bad.shell), "/system/bin/sh");
    snprintf(bad.context, sizeof(bad.context), "u:r:bad ctx");
    CHECK(srm_su_opts_valid(&bad, err, sizeof(err)) != 0, "bad option context rejected");

    /* Resolution precedence: profile first, explicit identity/overrides after. */
    struct srm_profiles rps;
    srm_profiles_init(&rps);
    struct srm_root_profile base;
    CHECK(srm_root_profile_parse(&base,
          "uid=2000;gid=2000;groups=2000,3003;caps=ff;ctx=u:r:su:s0;ns=individual;flags=1",
          err, sizeof(err)) == 0, "base resolve profile");
    CHECK(srm_profiles_set(&rps, "com.termux", &base) == 0, "store resolve profile");
    struct srm_su_opts noopts;
    srm_su_opts_init(&noopts);
    struct srm_su_exec ex;
    srm_su_resolve(&rps, "com.termux", &noopts, 4242, &ex);
    CHECK(ex.uid == 2000 && ex.gid == 2000 && ex.groups_count == 2 &&
              ex.groups[0] == 2000 && ex.groups[1] == 3003 && ex.caps == 0xff &&
              !strcmp(ex.context, "u:r:su:s0") && ex.namespaces == SRM_NS_INDIVIDUAL &&
              (ex.flags & SRM_PROFILE_FLAG_NO_NEW_PRIVS) && ex.caller_pid == 4242 &&
              !ex.login && !ex.preserve_env && !strcmp(ex.shell, "/system/bin/sh"),
          "resolve uses app profile defaults");
    struct srm_su_opts io;
    srm_su_opts_init(&io);
    io.identity = 1;
    io.has_uid = 1;
    io.uid = 0;
    io.groups_count = 2;
    io.groups[0] = 100;
    io.groups[1] = 101;
    srm_su_resolve(&rps, "com.termux", &io, 1, &ex);
    CHECK(ex.uid == 0 && ex.gid == 100 && ex.groups_count == 2 &&
              ex.groups[0] == 100 && ex.groups[1] == 101,
          "identity: gid defaults to first supplementary group");
    struct srm_su_opts go;
    srm_su_opts_init(&go);
    go.identity = 1;
    go.has_gid = 1;
    go.gid = 5;
    srm_su_resolve(&rps, "com.termux", &go, 1, &ex);
    CHECK(ex.uid == 2000 && ex.gid == 5 && ex.groups_count == 0,
          "-g only: keeps profile uid, clears supplementary groups");
    struct srm_su_opts ov;
    srm_su_opts_init(&ov);
    ov.login = 1;
    ov.preserve_env = 1;
    ov.mount_master = 1;
    ov.no_new_privs = 1;
    ov.has_context = 1;
    snprintf(ov.context, sizeof(ov.context), "u:r:su:s0");
    snprintf(ov.shell, sizeof(ov.shell), "/system/bin/sh");
    srm_su_resolve(&rps, "com.termux", &ov, 0, &ex);
    CHECK(ex.namespaces == SRM_NS_GLOBAL && ex.login && ex.preserve_env &&
              (ex.flags & SRM_PROFILE_FLAG_NO_NEW_PRIVS),
          "mount-master and flags override profile");
    srm_su_resolve(&rps, "com.absent", &noopts, 0, &ex);
    CHECK(ex.uid == 0 && ex.gid == 0 && ex.groups_count == 1 && ex.groups[0] == 0 &&
              ex.caps == srm_caps_full() && ex.namespaces == SRM_NS_INHERITED &&
              ex.flags == 0 && ex.caller_pid == 0,
          "absent profile resolves to built-in default");
    srm_profiles_free(&rps);

    struct srm_request r;
    const char *pline = "SRM1 00000000000000000000000000000000 2000 profile-set "
                        "com.termux uid=2000;gid=2000;groups=2000\n";
    CHECK(srm_request_parse(pline, &r) == 0 && !strcmp(r.op, "profile-set") &&
              !strcmp(r.arg1, "com.termux") &&
              !strcmp(r.cmd, "uid=2000;gid=2000;groups=2000"),
          "profile-set payload parsed");
    CHECK(srm_request_parse("SRM1 - 2000 profile-set com.termux\n", &r) != 0,
          "profile-set without spec rejected");
}

int main(void) {
    test_token();
    test_policy();
    test_peer_identity();
    test_tcp_peer_uid();
    test_module_meta();
    test_module_props_extra();
    test_module_lifecycle();
    test_module_metrics();
    test_module_install_parity();
    test_module_metamodule_hooks();
    test_proto();
    test_profiles();
    printf("%s: %d checks, %d failures\n", failures ? "test_srm FAILED" : "test_srm ok",
           checks, failures);
    return failures ? 1 : 0;
}
