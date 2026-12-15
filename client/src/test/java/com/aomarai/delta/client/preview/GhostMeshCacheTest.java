package com.aomarai.delta.client.preview;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * §5.4 cache semantics: budget eviction is oldest-first ("free
 * aggressively"), a job's replaceAll drops the previous job's meshes
 * (stale sections die with the job), and clear empties everything.
 */
class GhostMeshCacheTest {

    /** Mesh at section sx with the given quad count (12 floats per quad). */
    private static SectionMesh mesh(int sx, int quads) {
        return new SectionMesh(sx, 0, 0, DegradationLevel.FULL,
                new float[quads * 12], 0xFFFFFFFF, null, quads, 0L);
    }

    private static List<Integer> sectionIds(GhostMeshCache cache) {
        List<Integer> ids = new ArrayList<>();
        for (SectionMesh mesh : cache.meshes()) {
            ids.add(mesh.sx());
        }
        return ids;
    }

    @Test
    void underBudgetKeepsEverythingInInsertionOrder() {
        GhostMeshCache cache = new GhostMeshCache();

        cache.replaceAll(List.of(mesh(1, 1), mesh(2, 1), mesh(3, 1)), 10_000);

        assertEquals(List.of(1, 2, 3), sectionIds(cache));
        assertEquals(3 * (12 * 4 + 64), cache.usedBytes());
    }

    @Test
    void overBudgetEvictsOldestFirst() {
        GhostMeshCache cache = new GhostMeshCache();
        // Each mesh: 1 quad = 12 floats × 4 B + 64 = 112 bytes. Budget 250
        // fits two (224) but not three (336) → the oldest goes first.

        cache.replaceAll(List.of(mesh(1, 1), mesh(2, 1), mesh(3, 1)), 250);

        assertEquals(List.of(2, 3), sectionIds(cache));
        assertEquals(224, cache.usedBytes());
    }

    @Test
    void replaceAllDropsThePreviousJobsMeshes() {
        GhostMeshCache cache = new GhostMeshCache();

        cache.replaceAll(List.of(mesh(1, 1), mesh(2, 1)), 10_000);
        cache.replaceAll(List.of(mesh(3, 2)), 10_000);

        assertEquals(List.of(3), sectionIds(cache));
    }

    @Test
    void clearEmptiesEverything() {
        GhostMeshCache cache = new GhostMeshCache();
        cache.replaceAll(List.of(mesh(1, 1), mesh(2, 1)), 10_000);
        assertTrue(!cache.isEmpty());

        cache.clear();

        assertTrue(cache.isEmpty());
        assertEquals(0, cache.usedBytes());
        assertTrue(cache.meshes().iterator().hasNext() == false);
    }

    @Test
    void approxBytesCountsVerticesPlusHeader() {
        assertEquals(2 * 12 * 4 + 64, mesh(0, 2).approxBytes());
    }
}
