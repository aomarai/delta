package com.aomarai.delta.core;

/**
 * The §26.1 limit defaults — one source of truth for the values the
 * server config starts from and the wire protocol caps at. {@code
 * DeltaConfig} (adapter) seeds its spec ranges from these; {@code
 * DeltaProtocol.MAX_C2S_PAYLOAD_BYTES} (network) is fixed at the
 * parameter default; {@code OpAdmission} (server) keeps them as the
 * canonical constants behind {@code Limits.defaults()} and its unit
 * tests (#87). Config may only move values within the spec ranges
 * (§4.6 backpressure); the hard selection ceiling stays {@link
 * Selection#MAX_SELECTION_VOLUME}, a distinct concern.
 */
public final class LimitDefaults {

    /**
     * Default {@code limits.max_selection_blocks}: 2^28 ≈ 268M — huge
     * pastes are bounded by memory backpressure rather than a small
     * hard cap (#47), mirroring core's construction-time ceiling.
     */
    public static final int MAX_SELECTION_BLOCKS = 1 << 28;

    /**
     * Default {@code limits.max_parameter_bytes}; also the fixed C2S
     * wire cap, so the codec and admission can never disagree.
     */
    public static final int MAX_PARAMETER_BYTES = 8192;

    /** Default {@code limits.max_jobs_per_player} (§20.12 "queued jobs ~4"). */
    public static final int MAX_JOBS_PER_PLAYER = 4;

    /**
     * Default {@code limits.max_active_jobs}: the global memory cap for
     * queued patches (§4.6) — 16 = 4 fully-loaded players at the
     * per-player cap, with headroom for legitimate multi-player use.
     */
    public static final int MAX_ACTIVE_JOBS = 16;

    private LimitDefaults() {}
}
