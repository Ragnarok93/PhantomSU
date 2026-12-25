# Zygisk provider contract and SRM harness

PhantomSU does not contain a kernel or userspace injector for Zygisk. The
injector is a provider such as NyaZygisk or Zygisk Next. PhantomSU owns the
transaction, the compatibility surface and supervision; the Kotlin manager is
only a UI and controller for the daemon commands.

## Manager commands

| Command | Purpose |
| --- | --- |
| `srm zygisk status` | One normalized status line from `srmd` |
| `srm zygisk start` | Full provider start transaction with rollback |
| `srm zygisk stop` | Stop the provider and tear down the overlay |
| `srm zygisk umount <pkg> on\|off` | Per-app `Umount modules` policy |
| `srm zygisk umount` | List packages with unmount enabled |

Start and stop require the root executor (`srmd --root-exec ...`). Status works
without it. Mutating Zygisk commands are accepted from the manager package;
ordinary app peers are refused. The manager does not build provider probe shell
commands; `ManagerRepository.refresh()` calls `srm zygisk status` and decodes
the reply.

## Normalized status fields

The single-line reply contains:

`phase= state= provider= adapter= provider_name= provider_version= providers=
compatible= legacy= unsupported= conflict= disabled= selinux_effective=
selinux_mode= monitor_alive= daemon_alive= running= injected=
monitor_socket= monitor_status= zygote64_status= daemon64_status=
zygote32_status= daemon32_status= zygote32_injected=
zygote64_pid= zygote32_pid= init_tracer_pid= init_agent= root_implementation=
modules_count= modules_list= module_names= provider_bin= root_exec= probe_ok=
legacy_ids= unsupported_ids= umount= detail=`

Free-text fields are URL-encoded. `phase` is one of `unsupported`, `disabled`,
`conflict`, `legacy-only`, `needs-permissive`, `ready`, `starting`, `active`,
`degraded`, `stopping`. `state` is the uppercase supervisor state (`UNAVAILABLE`,
`READY`, `STARTING`, `ACTIVE`, `DEGRADED`, `STOPPING`).

`injected=1` and `phase=active` describe 64-bit injection only: they require
`monitor_alive=1`, `daemon_alive=1`, `zygote64_status=injected`, an alive
`zygote64_pid`, and `selinux_effective=permissive`. `zygote32_status` and
`daemon32_status` show the provider's 32-bit state, or `-` when absent.
`zygote32_injected=1` requires an alive monitor, `daemon32_status` running or
alive, `zygote32_status=injected`, an alive `zygote32_pid`, and
`selinux_effective=permissive`. A 64-bit-only provider reports
`zygote32_status=- daemon32_status=- zygote32_injected=0`, while `phase` stays
`active`. The NyaZygisk v2.7 build on the S20+ is 64-bit only (only
`zygisk-ptrace64` and `zygiskd64`, runtime `lib64/`), so 32-bit app processes
run without injection and get no module callbacks; the status line shows this
limit instead of changing `phase` to `degraded`.

## Provider adapter contract

Adapters live in `srm/src/zygisk.c` and describe:

- Provider id, display name, version and module directory.
- NyaZygisk (`adapter=nyazygisk`): `module.prop`, `late-load.sh`, and
  `bin/zygisk-ptrace64` (or `bin/zygiskd64` as a status fallback). Runtime
  data is under `/data/system_de/nyazygisk`.
- Zygisk Next (`adapter=zygisknext`): `module.prop`, `post-fs-data.sh`,
  `machikado` and `bin/zygiskd64` (or `bin/zygiskd`). Runtime data is under
  `/data/adb/zygisksu`.
- `SRM_ZYGISK_WORKDIR` overrides the runtime directory for tests.
- Status command: the provider status binary. NyaZygisk emits `key=value`;
  Zygisk Next emits `key:value` (`inject_state`, `zygote_state_N`,
  `modules64`/`modules32`). The parser normalizes both.
- Startup: NyaZygisk through the module `late-load` stage; Zygisk Next starts
  `bin/zygiskd daemon` from the module directory after activation, then does
  one Zygote soft restart so the new daemon injects freshly started Zygotes.
- Shutdown: NyaZygisk `ctl exit`; Zygisk Next `exit`, both with an exact-name
  kill fallback.
- Re-arm: NyaZygisk `post-mount`; Zygisk Next relies on its init patch and
  auto-injects respawned Zygotes.

Both adapters are implemented. An enabled provider without a matching adapter
is reported as unsupported instead of being guessed at. More than one
compatible enabled provider, or a disabled/pending-removal provider, blocks
start. Legacy `post-fs-data.sh`-only providers are rejected.

The trampoline shim rewrites `readlink` and `realpath` for `/proc/self/exe`
to the module binary path (`JB_EXEC_REAL`) with an inode guard. Zygisk Next
resolves its module directory through `realpath("/proc/self/exe")`; without
this rewrite it opened `/system/machikado`, failed, and marked itself
corrupted. Zygisk Next also ships `bin/zygiskd32` and `lib/` for 32-bit Zygote.
When the shim execs a 32-bit ELF, it switches the libexecshim entry in
`LD_PRELOAD` to the armv7 `libexecshim32.so` so the 32-bit loader does not
reject the 64-bit shim and `/proc/self/exe` still resolves to the real module
path.

Zygisk Next sends its payload fd from the shell domain to `init`. The stock
Samsung policy has no `allow init shell fd use` rule, so the remote `recvmsg`
in init ends with `MSG_CTRUNC` and reports `Failed to inject init`. For the
Zygisk Next adapter, `srmd` writes `<db>/jailbreak/srm.rules` with
`allow init shell fd use` and the policy merge includes that file. The module
files stay unchanged, so the provider's integrity check passes.

