package com.aomarai.delta.client.ui.quick;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The quick menu state machine (#164 UI3c) — the acceptance criteria
 * as tests: hold arms on press and the release runs or cancels,
 * toggle opens with a selection that arrows walk, Escape cancels from
 * either mode without ever activating, and a mode switch always lands
 * closed (no stuck-open state). Pure — no MC bootstrap.
 */
class QuickMenuModelTest {

    private static QuickMenuModel.Entry entry(String id) {
        return new QuickMenuModel.Entry(id, id, null);
    }

    private static List<QuickMenuModel.Entry> entries(int n) {
        List<QuickMenuModel.Entry> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            out.add(entry("ui.a" + i));
        }
        return out;
    }

    private static QuickMenuModel model(QuickMenuModel.Mode mode, int n) {
        return new QuickMenuModel(mode, entries(n));
    }

    // --- hold mode (§32.3 :4064-4066) ---

    @Test
    void holdPressArmsWithoutSelection() {
        QuickMenuModel m = model(QuickMenuModel.Mode.HOLD, 5);
        m.press();
        assertTrue(m.isOpen());
        assertEquals(-1, m.selected(), "hold mode selects by cursor, not by index");
    }

    @Test
    void holdPressWhileOpenIsANoOp() {
        QuickMenuModel m = model(QuickMenuModel.Mode.HOLD, 5);
        m.press();
        m.press(); // key repeat
        assertTrue(m.isOpen());
        assertNull(m.release(-1), "repeat must not have re-armed anything");
        assertFalse(m.isOpen());
    }

    @Test
    void holdReleaseOnARowRunsItAndCloses() {
        QuickMenuModel m = model(QuickMenuModel.Mode.HOLD, 5);
        m.press();
        QuickMenuModel.Entry ran = m.release(2);
        assertEquals("ui.a2", ran.id());
        assertFalse(m.isOpen());
    }

    @Test
    void holdReleaseOutsideCancels() {
        QuickMenuModel m = model(QuickMenuModel.Mode.HOLD, 5);
        m.press();
        assertNull(m.release(-1), "release-outside cancels — never a stray action");
        assertFalse(m.isOpen());
    }

    @Test
    void holdReleaseOutOfRangeCancels() {
        QuickMenuModel m = model(QuickMenuModel.Mode.HOLD, 5);
        m.press();
        assertNull(m.release(99));
        assertNull(m.release(-2));
        assertFalse(m.isOpen());
    }

    @Test
    void holdReleaseAfterEscapeIsInert() {
        QuickMenuModel m = model(QuickMenuModel.Mode.HOLD, 5);
        m.press();
        m.escape();
        assertNull(m.release(0), "the cancel already happened — the release cannot resurrect it");
        assertFalse(m.isOpen());
    }

    @Test
    void holdModeIgnoresClicksAndOutsideClicks() {
        QuickMenuModel m = model(QuickMenuModel.Mode.HOLD, 5);
        m.press();
        assertNull(m.click(1), "a click while the key is held must not beat the release");
        assertTrue(m.isOpen());
        m.outsideClick();
        assertTrue(m.isOpen(), "hold-mode cancel is the release, not the click");
    }

    // --- toggle mode (§32.3 :4495, :4498-4499; §32.13 :4587-4588) ---

    @Test
    void togglePressOpensWithFirstRowSelected() {
        QuickMenuModel m = model(QuickMenuModel.Mode.TOGGLE, 5);
        m.press();
        assertTrue(m.isOpen());
        assertEquals(0, m.selected());
    }

    @Test
    void togglePressOnEmptyEntriesStillOpens() {
        QuickMenuModel m = new QuickMenuModel(QuickMenuModel.Mode.TOGGLE, List.of());
        m.press();
        assertTrue(m.isOpen());
        assertEquals(-1, m.selected());
        assertNull(m.activateSelected());
    }

    @Test
    void toggleClickRunsAndCloses() {
        QuickMenuModel m = model(QuickMenuModel.Mode.TOGGLE, 5);
        m.press();
        assertEquals("ui.a3", m.click(3).id());
        assertFalse(m.isOpen());
    }

    @Test
    void toggleActivateSelectedRunsAndCloses() {
        QuickMenuModel m = model(QuickMenuModel.Mode.TOGGLE, 5);
        m.press();
        m.moveSelection(2);
        assertEquals("ui.a2", m.activateSelected().id());
        assertFalse(m.isOpen());
        assertNull(m.activateSelected(), "a second Enter after the run is inert");
    }

    @Test
    void toggleMoveSelectionClampsAtBothEnds() {
        QuickMenuModel m = model(QuickMenuModel.Mode.TOGGLE, 5);
        m.press();
        m.moveSelection(-1);
        assertEquals(0, m.selected(), "clamped at the top — no wrap");
        m.moveSelection(10);
        assertEquals(4, m.selected(), "clamped at the bottom");
        m.moveSelection(1);
        assertEquals(4, m.selected());
    }

    @Test
    void toggleOutsideClickCloses() {
        QuickMenuModel m = model(QuickMenuModel.Mode.TOGGLE, 5);
        m.press();
        m.outsideClick();
        assertFalse(m.isOpen());
        assertEquals(-1, m.selected());
    }

    // --- shared semantics ---

    @Test
    void escapeClosesBothModesAndIsInertWhenClosed() {
        QuickMenuModel hold = model(QuickMenuModel.Mode.HOLD, 5);
        hold.press();
        hold.escape();
        assertFalse(hold.isOpen());
        hold.escape(); // inert
        assertFalse(hold.isOpen());

        QuickMenuModel toggle = model(QuickMenuModel.Mode.TOGGLE, 5);
        toggle.press();
        toggle.escape();
        assertFalse(toggle.isOpen());
    }

    @Test
    void modeSwitchAlwaysLandsClosed() {
        QuickMenuModel m = model(QuickMenuModel.Mode.HOLD, 5);
        m.press();
        assertTrue(m.isOpen());
        m.setMode(QuickMenuModel.Mode.TOGGLE);
        assertFalse(m.isOpen(), "an armed hold menu can never survive into click semantics");
        assertEquals(-1, m.selected());

        m.press();
        assertTrue(m.isOpen());
        m.setMode(QuickMenuModel.Mode.HOLD);
        assertFalse(m.isOpen());
        assertEquals(-1, m.selected());
    }

    @Test
    void toggleReleaseIsInert() {
        QuickMenuModel m = model(QuickMenuModel.Mode.TOGGLE, 5);
        m.press();
        assertNull(m.release(2), "toggle mode has no release semantics");
        assertTrue(m.isOpen());
    }

    @Test
    void wireRoundTripsAndUnknownIsNull() {
        assertEquals("hold", QuickMenuModel.Mode.HOLD.wire());
        assertEquals("toggle", QuickMenuModel.Mode.TOGGLE.wire());
        assertSame(QuickMenuModel.Mode.HOLD, QuickMenuModel.Mode.fromWire("hold"));
        assertSame(QuickMenuModel.Mode.TOGGLE, QuickMenuModel.Mode.fromWire("toggle"));
        assertNull(QuickMenuModel.Mode.fromWire("Hold"));
        assertNull(QuickMenuModel.Mode.fromWire("push-to-open"));
        assertNull(QuickMenuModel.Mode.fromWire(null));
    }

    @Test
    void constructionValidates() {
        assertThrows(IllegalArgumentException.class,
                () -> new QuickMenuModel(null, List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new QuickMenuModel(QuickMenuModel.Mode.HOLD, null));
        assertThrows(IllegalArgumentException.class, () -> entry(""));
        assertThrows(IllegalArgumentException.class,
                () -> new QuickMenuModel.Entry("ui.x", "", null));
        assertThrows(IllegalArgumentException.class, () -> m0().setMode(null));
    }

    private static QuickMenuModel m0() {
        return new QuickMenuModel(QuickMenuModel.Mode.HOLD, List.of());
    }

    @Test
    void entryNormalizesEmptyShortcutToNull() {
        QuickMenuModel.Entry e = new QuickMenuModel.Entry("ui.x", "X", "");
        assertNull(e.shortcut());
        QuickMenuModel.Entry kept = new QuickMenuModel.Entry("ui.x", "X", "LAlt");
        assertEquals("LAlt", kept.shortcut());
        assertEquals(List.of(e), new QuickMenuModel(QuickMenuModel.Mode.HOLD, List.of(e)).entries());
    }

    @Test
    void entriesAreImmutable() {
        List<QuickMenuModel.Entry> src = entries(3);
        QuickMenuModel m = new QuickMenuModel(QuickMenuModel.Mode.HOLD, src);
        src.clear();
        assertEquals(3, m.entries().size(), "the constructor copies — later caller edits cannot reach in");
    }
}
