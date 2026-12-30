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
CHECKER_MODULE = runpy.run_path(str(CHECKER))
REQUIRED = CHECKER_MODULE["REQUIRED_SUITES"]
PASS34 = CHECKER_MODULE["PASS34_SUITES"]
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
        # Exactly 538 cases in 81 suites: required methods plus filler suites.
        required_cases = sum(len(cases) for cases in REQUIRED.values())
        filler_suites = 81 - len(REQUIRED)
        remaining_tests = 538 - required_cases
        self.assertGreater(filler_suites, 0)
        base, extra = divmod(remaining_tests, filler_suites)
        self.assertGreater(base, 0)
        for i in range(filler_suites):
            size = base + (1 if i < extra else 0)
            self.write_suite(f"Suite{i}", [f"test{j}" for j in range(size)])
        issues = ET.Element("issues", format="6")
        for severity in ["Warning"] * 70 + ["Hint"] * 9:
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
        self.assertEqual(result["junit"]["tests"], 538)
        self.assertEqual(result["junit"]["suites"], 81)
        self.assertEqual(len(result["junit"]["required_methods"]), sum(map(len, REQUIRED.values())))
        self.assertEqual(result["lint"]["warnings"], 70)
        self.assertEqual(result["lint"]["hints"], 9)

    def test_pass34_archive_profile_is_retained(self):
        report = self.check_report("PASS", "--profile", "pass34")
        self.assertEqual(len(report["junit"]["required_methods"]), 56)
        self.assertEqual(sum(map(len, REQUIRED.values())), 111)

    def test_archive_profile_accepts_synthetic_403_62_56_report_and_current_rejects_it(self):
        for file in self.junit.iterdir():
            file.unlink()
        for name, cases in PASS34.items():
            self.write_suite(name, cases)
        required_cases = sum(map(len, PASS34.values()))
        self.assertEqual(required_cases, 56)
        remaining_tests = 403 - required_cases
        remaining_suites = 62 - len(PASS34)
        base, extra = divmod(remaining_tests, remaining_suites)
        for i in range(remaining_suites):
            count = base + (1 if i < extra else 0)
            self.write_suite(f"ArchiveSuite{i}", [f"test{j}" for j in range(count)])

        archived = self.check_report("PASS", "--profile", "pass34")
        self.assertEqual(archived["junit"]["tests"], 403)
        self.assertEqual(archived["junit"]["suites"], 62)
        self.assertEqual(len(archived["junit"]["required_methods"]), 56)
        current = self.check_report("FAIL")
        self.assertIn("once, found 0", current["reason"])

    def test_new_cases_are_required_even_when_counts_match(self):
        for cls, name in [
            (RETRY, "iconRowExposesSwitchStateAndAnnouncesPinFeedback"),
            ("com.srm.manager.ui.BackupScreenTest", "managerRecoveryNoticesMatchBackupScreen"),
            ("com.srm.manager.data.BackupRecoveryTest", "silentDeleteFailureCannotCommitOrReplaceTheRecoverySnapshot"),
            ("com.srm.manager.data.BackupStorageTest", "corruptJournalSurvivesRecoveryAndNewImport"),
            ("com.ghostlock.app.ui.ManagerLockGateTest", "relockElapsedBoundariesMatchSupportedChoices"),
            ("com.ghostlock.app.ui.ManagerLockGateLifecycleTest", "rotationRequiresAuthenticationAgainAndKeepsProtectedContentAbsent"),
            ("com.srm.manager.ui.AuditExportTest", "textAndJsonSaveAndShareMatchFilteredEvents"),
            ("com.srm.manager.data.ModuleUpdateTest", "checkResultDistinguishesUpToDateMalformedTransportAndMetadata"),
            ("com.srm.manager.data.ModuleUpdateTest", "interruptedOrCancelledDownloadRemovesPartialFile"),
            ("com.srm.manager.data.PackageReviewTest", "misleadingVersionNamesNeverTurnEqualOrOlderArchivesIntoUpgrades"),
            ("com.srm.manager.data.RiskFeedbackTest", "classifiesBlockedExpiredFailedAndCompleteOutcomes"),
            ("com.ghostlock.app.ui.LauncherNavigationTest", "staticShortcutActionsMatchUpstreamAndSelectOnlyPages"),
            ("com.srm.manager.ui.DynamicShortcutPlanTest", "launcherCapacityReservesStaticShortcutsAndRetiresStaleManagedEntries"),
            ("com.srm.manager.data.RiskPromptTrackerTest", "confirmationBoundaryAccepts4999AndClosesWindowAt5000And5001"),
            ("com.srm.manager.data.RiskPromptTrackerTest", "renderGraceSimulationCapsExtensionAndNeverAppliesWithoutFrame"),
            ("com.srm.manager.ui.RiskStatusPromptComposeTest", "firstFrameAt1200ShowsAtMost3800ThenClosedWindowAndFinalExpiry"),
            ("com.srm.manager.ui.RiskStatusPromptComposeTest", "blockedItemShowsItemAndReasonWithoutConfirmationControl"),
            ("com.srm.manager.ui.RiskPromptLifecycleTest", "backgroundingStopsReadsAndUpdatesThenReturnUsesOriginalDeadlineWithoutReplay"),
            ("com.srm.manager.ui.RiskPromptLifecycleTest", "rotationRecreationAndProcessRestartKeepOriginalDeadlineWithoutReplay"),
            ("com.srm.manager.ui.ModuleUpdateReviewTest", "doubleTapConfirmHandsOffOnceAndCleansArchive"),
            ("com.srm.manager.ui.ModuleUpdateReviewTest", "cancelledDownloadLeavesNoReviewHandoffOrTemporaryArchive"),
            ("com.srm.manager.ui.DynamicShortcutServiceTest", "unavailableLauncherServiceIsANoOpAndDoesNotRetireEntries"),
            ("com.ghostlock.app.ui.MainActivityLauncherTest", "allThreeStaticDestinationsUnlockToExactPageWithNoProtectedContentBeforeUnlock"),
            ("com.srm.manager.data.PermissionTemplateBackupTest", "templateRejectsDenyCombinedWithAnyAllowMode"),
            ("com.srm.manager.data.PermissionTemplateBackupTest", "backupPreviewOmitsSectionsThatAreNeverRestored"),
            ("com.srm.manager.data.ModuleUpdateTest", "downloadReportsByteProgressForKnownAndUnknownSizes"),
            ("com.srm.manager.data.RepositoryInstallTest", "downloadReportsIndeterminateProgressWhenSizeIsUnknown"),
            ("com.srm.manager.ui.ManagerPresentationTest", "lifecycleFilterSeparatesStatesAndCombinesWithSearch"),
            ("com.srm.manager.ui.WebUiHistoryTest", "backStepsThroughVisitedPagesThenClosesAtRoot"),
            ("com.srm.manager.ui.WebUiHistoryTest", "duplicateReloadAndBranchingKeepBrowserHistorySemantics"),
            ("com.srm.manager.ui.ManagerRecoveryProviderUiTest", "providerStatusShowsDisconnectedStaleAndUnavailableValuesFromFakeSnapshots"),
            ("com.srm.manager.data.WebUiDownloadTest", "policyAcceptsOnlyTrustedLocalOrigin"),
            ("com.srm.manager.data.WebUiDownloadTest", "validateFilenameRejectsEmptyLongUnsafeAndReservedNames"),
            ("com.srm.manager.ui.WebUiDownloadDialogTest", "confirmationValidatesNameBeforeAndroidPicker"),
            ("com.srm.manager.ui.ModuleViewStoreTest", "statusFilterPersistsInPrivateModuleViewPreferences"),
            ("com.srm.manager.data.FeatureAvailabilityTest", "classifiesSupportedAndUnsupportedCapabilitiesExplicitly"),
            ("com.srm.manager.ui.LocalizationTest", "restartTerminologyDoesNotSaySoftRestartOrKernelSuNext"),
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
                "AuditExportTest", "ModuleUpdateTest", "PackageReviewTest",
                "RiskFeedbackTest", "LauncherNavigationTest", "DynamicShortcutPlanTest",
                "RiskPromptTrackerTest", "RiskStatusPromptComposeTest", "RiskPromptLifecycleTest",
                "ModuleUpdateReviewTest", "DynamicShortcutServiceTest", "MainActivityLauncherTest",
                "PermissionTemplateBackupTest", "RepositoryInstallTest", "ManagerPresentationTest",
                "WebUiHistoryTest", "ManagerRecoveryProviderUiTest",
                "WebUiDownloadTest", "WebUiDownloadDialogTest", "ModuleViewStoreTest",
                "FeatureAvailabilityTest", "LocalizationTest",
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
        self.check_report("FAIL", "--min-suites", "82")
        self.check_report("FAIL", "--min-tests", "539")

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
