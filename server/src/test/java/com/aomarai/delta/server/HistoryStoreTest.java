package com.aomarai.delta.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.Patch;
import com.aomarai.delta.core.SectionDelta;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

/**
 * History-store contract (#59 ordering, #60 byte cap): newest last per
 * player, oldest-first eviction under the cap, over-cap rejection that
 * keeps retained history, live config reads, and byte accounting that
 * matches the serialized parts (§8.2, §26.1). The #61 review additions:
 * per-entry consumption by request id and dimension-bound entries. The
 * cap is always an explicit test seam — DeltaConfig values are never
 * read in unit tests (the RequestRateLimiter pattern).
 */
class HistoryStoreTest {

    private static final UUID ALICE = UUID.nameUUIDFromBytes("alice".getBytes());
    private static final UUID BOB = UUID.nameUUIDFromBytes("bob".getBytes());
    private static final BlockDescriptor STONE = BlockDescriptor.of("minecraft:stone");
    private static final BlockPos BLOB_POS = new BlockPos(16, 32, 48);
    private static final String DIM = "minecraft:overworld";

    /** A store with an explicit cap: no config reads inside (§26.1 seam). */
    private static HistoryStore store(long capBytes) {
        return new HistoryStore(() -> capBytes);
    }

    /**
     * One changed position, one blob, one fingerprint — identical shape
     * for every capture, so entry sizes are comparable across calls.
     */
    private static InverseCapture capture(long requestId) {
        return capture(requestId, "delta");
    }

    private static InverseCapture capture(long requestId, String pad) {
        int[] refs = new int[SectionDelta.SECTION_VOLUME];
        Arrays.fill(refs, -1);
        refs[0] = 0;
        Patch inverse = Patch.of(new BlockDescriptor[] {STONE},
                List.of(SectionDelta.fromDescriptorRefs(1, 2, 3, refs)));
        CompoundTag blob = new CompoundTag();
        blob.putString("pad", pad);
        return new InverseCapture(requestId, inverse,
                List.of(new InverseCapture.SectionFingerprint(1, 2, 3, 42L)),
                Map.of(BLOB_POS, blob), 1L);
    }

    private static long sizeOf(InverseCapture cap) {
        HistoryStore probe = store(Long.MAX_VALUE);
        probe.record(ALICE, cap, DIM);
        return probe.entries(ALICE).get(0).sizeBytes();
    }

    @Test
    void recordsNewestLastPerPlayer() {
        HistoryStore store = store(Long.MAX_VALUE);
        store.record(ALICE, capture(1L), DIM);
        store.record(ALICE, capture(2L), DIM);
        List<HistoryStore.Entry> entries = store.entries(ALICE);
        assertEquals(2, entries.size());
        assertEquals(1L, entries.get(0).capture().requestId()); // oldest first
        assertEquals(2L, entries.get(1).capture().requestId()); // newest last
        assertEquals(ALICE, entries.get(0).owner());
        assertTrue(store.entries(UUID.randomUUID()).isEmpty()); // unknown player
    }

    @Test
    void newestPeeksNewestFirstWithoutRemoving() {
        HistoryStore store = store(Long.MAX_VALUE);
        store.record(ALICE, capture(1L), DIM);
        store.record(ALICE, capture(2L), DIM);
        store.record(ALICE, capture(3L), DIM);
        List<HistoryStore.Entry> newest = store.newest(ALICE, 2);
        assertEquals(2, newest.size());
        assertEquals(3L, newest.get(0).capture().requestId()); // newest first
        assertEquals(2L, newest.get(1).capture().requestId());
        assertEquals(3, store.entries(ALICE).size()); // a peek removes nothing
        assertEquals(3, store.newest(ALICE, 5).size()); // clamped to available
        assertTrue(store.newest(ALICE, 0).isEmpty());
        assertTrue(store.newest(UUID.randomUUID(), 1).isEmpty());
    }

    @Test
    void removeConsumesOneEntryAndKeepsTheRest() {
        HistoryStore store = store(Long.MAX_VALUE);
        store.record(ALICE, capture(1L), DIM);
        store.record(ALICE, capture(2L), DIM);
        store.record(BOB, capture(3L), DIM);
        assertTrue(store.remove(ALICE, 2L)); // undo consumes as submitted
        assertFalse(store.remove(ALICE, 2L)); // unknown id
        assertFalse(store.remove(UUID.randomUUID(), 1L));
        assertEquals(1, store.entries(ALICE).size());
        assertEquals(1L, store.entries(ALICE).get(0).capture().requestId());
        assertEquals(1, store.entries(BOB).size()); // never touches another player
        assertTrue(store.remove(ALICE, 1L));
        assertTrue(store.entries(ALICE).isEmpty()); // the emptied stack is dropped
        assertTrue(store.newest(ALICE, 1).isEmpty());
    }

