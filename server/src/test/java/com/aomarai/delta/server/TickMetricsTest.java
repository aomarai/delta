package com.aomarai.delta.server;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.aomarai.delta.core.ErrorCode;
import org.junit.jupiter.api.Test;

/**
 * Tick-metrics contract (#68, §26.4): nearest-rank percentiles over a
 * bounded window with oldest-eviction, edit/idle tick classification,
 * edit-time and block totals feeding blocks/sec, rejection counts by
 * code, and the world-lifetime reset. The clock is always an explicit
 * test seam — DeltaConfig values are never read in unit tests (the
 * HistoryStore/RequestRateLimiter pattern), and no registry bootstrap is
 * needed: the collector touches neither bus nor world.
 */
class TickMetricsTest {

    private static final long MS = 1_000_000L;
    private static final long SECOND = 1_000_000_000L;

    private final long[] clock = { 0L };

    private TickMetrics metrics(int capacity) {
        return new TickMetrics(capacity, () -> clock[0]);
    }

    @Test
    void tickDurationPercentilesAreNearestRankOverTheWindow() {
        TickMetrics m = metrics(4);
        m.recordTick(true, 0L, 0L); // first tick: counters only, no gap sample
        for (long gapMs : new long[] { 10L, 20L, 30L, 40L }) {
            clock[0] += gapMs * MS;
            m.recordTick(true, 0L, 0L);
        }
        assertEquals(20.0, m.tickWithEditP50Ms(), 1e-9); // rank ceil(0.5*4)=2
        assertEquals(40.0, m.tickWithEditP95Ms(), 1e-9); // rank ceil(0.95*4)=4
        assertEquals(40.0, m.tickWithEditMaxMs(), 1e-9);
    }

    @Test
    void windowEvictsTheOldestSamples() {
        TickMetrics m = metrics(2);
        m.recordTick(false, 0L, 0L);
        clock[0] += 10 * MS;
        m.recordTick(false, 0L, 0L); // gap 10 ms
        clock[0] += 20 * MS;
        m.recordTick(false, 0L, 0L); // gap 20 ms — evicts 10 ms
        clock[0] += 30 * MS;
        m.recordTick(false, 0L, 0L); // gap 30 ms — evicts 20 ms
        assertEquals(20.0, m.tickIdleP50Ms(), 1e-9); // window {20, 30}: rank 1
        assertEquals(30.0, m.tickIdleMaxMs(), 1e-9);
    }

    @Test
    void editAndIdleTicksAreClassifiedSeparately() {
        TickMetrics m = metrics(8);
        m.recordTick(true, 1 * MS, 100L); // edit tick #1
        clock[0] += 10 * MS;
        m.recordTick(false, 0L, 0L); // idle tick: gap 10 ms
        clock[0] += 20 * MS;
        m.recordTick(true, 2 * MS, 50L); // edit tick #2: gap 20 ms
        assertEquals(2L, m.ticksWithEditWork());
        assertEquals(1L, m.ticksIdle());
        assertEquals(20.0, m.tickWithEditP95Ms(), 1e-9); // only the 20 ms gap sample
        assertEquals(10.0, m.tickIdleP50Ms(), 1e-9);
        assertEquals(1.0, m.editWorkP50Ms(), 1e-9); // edit-work samples {1, 2} ms
        assertEquals(2.0, m.editWorkMaxMs(), 1e-9);
    }

    @Test
    void blocksPerSecondIsTotalsOverEditTime() {
        TickMetrics m = metrics(4);
        m.recordTick(true, SECOND, 1000L);
        m.recordTick(true, SECOND, 500L);
        assertEquals(1500L, m.totalBlocksApplied());
        assertEquals(750.0, m.blocksPerSecond(), 1e-6); // 1500 blocks / 2 s
    }

    @Test
    void blocksPerSecondIsZeroWithoutEditTime() {
        TickMetrics m = metrics(4);
        m.recordTick(false, 0L, 0L);
        assertEquals(0.0, m.blocksPerSecond(), 1e-9);
    }

    @Test
    void rejectionsAreCountedByCode() {
        TickMetrics m = metrics(4);
        m.recordRejection(ErrorCode.E_QUOTA);
        m.recordRejection(ErrorCode.E_QUOTA);
        m.recordRejection(ErrorCode.E_INTERNAL);
        assertEquals(2L, m.rejections(ErrorCode.E_QUOTA));
        assertEquals(1L, m.rejections(ErrorCode.E_INTERNAL));
        assertEquals(0L, m.rejections(ErrorCode.E_BUSY));
    }

    @Test
    void clearResetsEverythingIncludingTheGapBaseline() {
        TickMetrics m = metrics(4);
        m.recordTick(true, 1 * MS, 10L);
        clock[0] += 10 * MS;
        m.recordTick(true, 1 * MS, 10L);
        m.recordRejection(ErrorCode.E_CONFLICT);
        m.clear();
        assertEquals(0L, m.totalBlocksApplied());
        assertEquals(0L, m.ticksWithEditWork());
        assertEquals(0L, m.rejections(ErrorCode.E_CONFLICT));
        assertEquals(0.0, m.tickWithEditP95Ms(), 1e-9);
        // The reset baseline means the next tick measures no gap either.
        clock[0] += 50 * MS;
        m.recordTick(true, 0L, 0L);
        assertEquals(0.0, m.tickWithEditP95Ms(), 1e-9);
        assertEquals(1L, m.ticksWithEditWork());
    }

    @Test
    void queueSeamsReadIdleSafeWithoutAWorld() {
        TickMetrics m = metrics(4);
        assertEquals(0, m.queueDepth());
        assertEquals(0.0, m.oldestJobAgeMs(), 1e-9);
    }
}
