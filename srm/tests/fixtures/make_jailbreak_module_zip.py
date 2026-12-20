#!/usr/bin/env python3
"""Builds a KernelSU late-load (jailbreak) probe module ZIP for device tests.

Usage: make_jailbreak_module_zip.py OUT.zip [versionCode]

The module exercises the KernelSU-Next late-load contract:
  customize.sh with SKIPUNZIP=1, helper functions, TMPDIR/MODPATH/env
  common late-load.d/post-mount.d/service.d/boot-completed.d scripts
  module late-load.sh/post-mount.sh/service.sh/boot-completed.sh scripts
  post-fs-data.sh/.d MUST NOT run
  system.prop, system overlay tree, built-in su wins over module system/bin/su
  uninstall.sh on removal
"""
import stat
import sys
import zipfile

MARK = "/data/local/tmp/jbprobe-stage.txt"
INST = "/data/local/tmp/jbprobe-install.txt"

CUSTOMIZE = r'''SKIPUNZIP=1
ui_print "- customize uid=$(id -u) ctx=$(cat /proc/self/attr/current)"
ui_print "- customize KSU=$KSU late=$KSU_LATE_LOAD runtime=$KSU_RUNTIME_MODE module=$KSU_MODULE"
ui_print "- customize MODPATH=$MODPATH TMPDIR=$TMPDIR ASH=$ASH_STANDALONE"
ui_print "- customize ver=$KSU_VER code=$KSU_VER_CODE kernel=$KSU_KERNEL_VER_CODE uapi=$KSU_UAPI_VER"
ui_print "- customize arch=$ARCH api=$API is64=$IS64BIT"
[ "$KSU" = true ] || abort "! KSU is not true"
[ "$KSU_LATE_LOAD" = 1 ] || abort "! KSU_LATE_LOAD is not 1"
[ "$KSU_RUNTIME_MODE" = late-load ] || abort "! KSU_RUNTIME_MODE is not late-load"
[ "$KSU_VER_CODE" -ge 11425 ] || abort "! KSU_VER_CODE too low"
[ "$KSU_KERNEL_VER_CODE" -ge 10940 ] || abort "! KSU_KERNEL_VER_CODE too low"
[ "$KSU_MODULE" = jbprobe ] || abort "! KSU_MODULE is not jbprobe"
case "$MODPATH" in
  */jbprobe|*/.staging-jbprobe) ;;
  *) abort "! MODPATH is unexpected: $MODPATH" ;;
esac
[ -d "$TMPDIR" ] && [ -w "$TMPDIR" ] || abort "! TMPDIR is not writable"
[ "$BOOTMODE" = true ] || abort "! BOOTMODE is not true"
[ "$OUTFD" = 1 ] || abort "! OUTFD is not 1"
ui_print "- customize resetprop-get=$(resetprop debug.jbprobe 2>&1)"
ui_print "- customize ksud-ver=$(ksud --version 2>&1)"
unzip -o "$ZIPFILE" 'system/*' 'bin/*' 'late-load.sh' 'post-mount.sh' 'service.sh' \
  'boot-completed.sh' 'post-fs-data.sh' 'uninstall.sh' 'system.prop' \
  'module.prop' 'sepolicy.rule' -d "$MODPATH" >&2
set_perm_recursive "$MODPATH" 0 0 0755 0644
set_perm "$MODPATH/system/bin/zzjailbreak-probe" 0 2000 0755
set_perm "$MODPATH/system/bin/su" 0 2000 0755
[ -f "$MODPATH/bin/jbprobe-elf" ] && set_perm "$MODPATH/bin/jbprobe-elf" 0 0 0755
ui_print "- customize ksu-sepolicy-check=$(ksud sepolicy check "$MODPATH/sepolicy.rule" >/dev/null 2>&1; echo $?)"
mkdir -p /data/adb/late-load.d /data/adb/post-mount.d /data/adb/service.d \
         /data/adb/boot-completed.d /data/adb/post-fs-data.d
cat > /data/adb/late-load.d/10-common.sh <<'EOS'
#!/system/bin/sh
echo "common late-load uid=$(id -u) ksu=$KSU late=$KSU_LATE_LOAD module=${KSU_MODULE:-unset}" >> /data/local/tmp/jbprobe-stage.txt
EOS
chmod 755 /data/adb/late-load.d/10-common.sh
printf '%s\n' '#!/system/bin/sh' 'echo "common late-load NONEXEC SHOULD_NOT_RUN" >> /data/local/tmp/jbprobe-stage.txt' > /data/adb/late-load.d/99-skip.sh
chmod 644 /data/adb/late-load.d/99-skip.sh
cat > /data/adb/post-mount.d/20-common.sh <<'EOS'
#!/system/bin/sh
echo "common post-mount uid=$(id -u) module=${KSU_MODULE:-unset}" >> /data/local/tmp/jbprobe-stage.txt
EOS
chmod 755 /data/adb/post-mount.d/20-common.sh
cat > /data/adb/service.d/30-common.sh <<'EOS'
#!/system/bin/sh
echo "common service uid=$(id -u) module=${KSU_MODULE:-unset}" >> /data/local/tmp/jbprobe-stage.txt
EOS
chmod 755 /data/adb/service.d/30-common.sh
cat > /data/adb/boot-completed.d/40-common.sh <<'EOS'
#!/system/bin/sh
echo "common boot-completed uid=$(id -u) module=${KSU_MODULE:-unset}" >> /data/local/tmp/jbprobe-stage.txt
EOS
chmod 755 /data/adb/boot-completed.d/40-common.sh
printf '%s\n' '#!/system/bin/sh' 'echo "common post-fs-data SHOULD_NOT_RUN" >> /data/local/tmp/jbprobe-stage.txt' > /data/adb/post-fs-data.d/50-common.sh
chmod 755 /data/adb/post-fs-data.d/50-common.sh
echo "customize_marker uid=$(id -u) ok" > /data/local/tmp/jbprobe-install.txt
ui_print "- customize done"
'''

