package com.aomarai.delta.client.ui.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.core.Selection;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The region model (#151, §32.6): mode composition, the subtract slab
 * decomposition, caps, and the geometry readouts. Pure — no bootstrap.
 * Box comparisons are coordinate-based: {@link Selection} carries no
 * equals contract (core wire value; identity only).
 */
class SelectionStateTest {

    private static Selection box(long minX, long minY, long minZ,
            long maxX, long maxY, long maxZ) {
        return Selection.box(minX, minY, minZ, maxX, maxY, maxZ);
    }

    private static void assertBox(Selection expected, Selection actual) {
        assertNotNull(actual, "box missing");
        assertEquals(expected.minX(), actual.minX());
        assertEquals(expected.minY(), actual.minY());
        assertEquals(expected.minZ(), actual.minZ());
        assertEquals(expected.maxX(), actual.maxX());
        assertEquals(expected.maxY(), actual.maxY());
        assertEquals(expected.maxZ(), actual.maxZ());
    }

    private static void assertBoxes(List<Selection> expected, List<Selection> actual) {
        assertEquals(expected.size(), actual.size(), "fragment count");
        for (int i = 0; i < expected.size(); i++) {
            assertBox(expected.get(i), actual.get(i));
        }
    }

    @Test
    void modeForMapsModifiers() {
        assertEquals(SelectionState.Mode.ADD, SelectionState.modeFor(false, false));
        assertEquals(SelectionState.Mode.ADD, SelectionState.modeFor(true, false));
        assertEquals(SelectionState.Mode.SUBTRACT, SelectionState.modeFor(false, true));
        assertEquals(SelectionState.Mode.INTERSECT, SelectionState.modeFor(true, true));
    }

    @Test
    void addCornerPairNormalizesAndClearsPending() {
        SelectionState state = new SelectionState();
        state.beginCorner(5, 5, 5);
        assertTrue(state.hasFirstCorner());
        assertTrue(state.addCornerPair(5, 5, 5, 1, 1, 1, SelectionState.Mode.ADD));
        assertBoxes(List.of(box(1, 1, 1, 5, 5, 5)), state.boxes());
        assertFalse(state.hasFirstCorner());
    }

    @Test
    void addDedupsIdenticalAndCapsAtMaxBoxes() {
        SelectionState state = new SelectionState();
        assertTrue(state.addBox(box(0, 0, 0, 1, 1, 1)));
        assertTrue(state.addBox(box(0, 0, 0, 1, 1, 1))); // identical — no-op
        assertEquals(1, state.boxes().size());
        for (int i = 2; i <= SelectionState.MAX_BOXES; i++) {
            assertTrue(state.addBox(box(0, 0, i * 4, 1, 1, i * 4 + 1)));
        }
        assertEquals(SelectionState.MAX_BOXES, state.boxes().size());
        assertFalse(state.addBox(box(0, 0, 999, 1, 1, 1000)));
        assertEquals(SelectionState.MAX_BOXES, state.boxes().size());
    }

    @Test
    void subtractDisjointBoxIsNoOp() {
        SelectionState state = new SelectionState();
        state.addBox(box(0, 0, 0, 4, 4, 4));
        assertTrue(state.subtractBox(box(100, 100, 100, 104, 104, 104)));
        assertBoxes(List.of(box(0, 0, 0, 4, 4, 4)), state.boxes());
    }

    @Test
    void subtractContainmentEmptiesTheRegion() {
        SelectionState state = new SelectionState();
        state.addBox(box(2, 2, 2, 4, 4, 4));
        assertTrue(state.subtractBox(box(0, 0, 0, 8, 8, 8)));
        assertTrue(state.isEmpty());
    }

    @Test
    void subtractPunchThroughYieldsSixSlabFrame() {
        SelectionState state = new SelectionState();
        state.addBox(box(0, 0, 0, 8, 8, 8)); // 729 blocks
        assertTrue(state.subtractBox(box(3, 3, 3, 5, 5, 5))); // 27 blocks
        assertEquals(6, state.boxes().size());
        assertEquals(729L - 27L, state.volume());
        for (Selection fragment : state.boxes()) {
            // No slab may sit inside the subtracted box on all axes.
            boolean inside = fragment.minX() >= 3 && fragment.maxX() <= 5
                    && fragment.minY() >= 3 && fragment.maxY() <= 5
                    && fragment.minZ() >= 3 && fragment.maxZ() <= 5;
            assertFalse(inside, "slab inside the hole: " + fragment.minX());
        }
    }

    @Test
    void subtractPartialCutKeepsSlabsExact() {
        SelectionState state = new SelectionState();
        state.addBox(box(0, 0, 0, 8, 8, 8));
        // A corner bite (z never reaches the top): 3 slabs, exact volume.
        assertTrue(state.subtractBox(box(6, 6, 0, 10, 10, 2)));
        assertEquals(3, state.boxes().size());
        assertEquals(729L - 27L, state.volume()); // 3×3×3 bite inside a
    }

    @Test
    void subtractFragmentCapRejectsAndKeepsState() {
        SelectionState state = new SelectionState();
        for (int i = 0; i < 16; i++) {
            assertTrue(state.addBox(box(0, 0, i * 16, 8, 8, i * 16 + 8)));
        }
        // The first box punches into 6 slabs; the rest are disjoint (1
        // fragment each) — 21 total exceeds the cap → rejected unchanged.
        assertFalse(state.subtractBox(box(3, 3, 3, 5, 5, 5)));
        assertEquals(16, state.boxes().size());
    }

    @Test
    void intersectKeepsOverlapAndDropsDisjoint() {
        SelectionState state = new SelectionState();
        state.addBox(box(0, 0, 0, 8, 8, 8));
        state.addBox(box(100, 100, 100, 108, 108, 108));
        assertTrue(state.intersectBox(box(4, 4, 4, 12, 12, 12)));
        assertBoxes(List.of(box(4, 4, 4, 8, 8, 8)), state.boxes());
    }

    @Test
    void expandAndContractInflateDeflateEachBox() {
        SelectionState state = new SelectionState();
        state.addBox(box(0, 0, 0, 4, 4, 4));
        assertTrue(state.expand(2));
        assertBoxes(List.of(box(-2, -2, -2, 6, 6, 6)), state.boxes());
        assertTrue(state.contract(2));
        assertBoxes(List.of(box(0, 0, 0, 4, 4, 4)), state.boxes());
        assertTrue(state.contract(3)); // 5-wide box, n=3 → vanishes
        assertTrue(state.isEmpty());
    }

    @Test
    void contractDropsBoxesNarrowerThanTwodelta() {
        SelectionState state = new SelectionState();
        state.addBox(box(0, 0, 0, 0, 0, 0)); // single block
        assertTrue(state.contract(1));
        assertTrue(state.isEmpty());
        state.addBox(box(0, 0, 0, 2, 2, 2)); // 3-wide: contract 1 → single
        assertTrue(state.contract(1));
        assertBoxes(List.of(box(1, 1, 1, 1, 1, 1)), state.boxes());
    }

    @Test
    void negativeDeltasAreProgrammerErrors() {
        SelectionState state = new SelectionState();
        assertThrows(IllegalArgumentException.class, () -> state.expand(-1));
        assertThrows(IllegalArgumentException.class, () -> state.contract(-1));
    }

    @Test
    void translateMovesAllBoxesAndRejectsOverflow() {
        SelectionState state = new SelectionState();
        state.addBox(box(0, 0, 0, 4, 4, 4));
        state.addBox(box(10, 10, 10, 14, 14, 14));
        assertTrue(state.translate(1, 2, 3));
        assertBoxes(List.of(box(1, 2, 3, 5, 6, 7), box(11, 12, 13, 15, 16, 17)),
                state.boxes());
        assertFalse(state.translate(Long.MAX_VALUE / 2, 0, 0));
        assertBoxes(List.of(box(1, 2, 3, 5, 6, 7), box(11, 12, 13, 15, 16, 17)),
                state.boxes());
    }

    @Test
    void boundingBoxAndVolumeSumTheRegion() {
        SelectionState state = new SelectionState();
        assertTrue(state.isEmpty());
        assertTrue(state.boundingBox().isEmpty());
        state.addBox(box(0, 0, 0, 4, 4, 4)); // 125
        state.addBox(box(10, 10, 10, 12, 12, 12)); // 27
        assertEquals(152L, state.volume());
        assertBox(box(0, 0, 0, 12, 12, 12), state.boundingBox().orElseThrow());
        assertTrue(state.single().isEmpty());
        state.clear();
        assertTrue(state.isEmpty());
        state.addBox(box(0, 0, 0, 1, 1, 1));
        assertBox(box(0, 0, 0, 1, 1, 1), state.single().orElseThrow());
    }

    @Test
    void clearDropsPendingCorner() {
        SelectionState state = new SelectionState();
        state.beginCorner(1, 2, 3);
        state.addBox(box(0, 0, 0, 1, 1, 1));
        state.clear();
        assertFalse(state.hasFirstCorner());
        assertTrue(state.isEmpty());
    }

    @Test
    void shapesComposeAppendOnlyAndCountInReadouts() {
        SelectionState state = new SelectionState();
        state.addBox(box(0, 0, 0, 1, 1, 1)); // 8
        assertTrue(state.addShape(Selection.sphere(10, 10, 10, 1))); // bbox 27
        assertEquals(1, state.boxes().size());
        assertEquals(1, state.shapes().size());
        assertEquals(2, state.all().size());
        assertEquals(35L, state.volume());
        assertBox(box(0, 0, 0, 11, 11, 11), state.boundingBox().orElseThrow());
        state.clear();
        assertTrue(state.isEmpty());
        assertTrue(state.shapes().isEmpty());
    }

    @Test
    void shapeCapRejectsAndKeepsState() {
        SelectionState state = new SelectionState();
        for (int i = 0; i < SelectionState.MAX_SHAPES; i++) {
            assertTrue(state.addShape(Selection.sphere(i * 10, 0, 0, 1)));
        }
        assertFalse(state.addShape(Selection.sphere(1000, 0, 0, 1)));
        assertEquals(SelectionState.MAX_SHAPES, state.shapes().size());
    }

    @Test
    void valueSemanticsForAssertions() {
        SelectionState a = new SelectionState();
        SelectionState b = new SelectionState();
        a.addBox(box(0, 0, 0, 1, 1, 1));
        b.addBox(box(0, 0, 0, 1, 1, 1));
        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
        b.addBox(box(5, 5, 5, 6, 6, 6));
        assertNotEquals(a, b);
    }
}
