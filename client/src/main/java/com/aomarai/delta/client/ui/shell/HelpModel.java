package com.aomarai.delta.client.ui.shell;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * The help panel's CONTENT (#167 UI5b, §32.9's panel table "Help —
 * Learn: interactive tour, tip list, shortcut cheat sheet, link to
 * the docs"): the cheat-sheet composition and the curated tip list.
 * The tour replay itself is {@link OnboardingModel#replay()} and the
 * docs link is {@link #DOCS_URL}; the screen opens the modal, the
 * browser and the replay.
 *
 * <p>Pure (zero MC imports), unit-tested. Cheat-sheet rows resolve
 * through the caller's functions so composition stays testable: the
 * screen passes the keybind label resolver and {@code shortcutDisplay}
 * — which runs through {@link DefaultKeybinds#effective}, so the
 * cheat sheet reflects rebinds and per-user overrides automatically
 * (the acceptance's "composition tests reflecting overrides and
 * defaults"). Tip rows carry LANG KEYS (§22.7) — the screen resolves
 * them once per open, never per frame (L74).
 */
public final class HelpModel {

    /**
     * The docs link (§32.9's help panel): the repo's docs/ tree —
     * the platform precedent for "link to the docs" without bundling
     * the tree into the jar.
     */
    public static final String DOCS_URL = "https://github.com/aomarai/delta/tree/main/docs";

    /**
     * One modal row: {@code text} (resolved for cheat sheets; a lang
     * KEY for tips), the optional right-aligned {@code trailing} (the
     * current binding), and the header flag (category rows).
     */
    public record Row(String text, String trailing, boolean header) {
        public Row {
            Objects.requireNonNull(text, "help row text");
            if (text.isEmpty()) {
                throw new IllegalArgumentException("help row text");
            }
            if (trailing != null && trailing.isEmpty()) {
                throw new IllegalArgumentException("help row trailing");
            }
        }
    }

    private HelpModel() {
    }

    /**
     * The cheat sheet: EVERY action of the live keybind table, in
     * registration order, as label + current binding (§32.9 item 7
     * "the full list of actions → labels → current binding, built
     * from the live keybind table").
     */
    public static List<Row> cheatSheet(Function<String, String> labelOf,
            Function<String, String> bindDisplay) {
        Objects.requireNonNull(labelOf, "label resolver");
        Objects.requireNonNull(bindDisplay, "bind resolver");
        List<Row> rows = new ArrayList<>();
        for (String action : DefaultKeybinds.actions()) {
            rows.add(new Row(labelOf.apply(action), bindDisplay.apply(action), false));
        }
        return List.copyOf(rows);
    }

    /**
     * The curated tip list (§32.9's help panel "tip list"): one
     * section per theme, two-to-three plain-language tips each —
     * every tip grounded in a shipped behaviour (§22.7: lang keys,
     * resolved by the screen at open).
     */
    public static List<Row> tips() {
        List<Row> rows = new ArrayList<>();
        rows.add(new Row("delta.ui.help.tip_cat.editor", null, true));
        rows.add(new Row("delta.ui.help.tip.editor.escape", null, false));
        rows.add(new Row("delta.ui.help.tip.editor.palette", null, false));
        rows.add(new Row("delta.ui.help.tip_cat.tools", null, true));
        rows.add(new Row("delta.ui.help.tip.tools.rail", null, false));
        rows.add(new Row("delta.ui.help.tip.tools.quick_menu", null, false));
        rows.add(new Row("delta.ui.help.tip.tools.help_mode", null, false));
        rows.add(new Row("delta.ui.help.tip_cat.panels", null, true));
        rows.add(new Row("delta.ui.help.tip.panels.detach", null, false));
        rows.add(new Row("delta.ui.help.tip.panels.chip", null, false));
        rows.add(new Row("delta.ui.help.tip.panels.threshold", null, false));
        return List.copyOf(rows);
    }
}
