# PhantomSU Manager parity matrix

Reference: KernelSU-Next v3.4.2 Manager and supported Jailbreak Mode behavior.
Target: Galaxy S20+ `SM-G986U1`, Snapdragon 865, ARM64, Android 13,
kernel `4.19.113-27095354`, locked bootloader, temporary sessions.

Starting reviewed head: `62fd14fa73d61765e71a918d0c2e715407f67bb4`.
Implementation commits on `Release-Candidate`:
- `35311ec` — P0-A visual recovery: inset floating navigation, compact Home,
  internal device controls moved to Diagnostics.
- `7dfb03c` — P0-B reliability/claims and P1 bounded module upload: checked-in
  SRM `SHA256SUMS` verification, serialized harness deploy with `pfd/` rollback,
  distinct transport/service states, queued refresh error preservation,
  module disable/remove lifecycle test, 128 MiB streaming upload.
- `3d29933` — P1–P4: catalog metadata, ZIP validation and sequential queue,
  WebUI file chooser/insets/opt-in debug logging, compact app details, templates
  and backup core, diagnostics archive, audit filters/export, Manager lock,
  theme/language/banner settings, update checker, CI workflow.
- `63deaa5` — CI: install `libsepol-dev`, `pkg-config` and `zlib1g-dev` on the
  non-release Manager checks runner before host C tests.
- `ed6a627` — fix: include `<grp.h>` in `srm/src/srmd.c` so a clean Linux host
  build declares `setgroups`; the previous local binary had hidden the omission.
Ending commit: the documentation commit that updates this matrix after `ed6a627`
(see `git log`; reported in the delivery note).

Status meanings: **source** = code exists; **tested** = automated JVM/host test
passed; **device verified** = observed on the target device; **partial** = some
required behavior is still missing; **missing** = not implemented;
**unsupported** = accurately reported as unavailable; **excluded** = out of scope.

## P0-A — Manager UI recovery

| Item | Status | Evidence / gap |
| --- | --- | --- |
| Inset rounded floating navigation, compact selected treatment | source, tested (presentation) | `PhantomSuApp.kt`; earlier `6f81f74` shape restored, no wholesale revert. |
| Four top-level destinations, one scaffold/app bar | source, tested (presentation) | Home/Superuser/Modules/Settings; repository state saved with `SaveableStateProvider`. |
| Back/origin behavior from repositories, SU log, module detail/actions/WebUI | source | `origin` tracking and saveable pages; module overlays remain separate full-screen scaffolds. |
| Home hierarchy: session status, grant/module counts, compact device info | source, tested (presentation) | Home compaction in `ManagerApp.kt`; unavailable counts shown as `—`. |
| Capability-aware power menu on Home | source | `SoftReboot` menu explains session loss, hides unsupported actions, prevents duplicate taps, records emulated restart unavailable. Device/UI rendering not verified. |
| Internal details in Diagnostics | source | SELinux/Jailbreak controls moved to Diagnostics. |
| Visual comparisons at all viewport/theme/state combinations | missing (pending) | No Compose screenshot/rendered-preview harness exists in this environment; previews and device captures must be produced where rendering is available. Do not treat parser/build tests as visual proof. |

## P0-B — Reliability and compatibility

| Item | Status | Evidence / gap |
| --- | --- | --- |
| Checked-in `srm/prebuilt/android/SHA256SUMS` verified independently | source, tested (Gradle task + host) | `prepareSrmHarnessAssets` verifies each binary against committed checksums before staging; CI runs `sha256sum -c`. |
| Generated manifest separate from committed checksums; corrupt/missing rejected | tested | `HarnessDeployerTest` (hash mismatch exit 65, incomplete/missing inputs, staging failure cleanup). |
| Interrupted upgrades, preserved runtime data, serialized concurrent retries | tested | `HarnessDeployerTest` asserts `db/` and `pfd/` preservation and rollback; `ReliabilityStateTest` runs concurrent deploys and observes one staging/swap. Device upgrade not verified. |
| Repeated refresh / failure message preservation | source | `ManagerController` queues refresh while busy and surfaces service failure detail. Rotation/process recreation not device-tested. |
| Separate Shizuku unavailable, permission missing, verification failed, service offline, session inactive | source, tested | New `GatewayStatus`/`ServiceState` paths; `ReliabilityStateTest` and `ServiceStateTest`. |
| Ordinary navigation does not start new privileged work | source | Navigation only refreshes supported read/status paths; queued refresh no longer duplicates snapshot calls. Device trace pending. |
| Accurate SU compatibility claims (README, Settings, app picker) | source | Text narrowed to the single proven test app; not a universal claim. |
| Disable vs uninstall lifecycle and preserved data | tested (host C) | `srm/tests/test_srm.c` lifecycle test: disable/enable/restore keep data and do not run `uninstall.sh`; immediate removal runs it. Device shipped binary not re-tested. |
| Userspace reboot vs emulated soft restart | source, unsupported (emulated) | Affected permission not declared; only supported operations shown; no full reboot substitute. Device check pending. |

