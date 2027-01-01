#!/bin/sh
# Focused host regression tests for authorized app-session lifetime and bounded
# command output capture. Runs unprivileged with the same fixtures as
# integration.sh, but keeps the timings short and exercises the failure modes
# directly: default idle expiry, explicit finite consent, policy caps, manager
# restart, noisy TCP capture, FD transport, revoke/disconnect during output,
# descendant cleanup, audit privacy and repeated-run resource checks.
set -u
SRMD=${1:-./srmd}
SRM=${2:-./srm}
TMP=$(mktemp -d /tmp/srm-life.XXXXXX) || exit 1
fail=0
PIDS=""
BG=""
note() { echo "[life] $*"; }
bad()  { echo "[life] FAIL: $*"; fail=1; }
has()  { grep -q -- "$2" "$1" 2>/dev/null; }
hasre() { grep -Eq -- "$2" "$1" 2>/dev/null; }
wait_ready() {
  n=0
  while [ $n -lt 100 ]; do
    if [ -f "$1/srmd.token" ] && SRM_DB="$1" "$SRM" ping >/dev/null 2>&1; then return 0; fi
    sleep 0.1; n=$((n+1))
  done
  return 1
}
stop_pid() {
  pid=$1
  if kill -0 "$pid" 2>/dev/null; then kill "$pid" 2>/dev/null; fi
  n=0
  while kill -0 "$pid" 2>/dev/null && [ $n -lt 30 ]; do sleep 0.1; n=$((n+1)); done
  if kill -0 "$pid" 2>/dev/null; then kill -9 "$pid" 2>/dev/null; fi
}
wait_gone() { # pid, seconds (tenths via 0.1 sleeps)
  pid=$1; n=0; limit=$(($2 * 10))
  while kill -0 "$pid" 2>/dev/null && [ $n -lt $limit ]; do sleep 0.1; n=$((n+1)); done
  ! kill -0 "$pid" 2>/dev/null
}
wait_nomatch() { # pattern, seconds
  pat=$1; n=0; limit=$(($2 * 10))
  while pgrep -f -- "$pat" >/dev/null 2>&1 && [ $n -lt $limit ]; do sleep 0.1; n=$((n+1)); done
  ! pgrep -f -- "$pat" >/dev/null 2>&1
}
wait_hasre() { # file, pattern, seconds
  file=$1; pat=$2; n=0; limit=$((${3:-4} * 10))
  while [ $n -lt $limit ]; do
    hasre "$file" "$pat" && return 0
    sleep 0.1; n=$((n+1))
  done
  return 1
}
start_daemon() { # db ttl ("default" omits --ttl; otherwise explicit seconds) extra args...
  db=$1; ttl=$2; shift 2
  if [ "$ttl" = "default" ]; then
    "$SRMD" --db "$db" --allow-unpriv --root-exec "$EXEC" "$@" 2>"$db/srmd.err" &
  else
    "$SRMD" --db "$db" --allow-unpriv --ttl "$ttl" --root-exec "$EXEC" "$@" 2>"$db/srmd.err" &
  fi
  LAST_PID=$!
  PIDS="$PIDS $LAST_PID"
  wait_ready "$db" || bad "daemon $db never listened ($(cat "$db/srmd.err" 2>/dev/null))"
}
grant_pkg() { # db pkg
  SRM_DB="$1" "$SRM" grant "$2" >/dev/null 2>&1 || bad "grant $2 failed"
}
open_sess() { # db pkg -> echo id
  SRM_DB="$1" SRM_PKG="$2" "$SRM" open "$2" >"$TMP/open.$$.out" 2>&1 || { bad "open $2 failed ($(cat "$TMP/open.$$.out"))"; echo ""; return; }
  sed -n 's/.*session=\([0-9][0-9]*\).*/\1/p' "$TMP/open.$$.out" | head -n1
}
sessions_out() { # db
  SRM_DB="$1" "$SRM" sessions 2>&1
}
start_bg() { # command...
  BG="$BG $!"
}

trap 'for p in $BG $PIDS; do kill -9 "$p" 2>/dev/null; done; pkill -f "SRMNOISE_" 2>/dev/null; pkill -f "sleep 97[1-9]" 2>/dev/null; rm -rf "$TMP"' EXIT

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

# ---------------------------------------------------------------------------
note "default policy has no inactivity expiry and small TCP round trip"
DB_DEF="$TMP/db_default"; mkdir -p "$DB_DEF"
start_daemon "$DB_DEF" default --tcp 0
SRM_DB="$DB_DEF" "$SRM" diag >"$TMP/def_diag.out" 2>&1
has "$TMP/def_diag.out" "ttl=0" || bad "default daemon did not report ttl=0 ($(cat "$TMP/def_diag.out"))"
grant_pkg "$DB_DEF" com.example.default
SRM_DB="$DB_DEF" SRM_PKG=com.example.default "$SRM" su -c 'echo stdout-line; echo stderr-line >&2; exit 3' >"$TMP/small.out" 2>"$TMP/small.err"
RC=$?
[ "$RC" = 3 ] || bad "small TCP command lost its exit status (rc=$RC)"
has "$TMP/small.out" "stdout-line" || bad "small TCP output lost stdout"
has "$TMP/small.out" "stderr-line" || bad "small TCP output lost stderr"
has "$TMP/small.err" "truncated" && bad "small TCP output was marked truncated"
sessions_out "$DB_DEF" >"$TMP/life0.out"
has "$TMP/life0.out" "count=0" || bad "finished su left a live session ($(cat "$TMP/life0.out"))"

