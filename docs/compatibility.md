# Delta compatibility matrix (seed)

The design doc's §17.8 commitment — "a compatibility matrix, updated as
part of the release process" — seeded by the registry sweep (#127). The
matrix is a living list: the nightly sweep's `sweep-report.json` is the
triage input that feeds it (:5263-5264), and regressions surface as
deduplicated `Delta sweep` issues rather than silent drift.

## Supported configurations

| Configuration | Status | Evidence |
| --- | --- | --- |
| Synthetic representative registry (dev runs) | **supported** | nightly-sweep lane; `DELTA_DEV_SYNTHETIC_REGISTRY=1` registers the six synthetic classes, `DELTA_DEV_REGISTRY_SWEEP=1` drives checks 4-6 |
| Real modpack configurations (§17.8's four) | **deferred** | decision 2026-12-13 — sourcing/licensing/flake risk; the synthetic set stands in until then |

The synthetic representative registry spans the §33.15 block classes the
sweep must not miss:

| Class | Representative | Kind |
| --- | --- | --- |
| block-entity-bearing | `delta:synthetic_container` (#124), `minecraft:chest`/`furnace`/`barrel` | vanilla + synthetic |
| context-driven | `delta:synthetic_context` (#126) | synthetic |
| property-heavy / huge-property-space | `delta:synthetic_shelf` (72 states), `minecraft:oak_stairs` | synthetic + vanilla |
| fluid / waterloggable-style | `delta:synthetic_basin` | synthetic |
| connection-style multi-part | `delta:synthetic_lattice`, `minecraft:oak_door` (model-level multipart) | synthetic + vanilla |
| technical | `delta:synthetic_relay`; `minecraft:command_block` (default-classified probe) | synthetic + vanilla |

## Known incompatibilities

*(empty — this list is fed by the sweep report and its deduplicated
issues; nothing is known incompatible today.)*

## Report contract

- **Local run:** `DELTA_DEV_SYNTHETIC_REGISTRY=1 DELTA_DEV_REGISTRY_SWEEP=1
  ./gradlew :adapter:runServer` — cold world, proof line
  `REGISTRY SWEEP OK …`, report at `adapter/run/server/sweep-report.json`
  (per-block outcomes for checks 4-6 plus the deferred/fallback listing).
- **Nightly:** `.github/workflows/nightly-sweep.yml` (04:17 UTC,
  non-blocking §17.13 — never gates merges, not in the required-context
  list). Failures file a deduplicated `Delta sweep` issue
  (`sweep/file_regression_issue.py`; `--dry-run` proves the filer locally).

## Deferred gates

- **Checks 1-3** (block index, icon fallbacks, property editor) —
  UI2-gated (§33.15); the icon pipeline does not exist yet.
- **Claim/protection matrix** (§17.8) — M8.
- **Real modpack matrix** — decision 2026-12-13 (see above).