package com.aomarai.delta.client.ui.shell;

/**
 * The three editor modes of §32.3: Normal play (vanilla behavior, the
 * mod stays out of the way), Builder mode (creative-mode enhancements
 * without leaving first-person play) and Editor mode (the full editing
 * environment — tool rail, docked windows, hint bar, settings).
 *
 * <p>UI1 (#149) ships the Normal ↔ Editor toggle; Builder mode and its
 * quick-menu entry arrive with UI3 (#152-line work per §32.19) — the
 * enum reserves the state so mode plumbing never has to change shape.
 */
public enum EditorMode {
    NORMAL,
    BUILDER,
    EDITOR
}
