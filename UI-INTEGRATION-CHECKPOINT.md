# Unified UI checkpoint

## Pass 20 note (2026-12-23)

- Compose UI tests remain reproducible on a clean copy: `HostSmokeComposeTest.hostRendersContent` and three `ShortcutRetryComposeTest` methods (delayed, timeout, late-callback-after-dismissal) pass under Robolectric API 33; 356 tests total, 0 failures.
- ui-test-manifest stays debug-scoped; ui-test-junit4 stays test-scoped; production session default intact; `shortcutPinRetryEligible` remains authoritative for label and retry.
- Chinese retry label present (`再次固定`); English `Pin again`. Late callback after dismissal is ignored (regression covered).
- Full Android device/emulator journey still blocked (no API 33 image/adb/device).

Base: 113f54703d7fcf27018cb0e648fe0d34c76d3b59. This is an uncompiled source-only UI refactor on a review branch.

- Four primary destinations: Home, Superuser, Modules, Settings. Diagnostics and About are Settings details.
- Host owns the Material 3 light/dark palette, navigation, insets and scrolling. Integrated manager renders feature content rather than a second Scaffold; standalone compatibility remains.
- Home shows device profile, root action and live service summary. Unsupported or disconnected state is not reported as an empty policy/audit list.
- Existing root, policy, session and module callbacks are unchanged. No new gateway, arming logic or payload changes.
- The advanced profile editor is still a legacy callback; its source and its caller are not present in this remote snapshot. Extract controls into the host settings screen when the complete source is available.
- The remote tree also lacks the activity, manifest, state/controller classes, settings.gradle, Gradle wrapper assets and profile-core. No Android build, UI test, red/green test cycle or device validation was possible. Do not merge or release until the full workspace builds and passes regression tests.

Validation needed: compile with complete workspace; test light/dark and large font; navigate all destinations and system back; verify profile editor callbacks; verify manager refresh/offline state and module action gating with existing mocks; ensure no extra root operation is triggered during navigation; check status/navigation bar colors at activity level.

## Pass 17 note (2026-12-22)

- Shortcut `Pin again` label and forced retry now share one derived eligibility function. Compose UI tests remain blocked by missing dependencies; the shared logic is unit-tested in `ManagerShortcutsTest`.
