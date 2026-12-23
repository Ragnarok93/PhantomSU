#!/usr/bin/env python3
"""Synthetic fixtures for PhantomSU-Report-Check.py."""
import os
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET

CHECKER = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))),
                       "PhantomSU-Report-Check.py")

def write_junit(directory, suite_name, cases, skipped_names=()):
    os.makedirs(directory, exist_ok=True)
    root = ET.Element("testsuite", name=suite_name, tests=str(len(cases)),
                      failures="0", errors="0", skipped=str(len(skipped_names)),
                      time="1.0")
    for name in cases:
        tc = ET.SubElement(root, "testcase", classname="com.example.Test", name=name, time="0.1")
        if name in skipped_names:
            ET.SubElement(tc, "skipped")
    ET.ElementTree(root).write(os.path.join(directory, "TEST-%s.xml" % suite_name),
                              encoding="utf-8")

def write_lint(path, issues):
    root = ET.Element("issues")
    for sev, iid in issues:
        iss = ET.SubElement(root, "issue", id=iid, severity=sev, message="msg")
        ET.SubElement(iss, "location", file="a.kt", line="1")
    ET.ElementTree(root).write(path, encoding="utf-8")

def make_passing_junit(jd, skipped_names=()):
    cases0 = ["hostRendersContent", "delayedCallbackArmsSecondRetry",
              "timeoutArmsSecondRetry",
              "lateCallbackForDismissedAttemptDoesNotAffectReopenedAttempt"]
    cases0 += ["extra%d" % i for i in range(349)]
    write_junit(jd, "Suite0", cases0, skipped_names=set(skipped_names) & set(cases0))
    for i in range(1, 57):
        write_junit(jd, "Suite%d" % i, ["dummy%d" % i])

def run_checker(junit_dir, lint_path):
    r = subprocess.run([sys.executable, CHECKER, "--junit", junit_dir, "--lint", lint_path],
                       capture_output=True, text=True)
    return r.returncode, r.stdout, r.stderr

def case(name, fn):
    try:
        fn()
        print("PASS:", name)
    except AssertionError as e:
        print("FAIL:", name, "-", e)
        sys.exit(1)

def t_pass():
    d = tempfile.mkdtemp()
    jd = os.path.join(d, "junit")
    make_passing_junit(jd)
    lp = os.path.join(d, "lint.xml")
    write_lint(lp, [("warning", "W1")] * 69 + [("hint", "H1")] * 9)
    rc, _, _ = run_checker(jd, lp)
    assert rc == 0, "expected pass got %d" % rc

def t_missing():
    d = tempfile.mkdtemp()
    jd = os.path.join(d, "junit")
    os.makedirs(jd)
    lp = os.path.join(d, "lint.xml")
    write_lint(lp, [("warning", "W1")])
    rc, _, _ = run_checker(jd, lp)
    assert rc != 0, "expected fail for missing reports"

def t_malformed():
    d = tempfile.mkdtemp()
    jd = os.path.join(d, "junit")
    os.makedirs(jd)
    with open(os.path.join(jd, "TEST-bad.xml"), "w") as f:
        f.write("<testsuite tests='1'><testcase name='x'></testcase>")
    lp = os.path.join(d, "lint.xml")
    write_lint(lp, [("warning", "W1")])
    rc, _, _ = run_checker(jd, lp)
    assert rc != 0, "expected fail for malformed XML"

def t_skipped():
    d = tempfile.mkdtemp()
    jd = os.path.join(d, "junit")
    make_passing_junit(jd, skipped_names={"timeoutArmsSecondRetry"})
    lp = os.path.join(d, "lint.xml")
    write_lint(lp, [("warning", "W1")] * 69 + [("hint", "H1")] * 9)
    rc, _, _ = run_checker(jd, lp)
    assert rc != 0, "expected fail for skipped required method"

def t_duplicate():
    d = tempfile.mkdtemp()
    jd = os.path.join(d, "junit")
    cases0 = ["hostRendersContent", "delayedCallbackArmsSecondRetry",
              "timeoutArmsSecondRetry", "hostRendersContent"]
    cases0 += ["extra%d" % i for i in range(349)]
    write_junit(jd, "Suite0", cases0)
    for i in range(1, 57):
        write_junit(jd, "Suite%d" % i, ["dummy%d" % i])
    lp = os.path.join(d, "lint.xml")
    write_lint(lp, [("warning", "W1")] * 69 + [("hint", "H1")] * 9)
    rc, _, _ = run_checker(jd, lp)
    assert rc != 0, "expected fail for missing lateCallback method"

def t_lint_error():
    d = tempfile.mkdtemp()
    jd = os.path.join(d, "junit")
    make_passing_junit(jd)
    lp = os.path.join(d, "lint.xml")
    write_lint(lp, [("error", "E1")])
    rc, _, _ = run_checker(jd, lp)
    assert rc != 0, "expected fail for lint error"

case("passing baseline", t_pass)
case("missing reports", t_missing)
case("malformed xml", t_malformed)
case("skipped required method", t_skipped)
case("duplicate replacing method", t_duplicate)
case("lint error", t_lint_error)
print("All report-check fixtures passed.")
