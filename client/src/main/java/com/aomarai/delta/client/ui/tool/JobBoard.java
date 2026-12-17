package com.aomarai.delta.client.ui.tool;

import com.aomarai.delta.core.ErrorCode;
import com.aomarai.delta.network.JobPhase;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * The pure job-tracking model behind the Jobs panel and the progress
 * chip (#152 UI4, §32.7, §31.14): rows keyed by request id, fed by the
 * op-lifecycle events {@link FeedbackFeed} folds. No Minecraft types —
 * deterministic and unit-testable (§21.9), per the client-pure convention.
 *
 * <p>Row state machine: {@link State#RUNNING} on acceptance;
 * {@link State#PAUSED} / {@link State#RUNNING} on job-control events;
 * {@link State#CANCELLING} when the user presses cancel (optimistic — the
 * command is in flight, and the job's terminal record corrects the row);
 * terminal on the completed or rejected record ({@link ErrorCode#E_CANCELLED}
 * → {@link State#CANCELLED}, anything else → {@link State#FAILED}).
 * Terminal rows are frozen: a late progress or control event can never
 * rewrite them, and the first terminal record wins.
 *
 * <p>Rate and ETA are measured, not guessed (AGENTS.md): the rate derives
 * from two consecutive progress samples through the injectable clock, and
 * the ETA projects the remaining blocks through that rate —
 * {@link #ETA_UNKNOWN} until the second sample exists. Rows keep
 * submission order (FIFO — the determinism hard rule); terminal rows are
 * evicted oldest-first beyond {@link #TERMINAL_ROW_CAP} so the board
 * stays bounded within a session.
 *
 * <p>L74: {@link #rows()} serves a snapshot rebuilt only on mutation —
 * the render path reads it per frame without allocating.
 */
public final class JobBoard {

    /** Row state (§32.7): live states plus the terminal outcomes. */
    public enum State { RUNNING, PAUSED, CANCELLING, COMPLETED, CANCELLED, FAILED }

    /** ETA sentinel: no measured rate yet (the first sample only). */
    public static final long ETA_UNKNOWN = -1L;

    /** Terminal rows kept before the oldest terminal is evicted. */
    static final int TERMINAL_ROW_CAP = 16;

    /**
     * One tracked job. {@code rateBlocksPerSecond} stays 0 until two
     * progress samples exist; {@code etaMillis} projects the remainder
     * through that rate ({@link #ETA_UNKNOWN} without a rate).
     * {@code phase} is the server-reported §31.14 stage (#170): a row
     * opens WAITING_FOR_CHUNKS and each progress tick replaces it.
     */
    public record Row(long requestId, String labelKey, long estimatedCostBlocks,
            long blocksDone, long blocksTotal, State state, JobPhase phase,
            double rateBlocksPerSecond, long etaMillis) {}

    /** Submission-ordered rows; the LinkedHashMap keeps FIFO. */
    private final Map<Long, Row> rows = new LinkedHashMap<>();
    /** Per-row rate samples: {lastSampleNanos, lastSampleBlocks, hasSample}. */
    private final Map<Long, long[]> samples = new LinkedHashMap<>();
    /** Cached rows() snapshot, rebuilt on mutation (L74). */
    private List<Row> snapshot;
    private final LongSupplier clockNanos;

    public JobBoard() {
        this(System::nanoTime);
    }

    /** Injectable clock seam for tests (§21.9). */
    JobBoard(LongSupplier clockNanos) {
        this.clockNanos = clockNanos;
    }

    /** The rows in submission order — a cached snapshot (L74, never null). */
    public List<Row> rows() {
        if (snapshot == null) {
            snapshot = List.copyOf(rows.values());
        }
        return snapshot;
    }

    /** Row count — the panel's empty state and iteration bound. */
    public int size() {
        return rows.size();
    }

    /** Row {@code index} of {@link #rows()} (submission order). */
    public Row rowAt(int index) {
        return rows().get(index);
    }

    /**
     * An op was accepted (§32.7): open the running row. Idempotent per
     * request id — a duplicate (or a late one for a terminal row) never
     * reopens or rewrites.
     */
    public void onAccepted(long requestId, String labelKey, long estimatedCostBlocks) {
        if (rows.containsKey(requestId)) {
            return;
        }
        // A queued job opens WAITING_FOR_CHUNKS: its first unit parks on
        // the column load before any block is applied (§31.14, #170).
        put(requestId, new Row(requestId, labelKey, estimatedCostBlocks, 0L,
                estimatedCostBlocks, State.RUNNING, JobPhase.WAITING_FOR_CHUNKS,
                0.0, ETA_UNKNOWN));
    }

    /**
     * A progress sample: counts always apply to live rows; the rate and
     * ETA derive from two consecutive samples through the clock (the
     * §26.4 measured-throughput shape, per job). {@code phase} replaces
     * the row's stage with the server-reported one (§31.14, #170).
     */
    public void onProgress(long requestId, long blocksDone, long blocksTotal,
            JobPhase phase) {
        Row row = rows.get(requestId);
        if (row == null) {
            return;
        }
        State state = row.state();
        if (state != State.RUNNING && state != State.PAUSED
                && state != State.CANCELLING) {
            return; // terminal rows are frozen
        }
        // The hasSample flag is explicit: a clock reading of 0 (or any
        // value) must never be mistaken for "no sample yet".
        long[] sample = samples.computeIfAbsent(requestId, key -> new long[3]);
        double rate = row.rateBlocksPerSecond();
        long eta = row.etaMillis();
        long now = clockNanos.getAsLong();
        if (sample[2] == 1L && now > sample[0]) {
            long deltaBlocks = blocksDone - sample[1];
            long deltaNanos = now - sample[0];
            if (deltaBlocks >= 0 && deltaNanos > 0) {
                rate = deltaBlocks * 1_000_000_000.0 / deltaNanos;
                eta = rate > 0.0
                        ? (long) ((blocksTotal - blocksDone) * 1000.0 / rate)
                        : ETA_UNKNOWN;
            }
        }
        sample[0] = now;
        sample[1] = blocksDone;
        sample[2] = 1L;
        put(requestId, new Row(row.requestId(), row.labelKey(), row.estimatedCostBlocks(),
                blocksDone, blocksTotal, state, phase, rate, eta));
    }

    /**
     * A job-control event landed (§32.7 pause/resume): flips the live
     * row's state; terminal rows ignore it.
     */
    public void onJobControl(long requestId, boolean paused) {
        Row row = rows.get(requestId);
        if (row == null || isTerminal(row.state())) {
            return;
        }
        put(requestId, withState(row, paused ? State.PAUSED : State.RUNNING));
    }

    /**
     * The user pressed cancel in the panel (§31.14): optimistic
     * CANCELLING — the command is in flight; the job's terminal record
     * corrects the row ({@link ErrorCode#E_CANCELLED} → CANCELLED).
     */
    public void markCancelling(long requestId) {
        Row row = rows.get(requestId);
        if (row == null || isTerminal(row.state())) {
            return;
        }
        put(requestId, withState(row, State.CANCELLING));
    }

    /** The completed record: the row's terminal success state. */
    public void onCompleted(long requestId) {
        finish(requestId, State.COMPLETED);
    }

    /**
     * The rejected record: the typed code decides the terminal state —
     * {@link ErrorCode#E_CANCELLED} is the user-initiated cancel (§21.15,
     * #152), everything else is a failure.
     */
    public void onRejected(long requestId, ErrorCode code) {
        finish(requestId, code == ErrorCode.E_CANCELLED ? State.CANCELLED : State.FAILED);
    }

    private void finish(long requestId, State terminal) {
        Row row = rows.get(requestId);
        if (row == null || isTerminal(row.state())) {
            return; // the first terminal record wins
        }
        samples.remove(requestId);
        put(requestId, withState(row, terminal));
        evictOldestTerminal();
    }

    /**
     * Evicts oldest terminal rows beyond the cap: the LinkedHashMap
     * preserves submission order, so the scan is FIFO. Live rows are
     * never evicted.
     */
    private void evictOldestTerminal() {
        int terminals = 0;
        for (Row row : rows.values()) {
            if (isTerminal(row.state())) {
                terminals++;
            }
        }
        if (terminals <= TERMINAL_ROW_CAP) {
            return;
        }
        Iterator<Map.Entry<Long, Row>> iterator = rows.entrySet().iterator();
        while (terminals > TERMINAL_ROW_CAP && iterator.hasNext()) {
            Map.Entry<Long, Row> entry = iterator.next();
            if (isTerminal(entry.getValue().state())) {
                samples.remove(entry.getKey());
                iterator.remove();
                terminals--;
            }
        }
    }

    private void put(long requestId, Row row) {
        rows.put(requestId, row);
        snapshot = null; // the next rows() rebuilds (L74: only on mutation)
    }

    private static Row withState(Row row, State state) {
        return new Row(row.requestId(), row.labelKey(), row.estimatedCostBlocks(),
                row.blocksDone(), row.blocksTotal(), state, row.phase(),
                row.rateBlocksPerSecond(), row.etaMillis());
    }

    private static boolean isTerminal(State state) {
        return state == State.COMPLETED || state == State.CANCELLED
                || state == State.FAILED;
    }
}