SRM_DB="$DB_DEF" SRM_PKG=com.example.default "$SRM" su -c 'sleep 971' >/dev/null 2>&1 &
DEF_CLIENT=$!; BG="$BG $DEF_CLIENT"
n=0; while [ $n -lt 50 ]; do sessions_out "$DB_DEF" >"$TMP/def_s.out"; has "$TMP/def_s.out" "count=1" && break; sleep 0.1; n=$((n+1)); done
DEF_ID=$(sed -n 's/.*count=[0-9][0-9]* \([0-9][0-9]*\):.*/\1/p' "$TMP/def_s.out" | head -n1)
[ -n "${DEF_ID:-}" ] || bad "default session never opened ($(cat "$TMP/def_s.out"))"
hasre "$TMP/def_s.out" "meta:${DEF_ID:-0}:left=0:reason=unlimited" || bad "default session lacks unlimited metadata ($(cat "$TMP/def_s.out"))"
sleep 3.4
sessions_out "$DB_DEF" >"$TMP/def_after.out"
has "$TMP/def_after.out" "count=1" || bad "default session expired without an inactivity limit ($(cat "$TMP/def_after.out"))"
hasre "$TMP/def_after.out" "meta:${DEF_ID:-0}:left=0:reason=unlimited" || bad "default session lost unlimited metadata ($(cat "$TMP/def_after.out"))"
pgrep -f 'sleep 971' >/dev/null || bad "default session root work stopped without a deadline"
has "$DB_DEF/audit.log" "op=session-expired decision=allow com.example.default" && bad "default session was reaped for inactivity"
SRM_DB="$DB_DEF" "$SRM" close "$DEF_ID" >"$TMP/def_close.out" 2>&1 || bad "close of default session failed ($(cat "$TMP/def_close.out"))"
wait_nomatch 'sleep 971' 4 || bad "closed default session root work is still running"
wait "$DEF_CLIENT" 2>/dev/null
wait_hasre "$DB_DEF/audit.log" "op=session-terminate decision=allow closed .*tree=gone" 4 || bad "closed default session did not audit tree=gone"

# ---------------------------------------------------------------------------
note "explicit finite consent gives a default session a deadline"
SRM_DB="$DB_DEF" SRM_PKG=com.example.default "$SRM" su -c 'sleep 973' >/dev/null 2>&1 &
DEF_EXT_CLIENT=$!; BG="$BG $DEF_EXT_CLIENT"
n=0; while [ $n -lt 50 ]; do sessions_out "$DB_DEF" >"$TMP/def_ext_s.out"; has "$TMP/def_ext_s.out" "count=1" && break; sleep 0.1; n=$((n+1)); done
DEF_EXT_ID=$(sed -n 's/.*count=[0-9][0-9]* \([0-9][0-9]*\):.*/\1/p' "$TMP/def_ext_s.out" | head -n1)
[ -n "${DEF_EXT_ID:-}" ] || bad "finite consent session on default daemon never opened"
SRM_DB="$DB_DEF" "$SRM" extend "$DEF_EXT_ID" 3 >"$TMP/def_ext_reply.out" 2>"$TMP/def_ext_reply.err"
RC=$?
[ "$RC" = 0 ] || bad "explicit finite consent was refused (rc=$RC: $(cat "$TMP/def_ext_reply.out" "$TMP/def_ext_reply.err"))"
has "$TMP/def_ext_reply.out" "reason=approved" || bad "finite consent reply lacks reason=approved ($(cat "$TMP/def_ext_reply.out"))"
sleep 1
sessions_out "$DB_DEF" >"$TMP/def_ext_mid.out"
hasre "$TMP/def_ext_mid.out" "meta:${DEF_EXT_ID:-0}:left=[0-9]+:reason=approved" || bad "default session lost approved metadata after finite consent ($(cat "$TMP/def_ext_mid.out"))"
sleep 3
sessions_out "$DB_DEF" >"$TMP/def_ext_after.out"
has "$TMP/def_ext_after.out" "count=0" || bad "explicit finite consent session outlived its deadline ($(cat "$TMP/def_ext_after.out"))"
wait_hasre "$DB_DEF/audit.log" "op=session-expired decision=allow com\.example\.default .*reason=approved .*tree=gone" 4 || bad "finite consent expiry did not audit reason=approved tree=gone"
wait_nomatch 'sleep 973' 4 || bad "finite consent session root work is still running"
wait "$DEF_EXT_CLIENT" 2>/dev/null

