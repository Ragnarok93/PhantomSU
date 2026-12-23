# Security policy and model

## Diagnostics and device privacy

Manager diagnostics omit recent audit entries by default. With entries available, the user may opt in for one preview. That selection resets after preview and when the list becomes empty. The separate Audit export has its own controls. Review every preview for personal data before saving or sharing, including device details and error text. Filtering known formats cannot guarantee anonymity.

Host checks exercise lock timing, prompt ownership, rotation and window privacy flags. Physical authentication, lock-screen accessibility and the actual Recent Apps preview remain unverified. See [the device checklist](docs/DEVICE_VALIDATION_CHECKLIST.md) and [pass 31](rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass31.md).

## Earlier consent changes (pass 11, 2026-12-21)

Consent decisions now commit the journal synchronously before dispatch; a failed
record blocks the backend call. Shortcut launches have no privileged effect and
pinned-shortcut results return through a non-exported receiver. Local and
catalog packages go through a shared review with explicit confirm. The
`c5228023...` candidate is debug-signed and stays internal; production signing
and certificate continuity remain required before distribution. The historical
03:14:52Z Termux grant stays unresolved and separate from revoke; a new operation
ID cannot identify the old actor. See
`rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass11.md`.

## Scope

PhantomSU is research software for a narrowly validated stock-kernel device.
This document covers the Android Manager and defensive release practices. It
does not describe or authorize exploit, privilege-acquisition, injection,
concealment or security-bypass mechanisms.

## Reporting

Report a security issue privately to the repository owner through GitHub's
private vulnerability reporting channel if enabled, or by direct contact with
the maintainer. Do not include signing keys, keystore passwords, session tokens,
Shizuku tokens, device serial numbers or unredacted personal data in an issue.
Include the app version/build identity, Android version, device model, kernel
release and reproduction steps with sensitive values removed.

## Signing and release integrity

- Production release builds require a release keystore and all four signing
  values. A missing key does not silently fall back to debug signing.
- The temporary CI test-build path requires the explicit Gradle property
  `-PallowDebugSignedRelease=true` and warns that the artifact is not a
  production release.
- Signing material belongs only in GitHub Actions secrets or a private local
  `local.properties`. It must not enter version control, logs, backups,
  diagnostics or chat.
- `RELEASE_CERT_SHA256` and `apksigner` checks protect signing-certificate
  continuity. Keep the original keystore backed up privately.
- Debug builds always use the debug key so they cannot replace a production
  installation. A debug-signed optimized smoke APK is test-only; its signer is
  not the release signer and cannot update a production installation.
- Production release assets use the canonical name
  `PhantomSU-arm64-v8a-release.apk`. Actions test artifacts use a distinct
  `PhantomSU-test-...` or `PhantomSU-nonrelease-smoke-...` name and are never
  eligible for in-app update selection.
- Update selection requires exactly one eligible canonical asset with a valid
  SHA-256 digest, checks package, version code and signing certificate before
  installer handoff, and rejects missing digests, wrong ABI/test/debug assets,
  ambiguous assets, equal/lower version codes and signer mismatches. HTTP 404
  is not treated as proof that no release exists.

## Manager protection

- The optional Manager lock uses the device credential/biometric prompt with
  credential fallback.
- Relock preferences are immediate, one minute and five minutes; the lock resets
  on process recreation.
- `FLAG_SECURE` protects the app while the lock is enabled from Recent Apps
  previews and screenshots; existing flags are preserved when the lock is turned
  off.
- An in-progress prompt is cancelled when the app stops or the composable is
  disposed.
- Runtime testing requires a device with a secure screen lock. Do not claim the
  lock is verified on devices without one.

## Consent and audit integrity

- Every action that changes another app's authorization policy or approves a
  pending request goes through one explicit review dialog showing the exact
  package, UID, user 0 scope, shared-UID disclosure, action and duration.
- The Manager revalidates package, UID, user, actor, session, pending request
  and existing-rule guards at confirmation. Stale UI expires after 120 seconds,
  and a synchronous double-tap lock plus operation ID prevent duplicate writes
  after retries, rotation or restoration.
- Each confirmation records a local non-sensitive decision journal entry (action,
  scope, actor or unknown, session or unknown, outcome, timestamps and operation
  ID); session credentials and sensitive payloads are excluded. Audit display
  separates policy changes from system bookkeeping and labels unknown
  confirmation correlation instead of inferring it.
- The Manager's shared-UID warning discloses that packages sharing an Android
  UID share provider root checks; it does not claim package isolation. The
  historical 03:14:52Z Termux grant remains an unresolved incident; see
  `rootmgr/evidence/phantom/psu-rc-2026-12-21/INCIDENT-termux-grant-2026-12-21.md`.

## Data handling

- **Settings backup** supports appearance, Manager settings, repository source
  configuration and local permission templates only. It never exports or
  restores credentials, tokens, live sessions, authorization grants or module
  inventory. Files include schema identity and SHA-256 integrity checks, and the
  importer rejects tampered or unknown files. A durable recovery journal protects
  an interrupted restore; routine backups exclude live authorizations, and
  module/profile manifests remain review-only and non-executable.
- **Diagnostics** are redacted before preview/export. Redaction covers package
  names, email addresses, long hexadecimal tokens, bearer values and common
  secret assignments. Review the preview before sharing.
- **Audit logs** are copied as sensitive clipboard content where supported and
  can be saved as text or JSON through SAF. They are bounded to the recent view
  loaded from the service. The Manager keeps no local history and does not clear
  or rotate the device-maintained log.
- **External links** in repository details require explicit confirmation before
  opening another app or browser.
- **Update checks and downloads** use the pinned public HTTPS transport, validate
  the host (including each redirect), bound response and download sizes, and
  require a release SHA-256 digest before an APK is accepted. The downloaded APK
  must match the installed package name, have a higher versionCode and share a
  signing certificate with the installed Manager. Installation needs explicit
  confirmation and opens the Android package installer; the Manager never
  installs or downgrades silently. Temporary APK files are removed on failure or
  cancellation and cleared before the next check.
- **Repository downloads** require public HTTPS URLs, resolve and pin the
  validated address, validate archives locally before handoff and report
  failures without claiming success.

## Known security limitations

- Root access is powerful and temporary. Any granted app can act with elevated
  privileges during an active session; grant only trusted apps and revoke when
  done.
- Only Android user 0 is supported. Work profiles and secondary users are not
  isolated or enforced by this Manager.
- The root service and modules remain a separate privileged surface; uninstalling
  the Manager does not delete service data or the staged chain automatically.
- The current working tree is automatically tested but not device-verified for
  all new security-sensitive paths; see `KNOWN_ISSUES.md`.
- No independent audit has been performed.