LATE_LOAD = r'''#!/system/bin/sh
{
  echo "late-load uid=$(id -u) module=$KSU_MODULE pwd=$(pwd) ksu=$KSU late=$KSU_LATE_LOAD runtime=$KSU_RUNTIME_MODE ash=$ASH_STANDALONE"
  echo "late-load resetprop=$(command -v resetprop 2>&1)"
  echo "late-load props=$(resetprop debug.jbprobe 2>&1)"
  echo "late-load ksud=$(/data/adb/ksud --version 2>&1)"
  echo "late-load probe-bin=$("$MODPATH/system/bin/zzjailbreak-probe" 2>&1)"
  echo "late-load dynlink=$("$MODPATH/bin/jbprobe-elf" -h 2>&1 | head -n1)"
  echo "late-load modlink=$(readlink /data/adb/modules/jbprobe 2>&1)"
} >> /data/local/tmp/jbprobe-stage.txt
( sleep 2; echo "late-load bg-survived uid=$(id -u)" >> /data/local/tmp/jbprobe-stage.txt ) &
'''

POST_MOUNT = r'''#!/system/bin/sh
echo "post-mount uid=$(id -u) module=$KSU_MODULE pwd=$(pwd)" >> /data/local/tmp/jbprobe-stage.txt
'''

POST_FS_DATA = r'''#!/system/bin/sh
echo "module post-fs-data SHOULD_NOT_RUN" >> /data/local/tmp/jbprobe-stage.txt
'''

SERVICE = r'''#!/system/bin/sh
{
  echo "service uid=$(id -u) module=$KSU_MODULE pwd=$(pwd) runtime=$KSU_RUNTIME_MODE"
  echo "service ksud-info=$(ksud info 2>&1 | head -n1)"
} >> /data/local/tmp/jbprobe-stage.txt
'''

BOOT_COMPLETED = r'''#!/system/bin/sh
echo "boot-completed uid=$(id -u) module=$KSU_MODULE pwd=$(pwd)" >> /data/local/tmp/jbprobe-stage.txt
'''

UNINSTALL = r'''#!/system/bin/sh
echo "uninstall uid=$(id -u) module=$KSU_MODULE modpath=$MODPATH" >> /data/local/tmp/jbprobe-stage.txt
rm -f /data/adb/late-load.d/10-common.sh /data/adb/late-load.d/99-skip.sh \
      /data/adb/post-mount.d/20-common.sh /data/adb/service.d/30-common.sh \
      /data/adb/boot-completed.d/40-common.sh /data/adb/post-fs-data.d/50-common.sh
'''

PROBE = r'''#!/system/bin/sh
echo "ZZ_PROBE_OK uid=$(id -u)"
'''

BOGUS_SU = r'''#!/system/bin/sh
echo "MODULE_SU_BAD uid=$(id -u)"
exit 99
'''


def add(z, name, data, mode=0o644):
    if isinstance(data, str):
        data = data.encode()
    info = zipfile.ZipInfo(name)
    info.create_system = 3
    info.external_attr = (mode & 0xFFFF) << 16
    z.writestr(info, data)


def main():
    out = sys.argv[1]
    code = sys.argv[2] if len(sys.argv) > 2 else "10"
    elf = sys.argv[3] if len(sys.argv) > 3 else None
    prop = (
        "id=jbprobe\n"
        "name=PhantomSU Jailbreak Probe\n"
        "version=v1.%s\n"
        "versionCode=%s\n"
        "author=PhantomSU\n"
        "description=KernelSU late-load module contract probe\n" % (code, code)
    )
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
        add(z, "module.prop", prop)
        add(z, "customize.sh", CUSTOMIZE)
        add(z, "late-load.sh", LATE_LOAD)
        add(z, "post-mount.sh", POST_MOUNT)
        add(z, "post-fs-data.sh", POST_FS_DATA)
        add(z, "service.sh", SERVICE)
        add(z, "boot-completed.sh", BOOT_COMPLETED)
        add(z, "uninstall.sh", UNINSTALL)
        add(z, "system.prop", "debug.jbprobe=from_system_prop\n")
        add(z, "sepolicy.rule", "# probe rules\n")
        add(z, "system/bin/zzjailbreak-probe", PROBE, 0o755)
        add(z, "system/bin/su", BOGUS_SU, 0o755)
        if elf:
            with open(elf, "rb") as f:
                add(z, "bin/jbprobe-elf", f.read(), 0o755)


if __name__ == "__main__":
    main()