# ---------------------------------------------------------------------------
note "default unlimited session survives daemon restart with unlimited metadata"
DEF_REST_ID=$(open_sess "$DB_DEF" com.example.default)
[ -n "${DEF_REST_ID:-}" ] || bad "unlimited restart: open failed"
sessions_out "$DB_DEF" >"$TMP/def_rest_s1.out"
hasre "$TMP/def_rest_s1.out" "meta:${DEF_REST_ID}:left=0:reason=unlimited" || bad "unlimited restart: metadata missing before restart ($(cat "$TMP/def_rest_s1.out"))"
stop_pid "$LAST_PID"
start_daemon "$DB_DEF" default --tcp 0
n=0; while [ $n -lt 50 ]; do has "$DB_DEF/srmd.err" "restored 1 session" && break; sleep 0.1; n=$((n+1)); done
has "$DB_DEF/srmd.err" "restored 1 session" || bad "restart did not restore the unlimited session ($(cat "$DB_DEF/srmd.err"))"
sessions_out "$DB_DEF" >"$TMP/def_rest_s2.out"
hasre "$TMP/def_rest_s2.out" "meta:${DEF_REST_ID}:left=0:reason=unlimited" || bad "restart lost unlimited metadata ($(cat "$TMP/def_rest_s2.out"))"
sleep 1
sessions_out "$DB_DEF" >"$TMP/def_rest_s3.out"
has "$TMP/def_rest_s3.out" "count=1" || bad "restored unlimited session expired without a deadline ($(cat "$TMP/def_rest_s3.out"))"
SRM_DB="$DB_DEF" "$SRM" close "$DEF_REST_ID" >/dev/null 2>&1 || bad "close after unlimited restart failed"
stop_pid "$LAST_PID"

# ---------------------------------------------------------------------------
note "explicit --ttl keeps an inactivity limit with audit reason=idle"
DB_LIFE="$TMP/db_life"; mkdir -p "$DB_LIFE"
start_daemon "$DB_LIFE" 2 --tcp 0
grant_pkg "$DB_LIFE" com.example.life
SRM_DB="$DB_LIFE" SRM_PKG=com.example.life "$SRM" su -c 'sleep 972' >/dev/null 2>&1 &
IDLE_CLIENT=$!; BG="$BG $IDLE_CLIENT"
n=0; while [ $n -lt 50 ]; do sessions_out "$DB_LIFE" >"$TMP/idle_s.out"; has "$TMP/idle_s.out" "count=1" && break; sleep 0.1; n=$((n+1)); done
IDLE_ID=$(sed -n 's/.*count=[0-9][0-9]* \([0-9][0-9]*\):.*/\1/p' "$TMP/idle_s.out" | head -n1)
[ -n "${IDLE_ID:-}" ] || bad "idle session never opened ($(cat "$TMP/idle_s.out"))"
hasre "$TMP/idle_s.out" "meta:${IDLE_ID:-0}:left=[0-9]+:reason=idle" || bad "idle session lacks remaining/reason metadata ($(cat "$TMP/idle_s.out"))"
sleep 3
sessions_out "$DB_LIFE" >"$TMP/idle_after.out"
has "$TMP/idle_after.out" "count=0" || bad "session survived the configured 2s idle TTL ($(cat "$TMP/idle_after.out"))"
wait_hasre "$DB_LIFE/audit.log" "op=session-expired decision=allow com\.example\.life .*reason=idle .*tree=gone" 4 || bad "configured idle expiry did not audit reason=idle tree=gone"
wait_nomatch 'sleep 972' 4 || bad "idle-expired session root work is still running"
wait "$IDLE_CLIENT" 2>/dev/null

# ---------------------------------------------------------------------------
note "finite consented duration survives an explicit idle TTL and ends at its deadline"
SRM_DB="$DB_LIFE" SRM_PKG=com.example.life "$SRM" su -c 'sleep 974' >/dev/null 2>&1 &
EXT_CLIENT=$!; BG="$BG $EXT_CLIENT"
n=0; while [ $n -lt 50 ]; do sessions_out "$DB_LIFE" >"$TMP/ext_s.out"; has "$TMP/ext_s.out" "count=1" && break; sleep 0.1; n=$((n+1)); done
EXT_ID=$(sed -n 's/.*count=[0-9][0-9]* \([0-9][0-9]*\):.*/\1/p' "$TMP/ext_s.out" | head -n1)
[ -n "${EXT_ID:-}" ] || bad "finite-duration session never opened"
SRM_DB="$DB_LIFE" "$SRM" extend "$EXT_ID" 6 >"$TMP/ext_reply.out" 2>"$TMP/ext_reply.err"
RC=$?
[ "$RC" = 0 ] || bad "explicit session extension was refused (rc=$RC: $(cat "$TMP/ext_reply.out" "$TMP/ext_reply.err"))"
has "$TMP/ext_reply.out" "reason=approved" || bad "extension reply lacks reason=approved ($(cat "$TMP/ext_reply.out"))"
sleep 3.4
sessions_out "$DB_LIFE" >"$TMP/ext_mid.out"
has "$TMP/ext_mid.out" "count=1" || bad "consented session died at the configured idle TTL ($(cat "$TMP/ext_mid.out"))"
hasre "$TMP/ext_mid.out" "meta:${EXT_ID:-0}:left=[0-9]+:reason=approved" || bad "sessions reply lacks approved remaining metadata ($(cat "$TMP/ext_mid.out"))"
pgrep -f 'sleep 974' >/dev/null || bad "consented session root work stopped before its deadline"
sleep 4
sessions_out "$DB_LIFE" >"$TMP/ext_after.out"
has "$TMP/ext_after.out" "count=0" || bad "consented session outlived its approved deadline ($(cat "$TMP/ext_after.out"))"
wait_hasre "$DB_LIFE/audit.log" "op=session-expired decision=allow com\.example\.life .*reason=approved .*tree=gone" 4 || bad "approved-deadline expiry not audited with reason=approved"
wait_nomatch 'sleep 974' 4 || bad "approved-deadline session root work is still running"
wait "$EXT_CLIENT" 2>/dev/null

