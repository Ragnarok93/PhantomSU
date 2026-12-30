"""Offline regression tests. All platform and build tools here are temporary fakes."""
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

from physical_ui_tests import (
    ACCEPTANCE_CLASS, ACCEPTANCE_METHODS, CLASS, METHODS, SHORTCUT_CLASS,
    SHORTCUT_METHODS, TARGETS, passed,
)


WRAPPER = Path(__file__).resolve().with_name("run-instrumented-tests.sh")
FAKE = r'''#!/usr/bin/env python3
import os
from pathlib import Path
import sys

args = sys.argv[1:]
case = os.getenv("CASE")
program = Path(sys.argv[0]).name
if program == "adb":
    assert args[:2] == ["-s", "private-transport"]
    args = args[2:]
    if args == ["get-state"]:
        print("device")
    elif args[:2] == ["shell", "getprop"]:
        print({"ro.product.model": "other" if case == "model" else "SM-G986U1",
               "ro.build.version.sdk": "33", "ro.product.cpu.abi": "arm64-v8a"}[args[-1]])
    elif args == ["shell", "am", "get-current-user"]:
        print("10" if case == "user" else "0")
    elif args[:5] == ["shell", "pm", "path", "--user", "0"]:
        test = args[-1] == "com.phantomsu.app.test"
        if test and case == "absent":
            sys.exit(1)
        print("package:/tests" if test else "package:/host")
        if case == "split":
            print("package:/split")
    elif args[0] == "pull":
        content = args[1][1:]
        if case == "changed" and Path("calls").exists() and content == "tests":
            content = "stale"
        Path(args[2]).write_text(content)
    elif args[:8] == ["shell", "am", "instrument", "--user", "0", "-w", "-r", "-e"]:
        assert args[8] == "class" and args[10] == "com.phantomsu.app.test/androidx.test.runner.AndroidJUnitRunner"
        cls, method = args[9].split("#")
        with open("calls", "a") as f:
            f.write(method + "\n")
        for code in [1, 0]:
            print("INSTRUMENTATION_STATUS: class=" + cls)
            print("INSTRUMENTATION_STATUS: test=" + method)
            print("INSTRUMENTATION_STATUS: numtests=1")
            print("INSTRUMENTATION_STATUS_CODE:", code)
        if case != "missing":
            print("OK (1 test)")
        print("INSTRUMENTATION_CODE: -1")
        sys.exit(3 if case == "failed" else 0)
    else:
        Path("unexpected").write_text(str(args))
        sys.exit(3)
elif program == "apksigner":
    different = case == "signer" and Path(args[-1]).read_text() == "tests"
    print("Signer #1 certificate SHA-256 digest:", ("b" if different else "a") * 64)
    sys.exit(1 if case == "verify" else 0)
elif program == "aapt2":
    test = Path(args[-1]).read_text() == "tests"
    if args[1] == "badging":
        pkg = "com.phantomsu.app" + (".test" if test else "")
        version = "" if test else "54"
        print(f"package: name='{pkg}' versionCode='{version}' versionName='0.1'")
        if test:
            print("instrumentation: name='androidx.test.runner.AndroidJUnitRunner' targetPackage='com.phantomsu.app'")
    else:
        print("A: android:debuggable(0x123)=true")
        if not test and case != "activity":
            print('A: android:name(0x123)="androidx.activity.ComponentActivity"')
else:
    sys.exit(4)
'''


class PhysicalRunnerTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        tools = self.root / "platform-tools"
        tools.mkdir()
        for name in ("adb", "apksigner", "aapt2"):
            (tools / name).write_text(FAKE)
            (tools / name).chmod(0o755)
        (self.root / "test.apk").write_bytes(b"tests")
        self.calls = self.root / "calls"
        self.env = dict(PATH=os.pathsep.join([str(tools), os.environ["PATH"]]),
                        ANDROID_SDK_ROOT=str(self.root), DEVICE_SERIAL="private-transport",
                        EXPECTED_HOST_SHA256=hashlib.sha256(b"host").hexdigest(),
                        EXPECTED_TEST_SHA256=hashlib.sha256(b"tests").hexdigest(),
                        TEST_APK="test.apk", EXPECTED_VERSION_CODE="54", RUN_APPROVED_UI_TESTS="1")

    def invoke(self, ok, **options):
        self.calls.unlink(missing_ok=True)
        r = subprocess.run(["bash", str(WRAPPER)], cwd=self.root, capture_output=True, text=True,
                           timeout=30, env={**self.env, **options})
        self.assertEqual(ok, r.returncode == 0, r.stderr + r.stdout)
        self.assertNotIn("private-transport", r.stderr + r.stdout)
        self.assertFalse((self.root / "unexpected").exists())
        return self.calls.read_text().splitlines() if self.calls.exists() else []

    def test_all_prepared_inert_methods_with_strict_target_and_receipts(self):
        self.assertEqual(self.invoke(True), [method for _, method in TARGETS])
        receipt = next(self.root.rglob("results.json")).read_text()
        self.assertNotIn("private-transport", receipt)
        rows = json.loads(receipt)
        self.assertEqual([(r["class"], r["method"]) for r in rows], list(TARGETS))
        self.assertEqual([r["passed"] for r in rows], [True] * len(TARGETS))
        self.assertEqual(len(set(TARGETS)), len(TARGETS))
        self.assertEqual((SHORTCUT_CLASS, SHORTCUT_METHODS), (CLASS, METHODS))
        self.assertTrue(any(cls == ACCEPTANCE_CLASS for cls, _ in TARGETS))
        self.assertEqual(
            [m for c, m in TARGETS if c == ACCEPTANCE_CLASS], list(ACCEPTANCE_METHODS)
        )

    def test_identity_and_pair_only_never_execute(self):
        self.assertEqual(self.invoke(True, DRY_RUN="1", TEST_APK=""), [])
        self.assertEqual(self.invoke(True, RUN_APPROVED_UI_TESTS=""), [])
        self.assertEqual(self.invoke(False, DEVICE_SERIAL="", TARGET_AVD="other"), [])

    def test_invalid_or_incomplete_rejected_before_launch(self):
        for case in ("model", "user", "split", "signer", "verify", "activity", "absent"):
            with self.subTest(case=case):
                self.assertEqual(self.invoke(False, CASE=case), [])
        for option in ({"EXPECTED_HOST_SHA256": "a"*64}, {"EXPECTED_TEST_SHA256": "b"*64},
                       {"EXPECTED_VERSION_CODE": "45"}, {"TEST_APK": ""}, {"TARGET_AVD": "other"}):
            with self.subTest(option=option):
                self.assertEqual(self.invoke(False, **option), [])

    def test_failure_stops_before_second_method(self):
        for case in ("failed", "missing", "changed"):
            with self.subTest(case=case):
                self.assertEqual(self.invoke(False, CASE=case), [METHODS[0]])

    def test_parser_rejects_ambiguous_or_unrelated_results(self):
        event = (f"INSTRUMENTATION_STATUS: class={CLASS}\n"
                 f"INSTRUMENTATION_STATUS: test={METHODS[0]}\n"
                 "INSTRUMENTATION_STATUS: numtests=1\nINSTRUMENTATION_STATUS_CODE: ")
        good = event + "1\n" + event + "0\nOK (1 test)\nINSTRUMENTATION_CODE: -1\n"
        self.assertTrue(passed(good.replace("\n", "\r\r\n"), METHODS[0]))
        for bad in (good + good, good.replace(CLASS, "other"), good.replace("numtests=1", "numtests=2"),
                    good.replace("CODE: 0", "CODE: -3"), good.replace(METHODS[0], METHODS[1]),
                    good + "INSTRUMENTATION_FAILED: error", good.replace("CODE: -1", "CODE: 0")):
            self.assertFalse(passed(bad, METHODS[0]))
        acceptance_method = ACCEPTANCE_METHODS[0]
        acceptance = (f"INSTRUMENTATION_STATUS: class={ACCEPTANCE_CLASS}\n"
                      f"INSTRUMENTATION_STATUS: test={acceptance_method}\n"
                      "INSTRUMENTATION_STATUS: numtests=1\nINSTRUMENTATION_STATUS_CODE: "
                      "1\n" + f"INSTRUMENTATION_STATUS: class={ACCEPTANCE_CLASS}\n"
                      f"INSTRUMENTATION_STATUS: test={acceptance_method}\n"
                      "INSTRUMENTATION_STATUS: numtests=1\nINSTRUMENTATION_STATUS_CODE: "
                      "0\nOK (1 test)\nINSTRUMENTATION_CODE: -1\n")
        self.assertTrue(passed(acceptance, acceptance_method, ACCEPTANCE_CLASS))
        self.assertFalse(passed(acceptance, acceptance_method))
        self.assertFalse(passed(acceptance, acceptance_method, CLASS))


if __name__ == "__main__":
    unittest.main()
