package com.aomarai.delta.client.preview;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;

/**
 * §5.2 steps 3–4 handoff machinery: diff/culled faces in (client thread,
 * immutable snapshot), per-section meshes out (render thread, via a
 * non-blocking poll). The worker thread builds meshes from face records
 * only — it never touches live game state (§hard rule 3: worker-thread
 * meshing consumes handed-over snapshots; the isolation here is
 * structural, not conventional).
 *
 * <p>Budget enforcement (§5.2 "hard caps from configuration", AGENTS
 * L86): build at the configured quality ceiling (§26.2
 * {@code preview.quality}); if the MEASURED quad count or build time
 * exceeds the {@link PreviewBudget} caps, degrade one level and rebuild
 * once (greedy); if still over — or if the whole job's meshes exceed the
 * §5.4 memory budget — fall back to OUTLINE (no mesh; the #105 outline +
 * counts path keeps the preview legible) and log WARN (§26.3 "degraded
 * behavior logs as WARN"). Measurement is real, never estimated
 * (AGENTS L78: measure, do not guess; §26.4 "preview mesh time and
 * vertex counts" — the #110 profiling hook).</p>
 *
 * <p>Coalescing: at most one job in flight — a newer {@link #submit}
 * supersedes the pending one, so the render thread ever sees the newest
 * state (§5.2 step 5 event-driven invalidation). {@link #cancel} drops
 * pending work and results at op end or level change.</p>
 *
 * <p>Logging: one structured lifecycle line per completed job carrying
 * the job id (§26.3, AGENTS L87: no logging in inner loops — nothing
 * logs inside the section/quad build loops). The logger is
 * constructor-injected (production: the mod logger; tests: a NOP) so
 * the engine needs no mod-log bootstrap to run headless.</p>
 */
public final class GhostMeshEngine {

    /**
     * Per-job stats — the §26.4 metrics hook (#110 CI lane consumes
     * these; {@link #lastStats()} exposes the newest completed job).
     */
    public record JobStats(long jobId, DegradationLevel level, int sections,
            int quads, int vertices, long buildNanos, long meshBytes) {
    }

    private final Logger logger;

