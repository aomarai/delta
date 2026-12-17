package com.aomarai.delta.client.ui.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.aomarai.delta.core.ErrorCode;
import com.aomarai.delta.network.JobPhase;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/**
 * The job-tracking model's contract (#152 UI4, §32.7): the state machine,
 * the measured rate/ETA derivation through the injected clock, the
 * optimistic cancel, terminal freezing and the eviction cap. Pure JVM —
 * no Minecraft bootstrap (the repo's unit-test discipline).
 */
class JobBoardTest {

    private final AtomicLong clock = new AtomicLong();
    private final JobBoard board = new JobBoard(clock::get);

    @Test
    void acceptedOpensARunningRow() {
        board.onAccepted(7L, "delta.ui.verb.fill", 5000L);
        assertEquals(1, board.size());
        JobBoard.Row row = board.rowAt(0);
        assertEquals(7L, row.requestId());
        assertEquals("delta.ui.verb.fill", row.labelKey());
        assertEquals(5000L, row.estimatedCostBlocks());
        assertEquals(5000L, row.blocksTotal());
        assertEquals(0L, row.blocksDone());
        assertEquals(JobBoard.State.RUNNING, row.state());
        // #170: a queued job opens WAITING_FOR_CHUNKS (§31.14).
        assertEquals(JobPhase.WAITING_FOR_CHUNKS, row.phase());
        assertEquals(0.0, row.rateBlocksPerSecond());
        assertEquals(JobBoard.ETA_UNKNOWN, row.etaMillis());
    }

    @Test
    void rateAndEtaDeriveFromConsecutiveSamples() {
        board.onAccepted(1L, "delta.ui.verb.fill", 1000L);
        board.onProgress(1L, 100L, 1000L, JobPhase.WAITING_FOR_CHUNKS);
        // The first sample carries no rate yet — measuring, not guessing.
        assertEquals(JobBoard.ETA_UNKNOWN, board.rowAt(0).etaMillis());
        clock.set(1_000_000_000L); // one second later
        board.onProgress(1L, 600L, 1000L, JobPhase.APPLYING);
        JobBoard.Row row = board.rowAt(0);
        assertEquals(500.0, row.rateBlocksPerSecond(), 1e-6); // 500 blocks per second
        assertEquals(600L, row.blocksDone());
        // 400 blocks remain at 500/s → 800 ms.
        assertEquals(800L, row.etaMillis());
    }

    @Test
    void progressCarriesTheServerReportedPhase() {
        board.onAccepted(9L, "delta.ui.verb.fill", 1000L);
        assertEquals(JobPhase.WAITING_FOR_CHUNKS, board.rowAt(0).phase());
        board.onProgress(9L, 100L, 1000L, JobPhase.WAITING_FOR_CHUNKS);
        board.onProgress(9L, 400L, 1000L, JobPhase.APPLYING);
        assertEquals(JobPhase.APPLYING, board.rowAt(0).phase());
        // A pause flip keeps the phase (§31.14: pause is a state, not a phase).
        board.onJobControl(9L, true);
        assertEquals(JobPhase.APPLYING, board.rowAt(0).phase());
        // The terminal record freezes it: a late tick cannot rewrite.
        board.onCompleted(9L);
        board.onProgress(9L, 999L, 1000L, JobPhase.FINALIZING);
        assertEquals(JobPhase.APPLYING, board.rowAt(0).phase());
    }

    @Test
    void jobControlTogglesThePauseState() {
        board.onAccepted(2L, "delta.ui.verb.fill", 10L);
        board.onJobControl(2L, true);
        assertEquals(JobBoard.State.PAUSED, board.rowAt(0).state());
        board.onJobControl(2L, false);
        assertEquals(JobBoard.State.RUNNING, board.rowAt(0).state());
    }

    @Test
    void cancelIsOptimisticUntilTheTerminalRecord() {
        board.onAccepted(3L, "delta.ui.verb.fill", 10L);
        board.markCancelling(3L);
        assertEquals(JobBoard.State.CANCELLING, board.rowAt(0).state());
        board.onRejected(3L, ErrorCode.E_CANCELLED);
        assertEquals(JobBoard.State.CANCELLED, board.rowAt(0).state());
    }

    @Test
    void otherRejectionsFailTheRow() {
        board.onAccepted(4L, "delta.ui.verb.replace", 10L);
        board.onRejected(4L, ErrorCode.E_BUSY);
        assertEquals(JobBoard.State.FAILED, board.rowAt(0).state());
    }

    @Test
    void terminalRowsAreFrozen() {
        board.onAccepted(5L, "delta.ui.verb.fill", 10L);
        board.onCompleted(5L);
        // Late events cannot rewrite a terminal row.
        board.onProgress(5L, 99L, 10L, JobPhase.FINALIZING);
        board.onJobControl(5L, true);
        board.markCancelling(5L);
        board.onRejected(5L, ErrorCode.E_BUSY);
        board.onAccepted(5L, "delta.ui.verb.fill", 10L);
        assertEquals(JobBoard.State.COMPLETED, board.rowAt(0).state());
        assertEquals(0L, board.rowAt(0).blocksDone());
        assertEquals(1, board.size());
    }

    @Test
    void terminalRowsEvictOldestFirstBeyondTheCap() {
        board.onAccepted(5L, "delta.ui.verb.fill", 1L);
        board.onCompleted(5L);
        long firstKept = 6L;
        for (long id = 6L; id < 6L + JobBoard.TERMINAL_ROW_CAP + 4; id++) {
            board.onAccepted(id, "delta.ui.verb.fill", 1L);
            board.onCompleted(id);
            firstKept = id;
        }
        // id 5 plus TERMINAL_ROW_CAP+4 more: the five oldest terminals are
        // evicted (id 5 and the first four of the loop), the rest remain.
        assertEquals(JobBoard.TERMINAL_ROW_CAP, board.size());
        assertEquals(6L + 4L, board.rowAt(0).requestId());
        assertEquals(firstKept, board.rowAt(board.size() - 1).requestId());
    }

    @Test
    void progressForAnUnknownRowIsIgnored() {
        board.onProgress(42L, 5L, 10L, JobPhase.APPLYING);
        assertEquals(0, board.size());
    }

    @Test
    void rowAtRejectsAnOutOfBoundsIndex() {
        board.onAccepted(1L, "delta.ui.verb.fill", 1L);
        assertThrows(IndexOutOfBoundsException.class, () -> board.rowAt(1));
    }
}
