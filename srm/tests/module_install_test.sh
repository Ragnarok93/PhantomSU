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
    local modules="$1" zip="$2" log="$3" db="${1%/}/../db"
    PATH="$TMP/bin:$PATH" \
    SRM_ADB="$TMP/adb" \
    SRM_DB="$db" \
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
    [ -e "$dir/srm_install.txt" ] && bad "case 1 srm_install.txt leaked into module directory"
    marker="$TMP/case1/db/module_meta/zygisksu/srm_install.txt"
    [ -f "$marker" ] || bad "case 1 module metadata marker is missing"
    grep -q '^installer=uid=2000$' "$marker" 2>/dev/null || bad "case 1 module metadata marker text differs"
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

# Case 7: metamodule install, single-metamodule rule, metainstall.sh and symlink.
note "case 7: metamodule install creates the metamodule symlink"
rm -f "$TMP/adb/metamodule"
python3 - "$TMP/meta.zip" <<'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1], "w") as z:
    z.writestr("module.prop", "id=metaprobe\nname=Meta Probe\nversion=1.0\nversionCode=1\nmetamodule=1\n")
    z.writestr("metamount.sh", "#!/system/bin/sh\nexit 0\n")
    z.writestr("metainstall.sh", "ui_print \"- metaprobe hook for $KSU_MODULE\"\nprintf 'hook=%s\\n' \"$KSU_MODULE\" > \"$MODPATH/from-meta-hook\"\ninstall_module\n")
PY
mkdir -p "$TMP/case7/modules"
run_install "$TMP/case7/modules" "$TMP/meta.zip" "$TMP/case7.log"
rc=$?
[ "$rc" -eq 0 ] || bad "case 7 metamodule install failed (rc=$rc): $(tail -n 5 "$TMP/case7.log")"
dir="$TMP/case7/modules/metaprobe"
[ -f "$dir/module.prop" ] || bad "case 7 metamodule directory is missing"
[ -L "$TMP/adb/metamodule" ] || bad "case 7 metamodule symlink is missing"
[ "$(readlink "$TMP/adb/metamodule")" = "$dir" ] || bad "case 7 metamodule symlink points elsewhere: $(readlink "$TMP/adb/metamodule" 2>&1)"
[ -e "$dir/from-meta-hook" ] && bad "case 7 metainstall.sh ran while installing a metamodule"

note "case 8: a second metamodule is refused"
python3 - "$TMP/meta2.zip" <<'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1], "w") as z:
    z.writestr("module.prop", "id=metatwo\nname=Meta Two\nversion=1.0\nversionCode=1\nmetamodule=1\n")
    z.writestr("metamount.sh", "#!/system/bin/sh\nexit 0\n")
PY
run_install "$TMP/case7/modules" "$TMP/meta2.zip" "$TMP/case8.log"
rc=$?
[ "$rc" -ne 0 ] || bad "case 8 second metamodule install was accepted"
grep -q "multiple metamodules" "$TMP/case8.log" || bad "case 8 refusal does not name the metamodule rule"
[ -e "$TMP/case7/modules/metatwo" ] && bad "case 8 second metamodule directory was created"

note "case 9: regular module install is handed to metainstall.sh"
python3 - "$TMP/reg.zip" <<'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1], "w") as z:
    z.writestr("module.prop", "id=regular\nname=Regular\nversion=1.0\nversionCode=1\n")
    z.writestr("customize.sh", "ui_print \"- regular customize\"\n")
    z.writestr("system/bin/hello.sh", "#!/system/bin/sh\necho hi\n")
PY
run_install "$TMP/case7/modules" "$TMP/reg.zip" "$TMP/case9.log"
rc=$?
[ "$rc" -eq 0 ] || bad "case 9 regular install with metainstall failed (rc=$rc): $(tail -n 5 "$TMP/case9.log")"
dir="$TMP/case7/modules/regular"
[ -f "$dir/module.prop" ] || bad "case 9 regular module is missing"
[ -f "$dir/from-meta-hook" ] || bad "case 9 metainstall.sh marker is missing"
grep -q '^hook=regular$' "$dir/from-meta-hook" || bad "case 9 metainstall.sh did not see KSU_MODULE=regular"
[ -f "$dir/system/bin/hello.sh" ] || bad "case 9 install_module did not extract module files"
grep -q 'Using metamodule installer' "$TMP/case9.log" || bad "case 9 log does not name the metamodule installer"

