#!/usr/bin/env python3
"""Check Gradle's flat TEST-*.xml reports and Android lint XML.

Print a JSON summary and, if requested, write the same summary to --json-out.
A validation failure also produces JSON, with exit code 1.
"""
import argparse
from collections import Counter
import json
from pathlib import Path
import sys
import xml.etree.ElementTree as ET

PASS21_METHODS = {
    "hostRendersContent": "com.srm.manager.ui.HostSmokeComposeTest",
    "delayedCallbackArmsSecondRetry": "com.srm.manager.ui.ShortcutRetryComposeTest",
    "timeoutArmsSecondRetry": "com.srm.manager.ui.ShortcutRetryComposeTest",
    "lateCallbackForDismissedAttemptDoesNotAffectReopenedAttempt":
        "com.srm.manager.ui.ShortcutRetryComposeTest",
}


# Keep archive profiles reproducible without lowering the current gate.
PASS27_SUITES = {
    "com.srm.manager.data.BackupRecoveryTest": (
        "corruptJournalDoesNotDestroyNewerSettingsAndReportsManualGuidance",
        "corruptOrEmptyJournalIsReportedAndNotSilentlyIgnored",
        "failedWriteRollsBackEveryAttemptedSectionIncludingTheFailure",
        "interruptedRecoveryAndFailedRollbackKeepJournalUntilExplicitRetryCommits",
        "interruptionAfterEachSectionLeavesCompletePreviousSnapshotOnRestart",
        "journalRoundTripsAndDetectsCorruption",
        "rollbackExceptionKeepsOriginalAndRecoveryCanResumeAfterAnotherFailure",
        "selectiveRestoreCommitsOnlySelectedSectionAndDoesNotReplay",
        "silentDeleteFailureCannotCommitOrReplaceTheRecoverySnapshot",
        "unconfirmedJournalWriteStopsBeforeAnyPreferenceChange",
        "unreadableOrMalformedJournalBlocksImportBeforeAnyWrite",
    ),
    "com.srm.manager.data.BackupStorageTest": (
        "corruptJournalSurvivesRecoveryAndNewImport",
        "interruptedAppearanceRestoreBlocksReplacementAndRecoversOnlyOnce",
    ),
    "com.srm.manager.ui.BackupScreenTest": (
        "appearanceRestoreBumpsRevisionAndRefreshesHostTheme",
        "chineseRecoveryNoticeStringsAgree",
        "importCancellationLeavesSettingsUnchanged",
        "importWithUnreadableJournalFailsWithoutSuccessToast",
        "managerRecoveryNoticesMatchBackupScreen",
        "recoveredJournalRestoresOnceAndDoesNotReplayOnRestart",
        "recoveryOutcomeAndNoticeStringsAgree",
        "remountWithOpenPreviewDoesNotLaunchImportAgain",
        "selectiveAppearanceRestoreUpdatesAppearanceOnlyAndShowsToast",
        "slowImportShowsProgressAndBlocksCompetingActions",
        "slowRecoveryShowsProgressOffMainThreadAndBlocksActions",
        "unreadableJournalShowsErrorInSimplifiedChinese",
        "unreadableJournalShowsErrorWithoutToastOrSettingsChange",
    ),
    "com.srm.manager.ui.ShortcutRetryComposeTest": (
        "delayedCallbackArmsSecondRetry",
        "iconRowExposesSwitchStateAndAnnouncesPinFeedback",
        "lateCallbackForDismissedAttemptDoesNotAffectReopenedAttempt",
        "timeoutArmsSecondRetry",
    ),
    "com.srm.manager.ui.HostSmokeComposeTest": (
        "hostRendersContent",
    ),
}
PASS29_SUITES = {
    **PASS27_SUITES,
    "com.srm.manager.ui.BackupScreenLifecycleTest": (
        "activityRecreationDuringSlowWriteSettlesWithoutExtraDocumentRequestOrWrite",
        "exportResultAfterActivityRecreationQueuesBehindRecoveryAndWritesRecoveredSnapshotOnce",
    ),
    "com.srm.manager.ui.BackupScreenTest": (
        *PASS27_SUITES["com.srm.manager.ui.BackupScreenTest"],
        "emptyBackupAndStaleReviewAreUsableAtLargeFontInEnglish",
        "emptyBackupAndStaleReviewAreUsableAtLargeFontInSimplifiedChinese",
        "emptyDocumentDoesNotSelectAllSections",
        "exportCancellationWritesNothing",
        "exportWriteFailureNeverReportsSuccess",
        "staleAppearancePreviewPreservesNewerValueUntilReviewedAgain",
        "staleRepositoryPreviewKeepsNewerConfigAndReimportRestoresOnlySources",
        "unrelatedChangeDoesNotInvalidateSelectedSection",
    ),
}
PASS30_SUITES = {
    **PASS29_SUITES,
    "com.ghostlock.app.ui.ManagerLockGateTest": (
        "cancellationInvalidatesOwnershipBeforeCallbacksAndRetry",
        "removingGateRestoresWindowWithoutExposingContentWhileLocked",
        "removingGatePreservesExistingWindowPrivacy",
        "shortWindowKeepsUnlockReachableAndAnnouncesError",
        "shortChineseWindowKeepsUnlockReachableAndAnnouncesError",
    ),
}
PASS34_SUITES = {
    **PASS30_SUITES,
    "com.ghostlock.app.ui.ManagerLockGateTest": (
        *PASS30_SUITES["com.ghostlock.app.ui.ManagerLockGateTest"],
        "fiveMinuteRelockStaysUnlockedJustBeforeBoundaryAndLocksAtBoundary",
        "immediateRelockLocksOnStop",
        "largeFontLockedScreenInEnglishKeepsHeadingSingleActionAndLongErrorAccessible",
        "largeFontLockedScreenInSimplifiedChineseKeepsHeadingSingleActionAndLongErrorAccessible",
        "promptCancellationDoesNotDisturbRetryAndBusyFeedbackSettles",
        "relockElapsedBoundariesMatchSupportedChoices",
        "repeatedStopsKeepEarliestStopAndRelockAtTimeoutBoundary",
        "stopAtElapsedZeroStillCountsForRelock",
    ),
    "com.ghostlock.app.ui.ManagerLockGateLifecycleTest": (
        "activityRecreationDuringPendingPromptCancelsOldPromptAndLocksAgain",
        "rotationRequiresAuthenticationAgainAndKeepsProtectedContentAbsent",
    ),
}
# Pass 37 requires representative tests for audit export, module updates, risk feedback and
# launcher navigation in addition to the preserved 56-method pass-34 requirement set.
REQUIRED_SUITES = {
    **PASS34_SUITES,
    "com.srm.manager.ui.AuditExportTest": (
        "textAndJsonSaveAndShareMatchFilteredEvents",
    ),
    "com.srm.manager.data.ModuleUpdateTest": (
        "checkResultDistinguishesUpToDateMalformedTransportAndMetadata",
        "downloadReportsByteProgressForKnownAndUnknownSizes",
        "interruptedOrCancelledDownloadRemovesPartialFile",
    ),
    "com.srm.manager.data.PackageReviewTest": (
        "misleadingVersionNamesNeverTurnEqualOrOlderArchivesIntoUpgrades",
        "missingNumericCodesStayUnknownForRemoteUpdates",
        "remoteUpdateUsesOwnProvenanceAndBlocksIdOrCodeConflicts",
    ),
    "com.srm.manager.data.RiskFeedbackTest": (
        "classifiesBlockedExpiredFailedAndCompleteOutcomes",
        "parsesProtectionStatusAndNeverDefaultsToEnabledWhenUnknown",
        "singleUpdateHandoffConsumesOnlyOnceAcrossRepeatedTaps",
    ),
    "com.ghostlock.app.ui.LauncherNavigationTest": (
        "staticShortcutActionsMatchUpstreamAndSelectOnlyPages",
    ),
    "com.srm.manager.ui.DynamicShortcutPlanTest": (
        "launcherCapacityReservesStaticShortcutsAndRetiresStaleManagedEntries",
        "onlyEligibleEnabledModulesWithWebuiArePublished",
    ),
    # Pass 38 independent Manager tests: risk prompt state/UI/lifecycle, launcher delivery,
    # update review cleanup, shortcuts, recovery/provider UI and power-menu review.
    "com.srm.manager.data.RiskPromptTrackerTest": (
        "firstFrameAt1200ShowsAtMost3800RemainingAndClosesWindowAtDeadline",
        "eventAtOrAfterDeadlineClosesWindowAndOutcomeStaysUnknownUntilValidResult",
        "confirmedAt4900DeliveredAt5400PreservesOnTimeConfirmationAndRealCompletion",
        "confirmationBoundaryAccepts4999AndClosesWindowAt5000And5001",
        "twoQueuedItemsAndDelayedFirstEventNeverTransferResultReasonOrCountdown",
        "renderGraceSimulationCapsExtensionAndNeverAppliesWithoutFrame",
    ),
    "com.srm.manager.ui.RiskStatusPromptComposeTest": (
        "firstFrameAt1200ShowsAtMost3800ThenClosedWindowAndFinalExpiry",
        "eventAtOrAfterDeadlineShowsClosedWindowWithNoPromptOrRestartedTimer",
        "lateConfirmationAt4900DeliveredAt5400ShowsRecordedThenEstablishedCompletion",
        "twoQueuedItemsAndDelayedFirstEventShowOnlyActiveItemWithOwnReasonAndCountdown",
        "blockedItemShowsItemAndReasonWithoutConfirmationControl",
    ),
    "com.srm.manager.ui.RiskPromptLifecycleTest": (
        "backgroundingStopsReadsAndUpdatesThenReturnUsesOriginalDeadlineWithoutReplay",
        "rotationRecreationAndProcessRestartKeepOriginalDeadlineWithoutReplay",
    ),
    "com.srm.manager.ui.ModuleUpdateReviewTest": (
        "remoteReviewShowsOriginAndKnownUpgradeThenConfirmsOneHandoffAndCleansArchive",
        "doubleTapConfirmHandsOffOnceAndCleansArchive",
        "mismatchedAndOlderArchiveCodesAreBlockedWithZeroHandoffs",
        "cancelledDownloadLeavesNoReviewHandoffOrTemporaryArchive",
        "recreationBeforeConfirmDeletesPendingArchiveAndNeverReopensReview",
    ),
    "com.srm.manager.ui.DynamicShortcutServiceTest": (
        "unavailableLauncherServiceIsANoOpAndDoesNotRetireEntries",
        "capacityBelowAndAtThreeSlotsPublishesNothingAndPreservesUserPins",
    ),
    "com.ghostlock.app.ui.MainActivityLauncherTest": (
        "mergedManifestAndThreeStaticShortcutsTargetMainActivityWithExactPages",
        "allThreeStaticDestinationsUnlockToExactPageWithNoProtectedContentBeforeUnlock",
        "onNewIntentNavigatesOnceDuplicatesAreIdempotentAndBackReturnsHome",
    ),
    "com.srm.manager.data.PermissionTemplateBackupTest": (
        "backupPreviewOmitsSectionsThatAreNeverRestored",
        "templateRejectsDenyCombinedWithAnyAllowMode",
    ),
    "com.srm.manager.data.RepositoryInstallTest": (
        "downloadReportsIndeterminateProgressWhenSizeIsUnknown",
    ),
    "com.srm.manager.ui.ManagerPresentationTest": (
        "lifecycleFilterSeparatesStatesAndCombinesWithSearch",
    ),
    "com.srm.manager.ui.WebUiHistoryTest": (
        "backStepsThroughVisitedPagesThenClosesAtRoot",
        "duplicateReloadAndBranchingKeepBrowserHistorySemantics",
    ),
    "com.srm.manager.ui.ManagerRecoveryProviderUiTest": (
        "managerAppRecoversInterruptedJournalOnceAndKeepsPreviousSettings",
        "corruptJournalShowsAccurateEnglishErrorAtLargeFontWithoutAutoRetry",
        "providerStatusShowsDisconnectedStaleAndUnavailableValuesFromFakeSnapshots",
        "diagnosticsScreenShowsDisconnectedServiceAndStaleProviderWithFakeState",
    ),
    # Pass 49 independent Manager tests: WebUI download policy/dialog, persisted
    # module lifecycle filter, feature-availability classification and reload wording.
    "com.srm.manager.data.WebUiDownloadTest": (
        "policyAcceptsOnlyTrustedLocalOrigin",
        "validateFilenameRejectsEmptyLongUnsafeAndReservedNames",
        "transferCopiesAndReportsIndeterminateThenDeterminateProgress",
        "transferCleansTempWhenSavingIsCancelled",
    ),
    "com.srm.manager.ui.WebUiDownloadDialogTest": (
        "confirmationValidatesNameBeforeAndroidPicker",
        "progressDialogShowsIndeterminateThenDeterminateProgressAndCancels",
    ),
    "com.srm.manager.ui.ModuleViewStoreTest": (
        "statusFilterPersistsInPrivateModuleViewPreferences",
    ),
    "com.srm.manager.data.FeatureAvailabilityTest": (
        "classifiesSupportedAndUnsupportedCapabilitiesExplicitly",
    ),
    "com.srm.manager.ui.LocalizationTest": (
        "restartTerminologyDoesNotSaySoftRestartOrKernelSuNext",
    ),
}


