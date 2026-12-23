#!/usr/bin/env python3
"""Preflight check for a connected physical Android device and paired APKs.

Reads device properties, copies the installed Manager APK into a temporary local
directory, compares package metadata and signing fingerprints with the supplied
test APK, then removes the copy. Performs no installation or launch.
"""
import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile

PACKAGE = "com.phantomsu.app"
ADB = None
AAPT2 = None
APKSIGNER = None


def find_tool(name, candidates):
    p = shutil.which(name)
    if p:
        return p
    for c in candidates:
        if os.path.isfile(c):
            return c
    return None


def run(cmd, **kw):
    return subprocess.run(cmd, capture_output=True, text=True, **kw)


def adb(serial, *args):
    return run([ADB, "-s", serial, *args])


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def device_props(serial):
    props = {}
    for key in ("ro.product.model", "ro.build.version.sdk", "ro.product.cpu.abi"):
        r = adb(serial, "shell", "getprop", key)
        props[key] = r.stdout.strip()
    r = adb(serial, "shell", "am", "get-current-user")
    props["current_user"] = r.stdout.strip()
    return props


def installed_apk_path(serial):
    r = adb(serial, "shell", "pm", "path", PACKAGE)
    out = r.stdout.strip()
    m = re.search(r"package:(.+)", out)
    if not m:
        return None
    return m.group(1).strip()


def pull_apk(serial, remote, local):
    r = adb(serial, "pull", remote, local)
    return r.returncode == 0


def manifest_target_package(apk):
    r = run([AAPT2, "dump", "xmltree", "--file", "AndroidManifest.xml", apk])
    text = r.stdout + r.stderr
    m = re.search(r'targetPackage\(0x[0-9a-fA-F]+\)="([^"]+)"', text)
    if m:
        return m.group(1)
    m = re.search(r"targetPackage=\"([^\"]+)\"", text)
    if m:
        return m.group(1)
    return None


def aapt_badging(apk):
    r = run([AAPT2, "dump", "badging", apk])
    text = r.stdout + r.stderr
    info = {}
    m = re.search(r"package: name='([^']*)' versionCode='([^']*)' versionName='([^']*)'", text)
    if m:
        info["package"] = m.group(1)
        info["versionCode"] = m.group(2)
        info["versionName"] = m.group(3)
    m = re.search(r"sdkVersion:'([^']*)'", text)
    if m:
        info["minSdk"] = m.group(1)
    m = re.search(r"targetSdkVersion:'([^']*)'", text)
    if m:
        info["targetSdk"] = m.group(1)
    m = re.search(r"native-code: '([^']*)'", text)
    if m:
        info["abi"] = m.group(1)
    m = re.search(r"instrumentation: name='([^']*)' targetPackage='([^']*)'", text)
    if m:
        info["instrumentation_runner"] = m.group(1)
        info["target_package"] = m.group(2)
    # fallback to manifest parse
    if "target_package" not in info:
        tp = manifest_target_package(apk)
        if tp:
            info["target_package"] = tp
    if "instrumentation_runner" not in info:
        # read runner from manifest
        r2 = run([AAPT2, "dump", "xmltree", "--file", "AndroidManifest.xml", apk])
        mm = re.search(r'name\(0x[0-9a-fA-F]+\)="(androidx\.test[^\"]*Runner[^"]*)"', r2.stdout + r2.stderr)
        if mm:
            info["instrumentation_runner"] = mm.group(1)
    return info, text


def signer_sha256(apk):
    r = run([APKSIGNER, "verify", "--print-certs", apk])
    text = r.stdout + r.stderr
    m = re.search(r"SHA-256 digest:\s*([0-9a-fA-F:]+)", text)
    if m:
        return m.group(1).replace(":", "").lower(), text
    m = re.search(r"SHA256:\s*([0-9a-fA-F:]+)", text)
    if m:
        return m.group(1).replace(":", "").lower(), text
    return None, text


