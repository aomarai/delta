# ADR-22: Custom retained-mode UI toolkit with no native dependencies

- **Status:** Accepted — recorded with UI0 spike evidence (#148, 2026-12-16)
- **Related:** ADR-01 (Java engine), ADR-010 (Kotlin in non-core modules), ADR-013 (clean-room), design doc §32.15, §32.19, §32.20, register ADR-22; spike record `docs/spikes/spike-d-ui0-toolkit.md`

## Context

The design doc's UI register (ADR-22) leaves the toolkit choice open, to be
decided on the UI0 spike results. The alternatives it lists:

- vanilla screen widgets — poor layout, no docking;
- an immediate-mode library through a native binding — native binaries
  conflict with the distribution posture (§18), add a licensing review
  burden (§30) and input complexity;
- an embedded web view — heavy, platform-dependent, security surface.

What the client must express (§32.15, §32.5, §32.13):

- a docking system (split/tab/floating tree, versioned JSON with validated
  fallback), a flexbox-like cached layout engine, z-order hit testing;
- design tokens in a data file compiled into a theme object, three themes
  (dark default, light, high-contrast) sharing token names, contrast checked
  automatically in CI;
- input rules for viewport-vs-UI mouse modes — §32.20 flags the switching as
  "error-prone" and asks for "early prototyping and clear rules";
- the retained-mode v1 widget set (§32.15) and a UI performance budget:
  "average UI CPU time well under one millisecond per frame in a typical
  layout; no steady-state allocation".

Constraints already fixed elsewhere: ADR-01 (Java-only v1 engine, native
kernels only per §18.5/§21 — none exist), ADR-013 (clean-room: the reference
implementation's client is closed-source; only public documentation and
observed behavior inform design), ADR-010 (Kotlin deferred; Java-only v1).

The UI0 spike (#148) built and measured a candidate: a pure-Java
retained-mode toolkit in the `client` module. Results in
`docs/spikes/spike-d-ui0-toolkit.md` — average UI frame cost 0.62 ms against
the budget, 158 headless unit tests, golden layout fixtures, CI contrast
check green on all three bundled themes.

## Decision

**Build a custom pure-Java retained-mode toolkit in the `client` module**,
split in two halves:

1. a **pure toolkit** (`client/src/main/java/com/aomarai/delta/client/ui/`:
   `tokens`, `layout`, `input`, `dock`, `icons`, `profiler`) with zero
   Minecraft imports — headless-unit-testable, deterministic integer
   geometry, primitive arrays on hot paths;
2. a **thin game-facing layer** (screen, keybinds, harness wiring) that
   touches MC APIs only at the edges and is proven by the nightly UI-spike
   capture rather than unit tests (the repo's no-bootstrap convention).

Rationale:

1. All three register alternatives fail a hard constraint: vanilla widgets
   cannot do docking or token theming; a native-backed immediate-mode
   library imports native binaries (§18) and licensing risk (§30); a web
   view is platform-dependent and a security surface. The custom toolkit is
   the only option with zero native dependencies.
2. The spike proves the budget is reachable: 0.62 ms average UI frame cost
   ("well under one millisecond"), steady-state frames served entirely from
   the layout engine's single-slot cache (no recompute, no per-frame box
   allocation), per-panel profiler instrumentation in place.
3. Deterministic pure-integer geometry makes layout golden fixtures
   platform-stable — the same CI pattern core uses for operations.
4. The pure/thin split is what makes the error-prone parts (§32.20)
   testable at all: input mode rules, router double-bind rejection, dock
   codec fallback and contrast validation are all headless unit tests, not
   in-game observation.
5. Consistent with ADR-010: Java-only v1; the toolkit adds no new language
   or dependency surface. Kotlin remains admissible for the client leaf
   later if a concrete need arises — none exists today.

## Revisit triggers

- UI2+ widget needs outgrow what the pure layout engine can express (rich
  text editing, IME composition) — evaluate a text-layout layer first, not
  a toolkit replacement.
- Cached text layout (§32.15) becomes a measured bottleneck.
- A maintained zero-native-dependency UI library emerges that meets the
  token and accessibility floors (§32.13).
- Text scaling at 75–200% with reflow (§32.13) proves unworkable on the
  vanilla font pipeline.

## Consequences

- UI1–UI4 build on the toolkit packages above; the game-facing layer stays
  thin and is proven by capture (nightly UI-spike lane), not unit tests.
- AGENTS.md decision register: ADR-22 moves from `Proposed` to `Accepted`.
- Icons ship as a build-time-baked atlas (`client/icons/*.json` sources →
  `assets/delta/textures/ui/icons/atlas.png` + index); the baker is AWT
  main(), build-time only, never runtime.
- CI: non-required `ui-token-contrast` PR job (ThemeValidationTest);
  nightly UI-spike capture lane (non-blocking, §17.5).
- The UI performance budget's remaining items (virtualized lists, async
  thumbnails, UI frame-time benchmark in the benchmark suite) are UI5/UI6
  scope per §32.19; the spike delivers the profiler and the per-panel
  measurement hooks they build on.
