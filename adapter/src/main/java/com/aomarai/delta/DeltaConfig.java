package com.aomarai.delta;

import com.aomarai.delta.core.LimitDefaults;
import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * Delta COMMON server config (§26.1). Registered by {@link DeltaMod} as
 * {@code delta-common.toml}. Admission limits are read at <em>use time</em>
 * (per request) — editing the file changes them without a code change and
 * without a restart (#47 exit criterion). The request-rate seed is read
 * when the rate limiter is first constructed (first op); editing it takes
 * effect on restart.
 *
 * <p>Defaults come from core's {@link LimitDefaults} — the single source
 * of truth shared with {@code OpAdmission} (server: the canonical
 * constants behind {@code Limits.defaults()} and its unit tests) and the
 * network wire cap. The hard ceilings — core's {@code
 * Selection.MAX_SELECTION_VOLUME} and the fixed C2S wire cap — bound the
 * spec ranges, so these knobs can only lower the defaults (§4.6
 * backpressure, #47, #87).</p>
 */
public final class DeltaConfig {

    /**
     * Maximum selection volume in blocks (§26.1 {@code limits.max_selection_blocks}).
     * Default 2^28 — huge pastes are bounded by memory backpressure rather than
     * a small hard cap (#47); matches {@code OpAdmission.MAX_SELECTION_BLOCKS}.
     */
    public static final ModConfigSpec.IntValue MAX_SELECTION_BLOCKS;

    /**
     * Maximum op parameter bytes (§26.1). Default 8192 — matches
     * {@code DeltaProtocol.MAX_C2S_PAYLOAD_BYTES} (the network wire cap,
     * re-checked at admission so the codec and admission can never disagree).
     */
    public static final ModConfigSpec.IntValue MAX_PARAMETER_BYTES;

    /**
     * Maximum concurrent jobs per player (§26.1 {@code limits.max_jobs_per_player}
     * = 4). Matches {@code OpAdmission.MAX_JOBS_PER_PLAYER}.
     */
    public static final ModConfigSpec.IntValue MAX_JOBS_PER_PLAYER;

    /**
     * Maximum concurrent jobs server-wide — the global memory/backpressure cap
     * for queued patches (§4.6, §26.1). Default 16 (= 4 fully-loaded players at
     * the per-player cap). Matches {@code OpAdmission.MAX_ACTIVE_JOBS}.
     */
    public static final ModConfigSpec.IntValue MAX_ACTIVE_JOBS;

    /**
     * Requests per second per player (§26.1 {@code limits.requests_per_second}).
     * Default 5 → one token every 200 ms; drives the {@code RequestRateLimiter}
     * refill cadence (#47).
     */
    public static final ModConfigSpec.IntValue REQUESTS_PER_SECOND;

    /**
     * Per-player edit history byte cap (§26.1 {@code limits.history_bytes_per_player}
     * = "tens of MB" in-memory cap; disk spill is out of M3 scope, §8.2).
     * Default 32 MiB; {@code HistoryStore} reads it at every record (#60),
     * so edits take effect without a restart.
     */
    public static final ModConfigSpec.IntValue HISTORY_BYTES_PER_PLAYER;

    /**
     * Scheduler per-tick edit budget in milliseconds (§26.1
     * {@code scheduler.base_budget_ms}, #68). Default 10, bounded 1..25:
     * §21.10 puts the adaptive clamp at "about 1 ms / about half a tick"
     * and half of a 50 ms tick is 25 ms. {@code OpScheduler} reads it at
     * use time (per tick), like the admission limits — no restart needed.
     */
    public static final ModConfigSpec.IntValue BASE_BUDGET_MS;

    /** The spec {@link DeltaMod} registers; produces {@code delta-common.toml}. */
    public static final ModConfigSpec SPEC;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        builder.push("limits");
        MAX_SELECTION_BLOCKS = builder
                .comment("Maximum selection volume in blocks; the range tops out at core's hard "
                        + "ceiling, so config can only lower it (backpressure, #47).")
                .defineInRange("max_selection_blocks", LimitDefaults.MAX_SELECTION_BLOCKS,
                        1, LimitDefaults.MAX_SELECTION_BLOCKS);
        MAX_PARAMETER_BYTES = builder
                .comment("Maximum op parameter bytes; the range tops out at the fixed C2S wire "
                        + "cap, so config can only lower it (re-checked at admission, #87).")
                .defineInRange("max_parameter_bytes", LimitDefaults.MAX_PARAMETER_BYTES,
                        1, LimitDefaults.MAX_PARAMETER_BYTES);
        MAX_JOBS_PER_PLAYER = builder
                .comment("Maximum concurrent jobs per player.")
                .defineInRange("max_jobs_per_player", LimitDefaults.MAX_JOBS_PER_PLAYER,
                        1, 64);
        MAX_ACTIVE_JOBS = builder
                .comment("Maximum concurrent jobs server-wide (global memory cap for queued patches).")
                .defineInRange("max_active_jobs", LimitDefaults.MAX_ACTIVE_JOBS,
                        1, 256);
        REQUESTS_PER_SECOND = builder
                .comment("Requests per second per player (token-bucket refill rate).")
                .defineInRange("requests_per_second", 5, 1, 1000);
        HISTORY_BYTES_PER_PLAYER = builder
                .comment("Per-player edit history byte cap; oldest entries are evicted with a notice (§8.2).")
                .defineInRange("history_bytes_per_player", 32 * 1024 * 1024, 1, Integer.MAX_VALUE);
        builder.pop();
        builder.push("scheduler");
        BASE_BUDGET_MS = builder
                .comment("Per-tick edit budget in milliseconds shared by all active jobs (§21.10).")
                .defineInRange("base_budget_ms", 10, 1, 25);
        builder.pop();
        SPEC = builder.build();
    }

    private DeltaConfig() {}
}
