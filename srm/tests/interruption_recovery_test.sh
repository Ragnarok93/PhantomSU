#!/usr/bin/env bash
# Inert interruption-recovery fixture for module replacement.
#
# Uses only a disposable mktemp tree, fake mv operations that SIGKILL the
# installer at controlled points, and synthetic module ZIPs. No device,
# /data/adb, root, network or real module is used. Expected to FAIL until the
# reviewed fix in docs/development/pass40-reliability-fix-proposal.md is
# approved/applied.
set -u

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
FIXTURE="$ROOT/tests/fixtures/make_zygisk_module_zip.py"
INSTALLER="${SRM_INSTALLER:-$ROOT/tools/module_install.sh}"

TMP=$(mktemp -d "${TMPDIR:-/tmp}/srm-interrupt.XXXXXX") || exit 1
trap 'chmod -R u+rwX "$TMP" 2>/dev/null; rm -rf "$TMP"' EXIT

checks=0
failed=0
ok() { checks=$((checks + 1)); echo "[interrupt] PASS: $*"; }
bad() { checks=$((checks + 1)); failed=$((failed + 1)); echo "[interrupt] FAIL: $*"; }

mkdir -p "$TMP/bin" "$TMP/fakebin"
cat > "$TMP/bin/getprop" <<'EOF'
#!/bin/sh
case "$1" in
  ro.build.version.sdk) echo 33 ;;
  ro.product.cpu.abi) echo arm64-v8a ;;
  ro.product.cpu.abilist32) echo armeabi-v7a ;;
  *) echo "" ;;
esac
EOF
chmod 755 "$TMP/bin/getprop"

# Controlled unexpected termination during replacement:
#   kill-after-preserve: SIGKILL installer after DEST -> recovery copy
#   kill-after-activate: SIGKILL installer after STAGE -> DEST, before backup cleanup
#   fail-then-kill-restore: fail STAGE -> DEST, then SIGKILL installer after backup -> DEST
#   fail-activate: fail only STAGE -> DEST
cat > "$TMP/fakebin/mv" <<'EOF'
#!/bin/sh
mode=${FAKE_MV_MODE:-normal}
src=$1
dst=$2
is_preserve() {
    case "$src" in */modules/zygisksu) ;; *) return 1 ;; esac
    case "$dst" in */.backup-zygisksu-*) return 0 ;; *) return 1 ;; esac
}
is_activate() {
    case "$src" in */.staging-zygisksu) ;; *) return 1 ;; esac
    case "$dst" in */modules/zygisksu) return 0 ;; *) return 1 ;; esac
}
is_restore() {
    case "$src" in */.backup-zygisksu-*) ;; *) return 1 ;; esac
    case "$dst" in */modules/zygisksu) return 0 ;; *) return 1 ;; esac
}
case "$mode" in
  kill-after-preserve)
    if is_preserve; then
      /bin/mv "$@" || exit $?
      kill -KILL "$PPID" 2>/dev/null
      sleep 1
      exit 0
    fi
    ;;
  kill-after-activate)
    if is_activate; then
      /bin/mv "$@" || exit $?
      kill -KILL "$PPID" 2>/dev/null
      sleep 1
      exit 0
    fi
    ;;
  fail-then-kill-restore)
    if is_activate; then
      echo "simulated activation failure" >&2
      exit 1
    fi
    if is_restore; then
      /bin/mv "$@" || exit $?
      kill -KILL "$PPID" 2>/dev/null
      sleep 1
      exit 0
    fi
    ;;
  fail-activate)
    if is_activate; then
      echo "simulated activation failure" >&2
      exit 1
    fi
    ;;
esac
exec /bin/mv "$@"
EOF
chmod 755 "$TMP/fakebin/mv"

python3 "$FIXTURE" --version-code 1 "$TMP/zn-v1.zip" || { echo "fixture build failed"; exit 1; }
python3 "$FIXTURE" --version-code 2 "$TMP/zn-v2.zip" || { echo "fixture build failed"; exit 1; }