note "case 10: disabled metamodule with metainstall.sh blocks regular installs"
touch "$TMP/case7/modules/metaprobe/disable"
run_install "$TMP/case7/modules" "$TMP/reg.zip" "$TMP/case10.log"
rc=$?
[ "$rc" -ne 0 ] || bad "case 10 regular install succeeded with a disabled metamodule"
grep -q "blocked" "$TMP/case10.log" || bad "case 10 refusal does not name the block"
rm -f "$TMP/case7/modules/metaprobe/disable"

# Case 11: the /data/adb/ksud shell wrapper implements module config/metamodule.
note "case 11: boot_hook wrapper implements module config and metamodule"
BH="$TMP/bh"
rm -rf "$BH"
mkdir -p "$BH/db/modules"
SRM_ADB_DIR="$BH/adb" SRM_DB="$BH/db" SRM_MODULES="$BH/db/modules" \
SRM_HELPER="$BH/no-helper" SRM_SU="$BH/no-su" SRM_BUSYBOX="$BH/no-busybox" \
  bash "$ROOT/tools/boot_hook.sh" prepare >"$TMP/bh.log" 2>&1 || bad "case 11 boot_hook prepare failed"
KSUD_WRAP="$BH/adb/ksud"
[ -f "$KSUD_WRAP" ] || bad "case 11 wrapper was not written"
[ -L "$BH/db/module_configs" ] && bad "case 11 config dir should be a real directory"
[ -L "$BH/adb/ksu/module_configs" ] || bad "case 11 config symlink is missing"
run_wrap() { SRM_ADB_DIR="$BH/adb" sh "$KSUD_WRAP" "$@"; }
run_wrap module config --internal demo set alpha one || bad "case 11 config set failed"
[ "$(run_wrap module config --internal demo get alpha 2>/dev/null)" = "one" ] || bad "case 11 config get returned the wrong value"
printf 'two' | run_wrap module config --internal demo set alpha --temp --stdin || bad "case 11 config temp stdin set failed"
[ "$(run_wrap module config --internal demo get alpha 2>/dev/null)" = "two" ] || bad "case 11 temp config did not override persist"
run_wrap module config --internal demo list 2>/dev/null | grep -q '^alpha=two$' || bad "case 11 config list did not merge temp over persist"
run_wrap module config --internal demo delete alpha --temp || bad "case 11 config temp delete failed"
[ "$(run_wrap module config --internal demo get alpha 2>/dev/null)" = "one" ] || bad "case 11 persist value missing after temp delete"
run_wrap module config --internal demo set beta --temp value >/dev/null 2>&1 || true
printf 'stored' | run_wrap module config --internal demo set beta >/dev/null || bad "case 11 stdin set without --stdin failed"
run_wrap module config --internal demo set beta --temp tempvalue || bad "case 11 temp set failed"
run_wrap module config --internal demo clear --temp || bad "case 11 clear --temp failed"
[ "$(run_wrap module config --internal demo get beta 2>/dev/null)" = "stored" ] || bad "case 11 temp clear lost the persist value"
run_wrap module config --internal demo get missing >/dev/null 2>&1 && bad "case 11 missing key was accepted"
run_wrap module config get alpha >/dev/null 2>&1 && bad "case 11 config ran without KSU_MODULE or --internal"
KSU_MODULE=envmod run_wrap module config set gamma g >/dev/null || bad "case 11 KSU_MODULE context failed"
[ "$(KSU_MODULE=envmod SRM_ADB_DIR="$BH/adb" sh "$KSUD_WRAP" module config get gamma 2>/dev/null)" = "g" ] || bad "case 11 KSU_MODULE value missing"
run_wrap module config --internal demo set 'bad key' v >/dev/null 2>&1 && bad "case 11 invalid config key was accepted"
run_wrap module metamodule >/dev/null 2>&1 && bad "case 11 metamodule reported installed with no symlink"
ln -s "$BH/db/modules" "$BH/adb/metamodule"
[ "$(run_wrap module metamodule 2>/dev/null)" = "Installed" ] || bad "case 11 metamodule did not report installed"
mkdir -p "$BH/db/module_configs/envmod/tmp" && touch "$BH/db/module_configs/envmod/tmp/gamma"
SRM_ADB_DIR="$BH/adb" SRM_DB="$BH/db" SRM_MODULES="$BH/db/modules" \
SRM_HELPER="$BH/no-helper" SRM_SU="$BH/no-su" SRM_BUSYBOX="$BH/no-busybox" \
  bash "$ROOT/tools/boot_hook.sh" prepare >"$TMP/bh2.log" 2>&1 || bad "case 11 second prepare failed"
[ -e "$BH/db/module_configs/envmod/tmp" ] && bad "case 11 prepare did not clear temp configs"

