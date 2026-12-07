package com.aomarai.delta.bench;

import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import com.sun.management.ThreadMXBean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Memory and GC spike for streamed section generation (issue #20).
 *
 * <p>Streams deterministic section generation through a bounded in-memory history window.
 * Evicted sections spill to a single append-only file, so peak heap is a function of
 * {@code historyCapacity}, never of {@code totalBlocks}. The per-section seed is
 * {@code 0x5DEECE66DL + sectionIndex}, so runs are reproducible without a global RNG.
 *
 * <p>Pure JVM: generation and history spilling are core-side concerns and need no server
 * context, so the spike runs without a Minecraft instance.
 */
final class StreamedGenerationSpike {

    static final int SECTION_SIZE = 4096;
    static final int SPILL_RECORD_BYTES = 4 + SECTION_SIZE * 4; // int index + 4096 ints

    private static final long LCG_MULTIPLIER = 0x5DEECE66DL;
    private static final int STATE_VARIANTS = 8;

    private final long totalBlocks;
    private final int historyCapacity;
    private final Path spillDir;
    private final DataOutputStream spill;

    private long spillCount;
    private long spillBytes;

    StreamedGenerationSpike(long totalBlocks, int historyCapacity, Path spillDir, DataOutputStream spill) {
        this.totalBlocks = totalBlocks;
        this.historyCapacity = historyCapacity;
        this.spillDir = spillDir;
        this.spill = spill;
    }

    private static int nextInt(long seed, int bound) {
        // Modulo in long space before the cast, so the result is always in [0, bound).
        return (int) (Math.abs(seed) % bound);
    }

    /**
     * Streams all sections, keeping at most {@code historyCapacity} in memory and spilling
     * evicted sections to disk. Prints one {@code SPIKE-C} line with the measured contract.
     */
    void generate() throws IOException {
        int sections = (int) ((totalBlocks + SECTION_SIZE - 1) / SECTION_SIZE);
        long heapBefore = heapUsedBytes();
        long allocBefore = allocatedBytes();
        long startNanos = System.nanoTime();

        Deque<int[]> history = new ArrayDeque<>();
        long peakUsed = heapBefore;
        for (int sectionIndex = 0; sectionIndex < sections; sectionIndex++) {
            long seed = LCG_MULTIPLIER + (long) sectionIndex;
            int[] states = new int[SECTION_SIZE];
            long state = seed;
            for (int i = 0; i < SECTION_SIZE; i++) {
                state = state * LCG_MULTIPLIER + 0x1L;
                states[i] = nextInt(state, STATE_VARIANTS);
            }
            history.addLast(states);
            long used = heapUsedBytes();
            if (used > peakUsed) {
                peakUsed = used;
            }
            if (history.size() > historyCapacity) {
                int[] evicted = history.removeFirst();
                spill.writeInt(evicted.length);
                for (int blockState : evicted) {
                    spill.writeInt(blockState);
                }
                spillCount++;
                spillBytes += SPILL_RECORD_BYTES;
            }
        }

        double elapsedMs = (System.nanoTime() - startNanos) / 1e6;
        double allocRateMBps = (allocatedBytes() - allocBefore) / 1e6 / (elapsedMs / 1000.0);
        System.gc();
        System.gc();
        try {
            Thread.sleep(100);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        long heapAfterGc = heapUsedBytes();

        System.out.printf(
                "SPIKE-C totalBlocks=%d sections=%d historyCapacity=%d spills=%d spillBytes=%d "
                        + "elapsedMs=%.1f allocRateMBps=%.1f heapBeforeMB=%.1f peakUsedMB=%.1f heapAfterGcMB=%.1f%n",
                totalBlocks, sections, historyCapacity, spillCount, spillBytes,
                elapsedMs, allocRateMBps, heapBefore / 1e6, peakUsed / 1e6, heapAfterGc / 1e6);
    }

    private static long heapUsedBytes() {
        MemoryMXBean memory = ManagementFactory.getMemoryMXBean();
        return memory.getHeapMemoryUsage().getUsed();
    }

    private static long allocatedBytes() {
        ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        return threads.getCurrentThreadAllocatedBytes();
    }

    static void deleteRecursively(Path path) throws IOException {
        if (!Files.exists(path)) {
            return;
        }
        try (var walk = Files.walk(path)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            });
        }
    }

    public static void main(String[] args) throws IOException {
        if (args.length < 1) {
            System.err.println("usage: StreamedGenerationSpike <totalBlocks> [historyCapacity]");
            System.exit(2);
        }
        long totalBlocks = Long.parseLong(args[0]);
        int historyCapacity = args.length > 1 ? Integer.parseInt(args[1]) : 64;
        Path spillDir = Files.createTempDirectory("delta-streamed-spike-");
        Path spillFile = spillDir.resolve("sections.spill");
        try (DataOutputStream spill = new DataOutputStream(Files.newOutputStream(spillFile))) {
            new StreamedGenerationSpike(totalBlocks, historyCapacity, spillDir, spill).generate();
        }
        deleteRecursively(spillDir);
    }
}
