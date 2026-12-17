package com.aomarai.delta.client.ui.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Help panel composition (#167 UI5b): the cheat sheet mirrors the
 * LIVE keybind table — labels + current binds, with per-user
 * overrides reflected through {@link DefaultKeybinds#effective} (the
 * acceptance's "composition tests reflecting overrides and defaults")
 * — and the tip list is curated §22.7 lang keys. Pure: no MC
 * bootstrap.
 */
class HelpModelTest {

    private static String labelOf(String action) {
        return "label(" + action + ")";
    }

    private static String bindOf(String action) {
        return "bind(" + action + ")";
    }

    @Test
    void cheatSheetMirrorsTheLiveTableInOrder() {
        List<HelpModel.Row> rows = HelpModel.cheatSheet(
                HelpModelTest::labelOf, HelpModelTest::bindOf);
        List<String> actions = DefaultKeybinds.actions();
        assertEquals(actions.size(), rows.size());
        for (int i = 0; i < rows.size(); i++) {
            HelpModel.Row row = rows.get(i);
            assertEquals("label(" + actions.get(i) + ")", row.text());
            assertEquals("bind(" + actions.get(i) + ")", row.trailing());
            assertFalse(row.header());
        }
    }

    @Test
    void cheatSheetReflectsOverridesThroughTheLiveBind() {
        // The screen's bind resolver runs through DefaultKeybinds.effective
        // — an override changes what the cheat sheet shows (#167
        // acceptance: "composition tests reflecting overrides AND
        // defaults").
        Map<String, Keybind> overrides = Map.of(DefaultKeybinds.COPY,
                new Keybind(DefaultKeybinds.COPY, 71, Keybind.MOD_CONTROL_NAME));
        List<HelpModel.Row> rows = HelpModel.cheatSheet(HelpModelTest::labelOf,
                a -> String.valueOf(DefaultKeybinds.effective(a, overrides).keyCode()));
        int copyIdx = DefaultKeybinds.actions().indexOf(DefaultKeybinds.COPY);
        assertEquals("71", rows.get(copyIdx).trailing(), "the override shows");
        int pasteIdx = DefaultKeybinds.actions().indexOf(DefaultKeybinds.PASTE);
        assertEquals(String.valueOf(DefaultKeybinds.of(DefaultKeybinds.PASTE).keyCode()),
                rows.get(pasteIdx).trailing(), "the default shows through");
    }

    @Test
    void cheatSheetRejectsNullResolvers() {
        assertThrows(NullPointerException.class,
                () -> HelpModel.cheatSheet(null, HelpModelTest::bindOf));
        assertThrows(NullPointerException.class,
                () -> HelpModel.cheatSheet(HelpModelTest::labelOf, null));
    }

    @Test
    void rowsValidateTheirFields() {
        assertThrows(NullPointerException.class,
                () -> new HelpModel.Row(null, null, false));
        assertThrows(IllegalArgumentException.class,
                () -> new HelpModel.Row("", null, false));
        assertThrows(IllegalArgumentException.class,
                () -> new HelpModel.Row("x", "", false));
    }

    @Test
    void tipsAreCuratedKeysWithCategories() {
        List<HelpModel.Row> tips = HelpModel.tips();
        List<String> texts = tips.stream().map(HelpModel.Row::text).toList();
        // Unique keys, all in the Delta namespace (§22.7).
        assertEquals(texts.size(), new HashSet<>(texts).size());
        for (String text : texts) {
            assertTrue(text.startsWith("delta.ui.help.tip"), text);
        }
        // Three category headers; at least one tip under each.
        assertEquals(3, tips.stream().filter(HelpModel.Row::header).count());
        for (String cat : List.of("editor", "tools", "panels")) {
            assertTrue(
                    texts.stream().anyMatch(t -> t.startsWith("delta.ui.help.tip." + cat + ".")),
                    "no tip for category " + cat);
        }
        for (HelpModel.Row tip : tips) {
            assertNull(tip.trailing(), "tip rows carry no trailing column");
        }
    }

    @Test
    void docsUrlIsAnHttpsUri() {
        URI uri = URI.create(HelpModel.DOCS_URL);
        assertEquals("https", uri.getScheme());
        assertTrue(uri.getHost() != null && !uri.getHost().isEmpty());
        assertTrue(uri.getPath().contains("/docs"), uri.getPath());
    }
}