# ---------------------------------------------------------------------------
note "policy grant caps a default unlimited session and traffic does not renew consent"
DB_POLICY="$TMP/db_policy"; mkdir -p "$DB_POLICY"
start_daemon "$DB_POLICY" default --tcp 0
SRM_DB="$DB_POLICY" "$SRM" request com.example.policy 7 >"$TMP/pol_req.out" 2>&1
POL_REQ=$(sed -n 's/^pending=\([0-9][0-9]*\).*/\1/p' "$TMP/pol_req.out" | head -n1)
[ -n "${POL_REQ:-}" ] || bad "timed grant request failed ($(cat "$TMP/pol_req.out"))"
SRM_DB="$DB_POLICY" "$SRM" approve "$POL_REQ" 7 >/dev/null 2>&1 || bad "timed grant approval failed"
SRM_DB="$DB_POLICY" SRM_PKG=com.example.policy "$SRM" su -c 'sleep 975' >/dev/null 2>&1 &
POL_CLIENT=$!; BG="$BG $POL_CLIENT"
n=0; while [ $n -lt 50 ]; do sessions_out "$DB_POLICY" >"$TMP/pol_s.out"; has "$TMP/pol_s.out" "count=1" && break; sleep 0.1; n=$((n+1)); done
POL_ID=$(sed -n 's/.*count=[0-9][0-9]* \([0-9][0-9]*\):.*/\1/p' "$TMP/pol_s.out" | head -n1)
[ -n "${POL_ID:-}" ] || bad "policy-capped session never opened"
SRM_DB="$DB_POLICY" "$SRM" extend "$POL_ID" 30 >"$TMP/pol_ext.out" 2>"$TMP/pol_ext.err"
RC=$?
[ "$RC" = 0 ] || bad "policy-capped extension was refused (rc=$RC: $(cat "$TMP/pol_ext.out" "$TMP/pol_ext.err"))"
has "$TMP/pol_ext.out" "reason=policy" || bad "extension past the grant deadline did not report reason=policy ($(cat "$TMP/pol_ext.out"))"
LEFT=$(sed -n 's/.*remaining=\([0-9][0-9]*\).*/\1/p' "$TMP/pol_ext.out" | head -n1)
[ -n "${LEFT:-}" ] || bad "extension reply lacks remaining time ($(cat "$TMP/pol_ext.out"))"
[ "${LEFT:-999}" -le 8 ] || bad "extension exceeded the 7s grant deadline (remaining=$LEFT)"
n=0; while [ $n -lt 120 ]; do
  sessions_out "$DB_POLICY" >"$TMP/pol_after.out"
  has "$TMP/pol_after.out" "count=0" && break
  sleep 0.1; n=$((n+1))
done
has "$TMP/pol_after.out" "count=0" || bad "policy-capped session outlived the grant ($(cat "$TMP/pol_after.out"))"
wait_hasre "$DB_POLICY/audit.log" "op=session-expired decision=allow com\.example\.policy .*reason=policy .*tree=gone" 4 || bad "policy expiry not audited with reason=policy"
wait_hasre "$DB_POLICY/audit.log" "op=grant-expired decision=deny com\.example\.policy" 4 || bad "timed grant expiry was not audited"
SRM_DB="$DB_POLICY" "$SRM" extend "$POL_ID" 30 >"$TMP/pol_ext2.out" 2>&1 && bad "an expired session accepted an extension"
wait_nomatch 'sleep 975' 4 || bad "policy-expired session root work is still running"
wait "$POL_CLIENT" 2>/dev/null

# ---------------------------------------------------------------------------
note "extension input validation and identity checks"
SRM_DB="$DB_LIFE" "$SRM" extend 999 60 >"$TMP/val1.out" 2>&1 && bad "extending a nonexistent session succeeded"
SRM_DB="$DB_LIFE" "$SRM" extend "$EXT_ID" 0 >"$TMP/val2.out" 2>&1 && bad "zero-second extension succeeded"
SRM_DB="$DB_LIFE" "$SRM" extend "$EXT_ID" -5 >"$TMP/val3.out" 2>&1 && bad "negative extension succeeded"
SRM_DB="$DB_LIFE" "$SRM" extend "$EXT_ID" abc >"$TMP/val4.out" 2>&1 && bad "non-numeric extension succeeded"
SRM_DB="$DB_LIFE" "$SRM" extend "$EXT_ID" 86401 >"$TMP/val5.out" 2>&1 && bad "extension above the maximum lifetime succeeded"
OPEN_ID=$(open_sess "$DB_LIFE" com.example.life)
[ -n "${OPEN_ID:-}" ] || bad "open for validation failed"
SRM_DB="$DB_LIFE" "$SRM" extend "$OPEN_ID" 86401 >"$TMP/val6.out" 2>&1 && bad "extension above the maximum lifetime succeeded on a live session"
SRM_DB="$DB_LIFE" "$SRM" extend "$OPEN_ID" 30 >"$TMP/val8.out" 2>&1 || bad "valid extension failed ($(cat "$TMP/val8.out"))"
SRM_DB="$DB_LIFE" "$SRM" close "$OPEN_ID" >/dev/null 2>&1 || bad "close after validation failed"

