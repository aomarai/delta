package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.BitSet;
import org.junit.jupiter.api.Test;

/** Paste engine (#280): selection buffers, clipboard id, placement transforms. */
class PasteEngineTest {

    @Test
    void setOptimizesToAabbWhenFull() {
        BitSet members = new BitSet(8);
        members.set(0, 8);
        SelectionBuffer.Set set = new SelectionBuffer.Set(0, 0, 0, 1, 1, 1, members);
        assertTrue(set.optimize() instanceof SelectionBuffer.AABB);
    }

    @Test
    void constrainClampsAabb() {
        SelectionBuffer.AABB box = new SelectionBuffer.AABB(0, 0, 0, 10, 10, 10);
        SelectionBuffer constrained = box.constrainSelection(2, 2, 2, 8, 8, 8);
        assertTrue(constrained instanceof SelectionBuffer.AABB);
        SelectionBuffer.AABB clamped = (SelectionBuffer.AABB) constrained;
        assertEquals(2, clamped.minX());
        assertEquals(8, clamped.maxX());
    }

    @Test
    void constrainDisjointBecomesEmpty() {
        SelectionBuffer.AABB box = new SelectionBuffer.AABB(0, 0, 0, 5, 5, 5);
        assertTrue(box.constrainSelection(10, 10, 10, 20, 20, 20) instanceof SelectionBuffer.Empty);
    }

    @Test
    void clipboardIdIncrementsOnEverySet() {
        Clipboard clipboard = new Clipboard();
        ChunkedBlockRegion region = new ChunkedBlockRegion(0, 0, 0, 1, 1, 1);
        clipboard.setClipboard(new ClipboardObject.Anonymous(region, java.util.Map.of(), java.util.List.of(),
                "test", 0f, false));
        assertEquals(1, clipboard.id());
        clipboard.setClipboard(new ClipboardObject.FromBlueprint("bp", new byte[]{1}));
        assertEquals(2, clipboard.id());
        clipboard.clear();
        assertEquals(3, clipboard.id());
    }

    @Test
    void quarterTurnsCycleIdentity() {
        PasteTransform identity = new PasteTransform(0, -1, 1, 1, 1);
        PasteTransform one = new PasteTransform(1, -1, 1, 1, 1);
        int[] a = one.transform(2, 1, 0, 3, 2, 2);
        assertEquals(0, a[0]);
        assertEquals(1, a[1]);
        assertEquals(0, a[2]);
        int[] b = new PasteTransform(0, -1, 1, 1, 1).transform(2, 1, 0, 3, 2, 2);
        assertEquals(identity.transform(2, 1, 0, 3, 2, 2)[0], b[0]);
    }

    @Test
    void pasteIntoEmitsTransformedBuffer() {
        ChunkedBlockRegion region = new ChunkedBlockRegion(0, 0, 0, 1, 0, 0);
        region.set(0, 0, 0, 10);
        region.set(1, 0, 0, 20);
        Placement placement = new Placement(region, PasteTransform.IDENTITY, false, false, false, false);
        BlockBuffer out = placement.pasteInto(100, 50, 100, null, null);
        int[] section = out.getSection(BlockBuffer.sectionKey(6, 3, 6));
        assertEquals(10, section != null ? section[(4 << 8) | (2 << 4) | (4)] : -1);
        assertEquals(20, section != null ? section[(5 << 8) | (2 << 4) | (4)] : -1);
    }

    @Test
    void shouldReplaceExistingRules() {
        assertFalse(Placement.shouldReplaceExisting(true, false, true, true));
        assertFalse(Placement.shouldReplaceExisting(false, true, true, false));
        assertTrue(Placement.shouldReplaceExisting(false, true, true, true));
        assertTrue(Placement.shouldReplaceExisting(false, false, false, false));
    }
}
