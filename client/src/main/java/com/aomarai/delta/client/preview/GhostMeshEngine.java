package com.aomarai.delta.client.preview;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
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
 * vertex counts" — the #110 profiling hook). Allocation is bounded by
 * the caps themselves: the FULL build materializes at most one quad
 * past the vertex cap — exactly what the degrade decision needs — so a
 * huge patch degrades instead of exhausting the heap first (§5.4).</p>
 *
 * <p>Pattern mode (§26.2 {@code preview.pattern_mode}; AGENTS L192
 * CVD accessibility — #117 item 3): when on, the source quads expand
 * into the world-locked 0.5-block checkerboard ({@link PatternTint})
 * — a non-color cue derived from the configured tint. Cells are the
 * quads for cap accounting; an over-room expansion truncates at the
 * limit, which is the degrade signal, and the truncated attempt is
 * never published.</p>
 *
 * <p>Coalescing: at most one job in flight and at most one runnable
 * queued — a newer {@link #submit} supersedes the pending one, and the
 * worker loop always picks up the newest current job when it finishes
 * the one it is building, so superseded snapshots never accumulate
 * (§5.2 step 5 event-driven invalidation). Results carry their job
 * generation; supersession, cancellation and publication are atomic
 * under the engine's lifecycle lock, so a stale job never installs
 * meshes. {@link #cancel} drops pending work and results at op end or
 * level change.</p>
 *
 * <p>Logging: one structured lifecycle line per completed job carrying
 * the job id (§26.3, AGENTS L87: no logging in inner loops — nothing
 * logs inside the section/quad build loops). The logger and the clock
 * are constructor-injected (production: the mod logger and the system
 * clock; tests: a NOP and a fake), so the engine needs no mod-log
 * bootstrap and its measured intervals are verifiable headless.</p>
 */
public final class GhostMeshEngine {

    /**
     * Per-job stats — the §26.4 metrics hook (#110 CI lane consumes
     * these; {@link #lastStats()} exposes the newest completed job).
     */
    public record JobStats(long jobId, DegradationLevel level, int sections,
            int quads, int vertices, long buildNanos, long meshBytes) {
    }

    /**
     * Tagged result batch — {@link #submit}'s generation rides along so
     * the render thread can drop a batch from a superseded job instead
     * of installing stale geometry.
     */
    public record MeshBatch(long jobId, List<SectionMesh> meshes) {
    }

    private final Logger logger;

    /** Injectable for tests: measured intervals must be deterministic. */
    private final LongSupplier nanoClock;

    /**
     * Serializes job replacement, cancellation and result publication —
     * the handoff races (supersede-vs-offer, cancel-vs-offer) are
     * decided here, never in windowed double-checked code.
     */
    private final Object lifecycleLock = new Object();

    private final ExecutorService worker = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "delta-preview-mesh");
        thread.setDaemon(true);
        return thread;
    });

    /** True while no drain runnable is queued or running (coalescing gate). */
    private final AtomicBoolean workerIdle = new AtomicBoolean(true);

    /** Capacity 1: the render thread only ever sees the newest tagged batch. */
    private final ArrayBlockingQueue<MeshBatch> results = new ArrayBlockingQueue<>(1);

    private final AtomicLong generations = new AtomicLong();

    /** Newest submitted job; identity-compared under the lifecycle lock. */
    private volatile Job current;

    /** Newest completed job's stats (null before the first job). */
    private volatile JobStats lastStats;

    /** Production binds the mod logger and the system clock. */
    public GhostMeshEngine(Logger logger) {
        this(logger, System::nanoTime);
    }

    /** Test seam: injectable logger and clock. */
    GhostMeshEngine(Logger logger, LongSupplier nanoClock) {
        this.logger = logger;
        this.nanoClock = nanoClock;
    }

    /** Immutable handoff unit — only records cross the thread boundary. */
    private record Job(long generation, List<GhostFace> faces,
            PreviewBudget budget, int colorArgb, int patternMode) {
    }

    /** One build attempt's outcome, before budget enforcement. */
    private record BuildResult(DegradationLevel level, List<SectionMesh> meshes,
            long quads, long vertices, long buildNanos, long meshBytes) {
    }

    private record SectionKey(int sx, int sy, int sz) {
    }

    /**
     * Client thread: hand an immutable face snapshot for meshing. Never
     * blocks; supersedes any pending job (coalescing). Returns the job
     * generation — the render thread tags polled batches against it.
     * Convenience overload: pattern mode OFF — the §26.2 default color
     * rendering.
     */
    public long submit(List<GhostFace> faces, PreviewBudget budget, int colorArgb) {
        return submit(faces, budget, colorArgb, 0);
    }

    /**
     * Same handoff with the §26.2 {@code preview.pattern_mode} cue: 0 =
     * color (single tint — the §5.4 v1 rendering), 1 = pattern (the
     * non-color checkerboard of two luminance tones of the tint; AGENTS
     * L192, #117 item 3). The overlay reads the config at use; pattern
     * cells count toward the same vertex budget.
     */
    public long submit(List<GhostFace> faces, PreviewBudget budget, int colorArgb,
            int patternMode) {
        Job job = new Job(generations.incrementAndGet(), List.copyOf(faces),
                budget, colorArgb, patternMode);
        synchronized (lifecycleLock) {
            current = job;
            // Coalescing: at most ONE runnable ever queued — whoever flips
            // the idle gate owns the drain; a submit that lands while the
            // worker runs only replaces `current`, and the drain's exit
            // path re-arms when a job is still pending.
            if (workerIdle.getAndSet(false)) {
                worker.execute(this::drain);
            }
        }
        return job.generation();
    }

    /**
     * Worker loop: build the newest current job; exit when none is
     * pending. One runnable ever exists, so superseded snapshots never
     * queue up (§5.2 step 5).
     */
    private void drain() {
        try {
            while (true) {
                Job job;
                synchronized (lifecycleLock) {
                    job = current;
                }
                if (job == null) {
                    return;
                }
                try {
                    run(job);
                } catch (RuntimeException t) {
                    // A build failure must never kill the worker loop or
                    // die silently: surface it with the job id, drop the
                    // job (no hot retry) and carry on.
                    logger.error("Delta preview mesh job failed: id={}",
                            job.generation(), t);
                    synchronized (lifecycleLock) {
                        if (current == job) {
                            current = null;
                        }
                    }
                }
            }
        } finally {
            synchronized (lifecycleLock) {
                workerIdle.set(true);
                if (current != null) {
                    // A submission raced the exit — re-arm so it is never
                    // stranded without a runnable.
                    workerIdle.set(false);
                    worker.execute(this::drain);
                }
            }
        }
    }

    /**
     * Render thread: the newest completed job's tagged batch, or null
     * when none is ready. Never blocks, never throws.
     */
    public MeshBatch pollResult() {
        return results.poll();
    }

    /** Op end / level change / logout: drop pending work and results. */
    public void cancel() {
        synchronized (lifecycleLock) {
            current = null;
            results.clear();
        }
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
        boolean delivered;
        synchronized (lifecycleLock) {
            // Supersession/cancellation and publication are atomic: a job
            // that is no longer current never offers its meshes.
            delivered = current == job;
            if (delivered) {
                // Stats publish BEFORE the meshes become visible, so a
                // poll never sees results without their job's metrics.
                lastStats = new JobStats(job.generation(), result.level(),
                        result.meshes().size(),
                        (int) Math.min(result.quads(), Integer.MAX_VALUE),
                        (int) Math.min(result.vertices(), Integer.MAX_VALUE),
                        result.buildNanos(), result.meshBytes());
                while (!results.offer(new MeshBatch(job.generation(), result.meshes()))) {
                    results.poll(); // newest job replaces any stale pending result.
                }
                current = null; // the drain re-reads current; newer jobs survive.
            }
        }
        if (!delivered || job.faces().isEmpty()) {
            return;
        }
        // One structured lifecycle line per job (§26.3; job id) — outside
        // the lock; nothing logs inside build loops (AGENTS L87).
        logger.info(
                "Delta preview mesh job: id={} level={} sections={} quads={} "
                        + "vertices={} buildMs={} memKiB={}",
                job.generation(), result.level(), result.meshes().size(),
                result.quads(), result.vertices(),
                result.buildNanos() / 1_000_000L, result.meshBytes() / 1024L);
    }

    /** Build at the ceiling; enforce the caps with at most one degrade. */
    private BuildResult build(Job job) {
        DegradationLevel level = job.budget().qualityCeiling();
        if (job.faces().isEmpty() || level == DegradationLevel.OUTLINE) {
            return new BuildResult(level, List.of(), 0, 0, 0, 0);
        }
        BuildResult attempt = attemptBuild(job.faces(), level, job.colorArgb(),
                job.patternMode(), job.budget());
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
            attempt = attemptBuild(job.faces(), degraded, job.colorArgb(),
                    job.patternMode(), job.budget());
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

    /**
     * Group faces by section; build per-section meshes at the level. The
     * measurement covers grouping too (the time-cap decision sees the
     * whole build), and the FULL level's unit-quad allocation is bounded
     * by the vertex cap — at most one quad past it, which is exactly what
     * the degrade decision needs (§5.2 "hard caps"; §5.4 "free
     * aggressively"). SIMPLIFIED merges, so its output stays bounded by
     * the input face list the diff already materialized.
     */
    private BuildResult attemptBuild(List<GhostFace> faces, DegradationLevel level,
            int colorArgb, int patternMode, PreviewBudget budget) {
        long startNanos = nanoClock.getAsLong();
        // Arithmetic shift is floorDiv — negative coordinates map to the
        // same sections the reader/walk use (PreviewWorldReader convention).
        Map<SectionKey, List<GhostFace>> bySection = new LinkedHashMap<>();
        for (GhostFace face : faces) {
            bySection.computeIfAbsent(
                    new SectionKey((int) (face.x() >> 4), (int) (face.y() >> 4),
                            (int) (face.z() >> 4)),
                    key -> new ArrayList<>()).add(face);
        }
        List<SectionMesh> meshes = new ArrayList<>(bySection.size());
        long quads = 0;
        long meshBytes = 0;
        // FULL emits exactly one unit quad per face: total allocation is
        // capped at (vertices cap in quads + 1) — crossing the cap is the
        // signal to degrade, not a license to materialize everything.
        long fullQuadLimit = budget.maxVertices() / 4L + 1;
        long builtQuads = 0;
        boolean pattern = patternMode != 0;
        for (Map.Entry<SectionKey, List<GhostFace>> entry : bySection.entrySet()) {
            SectionKey key = entry.getKey();
            List<GhostFace> sectionFaces = entry.getValue();
            long sectionStart = nanoClock.getAsLong();
            float[] vertices;
            int[] vertexColors;
            int meshQuads;
            if (!pattern) {
                List<GhostQuad> sectionQuads;
                if (level == DegradationLevel.FULL) {
                    // One unit quad per visible face (§5.2 Level 1).
                    int room = (int) Math.min(sectionFaces.size(),
                            fullQuadLimit - builtQuads);
                    sectionQuads = room > 0 ? unitQuads(sectionFaces, room) : List.of();
                    builtQuads += sectionQuads.size();
                } else {
                    // SIMPLIFIED: greedy-merged quads (§5.2 Level 2).
                    sectionQuads = GreedyMerge.merge(sectionFaces);
                }
                vertices = expand(sectionQuads);
                vertexColors = null;
                meshQuads = sectionQuads.size();
            } else {
                // Pattern mode (§26.2 preview.pattern_mode; AGENTS L192):
                // the same source quads expanded into the world-locked
                // 0.5-block checkerboard (PatternTint). Cells ARE the
                // quads for cap accounting; the expansion truncates at the
                // remaining room, so an over-room attempt lands exactly at
                // the limit — the degrade signal (the truncated attempt is
                // never published; only the rebuild is).
                List<GhostQuad> sectionQuads = level == DegradationLevel.FULL
                        ? unitQuads(sectionFaces, sectionFaces.size())
                        : GreedyMerge.merge(sectionFaces);
                long room = Math.max(0L, fullQuadLimit - builtQuads);
                PatternTint.Expansion expansion =
                        PatternTint.expand(sectionQuads, colorArgb, room);
                vertices = expansion.vertices();
                vertexColors = expansion.colors();
                meshQuads = expansion.cells();
                builtQuads += expansion.cells();
            }
            long sectionNanos = nanoClock.getAsLong() - sectionStart;
            SectionMesh mesh = new SectionMesh(key.sx(), key.sy(), key.sz(),
                    level, vertices, colorArgb, vertexColors, meshQuads, sectionNanos);
            meshes.add(mesh);
            quads += meshQuads;
            meshBytes += mesh.approxBytes();
        }
        long totalNanos = nanoClock.getAsLong() - startNanos;
        return new BuildResult(level, meshes, quads, quads * 4L, totalNanos, meshBytes);
    }

    private static List<GhostQuad> unitQuads(List<GhostFace> faces, int cap) {
        List<GhostQuad> quads = new ArrayList<>(Math.min(faces.size(), cap));
        for (GhostFace face : faces) {
            if (quads.size() >= cap) {
                break; // allocation bound — the over-cap count drives degradation.
            }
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
