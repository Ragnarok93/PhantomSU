# Pass 51 — userspace `su` options, root profiles and caller mount namespace

Status: implemented (2026-12-30). Backend and Manager changes are present; host
C tests pass; isolated device verification with the rebuilt `su`, `srmd`,
`libjailbreak.so` and `libexecshim*.so` passed. Manager UI is host-tested only
(no APK was built or installed). Kernel-enforced per-app profiles remain
unsupported and are listed separately in feature availability. Production
build 74, policy and device settings were not changed.

## Motivation

Pass 50 measured the remaining gaps between PhantomSU and KernelSU-Next
Jailbreak Mode:

1. `su` ignored per-invocation options (`user`, `-g`, `-G`, `-Z`, `-M`, `-l`,
   `-p`, `--ksu-no-new-privs`, `-s` long forms).
2. Policy had allow/deny rules only; per-app root profiles (UID, GID, groups,
   capabilities, SELinux domain, mount namespace mode, no-new-privs flag) were
   absent.
3. A root shell ran in the delegated root-service mount namespace, so Termux
   `su` could not see the module overlay in `/system`.
4. Root shell `PATH` did not include `/data/adb/ksu/bin`; `.ksurc` was not
   exported through `ENV`.

The privileged GhostLock path is unchanged. Profiles are enforced in userspace
by the existing `su_exec` helper inside the trusted root executor; no new
privilege, kernel hook, production app install, or signing change is added.

## Behaviour

- New text store `<db>/profiles.conf` (0600, daemon-owned, atomic replace):
  - `default` root profile and optional per-package profiles.
  - No file means built-in KernelSU-Next default: UID 0, GID 0, groups `{0}`,
    full kernel capabilities, SELinux `u:r:su:s0`, inherited mount namespace,
    flags 0.
  - Canonical one-line record: `profile <key> uid=..;gid=..;groups=..;caps=..;ctx=..;ns=..;flags=..`.
  - Validation mirrors the kept App Profile contract: UID/GID/groups bounded,
    <=32 groups, capability bits <= kernel `cap_last_cap`, SELinux context has
    3-4 safe components, namespace in inherit/global/individual, only known
    flag bit 0 (`NO_NEW_PRIVS`).
- `su` edits the app-facing client `/system/bin/su`:
  - Existing flags `-c`, `-s`, `-v` and compatibility aliases remain.
  - Add `user` operand (name or numeric UID via `getpwnam`), `-g/--group`,
    `-G/--supp-group`, `-Z/--context`, `-M/-mm/--mount-master`,
    `-l/--login`, `-` login operand, `-p/--preserve-environment`,
    `--ksu-no-new-privs`, `-W/--no-wrapper`, long option aliases.
  - Options ride in a versioned payload inside the existing base64 `shell`
    request; legacy clients without the payload still work with defaults.
  - Option precedence matches KernelSU-Next: profile first, then explicit
    identity (user operand, `-g`, `-G`), `-Z`, `-M`, no-new-privs. If an
    identity option is present, GID defaults to `-g`, else first `-G`, else the
    target UID, and supplementary groups are exactly the `-G` list.
- Daemon (`srmd`):
  - On every shell session it resolves the profile for the session package
    (falling back to `default`/built-in) plus the `su` options and passes a
    trusted execution description to the helper wrapper.
  - New daemon operations `profile-list`, `profile-get`, `profile-set`,
    `profile-reset`; mutations require the token/administrative path or the
    manager consent path (`app_peer && !consent_ui` denied). Profile store
    parse errors fail closed for `su`; no silent fallback to root defaults.
