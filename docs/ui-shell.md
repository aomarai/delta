# UI shell, P0 tools, job lifecycle, keybind editor, command palette, quick menu, builder surface, onboarding, help mode and accessibility (#149, #151, #152, #162, #163, #164, #165, #166, #167, #168)

The editor shell is the UI1 milestone of the design doc's §32 UI program:
mode structure (§32.3), tool rail (§32.4), dock and floaters (§32.4,
§32.7), hint bar (§32.6), menus (§32.4), keybinds (§32.11), settings and
accessibility (§32.13), persistence (§32.15). UI2 (#151) landed the P0
tools on top of it: selection, fill, replace, move, the clipboard/undo
command channel, the op feedback loop and the four real dock panels
(tool settings, block palette, selection info, history). UI4 (#152)
landed the job lifecycle on top: the jobs panel body, the large-edit
confirm dialog with its dedicated estimate seam, and the progress chip.
UI3a (#162) added the keybind editor: search, press-to-capture,
conflict warnings and import/export over the overrides-only storage.

## Architecture (§32.15 layering)

Layers, one package boundary each:

- **Pure shell** — `client/src/main/java/com/aomarai/delta/client/ui/shell/`
  minus `EditorShellScreen`: zero Minecraft types, unit-testable without a
  game bootstrap (the repo's no-bootstrap convention). Config + codecs
  (`ShellConfig`, `ShellConfigCodec`, `KeybindCodec`), the keybind table
  (`DefaultKeybinds`, `KeybindConflicts`), tool catalog (`ShellTools`),
  layout presets (`LayoutPresets`), menu model (`MenuModel`), help
  composition (`HelpModel`, `HelpDescriptions`), hint bar
  (`HintBar`), Escape cascade (`EscapeCascade`), focus order (`FocusOrder`),
  dock drag surgery (`DockDragController`), live state (`ShellSession`),
  persistence (`ShellStore`, `FloatingWindow`, `EditorMode`).
- **Pure tool models** — `client/ui/tool/`: the selection box set
  (`SelectionState`, capped at 16 boxes, add/subtract/intersect corner
  pairs, translate, bounding box), the per-tool settings records
  (`FillSettings`, `ReplaceSettings`, `PasteSettings`, `MoveSettings`
  with the 16-block snap grid), the own-session edit history
  (`OwnHistory`) and the feedback feed (`FeedbackFeed`). Pure: no MC
  types, no bootstrap.
- **Pure palette model** — `client/ui/palette/`: `PaletteEntry`,
  `PaletteIndex` (search), `PaletteModel` (query, tag filter, favorites
  cap 64, recents cap 24 LRU). The registry enumeration that FEEDS it is
  screen-side (it needs the MC registries at first open).
- **Panel content** — `client/ui/panels/`: `PanelRows` (the pure
  composition half: title-key mapping, per-tool rows, history rows,
  paste-settings ↔ dropdown mapping, locale-independent coordinate
  formatting) and `PanelContent` (the game-facing half: `DockRenderer
  .PanelDecorator` implementation drawing the four real panel bodies +
  the mouse/key routing). MC imports allowed here; the pure logic stays
  in `PanelRows`.
- **MC layer** — `EditorShellScreen` (the `Screen`, implements
  `PanelHost`), the tool senders (`client/edit/`: `OpSender` — C2S op
  requests, `Commands` — command-channel emulation, `CursorPick` —
  cursor-ray block pick), the world-pass `MoveGizmo`, the dev-gated
  wiring (`ui/dev/ShellKeybinds`, `ui/dev/ShellTick`) and the snapshot
  harness lanes (`dev/ClientSnapshotHarness`).

Both layers build on the UI0 toolkit (ADR-22): design tokens, baked icon
atlas, dock layout engine + renderer, keybind router, widgets
(`TextField`/`Toggle`/`ScrollList`/`Dropdown`/`Button`), profiler. The
dock renderer was extracted from the UI0 spike into
`client/ui/dock/DockRenderer` so the shell and the spike share ONE draw
path; the UI2 `PanelDecorator` seam (7-arg `drawDock` overload) keeps the
null-decorator path byte-identical to #149.

`ShellSession` is a static-surviving live state holder: §32.3 "leaving
editor mode keeps the tool and settings state" — closing and reopening
the screen resumes the same session for the whole client run. The
feedback feed (`FeedbackFeed`) and the open-screen handle ride the same
statics; the palette is rebuilt per screen instance from the registry
(session-only semantics).

## Keybinds (§32.11)

Defaults (GLFW codes hardcoded — `org.lwjgl.glfw` is not on the client
classpath; `Ctrl` means `MOD_CONTROL_OR_COMMAND`, i.e. Cmd on macOS):

| Action | Default | Wiring |
| --- | --- | --- |
| `ui.toggle_editor` | Right Shift | real — opens/closes the shell (dev-gated bind, `ShellKeybinds`) |
| `ui.tool.select` / `fill` / `brush` / `replace` / `move` | S / F / B / R / M | real — selects the rail tool (brush is caption-only until UI3) |
| `ui.axis_lock_x` / `y` / `z` | X / Y / Z | real — toggles the axis lock (mode indicator + hint bar) |
| `ui.undo` / `redo` | Ctrl/Cmd+Z / Ctrl/Cmd+Y | undo real (command channel + feed correlation); redo pending until M9 (§22.2) |
| `ui.copy` / `cut` / `paste` | Ctrl/Cmd+C / X / V | real — command channel (§8.1 grammar) |
| `ui.delete` | Del | real — air-fill over the selection (C2S op path) |
| `ui.deselect` | Ctrl/Cmd+D | real — clears boxes + pending gesture |
| `ui.confirm` | Enter | status — the large-edit confirmation is threshold-gated on the commit paths (#152), Enter itself stays a status |
| `ui.palette` | Ctrl/Cmd+K | real — opens the command palette (#163 UI3b) |
| `ui.quick_menu` | Left Alt | real — hold-to-open quick menu; toggle alternative in settings (#164 UI3c) |
| `ui.help_mode` | F1 | real — toggles help mode: hover any control for a plain-language description (#167 UI5b); vanilla binds no F-keys |
| builder toggle (global bind, not a router action) | V | real — production `KeyMapping` (`BuilderKeybinds`), remappable in vanilla controls; world-side consume in `BuilderTick`, in-surface consume in the screen's keyPressed (#165 UI3d). Delta-table integration (editor row + overrides storage) is a follow-up — the router only runs inside a screen and the toggle must work from the world |

Every bind is real infrastructure from day one: registered in the router,
remappable (overrides-only storage, `KeybindCodec` v1), conflict-checked
against vanilla bindings at registration (`KeybindConflicts`, logged,
never silently rebound). The feedback statuses are the §32.11 "no hidden
gestures" rule: a routed key always answers visibly.

### Keybind editor (#162 UI3a, §32.3 :4490-4496)

The Help → Keybinds menu row and the settings modal's "Keybinds…" row
(§32.3 "a keybind editor (Help and Settings)") open a modal over the
shell, backed by the pure `KeybindEditorModel` (zero MC imports,
unit-tested): the searchable 20-action table (search matches action id
and label key, case-insensitive), press-to-capture, per-key reset,
reset-all and import/export. Entry rebuilds nothing — the screen
harvests the vanilla `KeyMapping` codes once (the same conservative
scan `ShellKeybinds` logs) and the model derives rows, categories and
conflict lists; the row list is cached until the override set changes
(L74: no per-frame rebuild).

Commit policy (§32.11 "logged, never silently rebound"; §32.3 :4492
"conflict warnings … where detectable"):

- A capture clashing with ANOTHER action's effective bind (same GLFW
  code, shared router mask) is **refused** — the router would reject the
  second registration anyway — and names the clashing action. The
  capture stays open for a retry.
- A vanilla/mod clash **warns on the row but commits**: the screen
  consumes keys while the editor is open, so the clash is context-
  scoped (§32.3 :4492 "where detectable"). Detection is code-level and
  conservative; the owner names the vanilla field.
- Capturing a bind that EQUALS the default **removes the override**
  (§32.11 overrides-only — defaults live in code).
- **One modifier per binding**: the wire format carries a single
  modifier name; a two-family press (Shift+Ctrl) reports "not a key"
  and retries rather than storing something unrepresentable. Ctrl and
  Cmd fold to `CONTROL_OR_COMMAND` (the defaults' convention).
- **Mouse presses capture too**: GLFW button codes 0–7 (the perceived
  position — swap-aware) are disjoint from every key code, so a mouse
  bind never collides with a key bind. Captured presses record the
  perceived button; binds dispatch through the router inside the
  viewport area — the secondary button still cancels a pending gesture
  (§32.6) and may also fire a bind, a left-button bind takes precedence
  over the tool act. No default binds a mouse code, so every capture
  lane stays inert.

Rows show the effective bind (`Ctrl+Z`, `Cmd` on macOS), an `*` when
overridden and a `!` plus the clash names when conflicts exist —
color never alone (§32.13). The info slot right of the search field
shows either the selected row's conflict names or the filtered/total
count. Keyboard: Tab/Shift+Tab wrap the stops (search → rows → footer
buttons), arrows walk rows, Enter/Space activates (row = start capture,
button = activate), Backspace edits the search field; Escape cancels a
capture first, then closes the editor. Mouse: a row click selects and
starts capture immediately; during a capture ANY press (key or mouse
button) is the candidate; a click outside the box or on `x` closes.

Rebunding rebuilds the router (`KeybindRouter` has no unregister) and
persists through `ShellConfig.withKeybinds` → the per-player file — the
new bind dispatches immediately. Import/export is a standalone sibling
file `<player>-keybinds-export.json` (§32.16 data-only round trip, the
layout export keeps its own file): the codec never throws, and the
screen **rejects** a codec fallback or an internally-clashing override
set — an import that silently drops binds is a lie.

The dedicated capture lane (`DELTA_DEV_UI_KEYBINDS=1` →
`snapshot-ui-keybinds.png`) seeds a clean COPY rebind (G+Ctrl) and a
PASTE rebind colliding with the Fill default, proving the modal, rows,
markers and the conflict slot in one frame.

Escape is NOT a bind: §32.6 cascade — panel popups/search focus →
settings → menu → rail search text → pending corner → tool active — and
it never closes the editor. Tab / Shift+Tab walk the focus order
(§32.13, wrapping both ends). A focused panel widget consumes its key
set BEFORE the router runs (F favorites the selected palette row, Enter
confirms a dropdown); the focused palette search field eats every key
(the same contract as the rail search — a letter that is also a tool
bind must type, never switch tools).

### Command palette (#163 UI3b, §32.2 :4020-4022, §32.3 :4500)

Ctrl/Cmd+K opens the modal "search anything" overlay on top of the
shell — §32.2: the palette "connects the two" input modes, and §32.3
lists it among the shell's modals. The index is built once per open
from the LIVE tables: the 19 keybind actions (tool descriptions +
current shortcut displays — §32.9 item 7 "the command palette reveals
them as people search", remaps included) plus every menu row the
router accepts that is not already an entry (settings, layout
export/import/reset, theme, HUD, motion, rail, the four presets,
about, keybinds) — 33 entries. Skips: separators, disabled rows
(§32.5) and ids whose activation duplicates a keybind action's route.

- **Pure model** `client/ui/command/CommandPaletteModel` (zero MC
  imports, unit-tested): labels/descriptions/shortcuts resolve to
  strings at index build (L74 — the draw path allocates no
  Components); ranking is label prefix > label substring >
  description prefix > description substring > id substring, stable
  within a tier; results cache until the query changes.
- **Keyboard-first**: arrows walk the selection (wrapping both ends,
  §32.13), Enter or a row click RUNS the entry through `handleAction`,
  Backspace edits the query, the wheel pans the list, Escape closes the
  palette before any layer beneath it (§32.6 — it draws topmost, last
  modal opened wins). Rows are `rowHeight` (24 = `controlMin`, §32.13
  hit targets) and the row window is HEIGHT-DRIVEN (#172 lesson
  applied up front — the box fits by construction at every window
  size).
- **No results** (§32.9 item 3): the state names the query
  ("No matches for …") and the purpose footer carries the keyboard
  hint when the selection has no description to show.
- The bind itself stays remappable in the keybind editor (its row
  now reads "Command palette"); focusing the block palette's search
  field remains reachable by click/Tab.

### Quick menu (#164 UI3c, §32.3 :4064-4066, :4495, :4498-4499)

Left Alt — remappable (`ui.quick_menu`, the left-Alt default §32.3
:4064-4066 proposes) — arms the compact quick-actions menu: a fixed
frequent-action subset (the five tool selects, undo/redo, deselect/
delete, the three axis locks) in a height-driven row window. Every
entry is a keybind action, so the editor lists it with its live bind
and the palette indexes it (§32.3 :4493 "no hidden gestures").

- **Pure model** `client/ui/quick/QuickMenuModel` (zero MC imports,
  unit-tested): the hold/toggle state machine — press while open is a
  no-op (key repeat cannot re-arm or double-fire), Escape cancels from
  either mode and never activates (§32.6), and a mode switch always
  lands closed (no stuck-open state — structural, not a patch).
- **Hold mode (default)**: the bind key arms the menu on press,
  anchored at the cursor (§32.3 :4498); the row under the cursor
  highlights; releasing over a row RUNS it through `handleAction`,
  releasing anywhere else cancels. A click never activates mid-hold —
  the release is the only path while the key is down.
- **Toggle alternative** (§32.3 :4495 accessibility): the settings
  row "Quick menu mode" cycles hold ↔ toggle (persisted, additive v1
  codec field, default hold — §32.16 round-trip). Toggle mode opens
  centered: arrows walk the selection, Enter or a click runs it,
  Escape or an outside press closes it; the bind key toggles it.
- **The raw key is intercepted before the router** — the router still
  registers the action (conflict scan, editor row, palette entry), and
  the palette/Help routes call the same `toggleQuickMenu`. v1
  limitation (documented): the intercept is key-code-only, so a
  MOUSE-BUTTON remap degrades to click-select with no hold semantics.
- The settings modal itself went height-driven in the same PR: the
  ninth row pushed it past the fixed height — rows now fit and the
  wheel pans, the #172 pattern applied to the last fixed-height
  modal.

### Builder surface (#165 UI3d, §32.8, §32.3 mode table)

Builder mode is the casual-builder surface: "intentionally small and
stays out of the way" (§32.8) — a minimal presentation ON the shell
screen (no top bar, rail, dock, floaters or menus), entered with the
global V bind or automatically in creative when configured, and
exited back to play with the same key.

- **Entry** (§32.3 mode table): the toggle bind (`BuilderKeybinds`,
  production-registered, bare V — free in vanilla and unused by the
  Delta router) or the settings row "Auto builder in creative"
  (additive `builderAutoCreative` config field, default off) — the
  auto rule is edge-triggered per level join (`BuilderTick`), so
  leaving the surface never immediately re-opens it.
- **Hotbar strip** — the pure `BuilderHotbar` default set on the
  number keys 1–9: the five P0 tools, the three axis locks and the
  grid-snap toggle. Slots activate by number key or click; tools and
  axis locks route through `handleAction` (the same path as the rail),
  the snap toggle flips the move tool's setting directly. Named sets,
  per-player storage and set switching are P1 (parity matrix §34.4);
  virtual hotbar slots stay with ADR-36 (Proposed).
- **Denied-with-reason** (§32.3 :4075-4076, §19.4): gated slots read
  the server's `S2CPermissionSummary` (retained by
  `PermissionSummaryHandler.latest()` — the UI ladder the handler's
  contract anticipated): a denied slot draws dimmed with its reason
  key on hover, and activating it speaks the reason as a status —
  never silence. The client never re-derives permissions.
- **Flight** — the ADR-24 grant is shared across modes (one grant for
  the shell session); since #165 the bookkeeping is the pure
  `FlightGrant` (saved state includes the flying speed), so exiting
  builder restores the exact pre-entry abilities — speed included
  (the acceptance regression, unit-tested). **Shift + wheel** adjusts
  the granted speed (§32.8 :4347 "scroll adjusts when a modifier is
  held"); the numeric readout sits above the strip. The bounds are
  named constants with origin comments (`FLY_SPEED_MIN/MAX/STEP`,
  AGENTS "limits and budgets" rule); v1 does not persist the speed.
- **Measurement visibility** (§32.8 :4474-4475): the selection-size
  readout (the bounding box's measured dimensions while a selection
  exists), the hint strip (the active tool's actions — the existing
  `HintBar`) and the job chip stay visible; the status line moves to
  the viewport edge (no rail to offset it).
- **Transitions** (§32.3 :4073-4076 "mode changes are immediate"):
  V toggles the surface from any mode (editor → builder keeps the
  screen open, chrome swaps); the "Editor mode…" link (top-right,
  §32.8 :4344) opens the editor presentation; V or the exit path
  restores flight and closes. Tool, selection, axis-lock and hint
  state survive every transition (pure `ShellSession` tests pin it).
- **v1 limitations (documented, not stubbed)**: the surface is
  screen-based — while it is open, viewport input belongs to it
  (the §32.6 ownership rule; `handleKeybinds` gating was verified
  against the mapped jar's bytecode for this PR), so world building
  resumes on exit. A true no-surface in-world HUD ties to the ADR-36
  prototype. The builder bind is not in the Delta keybind table (see
  the Keybinds row above).

### Onboarding (#166 UI5a, §32.9 "the UI teaches itself")

First-launch overlay: `OnboardingModel` (pure, MC-free, unit-tested) —
four skippable steps (enter editor mode / pick a tool / select a
region / undo), each highlighting the REAL UI element: the screen
dims, the target rect gets a ring + tint, and a card carries the step
text with Skip/Back/Next controls. Target rects adapt to the current
presentation — in builder mode the rail/top bar do not draw, so the
hotbar strip and the "Editor mode…" chip stand in for them. Opens at
the first shell open while `overlayDone` is false; consumes EVERY
input while open (Escape = skip, Enter/→ = next, ← = back); topmost
over all modals.

- **Learning-by-doing**: the first time a tool is picked, a one-line
  hint shows — the tool's existing `delta.ui.tool.<id>.desc` key
  (already translated, already one hint-bar line; no new strings, no
  wall-of-text). Once per tool, persisted via `seenHints`.
- **Progressive disclosure mechanism**: the seen channel is
  once-per-KEY — `firstUse(key)`/`markSeen(key)` take any hint key,
  so contextual features (mask editor, layers, symmetry) push their
  hints through the same path when they land (§32.9: mechanism now,
  content with the feature).
- **Safe practice**: the one-time tip after the overlay is done
  ("try tools in a creative test world — every edit is undoable")
  shows as a status line; the transient status channel IS the
  dismissal, persisted via `tipDismissed`.
- **Empty-state audit** (§32.9 item 3): `panels.history.empty` now
  reads the spec's example ("Edits you make appear here.");
  `dock.empty` already carries its next action ("apply a preset, or
  drag a panel here"); `panels.selection.empty`/`panels.jobs.empty`
  stay honest one-liners (the overlay + first-use hints teach the
  actions). The blueprint list is a stub panel with no body — a
  "how to save one, with a button" empty state cannot apply until a
  blueprint panel body exists (recorded, not stubbed).
- **Discoverable shortcuts audit** (§32.9 item 7): menus/tooltips
  already show live shortcut displays (#149, #162, #164) and the
  palette reveals them (#163). No gap.
- Capture lane: `DELTA_DEV_UI_ONBOARDING=1` →
  `snapshot-ui-onboarding.png` (the overlay open at the "tool"
  step). Every other shell-based lane closes the overlay WITHOUT
  persisting (`closeOnboardingForCapture`) — the config dir survives
  local lane runs, so the seeds must stay authoritative.

### Help mode (#167 UI5b, §32.9 item 4)

The help panel — §32.9's "the UI teaches itself" surface — and the
hover-explanation mode:

- **Help mode (F1)**: the `ui.help_mode` keybind action (bare F1 —
  vanilla binds no F-keys) toggles `config.helpMode` (additive,
  persisted): while ON, hovering ANY control shows a plain-language
  description from ONE table (`HelpDescriptions`, pure, unit-tested:
  every enabled menu row, every rail tool — reusing its EXISTING
  `.desc` key, every dock panel, the chip(s), the overlay/confirm
  buttons and the rail toggle) through ONE render path
  (`drawHelpTooltip`). The rail tool rows and builder strip slots
  keep their richer pre-existing hover tooltips (#149/#165 — name +
  shortcut + description / label + denial reason); the generic path
  never double-tooltips them. Help mode OFF is zero visual change.
- **Cheat sheet**: the Help menu row (un-deferred from UI3a — the
  `DEFERRED_UI3` set, its reason constant and lang key are gone)
  opens a read-only modal: `HelpModel.cheatSheet(labelOf,
  shortcutDisplay)` composes EVERY action's label + current bind
  from the live table, so overrides and rebinds show automatically.
  ONE modal, TWO views: the same machinery renders the **tip list**
  (`HelpModel.tips()` — curated lang keys, three categories, every
  tip grounded in a shipped behaviour). Height-driven window (#172
  lesson): rows fit what is left, the wheel pans, ANY press or
  Escape closes.
- **Tour replay**: `OnboardingModel.replay()` bypasses the
  `overlayDone` gate of `open()` — the Help menu row replays the
  first-launch tour without touching persisted state.
- **Docs link**: the Help menu row opens the repo docs tree
  (`HelpModel.DOCS_URL`) via `Desktop.browse`; with no browser path
  the status names the URL (§32.12 "never silence").
- Capture lane: `DELTA_DEV_UI_HELP=1` → `snapshot-ui-help.png` (the
  cheat-sheet modal seeded open — the live bind column proves the F1
  rendering; the hover tooltip needs a cursor the lane does not have,
  so its table is proven by the pure audit instead).

## P0 tools (§32.6, §32.7)

**Selection** — click-click or drag (§32.6 dual mode): the first
viewport press arms the corner and a drag; a release past the threshold
completes the pair at the release pick, a same-spot release stays
pending for the second click. Shift/Ctrl at completion select the
add/subtract/intersect mode (`SelectionState.modeFor`). The size
readout tracks the cursor in the viewport (§32.6:4243-4249); the live
corner-to-cursor outline is change-detected (L74). Right-click in the
viewport CANCELS a pending gesture (never confirms). 16-box cap; the
overflow status answers.

**Commit paths** — two channels, deliberately split:

- **Ops (C2S)**: fill, replace, delete go through `OpSender` as real
  `C2SOpRequest`s (`FillOperation`/`ReplaceOperation` wire types; delete
  = an air fill). A multi-box selection commits sequentially, one op per
  box — the wire grammar carries a single `Selection` (documented). The
  server rate limiter may refuse individual ops; each refusal answers as
  a toast (below).
- **Commands (chat channel)**: copy, cut, paste, undo emulate the §8.1
  edit-command grammar (`edit copy|cut|paste`, `edit undo`) over
  `ClientPacketListener.sendCommand`. The clipboard grammar carries ONE
  box — a multi-box selection copies its bounding box (documented).
  Undo correlation: the screen arms `expectUndo` before sending; the
  feed pops the newest own-history entry when the completion arrives
  with an unknown id (single-client assumption — documented).

**Feedback loop** — the server's op outcomes reach the client through
the in-JVM `DeltaFeedbackQueue` (network module; NO new wire payloads —
the protocol schema snapshot proves the wire unchanged). `FeedbackFeed`
turns the drained events into the status line (locale-formatted counts,
§22.7 precedent from the preview HUD) and rejection toasts
(message + hint + error code, `delta.op_rejected.*`/`delta.op_hint.*`
keys; stacked top-right, TTL 6 s, cap 4). Statuses compose exactly once
(`takeStatus` consumes — a re-delivered event would refresh the TTL
forever).

**Move gizmo** — world-space axis arrows at the bounding-box center
(`MoveGizmo`, world render pass; the GUI pass cannot reach world
gizmos). Click on an arrow = +1 on that axis, Shift+click = −1; arrow
keys nudge camera-relative on XZ (§32.6 move row; Y rides the gizmo —
P0 has no key for it). Snap-to-grid (panel toggle) moves the whole
selection in whole 16-block deltas so the bounding-box minimum lands on
the grid. Gizmo drag-resize is deferred (documented); sub-block steps
are N/A for the integer grid.

**Palette + panels** — the palette enumerates the block registry at
first open (TECHNICAL-classified ids hidden per `BlockPolicy`; display
names from each block's own lang key). A row activation records the use
and applies the block to the active tool's slot (replace → the to-slot,
otherwise → the fill target). The eyedropper buttons pick the block
under the last cursor position (fill → target; replace → the FROM mask,
seeding both slots when no mask exists yet). Favorites/recents are
session-only (documented deferral). The four panel bodies draw through
the `PanelDecorator` seam — including inside floaters (one draw path);
panel routing rects are snapshotted per frame and shared by dock and
floater-hosted panels.

**Panel bodies are scrollable columns** — the dock gives each panel a
fixed-height body: the Build preset's four nested 50/50 splits leave
~24 GUI units of body at 1280×800 GUI scale 3 (one `rowHeight` row;
bodies grow with screen height — ~66 units at 1080p). Content taller
than the body is clipped by the body scissor and reached with the wheel
over the panel — one row per notch. Scroll offsets are primitive int
fields and content heights are measured during the draw; routing
clamps against the previous frame's measurement (a one-frame lag is
invisible; the draw path stays allocation-free, L74). The palette
scrolls as ONE column (search + tags + result rows together): a
24-unit body cannot host a fixed search plus a list, so the search
field scrolls out of view — the documented compromise. Keyboard
navigation in the results list follows the selection by moving the
column; the widget's internal scroll offset stays pinned at 0 (one
owner per axis). The tool panel's icon heads the content column, so a
one-row body shows the icon at rest and the rows scroll into view.

Open dropdown popups are deferred to a post-walk pass
(`PanelDecorator.drawPopups`, flushed by `DockRenderer.drawDock` after
the whole walk): a popup is never clipped by its owner panel's body
scissor nor covered by panels drawn after it (§32.7 windows and
panels). The null-decorator spike path skips the flush — byte-identical
to #149.

## Job lifecycle — jobs panel, confirm dialog, chip (#152)

**JobBoard (pure)** — `client/ui/tool/JobBoard`: a FIFO model of the
session's ops. Live jobs carry measured counts (done/total from
`DeltaFeedback.OpProgress`); rate comes from consecutive samples
(`long[3] {nanos, blocks, hasSample}` — an explicit flag, the test clock
starting at 0 makes "is there a sample" unguessable from the value);
ETA is derived (unknown until two samples). Terminal jobs (done /
cancelled / failed) freeze on first terminal state, cap at 16 with
oldest-evicted. `rows()` is cached and invalidated on mutation only —
the draw path never recomposes (L74). Pure: no MC types.

**Jobs panel body** — `PANEL_JOBS` in the terrain preset (presets
unchanged; the chip click opens a FLOATER hosting the same panel,
§32.7-sanctioned, persisted via the shell config). Rows show state
chip, `X of Y blocks` (grouped counts — `PanelRows.formatCount` uses
ROOT locale grouping, pure like its siblings; the screen-level status /
dialog / chip text keeps the locale-aware format), rate and ETA when
they fit the row width (staged fit — `GuiGraphics.drawString` has NO
max-width overload; the rate/ETA tail is appended only while it fits,
overflow clips at the body scissor). Pause/resume/cancel buttons anchor
right (cancel rightmost). Cancel is optimistic (`markCancelling` on
press); pause/resume are NOT — on a dedicated server the ack rides
`DeltaFeedback.OpJobControl` (in-JVM queue, no wire footprint) and a
remote server has no command channel back (§31.14 seam documented).
Empty state, wheel scroll and the popup-dismiss path follow the other
panel bodies.

**Threshold confirm dialog (§31.2 tier-M)** — `gateConfirm` runs on the
fill/replace/delete commit paths: it sums the EXACT per-box
`volumeUpperBound()` and compares against
`DeltaClientConfig.CONFIRM_THRESHOLD_BLOCKS` (mod config, default
1,000,000; origin comment in the config class). Below threshold the
commit runs untouched. Above it the dialog opens: heading `Fill
12,480,000 blocks?`-style, body = sections, chunks to load, block
entities, undo space, estimated time; pending DOT_PHASES blink at
400 ms while the estimate round-trip is in flight; buttons are raw hit
rects recorded at draw (settings/menu precedent, not ButtonWidget).

**Estimate seam** — a dedicated payload pair (`C2SEditEstimate` /
`S2CEditEstimate`, protocol v6 — the schema bumps even for additive
changes, v5/#144 precedent) answered by `EditEstimateHandler`: the
request covers the selection's BOUNDING BOX (a documented
approximation — per-box exactness would need one round-trip per box;
the `gateConfirm` javadoc carries the rationale). Estimate ids share
`OpSender.NEXT_REQUEST_ID`; they get no history entry, label or board
row. Failure handling: a failed estimate downgrades the dialog to
pending-style stats (commit still allowed); an estimate REJECTION (e.g.
`E_UNLOADED` on a far box — mask evaluation is replace-only, fill
plans never read blocks) is routed to the dialog in place, never to a
toast (ids armed in `FeedbackFeed.estimatePending`, correlated against
`pendingConfirm.estimateId()`, stale ids drop).

**Server seams** — pause/resume/cancel flags are consumed at the
`advance()` loop top AFTER the cancel check (cancel wins a tie); a
paused job flushes and yields but keeps its slot and tickets (a pause
is a first-class state, not a cancel — §31.14); resume drains normally.
`E_CANCELLED` is appended at the end of `ErrorCode` (sanctioned
append-at-end, E_TIMEOUT/#136 precedent; §19.4 revocation keeps mapping
to `E_NOT_PERMITTED`); keys auto-derive
(`delta.op_rejected.e_cancelled` / `delta.op_hint.e_cancelled`).
Phase labels (§31.14 names the phases) are DEFERRED: wire progress is
counts-only, the client derives percent/rate/ETA/state (recorded gap +
follow-up issue).

**Progress chip (§32.12)** — bottom-right of the viewport, one status
band above the status line: a 64 px track + accent fill (measured
fraction of the live job) + `Job: X of Y blocks`. The click toggles the
Jobs floater. The chip stays VISIBLE under the modal dialog — the
dialog consumes every press while open, so the chip has no hidden click
path, and the two never overlap geometrically (dialog centered, chip
bottom-right). Loading states: the measuring row (`90,000 of 250,000
blocks · measuring`) and the dialog's pending dots cover §32.12's
"show measuring/pending states".

## Config and persistence (§32.15)

Per-player file: `<configDir>/delta/ui/<sanitized-player>-shell.json`
(player names sanitized `[^A-Za-z0-9._-]` → `_`). Wire document, version 1:

```json
{
  "version": 1,
  "theme": "dark",
  "settings": {
    "reduceMotion": false, "textScalePct": 100, "railExpanded": true,
    "hintPinned": false, "hudVisible": true, "mouseSwapButtons": false,
    "quickMenuMode": "hold", "builderAutoCreative": false,
    "helpMode": false
  },
  "preset": "build",
  "dock": { "...": "DockLayoutCodec document, or null for an empty dock" },
  "floaters": [ { "x": 0, "y": 0, "w": 240, "h": 180,
                  "collapsed": false, "content": { "...": "a dock tree node" } } ],
  "keybinds": { "...": "KeybindCodec overrides document" },
  "onboarding": { "overlayDone": false, "tipDismissed": false,
                  "seenHints": [] }
}
```

Rules:

- **Never fatal, never silent**: a missing file loads defaults (no
  fallback flag); corrupt, oversized (> 64 KiB) or unknown-version
  documents fall back to defaults with a recorded reason that is logged.
  `version != 1` is the migration dispatch point ("unsupported version N").
- Caps: `textScalePct` clamped 75–200 (§32.13); theme validated against
  the bundled theme list on entry (a broken bundle falls back, logged).
- **Additive settings fields** (#162 `mouseSwapButtons`, #164
  `quickMenuMode`, #165 `builderAutoCreative`, #166 `onboarding`,
  #167 `helpMode`): parsed leniently — absent OR wrong-typed reads
  as the default (`false` / `"hold"` / `false` / `OnboardingState.fresh()`
  / `false`, with non-string `seenHints` entries skipped) — so a
  pre-#162 v1
  document loads with no migration and the version stays 1. An
  unknown `quickMenuMode` VALUE is rejected into the fallback path
  like an unknown preset.
- **Reset levels**: *reset layout* keeps settings and restores the current
  preset's tree, clearing floaters; *reset all* restores full defaults.
- **Export/import** (UI1): a fixed sibling file `<player>-export.json` —
  no file picker in UI1.
- **Not persisted** (UI2, documented): tool state (selection, settings,
  own-history), palette favorites/recents — session-scoped by design.

## Dock model and floaters (§32.4, §32.7)

The dock tree is the UI0 sealed `DockNode` (Panel / Split / TabGroup) laid
out by the layout engine and drawn by `DockRenderer` — unchanged wire
format, zero codec changes. **Floaters are a top-level list in the config,
not tree nodes**: a `FloatingWindow` record (x, y, w, h, collapsed,
content tree) — one-way dependency on `DockNode`, the dock tree stays
3-variant.

Drag surgery (`DockDragController`, pure):

- Pressing a panel header past the 4 px threshold detaches the panel into
  a floater (parent Split collapses; a lone TabGroup member dissolves).
- Dragging shows the drop zone: 24 px edge strips (corners resolve to
  horizontal edges first) plus the center.
- Release on an edge wraps the dock: LEFT/RIGHT → horizontal Split
  (0.3/0.7), TOP/BOTTOM → vertical Split. Release on the center tabifies
  into the first Panel/TabGroup in pre-order (dedup merge). Release
  outside commits the floater position (position memory).

A detached panel keeps its real content in the floater (the decorator
rides the floater's `drawDock` call; its body rects join the routing
snapshot).

## Viewport input ownership (§32.6)

The screen consumes its own viewport area: tool acts go through the
cursor-ray pick (`CursorPick`, REACH 8), never through the world's own
input. The secondary button cancels a pending gesture at the
`mouseClicked` gate — swap-aware since #162 (`mouseSwapButtons` maps
0↔1 for viewport gestures; chrome stays primary-only) — and is
consumed there, never reaching world input. Whether Minecraft forwards
world input to the game behind an open screen is UNVERIFIED and now
moot for the editor — while the shell is
open, input belongs to it (the UI1 doc recorded this as an open question;
#151 answered it by ownership). The world keeps RUNNING behind the
screen (§32.3 non-modal); the move gizmo draws in the world pass.
The gating was verified against the mapped jar for #165
(`handleKeybinds` runs only when no screen is up), and the builder
surface follows the same rule: while it is open, viewport input
belongs to it — world building resumes on exit.

## Accessibility (§32.13)

The full line-by-line checklist with evidence lives in
`docs/ui-accessibility.md` (UI5c, #168). Summary:

- Deterministic Tab focus order (rail tools → search → rail toggle →
  hint pin → enabled menu rows), wrapping both ends, with a visible
  focus ring. Panel widgets take focus by click; the focused widget's
  key set runs before the router.
- Hit-target floor: rows are ≥ 24 px (`controlMin`); the rail toggle,
  pin button and the #168 audit's raised rects (rail rows, search
  field, scale buttons, close glyphs, chips, dialog and job-row
  buttons) honor it.
- Disabled-with-reason everywhere: deferred menu items carry a tooltip
  reason, never a silent no-op (§32.5).
- A missing icon draws a visible red block — atlas misses are defects,
  never silence.
- Text scale (75–200%) and reduce motion APPLY (#168): `UiScale`
  derives the active theme (metrics reflow; the `controlMin` floor
  never drops below 24) and the draw seam scales glyphs by the same
  factor — byte-identical renders at 100%. Reduce motion freezes the
  busy-dot cycle (2.5 Hz < the 3 Hz flash ceiling). `hudVisible`
  still persists without pixel application (Deferred below).
- Narration announces tool changes, rejections and job statuses when
  the game narrator is active (capability-checked; limits documented
  in `docs/ui-accessibility.md`).
- Themes are contrast-checked tokens (CI `ui-token-contrast` job, ADR-22).

## Deferred (recorded, not stubbed)

- Split-ratio drag resize (drag handle UI) and panel collapse buttons —
  §32.4 lists resize/collapse as dock capabilities ("docked, tabbed,
  floated, collapsed and resized"); the P0 answer to small fixed panel
  bodies is the scrollable column above. No milestone committed.
- Quick menu (#164) — UI3. The command palette landed in #163; the
  keybind editor (remap UI) landed in #162.
- Brush (caption row only), ruler (gated), blueprints/layers/heightmap
  panel bodies (stubs) — UI3/UI5. The jobs panel body landed in #152.
- Weighted palettes, palette drag-reorder, convert-to-shape, mask
  editor, session-persistent favorites/recents — no milestone committed;
  the P0 palette is search + tag filter + favorites + recents.
- Paste ghost display (paste commits through the server clipboard; no
  client-side ghost before commit). The op progress chip landed in #152.
- Redo — M9 (§22.2). The large-edit confirm flow landed in #152 (the
  `ui.confirm` bind itself stays a status; the dialog is
  threshold-gated on the commit paths).
- Job phase labels (§31.14) — wire progress is counts-only; follow-up
  issue recorded. Admin cancel of OTHERS' jobs — the console path
  covers it; follow-up issue recorded. Pause/resume acks are in-JVM
  only (dedicated-server command-channel limitation, documented).
- Multi-box commits are sequential C2S ops; the server rate limiter may
  refuse individual ops (each refusal toasts). Copy/cut take the
  bounding box (the grammar carries one box).
- Delete renders no hatch overlay until #106 (remove-hatching).
- Gizmo drag-resize; technical-classified blocks are hidden from the
  palette; the preview seeds from the bounding box while commits are
  per-box exact (approximation documented).
- `hudVisible` pixel application — UI3+ (`textScalePct` and
  `reduceMotion` apply since #168 UI5c — `docs/ui-accessibility.md`).
- Flight has no server-side counterpart yet (ADR-24 revisit trigger:
  anti-cheat interference).

## Verification

- UI1: 107 new pure-shell unit tests (client module: 265 total, 0
  failures); codec round-trips, conflict detection, drag surgery, store
  fallbacks, escape cascade, focus order, hint fades.
- UI2 (#151): network feedback bridge (queue + key derivation, wire
  schema snapshot unchanged), client tool models (selection/settings/
  feed/history), widgets + palette (+98), panel composition
  (`PanelRowsTest` 15), feed/status tests — client module: 399 total,
  0 failures. Unit tests never bootstrap MC (no-bootstrap convention);
  the MC-facing screen/gizmo/panel drawing is proven via the nightly
  capture lanes, not unit tests. Capture-verified: the four panel bodies
  render translated content inside the body scissors (pixel + vision
  checks on the nightly shell capture), and the spike sha is unchanged
  after the popup-flush hook.
- Nightly lanes: the UI0 spike capture stays byte-identical (null
  decorator = the UI1 draw path); the UI shell capture updates by design
  (real panel bodies + translated titles replace the stubs); the E2E
  server proof line stays byte-identical (the client commit paths ride
  existing wire types). GUI scale 3 at 1280×800.
- UI4 (#152): JobBoard (+9), PanelRows jobs rows (+3, grouped counts),
  PayloadCodec estimate round-trips (+3) and the regenerated protocol
  v6 golden — client 411, network 39, server 258, core 140: 848 total,
  0 failures. E2E cases 36-39 prove the estimate (accept + far-box
  reject), pause, resume and cancel legs server-side; the `E2E OK`
  proof stays append-only (the 769-char prefix is byte-identical to the
  recorded line, four tokens appended). Capture-verified: chip bar fill
  fraction matches the measured progress (pixel-sampled), dialog
  stats, jobs rows and status compose in one shell frame; the spike sha
  is unchanged after the UI4 work.
- UI3a (#162): `KeybindEditorModel` (table order/labels/categories,
  search, capture state machine — commit/refuse/retry, default-capture
  removal, one-modifier wire rule, router-mask collision semantics,
  mouse-button codes) (+16), the additive `mouseSwapButtons` codec
  legs (+1) and the un-deferred menu row — client 428, total 865, 0
  failures. The spike sha is unchanged (the editor is a separate
  modal; the null-decorator draw path is untouched). Capture-verified
  via the new `DELTA_DEV_UI_KEYBINDS=1` lane: seeded rebinds, `*`/`!`
  markers and the conflict slot compose in one frame (cross-checked
  against the mapped jar's vanilla `Options` bytecode — keyQuickActions
  G=71, keyLoadHotbarActivator X=88, keySwapOffhand F=70, keyRight
  D=68); the shell lane proof stays `UI SHELL OK`.
- UI3b (#163): `CommandPaletteModel` (ranking tiers + stability,
  case-insensitivity, selection walking, reset-on-search, entry
  validation) (+14), client 442, total 879, 0 failures. The palette
  overlay is capture-verified in the SHELL lane (seeded searched state
  over the UI4 surfaces); spike sha unchanged. The palette capture also
  caught a pre-existing `shortcutDisplay` rendering bug — a redundant
  `"+"` concatenation rendered `Ctrl++K` / `+Del` in menu dropdowns,
  hover tooltips and the palette (the keybind editor's bind column was
  already correct); fixed in the same PR.
- UI3c (#164): `QuickMenuModel` (hold arming, release-runs/release-
  cancels, repeat no-op, toggle selection walking + clamps, click/
  Enter activation, escape semantics, mode-switch-lands-closed, wire
  round-trip, validation) (+20), the additive `quickMenuMode` codec
  legs (+1: round-trip + legacy-doc leniency, unknown value rejected)
  and the settings modal's height-driven window — client 463, total
  900, 0 failures. Capture-verified via the new
  `DELTA_DEV_UI_QUICKMENU=1` lane (the settings modal with the armed
  quick menu in one frame); spike sha unchanged; the shell lane proof
  stays `UI SHELL OK`.
- UI3d (#165): the builder surface — `FlightGrant` (grant/restore
  bookkeeping incl. the flying speed: idempotent grant, exact-state
  restore, the acceptance regression) (+6), `BuilderHotbar` (9-slot
  default set, tool/axis/snap mapping, permission gates, denial
  stamping against fake facts, validation) (+8), the session
  builder-toggle transitions (+2), the additive `builderAutoCreative`
  codec legs (+1: round-trip + legacy-doc leniency) — client 480,
  total 917, 0 failures. Capture-verified via the new
  `DELTA_DEV_UI_BUILDER=1` lane (the strip, selection-size and flight
  readouts, seeded selection + axis lock + active fill tool in one
  frame); spike sha unchanged; the shell lane proof stays
  `UI SHELL OK`.
- UI5a (#166): `OnboardingModel` (steps in the spec's 3–5 range,
  walk/back-clamp, skip/finish, highlight targets, once-per-tool
  first use, key-generic seen channel, tip eligibility, state
  round-trip + defensive copy) (+13), the additive `onboarding`
  codec legs (+1: non-default round trip, legacy-doc leniency incl.
  wrong-typed fields and non-string entries, null validation) —
  client 494, total 931, 0 failures. Capture-verified via the new
  `DELTA_DEV_UI_ONBOARDING=1` lane (the overlay open at the tool
  step: ring on the real rail, the dimmed shell legible underneath,
  Skip/Back/Next card); spike sha unchanged; the shell lane proof
  stays `UI SHELL OK`.
- UI5b (#167): `HelpModel` (cheat sheet over the live table in
  order, overrides reflected through `effective`, row validation,
  curated tip list, docs URL) (+6), `HelpDescriptions` (the audit:
  every enabled menu row / tool / panel / modal control has a key,
  unknown ids null) (+5), the tour `replay()` gate (+3), the
  un-deferred cheat-sheet row + the five new Help rows (+1) and the
  additive `helpMode` codec legs (+1: non-default round trip +
  legacy-doc leniency) — client 510, total 947, 0 failures.
  Capture-verified via the new `DELTA_DEV_UI_HELP=1` lane (the
  cheat-sheet modal seeded open: height-driven window fits the
  visible rows, title + label/bind columns compose, the live bind
  column renders the F1 help-mode row); spike sha byte-identical;
  the shell lane proof stays `UI SHELL OK`.
- UI5c (#168): `UiScale` (metrics scaling: identity at 100%, doubling
  at 200%, the 75% shrink, the controlMin ≥ 24 floor, out-of-window
  clamping) (+5), `Motion` (the busy-dot phase freezes under
  reduce-motion; 2.5 Hz < the 3 Hz flash ceiling) (+3) — client 518,
  total 955, 0 failures. Text scale and reduce motion now APPLY:
  `UiScale` derives the active theme (every layout site reads
  `theme.spacing()`, so one substitution reflows) and the draw seam
  scales glyphs by the same factor (byte-identical at 100%; the spike
  sha is invariant). The hit-target audit raised the rail rows
  (22→24), search field (16→24), scale buttons (20→24), close glyphs
  (→24² hit rects), the floater collapse zone, the chip / editor-link
  / dialog / job-row hit rects (→`controlMin`). Narration announces
  tool changes, rejection toasts and job statuses when the narrator
  is active (limits documented). Theme cycle / import / scale share
  ONE `refreshTheme` path — the stale panel theme on cycle is fixed.
  Capture-verified via the new `DELTA_DEV_UI_TEXTSCALE=75|200` lane
  (`snapshot-ui-scale.png`, `UI SCALE OK`); spike sha byte-identical;
  the shell lane proof stays `UI SHELL OK`. Checklist:
  `docs/ui-accessibility.md`.
- UI1 capture: 0.62 ms average UI frame at 1280×800 GUI scale 3 (§32.19
  profiler token in the proof line).