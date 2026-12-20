#!/usr/bin/env python3
"""Build a Magisk-format fixture module zip for the manager's install button.

    python3 make_module_zip.py [output.zip]

The zip mirrors what Magisk accepts: module.prop at the root, payload under
system/. Used by the M4 on-device install proof and by anyone reproducing it.
"""
import os
import sys
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = sys.argv[1] if len(sys.argv) > 1 else os.path.join(HERE, "m3trim.zip")

PROP = """id=m3trim
name=M3 Trim
version=1.0
versionCode=1
author=buffy
description=Manager UI install test
"""

PAYLOAD = "trim-module\n"


def main() -> int:
    with zipfile.ZipFile(OUT, "w", zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("module.prop", PROP)
        zf.writestr("system/etc/srm-trim.txt", PAYLOAD)
    print(f"wrote {OUT} ({os.path.getsize(OUT)} bytes)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
