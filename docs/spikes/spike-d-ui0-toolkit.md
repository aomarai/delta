# Spike D — UI0 Toolkit (tokens, layout, docking, input, icons, profiler)

**Issue:** #148 · **Design refs:** §32.19 (UI0), §32.15, §32.5, §32.13, §32.20 · **Status:** closed — results feed ADR-22

## Exit criterion (§32.19 UI0)

> "ADR-22 recorded; spike meets the UI performance budget"

Both met: [ADR-22](../adr/ADR-22-ui-toolkit-choice.md) accepted on this
spike's evidence; average UI frame cost **0.62 ms** against the budget
("average UI CPU time well under one millisecond per frame in a typical
layout", §32.15). The spike is not throwaway: its pure toolkit half seeds
UI1–UI4 directly (§32.19 ladder).

## What was built

Pure toolkit — `client/src/main/java/com/aomarai/delta/client/ui/`, zero
Minecraft imports, headless-unit-testable:

| Package | Contents |
| --- | --- |
| `tokens` | `TokenTheme` (colors/spacing/typography), `Contrast` (WCAG ratios, §32.13 targets), `ThemeValidation` (executable acceptance checks), `TokenThemeCodec` (strict JSON), `ThemeStore` (bundled dark/light/high-contrast + dev hot-reload gate) |
| `layout` | `SizeSpec`/`LayoutNode` (flexbox-like trees), `LayoutEngine` (cached, deterministic integer geometry), `LayoutBox` (half-open rects), `HitTester` (z-order, topmost-first), `SizeMeasurer` |
| `input` | `Mode` (VIEWPORT/UI), `InputRules` (pure transition predicates), `KeybindRouter` (central router, one action per press) — rules documented in `docs/ui-input-rules.md` |
| `dock` | `DockNode` (split/tab/panel tree), `DockLayoutCodec` (versioned JSON; corrupt/unknown-version/deep-nesting >32 → default layout + `fellBackToDefault` + reason, never throws) |
| `icons` | `IconSource`/`IconSourceCodec` (monoline vector sources, `client/icons/*.json`), `IconRasterizer` (pure Bresenham + square brush), `IconAtlasBaker` (AWT `main()`, **build-time only**), `IconAtlas` (runtime index loader) |
| `profiler` | `UiProfiler` (per-panel nanos, frames, avg/max, `topPanel()`, greppable `proofToken()`) |

Game-facing layer (MC APIs only at the edges, no-bootstrap convention —
proven by capture, not unit tests): `ToolkitSpikeScreen` (title bar, dock,
typography, token chips, icon row, widget row; B-key dev overlay),
`dev/ToolkitKeybinds` (G key, registered only when `DELTA_DEV_UI=1`),
`dev/ToolkitSpikeTick` (capture lane, `DELTA_DEV_UI_SPIKE=1`).

Build wiring: `bakeIcons` Gradle JavaExec step bakes
`client/icons/*.json` (5 icons × sizes {16,32}, shelf-packed, deterministic
name order) into `assets/delta/textures/ui/icons/atlas.png` (256×32) +
`assets/delta/ui/icons/atlas-index.json`; generated resources join the
normal stream via `processResources`. The baker never runs at runtime.

CI: non-required `ui-token-contrast` PR job (runs `ThemeValidationTest`);
nightly preview UI-spike lane (non-blocking, §17.5) capturing
`snapshot-ui-spike.png`. The seven required PR contexts are untouched.

## Harness location decision (recorded)

The spike capture rides the **existing `ClientSnapshotHarness` nightly
lane** (`DELTA_DEV_UI_SPIKE=1` + world fixture `delta-nightly`) rather than
a new module or a blocking CI job. Rationale:

- no prototype code enters any shipped dependency graph (spike-a pattern);
- the nightly lane already has Xvfb, the world fixture and the snapshot
  machinery — the spike adds a mode (settle 60 ticks → open screen → warm
  ticks → shoot → collect → `UI SPIKE OK` proof → halt 0), and the
  world-snapshot path stays byte-identical;
- PR checks stay lean: the only PR-side addition is the non-required
  contrast job (§32.19 "automated contrast and token checks on every PR"
  is satisfied by `ThemeValidationTest` in CI without touching the
  branch-protection contract);
- the capture window is 1280×800 via a `DELTA_DEV_UI_SPIKE` gate in
  `adapter/build.gradle` (`--width`/`--height` run args; MC accepts them),
  with the Xvfb screen sized to match. GUI scale lands at 3 → 426×266 GUI
  px of layout space.

## Performance results

Budget (§32.15, verbatim): "average UI CPU time well under one millisecond
per frame in a typical layout; no steady-state allocation; panels built
lazily; lists virtualized; thumbnails generated asynchronously and cached;
an in-dev UI profiler overlay shows frame cost per panel."

Capture runs (dev machine under Xvfb, software GL; `UiProfiler` numbers):

| Run | Frames | Avg (ns) | Max (ns) | Top panel |
| --- | --- | --- | --- | --- |
| 1 (first green) | 35 | 770,075 | — | dock |
| 2 | 35 | 789,716 | — | dock |
| 6 | 35 | 693,303 | 7,156,982 | dock |
| 7 (post-fix) | 35 | 751,437 | 6,887,866 | dock |
| 8 (final) | 39 | **617,734** | 4,380,081 | dock |

All runs average **well under the 1 ms budget**; the dock panel (11 boxes,
full tree walk + draws) is the most expensive at ~0.13–0.14 ms. Max values
include first-frame warmup (JIT, atlas first blit). The profiler overlay
(budget's last item) is implemented — gated behind the B key at the short
capture dock (finding 6) — and `proofToken()` feeds the harness log line.

No steady-state allocation: layout results are served from the engine's
single-slot cache (keyed on root/measurer/constraints identity) — a
steady-state frame recomputes nothing and allocates no boxes. The MC font
and blit pipelines allocate on their own terms; that is outside the
toolkit's control. Lazy panels, virtualized lists and async thumbnails
(the remaining budget items) are UI2+ scope per §32.19.

## Findings

1. **`GuiGraphics.blit` 9-arg semantics (bytecode-verified).**
   `blit(Identifier, x0, y0, x1, y1, u0, u1, v0, v1)` takes destination
   CORNERS and NORMALIZED [0,1] UVs — atlas rects must be divided by the
   atlas dimensions before blitting. (Dump: method bytecode, NeoForge
   21.11.48.)
2. **Texture identifiers resolve verbatim; misses fail silently.**
   `TextureManager.getTexture(id)` misses register an async `SimpleTexture`
   with **no error log**; resolution is `assets/<ns>/<path>` exactly
   (`FilePackResources.getPathFromLocation`), with no automatic `textures/`
   insertion or `.png` appended. Raw-texture identifiers must therefore be
   `delta:textures/ui/icons/atlas.png`. The only miss symptom is the
   missingno magenta/black checkerboard. (The JSON index is a separate
   classpath load — unaffected.)
3. **Dock boxes are dock-local; every draw must add the origin.**
   Capture review found the Panel header/body/swatch/text and the TabGroup
   strip/body drawing raw engine-box coordinates without `(ox, oy)` — the
   accent tab painted over the title bar. Fixed; the rule is now in the
   draw code's comments.
4. **GROW semantics fixed mid-spike (ratio distortion + ignored max).**
   The engine originally seeded GROW children at their `min` and never
   clamped `max`: weights 72:28 in 410 px produced 258:148 (0.635) instead
   of ~0.72, and a share of 163 ignored `max=100`. Now GROW is zero-basis
   with the share clamped to `[min, max]` after distribution — flexbox
   semantics: min is a floor, weights keep their ratio, max is honored.
   The golden fixtures drifted on the two `rowMixed` layouts (share
   clamped 163 → 100) and were regenerated with `-PdumpGolden`; the other
   three digests are byte-identical. The drift is the golden process
   working as intended: a geometry change became a reviewed event.
5. **Visible overflow, by design.** Split-V at dock height 78 wants
   40+4+40 = 84 → a 6 px overflow: the engine shrinks AUTO children toward
   their min, then gives up — FIXED and GROW-at-min stay exact, overflow
   is visible, never silent. The demo's 16 px swatch in a 12 px body
   overflows the same way: fixed-size demo content in a short dock. UI1
   discipline: panels size themselves.
6. **Dev overlay placement.** The profiler overlay inside the dock area
   covers panel bodies at the capture window's short dock (it measured
   ~354 GUI px wide). It now rides the B-key gate (`infoOpen`, same as the
   router lines) with a `B=info` title-bar hint; the capture lane sends no
   keypresses, so captures show the full dock.
7. **Diagnosis methodology.** Vision models are unreliable for pixel-level
   claims; PIL pixel forensics was ground truth throughout (color census,
   cluster bounding boxes, run-length column scans). Missingno signature =
   `(248,0,248)` + `(0,0,0)` checkerboard. Every layout bug in this spike
   was found by scanning captures pixel-by-pixel, not by eyeballing.

## Accessibility results (§32.13)

Measured WCAG ratios of the bundled themes (recomputed from the shipped
JSONs; `ThemeValidation` checks exactly these pairs in CI):

| Pair | Target | dark | light | high-contrast |
| --- | --- | --- | --- | --- |
| textPrimary / surface0 | 4.5 | 15.17 | 15.94 | 21.00 |
| textPrimary / surface1 | 4.5 | 13.78 | 14.86 | 19.80 |
| textPrimary / surface2 | 4.5 | 12.47 | 13.54 | 18.42 |
| textSecondary / surface0 | 4.5 | 7.79 | 7.80 | 15.91 |
| accentText / accent | 4.5 | 5.99 | 5.76 | 10.13 |
| accent / surface0 | 3.0 | 5.44 | 5.38 | 10.13 |
| add / surface0 | 3.0 | 7.15 | 4.79 | 12.10 |
| remove / surface0 | 3.0 | 4.95 | 5.25 | 8.32 |
| change / surface0 | 3.0 | 7.81 | 3.96 | 12.90 |
| info / surface0 | 3.0 | 6.71 | 5.37 | 10.55 |
| focus / surface0 | 3.0 | 8.21 | 7.18 | 19.56 |
| focus / surface1 | 3.0 | 7.45 | 6.70 | 18.44 |
| textDisabled / surface1 | 3.0 | 3.38 | 3.70 | 7.04 |

`ThemeValidation` also enforces the §32.13 hit-target floor
(`controlMin ≥ 24`), the §32.5 base-grid consistency (paddings multiples of
`baseGrid`) and typography ordering (caption < body < subhead < title).
All three themes are green; the `ui-token-contrast` CI job runs
`ThemeValidationTest` on every PR (non-required).

## Tests

158 client tests, 0 failures (75 pre-existing + 83 new):

| Area | Tests |
| --- | --- |
| TokenThemeCodec, Contrast, ThemeValidation, ThemeStore | 6 + 6 + 5 + 5 |
| LayoutEngine, HitTester, LayoutGolden | 9 + 4 + 1 |
| InputRules, KeybindRouter | 5 + 7 |
| DockLayoutCodec | 10 |
| IconRasterizer | 9 |
| UiProfiler | 6 |
| ButtonWidget (states, bounds, hit, disable-with-reason) | 10 |

Golden fixture: `client/src/test/resources/golden/layout-v1.txt` — 5
pre-order geometry digests (SHA-256), platform-stable by construction
(pure integer math), regenerated only intentionally via
`./gradlew :client:test -PdumpGolden` (see finding 4 for the one drift
event).

No-bootstrap convention: unit tests never boot MC; the game-facing layer
(screen, keybinds, harness wiring, bakeIcons step) is proven by the
nightly capture lane — `UI SPIKE OK world=… profiler=… bytes=… image=…` +
a non-empty `snapshot-ui-spike.png`.

## Caveats

- Capture geometry is window-dependent: 1280×800 at GUI scale 3 gives 78
  px of dock height — panels are short and fixed-size demo content
  overflows (finding 5). UI1 must build self-sizing panels.
- Performance numbers are one dev machine under Xvfb (software GL). The
  §32.19 "UI frame-time benchmark in the benchmark suite" is UI5/UI6
  scope; the profiler hooks are in place.
- Nightly spike lane and contrast job are non-blocking/non-required (§17.5;
  required PR contexts are a frozen contract).
- The dock codec's default tree is fixed (Split H 0.72 → [Split V 0.5,
  TabGroup]); persistence and user-editable layouts are UI1 scope.

## Clean-room note (§32.20)

> "Similarity risk: staying clear of copying another product's expression
> while keeping familiar workflows. Design reviews include an explicit
> 'is this our own expression?' check, and the legal checklist in section
> 30 applies."

Per ADR-13 and the AGENTS.md clean-room policy (never relaxed): the
reference implementation's client is closed-source; design inputs were the
Delta design doc (§32.5, §32.13, §32.15, §32.19), Axiom's public
documentation and observed behavior — never its code. The toolkit's
expression is our own: token names and roles derive from our §32.5/§32.13
requirements; the layout engine is a pure-integer flexbox-like
implementation (industry-standard semantics, our own code); the dock wire
format is our versioned JSON; icons are original monoline sources baked at
build time. "Is this our own expression?" — yes, reviewed against the
design doc, not against any other product's UI.