def method_map(suites):
    result = {}
    for cls, methods in suites.items():
        for method in methods:
            if method in result:
                raise ValueError(f"Ambiguous required method: {method}")
            result[method] = cls
    return result


REQUIRED_METHODS = method_map(REQUIRED_SUITES)
PROFILES = {
    "current": (538, 81, REQUIRED_METHODS),
    "pass34": (403, 62, method_map(PASS34_SUITES)),
    "pass30": (393, 61, method_map(PASS30_SUITES)),
    "pass29": (388, 60, method_map(PASS29_SUITES)),
    "pass27": (378, 59, method_map(PASS27_SUITES)),
    "pass21": (356, 57, PASS21_METHODS),
}


def read_report(path, tag):
    try:
        root = ET.parse(path).getroot()
    except ET.ParseError as error:
        raise ValueError(f"Malformed XML in {path}: {error}") from error
    if root.tag != tag:
        raise ValueError(f"Expected <{tag}> in {path}, got <{root.tag}>")
    return root


def parse_junit(directory, min_tests, min_suites, required):
    files = sorted(directory.glob("TEST-*.xml"))
    if not files:
        raise ValueError(f"No TEST-*.xml files found in {directory}")

    seen = set()
    counts = Counter()
    methods = Counter()
    for path in files:
        root = read_report(path, "testsuite")
        suite = root.get("name", "").strip()
        if not suite or suite in seen:
            raise ValueError(f"Missing or duplicate suite name {suite!r} in {path}")
        seen.add(suite)
        cases = root.findall("testcase")
        for field in ("tests", "failures", "errors", "skipped"):
            value = root.get(field, "")
            if not value.isdecimal():
                raise ValueError(f"Missing or invalid {field}={value!r} in {path}")
            count = int(value)
            if field == "tests" and count != len(cases):
                raise ValueError(f"Declared {count} tests but found {len(cases)} in {path}")
            if field != "tests" and count:
                raise ValueError(f"{field}={count} in {path}")
            counts[field] += count
        for case in cases:
            cls = case.get("classname", "").strip()
            method = case.get("name", "").strip()
            if not cls or not method:
                raise ValueError(f"Missing testcase class or name in {path}")
            for status in ("failure", "error", "skipped"):
                if case.find(status) is not None:
                    raise ValueError(f"{status} for {cls}.{method} in {path}")
            if required.get(method) == cls and suite == cls:
                methods[method] += 1

    for method, cls in required.items():
        if methods[method] != 1:
            raise ValueError(f"Expected {cls}.{method} once, found {methods[method]}")
    if counts["tests"] < min_tests or len(seen) < min_suites:
        raise ValueError(f"Found {counts['tests']} tests in {len(seen)} suites, "
                         f"expected at least {min_tests} in {min_suites}")
    return {
        "files": len(files),
        "suites": len(seen),
        **counts,
        "required_methods": {m: methods[m] for m in required},
    }


