package com.aomarai.delta.client.ui.shell;

import com.aomarai.delta.client.ui.dock.DockNode;
import com.aomarai.delta.client.ui.tool.ToolState;
import java.util.List;

/**
 * Live editor-session state (§32.3 "leaving editor mode preserves tool
 * and settings state"; §32.6 escape cascade + hint fade; §32.11
 * modifier state). Pure and mutable by design: one instance lives for
 * the whole client session (the screen keeps it in a static field so it
 * survives close/reopen), and every mode switch reads/writes it instead
 * of rebuilding — that IS the §32.3 persistence guarantee in UI1.
 *
 * <p>The persisted half (theme, settings, preset, saved tree, saved
 * floaters, overrides) lives in {@link ShellConfig}; this class holds
 * the live editing state derived from it plus the volatile session
 * facts (mode, active tool, axis lock, held modifiers, gesture
 * state, hint fade, last action) and the tool state (#151: selection
 * region, per-tool settings, own-session history — §32.3 preserves it
 * across mode exits like everything else here).
 */
public final class ShellSession {

    /** The neutral tool id (null activeToolId = neutral cursor, §32.6). */
    private EditorMode mode = EditorMode.NORMAL;
    private String activeToolId = "select";
    private String axisLock;
    private boolean shiftHeld;
    private boolean ctrlHeld;
    private boolean altHeld;
    private boolean gesturePending;
    private boolean toolStatePending;
    private DockNode dockRoot;
    private List<FloatingWindow> floaters;
    private String preset;
    private final ToolState toolState = new ToolState();
    private final HintBar.Fade hintFade = new HintBar.Fade();
    private String lastAction;

    /** A fresh session seeded from the persisted config (§32.3 state preserved). */
    public ShellSession(ShellConfig config) {
        this.dockRoot = config.dockRoot();
        this.floaters = config.floaters();
        this.preset = config.preset();
    }

    /**
     * The tool state (#151): selection region, per-tool settings and the
     * own-session history. Lives here so mode exit preserves it (§32.3);
     * never persisted to disk (ShellConfig owns persistence).
     */
    public ToolState toolState() {
        return toolState;
    }

    public EditorMode mode() {
        return mode;
    }

    /**
     * Toggle Normal ↔ Editor (§32.3). The builder surface (#165 UI3d)
     * has its own toggle — {@link #toggleBuilderMode} — so this stays
     * Normal ↔ Editor. Leaving editor mode preserves tool, dock,
     * floaters and hint state — nothing is reset here.
     */
    public void toggleMode() {
        mode = mode == EditorMode.EDITOR ? EditorMode.NORMAL : EditorMode.EDITOR;
    }

    /**
     * Toggle Builder mode (§32.8, #165): BUILDER → NORMAL exits the
     * builder surface; from NORMAL or EDITOR it enters ("mode changes
     * are immediate" — no state is reset, §32.3: tool, selection, axis
     * lock and hint state survive every transition). The flight
     * grant/restore bookkeeping is screen-side (ADR-24,
     * {@link FlightGrant}); the presentation is the screen's builder
     * variant.
     */
    public void toggleBuilderMode() {
        mode = mode == EditorMode.BUILDER ? EditorMode.NORMAL : EditorMode.BUILDER;
    }

    public void setMode(EditorMode m) {
        if (m == null) {
            throw new IllegalArgumentException("mode");
        }
        mode = m;
    }

    public String activeToolId() {
        return activeToolId;
    }

    /** Select a tool (§32.4 rail highlight); unknown id → IAE. */
    public void setActiveToolId(String id) {
        if (id == null || ShellTools.byId(id).isEmpty()) {
            throw new IllegalArgumentException("unknown tool '" + id + "'");
        }
        if (!id.equals(activeToolId)) {
            activeToolId = id;
            hintFade.onHintChange();
        }
    }

