#!/usr/bin/env bash
# Run PhantomSU instrumentation tests on an explicitly named isolated target.
# Requires: ANDROID_SDK_ROOT, an AVD name (TARGET_AVD) or device serial
# (DEVICE_SERIAL). Never selects a connected device implicitly.
set -euo pipefail

# Never call a Gradle connected task on a physical phone. Its deployment
# lifecycle is incompatible with a pre-approved, already installed pair.
if [ -n "${DEVICE_SERIAL:-}" ]; then
  if [ -n "${TARGET_AVD:-}" ]; then
    echo "Refusing conflicting physical and virtual targets" >&2
    exit 2
  fi
  exec python3 "$(dirname "$0")/physical_ui_tests.py"
fi

if [ -n "${RUN_APPROVED_UI_TESTS:-}" ] || [ "${DRY_RUN:-0}" != "0" ]; then
  echo "Physical checks require DEVICE_SERIAL" >&2
  exit 2
fi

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
if [ "$DEVICE_COUNT" -gt 0 ]; then
  echo "Refusing: virtual mode requires an isolated target" >&2
  exit 2
fi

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

echo "Running instrumentation tests..."
./gradlew :app:connectedDebugAndroidTest --no-daemon -Dorg.gradle.jvmargs='-Xmx2g'

# Collect reports
cp -r build/app/outputs/androidTest-results  "$REPORT_DIR/" 2>/dev/null || true
cp -r build/app/reports/androidTests        "$REPORT_DIR/" 2>/dev/null || true
echo "Reports in $REPORT_DIR"
echo "Done"