run_install() {
    local case_dir="$1" zip="$2" log="$3" mode="$4"
    mkdir -p "$case_dir/adb/ksu/tmp" "$case_dir/db" "$case_dir/modules"
    FAKE_MV_MODE="$mode" \
    PATH="$TMP/fakebin:$TMP/bin:$PATH" \
    SRM_ADB="$case_dir/adb" \
    SRM_DB="$case_dir/db" \
    SRM_MODULES="$case_dir/modules" \
    SRM_HELPER="$TMP/no-helper" \
    SRM_SU="$TMP/no-su" \
    SRM_BUSYBOX="$TMP/no-busybox" \
    sh "$INSTALLER" "$zip" "uid=2000" >"$log" 2>&1
}

setup_case() {
    local case_dir="$1"
    mkdir -p "$case_dir"
    run_install "$case_dir" "$TMP/zn-v1.zip" "$case_dir/install-v1.log" normal
    local rc=$?
    [ "$rc" -eq 0 ] || { bad "baseline install failed in $(basename "$case_dir") (rc=$rc)"; return 1; }
    local dir="$case_dir/modules/zygisksu"
    [ -d "$dir" ] || { bad "baseline module directory missing in $(basename "$case_dir")"; return 1; }
    printf 'unrelated provider data v1\n' > "$dir/user-data.txt"
    : > "$dir/disable"
    chmod 0644 "$dir/user-data.txt" "$dir/disable"
    (cd "$dir" && sha256sum module.prop module.prop.orig user-data.txt disable) > "$case_dir/before.sha"
    (cd "$dir" && find . -printf '%P %y %s\n' | LC_ALL=C sort) > "$case_dir/before.tree"
    return 0
}

tree_hash() {
    (cd "$1" && find . -printf '%P %y %s\n' | LC_ALL=C sort) | sha256sum | cut -d' ' -f1
}

check_dir_matches_before() {
    local case_dir="$1" dir="$2" label="$3"
    if [ ! -d "$dir" ]; then
        bad "$label: directory missing"
        return
    fi
    if (cd "$dir" && sha256sum -c "$case_dir/before.sha" >/dev/null 2>&1); then
        ok "$label: original prop, orig, user data and disable hashes preserved"
    else
        bad "$label: original hashes changed or files missing"
    fi
    if (cd "$dir" && find . -printf '%P %y %s\n' | LC_ALL=C sort) | \
        diff -q "$case_dir/before.tree" - >/dev/null 2>&1; then
        ok "$label: original directory tree preserved"
    else
        bad "$label: directory tree changed"
    fi
}

count_backups() {
    find "$1" -maxdepth 1 -mindepth 1 -type d -name '.backup-zygisksu-*' | wc -l | tr -d ' '
}

