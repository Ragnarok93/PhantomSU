#!/usr/bin/env python3
"""Unit tests for tools/verify_release_apk.py (no device or signing key)."""
import hashlib
import importlib.util
import struct
import tempfile
import unittest
import zipfile
from pathlib import Path

SCRIPT = Path(__file__).resolve().parent / "verify_release_apk.py"
SPEC = importlib.util.spec_from_file_location("verify_release_apk", SCRIPT)
MODULE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(MODULE)


def lp(data: bytes) -> bytes:
    return struct.pack("<I", len(data)) + data


def make_lineage(certs: list[bytes]) -> bytes:
    value = struct.pack("<I", 1)
    for cert in certs:
        signed = lp(cert) + struct.pack("<I", 0x0103)
        node = lp(signed) + struct.pack("<II", 0, 0x0103) + lp(b"sig")
        value += lp(node)
    return value


def make_signer_block(
    certs: list[bytes],
    lineage_certs=None,
    min_sdk=24,
    max_sdk=0x7FFFFFFF,
) -> bytes:
    certs_seq = b"".join(lp(cert) for cert in certs)
    digests = lp(lp(b"digest"))
    attrs_seq = b""
    if lineage_certs:
        attr_value = struct.pack("<I", MODULE.PROOF_OF_ROTATION_ATTR_ID) + make_lineage(
            lineage_certs
        )
        attrs_seq = lp(attr_value)
    signed_data = (
        lp(digests)
        + lp(certs_seq)
        + struct.pack("<II", min_sdk, max_sdk)
        + lp(attrs_seq)
    )
    signer = (
        lp(signed_data)
        + struct.pack("<II", min_sdk, max_sdk)
        + lp(b"signature")
        + lp(b"publickey")
    )
    return lp(lp(signer))


def make_fake_apk(pairs: list[tuple[int, bytes]]) -> bytes:
    pair_bytes = b"".join(
        struct.pack("<QI", 4 + len(value), pair_id) + value
        for pair_id, value in pairs
    )
    size = len(pair_bytes) + 24
    block = (
        struct.pack("<Q", size)
        + pair_bytes
        + struct.pack("<Q", size)
        + MODULE.APK_SIG_BLOCK_MAGIC
    )
    prefix = b"fake-zip-prefix"
    cd_offset = len(prefix) + len(block)
    eocd = b"PK\x05\x06" + b"\x00" * 12 + struct.pack("<I", cd_offset) + b"\x00\x00"
    return prefix + block + b"PK\x01\x02central" + eocd


