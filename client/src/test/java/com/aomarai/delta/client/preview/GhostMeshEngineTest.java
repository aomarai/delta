package com.aomarai.delta.client.preview;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.helpers.NOPLogger;

/**
 * §5.2 steps 3–4 handoff machinery against the REAL worker thread with
 * fake face records: per-section meshing, level/degradation enforcement
 * of the configured caps, coalescing, generation-tagged cancel/supersede
 * semantics, and the §26.4 stats hook. Worker isolation is structural —
 * the engine only ever sees immutable {@link GhostFace} records, never
 * world state. Time-budget decisions run against an INJECTABLE clock
 * (1 ms per read), so measured intervals and degradation outcomes are
 * exact, never wall-clock luck (AGENTS L78: measure, do not guess).
 */
class GhostMeshEngineTest {

    /**
     * Fake-clock reads: each attempt consumes 2 + 2×sections reads
     * (start, per-section start/end, total), 1 ms apart — a
     * single-section build measures exactly 3 ms.
     */
    private static final long FAKE_READ_NANOS = 1_000_000L;

    private GhostMeshEngine engine;

    private final AtomicLong fakeNanos = new AtomicLong();

    @BeforeEach
    void setUp() {
        fakeNanos.set(0L);
        engine = new GhostMeshEngine(NOPLogger.NOP_LOGGER);
    }

    @AfterEach
    void tearDown() {
        engine.shutdown();
    }

    private static GhostFace up(long x, long y, long z) {
        return new GhostFace(x, y, z, GhostDirection.UP);
    }

    private static PreviewBudget budget(int maxVertices, long maxBuildTimeMs,
            long memoryBytes, DegradationLevel ceiling) {
        return new PreviewBudget(maxVertices, maxBuildTimeMs, memoryBytes, ceiling);
    }

    private static PreviewBudget generous(DegradationLevel ceiling) {
        return budget(1_000_000, 60_000, 64L * 1024 * 1024, ceiling);
    }

    /** Rebinds the engine under test to the fake clock (1 ms per read). */
    private void useFakeClock() {
        engine = new GhostMeshEngine(NOPLogger.NOP_LOGGER,
                () -> fakeNanos.addAndGet(FAKE_READ_NANOS));
    }

