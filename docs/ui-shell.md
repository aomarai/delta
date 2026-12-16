# UI1 editor shell (#149)

The editor shell is the UI1 milestone of the design doc's §32 UI program:
mode structure (§32.3), tool rail (§32.4), dock and floaters (§32.4,
§32.7), hint bar (§32.6), menus (§32.4), keybinds (§32.11), settings and
accessibility (§32.13), persistence (§32.15). It ships the shell only —
the P0 tools themselves land with UI2 (#151).

## Architecture (§32.15 layering)

Two layers, one package boundary:

- **Pure shell** — `client/src/main/java/com/aomarai/delta/client/ui/shell/`
  minus `EditorShellScreen`: zero Minecraft types, unit-testable without a
  game bootstrap (the repo's no-bootstrap convention). Config + codecs
  (`ShellConfig`, `ShellConfigCodec`, `KeybindCodec`), the keybind table
  (`DefaultKeybinds`, `KeybindConflicts`), tool catalog (`ShellTools`),
  layout presets (`LayoutPresets`), menu model (`MenuModel`), hint bar
  (`HintBar`), Escape cascade (`EscapeCascade`), focus order (`FocusOrder`),
  dock drag surgery (`DockDragController`), live state (`ShellSession`),
  persistence (`ShellStore`, `FloatingWindow`, `EditorMode`).
- **MC layer** — `EditorShellScreen` (the `Screen`), the dev-gated wiring
  (`ui/dev/ShellKeybinds`, `ui/dev/ShellTick`), and the snapshot harness
  lane (`dev/ClientSnapshotHarness`).

Both layers build on the UI0 toolkit (ADR-22): design tokens, baked icon
atlas, dock layout engine + renderer, keybind router, widgets, profiler.
The dock renderer was extracted from the UI0 spike into
`client/ui/dock/DockRenderer` so the shell and the spike share ONE draw
path (the spike capture re-verified byte-stable behavior after extraction).

`ShellSession` is a static-surviving live state holder: §32.3 "leaving
editor mode keeps the tool and settings state" — closing and reopening the
screen resumes the same session for the whole client run.

## Keybinds (§32.11)

Defaults (GLFW codes hardcoded — `org.lwjgl.glfw` is not on the client
classpath; `Ctrl` means `MOD_CONTROL_OR_COMMAND`, i.e. Cmd on macOS):

| Action | Default | Wiring in UI1 |
| --- | --- | --- |
| `ui.toggle_editor` | Right Shift | real — opens/closes the shell (dev-gated bind, `ShellKeybinds`) |
| `ui.tool.select` / `fill` / `brush` / `replace` / `move` | S / F / B / R / M | real — selects the rail tool |
| `ui.axis_lock_x` / `y` / `z` | X / Y / Z | real — toggles the axis lock (mode indicator + hint bar) |
| `ui.undo` / `redo` | Ctrl/Cmd+Z / Ctrl/Cmd+Y | feedback — `*_pending` status line until UI2 |
| `ui.copy` / `cut` / `paste` | Ctrl/Cmd+C / X / V | feedback — until UI2/UI4 |
| `ui.delete` | Del | feedback — until UI2 |
| `ui.deselect` | Ctrl/Cmd+D | feedback — until UI2 |
| `ui.confirm` | Enter | feedback — confirm flow until UI2 |
| `ui.palette` | Ctrl/Cmd+K | feedback — palette UI is UI3 |

Every bind is real infrastructure from day one: registered in the router,
remappable (overrides-only storage, `KeybindCodec` v1), conflict-checked
against vanilla bindings at registration (`KeybindConflicts`, logged,
never silently rebound). The feedback statuses are the §32.11 "no hidden
gestures" rule: a routed key always answers visibly.

Escape is NOT a bind: §32.6 cascade — settings → menu → search text →
tool pending → tool active, and it never closes the editor. Tab /
Shift+Tab walk the focus order (§32.13, wrapping both ends).

## Config and persistence (§32.15)

Per-player file: `<configDir>/delta/ui/<sanitized-player>-shell.json`
(player names sanitized `[^A-Za-z0-9._-]` → `_`). Wire document, version 1:

```json
{
  "version": 1,
  "theme": "dark",
  "settings": {
    "reduceMotion": false, "textScalePct": 100, "railExpanded": true,
    "hintPinned": false, "hudVisible": true
  },
  "preset": "build",
  "dock": { "...": "DockLayoutCodec document, or null for an empty dock" },
  "floaters": [ { "x": 0, "y": 0, "w": 240, "h": 180,
                  "collapsed": false, "content": { "...": "a dock tree node" } } ],
  "keybinds": { "...": "KeybindCodec overrides document" }
}
```

Rules:

- **Never fatal, never silent**: a missing file loads defaults (no
  fallback flag); corrupt, oversized (> 64 KiB) or unknown-version
  documents fall back to defaults with a recorded reason that is logged.
  `version != 1` is the migration dispatch point ("unsupported version N").
- Caps: `textScalePct` clamped 75–200 (§32.13); theme validated against
  the bundled theme list on entry (a broken bundle falls back, logged).
- **Reset levels**: *reset layout* keeps settings and restores the current
  preset's tree, clearing floaters; *reset all* restores full defaults.
- **Export/import** (UI1): a fixed sibling file `<player>-export.json` —
  no file picker in UI1.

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

## Accessibility (§32.13)

- Deterministic Tab focus order (rail tools → search → rail toggle → hint
  pin → enabled menu rows), wrapping both ends, with a visible focus ring.
- Hit-target floor: rows are ≥ 24 px (`controlMin`); the rail toggle and
  pin button honor it.
- Disabled-with-reason everywhere: deferred menu items carry a tooltip
  reason (UI2/UI3), never a silent no-op (§32.5).
- A missing icon draws a visible red block — atlas misses are defects,
  never silence.
- Text scale (75–200%), reduce motion and HUD visibility persist and
  validate now; **pixel-level application is deferred** — font scaling
  rides the Typography token hooks that land with UI2+.
- Themes are contrast-checked tokens (CI `ui-token-contrast` job, ADR-22).

## Deferred (recorded, not stubbed)

- Split-ratio drag resize (drag handle UI) — UI2.
- Quick menu, command palette UI, keybind EDITOR (remap UI) — UI3.
- Operations menu content (fill/replace/move/ruler panels) — UI2/UI4;
  jobs/blueprints panel ids are registered, content deferred.
- `textScalePct` / `hudVisible` / `reduceMotion` pixel application — UI2+.
- Undo/redo/copy/cut/paste/delete/palette action wiring — UI2/UI3
  (binds and feedback are live; see the table above).
- Flight has no server-side counterpart yet (ADR-24 revisit trigger:
  anti-cheat interference).

**Viewport fall-through honesty**: the screen consumes no clicks over the
open viewport (`mouseClicked` returns false there). Whether Minecraft
forwards world input to the game behind an open screen is UNVERIFIED — if
it does not, viewport interaction simply starts when UI2 tools open the
selection flow. Recorded here and in the screen javadoc rather than
guessed at.

## Verification

- 107 new pure-shell unit tests (client module: 265 total, 0 failures);
  codec round-trips, conflict detection, drag surgery, store fallbacks,
  escape cascade, focus order, hint fades.
- Nightly preview lane: `DELTA_DEV_UI_SHELL=1` third boot captures
  `snapshot-ui-shell.png` with the `UI SHELL OK` proof line carrying the
  §32.19 profiler token (non-comparing until UI2 lands stable tool
  panels). UI1 capture: 0.62 ms average UI frame at 1280×800 GUI scale 3.
- E2E server proof line unchanged (byte-identical) — UI1 touches no
  server-side path.