# Case 11b: the generated ksud shell wrapper implements module risk settings.
note "case 11b: boot_hook wrapper implements module risk status/enable/disable"
[ "$(run_wrap module risk status 2>/dev/null)" = "Enabled" ] || bad "case 11b default risk status is not Enabled"
[ "$(run_wrap module risk disable 2>/dev/null)" = "Disabled" ] || bad "case 11b risk disable output wrong"
RISKFILE="$BH/db/module_configs/internal.ksud.risk/persist/risk.enabled"
[ -f "$RISKFILE" ] || bad "case 11b risk.enabled was not created"
[ "$(cat "$RISKFILE" 2>/dev/null)" = "false" ] || bad "case 11b disable did not store false"
[ "$(run_wrap module risk status 2>/dev/null)" = "Disabled" ] || bad "case 11b disabled risk status wrong"
printf ' 1 \n' > "$RISKFILE"
[ "$(run_wrap module risk status 2>/dev/null)" = "Enabled" ] || bad "case 11b stored 1 did not report Enabled"
printf 'true\n' > "$RISKFILE"
[ "$(run_wrap module risk status 2>/dev/null)" = "Enabled" ] || bad "case 11b stored true did not report Enabled"
printf 't rue\n' > "$RISKFILE"
[ "$(run_wrap module risk status 2>/dev/null)" = "Disabled" ] || bad "case 11b internal whitespace did not report Disabled"
[ "$(run_wrap module risk enable 2>/dev/null)" = "Enabled" ] || bad "case 11b risk enable output wrong"
[ "$(cat "$RISKFILE" 2>/dev/null)" = "true" ] || bad "case 11b enable did not store true"
printf 'bogus' > "$RISKFILE"
[ "$(run_wrap module risk status 2>/dev/null)" = "Disabled" ] || bad "case 11b unknown stored value did not report Disabled"
run_wrap module risk >/dev/null 2>&1 && bad "case 11b module risk accepted no action"
run_wrap module risk toggle >/dev/null 2>&1 && bad "case 11b module risk accepted an unknown action"
run_wrap module risk status extra >/dev/null 2>&1 && bad "case 11b module risk accepted extra arguments"
rm -f "$RISKFILE"
[ "$(run_wrap module risk status 2>/dev/null)" = "Enabled" ] || bad "case 11b missing value did not return to Enabled"

# Case 12: the generated ksud shell wrapper translates soft-reboot flags.
note "case 12: boot_hook wrapper translates soft-reboot flags"
cat > "$TMP/fake-srm" <<'EOF'
#!/bin/sh
printf '%s\n' "$*" > "$SRM_CAPTURE"
EOF
chmod 755 "$TMP/fake-srm"
SRM_CAPTURE="$TMP/srm-args"
run_sr_wrap() {
    SRM_ADB_DIR="$BH/adb" SRM_BIN="$TMP/fake-srm" SRM_CAPTURE="$TMP/srm-args" \
        sh "$KSUD_WRAP" "$@"
}
rm -f "$SRM_CAPTURE"
run_sr_wrap soft-reboot --dry-run >"$TMP/sr-dry.out" 2>&1 || bad "case 12 --dry-run failed"
[ "$(cat "$SRM_CAPTURE" 2>/dev/null)" = "soft-reboot dry-run" ] || bad "case 12 --dry-run did not map to dry-run ($(cat "$SRM_CAPTURE" 2>/dev/null))"
rm -f "$SRM_CAPTURE"
run_sr_wrap soft-reboot --status >"$TMP/sr-status.out" 2>&1 || bad "case 12 --status failed"
[ "$(cat "$SRM_CAPTURE" 2>/dev/null)" = "soft-reboot status" ] || bad "case 12 --status did not map to status ($(cat "$SRM_CAPTURE" 2>/dev/null))"
rm -f "$SRM_CAPTURE"
run_sr_wrap soft-reboot --bogus >"$TMP/sr-bogus.out" 2>&1
rc=$?
[ "$rc" -eq 2 ] || bad "case 12 unknown flag exit was $rc, expected 2"
grep -q "usage: ksud soft-reboot" "$TMP/sr-bogus.out" || bad "case 12 unknown flag did not print usage"
[ -e "$SRM_CAPTURE" ] && bad "case 12 unknown flag reached srm"
rm -f "$SRM_CAPTURE"
KSU_SOFT_REBOOT=1 SRM_SOFT_REBOOT=1 SRM_ADB_DIR="$BH/adb" SRM_BIN="$TMP/fake-srm" SRM_CAPTURE="$TMP/srm-args" \
    sh "$KSUD_WRAP" soft-reboot --status >"$TMP/sr-nested.out" 2>&1
