#!/usr/bin/env python3
"""Black-box checks of the Manager report CLI, including the uploaded JSON."""
import json
from pathlib import Path
import runpy
import subprocess
import sys
import tempfile
import unittest
import xml.etree.ElementTree as ET

CHECKER = Path(__file__).resolve().parents[1] / "PhantomSU-Report-Check.py"
REQUIRED = runpy.run_path(str(CHECKER))["REQUIRED_SUITES"]
SMOKE = "com.srm.manager.ui.HostSmokeComposeTest"
RETRY = "com.srm.manager.ui.ShortcutRetryComposeTest"
DELAYED = "delayedCallbackArmsSecondRetry"
TIMEOUT = "timeoutArmsSecondRetry"
LATE = "lateCallbackForDismissedAttemptDoesNotAffectReopenedAttempt"


class ReportCheckTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.junit = self.root / "junit"
        self.junit.mkdir()
        self.lint = self.root / "lint.xml"
        self.output = self.root / "reports" / "summary.json"
        for name, cases in REQUIRED.items():
            self.write_suite(name, cases)
        # Exactly 403 cases in 62 suites, 56 required by class and method.
        for i in range(54):
            self.write_suite(f"Suite{i}", [f"test{j}" for j in range(7 if i < 23 else 6)])
        issues = ET.Element("issues", format="6")
        for severity in ["Warning"] * 69 + ["Hint"] * 9:
            ET.SubElement(issues, "issue", id=severity + "Id", severity=severity)
        ET.ElementTree(issues).write(self.lint)

    def write_suite(self, name, cases, **counts):
        attrs = dict(tests=str(len(cases)), failures="0", errors="0", skipped="0")
        attrs.update(counts)
        suite = ET.Element("testsuite", name=name, **attrs)
        for case in cases:
            ET.SubElement(suite, "testcase", classname=name, name=case)
        ET.ElementTree(suite).write(self.junit / f"TEST-{name}.xml")

    def check_report(self, expected, *extra):
        result = subprocess.run(
            [sys.executable, str(CHECKER), "--junit", str(self.junit),
             "--lint", str(self.lint), "--json-out", str(self.output), *extra],
            capture_output=True, text=True,
        )
        self.assertEqual(result.returncode, 0 if expected == "PASS" else 1, result)
        report = json.loads(result.stdout)
        self.assertEqual(report["status"], expected)
        self.assertEqual(json.loads(self.output.read_text(encoding="utf-8")), report)
        if expected == "FAIL":
            self.assertTrue(report["reason"])
        return report

    def test_baseline(self):
        result = self.check_report("PASS")
        self.assertEqual(result["junit"]["tests"], 403)
        self.assertEqual(result["junit"]["suites"], 62)
        self.assertEqual(result["lint"]["warnings"], 69)
        self.assertEqual(result["lint"]["hints"], 9)

    def test_new_cases_are_required_even_when_counts_match(self):
        self.assertEqual(sum(map(len, REQUIRED.values())), 56)
        for cls, name in [
            (RETRY, "iconRowExposesSwitchStateAndAnnouncesPinFeedback"),
            ("com.srm.manager.ui.BackupScreenTest", "managerRecoveryNoticesMatchBackupScreen"),
            ("com.srm.manager.data.BackupRecoveryTest", "silentDeleteFailureCannotCommitOrReplaceTheRecoverySnapshot"),
            ("com.srm.manager.data.BackupStorageTest", "corruptJournalSurvivesRecoveryAndNewImport"),
            ("com.ghostlock.app.ui.ManagerLockGateTest", "relockElapsedBoundariesMatchSupportedChoices"),
            ("com.ghostlock.app.ui.ManagerLockGateLifecycleTest", "rotationRequiresAuthenticationAgainAndKeepsProtectedContentAbsent"),
        ]:
            with self.subTest(name=name):
                self.write_suite(cls, ["other" if case == name else case for case in REQUIRED[cls]])
                self.assertIn(name, self.check_report("FAIL")["reason"])
                self.write_suite(cls, REQUIRED[cls])

    def test_previous_profiles_are_scoped(self):
        cases = REQUIRED["com.ghostlock.app.ui.ManagerLockGateTest"]
        self.write_suite("com.ghostlock.app.ui.ManagerLockGateTest", ["replacement"] * len(cases))
        self.check_report("FAIL")
        for name, expected in (("pass27", 31), ("pass29", 41)):
            report = self.check_report("PASS", "--profile", name)
            self.assertEqual(len(report["junit"]["required_methods"]), expected)
        self.write_suite(
            "com.ghostlock.app.ui.ManagerLockGateTest",
            [*cases[:5], *(["replacement"] * (len(cases) - 5))],
        )
        self.write_suite(
            "com.ghostlock.app.ui.ManagerLockGateLifecycleTest",
            ["replacement", "replacement"],
        )
        self.check_report("FAIL")
        report = self.check_report("PASS", "--profile", "pass30")
        self.assertEqual(len(report["junit"]["required_methods"]), 46)

    def test_each_new_method_is_required_at_constant_counts(self):
        for cls, cases in REQUIRED.items():
            if not cls.endswith((
                "BackupScreenTest", "BackupScreenLifecycleTest",
                "ManagerLockGateTest", "ManagerLockGateLifecycleTest",
            )):
                continue
            for name in cases:
                with self.subTest(name=name):
                    self.write_suite(cls, ["replacement" if m == name else m for m in cases])
                    self.assertIn(name, self.check_report("FAIL")["reason"])
                    self.write_suite(cls, cases)

    def test_archived_reports_need_explicit_profile(self):
        self.write_suite(RETRY, [DELAYED, TIMEOUT, LATE])
        self.check_report("FAIL")
        self.assertEqual(len(self.check_report("PASS", "--profile", "pass21")["junit"]["required_methods"]), 4)

    def test_suite_identity_matters(self):
        path = self.junit / f"TEST-{SMOKE}.xml"
        tree = ET.parse(path)
        tree.getroot().set("name", "OtherSuite")
        tree.write(path)
        self.check_report("FAIL")

    def test_empty_directory(self):
        for file in self.junit.iterdir():
            file.unlink()
        self.check_report("FAIL")

    def test_missing_lint_replaces_stale_success(self):
        self.check_report("PASS")
        self.lint.unlink()
        self.check_report("FAIL")

    def test_malformed_xml(self):
        for path in (self.junit / "TEST-Suite0.xml", self.lint):
            original = path.read_bytes()
            path.write_text("<broken>")
            self.check_report("FAIL")
            path.write_bytes(original)

    def test_invalid_lint(self):
        for text in ('<other/>', '<issues><unexpected/></issues>',
                     '<issues><issue id="A"/></issues>', '<issues><issue severity="Warning"/></issues>'):
            with self.subTest(text=text):
                self.lint.write_text(text)
                self.check_report("FAIL")

    def test_lint_severity(self):
        for severity in ("error", "Fatal", "unknown"):
            with self.subTest(severity=severity):
                self.lint.write_text(f'<issues><issue id="A" severity="{severity}"/></issues>')
                self.check_report("FAIL")

    def test_duplicate_replacing_method(self):
        self.write_suite(RETRY, [*REQUIRED[RETRY], TIMEOUT])
        self.check_report("FAIL")

    def test_wrong_class_cannot_satisfy_requirement(self):
        path = self.junit / f"TEST-{RETRY}.xml"
        tree = ET.parse(path)
        tree.find("testcase").set("classname", "other.ShortcutRetryComposeTest")
        tree.write(path)
        self.check_report("FAIL")

    def test_duplicate_suite(self):
        other = self.junit / "TEST-Suite1.xml"
        other.write_bytes((self.junit / "TEST-Suite0.xml").read_bytes())
        self.check_report("FAIL")

    def test_negative_or_inconsistent_counts(self):
        self.write_suite("Suite0", list("abcdefg"), errors="-1")
        self.write_suite("Suite1", list("abcdefg"), errors="1")
        self.check_report("FAIL")
        self.write_suite("Suite0", list("abcdefg"), tests="8")
        self.write_suite("Suite1", list("abcdefg"))
        self.check_report("FAIL")

    def test_failed_errored_or_skipped_test(self):
        for status in ("failure", "error", "skipped"):
            with self.subTest(status=status):
                self.write_suite(RETRY, REQUIRED[RETRY])
                path = self.junit / f"TEST-{RETRY}.xml"
                tree = ET.parse(path)
                ET.SubElement(tree.find("testcase"), status)
                tree.write(path)
                self.check_report("FAIL")

    def test_floors(self):
        self.check_report("FAIL", "--min-suites", "63")
        self.check_report("FAIL", "--min-tests", "404")

    def test_location_delta_with_missing_attributes(self):
        baseline = self.root / "baseline.xml"
        baseline.write_text('<issues format="6"/>')
        self.lint.write_text(
            '<issues><issue id="A" severity="Warning"/>'
            '<issue id="A" severity="Warning"><location file="a.kt"/></issue></issues>'
        )
        result = self.check_report("PASS", "--baseline-lint", str(baseline))
        self.assertEqual(len(result["lint_delta"]["added_locations"]), 2)


if __name__ == "__main__":
    unittest.main()
