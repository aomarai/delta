package com.aomarai.delta.client.ui.shell;

/**
 * The three editor modes of §32.3: Normal play (vanilla behavior, the
 * mod stays out of the way), Builder mode (creative-mode enhancements
 * without leaving first-person play) and Editor mode (the full editing
 * environment — tool rail, docked windows, hint bar, settings).
 *
 * <p>UI1 (#149) ships the Normal ↔ Editor toggle; Builder mode
 * (#165 UI3d) arrives with its own toggle ({@code
 * ShellSession.toggleBuilderMode}) — the enum reserved the state, so
 * the mode plumbing never had to change shape.
 */
public enum EditorMode {
    NORMAL,
    BUILDER,
    EDITOR
}
