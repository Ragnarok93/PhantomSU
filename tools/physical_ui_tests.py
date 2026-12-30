"""Run the prepared inert Manager acceptance UI tests on a preinstalled, verified pair."""
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile

PREFLIGHT = Path(__file__).resolve().parents[1] / "PhantomSU-Device-Preflight.py"
SHORTCUT_CLASS = "com.srm.manager.ui.ShortcutDialogInstrumentedTest"
SHORTCUT_METHODS = ("freshStateRendersAndSendsNoRequest", "cancelRetryTimeoutIssuesOneAttemptPerTap")
ACCEPTANCE_CLASS = "com.srm.manager.ui.ManagerAcceptanceInstrumentedTest"
ACCEPTANCE_METHODS = (
    "staticShortcutContractTargetsExactPagesWithoutLaunchingActivity",
    "lockGateHidesContentAndShowsAccessibleCredentialError",
    "updateReviewRendersInertLargeFontConfirmAndCancelActions",
    "blockedUpdateReviewCannotConfirmAndAnnouncesError",
    "settingsRecoveryRestoresSandboxJournalAndPreservesUnrelatedData",
)
TARGETS = tuple((SHORTCUT_CLASS, method) for method in SHORTCUT_METHODS) + tuple(
    (ACCEPTANCE_CLASS, method) for method in ACCEPTANCE_METHODS
)
# Kept for older callers that expect the original shortcut constants.
CLASS = SHORTCUT_CLASS
METHODS = SHORTCUT_METHODS
RUNNER = "com.phantomsu.app.test/androidx.test.runner.AndroidJUnitRunner"


def passed(output, method, cls=CLASS):
    """Require one start and one success for exactly the requested method."""
    fields = {}
    events = []
    for line in output.splitlines():
        if line.startswith("INSTRUMENTATION_STATUS: "):
            key, _, value = line.split(": ", 1)[1].partition("=")
            if key in ("class", "test", "numtests"):
                if key in fields:
                    return False
                fields[key] = value
        elif line.startswith("INSTRUMENTATION_STATUS_CODE:"):
            if fields != {"class": cls, "test": method, "numtests": "1"}:
                return False
            fields.clear()
            events.append(line)
        elif line.startswith(("OK (", "INSTRUMENTATION_CODE:")):
            events.append(line)
        elif line.startswith(("FAILURES!!!", "INSTRUMENTATION_FAILED", "INSTRUMENTATION_ABORTED",
                              "INSTRUMENTATION_RESULT: shortMsg=")):
            return False
    return not fields and events == [
        "INSTRUMENTATION_STATUS_CODE: 1", "INSTRUMENTATION_STATUS_CODE: 0",
        "OK (1 test)", "INSTRUMENTATION_CODE: -1",
    ]


def main():
    env = os.environ
    serial = env.get("DEVICE_SERIAL")
    sdk = env.get("ANDROID_SDK_ROOT") or env.get("ANDROID_HOME")
    if not serial or not sdk or env.get("TARGET_AVD"):
        sys.exit("Explicit physical target and Android SDK required")
    platform = str(Path(sdk) / "platform-tools")
    adb = shutil.which("adb", path=platform)
    if not adb:
        sys.exit("SDK adb unavailable")
    # Resolve the same platform-tools binary in preflight and execution.
    env_path = dict(env, PATH=platform + os.pathsep + env.get("PATH", ""))
    target = [adb, "-s", serial]
    expected = ("ro.product.model", "ro.build.version.sdk", "ro.product.cpu.abi")
    actual = []
    for key in expected:
        value = subprocess.run(target + ["shell", "getprop", key], capture_output=True, text=True, timeout=15)
        actual.append(value.stdout.strip() if value.returncode == 0 else "")
    user = subprocess.run(target + ["shell", "am", "get-current-user"], capture_output=True, text=True, timeout=15)
    if actual != ["SM-G986U1", "33", "arm64-v8a"] or user.returncode or user.stdout.strip() != "0":
        sys.exit("Physical target identity mismatch")
    if env.get("DRY_RUN", "0") == "1":
        installed = subprocess.run(target + ["shell", "pm", "path", "--user", "0", "com.phantomsu.app"],
                                   capture_output=True, text=True, timeout=15)
        if installed.returncode or not installed.stdout.startswith("package:/"):
            sys.exit("Manager package unavailable")
        print("Identity only. Pair unchecked. No tests executed.")
        return 0
    if env.get("DRY_RUN", "0") != "0":
        sys.exit("Invalid DRY_RUN")
    needed = ("TEST_APK", "EXPECTED_HOST_SHA256", "EXPECTED_TEST_SHA256", "EXPECTED_VERSION_CODE")
    if not all(env.get(name) for name in needed):
        sys.exit("Missing test APK, approved APK hashes or host version")
    check = [sys.executable, str(PREFLIGHT), "--serial", serial, "--tests", env["TEST_APK"],
             "--expected-host-sha256", env["EXPECTED_HOST_SHA256"],
             "--expected-test-sha256", env["EXPECTED_TEST_SHA256"],
             "--expected-version-code", env["EXPECTED_VERSION_CODE"], "--require-installed-tests"]
    base = Path(env.get("REPORT_DIR", "build/physical-ui"))
    base.mkdir(parents=True, exist_ok=True)
    out = Path(tempfile.mkdtemp(prefix="run-", dir=base))
    print("Report directory under REPORT_DIR:", out.name, flush=True)
    receipts = []
    for cls, method in TARGETS:
        result = subprocess.run(check, env=env_path, capture_output=True, text=True, timeout=180)
        if result.returncode != 0:
            sys.exit("Installed pair preflight failed. No further tests will run.")
        info = json.loads(result.stdout)
        if info["result"] != 0 or info["checks"]["installed_test_sha_match"] is not True:
            sys.exit("Missing installed pair confirmation")
        if env.get("RUN_APPROVED_UI_TESTS") != "1":
            print("Pair verified only. No tests executed.")
            return 0
        run = subprocess.run(target + ["shell", "am", "instrument", "--user", "0", "-w", "-r",
                                       "-e", "class", cls + "#" + method, RUNNER],
                             capture_output=True, text=True, timeout=120)
        ok = run.returncode == 0 and passed(run.stdout, method, cls)
        receipts.append({"class": cls, "method": method, "passed": ok, "adb_exit": run.returncode,
                         "version": info["manager"]["versionCode"], "host_sha256": info["manager"]["sha256"],
                         "test_sha256": info["test_apk"]["sha256"]})
        (out / "results.json").write_text(json.dumps(receipts, indent=2) + "\n", encoding="utf-8")
        print(cls.rsplit(".", 1)[-1] + "." + method, "PASS" if ok else "FAIL")
        if not ok:
            return 1
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (OSError, subprocess.TimeoutExpired, KeyError, ValueError, TypeError):
        sys.exit("Physical UI verification incomplete. Check tools and device state before retrying.")
