#!/usr/bin/env python3
"""Nightly registry-sweep regression issue filer (#127; design doc
§17.13 "nightly, non-blocking", §17.8 compatibility-matrix report/triage
contract).

The nightly-sweep workflow runs the RegistrySweepHarness against a cold
world and asserts the ``REGISTRY SWEEP OK`` proof line. When the lane
fails, this script collects the failure evidence and opens a
DEDUPLICATED GitHub issue: one open issue per title prefix ``Delta
sweep`` — a second failure the same night (or an unresolved one from a
prior night) does not stack issues.

Failsafe mirrors snapshots/compare_snapshots.py (#110): a FAILED dedup
lookup never creates an issue (alarm noise beats duplicate spam is a
judgment call this repo resolves toward "no duplicates" — the lookup is
the cheap guard, and a failed lookup is not proof of absence).

Local proof without repo noise: ``python3 sweep/file_regression_issue.py
--dry-run`` prints the would-be issue and exits 0.

Non-blocking for merges by construction: this runs only in the
nightly-sweep workflow, which is not part of the issue #5
required-context list.
"""

import json
import os
import subprocess
import sys
from datetime import datetime, timezone

SERVER_LOG = "server.log"
REPORT = "sweep-report.json"
HARDWARE = "hardware.txt"
ISSUE_TITLE_PREFIX = "Delta sweep"
PROOF_OK = "REGISTRY SWEEP OK"
PROOF_FAIL = "REGISTRY SWEEP FAIL"


def read_tail(path, limit=200):
    """Last `limit` lines of a file, or None when absent."""
    if not os.path.exists(path):
        return None
    try:
        with open(path, "r", encoding="utf-8", errors="replace") as handle:
            lines = handle.read().splitlines()
    except OSError:
        return None
    return "\n".join(lines[-limit:])


def failure_reason():
    """The sweep's own FAIL line, else the missing-OK-line diagnosis."""
    tail = read_tail(SERVER_LOG)
    if tail is None:
        return "server.log absent — the lane never reached the sweep (infra failure)"
    fail_lines = [line for line in tail.splitlines() if PROOF_FAIL in line]
    if fail_lines:
        return fail_lines[-1].strip()
    if any(PROOF_OK in line for line in tail.splitlines()):
        # The sweep proved OK; the workflow failed elsewhere (e.g. the
        # report-presence guard). Say so instead of blaming the sweep.
        return ("proof line %s present — the lane failed outside the sweep "
                "(workflow guard); see server.log" % PROOF_OK)
    return "proof line '%s' missing — the sweep did not complete; see server.log" % PROOF_OK


def report_summary():
    """The report's summary block, or an honest absence note."""
    if not os.path.exists(REPORT):
        return "sweep-report.json absent — the sweep never reached its report step"
    try:
        with open(REPORT, "r", encoding="utf-8") as handle:
            report = json.load(handle)
    except (OSError, json.JSONDecodeError) as exc:
        return "sweep-report.json unreadable: %s" % exc
    summary = report.get("summary", {})
    return json.dumps(summary, indent=2, sort_keys=True)


def hardware():
    tail = read_tail(HARDWARE, limit=50)
    return tail if tail else "hardware.txt absent"


def open_issue_count():
    """Dedup guard: open issues whose title carries the prefix.

    Returns None when the lookup itself fails — callers must then NOT
    create an issue (a failed lookup is not proof of absence).
    """
    repo = os.environ.get("GITHUB_REPOSITORY")
    if not repo:
        print("GITHUB_REPOSITORY unset — cannot dedup; skipping creation",
              file=sys.stderr)
        return None
    try:
        proc = subprocess.run(
            ["gh", "issue", "list", "--repo", repo,
             "--search", '"%s" in:title' % ISSUE_TITLE_PREFIX,
             "--state", "open", "--json", "number", "--jq", "length"],
            capture_output=True, text=True, timeout=60)
    except (OSError, subprocess.TimeoutExpired):
        return None
    if proc.returncode != 0:
        print("dedup lookup failed (rc=%d): %s" % (proc.returncode, proc.stderr.strip()),
              file=sys.stderr)
        return None
    try:
        return int(proc.stdout.strip())
    except ValueError:
        return None


def build_body():
    run_url = os.environ.get("RUN_URL", "(run URL unavailable)")
    body = []
    body.append("The nightly registry sweep lane failed (§33.15 checks 4-6; "
                "the compatibility-list triage input, :5263-5264).")
    body.append("")
    body.append("## Failure")
    body.append("")
    body.append("```")
    body.append(failure_reason())
    body.append("```")
    body.append("")
    body.append("## Report summary")
    body.append("")
    body.append("```json")
    body.append(report_summary())
    body.append("```")
    body.append("")
    body.append("## Evidence")
    body.append("")
    body.append("- Run: %s" % run_url)
    body.append("- Artifacts: `nightly-sweep-results` (server.log, sweep-report.json, "
                "server-latest.log)")
    body.append("- Dedup: one open issue per `%s` title prefix "
                "(sweep/file_regression_issue.py)" % ISSUE_TITLE_PREFIX)
    body.append("")
    body.append("## Hardware")
    body.append("")
    body.append("```")
    body.append(hardware())
    body.append("```")
    return "\n".join(body)


def main():
    dry_run = "--dry-run" in sys.argv[1:]
    title = "%s (%s)" % (ISSUE_TITLE_PREFIX,
                         datetime.now(timezone.utc).strftime("%Y-%m-%d"))
    body = build_body()
    if dry_run:
        print("DRY-RUN — would file issue:")
        print("title: %s" % title)
        print("---")
        print(body)
        return 0
    count = open_issue_count()
    if count is None:
        print("dedup lookup inconclusive — NOT creating an issue "
              "(failsafe: compare_snapshots.py precedent)", file=sys.stderr)
        return 0
    if count > 0:
        print("%d open '%s' issue(s) already — not filing a duplicate"
              % (count, ISSUE_TITLE_PREFIX))
        return 0
    try:
        proc = subprocess.run(
            ["gh", "issue", "create", "--title", title, "--body", body],
            capture_output=True, text=True, timeout=120)
    except (OSError, subprocess.TimeoutExpired) as exc:
        print("issue creation failed: %s" % exc, file=sys.stderr)
        return 1
    if proc.returncode != 0:
        print("issue creation failed (rc=%d): %s" % (proc.returncode, proc.stderr.strip()),
              file=sys.stderr)
        return 1
    print("filed: %s" % proc.stdout.strip())
    return 0


if __name__ == "__main__":
    sys.exit(main())