# ---------------------------------------------------------------------------
note "approved deadline survives daemon restart and ignores status traffic"
DB_RESTART="$TMP/db_restart"; mkdir -p "$DB_RESTART"
start_daemon "$DB_RESTART" 3 --tcp 0
grant_pkg "$DB_RESTART" com.example.restart
REST_ID=$(open_sess "$DB_RESTART" com.example.restart)
[ -n "${REST_ID:-}" ] || bad "restart: open failed"
SRM_DB="$DB_RESTART" "$SRM" extend "$REST_ID" 8 >"$TMP/rest_ext.out" 2>&1 || bad "restart: extend failed ($(cat "$TMP/rest_ext.out"))"
awk -v id="$REST_ID" '$1=="v1" && $2==id && $7>0 { ok=1 } END { exit !ok }' "$DB_RESTART/sessions.state" || bad "approved deadline was not persisted ($(cat "$DB_RESTART/sessions.state" 2>/dev/null))"
sleep 1
sessions_out "$DB_RESTART" >"$TMP/rest_s1.out"   # status traffic must not renew consent
hasre "$TMP/rest_s1.out" "meta:${REST_ID}:left=[0-9]+:reason=approved" || bad "restart: approved metadata missing before restart ($(cat "$TMP/rest_s1.out"))"
stop_pid "$LAST_PID"
start_daemon "$DB_RESTART" 3 --tcp 0
n=0; while [ $n -lt 50 ]; do has "$DB_RESTART/srmd.err" "restored 1 session" && break; sleep 0.1; n=$((n+1)); done
has "$DB_RESTART/srmd.err" "restored 1 session" || bad "restart did not restore the approved session ($(cat "$DB_RESTART/srmd.err"))"
sessions_out "$DB_RESTART" >"$TMP/rest_s2.out"
hasre "$TMP/rest_s2.out" "meta:${REST_ID}:left=[0-9]+:reason=approved" || bad "restart lost approved remaining/reason ($(cat "$TMP/rest_s2.out"))"
n=0; while [ $n -lt 120 ]; do
  sessions_out "$DB_RESTART" >"$TMP/rest_s3.out"
  has "$TMP/rest_s3.out" "count=0" && break
  sleep 0.1; n=$((n+1))
done
has "$TMP/rest_s3.out" "count=0" || bad "restored approved session outlived its absolute deadline ($(cat "$TMP/rest_s3.out"))"
wait_hasre "$DB_RESTART/audit.log" "op=session-expired decision=allow com\.example\.restart .*reason=approved" 4 || bad "restored session expiry did not keep reason=approved"

# ---------------------------------------------------------------------------
note "noisy TCP capture drains 2 MiB per stream, bounds reply, marks truncation and preserves exit 7"
DB_NOISE="$TMP/db_noise"; mkdir -p "$DB_NOISE"
start_daemon "$DB_NOISE" 60 --tcp 0
grant_pkg "$DB_NOISE" com.example.noise
NOISE_CMD='yes O 2>/dev/null | head -c 512; yes E 2>/dev/null | head -c 512 >&2; yes O 2>/dev/null | head -c 2097152; yes E 2>/dev/null | head -c 2097152 >&2; exit 7'
timeout 12 env SRM_DB="$DB_NOISE" SRM_PKG=com.example.noise "$SRM" su -c "$NOISE_CMD" >"$TMP/noise.out" 2>"$TMP/noise.err"
RC=$?
[ "$RC" = 7 ] || bad "noisy TCP command lost its exit status or hung (rc=$RC)"
SIZE=$(wc -c <"$TMP/noise.out" 2>/dev/null || echo 999999)
[ "$SIZE" -le 4096 ] || bad "noisy TCP response was not bounded ($SIZE bytes)"
has "$TMP/noise.out" "O" || bad "noisy TCP capture retained no output"
has "$TMP/noise.out" "E" || bad "noisy TCP capture lost stderr output"
has "$TMP/noise.err" "truncated" || bad "noisy TCP client was not told about truncation ($(cat "$TMP/noise.err"))"
sessions_out "$DB_NOISE" >"$TMP/noise_s.out"
has "$TMP/noise_s.out" "count=0" || bad "noisy TCP command left a session ($(cat "$TMP/noise_s.out"))"

SRM_DB="$DB_NOISE" SRM_PKG=com.example.noise "$SRM" su -c 'echo SRM_SECRET_ARG_97 >/dev/null; echo SRM_SECRET_OUT_97 >&2; exit 0' >/dev/null 2>&1 || bad "secret TCP test command failed"
has "$DB_NOISE/audit.log" "SRM_SECRET_ARG_97" && bad "audit recorded a private command argument"
has "$DB_NOISE/audit.log" "SRM_SECRET_OUT_97" && bad "audit recorded private command output"
has "$DB_NOISE/audit.log" "op=shell decision=allow" || bad "audit lost the shell allow record"

