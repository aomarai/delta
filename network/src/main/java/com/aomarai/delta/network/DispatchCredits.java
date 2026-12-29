package com.aomarai.delta.network;

import org.jspecify.annotations.NullMarked;

/**
 * Dispatch credits (M13, #240): a token bucket refilled at
 * {@code ratePerSecond} (default 1024). Dispatches consume one
 * credit; an empty bucket refuses the dispatch.
 */
@NullMarked
public final class DispatchCredits {

    public static final int DEFAULT_RATE = 1024;

    private final int ratePerSecond;
    private final int burst;
    private double tokens;
    private long lastRefillNanos;

    public DispatchCredits(int ratePerSecond, int burst) {
        if (ratePerSecond < 1 || burst < 1) {
            throw new IllegalArgumentException("rate and burst must be >= 1");
        }
        this.ratePerSecond = ratePerSecond;
        this.burst = burst;
        this.tokens = burst;
        this.lastRefillNanos = System.nanoTime();
    }

    public DispatchCredits() {
        this(DEFAULT_RATE, DEFAULT_RATE);
    }

    /** Consume one credit; false when the bucket is empty. */
    public boolean tryConsume() {
        refill();
        if (tokens < 1.0) {
            return false;
        }
        tokens -= 1.0;
        return true;
    }

    private void refill() {
        long now = System.nanoTime();
        double elapsed = (now - lastRefillNanos) / 1_000_000_000.0;
        lastRefillNanos = now;
        tokens = Math.min(burst, tokens + elapsed * ratePerSecond);
    }

    public int available() {
        refill();
        return (int) tokens;
    }
}