    @Test
    void entriesCarryTheirRecordedDimension() {
        HistoryStore store = store(Long.MAX_VALUE);
        store.record(ALICE, capture(1L), "minecraft:the_nether");
        assertEquals("minecraft:the_nether", store.entries(ALICE).get(0).dimension());
    }

    @Test
    void sizeAccountingMatchesSerializedParts() {
        HistoryStore store = store(Long.MAX_VALUE);
        InverseCapture cap = capture(7L);
        store.record(ALICE, cap, DIM);
        long expected = cap.inverse().serialize().length
                + cap.blockEntities().get(BLOB_POS).sizeInBytes()
                + 8L * cap.fingerprints().size();
        assertEquals(expected, store.entries(ALICE).get(0).sizeBytes());
    }

    @Test
    void evictsOldestFirstUntilUnderCap() {
        long single = sizeOf(capture(1L));
        HistoryStore store = store(2 * single); // the cap fits exactly two
        assertEquals(0, store.record(ALICE, capture(1L), DIM));
        assertEquals(0, store.record(ALICE, capture(2L), DIM));
        assertEquals(1, store.record(ALICE, capture(3L), DIM)); // oldest evicted
        List<HistoryStore.Entry> entries = store.entries(ALICE);
        assertEquals(2, entries.size());
        assertEquals(2L, entries.get(0).capture().requestId());
        assertEquals(3L, entries.get(1).capture().requestId());
    }

    @Test
    void oversizedEntryIsNotRecorded() {
        HistoryStore store = store(1); // nothing this large fits
        assertEquals(HistoryStore.NOT_RECORDED, store.record(ALICE, capture(1L), DIM));
        assertTrue(store.entries(ALICE).isEmpty());
        // The rejection is per entry, not sticky: the store stays usable.
        assertEquals(HistoryStore.NOT_RECORDED, store.record(ALICE, capture(2L), DIM));
    }

    @Test
    void oversizedEntryDoesNotEvictRetainedHistory() {
        long single = sizeOf(capture(1L));
        HistoryStore store = store(single); // the cap fits exactly one entry
        assertEquals(0, store.record(ALICE, capture(1L), DIM));
        // A blob that alone dwarfs the cap: rejected, history untouched.
        assertEquals(HistoryStore.NOT_RECORDED,
                store.record(ALICE, capture(2L, "x".repeat(512)), DIM));
        assertEquals(1, store.entries(ALICE).size());
        assertEquals(1L, store.entries(ALICE).get(0).capture().requestId());
    }

    @Test
    void capIsReadAtEachRecord() {
        // The cap starts at exactly one entry's size: under it, the second
        // record would evict the first. Raising it before the second record
        // proves the cap is read at record time, not cached (§26.1).
        AtomicLong cap = new AtomicLong(sizeOf(capture(1L)));
        HistoryStore store = new HistoryStore(cap::get);
        assertEquals(0, store.record(ALICE, capture(1L), DIM));
        cap.set(Long.MAX_VALUE);
        assertEquals(0, store.record(ALICE, capture(2L), DIM)); // retained under the new cap
        assertEquals(2, store.entries(ALICE).size());
    }

    @Test
    void evictionIsPerPlayer() {
        long single = sizeOf(capture(1L));
        HistoryStore store = store(single); // the cap fits exactly one entry
        store.record(ALICE, capture(1L), DIM);
        store.record(BOB, capture(2L), DIM);
        assertEquals(1, store.record(ALICE, capture(3L), DIM)); // ALICE's oldest evicted
        assertEquals(1, store.entries(ALICE).size());
        assertEquals(3L, store.entries(ALICE).get(0).capture().requestId());
        assertEquals(2L, store.entries(BOB).get(0).capture().requestId()); // untouched
    }

    @Test
    void clearDropsAllHistory() {
        HistoryStore store = store(Long.MAX_VALUE);
        store.record(ALICE, capture(1L), DIM);
        store.record(BOB, capture(2L), DIM);
        store.clear();
        assertTrue(store.entries(ALICE).isEmpty());
        assertTrue(store.entries(BOB).isEmpty());
    }

    @Test
    void removeAllDropsOnePlayersHistoryAndCountsIt() {
        // §25.4 purge (#146): the admin purge row removes one player's
        // whole stack in one action and reports the count; the emptied
        // stack drops like everywhere else, other players untouched.
        HistoryStore store = store(Long.MAX_VALUE);
        store.record(ALICE, capture(1L), DIM);
        store.record(ALICE, capture(2L), DIM);
        store.record(BOB, capture(3L), DIM);
        assertEquals(2, store.removeAll(ALICE));
        assertTrue(store.entries(ALICE).isEmpty());
        assertEquals(1, store.entries(BOB).size());
        assertEquals(0, store.removeAll(ALICE)); // nothing left to remove
        assertEquals(0, store.removeAll(UUID.randomUUID())); // unknown owner
    }
}