# Case 1: unexpected termination after moving the installed module aside.
# The original must survive in a retained recovery directory across a repeated
# failed attempt and a later successful install.
if setup_case "$TMP/case1"; then
    run_install "$TMP/case1" "$TMP/zn-v2.zip" "$TMP/case1/kill-preserve.log" kill-after-preserve
    rc=$?
    if [ "$rc" -ne 0 ]; then ok "Case 1: termination after move-aside returns non-zero"; else bad "Case 1: terminated install returned 0"; fi
    if [ ! -e "$TMP/case1/modules/zygisksu" ]; then ok "Case 1: activation did not run after termination"; else bad "Case 1: module appeared active despite termination"; fi
    backup=$(find "$TMP/case1/modules" -maxdepth 1 -mindepth 1 -type d -name '.backup-zygisksu-*' | head -n 1)
    if [ -n "$backup" ]; then ok "Case 1: original module recovery directory retained"; else bad "Case 1: original module recovery directory missing"; fi
    if [ -n "$backup" ]; then check_dir_matches_before "$TMP/case1" "$backup" "Case 1 recovery copy"; else bad "Case 1 recovery copy hashes not checked (missing)"; bad "Case 1 recovery copy tree not checked (missing)"; fi
    before_hash=$( [ -n "$backup" ] && tree_hash "$backup" || echo missing )

    run_install "$TMP/case1" "$TMP/zn-v2.zip" "$TMP/case1/retry-fail.log" fail-activate
    rc=$?
    if [ "$rc" -ne 0 ]; then ok "Case 1 retry: failed activation returns non-zero"; else bad "Case 1 retry: failed activation returned 0"; fi
    if grep -q 'activate failed' "$TMP/case1/retry-fail.log"; then ok "Case 1 retry: failure is reported"; else bad "Case 1 retry: failure was not reported"; fi
    if [ -n "$backup" ] && [ "$(tree_hash "$backup")" = "$before_hash" ]; then ok "Case 1 retry: earlier recovery copy retained unchanged"; else bad "Case 1 retry: earlier recovery copy changed or lost"; fi
    if [ -n "$backup" ]; then check_dir_matches_before "$TMP/case1" "$backup" "Case 1 retry recovery copy"; else bad "Case 1 retry hashes not checked (missing)"; bad "Case 1 retry tree not checked (missing)"; fi
    if [ ! -e "$TMP/case1/modules/.staging-zygisksu" ]; then ok "Case 1 retry: staging directory removed"; else bad "Case 1 retry: staging directory left behind"; fi

    run_install "$TMP/case1" "$TMP/zn-v2.zip" "$TMP/case1/recover-success.log" normal
    rc=$?
    if [ "$rc" -eq 0 ]; then ok "Case 1 final attempt: install succeeds after interruption"; else bad "Case 1 final attempt: install failed rc=$rc"; fi
    if grep -q 'versionCode=2' "$TMP/case1/modules/zygisksu/module.prop" 2>/dev/null; then ok "Case 1 final attempt: new module version activated"; else bad "Case 1 final attempt: new module not active"; fi
    if [ -n "$backup" ] && [ "$(tree_hash "$backup")" = "$before_hash" ]; then ok "Case 1 final attempt: original recovery copy still retained unchanged"; else bad "Case 1 final attempt: original recovery copy changed or lost"; fi
    if [ -n "$backup" ]; then check_dir_matches_before "$TMP/case1" "$backup" "Case 1 final recovery copy"; else bad "Case 1 final hashes not checked (missing)"; bad "Case 1 final tree not checked (missing)"; fi
    if [ ! -e "$TMP/case1/modules/.staging-zygisksu" ]; then ok "Case 1 final attempt: staging directory removed"; else bad "Case 1 final attempt: staging directory left behind"; fi
fi

