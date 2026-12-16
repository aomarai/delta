package com.aomarai.delta.client.ui.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.client.ui.command.CommandPaletteModel.Entry;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Pure command-palette model (#163 UI3b, §32.2/§32.3 :4500): the
 * ranking tiers (label prefix &gt; label substring &gt; description
 * prefix &gt; description substring &gt; id), stability within a tier,
 * case-insensitivity, the empty-query whole index, selection walking
 * and the reset-on-search contract. MC-free by construction — the
 * screen resolves labels, descriptions and shortcut displays into
 * strings before the index is built.
 */
class CommandPaletteModelTest {

    private static Entry e(String id, String label) {
        return new Entry(id, label, null, null);
    }

    private static Entry withDesc(String id, String label, String description) {
        return new Entry(id, label, description, null);
    }

    private static CommandPaletteModel model(Entry... entries) {
        return new CommandPaletteModel(List.of(entries));
    }

    @Test
    void emptyQueryReturnsTheWholeIndexInOrder() {
        CommandPaletteModel m = model(e("ui.b", "Beta"), e("ui.a", "Alpha"));
        assertEquals(List.of("ui.b", "ui.a"),
                m.results().stream().map(Entry::id).toList());
        assertEquals("", m.query());
    }

    @Test
    void labelPrefixBeatsLabelSubstring() {
        CommandPaletteModel m = model(
                e("ui.late", "Refill the selection"),  // substring, not prefix
                e("ui.fill", "Fill tool"));            // prefix
        m.setSearch("fill");
        assertEquals(List.of("ui.fill", "ui.late"),
                m.results().stream().map(Entry::id).toList());
    }

    @Test
    void labelSubstringBeatsDescriptionPrefix() {
        CommandPaletteModel m = model(
                withDesc("ui.desc", "Something", "Fill the blocks"),
                e("ui.label", "Refill"));
        m.setSearch("fill");
        assertEquals(List.of("ui.label", "ui.desc"),
                m.results().stream().map(Entry::id).toList());
    }

    @Test
    void descriptionPrefixBeatsDescriptionSubstring() {
        CommandPaletteModel m = model(
                withDesc("ui.contains", "Beta", "Paint blocks by filling"),
                withDesc("ui.starts", "Alpha", "Fill the selection"));
        m.setSearch("fill");
        assertEquals(List.of("ui.starts", "ui.contains"),
                m.results().stream().map(Entry::id).toList());
    }

    @Test
    void idSubstringIsTheLastTier() {
        CommandPaletteModel m = model(
                withDesc("ui.tool.undo", "Undo", "Undo the last edit"),
                e("ui.undo_history", "History"));
        m.setSearch("undo");
        // "Undo" label prefix (tier 1) beats the id-only match (tier 5).
        assertEquals(List.of("ui.tool.undo", "ui.undo_history"),
                m.results().stream().map(Entry::id).toList());
    }

    @Test
    void rankingIsStableWithinTier() {
        CommandPaletteModel m = model(
                e("ui.first", "Fill one"), e("ui.second", "Fill two"),
                e("ui.third", "Fill three"));
        m.setSearch("fill");
        assertEquals(List.of("ui.first", "ui.second", "ui.third"),
                m.results().stream().map(Entry::id).toList());
    }

    @Test
    void searchIsCaseInsensitive() {
        CommandPaletteModel m = model(e("ui.fill", "Fill tool"));
        m.setSearch("FILL");
        assertEquals(1, m.results().size());
        assertEquals("FILL", m.query());
    }

    @Test
    void nonMatchingEntriesDropOut() {
        CommandPaletteModel m = model(e("ui.fill", "Fill tool"),
                e("ui.move", "Move selection"));
        m.setSearch("fill");
        assertEquals(List.of("ui.fill"),
                m.results().stream().map(Entry::id).toList());
    }

    @Test
    void nullDescriptionNeverThrows() {
        CommandPaletteModel m = model(e("ui.a", "Alpha"),
                withDesc("ui.b", "Beta", null));
        m.setSearch("beta");
        assertEquals(List.of("ui.b"),
                m.results().stream().map(Entry::id).toList());
    }

    @Test
    void selectionWrapsBothEnds() {
        CommandPaletteModel m = model(e("ui.a", "A"), e("ui.b", "B"),
                e("ui.c", "C"));
        assertEquals(0, m.selection());
        m.moveSelection(-1);
        assertEquals(2, m.selection());
        m.moveSelection(1);
        assertEquals(0, m.selection());
        m.moveSelection(1);
        assertEquals(1, m.selection());
        assertEquals("ui.b", m.selected().id());
    }

    @Test
    void setSearchResetsSelectionAndInvalidatesResults() {
        CommandPaletteModel m = model(e("ui.a", "A"), e("ui.b", "B"));
        m.moveSelection(1);
        assertEquals(1, m.selection());
        List<Entry> before = m.results();
        m.setSearch("b");
        assertEquals(0, m.selection());
        assertEquals(1, m.results().size());
        assertTrue(m.results() != before);
    }

    @Test
    void selectionClampsIntoRange() {
        CommandPaletteModel m = model(e("ui.a", "A"), e("ui.b", "B"));
        m.setSelection(99);
        assertEquals(1, m.selection());
        m.setSelection(-5);
        assertEquals(0, m.selection());
    }

    @Test
    void selectedIsNullWhenNothingMatches() {
        CommandPaletteModel m = model(e("ui.a", "A"));
        m.setSearch("zzz");
        assertNull(m.selected());
        m.moveSelection(1); // no crash on an empty result set
        assertEquals(0, m.selection());
    }

    @Test
    void entriesAndIndexValidateTheirInput() {
        assertThrows(IllegalArgumentException.class, () -> e(null, "x"));
        assertThrows(IllegalArgumentException.class, () -> e("", "x"));
        assertThrows(IllegalArgumentException.class, () -> e("ui.a", null));
        assertThrows(IllegalArgumentException.class, () -> e("ui.a", ""));
        assertThrows(IllegalArgumentException.class,
                () -> new CommandPaletteModel(List.of()));
        // Empty description/shortcut normalize to null.
        Entry n = new Entry("ui.a", "A", "", "");
        assertNull(n.description());
        assertNull(n.shortcut());
    }
}