note "an inherited writer descriptor does not hang the command or busy-loop"
timeout 5 env SRM_DB="$DB_NOISE" SRM_PKG=com.example.noise "$SRM" su -c '(yes O 2>/dev/null &) ; sleep 0.2; exit 5' >"$TMP/inherit.out" 2>"$TMP/inherit.err"
RC=$?
[ "$RC" = 5 ] || bad "command with an inherited writer hung or lost its exit status (rc=$RC)"
T0=$(date +%s)
SRM_DB="$DB_NOISE" "$SRM" ping >"$TMP/inherit_ping.out" 2>&1 || bad "daemon unresponsive after inherited-writer command"
T1=$(date +%s)
[ $((T1 - T0)) -le 3 ] || bad "daemon was busy after inherited-writer command ($((T1 - T0))s)"
sessions_out "$DB_NOISE" >"$TMP/inherit_s.out"
has "$TMP/inherit_s.out" "count=0" || bad "inherited-writer command left a live session ($(cat "$TMP/inherit_s.out"))"

note "concurrent noisy sessions do not block a second client"
NOISE_SHORT='i=0; while [ $i -lt 8 ]; do yes O 2>/dev/null | head -c 65536; yes E 2>/dev/null | head -c 65536 >&2; sleep 0.2; i=$((i+1)); done; exit 0'
timeout 10 env SRM_DB="$DB_NOISE" SRM_PKG=com.example.noise "$SRM" su -c "$NOISE_SHORT" >"$TMP/c1.out" 2>"$TMP/c1.err" &
C1=$!; BG="$BG $C1"
timeout 10 env SRM_DB="$DB_NOISE" SRM_PKG=com.example.noise "$SRM" su -c "$NOISE_SHORT" >"$TMP/c2.out" 2>"$TMP/c2.err" &
C2=$!; BG="$BG $C2"
n=0; while [ $n -lt 50 ]; do sessions_out "$DB_NOISE" >"$TMP/conc_s.out"; has "$TMP/conc_s.out" "count=2" && break; sleep 0.1; n=$((n+1)); done
has "$TMP/conc_s.out" "count=2" || bad "two concurrent noisy sessions were not both active ($(cat "$TMP/conc_s.out"))"
T0=$(date +%s)
SRM_DB="$DB_NOISE" "$SRM" ping >"$TMP/conc_ping.out" 2>&1 || bad "ping during concurrent noisy output failed"
T1=$(date +%s)
[ $((T1 - T0)) -le 3 ] || bad "ping was blocked behind noisy output ($((T1 - T0))s)"
wait "$C1"; RC1=$?
wait "$C2"; RC2=$?
[ "$RC1" = 0 ] || bad "first concurrent noisy session failed (rc=$RC1)"
[ "$RC2" = 0 ] || bad "second concurrent noisy session failed (rc=$RC2)"
has "$TMP/c1.err" "truncated" || bad "first concurrent session did not mark truncation"
has "$TMP/c2.err" "truncated" || bad "second concurrent session did not mark truncation"

note "revocation during noisy output stops the tree and does not hang the client"
NOISE_REV=': SRMNOISE_REVOKE_97; i=0; while :; do yes O 2>/dev/null | head -c 65536; yes E 2>/dev/null | head -c 65536 >&2; i=$((i+1)); done'
timeout 20 env SRM_DB="$DB_NOISE" SRM_PKG=com.example.noise "$SRM" su -c "$NOISE_REV" >"$TMP/rev.out" 2>"$TMP/rev.err" &
REV_CLIENT=$!; BG="$BG $REV_CLIENT"
n=0; while [ $n -lt 50 ]; do sessions_out "$DB_NOISE" >"$TMP/rev_s.out"; has "$TMP/rev_s.out" "count=1" && break; sleep 0.1; n=$((n+1)); done
has "$TMP/rev_s.out" "count=1" || bad "revocation: noisy session never opened"
sleep 0.6
SRM_DB="$DB_NOISE" "$SRM" revoke >"$TMP/rev_cmd.out" 2>&1 || bad "revoke command failed ($(cat "$TMP/rev_cmd.out"))"
has "$TMP/rev_cmd.out" "sessions_closed=1" || bad "revoke did not close the noisy session ($(cat "$TMP/rev_cmd.out"))"
n=0; while [ $n -lt 60 ]; do hasre "$DB_NOISE/audit.log" "op=session-terminate decision=allow revoked .*tree=gone" && break; sleep 0.1; n=$((n+1)); done
hasre "$DB_NOISE/audit.log" "op=session-terminate decision=allow revoked .*tree=gone" || bad "revocation did not record tree=gone while output was draining"
wait_gone "$REV_CLIENT" 6 || bad "noisy client stayed hung after revocation"
kill -9 "$REV_CLIENT" 2>/dev/null
wait_nomatch 'SRMNOISE_REVOKE_97' 4 || bad "revoked noisy tree is still running"
has "$TMP/rev.err" "truncated" || bad "revoked noisy client did not receive truncation notice ($(cat "$TMP/rev.err"))"
SRM_DB="$DB_NOISE" "$SRM" ping >"$TMP/rev_ping.out" 2>&1 || bad "daemon unresponsive after noisy revocation"
grant_pkg "$DB_NOISE" com.example.noise   # revoke removed the allow rule too

