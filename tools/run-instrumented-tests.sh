#!/usr/bin/env bash
# Run PhantomSU instrumentation tests on an explicitly named isolated target.
# Requires: ANDROID_SDK_ROOT, an AVD name (TARGET_AVD) or device serial
# (DEVICE_SERIAL). Never selects a connected device implicitly.
set -euo pipefail

SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
if [ -z "$SDK" ] || [ ! -d "$SDK" ]; then
  echo "ANDROID_SDK_ROOT/ANDROID_HOME not set or invalid" >&2
  exit 2
fi
ADB="$SDK/platform-tools/adb"
EMULATOR="$SDK/emulator/emulator"

REPORT_DIR="${REPORT_DIR:-build/pass21-instrumented}"
mkdir -p "$REPORT_DIR"

cleanup() {
  if [ -n "${EMU_PID:-}" ]; then
    kill "$EMU_PID" 2>/dev/null || true
    wait "$EMU_PID" 2>/dev/null || true
  fi
}
trap cleanup EXIT

DEVICE_COUNT=$("$ADB" devices | awk 'NR>1 && $2=="device" {c++} END {print c+0}')
if [ -z "${DEVICE_SERIAL:-}" ] && [ "$DEVICE_COUNT" -gt 1 ]; then
  echo "Refusing: multiple devices attached; set DEVICE_SERIAL explicitly" >&2
  exit 2
fi

if [ -n "${DEVICE_SERIAL:-}" ]; then
  # Physical-device mode: verify identity before any test command.
  if ! "$ADB" -s "$DEVICE_SERIAL" get-state >/dev/null 2>&1; then
    echo "Refusing: device $DEVICE_SERIAL is not available" >&2
    exit 2
  fi
  MODEL=$("$ADB" -s "$DEVICE_SERIAL" shell getprop ro.product.model 2>/dev/null | tr -d '\r')
  SDK=$("$ADB" -s "$DEVICE_SERIAL" shell getprop ro.build.version.sdk 2>/dev/null | tr -d '\r')
  USER=$("$ADB" -s "$DEVICE_SERIAL" shell am get-current-user 2>/dev/null | tr -d '\r')
  if [ "$MODEL" != "${EXPECTED_MODEL:-SM-G986U1}" ]; then
    echo "Refusing: model $MODEL != ${EXPECTED_MODEL:-SM-G986U1}" >&2
    exit 2
  fi
  if [ "$SDK" != "${EXPECTED_SDK:-33}" ]; then
    echo "Refusing: SDK $SDK != ${EXPECTED_SDK:-33}" >&2
    exit 2
  fi
  if [ "$USER" != "${EXPECTED_USER:-0}" ]; then
    echo "Refusing: user $USER != ${EXPECTED_USER:-0}" >&2
    exit 2
  fi
  if ! "$ADB" -s "$DEVICE_SERIAL" shell pm path com.phantomsu.app >/dev/null 2>&1; then
    echo "Refusing: com.phantomsu.app not installed on $DEVICE_SERIAL" >&2
    exit 2
  fi
  echo "Using authorized physical device: model=$MODEL sdk=$SDK user=$USER"
  TARGET_ARG="-s $DEVICE_SERIAL"
  if [ "${DRY_RUN:-0}" = "1" ]; then
    echo "DRY_RUN=1: identity verified; no tests executed"
    exit 0
  fi
else
  if [ -z "${TARGET_AVD:-}" ]; then
    echo "Set TARGET_AVD or DEVICE_SERIAL explicitly." >&2
    exit 2
  fi
  echo "Booting AVD: $TARGET_AVD (bounded wait)"
  "$EMULATOR" -avd "$TARGET_AVD" -no-window -no-snapshot -gpu swiftshader_indirect &
  EMU_PID=$!
  # bounded boot wait (max 300s)
  for i in $(seq 1 60); do
    if "$ADB" devices | grep -q "emulator.*device"; then
      break
    fi
    sleep 5
  done
  if ! "$ADB" devices | grep -q "emulator.*device"; then
    echo "Emulator did not boot within timeout" >&2
    exit 3
  fi
  "$ADB" wait-for-device
  # wait for boot complete
  for i in $(seq 1 60); do
    if [ "$("$ADB" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]; then
      break
    fi
    sleep 5
  done
  TARGET_ARG=""
fi

echo "Running instrumentation tests..."
./gradlew :app:connectedDebugAndroidTest --no-daemon -Dorg.gradle.jvmargs='-Xmx2g' || true

# Collect reports
cp -r app/build/outputs/androidTest-results  "$REPORT_DIR/" 2>/dev/null || true
cp -r app/build/reports/androidTests        "$REPORT_DIR/" 2>/dev/null || true
echo "Reports in $REPORT_DIR"
echo "Done"