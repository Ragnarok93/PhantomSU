#!/usr/bin/env python3
"""Build KernelSU-format module zips for the ksud compatibility proof.

The layout is the one KernelSU-Next's ksud and the official module template use:
`module.prop` at the zip root, `META-INF/com/google/android/update-binary` plus
`updater-script`, `custom.sh`, `post-fs-data.sh`, `service.sh`,
`boot-completed.sh`, `uninstall.sh`, `sepolicy.rule`, `system/` and `webroot/`.
Every script would leave a marker in /data/local/tmp if it ever ran, so the
device transcript can show whether the installer and the boot hooks executed.

    python3 make_ksu_module_zip.py OUT.zip              # id=ksuprobe, code 7
    python3 make_ksu_module_zip.py --downgrade OUT.zip  # same id, code 3
    python3 make_ksu_module_zip.py --no-prop OUT.zip    # no module.prop
"""
import os
import sys
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))

MARKER = "/data/local/tmp/ksu-module-script-ran"

PROP = """id=ksuprobe
name=KernelSU Format Probe
version=v1.2.3
versionCode=7
author=SRM probe
description=KernelSU module template layout, install and view check
"""

DOWNGRADE_PROP = """id=ksuprobe
name=KernelSU Format Probe
version=v0.3.0
versionCode=3
author=SRM probe
description=Older build, used to check the downgrade refusal
"""

INSTALLER_MARK = f"""#!/system/bin/sh
echo installer >> {MARKER}
echo "KernelSU probe installer: nothing to extract"
exit 0
"""

HOOK = """#!/system/bin/sh
echo "$0" >> /data/local/tmp/ksu-module-script-ran
"""


def entries(prop):
    return {
        "module.prop": prop,
        "META-INF/com/google/android/update-binary": INSTALLER_MARK,
        "META-INF/com/google/android/updater-script": "#MAGISK\n",
        "custom.sh": INSTALLER_MARK,
        "customize.sh": INSTALLER_MARK,
        "post-fs-data.sh": HOOK,
        "service.sh": HOOK,
        "boot-completed.sh": HOOK,
        "uninstall.sh": HOOK,
        "sepolicy.rule": "",
        "system/etc/ksuprobe.conf": "probe=1\n",
        "system/bin/ksuprobe.sh": "#!/system/bin/sh\necho ksuprobe-ok\n",
        "webroot/index.html": "<html><body>ksuprobe</body></html>\n",
    }


def main() -> int:
    args = sys.argv[1:]
    mode = "normal"
    if args and args[0] == "--downgrade":
        mode = "downgrade"
        args = args[1:]
    elif args and args[0] == "--no-prop":
        mode = "no-prop"
        args = args[1:]
    out = args[0] if args else os.path.join(HERE, "ksu-probe.zip")

    if mode == "no-prop":
        with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as zf:
            zf.writestr("README.txt", "not a module\n")
            zf.writestr("system/etc/other.txt", "other\n")
        print(f"wrote {out} ({os.path.getsize(out)} bytes, no module.prop)")
        return 0

    prop = DOWNGRADE_PROP if mode == "downgrade" else PROP
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as zf:
        for name, text in entries(prop).items():
            zf.writestr(name, text)
    print(f"wrote {out} ({os.path.getsize(out)} bytes, mode={mode})")
    return 0


if __name__ == "__main__":
    sys.exit(main())