note "client disconnect during noisy output tears down the tree"
NOISE_DROP=': SRMNOISE_DROP_97; i=0; while :; do yes O 2>/dev/null | head -c 65536; yes E 2>/dev/null | head -c 65536 >&2; i=$((i+1)); done'
env SRM_DB="$DB_NOISE" SRM_PKG=com.example.noise "$SRM" su -c "$NOISE_DROP" >/dev/null 2>&1 &
DROP_CLIENT=$!; BG="$BG $DROP_CLIENT"
n=0; while [ $n -lt 50 ]; do sessions_out "$DB_NOISE" >"$TMP/drop_s.out"; has "$TMP/drop_s.out" "count=1" && break; sleep 0.1; n=$((n+1)); done
has "$TMP/drop_s.out" "count=1" || bad "disconnect: noisy session never opened"
sleep 0.6
kill -9 "$DROP_CLIENT" 2>/dev/null
n=0; while [ $n -lt 80 ]; do sessions_out "$DB_NOISE" >"$TMP/drop_s2.out"; has "$TMP/drop_s2.out" "count=0" && break; sleep 0.1; n=$((n+1)); done
has "$TMP/drop_s2.out" "count=0" || bad "noisy session survived client disconnect ($(cat "$TMP/drop_s2.out"))"
n=0; while [ $n -lt 60 ]; do hasre "$DB_NOISE/audit.log" "op=session-terminate decision=allow client disconnected .*tree=gone" && break; sleep 0.1; n=$((n+1)); done
hasre "$DB_NOISE/audit.log" "op=session-terminate decision=allow client disconnected .*tree=gone" || bad "client-disconnect teardown not audited as tree=gone"
wait_nomatch 'SRMNOISE_DROP_97' 4 || bad "disconnected noisy tree is still running"
has "$DB_NOISE/audit.log" "SRMNOISE_DROP_97" && bad "audit recorded the disconnected shell command text"

note "closing a session kills its descendants and leaves unrelated processes alone"
sleep 979 &
UNREL=$!; BG="$BG $UNREL"
SRM_DB="$DB_NOISE" SRM_PKG=com.example.noise "$SRM" su -c 'sleep 976 & wait' >/dev/null 2>&1 &
DESC_CLIENT=$!; BG="$BG $DESC_CLIENT"
n=0; while [ $n -lt 50 ]; do sessions_out "$DB_NOISE" >"$TMP/desc_s.out"; has "$TMP/desc_s.out" "count=1" && break; sleep 0.1; n=$((n+1)); done
DESC_ID=$(sed -n 's/.*count=[0-9][0-9]* \([0-9][0-9]*\):.*/\1/p' "$TMP/desc_s.out" | head -n1)
[ -n "${DESC_ID:-}" ] || bad "descendant test session never opened"
sleep 0.4
pgrep -f 'sleep 976' >/dev/null || bad "descendant sleep never started"
SRM_DB="$DB_NOISE" "$SRM" close "$DESC_ID" >"$TMP/desc_close.out" 2>&1 || bad "close descendant session failed"
n=0; while [ $n -lt 60 ]; do hasre "$DB_NOISE/audit.log" "op=session-terminate decision=allow closed .*tree=gone" && break; sleep 0.1; n=$((n+1)); done
hasre "$DB_NOISE/audit.log" "op=session-terminate decision=allow closed .*tree=gone" || bad "close did not record tree=gone"
wait_nomatch 'sleep 976' 4 || bad "closed session left a descendant running"
kill -0 "$UNREL" 2>/dev/null || bad "closing a session killed an unrelated process"
kill "$UNREL" 2>/dev/null
wait "$DESC_CLIENT" 2>/dev/null
wait_nomatch 'SRMNOISE_' 2 || true

# ---------------------------------------------------------------------------
note "FD route: separate stdout/stderr, 2 MiB each, exit status and audit privacy"
DB_FD="$TMP/db_fd"; mkdir -p "$DB_FD"
start_daemon "$DB_FD" 60
grant_pkg "$DB_FD" com.example.fd
SPOOF_ID=$(open_sess "$DB_FD" com.example.fd)
SRM_DB="$DB_FD" SRM_AS_UID=12345 "$SRM" extend "$SPOOF_ID" 60 >"$TMP/spoof_ext.out" 2>&1 && bad "a claimed foreign uid extended a session"
has "$TMP/spoof_ext.out" "uid mismatch" || bad "spoofed extension did not name the uid mismatch ($(cat "$TMP/spoof_ext.out"))"
SRM_DB="$DB_FD" "$SRM" close "$SPOOF_ID" >/dev/null 2>&1 || bad "close after spoof test failed"
SRM_DB="$DB_FD" SRM_PKG=com.example.fd "$SRM" su -c 'echo SRMFD_ARG_97 >/dev/null; echo SRMFD_OUT_97; exit 5' >"$TMP/fd_small.out" 2>"$TMP/fd_small.err"
RC=$?
[ "$RC" = 5 ] || bad "FD route lost exit status (rc=$RC)"
has "$TMP/fd_small.out" "SRMFD_OUT_97" || bad "FD route lost stdout"
[ ! -s "$TMP/fd_small.err" ] || bad "FD route wrote unexpected stderr ($(cat "$TMP/fd_small.err"))"
has "$DB_FD/audit.log" "SRMFD_ARG_97" && bad "FD audit recorded a private command argument"
has "$DB_FD/audit.log" "SRMFD_OUT_97" && bad "FD audit recorded private command output"
has "$DB_FD/audit.log" "op=shell decision=allow" || bad "FD audit lost the shell allow record"
FD_CMD='yes O 2>/dev/null | head -c 2097152; yes E 2>/dev/null | head -c 2097152 >&2; exit 7'
timeout 15 env SRM_DB="$DB_FD" SRM_PKG=com.example.fd "$SRM" su -c "$FD_CMD" >"$TMP/fd.out" 2>"$TMP/fd.err"
RC=$?
[ "$RC" = 7 ] || bad "FD route noisy command lost exit status (rc=$RC)"
[ "$(wc -c <"$TMP/fd.out")" = 2097152 ] || bad "FD route stdout was not the full 2 MiB ($(wc -c <"$TMP/fd.out"))"
[ "$(wc -c <"$TMP/fd.err")" = 2097152 ] || bad "FD route stderr was not the full 2 MiB ($(wc -c <"$TMP/fd.err"))"
sessions_out "$DB_FD" >"$TMP/fd_sessions.out"
has "$TMP/fd_sessions.out" "count=0" || bad "FD route left a live session ($(cat "$TMP/fd_sessions.out"))"

