#!/bin/sh
# Integration test for srmd/srm. Runs the daemon with --allow-unpriv so an
# unprivileged test account can exercise IPC, policy, sessions and modules.
# The privilege escalation itself (setuid(0)) is NOT exercised here: that needs
# a real uid-0 daemon, which only an authenticated GhostLock root session can
# provide. See docs/M2-root-backend.md for the device-side procedure.
set -u
SRMD=${1:-./srmd}
SRM=${2:-./srm}
TMP=$(mktemp -d /tmp/srm-int.XXXXXX) || exit 1
fail=0
note() { echo "[int] $*"; }
bad()  { echo "[int] FAIL: $*"; fail=1; }
# A daemon writes its token before it binds, so token presence alone does not
# mean the transport is up yet; wait for both before a client connects.
wait_ready() { # $1 = db dir
  local n=0
  while [ $n -lt 100 ]; do
    if [ -f "$1/srmd.token" ] && SRM_DB="$1" "$SRM" ping >/dev/null 2>&1; then return 0; fi
    sleep 0.1; n=$((n+1))
  done
  return 1
}

SRM_DB="$TMP/db"
export SRM_DB
mkdir -p "$SRM_DB"

"$SRMD" --db "$SRM_DB" --allow-unpriv --ttl 60 2>"$TMP/srmd.err" &
DAEMON=$!
DAEMON2=
DAEMON3=
DAEMON5=
DAEMON6=
DAEMON8=
DAEMON9=
DAEMON10=
DAEMON11=
DAEMON12=
DAEMON13=
DAEMON14=
DAEMONZK=
DAEMONR=
trap 'kill $DAEMON 2>/dev/null; [ -n "$DAEMON2" ] && kill $DAEMON2 2>/dev/null; [ -n "$DAEMON3" ] && kill $DAEMON3 2>/dev/null; [ -n "$DAEMON5" ] && kill $DAEMON5 2>/dev/null; [ -n "$DAEMON6" ] && kill $DAEMON6 2>/dev/null; [ -n "$DAEMON8" ] && kill $DAEMON8 2>/dev/null; [ -n "$DAEMON9" ] && kill $DAEMON9 2>/dev/null; [ -n "$DAEMON10" ] && kill $DAEMON10 2>/dev/null; [ -n "$DAEMON11" ] && kill $DAEMON11 2>/dev/null; [ -n "$DAEMON12" ] && kill $DAEMON12 2>/dev/null; [ -n "$DAEMON13" ] && kill $DAEMON13 2>/dev/null; [ -n "$DAEMON14" ] && kill $DAEMON14 2>/dev/null; [ -n "$DAEMONZK" ] && kill $DAEMONZK 2>/dev/null; [ -n "$DAEMONR" ] && kill $DAEMONR 2>/dev/null; for d in 401 47 53 61 71 72 73 81 8183 8284 8285; do pkill -x -f "sleep $d" 2>/dev/null; done; rm -rf "$TMP"' EXIT

wait_ready "$SRM_DB" || bad "daemon never became ready"
[ -f "$SRM_DB/srmd.token" ] || bad "daemon never wrote a token"

note "ping"
"$SRM" ping >"$TMP/ping.out" 2>&1 || bad "ping failed"
grep -q pong "$TMP/ping.out" || bad "no pong"

note "a state directory that cannot be created names the path and the errno"
: >"$TMP/afile"
if "$SRMD" --db "$TMP/afile/sub" --allow-unpriv >"$TMP/dbfail.out" 2>&1; then
  bad "daemon started with an unusable state directory"
fi
grep -q "cannot create state directory" "$TMP/dbfail.out" || bad "state-dir failure is not named"
grep -q "$TMP/afile/sub" "$TMP/dbfail.out" || bad "state-dir failure does not name the path"
grep -q "errno 20" "$TMP/dbfail.out" || bad "state-dir failure does not carry the errno"
grep -q "no access to" "$TMP/dbfail.out" || bad "state-dir failure does not name the access problem"

note "deny by default"
"$SRM" auth com.example.app >"$TMP/auth1.out" 2>&1
grep -q "deny" "$TMP/auth1.out" || bad "expected deny before grant"

note "identity is the peer connection, not a claimed uid (spoof rejection)"
SRM_AS_UID=10123 "$SRM" auth com.example.app >"$TMP/spoof.out" 2>&1 && bad "a claimed uid that differs from the connection was accepted"
grep -q "uid mismatch" "$TMP/spoof.out" || bad "spoofed uid not rejected ($(cat "$TMP/spoof.out"))"

note "an unconsented package gets an explicit, actionable denial"
"$SRM" open com.example.unconsented >"$TMP/denyopen.out" 2>&1 && bad "unconsented open succeeded"
grep -q "no grant for this app" "$TMP/denyopen.out" || bad "denial is not actionable ($(cat "$TMP/denyopen.out"))"

note "grant + auth"
"$SRM" grant com.example.app >"$TMP/grant.out" 2>&1 || bad "grant failed"
"$SRM" auth com.example.app >"$TMP/auth2.out" 2>&1
grep -q "allow" "$TMP/auth2.out" || bad "expected allow after grant"
grep -q "uid $(id -u) pkg com.example.app" "$SRM_DB/policy.conf" || bad "policy not persisted"

note "session + shell over SCM_RIGHTS"
SRM_PKG=com.example.app "$SRM" su -c 'echo SRM_SHELL_OK; id -u' >"$TMP/su.out" 2>&1
grep -q SRM_SHELL_OK "$TMP/su.out" || bad "shell did not run (output: $(cat "$TMP/su.out"))"
# A multiline command must survive the one-line wire protocol, and the shell's
# exit status must reach the caller (the module WebUI bridge depends on both).
SRM_PKG=com.example.app "$SRM" su -c 'echo SRM_MULTI_1
printf "SRM_MULTI_2\n"
exit 7' >"$TMP/su_multi.out" 2>&1
rc=$?
[ "$rc" -eq 7 ] || bad "srm su did not propagate exit status (rc=$rc)"
grep -q SRM_MULTI_2 "$TMP/su_multi.out" || bad "multiline srm su command was truncated ($(cat "$TMP/su_multi.out"))"
"$SRM" sessions >"$TMP/sessions.out" 2>&1
grep -q "count=0" "$TMP/sessions.out" || bad "a finished su left its session behind ($(cat "$TMP/sessions.out"))"

note "unauthorized package cannot open a session"
SRM_PKG=com.other.app "$SRM" su -c 'echo SHOULD_NOT_RUN' >"$TMP/su2.out" 2>&1
grep -q SHOULD_NOT_RUN "$TMP/su2.out" && bad "unauthorized shell ran"
grep -q "denied" "$TMP/su2.out" || bad "denial not reported"

note "revoke closes sessions"
"$SRM" open com.example.app >"$TMP/opensess.out" 2>&1 || bad "opening a session failed ($(cat "$TMP/opensess.out"))"
"$SRM" sessions >"$TMP/sessions2.out" 2>&1
grep -q "count=1" "$TMP/sessions2.out" || bad "open did not register a session"
"$SRM" revoke >"$TMP/revoke.out" 2>&1 || bad "revoke failed"
grep -q "sessions_closed=1" "$TMP/revoke.out" || bad "session not closed on revoke"
"$SRM" auth com.example.app >"$TMP/auth3.out" 2>&1
grep -q "deny" "$TMP/auth3.out" || bad "policy survived revoke"

note "root profiles: list, set, show, validation, reset, store mode"
"$SRM" profile list >"$TMP/proflist0.out" 2>&1 || bad "profile list failed"
grep -q "count=1 truncated=0 default custom=0 uid=0 gid=0 groups=0 caps=" "$TMP/proflist0.out" || bad "built-in default profile wrong ($(cat "$TMP/proflist0.out"))"
grep -q "ctx=u:r:su:s0 ns=inherit flags=0" "$TMP/proflist0.out" || bad "default profile context/ns wrong"
"$SRM" profile set com.example.prof 'uid=2000;gid=2000;groups=3003,2000;caps=ff;ctx=u:r:su:s0;ns=individual;flags=no_new_privs' >"$TMP/profset.out" 2>&1 || bad "profile set failed ($(cat "$TMP/profset.out"))"
grep -q "com.example.prof custom=1 uid=2000 gid=2000 groups=2000,3003 caps=ff ctx=u:r:su:s0 ns=individual flags=1" "$TMP/profset.out" || bad "profile set reply wrong ($(cat "$TMP/profset.out"))"
"$SRM" profile show com.example.prof >"$TMP/profshow.out" 2>&1 || bad "profile show failed"
grep -q "com.example.prof custom=1" "$TMP/profshow.out" || bad "profile show not custom"
[ "$(stat -c %a "$SRM_DB/profiles.conf" 2>/dev/null)" = "600" ] || bad "profiles.conf mode is not 0600"
grep -q "^profile com.example.prof uid=2000;gid=2000;groups=2000,3003;caps=ff;ctx=u:r:su:s0;ns=individual;flags=1$" "$SRM_DB/profiles.conf" || bad "profiles.conf record not canonical ($(cat "$SRM_DB/profiles.conf"))"
"$SRM" profile list >"$TMP/proflist1.out" 2>&1 || bad "profile list after set failed"
grep -q "default custom=0.*|com.example.prof custom=1" "$TMP/proflist1.out" || bad "profile list missing custom profile ($(cat "$TMP/proflist1.out"))"
"$SRM" profile set com.example.prof 'ctx=u:su' >"$TMP/profbad.out" 2>&1 && bad "invalid profile context accepted"
grep -q "invalid profile" "$TMP/profbad.out" || bad "invalid profile error not reported"
"$SRM" profile reset com.example.prof >"$TMP/profreset.out" 2>&1 || bad "profile reset failed"
grep -q "reset key=com.example.prof removed=1" "$TMP/profreset.out" || bad "profile reset reply wrong"
"$SRM" profile show com.example.prof >"$TMP/profshow2.out" 2>&1 || bad "profile show after reset failed"
grep -q "com.example.prof custom=0" "$TMP/profshow2.out" || bad "reset profile still custom"
"$SRM" profile set default 'uid=0 gid=0 groups=- ns=global' >"$TMP/profdefset.out" 2>&1 || bad "default profile set failed"
"$SRM" profile list >"$TMP/proflist2.out" 2>&1 || bad "profile list after default set failed"
grep -q "default custom=1 uid=0 gid=0 groups=- .* ns=global" "$TMP/proflist2.out" || bad "custom default profile not listed ($(cat "$TMP/proflist2.out"))"
"$SRM" profile reset default >"$TMP/profdefreset.out" 2>&1 || bad "default profile reset failed"
printf 'profile com.example.prof broken=1\n' > "$SRM_DB/profiles.conf"
if "$SRM" profile list >"$TMP/profcorrupt.out" 2>&1; then bad "corrupt profile store accepted"; fi
grep -q "root profile store is invalid" "$TMP/profcorrupt.out" || bad "corrupt profile store error not reported"
rm -f "$SRM_DB/profiles.conf"
"$SRM" profile list >"$TMP/proflist3.out" 2>&1 || bad "profile list after removing corrupt store failed"
grep -q "default custom=0" "$TMP/proflist3.out" || bad "default profile not restored"

note "modules: authorized session required"
SRC="$TMP/modsrc"
mkdir -p "$SRC/system/bin"
printf 'id=intdemo\nname=Int Demo\nversion=1.0\nversionCode=1\n' >"$SRC/module.prop"
printf '#!/system/bin/sh\necho hi\n' >"$SRC/system/bin/x.sh"
"$SRM" install "$SRC" >"$TMP/inst0.out" 2>&1 && bad "install ran without a session"
grep -q "authorized session" "$TMP/inst0.out" || bad "session requirement not reported"

"$SRM" grant com.example.app >/dev/null 2>&1
SRM_PKG=com.example.app "$SRM" open com.example.app >"$TMP/open2.out" 2>&1 || bad "open for modules failed"
SESS=$(sed -n 's/.*session=\([0-9]*\).*/\1/p' "$TMP/open2.out" | head -n1)
[ -n "${SESS:-}" ] || bad "no session id for module actions"
# The session records the kernel-reported peer pid, not a value the client chose.
grep -q "pid=[0-9]" "$TMP/open2.out" || bad "open reply carries no peer pid ($(cat "$TMP/open2.out"))"
SRM_SESSION="${SESS:-0}"
export SRM_SESSION
note "module session id: $SRM_SESSION"

note "modules: install, list, disable, enable, remove"
"$SRM" install "$SRC" >"$TMP/inst.out" 2>&1 || bad "install failed ($(cat "$TMP/inst.out"))"
"$SRM" modules >"$TMP/list.out" 2>&1
grep -q "intdemo:enabled:1.0" "$TMP/list.out" || bad "list missing module"

