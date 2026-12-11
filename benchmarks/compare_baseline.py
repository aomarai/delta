#!/usr/bin/env python3
"""Nightly benchmark baseline comparison (#71; design doc §17.7, §27.4).

Reads results.txt (one line per run, written by .github/workflows/
nightly-benchmark.yml), compares the median of the successful runs
against benchmarks/baseline.json, writes benchmark-summary.json (the
CI artifact), opens a deduplicated GitHub issue when a tracked metric
regressed beyond its tolerance, and exits non-zero on regression or
insufficient runs ("confirmed by repeated runs", §17.7).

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


def main():
    with open(BASELINE) as f:
        baseline = json.load(f)
    runs = parse_results()
    good = [r for r in runs if r.get("verdict") == "OK" and r.get("rc") == "0"]

    hardware = ""
    if os.path.exists(HARDWARE):
        with open(HARDWARE) as f:
            hardware = f.read()

    summary = {
        "date": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "scenario": baseline.get("scenario"),
        "runs": runs,
        "baseline": baseline,
    }

    run_url = "{}/{}/actions/runs/{}".format(
        os.environ.get("GITHUB_SERVER_URL", "https://github.com"),
        os.environ.get("GITHUB_REPOSITORY", ""),
        os.environ.get("GITHUB_RUN_ID", ""),
    )

    if len(good) < MIN_RUNS:
        summary["verdict"] = "infra-failure"
        summary["detail"] = (
            "fewer than {} runs produced a BENCH OK proof line "
            "(got {} of {}) — cannot confirm a regression claim (§17.7)".format(
                MIN_RUNS, len(good), len(runs)
            )
        )
        with open(SUMMARY, "w") as f:
            json.dump(summary, f, indent=2)
        print(summary["detail"])
        return 1

    bps = [float(r["bps"]) for r in good]
    p95 = [float(r["tickP95Ms"]) for r in good]
    wall = [float(r["wallMs"]) for r in good]
    medians = {
        "blocksPerSecond": statistics.median(bps),
        "tickP95Ms": statistics.median(p95),
        "wallMs": statistics.median(wall),
    }
    summary["medians"] = medians

    fig = baseline["figures"]
    gate = baseline["gate"]
    bps_floor = fig["blocksPerSecond"] * (1.0 - gate["blocksPerSecondDownPct"] / 100.0)
    p95_ceil = fig["tickP95Ms"] * (1.0 + gate["tickP95UpPct"] / 100.0)

    regressions = []
    if medians["blocksPerSecond"] < bps_floor:
        regressions.append(
            "blocks/sec median {:.0f} is below the baseline floor {:.0f} "
            "({}% down tolerance)".format(
                medians["blocksPerSecond"],
                bps_floor,
                gate["blocksPerSecondDownPct"],
            )
        )
    if medians["tickP95Ms"] > p95_ceil:
        regressions.append(
            "tick p95 median {:.2f} ms is above the baseline ceiling {:.2f} ms "
            "({}% up tolerance)".format(
                medians["tickP95Ms"],
                p95_ceil,
                gate["tickP95UpPct"],
            )
        )

    if not regressions:
        summary["verdict"] = "pass"
        with open(SUMMARY, "w") as f:
            json.dump(summary, f, indent=2)
        print(
            "nightly benchmark: PASS (median bps={:.0f}, tick p95={:.2f} ms, "
            "wall={:.0f} ms over {} runs)".format(
                medians["blocksPerSecond"],
                medians["tickP95Ms"],
                medians["wallMs"],
                len(good),
            )
        )
        return 0

    summary["verdict"] = "regression"
    summary["regressions"] = regressions
    with open(SUMMARY, "w") as f:
        json.dump(summary, f, indent=2)

    body = [
        "The nightly benchmark (§17.7) reported a regression against the committed baseline.",
        "",
        "| Metric | Baseline | Nightly median | Tolerance | Runs |",
        "|---|---|---|---|---|",
        "| blocks/sec | {:.0f} | {:.0f} | −{}% | {} |".format(
            fig["blocksPerSecond"],
            medians["blocksPerSecond"],
            gate["blocksPerSecondDownPct"],
            ", ".join("{:.0f}".format(v) for v in bps),
        ),
        "| tick p95 ms | {:.2f} | {:.2f} | +{}% | {} |".format(
            fig["tickP95Ms"],
            medians["tickP95Ms"],
            gate["tickP95UpPct"],
            ", ".join("{:.2f}".format(v) for v in p95),
        ),
        "| wall ms | {} | {:.0f} | (recorded) | {} |".format(
            fig["wallMs"],
            medians["wallMs"],
            ", ".join("{:.0f}".format(v) for v in wall),
        ),
        "",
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
        "artifact of the failed run.",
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
    existing = subprocess.run(
        [
            "gh", "issue", "list", "--repo", repo,
            "--search", '"{}" in:title'.format(ISSUE_TITLE_PREFIX),
            "--state", "open", "--json", "number", "--jq", "length",
        ],
        capture_output=True, text=True,
    )
    open_count = int(existing.stdout.strip() or "0") if existing.returncode == 0 else -1
    if open_count > 0:
        print(
            "regression confirmed but {} open regression issue(s) already exist; "
            "not opening a duplicate. Nightly fails regardless.".format(open_count)
        )
    else:
        title = "{} ({})".format(ISSUE_TITLE_PREFIX, summary["date"][:10])
        created = subprocess.run(
            [
                "gh", "issue", "create", "--repo", repo,
                "--title", title, "--body-file", body_file,
            ],
            capture_output=True, text=True,
        )
        if created.returncode == 0:
            print("opened regression issue: {}".format(created.stdout.strip()))
        else:
            print("failed to open regression issue: {}".format(created.stderr.strip()))

    for r in regressions:
        print("REGRESSION: " + r)
    return 1


if __name__ == "__main__":
    sys.exit(main())