rc=$?
[ "$rc" -ne 0 ] || bad "case 12 nested call was accepted"
grep -q "already running" "$TMP/sr-nested.out" || bad "case 12 nested rejection message missing"
[ -e "$SRM_CAPTURE" ] && bad "case 12 nested call reached srm"

# Case 13: boot_hook skips Zygisk Next's emulated hook while zygote stays alive.
note "case 13: boot_hook skips the Zygisk Next emulated hook"
SK="$TMP/skip"
rm -rf "$SK"
mkdir -p "$SK/adb/modules/zygisksu/bin" "$SK/db"
printf 'id=zygisksu\nname=Zygisk Next\nversion=1.5.3\nversionCode=880\n' > "$SK/adb/modules/zygisksu/module.prop"
printf '#!/system/bin/sh\ntouch %s/zn-hook-ran\n' "$TMP" > "$SK/adb/modules/zygisksu/emulated-soft-reboot.sh"
SRM_ADB_DIR="$SK/adb" SRM_DB="$SK/db" SRM_MODULES="$SK/adb/modules" \
SRM_SOFT_REBOOT_EMULATED=1 SRM_SOFT_REBOOT_SKIP_EMULATED=zygisksu \
SRM_SOFT_REBOOT_GUARD="$SK/no-guard" SRM_SOFT_REBOOT_TIMEOUT=5 \
  bash "$ROOT/tools/boot_hook.sh" emulated-soft-reboot >"$TMP/bh-skip.log" 2>&1 || bad "case 13 boot_hook emulated stage failed"
grep -q "^MODULE_SKIP zygisksu zygisknext-zygote-alive$" "$TMP/bh-skip.log" || bad "case 13 Zygisk Next hook was not skipped"
grep -q "SCRIPT_BEGIN .*zygisksu/emulated-soft-reboot.sh" "$TMP/bh-skip.log" && bad "case 13 Zygisk Next hook started"
[ -e "$TMP/zn-hook-ran" ] && bad "case 13 Zygisk Next hook ran"

# Case 14: boot_hook prepare migrates legacy 0737 module dirs to 0770 in an
# isolated tree and preserves every file and nested permission.
note "case 14: boot_hook prepare repairs legacy 0737 module directory modes"
MIG="$TMP/migrate"
rm -rf "$MIG"
mkdir -p "$MIG/adb" "$MIG/db" "$MIG/pfd" "$MIG/modules/alpha/nested" "$MIG/modules/beta"
printf 'id=alpha\nname=Alpha\n' > "$MIG/modules/alpha/module.prop"
printf 'nested payload\n' > "$MIG/modules/alpha/nested/data.txt"
printf 'id=beta\nname=Beta\n' > "$MIG/modules/beta/module.prop"
chmod 0700 "$MIG/modules/alpha/nested"
chmod 0737 "$MIG/modules/alpha" "$MIG/modules/beta"
chmod 0755 "$MIG/modules"
[ "$(stat -c %a "$MIG/modules/alpha")" = "737" ] || bad "case 14 fixture could not set legacy 0737 mode"
sha256sum "$MIG/modules/alpha/module.prop" "$MIG/modules/alpha/nested/data.txt" \
    "$MIG/modules/beta/module.prop" > "$MIG/before.sha"
SRM_ADB_DIR="$MIG/adb" SRM_MODULES="$MIG/modules" SRM_DB="$MIG/db" SRM_PFD_DIR="$MIG/pfd" \
SRM_HELPER="$MIG/no-helper" SRM_SU="$MIG/no-su" SRM_BUSYBOX="$MIG/no-busybox" \
    bash "$ROOT/tools/boot_hook.sh" prepare >"$TMP/bh-migrate.log" 2>&1 || bad "case 14 boot_hook prepare failed"
[ "$(stat -c %a "$MIG/modules/alpha")" = "770" ] || bad "case 14 alpha mode was not repaired to 770"
[ "$(stat -c %a "$MIG/modules/beta")" = "770" ] || bad "case 14 beta mode was not repaired to 770"
[ "$(stat -c %a "$MIG/modules/alpha/nested")" = "700" ] || bad "case 14 nested directory mode changed"
sha256sum -c "$MIG/before.sha" >/dev/null 2>&1 || bad "case 14 migration changed file content"
grep -q '^STAGE_END stage=prepare rc=0$' "$TMP/bh-migrate.log" || bad "case 14 prepare did not report success"