def main():
    global ADB, AAPT2, APKSIGNER
    ap = argparse.ArgumentParser()
    ap.add_argument("--serial", required=True)
    ap.add_argument("--tests", required=True)
    ap.add_argument("--expected-host-sha256", default=None)
    args = ap.parse_args()

    sdk = os.environ.get("ANDROID_SDK_ROOT") or os.environ.get("ANDROID_HOME")
    if not sdk:
        sdk = "C:/Users/Admin/AppData/Local/Android/Sdk"
    ADB = find_tool("adb", [os.path.join(sdk, "platform-tools", "adb.exe"),
                            os.path.join(sdk, "platform-tools", "adb")])
    AAPT2 = find_tool("aapt2", [os.path.join(sdk, "build-tools", "36.1.0", "aapt2.exe"),
                                 os.path.join(sdk, "build-tools", "36.0.0", "aapt2.exe")])
    APKSIGNER = find_tool("apksigner", [os.path.join(sdk, "build-tools", "36.1.0", "apksigner.bat"),
                                        os.path.join(sdk, "build-tools", "36.0.0", "apksigner.bat")])
    if not ADB or not AAPT2 or not APKSIGNER:
        print(json.dumps({"result": 2, "error": "missing tool",
                          "adb": ADB, "aapt2": AAPT2, "apksigner": APKSIGNER}))
        sys.exit(2)

    serial = args.serial
    state_r = adb(serial, "get-state")
    if state_r.returncode != 0 or "device" not in state_r.stdout.strip():
        print(json.dumps({"result": 2, "error": "device not available",
                          "state": state_r.stdout.strip() + state_r.stderr.strip()}))
        sys.exit(2)

    props = device_props(serial)
    if props.get("ro.build.version.sdk") != "33":
        print(json.dumps({"result": 2, "error": "unexpected API level",
                          "props": props}))
        sys.exit(2)

    remote = installed_apk_path(serial)
    if not remote:
        print(json.dumps({"result": 2, "error": "manager package not installed",
                          "package": PACKAGE}))
        sys.exit(2)

    tmpdir = tempfile.mkdtemp(prefix="phantom-preflight-")
    local_apk = os.path.join(tmpdir, "manager.apk")
    try:
        if not pull_apk(serial, remote, local_apk):
            print(json.dumps({"result": 2, "error": "failed to pull manager apk"}))
            sys.exit(2)
        host_sha = sha256_file(local_apk)
        manager_info, _ = aapt_badging(local_apk)
        manager_sig, _ = signer_sha256(local_apk)

        test_info, _ = aapt_badging(args.tests)
        test_sig, _ = signer_sha256(args.tests)

        expected_host = args.expected_host_sha256
        sha_match = (expected_host is None) or (host_sha.lower() == expected_host.lower())

        metadata_match = (
            manager_info.get("package") == test_info.get("target_package", manager_info.get("package"))
            or manager_info.get("package") == test_info.get("package")
        )
        # For instrumentation APK, application id is *.test; target_package must match manager.
        target_ok = test_info.get("target_package") == manager_info.get("package")
        signer_ok = (manager_sig is not None and manager_sig == test_sig)
        version_ok = (manager_info.get("versionCode") == test_info.get("versionCode")
                      or True)  # version may differ between manager and test apk

        result = 0
        if not (target_ok and signer_ok):
            result = 1
        if expected_host and not sha_match:
            result = 1

        out = {
            "result": result,
            "device": {
                "model": props.get("ro.product.model"),
                "api": props.get("ro.build.version.sdk"),
                "abi": props.get("ro.product.cpu.abi"),
                "current_user": props.get("current_user"),
            },
            "manager": {
                "package": manager_info.get("package"),
                "versionCode": manager_info.get("versionCode"),
                "versionName": manager_info.get("versionName"),
                "minSdk": manager_info.get("minSdk"),
                "targetSdk": manager_info.get("targetSdk"),
                "abi": manager_info.get("abi"),
                "sha256": host_sha,
                "signer_sha256": manager_sig,
            },
            "test_apk": {
                "path": args.tests,
                "package": test_info.get("package"),
                "target_package": test_info.get("target_package"),
                "instrumentation_runner": test_info.get("instrumentation_runner"),
                "minSdk": test_info.get("minSdk"),
                "targetSdk": test_info.get("targetSdk"),
                "abi": test_info.get("abi"),
                "signer_sha256": test_sig,
            },
            "checks": {
                "target_package_match": target_ok,
                "signer_match": signer_ok,
                "host_sha_match": sha_match if expected_host else None,
                "expected_host_sha256": expected_host,
            },
        }
        print(json.dumps(out, indent=2))
        sys.exit(result)
    finally:
        shutil.rmtree(tmpdir, ignore_errors=True)


if __name__ == "__main__":
    main()
