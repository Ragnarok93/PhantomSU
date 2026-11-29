# A12 compatibility integration — initial diagnostic pass

Baseline: `4300d2b404e0c0d855e1821bb298d0755a0fe0fa`. Reference: [A12 GhostLock v1.0.0](https://github.com/crastatelvin/a12-ghostlock/releases/tag/v1.0.0).

## Observations
- Existing Kotlin SRM manager includes session, policy, audit and package UI and tests.
- MainActivity constructs PendingGhostlockGateway, which deliberately reports unavailable.
- Native SRM daemon/client sources and tools/srm_gateway.sh were not found in the audited tree. Do not replace the placeholder with a simulated successful service.
- SrmFormat.parseSessionProbe previously treated live=1 alone as a live root-client report.

## Initial change
- Session-probe parsing now requires a positive representable PID and client UID 0 in addition to live=1. This is validation of a reported status, not independent proof of process identity or privilege.
- Added parser regression cases for missing, malformed, zero, negative and overflowing PIDs and non-root UID.
- Isolated Kotlin harness using the extracted parser and model: original failed on live=1, corrected parser passed 9 cases. Full Gradle/Android build and device verification were not run.

## Remaining gates
- [ ] Restore and inventory the missing SRM sources from the local checkout, including licensing and build dependencies.
- [ ] Verify clean CI APK build and installation.
- [ ] Distinguish unavailable, stale, invalid, refused and independently verified session reports; ensure failed probe commands cannot appear healthy.
- [ ] Audit authorization, revocation and module archive validation with unprivileged mock transports.
- [ ] Document actual capability limits, userspace package support versus native kernel module support, and remaining device acceptance evidence.

No exploit, privileged transport, or kernel payload changes are included in this pass.

## Diagnostic pass 2 — 2026-11-29
- Classify the session report as unavailable, invalid, inactive or reported live. A failed command cannot be treated as live, even if stdout contains a previously valid report.
- Clear the displayed PID when no valid live report exists; present explicit unknown/invalid status in Overview and Diagnostics, rather than asserting no session exists.
- Remove unverified backend architectural claims from diagnostic text.
- Isolated Kotlin harness with the prior parser and a reproduction of the previous status mapping: failed on nonzero exit with live-looking stdout; updated classifier passed 9/9 cases. Added matching JUnit cases and a mock repository regression; full Gradle tests, Compose compilation and device validation remain unrun.
- Missing native SRM sources and gateway remain a blocker. No changes to the privileged backend or exploit were made.
- Stale report detection and independent process identity validation remain open. No claim of device-wide root readiness is made.

## Diagnostic pass 3 — 2026-11-29
- A refresh exception previously escaped to the UI controller, which retained the last snapshot even when it showed a live session. The repository now replaces the failed refresh with an explicitly unavailable snapshot, clearing previously displayed session and module IDs. Coroutine cancellation is rethrown.
- Added repository regressions for successful refresh, failure after a live report, recovery, and cancellation. No changes to the gateway or native backend.
- Isolated host Kotlin harness (refresh wrapper with stub read boundary): baseline failed with “failed refresh did not return a replacement snapshot”; revised wrapper passed 3/3 scenarios. This is not a full repository test or APK build; the new Gradle tests remain unexecuted.
- Remote tree still lacks native SRM backend sources and the gateway script. Local checkout unavailable in this environment; source reconciliation and real-device tests remain blocked.
