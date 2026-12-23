#!/usr/bin/env python3
"""Check Gradle's flat TEST-*.xml reports and Android lint XML.

Print a JSON summary and, if requested, write the same summary to --json-out.
A validation failure also produces JSON, with exit code 1.
"""
import argparse
from collections import Counter
import json
from pathlib import Path
import sys
import xml.etree.ElementTree as ET

REQUIRED_METHODS = {
    "hostRendersContent": "com.srm.manager.ui.HostSmokeComposeTest",
    "delayedCallbackArmsSecondRetry": "com.srm.manager.ui.ShortcutRetryComposeTest",
    "timeoutArmsSecondRetry": "com.srm.manager.ui.ShortcutRetryComposeTest",
    "lateCallbackForDismissedAttemptDoesNotAffectReopenedAttempt":
        "com.srm.manager.ui.ShortcutRetryComposeTest",
}


def read_report(path, tag):
    try:
        root = ET.parse(path).getroot()
    except ET.ParseError as error:
        raise ValueError(f"Malformed XML in {path}: {error}") from error
    if root.tag != tag:
        raise ValueError(f"Expected <{tag}> in {path}, got <{root.tag}>")
    return root


def parse_junit(directory, min_tests, min_suites):
    files = sorted(directory.glob("TEST-*.xml"))
    if not files:
        raise ValueError(f"No TEST-*.xml files found in {directory}")

    seen = set()
    counts = Counter()
    methods = Counter()
    for path in files:
        root = read_report(path, "testsuite")
        suite = root.get("name", "").strip()
        if not suite or suite in seen:
            raise ValueError(f"Missing or duplicate suite name {suite!r} in {path}")
        seen.add(suite)
        cases = root.findall("testcase")
        for field in ("tests", "failures", "errors", "skipped"):
            value = root.get(field, "")
            if not value.isdecimal():
                raise ValueError(f"Missing or invalid {field}={value!r} in {path}")
            count = int(value)
            if field == "tests" and count != len(cases):
                raise ValueError(f"Declared {count} tests but found {len(cases)} in {path}")
            if field != "tests" and count:
                raise ValueError(f"{field}={count} in {path}")
            counts[field] += count
        for case in cases:
            cls = case.get("classname", "").strip()
            method = case.get("name", "").strip()
            if not cls or not method:
                raise ValueError(f"Missing testcase class or name in {path}")
            for status in ("failure", "error", "skipped"):
                if case.find(status) is not None:
                    raise ValueError(f"{status} for {cls}.{method} in {path}")
            if REQUIRED_METHODS.get(method) == cls:
                methods[method] += 1

    for method, cls in REQUIRED_METHODS.items():
        if methods[method] != 1:
            raise ValueError(f"Expected {cls}.{method} once, found {methods[method]}")
    if counts["tests"] < min_tests or len(seen) < min_suites:
        raise ValueError(f"Found {counts['tests']} tests in {len(seen)} suites, "
                         f"expected at least {min_tests} in {min_suites}")
    return {
        "files": len(files),
        "suites": len(seen),
        **counts,
        "required_methods": {m: methods[m] for m in REQUIRED_METHODS},
    }


def parse_lint(path):
    root = read_report(path, "issues")
    by_id = Counter()
    locations = Counter()
    levels = Counter()
    for issue in root:
        key = issue.get("id", "").strip()
        level = issue.get("severity", "").strip().lower()
        if issue.tag != "issue" or not key:
            raise ValueError(f"Malformed lint issue in {path}")
        if level in ("fatal", "error"):
            raise ValueError(f"Lint {level}: {key} in {path}")
        if level not in ("warning", "hint", "information", "informational"):
            raise ValueError(f"Unknown severity {level!r} for {key} in {path}")
        by_id[key] += 1
        levels[level] += 1
        location = issue.find("location")
        file = location.get("file") if location is not None else None
        line = location.get("line") if location is not None else None
        locations[key, file, line] += 1
    return {
        "total": sum(levels.values()),
        "errors": 0,
        "warnings": levels["warning"],
        "hints": levels["hint"],
        "by_id": dict(by_id),
    }, locations


def validate(args):
    if args.min_tests < 1 or args.min_suites < 1:
        raise ValueError("Test and suite minimums must be positive")
    junit = parse_junit(args.junit, args.min_tests, args.min_suites)
    lint, locations = parse_lint(args.lint)
    result = {"status": "PASS", "junit": junit, "lint": lint}
    if args.baseline_lint:
        base, before = parse_lint(args.baseline_lint)

        def sort_key(item):
            return tuple(value or "" for value in item)

        result["lint_delta"] = {
            "warnings": lint["warnings"] - base["warnings"],
            "hints": lint["hints"] - base["hints"],
            "added_issue_ids": sorted(lint["by_id"].keys() - base["by_id"].keys()),
            "removed_issue_ids": sorted(base["by_id"].keys() - lint["by_id"].keys()),
            "added_locations": sorted(locations - before, key=sort_key),
            "removed_locations": sorted(before - locations, key=sort_key),
        }
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--junit", type=Path, required=True, help="Gradle test XML directory")
    parser.add_argument("--lint", type=Path, required=True, help="Android lint XML file")
    parser.add_argument("--min-tests", type=int, default=356)
    parser.add_argument("--min-suites", type=int, default=57)
    parser.add_argument("--json-out", type=Path)
    parser.add_argument("--baseline-lint", type=Path, help="Baseline lint XML for delta")
    args = parser.parse_args()
    try:
        result = validate(args)
    except (ValueError, OSError, LookupError) as error:
        result = {"status": "FAIL", "reason": str(error)}

    text = json.dumps(result, indent=2)
    if args.json_out:
        try:
            args.json_out.parent.mkdir(parents=True, exist_ok=True)
            args.json_out.write_text(text + "\n", encoding="utf-8")
        except OSError as error:
            print(json.dumps({"status": "FAIL", "reason": str(error), "validation": result}))
            return 1
    print(text)
    return 0 if result["status"] == "PASS" else 1


if __name__ == "__main__":
    sys.exit(main())
