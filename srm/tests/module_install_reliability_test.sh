#!/usr/bin/env bash
# Inert regression fixture for failed module replacement.
#
# No device, /data/adb, network or real module is used. Every path is under a
# disposable mktemp directory and the fake mv injects only a path-specific
# failure. The fixture is expected to FAIL until the reviewed production fix
# in docs/development/pass40-reliability-fix-proposal.md is approved/applied.
set -u

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
FIXTURE="$ROOT/tests/fixtures/make_zygisk_module_zip.py"
INSTALLER="${SRM_INSTALLER:-$ROOT/tools/module_install.sh}"

TMP=$(mktemp -d "${TMPDIR:-/tmp}/srm-reliability.XXXXXX") || exit 1
trap 'chmod -R u+rwX "$TMP" 2>/dev/null; rm -rf "$TMP"' EXIT

checks=0
failed=0
ok() { checks=$((checks + 1)); echo "[reliability] PASS: $*"; }
bad() { checks=$((checks + 1)); failed=$((failed + 1)); echo "[reliability] FAIL: $*"; }

mkdir -p "$TMP/bin" "$TMP/fakebin" "$TMP/shinject"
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

# FAKE_MV_MODE selects which mv operations fail:
#   normal        delegate every mv
#   fail-preserve fail only DEST -> backup
#   fail-activate fail only STAGE -> DEST
#   fail-both     fail STAGE -> DEST and backup -> DEST
cat > "$TMP/fakebin/mv" <<'EOF'
#!/bin/sh
mode=${FAKE_MV_MODE:-normal}
case "$mode" in
  fail-preserve)
    case "$1" in
      */zygisksu)
        case "$2" in
          *.backup-zygisksu-*) echo "simulated preserve failure" >&2; exit 1 ;;
        esac
        ;;
    esac
    ;;
  fail-activate)
    case "$*" in
      *".staging-zygisksu"*"zygisksu"*) echo "simulated activation failure" >&2; exit 1 ;;
    esac
    ;;
  fail-both)
    case "$*" in
      *".staging-zygisksu"*"zygisksu"*|*".backup-zygisksu-"*"zygisksu"*)
        echo "simulated activation/restore failure" >&2; exit 1 ;;
    esac
    ;;
esac
exec /bin/mv "$@"
EOF
chmod 755 "$TMP/fakebin/mv"

# The sh wrapper records the installer PID and creates the exact recovery
# path that the patched installer computes, so the collision is deterministic.
cat > "$TMP/shinject/sh" <<'EOF'
#!/bin/sh
if [ "${FAKE_BACKUP_COLLISION:-0}" = 1 ]; then
    mkdir -p "$SRM_MODULES/.backup-zygisksu-$$" || exit 90
    printf 'earlier recovery copy\n' > "$SRM_MODULES/.backup-zygisksu-$$/earlier.txt" || exit 91
    printf '%s\n' "$SRM_MODULES/.backup-zygisksu-$$" > "$FAKE_BACKUP_COLLISION_PATH" || exit 92
fi
exec /bin/sh "$@"
EOF
chmod 755 "$TMP/shinject/sh"

python3 "$FIXTURE" --version-code 1 "$TMP/zn-v1.zip" || { echo "fixture build failed"; exit 1; }
python3 "$FIXTURE" --version-code 2 "$TMP/zn-v2.zip" || { echo "fixture build failed"; exit 1; }

