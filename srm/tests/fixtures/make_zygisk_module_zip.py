#!/usr/bin/env python3
"""Build inert module zips for srm/tests/module_install_test.sh.

The default Zygisk Next-shaped fixture has id=zygisksu and the machikado marker,
but its customize.sh does not create module.prop.orig. Other modes cover a
customize.sh that creates the backup itself, one that leaves an empty backup,
an upgrade version and an ordinary module without the Zygisk Next marker.

No generated script writes outside $MODPATH and nothing here touches a device.

    python3 make_zygisk_module_zip.py OUT.zip
    python3 make_zygisk_module_zip.py --copies-orig OUT.zip
    python3 make_zygisk_module_zip.py --empty-orig OUT.zip
    python3 make_zygisk_module_zip.py --generic OUT.zip
    python3 make_zygisk_module_zip.py --no-marker OUT.zip
    python3 make_zygisk_module_zip.py --version-code 2 OUT.zip
"""
import argparse
import zipfile


ANCHOR32 = "#!/system/bin/sh\necho inert\n"


def add(zf, name, data, mode=0o644):
    if isinstance(data, str):
        data = data.encode()
    info = zipfile.ZipInfo(name)
    info.create_system = 3
    info.external_attr = (mode & 0xFFFF) << 16
    zf.writestr(info, data)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("out")
    parser.add_argument("--copies-orig", action="store_true")
    parser.add_argument("--empty-orig", action="store_true")
    parser.add_argument("--generic", action="store_true")
    parser.add_argument("--no-marker", action="store_true")
    parser.add_argument("--version-code", type=int, default=1)
    args = parser.parse_args()
    if args.copies_orig and args.empty_orig:
        parser.error("--copies-orig and --empty-orig are mutually exclusive")

    if args.generic:
        prop = (
            "id=inertprobe\n"
            "name=Inert Ordinary Module\n"
            "version=1.0.0\n"
            f"versionCode={args.version_code}\n"
            "author=Inert Fixture\n"
            "description=Plain host installer test fixture.\n"
        )
        customize = (
            "SKIPUNZIP=1\n"
            'ui_print "- inert customize"\n'
            'unzip -o "$ZIPFILE" "module.prop" "system/etc/inert.txt" '
            '-d "$MODPATH" >&2\n'
        )
        files = [
            ("module.prop", prop, 0o644),
            ("customize.sh", customize, 0o644),
            ("system/etc/inert.txt", "inert\n", 0o644),
        ]
    else:
        prop = (
            "id=zygisksu\n"
            "name=Zygisk Next Inert Fixture\n"
            "version=1.5.3-inert\n"
            f"versionCode={args.version_code}\n"
            "author=Inert Fixture\n"
            "description=Never flashed; host installer test only.\n"
        )
        if args.copies_orig:
            mode_line = 'cp "$MODPATH/module.prop" "$MODPATH/module.prop.orig"\n'
        elif args.empty_orig:
            mode_line = ': > "$MODPATH/module.prop.orig"\n'
        else:
            mode_line = "# intentionally omits module.prop.orig for the installer fallback\n"
        extract_files = '"module.prop" "post-fs-data.sh" "service.sh" "bin/zygiskd64"'
        files = [
            ("module.prop", prop, 0o644),
            ("post-fs-data.sh", ANCHOR32, 0o755),
            ("service.sh", ANCHOR32, 0o755),
            ("bin/zygiskd64", ANCHOR32, 0o755),
        ]
        if not args.no_marker:
            extract_files += ' "machikado" "mazoku"'
            files += [
                ("machikado", "inert marker\n", 0o644),
                ("mazoku", "inert marker\n", 0o644),
            ]
        customize = (
            "SKIPUNZIP=1\n"
            'ui_print "- inert Zygisk Next fixture customize"\n'
            f'unzip -o "$ZIPFILE" {extract_files} -d "$MODPATH" >&2\n'
            'chmod 755 "$MODPATH/bin/zygiskd64" "$MODPATH/post-fs-data.sh" '
            '"$MODPATH/service.sh"\n'
            + mode_line
        )
        files.insert(1, ("customize.sh", customize, 0o644))

    with zipfile.ZipFile(args.out, "w", zipfile.ZIP_DEFLATED) as zf:
        for name, data, mode in files:
            add(zf, name, data, mode)


if __name__ == "__main__":
    main()
