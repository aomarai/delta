# Accessibility checklist (§32.13) — UI5c (#168)

The §32.19 UI5 exit criterion IS this checklist passing ("Accessibility
checklist passes", design2.txt :4779-4782). §32.13 (:4570-4591) opens
with "These extend section 22.7 and are acceptance criteria, not
suggestions." Every line below maps to its status and the evidence.
The picker pass (:5298 — palette/picker rows and badges) is covered
under item 5 and its own section.

Feature-level detail lives in `docs/ui-shell.md` (Accessibility
section); this file is the line-by-line audit.

## 1. Contrast (:4572-4574) — PASS (pre-existing; scale-invariant)

> normal text ≥ 4.5:1, large text and meaningful components ≥ 3:1,
> visible focus indicator ≥ 3:1, "checked automatically from the
> design tokens in CI".

- `Contrast` + `ThemeValidation` (`client/ui/tokens`) compute the
  ratios; the bundled themes (dark/light/high-contrast) are validated
  on load, and an invalid token theme falls back to the current one
  (§32.13 validate-on-entry).
- CI: the `ui-token-contrast` job (`.github/workflows/pr-checks.yml`)
  checks the tokens on every PR.
- Text scaling never changes colors: `UiScale.theme` passes `Colors`
  and `Effects` through untouched (unit-tested), so every ratio above
  holds at every text-scale percentage.

## 2. Not color alone (:4575-4576) — PASS (pre-existing)

> every state conveyed by color also has shape, pattern, icon or text;
> ghost tints have patterned alternatives for add, remove, change.

- Ghost tints: pattern-mode tints for add/remove/change (#142/#143 —
  `PatternTint`, `GhostRenderer`).
- Gizmo axis colors are redundant with the axis direction itself and
  the X/Y/Z labels (`MoveGizmo.AXES`).
- Shell states carry shape/text besides color: focus rings, selected
  row tints PLUS row labels, disabled-with-reason tooltips (§32.5 —
  never a silent no-op), the labeled "measuring" job state instead of
  a blank (§32.12), missing icons draw a visible red block.

## 3. Hit targets (:4577-4578) — PASS as of #168 (audit + fixes)

> at least 24 logical pixels in each direction, preferably 32; gizmo
> handles larger.

The audit raised every sub-floor interactive rect. "Preferably 32" is
a preference, not the acceptance floor: controls ride the 24-px
`controlMin` token (which now SCALES with text scale — see item 5),
so the effective target grows at larger percentages.

Fixed in #168 (logical px at GUI scale 1, 100% text scale):

| Element | Was | Now | Note |
|---|---|---|---|
| Rail tool rows + collapse toggle | 22 | `rowHeight` token (24) | `RAIL_ROW` constant deleted |
| Top-bar search field | 16 (`layTopH - 8`) | `layTopH` (24) | fills the bar height |
| Settings scale −/+ buttons | 20 wide | `controlMin` (24) | glyph visual unchanged, hit rect grows |
| Close "x" glyphs (settings / keybinds / palette) | ~9×9 | `controlMin`² (24²) | `inHitRect` grows around the glyph; visual unchanged |
| Floater collapse zone | 20 | `controlMin` (24) | |
| Builder editor-link chip | 13 (`lineH + pad4`) | `max(controlMin, …)` | |
| Jobs progress chip | 17 (`lineH + 2·pad4`) | `max(controlMin, …)` | |
| Confirm-dialog buttons | `lineH + 8` ≈ 17 | `max(controlMin, lineH + 8)` | label keeps its baseline; rect recentres |
| Job-row cancel/pause/resume hits | `lineH + 4` ≈ 13 | `max(controlMin, lineH + 4)` | `PanelContent.JobButtonHit` |

Already compliant (unchanged):

| Element | Size | Note |
|---|---|---|
| Builder hotbar slots | 30 × `rowHeight` | |
| Onboarding + keybind-editor buttons | `max(lineH + 8, controlMin)` | |
| Menu / palette / quick-menu / keybind / help rows | `rowHeight` (24) | |
| Move-gizmo handle picking | radius 14 GUI px (28-px window) | world-space arrows, visually larger than row controls |

## 4. Keyboard (:4579-4581) — PASS at shell level; documented limit

> every panel and control reachable and operable with the keyboard
> (Tab order, arrow keys in lists and grids, Enter or Space to
> activate, Escape to leave), with visible focus.

- Reachable + operable: `FocusOrder` — deterministic Tab walk (rail
  tools → search → rail toggle → hint pin → enabled menu rows),
  wrapping both ends, visible focus ring on every stop.
- Arrow keys in lists: palette results, quick menu, menus, and the
  keybind editor (with scroll-into-view, #172).
- Enter/Space activate; Escape leaves everything (`EscapeCascade`:
  dialogs, modals, palette, keybind editor).
- Panel-body widgets take focus by click, and the focused widget's key
  set runs before the router — text fields, toggles and dropdowns are
  keyboard-operable once focused.
- LIMITATION (v1, documented honestly): the Tab walk does NOT descend
  into panel bodies — in-panel controls are click-to-focus, then key
  operable. The same actions are reachable through the palette /
  quick menu; a panel-body Tab walk is future work, not a silent gap.

## 5. Text scaling (:4582-4583) — PASS as of #170 (the #168 200% modal overflow limit is fixed)

> UI text and controls scale from roughly 75 to 200 percent
> independent of the game's GUI scale, with layouts that reflow
> rather than clip.

- METRICS: `UiScale.theme(base, pct)` derives the ACTIVE theme —
  spacing + typography scale by the clamped percentage (75–200,
  `ShellConfig.MIN/MAX_TEXT_SCALE`). Every layout site reads
  `theme.spacing()` / `textWidth()` / `textLineH()`, so ONE
  substitution reflows every panel, rail, modal and chip.
- GLYPHS: MC's `Font` has no scale API — the draw seam scales the
  pose by the SAME factor (`pushMatrix` / `translate` / `scale` /
  draw at 0,0 / `popMatrix`) in `EditorShellScreen`, `DockRenderer`
  and `PanelContent`.
- At 100% every seam is the raw MC call — byte-identical renders
  (the spike golden sha is invariant; `ToolkitSpikeScreen` uses the
  2-arg `DockRenderer` at scale 1).
- INDEPENDENT of GUI scale: the config percentage rides on top of any
  GUI scale setting.
- The hit floor never scales below 24: `controlMin = max(24, …)`
  inside `UiScale` — the §32.13 floor is a floor, not a size.
- REFLOW NOT CLIP — pixel-measured at both extremes via the
  `DELTA_DEV_UI_TEXTSCALE=75` / `=200` lanes (`snapshot-ui-scale.png`,
  `UI SCALE OK` proof line). 75%: everything fits with margin — the
  palette, the dialog and the footer are on-screen and the controlMin
  floor holds. 200%: shell, rail, top bar, palette and chip reflow
  without clipping. The #168 measurement caught three content
  overflows in PRE-EXISTING modals; #170 fixed all three on these
  same lanes (palette-open capture plus an unobstructed-dialog
  variant with the seed's palette step disabled), each re-measured:
  (a) the palette purpose footer now truncates to fit (`TextFit`) —
  measured trailing ellipsis INSIDE the palette, whose right border
  is an unbroken 474-px run where #168 measured 384 px broken by
  footer ink; (b) the confirm dialog is height-capped to the
  available band and its body pans whole-row on the wheel under its
  own modal branch — measured bottom border at y 774-776 physical
  = 258.7 logical on a 266-logical screen, where #168 measured the
  bottom ~46 logical px below the screen with the buttons clipped
  to their top ~7 px; (c) the dialog body wraps at the scaled
  budget — the raw MC-splitter budget is the scaled `maxTextW ÷
  uiScale` — and measured body ink ends at x 776 physical inside
  the unbroken x 1116-1118 right border, where #168 measured the
  longest line (~354 logical vs 288 available) bleeding ~66 logical
  px past the edge to x 1268. Keyboard paths are unaffected in all
  three.
- Unit tests: `UiScaleTest` — identity at 100%, doubling at 200%,
  75% shrink with the controlMin floor holding at 24, out-of-window
  clamping.
- Picker pass (:5298): palette rows ride the `rowHeight` token
  (scaled), labels are translated keys rendered through the scaled
  seam, and the selected/hover tints are contrast-checked tokens
  (item 1).

## 6. Motion and flashing (:4584-4585) — PASS as of #168

> reduce-motion setting; nothing flashes more than three times per
> second.

- `reduceMotion` (persisted, settings toggle) now APPLIES: it freezes
  the shell's only clock-driven motion — the confirm-dialog busy-dot
  cycle (`Motion.dotPhaseIndex` returns phase 0 when reduced).
- Flash audit: nothing in the shell flashes at ≥3 Hz. The busy-dot
  cycle runs at 2.5 Hz (400 ms phases × 4) — under the ceiling,
  pure-unit-tested (`MotionTest`). Hint fades are use-count-driven
  (elapsed actions, not a clock); dialogs/modals open instantly (no
  easing exists); toast TTL is a timed disappearance, not a flash.
- Forward-looking: `Effects.motionMs` / `motionReduceMs` tokens exist
  so future timed motion honors the setting by construction.
- HONEST NOTE: a static capture cannot show "no blink" — `MotionTest`
  is the evidence, and the setting's effect is a pure function of
  time, unit-tested.

## 7. Themes (:4586) — PASS (pre-existing; one rebuild path as of #168)

> dark (default), light and high-contrast, sharing token names.

- Bundled: dark (default), light, high-contrast —
  `assets/delta/ui/themes/*.json`, shared `TokenTheme` token names
  (Colors / Typography / Spacing / Effects), `ThemeStore.BUNDLED_THEMES`.
- Cycle lives in settings; `refreshTheme(name)` is now the ONE theme
  mutation path (cycle, layout import, text-scale change): every
  theme change rebuilds the dock renderer AND the panel bodies from
  the scaled theme. This also fixes a pre-#168 staleness bug — the
  panel bodies kept the pre-cycle theme until a re-open.

## 8. Hold-gesture alternatives + chords (:4587-4588) — PASS (verified; one limit)

> toggle options, and no required simultaneous chords that cannot be
> remapped.

- Every keybind is remappable: the in-game editor + overrides-only
  storage (`KeybindCodec`, conflict detection). Every tabled action is
  a single key ± one modifier — the bind system has no multi-key
  chords at all.
- No hold-only gestures in the shell UI: tools, panels and menus are
  click or single-key; the editor toggle (Right Shift) is a TOGGLE,
  not a hold.
- LIMITATION (documented): the move gizmo flips drag direction with
  Shift during the drag (a mouse modifier, not a bind-system chord);
  axis locks are available through the remappable X/Y/Z keybinds. No
  toggle alternative for the direction flip exists in v1.

## 9. Assistive technology (:4589-4591) — PASS (limited, as the spec allows)

> the game's built-in narration support is limited; where feasible,
> announce key events (tool changed, job finished, error) through it
> (verify capabilities), and document known limits honestly.

- Capability check: narration goes through
  `Minecraft.getInstance().getNarrator()`, guarded by `isActive()`
  (the API verified by javap against the pinned Neoforge). Inactive
  — the default — is a silent no-op, never a crash.
- Announced events (`EditorShellScreen.narrate`): tool changes, every
  rejection toast (the error announcements), and job-lifecycle
  statuses (accepted / done / undone / command done / clipboard) via
  `GameNarrator.saySystemQueued`.
- KNOWN LIMITS (honest, per :4591):
  - the vanilla narrator option defaults OFF — the user enables it in
    vanilla accessibility settings;
  - the Linux narration backend needs flite, which the capture lanes
    do not ship (silent no-op there);
  - screen-local statuses (theme set, preset applied, help mode) are
    NOT narrated — they update the visible status line;
  - no world-gesture narration; no braille/haptics beyond vanilla.

## Verification summary (#168)

- Unit: `UiScaleTest` (+5), `MotionTest` (+3) — client 518, total
  955, 0 failures.
- Capture lanes: `DELTA_DEV_UI_TEXTSCALE=75` / `=200` →
  `snapshot-ui-scale.png` + `UI SCALE OK`; all pre-existing lanes
  re-run exit 0 (HELP / SHELL / SPIKE / BUILDER / ONB); spike golden
  sha byte-identical (shell / builder / onboarding pixels change by
  design — hit-target heights).
- Gates (spotless, boundary) green; CI runs on the PR.
- The 200% lane's pixel measurement caught three pre-existing-modal
  overflows (§5) — recorded as follow-up in #168, FIXED and
  re-measured in #170: dialog bottom border y 774-776 physical
  (258.7 logical ≤ the 266-logical screen; was ~46 logical below
  with buttons clipped), dialog right border an unbroken 609-px run
  with body ink ending at x 776 (was ink crossing to x 1268),
  palette footer truncated inside the palette (right-border run 474
  vs 384 broken). The 100% shell lane re-ran pixel-identical to its
  pre-#170 capture (max per-pixel diff ≤ 15/765 — font AA noise).
