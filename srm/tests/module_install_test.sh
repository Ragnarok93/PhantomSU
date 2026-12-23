#!/usr/bin/env bash
# Inert host test for the tools/module_install.sh ZIP installer path.
#
# No device, /data/adb, network or real module is used. Every path stays under
# a disposable mktemp directory and the fixture scripts only unpack into their
# own staging directory. Physical Zygisk Next stop/start remains a separate
# device check.
set -u

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
FIXTURE="$ROOT/tests/fixtures/make_zygisk_module_zip.py"
INSTALLER="$ROOT/tools/module_install.sh"

TMP=$(mktemp -d "${TMPDIR:-/tmp}/srm-modinst.XXXXXX") || exit 1
trap 'rm -rf "$TMP"' EXIT

fail=0
note() { echo "[modinst] $*"; }
bad() { echo "[modinst] FAIL: $*"; fail=1; }

mkdir -p "$TMP/bin" "$TMP/adb/ksu/tmp"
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

run_install() {
    local modules="$1" zip="$2" log="$3"
    PATH="$TMP/bin:$PATH" \
    SRM_ADB="$TMP/adb" \
    SRM_DB="$TMP/db" \
    SRM_MODULES="$modules" \
    SRM_HELPER="$TMP/no-helper" \
    SRM_SU="$TMP/no-su" \
    SRM_BUSYBOX="$TMP/no-busybox" \
    sh "$INSTALLER" "$zip" "uid=2000" >"$log" 2>&1
}

zip_prop() {
    local zip="$1" out="$2"
    python3 - "$zip" >"$out" <<'PY'
import sys, zipfile
sys.stdout.buffer.write(zipfile.ZipFile(sys.argv[1]).read("module.prop"))
PY
}

# Case 1: Zygisk Next-shaped fixture skips module.prop.orig in customize.sh.
# The installer must create it from the ZIP's original module.prop.
note "case 1: missed module.prop.orig copy is repaired"
python3 "$FIXTURE" "$TMP/zn-skip.zip" || bad "fixture build failed"
zip_prop "$TMP/zn-skip.zip" "$TMP/zn-skip.prop"
mkdir -p "$TMP/case1/modules"
run_install "$TMP/case1/modules" "$TMP/zn-skip.zip" "$TMP/case1.log"
rc=$?
[ "$rc" -eq 0 ] || bad "case 1 install failed (rc=$rc): $(tail -n 3 "$TMP/case1.log")"
dir="$TMP/case1/modules/zygisksu"
[ -d "$dir" ] || bad "case 1 module directory is missing"
[ -f "$dir/machikado" ] || bad "case 1 machikado marker is missing"
[ -x "$dir/bin/zygiskd64" ] || bad "case 1 zygiskd64 is missing or not executable"
if [ -f "$dir/module.prop" ] && [ -f "$TMP/zn-skip.prop" ]; then
    cmp -s "$TMP/zn-skip.prop" "$dir/module.prop" || bad "case 1 installed module.prop differs from the ZIP"
fi
if [ ! -s "$dir/module.prop.orig" ]; then
    bad "case 1 module.prop.orig is missing or empty"
else
    cmp -s "$TMP/zn-skip.prop" "$dir/module.prop.orig" || bad "case 1 module.prop.orig differs from the original"
    mode=$(stat -c %a "$dir/module.prop.orig" 2>/dev/null)
    [ "$mode" = "644" ] || bad "case 1 module.prop.orig mode is ${mode:-unknown}, expected 644"
    # Simulate Zygisk Next stop (overwrites module.prop) and start (restores from orig).
    printf 'stopped: exit status 0\n' >"$dir/module.prop"
    cp "$dir/module.prop.orig" "$dir/module.prop" || bad "case 1 simulated restore failed"
    cmp -s "$TMP/zn-skip.prop" "$dir/module.prop" || bad "case 1 simulated stop/restore did not recover module.prop"
    grep -q '^id=zygisksu$' "$dir/module.prop" || bad "case 1 restored prop lost its module id"
fi

# Case 2: customize.sh already copies module.prop.orig (real Zygisk Next 1.5.3 shape).
note "case 2: existing module.prop.orig is kept"
python3 "$FIXTURE" --copies-orig "$TMP/zn-copy.zip" || bad "copies-orig fixture build failed"
zip_prop "$TMP/zn-copy.zip" "$TMP/zn-copy.prop"
mkdir -p "$TMP/case2/modules"
run_install "$TMP/case2/modules" "$TMP/zn-copy.zip" "$TMP/case2.log"
rc=$?
[ "$rc" -eq 0 ] || bad "case 2 install failed (rc=$rc): $(tail -n 3 "$TMP/case2.log")"
dir="$TMP/case2/modules/zygisksu"
cmp -s "$TMP/zn-copy.prop" "$dir/module.prop.orig" || bad "case 2 module.prop.orig differs from the original"