def sha(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


class VerifyReleaseApkTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)

    def test_normalize_sha256(self):
        digest = "AB:" * 31 + "CD"
        self.assertEqual(MODULE.normalize_sha256(digest), "ab" * 31 + "cd")
        with self.assertRaises(ValueError):
            MODULE.normalize_sha256("not-a-digest")

    def test_parse_lineage(self):
        old_cert, new_cert = b"old-cert", b"new-cert"
        value = make_lineage([old_cert, new_cert])
        self.assertEqual(MODULE.parse_lineage(value), [sha(old_cert), sha(new_cert)])
        with self.assertRaises(ValueError):
            MODULE.parse_lineage(struct.pack("<I", 2) + b"bad")

    def test_parse_rotation_lineage(self):
        old_cert, new_cert = b"old-cert", b"new-cert"
        v3 = make_signer_block([old_cert], min_sdk=24, max_sdk=32)
        v31 = make_signer_block(
            [new_cert], [old_cert, new_cert], min_sdk=33, max_sdk=0x7FFFFFFF
        )
        apk = self.root / "rotated.apk"
        apk.write_bytes(
            make_fake_apk(
                [
                    (MODULE.V3_SCHEME_ID, v3),
                    (MODULE.V3_1_SCHEME_ID, v31),
                ]
            )
        )
        self.assertEqual(
            MODULE.parse_rotation_lineage(apk),
            sorted([sha(old_cert), sha(new_cert)]),
        )

        plain_apk = self.root / "plain.apk"
        plain_apk.write_bytes(
            make_fake_apk([(MODULE.V3_SCHEME_ID, make_signer_block([old_cert]))])
        )
        self.assertEqual(MODULE.parse_rotation_lineage(plain_apk), [])

    def test_parse_apksigner_output(self):
        text = """\
Verifies
Verified using v1 scheme (JAR signing): false
Verified using v2 scheme (APK Signature Scheme v2): false
Verified using v3 scheme (APK Signature Scheme v3): true
Verified using v3.1 scheme (APK Signature Scheme v3.1): true
Verified using v4 scheme (APK Signature Scheme v4): false
Number of signers: 1
Signer (minSdkVersion=33, maxSdkVersion=2147483647) certificate DN: CN=New
Signer (minSdkVersion=33, maxSdkVersion=2147483647) certificate SHA-256 digest: 1111111111111111111111111111111111111111111111111111111111111111
Signer (minSdkVersion=24, maxSdkVersion=32) certificate DN: CN=Old
Signer (minSdkVersion=24, maxSdkVersion=32) certificate SHA-256 digest: 2222222222222222222222222222222222222222222222222222222222222222
"""
        parsed = MODULE.parse_apksigner_output(text)
        self.assertTrue(parsed["schemes"]["v3"])
        self.assertTrue(parsed["schemes"]["v3.1"])
        self.assertEqual(parsed["number_of_signers"], 1)
        self.assertEqual(
            MODULE.current_signer(parsed)["cert"],
            "1" * 64,
        )

    def test_parse_badging(self):
        text = """\
package: name='com.phantomsu.app' versionCode='75' versionName='0.1' platformBuildVersionName='17'
minSdkVersion:'31'
targetSdkVersion:'37'
launchable-activity: name='com.ghostlock.app.ui.MainActivity'  label='' icon=''
native-code: 'arm64-v8a'
"""
        parsed = MODULE.parse_badging(text)
        self.assertEqual(parsed["package"], "com.phantomsu.app")
        self.assertEqual(parsed["version_code"], 75)
        self.assertEqual(parsed["min_sdk"], 31)
        self.assertEqual(parsed["target_sdk"], 37)
        self.assertEqual(parsed["native_code"], ["arm64-v8a"])
        self.assertTrue(parsed["launchable_activity"])
        self.assertFalse(parsed["debuggable"])
        debug = MODULE.parse_badging(text + "application-debuggable\n")
        self.assertTrue(debug["debuggable"])

    def test_certificate_continuity(self):
        installed = "a" * 64
        other = "b" * 64
        self.assertEqual(
            MODULE.verify_certificate_continuity(installed, installed, []),
            "current certificate matches installed certificate",
        )
        self.assertIn(
            "lineage includes",
            MODULE.verify_certificate_continuity(other, installed, [installed]),
        )
        with self.assertRaises(ValueError):
            MODULE.verify_certificate_continuity(other, installed, [])
        with self.assertRaises(ValueError):
            MODULE.verify_certificate_continuity(other, installed, ["c" * 64])

    def _write_payload_fixture(self, tamper=None):
        binaries = MODULE.BINARIES
        scripts = MODULE.SCRIPTS
        contents = {name: f"binary {name}".encode() for name in binaries}
        contents.update({name: f"script {name}".encode() for name in scripts})
        manifest_lines = [
            "format=1",
            "srm_version=0.4.0",
            "manager_version=0.1",
            "manager_version_code=75",
        ]
        for name in binaries + scripts:
            manifest_lines.append(f"{name}={sha(contents[name])}")
        manifest_lines.append("files=" + ",".join(binaries + scripts))
        sums_path = self.root / "SHA256SUMS"
        sums_path.write_text(
            "".join(f"{sha(contents[name])}  {name}\n" for name in binaries),
            encoding="utf-8",
        )
        apk_path = self.root / "payload.apk"
        with zipfile.ZipFile(apk_path, "w") as archive:
            for name in binaries + scripts:
                data = contents[name]
                if tamper == name:
                    data += b"tampered"
                archive.writestr(f"assets/srm/{name}", data)
            archive.writestr("assets/srm/manifest.txt", "\n".join(manifest_lines) + "\n")
        return apk_path, sums_path

    def test_verify_payload_pass_and_failures(self):
        apk, sums = self._write_payload_fixture()
        payload = MODULE.verify_payload(apk, sums)
        self.assertEqual(payload["manager_version_code"], "75")
        self.assertEqual(len(payload["files"]), len(MODULE.BINARIES) + len(MODULE.SCRIPTS))

        tampered_apk, sums = self._write_payload_fixture(tamper="srm")
        with self.assertRaisesRegex(ValueError, "does not match manifest"):
            MODULE.verify_payload(tampered_apk, sums)

        bad_sums = self.root / "bad-sums.txt"
        bad_sums.write_text("0" * 64 + "  srmd\n", encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "must list exactly"):
            MODULE.verify_payload(apk, bad_sums)

    def test_verify_payload_extra_asset(self):
        apk, sums = self._write_payload_fixture()
        with zipfile.ZipFile(apk, "a") as archive:
            archive.writestr("assets/srm/extra.bin", b"extra")
        with self.assertRaisesRegex(ValueError, "do not match the manifest"):
            MODULE.verify_payload(apk, sums)

    def test_parse_sha256sums_rejects_malformed_and_duplicate(self):
        path = self.root / "sums"
        path.write_text("bad line\n", encoding="utf-8")
        with self.assertRaises(ValueError):
            MODULE.parse_sha256sums(path)
        path.write_text("a" * 64 + "  x\n" + "b" * 64 + "  x\n", encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "duplicate"):
            MODULE.parse_sha256sums(path)


if __name__ == "__main__":
    unittest.main()