def parse_lint(path):
    root = read_report(path, "issues")
    by_id = Counter()
    locations = Counter()
    levels = Counter()
    for issue in root:
        key = issue.get("id", "").strip()
        level = issue.get("severity", "").strip().lower()
        if issue.tag != "issue" or not key:
            raise ValueError(f"Malformed lint issue in {path}")
        if level in ("fatal", "error"):
            raise ValueError(f"Lint {level}: {key} in {path}")
        if level not in ("warning", "hint", "information", "informational"):
            raise ValueError(f"Unknown severity {level!r} for {key} in {path}")
        by_id[key] += 1
        levels[level] += 1
        location = issue.find("location")
        file = location.get("file") if location is not None else None
        line = location.get("line") if location is not None else None
        locations[key, file, line] += 1
    return {
        "total": sum(levels.values()),
        "errors": 0,
        "warnings": levels["warning"],
        "hints": levels["hint"],
        "by_id": dict(by_id),
    }, locations


def validate(args):
    tests, suites, methods = PROFILES[args.profile]
    if args.min_tests is None:
        args.min_tests = tests
    if args.min_suites is None:
        args.min_suites = suites
    if args.min_tests < 1 or args.min_suites < 1:
        raise ValueError("Test and suite minimums must be positive")
    junit = parse_junit(args.junit, args.min_tests, args.min_suites, methods)
    lint, locations = parse_lint(args.lint)
    result = {"status": "PASS", "junit": junit, "lint": lint}
    if args.baseline_lint:
        base, before = parse_lint(args.baseline_lint)

        def sort_key(item):
            return tuple(value or "" for value in item)

        result["lint_delta"] = {
            "warnings": lint["warnings"] - base["warnings"],
            "hints": lint["hints"] - base["hints"],
            "added_issue_ids": sorted(lint["by_id"].keys() - base["by_id"].keys()),
            "removed_issue_ids": sorted(base["by_id"].keys() - lint["by_id"].keys()),
            "added_locations": sorted(locations - before, key=sort_key),
            "removed_locations": sorted(before - locations, key=sort_key),
        }
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--junit", type=Path, required=True, help="Gradle test XML directory")
    parser.add_argument("--lint", type=Path, required=True, help="Android lint XML file")
    parser.add_argument("--profile", choices=tuple(PROFILES), default="current",
                        help="Use past profiles only for archived reports")
    parser.add_argument("--min-tests", type=int)
    parser.add_argument("--min-suites", type=int)
    parser.add_argument("--json-out", type=Path)
    parser.add_argument("--baseline-lint", type=Path, help="Baseline lint XML for delta")
    args = parser.parse_args()
    try:
        result = validate(args)
    except (ValueError, OSError, LookupError) as error:
        result = {"status": "FAIL", "reason": str(error)}

    text = json.dumps(result, indent=2)
    if args.json_out:
        try:
            args.json_out.parent.mkdir(parents=True, exist_ok=True)
            args.json_out.write_text(text + "\n", encoding="utf-8")
        except OSError as error:
            print(json.dumps({"status": "FAIL", "reason": str(error), "validation": result}))
            return 1
    print(text)
    return 0 if result["status"] == "PASS" else 1


if __name__ == "__main__":
    sys.exit(main())
