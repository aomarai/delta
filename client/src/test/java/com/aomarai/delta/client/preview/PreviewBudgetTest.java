package com.aomarai.delta.client.preview;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * §5.2 budget decision predicates and the degradation chain — the
 * decision table the engine's enforcement flow is built on.
 */
class PreviewBudgetTest {

    private static PreviewBudget budget(int maxVertices, long maxBuildTimeMs,
            long memoryBytes, DegradationLevel ceiling) {
        return new PreviewBudget(maxVertices, maxBuildTimeMs, memoryBytes, ceiling);
    }

    @Test
    void vertexCapIsInclusiveAtTheBoundary() {
        PreviewBudget budget = budget(100, 1000, 1024, DegradationLevel.FULL);

        assertFalse(budget.overVertexCap(25), "25 quads = 100 vertices fits exactly");
        assertTrue(budget.overVertexCap(26), "26 quads = 104 vertices exceeds");
    }

    @Test
    void timeCapComparesWholeMilliseconds() {
        PreviewBudget budget = budget(1000, 4, 1024, DegradationLevel.FULL);

        assertFalse(budget.overTimeCap(3_999_999L));
        assertTrue(budget.overTimeCap(4_000_000L), "4 ms hits the cap");
        assertTrue(budget.overTimeCap(4_500_000L));
    }

    @Test
    void memoryCapIsInclusiveAtTheBoundary() {
        PreviewBudget budget = budget(1000, 1000, 1024, DegradationLevel.FULL);

        assertFalse(budget.overMemoryCap(1024));
        assertTrue(budget.overMemoryCap(1025));
    }

    @Test
    void degradeChainEndsAtOutline() {
        assertEquals(DegradationLevel.SIMPLIFIED, DegradationLevel.FULL.degrade());
        assertEquals(DegradationLevel.OUTLINE, DegradationLevel.SIMPLIFIED.degrade());
        assertEquals(DegradationLevel.OUTLINE, DegradationLevel.OUTLINE.degrade(),
                "OUTLINE is terminal (§5.2)");
    }

    @Test
    void configValuesMapToLevels() {
        assertEquals(DegradationLevel.FULL, DegradationLevel.ofConfig(0));
        assertEquals(DegradationLevel.SIMPLIFIED, DegradationLevel.ofConfig(1));
        assertEquals(DegradationLevel.OUTLINE, DegradationLevel.ofConfig(2));
        assertEquals(0, DegradationLevel.FULL.configValue());
        assertEquals(1, DegradationLevel.SIMPLIFIED.configValue());
        assertEquals(2, DegradationLevel.OUTLINE.configValue());
    }

    @Test
    void unknownConfigValueIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> DegradationLevel.ofConfig(3));
        assertThrows(IllegalArgumentException.class, () -> DegradationLevel.ofConfig(-1));
    }
}
