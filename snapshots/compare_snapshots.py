#!/usr/bin/env python3
"""Nightly preview snapshot baseline comparison (#110; design doc §17.13,
§19, §17.14).

Reads the snapshot PNG the client smoke lane collected
(adapter/run/client/snapshot-preview.png, written by the gated
ClientSnapshotHarness through the vanilla Screenshot.grab path), compares
it against the committed baseline (snapshots/preview-baseline.png) and
exits non-zero only for a CONFIRMED same-hardware-class pixel regression —
it then opens a deduplicated GitHub issue with the numbers attached.

Semantics mirror benchmarks/compare_baseline.py (#71), including the
§17.14 hardware-class guard:

- baseline absent (meta or PNG) → "recording": the night recorded a
  candidate; commit the PNG + snapshots/baseline.json through a reviewed
  PR (§27.4 pattern) to activate comparisons. Exit 0.
- snapshot PNG absent → infra failure. Exit 1 (the workflow already
  asserts the CLIENT SNAPSHOT OK proof line; this is belt-and-braces).
- different CPU class (or unrecorded baseline CPU) → "informational":
  dimensions and diff are recorded, thresholds are NOT enforced, no
  issue is created, exit 0 (alarm noise otherwise — software-GL output
  is not comparable across silicon).
- same class: dimension drift or diffPct > TOLERANCE_PCT → regression →
  issue (created ONLY after a successful lookup confirms none is open;
  a failed lookup warns and skips creation) + exit 1.

Non-blocking for merges by construction: this runs only in the nightly
preview workflow, which is not part of the issue #5 required-context
list.
"""

import json
import os
import subprocess
import sys
from datetime import datetime, timezone

# Reuse the benchmark gate's hardware-class logic (#71) so both nightlies
# classify runner silicon identically. compare_baseline.py defines its
# module-level constants and functions only (main is __name__-guarded).
sys.path.insert(0, os.path.join(
    os.path.dirname(os.path.abspath(__file__)), "..", "benchmarks"))
from compare_baseline import (  # noqa: E402
    extract_nightly_cpu,
    hardware_class_reason,
    same_hardware_class,
)

SNAPSHOT = "adapter/run/client/snapshot-preview.png"
BASELINE_PNG = "snapshots/preview-baseline.png"
BASELINE_META = "snapshots/baseline.json"
SUMMARY = "snapshot-summary.json"
HARDWARE = "hardware.txt"
ISSUE_TITLE_PREFIX = "Nightly preview regression"

# §17.14's noise caveat, measured: identical CPU class ⇒ identical
# llvmpipe code path, but rendered frames are not tick-exact — the
# animated water/sky phase rides the render clock and harness
# convergence pacing varies a few ticks between runs. Two pristine
# local runs of the anchored harness (2026-12-12) differ in 1.74% of
# pixels at mean 0.04/255 — phase jitter, not content. A real preview
# regression changes orders of magnitude more: the pre-fix viewpoint
# lottery alone moved 57-88% of pixels, and a missing ghost mesh moves
# 5-15% (the box surface is a large frame fraction). 3.0 absorbs the
# measured noise with headroom and still fails content regressions by
# a wide margin; the workflow's quads/bytes greps keep structural
# coverage independent of pixels.
TOLERANCE_PCT = 3.0


def pixel_diff_pct(snapshot_path, baseline_path):
    """Percent of pixels differing in ANY channel, or (None, sizes) on
    a dimension mismatch. Requires Pillow (the workflow installs it)."""
    from PIL import Image

    with Image.open(snapshot_path) as a, Image.open(baseline_path) as b:
        if a.size != b.size:
            return None, a.size, b.size
        da = a.convert("RGB").tobytes()
        db = b.convert("RGB").tobytes()
        n = a.size[0] * a.size[1]
        diff = 0
        for i in range(0, len(da), 3):
            if da[i] != db[i] or da[i + 1] != db[i + 1] or da[i + 2] != db[i + 2]:
                diff += 1
        return diff * 100.0 / n, a.size, b.size


