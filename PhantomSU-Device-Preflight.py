#!/usr/bin/env python3
"""Preflight check for a connected physical Android device and paired APKs.

Reads device properties, copies the installed Manager APK into a temporary local
directory, compares package metadata, variant, debug test activity, version,
sizes, hashes and full signing certificate fingerprints with the supplied test
APK, then removes the copy. Performs no installation or launch. Output omits
device serials and local paths.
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
import xml.etree.ElementTree as ET

PACKAGE = "com.phantomsu.app"
TEST_PACKAGE = PACKAGE + ".test"
TEST_RUNNER = "androidx.test.runner.AndroidJUnitRunner"
ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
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
    return subprocess.run(cmd, capture_output=True, text=True, timeout=60, **kw)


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
        props[key] = r.stdout.strip() if not r.returncode else None
    r = adb(serial, "shell", "am", "get-current-user")
    props["current_user"] = r.stdout.strip() if not r.returncode else None
    return props


def installed_apk_path(serial, package=PACKAGE):
    r = adb(serial, "shell", "pm", "path", "--user", "0", package)
    lines = r.stdout.strip().splitlines()
    if r.returncode or len(lines) != 1 or not lines[0].startswith("package:/"):
        return None
    return lines[0][len("package:"):].strip()


def pull_apk(serial, remote, local):
    r = adb(serial, "pull", remote, local)
    return r.returncode == 0


def manifest_xmltree(apk):
    r = run([AAPT2, "dump", "xmltree", "--file", "AndroidManifest.xml", apk])
    return r.stdout if not r.returncode else ""


def manifest_target_package(apk):
    text = manifest_xmltree(apk)
    m = re.search(r'targetPackage\(0x[0-9a-fA-F]+\)="([^"]+)"', text)
    if m:
        return m.group(1)
    m = re.search(r"targetPackage=\"([^\"]+)\"", text)
    if m:
        return m.group(1)
    return None


def apk_manifest_details(apk):
    text = manifest_xmltree(apk)
    debuggable = bool(re.search(r"debuggable\(0x[0-9a-fA-F]+\)=\(type 0x12\)0xffffffff", text))
    debuggable = debuggable or bool(re.search(r"debuggable\([^)]*\)=true", text))
    debuggable = debuggable or bool(re.search(r'android:debuggable="true"', text))
    has_debug_test_activity = bool(
        re.search(r'name\(0x[0-9a-fA-F]+\)="androidx\.activity\.ComponentActivity"', text)
    ) or 'android:name="androidx.activity.ComponentActivity"' in text
    runner = None
    target = None
    start = text.find("E: instrumentation")
    if start >= 0:
        block = text[start:start + 2000]
        m = re.search(r'name\(0x[0-9a-fA-F]+\)="([^"]+)"', block)
        if m:
            runner = m.group(1)
        m = re.search(r'targetPackage\(0x[0-9a-fA-F]+\)="([^"]+)"', block)
        if m:
            target = m.group(1)
    return {
        "debuggable": debuggable,
        "has_debug_test_activity": has_debug_test_activity,
        "instrumentation_runner": runner,
        "target_package": target,
    }


def aapt_badging(apk):
    r = run([AAPT2, "dump", "badging", apk])
    if r.returncode:
        return {}, ""
    text = r.stdout
    info = {}
    m = re.search(r"package: name='([^']*)' versionCode='([^']*)' versionName='([^']*)'", text)
    if m:
        info["package"] = m.group(1)
        info["versionCode"] = m.group(2)
        info["versionName"] = m.group(3)
    m = re.search(r"minSdkVersion:'([^']*)'", text) or re.search(r"sdkVersion:'([^']*)'", text)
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
    details = apk_manifest_details(apk)
    if not info.get("instrumentation_runner") and details["instrumentation_runner"]:
        info["instrumentation_runner"] = details["instrumentation_runner"]
    if not info.get("target_package"):
        tp = details["target_package"] or manifest_target_package(apk)
        if tp:
            info["target_package"] = tp
    info["debuggable"] = details["debuggable"]
    info["has_debug_test_activity"] = details["has_debug_test_activity"]
    info["variant"] = "debug" if details["debuggable"] else "release-or-internal"
    return info, text


def source_manifest_details(path):
    root = ET.parse(path).getroot()
    application = root.find("application")
    activities = []
    if application is not None:
        activities = [node.get(ANDROID_NS + "name") for node in application.findall("activity")]
    return {
        "package": root.get("package"),
        "versionCode": root.get(ANDROID_NS + "versionCode"),
        "debuggable": (
            application is not None and application.get(ANDROID_NS + "debuggable") == "true"
        ),
        "has_debug_test_activity": "androidx.activity.ComponentActivity" in activities,
    }


def signer_sha256(apk):
    r = run([APKSIGNER, "verify", "--print-certs", apk])
    if r.returncode:
        return None, ""
    matches = re.findall(
        r"^(?:Signer #\d+|V[1-4] Signer:) certificate SHA-256 digest:\s*([0-9a-fA-F:]+)\s*$",
        r.stdout, re.MULTILINE,
    )
    digests = {value.replace(":", "").lower() for value in matches}
    digest = digests.pop() if len(digests) == 1 else ""
    return (digest if re.fullmatch(r"[0-9a-f]{64}", digest) else None), r.stdout


def digest_arg(value):
    if not re.fullmatch(r"[0-9a-fA-F]{64}", value):
        raise argparse.ArgumentTypeError("expected a full SHA-256 digest")
    return value.lower()


def main():
    global ADB, AAPT2, APKSIGNER
    ap = argparse.ArgumentParser()
    ap.add_argument("--serial", required=True)
    ap.add_argument("--tests", required=True)
    ap.add_argument("--expected-host-sha256", type=digest_arg)
    ap.add_argument("--expected-test-sha256", type=digest_arg)
    ap.add_argument("--require-installed-tests", action="store_true",
                    help="Require an exact, already installed host and test pair")
    ap.add_argument("--expected-version-code", type=int, default=None)
    ap.add_argument("--host-apk", default=None)
    ap.add_argument("--current-host-manifest", default=None)
    args = ap.parse_args()

    if args.require_installed_tests and not (
        args.expected_host_sha256 and args.expected_test_sha256 and (args.expected_version_code or 0) > 0
    ):
        ap.error("installed-pair verification needs both SHA-256 digests and a positive host version")
    sdk = os.environ.get("ANDROID_SDK_ROOT") or os.environ.get("ANDROID_HOME")
    if not sdk and os.environ.get("LOCALAPPDATA"):
        sdk = os.path.join(os.environ["LOCALAPPDATA"], "Android", "Sdk")
    if not sdk:
        sdk = ""
    ADB = find_tool("adb", [os.path.join(sdk, "platform-tools", "adb.exe"),
                            os.path.join(sdk, "platform-tools", "adb")])
    AAPT2 = find_tool("aapt2", [os.path.join(sdk, "build-tools", "36.1.0", "aapt2.exe"),
                                 os.path.join(sdk, "build-tools", "36.0.0", "aapt2.exe"),
                                 os.path.join(sdk, "build-tools", "36.1.0", "aapt2"),
                                 os.path.join(sdk, "build-tools", "36.0.0", "aapt2")])
    APKSIGNER = find_tool("apksigner", [os.path.join(sdk, "build-tools", "36.1.0", "apksigner.bat"),
                                         os.path.join(sdk, "build-tools", "36.0.0", "apksigner.bat"),
                                         os.path.join(sdk, "build-tools", "36.1.0", "apksigner"),
                                         os.path.join(sdk, "build-tools", "36.0.0", "apksigner")])
    if not ADB or not AAPT2 or not APKSIGNER:
        print(json.dumps({"result": 2, "error": "missing tool",
                          "adb_found": ADB is not None,
                          "aapt2_found": AAPT2 is not None,
                          "apksigner_found": APKSIGNER is not None}))
        sys.exit(2)

    if not os.path.isfile(args.tests):
        print(json.dumps({"result": 2, "error": "test APK not found",
                          "test_apk": os.path.basename(args.tests)}))
        sys.exit(2)

    serial = args.serial
    state_r = adb(serial, "get-state")
    if state_r.returncode != 0 or state_r.stdout.strip() != "device":
        print(json.dumps({"result": 2, "error": "device not available"}))
        sys.exit(2)

    props = device_props(serial)
    if (props.get("ro.build.version.sdk") != "33" or props.get("current_user") != "0"
            or props.get("ro.product.model") != "SM-G986U1"
            or props.get("ro.product.cpu.abi") != "arm64-v8a"):
        print(json.dumps({"result": 2, "error": "unexpected device, ABI, API or user",
                          "device": {
                              "model": props.get("ro.product.model"),
                              "api": props.get("ro.build.version.sdk"),
                              "abi": props.get("ro.product.cpu.abi"),
                              "current_user": props.get("current_user"),
                          }}))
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
        host_size = os.path.getsize(local_apk)
        manager_info, _ = aapt_badging(local_apk)
        manager_sig, _ = signer_sha256(local_apk)

        test_info, _ = aapt_badging(args.tests)
        test_sha = sha256_file(args.tests)
        test_size = os.path.getsize(args.tests)
        test_sig, _ = signer_sha256(args.tests)

        expected_host = args.expected_host_sha256
        sha_match = None
        if expected_host is not None:
            sha_match = host_sha.lower() == expected_host.lower()

        expected_version = args.expected_version_code
        host_version_match = None
        if expected_version is not None:
            host_version_match = str(manager_info.get("versionCode")) == str(expected_version)
        test_version = test_info.get("versionCode") or None
        test_version_match = None
        if expected_version is not None and test_version is not None:
            test_version_match = str(test_version) == str(expected_version)

        manager_pkg_ok = manager_info.get("package") == PACKAGE
        target_ok = test_info.get("target_package") == manager_info.get("package")
        test_package_ok = test_info.get("package") == TEST_PACKAGE
        runner_ok = test_info.get("instrumentation_runner") == TEST_RUNNER
        signer_ok = (
            manager_sig is not None and test_sig is not None and manager_sig == test_sig
        )
        host_debuggable = bool(manager_info.get("debuggable"))
        host_test_activity = bool(manager_info.get("has_debug_test_activity"))
        test_variant_ok = bool(test_info.get("debuggable")) and test_info.get("package") == TEST_PACKAGE

        current_manifest = None
        cm_package_ok = None
        cm_version_ok = None
        cm_debug_activity_ok = None
        if args.current_host_manifest:
            cm = source_manifest_details(args.current_host_manifest)
            current_manifest = {
                "file": os.path.basename(args.current_host_manifest),
                "package": cm["package"],
                "versionCode": cm["versionCode"],
                "debuggable": cm["debuggable"],
                "has_debug_test_activity": cm["has_debug_test_activity"],
            }
            cm_package_ok = cm["package"] == test_info.get("target_package")
            cm_version_ok = (
                True if expected_version is None else str(cm["versionCode"]) == str(expected_version)
            )
            cm_debug_activity_ok = cm["debuggable"] and cm["has_debug_test_activity"]

        host_apk_info = None
        host_apk_package_ok = None
        host_apk_version_ok = None
        host_apk_signer_ok = None
        host_apk_debug_activity_ok = None
        if args.host_apk:
            if not os.path.isfile(args.host_apk):
                print(json.dumps({"result": 2, "error": "host APK not found",
                                  "host_apk": os.path.basename(args.host_apk)}))
                sys.exit(2)
            hai, _ = aapt_badging(args.host_apk)
            ha_sig, _ = signer_sha256(args.host_apk)
            host_apk_info = {
                "file": os.path.basename(args.host_apk),
                "package": hai.get("package"),
                "versionCode": hai.get("versionCode"),
                "versionName": hai.get("versionName"),
                "minSdk": hai.get("minSdk"),
                "targetSdk": hai.get("targetSdk"),
                "variant": hai.get("variant"),
                "debuggable": bool(hai.get("debuggable")),
                "has_debug_test_activity": bool(hai.get("has_debug_test_activity")),
                "size_bytes": os.path.getsize(args.host_apk),
                "sha256": sha256_file(args.host_apk),
                "signer_sha256": ha_sig,
            }
            host_apk_package_ok = hai.get("package") == PACKAGE
            host_apk_version_ok = (
                True if expected_version is None else str(hai.get("versionCode")) == str(expected_version)
            )
            host_apk_signer_ok = ha_sig is not None and ha_sig == test_sig
            host_apk_debug_activity_ok = bool(hai.get("debuggable")) and bool(hai.get("has_debug_test_activity"))

        installed_test_match = None
        if args.require_installed_tests:
            remote_test = installed_apk_path(serial, TEST_PACKAGE)
            installed_test = os.path.join(tmpdir, "tests.apk")
            installed_test_match = bool(
                remote_test and pull_apk(serial, remote_test, installed_test)
                and sha256_file(installed_test) == test_sha
            )

        checks = {
            "test_sha_match": test_sha == args.expected_test_sha256 if args.expected_test_sha256 else None,
            "installed_test_sha_match": installed_test_match,
            "manager_package_match": manager_pkg_ok,
            "target_package_match": target_ok,
            "test_package_match": test_package_ok,
            "instrumentation_runner_match": runner_ok,
            "signer_match": signer_ok,
            "version_match": host_version_match,
            "host_debuggable": host_debuggable,
            "host_has_debug_test_activity": host_test_activity,
            "test_variant_debug": test_variant_ok,
            "test_version_match": test_version_match,
            "host_sha_match": sha_match if expected_host else None,
            "expected_host_sha256": expected_host,
            "expected_version_code": expected_version,
            "current_source_package_match": cm_package_ok,
            "current_source_version_match": cm_version_ok,
            "current_source_debug_test_activity": cm_debug_activity_ok,
            "current_host_package_match": host_apk_package_ok,
            "current_host_version_match": host_apk_version_ok,
            "current_host_signer_match": host_apk_signer_ok,
            "current_host_debug_test_activity": host_apk_debug_activity_ok,
        }
        result = 0 if all(value is not False for value in checks.values()) else 1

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
                "variant": manager_info.get("variant"),
                "debuggable": host_debuggable,
                "has_debug_test_activity": host_test_activity,
                "size_bytes": host_size,
                "sha256": host_sha,
                "signer_sha256": manager_sig,
            },
            "test_apk": {
                "file": os.path.basename(args.tests),
                "package": test_info.get("package"),
                "versionCode": test_info.get("versionCode"),
                "versionName": test_info.get("versionName"),
                "target_package": test_info.get("target_package"),
                "instrumentation_runner": test_info.get("instrumentation_runner"),
                "minSdk": test_info.get("minSdk"),
                "targetSdk": test_info.get("targetSdk"),
                "abi": test_info.get("abi"),
                "variant": test_info.get("variant"),
                "debuggable": bool(test_info.get("debuggable")),
                "has_debug_test_activity": bool(test_info.get("has_debug_test_activity")),
                "size_bytes": test_size,
                "sha256": test_sha,
                "signer_sha256": test_sig,
            },
            "checks": checks,
        }
        if current_manifest is not None:
            out["current_host_manifest"] = current_manifest
        if host_apk_info is not None:
            out["current_host_apk"] = host_apk_info
        print(json.dumps(out, indent=2))
        sys.exit(result)
    finally:
        shutil.rmtree(tmpdir, ignore_errors=True)


if __name__ == "__main__":
    try:
        main()
    except (OSError, subprocess.TimeoutExpired, ET.ParseError, UnicodeError):
        print(json.dumps({"result": 2, "error": "tool, file or manifest unavailable"}))
        sys.exit(2)