## Start transaction

`srm zygisk start` runs in `srmd`:

1. Validate firmware fingerprint and kernel release for the S20+ (`HXL1`,
   `4.19.113-27095354`; test overrides `SRM_ZYGISK_KERNEL` and
   `SRM_ZYGISK_FINGERPRINT`).
2. Confirm the root session through the delegated uid-0 executor.
3. Detect all providers and require exactly one compatible enabled adapter.
4. Run the late-load activation order: policy activation and `sepolicy.rule`
   merge/validation, effective-permissive policy, module overlay mount, then
   provider `late-load`, `metamount`, `post-mount`, `service` and
   `boot-completed` stages.
5. For Zygisk Next, start its daemon from the module directory and, when the
   daemon is alive but `zygote_state_0` is not injected, trigger one Zygote
   restart (`zygote_secondary` and `zygote64`; `ctl.restart` with a kill
   fallback). Before the restart, `srmd` moves itself, the root executor
   service and the provider daemon into the cgroup v2 root (`/sys/fs/cgroup`).
   The framework restarts `adbd` with Zygote and kills processes left in the
   old adbd per-session cgroup (`uid_0/pid_<adbd>`); this move keeps the root
   chain and provider daemon alive so the provider stays active.
6. Wait up to `--zygisk-wait-ms` (default 10000 ms; at least 20000 ms for
   Zygisk Next) for the provider probe to report `zygote_64_status=injected`,
   an alive recorded `zygote64_pid`, and SELinux effective permission.
7. On failure stop the provider, remove the overlay, clear state and report the
   failure. If the policy was already loaded, the reply says
   `policy-loaded-reboot-required` because the stock policy cannot be reloaded
   in place.

Success requires monitor alive, daemon alive, `zygote_64_status=injected`,
correct Zygote PID, and SELinux effective permission. A real-device check must
also confirm at least one newly spawned process reaches the Zygisk
specialization callbacks; the daemon status gate cannot prove that alone.
32-bit injection is reported separately and is not part of the start or active
gate.

## Supervision and rollback

`srmd` keeps a state file under `<db>/zygisk/state` and a supervisor thread
(`--zygisk-poll`, default 5 s; `0` disables it):

`UNAVAILABLE -> READY -> STARTING -> ACTIVE -> DEGRADED -> STOPPING -> READY`

The supervisor checks the provider monitor and daemon, Zygote PID changes,
SELinux effective permission, overlay state, root executor availability and the
provider-reported injected state. It attempts provider re-arm through the
`post-mount` stage when Zygote restarts. If the root session disappears, Zygisk
stops being reported active and state becomes `DEGRADED`. A state file from a
different `boot_id` resets to `UNAVAILABLE`.

## Scoped soft restart

PhantomSU's scoped soft restart keeps Zygote alive. Zygisk Next's
`emulated-soft-reboot.sh` runs `zygiskd exit`, which is meant for a full
userspace soft reboot that also restarts Zygote and runs `post-fs-data`. The
soft restart engine therefore skips that module hook, and `boot_hook.sh` skips
it when `SRM_SOFT_REBOOT_SKIP_EMULATED` names the module. After the emulated
stage and again after the reload stages, the engine clears a stale
`/data/adb/zygisksu/.abort_msg` and `.injecting` marker and restores
`module.prop` from `module.prop.orig` when the marker was present. `srmd` then
checks the daemon through the normal adapter probe and starts it through the
normal adapter path only if it is not running. The live daemon and existing
Zygote injection stay intact. Host tests cover the skipped hook plan, the skip
environment, and abort-marker present/absent/failure cases; a real-device
retest after the fix is still pending.

## Per-app unmount

`<db>/zygisk/umount.conf` stores `pkg <name> on` lines. The shim answers
`UID_SHOULD_UMOUNT` from this file plus `/data/system/packages.list`; shared
UIDs require every package of the UID to be listed. The manager exposes the
setting as **Umount modules** on authorized apps and shows the configured
packages in the Zygisk card.

## Harness packaging and atomic upgrade

- Source of truth: `srm/src/`, `srm/tools/`, `srm/tests/` and `srm/Makefile`.
- Pinned arm64 artifacts: `srm/prebuilt/android/` with `SHA256SUMS`.
- Rebuild: `srm/tools/update_prebuilt.sh` with `NDK_ROOT` set.
- Gradle `:app:prepareSrmHarnessAssets` copies the pinned binaries, `gateway.sh`,
  `boot_hook.sh` and `module_install.sh` to generated `assets/srm/` and writes
  `manifest.txt` with `srm_version`, manager version/code and per-file SHA-256.
- `HarnessDeployer` verifies the asset hashes, stages to
  `/data/local/tmp/srm.next`, moves existing `db/` and `pfd/` into the staged
  tree, swaps with rollback, removes the previous tree, and stops an old `srmd`
  when the manifest changed so the next service start uses the new binary.
- `startService()` launches `/data/local/tmp/srm/srmd` with
  `/data/local/tmp/srm/boot_hook.sh`.

## Validation

Host:

```sh
make -C srm test-c
./gradlew :app:testDebugUnitTest
```

Device (after the app deployed the harness and started `srmd`):

```sh
srm/tests/device_integration.sh
DEVICE_TEST_ZYGISK_START=1 srm/tests/device_integration.sh
```

The second form runs a real start/stop transaction. Progressive device
validation should cover: provider with no modules, a harmless diagnostic
module, one production module, Zygote restart reattachment, root-session loss
and recovery, repeated start/stop cycles, and 32-bit processes if the firmware
exposes a second Zygote.
