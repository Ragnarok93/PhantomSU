# Recovery and removal

## Eleventh-pass note (2026-12-21)

Backup/restore tests now add interruption/failed clear/retry and corrupt journal
coverage; total host tests are 323 in 52 suites. Backups still exclude active
grants, tokens, sessions, credentials and executable module inventory. The
provider metadata recovery gap and failed provider rollback remain open and
unverified. The eleventh-pass candidate (`394d4938...`, debug-signed) was not
installed, so no recovery procedure was run on a device. See
`rootmgr/evidence/phantom/psu-rc-2026-12-21/FINDINGS-pass11.md`.

This procedure covers Manager-owned data and settings. Privileged session,
module and kernel-profile behavior is separate; do not attempt new privileged
operations as part of a Manager recovery step.

## What data exists and where

| Data | Owner | Backup/restore behavior |
| --- | --- | --- |
| Appearance (`phantomsu_appearance`) | Manager SharedPreferences | Included in settings backup |
| Manager settings (`phantomsu_manager_settings`) | Manager SharedPreferences | Included in settings backup |
| Onboarding flag (`phantomsu_onboarding`) | Manager SharedPreferences | Local only; not restored |
| Update-check state and preferences (`phantomsu_update`) | Manager SharedPreferences | Local only; opt-in launch check, prerelease channel and last success/attempt timestamps are not restored |
| Downloaded update APK (app cache `updates/`) | Manager app cache | Temporary; removed on failure/cancel and before each new check |
| Backup recovery journal (`files/phantomsu-backup-journal.json`) | Manager app files | Local only; written atomically before a restore and removed after it completes or rolls back |
| Repository sources and catalog cache | `CatalogueStore`, `module_catalog` prefs and app cache | Sources included; cache is re-downloaded |
| Local permission templates (`phantomsu_templates`) | Manager SharedPreferences | Included in settings backup; optional remote-refresh copies keep provenance and cache in `phantomsu_template_cache`; not applied automatically |
| Manager lock preference (`phantomsu_lock`, existing store) | Manager SharedPreferences | Local only; not in settings backup |
| Audit log (`audit.log`) | Root service data | Not managed by settings backup; not cleared by the Manager |
| Authorization grants, live sessions, module inventory | Root service | Never exported or restored by settings backup |
| Credentials/tokens/signing keys | Not stored by Manager backup | Must never be placed in backups or diagnostics |

## Corrupt or interrupted Manager data

1. **SharedPreferences corruption.** Android stores each preference file as XML.
   If a Manager preference file is unreadable, the app falls back to defaults for
   that feature or reports the failure. To reset only Manager settings without
   touching grants or modules, use **Settings → Backup and restore** to import a
   known-good settings backup, or clear a specific preference file through a
   controlled adb command only if you are the device owner and understand the
   effect. Uninstalling clears all app data; see below.
2. **Interrupted backup import.** If import is cancelled or fails validation,
   no settings are changed. If a section write fails, already-applied sections
   are rolled back to the captured previous values. Before any section is
   written, a durable recovery journal with the complete previous snapshot is
   written atomically. If the process is killed during an import, the next
   Manager or Backup screen launch restores the complete previous snapshot and
   clears the journal. A corrupt journal is reported and settings are left
   unchanged; if recovery itself fails, the journal is kept for retry.
3. **Invalid or tampered backup.** The app rejects the file on schema, identity,
   size, integrity or secret-key validation. No settings are changed. Export a
   fresh backup and try again.
4. **Insufficient storage or failed export.** The export reports a failure and
   does not claim success. Free storage or choose another document location.
5. **Interrupted repository cache write.** Catalog writes use `AtomicFile`; an
   interrupted write keeps the previous cached index. A malformed remote
   response never replaces the last known-good cache.
6. **Interrupted SRM harness upgrade.** `HarnessDeployer` stages a new directory,
   preserves `db/` and `pfd/`, and swaps with rollback. If deployment fails,
   restart the app and retry from a clean Shizuku connection. Do not delete
   `/data/local/tmp/srm` while a root session is active.
7. **Failed app upgrade.** If an install fails because the signing certificate
   differs, do not uninstall blindly; export settings first if the old app still
   launches. A different signing key cannot update an existing installation.
   If an in-app update download fails or is cancelled, the partial APK is deleted;
   a verified APK stays in the app cache until it is installed, deleted from the
   About screen, or replaced by the next update check. If the downloaded file
   cannot be verified, the Manager deletes it and offers the release page only.
   Update selection accepts only the canonical `PhantomSU-arm64-v8a-release.apk`
   with a SHA-256 digest, and gates on package, version code and signing
   certificate before the installer opens. Live production upgrade remains
   unverified until a published, release-signed asset exists.
8. **Provider metadata loss is not autonomously recovered.** If Zygisk Next
   metadata is lost after a manual module install, restore the original
   `module.prop` from the bundled ZIP and recreate `module.prop.orig` before
   `zygisk stop` / `zygisk start`. Autonomous provider metadata recovery and
   failed-provider-update rollback remain a release blocker. Do not edit live
   grant or provider state during a Manager settings recovery.

## Restore a settings backup

1. Open **Settings → Backup and restore**.
2. Tap **Import settings** and select a PhantomSU settings backup JSON file.
3. Review the creation time, schema, integrity status, differences and selected
   sections. Authorization records, sessions and module inventory are never
   restored.
4. Tap **Restore selected**. If appearance was restored, the activity recreates
   to apply the theme and system bar colors.
5. If the result says a write failed, no section remains changed. Check storage
   and permissions, then retry.

## Remove PhantomSU from the device

Uninstalling the Manager removes the app, its settings, cached repositories,
local templates and app-specific files. It does **not** by itself remove root
service data or modules under the service data directory, nor does it remove
the staged GhostLock chain at `/data/local/tmp/gl`.

Recommended order when removal is intended and you have authorization:

1. Export any settings backup you want to keep. The backup excludes privileged
   data.
2. Revoke active grants and close the root session in the Manager if you are
   authorized to do so. Do not start another session during removal.
3. Stop Shizuku access for PhantomSU, or stop Shizuku, if no longer needed.
4. Uninstall the app (`adb uninstall com.phantomsu.app` or Android Settings).
5. If you must remove remaining service/module data or staged chain files, do it
   deliberately as the device owner. Those paths are outside the Manager's
   settings recovery and can affect other features; the Manager never deletes
   them automatically during a settings reset.
6. Reboot if you need to clear temporary session state. A reboot ends temporary
   root sessions.

## Diagnostics

**Settings → Diagnostics and audit log** includes a redacted diagnostics
preview that works while the root service is offline. It can be saved through
the system document picker or shared. It excludes credentials and redacts
packages, emails, long tokens, bearer values and secret assignments. Review the
preview before sharing.