note "modules: metamodule flag, action.sh and webroot on demand"
EXTRA="$TMP/extrasrc"
WEBM="$TMP/webmodsrc"
mkdir -p "$EXTRA" "$WEBM/webroot/assets" "$WEBM/icon"
printf 'id=extramod\nname=Extra Meta\nversion=1.0\nversionCode=1\n' >"$EXTRA/module.prop"
printf '#!/system/bin/sh\necho metamount-host\n' >"$EXTRA/metamount.sh"
printf 'id=webmod\nname=Web Mod\nversion=1.0 beta\nversionCode=1\nwebuiIcon=icon/webui.png\nactionIcon=icon/action.png\nupdateJson=https://example.org/update.json\n' >"$WEBM/module.prop"
printf 'WEBUI_PNG\n' >"$WEBM/icon/webui.png"
printf 'ACTION_PNG\n' >"$WEBM/icon/action.png"
printf '#!/system/bin/sh\necho "ACTION_HOST uid=$(id -u) module=$KSU_MODULE late=$KSU_LATE_LOAD pwd=$(pwd)"\n' >"$WEBM/action.sh"
printf '<html>HOST_WEBUI_INDEX</html>\n' >"$WEBM/webroot/index.html"
printf 'HOST_WEBUI_ASSET\n' >"$WEBM/webroot/assets/app.js"
"$SRM" install "$EXTRA" >"$TMP/xinst1.out" 2>&1 || bad "extramod install failed ($(cat "$TMP/xinst1.out"))"
"$SRM" install "$WEBM" >"$TMP/xinst2.out" 2>&1 || bad "webmod install failed ($(cat "$TMP/xinst2.out"))"
"$SRM" modules >"$TMP/xlist.out" 2>&1
grep -q "extramod:enabled:1.0:metamodule" "$TMP/xlist.out" || bad "metamodule flag missing ($(cat "$TMP/xlist.out"))"
grep -q "webmod:enabled:1.0%20beta:action:webroot" "$TMP/xlist.out" || bad "action/webroot flags missing ($(cat "$TMP/xlist.out"))"
# KernelSU-Next exposes a WebUI only when webroot/index.html exists.
NOINDEX="$TMP/noindexsrc"
mkdir -p "$NOINDEX/webroot"
printf 'id=noindexmod\nname=No Index\nversion=1.0\nversionCode=1\n' >"$NOINDEX/module.prop"
printf 'NO_INDEX\n' >"$NOINDEX/webroot/notes.txt"
"$SRM" install "$NOINDEX" >"$TMP/niinst.out" 2>&1 || bad "no-index module install failed ($(cat "$TMP/niinst.out"))"
"$SRM" modules >"$TMP/nilist.out" 2>&1
grep -q "noindexmod:enabled:1.0" "$TMP/nilist.out" || bad "no-index module row missing ($(cat "$TMP/nilist.out"))"
grep -q "noindexmod:[^ ]*:webroot" "$TMP/nilist.out" && bad "webroot flag set without index.html ($(cat "$TMP/nilist.out"))"
"$SRM" webroot noindexmod index.html >"$TMP/niweb.out" 2>&1 && bad "webroot without index.html was served"
"$SRM" moduleinfo webmod >"$TMP/minfo.out" 2>&1 || bad "moduleinfo failed ($(cat "$TMP/minfo.out"))"
grep -q "id=webmod state=enabled version=1.0%20beta versionCode=1 name=Web%20Mod" "$TMP/minfo.out" || bad "moduleinfo fields missing ($(cat "$TMP/minfo.out"))"
grep -q "action=1 web=1" "$TMP/minfo.out" || bad "moduleinfo flags missing ($(cat "$TMP/minfo.out"))"
grep -q "webuiIcon=.*%2Ficon%2Fwebui.png actionIcon=.*%2Ficon%2Faction.png updateJson=https:%2F%2Fexample.org%2Fupdate.json" "$TMP/minfo.out" || bad "moduleinfo icons or updateJson missing ($(cat "$TMP/minfo.out"))"
grep -q " size=[0-9][0-9]* updatedAt=20[0-9][0-9]-[0-9][0-9]-[0-9][0-9]T" "$TMP/minfo.out" || bad "moduleinfo metrics missing ($(cat "$TMP/minfo.out"))"
"$SRM" disable webmod >/dev/null 2>&1 || bad "disable webmod failed"
"$SRM" webroot webmod index.html >"$TMP/xweb6.out" 2>&1 && bad "webroot of disabled module was served"
grep -q "module is disabled" "$TMP/xweb6.out" || bad "disabled webroot reason missing ($(cat "$TMP/xweb6.out"))"
"$SRM" enable webmod >/dev/null 2>&1 || bad "re-enable webmod failed"
"$SRM" action webmod >"$TMP/xact.out" 2>&1 || bad "action webmod failed ($(cat "$TMP/xact.out"))"
grep -q "ACTION_HOST uid=.* module=webmod late=1" "$TMP/xact.out" || bad "action output missing env ($(cat "$TMP/xact.out"))"
"$SRM" action extramod >"$TMP/xact2.out" 2>&1 && bad "action without action.sh accepted"
grep -q "has no action.sh" "$TMP/xact2.out" || bad "missing action.sh reason missing"
"$SRM" webroot webmod index.html >"$TMP/xweb.out" 2>&1 || bad "webroot index failed ($(cat "$TMP/xweb.out"))"
 grep -q "HOST_WEBUI_INDEX" "$TMP/xweb.out" || bad "webroot index content missing"
"$SRM" webroot webmod assets/app.js >"$TMP/xweb2.out" 2>&1 || bad "webroot asset failed ($(cat "$TMP/xweb2.out"))"
grep -q "HOST_WEBUI_ASSET" "$TMP/xweb2.out" || bad "webroot asset content missing"
"$SRM" webroot --base64 webmod assets/app.js >"$TMP/xweb3.b64" 2>&1 || bad "webroot base64 failed"
base64 -d "$TMP/xweb3.b64" >"$TMP/xweb3.out" 2>/dev/null || bad "webroot base64 decode failed"
grep -q "HOST_WEBUI_ASSET" "$TMP/xweb3.out" || bad "webroot base64 payload wrong"
"$SRM" webroot webmod ../module.prop >"$TMP/xweb4.out" 2>&1 && bad "webroot traversal accepted"
grep -q "invalid webroot path" "$TMP/xweb4.out" || bad "webroot traversal reason missing"
"$SRM" webroot extramod index.html >"$TMP/xweb5.out" 2>&1 && bad "webroot without webroot/ accepted"
grep -q "has no webroot" "$TMP/xweb5.out" || bad "missing webroot reason missing"
SRM_SESSION="" "$SRM" action webmod >"$TMP/xact3.out" 2>&1 && bad "action ran without a session"
grep -q "authorized session" "$TMP/xact3.out" || bad "action session requirement missing"
SRM_SESSION="" "$SRM" webroot webmod index.html >"$TMP/xweb7.out" 2>&1 && bad "webroot ran without a session"
grep -q "authorized session" "$TMP/xweb7.out" || bad "webroot session requirement missing"
"$SRM" remove extramod now >/dev/null 2>&1 || bad "remove extramod failed"
"$SRM" remove webmod now >/dev/null 2>&1 || bad "remove webmod failed"
"$SRM" remove noindexmod now >/dev/null 2>&1 || bad "remove noindexmod failed"

note "malformed and duplicate module metadata"
BAD="$TMP/badsrc"
mkdir -p "$BAD"
printf 'id=badnoversion\nname=No Version\nversionCode=1\n' >"$BAD/module.prop"
"$SRM" install "$BAD" >"$TMP/bad1.out" 2>&1 && bad "module without version accepted"
grep -q "module.prop missing or invalid" "$TMP/bad1.out" || bad "bad metadata reason missing"
printf 'id=badvcode\nname=Bad Code\nversion=1.0\nversionCode=abc\n' >"$BAD/module.prop"
"$SRM" install "$BAD" >"$TMP/bad2.out" 2>&1 && bad "non-numeric versionCode accepted"

OLD="$TMP/oldsrc"
mkdir -p "$OLD"
printf 'id=intdemo\nname=Int Demo\nversion=0.9\nversionCode=0\n' >"$OLD/module.prop"
"$SRM" install "$OLD" >"$TMP/down.out" 2>&1 && bad "downgrade install accepted"
grep -q "downgrade refused" "$TMP/down.out" || bad "downgrade reason missing"
NEW="$TMP/newsrc"
mkdir -p "$NEW/system/bin"
printf 'id=intdemo\nname=Int Demo\nversion=2.0\nversionCode=2\n' >"$NEW/module.prop"
printf '#!/system/bin/sh\necho v2\n' >"$NEW/system/bin/x.sh"
"$SRM" install "$NEW" >"$TMP/up.out" 2>&1 || bad "upgrade install refused"
"$SRM" modules >"$TMP/list1b.out" 2>&1
grep -q "intdemo:enabled:2.0" "$TMP/list1b.out" || bad "upgrade not reflected"

"$SRM" probe >"$TMP/probe.out" 2>&1 || bad "mount probe failed"
grep -q "mounted=" "$TMP/probe.out" || bad "mount probe produced no result"
note "mount probe: $(cat "$TMP/probe.out")"

"$SRM" disable intdemo >"$TMP/dis.out" 2>&1 || bad "disable failed"
"$SRM" modules >"$TMP/list2.out" 2>&1
grep -q "intdemo:disabled" "$TMP/list2.out" || bad "disable not reflected"
"$SRM" enable intdemo >"$TMP/en.out" 2>&1 || bad "enable failed"
"$SRM" remove intdemo now >"$TMP/rm.out" 2>&1 || bad "remove failed"
"$SRM" modules >"$TMP/list3.out" 2>&1
grep -q "count=0" "$TMP/list3.out" || bad "module still listed after removal"

note "a deferred removal completes at the next daemon start (M5 lifecycle)"
"$SRM" install "$SRC" >"$TMP/inst2.out" 2>&1 || bad "reinstall for deferred removal failed"
"$SRM" remove intdemo >"$TMP/rm2.out" 2>&1 || bad "deferred remove failed ($(cat "$TMP/rm2.out"))"
"$SRM" modules >"$TMP/list4.out" 2>&1
grep -q "intdemo:remove-pending" "$TMP/list4.out" || bad "deferred removal not listed as pending"
kill "$DAEMON" 2>/dev/null
n=0; while kill -0 "$DAEMON" 2>/dev/null && [ $n -lt 50 ]; do sleep 0.1; n=$((n+1)); done
rm -f "$SRM_DB/srmd.token"
"$SRMD" --db "$SRM_DB" --allow-unpriv --ttl 60 2>"$TMP/srmd.err2" &
DAEMON=$!
wait_ready "$SRM_DB" || bad "restarted daemon never became ready"
SRM_PKG=com.example.app "$SRM" open com.example.app >"$TMP/open3.out" 2>&1 || bad "open after restart failed"
SRM_SESSION=$(sed -n 's/.*session=\([0-9]*\).*/\1/p' "$TMP/open3.out" | head -n1)
export SRM_SESSION
"$SRM" modules >"$TMP/list5.out" 2>&1
grep -q "count=0" "$TMP/list5.out" || bad "deferred removal did not complete at restart ($(cat "$TMP/list5.out"))"
grep -q "op=module-remove-pending decision=allow" "$SRM_DB/audit.log" || bad "deferred removal completion not audited"
unset SRM_SESSION

note "audit log"
for want in "op=open decision=allow" "op=open decision=deny" "op=revoke" "op=module-install"; do
  grep -q "$want" "$SRM_DB/audit.log" || bad "audit missing: $want"
done
note "audit lines: $(wc -l < "$SRM_DB/audit.log" 2>/dev/null || echo 0)"

note "bad token is rejected"
cp "$SRM_DB/srmd.token" "$TMP/token.good"
printf '%s\n' "00000000000000000000000000000000" >"$SRM_DB/srmd.token"
"$SRM" ping >"$TMP/bad.out" 2>&1
grep -qi "authentication failed" "$TMP/bad.out" || bad "bad token not rejected"
cp "$TMP/token.good" "$SRM_DB/srmd.token"
"$SRM" ping >"$TMP/good.out" 2>&1 || bad "valid token stopped working"

note "another uid cannot be authorized without a root delegation"
"$SRM" grant 10123 com.example.other >"$TMP/fg0.out" 2>&1 && bad "foreign grant accepted at uid 2000"
grep -q "only uid 0 may authorize other uids" "$TMP/fg0.out" || bad "root-only refusal missing"
grep -q 10123 "$SRM_DB/policy.conf" && bad "refused grant still wrote policy"

note "authorizing another uid through the daemon's root delegation (M5)"
# The fake client stands in for the GhostLock A59 root client: it prints the uid
# it reaches, read from a file so the test can take the delegation away again.
FAKE="$TMP/fake_root_client"
UIDFILE="$TMP/fake_root_uid"
printf '0\n' >"$UIDFILE"
printf '#!/bin/sh\ncat "%s"\n' "$UIDFILE" >"$FAKE"
chmod 755 "$FAKE"
DB2="$TMP/db2"
mkdir -p "$DB2"
# --tcp 0 matches the device transport (loopback TCP, no SO_PEERCRED), where
# the request uid is the declared one and SRM_AS_UID can speak for another app.
SRM_DB="$DB2" "$SRMD" --db "$DB2" --allow-unpriv --ttl 60 --tcp 0 --root-exec "$FAKE" 2>"$TMP/srmd2.err" &
DAEMON2=$!
j=0
wait_ready "$DB2" || bad "daemon DB2 never listened"
[ -f "$DB2/srmd.token" ] || bad "second daemon never wrote a token"

SRM_DB="$DB2" "$SRM" grant 10123 com.example.other >"$TMP/fg1.out" 2>&1 || bad "delegated grant failed ($(cat "$TMP/fg1.out"))"
grep -q "via=root-delegation" "$TMP/fg1.out" || bad "delegated grant did not report provenance"
grep -q "uid 10123 pkg com.example.other allow" "$DB2/policy.conf" || bad "delegated grant not persisted"
SRM_DB="$DB2" SRM_AS_UID=10123 "$SRM" auth com.example.other >"$TMP/fg2.out" 2>&1
grep -q "allow uid=10123" "$TMP/fg2.out" || bad "granted uid is not allowed ($(cat "$TMP/fg2.out"))"
grep -q "op=grant decision=allow com.example.other via=root-delegation" "$DB2/audit.log" || bad "audit missing delegated grant"

note "denying another uid keeps the audit identity truthful"
SRM_DB="$DB2" "$SRM" deny 10123 com.example.other >"$TMP/fd1.out" 2>&1 || bad "delegated deny failed"
grep -q "uid 10123 pkg com.example.other deny" "$DB2/policy.conf" || bad "delegated deny not persisted"
SRM_DB="$DB2" SRM_AS_UID=10123 "$SRM" auth com.example.other >"$TMP/fd2.out" 2>&1
grep -q "deny uid=10123" "$TMP/fd2.out" || bad "denied uid still allowed"

note "revoking another uid"
SRM_DB="$DB2" "$SRM" revoke 10123 >"$TMP/fr1.out" 2>&1 || bad "delegated revoke failed ($(cat "$TMP/fr1.out"))"
grep -q "revoked uid=10123 rules=2" "$TMP/fr1.out" || bad "revoke did not clear both the grant and the veto ($(cat "$TMP/fr1.out"))"
grep -q 10123 "$DB2/policy.conf" && bad "revoked rule still in policy"
SRM_DB="$DB2" SRM_AS_UID=10123 "$SRM" auth com.example.other >"$TMP/fr2.out" 2>&1
grep -q "deny uid=10123" "$TMP/fr2.out" || bad "revoked uid still allowed"

note "delegation that cannot reach uid 0 is refused"
printf '2000\n' >"$UIDFILE"
SRM_DB="$DB2" "$SRM" grant 10124 com.example.second >"$TMP/fg3.out" 2>&1 && bad "grant accepted while delegation is not root"
grep -q "root client is uid 2000" "$TMP/fg3.out" || bad "refusal did not name the delegation state"
grep -q 10124 "$DB2/policy.conf" && bad "refused grant still wrote policy"

note "a killed root shell ends its session and drops its view (M5 termination)"
"$SRM" revoke >/dev/null 2>&1   # drop the session left open by the module section
"$SRM" grant com.example.app >/dev/null 2>&1
"$SRM" sessions >"$TMP/killpre.out" 2>&1
grep -q "count=0" "$TMP/killpre.out" || bad "sessions were open before the kill test"
# `srm su` opens its own session; killing the daemon's shell child must end it.
SRM_PKG=com.example.app "$SRM" su -c 'sleep 30' >"$TMP/killsu.out" 2>&1 &
SUPID=$!
sleep 2
KCHILD=$(pgrep -P $DAEMON | head -n1)
if [ -z "${KCHILD:-}" ]; then bad "daemon had no shell child to kill"; else kill -9 "$KCHILD" 2>/dev/null; fi
wait $SUPID 2>/dev/null
"$SRM" sessions >"$TMP/killsessions.out" 2>&1
grep -q "count=0" "$TMP/killsessions.out" || bad "session survived its shell being killed ($(cat "$TMP/killsessions.out"))"
grep -q "op=session-terminate decision=allow shell child killed" "$SRM_DB/audit.log" || bad "audit missing session-terminate"

