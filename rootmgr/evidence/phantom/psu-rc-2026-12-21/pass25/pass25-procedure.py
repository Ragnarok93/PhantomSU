#!/usr/bin/env python3
"""Pass-25 one-approved-run procedure for the isolated PhantomSU shortcut fixture pair."""
import argparse, hashlib, json, os, subprocess, sys, time
from datetime import datetime, timezone

HOST_PKG = "com.phantomsu.shortcutfixture"
TEST_PKG = "com.phantomsu.shortcutfixture.test"
MANAGER_PKG = "com.phantomsu.app"
RUNNER = "androidx.test.runner.AndroidJUnitRunner"
TEST_CLASS = "com.srm.manager.ui.FixtureRetryTest"
METHODS = ["callbackAllowsAnotherRetry", "timeoutAllowsAnotherRetry"]
HOST_REL = "app/build/outputs/apk/debug/app-debug.apk"
TEST_REL = "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
HOST_BYTES = 28346910
HOST_SHA = "76aa315e38bc37081320c9403c5c4f2999f7ad11e740c63d3658f1276f5d6a9f"
TEST_BYTES = 2514537
TEST_SHA = "af86d2e5990fc0f13256f26bf777c03a003a33f1be2df36ef55dc00db22b9c28"
MANAGER_SHA = "889dc2b640ccf2ae7318c8cba4e6b568c241cd8c80e7f722441d4ac6fd672477"
DEFAULT_ADB = r"C:\Users\Admin\AppData\Local\Android\Sdk\platform-tools\adb.exe"

def now():
    return datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")

def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1048576), b""):
            h.update(chunk)
    return h.hexdigest()

def run(cmd, timeout=180):
    try:
        p = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=timeout)
        return p.returncode, p.stdout.decode("utf-8", "replace"), p.stderr.decode("utf-8", "replace")
    except subprocess.TimeoutExpired as e:
        out = (e.stdout or b"").decode("utf-8", "replace")
        err = (e.stderr or b"").decode("utf-8", "replace")
        return 124, out, err + "\n[timeout]"

