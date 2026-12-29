package com.aomarai.delta.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import org.jspecify.annotations.NullMarked;

/**
 * Lua mask scripting policy (M15, #283, §23): scripts are identified by
 * content hash, admin-enabled, and executed only inside a sandbox with
 * step, memory, wall-time, output, and recursion limits. The actual Lua
 * execution lives in the adapter's LuaJ bridge; core owns the policy:
 * read-only world view restricted to the declared read set, emit
 * operations only, host-provided seeded RNG, integer/fixed-point math.
 * No network access of any kind — scripts never contact a remote server.
 */
@NullMarked
public final class LuaMask {

    /** Sandbox limits (§23). Defaults mirror the observed Lua helper caps. */
    public record SandboxLimits(long maxSteps, long maxMemoryBytes, long maxWallMillis, long maxOutputBytes,
            int maxRecursionDepth) {
        public static SandboxLimits defaults() {
            return new SandboxLimits(1_000_000L, 64L * 1024 * 1024, 5_000L, 1024L * 1024, 32);
        }
    }

    /** A script identified by content hash. */
    public record LuaScript(String source, String contentHash) {
        public static LuaScript of(String source) {
            return new LuaScript(source, hash(source));
        }

        /** SHA-256 hex digest of the source. */
        public static String hash(String source) {
            try {
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                byte[] hashed = digest.digest(source.getBytes(StandardCharsets.UTF_8));
                StringBuilder hex = new StringBuilder(hashed.length * 2);
                for (byte b : hashed) {
                    hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                    hex.append(Character.forDigit(b & 0xF, 16));
                }
                return hex.toString();
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException("SHA-256 unavailable", e);
            }
        }
    }

    /** Step budget guard: counts steps and refuses past the limit. */
    public static final class StepBudget {
        private final SandboxLimits limits;
        private long steps = 0;

        public StepBudget(SandboxLimits limits) {
            this.limits = limits;
        }

        /** Consume one step; false when the budget is exhausted. */
        public boolean consume() {
            if (steps >= limits.maxSteps()) {
                return false;
            }
            steps++;
            return true;
        }

        public long steps() {
            return steps;
        }
    }

    /** Admin enablement gate: scripts run only when explicitly enabled. */
    public static boolean mayRun(LuaScript script, boolean adminEnabled) {
        return adminEnabled && script != null && !script.source().isBlank();
    }
}