note "a long shell does not block other requests (M5 concurrency)"
"$SRM" grant com.example.app >/dev/null 2>&1
SRM_PKG=com.example.app "$SRM" su -c 'sleep 8' >"$TMP/long.out" 2>&1 &
LP=$!
sleep 1
T0=$(date +%s)
"$SRM" ping >"$TMP/longping.out" 2>&1 || bad "ping during a long shell failed"
T1=$(date +%s)
[ $((T1 - T0)) -le 5 ] || bad "ping was blocked behind a long shell ($((T1 - T0))s)"
"$SRM" sessions >"$TMP/longsess.out" 2>&1
grep -q "count=" "$TMP/longsess.out" || bad "session list unavailable during a long shell"
kill -9 "$LP" 2>/dev/null
wait "$LP" 2>/dev/null

note "an expired session is torn down and audited (M5 termination)"
DB3="$TMP/db3"
mkdir -p "$DB3"
SRM_DB="$DB3" "$SRMD" --db "$DB3" --allow-unpriv --ttl 1 2>"$TMP/srmd3.err" &
DAEMON3=$!
k=0
wait_ready "$DB3" || bad "daemon DB3 never listened"
[ -f "$DB3/srmd.token" ] || bad "third daemon never wrote a token"
SRM_DB="$DB3" "$SRM" grant com.example.ttl >/dev/null 2>&1
SRM_DB="$DB3" SRM_PKG=com.example.ttl "$SRM" open com.example.ttl >"$TMP/ttlopen.out" 2>&1 || bad "open for the ttl test failed"
SRM_DB="$DB3" "$SRM" sessions >"$TMP/ttl1.out" 2>&1
grep -q "count=1" "$TMP/ttl1.out" || bad "ttl session not open"
sleep 2
SRM_DB="$DB3" "$SRM" sessions >"$TMP/ttl2.out" 2>&1
grep -q "count=0" "$TMP/ttl2.out" || bad "expired session was kept"
# The reaper is a thread of its own, so the audit line can land just after the
# table already reads empty: poll for it instead of racing it.
k=0
while [ $k -lt 40 ]; do
    grep -q "op=session-expired decision=allow com.example.ttl" "$DB3/audit.log" && break
    sleep 0.1
    k=$((k+1))
done
grep -q "op=session-expired decision=allow com.example.ttl" "$DB3/audit.log" || bad "audit missing session-expired"

note "a restarted daemon clears views left by a previous run"
DB4="$TMP/db4"
mkdir -p "$DB4/ns/7/m3probe/system/etc"
printf 'stale\n' >"$DB4/ns/7/m3probe/system/etc/left.txt"
SRM_DB="$DB4" "$SRMD" --db "$DB4" --allow-unpriv --ttl 60 2>"$TMP/srmd4.err" &
DAEMON4=$!
m=0
wait_ready "$DB4" || bad "daemon DB4 never listened"
# The token is written before the startup cleanup runs, so poll for both effects
# instead of assuming they are done the instant the daemon is reachable.
m=0
while [ $m -lt 40 ]; do
    [ -z "$(ls -A "$DB4/ns" 2>/dev/null)" ] &&
        grep -q "op=session-view-cleanup decision=allow" "$DB4/audit.log" && break
    sleep 0.1
    m=$((m+1))
done
[ -z "$(ls -A "$DB4/ns" 2>/dev/null)" ] || bad "stale module view survived a daemon start"
grep -q "op=session-view-cleanup decision=allow" "$DB4/audit.log" || bad "cleanup not audited"
kill $DAEMON4 2>/dev/null

note "module view: PATH entries are separated (M5 visibility)"
# A root executor that really runs the command (as this user) so the session view
# is staged for real; it drops only the chown, which needs real root.
EXEC="$TMP/root_client_exec"
cat >"$EXEC" <<'EOF'
#!/bin/sh
cmd=$2
case "$cmd" in
  *chown*) cmd=$(printf '%s' "$cmd" | sed 's/ && chown -R 0:0 [^&]*//') ;;
esac
exec sh -c "$cmd"
EOF
chmod 755 "$EXEC"
DB5="$TMP/db5"
mkdir -p "$DB5"
SRM_DB="$DB5" "$SRMD" --db "$DB5" --allow-unpriv --ttl 60 --root-exec "$EXEC" 2>"$TMP/srmd5.err" &
DAEMON5=$!
n=0
wait_ready "$DB5" || bad "daemon DB5 never listened"
[ -f "$DB5/srmd.token" ] || bad "view daemon never wrote a token"
SRC5="$TMP/mod5"
mkdir -p "$SRC5/system/bin" "$SRC5/system/etc"
printf 'id=mod5\nname=Mod 5\nversion=1.0\nversionCode=1\n' >"$SRC5/module.prop"
printf '#!/bin/sh\necho mod5-script-ok\n' >"$SRC5/system/bin/mod5-script"   # host shebang: this fixture runs here
printf 'payload-ok\n' >"$SRC5/system/etc/mod5.txt"
chmod 755 "$SRC5/system/bin/mod5-script"
SRM_DB="$DB5" "$SRM" grant com.example.viewer >/dev/null 2>&1
SRM_DB="$DB5" SRM_PKG=com.example.viewer "$SRM" open com.example.viewer >"$TMP/vopen.out" 2>&1 || bad "view session open failed"
VS=$(sed -n 's/.*session=\([0-9]*\).*/\1/p' "$TMP/vopen.out" | head -n1)
[ -n "${VS:-}" ] || bad "no session id for the view test"
SRM_DB="$DB5" SRM_SESSION="$VS" "$SRM" install "$SRC5" >"$TMP/vinst.out" 2>&1 || bad "view module install failed ($(cat "$TMP/vinst.out"))"
SRM_DB="$DB5" SRM_SESSION="$VS" SRM_PKG=com.example.viewer "$SRM" su -c 'echo path_head=${PATH%%:*}; echo view_tail=${SRM_MODULE_ROOT##*/}; echo script=$(mod5-script)' >"$TMP/vsu.out" 2>&1
(grep -q "path_head=$DB5/ns/" "$TMP/vsu.out" && grep -q "/mod5/system/bin" "$TMP/vsu.out") || bad "PATH lacks a separated session view entry ($(cat "$TMP/vsu.out"))"
grep -q "script=mod5-script-ok" "$TMP/vsu.out" || bad "module script not runnable inside the session"
note "revoking drops the session view (M5 visibility)"
SRM_DB="$DB5" "$SRM" revoke >/dev/null 2>&1
[ -z "$(ls -A "$DB5/ns" 2>/dev/null)" ] || bad "revoke left the module view behind"

note "a full session table evicts the oldest session instead of refusing (M5)"
SRM_DB="$DB5" "$SRM" grant com.example.viewer >/dev/null 2>&1
q=0
while [ $q -lt 65 ]; do
  SRM_DB="$DB5" SRM_PKG=com.example.viewer "$SRM" open com.example.viewer >/dev/null 2>&1
  q=$((q+1))
done
SRM_DB="$DB5" "$SRM" sessions >"$TMP/vsess.out" 2>&1
grep -q "count=64" "$TMP/vsess.out" || bad "session table not capped at 64 ($(head -c 120 "$TMP/vsess.out"))"
grep -q "evicted (table full)" "$DB5/audit.log" || bad "eviction not audited"

note "a killed client ends its session, its view and its root work (M5 termination)"
# TCP transport, like the device: the client socket is what the daemon watches.
DB6="$TMP/db6"
mkdir -p "$DB6"
SRM_DB="$DB6" "$SRMD" --db "$DB6" --allow-unpriv --ttl 60 --tcp 0 --root-exec "$EXEC" 2>"$TMP/srmd6.err" &
DAEMON6=$!
r=0
wait_ready "$DB6" || bad "daemon DB6 never listened"
[ -f "$DB6/srmd.token" ] || bad "client-kill daemon never wrote a token"
SRM_DB="$DB6" "$SRM" grant com.example.client >/dev/null 2>&1
SRM_DB="$DB6" SRM_PKG=com.example.client "$SRM" su -c 'sleep 47' >/dev/null 2>&1 &
CP=$!
sleep 2
pgrep -f 'sleep 47' >/dev/null || bad "session command never started"
SRM_DB="$DB6" "$SRM" sessions >"$TMP/csess.out" 2>&1
grep -q "count=1" "$TMP/csess.out" || bad "session table empty before the kill"
kill -9 $CP 2>/dev/null
n=0
while [ $n -lt 60 ]; do
    SRM_DB="$DB6" "$SRM" sessions >"$TMP/csess.out" 2>&1
    grep -q "count=0" "$TMP/csess.out" && break
    sleep 0.2
    n=$((n+1))
done
grep -q "count=0" "$TMP/csess.out" || bad "session survived its client being killed ($(cat "$TMP/csess.out"))"
grep -q "op=session-terminate decision=allow client disconnected .*tree=gone" "$DB6/audit.log" || bad "orphan-kill outcome not audited as tree=gone"
grep -q "client disconnected .*tag_left=0" "$DB6/audit.log" || bad "teardown did not verify the tagged session process is gone"
grep -q "session-shell-survived" "$DB6/audit.log" && bad "teardown reported a surviving shell"
sleep 0.3
if pgrep -f 'sleep 47' >/dev/null; then
    bad "the session's root work outlived its client"
    pkill -f 'sleep 47'
fi

note "an expired session's root work is killed too (M5 termination)"
DB8="$TMP/db8"
mkdir -p "$DB8"
SRM_DB="$DB8" "$SRMD" --db "$DB8" --allow-unpriv --ttl 2 --tcp 0 --root-exec "$EXEC" 2>"$TMP/srmd8.err" &
DAEMON8=$!
n=0
wait_ready "$DB8" || bad "daemon DB8 never listened"
SRM_DB="$DB8" "$SRM" grant com.example.client >/dev/null 2>&1
SRM_DB="$DB8" SRM_PKG=com.example.client "$SRM" su -c 'sleep 53' >/dev/null 2>&1 &
TP=$!
sleep 2
SRM_DB="$DB8" "$SRM" sessions >/dev/null 2>&1     # crosses the TTL -> reap
sleep 1
SRM_DB="$DB8" "$SRM" sessions >"$TMP/tsess.out" 2>&1
grep -q "count=0" "$TMP/tsess.out" || bad "expired session stayed in the table"
# The reaper removes the session first and audits once the grace has run, so poll
# instead of expecting the line the instant the table looks empty.
n=0
while [ $n -lt 60 ]; do
    grep -q "op=session-expired decision=allow .*tree=gone" "$DB8/audit.log" && break
    sleep 0.2
    n=$((n+1))
done
if ! grep -q "op=session-expired decision=allow .*tree=gone" "$DB8/audit.log"; then
    echo "--- db8 audit" >&2
    cat "$DB8/audit.log" >&2
    echo "--- db8 err" >&2
    cat "$TMP/srmd8.err" >&2
    echo "--- db8 procs" >&2
    ps -eo pid,ppid,pgid,args | grep -E "sleep 53" | grep -v grep >&2
    bad "expired shell teardown not audited as tree=gone"
fi
if pgrep -f 'sleep 53' >/dev/null; then
    bad "expired session's root work kept running"
    pkill -f 'sleep 53'
fi
kill -9 $TP 2>/dev/null

note "an explicit idle TTL kills an idle client's work with no request at all (M5 hard lifetime)"
# --ttl 4 enables the inactivity limit; the session is touched once at t=1 s;
# nothing speaks to this daemon afterwards, so only its own reaper clock can end
# the command. Without --ttl, default sessions have no inactivity expiry.
DB9="$TMP/db9"
mkdir -p "$DB9"
SRM_DB="$DB9" "$SRMD" --db "$DB9" --allow-unpriv --ttl 4 --tcp 0 --root-exec "$EXEC" 2>"$TMP/srmd9.err" &
DAEMON9=$!
n=0
wait_ready "$DB9" || bad "daemon DB9 never listened"
[ -f "$DB9/srmd.token" ] || bad "ttl daemon never wrote a token"
SRM_DB="$DB9" "$SRM" grant com.example.idle >/dev/null 2>&1
SRM_DB="$DB9" SRM_PKG=com.example.idle "$SRM" su -c 'sleep 401' >/dev/null 2>&1 &
IDLE=$!
sleep 1
SRM_DB="$DB9" "$SRM" sessions >"$TMP/idle0.out" 2>&1
grep -q "count=1" "$TMP/idle0.out" || bad "idle session was never opened"
# No request for the next 6 s: the configured TTL (4 s) is crossed with the daemon idle.
sleep 6
grep -q "op=session-expired decision=allow .*tree=gone" "$DB9/audit.log" || bad "idle TTL kill not audited as tree=gone"
TTL_LINE=$(grep "op=session-expired decision=allow .*tree=gone" "$DB9/audit.log" | tail -1)
TTL_PID=$(printf '%s' "$TTL_LINE" | sed -n 's/.*shell_pid=\([0-9]*\).*/\1/p')
TTL_PGID=$(printf '%s' "$TTL_LINE" | sed -n 's/.*pgid=\([0-9]*\).*/\1/p')
if [ -n "${TTL_PID:-}" ] && [ -d "/proc/$TTL_PID" ]; then
    bad "the expired session's shell (pid $TTL_PID) is still running"
fi
if [ -n "${TTL_PGID:-}" ] && kill -0 -"$TTL_PGID" 2>/dev/null; then
    bad "the expired session's process group ($TTL_PGID) is still running"
fi
SRM_DB="$DB9" "$SRM" sessions >"$TMP/idle1.out" 2>&1
grep -q "count=0" "$TMP/idle1.out" || bad "idle session survived its TTL ($(cat "$TMP/idle1.out"))"
kill -9 $IDLE 2>/dev/null

note "closing a session kills its running root work (M5 termination)"
# ttl is 60 s here, so nothing but the explicit close can end the command.
DB10="$TMP/db10"
mkdir -p "$DB10"
SRM_DB="$DB10" "$SRMD" --db "$DB10" --allow-unpriv --ttl 60 --tcp 0 --root-exec "$EXEC" 2>"$TMP/srmd10.err" &
DAEMON10=$!
n=0
wait_ready "$DB10" || bad "daemon DB10 never listened"
[ -f "$DB10/srmd.token" ] || bad "close daemon never wrote a token"
SRM_DB="$DB10" "$SRM" grant com.example.closer >/dev/null 2>&1
SRM_DB="$DB10" SRM_PKG=com.example.closer "$SRM" su -c 'sleep 71' >/dev/null 2>&1 &
CL=$!
sleep 1
SRM_DB="$DB10" "$SRM" sessions >"$TMP/close0.out" 2>&1
grep -q "count=1 1:" "$TMP/close0.out" || bad "closing: the session was never opened ($(cat "$TMP/close0.out"))"
SRM_DB="$DB10" "$SRM" close 1 >"$TMP/close1.out" 2>&1 || bad "close failed ($(cat "$TMP/close1.out"))"
grep -q "closed=1" "$TMP/close1.out" || bad "close did not report the session"
n=0
while [ $n -lt 60 ]; do
    grep -q "op=session-terminate decision=allow closed .*tree=gone" "$DB10/audit.log" && break
    sleep 0.1
    n=$((n+1))
