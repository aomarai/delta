/**
 * The UI1 editor shell (§32.19 UI1 row; §32.15 "editor-ui" layer):
 * mode switching, top bar, tool rail, dock system extensions, hint
 * bar, settings, layout persistence and the keybind foundation.
 *
 * <p>Layering rule (§32.15): everything in {@code ui.shell} except the
 * game-facing screen and its dev wiring is PURE — zero Minecraft
 * imports, headless-unit-testable, on the same convention as the UI0
 * toolkit packages. The game-facing half ({@code EditorShellScreen},
 * dev keybinds, harness capture lane) is thin and proven by the
 * nightly shell capture, never by unit tests (no-bootstrap convention).
 */
package com.aomarai.delta.client.ui.shell;
