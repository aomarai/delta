package com.aomarai.delta.client.ui.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.network.DeltaFeedback;
import com.aomarai.delta.network.DeltaFeedbackQueue;
import com.aomarai.delta.network.JobPhase;
import com.aomarai.delta.network.OpFeedbackKeys;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Own-history correlation and the feedback feed (#151, §32.12): cap
 * eviction, completion counts, undo correlation, toast key derivation.
 */
class FeedbackFeedTest {

    private final UUID player = UUID.randomUUID();

    @AfterEach
    void resetQueue() {
        DeltaFeedbackQueue.clearAllForTests();
    }

    // --- OwnHistory ---

    @Test
    void historyOrdersNewestFirstAndCaps() {
        OwnHistory history = new OwnHistory();
        for (int i = 1; i <= 70; i++) {
            history.add(i, "delta.ui.op.fill", 100);
        }
        assertEquals(OwnHistory.MAX_ENTRIES, history.size());
        List<OwnHistory.Entry> newest = history.listNewestFirst();
        assertEquals(70L, newest.get(0).requestId());
        assertEquals(7L, newest.get(newest.size() - 1).requestId()); // oldest evicted
    }

    @Test
    void historyCompletesAndPopsNewest() {
        OwnHistory history = new OwnHistory();
        history.add(1, "delta.ui.op.fill", 100);
        history.add(2, "delta.ui.op.replace", 50);
        assertTrue(history.popNewest().orElseThrow().requestId() == 2L);
        assertFalse(history.markCompleted(999, 1)); // unknown id
        assertTrue(history.markCompleted(1, 42));
        assertTrue(history.listNewestFirst().get(0).completed());
        assertEquals(42L, history.listNewestFirst().get(0).actualBlocks());
        history.clear();
        assertTrue(history.isEmpty());
        assertTrue(history.popNewest().isEmpty());
    }

    // --- FeedbackFeed ---

    private FeedbackFeed feed(OwnHistory history) {
        return new FeedbackFeed(history);
    }

    @Test
    void acceptedAndCompletedDriveStatusAndHistory() {
        OwnHistory history = new OwnHistory();
        FeedbackFeed feed = feed(history);
        history.add(7, "delta.ui.op.fill", 100);
        feed.registerPending(7, "delta.ui.op.fill");
        DeltaFeedbackQueue.offer(player, new DeltaFeedback.OpAccepted(7, 100));
        List<FeedbackFeed.Toast> toasts = feed.drain(player);
        assertTrue(toasts.isEmpty());
        assertEquals("delta.ui.status.op_accepted", feed.status().key());
        assertEquals(List.of("delta.ui.op.fill", 100L), feed.status().args());

        DeltaFeedbackQueue.offer(player,
                new DeltaFeedback.OpProgress(7, 40, 100, JobPhase.APPLYING));
        feed.drain(player);
        assertEquals(40L, feed.progress().orElseThrow().blocksDone());

        DeltaFeedbackQueue.offer(player,
                new DeltaFeedback.OpCompleted(7, 96, 12));
        feed.drain(player);
        assertEquals("delta.ui.status.op_done", feed.status().key());
        assertEquals(List.of("delta.ui.op.fill", 96L), feed.status().args());
        assertTrue(history.listNewestFirst().get(0).completed());
        assertEquals(96L, history.listNewestFirst().get(0).actualBlocks());
        assertTrue(feed.progress().isEmpty()); // terminal clears the chip data
    }

    @Test
    void unknownCompletionWithUndoArmedPopsOwnHistory() {
        OwnHistory history = new OwnHistory();
        FeedbackFeed feed = feed(history);
        history.add(1, "delta.ui.op.fill", 100);
        feed.setExpectUndo(true);
        DeltaFeedbackQueue.offer(player,
                new DeltaFeedback.OpCompleted(999, 42, 5)); // synthetic id
        feed.drain(player);
        assertEquals("delta.ui.status.undone", feed.status().key());
        assertEquals(List.of("delta.ui.op.fill", 42L), feed.status().args());
        assertTrue(history.isEmpty());
        // The arm disarms: the next unknown completion is generic.
        DeltaFeedbackQueue.offer(player, new DeltaFeedback.OpCompleted(998, 7, 1));
        feed.drain(player);
        assertEquals("delta.ui.status.command_done", feed.status().key());
    }

    @Test
    void undoWithEmptyHistoryFallsBackToGeneric() {
        OwnHistory history = new OwnHistory();
        FeedbackFeed feed = feed(history);
        feed.setExpectUndo(true);
        DeltaFeedbackQueue.offer(player, new DeltaFeedback.OpCompleted(999, 42, 5));
        feed.drain(player);
        assertEquals("delta.ui.status.command_done", feed.status().key());
    }

    @Test
    void rejectionToastsDeriveKeysAndDropPending() {
        OwnHistory history = new OwnHistory();
        FeedbackFeed feed = feed(history);
        feed.registerPending(7, "delta.ui.op.fill");
        DeltaFeedbackQueue.offer(player,
                new DeltaFeedback.OpRejected(7,
                        com.aomarai.delta.core.ErrorCode.E_MALFORMED));
        List<FeedbackFeed.Toast> toasts = feed.drain(player);
        assertEquals(1, toasts.size());
        FeedbackFeed.Toast toast = toasts.get(0);
        assertEquals(OpFeedbackKeys.messageKey(
                com.aomarai.delta.core.ErrorCode.E_MALFORMED), toast.messageKey());
        assertTrue(toast.messageKey().startsWith("delta.op_rejected."));
        assertNull(toast.hintKey()); // E_MALFORMED carries no hint (§22.6)
        assertEquals("E_MALFORMED", toast.codeName());
        // The pending registration is gone: a late completion is generic.
        DeltaFeedbackQueue.offer(player, new DeltaFeedback.OpCompleted(7, 3, 1));
        feed.drain(player);
        assertEquals("delta.ui.status.command_done", feed.status().key());
    }

    @Test
    void clipboardEventsDriveStatus() {
        OwnHistory history = new OwnHistory();
        FeedbackFeed feed = feed(history);
        DeltaFeedbackQueue.offer(player,
                new DeltaFeedback.ClipboardSaved("copy", 64, 1, 2, 3));
        feed.drain(player);
        assertEquals("delta.ui.status.clipboard_saved", feed.status().key());
        assertEquals(List.of("copy", 64L, 1L, 2L, 3L), feed.status().args());
        DeltaFeedbackQueue.offer(player, new DeltaFeedback.ClipboardEmpty("paste"));
        feed.drain(player);
        assertEquals("delta.ui.status.clipboard_empty", feed.status().key());
        assertEquals(List.of("paste"), feed.status().args());
    }

    @Test
    void statusStartsNull() {
        FeedbackFeed feed = feed(new OwnHistory());
        assertNull(feed.status());
        assertTrue(feed.progress().isEmpty());
        assertNull(feed.takeStatus());
    }

    @Test
    void takeStatusConsumesOnce() {
        FeedbackFeed feed = feed(new OwnHistory());
        DeltaFeedbackQueue.offer(player, new DeltaFeedback.ClipboardEmpty("paste"));
        feed.drain(player);
        FeedbackFeed.Status taken = feed.takeStatus();
        assertNotNull(taken);
        assertEquals("delta.ui.status.clipboard_empty", taken.key());
        // Consumed: a second take is empty (the screen's TTL is not
        // refreshed by a re-delivered event) and status() reports null.
        assertNull(feed.takeStatus());
        assertNull(feed.status());
    }
}
