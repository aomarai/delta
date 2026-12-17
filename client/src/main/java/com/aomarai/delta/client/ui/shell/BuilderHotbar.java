package com.aomarai.delta.client.ui.shell;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The builder hotbar set (#165 UI3d, §32.8 :4345-4346 "hotbar sets …
 * material palettes are not lost"; §32.3 :4088-4091 "selection and
 * basic tools on the hotbar"): the fixed 9-slot default set mapping
 * the frequent actions onto the number keys — the five P0 tools, the
 * three axis locks and the grid-snap toggle. Pure data: slots carry
 * label keys (§22.7), the baked icon id where one exists (null = the
 * slot draws its {@code glyph} text), and the keybind action id the
 * activation routes through {@code handleAction} (null for the snap
 * toggle — it has no keybind row; the screen flips the tool state
 * directly).
 *
 * <p>Named sets, per-player storage and set switching are P1 (parity
 * matrix §34.4 "Hotbar Sets — Par P1") and the virtual-hotbar-slot
 * rendering question is ADR-36 (Proposed): this v1 ships the ONE
 * default set as a pure mapping; the set shape leaves room for named
 * sets without changing the activation contract.
 *
 * <p>Denied-with-reason (§32.3 :4075-4076, §19.4): {@link #applyDenials}
 * stamps a reason key onto the slots whose permission the server
 * summary denies — the same pattern {@code MenuModel.ShellFacts} drives
 * for the menu rows, keyed by action id so one facts map serves both
 * surfaces. Denied slots draw dimmed with the reason on hover; they
 * never disappear (the §33.5 badge rule: players understand WHY a
 * feature is unavailable).
 */
public final class BuilderHotbar {

    /** The default set's slot count — the number keys 1..9 map onto it. */
    public static final int SLOTS = 9;

    /** What a slot does when activated. */
    public enum Kind {
        /** Selects a P0 tool (routes through the tool keybind action). */
        TOOL,
        /** Toggles an axis lock (routes through the axis keybind action). */
        AXIS_LOCK,
        /** Flips the move tool's snap-to-grid toggle (no keybind row). */
        SNAP_TOGGLE
    }

    /**
     * One hotbar slot. {@code icon} is the baked atlas id or null (text
     * slots draw {@code glyph}); {@code actionId} is the keybind action
     * the activation routes through, or null for the snap toggle;
     * {@code deniedReasonKey} is null while allowed (§32.5 pattern).
     */
    public record Slot(int index, String id, String labelKey, String icon,
            String glyph, String actionId, Kind kind, String deniedReasonKey) {

        public Slot {
            if (index < 0 || index >= SLOTS) {
                throw new IllegalArgumentException("slot index " + index);
            }
            if (id == null || id.isEmpty()) {
                throw new IllegalArgumentException("slot id");
            }
            if (labelKey == null || labelKey.isEmpty()) {
                throw new IllegalArgumentException("slot label key for " + id);
            }
            if (kind == null) {
                throw new IllegalArgumentException("slot kind for " + id);
            }
            if (icon == null && glyph == null) {
                throw new IllegalArgumentException("slot draw for " + id);
            }
        }

        /** A copy stamped with the denial reason (null clears it). */
        Slot withDeniedReason(String reasonKey) {
            return new Slot(index, id, labelKey, icon, glyph, actionId, kind,
                    reasonKey);
        }
    }

    private static final Slot[] DEFAULT = {
            new Slot(0, "tool.select", "delta.ui.tool.select", "select", null,
                    DefaultKeybinds.TOOL_SELECT, Kind.TOOL, null),
            new Slot(1, "tool.fill", "delta.ui.tool.fill", "fill", null,
                    DefaultKeybinds.TOOL_FILL, Kind.TOOL, null),
            new Slot(2, "tool.brush", "delta.ui.tool.brush", "brush", null,
                    DefaultKeybinds.TOOL_BRUSH, Kind.TOOL, null),
            new Slot(3, "tool.replace", "delta.ui.tool.replace", "replace", null,
                    DefaultKeybinds.TOOL_REPLACE, Kind.TOOL, null),
            new Slot(4, "tool.move", "delta.ui.tool.move", "move", null,
                    DefaultKeybinds.TOOL_MOVE, Kind.TOOL, null),
            new Slot(5, "lock.x", "delta.ui.builder.lock_x", null, "X",
                    DefaultKeybinds.AXIS_LOCK_X, Kind.AXIS_LOCK, null),
            new Slot(6, "lock.y", "delta.ui.builder.lock_y", null, "Y",
                    DefaultKeybinds.AXIS_LOCK_Y, Kind.AXIS_LOCK, null),
            new Slot(7, "lock.z", "delta.ui.builder.lock_z", null, "Z",
                    DefaultKeybinds.AXIS_LOCK_Z, Kind.AXIS_LOCK, null),
            new Slot(8, "snap", "delta.ui.builder.snap", null, "S",
                    null, Kind.SNAP_TOGGLE, null),
    };

    /**
     * The permission summary flags that gate each tool slot (§19.5
     * {@code editor.tool.*} resolution; the client never re-derives —
     * it reads the server's summary). Keyed by slot id. The axis locks
     * and the snap toggle are client-side UI state — never denied.
     */
    private static final Map<String, ToolGate> GATES = Map.of(
            "tool.select", ToolGate.CAN_USE,
            "tool.fill", ToolGate.CAN_FILL,
            "tool.brush", ToolGate.CAN_MUTATE,
            "tool.replace", ToolGate.CAN_REPLACE,
            "tool.move", ToolGate.CAN_MUTATE);

    /** Which {@code S2CPermissionSummary} flag gates a slot. */
    public enum ToolGate {
        CAN_USE, CAN_MUTATE, CAN_FILL, CAN_REPLACE
    }

    private BuilderHotbar() {}

    /** The default set (fresh Slot copies — callers may re-stamp). */
    public static List<Slot> defaultSet() {
        return List.of(DEFAULT);
    }

    /**
     * The default set with denials stamped (§32.3 :4075-4076): slots
     * present in {@code deniedReasons} (keyed by slot id, value = the
     * tooltip reason key) come back carrying that reason; every other
     * slot is untouched. The {@code MenuModel.ShellFacts} pattern,
     * keyed for the builder surface — pure so the denial mapping is
     * unit-testable against fake facts.
     */
    public static List<Slot> applyDenials(Map<String, String> deniedReasons) {
        Slot[] out = new Slot[DEFAULT.length];
        for (int i = 0; i < DEFAULT.length; i++) {
            String reason = deniedReasons.get(DEFAULT[i].id());
            out[i] = reason == null ? DEFAULT[i] : DEFAULT[i].withDeniedReason(reason);
        }
        return List.of(out);
    }

    /** The slot at {@code index} (0-based), or empty when out of range. */
    public static Optional<Slot> slot(int index) {
        if (index < 0 || index >= SLOTS) {
            return Optional.empty();
        }
        return Optional.of(DEFAULT[index]);
    }

    /** The gating flag of a slot id, or empty (never-denied slots). */
    public static Optional<ToolGate> gateOf(String slotId) {
        return Optional.ofNullable(GATES.get(slotId));
    }

    /** The per-slot reason key template for a denied gate (§19.4). */
    public static String deniedReasonKey(String slotId) {
        return "delta.ui.builder.denied." + slotId.substring("tool.".length());
    }
}