## P1 — Module management

| Item | Status | Evidence / gap |
| --- | --- | --- |
| Read-only catalog, standard/non-free sources, custom HTTPS editor, filter, refresh, cache | source, tested | Existing `ModuleCatalogTest`; preserved. |
| Release metadata, validated homepage/donation/download links, stars, missing metadata | source, tested | `CatalogMetadataTest`; malformed/unsafe links omitted, missing metadata shown as absent, duplicate IDs deduplicated. |
| Sort preferences, changelog, version comparison | source, tested | `CatalogSort` persisted in `CatalogStore`; tests cover stars/version/name. |
| Update badges and update checks against installed modules | partial | Core version comparison exists; standalone catalog has no installed-version comparison/badge yet. |
| Cancellable downloads with progress, retry, integrity/origin checks, explicit package review and user-confirmed installer handoff | missing (partial source) | Download links open externally only; no in-app catalog downloader with progress/retry/integrity and review handoff. |
| Manager 16 MiB limit resolved / bounded memory up to native 128 MiB | source, tested | `ManagerRepository.installModuleZip` streams 384 KiB base64 chunks with 128 MiB limit matching `srmd.c`/`ksud.c`; `ModuleInstallStreamTest` covers empty, unknown length, exact boundary, one byte over, cancellation cleanup. `installModuleZip(ByteArray)` kept for compatibility. Device end-to-end not verified. |
| ZIP preflight: traversal, absolute/backslash paths, symlinks, duplicates, malformed, expansion bounds | source, tested | `ModuleZipValidator` spools at most 128 MiB to a temporary file, inspects central-directory metadata with Commons Compress `ZipFile` and bounds expanded size/ratio; `ModuleZipValidatorTest` covers valid, traversal, absolute, backslash, duplicate, raw Unix symlink, empty and non-ZIP inputs. |
| Multiple ZIP selection, sequential queue, per-item outcomes | source (partial) | `OpenMultipleDocuments` + sequential `installModules` with per-item summary; user-visible queue list/cancel control not yet implemented beyond operation cancellation on dispose. |
| Installed configuration intact after failed update | partial | Deferred to native installer behavior; no destructive pre-clean in Manager. Native failure recovery needs device validation. |
| Module size/pending changes/metamodule/conflict warnings | partial | Removed-pending and multiple-metamodule conflict warnings added; per-module size reporting and user-created shortcuts missing. Metamodule detail metadata exists. |
| WebUI presentation/insets/navigation/file chooser/downloads | source (partial) | File chooser wired via SAF; `enableInsets` routes to host safe-drawing padding; downloads explicitly rejected with user message; mixed content/file URL access disabled; trusted-origin checks preserved. Live streaming output and local file downloads remain unavailable through the existing bridge. |
| WebUI debug opt-in, off by default | source, tested (logic) | `AppearancePreferences.webUiDebugLogging` default false gates bridge logs; toggle in Diagnostics. Runtime rendering pending. |

## P2 — Application management and Manager access

| Item | Status | Evidence / gap |
| --- | --- | --- |
| Picker, durations, deny/revoke, search, system visibility, per-app controls | source | Existing flows preserved; picker note clarifies Android user 0 only. |
| Compact application detail with grant/expiry/overlay summary and last access | source | Details dialog in Superuser; last access reads the loaded bounded audit view only. |
| Persistent filters/app visibility | partial | Search is saveable; dedicated persistent filter preferences not added. |
| Permission profiles separate from kernel configuration | source, tested | `PermissionTemplate`/`PermissionTemplateCodec` versioned JSON validation, duplication, differences; `PermissionTemplateBackupTest`. |
| Template creation/edit/delete/import/export UI and reviewed synchronization | missing | Core codec exists; UI and synchronization flow not implemented. |
| User 0 vs work profile clarity | source | Superuser and picker state user 0 only; backend still cannot enforce other users/work profiles. |
| Biometric/device-credential Manager lock; immediate/1/5 min relock | source | `ManagerLockGate`, `ManagerLockPreferences`, Settings controls; whole PhantomSU surface gated, process recreation locks, background timeout. Device/credential runtime not verified; automated Robolectric UI test not added. |

## P3 — Recovery, audit and diagnostics