    /**
     * Spins on the non-blocking poll until the tagged batch for
     * {@code jobId} lands (5 s cap). Stale generations are consumed and
     * discarded — the render thread's staleness guard, mirrored here.
     */
    private static GhostMeshEngine.MeshBatch awaitBatch(GhostMeshEngine engine, long jobId) {
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (System.nanoTime() < deadline) {
            GhostMeshEngine.MeshBatch batch = engine.pollResult();
            if (batch != null && batch.jobId() == jobId) {
                return batch;
            }
            try {
                Thread.sleep(2);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
        return null;
    }

    @Test
    void fullLevelBuildsUnitQuadsPerSection() {
        useFakeClock();
        engine.submit(List.of(up(0, 63, 0), up(1, 63, 0)),
                generous(DegradationLevel.FULL), 0x12345678);

        GhostMeshEngine.MeshBatch batch = awaitBatch(engine, 1L);

        assertNotNull(batch);
        List<SectionMesh> result = batch.meshes();
        assertEquals(1, result.size());
        SectionMesh mesh = result.get(0);
        assertEquals(0, mesh.sx());
        assertEquals(3, mesh.sy()); // 63 >> 4
        assertEquals(0, mesh.sz());
        assertEquals(DegradationLevel.FULL, mesh.level());
        assertEquals(2, mesh.quadCount());
        assertEquals(24, mesh.vertices().length); // 2 quads × 4 verts × xyz
        assertEquals(0x12345678, mesh.colorArgb());
        // The fake clock advances 1 ms per read: the section's own
        // start/end bracket is exactly one read apart — the measured
        // interval is real, not a vacuous >= 0.
        assertEquals(FAKE_READ_NANOS, mesh.buildNanos());
    }

    @Test
    void facesInDifferentSectionsProduceSeparateMeshes() {
        engine.submit(List.of(up(0, 63, 0), up(20, 63, 0)),
                generous(DegradationLevel.FULL), 0xFFFFFFFF);

        GhostMeshEngine.MeshBatch batch = awaitBatch(engine, 1L);

        assertNotNull(batch);
        List<SectionMesh> result = batch.meshes();
        assertEquals(2, result.size());
        List<Integer> sxValues = new ArrayList<>();
        for (SectionMesh mesh : result) {
            sxValues.add(mesh.sx());
        }
        assertTrue(sxValues.contains(0) && sxValues.contains(1));
    }

    @Test
    void simplifiedLevelMergesCollinearFaces() {
        engine.submit(List.of(up(0, 63, 0), up(1, 63, 0)),
                generous(DegradationLevel.SIMPLIFIED), 0xFFFFFFFF);

        GhostMeshEngine.MeshBatch batch = awaitBatch(engine, 1L);

        assertNotNull(batch);
        List<SectionMesh> result = batch.meshes();
        assertEquals(1, result.size());
        assertEquals(1, result.get(0).quadCount()); // greedy-merged into one quad
        assertEquals(12, result.get(0).vertices().length);
    }

    @Test
    void outlineCeilingYieldsNoMesh() {
        engine.submit(List.of(up(0, 63, 0), up(1, 63, 0)),
                generous(DegradationLevel.OUTLINE), 0xFFFFFFFF);

        GhostMeshEngine.MeshBatch batch = awaitBatch(engine, 1L);

        assertNotNull(batch);
        assertTrue(batch.meshes().isEmpty(),
                "OUTLINE = no mesh; outline + counts carry the preview");
    }

    @Test
    void emptyFaceListYieldsEmptyResult() {
        engine.submit(List.of(), generous(DegradationLevel.FULL), 0xFFFFFFFF);

        GhostMeshEngine.MeshBatch batch = awaitBatch(engine, 1L);

        assertNotNull(batch);
        assertTrue(batch.meshes().isEmpty());
    }

    @Test
    void vertexCapDegradesFullToSimplified() {
        // 2 adjacent faces: FULL = 2 quads = 8 vertices > cap 4 → degrade;
        // SIMPLIFIED merges to 1 quad = 4 vertices ≤ cap → keep it.
        engine.submit(List.of(up(0, 63, 0), up(1, 63, 0)),
                budget(4, 60_000, 64L * 1024 * 1024, DegradationLevel.FULL), 0xFFFFFFFF);

        GhostMeshEngine.MeshBatch batch = awaitBatch(engine, 1L);

        assertNotNull(batch);
        assertEquals(1, batch.meshes().size());
        assertEquals(DegradationLevel.SIMPLIFIED, batch.meshes().get(0).level());
        assertEquals(1, batch.meshes().get(0).quadCount());
    }

    @Test
    void timeCapFallsBackToOutline() {
        // Cap 0 ms: every measured build is over → FULL degrades, SIMPLIFIED
        // is still over → OUTLINE fallback (no mesh, WARN logged). On the
        // fake clock the fallback's stats are exact: the last attempt
        // (one section) measured 3 ms.
        useFakeClock();
        engine.submit(List.of(up(0, 63, 0), up(1, 63, 0)),
                budget(1_000_000, 0, 64L * 1024 * 1024, DegradationLevel.FULL), 0xFFFFFFFF);

        GhostMeshEngine.MeshBatch batch = awaitBatch(engine, 1L);

        assertNotNull(batch);
        assertTrue(batch.meshes().isEmpty());
        GhostMeshEngine.JobStats stats = engine.lastStats();
        assertNotNull(stats);
        assertEquals(DegradationLevel.OUTLINE, stats.level());
        assertEquals(3 * FAKE_READ_NANOS, stats.buildNanos());
        assertEquals(1, stats.quads()); // the measured SIMPLIFIED attempt
    }

    @Test
    void memoryBudgetDropsTheWholeJobMesh() {
        engine.submit(List.of(up(0, 63, 0)),
                budget(1_000_000, 60_000, 10, DegradationLevel.FULL), 0xFFFFFFFF);

        GhostMeshEngine.MeshBatch batch = awaitBatch(engine, 1L);

        assertNotNull(batch);
        assertTrue(batch.meshes().isEmpty(),
                "§5.4: over the memory budget → free, outline stays");
    }

    @Test
    void cancelDiscardsInFlightOrQueuedResults() {
        // Deterministic whichever way the race lands: cancel before the
        // worker starts drops `current`; cancel mid-build makes the
        // handoff's under-lock identity check drop the meshes; cancel
        // after the offer clears the queue. pollResult is null in all
        // three, and the engine stays usable.
        engine.submit(List.of(up(0, 63, 0)), generous(DegradationLevel.FULL), 0xFFFFFFFF);
        engine.cancel();

        assertNull(engine.pollResult(), "cancel frees queued/in-flight results (§5.4)");

        engine.submit(List.of(up(0, 63, 0)), generous(DegradationLevel.FULL), 0xFFFFFFFF);
        assertNotNull(awaitBatch(engine, 2L), "a job submitted after cancel still delivers");
    }

    @Test
    void supersededJobsNeverDeliverStaleBatches() {
        // Whatever the timing, the only batch the render thread can ever
        // receive is the NEWEST job's, tagged with its generation — the
        // overlay's staleness guard compares against submit's return.
        engine.submit(List.of(up(0, 63, 0)), generous(DegradationLevel.FULL), 0xFFFFFFFF);
        engine.submit(List.of(up(1, 63, 0), up(2, 63, 0)),
                generous(DegradationLevel.FULL), 0xFFFFFFFF);

        GhostMeshEngine.MeshBatch batch = awaitBatch(engine, 2L);

        assertNotNull(batch);
        assertEquals(1, batch.meshes().size()); // both faces share section (0,3,0)
        assertEquals(2, batch.meshes().get(0).quadCount());
    }

    @Test
    void lastStatsExposesTheJobMetricsHook() {
        useFakeClock();
        engine.submit(List.of(up(0, 63, 0), up(1, 63, 0)),
                generous(DegradationLevel.FULL), 0xFFFFFFFF);
        assertNotNull(awaitBatch(engine, 1L));

        GhostMeshEngine.JobStats stats = engine.lastStats();

        assertNotNull(stats);
        assertEquals(1, stats.jobId());
        assertEquals(DegradationLevel.FULL, stats.level());
        assertEquals(1, stats.sections());
        assertEquals(2, stats.quads());
        assertEquals(8, stats.vertices());
        assertEquals(2 * 12 * 4 + 64, stats.meshBytes());
        // Fake clock: start + section start/end + total = 4 reads; the
        // measured job interval is exactly 3 ms — never a vacuous >= 0.
        assertEquals(3 * FAKE_READ_NANOS, stats.buildNanos());
    }

    @Test
    void shutdownIsIdempotentAfterCompletion() {
        engine.submit(List.of(up(0, 63, 0)), generous(DegradationLevel.FULL), 0xFFFFFFFF);
        assertNotNull(awaitBatch(engine, 1L));

        engine.shutdown();

        assertNull(engine.pollResult());
    }

    // ---- Pattern mode (§26.2 preview.pattern_mode; AGENTS L192; #117 item 3) ----

    @Test
    void patternOffLeavesTheSingleColorMeshUntouched() {
        engine.submit(List.of(up(0, 63, 0), up(1, 63, 0)),
                generous(DegradationLevel.FULL), 0x6638B6FF);

        GhostMeshEngine.MeshBatch batch = awaitBatch(engine, 1L);

        assertNotNull(batch);
        SectionMesh mesh = batch.meshes().get(0);
        // The §26.2 default keeps the v1 rendering byte-identical — one
        // color, no per-vertex array, unit quads (nightly baselines
        // depend on it).
        assertNull(mesh.vertexColors());
        assertEquals(0x6638B6FF, mesh.colorArgb());
        assertEquals(2, mesh.quadCount());
        assertEquals(24, mesh.vertices().length);
    }

    @Test
    void patternModeCheckerboardsUnitFaces() {
        engine.submit(List.of(up(0, 63, 0)),
                generous(DegradationLevel.FULL), 0x6638B6FF, 1);

        GhostMeshEngine.MeshBatch batch = awaitBatch(engine, 1L);

        assertNotNull(batch);
        SectionMesh mesh = batch.meshes().get(0);
        assertEquals(4, mesh.quadCount(), "one unit face → a 2×2 cell checkerboard");
        assertEquals(48, mesh.vertices().length, "4 cells × 4 verts × xyz");
        int[] colors = mesh.vertexColors();
        assertNotNull(colors);
        assertEquals(16, colors.length);
        int light = 0x6638B6FF;
        int dark = PatternTint.dark(light);
        assertEquals(0x2338B6FF, dark, "alpha 102 → 35 (35%), RGB untouched");
        // Cell order is j-outer/i-inner; world-locked parity gives
        // (0,0) light, (1,0) dark, (0,1) dark, (1,1) light — a
        // checkerboard, not stripes.
        assertCell(colors, 0, light);
        assertCell(colors, 1, dark);
        assertCell(colors, 2, dark);
        assertCell(colors, 3, light);
        // Cell (0,0) tiles the face's anchor corner exactly: the UP face
        // of block (0,63,0) sits on the y=64 plane, U=+X, V=+Z.
        float[] v = mesh.vertices();
        assertEquals(0f, v[0]);
        assertEquals(64f, v[1]);
        assertEquals(0f, v[2]);
        assertEquals(0.5f, v[3]); // c1 = c0 + U·0.5
        assertEquals(64f, v[4]);
        assertEquals(0f, v[5]);
        assertEquals(0.5f, v[6]); // c2 = c0 + (U+V)·0.5
        assertEquals(64f, v[7]);
        assertEquals(0.5f, v[8]);
        assertEquals(0f, v[9]); // c3 = c0 + V·0.5
        assertEquals(64f, v[10]);
        assertEquals(0.5f, v[11]);
    }

    @Test
    void patternModeExpandsMergedQuadsCellForCell() {
        engine.submit(List.of(up(0, 63, 0), up(1, 63, 0)),
                generous(DegradationLevel.SIMPLIFIED), 0xFFFFFFFF, 1);

        GhostMeshEngine.MeshBatch batch = awaitBatch(engine, 1L);

        assertNotNull(batch);
        SectionMesh mesh = batch.meshes().get(0);
        // Greedy merge → one 2×1 quad → 2 cells per block edge → 4×2 cells.
        assertEquals(8, mesh.quadCount());
        assertEquals(96, mesh.vertices().length);
        assertNotNull(mesh.vertexColors());
        assertEquals(32, mesh.vertexColors().length);
    }

    @Test
    void patternModeCellsCountTowardTheVertexCap() {
        // Cap 16 vertices = 4 quads → limit 5 cells. FULL pattern wants 2
        // faces × 4 cells = 8 > 5 → the truncated attempt lands exactly at
        // the limit (the degrade signal) → SIMPLIFIED merges to one 2×1
        // quad = 8 cells > 5 → still over → OUTLINE. The truncated meshes
        // are never published (§5.2 caps bind pattern cells like quads).
        engine.submit(List.of(up(0, 63, 0), up(1, 63, 0)),
                budget(16, 60_000, 64L * 1024 * 1024, DegradationLevel.FULL),
                0x6638B6FF, 1);

        GhostMeshEngine.MeshBatch batch = awaitBatch(engine, 1L);

        assertNotNull(batch);
        assertTrue(batch.meshes().isEmpty(),
                "pattern cells are vertex-budgeted like any quad (§5.2 caps)");
        assertEquals(DegradationLevel.OUTLINE, engine.lastStats().level());
    }

    @Test
    void patternParityIsWorldLockedAcrossSections() {
        // Two faces one section apart: the doubled anchor terms are even,
        // so both first cells are light — the checkerboard does not seam
        // at section boundaries.
        engine.submit(List.of(up(0, 63, 0), up(20, 63, 0)),
                generous(DegradationLevel.FULL), 0x6638B6FF, 1);

        GhostMeshEngine.MeshBatch batch = awaitBatch(engine, 1L);

        assertNotNull(batch);
        assertEquals(2, batch.meshes().size());
        int light = 0x6638B6FF;
        int dark = PatternTint.dark(light);
        for (SectionMesh mesh : batch.meshes()) {
            int[] colors = mesh.vertexColors();
            assertNotNull(colors);
            assertCell(colors, 0, light);
            assertCell(colors, 1, dark);
        }
    }

    /** All four vertices of one cell carry the cell's tone. */
    private static void assertCell(int[] colors, int cell, int argb) {
        assertEquals(argb, colors[cell * 4], "cell " + cell + " vertex 0");
        assertEquals(argb, colors[cell * 4 + 1], "cell " + cell + " vertex 1");
        assertEquals(argb, colors[cell * 4 + 2], "cell " + cell + " vertex 2");
        assertEquals(argb, colors[cell * 4 + 3], "cell " + cell + " vertex 3");
    }
}
