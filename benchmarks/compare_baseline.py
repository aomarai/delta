#!/usr/bin/env python3
"""Nightly benchmark baseline comparison (#71; design doc §17.7, §27.4).

Reads results.txt (one line per run, written by .github/workflows/
nightly-benchmark.yml), compares the median of the measured runs against
benchmarks/baseline.json, writes benchmark-summary.json (the CI artifact),
opens a deduplicated GitHub issue when anything regressed or failed, and
exits non-zero unless every measured run passed and the medians stayed
inside their tolerances — except in informational mode (a different or
unrecorded CPU class), which exits 0 by design and records everything.

Verdict semantics (§17.7 "confirmed by repeated runs"):
- measured runs = lines with a BENCH OK/FAIL proof line; NO-PROOF-LINE
  lines (server died before/at the proof) are infra noise, excluded.
- medians come from measured runs with a real wall time (a guard failure
  that never reached the measured window reports wallMs=-1 and must not
  poison the medians — it still fails the nightly).
- ANY failed run (BENCH FAIL, or OK with a non-zero pipeline rc) fails the
  nightly and is reported — a hidden failure is worse than a noisy one.
- The M7 paste leg (#135, §12 exit criterion) is RECORD-ONLY for now:
  results.txt carries pasteVerdict/pasteWallMs/pasteBps/pasteTickP95Ms/
  pasteSpikes per run and the summary records their medians under
  "pasteLeg". No tolerance is enforced until the baseline is seeded with
  paste figures — a reviewed PR (§27.4) once the numbers are recorded
  with hardware details (docs/benchmarks/m7-500k-paste.md).
- tolerance regressions (blocks/sec down, tick p95 up) fail the nightly.
- fewer than two measured runs → infra failure, no issue (nothing to
  confirm against).
- an issue is created ONLY after a successful lookup confirms none is
  open; a failed lookup warns and skips creation (dedup guard).
- runner hardware class vs the baseline CPU (§17.14): a different (or
  unrecorded) CPU class switches the gate to informational mode —
  medians, per-run results and cross-hw notes are recorded in
  benchmark-summary.json, but thresholds are not enforced, no issue is
  created, and the nightly exits 0 (alarm noise otherwise). The same
  class keeps the strict semantics above.

Non-blocking for merges by construction: this runs only in the nightly
workflow, which is not part of the branch-protection context list.
Baseline updates happen only through a reviewed PR (§27.4).
"""

import json
import os
import re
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


def _normalize_cpu(text):
    """Lowercase, strip parenthetical suffixes, collapse whitespace."""
    return " ".join(re.sub(r"\([^)]*\)", " ", text).lower().split())


def extract_nightly_cpu(hardware_text):
    """The lscpu 'Model name:' value from hardware.txt, or None."""
    for line in hardware_text.splitlines():
        if line.startswith("Model name:"):
            model = line.split(":", 1)[1].strip()
            if model:
                return model
    return None


def same_hardware_class(hardware_text, baseline):
    """True when the runner CPU matches the baseline CPU class (§17.14).

    Comparison is on normalized model strings (parenthetical suffixes,
    case and whitespace stripped) and must be exact: a substring match
    could pair different CPU variants (e.g. "Core Ultra 5 235" vs
    "Core Ultra 5 235V") and enforce thresholds calibrated for
    different silicon. For strict mode on a dedicated runner class,
    record the lscpu 'Model name:' verbatim in the baseline (a §27.4
    reviewed PR). Missing hardware, an unparseable model, or an empty
    baseline cpu string yields False: absolute numbers are not
    comparable across hardware, and the caller falls back to
    informational mode instead of enforcing thresholds it cannot
    justify.
    """
    nightly = _normalize_cpu(extract_nightly_cpu(hardware_text) or "")
    base = _normalize_cpu(str(baseline.get("hardware", {}).get("cpu", "") or ""))
    if not nightly or not base:
        return False
    return nightly == base


