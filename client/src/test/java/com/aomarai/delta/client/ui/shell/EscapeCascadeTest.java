package com.aomarai.delta.client.ui.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;

/**
 * §32.6 escape contract: one press cancels one layer (gesture → tool
 * pending → tool → nothing), NEUTRAL saturates, and the editor NEVER
 * closes on Escape — the property is executable, not just documented.
 */
class EscapeCascadeTest {

    @Test
    void nextAdvancesOneStageAtATime() {
        assertEquals(EscapeCascade.Stage.TOOL_PENDING,
                EscapeCascade.next(EscapeCascade.Stage.GESTURE));
        assertEquals(EscapeCascade.Stage.TOOL_ACTIVE,
                EscapeCascade.next(EscapeCascade.Stage.TOOL_PENDING));
        assertEquals(EscapeCascade.Stage.NEUTRAL,
                EscapeCascade.next(EscapeCascade.Stage.TOOL_ACTIVE));
    }

    @Test
    void neutralSaturates() {
        assertEquals(EscapeCascade.Stage.NEUTRAL,
                EscapeCascade.next(EscapeCascade.Stage.NEUTRAL));
    }

    @Test
    void entryForPrefersTheFirstPendingLayer() {
        assertEquals(EscapeCascade.Stage.GESTURE,
                EscapeCascade.entryFor(true, true, true));
        assertEquals(EscapeCascade.Stage.TOOL_PENDING,
                EscapeCascade.entryFor(false, true, true));
        assertEquals(EscapeCascade.Stage.TOOL_PENDING,
                EscapeCascade.entryFor(false, true, false));
        assertEquals(EscapeCascade.Stage.TOOL_ACTIVE,
                EscapeCascade.entryFor(false, false, true));
        assertEquals(EscapeCascade.Stage.NEUTRAL,
                EscapeCascade.entryFor(false, false, false));
    }

    @Test
    void escapeNeverClosesTheEditor() {
        // §32.6: "It never closes the editor unexpectedly."
        assertFalse(EscapeCascade.closesEditor());
        EscapeCascade.Stage stage = EscapeCascade.Stage.GESTURE;
        for (int i = 0; i < 10; i++) {
            assertFalse(EscapeCascade.closesEditor(),
                    "press " + i + " closed the editor");
            stage = EscapeCascade.next(stage);
        }
        assertEquals(EscapeCascade.Stage.NEUTRAL, stage);
    }
}
