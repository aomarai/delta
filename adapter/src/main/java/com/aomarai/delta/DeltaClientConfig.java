package com.aomarai.delta;

import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * Delta CLIENT config (§26.2 "Client configuration"). Registered by
 * {@link DeltaMod} as {@code delta-client.toml}. CLIENT-type config is
 * loaded on client distributions only — a dedicated server never reads
 * this file (the E2E server run proves the registration is harmless
 * server-side).
 *
 * <p>Budgets are read at job-submit time (the next preview), never
 * cached across edits — the same read-at-use pattern as the §26.1
 * limits (#47). AGENTS L86: limits come from configuration, with origin
 * comments.</p>
 */
public final class DeltaClientConfig {

    /**
     * Per-frame ghost mesh vertex cap (§26.2 {@code preview.max_vertices};
     * §5.2 "hard caps from configuration"). Default 262144 vertices =
     * 65536 quads (4 vertices per quad); exceeding it degrades the
     * geometry or falls back to outline (#106).
     */
    public static final ModConfigSpec.IntValue MAX_VERTICES;

    /**
     * Per-JOB ghost mesh build time cap in milliseconds (§5.2's "mesh
     * build time" bound). Builds run on the worker thread — render frames
     * only poll and draw cached meshes — so the cap measures one job's
     * whole build; over it the job degrades. The worker MEASURES actual
     * build time against it (AGENTS L78: measure, do not guess).
     */
    public static final ModConfigSpec.IntValue MAX_BUILD_TIME_MS;

    /**
     * Client memory budget in MiB for cached ghost meshes (§5.4 "charge
     * against the client memory budget and free aggressively"). Default
     * 32; a job over budget is dropped to outline + counts.
     */
    public static final ModConfigSpec.IntValue MEMORY_BUDGET_MB;

    /**
     * Preview quality ceiling (§26.2 {@code preview.quality}: "Full,
     * simplified or outline only"). 0 = FULL (unit quads per visible
     * face), 1 = SIMPLIFIED (greedy-merged quads), 2 = OUTLINE only (no
     * mesh — outline + count readout). Default 0. Maps to the client
     * module's DegradationLevel (#106); automatic degradation never goes
     * above this ceiling.
     */
    public static final ModConfigSpec.IntValue QUALITY;

    /**
     * Ghost tint as ARGB (§26.2 {@code preview.tint}; §5.4 v1 single
     * color tint plus alpha). Default 0x6638B6FF — the outline hue at
     * ~40% alpha, distinguishable from the outline by alpha. Read at use
     * (AGENTS L86). This configurable ARGB is the alternative-palette half
     * of the AGENTS L192 accessibility rule; the patterned (non-color)
     * half is {@link #PATTERN_MODE} (#117 item 3, #142).
     */
    public static final ModConfigSpec.IntValue GHOST_TINT;

    /**
     * Change (replace) ghost tint as ARGB (§26.2 {@code
     * preview.tint_change}; #151): default 0x66F5A623 — amber, distinct
     * from {@link #GHOST_TINT} in hue AND luminance, so fill and replace
     * previews stay separable under color-vision deficiency even before
     * the pattern mode (AGENTS L192; #142). Read at use (AGENTS L86).
     */
    public static final ModConfigSpec.IntValue GHOST_TINT_CHANGE;

    /**
     * Ghost cue mode (§26.2 {@code preview.pattern_mode}; AGENTS L192
     * accessibility, #117 item 3, #142): 0 = color — the single {@link
     * #GHOST_TINT} tint, the §5.4 v1 rendering and the default (the
     * nightly preview baselines stay byte-identical); 1 = pattern
     * (non-color): every ghost face draws as a 0.5-block checkerboard of
     * two luminance tones of the tint, so the ghost stays distinguishable
     * from the outline under color-vision deficiency. Read at use (AGENTS
     * L86); pattern cells count toward {@link #MAX_VERTICES}.
     */
    public static final ModConfigSpec.IntValue PATTERN_MODE;

    /**
     * Large-edit confirmation threshold in blocks (§31.2 tier M: edits
     * above ~1,000,000 blocks confirm before they run, §31.14 dialog) —
     * compared against the TOTAL volume across every selection box.
     * Default 1,000,000: "thresholds are configuration, not code"
     * (§31.2). Read at use (AGENTS L86), never cached across edits.
     */
    public static final ModConfigSpec.IntValue CONFIRM_THRESHOLD_BLOCKS;

    /** The spec {@link DeltaMod} registers; produces {@code delta-client.toml}. */
    public static final ModConfigSpec SPEC;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        builder.push("preview");
        MAX_VERTICES = builder
                .comment("Per-frame ghost mesh vertex cap (§5.2); 4 vertices per quad.")
                .defineInRange("max_vertices", 262144, 4096, 4 * 1024 * 1024);
        MAX_BUILD_TIME_MS = builder
                .comment("Ghost mesh build time cap in ms per job (§5.2); the worker measures against it.")
                .defineInRange("max_build_time_ms", 4, 1, 50);
        MEMORY_BUDGET_MB = builder
                .comment("Client memory budget in MiB for cached ghost meshes (§5.4); freed aggressively.")
                .defineInRange("memory_budget_mb", 32, 1, 1024);
        QUALITY = builder
                .comment("Preview quality ceiling: 0=full, 1=simplified (greedy-merged), 2=outline only (§26.2).")
                .defineInRange("quality", 0, 0, 2);
        GHOST_TINT = builder
                .comment("Ghost tint ARGB (§26.2 preview.tint); default 0x6638B6FF — outline hue at ~40% alpha.")
                .defineInRange("tint", 0x6638B6FF, Integer.MIN_VALUE, Integer.MAX_VALUE);
        GHOST_TINT_CHANGE = builder
                .comment("Replace/change ghost tint ARGB (§26.2 preview.tint_change); default 0x66F5A623 — amber, hue- and luminance-distinct from the fill tint (AGENTS L192).")
                .defineInRange("tint_change", 0x66F5A623, Integer.MIN_VALUE, Integer.MAX_VALUE);
        PATTERN_MODE = builder
                .comment("Ghost cue mode (§26.2 preview.pattern_mode, AGENTS L192): 0=color tint, 1=non-color checkerboard pattern.")
                .defineInRange("pattern_mode", 0, 0, 1);
        builder.pop();
        builder.push("editor");
        CONFIRM_THRESHOLD_BLOCKS = builder
                .comment("Blocks above which an edit asks to confirm (§31.2 tier M, §31.14 dialog); compared against the total selection volume.")
                .defineInRange("confirm_threshold_blocks", 1_000_000, 1, Integer.MAX_VALUE);
        builder.pop();
        SPEC = builder.build();
    }

    private DeltaClientConfig() {}
}