- Helper (`libjailbreak.so`, loaded into `/system/bin/true` by the root client):
  - New payload path (old internal `su_exec` calls keep their old path):
    1. resolves caller cwd and mount-namespace fd;
    2. switches mount namespace: `inherit` = caller process namespace (if
       caller pid is known), `global` = `/proc/1/ns/mnt`, `individual` =
       caller namespace + `unshare(CLONE_NEWNS)` + private `/`;
    3. applies `setcon` target domain (default su, adbd fallback only for the
       default su target);
    4. applies groups, GID, UID, capabilities (`PR_SET_KEEPCAPS` for non-zero
       UID; effective/permitted/bounding/effective caps, inheritable/ambient
       equal to profile caps for non-zero UID; clears ambient for UID 0);
    5. environment: before identity, context or namespace switches the helper
       reads the caller's `/proc/<caller_pid>/environ` and imports the caller
       variables, except `JB_*` and `SRM_EXECSHIM*`; it clears the helper's own
       environment first. Unless `-p`, it then sets
       `HOME`/`USER`/`LOGNAME`/`SHELL` from `getpwuid` when a passwd entry
       exists (the target's `/system/etc/passwd` is empty, matching
       KernelSU-Next's conditional update); it always appends
       `/data/adb/ksu/bin` to `PATH`, sets `ENV=/data/adb/ksu/.ksurc` only when
       that file exists and `ENV` is unset (on the S20+ it is absent, so `ENV`
       stays unset), sets `KSU_NO_NEW_PRIVS=1` and `PR_SET_NO_NEW_PRIVS` when
       the flag is set, and uses umask 022;
    6. `exec`s the chosen shell (`-c` command or interactive), with argv[0] `-`
       for login shells and the daemon wrapper's `exec -a -`; `-s` uses the
       chosen shell.
  - The helper exports `JB_EXEC_KEEP_NS=1` for the profile shell so the
    `libexecshim` constructor does not unshare a copy: the shell stays in the
    exact caller, global (`/proc/1/ns/mnt`) or individual namespace selected by
    the profile. `libexecshim` still unshares privately before any DEFEX
    trampoline bind mount.
  - `--ksu-no-new-privs` also makes the `su` client refuse re-escalation when
    the inherited `KSU_NO_NEW_PRIVS=1` marker is present, matching the KernelSU
    task-flag effect for children.
  - Limitation: the foreign-ELF trampoline in `libexecshim` bind-mounts over
    `/system/bin/logcat`, so a profile with too few capabilities (for example
    `caps=ff`, without `CAP_SYS_ADMIN`) can start a shell and built-ins but can
    be killed when exec'ing a foreign ELF. Full-capability profiles work. This
    is a consequence of the mount-based DEFEX workaround, not a kernel hook.
- Manager (Kotlin/Compose):
  - New `RootProfile` model and parser for the one-line profile list.
  - Superuser page gets a default root profile editor plus a per-authorized-app
    root profile editor (use default or custom fields: UID, GID, groups,
    capabilities, SELinux context, namespace, no-new-privs).
  - Repository/controller call `srm profile list/show/set/reset` through the
    existing gateway. Existing policy grants remain separate.
  - Feature availability/Diagnostics text is updated to say per-app profiles
    are enforced in userspace by `su`: `root_profiles` is supported; the
    existing `kernel_profiles` entry stays unsupported and points users to
    userspace root profiles.

## Files

- `srm/src/profile.c` (new), `srm/src/srm.h`, `srm/src/su.c`, `srm/src/srm.c`,
  `srm/src/proto.c`, `srm/src/srmd.c`, `srm/src/jailbreak_helper.c`,
  `srm/Makefile`.
- `srm/tests/test_srm.c`, `srm/tests/integration.sh`.
- `app/src/main/kotlin/com/srm/manager/data/{Models,SrmFormat,ManagerRepository,FeatureAvailability}.kt`,
  `ManagerController.kt`, `ManagerMessages.kt`, `ui/ManagerApp.kt`,
  `res/values*/strings*.xml`, related host tests.
- `srm/prebuilt/android/` rebuilt binaries + `SHA256SUMS` after verification.
- `docs/PARITY_MATRIX.md` (new pass section).

## Verification

- Host WSL: `make -C srm test-c` passed (including `test_srm` and
  `integration.sh`); Android NDK build (`make android NDK_ROOT=...`) checked
  against the final prebuilt set.
- Device: isolated daemon under `/data/local/tmp/psu51` with its own DB and
  temporary `--root-exec` proof; rebuilt `su`/`srmd`/`libjailbreak.so` tested
  from Termux. Verified baseline caller mount namespace and overlay, PATH,
  HOME/USER/LOGNAME/SHELL, groups/caps/context, umask, `-M`/`-mm` global
  namespace, `-p`, login `$0=-`, `-s` shell selection, `-Z` contexts including
  denial, `-g`/`-G` precedence, `--ksu-no-new-privs` including nested refusal,
  per-app global and individual profiles, default profile override/reset,
  profile precedence (per-app over default, explicit `-g 0` override),
  `profiles.conf` mode 0600, and foreign Termux ELF execution with full caps.
  The isolated tree was removed and its daemon stopped; production binaries,
  DB, app, settings, lock and Zygisk state were not changed.
  Evidence scripts: `build/app/reports/pass51/{probe.sh,run.sh,run2.sh,run3.sh}`.
- Manager: focused host tests (parser, feature availability, localization,
  repository/controller and permission-template backup) pass; no APK build,
  install or device UI check.

## Known limits

- `kernel_profiles` (kernel-enforced hooks) stays unsupported; userspace `su`
  profiles cover the `su` entry point.
- Reduced capability profiles can block the mount-based DEFEX trampoline for
  foreign ELF binaries (see above).
- Manager profile editor has not been viewed or clicked on a device.