# Case 2: unexpected termination after activating the new module but before
# recovery-copy cleanup. The active module is new; the complete old module must
# remain retained, and a repeated failed attempt must not delete either copy.
if setup_case "$TMP/case2"; then
    run_install "$TMP/case2" "$TMP/zn-v2.zip" "$TMP/case2/kill-activate.log" kill-after-activate
    rc=$?
    if [ "$rc" -ne 0 ]; then ok "Case 2: termination after activation returns non-zero"; else bad "Case 2: terminated install returned 0"; fi
    if grep -q 'versionCode=2' "$TMP/case2/modules/zygisksu/module.prop" 2>/dev/null; then ok "Case 2: new module was activated before termination"; else bad "Case 2: new module not active after termination"; fi
    active_hash=$( [ -d "$TMP/case2/modules/zygisksu" ] && tree_hash "$TMP/case2/modules/zygisksu" || echo missing )
    backup=$(find "$TMP/case2/modules" -maxdepth 1 -mindepth 1 -type d -name '.backup-zygisksu-*' | head -n 1)
    if [ -n "$backup" ]; then ok "Case 2: old module recovery directory retained"; else bad "Case 2: old module recovery directory missing"; fi
    if [ -n "$backup" ]; then check_dir_matches_before "$TMP/case2" "$backup" "Case 2 recovery copy"; else bad "Case 2 recovery copy hashes not checked (missing)"; bad "Case 2 recovery copy tree not checked (missing)"; fi
    saved_backup_hash=$( [ -n "$backup" ] && tree_hash "$backup" || echo missing )

    run_install "$TMP/case2" "$TMP/zn-v2.zip" "$TMP/case2/retry-fail.log" fail-activate
    rc=$?
    if [ "$rc" -ne 0 ]; then ok "Case 2 retry: failed activation returns non-zero"; else bad "Case 2 retry: failed activation returned 0"; fi
    if grep -q 'previous module restored' "$TMP/case2/retry-fail.log"; then ok "Case 2 retry: rollback of active module is reported"; else bad "Case 2 retry: rollback report missing"; fi
    if [ -n "$backup" ] && [ "$(tree_hash "$backup")" = "$saved_backup_hash" ]; then ok "Case 2 retry: earlier recovery copy retained unchanged"; else bad "Case 2 retry: earlier recovery copy changed or lost"; fi
    if [ -n "$backup" ]; then check_dir_matches_before "$TMP/case2" "$backup" "Case 2 retry recovery copy"; else bad "Case 2 retry hashes not checked (missing)"; bad "Case 2 retry tree not checked (missing)"; fi
    if [ -d "$TMP/case2/modules/zygisksu" ] && [ "$(tree_hash "$TMP/case2/modules/zygisksu")" = "$active_hash" ]; then ok "Case 2 retry: active module tree preserved after rollback"; else bad "Case 2 retry: active module tree changed after rollback"; fi
    count=$(count_backups "$TMP/case2/modules")
    if [ "$count" = "1" ]; then ok "Case 2 retry: no extra recovery copy retained after rollback"; else bad "Case 2 retry: recovery copy count is $count"; fi
fi

# Case 3: unexpected termination after rollback renamed the original module back
# but before the installer reported success. The original must be complete and
# subsequent failed attempts must keep restoring it.
if setup_case "$TMP/case3"; then
    run_install "$TMP/case3" "$TMP/zn-v2.zip" "$TMP/case3/kill-restore.log" fail-then-kill-restore
    rc=$?
    if [ "$rc" -ne 0 ]; then ok "Case 3: termination during rollback returns non-zero"; else bad "Case 3: terminated rollback returned 0"; fi
    check_dir_matches_before "$TMP/case3" "$TMP/case3/modules/zygisksu" "Case 3"
    count=$(count_backups "$TMP/case3/modules")
    if [ "$count" = "0" ]; then ok "Case 3: recovery copy moved back into place"; else bad "Case 3: recovery copy count is $count"; fi
    if [ -e "$TMP/case3/modules/.staging-zygisksu" ]; then ok "Case 3: terminated staging remains until next attempt"; else bad "Case 3: staging missing before retry"; fi

    for attempt in 1 2; do
        run_install "$TMP/case3" "$TMP/zn-v2.zip" "$TMP/case3/repeat-fail-$attempt.log" fail-activate
        rc=$?
        if [ "$rc" -ne 0 ]; then ok "Case 3 repeated failed attempt $attempt: returns non-zero"; else bad "Case 3 repeated failed attempt $attempt: returned 0"; fi
        if grep -q 'previous module restored' "$TMP/case3/repeat-fail-$attempt.log"; then ok "Case 3 repeated failed attempt $attempt: restoration reported"; else bad "Case 3 repeated failed attempt $attempt: restoration report missing"; fi
        check_dir_matches_before "$TMP/case3" "$TMP/case3/modules/zygisksu" "Case 3 repeated failed attempt $attempt"
        if [ ! -e "$TMP/case3/modules/.staging-zygisksu" ]; then ok "Case 3 repeated failed attempt $attempt: staging cleared"; else bad "Case 3 repeated failed attempt $attempt: staging left behind"; fi
    done
fi

