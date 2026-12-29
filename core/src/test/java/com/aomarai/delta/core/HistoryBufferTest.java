package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import org.junit.jupiter.api.Test;

/**
 * The forwards/backwards history buffer contract (#222): push/undo/redo
 * pointer semantics, merge-if coalescing, modifier gating, byte
 * accounting, eviction, and versioned metadata round-trip.
 */
class HistoryBufferTest {

    private static HistoryEntry<String> entry(String label, long bytes, int modifiers) {
        return new HistoryEntry<>(label + "-fwd", label + "-bwd",
                HistoryEntry.packOrigin(1, 2, 3), label, bytes, modifiers, null);
    }

    @Test
    void pushUndoRedoWalksPointer() {
        HistoryBuffer<HistoryEntry<String>> buffer = new HistoryBuffer<>();
        buffer.push(entry("a", 10, 0));
        buffer.push(entry("b", 20, 0));
        assertEquals(2, buffer.size());
        assertEquals(2, buffer.position());
        assertEquals(30, buffer.totalBytes());

        assertEquals("b", buffer.undo(0).orElseThrow().description());
        assertEquals("a", buffer.undo(0).orElseThrow().description());
        assertTrue(buffer.undo(0).isEmpty());
        assertEquals("a", buffer.redo(0).orElseThrow().description());
        assertEquals("b", buffer.redo(0).orElseThrow().description());
        assertTrue(buffer.redo(0).isEmpty());
    }

    @Test
    void pushAfterUndoTruncatesRedoTail() {
        HistoryBuffer<HistoryEntry<String>> buffer = new HistoryBuffer<>();
        buffer.push(entry("a", 10, 0));
        buffer.push(entry("b", 20, 0));
        buffer.undo(0);
        buffer.push(entry("c", 5, 0));
        assertEquals(2, buffer.size());
        assertEquals("c", buffer.get(1).description());
        assertEquals(15, buffer.totalBytes());
        assertFalse(buffer.canRedo(0));
    }

    @Test
    void pushOrMergeIfCoalescesTip() {
        HistoryBuffer<HistoryEntry<String>> buffer = new HistoryBuffer<>();
        buffer.push(entry("drag", 10, 0));
        boolean merged = buffer.pushOrMergeIf(entry("drag", 25, 0),
                (tip, next) -> tip.description().equals(next.description()));
        assertTrue(merged);
        assertEquals(1, buffer.size());
        assertEquals(25, buffer.totalBytes());
        assertEquals(25, buffer.get(0).bytes());
    }

    @Test
    void pushOrMergeIfFallsBackToPush() {
        HistoryBuffer<HistoryEntry<String>> buffer = new HistoryBuffer<>();
        buffer.push(entry("a", 10, 0));
        boolean merged = buffer.pushOrMergeIf(entry("b", 20, 0),
                (tip, next) -> false);
        assertFalse(merged);
        assertEquals(2, buffer.size());
        assertEquals(30, buffer.totalBytes());
    }

    @Test
    void modifierGatingBlocksUndoAndRedo() {
        HistoryBuffer<HistoryEntry<String>> buffer = new HistoryBuffer<>();
        buffer.push(entry("paste", 10, HistoryEntry.PASTE));
        assertFalse(buffer.canUndo(HistoryEntry.CUT));
        assertTrue(buffer.canUndo(HistoryEntry.PASTE));
        assertTrue(buffer.canUndo(0));
        assertTrue(buffer.undo(HistoryEntry.PASTE).isPresent());
        assertFalse(buffer.canRedo(HistoryEntry.CUT));
        assertTrue(buffer.canRedo(HistoryEntry.PASTE));
    }

    @Test
    void evictOldestKeepsPointerOnSameTip() {
        HistoryBuffer<HistoryEntry<String>> buffer = new HistoryBuffer<>();
        buffer.push(entry("a", 10, 0));
        buffer.push(entry("b", 20, 0));
        buffer.push(entry("c", 30, 0));
        assertEquals("a", buffer.evictOldest().orElseThrow().description());
        assertEquals(2, buffer.position());
        assertEquals(50, buffer.totalBytes());
        assertEquals("c", buffer.undo(0).orElseThrow().description());
        assertEquals("b", buffer.undo(0).orElseThrow().description());
    }

    @Test
    void removeByDropsMatchingEntry() {
        HistoryBuffer<HistoryEntry<String>> buffer = new HistoryBuffer<>();
        buffer.push(entry("a", 10, 0));
        buffer.push(entry("b", 20, 0));
        assertTrue(buffer.removeBy(e -> e.description().equals("b")));
        assertFalse(buffer.removeBy(e -> e.description().equals("b")));
        assertEquals(1, buffer.size());
        assertEquals(10, buffer.totalBytes());
        assertEquals(1, buffer.position());
    }

    @Test
    void newestPeeksWithoutRemoving() {
        HistoryBuffer<HistoryEntry<String>> buffer = new HistoryBuffer<>();
        buffer.push(entry("a", 10, 0));
        buffer.push(entry("b", 20, 0));
        buffer.push(entry("c", 30, 0));
        assertEquals(2, buffer.newest(2).size());
        assertEquals("c", buffer.newest(2).get(0).description());
        assertEquals("b", buffer.newest(2).get(1).description());
        assertEquals(3, buffer.newest(3).size());
        assertEquals(3, buffer.size());
    }

    @Test
    void metadataRoundTripIsIdentical() throws IOException {
        HistoryEntry<String> original = new HistoryEntry<>("fwd", "bwd",
                HistoryEntry.packOrigin(64, 70, -32), "fill", 4096,
                HistoryEntry.PASTE | HistoryEntry.CAN_BE_UNDONE_INGAME, null);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            original.saveMeta(out);
        }
        HistoryEntry<String> restored;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            restored = HistoryEntry.loadMeta(in, "fwd", "bwd", null);
        }
        assertEquals(original, restored);
        assertEquals(64, HistoryEntry.originX(restored.origin()));
        assertEquals(70, HistoryEntry.originY(restored.origin()));
        assertEquals(-32, HistoryEntry.originZ(restored.origin()));
    }

    @Test
    void metadataVersionIsRejected() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(HistoryEntry.META_VERSION + 1);
            out.writeLong(0);
            out.writeUTF("x");
            out.writeLong(0);
            out.writeInt(0);
        }
        assertThrows(IOException.class, () -> {
            try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
                HistoryEntry.loadMeta(in, "f", "b", null);
            }
        });
    }
}
