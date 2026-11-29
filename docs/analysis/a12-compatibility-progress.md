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