# Case 4: conflicting recovery data. An earlier orphan recovery copy with
# different content and a new interrupted replacement recovery copy must both
# remain intact; later attempts must not overwrite or delete either one.
if setup_case "$TMP/case4"; then
    orphan="$TMP/case4/modules/.backup-zygisksu-424242"
    mkdir -p "$orphan"
    printf 'conflicting earlier recovery\n' > "$orphan/earlier.txt"
    chmod 0644 "$orphan/earlier.txt"
    orphan_hash=$(tree_hash "$orphan")

    run_install "$TMP/case4" "$TMP/zn-v2.zip" "$TMP/case4/kill-preserve.log" kill-after-preserve
    rc=$?
    if [ "$rc" -ne 0 ]; then ok "Case 4: interrupted replacement with earlier recovery data fails closed"; else bad "Case 4: interrupted replacement returned 0"; fi
    count=$(count_backups "$TMP/case4/modules")
    if [ "$count" = "2" ]; then ok "Case 4: both conflicting recovery directories retained"; else bad "Case 4: recovery copy count is $count"; fi
    if [ "$(tree_hash "$orphan")" = "$orphan_hash" ]; then ok "Case 4: earlier orphan recovery copy unchanged"; else bad "Case 4: earlier orphan recovery copy changed"; fi
    new_backup=$(find "$TMP/case4/modules" -maxdepth 1 -mindepth 1 -type d -name '.backup-zygisksu-*' ! -path "$orphan" | head -n 1)
    if [ -n "$new_backup" ]; then check_dir_matches_before "$TMP/case4" "$new_backup" "Case 4 interrupted copy"; else bad "Case 4 hashes not checked (missing)"; bad "Case 4 tree not checked (missing)"; fi
    new_hash=$( [ -n "$new_backup" ] && tree_hash "$new_backup" || echo missing )

    run_install "$TMP/case4" "$TMP/zn-v2.zip" "$TMP/case4/retry-fail.log" fail-activate
    rc=$?
    if [ "$rc" -ne 0 ]; then ok "Case 4 retry: failed attempt returns non-zero"; else bad "Case 4 retry: failed attempt returned 0"; fi
    if [ "$(tree_hash "$orphan")" = "$orphan_hash" ]; then ok "Case 4 retry: earlier orphan recovery copy still unchanged"; else bad "Case 4 retry: earlier orphan recovery copy changed"; fi
    if [ -n "$new_backup" ] && [ "$(tree_hash "$new_backup")" = "$new_hash" ]; then ok "Case 4 retry: interrupted recovery copy still unchanged"; else bad "Case 4 retry: interrupted recovery copy changed or lost"; fi

    run_install "$TMP/case4" "$TMP/zn-v2.zip" "$TMP/case4/recover-success.log" normal
    rc=$?
    if [ "$rc" -eq 0 ]; then ok "Case 4 final attempt: install succeeds with existing recovery data"; else bad "Case 4 final attempt: install failed rc=$rc"; fi
    if grep -q 'versionCode=2' "$TMP/case4/modules/zygisksu/module.prop" 2>/dev/null; then ok "Case 4 final attempt: new module activated"; else bad "Case 4 final attempt: new module not active"; fi
    if [ "$(tree_hash "$orphan")" = "$orphan_hash" ]; then ok "Case 4 final attempt: earlier orphan recovery copy retained unchanged"; else bad "Case 4 final attempt: earlier orphan recovery copy changed or lost"; fi
    if [ -n "$new_backup" ] && [ "$(tree_hash "$new_backup")" = "$new_hash" ]; then ok "Case 4 final attempt: interrupted recovery copy retained unchanged"; else bad "Case 4 final attempt: interrupted recovery copy changed or lost"; fi
    count=$(count_backups "$TMP/case4/modules")
    if [ "$count" = "2" ]; then ok "Case 4 final attempt: no recovery data deleted by success"; else bad "Case 4 final attempt: recovery copy count is $count"; fi
fi

echo "[interrupt] $checks checks, $failed failed"
[ "$failed" -eq 0 ]