# ---------------------------------------------------------------------------
note "repeated noisy runs do not leak descriptors, threads or memory"
DB_LEAK="$TMP/db_leak"; mkdir -p "$DB_LEAK"
start_daemon "$DB_LEAK" 60 --tcp 0
LEAK_PID=$LAST_PID
grant_pkg "$DB_LEAK" com.example.leak
FD0=$(ls "/proc/$LEAK_PID/fd" 2>/dev/null | wc -l)
TH0=$(awk '/^Threads:/{print $2}' "/proc/$LEAK_PID/status" 2>/dev/null)
RSS0=$(awk '/^VmRSS:/{print $2}' "/proc/$LEAK_PID/status" 2>/dev/null)
[ -n "${FD0:-}" ] && [ -n "${TH0:-}" ] && [ -n "${RSS0:-}" ] || bad "cannot read daemon resource counters"
LEAK_CMD='yes O 2>/dev/null | head -c 65536; yes E 2>/dev/null | head -c 65536 >&2; exit 0'
i=0
while [ $i -lt 6 ]; do
  timeout 5 env SRM_DB="$DB_LEAK" SRM_PKG=com.example.leak "$SRM" su -c "$LEAK_CMD" >/dev/null 2>/dev/null
  RC=$?
  [ "$RC" = 0 ] || bad "repeated noisy run $i failed or hung (rc=$RC)"
  if [ $((i % 2)) = 1 ]; then
    LEAK_ID=$(open_sess "$DB_LEAK" com.example.leak)
    SRM_DB="$DB_LEAK" "$SRM" extend "$LEAK_ID" 30 >/dev/null 2>&1 || bad "repeated extend $i failed"
    SRM_DB="$DB_LEAK" "$SRM" close "$LEAK_ID" >/dev/null 2>&1 || bad "repeated close $i failed"
  fi
  i=$((i+1))
done
n=0; while [ $n -lt 40 ]; do
  TH=$(awk '/^Threads:/{print $2}' "/proc/$LEAK_PID/status" 2>/dev/null)
  FD=$(ls "/proc/$LEAK_PID/fd" 2>/dev/null | wc -l)
  [ "${TH:-999}" -le $((TH0 + 2)) ] && [ "${FD:-999}" -le $((FD0 + 2)) ] && break
  sleep 0.1; n=$((n+1))
done
TH=$(awk '/^Threads:/{print $2}' "/proc/$LEAK_PID/status" 2>/dev/null)
FD=$(ls "/proc/$LEAK_PID/fd" 2>/dev/null | wc -l)
RSS=$(awk '/^VmRSS:/{print $2}' "/proc/$LEAK_PID/status" 2>/dev/null)
[ "${TH:-999}" -le $((TH0 + 2)) ] || bad "daemon threads grew from $TH0 to $TH"
[ "${FD:-999}" -le $((FD0 + 2)) ] || bad "daemon descriptors grew from $FD0 to $FD"
[ "${RSS:-999999}" -le $((RSS0 + 16384)) ] || bad "daemon RSS grew from ${RSS0}kB to ${RSS}kB"
sessions_out "$DB_LEAK" >"$TMP/leak_s.out"
has "$TMP/leak_s.out" "count=0" || bad "repeated runs left live sessions ($(cat "$TMP/leak_s.out"))"
if ps -eo ppid=,stat= 2>/dev/null | awk -v p="$LEAK_PID" '$1==p && $2 ~ /^Z/' | grep -q .; then
  bad "daemon left zombie children after repeated runs"
fi
SRM_DB="$DB_LEAK" "$SRM" ping >"$TMP/leak_ping.out" 2>&1 || bad "daemon unresponsive after repeated runs"

if [ $fail -eq 0 ]; then
  echo "session lifetime/output tests ok"
else
  echo "session lifetime/output tests FAILED"
fi
exit $fail
