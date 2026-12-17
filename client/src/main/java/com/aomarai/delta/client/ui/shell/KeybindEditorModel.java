package com.aomarai.delta.client.ui.shell;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pure keybind-editor model (#162 UI3a, §32.3 :4490-4496): the
 * searchable action list, the press-to-capture state machine,
 * per-key and reset-all, the conflict-warning surface and the
 * import/export round trip. Zero MC imports — the screen injects the
 * vanilla GLFW-code harvest and resolves label keys.
 *
 * <p>Commit policy (§32.11 "logged, never silently rebound"; §32.3
 * :4492 "conflict warnings ... where detectable"):
 * <ul>
 *   <li>A capture that would collide with ANOTHER action's effective
 *       binding is REFUSED — the router rejects the second registration
 *       anyway (one action per (key, mask)), so committing would store
 *       a bind that can never dispatch. The screen tells the user.</li>
 *   <li>Vanilla/mod clashes are context-scoped (the screen consumes
 *       keys while open): they WARN on the row but commit.</li>
 *   <li>One modifier per binding — the §32.11 wire format carries a
 *       single modifier name; a two-modifier press reports
 *       {@link CaptureOutcome#NOT_A_KEY} so the capture retries rather
 *       than storing something unrepresentable.</li>
 * </ul>
 *
 * <p>Entries are cached until the override set changes (L74: the draw
 * path never rebuilds the list); the search filter is derived.
 */
public final class KeybindEditorModel {

    /** One rendered row: the action, its labels, bind, flags, warnings. */
    public record Entry(String actionId, String labelKey, String categoryKey,
            Keybind effective, boolean overridden, List<String> conflicts) {

        public Entry {
            conflicts = List.copyOf(conflicts);
        }
    }

    /** What a captured press did (the §32.3 warn-never-rebind policy). */
    public enum CaptureOutcome {
        /** The override now holds the captured bind (or vanished: the
         * captured bind WAS the default — §32.11 overrides-only). */
        COMMITTED,
        /** Another action holds the (key, mask) — not stored. */
        REJECTED_CLASH,
        /** Unrepresentable press (two modifiers, negative code) — retry. */
        NOT_A_KEY,
        /** No capture was in progress (screen guard). */
        IDLE
    }

    /** Action id → category slug; {@code labelKeyOf} flattens the ids. */
    private static final Map<String, String> CATEGORIES = buildCategories();

    private final Map<Integer, String> vanillaByCode;
    private final Map<String, Keybind> overrides;
    private String search = "";
    private String capturing;
    private CaptureOutcome lastOutcome = CaptureOutcome.IDLE;
    private List<String> lastOutcomeClashes = List.of();
    private List<Entry> cachedEntries;

    public KeybindEditorModel(Map<String, Keybind> overrides,
            Map<Integer, String> vanillaByCode) {
        this.overrides = new LinkedHashMap<>(overrides);
        this.vanillaByCode = Map.copyOf(vanillaByCode);
    }

    /** The vanilla harvest the screen injected (reused on import). */
    public Map<Integer, String> vanillaByCode() {
        return vanillaByCode;
    }

    /** All entries in registration order (the table order groups). */
    public List<Entry> entries() {
        if (cachedEntries == null) {
            cachedEntries = buildEntries();
        }
        return cachedEntries;
    }

    /** Entries whose action id or label key contains the search text. */
    public List<Entry> filtered() {
        String q = search.toLowerCase(Locale.ROOT);
        if (q.isEmpty()) {
            return entries();
        }
        List<Entry> out = new ArrayList<>();
        for (Entry e : entries()) {
            if (e.actionId().toLowerCase(Locale.ROOT).contains(q)
                    || e.labelKey().toLowerCase(Locale.ROOT).contains(q)) {
                out.add(e);
            }
        }
        return List.copyOf(out);
    }

    public String search() {
        return search;
    }

    public void setSearch(String s) {
        search = s == null ? "" : s;
    }

    /** The action awaiting a capture, or null. */
    public String capturing() {
        return capturing;
    }

    public boolean startCapture(String actionId) {
        if (!DefaultKeybinds.table().containsKey(actionId)) {
            return false;
        }
        capturing = actionId;
        return true;
    }

    public boolean cancelCapture() {
        if (capturing == null) {
            return false;
        }
        capturing = null;
        return true;
    }

    /**
     * Consume a captured press for the action being captured. GLFW
     * modifier bits map to the wire modifier name; Ctrl and Cmd both
     * fold to CONTROL_OR_COMMAND (the defaults' convention, §32.11
     * "macOS Ctrl→Cmd").
     */
    public CaptureOutcome capture(int keyCode, int modifierBits) {
        if (capturing == null) {
            lastOutcome = CaptureOutcome.IDLE;
            return CaptureOutcome.IDLE;
        }
        String modifier = modifierNameFor(modifierBits);
        if (modifier == null || keyCode < 0) {
            lastOutcome = CaptureOutcome.NOT_A_KEY;
            lastOutcomeClashes = List.of();
            return CaptureOutcome.NOT_A_KEY;
        }
        String action = capturing;
        Keybind candidate = new Keybind(action, keyCode, modifier);
        List<String> clashes = new ArrayList<>();
        for (Map.Entry<String, Keybind> e : effectiveMap(overrides).entrySet()) {
            if (!e.getKey().equals(action) && collides(candidate, e.getValue())) {
                clashes.add(e.getKey());
            }
        }
        if (!clashes.isEmpty()) {
            lastOutcome = CaptureOutcome.REJECTED_CLASH;
            lastOutcomeClashes = List.copyOf(clashes);
            return CaptureOutcome.REJECTED_CLASH;
        }
        if (candidate.equals(DefaultKeybinds.of(action))) {
            overrides.remove(action); // the captured bind IS the default
        } else {
            overrides.put(action, candidate);
        }
        capturing = null;
        cachedEntries = null;
        lastOutcome = CaptureOutcome.COMMITTED;
        lastOutcomeClashes = List.of();
        return CaptureOutcome.COMMITTED;
    }

    /** Drop one action's override (§32.3 "per-key reset"). */
    public void reset(String actionId) {
        if (overrides.remove(actionId) != null) {
            cachedEntries = null;
        }
    }

    /** §32.3 "reset all": every action returns to its default bind. */
    public void resetAll() {
        if (!overrides.isEmpty()) {
            overrides.clear();
            cachedEntries = null;
        }
    }

    public Map<String, Keybind> overrides() {
        return Map.copyOf(overrides);
    }

    public CaptureOutcome lastOutcome() {
        return lastOutcome;
    }

    /** The clashing actions behind the last REJECTED_CLASH. */
    public List<String> lastOutcomeClashes() {
        return lastOutcomeClashes;
    }

    /** §32.16 export: the overrides document (KeybindCodec wire format). */
    public String exportJson() {
        return KeybindCodec.serialize(overrides);
    }

    /** §32.16 import: parse through the codec — never throws. */
    public static KeybindCodec.Result parseImport(String json) {
        return KeybindCodec.parse(json);
    }

    /** True when the override set makes two actions share (key, mask). */
    public static boolean hasInternalClash(Map<String, Keybind> overrides) {
        for (KeybindConflicts.Conflict c : KeybindConflicts.detect(
                effectiveMap(overrides), Map.of())) {
            if (c.other().startsWith("delta:")) {
                return true;
            }
        }
        return false;
    }

    /**
     * Two binds collide when the router would refuse the second
     * registration: same key code AND a shared router mask.
     */
    public static boolean collides(Keybind a, Keybind b) {
        if (a.keyCode() != b.keyCode()) {
            return false;
        }
        for (int ma : a.routerMasks()) {
            for (int mb : b.routerMasks()) {
                if (ma == mb) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * GLFW modifier bits → the wire modifier name; null when the press
     * is unrepresentable (more than one modifier family).
     */
    public static String modifierNameFor(int bits) {
        int m = bits & (Keybind.MOD_SHIFT | Keybind.MOD_CONTROL
                | Keybind.MOD_ALT | Keybind.MOD_SUPER);
        if (m == 0) {
            return Keybind.MOD_NONE_NAME;
        }
        if (m == Keybind.MOD_SHIFT) {
            return Keybind.MOD_SHIFT_NAME;
        }
        if (m == Keybind.MOD_ALT) {
            return Keybind.MOD_ALT_NAME;
        }
        if ((m & (Keybind.MOD_CONTROL | Keybind.MOD_SUPER)) != 0
                && (m & (Keybind.MOD_SHIFT | Keybind.MOD_ALT)) == 0) {
            return Keybind.MOD_CONTROL_OR_COMMAND_NAME;
        }
        return null;
    }

    /** The label key of an action id: "ui.tool.fill" → the lang key. */
    public static String labelKeyOf(String actionId) {
        return "delta.ui.keybind." + actionId.substring("ui.".length())
                .replace('.', '_');
    }

    private static Map<String, Keybind> effectiveMap(Map<String, Keybind> overrides) {
        Map<String, Keybind> out = new LinkedHashMap<>();
        for (String action : DefaultKeybinds.actions()) {
            out.put(action, DefaultKeybinds.effective(action, overrides));
        }
        return out;
    }

    private List<Entry> buildEntries() {
        Map<String, Keybind> effective = effectiveMap(overrides);
        Map<String, List<String>> byAction = new LinkedHashMap<>();
        for (KeybindConflicts.Conflict c : KeybindConflicts.detect(effective, vanillaByCode)) {
            byAction.computeIfAbsent(c.action(), k -> new ArrayList<>()).add(c.other());
        }
        List<Entry> out = new ArrayList<>();
        for (String action : DefaultKeybinds.actions()) {
            out.add(new Entry(action, labelKeyOf(action), categoryKeyOf(action),
                    effective.get(action), overrides.containsKey(action),
                    byAction.getOrDefault(action, List.of())));
        }
        return List.copyOf(out);
    }

    private static String categoryKeyOf(String actionId) {
        String cat = CATEGORIES.get(actionId);
        return "delta.ui.keybind.cat." + (cat == null ? "other" : cat);
    }

    private static Map<String, String> buildCategories() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put(DefaultKeybinds.TOGGLE_EDITOR, "editor");
        m.put(DefaultKeybinds.UNDO, "history");
        m.put(DefaultKeybinds.REDO, "history");
        m.put(DefaultKeybinds.COPY, "clipboard");
        m.put(DefaultKeybinds.CUT, "clipboard");
        m.put(DefaultKeybinds.PASTE, "clipboard");
        m.put(DefaultKeybinds.DESELECT, "selection");
        m.put(DefaultKeybinds.DELETE, "selection");
        m.put(DefaultKeybinds.CONFIRM, "selection");
        m.put(DefaultKeybinds.AXIS_LOCK_X, "movement");
        m.put(DefaultKeybinds.AXIS_LOCK_Y, "movement");
        m.put(DefaultKeybinds.AXIS_LOCK_Z, "movement");
        m.put(DefaultKeybinds.PALETTE, "tools");
        m.put(DefaultKeybinds.QUICK_MENU, "tools");
        m.put(DefaultKeybinds.TOOL_SELECT, "tools");
        m.put(DefaultKeybinds.TOOL_FILL, "tools");
        m.put(DefaultKeybinds.TOOL_BRUSH, "tools");
        m.put(DefaultKeybinds.TOOL_REPLACE, "tools");
        m.put(DefaultKeybinds.TOOL_MOVE, "tools");
        // #167: help mode is not a tool/selection/history action.
        m.put(DefaultKeybinds.HELP_MODE, "other");
        return m;
    }
}