def file_issue(summary, regressions, hardware, baseline_meta, run_url):
    """Deduplicated issue filing — mirrors compare_baseline.py exactly:
    create ONLY after a successful lookup confirms nothing is open."""
    body = [
        "The nightly preview lane (§17.13) failed: the collected snapshot "
        "regressed against the committed baseline.",
        "",
        "| Measure | Baseline | Nightly | Tolerance |",
        "|---|---|---|---|",
        "| dimensions | {} | {} | exact |".format(
            "{}x{}".format(*baseline_meta.get("dimensions", ("?", "?"))),
            "{}x{}".format(*summary.get("snapshotSize", ("?", "?"))),
        ),
        "| differing pixels | — | {:.4f}% | {}% |".format(
            summary.get("diffPct", -1.0), TOLERANCE_PCT
        ),
        "",
        "Subject: {}".format(baseline_meta.get("subject", "(unrecorded)")),
        "",
    ]
    for r in regressions:
        body += ["- " + r, ""]
    body += [
        "Baseline hardware: {} (recorded {}).".format(
            baseline_meta.get("hardware", {}).get("cpu", "?"),
            baseline_meta.get("recorded", "?"),
        ),
        "",
        "Runner hardware for this night:",
        "",
        "```",
        hardware.strip() or "(hardware.txt missing)",
        "```",
        "",
        "Full logs, the collected PNG and machine-readable results: the "
        "`nightly-preview-results` artifact of the failed run.",
        "",
        "Run: {}".format(run_url),
        "",
        "Shared-runner output is noisy (§17.14); confirm on repeated runs "
        "before acting. A baseline update requires a reviewed PR with "
        "justification (§27.4).",
    ]
    body_file = "regression-issue.md"
    with open(body_file, "w") as f:
        f.write("\n".join(body) + "\n")

    repo = os.environ.get("GITHUB_REPOSITORY", "")
    # Create ONLY after a successful lookup confirms nothing is open —
    # a failed lookup must not fall through to creation (duplicates).
    try:
        existing = subprocess.run(
            [
                "gh", "issue", "list", "--repo", repo,
                "--search", '"{}" in:title'.format(ISSUE_TITLE_PREFIX),
                "--state", "open", "--json", "number", "--jq", "length",
            ],
            capture_output=True, text=True,
        )
    except OSError as e:
        existing = None
        print("issue lookup could not run ({}); not creating an issue to "
              "avoid duplicates. Nightly fails regardless.".format(e))
    if existing is not None and existing.returncode != 0:
        print("issue lookup failed ({}); not creating an issue to avoid "
              "duplicates. Nightly fails regardless.".format(
                  existing.stderr.strip()[:200]))
    elif existing is not None:
        open_count = int(existing.stdout.strip() or "0")
        if open_count > 0:
            print("regression confirmed; {} open regression issue(s) exist; "
                  "not duplicating. Nightly fails regardless.".format(
                      open_count))
        else:
            title = "{} ({})".format(ISSUE_TITLE_PREFIX, summary["date"][:10])
            try:
                created = subprocess.run(
                    [
                        "gh", "issue", "create", "--repo", repo,
                        "--title", title, "--body-file", body_file,
                    ],
                    capture_output=True, text=True,
                )
            except OSError as e:
                created = None
                print("issue creation could not run ({}).".format(e))
            if created is not None and created.returncode == 0:
                print("opened regression issue: {}".format(
                    created.stdout.strip()))
            elif created is not None:
                print("failed to open regression issue: {}".format(
                    created.stderr.strip()))


