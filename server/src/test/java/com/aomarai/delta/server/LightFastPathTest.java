package com.aomarai.delta.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class LightFastPathTest {

    @Test
    void bitsetMarksPositions() {
        LightFastPath.SectionLightCheck check = new LightFastPath.SectionLightCheck();
        check.mark(0, 0, 0);
        check.mark(15, 15, 15);
        assertTrue(check.needsUpdate(0, 0, 0));
        assertTrue(check.needsUpdate(15, 15, 15));
        assertFalse(check.needsUpdate(1, 1, 1));
        assertEquals(2, check.markedWords());
    }

    @Test
    void queueFinalizesInBatches() {
        LightFastPath.LightTaskQueue queue = new LightFastPath.LightTaskQueue();
        LightFastPath.LightTask a = new LightFastPath.LightTask();
        LightFastPath.LightTask b = new LightFastPath.LightTask();
        queue.enqueue(a);
        queue.enqueue(b);
        assertEquals(1, queue.finalizeBatch(1));
        assertTrue(a.completion().isDone());
        assertFalse(b.completion().isDone());
        assertEquals(1, queue.pending());
    }

    @Test
    void budgetCapsDecompression() {
        LightFastPath.DecompressionBudget budget = new LightFastPath.DecompressionBudget(100);
        assertTrue(budget.tryConsume(100));
        assertFalse(budget.tryConsume(1));
    }
}
