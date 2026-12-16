package com.aomarai.delta.client.ui.widgets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.client.ui.layout.LayoutBox;
import com.aomarai.delta.client.ui.layout.LayoutNode;
import org.junit.jupiter.api.Test;

/**
 * Single-line text input (§32.15 widget set, §32.13 keyboard/focus):
 * insert/clamp/backspace/caret, submit vs. literal space, placeholder
 * display, focus-needs-no-steal, null-bounds safety.
 */
class TextFieldWidgetTest {

    private static TextFieldWidget field() {
        TextFieldWidget f = new TextFieldWidget("search", "delta.palette.search",
                32, 8f);
        f.setBounds(new LayoutBox(LayoutNode.leaf(), 0, 0, 160, 20));
        return f;
    }

    private static TextFieldWidget small() {
        return new TextFieldWidget("f", "delta.k", 5, 8f);
    }

    @Test
    void constructionRejectsBadArgs() {
        assertThrows(IllegalArgumentException.class, () -> new TextFieldWidget(
                "", "k", 10, 8f));
        assertThrows(IllegalArgumentException.class, () -> new TextFieldWidget(
                "a", null, 10, 8f));
        assertThrows(IllegalArgumentException.class, () -> new TextFieldWidget(
                "a", "k", 0, 8f));
        assertThrows(IllegalArgumentException.class, () -> new TextFieldWidget(
                "a", "k", 10, 0f));
    }

    @Test
    void setTextClampsAndPutsCaretAtEnd() {
        TextFieldWidget f = small();
        f.setText("abcdefgh"); // maxLength 5
        assertEquals("abcde", f.text());
        assertEquals(5, f.caret());
        f.setText("xy");
        assertEquals("xy", f.text());
        assertEquals(2, f.caret());
        f.setText(null);
        assertEquals("", f.text());
    }

    @Test
    void clearEmptiesTextAndCaret() {
        TextFieldWidget f = field();
        f.setText("abc");
        f.clear();
        assertEquals("", f.text());
        assertEquals(0, f.caret());
    }

    @Test
    void displayTextFallsBackToPlaceholderKey() {
        TextFieldWidget f = field();
        assertEquals("delta.palette.search", f.displayText());
        f.setText("dirt");
        assertEquals("dirt", f.displayText());
    }

    @Test
    void charTypedInsertsAtCaretAndAdvancesIt() {
        TextFieldWidget f = small();
        f.setFocused(true);
        assertTrue(f.charTyped('a'));
        assertTrue(f.charTyped('b'));
        f.keyPressed(TextFieldWidget.KEY_HOME);
        assertTrue(f.charTyped('c'));
        assertEquals("cab", f.text());
        assertEquals(1, f.caret());
    }

    @Test
    void charTypedRejectsControlCharsAndOverflow() {
        TextFieldWidget f = small();
        assertFalse(f.charTyped('\n'), "C0 control rejected");
        assertFalse(f.charTyped(0x7F), "DEL rejected");
        assertEquals("", f.text());
        for (char c : new char[] { 'a', 'b', 'c', 'd', 'e' }) {
            assertTrue(f.charTyped(c));
        }
        assertFalse(f.charTyped('f'), "maxLength respected");
        assertEquals("abcde", f.text());
        assertEquals(5, f.caret());
    }

    @Test
    void backspaceDeletesLeftOfCaret() {
        TextFieldWidget f = small();
        f.setFocused(true);
        f.setText("abc");
        assertNull(f.keyPressed(TextFieldWidget.KEY_BACKSPACE));
        assertEquals("ab", f.text());
        assertEquals(2, f.caret());
        f.keyPressed(TextFieldWidget.KEY_HOME);
        assertNull(f.keyPressed(TextFieldWidget.KEY_BACKSPACE),
                "caret at 0 — nothing to delete");
        assertEquals("ab", f.text());
    }

    @Test
    void caretKeysMoveClamped() {
        TextFieldWidget f = small();
        f.setFocused(true);
        f.setText("ab");
        assertNull(f.keyPressed(TextFieldWidget.KEY_LEFT));
        assertEquals(1, f.caret());
        assertNull(f.keyPressed(TextFieldWidget.KEY_LEFT));
        assertEquals(0, f.caret());
        assertNull(f.keyPressed(TextFieldWidget.KEY_LEFT));
        assertEquals(0, f.caret(), "left clamps at 0");
        assertNull(f.keyPressed(TextFieldWidget.KEY_RIGHT));
        assertEquals(1, f.caret());
        assertNull(f.keyPressed(TextFieldWidget.KEY_END));
        assertEquals(2, f.caret());
        assertNull(f.keyPressed(TextFieldWidget.KEY_RIGHT));
        assertEquals(2, f.caret(), "right clamps at length");
        assertNull(f.keyPressed(TextFieldWidget.KEY_HOME));
        assertEquals(0, f.caret());
    }

    @Test
    void enterSubmitsWithoutInserting() {
        TextFieldWidget f = field();
        f.setFocused(true);
        assertEquals("search", f.keyPressed(TextFieldWidget.KEY_ENTER));
        assertEquals("", f.text(), "ENTER never inserts");
    }

    @Test
    void spaceInsertsLiteralSpace() {
        TextFieldWidget f = field();
        f.setFocused(true);
        assertNull(f.keyPressed(TextFieldWidget.KEY_SPACE));
        assertEquals(" ", f.text(), "SPACE types, it does not activate");
    }

    @Test
    void unfocusedFieldIgnoresKeys() {
        TextFieldWidget f = field();
        f.setText("ab");
        assertNull(f.keyPressed(TextFieldWidget.KEY_ENTER));
        assertNull(f.keyPressed(TextFieldWidget.KEY_BACKSPACE));
        assertEquals("ab", f.text(), "unfocused — state untouched");
    }

    @Test
    void focusNeverStealsText() {
        TextFieldWidget f = field();
        f.setText("keep");
        f.setFocused(true);
        assertTrue(f.isFocused());
        assertEquals("keep", f.text());
        f.setFocused(false);
        assertFalse(f.isFocused());
        assertEquals("keep", f.text());
    }

    @Test
    void clickFocusesAndPlacesCaretByColumn() {
        TextFieldWidget f = field();
        f.setText("abcdefgh"); // 8 chars, 8px each, bounds.x = 0
        f.mousePressed(36, 10); // (36 - 0) / 8 = 4.5, Math.round -> 5
        assertEquals(5, f.caret());
        assertTrue(f.isFocused());
        f.mousePressed(999, 10);
        assertEquals(8, f.caret(), "clamped to text length");
        f.mousePressed(-50, 10);
        assertEquals(0, f.caret(), "clamped to 0");
    }

    @Test
    void nullBoundsIsSafe() {
        TextFieldWidget f = small();
        assertNull(f.bounds());
        f.mousePressed(12, 12);
        assertTrue(f.isFocused());
        assertEquals(0, f.caret());
        assertEquals("delta.k", f.displayText(), "empty — placeholder key shows");
    }
}