# Case 15: a failed provider update leaves the installed module, its metadata,
# its backup prop, its disable flag and its data untouched and removes staging.
note "case 15: failed provider update keeps installed metadata and data"
mkdir -p "$TMP/case15/modules"
run_install "$TMP/case15/modules" "$TMP/zn-v1.zip" "$TMP/case15-v1.log"
rc=$?
[ "$rc" -eq 0 ] || bad "case 15 initial install failed (rc=$rc): $(tail -n 3 "$TMP/case15-v1.log")"
dir="$TMP/case15/modules/zygisksu"
printf 'provider user data\n' > "$dir/user-data.txt"
touch "$dir/disable"
sha256sum "$dir/module.prop" "$dir/module.prop.orig" "$dir/user-data.txt" > "$TMP/case15-before.sha"
before_tree=$(cd "$dir" && find . -printf '%P %y\n' | sort)
python3 - "$TMP/fail-update.zip" <<'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1], "w") as z:
    z.writestr("module.prop", "id=zygisksu\nname=Zygisk Next Inert Fixture\nversion=1.5.4-inert-fail\nversionCode=2\n")
    z.writestr("customize.sh", "SKIPUNZIP=1\nunzip -o \"$ZIPFILE\" \"module.prop\" -d \"$MODPATH\" >&2\nprintf 'partial\\n' > \"$MODPATH/partial-new\"\nabort \"simulated provider update failure\"\n")
PY
run_install "$TMP/case15/modules" "$TMP/fail-update.zip" "$TMP/case15-fail.log"
rc=$?
[ "$rc" -ne 0 ] || bad "case 15 failed update unexpectedly succeeded"
grep -q 'simulated provider update failure' "$TMP/case15-fail.log" || bad "case 15 failure message missing"
[ -d "$dir" ] || bad "case 15 installed provider directory disappeared"
sha256sum -c "$TMP/case15-before.sha" >/dev/null 2>&1 || bad "case 15 failed update changed installed provider files"
[ "$(cd "$dir" && find . -printf '%P %y\n' | sort)" = "$before_tree" ] || bad "case 15 failed update changed the installed file tree"
[ -e "$dir/partial-new" ] && bad "case 15 staged file leaked into installed provider"
[ -e "$TMP/case15/modules/.staging-zygisksu" ] && bad "case 15 staging directory remained after failure"

# Case 16: an LSPosed-shaped signed module (machikado marker, own daemon.apk)
# must get no PhantomSU files in its directory and must keep daemon.apk intact.
note "case 16: LSPosed-shaped module gets no internal files and keeps daemon.apk"
python3 - "$TMP/lsposed.zip" "$TMP/lsposed-daemon.apk" <<'PY'
import sys, zipfile
daemon = b"official signed daemon apk fixture payload\n"
with zipfile.ZipFile(sys.argv[1], "w") as z:
    z.writestr("module.prop", "id=zygisk_lsposed\nname=LSPosed\nversion=v2.2.3 (7982)\nversionCode=7982\nauthor=Inert Fixture\ndescription=Signed module fixture.\n")
    z.writestr("customize.sh", "SKIPUNZIP=1\nunzip -o \"$ZIPFILE\" module.prop machikado mazoku daemon.apk -d \"$MODPATH\" >&2\n")
    z.writestr("machikado", b"inert machikado marker\n")
    z.writestr("mazoku", b"inert mazoku marker\n")
    z.writestr("daemon.apk", daemon)
open(sys.argv[2], "wb").write(daemon)
PY
mkdir -p "$TMP/case16/modules"
run_install "$TMP/case16/modules" "$TMP/lsposed.zip" "$TMP/case16.log"
rc=$?
[ "$rc" -eq 0 ] || bad "case 16 install failed (rc=$rc): $(tail -n 3 "$TMP/case16.log")"
dir="$TMP/case16/modules/zygisk_lsposed"
[ -f "$dir/module.prop" ] || bad "case 16 LSPosed-shaped module directory is missing"
[ -e "$dir/module.prop.orig" ] && bad "case 16 LSPosed-shaped module gained module.prop.orig"
[ -e "$dir/srm_install.txt" ] && bad "case 16 LSPosed-shaped module gained srm_install.txt"
if [ -f "$dir/daemon.apk" ]; then
    cmp -s "$TMP/lsposed-daemon.apk" "$dir/daemon.apk" || bad "case 16 daemon.apk changed during install"
else
    bad "case 16 daemon.apk is missing"
fi
marker="$TMP/case16/db/module_meta/zygisk_lsposed/srm_install.txt"
[ -f "$marker" ] || bad "case 16 module metadata marker is missing"
grep -q '^installer=uid=2000$' "$marker" 2>/dev/null || bad "case 16 module metadata marker text differs"

if [ "$fail" -eq 0 ]; then
    echo "module_install_test ok"
else
    echo "module_install_test FAILED"
fi
exit "$fail"
