#!/usr/bin/env bash
# Device integration checks for the packaged SRM harness and Zygisk contract.
# The app must have deployed /data/local/tmp/srm and started srmd on the device.
#
# Read-only by default. Set DEVICE_TEST_ZYGISK_START=1 to run a real start/stop
# transaction (this loads the effective-permissive policy on the test device).
set -euo pipefail

ADB="${ADB:-adb}"
SERIAL="${ANDROID_SERIAL:-}"
if [ -n "$SERIAL" ]; then
    ADB="$ADB -s $SERIAL"
fi
DIR="${SRM_DEVICE_DIR:-/data/local/tmp/srm}"

fail=0
bad() { echo "FAIL: $*" >&2; fail=1; }
note() { echo "== $*"; }

# Run through the deployed gateway as the shell uid, like the manager does.
gw() { $ADB shell "SRM_DB=$DIR/db sh $DIR/gateway.sh $*"; }
shell() { $ADB shell "$@"; }

note "harness manifest and versions"
manifest=$(shell "cat $DIR/manifest.txt 2>/dev/null" | tr -d '\r')
[ -n "$manifest" ] || bad "missing $DIR/manifest.txt (harness not deployed)"
srm_version=$(gw version | tr -d '\r')
echo "$srm_version" | grep -q '^srm 0\.4\.0' || bad "unexpected srm version: $srm_version"
for f in srmd srm ksud su bpf_diag busybox libjailbreak.so libexecshim.so libexecshim32.so gateway.sh boot_hook.sh module_install.sh; do
    shell "test -f $DIR/$f" || bad "missing deployed file $f"
done
for f in srmd srm ksud su bpf_diag busybox; do
    shell "test -x $DIR/$f" || bad "deployed file is not executable: $f"
done
shell "test -d $DIR/db" || bad "runtime db directory missing"

note "daemon and gateway"
gw ping | grep -q 'pong' || bad "srmd is not reachable through the deployed gateway"
srmd_version=$(shell "$DIR/srmd --version 2>/dev/null | tr -d '\r'")
echo "$srmd_version" | grep -q '0\.4\.0' || bad "unexpected srmd version: $srmd_version"

note "zygisk normalized status"
status=$(gw zygisk status | tr -d '\r' || true)
echo "$status"
for key in phase= state= provider= adapter= providers= compatible= selinux_effective= \
           monitor_alive= daemon_alive= injected= zygote64_status= daemon64_status= \
           zygote32_status= daemon32_status= zygote32_injected= \
           root_exec= probe_ok= umount= detail=; do
    echo "$status" | grep -qE "(^| )$key" || bad "zygisk status missing field $key"
done
if echo "$status" | grep -q 'phase=active'; then
    echo "$status" | grep -q ' injected=1' || bad "active phase without injected=1"
    echo "$status" | grep -q ' monitor_alive=1' || bad "active phase without monitor_alive=1"
    echo "$status" | grep -q ' daemon_alive=1' || bad "active phase without daemon_alive=1"
    echo "$status" | grep -q ' selinux_effective=permissive' || bad "active phase without effective permission"
    pid=$(echo "$status" | sed -n 's/.*zygote64_pid=\([0-9][0-9]*\).*/\1/p')
    [ -n "$pid" ] || bad "active phase without a recorded zygote64_pid"
    if [ -n "$pid" ]; then
        shell "test -d /proc/$pid" || bad "recorded zygote64_pid $pid is not alive"
    fi
fi

note "per-app umount policy round trip"
gw zygisk umount com.phantom.devicecheck on >/dev/null || bad "umount on failed"
gw zygisk umount | grep -q 'com.phantom.devicecheck' || bad "umount on not listed"
gw zygisk status | grep -q 'umount=.*com.phantom.devicecheck' || bad "umount not in status"
gw zygisk umount com.phantom.devicecheck off >/dev/null || bad "umount off failed"
if gw zygisk umount | grep -q 'com.phantom.devicecheck'; then bad "umount off still listed"; fi

if [ "${DEVICE_TEST_ZYGISK_START:-0}" = "1" ]; then
    note "zygisk start/stop transaction"
    start_out=$(gw zygisk start 2>&1 | tr -d '\r' || true)
    echo "$start_out"
    echo "$start_out" | grep -q 'phase=active' || bad "zygisk start did not confirm active"
    echo "$start_out" | grep -q 'injected=1' || bad "zygisk start did not confirm injection"
    sleep 1
    gw zygisk status | grep -q 'phase=active' || bad "zygisk status is not active after start"
    jb_status=$(gw jailbreak status 2>&1 | tr -d '\r' || true)
    echo "$jb_status"
    # Zygisk Next restarts Zygote after start; the overlay and app-facing su
    # must still be present in the new Zygote mount namespace.
    echo "$jb_status" | grep -q 'overlay=on' || bad "module overlay is not mounted after zygisk start"
    echo "$jb_status" | grep -q 'app_su=on' || bad "app-facing su is not visible after zygisk start"
    stop_out=$(gw zygisk stop 2>&1 | tr -d '\r' || true)
    echo "$stop_out"
    stop_out2=$(gw zygisk status | tr -d '\r' || true)
    echo "$stop_out2" | grep -q 'phase=active' && bad "zygisk is still active after stop"
fi

if [ "$fail" -eq 0 ]; then
    echo "device integration ok"
else
    echo "device integration FAILED" >&2
fi
exit "$fail"
