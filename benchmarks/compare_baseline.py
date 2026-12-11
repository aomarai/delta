#!/usr/bin/env python3
"""Nightly benchmark baseline comparison (#71; design doc §17.7, §27.4).

Reads results.txt (one line per run, written by .github/workflows/
nightly-benchmark.yml), compares the median of the measured runs against
benchmarks/baseline.json, writes benchmark-summary.json (the CI artifact),
opens a deduplicated GitHub issue when anything regressed or failed, and
exits non-zero unless every measured run passed and the medians stayed
inside their tolerances.

Verdict semantics (§17.7 "confirmed by repeated runs"):
- measured runs = lines with a BENCH OK/FAIL proof line; NO-PROOF-LINE
  lines (server died before/at the proof) are infra noise, excluded.
- medians come from measured runs with a real wall time (a guard failure
  that never reached the measured window reports wallMs=-1 and must not
  poison the medians — it still fails the nightly).
- ANY failed run (BENCH FAIL, or OK with a non-zero pipeline rc) fails the
  nightly and is reported — a hidden failure is worse than a noisy one.
- tolerance regressions (blocks/sec down, tick p95 up) fail the nightly.
- fewer than two measured runs → infra failure, no issue (nothing to
  confirm against).
- an issue is created ONLY after a successful lookup confirms none is
  open; a failed lookup warns and skips creation (dedup guard).

Non-blocking for merges by construction: this runs only in the nightly
workflow, which is not part of the branch-protection context list.
Baseline updates happen only through a reviewed PR (§27.4).
"""

import json
import os
import statistics
import subprocess
import sys
from datetime import datetime, timezone

RESULTS = "results.txt"
BASELINE = "benchmarks/baseline.json"
SUMMARY = "benchmark-summary.json"
HARDWARE = "hardware.txt"
ISSUE_TITLE_PREFIX = "Nightly benchmark regression"
MIN_RUNS = 2  # §17.7: a regression claim needs repeated runs


def parse_results():
    runs = []
    with open(RESULTS) as f:
        for line in f:
            line = line.strip()
            if not line:
                continue
            toks = line.split()
            run = {"verdict": toks[0]}
            for tok in toks[1:]:
                if "=" in tok:
                    k, v = tok.split("=", 1)
                    run[k] = v
            runs.append(run)
    return runs


def fval(run, key):
    """Float metric value, or None when absent/unparseable."""
    try:
        return float(run[key])
    except (KeyError, ValueError):
        return None