done
if ! grep -q "op=session-terminate decision=allow closed .*tree=gone" "$DB10/audit.log"; then
    echo "--- db10 audit" >&2
    cat "$DB10/audit.log" >&2
    bad "close did not verify the root work gone"
fi
if pgrep -f 'sleep 71' >/dev/null; then
    bad "close left the root work running"
    pkill -f 'sleep 71'
fi
kill -9 $CL 2>/dev/null

note "revoking an app kills its running root work (M5 termination)"
DB11="$TMP/db11"
mkdir -p "$DB11"
SRM_DB="$DB11" "$SRMD" --db "$DB11" --allow-unpriv --ttl 60 --tcp 0 --root-exec "$EXEC" 2>"$TMP/srmd11.err" &
DAEMON11=$!
n=0
wait_ready "$DB11" || bad "daemon DB11 never listened"
[ -f "$DB11/srmd.token" ] || bad "revoke daemon never wrote a token"
SRM_DB="$DB11" "$SRM" grant com.example.revoker >/dev/null 2>&1
SRM_DB="$DB11" SRM_PKG=com.example.revoker "$SRM" su -c 'sleep 72' >/dev/null 2>&1 &
RV=$!
sleep 1
SRM_DB="$DB11" "$SRM" sessions >"$TMP/rev0.out" 2>&1
grep -q "count=1" "$TMP/rev0.out" || bad "revoking: the session was never opened"
SRM_DB="$DB11" "$SRM" revoke >"$TMP/rev1.out" 2>&1 || bad "revoke failed ($(cat "$TMP/rev1.out"))"
grep -q "sessions_closed=1" "$TMP/rev1.out" || bad "revoke did not close the session"
n=0
while [ $n -lt 60 ]; do
    grep -q "op=session-terminate decision=allow revoked .*tree=gone" "$DB11/audit.log" && break
    sleep 0.1
    n=$((n+1))
done
if ! grep -q "op=session-terminate decision=allow revoked .*tree=gone" "$DB11/audit.log"; then
    echo "--- db11 audit" >&2
    cat "$DB11/audit.log" >&2
    bad "revoke did not verify the root work gone"
fi
if pgrep -f 'sleep 72' >/dev/null; then
    bad "revoke left the root work running"
    pkill -f 'sleep 72'
fi
kill -9 $RV 2>/dev/null

note "evicting the oldest session kills its running root work (M5 termination)"
# 64 is the table limit (SRM_MAX_SESSIONS); ttl 60 keeps the TTL out of it.
DB12="$TMP/db12"
mkdir -p "$DB12"
SRM_DB="$DB12" "$SRMD" --db "$DB12" --allow-unpriv --ttl 60 --tcp 0 --root-exec "$EXEC" 2>"$TMP/srmd12.err" &
DAEMON12=$!
n=0
wait_ready "$DB12" || bad "daemon DB12 never listened"
[ -f "$DB12/srmd.token" ] || bad "evict daemon never wrote a token"
SRM_DB="$DB12" "$SRM" grant com.example.evictor >/dev/null 2>&1
SRM_DB="$DB12" SRM_PKG=com.example.evictor "$SRM" su -c 'sleep 73' >/dev/null 2>&1 &
EV=$!
sleep 1
SRM_DB="$DB12" "$SRM" sessions >"$TMP/ev0.out" 2>&1
grep -q "count=1" "$TMP/ev0.out" || bad "evicting: the oldest session was never opened"
# Fill the table without touching session 1, so it stays the least recently used.
k=0
while [ $k -lt 63 ]; do
    SRM_DB="$DB12" "$SRM" open com.example.evictor >/dev/null 2>&1
    k=$((k+1))
done
SRM_DB="$DB12" "$SRM" sessions >"$TMP/ev1.out" 2>&1
grep -q "count=64" "$TMP/ev1.out" || bad "table did not fill to 64 ($(head -c 120 "$TMP/ev1.out"))"
SRM_DB="$DB12" "$SRM" open com.example.evictor >"$TMP/ev2.out" 2>&1 || bad "the 65th open was refused ($(cat "$TMP/ev2.out"))"
grep -q "evicted (table full)" "$DB12/audit.log" || bad "eviction not audited"
n=0
while [ $n -lt 60 ]; do
    grep -q "evicted (table full) .*tree=gone" "$DB12/audit.log" && break
    sleep 0.1
    n=$((n+1))
done
if ! grep -q "evicted (table full) .*tree=gone" "$DB12/audit.log"; then
    echo "--- db12 audit (tail)" >&2
    tail -6 "$DB12/audit.log" >&2
    bad "eviction did not verify the root work gone"
fi
if pgrep -f 'sleep 73' >/dev/null; then
    bad "eviction left the root work running"
    pkill -f 'sleep 73'
fi
SRM_DB="$DB12" "$SRM" sessions >"$TMP/ev3.out" 2>&1
grep -q "count=64" "$TMP/ev3.out" || bad "eviction did not leave the table at its limit"
kill -9 $EV 2>/dev/null

note "a request-triggered teardown does not block other requests (M5 concurrency)"
# The victim holds a root child the teardown must reap, and the teardown also
# removes the session's staged view through the root delegation. On device the
# cancel waits up to a second for the wrapper's poll; on the host the daemon can
# SIGKILL the group itself (same uid), so this test stretches the other half of
# the same teardown - the delegated view removal - and measures a second request
# against that window. The root wrapper stops the teardown's rm -rf on an
# explicit gate instead of a bare sleep: it writes <gate>/entered, waits for
# <gate>/release, and the test opens that gate only after the second request has
# been answered and at least 700 ms have elapsed since close started. A skipped
# or shortened sleep can no longer decide the precondition; the window is held
# until the test has observed it. Both halves run inside the global state lock
# before the fix and outside it after.
DB13="$TMP/db13"
mkdir -p "$DB13"
GATE="$TMP/db13.gate"
mkdir -p "$GATE"
SLOWROOT="$TMP/slowroot"
cat >"$SLOWROOT" <<'SLOWEOF'
#!/bin/sh
cmd=$2
case "$cmd" in
  *chown*) cmd=$(printf '%s' "$cmd" | sed 's/ && chown -R 0:0 [^&]*//') ;;
esac
case "$cmd" in
  rm\ -rf*)
    if [ -n "${SLOWROOT_GATE:-}" ] && [ -f "$SLOWROOT_GATE/arm" ]; then
      : > "$SLOWROOT_GATE/entered"
      n=0
      while [ ! -f "$SLOWROOT_GATE/release" ] && [ "$n" -lt 600 ]; do
        sleep 0.05
        n=$((n+1))
      done
    else
      sleep 0.7
    fi
    ;;
esac
exec sh -c "$cmd"
SLOWEOF
chmod 755 "$SLOWROOT"
# TCP transport, like the device. The unix-socket stdio path is covered by its own
# teardown block below (open item 7, closed 2026-11-28).
SLOWROOT_GATE="$GATE" SRM_DB="$DB13" "$SRMD" --db "$DB13" --allow-unpriv --ttl 60 --tcp 0 --root-exec "$SLOWROOT" 2>"$TMP/srmd13.err" &
DAEMON13=$!
n=0
wait_ready "$DB13" || bad "daemon DB13 never listened"
[ -f "$DB13/srmd.token" ] || bad "contention daemon never wrote a token"
# The slow delegation also slows the daemon's startup view sweep: wait until it answers.
n=0
while [ $n -lt 60 ]; do
    SRM_DB="$DB13" "$SRM" diag >/dev/null 2>&1 && break
    sleep 0.1
    n=$((n+1))
done
SRM_DB="$DB13" "$SRM" grant com.example.contend >/dev/null 2>&1
now_ms() {
    # Read the full %N field and truncate here: uutils date's width form
    # (%3N) drops leading zeros before truncating, so it can go backwards.
    local ns
    ns=$(date +%s%N)
    echo $((ns / 1000000))
}
MARK='sleep 8183'
SRM_DB="$DB13" SRM_PKG=com.example.contend "$SRM" su -c "$MARK" >/dev/null 2>&1 &
CT=$!
sleep 1
SID=$(SRM_DB="$DB13" "$SRM" sessions 2>/dev/null | sed -n 's/.*count=[0-9]* \([0-9]*\):.*/\1/p')
[ -n "$SID" ] || bad "contention: the victim session was never opened"
n=0
while [ ! -f "$DB13/cancel/$SID.live" ] && [ $n -lt 200 ]; do sleep 0.01; n=$((n+1)); done
[ -f "$DB13/cancel/$SID.live" ] || bad "the session wrapper never recorded its pid"
: > "$GATE/arm"
t0=$(now_ms)
SRM_DB="$DB13" "$SRM" close "$SID" >"$TMP/cont1.out" 2>&1 &
CLP=$!
# Wait until the delegated view removal is blocked on the gate. This is also the
# moment the teardown is known to be in progress, so the second request lands
# inside the window instead of after an arbitrary sleep.
n=0
while [ ! -f "$GATE/entered" ] && [ $n -lt 200 ]; do sleep 0.05; n=$((n+1)); done
if [ ! -f "$GATE/entered" ]; then
    bad "the teardown never entered the gated view removal"
fi
if [ -s "$TMP/cont1.out" ]; then
    bad "the close replied before the gated view removal was released ($(cat "$TMP/cont1.out"))"
fi
t1=$(now_ms)
SRM_DB="$DB13" "$SRM" sessions >"$TMP/cont2.out" 2>&1 &
SP=$!
# Wait for the second request while the gate is still closed. If the daemon
# holds its state lock across the teardown, this request blocks until the gate
# opens; never release the gate on that path before recording the failure, or
# the test would deadlock instead of reporting the measured wait.
n=0
while [ ! -s "$TMP/cont2.out" ] && [ $n -lt 30 ]; do sleep 0.01; n=$((n+1)); done
if [ -s "$TMP/cont2.out" ]; then
    wait $SP
    t2=$(now_ms)
else
    t2=$(now_ms)
    bad "the second request did not answer while the teardown was held at the gate (waited $((t2 - t1))ms)"
fi
S=$((t2 - t1))
# Keep the root removal held until the teardown window is at least 700 ms old,
# then release it. The assertion below still requires at least 500 ms.
while :; do
    el=$(( $(now_ms) - t0 ))
    [ "$el" -ge 700 ] && break
    sleep 0.05
done
: > "$GATE/release"
wait $SP 2>/dev/null
wait $CLP
t3=$(now_ms)
T=$((t3 - t0))
echo "[int]   teardown_ms=$T second_ms=$S"
grep -q "count=" "$TMP/cont2.out" || bad "the second request was not answered ($(cat "$TMP/cont2.out"))"
grep -q "closed=$SID" "$TMP/cont1.out" || bad "the teardown did not report the close ($(cat "$TMP/cont1.out"))"
[ "$T" -ge 500 ] || bad "the teardown did not take a real window (T=${T}ms)"
[ "$S" -lt 150 ] || bad "a second request waited ${S}ms behind a ${T}ms teardown"
[ $((S * 4)) -lt "$T" ] || bad "second request not far below the teardown window (S=${S}ms T=${T}ms)"
grep -q "op=session-terminate decision=allow closed .*tree=gone" "$DB13/audit.log" \
    || bad "the contended teardown did not kill the victim's root work"
if pgrep -f "$MARK" >/dev/null; then
    bad "the victim's root work survived the contended teardown"
    pkill -f "$MARK"
fi
kill -9 $CT 2>/dev/null

note "a unix-socket session's teardown reaps its root work (M5 termination)"
# The stdio transport passes the client's fds over SCM_RIGHTS. Its spawn path built
# no cancellation wrapper, so close/revoke/eviction/TTL found nothing to stop
# (tree=none) and the command outlived its session row. This drives the request
# triggered teardowns over that transport and asserts the audit is unchanged.
DB14="$TMP/db14"
mkdir -p "$DB14"
SRM_DB="$DB14" "$SRMD" --db "$DB14" --allow-unpriv --ttl 60 --root-exec "$EXEC" 2>"$TMP/srmd14.err" &
DAEMON14=$!
n=0
wait_ready "$DB14" || bad "daemon DB14 never listened"
[ -f "$DB14/srmd.token" ] || bad "unix teardown daemon never wrote a token"
n=0
while [ $n -lt 60 ]; do
    SRM_DB="$DB14" "$SRM" diag >/dev/null 2>&1 && break
    sleep 0.1
    n=$((n+1))
done
SRM_DB="$DB14" "$SRM" grant com.example.unixroot >/dev/null 2>&1
# The command writes to the client's stdout first, so this run also proves the
# inherited stdio still reaches it through the wrapper.
SRM_DB="$DB14" SRM_PKG=com.example.unixroot "$SRM" su -c 'echo unix_stdio_ok; sleep 8284' >"$TMP/unix1.out" 2>&1 &
UX=$!
sleep 1.5
SRM_DB="$DB14" "$SRM" sessions >"$TMP/unix0.out" 2>&1
grep -q "count=1 1:" "$TMP/unix0.out" || bad "unix teardown: the session was never opened ($(cat "$TMP/unix0.out"))"
grep -q "unix_stdio_ok" "$TMP/unix1.out" || bad "the client's stdio did not reach the command ($(cat "$TMP/unix1.out"))"
[ -f "$DB14/cancel/1.live" ] || bad "the unix-socket session was not wrapped (no .live marker)"
SRM_DB="$DB14" "$SRM" close 1 >"$TMP/unixc.out" 2>&1 || bad "unix close failed ($(cat "$TMP/unixc.out"))"
grep -q "closed=1" "$TMP/unixc.out" || bad "unix close did not report the session"
n=0
while [ $n -lt 60 ]; do
    grep -q "op=session-terminate decision=allow closed .*tree=gone" "$DB14/audit.log" && break
    sleep 0.1
    n=$((n+1))
done
if ! grep -q "op=session-terminate decision=allow closed .*tree=gone" "$DB14/audit.log"; then
    echo "--- db14 audit (close)" >&2
    cat "$DB14/audit.log" >&2
    bad "unix close did not verify the root work gone"
fi
kill -9 $UX 2>/dev/null
if pgrep -f 'sleep 8284' >/dev/null; then
    bad "unix close left the root work running"
    pkill -f 'sleep 8284'
fi
# Revoke: same transport, the other request-triggered reason string.
SRM_DB="$DB14" SRM_PKG=com.example.unixroot "$SRM" su -c 'sleep 8285' >/dev/null 2>&1 &
UX2=$!
sleep 1.5
SRM_DB="$DB14" "$SRM" revoke >"$TMP/unixr.out" 2>&1 || bad "unix revoke failed ($(cat "$TMP/unixr.out"))"
grep -q "sessions_closed=1" "$TMP/unixr.out" || bad "unix revoke did not close the session"
n=0
while [ $n -lt 60 ]; do
    grep -q "op=session-terminate decision=allow revoked .*tree=gone" "$DB14/audit.log" && break
    sleep 0.1
    n=$((n+1))
done
if ! grep -q "op=session-terminate decision=allow revoked .*tree=gone" "$DB14/audit.log"; then
    echo "--- db14 audit (revoke)" >&2
    cat "$DB14/audit.log" >&2
    bad "unix revoke did not verify the root work gone"
