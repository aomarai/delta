# AGENTS.md

Guidance for agents and contributors working in this repository.

## What this is

**Delta** — a NeoForge mod: an in-world creative editing toolkit (selections, brushes, copy/paste, symmetry, transforms, live previews), server-authoritative and self-contained. Headline claim: **fast, server-safe edits** — a million-block edit must not freeze a server tick.

**Reference implementation — Axiom:** Delta is the NeoForge counterpart to [Axiom](https://axiom.moulberry.com/) (Fabric, by Moulberry; [docs](https://axiomdocs.moulberry.com/)), the all-in-one Minecraft world editor. Stay as close to Axiom as possible — heavily inspired by its tools, UX and behavior — wherever the design document leaves room. Axiom's client is closed-source, so ADR-13 applies to it: design inputs are its public documentation, observed behavior, and its MIT-licensed components ([AxiomClientAPI](https://github.com/Moulberry/AxiomClientAPI), [AxiomPaperPlugin](https://github.com/Moulberry/AxiomPaperPlugin)) — never its code.

**Target platform:** NeoForge 1.21.11 (Java). All version-specific class, event and API names must be verified against the NeoForge mappings for 1.21.11 (javap), never assumed from other versions.

**Re-architecture direction (M10–M14, #221–#249):** adopt the reference editor's architecture wholesale — a priority input-dispatch chain, forwards/backwards history buffers, a tree-structured permission model, chunked block/boolean regions, a voxel rasterization engine, a gizmo interaction primitive, and a Dear ImGui overlay editor (ADR-25, superseding ADR-22). Feature parity with the reference editor's behavior is the target, at performance at least on par (measure, do not guess — L78). These are behavioral/architectural design inputs from observed behavior only; ADR-13 clean-room still applies — never read, decompile, or adapt closed-source code.

## Source of truth

Architecture and decisions come from the technical design document (`NeoForge Build Editor Technical Design.docx`). It is not yet committed to this repo; treat it as authoritative and keep the section references below in sync with it. Where implementation revealed ambiguities that caused real problems, the clarified contract is recorded in [docs/design-clarifications.md](docs/design-clarifications.md). Version-specific class, event and API names are intentionally not pinned here — verify them against the NeoForge docs and mappings for the Minecraft version you target.

## Repository layout

M0 skeleton landed. Layout per the design doc:

- Multi-project Gradle build; wrapper checked in, wrapper validation in CI; build and configuration cache enabled.
- Modules: `core` (no Minecraft dependency), `adapter` (thin bridge to the game), `server`, `client`, `network`. Dependencies point inward: client/server/network may depend on core and adapter; `server` may also depend on `network` (the shared payload table and wire constants — registration lives in `:server`, wire facts in `:network`, #44); core depends on nothing from the game.
- Java toolchains pinned per target Minecraft version; version catalog for dependencies plus dependency locking and checksum verification.
- `core` has its own test and benchmark source sets.

## Build and test

Build and CI landed (root `build.gradle` with a `prChecks` aggregate task; `.github/workflows/pr-checks.yml` orchestrates only):

- One documented Gradle task mirrors the PR checks locally; CI workflows only orchestrate and never contain build logic.
- **PR checks** (<10 min, blocking): compile all modules, formatter/linter, import-boundary rule on core, core unit and property tests, golden hash tests, protocol schema snapshot check, dependency review.
- **Mutation testing + coverage gate** (local only — deliberately not in CI, mutation runs are too slow for PR checks): PIT mutation analysis over the `core` suite (kill rate reported, not gated) plus a JaCoCo line-coverage gate ≥ 80% (`core/build.gradle`); one command enforces both: `./gradlew :core:pitest --no-daemon`. **Merge gate:** this must be run before merging — no PR is merged until a mutation run has been executed locally and passed.
- **Integration** (headless dev server, path-filtered on PR, blocking on merge): dedicated-server side test (no client class loading), apply-path correctness vs. vanilla writes, undo round trips.
- **Nightly** (non-blocking): benchmark scenarios, fuzzing, modpack compatibility matrix, client smoke test, builds against upcoming Minecraft/NeoForge versions.

## Hard rules — never violate

1. **core is pure.** No Minecraft imports, no game types in core. Kernel signatures: primitive arrays with explicit lengths only. Enforced by an architecture test.
2. **Sided-code safety.** Client packages are never referenced from core, network, server or shared code. A dedicated server must never load client classes; the CI dedicated-server test runs on every PR. Client code must not assume a local server exists.
3. **World mutation happens on the server thread only.** Never write to chunks from a worker thread. Operation computation may run off-thread only against immutable snapshots or within declared read sets. Client preview meshing runs on worker threads and hands finished buffers to the render thread.
4. **The server never trusts the client.** Validate every request; bounds-check and cap sizes *before* allocation; treat all deserialized data (palettes, blobs) as hostile; identity comes from the authenticated connection, never message contents; the server generates its own storage names.
5. **Determinism.** All randomness comes from the operation's own seeded RNG, implemented in our code with fixed arithmetic. No iteration over unordered collections when order affects the result. Integer/fixed-point or StrictMath for results that must be identical. No clocks, thread ids or environment values inside operations. Operations declare their read set; out-of-set reads are poisoned by the test harness.
6. **Clean-room policy (ADR-13).** Never read, decompile or adapt code from closed-source editors. Record design inputs (public documentation, observed behavior, our own requirements). This policy is never relaxed.
7. **Format versioning.** Never change the meaning of an existing serialized field; add a new format version instead. Readers support the current and previous version; migration tests use fixture files from released versions.
8. **Errors are typed.** Use typed exceptions or result types with the codes from §22.6 (`E_NOT_PERMITTED`, `E_TOO_LARGE`, `E_MALFORMED`, …). Codes are part of the protocol and never change meaning. Never swallow exceptions; no generic catch; every unit of work has a failure path that releases resources (tickets, buffers, queue entries).

## Data model

- **Patch:** per-section sparse deltas with a local palette (ADR-02). A section is 16×16×16 and is the scheduling unit. Encoding chosen per section by density: `UNIFORM`, `MASKED_UNIFORM`, `SPARSE`, `DENSE`, `RLE`. Reserved entry 0 means **KEEP** (leave the existing block unchanged), distinct from air.
- **Block identity:** a session palette maps state ids to descriptors (registry name plus sorted properties). Serialize descriptors, never runtime ids.
- **Selection:** bounding box plus membership predicate, never an explicit position set. Primitives (box, sphere, cylinder, ellipsoid, polygonal prism, brush stamp) and combinators (union, intersection, difference, mask filters). Anything needing an explicit set must declare it and be size-limited.
- **Operation:** `(type id, schema version, parameters, selection, seed)`, registered in an operation registry. Each op declares its parameter schema, read set, determinism, cost estimate function and parameter codec.
- **Inverse patch** is captured at apply time (old states are only known then); exclude no-op writes (old equals new) so inverse patches stay small.
- **Streamed patch generation** for operations above tier S (ADR-16): pull section deltas one unit at a time in a defined order; never materialize a whole large operation in memory.

## Networking

- **Hybrid (ADR-03):** the client sends operation requests (type id, schema version, parameters, selection, seed); the server computes its own patch; the server result is authoritative. Actual world changes reach clients through normal vanilla chunk and block update packets.
- Every message carries a **protocol version**; the schema snapshot test fails if a schema changes without a version bump.
- Client→server payload caps are much smaller than server→client. Check current limits for the target version; design all uploads as chunked streams with sequence numbers, a declared total size, a hard maximum and checksums.
- The mod is **optional on both sides** by default (ADR-06); the handshake disables the editor with a clear message on version mismatch. Reject reason codes: `VERSION_MISMATCH`, `NOT_PERMITTED`, `SERVER_DISABLED`, `RATE_LIMITED`, `MALFORMED`.

## Permissions

- Resolution order (first match wins): explicit deny → explicit allow → operator-level default → deny.
- Use NeoForge's permission API with pluggable adapters for claim/protection mods; the operator default is config-driven and documented.
- Permission nodes (names are placeholders until the mod id is chosen): `editor.use`, `editor.tool.<name>`, `editor.history.undo/.redo`, `editor.history.others`, `editor.clipboard.import/.export`, `editor.bypass.limits/.regions`, `editor.survival`.
- The server re-checks permissions at job start and at each unit boundary; permission changes re-validate queued jobs.
- Region-level permission check, then fast apply (ADR-05), with an optional strict mode that fires per-block events.

## Performance

- Primitive arrays everywhere in hot paths: no per-block objects, no boxing, no `List<Integer>`.
- Section-local linear indexing in the order the game stores sections, so loops walk memory sequentially; pack positions into longs.
- Palette-first mask evaluation: compile predicates per section, evaluate state-only tests once per palette entry, and skip whole sections when no palette entry can match.
- No allocation in loops: thread-local scratch buffers, pooled arrays; no lambdas, streams or iterators in inner loops.
- Keep call sites monomorphic; prefer final classes and small, inlinable methods.
- Do not depend on incubating APIs such as the Vector API.
- Section-level atomicity; batched finalization (lighting, heightmaps, client updates) once per touched section; suppress per-block side effects during bulk writes.
- Measure, do not guess: JMH microbenchmarks, allocation profiling, benchmark regression gates (§27.4), published numbers on reference hardware.

## Java language and style

- Java for v1 (ADR-01); no preview features in shipping code. Kotlin is undecided (ADR-10); if used, limit it to leaf modules and keep core in Java.
- Nullness annotations required in core, enforced by a static analysis step in CI.
- Immutability: patches, selections and operations are immutable once built; mutable builders are confined to the code that creates them and never shared across threads.
- Thread safety is documented on every type that crosses a thread boundary.
- Limits and budgets come from configuration or named constants with comments explaining their origin.
- No logging inside inner loops; structured logs carry a job id on every line; never log secrets, tokens or full block entity payloads.

## Testing

- Core: unit and property tests on every PR. Property laws to enforce early: `apply(invert(p))` after `apply(p)` restores the original; compose is associative; transforms are invertible (rotate four times is identity); applying a patch twice is idempotent; streamed vs. materialized equivalence for random operations.
- Golden hash tests for every operation and shape with a fixed seed on a fake world. A hash change is a deliberate, reviewed event with an explicit update to the stored file.
- Cross-platform determinism: golden tests on Linux, Windows and macOS runners and at least two JDK vendors in CI. Any differing hash is a release blocker.
- Integration: headless dev server and NeoForge GameTests; the dedicated-server side test runs on every PR; fixture worlds and schematics are version-controlled.
- Nightly: benchmark scenarios (1M-block fill, masked sphere replace, 500k-block paste with block entities, 10 concurrent editors, undo), fuzzing on deserializers, modpack compatibility matrix, client smoke test (non-blocking until stable), builds against upcoming versions.
- Scale soak and chaos tests: kill the server mid-job, fill the disk, disconnect a player, revoke permissions mid-job; verify journal and recovery.

## Review checklist (PR template, §28.3)

1. Does the change keep core free of game dependencies?
2. Are all new limits enforced *before* allocation or work?
3. Does the change preserve determinism, and are golden tests updated deliberately?
4. Are permissions checked on the server for every new request type?
5. Does the change affect the protocol or a persisted format? If so, is the version bumped and a migration test added?
6. Are errors typed, logged with a job id, and surfaced to the player where appropriate?
7. Are performance-sensitive paths covered by a benchmark, with before and after numbers?
8. Are user-facing strings localized, and are accessibility modes respected?
9. Are docs updated (design document, config schema, changelog)?

## Definition of done (§28.5)

A feature is done when:

- It works on a dedicated server with a non-op player correctly refused and an op correctly permitted.
- It is previewable, undoable and cancellable (or its exemption is documented and approved).
- It has tests at the right levels, including a determinism golden test where it computes results.
- It has benchmark coverage if it touches the apply path or hot kernels.
- It is documented (player docs, server admin docs, and the design document where architecture changed).
- It passes the full PR pipeline and has been exercised in the nightly matrix at least once.

## Milestones (§12) and ordering

M0 repo/CI/skeleton → M1 core (palette, section deltas, selections, fill op, golden tests) → M2 server (network request, validation, naive apply) → M3 undo with inverse capture and history cap → M4 tick-budgeted scheduler and benchmark harness → M5 client preview → M6 block entity and modded-block policy → M7 copy/paste, transforms, clipboard upload, schematic import → M8 permissions and claim adapters → M9 layers and selective undo (stretch) → **M10 foundations** (dispatch chain, history buffers, permission tree, chunked regions, rasterization, gizmo, tool contract) → **M11 ImGui editor shell** (backend, overlay, keybinds, palette, tool panels) → **M12 tools and operations** (selection, painters, shape, path/surface, operations, builder tools, capabilities) → **M13 network and server hardening** (tunnel framing, restrictions, light fast path, world properties/custom blocks) → **M14 advanced** (masks, blueprints, annotations, display entities/markers, cross-version data, shared utilities).

**Do M4 early.** If the apply path is not fast and safe, nothing built on top of it matters. Do not start M5 polish before M4's numbers exist.

## Decision register (§29, §31.19)

Record new decisions as short ADRs in the repository. Current register:

| ID | Decision | Status |
| --- | --- | --- |
| ADR-01 | Engine in **Java** with a narrow array-based core boundary; native kernels only per §18.5 | **Validated** — spikes A/B/C evidence ([ADR-036](docs/adr/ADR-036-gate-g0-java-sufficiency-and-streaming.md)); native kernels still excluded |
| ADR-02 | Canonical patch form: **per-section sparse deltas with a palette** | Proposed — §20 field layout consistent with spike A kernel costs and spike C streaming evidence; "revisit when benchmarks show a better layout" stands |
| ADR-03 | **Hybrid networking**: client sends operations, server computes its own patch | Proposed |
| ADR-04 | Preview uses a separate **overlay render pass** | Proposed |
| ADR-05 | **Region-level permission check** then fast apply, optional strict mode | Proposed |
| ADR-06 | Mod is **optional on both sides** by default | Proposed |
| ADR-07 | Tools require **creative mode** unless a survival permission is granted | Proposed |
| ADR-08 | History persistence default and retention | Split — retention concretized by #60 (byte cap, eviction, world-lifetime clear; [CL-3, CL-5](docs/design-clarifications.md)); persistence default remains **Open** |
| ADR-09 | Compression codec | Open |
| ADR-10 | Use of Kotlin in non-core modules | **Deferred** — Java-only v1, leaf modules only if ever needed ([ADR-010](docs/adr/ADR-010-kotlin-in-non-core-modules.md)) |
| ADR-11 | Crash-recovery journal in v1 or v1.1 | Open |
| ADR-12 | Extensibility staged: data-driven brushes → public API → scripting | Proposed |
| ADR-13 | **Clean-room** relative to closed-source editors | Proposed (policy) |
| ADR-14 | Undo fingerprints exclude block entity data by default | **Adopted** — implemented by #59 (PR #63): fingerprints hash after-state block descriptors only; BE data excluded by design ([CL-2](docs/design-clarifications.md)) |
| ADR-15 | Default unloaded-chunk policy: load within a limit, then refuse | Proposed |
| ADR-16 | **Streamed, section-ordered** patch generation | Proposed |
| ADR-17 | Threading: server-thread budgeted apply (A) in v1; off-thread preparation (B) designed for later; C/D excluded | Proposed |
| ADR-18 | Ungenerated chunks are **skipped and reported** by default; generation admin-only | Proposed |
| ADR-19 | Operating modes (smooth, fast, scheduled, maintenance) with automatic fallback to smooth | Proposed |
| ADR-20 | **Region reservations** per job; overlapping jobs serialize by default | Proposed |
| ADR-21 | Kernel **conformance suite** and pure-Java fallback as preconditions for any native kernel | Proposed (policy) |
| ADR-22 | **Custom pure-Java retained-mode UI toolkit**, no native dependencies | **Superseded by ADR-25** — UI0 spike #148 evidence: 0.62 ms average UI frame cost vs the <1 ms budget, 158 headless tests, golden layout fixtures, CI contrast check ([ADR-22](docs/adr/ADR-22-ui-toolkit-choice.md), [spike D](docs/spikes/spike-d-ui0-toolkit.md)). The retained-mode shell (`LayoutEngine`, `EditorShellScreen`) remains in place until M11-E migrates panels to ImGui |
| ADR-25 | **Dear ImGui overlay editor** supersedes ADR-22 — immediate-mode GUI over the live game, custom backend over vanilla render passes (no RenderPearl on 1.21.11), vanilla GLFW input | **Accepted** — user direction, M10–M14 roadmap (#221–#249); M11-A spike must prove the <1 ms UI frame budget before migration |
| ADR-24 | **Editor camera moves the player** (creative-style flight); detached camera deferred, loaded-chunks-only | **Accepted** — recorded with the UI1 editor shell #149: flight grant/restore in the shell screen, movement stays server-subject ([ADR-24](docs/adr/ADR-24-editor-camera.md)) |

## Commits, branches and releases (§17.2, §17.10)

- Trunk-based development with short-lived branches. Long-lived branches exist only per supported Minecraft version (`mc/<version>`) for backports.
- **Never push directly to `main`** — every change lands through a pull request. CI must never be skipped or bypassed (no admin merge bypass); a PR is merged only after its required status checks pass.
- Commit small and often on the working branch and push work-in-progress commits — a lost or wiped machine must never destroy uncommitted work.
- Squash feature branches into a single commit when merging into the trunk.
- One PR per issue — never bundle multiple issues into a single PR. For dependent changes use stacked branches and merge them in stack order.
- Conventional commit messages (or labeled PRs) feed an auto-generated changelog.
- Semantic versioning for the mod, with the Minecraft version included in artifact names.
- Release flow: tag → full build and test (including cross-platform determinism and a benchmark compare) → signed jars plus a software bill of materials → GitHub release with changelog and checksums → publish to mod hosting sites via their APIs → post-release smoke test. Beta channel tags (`-beta.N`) publish to a beta channel.
- A bad release is handled by publishing a fixed version, never by editing artifacts in place.

## Issue lifecycle

Work moves through GitHub issues in three steps: claim, build, close.

- **Starting an issue:** assign yourself (`gh issue edit <N> --add-assignee @me`). If a Projects v2 board with a `Status` field exists, set it to *In Progress* (see the scope note below); otherwise the assignment itself is the claim.
- **Shipping it:** one PR per issue (see above) with `Closes #<N>` in the body so the merge closes the issue as completed; confirm closure with `gh issue view <N> --json state,closedAt`.
- **After merge:** confirm the issue is closed; if you track it on a board, set that `Status` to *Done*.
- Board status reads/writes need the `read:project` token scope — if `gh` reports `missing required scopes [read:project]`, run `gh auth refresh -s read:project` (device flow) or add the scope at https://github.com/settings/tokens.

## CI supply chain (§17.11)

- Least-privilege token scopes; secrets live only in the CI secret store, scoped per environment, never exposed to pull requests from forks.
- Pin third-party actions by commit SHA; keep them updated with an automated dependency updater.
- Reproducible builds: pinned toolchains, locked dependencies, deterministic jar layout.
- Untrusted PR builds must never write to caches that release builds read.

## Security and privacy (§25)

- Everything from a client is untrusted, including from players with the mod and operator status. The server validates every request on its own.
- Audit log: every edit, undo, redo, cancellation, rejected request, permission bypass, config reload and administrative action writes a structured record to a dedicated log file with rotation, queryable by an admin command. Audit records must not contain block entity payloads or chat content.
- History and audit store only identifiers needed; an admin command purges a player's history and audit entries on request. No telemetry is sent anywhere by default.

## Accessibility and localization (§22.7)

- All player-facing text goes through the game's translation system with keys; never concatenated strings. Number and unit formatting follows the player's locale.
- Ghost tints and diff colors must be distinguishable for common color-vision deficiencies; provide alternative palettes plus a patterned (non-color) mode.
- Respect a reduce-motion setting; avoid flashing overlays.
- All keybinds configurable; no tool requires simultaneous multi-key chords that cannot be remapped.
- UI scales with the game's GUI scale; check contrast of the HUD over bright and dark scenes.

## Extensibility (§23)

Staged approach:

1. **Data-driven brushes and palettes** — JSON-style definitions of shapes, masks, noise parameters and palettes; no code execution. First extensibility feature.
2. **Public API module** — semantic versioning and a documented stability policy; internal packages never exposed; tested with a sample addon in CI to catch breaking changes.
3. **Sandboxed scripting** — post-v1 only, treated as running untrusted code: read-only world view restricted to the declared read set, emit operations only, host-provided seeded random/noise, integer/fixed-point math, resource limits (step budget, memory cap, wall-time cap, output size cap, recursion limit). Scripts live on the server, are admin-enabled, and are identified by content hash. Clients never send executable code to the server.
