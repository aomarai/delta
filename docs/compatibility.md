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

## Claim/protection matrix (§17.8)

Delta refuses mutating edits into protected regions through one SPI
(`ProtectionProvider`, registered per dimension) — three categories
resolve:

| Category | Mechanism | Status | Evidence |
| --- | --- | --- | --- |
| Protected spawn | built-in `SpawnProtectionAdapter`, config-gated (`protection.spawn_enabled`, default off) | **supported** | #145 unit lane (7 tests: boundary/straddle/negative coords); E2E `spawnDeny`/`spawnBypass` legs |
| Mod claims | `DeltaClaims.register(Identifier, ProtectionProvider)` — any-true composition in registration order | **supported** | #147 fake-claim-mod leg (E2E `claim=` token: deny → bypass → audit flag → rows → purge); the author guide is `docs/claim-mod-authors.md` |
| Fake-player regions | no vanilla/NeoForge API models them — the SPI IS the mechanism | **mechanism landed** | #145 registry + #147 leg prove the path; claim systems materializing claims via fake players register here |

Validation against a REAL claim mod is deliberately not a CI dependency
(README decision 6: heavy, version-locked); the manual procedure lives in
`docs/claim-mod-authors.md`, with a nightly lane as the candidate home.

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
- **Real modpack matrix** — decision 2026-12-13 (see above).