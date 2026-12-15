package com.aomarai.delta;

import com.aomarai.delta.core.BlockPolicy;
import com.aomarai.delta.core.LimitDefaults;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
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
     * Per-player clipboard byte cap (§26.1 {@code limits.clipboard_bytes_per_player};
     * §21.14 backpressure: per-player AND global caps, checked BEFORE storing).
     * Default 32 MiB — the history cap's magnitude; §21.14's scale estimate
     * (a 1M-block patch ≈ 0.5 MB) leaves ~64 full-scale captures per player.
     * {@code ClipboardStore} reads it at every put (#47 pattern), so edits take
     * effect without a restart.
     */
    public static final ModConfigSpec.IntValue CLIPBOARD_BYTES_PER_PLAYER;

    /**
     * Server-wide clipboard byte cap (§21.14 global cap). Per-player
     * clipboards are aggregated server-side (§19.5); the global cap bounds
     * total resident clipboard memory the same way {@code limits.max_active_jobs}
     * bounds the job queue. Default 256 MiB.
     */
    public static final ModConfigSpec.IntValue CLIPBOARD_BYTES_GLOBAL;

    /**
     * Upload chunk payload bytes (§20.5 {@code limits.upload_chunk_bytes},
     * #136). Default 4096, bounded 256..4096: the client streams the
     * artifact in chunks "below the smallest safe payload limit" — the C2S
     * wire cap is 8192 bytes and every chunk must round-trip inside it even
     * after varint framing overhead. {@code ClipboardTransfers} reads it at
     * use time (#47 pattern); the server rejects any chunk above the cap.
     */
    public static final ModConfigSpec.IntValue UPLOAD_CHUNK_BYTES;

    /**
     * Per-upload artifact byte cap, compressed (§20.6 step 2, #136).
     * Default 8 MiB, bounded 64 KiB..MAX_VALUE: the design doc sizes a
     * client artifact at "a few MB compressed" (:1851-1852). The begin
     * request declares the total length against this cap before the server
     * allocates the transfer buffer.
     */
    public static final ModConfigSpec.IntValue UPLOAD_ARTIFACT_BYTES;

    /**
     * Per-upload decompressed byte cap (#136). Default 64 MiB, bounded
     * 64 KiB..MAX_VALUE: larger than the compressed cap (:1852 "larger
     * decompressed cap") because gzip ratios are hostile-controlled; the
     * decompressor byte-counts and aborts over the cap (compression bomb
     * guard, §20.7 hostile-input limits :1787-1790).
     */
    public static final ModConfigSpec.IntValue UPLOAD_DECOMPRESSED_BYTES;

    /**
     * Server-wide in-flight upload byte cap (§20.6 step 6, #136). Default
     * 64 MiB, bounded 1..MAX_VALUE: "tens of MB" (:1853-1854) bounding the
     * sum of all concurrently buffering uploads, the same way
     * {@code limits.max_active_jobs} bounds the job queue.
     */
    public static final ModConfigSpec.IntValue UPLOAD_INFLIGHT_BYTES_GLOBAL;

    /**
     * Concurrent upload slots per player (§20.6 step 2, #136). Default 1,
     * bounded 1..64: "one at a time by default" (:1768) — a second begin
     * while the player's slot is busy is rejected E_BUSY.
     */
    public static final ModConfigSpec.IntValue UPLOAD_SLOTS_PER_PLAYER;

    /**
     * Upload idle timeout in milliseconds (§20.6 step 5, #136). Default
     * 60000, bounded 1000..3600000: "timeouts apply to every step"
     * (:1775) — a transfer with no chunk inside the window is aborted and
     * its buffer freed with a typed E_TIMEOUT rejection.
     */
    public static final ModConfigSpec.IntValue UPLOAD_IDLE_TIMEOUT_MS;

    /**
     * Block-entity count cap per schematic upload or saved blueprint
     * (#137). Default 4096, bounded 1..65536: §20.7 :1787-1790 bounds
     * "entity counts and string lengths" for hostile input — the v2
     * trailer's entry count is bounds-checked before allocation, and the
     * same caps guard uploads, saved blueprints and adapter imports
     * (:1789-1790: "limits on decompressed size … palette size, nesting
     * depth, entity counts and string lengths").
     */
    public static final ModConfigSpec.IntValue SCHEMATIC_MAX_BLOCK_ENTITIES;

    /**
     * Total block-entity blob bytes per schematic upload or saved
     * blueprint (#137). Default 1 MiB, bounded 4 KiB..64 MiB: §20.7
     * :1787-1790 — blob bytes are counted per entry and in total while
     * decoding. A captured {@code saveWithFullMetadata} blob typically
     * runs hundreds of bytes (§4.5 contents), so 1 MiB covers thousands
     * of entities with room to spare.
     */
    public static final ModConfigSpec.IntValue SCHEMATIC_MAX_BLOB_BYTES;

    /**
     * Scheduler per-tick edit budget in milliseconds (§26.1
     * {@code scheduler.base_budget_ms}, #68). Default 10, bounded 1..25:
     * §21.10 puts the adaptive clamp at "about 1 ms / about half a tick"
     * and half of a 50 ms tick is 25 ms. {@code OpScheduler} reads it at
     * use time (per tick), like the admission limits — no restart needed.
     */
    public static final ModConfigSpec.IntValue BASE_BUDGET_MS;

    /**
     * Block policy lists (§33.9, §26.1 {@code blocks.*}): allow/deny
     * rules by block id, tag or mod namespace, read at <em>use time</em>
     * (per op) so file edits change enforcement without a restart
     * (#47 pattern). Entry grammar: {@code namespace:path} (id),
     * {@code #namespace:path} (tag), {@code namespace:} (namespace),
     * each optionally scoped {@code @group:} to a permission group
     * (§33.9). Defaults deny the conservative §33.3 technical +
     * command-style seeds from {@link BlockPolicy#DEFAULT_DENY_IDS}
     * (origin: that list — AGENTS L86); removing a seed or adding an
     * allow rule re-enables a block.
     */
    public static final ModConfigSpec.ConfigValue<List<? extends String>> DENY_IDS;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> DENY_TAGS;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> DENY_NAMESPACES;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> ALLOW_IDS;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> ALLOW_TAGS;
    public static final ModConfigSpec.ConfigValue<List<? extends String>> ALLOW_NAMESPACES;

    /**
     * Classification overrides (§23.2, §33.3): {@code <selector>=<CLASS>}
     * entries — e.g. {@code delta:relic=unsafe} or
     * {@code @delta.admin:#mymod:tags/ore=conditionally_safe} — feeding
     * the core vocabulary (SAFE / CONDITIONALLY_SAFE / UNSAFE /
     * TECHNICAL). Classification never changes enforcement; consumers
     * (placement modes #126, UI §33.3) interpret it.
     */
    public static final ModConfigSpec.ConfigValue<List<? extends String>> POLICY_OVERRIDES;

    /**
     * Global placement mode (§26.1 {@code blocks.placement_mode}, #126,
     * §33.8): {@code raw | smart | strict_events}. Per-block overrides
     * ({@code <selector>=MODE:<name>} entries in {@code policy_overrides})
     * win over this default. An unknown value warns and falls back to
     * raw at use time (§26.1 warn-and-clamp). Read at use time (per op,
     * #47 pattern) — the mode never enters op identity (§50), so flipping
     * it changes no op hash.
     */
    public static final ModConfigSpec.ConfigValue<String> PLACEMENT_MODE;

    /**
     * Unsafe-block placement policy (§26.1 {@code blocks.unsafe_policy},
     * #126, §33.8/§9.1): {@code block} (default — typed rejection with
     * the affected ids listed, §22.6) or {@code raw} (place raw + one
     * visible warning, §22.7). Unknown values warn and fall back to
     * block (fail-closed — §33.8 "blocked by default"). Read at use time.
     */
    public static final ModConfigSpec.ConfigValue<String> UNSAFE_POLICY;

    /**
     * Fluid placement rule (§26.1 {@code blocks.allow_fluids}, #126,
     * §33.8): pure fluid blocks are not offered for placement unless
     * the server policy allows. Default false. Waterlogged states are
     * not fluids ({@code getFluidState} empty) — unaffected. Read at
     * use time.
     */
    public static final ModConfigSpec.ConfigValue<Boolean> ALLOW_FLUIDS;

    /**
     * Operator level id at or above which a player gets every editor tool
     * without an explicit {@code editor.tool.*} node (§26.1
     * {@code permissions.operator_level}, §19.4 operator-level default).
     * Ids are {@code PermissionLevel.id()} — 0=ALL, 1=MODERATORS,
     * 2=GAMEMASTERS, 3=ADMINS, 4=OWNERS (javap-verified against 1.21.11).
     * Default 1 = Moderate (§26.1). Read at use time (#47 pattern).
     */
    public static final ModConfigSpec.IntValue OPERATOR_LEVEL;

    /**
     * Whether mutations require creative mode (§26.1
     * {@code permissions.require_creative}): creative players and holders
     * of {@code delta:editor.survival} pass; survival, adventure and
     * spectator (survival-equivalent, §19.4 gamemode matrix) need the
     * node while this is true. Default true. Read at use time (#47
     * pattern).
     */
    public static final ModConfigSpec.BooleanValue REQUIRE_CREATIVE;

    /**
     * Admin level id at or above which a player implicitly holds the
     * admin-family grants {@code delta:editor.bypass.limits},
     * {@code delta:editor.bypass.regions} and
     * {@code delta:editor.history.others} without the explicit node
     * (§19.4 node table: "Admins" default). §19.4 extension — §26.1's
     * list names no admin-level knob (PR decision note). Default 4 =
     * OWNERS. Read at use time (#47 pattern).
     */
    public static final ModConfigSpec.IntValue ADMIN_LEVEL;

    /**
     * Whether the built-in spawn-protection adapter is enabled (#145,
     * §19.8 :1572-1573: vanilla spawn protection is "honored through the
     * region permission check unless the player holds
     * editor.bypass.regions"). Default false: until an admin enables it,
     * region admission keeps its ALLOW_ALL semantics (#145 scope — no
     * silent behavior change). The radius follows the server's own
     * spawn-protection setting (L86 origin:
     * {@code DedicatedServer.spawnProtectionRadius()}, mirroring the
     * {@code spawn-protection} server property). Read at use time (#47
     * pattern).
     */
    public static final ModConfigSpec.BooleanValue PROTECTION_SPAWN_ENABLED;

    /**
     * Audit-file rotation threshold in bytes (§25.3 :2561-2585: "dedicated
     * log file with rotation and optional retention limits"; #146).
     * Default 8 MiB — origin: the same magnitude as the upload artifact
     * cap (a structured record line is a few hundred bytes, so 8 MiB is
     * tens of thousands of records between rotations). Read at use time
     * (#47 pattern).
     */
    public static final ModConfigSpec.IntValue AUDIT_MAX_FILE_BYTES;

    /**
     * Audit retention: files kept including the current one (§25.3
     * "optional retention limits"; #146). Default 5 — origin: 5 × the
     * 8 MiB default rotation size bounds the audit footprint at ~40 MiB
     * without a time-based policy (§25.4 "store only identifiers needed";
     * no telemetry). 1 disables retention (the overflowed file is
     * dropped). Read at use time.
     */
    public static final ModConfigSpec.IntValue AUDIT_MAX_FILES;

    /**
     * In-memory records kept for the admin audit query (§25.3
     * "queryable by an admin command"; #146). Default 512 — origin: the
     * §19.5 query row shows recent records; older ones remain in the
     * rotated files. Bounds the query ring's memory (each record is one
     * structured line). Read at use time.
     */
    public static final ModConfigSpec.IntValue AUDIT_QUERY_WINDOW;

    /**
     * Config-level entry validation (§26.1: config is validated on load) —
     * non-blank strings; entry grammar is parsed by core's BlockPolicy,
     * whose malformed entries the engine warns-and-skips per op.
     */
    private static final Predicate<Object> POLICY_ENTRY =
            o -> o instanceof String s && !s.isBlank();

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
        // Clipboard caps (§21.14): backpressure BEFORE storing — a copy that
        // does not fit keeps the actor's previous clipboard instead of
        // evicting it silently. Defaults per the declarations' origins.
        CLIPBOARD_BYTES_PER_PLAYER = builder
                .comment("Per-player clipboard byte cap; an oversized copy is rejected with a typed error (§21.14 backpressure).")
                .defineInRange("clipboard_bytes_per_player", 32 * 1024 * 1024, 1, Integer.MAX_VALUE);
        CLIPBOARD_BYTES_GLOBAL = builder
                .comment("Server-wide clipboard byte cap across all actors (§21.14); an oversized copy keeps the previous clipboard.")
                .defineInRange("clipboard_bytes_global", 256 * 1024 * 1024, 1, Integer.MAX_VALUE);
        UPLOAD_CHUNK_BYTES = builder
                .comment("Upload chunk payload bytes; below the smallest safe payload limit (§20.5, #136).")
                .defineInRange("upload_chunk_bytes", 4096, 256, 4096);
        UPLOAD_ARTIFACT_BYTES = builder
                .comment("Per-upload artifact cap, compressed (§20.6 step 2, #136).")
                .defineInRange("upload_artifact_bytes", 8 * 1024 * 1024, 64 * 1024, Integer.MAX_VALUE);
        UPLOAD_DECOMPRESSED_BYTES = builder
                .comment("Per-upload decompressed cap; guards compression bombs (§20.7, #136).")
                .defineInRange("upload_decompressed_bytes", 64 * 1024 * 1024, 64 * 1024,
                        Integer.MAX_VALUE);
        UPLOAD_INFLIGHT_BYTES_GLOBAL = builder
                .comment("Server-wide in-flight upload byte cap (§20.6 step 6, #136).")
                .defineInRange("upload_inflight_bytes_global", 64 * 1024 * 1024, 1,
                        Integer.MAX_VALUE);
        UPLOAD_SLOTS_PER_PLAYER = builder
                .comment("Concurrent upload slots per player; one at a time by default (§20.6 step 2, #136).")
                .defineInRange("upload_slots_per_player", 1, 1, 64);
        UPLOAD_IDLE_TIMEOUT_MS = builder
                .comment("Upload idle timeout in milliseconds; applies to every step (§20.6 step 5, #136).")
                .defineInRange("upload_idle_timeout_ms", 60000, 1000, 3600000);
        // Schematic hostile limits (§20.7 :1787-1790, #137): shared by the
        // upload transfer, saved blueprints and the schematic adapters.
        SCHEMATIC_MAX_BLOCK_ENTITIES = builder
                .comment("Block-entity count cap per schematic upload or saved blueprint (§20.7 hostile limits, #137).")
                .defineInRange("schematic_max_block_entities", 4096, 1, 65536);
        SCHEMATIC_MAX_BLOB_BYTES = builder
                .comment("Total block-entity blob bytes per schematic upload or saved blueprint (§20.7 hostile limits, #137).")
                .defineInRange("schematic_max_blob_bytes", 1024 * 1024, 4096, 64 * 1024 * 1024);
        builder.pop();
        builder.push("scheduler");
        BASE_BUDGET_MS = builder
                .comment("Per-tick edit budget in milliseconds shared by all active jobs (§21.10).")
                .defineInRange("base_budget_ms", 10, 1, 25);
        builder.pop();
        builder.push("blocks");
        DENY_IDS = builder
                .comment("Denied block ids (§33.9). Default: the §33.3 technical + command-style seeds.")
                .defineListAllowEmpty("deny_ids", new ArrayList<>(BlockPolicy.DEFAULT_DENY_IDS),
                        POLICY_ENTRY);
        DENY_TAGS = builder
                .comment("Denied block tags in '#namespace:path' form (e.g. #minecraft:logs).")
                .defineListAllowEmpty("deny_tags", new ArrayList<String>(), POLICY_ENTRY);
        DENY_NAMESPACES = builder
                .comment("Denied mod namespaces (e.g. somemod:).")
                .defineListAllowEmpty("deny_namespaces", new ArrayList<String>(), POLICY_ENTRY);
        ALLOW_IDS = builder
                .comment("Allowed block ids. A group-scoped allow is the exception channel over "
                        + "general denies (§33.9); full-equality ties fail closed (deny wins).")
                .defineListAllowEmpty("allow_ids", new ArrayList<String>(), POLICY_ENTRY);
        ALLOW_TAGS = builder
                .comment("Allowed block tags in '#namespace:path' form.")
                .defineListAllowEmpty("allow_tags", new ArrayList<String>(), POLICY_ENTRY);
        ALLOW_NAMESPACES = builder
                .comment("Allowed mod namespaces.")
                .defineListAllowEmpty("allow_namespaces", new ArrayList<String>(), POLICY_ENTRY);
        POLICY_OVERRIDES = builder
                .comment("Classification overrides (§23.2): <selector>=<SAFE|CONDITIONALLY_SAFE|UNSAFE|TECHNICAL>, "
                        + "optionally @group:-scoped. Placement-mode overrides (#126, §33.8): "
                        + "<selector>=MODE:<raw|smart|strict_events>. Classification metadata only — never enforcement.")
                .defineListAllowEmpty("policy_overrides", new ArrayList<String>(), POLICY_ENTRY);
        PLACEMENT_MODE = builder
                .comment("Global placement mode (§33.8): raw | smart | strict_events. Per-block MODE "
                        + "overrides in policy_overrides win; unknown values fall back to raw with a warning.")
                .define("placement_mode", "raw");
        UNSAFE_POLICY = builder
                .comment("Unsafe-block policy (§33.8, §9.1): block (default — typed rejection) or "
                        + "raw (place raw with a visible warning). Unknown values fall back to block.")
                .define("unsafe_policy", "block");
        ALLOW_FLUIDS = builder
                .comment("Allow placing pure fluid blocks (§33.8). Waterlogged blocks are unaffected.")
                .define("allow_fluids", false);
        builder.pop();
        // Permission settings (§19.4, §26.1, #144): resolved at use time —
        // every gate reads these per request, so file edits change
        // enforcement without a restart (#47 pattern).
        builder.push("permissions");
        OPERATOR_LEVEL = builder
                .comment("Operator level id (0=ALL 1=MODERATORS 2=GAMEMASTERS 3=ADMINS 4=OWNERS) at "
                        + "or above which players get every editor tool without an explicit node. "
                        + "§26.1 default: 1 (Moderate).")
                .defineInRange("operator_level", 1, 0, 4);
        REQUIRE_CREATIVE = builder
                .comment("Mutations require creative mode unless the player holds delta:editor.survival "
                        + "(§26.1); adventure and spectator are survival-equivalent (§19.4).")
                .define("require_creative", true);
        ADMIN_LEVEL = builder
                .comment("Admin level id for the implicit admin-family grants (bypass limits/regions, "
                        + "history of others) — §19.4 node-table default Admins. §19.4 extension: not in "
                        + "§26.1's list (PR decision note). Default: 4 (OWNERS).")
                .defineInRange("admin_level", 4, 0, 4);
        builder.pop();
        // Protection adapters (§19.8, #145): enablement is read at use
        // time — the composed provider consults the gate per request
        // (#47 pattern). Default off: behavior is identical to the
        // pre-#145 ALLOW_ALL default until an admin enables it.
        builder.push("protection");
        PROTECTION_SPAWN_ENABLED = builder
                .comment("Enable the built-in spawn-protection adapter (§19.8: vanilla spawn "
                        + "protection is honored through the region permission check unless the "
                        + "player holds delta:editor.bypass.regions). The radius follows the "
                        + "server's spawn-protection setting. Off = nothing protected (default).")
                .define("spawn_enabled", false);
        builder.pop();
        // Audit log (§25.3, #146): dedicated rotating file under the
        // server's logs directory, retention by file count, and an
        // in-memory ring bounding the admin query output.
        builder.push("audit");
        AUDIT_MAX_FILE_BYTES = builder
                .comment("Rotate the audit file once it exceeds this many bytes (§25.3 rotation).")
                .defineInRange("max_file_bytes", 8 * 1024 * 1024, 4096, Integer.MAX_VALUE);
        AUDIT_MAX_FILES = builder
                .comment("Audit files kept including the current one (§25.3 retention limit); "
                        + "1 disables retention (the overflowed file is dropped).")
                .defineInRange("max_files", 5, 1, 64);
        AUDIT_QUERY_WINDOW = builder
                .comment("In-memory records kept for the admin audit query (§25.3 "
                        + "queryability); older records remain in the rotated files.")
                .defineInRange("query_window", 512, 1, 100000);
        builder.pop();
        SPEC = builder.build();
    }

    private DeltaConfig() {}
}
