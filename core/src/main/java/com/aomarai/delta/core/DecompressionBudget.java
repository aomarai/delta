package com.aomarai.delta.core;

import org.jspecify.annotations.NullMarked;

/**
 * Per-player decompression budget: a token bucket refilled at
 * {@code bytesPerSecond}, capped at ten seconds of budget (observed
 * limiter semantics). Decompression of a block entity must be gated by
 * {@link #canSpend(int)} and charged via {@link #spend(int)} before any
 * allocation happens (hard rule 4). Time is injected so tests and the
 * determinism harness can drive the clock without wall-clock dependence.
 */
@NullMarked
public final class DecompressionBudget {

    /** Budget cap, in seconds of refill (observed limiter cap). */
    public static final int CAP_IN_SECONDS = 10;

    private final long bytesPerSecond;
    private long remainingBytes;
    private long lastUpdateMillis;

    public DecompressionBudget(long bytesPerSecond, boolean emptyInitially, long nowMillis) {
        if (bytesPerSecond < 1) {
            throw new IllegalArgumentException("bytesPerSecond must be >= 1");
        }
        this.bytesPerSecond = bytesPerSecond;
        this.remainingBytes = emptyInitially ? 0L : bytesPerSecond;
        this.lastUpdateMillis = nowMillis;
    }

    /** Refill from the injected clock; monotonic — a backwards clock is ignored. */
    public void updateRemaining(long nowMillis) {
        if (nowMillis < lastUpdateMillis) {
            lastUpdateMillis = nowMillis;
            return;
        }
        long elapsedMillis = nowMillis - lastUpdateMillis;
        if (elapsedMillis > CAP_IN_SECONDS * 1000L) {
            remainingBytes = bytesPerSecond * CAP_IN_SECONDS;
        } else {
            remainingBytes += bytesPerSecond * elapsedMillis / 1000L;
            if (remainingBytes > bytesPerSecond * CAP_IN_SECONDS) {
                remainingBytes = bytesPerSecond * CAP_IN_SECONDS;
            }
        }
        lastUpdateMillis = nowMillis;
    }

    /** True when {@code bytes} can be decompressed within the budget. */
    public boolean canSpend(int bytes) {
        if (bytes > CompressedBlockEntity.HARD_DECOMPRESS_LIMIT) {
            return false;
        }
        return bytes <= remainingBytes;
    }

    /** Charge {@code bytes} against the budget. Caller must have checked {@link #canSpend}. */
    public void spend(int bytes) {
        remainingBytes -= bytes;
    }

    public long remainingBytes() {
        return remainingBytes;
    }

    public long bytesPerSecond() {
        return bytesPerSecond;
    }
}