| Item | Status | Evidence / gap |
| --- | --- | --- |
| Versioned backups with identity/schema/integrity validation, no credentials/sessions | source, tested | `BackupCodec` + `BackupDocument`; tests cover roundtrip, tamper, wrong identity, secret-key rejection, selective restore, diff. |
| Backup export/import UI, preview, selective restore, interruption recovery | missing | Core only; UI/file picker/write flow not implemented. |
| Bounded audit history, existing filters/copy, event details | partial | Audit log now adds application/detail filter, time chips, export share, explicit "latest 200 lines" limitation; true paginated backend history and clearing/retention controls missing. |
| Redacted diagnostics archive and preview offline | source, tested | `DiagnosticsArchive` redacts packages/emails/tokens and includes offline service state; preview/share card in Diagnostics. Unit test passed; UI runtime pending. |
| Power menu completion | source | See P0-A; capability-only userspace reboot and unavailable emulated restart. |

## P4 — Manager experience

| Item | Status | Evidence / gap |
| --- | --- | --- |
| Settings hierarchy and component styling | source | Appearance, Language, Security, Root configuration, Modules, System, Compatibility groups. |
| Wallpaper colors, AMOLED, system/light/dark choices | source | `AppearancePreferences.themeMode`; theme mode wired in `PhantomSuTheme`. Visual verification pending. |
| Navigation/banner preferences | partial | Service status banner toggle added; navigation remains the restored floating style (no alternate style switch). |
| Language selection, plurals, localized times | partial | Language pref applies Android 13 `LocaleManager`; `pending_requests` plurals added in en/zh; existing audit uses local date formatting; other Manager strings remain English-only. |
| Manager update checks, notes, progress, cancellation, installer handoff | partial | `UpdateChecker` core + tests (offline/missing/version compare/signer precheck) and About UI with Cancel/Open release page; no in-app APK download or installer handoff. |
| Developer diagnostics grouping | source | Developer diagnostics card with WebUI debug toggle; device controls separated in Diagnostics; repository/catalog errors remain visible where relevant. |
| WebUI debug opt-in disabled by default | source | See P1. |
| Re-run P0 visual comparison | missing (pending) | Same environment limitation: no rendered preview/screenshot harness. |

## Verification summary

- Host C/integration tests: clean rebuild and `make -C srm test-c` passed at `ed6a627` (`test_srm`: 161 checks, `test_ksud`: 67, `test_selinux_stage`: 100, `test_bpf_diag`: 29, `test_zygisk`: 124, 0 failures, `integration ok`).
- JVM/Robolectric unit tests: `:app:testDebugUnitTest` passed at `3d29933` with 214 tests, 0 failures, 0 errors, 0 skipped (1m41s). This includes the new `CatalogMetadataTest`, `ModuleZipValidatorTest`, `PermissionTemplateBackupTest`, `ReliabilityStateTest`, `ModuleInstallStreamTest`, `HarnessDeployerTest`, `ServiceStateTest`, `UpdateCheckerTest`, `DiagnosticsArchiveTest` and existing suites.
- CI: non-release `.github/workflows/manager-checks.yml` passed for `Release-Candidate` at
  `ed6a627` in run [50582904495](https://github.com/Ragnarok93/PhantomSU/actions/runs/50582904495)
  (checksums, `make -C srm test-c`, `:app:testDebugUnitTest`; no signing credentials).
  Two earlier runs of the new workflow failed and were fixed without weakening checks:
  missing host C test dependencies (`libsepol-dev`, `pkg-config`, `zlib1g-dev`) and the
  missing `<grp.h>` include in `srmd.c`. Existing release workflow remains restricted to
  `main`/PRs to `main`.
- No device-side privileged operation, install, reboot or provider test was run for this batch.
- Release-variant assembly/lint/Compose screenshot checks were not run in this environment; see
  remaining prerequisites.

## Remaining device checks / missing prerequisites

1. **Visual capture harness** — no rendered Compose preview or emulator/device screenshot
   pipeline is available here; P0-A/P4 comparisons remain pending until screenshots can be produced.
2. **Device verification** — floating nav on gesture/landscape/large text, power-menu
   availability, Manager lock prompts, WebUI file chooser/insets, multi-package queue, and
   catalog links need checks on `SM-G986U1`.
3. **Shipped SRM replacement** — disable/remove lifecycle is host-tested only; verify the
   packaged ARM64 `srm` matches behavior before claiming device behavior.
4. **Native/device ZIP behavior** — 128 MiB boundary and failed-update configuration preservation
   need device validation with inert archives.
5. **Missing UI/product pieces** — catalog downloader/review handoff and update badges,
   template management UI, backup import/export/selective UI, paginated/clearable audit backend,
   full localization, and installer handoff for Manager updates.
6. **Release checks** — release signing, release-variant assembly/signing compatibility and
   lint were not run locally; production signing must stay on `main`.
7. **Release CI** — the non-release Manager checks pass, but no release build/signing run was triggered for this branch (production signing stays restricted to `main`).

## Out of scope / excluded

- Zygisk implementation and provider behavior (existing controls, per-app settings and
  interfaces preserved; no parser/device compatibility inferred from unit tests).
- Exploit, privilege acquisition, injection, concealment, kernel/firmware mechanisms and any new
  privileged command surface.
