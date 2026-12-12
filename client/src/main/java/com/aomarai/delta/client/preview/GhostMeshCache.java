package com.aomarai.delta.client.preview;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Render-thread cache of the per-section ghost meshes (§5.2 steps 3–4:
 * "uploaded on the render thread, cached per section"; §5.4 "charge
 * against the client memory budget and free aggressively"). Insertion
 * order is preserved for deterministic draw order; over-budget inserts
 * evict the oldest sections first.
 *
 * <p>Threading: single render-thread owner — {@link #replaceAll} and
 * draw-time iteration happen on the client thread only; the mesh worker
 * never touches this (it hands over immutable {@link SectionMesh}
 * records through the engine's result queue).</p>
 *
 * <p>Job semantics: each completed preview job REPLACES the whole cache
 * ({@link #replaceAll}) — stale sections of the previous job die with
 * the job, which is the aggressive-freeing behavior §5.4 asks for. The
 * engine additionally gates a whole job's mesh bytes against the memory
 * budget; eviction here is the safety net (and the seam a future
 * incremental per-section update would use).</p>
 */
public final class GhostMeshCache {

    private final Map<SectionKey, SectionMesh> meshes = new LinkedHashMap<>();
    private long usedBytes;

    /** Replaces the cache contents; evicts oldest-first until within budget. */
    public void replaceAll(List<SectionMesh> newMeshes, long budgetBytes) {
        meshes.clear();
        usedBytes = 0;
        for (SectionMesh mesh : newMeshes) {
            put(mesh);
        }
        evictUntilWithin(budgetBytes);
    }

    /** Draw order: insertion order (the job's section build order). */
    public Iterable<SectionMesh> meshes() {
        return new ArrayList<>(meshes.values());
    }

    public boolean isEmpty() {
        return meshes.isEmpty();
    }

    /** Drops everything (§5.4 free aggressively — op end, level change). */
    public void clear() {
        meshes.clear();
        usedBytes = 0;
    }

    /** Current footprint estimate for budget accounting (§5.4). */
    public long usedBytes() {
        return usedBytes;
    }

    private void put(SectionMesh mesh) {
        meshes.put(new SectionKey(mesh.sx(), mesh.sy(), mesh.sz()), mesh);
        usedBytes += mesh.approxBytes();
    }

    private void evictUntilWithin(long budgetBytes) {
        Iterator<Map.Entry<SectionKey, SectionMesh>> it = meshes.entrySet().iterator();
        while (usedBytes > budgetBytes && it.hasNext()) {
            Map.Entry<SectionKey, SectionMesh> oldest = it.next();
            usedBytes -= oldest.getValue().approxBytes();
            it.remove();
        }
    }

    private record SectionKey(int sx, int sy, int sz) {
    }
}