fi
kill -9 $UX2 2>/dev/null
if pgrep -f 'sleep 8285' >/dev/null; then
    bad "unix revoke left the root work running"
    pkill -f 'sleep 8285'
fi

note "app clients on means a reachable socket; --no-app-clients means owner-only (P1)"
# The socket mode is what an app peer can reach: 0666 when app clients are
# enabled (their identity still comes from the kernel peer credentials), 0600
# when they are disabled.
DB15="$TMP/db15"
mkdir -p "$DB15"
"$SRMD" --db "$DB15" --allow-unpriv --ttl 60 --no-app-clients 2>"$TMP/srmd15.err" &
DAEMON15=$!
n=0
wait_ready "$DB15" || bad "daemon DB15 never listened"
[ -S "$DB15/srmd.sock" ] || bad "no-app-clients daemon created no socket file"
mode=$(stat -c %a "$DB15/srmd.sock" 2>/dev/null)
[ "$mode" = "600" ] || bad "no-app-clients socket mode is $mode, expected 600"
SRM_DB="$DB15" "$SRM" ping >"$TMP/na.out" 2>&1 || bad "admin path failed with app clients disabled ($(cat "$TMP/na.out"))"
kill "$DAEMON15" 2>/dev/null
DB16="$TMP/db16"
mkdir -p "$DB16"
"$SRMD" --db "$DB16" --allow-unpriv --ttl 60 2>"$TMP/srmd16.err" &
DAEMON16=$!
n=0
wait_ready "$DB16" || bad "daemon DB16 never listened"
[ -S "$DB16/srmd.sock" ] || bad "app-client daemon created no socket file"
mode=$(stat -c %a "$DB16/srmd.sock" 2>/dev/null)
[ "$mode" = "666" ] || bad "app-client socket mode is $mode, expected 666"
kill "$DAEMON16" 2>/dev/null

note "an unprivileged start is authorized by the root executor, not a toggle (M6)"
# No --allow-unpriv: the daemon may start at uid 2000 only because the client it
# just executed reported uid 0 itself.
DB17="$TMP/db17"
mkdir -p "$DB17"
BROOT="$TMP/fake_root_uid0"
printf '#!/bin/sh\necho 0\n' >"$BROOT"
chmod 755 "$BROOT"
"$SRMD" --db "$DB17" --ttl 60 --root-exec "$BROOT" 2>"$TMP/srmd17.err" &
DAEMON17=$!
wait_ready "$DB17" || bad "a proved root executor did not authorize the unprivileged start ($(cat "$TMP/srmd17.err"))"
grep -q "proved uid 0" "$TMP/srmd17.err" || bad "startup did not report the proven root executor"
SRM_DB="$DB17" "$SRM" ping >"$TMP/db17.out" 2>&1 || bad "delegation-authorized daemon did not answer ping"
SRM_DB="$DB17" "$SRM" grant 10123 com.example.proof >"$TMP/db17g.out" 2>&1 || bad "delegated grant failed after the proved start ($(cat "$TMP/db17g.out"))"
grep -q "via=root-delegation" "$TMP/db17g.out" || bad "proved start lost root delegation"
kill "$DAEMON17" 2>/dev/null

# A client that cannot prove uid 0 must stop the start with a clear error.
DB18="$TMP/db18"
mkdir -p "$DB18"
NROOT="$TMP/fake_root_uid2000"
printf '#!/bin/sh\necho 2000\n' >"$NROOT"
chmod 755 "$NROOT"
"$SRMD" --db "$DB18" --ttl 60 --root-exec "$NROOT" 2>"$TMP/srmd18.err"
rc=$?
[ "$rc" -ne 0 ] || bad "an unproved root executor still started the daemon"
grep -q "did not prove uid 0" "$TMP/srmd18.err" || bad "unproved start gave no clear error ($(cat "$TMP/srmd18.err"))"
[ -S "$DB18/srmd.sock" ] && bad "a refused daemon still bound its socket"
# No flag and no executor at all: refused, and the message names the way.
DB19="$TMP/db19"
mkdir -p "$DB19"
"$SRMD" --db "$DB19" --ttl 60 2>"$TMP/srmd19.err"
[ $? -ne 0 ] || bad "an unprivileged start with no executor was allowed"
grep -q "root-exec CLIENT" "$TMP/srmd19.err" || bad "no-executor refusal does not name --root-exec"

note "a finished su closes its session (no trailing session, M6)"
DB20="$TMP/db20"
mkdir -p "$DB20"
"$SRMD" --db "$DB20" --allow-unpriv --ttl 60 2>"$TMP/srmd20.err" &
DAEMON20=$!
wait_ready "$DB20" || bad "daemon DB20 never listened"
SRM_DB="$DB20" "$SRM" grant com.example.suclose >/dev/null 2>&1
SRM_DB="$DB20" SRM_PKG=com.example.suclose "$SRM" su -c 'echo su_close_ok' >"$TMP/db20s.out" 2>&1 || bad "su failed ($(cat "$TMP/db20s.out"))"
grep -q su_close_ok "$TMP/db20s.out" || bad "su output missing ($(cat "$TMP/db20s.out"))"
SRM_DB="$DB20" "$SRM" sessions >"$TMP/db20c.out" 2>&1
grep -q "count=0" "$TMP/db20c.out" || bad "su left a live session ($(cat "$TMP/db20c.out"))"
kill "$DAEMON20" 2>/dev/null

note "state written through the db survives a full daemon restart (sessions.state)"
DB21="$TMP/db21"
"$SRMD" --db "$DB21" --allow-unpriv --ttl 600 2>"$TMP/srmd21.err" &
DAEMON21=$!
wait_ready "$DB21" || bad "DB21 daemon never listened"
SRM_DB="$DB21" "$SRM" grant com.example.persist >/dev/null 2>&1
SRM_DB="$DB21" SRM_PKG=com.example.persist "$SRM" open com.example.persist >"$TMP/p21open.out" 2>&1 || bad "persist: open failed ($(cat "$TMP/p21open.out"))"
PSID=$(sed -n 's/.*session=\([0-9]*\).*/\1/p' "$TMP/p21open.out" | head -n1)
[ -n "${PSID:-}" ] || bad "persist: no session id to carry across the restart"
[ -f "$DB21/sessions.state" ] || bad "persist: nothing was written to sessions.state"
kill "$DAEMON21" 2>/dev/null
n=0; while kill -0 "$DAEMON21" 2>/dev/null && [ $n -lt 50 ]; do sleep 0.1; n=$((n+1)); done
"$SRMD" --db "$DB21" --allow-unpriv --ttl 600 2>"$TMP/srmd21b.err" &
DAEMON21=$!
wait_ready "$DB21" || bad "DB21 daemon did not restart"
n=0; while [ $n -lt 50 ]; do grep -q "restored 1 session" "$TMP/srmd21b.err" 2>/dev/null && break; sleep 0.1; n=$((n+1)); done
grep -q "restored 1 session" "$TMP/srmd21b.err" || bad "restart did not report the restored session ($(cat "$TMP/srmd21b.err"))"
SRM_DB="$DB21" "$SRM" sessions >"$TMP/p21sess.out" 2>&1
grep -q "count=1" "$TMP/p21sess.out" || bad "session did not survive the restart ($(cat "$TMP/p21sess.out"))"
grep -q "$PSID:.*com.example.persist" "$TMP/p21sess.out" || bad "restored session lost its identity ($(cat "$TMP/p21sess.out"))"
SRM_DB="$DB21" SRM_PKG=com.example.persist "$SRM" auth com.example.persist >"$TMP/p21auth.out" 2>&1
grep -q "allow" "$TMP/p21auth.out" || bad "the grant did not survive the restart ($(cat "$TMP/p21auth.out"))"
SRM_DB="$DB21" "$SRM" revoke >"$TMP/p21rev.out" 2>&1 || bad "revoke after the restart failed"
grep -q "sessions_closed=1" "$TMP/p21rev.out" || bad "the restored session was not closable"
[ -s "$DB21/sessions.state" ] && bad "sessions.state still lists a closed session"
kill "$DAEMON21" 2>/dev/null

note "a restored session past its TTL is reaped before any client asks"
DB22="$TMP/db22"
mkdir -p "$DB22"
NOW=$(date +%s)
OLD=$((NOW - 3600))
# Two records on disk: one older than the TTL, one current. Both look alive to the
# old daemon; only the fresh one may survive the restart.
printf 'v1 1 2000 com.example.old %s %s\nv1 2 2000 com.example.fresh %s %s\n' \
  "$OLD" "$OLD" "$NOW" "$NOW" > "$DB22/sessions.state"
"$SRMD" --db "$DB22" --allow-unpriv --ttl 5 2>"$TMP/srmd22.err" &
DAEMON22=$!
wait_ready "$DB22" || bad "DB22 daemon never listened"
grep -q "restored 2 session" "$TMP/srmd22.err" || bad "DB22 did not restore both records ($(cat "$TMP/srmd22.err"))"
# No client request yet: the TTL reaper (200 ms tick) must drop the stale record on its
# own, which proves the TTL applies to a restored session and not only to a live one.
n=0
while [ $n -lt 40 ]; do
  grep -q "1 2000 com.example.old" "$DB22/sessions.state" || break
  sleep 0.1; n=$((n+1))
done
grep -q "1 2000 com.example.old" "$DB22/sessions.state" && bad "the expired restored record survived the reaper with no request made"
grep -q "2 2000 com.example.fresh" "$DB22/sessions.state" || bad "the reaper also dropped the fresh restored record"
SRM_DB="$DB22" "$SRM" sessions >"$TMP/p22sess.out" 2>&1
grep -q "count=1" "$TMP/p22sess.out" || bad "the expired restored session was not reaped ($(cat "$TMP/p22sess.out"))"
grep -q "2:2000:com.example.fresh" "$TMP/p22sess.out" || bad "the fresh restored session was reaped too ($(cat "$TMP/p22sess.out"))"
grep -q "1:2000:com.example.old" "$TMP/p22sess.out" && bad "the expired session is still listed"
n=0; while [ $n -lt 40 ]; do
  grep -q "op=session-expired decision=allow com.example.old" "$DB22/audit.log" && break
  sleep 0.1; n=$((n+1))
done
grep -q "op=session-expired decision=allow com.example.old" "$DB22/audit.log" || bad "the expiry of a restored session was not audited"
grep -q "1:2000:com.example.old" "$DB22/sessions.state" && bad "the reaped record is still on disk"
grep -q "2 2000 com.example.fresh" "$DB22/sessions.state" || bad "the fresh record left the disk table"
kill "$DAEMON22" 2>/dev/null

note "restore edge cases: a duplicate id counts once, a future stamp still expires"
DB23="$TMP/db23"
mkdir -p "$DB23"
NOW=$(date +%s)
FUTURE=$((NOW + 3600))
# Same id twice (the second line must not become a second session), the first line
# stamped an hour ahead (must not become a grant that never ends), and one record
# whose package cannot be valid.
printf 'v1 7 2000 com.example.future %s %s\nv1 7 2000 com.example.dup %s %s\nv1 9 2000 not-a-package %s %s\n' \
  "$FUTURE" "$FUTURE" "$NOW" "$NOW" "$NOW" "$NOW" > "$DB23/sessions.state"
"$SRMD" --db "$DB23" --allow-unpriv --ttl 5 2>"$TMP/srmd23.err" &
DAEMON23=$!
wait_ready "$DB23" || bad "DB23 daemon never listened"
grep -q "restored 1 session" "$TMP/srmd23.err" || bad "duplicate or invalid records became sessions ($(cat "$TMP/srmd23.err"))"
n=0
while [ $n -lt 120 ]; do
  [ -s "$DB23/sessions.state" ] || break
  sleep 0.1; n=$((n+1))
done
[ -s "$DB23/sessions.state" ] && bad "a record stamped in the future never expired ($(cat "$DB23/sessions.state"))"
# The table is saved under the lock and audited after it, so the line can land a
# moment after the file already reads empty: poll instead of racing it.
n=0
while [ $n -lt 40 ]; do
  grep -q "op=session-expired decision=allow com.example.future" "$DB23/audit.log" 2>/dev/null && break
  sleep 0.1; n=$((n+1))
done
grep -q "op=session-expired decision=allow com.example.future" "$DB23/audit.log" || bad "the future-stamped expiry was not audited ($(tail -n 3 "$DB23/audit.log" 2>&1))"
SRM_DB="$DB23" "$SRM" sessions >"$TMP/p23sess.out" 2>&1
grep -q "count=0" "$TMP/p23sess.out" || bad "edge-case records are still listed ($(cat "$TMP/p23sess.out"))"
kill "$DAEMON23" 2>/dev/null

note "a root request waits, is approved, and the approval is a policy rule"
DB24="$TMP/db24"
"$SRMD" --db "$DB24" --allow-unpriv --ttl 60 --request-timeout 30 2>"$TMP/srmd24.err" &
DAEMON24=$!
wait_ready "$DB24" || bad "DB24 daemon never listened"
SRM_DB="$DB24" SRM_PKG=com.example.ask "$SRM" request com.example.ask >"$TMP/rq1.out" 2>&1 || bad "request failed ($(cat "$TMP/rq1.out"))"
RQID=$(sed -n 's/^pending=\([0-9]*\).*/\1/p' "$TMP/rq1.out")
[ -n "${RQID:-}" ] || bad "the request produced no pending id ($(cat "$TMP/rq1.out"))"
grep -q "timeout=30" "$TMP/rq1.out" || bad "the request did not report its window ($(cat "$TMP/rq1.out"))"
# A second request from the same package joins the row instead of making a new one.
SRM_DB="$DB24" SRM_PKG=com.example.ask "$SRM" request com.example.ask >"$TMP/rq2.out" 2>&1
grep -q "pending=$RQID" "$TMP/rq2.out" || bad "a repeat request made a second row ($(cat "$TMP/rq2.out"))"
SRM_DB="$DB24" "$SRM" pending >"$TMP/pend1.out" 2>&1
grep -q "count=1" "$TMP/pend1.out" || bad "pending does not list the request ($(cat "$TMP/pend1.out"))"
# An unapproved package still gets no session.
SRM_DB="$DB24" SRM_PKG=com.example.ask "$SRM" open com.example.ask >"$TMP/open24.out" 2>&1 && bad "an unapproved package opened a session"
SRM_DB="$DB24" "$SRM" approve "$RQID" >"$TMP/appr.out" 2>&1 || bad "approve failed ($(cat "$TMP/appr.out"))"
SRM_DB="$DB24" SRM_PKG=com.example.ask "$SRM" auth com.example.ask >"$TMP/auth24.out" 2>&1
grep -q "allow" "$TMP/auth24.out" || bad "approval did not become an allow rule ($(cat "$TMP/auth24.out"))"
grep -q "pkg com.example.ask allow" "$DB24/policy.conf" || bad "approval is not in policy.conf ($(cat "$DB24/policy.conf" 2>&1))"
SRM_DB="$DB24" "$SRM" pending >"$TMP/pend2.out" 2>&1
grep -q "count=0" "$TMP/pend2.out" || bad "the decided request is still pending"
# And the next request from that package is answered from the rule, not a prompt.
SRM_DB="$DB24" SRM_PKG=com.example.ask "$SRM" request com.example.ask >"$TMP/rq3.out" 2>&1
grep -q "^approved" "$TMP/rq3.out" || bad "an approved package was prompted again ($(cat "$TMP/rq3.out"))"
kill "$DAEMON24" 2>/dev/null

