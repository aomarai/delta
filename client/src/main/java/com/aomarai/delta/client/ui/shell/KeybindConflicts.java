package com.aomarai.delta.client.ui.shell;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Conflict detection (§32.11 "defaults ... checked against vanilla and
 * popular mods for conflicts"; #149 acceptance "conflict detection vs
 * vanilla keys reported"). Pure: the game-facing layer harvests the
 * vanilla bindings from {@code Minecraft.options}' public KeyMapping
 * fields (code → owner description) and hands them in; this class
 * reports, it never rebinds — the user decides (the keybind editor is
 * UI3).
 *
 * <p>Two clash classes:
 * <ul>
 *   <li><b>delta-internal</b> — two actions on the same (code,
 *       modifier): the router would reject the second registration, so
 *       the table itself must not ship it;</li>
 *   <li><b>vs vanilla</b> — a delta binding on a code vanilla already
 *       uses. Modifier contexts are not comparable at this level
 *       (vanilla entries carry their own KeyModifier state), so a code
 *       clash is reported conservatively and the owner names the
 *       vanilla field.</li>
 * </ul>
 */
public final class KeybindConflicts {

    /** One clash: the delta action, the key, and who else holds it. */
    public record Conflict(String action, int keyCode, String modifier, String other) {}

    private KeybindConflicts() {}

    /**
     * Detect both clash classes for {@code delta} against
     * {@code vanillaByCode} (GLFW code → owner description, e.g.
     * "options.keySwapOffhand"). Delta-internal conflicts come first
     * (registration order), then vanilla clashes.
     */
    public static List<Conflict> detect(Map<String, Keybind> delta,
            Map<Integer, String> vanillaByCode) {
        List<Conflict> out = new ArrayList<>();
        // Delta-internal: group by (code, modifier).
        Map<String, List<String>> byKeyMod = new LinkedHashMap<>();
        for (Keybind b : delta.values()) {
            byKeyMod.computeIfAbsent(b.keyCode() + ":" + b.modifier(),
                    k -> new ArrayList<>()).add(b.action());
        }
        for (Map.Entry<String, List<String>> e : byKeyMod.entrySet()) {
            if (e.getValue().size() > 1) {
                int code = Integer.parseInt(e.getKey().substring(0, e.getKey().indexOf(':')));
                String mod = e.getKey().substring(e.getKey().indexOf(':') + 1);
                for (String action : e.getValue()) {
                    out.add(new Conflict(action, code, mod,
                            "delta:" + String.join(",", e.getValue())));
                }
            }
        }
        // Vs vanilla: code-level clash, conservative on modifiers.
        for (Map.Entry<String, Keybind> e : delta.entrySet()) {
            String owner = vanillaByCode.get(e.getValue().keyCode());
            if (owner != null && !e.getValue().action().equals(owner)) {
                out.add(new Conflict(e.getKey(), e.getValue().keyCode(),
                        e.getValue().modifier(), "vanilla:" + owner));
            }
        }
        return List.copyOf(out);
    }
}
