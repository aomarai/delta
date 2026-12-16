# UI input rules

The §32.15 input system, as implemented by the UI0 toolkit spike (#148) and
its rules doc counterpart. §32.20 flags mouse-capture switching as
"error-prone … needs early prototyping and clear rules" — these are the
rules. The decisions live as **pure predicates** in
`client/src/main/java/com/aomarai/delta/client/ui/input/` so they are
headless-unit-testable; the game-facing wiring
(`ToolkitSpikeScreen`) feeds them real screen events.

## Modes

`Mode` (pure enum) has exactly two states:

| Mode | Mouse | Who owns input |
| --- | --- | --- |
| `VIEWPORT` | captured — looking and tools | the game |
| `UI` | free cursor | panels and widgets |

`InputRules` decides every transition; `Mode` is only the state.

## Transition rules

1. **Opening any screen with interactive content switches to UI mode** —
   `onScreenOpened(current)` returns `UI` unconditionally. The free cursor
   takes over the moment a panel is on screen.
2. **Closing the last screen returns to viewport mode** —
   `onScreenClosed(current, screensOpenAfterClose)`: while any screen
   remains on the stack, UI mode holds; only the last close flips to
   `VIEWPORT`.
3. **A miss click never flips the mode** — `onMissClick(current)` returns
   `current`. A click that lands on no UI box while in UI mode stays in UI
   mode. Click-through to the viewport is a settings choice (UI1+), never
   an implicit mode flip: implicit flips are exactly the error-prone
   switching §32.20 warns about.
4. **Text fields take priority for typing** —
   `typingGoesToFocusedField(focused)` is the identity: while a text field
   holds focus, character input goes to the field and keybinds do not fire
   on typing keys. The screen asks the focused field first; the router only
   sees keys that were not consumed as text.

Tests: `InputRulesTest` (5 tests) pins every rule above, headlessly.

## Hit testing (z-order)

`HitTester` (pure) resolves clicks against the laid-out box list:

- paint order **is** the tree pre-order of `LayoutResult.boxes()` — the
  engine emits boxes pre-order, so list position doubles as z-order;
- `hitTestTopmost` walks the list **topmost first** (reverse pre-order) and
  returns the first containing box: overlapping panels resolve to whichever
  was drawn last;
- `hitTestAllTopmostFirst` returns every containing box, topmost first
  (tooltip / stack resolution);
- `LayoutBox.contains` is **half-open**: `x <= px < x + w`, `y <= py < y +
  h`. Two boxes sharing an edge never both claim the boundary pixel, so a
  point on a seam hits exactly one box.

Tests: `HitTesterTest` (4 tests).

## Keybind routing

`KeybindRouter` (pure) is the central router — §32.15: "a central router
prevents one action triggering two keybinds". One registry, one dispatch;
a key press resolves to **at most one action**, no matter how many
components listen.

Registration rules keep the guarantee honest:

- **one key + modifiers → exactly one action.** Registering a key that is
  already taken by another action is **rejected** (`register` returns
  `false`, the existing binding is untouched) — the caller learns, the user
  never gets two actions from one press.
- **re-registering the same action under the same key is idempotent**
  (`true`, no duplicate).
- **one action → many keys** is allowed (`bindingCountFor`), but dispatch
  still returns the action **once per press**.

Key identity is `(keyCode << 8) | (modifiers & 0xFF)` — the same key with
different modifiers is a different binding.

Dispatch order in the screen (`ToolkitSpikeScreen.keyPressed`):

1. focused widgets get first refusal (`ButtonWidget.keyPressed`);
2. text-field priority (rule 4 above) — typing keys never reach the router
   while a field holds focus;
3. `router.dispatch(key, modifiers)` — one action at most;
4. unconsumed keys fall through to vanilla handling (`super.keyPressed`).

Tests: `KeybindRouterTest` (7 tests) pins rejection, idempotence,
multi-key actions and single-dispatch.

## Coexistence with vanilla screens

- The spike screen overrides `isPauseScreen()` to `false`: opening it does
  not pause the single-player game, and it plays by the same rules as any
  other screen on the stack.
- Registered bindings live in the Delta router, not in GLFW callbacks —
  vanilla key handling keeps working for everything the router does not
  consume (rule 4's fall-through).
- Screen-stack mode transitions (rules 1–2) are written against
  `screensOpenAfterClose`, so Delta panels and vanilla screens share one
  stack with one set of rules.

## Dev gating

The spike's game-facing layer never ships to normal players:

- `ToolkitKeybinds` registers the **G** key (`GLFW_KEY_G` = 71, the raw
  code because org.lwjgl.glfw is not on the client classpath) **only when
  `DELTA_DEV_UI=1`**; production users never see the binding.
- `ToolkitSpikeTick` drives the harness capture lane only when
  `DELTA_DEV_UI_SPIKE=1` (nightly preview, non-blocking).
- In-screen: the **B** key (`KEY_INFO_DEMO` = 66) toggles `infoOpen` — the
  dev overlay (profiler token, demo counters) and the router introspection
  lines. The overlay rides the same gate because at the capture window's
  short dock it would cover panel bodies; the title bar carries the
  `B=info` hint.

## See also

- `docs/spikes/spike-d-ui0-toolkit.md` — the spike record (findings,
  performance numbers).
- `docs/adr/ADR-22-ui-toolkit-choice.md` — the toolkit decision.
- Design doc §32.15 (input system), §32.20 (mouse-capture risk), §32.13
  (keyboard reachability: every panel and control reachable by keyboard).
