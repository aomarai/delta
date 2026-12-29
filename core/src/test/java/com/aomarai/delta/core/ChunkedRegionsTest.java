package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Chunked-region primitives (#224): block regions, boolean bit
 * chunks with count validation, position sets, BFS distance field,
 * and the intrusive doubly-linked list.
 */
class ChunkedRegionsTest {

    @Test
    void blockRegionSetGetAndCount() {
        ChunkedBlockRegion region = new ChunkedBlockRegion(0, 0, 0, 31, 31, 31);
        assertEquals(ChunkedBlockRegion.EMPTY, region.get(5, 5, 5));
        region.set(5, 5, 5, 7);
        region.set(30, 30, 30, 9);
        assertEquals(7, region.get(5, 5, 5));
        assertEquals(9, region.get(30, 30, 30));
        assertEquals(2, region.nonEmptyCount());
        region.set(5, 5, 5, 7); // idempotent
        assertEquals(2, region.nonEmptyCount());
        region.set(5, 5, 5, ChunkedBlockRegion.EMPTY);
        assertEquals(1, region.nonEmptyCount());
        assertEquals(ChunkedBlockRegion.EMPTY, region.get(5, 5, 5));
        assertEquals(ChunkedBlockRegion.EMPTY, region.get(100, 100, 100)); // outside
        assertThrows(IllegalArgumentException.class, () -> region.set(100, 100, 100, 1));
    }

    @Test
    void booleanRegionCountValidates() {
        ChunkedBooleanRegion region = new ChunkedBooleanRegion();
        region.set(0, 0, 0, true);
        region.set(15, 15, 15, true); // same chunk
        region.set(16, 0, 0, true); // next chunk
        region.set(-1, -1, -1, true); // negative chunk
        assertEquals(4, region.count());
        assertTrue(region.validateCount());
        region.set(0, 0, 0, false);
        assertEquals(3, region.count());
        assertTrue(region.validateCount());
        assertFalse(region.get(0, 0, 0));
        assertTrue(region.get(16, 0, 0));
        assertTrue(region.get(-1, -1, -1));
        region.set(16, 0, 0, true); // idempotent
        assertEquals(3, region.count());
    }

    @Test
    void positionSetRoundTrips() {
        PositionSet set = new PositionSet();
        assertTrue(set.add(1, 2, 3));
        assertFalse(set.add(1, 2, 3));
        assertTrue(set.contains(1, 2, 3));
        assertTrue(set.remove(1, 2, 3));
        assertFalse(set.contains(1, 2, 3));
        assertEquals(0, set.size());
    }

    @Test
    void distanceFieldIsManhattanFromSeed() {
        PositionSet seeds = new PositionSet();
        seeds.add(0, 0, 0);
        DistanceField field = DistanceField.fromSeeds(seeds, -2, -2, -2, 2, 2, 2);
        assertEquals(0, field.distanceAt(0, 0, 0));
        assertEquals(1, field.distanceAt(1, 0, 0));
        assertEquals(2, field.distanceAt(1, 1, 0));
        assertEquals(3, field.distanceAt(1, 1, 1));
        assertEquals(DistanceField.UNREACHABLE, field.distanceAt(3, 0, 0));
    }

    @Test
    void doublyLinkedListAddRemoveIterate() {
        DoublyLinkedList<String> list = new DoublyLinkedList<>();
        DoublyLinkedList.Node<String> a = list.add("a");
        DoublyLinkedList.Node<String> b = list.add("b");
        DoublyLinkedList.Node<String> c = list.add("c");
        assertEquals(3, list.size());
        assertTrue(list.remove(b));
        List<String> seen = new ArrayList<>();
        list.forEach(seen::add);
        assertEquals(List.of("a", "c"), seen);
        assertEquals("c", java.util.Objects.requireNonNull(list.tail()).value());
        assertEquals("a", java.util.Objects.requireNonNull(list.head()).value());
        assertTrue(list.remove(a));
        assertTrue(list.remove(c));
        assertTrue(list.isEmpty());
        assertFalse(list.remove(a)); // already detached
    }
}
