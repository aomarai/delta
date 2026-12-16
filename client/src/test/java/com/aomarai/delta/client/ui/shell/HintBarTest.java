package com.aomarai.delta.client.ui.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * §32.6 hint bar contract: the row states current mouse/key actions,
 * changes with modifiers, shows the selection mode, and the fade
 * state machine (fade after repeated success, restart on change,
 * pin overrides).
 */
class HintBarTest {

    @Test
    void neutralRowEndsWithConfirmAndCancel() {
        List<HintBar.Hint> hints =
                HintBar.hintsFor(null, false, false, null, null);
        assertEquals("delta.ui.hint.tool.neutral", hints.get(0).textKey());
        HintBar.Hint confirm = hints.get(hints.size() - 2);
        HintBar.Hint cancel = hints.get(hints.size() - 1);
        assertEquals("delta.ui.hint.confirm", confirm.textKey());
        assertEquals("RMB", confirm.keyLabel());
        assertEquals("delta.ui.hint.cancel", cancel.textKey());
        assertEquals("Esc", cancel.keyLabel());
    }

    @Test
    void activeToolReplacesTheToolLine() {
        List<HintBar.Hint> hints =
                HintBar.hintsFor("fill", false, false, null, null);
        assertEquals("delta.ui.hint.tool.fill", hints.get(0).textKey());
    }

    @Test
    void modifierHeldShowsTheSelectionMode() {
        // §32.6: "the current mode is shown" — add/subtract/intersect.
        assertEquals("Shift", modeToken(HintBar.hintsFor("fill", true, false, null, null)));
        assertEquals("Ctrl", modeToken(HintBar.hintsFor("fill", false, true, null, null)));
        assertEquals("Shift+Ctrl",
                modeToken(HintBar.hintsFor("fill", true, true, null, null)));
        assertTrue(HintBar.hintsFor("fill", false, false, null, null).stream()
                .noneMatch(h -> h.textKey().startsWith("delta.ui.hint.mode_")));
    }

    @Test
    void axisLockAndScrollTargetAddRows() {
        List<HintBar.Hint> locked = HintBar.hintsFor("move", false, false, "Y", null);
        assertTrue(locked.stream().anyMatch(
                h -> "delta.ui.hint.axis_locked".equals(h.textKey())
                        && "Y".equals(h.keyLabel())));
        List<HintBar.Hint> scrolled = HintBar.hintsFor(null, false, false, null, "palette");
        assertTrue(scrolled.stream().anyMatch(
                h -> "delta.ui.hint.scroll_controls".equals(h.textKey())
                        && "palette".equals(h.keyLabel())));
    }

    @Test
    void fadeStartsAfterRepeatedSuccessAndStepsDown() {
        HintBar.Fade fade = new HintBar.Fade();
        assertTrue(fade.visible());
        assertEquals(100, fade.alphaPercent());
        for (int i = 0; i < HintBar.Fade.DEFAULT_FADE_AFTER; i++) {
            fade.onSuccess();
        }
        assertTrue(fade.visible(), "fade starts after "
                + HintBar.Fade.DEFAULT_FADE_AFTER + " successes");
        assertEquals(75, fade.alphaPercent());
        fade.onSuccess();
        assertEquals(50, fade.alphaPercent());
        fade.onSuccess();
        assertEquals(25, fade.alphaPercent());
        fade.onSuccess();
        assertEquals(0, fade.alphaPercent());
    }

    @Test
    void hintChangeRestartsTheFade() {
        HintBar.Fade fade = new HintBar.Fade(3);
        fade.onSuccess();
        fade.onSuccess();
        fade.onSuccess();
        assertTrue(fade.alphaPercent() < 100);
        fade.onHintChange(); // tool or modifier switch (§32.6)
        assertEquals(100, fade.alphaPercent());
        assertTrue(fade.visible());
    }

    @Test
    void pinnedNeverFades() {
        HintBar.Fade fade = new HintBar.Fade(2);
        fade.setPinned(true);
        for (int i = 0; i < 50; i++) {
            fade.onSuccess();
        }
        assertTrue(fade.visible());
        assertEquals(100, fade.alphaPercent());
        assertTrue(fade.isPinned());
    }

    @Test
    void fadeAfterMustBePositive() {
        assertThrows(IllegalArgumentException.class, () -> new HintBar.Fade(0));
    }

    private static String modeToken(List<HintBar.Hint> hints) {
        return hints.stream()
                .filter(h -> h.textKey().startsWith("delta.ui.hint.mode_"))
                .findFirst()
                .map(HintBar.Hint::keyLabel)
                .orElse(null);
    }
}
