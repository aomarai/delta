package com.aomarai.delta.client.preview;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.helpers.NOPLogger;

/**
 * §5.2 steps 3–4 handoff machinery against the REAL worker thread with
 * fake face records: per-section meshing, level/degradation enforcement
 * of the configured caps, coalescing, cancel semantics, and the §26.4
 * stats hook. Worker isolation is structural — the engine only ever
 * sees immutable {@link GhostFace} records, never world state.
 */
class GhostMeshEngineTest {

    private GhostMeshEngine engine;

    @BeforeEach
    void setUp() {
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

    /** Spins on the non-blocking poll until a result lands (5 s cap). */
    private static List<SectionMesh> awaitResult(GhostMeshEngine engine) {
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (System.nanoTime() < deadline) {
            List<SectionMesh> result = engine.pollResult();
            if (result != null) {
                return result;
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
        engine.submit(List.of(up(0, 63, 0), up(1, 63, 0)),
                generous(DegradationLevel.FULL), 0x12345678);

        List<SectionMesh> result = awaitResult(engine);

        assertNotNull(result);
        assertEquals(1, result.size());
        SectionMesh mesh = result.get(0);
        assertEquals(0, mesh.sx());
        assertEquals(3, mesh.sy()); // 63 >> 4
        assertEquals(0, mesh.sz());
        assertEquals(DegradationLevel.FULL, mesh.level());
        assertEquals(2, mesh.quadCount());
        assertEquals(24, mesh.vertices().length); // 2 quads × 4 verts × xyz
        assertEquals(0x12345678, mesh.colorArgb());
        assertTrue(mesh.buildNanos() >= 0);
    }

    @Test
    void facesInDifferentSectionsProduceSeparateMeshes() {
        engine.submit(List.of(up(0, 63, 0), up(20, 63, 0)),
                generous(DegradationLevel.FULL), 0xFFFFFFFF);

        List<SectionMesh> result = awaitResult(engine);

        assertNotNull(result);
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

        List<SectionMesh> result = awaitResult(engine);

        assertNotNull(result);
        assertEquals(1, result.size());
        assertEquals(1, result.get(0).quadCount()); // greedy-merged into one quad
        assertEquals(12, result.get(0).vertices().length);
    }

    @Test
    void outlineCeilingYieldsNoMesh() {
        engine.submit(List.of(up(0, 63, 0), up(1, 63, 0)),
                generous(DegradationLevel.OUTLINE), 0xFFFFFFFF);

        List<SectionMesh> result = awaitResult(engine);

        assertNotNull(result);
        assertTrue(result.isEmpty(), "OUTLINE = no mesh; outline + counts carry the preview");
    }

    @Test
    void emptyFaceListYieldsEmptyResult() {
        engine.submit(List.of(), generous(DegradationLevel.FULL), 0xFFFFFFFF);

        List<SectionMesh> result = awaitResult(engine);

        assertNotNull(result);
        assertTrue(result.isEmpty());
    }

    @Test
    void vertexCapDegradesFullToSimplified() {
        // 2 adjacent faces: FULL = 2 quads = 8 vertices > cap 4 → degrade;
        // SIMPLIFIED merges to 1 quad = 4 vertices ≤ cap → keep it.
        engine.submit(List.of(up(0, 63, 0), up(1, 63, 0)),
                budget(4, 60_000, 64L * 1024 * 1024, DegradationLevel.FULL), 0xFFFFFFFF);

        List<SectionMesh> result = awaitResult(engine);

        assertNotNull(result);
        assertEquals(1, result.size());
        assertEquals(DegradationLevel.SIMPLIFIED, result.get(0).level());
        assertEquals(1, result.get(0).quadCount());
    }

    @Test
    void timeCapFallsBackToOutline() {
        // Cap 0 ms: every measured build is over → FULL degrades, SIMPLIFIED
        // is still over → OUTLINE fallback (no mesh, WARN logged).
        engine.submit(List.of(up(0, 63, 0), up(1, 63, 0)),
                budget(1_000_000, 0, 64L * 1024 * 1024, DegradationLevel.FULL), 0xFFFFFFFF);

        List<SectionMesh> result = awaitResult(engine);

        assertNotNull(result);
        assertTrue(result.isEmpty());
    }

    @Test
    void memoryBudgetDropsTheWholeJobMesh() {
        engine.submit(List.of(up(0, 63, 0)),
                budget(1_000_000, 60_000, 10, DegradationLevel.FULL), 0xFFFFFFFF);

        List<SectionMesh> result = awaitResult(engine);

        assertNotNull(result);
        assertTrue(result.isEmpty(), "§5.4: over the memory budget → free, outline stays");
    }

    @Test
    void cancelDropsResultsAfterCompletion() {
        engine.submit(List.of(up(0, 63, 0)), generous(DegradationLevel.FULL), 0xFFFFFFFF);
        assertNotNull(awaitResult(engine));

        engine.cancel();

        assertNull(engine.pollResult(), "cancel frees queued results (§5.4)");
    }

    @Test
    void lastStatsExposesTheJobMetricsHook() {
        engine.submit(List.of(up(0, 63, 0), up(1, 63, 0)),
                generous(DegradationLevel.FULL), 0xFFFFFFFF);
        assertNotNull(awaitResult(engine));

        GhostMeshEngine.JobStats stats = engine.lastStats();

        assertNotNull(stats);
        assertEquals(1, stats.jobId());
        assertEquals(DegradationLevel.FULL, stats.level());
        assertEquals(1, stats.sections());
        assertEquals(2, stats.quads());
        assertEquals(8, stats.vertices());
        assertEquals(2 * 12 * 4 + 64, stats.meshBytes());
        assertTrue(stats.buildNanos() >= 0);
    }

    @Test
    void shutdownIsIdempotentAfterCompletion() {
        engine.submit(List.of(up(0, 63, 0)), generous(DegradationLevel.FULL), 0xFFFFFFFF);
        assertNotNull(awaitResult(engine));

        engine.shutdown();

        assertNull(engine.pollResult());
    }
}
