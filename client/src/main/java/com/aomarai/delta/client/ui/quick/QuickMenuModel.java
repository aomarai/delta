package com.aomarai.delta.client.ui.quick;

import java.util.List;

/**
 * The quick menu model (#164 UI3c). Spec anchors: §32.3 :4064-4066
 * ("the hold-to-open quick menu is the left Alt key; both are
 * remappable"), :4495 ("hold-to-open interactions always have a
 * toggle alternative (accessibility)"), :4498-4499 ("Hold for quick
 * menu — Left Alt — Option to switch to toggle instead of hold") and
 * §32.13 :4587-4588 ("alternatives to hold gestures: toggle options,
 * and no required simultaneous chords that cannot be remapped").
 *
 * <p>Pure data: the screen resolves translation keys and live shortcut
 * displays into pre-resolved strings at menu build (§22.7 stays in the
 * game-facing layer), so this class has zero MC imports and the draw
 * path allocates nothing (L74).
 *
 * <p>Two invocation modes:
 * <ul>
 *   <li>{@link Mode#HOLD} — the bind key arms the menu on press; the
 *       row under the cursor highlights; releasing the key over a row
 *       runs it, releasing anywhere else cancels. The release is the
 *       ONLY activation path in hold mode — a click never fires an
 *       action (the key is still down; running on click would beat the
 *       release to it).</li>
 *   <li>{@link Mode#TOGGLE} — the bind key opens the menu; arrows walk
 *       the selection, Enter or a click runs it, Escape or an outside
 *       click closes it. The accessibility alternative to holding a
 *       key (:4495) — no gesture stamina required.</li>
 * </ul>
 *
 * <p>Invariants the acceptance criteria pin: press while open is a
 * no-op (GLFW/OS key repeat cannot re-arm or double-fire); a mode
 * switch always lands CLOSED (no stuck-open state); Escape cancels
 * from either mode and never activates (§32.6 — cancel layers, never
 * confirm); release after a cancel is inert.
 */
public final class QuickMenuModel {

    /** The invocation mode (§32.3 :4498-4499). Wire strings persist in ShellConfig. */
    public enum Mode {
        HOLD("hold"),
        TOGGLE("toggle");

        private final String wire;

        Mode(String wire) {
            this.wire = wire;
        }

        /** The persisted wire string (§32.16 config). */
        public String wire() {
            return wire;
        }

        /** null for an unknown wire — the caller decides the fallback. */
        public static Mode fromWire(String wire) {
            for (Mode m : values()) {
                if (m.wire.equals(wire)) {
                    return m;
                }
            }
            return null;
        }
    }

    /**
     * One menu row. {@code label} is resolved display text;
     * {@code shortcut} (the live bind display, §32.4) is nullable —
     * empty strings normalize to null, mirroring the palette's Entry.
     */
    public record Entry(String id, String label, String shortcut) {
        public Entry {
            if (id == null || id.isEmpty()) {
                throw new IllegalArgumentException("entry id");
            }
            if (label == null || label.isEmpty()) {
                throw new IllegalArgumentException("entry label for " + id);
            }
            if (shortcut != null && shortcut.isEmpty()) {
                shortcut = null;
            }
        }
    }

    private final List<Entry> entries;
    private Mode mode;
    private boolean open;
    private int selected = -1;

    public QuickMenuModel(Mode mode, List<Entry> entries) {
        if (mode == null) {
            throw new IllegalArgumentException("mode");
        }
        if (entries == null) {
            throw new IllegalArgumentException("entries");
        }
        this.mode = mode;
        this.entries = List.copyOf(entries);
    }

    public Mode mode() {
        return mode;
    }

    public List<Entry> entries() {
        return entries;
    }

    public boolean isOpen() {
        return open;
    }

    /** The selected row (TOGGLE mode), or -1 when nothing is selected. */
    public int selected() {
        return selected;
    }

    /**
     * The bind key went down: arm the menu (hold mode) or open it with
     * the first row selected (toggle mode). A press while open is a
     * no-op — key repeat must not re-arm or reset the selection.
     */
    public void press() {
        if (open) {
            return;
        }
        open = true;
        selected = mode == Mode.TOGGLE && !entries.isEmpty() ? 0 : -1;
    }

    /**
     * The bind key came up (hold mode only): the row under the cursor
     * runs when it is inside the list; releasing anywhere else cancels
     * (release-outside cancels — the menu never fires a stray action).
     *
     * @param row the row index under the cursor at release, or -1
     * @return the entry that ran, or null when the release cancelled
     */
    public Entry release(int row) {
        if (!open || mode != Mode.HOLD) {
            return null;
        }
        open = false;
        selected = -1;
        if (row < 0 || row >= entries.size()) {
            return null;
        }
        return entries.get(row);
    }

    /**
     * A click on a row (toggle mode only): runs it and closes. Hold
     * mode ignores clicks — the release path owns activation there.
     *
     * @return the entry that ran, or null when nothing ran
     */
    public Entry click(int row) {
        if (!open || mode != Mode.TOGGLE) {
            return null;
        }
        if (row < 0 || row >= entries.size()) {
            return null;
        }
        open = false;
        selected = -1;
        return entries.get(row);
    }

    /**
     * Enter on the selected row (toggle mode only): runs it and closes.
     *
     * @return the entry that ran, or null when nothing ran
     */
    public Entry activateSelected() {
        if (!open || mode != Mode.TOGGLE || selected < 0 || selected >= entries.size()) {
            return null;
        }
        Entry entry = entries.get(selected);
        open = false;
        selected = -1;
        return entry;
    }

    /**
     * Arrow walk (toggle mode only): clamped at both ends — the
     * selection never wraps out of the visible window silently.
     */
    public void moveSelection(int delta) {
        if (!open || mode != Mode.TOGGLE || entries.isEmpty()) {
            return;
        }
        int from = selected < 0 ? 0 : selected;
        selected = Math.max(0, Math.min(entries.size() - 1, from + delta));
    }

    /** An outside press (toggle mode only): closes without running. */
    public void outsideClick() {
        if (mode != Mode.TOGGLE) {
            return;
        }
        open = false;
        selected = -1;
    }

    /**
     * Escape (§32.6: cancel layers, never confirm): closes from either
     * mode. Inert when already closed.
     */
    public void escape() {
        open = false;
        selected = -1;
    }

    /**
     * Switch the invocation mode (the settings row). A switch always
     * lands CLOSED — the acceptance criterion "no stuck-open state
     * after mode switches" is structural, not incidental: a menu
     * armed for release can never survive into click semantics.
     */
    public void setMode(Mode next) {
        if (next == null) {
            throw new IllegalArgumentException("mode");
        }
        mode = next;
        open = false;
        selected = -1;
    }
}