note "a rejected request becomes a deny rule and the app is refused"
DB25="$TMP/db25"
"$SRMD" --db "$DB25" --allow-unpriv --ttl 60 --request-timeout 30 2>"$TMP/srmd25.err" &
DAEMON25=$!
wait_ready "$DB25" || bad "DB25 daemon never listened"
SRM_DB="$DB25" SRM_PKG=com.example.no "$SRM" request com.example.no >"$TMP/rj1.out" 2>&1
RJID=$(sed -n 's/^pending=\([0-9]*\).*/\1/p' "$TMP/rj1.out")
[ -n "${RJID:-}" ] || bad "the rejected case produced no pending id"
SRM_DB="$DB25" "$SRM" reject "$RJID" >"$TMP/rj2.out" 2>&1 || bad "reject failed ($(cat "$TMP/rj2.out"))"
SRM_DB="$DB25" SRM_PKG=com.example.no "$SRM" auth com.example.no >"$TMP/rj3.out" 2>&1
grep -q "deny" "$TMP/rj3.out" || bad "rejection did not become a deny rule ($(cat "$TMP/rj3.out"))"
SRM_DB="$DB25" SRM_PKG=com.example.no "$SRM" open com.example.no >"$TMP/rj4.out" 2>&1 && bad "a rejected package opened a session"
grep -q "denied" "$TMP/rj4.out" || bad "the rejected package got no explicit denial ($(cat "$TMP/rj4.out"))"
grep -q "op=request-rejected decision=allow" "$DB25/audit.log" || bad "the rejection is not audited"
kill "$DAEMON25" 2>/dev/null

note "an unanswered request times out with a denial and no rule"
DB26="$TMP/db26"
"$SRMD" --db "$DB26" --allow-unpriv --ttl 60 --request-timeout 1 2>"$TMP/srmd26.err" &
DAEMON26=$!
wait_ready "$DB26" || bad "DB26 daemon never listened"
SRM_DB="$DB26" SRM_PKG=com.example.slow "$SRM" request com.example.slow >"$TMP/to1.out" 2>&1
grep -q "timeout=1" "$TMP/to1.out" || bad "the timeout flag did not reach the daemon ($(cat "$TMP/to1.out"))"
n=0
while [ $n -lt 40 ]; do
  grep -q "op=request-timeout decision=deny com.example.slow" "$DB26/audit.log" 2>/dev/null && break
  sleep 0.1; n=$((n+1))
done
grep -q "op=request-timeout decision=deny com.example.slow" "$DB26/audit.log" || bad "an unanswered request was not denied at the deadline ($(tail -n 3 "$DB26/audit.log" 2>&1))"
SRM_DB="$DB26" "$SRM" pending >"$TMP/to2.out" 2>&1
grep -q "count=0" "$TMP/to2.out" || bad "the timed-out request is still listed ($(cat "$TMP/to2.out"))"
SRM_DB="$DB26" SRM_PKG=com.example.slow "$SRM" open com.example.slow >"$TMP/to3.out" 2>&1 && bad "a timed-out package opened a session"
grep -q "denied" "$TMP/to3.out" || bad "a timed-out package got no explicit denial ($(cat "$TMP/to3.out"))"
grep -q "com.example.slow" "$DB26/policy.conf" && bad "a timeout wrote a policy rule"
kill "$DAEMON26" 2>/dev/null

note "grant duration: one-shot is spent by first use, timed stops at its clock"
DB27="$TMP/db27"
"$SRMD" --db "$DB27" --allow-unpriv --ttl 60 --request-timeout 30 2>"$TMP/srmd27.err" &
DAEMON27=$!
wait_ready "$DB27" || bad "DB27 daemon never listened"
SRM_DB="$DB27" SRM_PKG=com.example.once "$SRM" request com.example.once once >"$TMP/d27req.out" 2>&1
grep -q "want=once" "$TMP/d27req.out" || bad "the request did not carry its duration ($(cat "$TMP/d27req.out"))"
D27=$(sed -n 's/^pending=\([0-9]*\).*/\1/p' "$TMP/d27req.out")
SRM_DB="$DB27" "$SRM" pending >"$TMP/d27pend.out" 2>&1
grep -q ":once" "$TMP/d27pend.out" || bad "pending does not show the requested duration ($(cat "$TMP/d27pend.out"))"
SRM_DB="$DB27" "$SRM" approve "$D27" once >"$TMP/d27appr.out" 2>&1 || bad "approve once failed ($(cat "$TMP/d27appr.out"))"
SRM_DB="$DB27" SRM_PKG=com.example.once "$SRM" auth com.example.once >"$TMP/d27auth.out" 2>&1
grep -q "allow .* once" "$TMP/d27auth.out" || bad "auth does not report the one-shot grant ($(cat "$TMP/d27auth.out"))"
grep -q "pkg com.example.once allow once" "$DB27/policy.conf" || bad "the one-shot rule is not on disk ($(cat "$DB27/policy.conf" 2>&1))"
SRM_DB="$DB27" SRM_PKG=com.example.once "$SRM" open com.example.once >"$TMP/d27open1.out" 2>&1 || bad "the one-shot grant did not open a session ($(cat "$TMP/d27open1.out"))"
grep -q "consumed=once" "$TMP/d27open1.out" || bad "the open did not report the consumption ($(cat "$TMP/d27open1.out"))"
sleep 0.3   # close under the reaper's tick so the session write cannot race the rule write
SRM_DB="$DB27" SRM_PKG=com.example.once "$SRM" open com.example.once >"$TMP/d27open2.out" 2>&1 && bad "a spent one-shot grant opened a second session"
grep -q "denied" "$TMP/d27open2.out" || bad "the spent grant gave no explicit denial ($(cat "$TMP/d27open2.out"))"
grep -q "op=grant-consumed decision=allow" "$DB27/audit.log" || bad "the consumption is not audited"
grep -q "com.example.once" "$DB27/policy.conf" && bad "the spent rule is still on disk"
# Timed: honoured before its clock, refused after it, and removed by the daemon.
SRM_DB="$DB27" SRM_PKG=com.example.timed "$SRM" request com.example.timed 2 >"$TMP/d27t1.out" 2>&1
grep -q "want=2s" "$TMP/d27t1.out" || bad "the timed request lost its duration ($(cat "$TMP/d27t1.out"))"
T27=$(sed -n 's/^pending=\([0-9]*\).*/\1/p' "$TMP/d27t1.out")
SRM_DB="$DB27" "$SRM" approve "$T27" 2 >"$TMP/d27t2.out" 2>&1 || bad "approve 2s failed ($(cat "$TMP/d27t2.out"))"
SRM_DB="$DB27" SRM_PKG=com.example.timed "$SRM" auth com.example.timed >"$TMP/d27t3.out" 2>&1
grep -q "until [0-9]" "$TMP/d27t3.out" || bad "auth does not report the deadline ($(cat "$TMP/d27t3.out"))"
SRM_DB="$DB27" SRM_PKG=com.example.timed "$SRM" open com.example.timed >"$TMP/d27t4.out" 2>&1 || bad "the timed grant did not work before expiry ($(cat "$TMP/d27t4.out"))"
sleep 3
n=0
while [ $n -lt 40 ]; do
  grep -q "op=grant-expired decision=deny com.example.timed" "$DB27/audit.log" 2>/dev/null && break
  sleep 0.1; n=$((n+1))
done
grep -q "op=grant-expired decision=deny com.example.timed" "$DB27/audit.log" || bad "the expired grant was not audited ($(tail -n 3 "$DB27/audit.log" 2>&1))"
SRM_DB="$DB27" SRM_PKG=com.example.timed "$SRM" auth com.example.timed >"$TMP/d27t5.out" 2>&1
grep -q "deny" "$TMP/d27t5.out" || bad "an expired grant still reads as allow ($(cat "$TMP/d27t5.out"))"
SRM_DB="$DB27" SRM_PKG=com.example.timed "$SRM" open com.example.timed >"$TMP/d27t6.out" 2>&1 && bad "an expired grant opened a session"
grep -q "com.example.timed" "$DB27/policy.conf" && bad "the expired rule is still on disk"
# Permanent is unchanged.
SRM_DB="$DB27" "$SRM" grant com.example.perm >/dev/null 2>&1
SRM_DB="$DB27" SRM_PKG=com.example.perm "$SRM" auth com.example.perm >"$TMP/d27p.out" 2>&1
grep -q "allow .* permanent" "$TMP/d27p.out" || bad "a plain grant is not reported as permanent ($(cat "$TMP/d27p.out"))"
kill "$DAEMON27" 2>/dev/null

note "deny and revoke outrank any grant duration, and an unspent once survives a veto"
DB28="$TMP/db28"
"$SRMD" --db "$DB28" --allow-unpriv --ttl 60 --request-timeout 30 2>"$TMP/srmd28.err" &
DAEMON28=$!
wait_ready "$DB28" || bad "DB28 daemon never listened"
# Grant, then veto: the grant must be kept (not destroyed) and ignored.
SRM_DB="$DB28" SRM_PKG=com.example.both "$SRM" request com.example.both 600 >"$TMP/d28r.out" 2>&1
D28=$(sed -n 's/^pending=\([0-9]*\).*/\1/p' "$TMP/d28r.out")
[ -n "$D28" ] || bad "the timed request produced no pending row ($(cat "$TMP/d28r.out"))"
SRM_DB="$DB28" "$SRM" approve "$D28" 600 >"$TMP/d28a.out" 2>&1 || bad "approve 600 failed ($(cat "$TMP/d28a.out"))"
grep -q "600s" "$TMP/d28a.out" || bad "approve did not apply the duration ($(cat "$TMP/d28a.out"))"
SRM_DB="$DB28" SRM_PKG=com.example.both "$SRM" open com.example.both >"$TMP/d28open0.out" 2>&1 || bad "the timed grant did not work before the veto ($(cat "$TMP/d28open0.out"))"
SRM_DB="$DB28" "$SRM" deny com.example.both >"$TMP/d28deny.out" 2>&1 || bad "deny after grant failed ($(cat "$TMP/d28deny.out"))"
grep -q "pkg com.example.both allow until" "$DB28/policy.conf" || bad "the grant was destroyed by the deny ($(cat "$DB28/policy.conf"))"
grep -q "pkg com.example.both deny" "$DB28/policy.conf" || bad "the veto is not on disk"
SRM_DB="$DB28" SRM_PKG=com.example.both "$SRM" open com.example.both >"$TMP/d28open1.out" 2>&1 && bad "a vetoed package opened a session"
grep -q "deny rule for this package is in force" "$TMP/d28open1.out" || bad "the denial does not name the deny rule ($(cat "$TMP/d28open1.out"))"
grep -q "op=open decision=deny com.example.both veto=deny" "$DB28/audit.log" || bad "the audit does not name the veto"
# The other order must end in denial too.
SRM_DB="$DB28" "$SRM" deny com.example.order2 >/dev/null 2>&1
SRM_DB="$DB28" "$SRM" grant com.example.order2 >"$TMP/d28g2.out" 2>&1
grep -q "deny veto still in force" "$TMP/d28g2.out" || bad "grant after deny does not say the veto stands ($(cat "$TMP/d28g2.out"))"
SRM_DB="$DB28" SRM_PKG=com.example.order2 "$SRM" open com.example.order2 >"$TMP/d28open2.out" 2>&1 && bad "deny-then-grant produced a session"
# Removing the veto restores the still-unexpired grant, and a once grant is not
# spent while the veto is in force.
SRM_DB="$DB28" "$SRM" undeny com.example.both >"$TMP/d28un.out" 2>&1 || bad "undeny failed ($(cat "$TMP/d28un.out"))"
grep -q "now=allow" "$TMP/d28un.out" || bad "removing the veto did not restore the grant ($(cat "$TMP/d28un.out"))"
SRM_DB="$DB28" SRM_PKG=com.example.both "$SRM" open com.example.both >"$TMP/d28open3.out" 2>&1 || bad "the restored grant cannot open ($(cat "$TMP/d28open3.out"))"
SRM_DB="$DB28" "$SRM" close 2 >/dev/null 2>&1
SRM_DB="$DB28" "$SRM" request com.example.once2 once >"$TMP/d28o1.out" 2>&1
D28O=$(sed -n 's/^pending=\([0-9]*\).*/\1/p' "$TMP/d28o1.out")
SRM_DB="$DB28" "$SRM" approve "$D28O" once >/dev/null 2>&1
SRM_DB="$DB28" "$SRM" deny com.example.once2 >/dev/null 2>&1
SRM_DB="$DB28" SRM_PKG=com.example.once2 "$SRM" open com.example.once2 >"$TMP/d28o2.out" 2>&1 && bad "a vetoed once grant opened a session"
grep -q "pkg com.example.once2 allow once" "$DB28/policy.conf" || bad "the once grant was spent while vetoed ($(cat "$DB28/policy.conf"))"
grep -q "op=grant-consumed.*com.example.once2" "$DB28/audit.log" && bad "a vetoed once grant was reported as consumed"
SRM_DB="$DB28" "$SRM" undeny com.example.once2 >/dev/null 2>&1
SRM_DB="$DB28" SRM_PKG=com.example.once2 "$SRM" open com.example.once2 >"$TMP/d28o3.out" 2>&1 || bad "the unspent once grant is unusable after undeny ($(cat "$TMP/d28o3.out"))"
grep -q "consumed=once" "$TMP/d28o3.out" || bad "the once grant was not consumed by its first real use ($(cat "$TMP/d28o3.out"))"
# Revoke over an active timed grant: gone from disk, audited, still denied after a restart.
SRM_DB="$DB28" "$SRM" close 3 >/dev/null 2>&1
SRM_DB="$DB28" "$SRM" grant com.example.rev >/dev/null 2>&1
SRM_DB="$DB28" SRM_PKG=com.example.rev "$SRM" request com.example.rev 600 >"$TMP/d28v1.out" 2>&1
D28V=$(sed -n 's/^pending=\([0-9]*\).*/\1/p' "$TMP/d28v1.out")
SRM_DB="$DB28" "$SRM" approve "$D28V" 600 >/dev/null 2>&1
SRM_DB="$DB28" "$SRM" revoke >"$TMP/d28rev.out" 2>&1 || bad "revoke failed ($(cat "$TMP/d28rev.out"))"
grep -q "rules=" "$TMP/d28rev.out" || bad "revoke reports no rule count ($(cat "$TMP/d28rev.out"))"
grep -q "com.example.rev" "$DB28/policy.conf" && bad "revoke left the timed grant on disk"
SRM_DB="$DB28" SRM_PKG=com.example.rev "$SRM" open com.example.rev >"$TMP/d28v2.out" 2>&1 && bad "a revoked package opened a session"
grep -q "no grant for this app" "$TMP/d28v2.out" || bad "the revoked package got no explicit denial ($(cat "$TMP/d28v2.out"))"
grep -q "op=revoke decision=allow" "$DB28/audit.log" || bad "the revoke is not audited"
kill "$DAEMON28" 2>/dev/null
n=0; while kill -0 "$DAEMON28" 2>/dev/null && [ $n -lt 50 ]; do sleep 0.1; n=$((n+1)); done
"$SRMD" --db "$DB28" --allow-unpriv --ttl 60 2>"$TMP/srmd28b.err" &
DAEMON28=$!
wait_ready "$DB28" || bad "DB28 daemon did not restart"
SRM_DB="$DB28" SRM_PKG=com.example.rev "$SRM" open com.example.rev >"$TMP/d28v3.out" 2>&1 && bad "the revoked package opened a session after a restart"
grep -q "no grant for this app" "$TMP/d28v3.out" || bad "the denial did not survive the restart ($(cat "$TMP/d28v3.out"))"
grep -q "com.example.rev" "$DB28/policy.conf" && bad "the grant came back after the restart"
kill "$DAEMON28" 2>/dev/null

