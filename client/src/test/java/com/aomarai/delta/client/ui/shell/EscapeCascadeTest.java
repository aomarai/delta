package com.aomarai.delta.client.ui.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;

/**
 * §32.6 escape contract: one press cancels one layer (gesture → tool
 * pending → tool → nothing), NEUTRAL saturates, and no cascade STAGE
 * closes the editor — the property is executable, not just documented.
 * Amended by #204: the exhausted (NEUTRAL) press exits screen-side.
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
    void cascadeStagesNeverCloseTheEditor() {
        // §32.6: no stage closes the editor — only the exhausted
        // NEUTRAL press exits, and that is screen-side (#204).
        assertFalse(EscapeCascade.closesEditor());
        EscapeCascade.Stage stage = EscapeCascade.Stage.GESTURE;
        for (int i = 0; i < 10; i++) {
            assertFalse(EscapeCascade.closesEditor(),
                    "stage " + stage + " closed the editor");
            stage = EscapeCascade.next(stage);
        }
        assertEquals(EscapeCascade.Stage.NEUTRAL, stage);
    }
}