class Runner:
    def __init__(self, root, serial, adb):
        self.root = root
        self.serial = serial
        self.adb_path = adb
        self.evidence = os.path.join(root, "pass25-one-run")
        self.ops_path = os.path.join(self.evidence, "operations.txt")

    def log(self, text):
        line = "%s %s" % (now(), text)
        print(line)
        if os.path.isdir(self.evidence):
            with open(self.ops_path, "a", encoding="utf-8") as f:
                f.write(line + "\n")

    def adb(self, *args, timeout=120):
        return run([self.adb_path, "-s", self.serial] + list(args), timeout=timeout)

    def shell(self, command, timeout=120):
        return self.adb("shell", command, timeout=timeout)

    def check_cached(self, path, expected_bytes, expected_sha):
        if not os.path.isfile(path):
            return "missing: %s" % path
        size = os.path.getsize(path)
        if size != expected_bytes:
            return "size mismatch: %d != %d" % (size, expected_bytes)
        got = sha256_file(path)
        if got != expected_sha:
            return "sha256 mismatch: %s != %s" % (got, expected_sha)
        return None

    def device_props(self):
        props = {}
        for key, cmd in [("model", "getprop ro.product.model"), ("sdk", "getprop ro.build.version.sdk"), ("user", "am get-current-user")]:
            rc, out, err = self.shell(cmd)
            props[key] = out.strip() if rc == 0 else ""
            if rc != 0:
                props[key + "_error"] = err.strip()
        return props

    def installed(self, pkg):
        rc, out, err = self.shell("pm list packages %s" % pkg)
        if rc != 0:
            return None
        names = [l.strip().replace("package:", "") for l in out.splitlines() if l.strip().startswith("package:")]
        return pkg in names

    def package_digest(self, pkg):
        rc, out, err = self.shell("pm path %s" % pkg)
        if rc != 0:
            return None, "pm path failed: " + err.strip()
        path = None
        for line in out.splitlines():
            if line.strip().startswith("package:"):
                path = line.strip().split(":", 1)[1]
                break
        if not path:
            return None, "no package path"
        rc2, out2, err2 = self.shell("sha256sum '%s'" % path)
        if rc2 != 0:
            return None, "sha256sum failed: " + err2.strip()
        digest = out2.strip().split()[0] if out2.strip() else ""
        return digest, path

    def manager_state(self):
        if not self.installed(MANAGER_PKG):
            return {"present": False, "sha256": None}
        digest, _ = self.package_digest(MANAGER_PKG)
        return {"present": True, "sha256": digest}

    def shortcut_state(self):
        result = {}
        for pkg in (MANAGER_PKG, HOST_PKG):
            rc, out, err = self.shell("cmd shortcut get-shortcuts %s" % pkg)
            lines = [l.strip() for l in out.splitlines() if l.strip() and l.strip() != "Success"]
            result[pkg] = {"rc": rc, "entries": lines, "error": err.strip()}
        return result

    def preflight(self):
        problems = []
        info = {"time": now(), "read_only": True}
        findings = os.path.join(self.root, "FINDINGS-pass24.md")
        if not os.path.isdir(self.root):
            problems.append("root missing")
        if not os.path.isfile(findings):
            problems.append("FINDINGS-pass24.md missing")
        host_path = os.path.join(self.root, HOST_REL)
        test_path = os.path.join(self.root, TEST_REL)
        info["host_apk"] = host_path
        info["test_apk"] = test_path
        err = self.check_cached(host_path, HOST_BYTES, HOST_SHA)
        if err:
            problems.append("host APK: " + err)
        err = self.check_cached(test_path, TEST_BYTES, TEST_SHA)
        if err:
            problems.append("test APK: " + err)
        rc, out, err = self.adb("get-state")
        if rc != 0 or "device" not in out:
            problems.append("device not ready: " + (out + err).strip())
        else:
            info["device_state"] = "device"
        props = self.device_props()
        info["device"] = props
        if props.get("model") != "SM-G986U1":
            problems.append("wrong model: %r" % props.get("model"))
        if props.get("sdk") != "33":
            problems.append("wrong sdk: %r" % props.get("sdk"))
        if props.get("user") != "0":
            problems.append("wrong user: %r" % props.get("user"))
        info["fixture_present"] = self.installed(HOST_PKG)
        info["test_present"] = self.installed(TEST_PKG)
        if info["fixture_present"]:
            problems.append("fixture host already installed")
        if info["test_present"]:
            problems.append("fixture test already installed")
        mgr = self.manager_state()
        info["manager_before"] = mgr
        if not mgr["present"]:
            problems.append("Manager missing")
        elif mgr["sha256"] != MANAGER_SHA:
            problems.append("Manager digest changed: %r" % mgr["sha256"])
        info["shortcuts_before"] = self.shortcut_state()
        rc, out, err = self.shell("pm list instrumentation")
        info["instrumentation_present"] = [l.strip() for l in out.splitlines() if "shortcutfixture" in l]
        receipt = os.path.join(self.evidence, "receipt.json")
        result = os.path.join(self.evidence, "result.json")
        info["receipt_present"] = os.path.exists(receipt) or os.path.exists(result)
        if info["receipt_present"]:
            problems.append("earlier receipt present")
        info["problems"] = problems
        info["passed"] = not problems
        return info

    def install(self, apk, test_pkg=False):
        args = ["install", "--user", "0"]
        if test_pkg:
            args.append("-t")
        args.append(apk)
        return self.adb(*args, timeout=300)

    def parse_method_output(self, method, out):
        lines = out.splitlines()
        starts = successes = failures = 0
        current = None
        status_code = None
        for line in lines:
            s = line.strip()
            if s.startswith("INSTRUMENTATION_STATUS: test="):
                current = s.split("=", 1)[1].strip()
            elif s.startswith("INSTRUMENTATION_STATUS_CODE:"):
                try:
                    status_code = int(s.split(":", 1)[1].strip())
                except ValueError:
                    status_code = None
                if current == method and status_code == 1:
                    starts += 1
                if current == method and status_code == 0:
                    successes += 1
                if current == method and status_code not in (0, 1, -1, None):
                    failures += 1
        ok_one = any(("OK (1 test)" in line) for line in lines)
        code_minus_one = any(line.strip() == "INSTRUMENTATION_CODE: -1" for line in lines)
        return {"starts": starts, "successes": successes, "failures": failures,
                "ok_one_test": ok_one, "instrumentation_code_minus_one": code_minus_one,
                "passed": starts == 1 and successes == 1 and failures == 0 and ok_one and code_minus_one}

    def write_json(self, name, data):
        path = os.path.join(self.evidence, name)
        with open(path, "w", encoding="utf-8") as f:
            json.dump(data, f, indent=2, sort_keys=True)
            f.write("\n")

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", required=True)
    ap.add_argument("--serial", required=True)
    ap.add_argument("--run-approved-once", action="store_true")
    ap.add_argument("--adb", default=(os.path.join(os.environ["ANDROID_HOME"], "platform-tools", "adb.exe") if os.environ.get("ANDROID_HOME") else DEFAULT_ADB))
    args = ap.parse_args()
    r = Runner(os.path.abspath(args.root), args.serial, args.adb)
    pre = r.preflight()
    print(json.dumps({
        "mode": "run_approved_once" if args.run_approved_once else "read_only",
        "preflight": "passed" if pre["passed"] else "blocked",
        "callbackAllowsAnotherRetry": "not_run",
        "timeoutAllowsAnotherRetry": "not_run",
        "problems": pre["problems"],
        "device": pre["device"],
        "manager_before": pre["manager_before"],
    }, indent=2))
    if not pre["passed"]:
        print("PREFLIGHT BLOCKED", file=sys.stderr)
        return 1
    if not args.run_approved_once:
        print("preflight: passed (read_only)")
        return 0
    os.makedirs(r.evidence, exist_ok=True)
    r.log("run approved once; starting")
    receipt = {"started_at": now(), "host_pkg": HOST_PKG, "test_pkg": TEST_PKG,
               "host_apk_sha256": HOST_SHA, "test_apk_sha256": TEST_SHA,
               "manager_sha256_before": pre["manager_before"]["sha256"],
               "device": pre["device"], "methods": METHODS}
    r.write_json("receipt.json", receipt)
    data = {"started_at": receipt["started_at"], "preflight": pre, "install": {},
            "methods": {}, "cleanup": {}, "result": "incomplete"}
    installed_host = installed_test = False
    try:
        rc, out, err = r.install(os.path.join(args.root, HOST_REL))
        data["install"]["host"] = {"rc": rc, "stdout": out.strip(), "stderr": err.strip()}
        r.log("install host rc=%d" % rc)
        if rc != 0 or "Success" not in out:
            data["result"] = "install_failed"
            raise RuntimeError("host install failed")
        installed_host = True
        rc, out, err = r.install(os.path.join(args.root, TEST_REL), test_pkg=True)
        data["install"]["test"] = {"rc": rc, "stdout": out.strip(), "stderr": err.strip()}
        r.log("install test rc=%d" % rc)
        if rc != 0 or "Success" not in out:
            data["result"] = "install_failed"
            raise RuntimeError("test install failed")
        installed_test = True
        hd, hpath = r.package_digest(HOST_PKG)
        td, tpath = r.package_digest(TEST_PKG)
        rc, inst_out, inst_err = r.shell("pm list instrumentation")
        reg = [l.strip() for l in inst_out.splitlines() if "shortcutfixture" in l]
        data["installed"] = {
            "host": {"sha256": hd, "path": hpath, "matches": hd == HOST_SHA},
            "test": {"sha256": td, "path": tpath, "matches": td == TEST_SHA},
            "instrumentation": reg,
            "instrumentation_matches": any(("%s/%s" % (TEST_PKG, RUNNER)) in l and ("target=%s" % HOST_PKG) in l for l in reg)}
        if not data["installed"]["host"]["matches"] or not data["installed"]["test"]["matches"]:
            data["result"] = "installed_digest_mismatch"
            raise RuntimeError("installed digest mismatch")
        if not data["installed"]["instrumentation_matches"]:
            data["result"] = "instrumentation_registration_missing"
            raise RuntimeError("instrumentation registration missing")
        for method in METHODS:
            started = now()
            t0 = time.time()
            cmd = "am instrument -w -r -e class '%s#%s' %s/%s" % (TEST_CLASS, method, TEST_PKG, RUNNER)
            rc, out, err = r.shell(cmd, timeout=300)
            elapsed = round(time.time() - t0, 3)
            out_path = os.path.join(r.evidence, method + ".txt")
            with open(out_path, "w", encoding="utf-8") as f:
                f.write(out)
                if err:
                    f.write("\n--- stderr ---\n" + err)
            parsed = r.parse_method_output(method, out)
            parsed.update({"started_at": started, "duration_seconds": elapsed,
                           "exit_code": rc, "output_file": out_path})
            data["methods"][method] = parsed
            r.log("method %s passed=%s duration=%.3f" % (method, parsed["passed"], elapsed))
    except Exception as e:
        data["error"] = str(e)
        r.log("error: " + str(e))
    finally:
        cleanup = {"host": None, "test": None}
        if installed_test:
            td, _ = r.package_digest(TEST_PKG)
            if td == TEST_SHA:
                rc, out, err = r.adb("uninstall", TEST_PKG, timeout=180)
                cleanup["test"] = {"removed": rc == 0 and "Success" in out, "stdout": out.strip(), "stderr": err.strip()}
            else:
                cleanup["test"] = {"removed": False, "reason": "digest mismatch or missing before removal", "sha256": td}
        if installed_host:
            hd, _ = r.package_digest(HOST_PKG)
            if hd == HOST_SHA:
                rc, out, err = r.adb("uninstall", HOST_PKG, timeout=180)
                cleanup["host"] = {"removed": rc == 0 and "Success" in out, "stdout": out.strip(), "stderr": err.strip()}
            else:
                cleanup["host"] = {"removed": False, "reason": "digest mismatch or missing before removal", "sha256": hd}
        cleanup["fixture_absent_after"] = not r.installed(HOST_PKG)
        cleanup["test_absent_after"] = not r.installed(TEST_PKG)
        mgr_after = r.manager_state()
        cleanup["manager_after"] = mgr_after
        cleanup["manager_unchanged"] = mgr_after.get("sha256") == MANAGER_SHA
        cleanup["shortcuts_after"] = r.shortcut_state()
        data["cleanup"] = cleanup
        methods_ok = all(data.get("methods", {}).get(m, {}).get("passed") is True for m in METHODS)
        cleanup_ok = bool(cleanup["fixture_absent_after"] and cleanup["test_absent_after"] and cleanup["manager_unchanged"]
                          and (cleanup["host"] is None or cleanup["host"].get("removed"))
                          and (cleanup["test"] is None or cleanup["test"].get("removed")))
        if data.get("result") not in ("install_failed", "installed_digest_mismatch", "instrumentation_registration_missing"):
            if methods_ok and cleanup_ok:
                data["result"] = "passed"
            elif not methods_ok:
                data["result"] = "test_failed_or_incomplete"
            else:
                data["result"] = "cleanup_failed"
        data["methods_ok"] = methods_ok
        data["cleanup_ok"] = cleanup_ok
        data["finished_at"] = now()
        r.write_json("result.json", data)
        r.log("finished result=%s methods_ok=%s cleanup_ok=%s" % (data["result"], methods_ok, cleanup_ok))
    return 0 if data["result"] == "passed" else 2

if __name__ == "__main__":
    sys.exit(main())
