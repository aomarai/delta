package com.aomarai.delta.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.core.Patch;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** History-store ordering contract (#59): newest last, per player. */
class HistoryStoreTest {

    private static InverseCapture capture(long requestId) {
        return new InverseCapture(requestId, Patch.empty(), List.of(), Map.of(), 1L);
    }

    @Test
    void recordsNewestLastPerPlayer() {
        UUID player = UUID.randomUUID();
        HistoryStore.INSTANCE.record(player, capture(1L));
        HistoryStore.INSTANCE.record(player, capture(2L));
        List<HistoryStore.Entry> entries = HistoryStore.INSTANCE.entries(player);
        assertEquals(2, entries.size());
        assertEquals(1L, entries.get(0).capture().requestId()); // oldest first
        assertEquals(2L, entries.get(1).capture().requestId()); // newest last
        assertEquals(player, entries.get(0).owner());
        assertTrue(HistoryStore.INSTANCE.entries(UUID.randomUUID()).isEmpty());
    }
}
