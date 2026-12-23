#!/usr/bin/env python3
"""Validate PhantomSU Manager test and lint reports.

Exits 0 on success, 1 on any validation failure. Prints a JSON summary to
stdout (or --json-out). Expects Gradle's flat TEST-*.xml files in --junit and
one Android lint XML file in --lint.
"""
import argparse
import glob
import json
import os
import sys
import xml.etree.ElementTree as ET

REQUIRED_METHODS = [
    "hostRendersContent",
    "delayedCallbackArmsSecondRetry",
    "timeoutArmsSecondRetry",
    "lateCallbackForDismissedAttemptDoesNotAffectReopenedAttempt",
]

def fail(msg):
    print(json.dumps({"status": "FAIL", "reason": msg}, indent=2))
    sys.exit(1)

def parse_junit(junit_dir):
    files = sorted(glob.glob(os.path.join(junit_dir, "TEST-*.xml")))
    if not files:
        fail("no TEST-*.xml files found in " + junit_dir)
    total_tests = 0
    total_failures = 0
    total_errors = 0
    total_skipped = 0
    suites = 0
    method_counts = {}
    for path in files:
        try:
            tree = ET.parse(path)
        except ET.ParseError as e:
            fail("malformed JUnit XML: %s (%s)" % (path, e))
        root = tree.getroot()
        if root.tag != "testsuite":
            fail("unexpected JUnit root element %r in %s" % (root.tag, path))
        try:
            tests = int(root.get("tests", "0"))
            failures = int(root.get("failures", "0"))
            errors = int(root.get("errors", "0"))
            skipped = int(root.get("skipped", "0"))
        except ValueError as e:
            fail("non-integer count attribute in %s: %s" % (path, e))
        suites += 1
        total_tests += tests
        total_failures += failures
        total_errors += errors
        total_skipped += skipped
        # validate declared counts against actual testcase nodes
        cases = root.findall("testcase")
        if len(cases) != tests:
            fail("declared tests=%d but %d testcase nodes in %s" % (tests, len(cases), path))
        for case in cases:
            name = case.get("name")
            if name is None:
                fail("testcase without name in %s" % path)
            method_counts[name] = method_counts.get(name, 0) + 1
            if case.find("failure") is not None or case.find("error") is not None:
                fail("failed/errored test %s in %s" % (name, path))
            if case.find("skipped") is not None:
                fail("skipped test %s in %s" % (name, path))
    return {
        "files": len(files),
        "suites": suites,
        "tests": total_tests,
        "failures": total_failures,
        "errors": total_errors,
        "skipped": total_skipped,
        "method_counts": method_counts,
    }

def parse_lint(lint_path):
    if not os.path.isfile(lint_path):
        fail("lint file not found: " + lint_path)
    try:
        tree = ET.parse(lint_path)
    except ET.ParseError as e:
        fail("malformed lint XML: %s (%s)" % (lint_path, e))
    root = tree.getroot()
    issues = []
    # Android lint XML: <issues> with <issue id=... severity=...> and <location file=... line=.../>
    for issue in root.iter("issue"):
        loc = issue.find("location")
        issues.append({
            "id": issue.get("id"),
            "severity": issue.get("severity"),
            "message": issue.get("message"),
            "file": loc.get("file") if loc is not None else None,
            "line": loc.get("line") if loc is not None else None,
        })
    errors = [i for i in issues if (i["severity"] or "").lower() == "error"]
    warnings = [i for i in issues if (i["severity"] or "").lower() == "warning"]
    hints = [i for i in issues if (i["severity"] or "").lower() == "hint"]
    if errors:
        fail("lint has %d error(s): %s" % (len(errors), errors[0]["message"]))
    # delta by issue id + location
    by_key = {}
    for i in issues:
        key = (i["id"], i["file"], i["line"])
        by_key[key] = by_key.get(key, 0) + 1
    return {
        "path": lint_path,
        "total": len(issues),
        "errors": len(errors),
        "warnings": len(warnings),
        "hints": len(hints),
        "by_id": {},
        "by_key": by_key,
    }

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--junit", required=True, help="directory of flat TEST-*.xml files")
    ap.add_argument("--lint", required=True, help="Android lint XML file")
    ap.add_argument("--min-tests", type=int, default=356)
    ap.add_argument("--min-suites", type=int, default=57)
    ap.add_argument("--json-out", default=None)
    ap.add_argument("--baseline-lint", default=None, help="baseline lint XML for delta")
    args = ap.parse_args()

    junit = parse_junit(args.junit)
    lint = parse_lint(args.lint)

    # lint by-id counts
    # recompute from file for by_id
    tree = ET.parse(args.lint)
    by_id = {}
    for issue in tree.getroot().iter("issue"):
        by_id[issue.get("id")] = by_id.get(issue.get("id"), 0) + 1
    lint["by_id"] = by_id

    # required methods exactly once
    for m in REQUIRED_METHODS:
        c = junit["method_counts"].get(m, 0)
        if c != 1:
            fail("required method %s executed %d time(s), expected 1" % (m, c))

    if junit["tests"] < args.min_tests:
        fail("test count %d below minimum %d" % (junit["tests"], args.min_tests))
    if junit["suites"] < args.min_suites:
        fail("suite count %d below minimum %d" % (junit["suites"], args.min_suites))
    if junit["failures"] or junit["errors"] or junit["skipped"]:
        fail("failures=%d errors=%d skipped=%d" % (
            junit["failures"], junit["errors"], junit["skipped"]))

    result = {
        "status": "PASS",
        "junit": {
            "files": junit["files"],
            "suites": junit["suites"],
            "tests": junit["tests"],
            "failures": junit["failures"],
            "errors": junit["errors"],
            "skipped": junit["skipped"],
            "required_methods": {m: junit["method_counts"].get(m, 0) for m in REQUIRED_METHODS},
        },
        "lint": {
            "total": lint["total"],
            "errors": lint["errors"],
            "warnings": lint["warnings"],
            "hints": lint["hints"],
            "by_id": lint["by_id"],
        },
    }

    if args.baseline_lint:
        base = parse_lint(args.baseline_lint)
        base_tree = ET.parse(args.baseline_lint)
        base_by_id = {}
        for issue in base_tree.getroot().iter("issue"):
            base_by_id[issue.get("id")] = base_by_id.get(issue.get("id"), 0) + 1
        added_ids = sorted(set(lint["by_id"]) - set(base_by_id))
        removed_ids = sorted(set(base_by_id) - set(lint["by_id"]))
        # location-level delta
        base_keys = base["by_key"]
        cur_keys = lint["by_key"]
        added_loc = sorted(k for k in cur_keys if cur_keys[k] > base_keys.get(k, 0))
        removed_loc = sorted(k for k in base_keys if base_keys[k] > cur_keys.get(k, 0))
        result["lint_delta"] = {
            "warnings": lint["warnings"] - base["warnings"],
            "hints": lint["hints"] - base["hints"],
            "added_issue_ids": added_ids,
            "removed_issue_ids": removed_ids,
            "added_locations": added_loc,
            "removed_locations": removed_loc,
        }

    out = json.dumps(result, indent=2)
    print(out)
    if args.json_out:
        with open(args.json_out, "w") as f:
            f.write(out + "\n")
    sys.exit(0)

if __name__ == "__main__":
    main()
