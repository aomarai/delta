# Localization guide (Delta)

Design-doc anchors: §22.7 (player text via keys; number/unit formatting
follows the player's locale) and §32.14 (parameterized strings, ~40%
expansion tolerance tested with a pseudo-locale in CI, plural support
"verify", string freeze, RTL "verify and record any limits"). This file
records the conventions, the verifications UI5d (#169) performed, and the
translation contribution process.

## Current state

- One shipped locale: `client/src/main/resources/assets/delta/lang/en_us.json`
  (411 keys as of #169; flat JSON, no nesting).
- All player-facing text resolves through MC's `Language` — exact key
  lookup plus argument substitution. §22.7 mandates keys-only; the only
  key *composition* in the repo is `OpFeedbackKeys` (below), which derives
  keys from wire enum names — never sentences.
- A second real locale is post-beta (translation platform — see
  "String freeze & contributing translations").

## Key conventions

Every key is namespaced `delta.` with lowercase snake_case segments.
Categories and counts as of #169:

| Prefix | Keys | Purpose |
| --- | --- | --- |
| `delta.ui.help.*` | 59 | help mode, cheat sheet (#167) |
| `delta.ui.menu.*` | 46 | menus |
| `delta.ui.status.*` | 40 | status bar |
| `delta.ui.panels.*` | 36 | tool panels |
| `delta.ui.keybind.*` / `delta.ui.keybinds.*` | 27 / 9 | keybind editor (#162) |
| `delta.ui.settings.*` | 23 | settings |
| `delta.ui.hint.*` | 16 | first-use hints (#166) |
| `delta.ui.tool.*` | 15 | tool names |
| `delta.command.admin.*` | 15 | `/delta` admin commands |
| `delta.ui.onboarding.*` | 13 | first-launch onboarding (#166) |
| `delta.ui.builder.*` | 11 | builder HUD |
| `delta.ui.confirm.*` | 10 | confirm dialogs |
| `delta.ui.verb.*` / `delta.ui.panel.*` | 6 / 5 | verbs, panel titles |
| `delta.ui.palette.*` | 4 | palette UI |
| `delta.command.*` (undo/paste/fill/status/save/load/cut/copy/resume/pause/job/cancel) | 22 | command feedback |
| `delta.ui.mode.*` / `delta.ui.quickmenu.*` | 3 / 2 | modes, quick menu |
| `delta.ui.search.*` / `delta.ui.dock.*` / `delta.ui.chip.*` | 1 each | search, dock, chips |
| `key.delta.*` | 3 | keybind display names (vanilla `key.` prefix — MC lists them in Controls) |
| `delta.op_rejected.<CODE>` / `delta.op_hint.<CODE>` | 13 / 13 | server refusal + actionable hint, derived |
| `delta.op_warning.*` | 2 | edit-estimate warnings |
| `delta.handshake_rejected.*` | 5 | handshake refusals |
| `delta.history.*` | 2 | undo history |
| `delta.preview.readout` | 1 | preview HUD readout |

**Derived keys.** `delta.op_rejected.<CODE>` and `delta.op_hint.<CODE>`
are composed from the wire `ErrorCode` by `OpFeedbackKeys` (network
module): `"delta.op_rejected." + code.name().toLowerCase(Locale.ROOT)`.
The server sends code-only payloads (`DeltaMessages`, `S2COpRejected`) and
the client resolves the keys. **Adding an ErrorCode requires adding both
keys in the same PR** — the layout is pinned by `OpFeedbackKeysTest`,
`DeltaMessagesTest` and `FeedbackFeedTest`.

## Parameterized strings

MC formats arguments into the resolved string; the only placeholder token
in use is `%s`. Audited (#169, jq over the shipped file): 119 placeholder
occurrences across 69 keys, **all `%s`** (no `%d`, no positional `%1$s`),
at most 5 per string.

Rules for new strings:

1. Never concatenate sentences — one key per player-facing sentence
   (§22.7).
2. Pass counts, ids and names as `%s` arguments (Component args), never
   pre-formatted into the key.
3. Wording must survive substitution: no plural or gender agreement on
   the argument (see Plurals).
4. Do not reorder arguments — MC substitution is positional in order of
   appearance, so `%s` order must equal argument order.
5. Any transformation pipeline (the pseudo-locale) must preserve `%s`
   verbatim — `PseudoLocale` splits tokens out and passes them through;
   `PseudoLocaleTest` asserts it.

## Plurals (§32.14 "verify")

Verified against `neoforge-21.11.48.jar` (javap): MC 1.21.11 has **no
plural API** — `net.minecraft.locale.Language` is exact-key lookup plus
argument substitution, and the jar contains no plural machinery. Delta's
convention (manual, documented here):

- Keep strings plural-agnostic: pass the count as `%s` so the number
  carries the plurality ("Blocks selected: %s" style).
- Where agreement is unavoidable, use a manual suffix pair
  `<key>.one` / `<key>.other` and pick the key in code — MC resolves
  either as a plain exact key.

## Numbers, units, dates follow the player's locale — audit

Two-tier pattern (#152 precedent), audited repo-wide (#169):

- **Screen tier (locale-aware ✓):** `EditorShellScreen.formatCount` and
  `PreviewOverlay.formatCount` format through `NumberFormat` with the
  player's `LanguageManager` tag — counts render with the player's
  grouping separators.
- **Pure tier (ROOT — documented decision):** `PanelRows.formatCount /
  formatDuration / formatBytes` and the staged-fit rows in `PanelContent`
  are pure (no MC bootstrap, unit-tested without Minecraft) and use
  `Locale.ROOT`. Same decision as #152: identical output in the only
  shipped locale; making them locale-aware would require MC bootstrap in
  pure tests. Revisit if a second locale ships.
- Search input lowercasing uses `Locale.ROOT` — correct against the
  Turkish-I problem.
- Dates: **N/A** — the client uses no `java.time`; Delta renders no dates.
- Units: fixed symbols (m, s, h, MiB/GiB …) — MC does not localize unit
  symbols either; recorded here per §32.14.

## RTL (§32.14 "depends on the game's capabilities; verify and record")

Verified against `neoforge-21.11.48.jar` (javap):

- **In-string shaping IS supported:** `Font.bidirectionalShaping(String)`
  and `Font.isBidirectional()` exist; `LanguageInfo.bidirectional()` and
  `Language.isDefaultRightToLeft()` report locale directionality. The
  game shapes RTL runs at draw time, so Arabic/Hebrew text renders
  correctly inside strings.
- **Layout mirroring is NOT provided:** MC 1.21.11 has no RTL layout API
  for custom screens. Delta's custom-drawn shell (panels, dock, HUD) does
  not mirror — recorded as an honest limit, per the issue's "do not fight
  the platform". Full mirroring is out of scope.

## Pseudo-locale harness (§32.14 expansion tolerance, CI)

- `client/.../dev/PseudoLocale.java` (pure, unit-tested): deterministic
  transformer — Latin-1 diacritic substitution (the vanilla font covers
  Latin-1; uppercase Y maps to Ý U+00DD, not Ÿ U+0178), «…» markers so
  the transformation is visible in pixels, visible Latin-1 filler padding
  each value to ≥1.4× its original length, and `%s` tokens split out and
  passed through verbatim.
- `client/.../dev/PseudoLanguage.java` (MC-facing): loads the shipped
  `en_us.json` through vanilla `Language.loadFromJson`, transforms every
  value, and is injected via `Language.inject` — dev lane only, never in
  production.
- Capture lane: `DELTA_DEV_UI_PSEUDO_LOCALE=1` with
  `DELTA_DEV_CLIENT_SNAPSHOT=delta-nightly` → the harness injects at warm
  tick 20 (after every resource reload has run, before the shell seed, so
  even seed-time resolution sees transformed strings), captures
  `snapshot-ui-pseudo.png`, and logs the `PSEUDO LOCALE OK world=… keys=…`
  proof line. The lane is the fourth boot of the `nightly-preview`
  workflow — non-blocking, the #148/#149 contract: capture legs never gate
  merges.
- Exit 0 = no crash under ~40% longer strings; the no-clipping audit runs
  offline on the artifact (2× nearest-resize crops + pixel math).
- Unit tests (blocking CI): `PseudoLocaleTest` (9 tests — marker wrapping,
  `%s` preservation, ≥1.4× expansion, diacritics, filler determinism,
  shipped key shapes) and
  `PanelRowsTest.formattersStaySaneAtTheExtremes` (bounded formatter
  output at `Long` extremes).

## String freeze & contributing translations (§32.14)

- Source of truth: `en_us.json`. A **string freeze** happens before each
  release: during the freeze, user-facing strings need a key plus an
  `en_us.json` entry in the same PR as the feature, and no copy edits
  land — translators need a stable base.
- **Translation platform: post-beta** (explicitly out of scope for #169).
  Intended process: the platform imports `en_us.json`; translations land
  as `client/src/main/resources/assets/delta/lang/<locale_tag>.json`
  (e.g. `de_de.json`). MC discovers lang files by locale tag through the
  resource system — a new locale needs no code changes.
- Contribution rules for translators:
  - Flat keys only; keep the key, translate the value.
  - `%s` arguments must appear exactly as many times as in `en_us.json`
    (order = argument order). Never add `%d`-style specifiers — the
    audited convention is `%s`-only.
  - `key.delta.*` values are keybind display names (shown in MC's
    Controls list) — translate them normally.
  - Existing punctuation conventions (— … " " ° · ×) carry over.