def hardware_class_reason(hardware_text, baseline):
    """Why the runner is not the baseline class, or None when it is.

    Distinguishes an unconfirmed class (hardware.txt missing or without
    a 'Model name:' line, or an unrecorded baseline CPU) from a
    confirmed model difference, so the informational summary tells the
    truth about what could not be compared.
    """
    nightly = extract_nightly_cpu(hardware_text)
    base_cpu = str(baseline.get("hardware", {}).get("cpu", "") or "")
    if not nightly or not nightly.strip():
        return "runner CPU unknown (hardware.txt missing or no 'Model name:' line)"
    if not base_cpu.strip():
        return "baseline CPU unrecorded"
    if _normalize_cpu(nightly) == _normalize_cpu(base_cpu):
        return None
    return "CPU models differ: runner '{}' vs baseline '{}'".format(nightly, base_cpu.strip())


def main():
    with open(BASELINE) as f:
        baseline = json.load(f)
    runs = parse_results()

    hardware = ""
    if os.path.exists(HARDWARE):
        with open(HARDWARE) as f:
            hardware = f.read()

    same_class = same_hardware_class(hardware, baseline)

    run_url = "{}/{}/actions/runs/{}".format(
        os.environ.get("GITHUB_SERVER_URL", "https://github.com"),
        os.environ.get("GITHUB_REPOSITORY", ""),
        os.environ.get("GITHUB_RUN_ID", ""),
    )

    measured = [r for r in runs if r.get("verdict") in ("OK", "FAIL")]
    failed = [r for r in measured if r.get("verdict") != "OK" or r.get("rc") != "0"]
    # Median inputs: measured runs with a real wall time.
    metric_runs = [r for r in measured if (fval(r, "wallMs") or 0.0) > 0.0]

    # The M7 paste leg (#135): record-only until the baseline is seeded.
    # The nightly records the paste verdicts and medians for trend
    # visibility; no tolerance is enforced — the first paste baseline
    # figures are a reviewed PR (§27.4) with hardware details.
    paste_runs = [r for r in measured if r.get("pasteVerdict") in ("OK", "FAIL")]
    paste_record = {"runs": len(paste_runs)}
    for key in ("pasteBps", "pasteWallMs", "pasteTickP95Ms", "pasteSpikes"):
        vals = [v for v in (fval(r, key) for r in paste_runs) if v is not None]
        if vals:
            paste_record[key] = statistics.median(vals)

    summary = {
        "date": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "scenario": baseline.get("scenario"),
        "runs": runs,
        "measuredRuns": len(measured),
        "failedRuns": len(failed),
        "baseline": baseline,
        "hardwareClass": {
            "nightlyCpu": extract_nightly_cpu(hardware),
            "baselineCpu": baseline.get("hardware", {}).get("cpu"),
            "sameClass": same_class,
        },
        "pasteLeg": paste_record,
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

    if not same_class:
        reason = hardware_class_reason(hardware, baseline)
        summary["verdict"] = "informational"
        summary["informational"] = (
            "{}; absolute numbers are not comparable across hardware "
            "(§17.14) — medians, per-run results and notes recorded, "
            "thresholds not enforced, no issue created. Cross-class FAIL "
            "reasons are not classified (results.txt carries no mismatch "
            "field; see the bench-N.log artifacts) — correctness is "
            "covered by the per-PR gates".format(reason)
        )
        summary["crossHardwareNotes"] = regressions
        summary["hardwareClass"]["reason"] = reason
        if medians:
            deltas = {}
            for key in ("blocksPerSecond", "tickP95Ms", "wallMs"):
                base_val = fig.get(key)
                if base_val:
                    deltas[key] = (medians[key] - base_val) / base_val * 100.0
            summary["crossHardwareDeltas"] = deltas
        with open(SUMMARY, "w") as f:
            json.dump(summary, f, indent=2)
        print("nightly benchmark: INFORMATIONAL — {}".format(reason))
        print("  " + summary["informational"])
        if medians:
            print("medians (informational): bps={:.0f}, tick p95={:.2f} ms, "
                  "wall={:.0f} ms over {} measured runs".format(
                      medians["blocksPerSecond"], medians["tickP95Ms"],
                      medians["wallMs"], len(measured)))
            for key, pct in summary.get("crossHardwareDeltas", {}).items():
                print("  delta {}: {:+.1f}% vs baseline".format(key, pct))
        for note in regressions:
            print("CROSS-HW NOTE: " + note)
        return 0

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