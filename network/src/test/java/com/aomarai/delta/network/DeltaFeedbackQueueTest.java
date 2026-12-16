package com.aomarai.delta.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The in-JVM feedback bridge (#151, §32.12): ordering, the per-player cap
 * with drop-oldest, player isolation, and the cross-thread contract (the
 * server thread enqueues while the client main thread drains).
 */
class DeltaFeedbackQueueTest {

    @AfterEach
    void resetQueue() {
        DeltaFeedbackQueue.clearAllForTests();
    }

    private static DeltaFeedback event(int i) {
        return new DeltaFeedback.OpAccepted(i, i * 16L);
    }

    @Test
    void drainsInEnqueueOrder() {
        UUID player = UUID.randomUUID();
        for (int i = 0; i < 10; i++) {
            DeltaFeedbackQueue.offer(player, event(i));
        }
        assertEquals(10, DeltaFeedbackQueue.pending(player));
        List<DeltaFeedback> drained = DeltaFeedbackQueue.drain(player);
        assertEquals(10, drained.size());
        for (int i = 0; i < 10; i++) {
            assertEquals(i, ((DeltaFeedback.OpAccepted) drained.get(i)).requestId());
        }
        assertEquals(0, DeltaFeedbackQueue.pending(player));
        assertTrue(DeltaFeedbackQueue.drain(player).isEmpty());
    }

    @Test
    void capDropsOldest() {
        UUID player = UUID.randomUUID();
        int total = DeltaFeedbackQueue.MAX_PER_PLAYER + 20;
        for (int i = 0; i < total; i++) {
            DeltaFeedbackQueue.offer(player, event(i));
        }
        assertEquals(DeltaFeedbackQueue.MAX_PER_PLAYER, DeltaFeedbackQueue.pending(player));
        List<DeltaFeedback> drained = DeltaFeedbackQueue.drain(player);
        assertEquals(DeltaFeedbackQueue.MAX_PER_PLAYER, drained.size());
        // The 20 oldest were dropped: the survivor starts at index 20.
        assertEquals(20L, ((DeltaFeedback.OpAccepted) drained.get(0)).requestId());
        assertEquals(total - 1L,
                ((DeltaFeedback.OpAccepted) drained.get(drained.size() - 1)).requestId());
    }

    @Test
    void playersAreIsolated() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        DeltaFeedbackQueue.offer(a, event(1));
        DeltaFeedbackQueue.offer(a, event(2));
        DeltaFeedbackQueue.offer(b, event(3));
        assertEquals(2, DeltaFeedbackQueue.pending(a));
        assertEquals(1, DeltaFeedbackQueue.pending(b));
        assertEquals(3L, ((DeltaFeedback.OpAccepted) DeltaFeedbackQueue.drain(b).get(0))
                .requestId());
        assertEquals(2, DeltaFeedbackQueue.pending(a));
    }

    @Test
    void clearDropsPendingEvents() {
        UUID player = UUID.randomUUID();
        DeltaFeedbackQueue.offer(player, event(1));
        DeltaFeedbackQueue.clear(player);
        assertEquals(0, DeltaFeedbackQueue.pending(player));
        // Unknown and cleared players behave identically.
        assertTrue(DeltaFeedbackQueue.drain(UUID.randomUUID()).isEmpty());
        assertEquals(0, DeltaFeedbackQueue.pending(UUID.randomUUID()));
    }

    @Test
    void rejectsNulls() {
        UUID player = UUID.randomUUID();
        assertThrows(NullPointerException.class,
                () -> DeltaFeedbackQueue.offer(null, event(1)));
        assertThrows(NullPointerException.class,
                () -> DeltaFeedbackQueue.offer(player, null));
    }

    @Test
    void concurrentOffersStayBounded() throws InterruptedException {
        UUID player = UUID.randomUUID();
        int threads = 4;
        int perThread = 500;
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        for (int t = 0; t < threads; t++) {
            final int base = t * perThread;
            Thread worker = new Thread(() -> {
                try {
                    start.await();
                    for (int i = 0; i < perThread; i++) {
                        DeltaFeedbackQueue.offer(player, event(base + i));
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            });
            worker.start();
        }
        start.countDown();
        assertTrue(done.await(30, java.util.concurrent.TimeUnit.SECONDS), "workers stalled");
        assertTrue(DeltaFeedbackQueue.pending(player) <= DeltaFeedbackQueue.MAX_PER_PLAYER);
        List<DeltaFeedback> drained = DeltaFeedbackQueue.drain(player);
        assertTrue(drained.size() <= DeltaFeedbackQueue.MAX_PER_PLAYER);
        assertTrue(drained.stream().allMatch(e -> e instanceof DeltaFeedback.OpAccepted));
    }
}