def main():
    with open(BASELINE) as f:
        baseline = json.load(f)
    runs = parse_results()

    hardware = ""
    if os.path.exists(HARDWARE):
        with open(HARDWARE) as f:
            hardware = f.read()

    run_url = "{}/{}/actions/runs/{}".format(
        os.environ.get("GITHUB_SERVER_URL", "https://github.com"),
        os.environ.get("GITHUB_REPOSITORY", ""),
        os.environ.get("GITHUB_RUN_ID", ""),
    )

    measured = [r for r in runs if r.get("verdict") in ("OK", "FAIL")]
    failed = [r for r in measured if r.get("verdict") != "OK" or r.get("rc") != "0"]
    # Median inputs: measured runs with a real wall time.
    metric_runs = [r for r in measured if (fval(r, "wallMs") or 0.0) > 0.0]

    summary = {
        "date": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "scenario": baseline.get("scenario"),
        "runs": runs,
        "measuredRuns": len(measured),
        "failedRuns": len(failed),
        "baseline": baseline,
    }

    if len(measured) < MIN_RUNS:
        summary["verdict"] = "infra-failure"
        summary["detail"] = (
            "fewer than {} measured runs produced a BENCH proof line "
            "(got {} of {}) — cannot confirm a regression claim (§17.7)".format(
                MIN_RUNS, len(measured), len(runs)
            )
        )
        with open(SUMMARY, "w") as f:
            json.dump(summary, f, indent=2)
        print(summary["detail"])
        return 1

    fig = baseline["figures"]
    gate = baseline["gate"]
    bps_floor = fig["blocksPerSecond"] * (1.0 - gate["blocksPerSecondDownPct"] / 100.0)
    p95_ceil = fig["tickP95Ms"] * (1.0 + gate["tickP95UpPct"] / 100.0)

    regressions = []
    bps = [v for v in (fval(r, "bps") for r in metric_runs) if v is not None]
    p95 = [v for v in (fval(r, "tickP95Ms") for r in metric_runs) if v is not None]
    wall = [v for v in (fval(r, "wallMs") for r in metric_runs) if v is not None]
    medians = {}
    if len(bps) >= MIN_RUNS and len(p95) >= MIN_RUNS and len(wall) >= MIN_RUNS:
        medians = {
            "blocksPerSecond": statistics.median(bps),
            "tickP95Ms": statistics.median(p95),
            "wallMs": statistics.median(wall),
        }
        summary["medians"] = medians
        if medians["blocksPerSecond"] < bps_floor:
            regressions.append(
                "blocks/sec median {:.0f} is below the baseline floor {:.0f} "
                "({}% down tolerance)".format(
                    medians["blocksPerSecond"], bps_floor, gate["blocksPerSecondDownPct"]
                )
            )
        if medians["tickP95Ms"] > p95_ceil:
            regressions.append(
                "tick p95 median {:.2f} ms is above the baseline ceiling {:.2f} ms "
                "({}% up tolerance)".format(
                    medians["tickP95Ms"], p95_ceil, gate["tickP95UpPct"]
                )
            )

    if failed:
        detail = "; ".join(
            "{} run: rc={} wallMs={} bps={} tickP95Ms={} spikes={}".format(
                r.get("verdict", "?"), r.get("rc", "?"), r.get("wallMs", "?"),
                r.get("bps", "?"), r.get("tickP95Ms", "?"), r.get("spikes", "?"),
            )
            for r in failed
        )
        regressions.append(
            "{}/{} measured runs did not pass (full reason lines in the "
            "bench-N.log artifacts): {}".format(len(failed), len(measured), detail)
        )

    if not regressions:
        summary["verdict"] = "pass"
        with open(SUMMARY, "w") as f:
            json.dump(summary, f, indent=2)
        print(
            "nightly benchmark: PASS (median bps={:.0f}, tick p95={:.2f} ms, "
            "wall={:.0f} ms over {} measured runs)".format(
                medians["blocksPerSecond"], medians["tickP95Ms"],
                medians["wallMs"], len(measured),
            )
        )
        return 0

    summary["verdict"] = "regression"
    summary["regressions"] = regressions
    with open(SUMMARY, "w") as f:
        json.dump(summary, f, indent=2)

    body = [
        "The nightly benchmark (§17.7) failed: the measured runs regressed "
        "against the committed baseline or did not pass.",
        "",
    ]
    if medians:
        body += [
            "| Metric | Baseline | Nightly median | Tolerance | Runs |",
            "|---|---|---|---|---|",
            "| blocks/sec | {:.0f} | {:.0f} | −{}% | {} |".format(
                fig["blocksPerSecond"], medians["blocksPerSecond"],
                gate["blocksPerSecondDownPct"],
                ", ".join("{:.0f}".format(v) for v in bps),
            ),
            "| tick p95 ms | {:.2f} | {:.2f} | +{}% | {} |".format(
                fig["tickP95Ms"], medians["tickP95Ms"], gate["tickP95UpPct"],
                ", ".join("{:.2f}".format(v) for v in p95),
            ),
            "| wall ms | {} | {:.0f} | (recorded) | {} |".format(
                fig["wallMs"], medians["wallMs"],
                ", ".join("{:.0f}".format(v) for v in wall),
            ),
            "",
        ]
    for r in regressions:
        body += ["- " + r, ""]
    body += [
        "Baseline hardware: {} (recorded {}).".format(
            baseline["hardware"]["cpu"], baseline["recorded"]
        ),
        "",
        "Runner hardware for this night:",
        "",
        "```",
        hardware.strip() or "(hardware.txt missing)",
        "```",
        "",
        "Full logs and machine-readable results: the `nightly-benchmark-results`",
        "artifact of the failed run (per-run reason lines are in bench-N.log).",
        "",
        "Run: {}".format(run_url),
        "",
        "Shared-runner numbers are noisy (§17.14); confirm on repeated runs before",
        "acting. A baseline update requires a reviewed PR with justification (§27.4).",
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
        print("issue lookup could not run ({}); not creating an issue to avoid "
              "duplicates. Nightly fails regardless.".format(e))
    if existing is not None and existing.returncode != 0:
        print("issue lookup failed ({}); not creating an issue to avoid "
              "duplicates. Nightly fails regardless.".format(existing.stderr.strip()[:200]))
    elif existing is not None:
        open_count = int(existing.stdout.strip() or "0")
        if open_count > 0:
            print("regression confirmed; {} open regression issue(s) exist; "
                  "not duplicating. Nightly fails regardless.".format(open_count))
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
                print("opened regression issue: {}".format(created.stdout.strip()))
            elif created is not None:
                print("failed to open regression issue: {}".format(created.stderr.strip()))

    for r in regressions:
        print("REGRESSION: " + r)
    return 1


if __name__ == "__main__":
    sys.exit(main())