note "bpf diagnostic status is read-only and start needs the root executor"
"$SRM" bpf-diag status >"$TMP/bpfdiag.out" 2>&1 || bad "bpf-diag status failed ($(cat "$TMP/bpfdiag.out"))"
grep -q "state=stopped" "$TMP/bpfdiag.out" || bad "bpf-diag status did not report stopped ($(cat "$TMP/bpfdiag.out"))"
grep -q "helper=" "$TMP/bpfdiag.out" || bad "bpf-diag status did not report helper state ($(cat "$TMP/bpfdiag.out"))"
"$SRM" bpf-diag start >"$TMP/bpfstart.out" 2>&1 && bad "bpf-diag start without a root executor succeeded"
grep -q "root executor" "$TMP/bpfstart.out" || bad "bpf-diag start denial did not name the root executor ($(cat "$TMP/bpfstart.out"))"

note "zygisk: status, provider conflict, per-app unmount policy"
"$SRM" zygisk status >"$TMP/zs0.out" 2>&1 || bad "zygisk status failed ($(cat "$TMP/zs0.out"))"
grep -q "phase=unsupported" "$TMP/zs0.out" || bad "empty module set was not reported unsupported ($(cat "$TMP/zs0.out"))"
"$SRM" zygisk start >"$TMP/zstart0.out" 2>&1 && bad "zygisk start without a provider succeeded"
grep -q "no late-load Zygisk provider" "$TMP/zstart0.out" || bad "missing provider refusal not named ($(cat "$TMP/zstart0.out"))"

mkdir -p "$SRM_DB/modules/zygisksu/bin" "$SRM_DB/modules/rezygisk/lib64"
printf 'id=zygisksu\nname=NyaZygisk\nversion=v2.7\nversionCode=207\n' >"$SRM_DB/modules/zygisksu/module.prop"
printf '#!/system/bin/sh\nexit 0\n' >"$SRM_DB/modules/zygisksu/late-load.sh"
printf '#!/system/bin/sh\nexit 0\n' >"$SRM_DB/modules/zygisksu/bin/zygisk-ptrace64"
printf 'id=rezygisk\nname=ReZygisk\nversion=1.0\nversionCode=1\n' >"$SRM_DB/modules/rezygisk/module.prop"
printf '#!/system/bin/sh\nexit 0\n' >"$SRM_DB/modules/rezygisk/post-fs-data.sh"
: >"$SRM_DB/modules/rezygisk/lib64/libzygisk.so"
"$SRM" zygisk status >"$TMP/zs1.out" 2>&1 || bad "zygisk status with provider failed ($(cat "$TMP/zs1.out"))"
grep -q "provider=zygisksu adapter=nyazygisk" "$TMP/zs1.out" || bad "NyaZygisk adapter not reported ($(cat "$TMP/zs1.out"))"
grep -q "legacy=rezygisk" "$TMP/zs1.out" || bad "legacy provider not reported ($(cat "$TMP/zs1.out"))"
"$SRM" zygisk start >"$TMP/zstart1.out" 2>&1 && bad "zygisk start without a root executor succeeded"
grep -q "root executor" "$TMP/zstart1.out" || bad "zygisk start denial did not name the root executor ($(cat "$TMP/zstart1.out"))"

"$SRM" zygisk umount com.example.app on >"$TMP/zu1.out" 2>&1 || bad "zygisk umount on failed ($(cat "$TMP/zu1.out"))"
grep -q "pkg com.example.app on" "$SRM_DB/zygisk/umount.conf" || bad "umount policy not written"
"$SRM" zygisk umount >"$TMP/zu2.out" 2>&1 || bad "zygisk umount status failed"
grep -q "apps=com.example.app" "$TMP/zu2.out" || bad "umount status missing package ($(cat "$TMP/zu2.out"))"
"$SRM" zygisk status >"$TMP/zs2.out" 2>&1 || bad "zygisk status after umount failed"
grep -q "umount=com.example.app" "$TMP/zs2.out" || bad "status missing umount list ($(cat "$TMP/zs2.out"))"
"$SRM" zygisk umount com.example.app off >"$TMP/zu3.out" 2>&1 || bad "zygisk umount off failed"
"$SRM" zygisk umount bad/pkg on >"$TMP/zu4.out" 2>&1 && bad "invalid package accepted for umount"
grep -q "per-app\|invalid package" "$TMP/zu4.out" || bad "invalid umount package not refused ($(cat "$TMP/zu4.out"))"

mkdir -p "$SRM_DB/modules/othernyaz/bin"
printf 'id=othernyaz\nname=NyaZygisk Fork\nversion=v1\nversionCode=1\n' >"$SRM_DB/modules/othernyaz/module.prop"
printf '#!/system/bin/sh\nexit 0\n' >"$SRM_DB/modules/othernyaz/late-load.sh"
printf '#!/system/bin/sh\nexit 0\n' >"$SRM_DB/modules/othernyaz/bin/zygisk-ptrace64"
"$SRM" zygisk status >"$TMP/zs3.out" 2>&1 || bad "zygisk status with conflict failed"
grep -q "phase=conflict" "$TMP/zs3.out" || bad "conflict not reported ($(cat "$TMP/zs3.out"))"
"$SRM" zygisk start >"$TMP/zstart2.out" 2>&1 && bad "zygisk start with conflicting providers succeeded"
grep -q "Zygisk conflict" "$TMP/zstart2.out" || bad "conflict refusal not named ($(cat "$TMP/zstart2.out"))"
rm -rf "$SRM_DB/modules/othernyaz" "$SRM_DB/modules/rezygisk" "$SRM_DB/modules/zygisksu"

note "zygisk: start fails when a moved daemon PID is not in the cgroup root"
DBZK="$TMP/dbzk"
ZKROOT="$TMP/fake-zk/root"
ZKPROC="$TMP/fake-zk/proc"
ZKCGROUP="$TMP/fake-zk/cgroup"
ZKBIN="$TMP/fake-zk/bin"
FAKEZN=42424
mkdir -p "$DBZK/modules/zygisksu/bin" "$ZKPROC/$FAKEZN" "$ZKCGROUP" "$ZKBIN"
printf 'id=zygisksu\nname=NyaZygisk\nversion=v2.7\nversionCode=207\n' >"$DBZK/modules/zygisksu/module.prop"
printf '#!/bin/sh\nexit 0\n' >"$DBZK/modules/zygisksu/late-load.sh"
printf '#!/bin/sh\nexit 0\n' >"$DBZK/modules/zygisksu/bin/zygisk-ptrace64"
chmod 755 "$DBZK/modules/zygisksu/late-load.sh" "$DBZK/modules/zygisksu/bin/zygisk-ptrace64"
printf '#!/bin/sh\nif [ "$1" = "-c" ]; then exec /bin/sh -c "$2"; fi\nexit 2\n' >"$ZKROOT"
chmod 755 "$ZKROOT"
printf '#!/bin/sh\nif [ "$1" = "zn-daemon" ]; then echo %s; exit 0; fi\nexit 1\n' "$FAKEZN" >"$ZKBIN/pidof"
chmod 755 "$ZKBIN/pidof"
printf '0::/uid_0/pid_19023\n' >"$ZKPROC/$FAKEZN/cgroup"
SRM_CGROUP_ROOT="$ZKCGROUP" SRM_CGROUP_PROC="$ZKPROC" PATH="$ZKBIN:$PATH" \
  "$SRMD" --db "$DBZK" --allow-unpriv --ttl 60 --root-exec "$ZKROOT" 2>"$TMP/dbzk.err" &
DAEMONZK=$!
wait_ready "$DBZK" || bad "DBZK daemon never listened ($(cat "$TMP/dbzk.err"))"
mkdir -p "$ZKPROC/$DAEMONZK"
printf '0::/\n' >"$ZKPROC/$DAEMONZK/cgroup"
SRM_DB="$DBZK" "$SRM" zygisk start >"$TMP/zk-start.out" 2>&1
rc=$?
[ "$rc" -ne 0 ] || bad "zygisk start succeeded when a daemon PID was not in the cgroup root"
grep -q "cannot protect root chain from Zygote restart" "$TMP/zk-start.out" || bad "cgroup failure was not named ($(cat "$TMP/zk-start.out"))"
grep -q "bad=$FAKEZN" "$TMP/zk-start.out" || bad "cgroup failure did not name the daemon PID ($(cat "$TMP/zk-start.out"))"

note "zygisk: stop is bounded when the provider status probe hangs after exit"
# Fake Zygisk Next: exit returns, status prints inject_state:1 then never
# returns. Stop must not wait on that probe or report a failed stop.
printf '#!/bin/sh\nexit 1\n' >"$ZKBIN/pidof"
rm -f "$DBZK/modules/zygisksu/late-load.sh" "$DBZK/modules/zygisksu/bin/zygisk-ptrace64"
printf 'id=zygisksu\nname=Zygisk Next\nversion=1.5.3\nversionCode=880\n' >"$DBZK/modules/zygisksu/module.prop"
: >"$DBZK/modules/zygisksu/post-fs-data.sh"
: >"$DBZK/modules/zygisksu/machikado"
cat >"$DBZK/modules/zygisksu/bin/zygiskd64" <<'EOF'
#!/bin/sh
case "$1" in
  exit) exit 0 ;;
  status) printf 'inject_state:1\n'; exec sleep 60 ;;
esac
exit 0
EOF
chmod 755 "$DBZK/modules/zygisksu/bin/zygiskd64" "$DBZK/modules/zygisksu/post-fs-data.sh"
zk_t0=$(date +%s)
timeout 25 env SRM_DB="$DBZK" "$SRM" zygisk stop >"$TMP/zk-stop.out" 2>&1
rc=$?
zk_dt=$(($(date +%s) - zk_t0))
[ "$rc" -eq 0 ] || bad "zygisk stop failed when status hung ($(cat "$TMP/zk-stop.out"))"
grep -q "phase=ready state=READY" "$TMP/zk-stop.out" || bad "zygisk stop did not report ready after a hung status probe ($(cat "$TMP/zk-stop.out"))"
[ "$zk_dt" -le 15 ] || bad "zygisk stop took ${zk_dt}s with a hung status probe"
kill "$DAEMONZK" 2>/dev/null
DAEMONZK=

note "soft-reboot: dry-run plan, idle status, and refusal without root executor"
"$SRM" soft-reboot status >"$TMP/srst.out" 2>&1 || bad "soft-reboot status failed ($(cat "$TMP/srst.out"))"
grep -q "state=idle scope=phantom android_userspace=untouched" "$TMP/srst.out" || bad "soft-reboot idle status missing ($(cat "$TMP/srst.out"))"
"$SRM" soft-reboot dry-run >"$TMP/srdry.out" 2>&1 || bad "soft-reboot dry-run failed ($(cat "$TMP/srdry.out"))"
grep -q "^soft-restart dry-run$" "$TMP/srdry.out" || bad "dry-run heading missing ($(cat "$TMP/srdry.out"))"
grep -q "^scope=phantom$" "$TMP/srdry.out" || bad "dry-run scope missing"
grep -q "^android_userspace=untouched$" "$TMP/srdry.out" || bad "dry-run Android scope missing"
grep -q "^property_changes=none$" "$TMP/srdry.out" || bad "dry-run property rule missing"
grep -q "^cleanup=tracked-cgroup-only$" "$TMP/srdry.out" || bad "dry-run cleanup rule missing"
grep -q "^stage=emulated-soft-reboot$" "$TMP/srdry.out" || bad "dry-run emulated stage missing"
grep -q "^stage=late-load$" "$TMP/srdry.out" || bad "dry-run late-load stage missing"
grep -q "^actions=none (dry run)$" "$TMP/srdry.out" || bad "dry-run no-action marker missing"

# Zygisk Next's emulated hook exits its daemon; the scoped restart keeps zygote
# alive and must skip that hook in the plan.
mkdir -p "$SRM_DB/modules/zygisksu/bin"
printf 'id=zygisksu\nname=Zygisk Next\nversion=1.5.3\nversionCode=880\n' >"$SRM_DB/modules/zygisksu/module.prop"
printf '#!/system/bin/sh\n./bin/zygiskd daemon\n' >"$SRM_DB/modules/zygisksu/post-fs-data.sh"
: >"$SRM_DB/modules/zygisksu/machikado"
printf '#!/system/bin/sh\nexit 0\n' >"$SRM_DB/modules/zygisksu/bin/zygiskd64"
printf '#!/system/bin/sh\nexit 0\n' >"$SRM_DB/modules/zygisksu/emulated-soft-reboot.sh"
chmod 755 "$SRM_DB/modules/zygisksu/bin/zygiskd64"
"$SRM" soft-reboot dry-run >"$TMP/srdry2.out" 2>&1 || bad "soft-reboot dry-run with Zygisk Next failed ($(cat "$TMP/srdry2.out"))"
grep -q "^zygisknext=preserve id=zygisksu runtime=.* reason=zygote-alive$" "$TMP/srdry2.out" || bad "dry-run did not preserve Zygisk Next ($(cat "$TMP/srdry2.out"))"
grep -q "^emulated_hook_skipped=.*/zygisksu/emulated-soft-reboot.sh reason=zygote-alive$" "$TMP/srdry2.out" || bad "dry-run did not report the skipped Zygisk Next hook ($(cat "$TMP/srdry2.out"))"
grep -q "^script=.*/zygisksu/emulated-soft-reboot.sh$" "$TMP/srdry2.out" && bad "dry-run kept the Zygisk Next hook as a runnable script"
rm -rf "$SRM_DB/modules/zygisksu"
"$SRM" soft-reboot >"$TMP/srstart.out" 2>&1 && bad "soft-reboot start without a root executor succeeded"
grep -q "root executor" "$TMP/srstart.out" || bad "soft-reboot root-executor refusal missing ($(cat "$TMP/srstart.out"))"
[ -e "$SRM_DB/soft-reboot-guard" ] && bad "dry-run or refused start created a guard directory"

