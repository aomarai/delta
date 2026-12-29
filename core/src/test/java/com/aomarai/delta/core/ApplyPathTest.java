package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** Apply-path foundations (#279): palette strategy, buffer pair, budget, dispatch queue. */
class ApplyPathTest {

    @Test
    void paletteChoosesGlobalWhenAllGlobal() {
        int[] ids = new int[4096];
        Arrays.fill(ids, 7);
        assertEquals(SectionPalette.Strategy.GLOBAL, SectionPalette.choose(ids, true));
    }

    @Test
    void paletteChoosesHashMapAbove256Unique() {
        int[] ids = new int[4096];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = i % 300;
        }
        assertEquals(SectionPalette.Strategy.HASHMAP, SectionPalette.choose(ids, false));
    }

    @Test
    void paletteChoosesLinearForSmallPalette() {
        int[] ids = new int[4096];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = i % 12;
        }
        assertEquals(SectionPalette.Strategy.LINEAR, SectionPalette.choose(ids, false));
        assertEquals(4, SectionPalette.bitsPerEntry(12));
        assertEquals(0, SectionPalette.bitsPerEntry(1));
    }

    @Test
    void blockBufferRoundTripsSectionsAndBlockEntities() {
        BlockBuffer buffer = new BlockBuffer();
        buffer.setBlock(1, 2, 3, 42);
        buffer.setBlock(17, 2, 3, 43);
        assertEquals(2, buffer.sectionCount());
        CompressedBlockEntity entity = new CompressedBlockEntity(128, (byte) 0, new byte[]{1, 2, 3});
        buffer.putBlockEntity(1, 2, 3, entity);
        assertEquals(entity, buffer.getBlockEntity(1, 2, 3));
        assertNull(buffer.getBlockEntity(9, 9, 9));
        long key = BlockBuffer.sectionKey(0, 0, 0);
        int[] section0 = buffer.getSection(key);
        int[] section1 = buffer.getSection(BlockBuffer.sectionKey(1, 0, 0));
        assertEquals(42, section0 != null ? section0[((1 << 8) | (2 << 4) | 3)] : -1);
        assertEquals(43, section1 != null ? section1[(1 << 8) | (2 << 4) | 3] : -1);
    }

    @Test
    void optimizeDropsNoOpSections() {
        BlockBuffer buffer = new BlockBuffer();
        long key = BlockBuffer.sectionKey(0, 0, 0);
        int[] forward = new int[4096];
        Arrays.fill(forward, 5);
        int[] backward = Arrays.copyOf(forward, forward.length);
        buffer.putSection(key, forward);
        buffer.putBackwards(key, backward);
        buffer.optimize();
        assertTrue(buffer.isEmpty());
    }

    @Test
    void compressedBlockEntityValidatesBeforeAllocation() {
        assertThrows(IllegalArgumentException.class,
                () -> new CompressedBlockEntity(0, (byte) 0, new byte[1]));
        assertThrows(IllegalArgumentException.class,
                () -> new CompressedBlockEntity(CompressedBlockEntity.HARD_DECOMPRESS_LIMIT + 1, (byte) 0,
                        new byte[1]));
        assertThrows(IllegalArgumentException.class,
                () -> new CompressedBlockEntity(10, (byte) 1, new byte[1]));
    }

    @Test
    void decompressionBudgetRefillsWithCap() {
        DecompressionBudget budget = new DecompressionBudget(1000, false, 0);
        assertTrue(budget.canSpend(1000));
        budget.spend(1000);
        assertFalse(budget.canSpend(1));
        budget.updateRemaining(5000);
        assertEquals(5000, budget.remainingBytes());
        budget.updateRemaining(60_000);
        assertEquals(10_000, budget.remainingBytes());
        assertFalse(budget.canSpend(CompressedBlockEntity.HARD_DECOMPRESS_LIMIT + 1));
    }

    @Test
    void dispatchQueueRespectsCreditsAndPausesWhenExhausted() {
        DispatchQueue queue = new DispatchQueue();
        int[] sent = {0};
        DispatchQueue.DispatchTask task = new DispatchQueue.DispatchTask() {
            @Override
            public int tick(int maxSendable) {
                int n = Math.min(3, maxSendable);
                sent[0] += n;
                return n;
            }

            @Override
            public boolean isDone() {
                return sent[0] >= 6;
            }
        };
        queue.addTask(task);
        assertEquals(0, sent[0]); // no credits yet
        queue.updateAvailableDispatchSends(4, 1024);
        queue.tick();
        assertEquals(3, sent[0]); // first tick spends 3 of the 4 credits
        queue.tick();
        assertEquals(4, sent[0]); // last credit spent
        assertTrue(queue.exhaustedDispatchSends());
        queue.updateAvailableDispatchSends(10, 1024);
        for (int i = 0; i < 25; i++) {
            queue.tick(); // exhaustion pause decays, then the queue resumes
        }
        assertTrue(sent[0] >= 6); // chunked sends may overshoot the done threshold
        assertEquals(0, queue.pendingTasks());
    }
}