    /** Leave the tool for the neutral cursor (§32.6 cascade stage 3). */
    public void clearTool() {
        if (activeToolId != null) {
            activeToolId = null;
            hintFade.onHintChange();
        }
    }

    public String axisLock() {
        return axisLock;
    }

    /**
     * Axis lock toggle (§32.11 ui.axis_lock_x/y/z): pressing the same
     * axis again releases it; a different axis switches.
     */
    public void toggleAxisLock(String axis) {
        if (axis == null || axis.isEmpty()) {
            throw new IllegalArgumentException("axis");
        }
        axisLock = axis.equals(axisLock) ? null : axis;
        hintFade.onHintChange();
    }

    public boolean shiftHeld() {
        return shiftHeld;
    }

    public boolean ctrlHeld() {
        return ctrlHeld;
    }

    public boolean altHeld() {
        return altHeld;
    }

    /**
     * Held-modifier state (§32.6 "hints change as modifier keys are
     * pressed"): a change restarts the hint fade.
     */
    public void updateModifiers(boolean shift, boolean ctrl, boolean alt) {
        if (shift != shiftHeld || ctrl != ctrlHeld || alt != altHeld) {
            shiftHeld = shift;
            ctrlHeld = ctrl;
            altHeld = alt;
            hintFade.onHintChange();
        }
    }

    public boolean gesturePending() {
        return gesturePending;
    }

    /** A world gesture (drag, gizmo) is in flight — Escape cancels it first (§32.6). */
    public void setGesturePending(boolean v) {
        gesturePending = v;
    }

    public boolean toolStatePending() {
        return toolStatePending;
    }

    /** The active tool holds pending state — Escape clears it second (§32.6). */
    public void setToolStatePending(boolean v) {
        toolStatePending = v;
    }

    /** The escape stage a press starts from (§32.6 order). */
    public EscapeCascade.Stage escapeStage() {
        return EscapeCascade.entryFor(gesturePending, toolStatePending,
                activeToolId != null);
    }

    /**
     * Apply one Escape press (§32.6 cascade): cancel the gesture, else
     * clear pending tool state, else leave the tool for the neutral
     * cursor, else nothing. NEVER closes the editor (§32.6 property,
     * executable via {@link EscapeCascade#closesEditor}).
     */
    public void advanceEscape() {
        switch (escapeStage()) {
            case GESTURE -> gesturePending = false;
            case TOOL_PENDING -> toolStatePending = false;
            case TOOL_ACTIVE -> clearTool();
            case NEUTRAL -> { /* nothing left to cancel */ }
        }
    }

    /** One successful use of the active tool (§32.6 hint fade). */
    public void hintSuccess() {
        hintFade.onSuccess();
    }

    public HintBar.Fade hintFade() {
        return hintFade;
    }

    public DockNode dockRoot() {
        return dockRoot;
    }

    public void setDockRoot(DockNode dockRoot) {
        this.dockRoot = dockRoot;
    }

    public List<FloatingWindow> floaters() {
        return floaters;
    }

    public void setFloaters(List<FloatingWindow> floaters) {
        this.floaters = List.copyOf(floaters);
    }

    public String preset() {
        return preset;
    }

    public void setPreset(String preset) {
        if (LayoutPresets.Preset.fromWire(preset) == null) {
            throw new IllegalArgumentException("unknown preset '" + preset + "'");
        }
        this.preset = preset;
    }

    /** Status text of the last action (undo/redo/tool feedback, §32.6). */
    public String lastAction() {
        return lastAction;
    }

    public void setLastAction(String text) {
        this.lastAction = text;
    }

    /**
     * Re-sync the live layout fields from a freshly loaded/persisted
     * config (file load, preset switch, reset levels) — volatile
     * session state (mode, tool, modifiers) is untouched (§32.3).
     */
    public void applyLayout(ShellConfig config) {
        this.dockRoot = config.dockRoot();
        this.floaters = config.floaters();
        this.preset = config.preset();
    }
}
