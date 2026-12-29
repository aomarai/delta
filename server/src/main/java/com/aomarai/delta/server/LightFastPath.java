package com.aomarai.delta.server;

import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.NullMarked;

/**
 * Light fast path (M13, #242): a section bitset light check
 * queued as a pre-update light task, completed post-update via a
 * future, finalized in batches. The bitset stores one 16-bit word
 * per 16 positions (a 4×4×1 slab), so a million-block edit marks
 * only the affected words instead of recomputing light per block.
 */
@NullMarked
public final class LightFastPath {

    /** A section bitset: one 16-bit word per 16 positions. */
    public static final class SectionLightCheck {
        // 16×16×16 positions → 256 words (one per 4×4×1 slab).
        private final int[] words = new int[256];

        /** Mark the position as needing a light update. */
        public void mark(int x, int y, int z) {
            words[wordIndex(x, y, z)] |= 1 << bitIndex(x, y, z);
        }

        /** Whether the position needs a light update. */
        public boolean needsUpdate(int x, int y, int z) {
            return (words[wordIndex(x, y, z)] & (1 << bitIndex(x, y, z))) != 0;
        }

        /** Clear all marks. */
        public void clear() {
            java.util.Arrays.fill(words, 0);
        }

        public int markedWords() {
            int count = 0;
            for (int word : words) {
                if (word != 0) {
                    count++;
                }
            }
            return count;
        }

        private static int wordIndex(int x, int y, int z) {
            return (y * 16 + (z / 4) * 4) + (x / 4);
        }

        private static int bitIndex(int x, int y, int z) {
            return (x % 4) * 4 + (z % 4);
        }
    }

    /** A pre-update light task resolved post-update. */
    public static final class LightTask {
        private final CompletableFuture<Void> completion = new CompletableFuture<>();

        public CompletableFuture<Void> completion() {
            return completion;
        }

        public void complete() {
            completion.complete(null);
        }
    }

    /** Queue of light tasks, finalized in batches. */
    public static final class LightTaskQueue {
        private final java.util.ArrayDeque<LightTask> queue = new java.util.ArrayDeque<>();

        public void enqueue(LightTask task) {
            queue.add(task);
        }

        /** Complete up to {@code batchSize} tasks; returns the count. */
        public int finalizeBatch(int batchSize) {
            int done = 0;
            while (done < batchSize && !queue.isEmpty()) {
                queue.poll().complete();
                done++;
            }
            return done;
        }

        public int pending() {
            return queue.size();
        }
    }

    /** Per-player decompression budget (bytes per second). */
    public static final class DecompressionBudget {
        private final int bytesPerSecond;
        private long tokens;
        private long lastRefillNanos;

        public DecompressionBudget(int bytesPerSecond) {
            if (bytesPerSecond < 1) {
                throw new IllegalArgumentException("bytesPerSecond must be >= 1");
            }
            this.bytesPerSecond = bytesPerSecond;
            this.tokens = bytesPerSecond;
            this.lastRefillNanos = System.nanoTime();
        }

        /** Consume {@code bytes}; false when over budget. */
        public boolean tryConsume(int bytes) {
            long now = System.nanoTime();
            double elapsed = (now - lastRefillNanos) / 1_000_000_000.0;
            lastRefillNanos = now;
            tokens = Math.min(bytesPerSecond, tokens + (long) (elapsed * bytesPerSecond));
            if (tokens < bytes) {
                return false;
            }
            tokens -= bytes;
            return true;
        }
    }
}