def main():
    date = datetime.now(timezone.utc).isoformat(timespec="seconds")

    hardware = ""
    if os.path.exists(HARDWARE):
        with open(HARDWARE) as f:
            hardware = f.read()

    baseline_meta = None
    if os.path.exists(BASELINE_META):
        with open(BASELINE_META) as f:
            baseline_meta = json.load(f)

    summary = {"date": date}

    def write_and_exit(verdict, detail, code):
        summary["verdict"] = verdict
        summary["detail"] = detail
        with open(SUMMARY, "w") as f:
            json.dump(summary, f, indent=2)
        print("nightly preview: {} — {}".format(verdict.upper(), detail))
        return code

    if baseline_meta is None or not os.path.exists(BASELINE_PNG):
        return write_and_exit(
            "recording",
            "no committed baseline ({}/{}) — this night recorded a "
            "candidate; commit the PNG plus snapshots/baseline.json "
            "through a reviewed PR (§27.4 pattern from #71) to activate "
            "comparisons".format(BASELINE_PNG, BASELINE_META),
            0)

    if not os.path.exists(SNAPSHOT):
        return write_and_exit(
            "fail",
            "snapshot PNG missing ({}) — the client lane did not collect "
            "one; see the client.log artifact".format(SNAPSHOT),
            1)

    same_class = same_hardware_class(hardware, baseline_meta)
    summary["hardwareClass"] = {
        "nightlyCpu": extract_nightly_cpu(hardware),
        "baselineCpu": baseline_meta.get("hardware", {}).get("cpu"),
        "sameClass": same_class,
    }

    try:
        diff_pct, snap_size, base_size = pixel_diff_pct(SNAPSHOT, BASELINE_PNG)
    except ImportError:
        return write_and_exit(
            "fail",
            "Pillow is not installed — the workflow must run "
            "'python3 -m pip install pillow' before this script",
            2)
    except Exception as e:  # unreadable/corrupt PNG
        return write_and_exit("fail", "snapshot comparison error: {}".format(e), 1)

    summary["snapshotSize"] = list(snap_size)
    summary["baselineSize"] = list(base_size)
    if diff_pct is not None:
        summary["diffPct"] = round(diff_pct, 4)

    run_url = "{}/{}/actions/runs/{}".format(
        os.environ.get("GITHUB_SERVER_URL", "https://github.com"),
        os.environ.get("GITHUB_REPOSITORY", ""),
        os.environ.get("GITHUB_RUN_ID", ""),
    )

    if not same_class:
        # §17.14 informational mode — the benchmark gate's precedent:
        # record everything, enforce nothing, file nothing.
        reason = hardware_class_reason(hardware, baseline_meta)
        summary["verdict"] = "informational"
        summary["informational"] = (
            "{}; software-GL pixels are not comparable across hardware "
            "(§17.14) — dimensions and diff recorded, thresholds not "
            "enforced, no issue created".format(reason))
        if diff_pct is not None:
            summary["informationalDiffPct"] = round(diff_pct, 4)
        if snap_size != base_size:
            summary["informationalDimensions"] = "{} vs baseline {}".format(
                "{}x{}".format(*snap_size), "{}x{}".format(*base_size))
        with open(SUMMARY, "w") as f:
            json.dump(summary, f, indent=2)
        print("nightly preview: INFORMATIONAL — {}".format(reason))
        if diff_pct is not None:
            print("  diff (informational): {:.4f}% of pixels".format(diff_pct))
        return 0

    regressions = []
    if snap_size != base_size:
        regressions.append(
            "dimensions differ: snapshot {}x{} vs baseline {}x{} (window/"
            "resolution drift)".format(*snap_size, *base_size))
    elif diff_pct > TOLERANCE_PCT:
        regressions.append(
            "{:.4f}% of pixels differ from the baseline (tolerance {}%) — "
            "the preview rendering regressed".format(diff_pct, TOLERANCE_PCT))

    if not regressions:
        return write_and_exit(
            "pass",
            "snapshot matches the baseline ({:.4f}% differing pixels, "
            "{}x{})".format(diff_pct, *snap_size),
            0)

    summary["verdict"] = "regression"
    summary["regressions"] = regressions
    with open(SUMMARY, "w") as f:
        json.dump(summary, f, indent=2)
    file_issue(summary, regressions, hardware, baseline_meta, run_url)
    for r in regressions:
        print("REGRESSION: " + r)
    return 1


if __name__ == "__main__":
    sys.exit(main())