note "ksud module config: persist, temp override, stdin, delete, clear, --internal, limits"
KSUD_BIN=${KSUD:-./ksud}
CFG="$TMP/ksudcfg"
if [ ! -x "$KSUD_BIN" ]; then
  bad "ksud binary not found at $KSUD_BIN"
else
  out=$(KSUD_MODULE_CONFIG_DIR="$CFG" KSU_MODULE=cfgmod "$KSUD_BIN" module config list 2>&1) || bad "empty config list failed: $out"
  echo "$out" | grep -q "No config entries found" || bad "empty list output wrong: $out"
  KSUD_MODULE_CONFIG_DIR="$CFG" KSU_MODULE=cfgmod "$KSUD_BIN" module config set alpha one || bad "config set failed"
  [ "$(KSUD_MODULE_CONFIG_DIR="$CFG" KSU_MODULE=cfgmod "$KSUD_BIN" module config get alpha)" = "one" ] || bad "config get failed"
  KSUD_MODULE_CONFIG_DIR="$CFG" KSU_MODULE=cfgmod "$KSUD_BIN" module config set alpha two --temp || bad "config temp set failed"
  [ "$(KSUD_MODULE_CONFIG_DIR="$CFG" KSU_MODULE=cfgmod "$KSUD_BIN" module config get alpha)" = "two" ] || bad "temp config did not override persist"
  printf 'stdinval' | KSUD_MODULE_CONFIG_DIR="$CFG" KSU_MODULE=cfgmod "$KSUD_BIN" module config set beta --stdin || bad "config stdin set failed"
  [ "$(KSUD_MODULE_CONFIG_DIR="$CFG" KSU_MODULE=cfgmod "$KSUD_BIN" module config get beta)" = "stdinval" ] || bad "config stdin value wrong"
  out=$(KSUD_MODULE_CONFIG_DIR="$CFG" KSU_MODULE=cfgmod "$KSUD_BIN" module config list)
  echo "$out" | grep -q '^alpha=two$' || bad "config list missing temp override: $out"
  echo "$out" | grep -q '^beta=stdinval$' || bad "config list missing persist key: $out"
  KSUD_MODULE_CONFIG_DIR="$CFG" KSU_MODULE=cfgmod "$KSUD_BIN" module config delete alpha --temp || bad "config temp delete failed"
  [ "$(KSUD_MODULE_CONFIG_DIR="$CFG" KSU_MODULE=cfgmod "$KSUD_BIN" module config get alpha)" = "one" ] || bad "persist value lost after temp delete"
  KSUD_MODULE_CONFIG_DIR="$CFG" KSU_MODULE=cfgmod "$KSUD_BIN" module config delete beta || bad "config persist delete failed"
  KSUD_MODULE_CONFIG_DIR="$CFG" KSU_MODULE=cfgmod "$KSUD_BIN" module config get beta >/dev/null 2>&1 && bad "deleted key still readable"
  KSUD_MODULE_CONFIG_DIR="$CFG" KSU_MODULE=cfgmod "$KSUD_BIN" module config clear --temp || bad "config clear failed"
  KSUD_MODULE_CONFIG_DIR="$CFG" "$KSUD_BIN" module config --internal demo set gamma three || bad "--internal config set failed"
  [ "$(KSUD_MODULE_CONFIG_DIR="$CFG" "$KSUD_BIN" module config --internal demo get gamma)" = "three" ] || bad "--internal config get failed"
  KSUD_MODULE_CONFIG_DIR="$CFG" "$KSUD_BIN" module config get gamma >/dev/null 2>&1 && bad "config ran without KSU_MODULE or --internal"
  KSUD_MODULE_CONFIG_DIR="$CFG" KSU_MODULE=cfgmod "$KSUD_BIN" module config set 'bad key' v >/dev/null 2>&1 && bad "invalid config key was accepted"
  i=1
  while [ $i -le 32 ]; do
    KSUD_MODULE_CONFIG_DIR="$CFG" "$KSUD_BIN" module config --internal limitmod set "k$i" v >/dev/null 2>&1 || bad "limit config set k$i failed"
    i=$((i + 1))
  done
  KSUD_MODULE_CONFIG_DIR="$CFG" "$KSUD_BIN" module config --internal limitmod set k33 v >/dev/null 2>&1 && bad "config accepted more than 32 entries"
fi

note "ksud module risk: status, enable, disable, stored values, bad arguments"
KSUD_BIN=${KSUD:-./ksud}
RISK_CFG="$TMP/ksudriskcfg"
if [ ! -x "$KSUD_BIN" ]; then
  bad "ksud binary not found at $KSUD_BIN"
else
  out=$(KSUD_MODULE_CONFIG_DIR="$RISK_CFG" "$KSUD_BIN" module risk status 2>&1) || bad "risk status failed: $out"
  [ "$out" = "Enabled" ] || bad "default risk status is not Enabled: $out"
  out=$(KSUD_MODULE_CONFIG_DIR="$RISK_CFG" "$KSUD_BIN" module risk disable 2>&1) || bad "risk disable failed: $out"
  [ "$out" = "Disabled" ] || bad "risk disable output wrong: $out"
  RFILE="$RISK_CFG/internal.ksud.risk/persist/risk.enabled"
  [ "$(cat "$RFILE" 2>/dev/null)" = "false" ] || bad "risk disable did not store false"
  [ "$(KSUD_MODULE_CONFIG_DIR="$RISK_CFG" "$KSUD_BIN" module risk status 2>/dev/null)" = "Disabled" ] || bad "disabled risk status wrong"
  printf ' 1 \n' > "$RFILE"
  [ "$(KSUD_MODULE_CONFIG_DIR="$RISK_CFG" "$KSUD_BIN" module risk status 2>/dev/null)" = "Enabled" ] || bad "stored 1 did not report Enabled"
  printf 'TrUe' > "$RFILE"
  [ "$(KSUD_MODULE_CONFIG_DIR="$RISK_CFG" "$KSUD_BIN" module risk status 2>/dev/null)" = "Enabled" ] || bad "stored TrUe did not report Enabled"
  printf 'yes' > "$RFILE"
  [ "$(KSUD_MODULE_CONFIG_DIR="$RISK_CFG" "$KSUD_BIN" module risk status 2>/dev/null)" = "Disabled" ] || bad "stored yes did not report Disabled"
  out=$(KSUD_MODULE_CONFIG_DIR="$RISK_CFG" "$KSUD_BIN" module risk enable 2>&1) || bad "risk enable failed: $out"
  [ "$out" = "Enabled" ] || bad "risk enable output wrong: $out"
  [ "$(cat "$RFILE" 2>/dev/null)" = "true" ] || bad "risk enable did not store true"
  KSUD_MODULE_CONFIG_DIR="$RISK_CFG" "$KSUD_BIN" module risk >/dev/null 2>&1 && bad "module risk accepted no action"
  KSUD_MODULE_CONFIG_DIR="$RISK_CFG" "$KSUD_BIN" module risk bogus >/dev/null 2>&1 && bad "module risk accepted unknown action"
  KSUD_MODULE_CONFIG_DIR="$RISK_CFG" "$KSUD_BIN" module risk status extra >/dev/null 2>&1 && bad "module risk accepted extra arguments"
fi

note "module install risk gate: block High, pause Low/Medium, timeout, confirm, disable switch, fail closed"
RB="$TMP/riskbin"
DB_RISK="$TMP/dbrisk"
mkdir -p "$RB" "$DB_RISK"
cp ./srmd "$RB/srmd" || bad "could not copy srmd for the risk daemon"
printf '#!/bin/sh\nexit 0\n' > "$RB/module_install.sh"
chmod 755 "$RB/srmd" "$RB/module_install.sh"
RISK_ALLOW="$TMP/risk-allow"
EXECRISK="$TMP/risk_root_exec"
cat > "$EXECRISK" <<'EOF'
#!/bin/sh
cmd=$2
case "$cmd" in
  *risk-confirm*)
    [ -f "$RISK_ALLOW" ] && exit 0
    exit 1;;
  *module_install.sh*)
    echo FAKE_MODULE_INSTALL_OK
    exit 0;;
  *getevent*)
    exit 1;;
esac
exec sh -c "$cmd"
EOF
chmod 755 "$EXECRISK"
risk_make_zip() {
  python3 - "$1" "$2" "$3" <<'PY'
import sys, zipfile
path, name, text = sys.argv[1:4]
with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as z:
    z.writestr("module.prop", "id=riskprobe\nname=Risk Probe\nversion=1.0\nversionCode=1\n")
    z.writestr(name, text)
PY
}
RISK_HIGH="$TMP/risk-high.zip"
RISK_MED="$TMP/risk-medium.zip"
RISK_SAFE="$TMP/risk-safe.zip"
risk_make_zip "$RISK_HIGH" "system/etc/payload.txt" "fateh7"
risk_make_zip "$RISK_MED" "system/etc/note.txt" "integrity box"
risk_make_zip "$RISK_SAFE" "system/etc/readme.txt" "hello world"
printf 'not a zip archive\n' > "$TMP/risk-corrupt.zip"
RISK_ALLOW="$RISK_ALLOW" SRM_RISK_VOLUME_CMD="risk-confirm" SRM_DB="$DB_RISK" \
  "$RB/srmd" --db "$DB_RISK" --allow-unpriv --ttl 60 --root-exec "$EXECRISK" \
  2>"$TMP/srmdrisk.err" &
DAEMONR=$!
wait_ready "$DB_RISK" || bad "risk daemon never became ready ($(cat "$TMP/srmdrisk.err"))"
SRM_DB="$DB_RISK" "$SRM" grant com.example.risk >/dev/null 2>&1 || bad "risk grant failed"
SRM_DB="$DB_RISK" SRM_PKG=com.example.risk "$SRM" open com.example.risk >"$TMP/riskopen.out" 2>&1 || bad "risk session open failed ($(cat "$TMP/riskopen.out"))"
RS=$(sed -n 's/.*session=\([0-9]*\).*/\1/p' "$TMP/riskopen.out" | head -n1)
[ -n "${RS:-}" ] || bad "no session id for the risk daemon"

SRM_DB="$DB_RISK" SRM_SESSION="${RS:-0}" "$SRM" install "$TMP/risk-corrupt.zip" >"$TMP/riskcorrupt.out" 2>&1 && bad "corrupt zip was accepted with risk detection enabled"
grep -q "Risk scan failed" "$TMP/riskcorrupt.out" || bad "corrupt zip refusal is not named ($(cat "$TMP/riskcorrupt.out"))"
grep -q "op=module-install decision=deny risk scan failed" "$DB_RISK/audit.log" || bad "scan failure was not audited as deny"

SRM_DB="$DB_RISK" SRM_SESSION="${RS:-0}" "$SRM" install "$RISK_HIGH" >"$TMP/riskhigh.out" 2>&1 && bad "high-risk zip installed without confirmation"
grep -q "Installation Blocked" "$TMP/riskhigh.out" || bad "high-risk refusal does not show the block message ($(cat "$TMP/riskhigh.out"))"
grep -q "Severity: High" "$TMP/riskhigh.out" || bad "high-risk refusal does not name High severity"
grep -q "Closed-source binaries" "$TMP/riskhigh.out" || bad "high-risk refusal does not name the reason"
grep -q "FAKE_MODULE_INSTALL_OK" "$TMP/riskhigh.out" && bad "installer ran for a blocked High zip"
grep -q "op=module-install decision=deny risk blocked severity=High" "$DB_RISK/audit.log" || bad "High block was not audited"

SRM_DB="$DB_RISK" SRM_SESSION="${RS:-0}" "$SRM" install "$RISK_MED" >"$TMP/riskmed.out" 2>&1 && bad "medium-risk zip installed without volume-down confirmation"
grep -q "Installation Paused" "$TMP/riskmed.out" || bad "medium-risk refusal does not show the pause message ($(cat "$TMP/riskmed.out"))"
grep -q "Severity: Medium" "$TMP/riskmed.out" || bad "medium-risk refusal does not name Medium severity"
grep -q "Installation Stopped" "$TMP/riskmed.out" || bad "medium-risk timeout message missing"
grep -q "Permission confirmation timed out" "$TMP/riskmed.out" || bad "medium-risk timeout reason missing"
grep -q "FAKE_MODULE_INSTALL_OK" "$TMP/riskmed.out" && bad "installer ran after confirmation timeout"
grep -q "op=module-install decision=deny risk timeout severity=Medium" "$DB_RISK/audit.log" || bad "Medium timeout was not audited"

: > "$RISK_ALLOW"
SRM_DB="$DB_RISK" SRM_SESSION="${RS:-0}" "$SRM" install "$RISK_MED" >"$TMP/riskmedok.out" 2>&1 || bad "medium-risk zip was not installed after confirmation ($(cat "$TMP/riskmedok.out"))"
grep -q "Installation allowed after user confirmation" "$TMP/riskmedok.out" || bad "confirmed install output lacks the allowed notice"
grep -q "FAKE_MODULE_INSTALL_OK" "$TMP/riskmedok.out" || bad "confirmed install did not run the installer"
grep -q "op=module-install decision=allow .*risk=confirmed" "$DB_RISK/audit.log" || bad "confirmed install was not audited"

SRM_DB="$DB_RISK" SRM_SESSION="${RS:-0}" "$SRM" install "$RISK_SAFE" >"$TMP/risksafe.out" 2>&1 || bad "safe zip was not installed ($(cat "$TMP/risksafe.out"))"
grep -q "FAKE_MODULE_INSTALL_OK" "$TMP/risksafe.out" || bad "safe install did not run the installer"
grep -q "Installation Paused" "$TMP/risksafe.out" && bad "safe zip paused for confirmation"

if [ -x "$KSUD_BIN" ]; then
  KSUD_MODULE_CONFIG_DIR="$DB_RISK/module_configs" "$KSUD_BIN" module risk disable >"$TMP/riskdisable.out" 2>&1 || bad "risk disable for the daemon failed"
  [ "$(cat "$DB_RISK/module_configs/internal.ksud.risk/persist/risk.enabled" 2>/dev/null)" = "false" ] || bad "daemon risk config did not store false"
  SRM_DB="$DB_RISK" SRM_SESSION="${RS:-0}" "$SRM" install "$RISK_HIGH" >"$TMP/riskhighoff.out" 2>&1 || bad "High zip did not install after risk disable ($(cat "$TMP/riskhighoff.out"))"
  grep -q "FAKE_MODULE_INSTALL_OK" "$TMP/riskhighoff.out" || bad "disabled risk did not run the installer"
  KSUD_MODULE_CONFIG_DIR="$DB_RISK/module_configs" "$KSUD_BIN" module risk enable >/dev/null 2>&1 || bad "risk re-enable for the daemon failed"
  SRM_DB="$DB_RISK" SRM_SESSION="${RS:-0}" "$SRM" install "$RISK_HIGH" >"$TMP/riskhighon.out" 2>&1 && bad "High zip installed after risk was re-enabled"
  grep -q "Installation Blocked" "$TMP/riskhighon.out" || bad "re-enabled risk did not block the High zip"
fi

if [ $fail -eq 0 ]; then
  echo "integration ok"
else
  echo "integration FAILED"
fi
exit $fail