# Case 3: an empty module.prop.orig must be replaced with the original prop.
note "case 3: empty module.prop.orig is replaced"
python3 "$FIXTURE" --empty-orig "$TMP/zn-empty.zip" || bad "empty-orig fixture build failed"
zip_prop "$TMP/zn-empty.zip" "$TMP/zn-empty.prop"
mkdir -p "$TMP/case3/modules"
run_install "$TMP/case3/modules" "$TMP/zn-empty.zip" "$TMP/case3.log"
rc=$?
[ "$rc" -eq 0 ] || bad "case 3 install failed (rc=$rc): $(tail -n 3 "$TMP/case3.log")"
dir="$TMP/case3/modules/zygisksu"
if [ ! -s "$dir/module.prop.orig" ]; then
    bad "case 3 module.prop.orig stayed empty"
else
    cmp -s "$TMP/zn-empty.prop" "$dir/module.prop.orig" || bad "case 3 module.prop.orig differs from the original"
fi

# Case 4: an upgrade replaces the backup with the new ZIP's original prop.
note "case 4: upgrade refreshes module.prop.orig"
python3 "$FIXTURE" --version-code 1 "$TMP/zn-v1.zip" || bad "v1 fixture build failed"
python3 "$FIXTURE" --version-code 2 "$TMP/zn-v2.zip" || bad "v2 fixture build failed"
zip_prop "$TMP/zn-v1.zip" "$TMP/zn-v1.prop"
zip_prop "$TMP/zn-v2.zip" "$TMP/zn-v2.prop"
mkdir -p "$TMP/case4/modules"
run_install "$TMP/case4/modules" "$TMP/zn-v1.zip" "$TMP/case4-v1.log"
rc=$?
[ "$rc" -eq 0 ] || bad "case 4 first install failed (rc=$rc)"
run_install "$TMP/case4/modules" "$TMP/zn-v2.zip" "$TMP/case4-v2.log"
rc=$?
[ "$rc" -eq 0 ] || bad "case 4 upgrade failed (rc=$rc): $(tail -n 3 "$TMP/case4-v2.log")"
dir="$TMP/case4/modules/zygisksu"
cmp -s "$TMP/zn-v2.prop" "$dir/module.prop" || bad "case 4 installed prop is not the new version"
if [ ! -s "$dir/module.prop.orig" ]; then
    bad "case 4 module.prop.orig missing after upgrade"
else
    cmp -s "$TMP/zn-v2.prop" "$dir/module.prop.orig" || bad "case 4 module.prop.orig stayed on the old version"
fi

# Case 5: an ordinary module does not get a Zygisk Next backup file.
note "case 5: ordinary module gets no module.prop.orig"
python3 "$FIXTURE" --generic "$TMP/generic.zip" || bad "generic fixture build failed"
mkdir -p "$TMP/case5/modules"
run_install "$TMP/case5/modules" "$TMP/generic.zip" "$TMP/case5.log"
rc=$?
[ "$rc" -eq 0 ] || bad "case 5 install failed (rc=$rc): $(tail -n 3 "$TMP/case5.log")"
dir="$TMP/case5/modules/inertprobe"
[ -f "$dir/module.prop" ] || bad "case 5 ordinary module was not installed"
[ -e "$dir/module.prop.orig" ] && bad "case 5 ordinary module gained module.prop.orig"

# Case 6: id zygisksu alone still gets the backup when the marker is absent.
note "case 6: zygisksu id without machikado marker still gets module.prop.orig"
python3 "$FIXTURE" --no-marker "$TMP/zn-nomarker.zip" || bad "no-marker fixture build failed"
zip_prop "$TMP/zn-nomarker.zip" "$TMP/zn-nomarker.prop"
mkdir -p "$TMP/case6/modules"
run_install "$TMP/case6/modules" "$TMP/zn-nomarker.zip" "$TMP/case6.log"
rc=$?
[ "$rc" -eq 0 ] || bad "case 6 install failed (rc=$rc): $(tail -n 3 "$TMP/case6.log")"
dir="$TMP/case6/modules/zygisksu"
if [ ! -s "$dir/module.prop.orig" ]; then
    bad "case 6 module.prop.orig missing without the marker"
else
    cmp -s "$TMP/zn-nomarker.prop" "$dir/module.prop.orig" || bad "case 6 module.prop.orig differs from the original"
fi

if [ "$fail" -eq 0 ]; then
    echo "module_install_test ok"
else
    echo "module_install_test FAILED"
fi
exit "$fail"
