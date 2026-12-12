package com.aomarai.delta.client.preview;

/**
 * The mesh pipeline's budget and quality ceiling (§5.2 "hard caps from
 * configuration", §5.4 "charge against the client memory budget", §26.2
 * config keys). Built per job at submit time from {@code DeltaClientConfig}
 * values read at use — file edits take effect on the next preview (the
 * #47 limits-from-config pattern), never cached across edits.
 *
 * <p>Pure decision predicates only; the enforcement flow (build at the
 * ceiling, degrade and rebuild once when over, fall back to OUTLINE)
 * lives in {@link GhostMeshEngine} and is unit-tested there.</p>
 *
 * @param maxVertices per-frame mesh vertex cap — §26.2
 *     {@code preview.max_vertices}; each quad is 4 vertices. The whole
 *     cached mesh draws per frame, so this bounds frame geometry, and the
 *     FULL build's allocation is bounded by the cap itself
 *     ({@link GhostMeshEngine})
 * @param maxBuildTimeMs per-JOB mesh-build time cap in ms — the build
 *     runs on the worker thread (render frames only poll and draw), and
 *     the worker MEASURES the job's whole build time against it (AGENTS
 *     L78: measure, do not guess); over the cap degrades the level (§5.2)
 * @param memoryBudgetBytes client memory budget for cached ghost meshes
 *     — §5.4 "charge against the client memory budget and free
 *     aggressively"
 * @param qualityCeiling the configured §26.2 {@code preview.quality}
 *     level; automatic degradation (§5.2) never goes above it
 */
public record PreviewBudget(int maxVertices, long maxBuildTimeMs,
        long memoryBudgetBytes, DegradationLevel qualityCeiling) {

    /** True when the quad count would exceed the vertex cap. */
    public boolean overVertexCap(long quads) {
        return quads * 4L > maxVertices;
    }

    /** True when a measured build exceeded the time cap (nanoseconds in). */
    public boolean overTimeCap(long buildNanos) {
        return buildNanos / 1_000_000L >= maxBuildTimeMs;
    }

    /** True when cached mesh bytes would exceed the memory budget. */
    public boolean overMemoryCap(long bytes) {
        return bytes > memoryBudgetBytes;
    }
}
