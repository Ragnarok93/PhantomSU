#!/usr/bin/env python3
"""Verify a PhantomSU production release APK against the release contract.

Checks:
- APK Signature Scheme v2 on the legacy API 24-27 range and v3 on the current
  range, one signer.
- Current certificate equals --expected-cert-sha256.
- Current certificate equals --installed-cert-sha256, or the v3
  proof-of-rotation lineage contains the installed certificate.
- Package identity, arm64-v8a only, minSdk 31, targetSdk 37, not debuggable.
- versionCode is strictly greater than --installed-version-code.
- Packaged assets/srm payload matches the in-APK manifest and the checked-in
  srm/prebuilt/android/SHA256SUMS hashes.

Exit 0 only when every check passes. No signing key or credential is read.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import struct
import subprocess
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
APK_SIG_BLOCK_MAGIC = b"APK Sig Block 42"
V3_SCHEME_ID = 0xF05368C0
V3_1_SCHEME_ID = 0x1B93AD61
PROOF_OF_ROTATION_ATTR_ID = 0x3BA06F8C

PACKAGE_NAME = "com.phantomsu.app"
EXPECTED_ABI = "arm64-v8a"
EXPECTED_MIN_SDK = 31
EXPECTED_TARGET_SDK = 37
BINARIES = [
    "srmd",
    "srm",
    "ksud",
    "su",
    "bpf_diag",
    "libjailbreak.so",
    "libexecshim.so",
    "libexecshim32.so",
    "busybox",
]
SCRIPTS = ["gateway.sh", "boot_hook.sh", "module_install.sh"]


def normalize_sha256(value: str) -> str:
    digest = value.strip().replace(":", "").lower()
    if not re.fullmatch(r"[0-9a-f]{64}", digest):
        raise ValueError(f"not a SHA-256 digest: {value!r}")
    return digest


def read_lp(buf: bytes, offset: int) -> tuple[bytes, int]:
    if offset < 0 or offset + 4 > len(buf):
        raise ValueError("length-prefixed field is truncated")
    length = struct.unpack_from("<I", buf, offset)[0]
    start = offset + 4
    end = start + length
    if end > len(buf):
        raise ValueError("length-prefixed field overruns its parent")
    return buf[start:end], end


def parse_lineage(value: bytes) -> list[str]:
    """Return certificate SHA-256 values from an encoded v3 rotation lineage."""
    if len(value) < 4:
        raise ValueError("rotation lineage is truncated")
    version = struct.unpack_from("<I", value, 0)[0]
    if version != 1:
        raise ValueError(f"unsupported rotation lineage version {version}")
    offset = 4
    certs: list[str] = []
    while offset < len(value):
        node, offset = read_lp(value, offset)
        signed_data, node_offset = read_lp(node, 0)
        if node_offset + 8 > len(node):
            raise ValueError("rotation lineage node is truncated")
        node_offset += 8  # flags and signature algorithm ID
        _, node_offset = read_lp(node, node_offset)
        if node_offset != len(node):
            raise ValueError("rotation lineage node has trailing bytes")
        cert, cert_offset = read_lp(signed_data, 0)
        if cert_offset + 4 != len(signed_data):
            raise ValueError("rotation lineage signed data is malformed")
        certs.append(hashlib.sha256(cert).hexdigest())
    return certs


def parse_rotation_lineage(apk_path: Path) -> list[str]:
    """Return certificate SHA-256 values from v3/v3.1 rotation attributes."""
    data = apk_path.read_bytes()
    eocd = data.rfind(b"PK\x05\x06")
    if eocd < 0 or eocd + 22 > len(data):
        raise ValueError("APK has no ZIP end-of-central-directory record")
    cd_offset = struct.unpack_from("<I", data, eocd + 16)[0]
    if cd_offset < 24 or cd_offset > len(data):
        raise ValueError("APK central directory offset is invalid")
    footer = data[cd_offset - 24 : cd_offset]
    size = struct.unpack_from("<Q", footer, 0)[0]
    if footer[8:24] != APK_SIG_BLOCK_MAGIC:
        return []
    start = cd_offset - size - 8
    if start < 0 or start + 8 > len(data):
        raise ValueError("APK signing block size is invalid")
    if struct.unpack_from("<Q", data, start)[0] != size:
        raise ValueError("APK signing block size fields differ")
    pair_end = cd_offset - 24
    pairs: dict[int, bytes] = {}
    pos = start + 8
    while pos < pair_end:
        if pos + 12 > pair_end:
            raise ValueError("APK signing block pair is truncated")
        length = struct.unpack_from("<Q", data, pos)[0]
        if length < 4 or pos + 8 + length > pair_end:
            raise ValueError("APK signing block pair length is invalid")
        pair_id = struct.unpack_from("<I", data, pos + 8)[0]
        if pair_id in pairs:
            raise ValueError(f"duplicate APK signing block pair {pair_id:#x}")
        pairs[pair_id] = data[pos + 12 : pos + 8 + length]
        pos += 8 + length
    if pos != pair_end:
        raise ValueError("APK signing block pair alignment is invalid")

    lineage: set[str] = set()
    for scheme_id in (V3_SCHEME_ID, V3_1_SCHEME_ID):
        value = pairs.get(scheme_id)
        if value is None:
            continue
        signers_seq, end = read_lp(value, 0)
        if end != len(value):
            raise ValueError("v3 signer block has trailing bytes")
        signer_offset = 0
        while signer_offset < len(signers_seq):
            signer, signer_offset = read_lp(signers_seq, signer_offset)
            signed_data, offset = read_lp(signer, 0)
            if offset + 8 > len(signer):
                raise ValueError("v3 signer SDK range is truncated")
            offset += 8
            _, offset = read_lp(signer, offset)  # signatures
            _, offset = read_lp(signer, offset)  # public key
            if offset != len(signer):
                raise ValueError("signer block has trailing bytes")

            _, data_offset = read_lp(signed_data, 0)  # digests
            _, data_offset = read_lp(signed_data, data_offset)  # certificates
            if data_offset + 8 > len(signed_data):
                raise ValueError("v3 signed data is truncated")
            data_offset += 8
            attrs_seq, data_offset = read_lp(signed_data, data_offset)
            if data_offset != len(signed_data):
                raise ValueError("v3 signed data has trailing bytes")
            attr_offset = 0
            while attr_offset < len(attrs_seq):
                attr, attr_offset = read_lp(attrs_seq, attr_offset)
                if len(attr) < 4:
                    raise ValueError("signer attribute is truncated")
                if struct.unpack_from("<I", attr, 0)[0] == PROOF_OF_ROTATION_ATTR_ID:
                    lineage.update(parse_lineage(attr[4:]))
    return sorted(lineage)


SCHEME_RE = re.compile(r"^Verified using (v[\d.]+) scheme .*: (true|false)$")
SIGNERS_RE = re.compile(r"^Number of signers: (\d+)$")
CERT_RE = re.compile(
    r"^Signer(?: #\d+| \(minSdkVersion=(\d+), maxSdkVersion=(\d+)\))?"
    r" certificate SHA-256 digest: ([0-9a-fA-F:]+)$"
)


def parse_apksigner_output(text: str) -> dict:
    schemes: dict[str, bool] = {}
    signers: list[dict] = []
    number_of_signers = None
    for raw_line in text.splitlines():
        line = raw_line.strip()
        match = SCHEME_RE.match(line)
        if match:
            schemes[match.group(1)] = match.group(2) == "true"
            continue
        match = SIGNERS_RE.match(line)
        if match:
            number_of_signers = int(match.group(1))
            continue
        match = CERT_RE.match(line)
        if match:
            signers.append(
                {
                    "min_sdk": int(match.group(1)) if match.group(1) else None,
                    "max_sdk": int(match.group(2)) if match.group(2) else None,
                    "cert": normalize_sha256(match.group(3)),
                }
            )
    return {
        "schemes": schemes,
        "number_of_signers": number_of_signers,
        "signers": signers,
    }


def current_signer(parsed: dict) -> dict | None:
    signers = parsed["signers"]
    if not signers:
        return None
    return max(
        signers,
        key=lambda item: item["min_sdk"] if item["min_sdk"] is not None else -1,
    )


def parse_badging(text: str) -> dict:
    result = {
        "package": None,
        "version_code": None,
        "version_name": None,
        "min_sdk": None,
        "target_sdk": None,
        "native_code": [],
        "launchable_activity": False,
        "debuggable": False,
    }
    package_re = re.compile(
        r"^package: name='([^']+)' versionCode='(\d+)' versionName='([^']*)'"
    )
    for raw_line in text.splitlines():
        line = raw_line.strip()
        match = package_re.match(line)
        if match:
            result["package"] = match.group(1)
            result["version_code"] = int(match.group(2))
            result["version_name"] = match.group(3)
            continue
        if line.startswith("minSdkVersion:'"):
            result["min_sdk"] = int(line.split("'")[1])
        elif line.startswith("targetSdkVersion:'"):
            result["target_sdk"] = int(line.split("'")[1])
        elif line.startswith("native-code:"):
            result["native_code"] = re.findall(r"'([^']*)'", line)
        elif line.startswith("launchable-activity:"):
            result["launchable_activity"] = True
        elif line.startswith("application-debuggable"):
            result["debuggable"] = True
    return result


def parse_sha256sums(path: Path) -> dict[str, str]:
    result: dict[str, str] = {}
    for raw_line in path.read_text(encoding="utf-8").splitlines():
        line = raw_line.strip()
        if not line or line.startswith("#"):
            continue
        parts = line.split(None, 1)
        if len(parts) != 2 or not re.fullmatch(r"[0-9a-fA-F]{64}", parts[0]):
            raise ValueError(f"malformed SHA256SUMS line: {raw_line!r}")
        name = parts[1].removeprefix("*").strip()
        digest = parts[0].lower()
        if name in result:
            raise ValueError(f"duplicate SHA256SUMS entry: {name}")
        result[name] = digest
    return result


def parse_manifest_bytes(data: bytes) -> dict[str, str]:
    result: dict[str, str] = {}
    for raw_line in data.decode("utf-8").splitlines():
        line = raw_line.strip()
        if not line:
            continue
        if "=" not in line:
            raise ValueError(f"malformed SRM manifest line: {raw_line!r}")
        key, value = line.split("=", 1)
        if key in result:
            raise ValueError(f"duplicate SRM manifest key: {key}")
        result[key] = value
    return result


def verify_payload(apk_path: Path, sums_path: Path) -> dict:
    sums = parse_sha256sums(sums_path)
    if set(sums) != set(BINARIES):
        raise ValueError(
            "SHA256SUMS must list exactly the packaged SRM binaries: "
            f"missing={sorted(set(BINARIES) - set(sums))} "
            f"extra={sorted(set(sums) - set(BINARIES))}"
        )
    expected_files = BINARIES + SCRIPTS
    with zipfile.ZipFile(apk_path) as archive:
        names = archive.namelist()
        if len(names) != len(set(names)):
            raise ValueError("APK contains duplicate ZIP entries")
        name_set = set(names)
        manifest_entry = "assets/srm/manifest.txt"
        if manifest_entry not in name_set:
            raise ValueError("APK is missing assets/srm/manifest.txt")
        manifest = parse_manifest_bytes(archive.read(manifest_entry))
        if manifest.get("format") != "1":
            raise ValueError("SRM manifest format must be 1")
        if not manifest.get("srm_version"):
            raise ValueError("SRM manifest srm_version is missing")
        if manifest.get("files", "").split(",") != expected_files:
            raise ValueError("SRM manifest files list does not match the release contract")
        manager_code = manifest.get("manager_version_code")
        if not manager_code or not manager_code.isdigit():
            raise ValueError("SRM manifest manager_version_code is missing or invalid")

        expected_entries = {manifest_entry} | {
            f"assets/srm/{name}" for name in expected_files
        }
        actual_entries = {
            name for name in names if name.startswith("assets/srm/")
        }
        if actual_entries != expected_entries:
            raise ValueError(
                "APK assets/srm entries do not match the manifest file list: "
                f"missing={sorted(expected_entries - actual_entries)} "
                f"extra={sorted(actual_entries - expected_entries)}"
            )

        payload: dict[str, str] = {}
        for name in expected_files:
            digest = manifest.get(name)
            if not digest or not re.fullmatch(r"[0-9a-f]{64}", digest):
                raise ValueError(f"SRM manifest hash for {name} is missing or invalid")
            actual = hashlib.sha256(archive.read(f"assets/srm/{name}")).hexdigest()
            if actual != digest:
                raise ValueError(
                    f"packaged {name} hash {actual} does not match manifest {digest}"
                )
            if name in sums and digest != sums[name]:
                raise ValueError(
                    f"manifest hash for {name} {digest} does not match "
                    f"SHA256SUMS {sums[name]}"
                )
            payload[name] = actual
        return {
            "srm_version": manifest.get("srm_version"),
            "manager_version": manifest.get("manager_version"),
            "manager_version_code": manager_code,
            "files": payload,
        }


def verify_certificate_continuity(
    current_cert: str,
    installed_cert: str,
    lineage_certs: list[str],
) -> str:
    if current_cert == installed_cert:
        return "current certificate matches installed certificate"
    if installed_cert in lineage_certs:
        return "v3 proof-of-rotation lineage includes installed certificate"
    raise ValueError(
        f"current certificate {current_cert} differs from installed certificate "
        f"{installed_cert} and the v3 proof-of-rotation lineage does not include "
        "the installed certificate"
    )


def find_sdk_tool(name: str) -> str:
    sdk = None
    for env_name in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        candidate = Path(os.environ.get(env_name, ""))
        if candidate.is_dir():
            sdk = candidate
            break
    if sdk is not None:
        build_tools = sdk / "build-tools"
        if build_tools.is_dir():
            versions = sorted(
                build_tools.iterdir(),
                key=lambda path: [
                    int(part) if part.isdigit() else 0
                    for part in re.split(r"[^0-9]+", path.name)
                ],
            )
            for version in reversed(versions):
                tool = version / name
                if tool.is_file():
                    return str(tool)
    found = shutil.which(name)
    if found:
        return found
    raise FileNotFoundError(f"cannot find Android SDK tool {name}")


def run_tool(command: list[str]) -> tuple[int, str]:
    completed = subprocess.run(
        command, capture_output=True, text=True, encoding="utf-8", errors="replace"
    )
    return completed.returncode, (completed.stdout or "") + (completed.stderr or "")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", required=True, type=Path)
    parser.add_argument("--expected-cert-sha256", required=True)
    parser.add_argument("--installed-cert-sha256", required=True)
    parser.add_argument("--installed-version-code", type=int, default=74)
    parser.add_argument("--apksigner")
    parser.add_argument("--aapt2")
    parser.add_argument(
        "--sha256sums",
        type=Path,
        default=ROOT / "srm/prebuilt/android/SHA256SUMS",
    )
    parser.add_argument("--json-out", type=Path)
    args = parser.parse_args(argv)

    failures: list[str] = []
    report: dict = {
        "schema": "phantomsu-release-apk-verification-v1",
        "apk": str(args.apk),
        "expected_certificate_sha256": None,
        "installed_certificate_sha256": None,
        "installed_version_code": args.installed_version_code,
        "checks": {},
    }

    def fail(message: str) -> None:
        failures.append(message)

    try:
        expected_cert = normalize_sha256(args.expected_cert_sha256)
        installed_cert = normalize_sha256(args.installed_cert_sha256)
    except ValueError as exc:
        parser.error(str(exc))
    report["expected_certificate_sha256"] = expected_cert
    report["installed_certificate_sha256"] = installed_cert

    if not args.apk.is_file():
        parser.error(f"APK not found: {args.apk}")
    try:
        apksigner = args.apksigner or find_sdk_tool("apksigner")
        aapt2 = args.aapt2 or find_sdk_tool("aapt2")
    except FileNotFoundError as exc:
        parser.error(str(exc))

    # Metadata from the APK manifest.
    badging = {}
    version_code = None
    try:
        rc, badging_text = run_tool([aapt2, "dump", "badging", str(args.apk)])
        if rc != 0:
            fail(f"aapt2 dump badging failed (rc={rc})")
        badging = parse_badging(badging_text)
        report["badging"] = badging
        if badging["package"] != PACKAGE_NAME:
            fail(f"package name {badging['package']!r} is not {PACKAGE_NAME}")
        if badging["native_code"] != [EXPECTED_ABI]:
            fail(f"native-code {badging['native_code']} is not [{EXPECTED_ABI}]")
        if badging["min_sdk"] != EXPECTED_MIN_SDK:
            fail(f"minSdkVersion {badging['min_sdk']} is not {EXPECTED_MIN_SDK}")
        if badging["target_sdk"] != EXPECTED_TARGET_SDK:
            fail(f"targetSdkVersion {badging['target_sdk']} is not {EXPECTED_TARGET_SDK}")
        if not badging["launchable_activity"]:
            fail("APK has no launchable activity")
        if badging["debuggable"]:
            fail("production release APK must not be debuggable")
        version_code = badging["version_code"]
        report["version_code"] = version_code
        if version_code is None:
            fail("versionCode is missing")
        elif version_code <= args.installed_version_code:
            fail(
                f"versionCode {version_code} is not greater than installed "
                f"build {args.installed_version_code}"
            )
    except Exception as exc:  # noqa: BLE001 - report every gate failure
        fail(f"metadata check failed: {exc}")

    # Current platform range (API 33 / Android 13 device contract). The default
    # apksigner range covers API 33, and the workflow also verifies API 33.
    current_cert = None
    try:
        rc, text = run_tool([apksigner, "verify", "--verbose", "--print-certs", str(args.apk)])
        if rc != 0:
            fail(f"apksigner default verification failed (rc={rc}): {text.strip()[-400:]}")
        else:
            parsed = parse_apksigner_output(text)
            report["signature_default"] = {
                "schemes": parsed["schemes"],
                "number_of_signers": parsed["number_of_signers"],
                "signers": parsed["signers"],
            }
            if parsed["schemes"].get("v3") is not True:
                fail("APK Signature Scheme v3 verification is not true")
            if parsed["number_of_signers"] != 1:
                fail(f"expected one signer, got {parsed['number_of_signers']}")
            signer = current_signer(parsed)
            if signer is None:
                fail("apksigner output contains no signer certificate")
            else:
                current_cert = signer["cert"]
                if current_cert != expected_cert:
                    fail(
                        f"current signer certificate {current_cert} does not match "
                        f"expected {expected_cert}"
                    )
    except Exception as exc:  # noqa: BLE001
        fail(f"default signature verification failed: {exc}")

    # Verify the v2 block on the pre-v3 range. A production release carries both
    # v2 and v3; Android uses v3 on API 33+, and v2 is the required legacy block.
    try:
        rc, text = run_tool(
            [
                apksigner,
                "verify",
                "--verbose",
                "--print-certs",
                "--min-sdk-version",
                "24",
                "--max-sdk-version",
                "27",
                str(args.apk),
            ]
        )
        if rc != 0:
            fail(f"apksigner v2-range verification failed (rc={rc})")
        else:
            parsed_v2 = parse_apksigner_output(text)
            report["signature_v2_range"] = {
                "schemes": parsed_v2["schemes"],
                "number_of_signers": parsed_v2["number_of_signers"],
                "signers": parsed_v2["signers"],
            }
            if parsed_v2["schemes"].get("v2") is not True:
                fail("APK Signature Scheme v2 verification is not true")
            if parsed_v2["number_of_signers"] != 1:
                fail("v2-range verification does not have exactly one signer")
            signer = current_signer(parsed_v2)
            allowed = {expected_cert, installed_cert}
            if signer is None or signer["cert"] not in allowed:
                fail("v2-range signer certificate is neither expected nor installed")
    except Exception as exc:  # noqa: BLE001
        fail(f"v2-range signature verification failed: {exc}")

    # Check continuity to the installed build. A certificate rotation must carry
    # a v3/v3.1 proof-of-rotation lineage that includes the installed certificate.
    if current_cert is None:
        fail("cannot check certificate continuity without a current signer")
    else:
        try:
            if current_cert == installed_cert:
                report["continuity"] = verify_certificate_continuity(
                    current_cert, installed_cert, []
                )
            else:
                lineage = parse_rotation_lineage(args.apk)
                report["lineage_certificates"] = lineage
                report["continuity"] = verify_certificate_continuity(
                    current_cert, installed_cert, lineage
                )
        except Exception as exc:  # noqa: BLE001
            fail(f"certificate continuity check failed: {exc}")

    # Packaged SRM payload hashes against the in-APK manifest and SHA256SUMS.
    try:
        payload = verify_payload(args.apk, args.sha256sums)
        report["payload"] = {
            "srm_version": payload["srm_version"],
            "manager_version": payload["manager_version"],
            "manager_version_code": payload["manager_version_code"],
            "file_count": len(payload["files"]),
        }
        if version_code is not None and payload["manager_version_code"] != str(version_code):
            fail(
                f"manifest manager_version_code {payload['manager_version_code']} "
                f"does not match APK versionCode {version_code}"
            )
    except Exception as exc:  # noqa: BLE001
        fail(f"payload verification failed: {exc}")

    report["failures"] = failures
    report["status"] = "PASS" if not failures else "FAIL"
    if args.json_out:
        args.json_out.parent.mkdir(parents=True, exist_ok=True)
        args.json_out.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")

    if failures:
        for message in failures:
            print(f"FAIL: {message}", file=sys.stderr)
        print(f"RESULT: FAIL ({len(failures)} check(s))")
        return 1
    print(
        f"RESULT: PASS package={badging['package']} versionCode={report.get('version_code')} "
        f"cert={expected_cert} payload_files={report['payload']['file_count']}"
    )
    print(f"Continuity: {report.get('continuity')}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