    private final ExecutorService worker = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "delta-preview-mesh");
        thread.setDaemon(true);
        return thread;
    });

    /** Capacity 1: the render thread only ever sees the newest result. */
    private final ArrayBlockingQueue<List<SectionMesh>> results = new ArrayBlockingQueue<>(1);

    private final AtomicLong generations = new AtomicLong();

    /** Newest submitted job; identity-compared by the worker's runnable. */
    private volatile Job current;

    /** Newest completed job's stats (null before the first job). */
    private volatile JobStats lastStats;

    /** Production binds the mod logger; unit tests bind a NOP. */
    public GhostMeshEngine(Logger logger) {
        this.logger = logger;
    }

    /** Immutable handoff unit — only records cross the thread boundary. */
    private record Job(long generation, List<GhostFace> faces,
            PreviewBudget budget, int colorArgb) {
    }

    /** One build attempt's outcome, before budget enforcement. */
    private record BuildResult(DegradationLevel level, List<SectionMesh> meshes,
            long quads, long vertices, long buildNanos, long meshBytes) {
    }

    private record SectionKey(int sx, int sy, int sz) {
    }

    /**
     * Client thread: hand an immutable face snapshot for meshing. Never
     * blocks; supersedes any pending job (coalescing).
     */
    public void submit(List<GhostFace> faces, PreviewBudget budget, int colorArgb) {
        Job job = new Job(generations.incrementAndGet(), List.copyOf(faces),
                budget, colorArgb);
        current = job;
        worker.execute(() -> {
            try {
                run(job);
            } catch (RuntimeException t) {
                // A build failure must never kill the worker thread or die
                // silently: surface it with the job id and carry on.
                logger.error("Delta preview mesh job failed: id={}",
                        job.generation(), t);
            }
        });
    }

    /**
     * Render thread: the newest completed job's meshes, or null when
     * none is ready. Never blocks, never throws.
     */
    public List<SectionMesh> pollResult() {
        return results.poll();
    }

    /** Op end / level change / logout: drop pending work and results. */
    public void cancel() {
        current = null;
        results.clear();
    }

    /** Newest completed job's stats (null before the first job). */
    public JobStats lastStats() {
        return lastStats;
    }

    /** Session teardown: cancel, then stop the worker thread. */
    public void shutdown() {
        cancel();
        worker.shutdownNow();
    }

    private void run(Job job) {
        if (current != job) {
            return; // superseded before start — do not waste a build.
        }
        BuildResult result = build(job);
        if (current != job) {
            return; // superseded mid-build — drop the stale meshes.
        }
        while (!results.offer(result.meshes())) {
            results.poll(); // newest job replaces any stale pending result.
        }
        lastStats = new JobStats(job.generation(), result.level(),
                result.meshes().size(),
                (int) Math.min(result.quads(), Integer.MAX_VALUE),
                (int) Math.min(result.vertices(), Integer.MAX_VALUE),
                result.buildNanos(), result.meshBytes());
        if (!job.faces().isEmpty()) {
            // One structured lifecycle line per job (§26.3; job id).
            logger.info(
                    "Delta preview mesh job: id={} level={} sections={} quads={} "
                            + "vertices={} buildMs={} memKiB={}",
                    job.generation(), result.level(), result.meshes().size(),
                    result.quads(), result.vertices(),
                    result.buildNanos() / 1_000_000L, result.meshBytes() / 1024L);
        }
        if (current == job) {
            current = null;
        }
    }

    /** Build at the ceiling; enforce the caps with at most one degrade. */
    private BuildResult build(Job job) {
        DegradationLevel level = job.budget().qualityCeiling();
        if (job.faces().isEmpty() || level == DegradationLevel.OUTLINE) {
            return new BuildResult(level, List.of(), 0, 0, 0, 0);
        }
        BuildResult attempt = attemptBuild(job.faces(), level, job.colorArgb());
        if (overBudget(attempt, job.budget())) {
            DegradationLevel degraded = level.degrade();
            logger.warn(
                    "Delta preview mesh degraded: id={} level={} -> {} "
                            + "(quads={} vertices={} buildMs={} over caps)",
                    job.generation(), level, degraded, attempt.quads(),
                    attempt.vertices(), attempt.buildNanos() / 1_000_000L);
            if (degraded == DegradationLevel.OUTLINE) {
                return new BuildResult(degraded, List.of(), attempt.quads(),
                        attempt.vertices(), attempt.buildNanos(), 0);
            }
            attempt = attemptBuild(job.faces(), degraded, job.colorArgb());
            if (overBudget(attempt, job.budget())) {
                logger.warn(
                        "Delta preview mesh fell back to outline: id={} "
                                + "(quads={} vertices={} buildMs={} still over caps)",
                        job.generation(), attempt.quads(), attempt.vertices(),
                        attempt.buildNanos() / 1_000_000L);
                return new BuildResult(DegradationLevel.OUTLINE, List.of(),
                        attempt.quads(), attempt.vertices(), attempt.buildNanos(), 0);
            }
        }
        if (job.budget().overMemoryCap(attempt.meshBytes())) {
            logger.warn(
                    "Delta preview mesh dropped for memory budget: id={} "
                            + "meshBytes={} budgetBytes={} — outline + counts keep "
                            + "the preview legible (§5.4)",
                    job.generation(), attempt.meshBytes(),
                    job.budget().memoryBudgetBytes());
            return new BuildResult(DegradationLevel.OUTLINE, List.of(),
                    attempt.quads(), attempt.vertices(), attempt.buildNanos(), 0);
        }
        return attempt;
    }

    private static boolean overBudget(BuildResult attempt, PreviewBudget budget) {
        return budget.overVertexCap(attempt.quads())
                || budget.overTimeCap(attempt.buildNanos());
    }

    /** Group faces by section; build per-section meshes at the level. */
    private static BuildResult attemptBuild(List<GhostFace> faces,
            DegradationLevel level, int colorArgb) {
        // Arithmetic shift is floorDiv — negative coordinates map to the
        // same sections the reader/walk use (PreviewWorldReader convention).
        Map<SectionKey, List<GhostFace>> bySection = new LinkedHashMap<>();
        for (GhostFace face : faces) {
            bySection.computeIfAbsent(
                    new SectionKey((int) (face.x() >> 4), (int) (face.y() >> 4),
                            (int) (face.z() >> 4)),
                    key -> new ArrayList<>()).add(face);
        }
        long startNanos = System.nanoTime();
        List<SectionMesh> meshes = new ArrayList<>(bySection.size());
        long quads = 0;
        long meshBytes = 0;
        for (Map.Entry<SectionKey, List<GhostFace>> entry : bySection.entrySet()) {
            SectionKey key = entry.getKey();
            List<GhostFace> sectionFaces = entry.getValue();
            long sectionStart = System.nanoTime();
            // FULL: one unit quad per visible face (§5.2 Level 1);
            // SIMPLIFIED: greedy-merged quads (§5.2 Level 2).
            List<GhostQuad> sectionQuads = level == DegradationLevel.FULL
                    ? unitQuads(sectionFaces)
                    : GreedyMerge.merge(sectionFaces);
            float[] vertices = expand(sectionQuads);
            long sectionNanos = System.nanoTime() - sectionStart;
            SectionMesh mesh = new SectionMesh(key.sx(), key.sy(), key.sz(),
                    level, vertices, colorArgb, sectionQuads.size(), sectionNanos);
            meshes.add(mesh);
            quads += sectionQuads.size();
            meshBytes += mesh.approxBytes();
        }
        long totalNanos = System.nanoTime() - startNanos;
        return new BuildResult(level, meshes, quads, quads * 4L, totalNanos, meshBytes);
    }

    private static List<GhostQuad> unitQuads(List<GhostFace> faces) {
        List<GhostQuad> quads = new ArrayList<>(faces.size());
        for (GhostFace face : faces) {
            quads.add(new GhostQuad(face.x(), face.y(), face.z(),
                    face.direction(), 1, 1));
        }
        return quads;
    }

    private static float[] expand(List<GhostQuad> quads) {
        float[] out = new float[quads.size() * 12];
        int offset = 0;
        for (GhostQuad quad : quads) {
            float[] vertices = quad.vertices();
            System.arraycopy(vertices, 0, out, offset, vertices.length);
            offset += vertices.length;
        }
        return out;
    }
}