run_install() {
    local case_dir="$1" zip="$2" log="$3" mode="$4" collide="${5:-0}" collision_path="${6:-}"
    mkdir -p "$case_dir/adb/ksu/tmp" "$case_dir/db" "$case_dir/modules"
    FAKE_MV_MODE="$mode" \
    FAKE_BACKUP_COLLISION="$collide" \
    FAKE_BACKUP_COLLISION_PATH="$collision_path" \
    PATH="$TMP/shinject:$TMP/fakebin:$TMP/bin:$PATH" \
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

check_preserved() {
    local case_dir="$1" dir="$2" label="$3"
    if [ ! -d "$dir" ]; then
        bad "$label: original file hashes not preserved (module directory missing)"
        bad "$label: original directory tree not preserved (module directory missing)"
        return
    fi
    if (cd "$dir" && sha256sum -c "$case_dir/before.sha" >/dev/null 2>&1); then
        ok "$label: original module.prop, module.prop.orig, user data and disable hashes preserved"
    else
        bad "$label: original file hashes changed or files are missing"
    fi
    if (cd "$dir" && find . -printf '%P %y %s\n' | LC_ALL=C sort) | diff -q "$case_dir/before.tree" - >/dev/null 2>&1; then
        ok "$label: original directory tree preserved"
    else
        bad "$label: directory tree changed"
    fi
}

# Case A: failed replacement must keep the installed module, report the
# restoration accurately, and survive a repeated failed attempt.
if setup_case "$TMP/caseA"; then
    for attempt in 1 2; do
        log="$TMP/caseA/fail-$attempt.log"
        run_install "$TMP/caseA" "$TMP/zn-v2.zip" "$log" fail-activate
        rc=$?
        if [ "$rc" -ne 0 ]; then ok "Case A attempt $attempt: failed update returns non-zero"; else bad "Case A attempt $attempt: failed update returned 0"; fi
        if grep -q 'activate failed' "$log"; then ok "Case A attempt $attempt: failure log names activation failure"; else bad "Case A attempt $attempt: failure log does not name activation failure"; fi
        if grep -Eq 'previous module restored|old module restored' "$log"; then
            ok "Case A attempt $attempt: failure log reports that the original module was restored"
        else
            bad "Case A attempt $attempt: failure log does not report original-module restoration"
        fi
        check_preserved "$TMP/caseA" "$TMP/caseA/modules/zygisksu" "Case A attempt $attempt"
        if [ ! -e "$TMP/caseA/modules/.staging-zygisksu" ]; then ok "Case A attempt $attempt: staging directory removed"; else bad "Case A attempt $attempt: staging directory left behind"; fi
    done
fi

# Case B: if activation and restoration both fail, recovery information (the
# previous module copy) must be retained and its path reported.
if setup_case "$TMP/caseB"; then
    log="$TMP/caseB/fail-both.log"
    run_install "$TMP/caseB" "$TMP/zn-v2.zip" "$log" fail-both
    rc=$?
    if [ "$rc" -ne 0 ]; then ok "Case B: failed update/restore returns non-zero"; else bad "Case B: failed update/restore returned 0"; fi
    if grep -q 'activate failed' "$log"; then ok "Case B: failure log names activation failure"; else bad "Case B: failure log does not name activation failure"; fi
    backup=$(find "$TMP/caseB/modules" -maxdepth 1 -type d -name '.backup-zygisksu-*' | head -n 1)
    if [ -n "$backup" ]; then
        ok "Case B: previous module recovery copy retained"
        if (cd "$backup" && sha256sum -c "$TMP/caseB/before.sha" >/dev/null 2>&1); then
            ok "Case B: retained recovery copy preserves all original hashes"
        else
            bad "Case B: retained recovery copy hashes differ"
        fi
        if (cd "$backup" && find . -printf '%P %y %s\n' | LC_ALL=C sort) | diff -q "$TMP/caseB/before.tree" - >/dev/null 2>&1; then
            ok "Case B: retained recovery copy preserves the directory tree"
        else
            bad "Case B: retained recovery copy tree differs"
        fi
    else
        bad "Case B: previous module recovery copy is missing (original data lost)"
        bad "Case B: recovery copy hashes not preserved (recovery copy missing)"
        bad "Case B: recovery copy tree not preserved (recovery copy missing)"
    fi
    if [ -n "$backup" ] && { grep -Fq "$backup" "$log" 2>/dev/null || grep -q 'previous module remains at' "$log"; }; then
        ok "Case B: failure log reports the retained recovery path"
    else
        bad "Case B: failure log does not report the retained recovery path"
    fi
    if [ ! -e "$TMP/caseB/modules/.staging-zygisksu" ]; then ok "Case B: staging directory removed"; else bad "Case B: staging directory left behind"; fi
fi

# Case C: an existing recovery path must not be overwritten or deleted. The
# sh wrapper records the installer PID and creates the path that the patched
# installer computes, so the collision is deterministic.
if setup_case "$TMP/caseC"; then
    log="$TMP/caseC/collision.log"
    colpath="$TMP/caseC/collision.path"
    run_install "$TMP/caseC" "$TMP/zn-v2.zip" "$log" normal 1 "$colpath"
    rc=$?
    if [ "$rc" -ne 0 ]; then ok "Case C: existing recovery path stops the update"; else bad "Case C: update continued with an existing recovery path"; fi
    if grep -q 'activate failed: recovery path already exists' "$log"; then ok "Case C: failure log names the existing recovery path"; else bad "Case C: failure log does not name the recovery path collision"; fi
    backup=$(cat "$colpath" 2>/dev/null || true)
    if [ -n "$backup" ] && grep -Fq "$backup" "$log"; then ok "Case C: failure log reports the exact retained recovery path"; else bad "Case C: failure log does not report the exact retained recovery path"; fi
    check_preserved "$TMP/caseC" "$TMP/caseC/modules/zygisksu" "Case C"
    if [ -n "$backup" ] && [ "$(cat "$backup/earlier.txt" 2>/dev/null)" = "earlier recovery copy" ]; then ok "Case C: earlier recovery copy content preserved"; else bad "Case C: earlier recovery copy content changed or copy missing"; fi
    count=$(find "$TMP/caseC/modules" -maxdepth 1 -mindepth 1 -type d -name '.backup-zygisksu-*' | wc -l | tr -d ' ')
    if [ "$count" = "1" ]; then ok "Case C: existing recovery copy retained without a duplicate"; else bad "Case C: recovery copy count is $count"; fi
    if [ ! -e "$TMP/caseC/modules/.staging-zygisksu" ]; then ok "Case C: staging directory removed"; else bad "Case C: staging directory left behind"; fi
fi

# Case D: failure to move the installed module aside must leave it in place,
# return an accurate error, and leave no partial backup.
if setup_case "$TMP/caseD"; then
    log="$TMP/caseD/fail-preserve.log"
    run_install "$TMP/caseD" "$TMP/zn-v2.zip" "$log" fail-preserve
    rc=$?
    if [ "$rc" -ne 0 ]; then ok "Case D: failed move-aside stops the update"; else bad "Case D: update continued after move-aside failed"; fi
    if grep -q 'activate failed: could not preserve previous module' "$log"; then ok "Case D: failure log reports the preserve failure"; else bad "Case D: failure log does not report the preserve failure"; fi
    check_preserved "$TMP/caseD" "$TMP/caseD/modules/zygisksu" "Case D"
    if ! find "$TMP/caseD/modules" -maxdepth 1 -type d -name '.backup-zygisksu-*' | grep -q .; then ok "Case D: no partial recovery copy left behind"; else bad "Case D: unexpected recovery copy left behind"; fi
    if [ ! -e "$TMP/caseD/modules/.staging-zygisksu" ]; then ok "Case D: staging directory removed"; else bad "Case D: staging directory left behind"; fi
fi

echo "[reliability] $checks checks, $failed failed"
[ "$failed" -eq 0 ]
