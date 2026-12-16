package com.aomarai.delta.server.dev;

import com.aomarai.delta.BlockStateResolver;
import com.aomarai.delta.DeltaConfig;
import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.SyntheticContainerBlockEntity;
import com.aomarai.delta.SyntheticContextBlock;
import com.aomarai.delta.SyntheticRegistry;
import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import com.aomarai.delta.core.FillOperation;
import com.aomarai.delta.core.FillParameters;
import com.aomarai.delta.core.Patch;
import com.aomarai.delta.core.ReplaceOperation;
import com.aomarai.delta.core.ReplaceParameters;
import com.aomarai.delta.core.SectionDelta;
import com.aomarai.delta.core.Selection;
import com.aomarai.delta.network.C2SClipboardBegin;
import com.aomarai.delta.network.C2SClipboardChunk;
import com.aomarai.delta.network.C2SClipboardEnd;
import com.aomarai.delta.network.C2SOpRequest;
import com.aomarai.delta.network.ClipboardUploadStatus;
import com.aomarai.delta.network.DeltaProtocol;
import com.aomarai.delta.network.S2CClipboardStatus;
import com.aomarai.delta.network.S2COpAccepted;
import com.aomarai.delta.network.S2COpCompleted;
import com.aomarai.delta.network.S2COpRejected;
import com.aomarai.delta.server.ClipboardArtifact;
import com.aomarai.delta.server.ClipboardTransfers;
import com.aomarai.delta.server.DeltaClaims;
import com.aomarai.delta.server.OpJob;
import com.aomarai.delta.server.OpPipeline;
import com.aomarai.delta.server.OpScheduler;
import com.aomarai.delta.server.PolicySubject;
import com.aomarai.delta.server.ProtectionProvider;
import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.netty.buffer.Unpooled;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.zip.CRC32;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.permissions.Permission;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RailBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraft.world.level.block.state.properties.StairsShape;
import net.minecraft.world.level.storage.LevelData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

/**
 * Headless end-to-end proof for the M2 milestone exit criterion (§12: a
 * /fill-style edit works end to end in a dev world, under test) and the
 * §28.5 definition of done ("works on a dedicated server with a non-op
 * player correctly refused and an op correctly permitted"). One run of the
 * headless dev server ({@code DELTA_DEV_E2E=1 ./gradlew :adapter:runServer})
 * proves all four §17.5 requirements:
 *
 * <ol>
 *   <li>the operation is sent through the real command path — the brigadier
 *   dispatcher, not the pipeline directly (§19.5);</li>
 *   <li>the world state matches the expected patch — every position inside
 *   the box reads back as the target, and a one-cell collar around the box
 *   proves nothing bled out;</li>
 *   <li>the completion notification arrives — the {@link CapturingSource}
 *   records what the command source sent: the accepted and completed keys
 *   for the operator fill;</li>
 *   <li>a non-operator is refused while an operator is permitted — the
 *   operator leg runs from a console-shaped source (the trusted operator
 *   channel, §19.5); the refusal leg dispatches the same command from a
 *   source whose entity is an offline-fabricated {@link ServerPlayer} with a
 *   fresh {@link GameProfile}, so {@code playerFacts} resolves the default
 *   non-op permission set and the {@code editor.use} gate refuses with
 *   {@code E_NOT_PERMITTED} — message and hint keys captured, and the
 *   refused box compared against a pre-dispatch snapshot (full state, not
 *   just "no gold").</li>
 * </ol>
 *
 * <p>The M3 exit criterion (§12: "Undo restores exact state in tests,
 * including block entities") extends the same run with the undo round trip
 * (#62, §17.5: "send an operation, wait for apply, verify the world, undo,
 * verify again"). A fabricated player holds the §19.4 editor nodes through
 * a permission set — the node path, not op-list injection — and fills an
 * undo box containing a chest with items. The bare {@code /edit undo}
 * (default-count semantics) must restore the box exactly and the chest NBT
 * serialized byte-for-byte; a diverged position then refuses with the typed
 * {@code E_CONFLICT} and its hint — the refusal itself verified
 * world-neutral before the repair could mask it — while the history stays
 * intact, the repaired retry succeeds, and the consumed history refuses
 * the empty probe with its own key. Collar (bleed) checks re-run after
 * every undo.
 *
 * <p>The M4 chunk-loading leg (#69, §21.13) dispatches last: a fill into a
 * box whose chunk column the harness never preloads and that sits beyond
 * the natural load distance, so the job must park on the async ticket
 * load, resume when the column reaches FULL, and complete. A park that
 * never resumes fails the job with the typed {@code E_UNLOADED} after the
 * timeout instead of completing — the leg proves the whole path.
 *
 * <p>Every dispatch is serialized — at most one job in flight at any time —
 * so the proof holds under any valid job-capacity configuration (the
 * single-job {@code max_active_jobs=1} case included): each phase waits
 * for the scheduler to drain before dispatching the next job.
 *
 * <p>The M6 placement-mode legs (#126, §33.8) run last: smart
 * materialization per block class (fence/wall waterlogging from fixture
 * fluid, rail shape from the simulated facing, stairs half from the
 * clicked-face rule, synthetic north-driven context), the raw control
 * proving byte-identical patch hashes across a mode flip (§50 op
 * identity), strict events proving one {@link BlockEvent.NeighborNotifyEvent}
 * per write, the unsafe classification in both stances (typed rejection
 * vs raw + visible warning), and the fluid rule in both directions.
 *
 * <p>The M7 clipboard legs (#135, §19.5/§20.7/§21.6) run last: an
 * in-world copy/paste round trip (box B equals box A exactly, the source
 * untouched), cut = save-then-remove proven by cutting box A and pasting
 * the stored clipboard back into it, the orientation rewrite (a
 * north-facing stairs pasted at k=1 lands facing west), the
 * unimplemented-modded warning for the synthetic cell (state unchanged,
 * the warning names the block), and typed enforcement through the
 * clipboard: a default-denied seed copies (copy mutates no world) but
 * its paste is refused {@code E_UNSUPPORTED_BLOCK} with message+hint,
 * the destination untouched.
 *
 * <p>The #145 protection legs (§19.8) run last: the built-in spawn adapter
 * enabled at runtime and the respawn data relocated so a radius-16 square
 * covers box C — a non-bypass player's fill is refused {@code E_PROTECTED}
 * with message+hint and leaves box C untouched, the regions-bypass node
 * carries the same fill through to gold, and every mutated setting is
 * restored the moment both dispatches are in.
 *
 * <p>The #147 claim-mod leg (§12 M8 exit: "integration tests with at least
 * one claim mod") runs last: the fake claim mod — a deterministic
 * {@code ProtectionProvider} over one box at NEGATIVE coordinates,
 * registered like a real claim mod would be — refuses a level-0
 * player's fill with {@code E_PROTECTED} (message+hint, box untouched,
 * rejection audited with the typed code), the regions-bypass node
 * carries the same fill through to gold with the §25.3 "Bypass used:
 * regions" flag on the accepted record, the admin rows query the
 * scenario, and the §25.4 purge removes the player's history and audit
 * entries.
 *
 * <p>The fabricated player is offline-safe by construction: the 4-argument
 * {@code ServerPlayer} ctor initialises the game-mode field, and
 * {@code permissions()} reads {@code server.getProfilePermissions(nameAndId)}
 * — an unknown profile is not an operator and resolves to the ALL-level set
 * with no editor nodes. No connection, no player-list membership, no client.
 *
 * <p>Fixture policy (§17.5: "small, version-controlled, or generated by a
 * script"): the version-controlled fixture is this harness's constants —
 * box coordinates, target block and expected keys. The world itself is
 * freshly generated per run, and the proof is seed-independent: the target
 * ({@code minecraft:gold_block}) never generates naturally, and the refused
 * leg must leave its box untouched.
 *
 * <p>Property-gated dev scaffolding (system property {@code delta.dev.e2e}
 * or env {@code DELTA_DEV_E2E}; registered by {@link DevHarnesses});
 * default off, zero production impact. NOT production code. Termination
 * follows {@link FillApplyHarness}'s documented pattern: {@code Runtime.halt}
 * without shutdown hooks (stopServer() hangs the dev server; System.exit
 * deadlocks NeoForge shutdown hooks holding port 25565 and
 * world/session.lock). World persistence is irrelevant for a proof run.
 *
 * <p>CI: the {@code server-e2e} job in {@code .github/workflows/pr-checks.yml}
 * runs this harness on every PR (AGENTS.md §Testing: the dedicated-server
 * side test runs on every PR).
 */
public final class EndToEndHarness {

    private static final Logger LOGGER = DeltaMod.LOGGER;

    /** Operator box, inclusive: 8×8×8 = 512 positions, chunk column (2, 2). */
    private static final int OP_MIN_X = 40;
    private static final int OP_MIN_Y = -59;
    private static final int OP_MIN_Z = 40;
    private static final int OP_MAX_X = 47;
    private static final int OP_MAX_Y = -52;
    private static final int OP_MAX_Z = 47;

    /** Refused leg's box (chunk column (3, 3)): must remain untouched. */
    private static final int NO_MIN_X = 56;
    private static final int NO_MIN_Y = -59;
    private static final int NO_MIN_Z = 56;
    private static final int NO_MAX_X = 63;
    private static final int NO_MAX_Y = -52;
    private static final int NO_MAX_Z = 63;

    /** Undo round-trip box, inclusive: 8×8×8 = 512 positions, chunk column (4, 4). */
    private static final int UNDO_MIN_X = 72;
    private static final int UNDO_MIN_Y = -59;
    private static final int UNDO_MIN_Z = 72;
    private static final int UNDO_MAX_X = 79;
    private static final int UNDO_MAX_Y = -52;
    private static final int UNDO_MAX_Z = 79;

    /**
     * Park-leg box (#69, §21.13), inclusive: 8×8×8 = 512 positions, chunk
     * column (14, 14). The column is deliberately NOT preloaded by run()
     * and sits at 224 blocks from the origin — beyond the default 10-chunk
     * view distance (160 blocks) — so the job cannot find the column FULL
     * and must arrive via the ticket path.
     */
    private static final int PARK_MIN_X = 224;
    private static final int PARK_MIN_Y = -59;
    private static final int PARK_MIN_Z = 224;
    private static final int PARK_MAX_X = 231;
    private static final int PARK_MAX_Y = -52;
    private static final int PARK_MAX_Z = 231;

    /** Chunk column of the park box, derived from the origin (#69). */
    private static final int PARK_CHUNK_X = PARK_MIN_X >> 4;
    private static final int PARK_CHUNK_Z = PARK_MIN_Z >> 4;

    /** Chest fixture inside the undo box: the BE byte-fidelity proof (§12). */
    private static final BlockPos CHEST_POS = new BlockPos(75, -59, 75);

    /** Sign fixture inside the undo box: text-NBT fidelity (#124, §12 M6). */
    private static final BlockPos SIGN_POS = new BlockPos(73, -59, 73);

    /** Synthetic-entity fixture inside the undo box: custom-data fidelity (#124). */
    private static final BlockPos SYNTH_POS = new BlockPos(77, -59, 77);

    /** Scratch position for the §33.11 probes — outside every proof box. */
    private static final BlockPos PROBE_POS = new BlockPos(70, -59, 70);

    // ——— #126 placement-mode leg area (§33.8): one-cell fixtures on the
    // y=-59 layer in chunk column (5, 5), far from every proof box. ———

    /** Smart leg: fence cell — waterlogged fixture proves the hook context. */
    private static final BlockPos FENCE_POS = new BlockPos(88, -59, 88);

    /** Smart leg: rail cell — shape from the simulated facing (NORTH). */
    private static final BlockPos RAIL_POS = new BlockPos(89, -59, 88);

    /** Smart leg: stairs cell — stone floor below fixes clickFace=DOWN. */
    private static final BlockPos STAIRS_POS = new BlockPos(90, -59, 88);

    /** Smart leg: wall cell — waterlogged fixture proves the hook context. */
    private static final BlockPos WALL_POS = new BlockPos(91, -59, 88);

    /** Smart leg: two-cell synthetic box along z — north-driven context. */
    private static final BlockPos SYNTH_A_POS = new BlockPos(92, -59, 88);
    private static final BlockPos SYNTH_B_POS = new BlockPos(92, -59, 89);

    /** SYNTH_A's north neighbor: cleared to AIR (the active=false leg). */
    private static final BlockPos SYNTH_A_NORTH = new BlockPos(92, -59, 87);

    /** Strict-events leg: single gold cell — one write, one event. */
    private static final BlockPos STRICT_POS = new BlockPos(94, -59, 94);

    /** Unsafe leg: single synthetic cell — block stance, then raw+warning. */
    private static final BlockPos UNSAFE_POS = new BlockPos(93, -59, 94);

    /** Fluid leg: single water cell — denial, then allow. */
    private static final BlockPos FLUID_POS = new BlockPos(95, -59, 94);

    /** Chunk column of the mode area (preloaded by the mode-leg start). */
    private static final int MODE_CHUNK_X = FENCE_POS.getX() >> 4;
    private static final int MODE_CHUNK_Z = FENCE_POS.getZ() >> 4;

    // ——— #135 clipboard leg area (§19.5): box A (copy source) in chunk
    // column (7, 7); destination B, stairs C, synthetic D and policy E in
    // (10, 10). All on the y=-59 layer, far from every proof box above. ———

    /** Clipboard box A: 4×4×4 = 64 gold cells, inclusive min corner. */
    private static final BlockPos CLIP_MIN = new BlockPos(112, -59, 112);
    /** Box A/B extent: +3 on every axis (4×4×4 = 64 cells). */
    private static final int CLIP_SPAN = 3;
    /** Paste destination box B (the identity paste of box A). */
    private static final BlockPos PASTE_MIN = new BlockPos(160, -59, 160);
    /** Orientation box C: a single north-facing oak stairs. */
    private static final BlockPos STAIRS_ORIGIN = new BlockPos(168, -59, 168);
    /** Synthetic box D: a single delta:synthetic_context cell. */
    private static final BlockPos SYNTH_ORIGIN = new BlockPos(170, -59, 170);
    /** Policy box E: a single default-denied command_block. */
    private static final BlockPos POLICY_ORIGIN = new BlockPos(174, -59, 174);
    /** Policy paste destination: air, refused before any world write. */
    private static final BlockPos POLICY_DEST = new BlockPos(176, -59, 176);
    /** Upload artifact box (#136): synthetic 2×2×2 dirt — no other leg touches it. */
    private static final BlockPos UPLOAD_ORIGIN = new BlockPos(200, -59, 200);
    /** Upload paste-back destination: a fresh column, ticketed by the leg. */
    private static final BlockPos UPLOAD_DEST = new BlockPos(208, -59, 208);
    private static final int UPLOAD_DEST_CHUNK_X = UPLOAD_DEST.getX() >> 4;
    private static final int UPLOAD_DEST_CHUNK_Z = UPLOAD_DEST.getZ() >> 4;
    /** Wire chunk size for the upload leg: small and multi-chunk, far under the config cap. */
    private static final int UPLOAD_CHUNK_BYTES = 64;
    /** Transfer ids of the upload leg — disjoint from every other harness id space. */
    private static final long UPLOAD_TID = 900_001L;

    // ——— #137 blueprint leg area (§20.7): box A (copy source), the decoy
    // cell, and the paste destination all sit in chunk column (15, 15) on
    // the y=-59 layer, past every earlier leg's area. ———

    /** Blueprint box A: 2×2×2 — one synthetic container + seven dirt cells. */
    private static final BlockPos BP_ORIGIN = new BlockPos(240, -59, 240);
    /** Blueprint paste destination: fresh 2×2×2 cells, ticketed by the leg. */
    private static final BlockPos BP_DEST = new BlockPos(248, -59, 248);
    /** Decoy cell: copied after the save, so the load must restore from disk. */
    private static final BlockPos BP_DECOY = new BlockPos(252, -59, 252);
    private static final int BP_CHUNK_X = BP_ORIGIN.getX() >> 4;
    private static final int BP_CHUNK_Z = BP_ORIGIN.getZ() >> 4;
    /** Charge 7 ≠ the default 0: the payload proves the blob rode the disk. */
    private static final int BP_CHARGE = 7;
    private static final String BP_LABEL = "delta-e2e-bp";

    // ——— #144 tool-gate leg area (§19.4): boxes A and B sit in chunk
    // column (16, 16) on the y=-59 layer, past every earlier leg's area
    // (the blueprint leg ends at 252). Box A is the tool-denied/tool-
    // granted fill target; box B is the volume-cap control + bypass fill. ———

    /** Tool-leg box A: 8×8×8 — the denial leg leaves it untouched, the
     * granted leg fills it. */
    private static final BlockPos TOOL_A_MIN = new BlockPos(256, -59, 256);
    /** Tool-leg box B: 8×8×8 — the cap control refuses it, the bypass fills it. */
    private static final BlockPos TOOL_B_MIN = new BlockPos(264, -59, 256);
    /** Box span on every axis (8×8×8 = 512 cells, like the op/park boxes). */
    private static final int TOOL_SPAN = 7;
    private static final int TOOL_CHUNK_X = TOOL_A_MIN.getX() >> 4;
    private static final int TOOL_CHUNK_Z = TOOL_A_MIN.getZ() >> 4;
    /** #145 protection-leg box C: 8×8×8, chunk column (17, 16) — the spawn-square
     * deny target (refused, stays fresh) and the regions-bypass fill target. */
    private static final BlockPos TOOL_C_MIN = new BlockPos(272, -59, 256);
    private static final int TOOL_CHUNK2_X = TOOL_C_MIN.getX() >> 4;
    private static final int TOOL_CHUNK2_Z = TOOL_C_MIN.getZ() >> 4;
    /** The respawn position the protection leg relocates to: the radius-16
     * square around it (x 244..276) covers boxes A and C. */
    private static final BlockPos PROTECTION_RESPAWN = new BlockPos(260, -59, 260);
    /** The radius the leg sets explicitly — deterministic across runs and
     * CI runners (never reads the server.properties default). */
    private static final int PROTECTION_RADIUS = 16;
    /** The runtime cap the bypass leg lowers {@code max_selection_blocks}
     * to: box B (512 cells) overflows it, so only the bypass node passes. */
    private static final int BYPASS_TEST_CAP = 100;
    /** Chunk columns of the clipboard leg area (preloaded by phase 16). */
    private static final int CLIP_CHUNK_X = CLIP_MIN.getX() >> 4;
    private static final int CLIP_CHUNK_Z = CLIP_MIN.getZ() >> 4;
    private static final int CLIP_CHUNK2_X = PASTE_MIN.getX() >> 4;
    private static final int CLIP_CHUNK2_Z = PASTE_MIN.getZ() >> 4;

    /** Position diverged for the §8.3 E_CONFLICT leg, inside the undo box. */
    private static final BlockPos DIVERGE_POS = new BlockPos(75, -55, 75);

    private static final int EXPECTED_OP_BLOCKS = 512;

    /** Park-leg box size (#69): 8×8×8. */
    private static final int EXPECTED_PARK_BLOCKS = 512;

    /** Tick budget to wait for a job phase to finish before verifying. */
    private static final int WAIT_TIMEOUT_TICKS = 200;

    /** Terminal phase: log the final line, then halt. */
    private static final int HALT_PHASE = 40;

    /** Commands under proof (§19.5): vanilla /fill syntax through the dispatcher. */
    private static final String OP_FILL_COMMAND =
            "edit fill 40 -59 40 47 -52 47 minecraft:gold_block";
    private static final String NON_OP_FILL_COMMAND =
            "edit fill 56 -59 56 63 -52 63 minecraft:gold_block";
    private static final String UNDO_FILL_COMMAND =
            "edit fill 72 -59 72 79 -52 79 minecraft:gold_block";
    /** The park-leg fill (#69): a column no earlier leg touches. */
    private static final String PARK_FILL_COMMAND =
            "edit fill 224 -59 224 231 -52 231 minecraft:gold_block";

    /** The bare undo: default-count semantics through the real command tree. */
    private static final String UNDO_BARE_COMMAND = "edit undo";
    private static final String UNDO_ONE_COMMAND = "edit undo 1";
    /**
     * The policy-denial fill (#125): a 1×1×1 box at the probe position
     * targeting a default-denied technical block (§33.3 seed).
     */
    private static final String POLICY_DENY_COMMAND =
            "edit fill 70 -59 70 70 -59 70 minecraft:command_block";

    /**
     * Placement-mode legs (#126, §33.8): one-cell command-path fills per
     * block class. The fence leg additionally runs through the pipeline
     * DIRECTLY (payload capture) for the patch-hash identity proof: a mode
     * flip changes no op hash (§50 op identity).
     */
    private static final String SMART_FENCE_COMMAND =
            "edit fill 88 -59 88 88 -59 88 minecraft:oak_fence";
    private static final String SMART_RAIL_COMMAND =
            "edit fill 89 -59 88 89 -59 88 minecraft:rail";
    private static final String SMART_STAIRS_COMMAND =
            "edit fill 90 -59 88 90 -59 88 minecraft:oak_stairs";
    private static final String SMART_WALL_COMMAND =
            "edit fill 91 -59 88 91 -59 88 minecraft:cobblestone_wall";
    private static final String SMART_SYNTH_COMMAND =
            "edit fill 92 -59 88 92 -59 89 delta:synthetic_context";
    private static final String STRICT_COMMAND =
            "edit fill 94 -59 94 94 -59 94 minecraft:gold_block";
    private static final String UNSAFE_COMMAND =
            "edit fill 93 -59 94 93 -59 94 delta:synthetic_context";
    private static final String FLUID_COMMAND =
            "edit fill 95 -59 94 95 -59 94 minecraft:water";

    /** Clipboard commands under proof (#135, §19.5): copy / paste / cut. */
    private static final String COPY_A_COMMAND = "edit copy 112 -59 112 115 -56 115";
    private static final String PASTE_B_COMMAND = "edit paste 160 -59 160";
    private static final String CUT_A_COMMAND = "edit cut 112 -59 112 115 -56 115";
    /** The bare paste: no destination = the recorded origin (cut's proof). */
    private static final String PASTE_BACK_COMMAND = "edit paste";
    private static final String COPY_C_COMMAND = "edit copy 168 -59 168 168 -59 168";
    /** Destination form: {@code paste <x> <y> <z> rotate <k>}. */
    private static final String PASTE_C_ROTATED = "edit paste 168 -59 168 rotate 1";
    private static final String COPY_D_COMMAND = "edit copy 170 -59 170 170 -59 170";
    /** In-place form: {@code paste rotate <k>} — no destination at all. */
    private static final String PASTE_D_ROTATED = "edit paste rotate 1";
    private static final String COPY_E_COMMAND = "edit copy 174 -59 174 174 -59 174";
    private static final String PASTE_E_COMMAND = "edit paste 176 -59 176";
    /** The upload paste-back (#136): the uploaded artifact at a fresh destination. */
    private static final String UPLOAD_PASTE_COMMAND = "edit paste 208 -59 208";

    /**
     * Blueprint persistence commands under proof (#137, §20.7): copy box
     * A, save under {@code bp-e2e}, copy the decoy (replacing the
     * in-memory clipboard), load (restoring from disk), paste at the
     * destination.
     */
    private static final String BP_COPY_A_COMMAND = "edit copy 240 -59 240 241 -58 241";
    private static final String BP_SAVE_COMMAND = "edit save bp-e2e";
    private static final String BP_COPY_DECOY_COMMAND = "edit copy 252 -59 252 252 -59 252";
    private static final String BP_LOAD_COMMAND = "edit load bp-e2e";
    private static final String BP_PASTE_COMMAND = "edit paste 248 -59 248";

    /**
     * #144 tool-gate commands (§19.4): the denied and granted players
     * fill box A; the cap control and the bypass player fill box B.
     */
    private static final String TOOL_DENY_FILL_COMMAND =
            "edit fill 256 -59 256 263 -52 263 minecraft:gold_block";
    private static final String TOOL_GRANT_FILL_COMMAND =
            "edit fill 256 -59 256 263 -52 263 minecraft:gold_block";
    private static final String TOOL_CAP_COMMAND =
            "edit fill 264 -59 256 271 -52 263 minecraft:gold_block";
    private static final String TOOL_BYPASS_COMMAND =
            "edit fill 264 -59 256 271 -52 263 minecraft:gold_block";

    /**
     * #145 protection commands (§19.8): the deny and bypass fills both
     * target box C — the deny is refused before it can write (box C stays
     * fresh), the regions-bypass player fills it gold.
     */
    private static final String PROTECTION_DENY_COMMAND =
            "edit fill 272 -59 256 279 -52 263 minecraft:gold_block";
    private static final String PROTECTION_BYPASS_COMMAND =
            "edit fill 272 -59 256 279 -52 263 minecraft:gold_block";

    /**
     * Per-block MODE overrides for the smart legs (#126): the id-form
     * override grammar proven end-to-end; the global mode stays raw.
     */
    private static final List<String> SMART_MODE_OVERRIDES = List.of(
            "minecraft:oak_fence=MODE:smart",
            "minecraft:rail=MODE:smart",
            "minecraft:oak_stairs=MODE:smart",
            "minecraft:cobblestone_wall=MODE:smart",
            "delta:synthetic_context=MODE:smart");

    /** The unsafe classification override for the unsafe leg. */
    private static final List<String> UNSAFE_OVERRIDES =
            List.of("delta:synthetic_context=UNSAFE");

    /** Stable offline identity for the fabricated non-op player. */
    private static final UUID NON_OP_UUID =
            UUID.nameUUIDFromBytes("delta-e2e-nonop".getBytes(StandardCharsets.UTF_8));

    /** Stable offline identity for the fabricated node-holding player. */
    private static final UUID UNDO_UUID =
            UUID.nameUUIDFromBytes("delta-e2e-undo".getBytes(StandardCharsets.UTF_8));

    /** Stable offline identities for the #144 tool-gate leg players. */
    private static final UUID TOOL_DENY_UUID =
            UUID.nameUUIDFromBytes("delta-e2e-tool-deny".getBytes(StandardCharsets.UTF_8));
    private static final UUID TOOL_GRANT_UUID =
            UUID.nameUUIDFromBytes("delta-e2e-tool-grant".getBytes(StandardCharsets.UTF_8));
    private static final UUID TOOL_CAP_UUID =
            UUID.nameUUIDFromBytes("delta-e2e-tool-cap".getBytes(StandardCharsets.UTF_8));
    private static final UUID TOOL_BYPASS_UUID =
            UUID.nameUUIDFromBytes("delta-e2e-tool-bypass".getBytes(StandardCharsets.UTF_8));

    /** Stable offline identities for the #145 protection-leg players. */
    private static final UUID PROTECTION_DENY_UUID =
            UUID.nameUUIDFromBytes("delta-e2e-protection-deny".getBytes(StandardCharsets.UTF_8));
    private static final UUID PROTECTION_BYPASS_UUID =
            UUID.nameUUIDFromBytes("delta-e2e-protection-bypass".getBytes(StandardCharsets.UTF_8));

    /** Expected notification keys (§22.7): keys, never translated text. */
    private static final String ACCEPTED_KEY = "delta.command.fill.accepted";
    private static final String COMPLETED_KEY = "delta.command.fill.completed";
    private static final String REFUSED_KEY = "delta.op_rejected.e_not_permitted";
    private static final String REFUSAL_HINT_KEY = "delta.op_hint.e_not_permitted";
    private static final String UNDO_STARTING_KEY = "delta.command.undo.starting";
    private static final String UNDO_ACCEPTED_KEY = "delta.command.undo.accepted";
    private static final String UNDO_COMPLETED_KEY = "delta.command.undo.completed";
    private static final String UNDO_EMPTY_KEY = "delta.command.undo.empty";
    private static final String CONFLICT_KEY = "delta.op_rejected.e_conflict";
    private static final String CONFLICT_HINT_KEY = "delta.op_hint.e_conflict";
    private static final String DENIED_KEY = "delta.op_rejected.e_unsupported_block";
    private static final String DENIED_HINT_KEY = "delta.op_hint.e_unsupported_block";
    /** The unsafe-raw warning key (#126, §22.7) — single source DeltaMessages. */
    private static final String UNSAFE_WARNING_KEY = "delta.op_warning.unsafe_blocks";
    /** The orientation-unsupported warning key (#135, §22.7) — single source. */
    private static final String ORIENTATION_WARNING_KEY =
            "delta.op_warning.orientation_unsupported";
    /** Clipboard leg lifecycle keys (#135): copy confirmation, paste, cut. */
    private static final String COPY_DONE_KEY = "delta.command.copy.done";
    private static final String PASTE_ACCEPTED_KEY = "delta.command.paste.accepted";
    private static final String PASTE_COMPLETED_KEY = "delta.command.paste.completed";
    private static final String CUT_ACCEPTED_KEY = "delta.command.cut.accepted";
    private static final String CUT_COMPLETED_KEY = "delta.command.cut.completed";
    /** Blueprint persistence keys (#137, §22.7). */
    private static final String SAVE_DONE_KEY = "delta.command.save.done";
    private static final String LOAD_DONE_KEY = "delta.command.load.done";
    /** Volume-cap control keys (#144, §22.7). */
    private static final String TOO_LARGE_KEY = "delta.op_rejected.e_too_large";
    private static final String TOO_LARGE_HINT_KEY = "delta.op_hint.e_too_large";

    /** Region-protection keys (#145, §22.6 E_PROTECTED, §22.7). */
    private static final String PROTECTED_KEY = "delta.op_rejected.e_protected";
    private static final String PROTECTED_HINT_KEY = "delta.op_hint.e_protected";

    /** #146 admin leg: the fabricated players, target box D and row keys. */
    private static final UUID ADMIN_TARGET_UUID =
            UUID.nameUUIDFromBytes("delta-e2e-admin-target".getBytes(StandardCharsets.UTF_8));
    private static final UUID ADMIN_NODE_UUID =
            UUID.nameUUIDFromBytes("delta-e2e-admin-node".getBytes(StandardCharsets.UTF_8));
    private static final UUID ADMIN_DENY_UUID =
            UUID.nameUUIDFromBytes("delta-e2e-admin-deny".getBytes(StandardCharsets.UTF_8));
    /** Box D: 4×4×4 fresh cells in the (17, 16) column the prior legs ticketed. */
    private static final BlockPos ADMIN_TARGET_MIN = new BlockPos(280, -59, 256);
    private static final int ADMIN_SPAN = 3;
    private static final String ADMIN_TARGET_FILL_COMMAND =
            "edit fill 280 -59 256 283 -56 259 minecraft:gold_block";
    private static final String ADMIN_QUEUE_EMPTY_KEY = "delta.command.admin.queue.empty";
    private static final String ADMIN_METRICS_THROUGHPUT_KEY =
            "delta.command.admin.metrics.throughput";
    private static final String ADMIN_AUDIT_ENTRY_KEY = "delta.command.admin.audit.entry";
    private static final String ADMIN_HISTORY_ENTRY_KEY = "delta.command.admin.history.entry";
    private static final String ADMIN_HISTORY_EMPTY_KEY = "delta.command.admin.history.empty";

    /** #147 claim-mod leg: the fabricated players and the claimed box. */
    private static final UUID CLAIM_DENY_UUID =
            UUID.nameUUIDFromBytes("delta-e2e-claim-deny".getBytes(StandardCharsets.UTF_8));
    private static final UUID CLAIM_BYPASS_UUID =
            UUID.nameUUIDFromBytes("delta-e2e-claim-bypass".getBytes(StandardCharsets.UTF_8));
    /**
     * The fake claim mod's protected box: 4×4×4 at NEGATIVE coordinates —
     * signed overlap geometry through the full admission pipeline (the
     * unit lane covers boundary/straddle discipline). Single chunk
     * column (-3, -3), same ticket discipline as every prior leg.
     */
    private static final BlockPos CLAIM_MIN = new BlockPos(-48, -59, -48);
    private static final int CLAIM_SPAN = 3;
    private static final int CLAIM_CHUNK_X = -3;
    private static final int CLAIM_CHUNK_Z = -3;
    private static final String CLAIM_FILL_COMMAND =
            "edit fill -48 -59 -48 -45 -56 -45 minecraft:gold_block";

    /** #150 replace leg: the fabricated operator and the swap box. */
    private static final UUID REPLACE_UUID =
            UUID.nameUUIDFromBytes("delta-e2e-replace".getBytes(StandardCharsets.UTF_8));
    /**
     * 8×8×8 box inside chunk (5,5) — single chunk column, same ticket
     * discipline as every prior leg. The setup fill covers it with stone;
     * the replace swaps all 512 cells to gold; undo restores them.
     */
    private static final int REPLACE_MIN_X = 88;
    private static final int REPLACE_MIN_Y = -59;
    private static final int REPLACE_MIN_Z = 88;
    private static final int REPLACE_MAX_X = 95;
    private static final int REPLACE_MAX_Y = -52;
    private static final int REPLACE_MAX_Z = 95;
    private static final int REPLACE_CHUNK_X = 5;
    private static final int REPLACE_CHUNK_Z = 5;
    private static final int REPLACE_CELLS = 512;
    /**
     * Never-loaded far column (#150): plan-time mask evaluation rejects
     * the whole op with the typed E_UNLOADED synchronously — no job is
     * ever submitted, so no drain applies.
     */
    private static final BlockPos REPLACE_FAR_MIN = new BlockPos(100_000, -59, 100_000);

    /**
     * #152 UI4 leg boxes (phases 36-39), each 8×8×8 = 512 positions in
     * its own freshly-ticked chunk column at the run's usual Y depth:
     * estimate (6, 6), pause (7, 7), cancel (8, 8) — no earlier leg
     * touches them.
     */
    private static final int UI4_MIN_Y = -59;
    private static final int UI4_MAX_Y = -52;
    private static final int EST_MIN_X = 104;
    private static final int EST_MIN_Z = 104;
    private static final int EST_MAX_X = 111;
    private static final int EST_MAX_Z = 111;
    private static final int EST_CHUNK_X = EST_MIN_X >> 4;
    private static final int EST_CHUNK_Z = EST_MIN_Z >> 4;
    private static final int PAUSE_MIN_X = 120;
    private static final int PAUSE_MIN_Z = 120;
    private static final int PAUSE_MAX_X = 127;
    private static final int PAUSE_MAX_Z = 127;
    private static final int PAUSE_CHUNK_X = PAUSE_MIN_X >> 4;
    private static final int PAUSE_CHUNK_Z = PAUSE_MIN_Z >> 4;
    private static final int CANCEL_MIN_X = 136;
    private static final int CANCEL_MIN_Z = 136;
    private static final int CANCEL_MAX_X = 143;
    private static final int CANCEL_MAX_Z = 143;
    private static final int CANCEL_CHUNK_X = CANCEL_MIN_X >> 4;
    private static final int CANCEL_CHUNK_Z = CANCEL_MIN_Z >> 4;
    private static final int UI4_CELLS = 512;
    /** The job-control commands (#152 UI4): no argument = newest active job. */
    private static final String CANCEL_COMMAND = "edit cancel";
    private static final String PAUSE_COMMAND = "edit pause";
    private static final String RESUME_COMMAND = "edit resume";
    private static final String CANCEL_REQUESTED_KEY = "delta.command.cancel.requested";
    private static final String PAUSE_REQUESTED_KEY = "delta.command.pause.requested";
    private static final String RESUME_REQUESTED_KEY = "delta.command.resume.requested";

    /**
     * The §19.4 editor nodes the fabricated undo player holds. {@link
     * Permission.Atom} is a record — structural equals, so the atoms
     * playerFacts mints per call match these.
     */
    private static final Permission EDITOR_USE_ATOM = Permission.Atom.create(
            Identifier.fromNamespaceAndPath(DeltaMod.MODID, "editor.use"));
    private static final Permission EDITOR_SURVIVAL_ATOM = Permission.Atom.create(
            Identifier.fromNamespaceAndPath(DeltaMod.MODID, "editor.survival"));
    private static final Permission EDITOR_HISTORY_UNDO_ATOM = Permission.Atom.create(
            Identifier.fromNamespaceAndPath(DeltaMod.MODID, "editor.history.undo"));
    private static final Permission EDITOR_TOOL_FILL_ATOM = Permission.Atom.create(
            Identifier.fromNamespaceAndPath(DeltaMod.MODID, "editor.tool.fill"));
    private static final Permission EDITOR_TOOL_REPLACE_ATOM = Permission.Atom.create(
            Identifier.fromNamespaceAndPath(DeltaMod.MODID, "editor.tool.replace"));
    private static final Permission EDITOR_TOOL_COPY_ATOM = Permission.Atom.create(
            Identifier.fromNamespaceAndPath(DeltaMod.MODID, "editor.tool.copy"));
    private static final Permission EDITOR_TOOL_CUT_ATOM = Permission.Atom.create(
            Identifier.fromNamespaceAndPath(DeltaMod.MODID, "editor.tool.cut"));
    private static final Permission EDITOR_TOOL_PASTE_ATOM = Permission.Atom.create(
            Identifier.fromNamespaceAndPath(DeltaMod.MODID, "editor.tool.paste"));
    private static final Permission EDITOR_BYPASS_LIMITS_ATOM = Permission.Atom.create(
            Identifier.fromNamespaceAndPath(DeltaMod.MODID, "editor.bypass.limits"));
    private static final Permission EDITOR_BYPASS_REGIONS_ATOM = Permission.Atom.create(
            Identifier.fromNamespaceAndPath(DeltaMod.MODID, "editor.bypass.regions"));
    /** #146 history row: the editor.history.others node (EditorNodes.HISTORY_OTHERS). */
    private static final Permission EDITOR_HISTORY_OTHERS_ATOM = Permission.Atom.create(
            Identifier.fromNamespaceAndPath(DeltaMod.MODID, "editor.history.others"));

    /**
     * The base §19.4 nodes (#62): use, survival, history.undo — the set
     * every node-path player holds. The tool atoms are separate: #144's
     * per-tool gate reads them, so a base-only player is refused mutations.
     */
    private static final PermissionSet BASE_NODE_PERMISSIONS = new PermissionSet() {
        @Override
        public boolean hasPermission(Permission permission) {
            return permission.equals(EDITOR_USE_ATOM)
                    || permission.equals(EDITOR_SURVIVAL_ATOM)
                    || permission.equals(EDITOR_HISTORY_UNDO_ATOM);
        }
    };

    /**
     * The full node family: base nodes + every tool atom (#144). Node-path
     * permissions, deliberately NOT a {@link LevelBasedPermissionSet}, so
     * playerFacts falls back to the everyone-level id (0) and the editor
     * nodes govern — the §19.4 permission path rather than op-list
     * injection. Static so the {@link NodePlayer} override is safe even if
     * super-construction reads {@code permissions()} before any instance
     * field is set.
     */
    private static final PermissionSet NODE_PERMISSIONS = new PermissionSet() {
        @Override
        public boolean hasPermission(Permission permission) {
            return BASE_NODE_PERMISSIONS.hasPermission(permission)
                    || permission.equals(EDITOR_TOOL_FILL_ATOM)
                    || permission.equals(EDITOR_TOOL_REPLACE_ATOM)
                    || permission.equals(EDITOR_TOOL_COPY_ATOM)
                    || permission.equals(EDITOR_TOOL_CUT_ATOM)
                    || permission.equals(EDITOR_TOOL_PASTE_ATOM);
        }
    };

    /**
     * #144 bypass leg: base nodes + tool.fill + the limits-bypass node.
     * No op level (the fabricated player is level 0), so the only route
     * past the volume cap is the node grant itself.
     */
    private static final PermissionSet BYPASS_PERMISSIONS = new PermissionSet() {
        @Override
        public boolean hasPermission(Permission permission) {
            return BASE_NODE_PERMISSIONS.hasPermission(permission)
                    || permission.equals(EDITOR_TOOL_FILL_ATOM)
                    || permission.equals(EDITOR_BYPASS_LIMITS_ATOM);
        }
    };

    /**
     * #145 protection leg: base nodes + tool.fill + the regions-bypass
     * node. No op level (the fabricated player is level 0), so the only
     * route past the spawn square is the node grant itself.
     */
    private static final PermissionSet PROTECTION_BYPASS_PERMISSIONS = new PermissionSet() {
        @Override
        public boolean hasPermission(Permission permission) {
            return BASE_NODE_PERMISSIONS.hasPermission(permission)
                    || permission.equals(EDITOR_TOOL_FILL_ATOM)
                    || permission.equals(EDITOR_BYPASS_REGIONS_ATOM);
        }
    };

    /**
     * #146 admin history row: base nodes + the history.others node. No
     * op level (the fabricated player is level 0), so the node grant
     * alone carries the inspect row — the §19.4 node path.
     */
    private static final PermissionSet ADMIN_HISTORY_PERMISSIONS = new PermissionSet() {
        @Override
        public boolean hasPermission(Permission permission) {
            return BASE_NODE_PERMISSIONS.hasPermission(permission)
                    || permission.equals(EDITOR_HISTORY_OTHERS_ATOM);
        }
    };

    private MinecraftServer server;
    private ServerLevel level;
    /**
     * 0 setup + op-fill dispatch, 1–35 await drain + verify + next
     * dispatch, 36 halt. Serialized: at most one job in flight at any time.
     */
    private int phase;
    private int waitTicks;
    private int opFillRc;
    private int nonOpFillRc;
    private int undoFillRc;
    private int fill2Rc;
    private int bareUndoRc;
    private int conflictUndoRc;
    private int retryUndoRc;
    private int emptyUndoRc;
    private int parkFillRc;
    private int opMismatches;
    private int undoMismatches;
    private BlockPos opFirstMismatch;
    private BlockPos undoFirstMismatch;
    private int refusedApplied;
    private int bleed;
    private int undoBleed;
    private boolean chestNbtMatch;
    /** All representative entities round-tripped byte-for-byte (#124). */
    private boolean beRoundTripMatch;
    private int beRoundsMatched;
    private int beRoundsTotal;
    private BlockPos firstBeMismatch;
    private boolean accepted;
    private boolean completed;
    private boolean refused;
    private boolean hinted;
    private boolean undoFillKeys;
    private boolean undoStarting;
    private boolean undoAccepted;
    private boolean undoCompleted;
    private boolean conflictMessage;
    private boolean conflictHint;
    private boolean refusalNeutral;
    private boolean emptyKey;
    private boolean parkAccepted;
    private boolean parkCompleted;
    private int parkGold;
    private boolean policyDenyMessage;
    private boolean policyDenyHint;
    /** Clipboard leg proof fields (#135): appended to the OK line. */
    private boolean clipboardMatch;
    private boolean cutOk;
    private boolean orientMatch;
    private boolean synthWarn;
    private boolean policyClipboardRejected;
    private boolean uploadStored;
    private boolean uploadPasteOk;
    private int uploadHostile;
    /** Blueprint leg proof fields (#137): appended to the OK line. */
    private boolean blueprintSaved;
    private boolean blueprintLoaded;
    private boolean blueprintPasteOk;
    private boolean blueprintBeMatch;
    /** #144 tool-gate leg proof fields: appended to the OK line. */
    private int toolDenyRc;
    private boolean toolDenyUntouched;
    private boolean toolDenyMessage;
    private boolean toolDenyHint;
    private int toolGrantRc;
    private boolean toolGrantOk;
    private int toolCapRc;
    private boolean toolCapMessage;
    private boolean toolCapHint;
    private int bypassFillRc;
    private boolean bypassOk;
    /** #145 protection-leg proof fields: appended to the OK line. */
    private boolean spawnDenyUntouched;
    private boolean spawnDenyMessage;
    private boolean spawnDenyHint;
    private boolean spawnBypassOk;
    /** #146 admin-leg proof fields: comma-joined into the OK line's admin token. */
    private boolean adminQueueOk;
    private boolean adminMetricsOk;
    private boolean adminAuditOk;
    private boolean adminReloadOk;
    private boolean adminHistoryOk;
    private boolean adminUndoSubmitted;
    private boolean adminUndoOk;
    private boolean adminPurgeOk;
    private boolean adminNodeOk;
    private boolean adminDenyOk;
    private boolean adminFileOk;
    /** #147 claim-mod leg proof pieces. */
    private boolean claimDenyOk;
    private boolean claimAuditOk;
    private boolean claimBypassOk;
    private boolean claimFlagOk;
    private boolean claimRowsOk;
    private boolean claimHistoryOk;
    private boolean claimPurgeOk;
    private boolean claimFileOk;
    /** #150 replace-leg proof pieces. */
    private boolean replaceSwapOk;
    private boolean replaceUndoOk;
    private boolean replaceUnloadedOk;
    private boolean replaceMissingOk;
    /** Replace-leg operator, undo source, and captured channel replies. */
    private ServerPlayer replacePlayer;
    private CapturingSource replaceUndoSource;
    private final List<CustomPacketPayload> replaceReplies = new ArrayList<>();
    private final List<String> replaceWarnings = new ArrayList<>();
    private long nextReplaceRequestId = 2_000_000L;
    /** #152 UI4 leg state (phases 36-39). */
    private long nextUi4RequestId = 3_000_000L;
    private CapturingSource pauseSource;
    private CapturingSource resumeSource;
    private CapturingSource cancelSource;
    private final List<CustomPacketPayload> pauseReplies = new ArrayList<>();
    private final List<CustomPacketPayload> cancelReplies = new ArrayList<>();
    private int pauseWaitTicks;
    private boolean estimateOk;
    private boolean estimateRejectOk;
    private boolean pauseOk;
    private boolean pauseResumeOk;
    private boolean cancelOk;
    /** NeighborNotifyEvent count for the current leg (#126 strict-events proof). */
    private int neighborEvents;
    /** Patch hash of the smart fence fill — the mode-flip identity baseline. */
    private String smartFenceHash;
    /** Pre-dispatch state of the fluid cell (restored after the allow leg). */
    private BlockState fluidBefore;
    /** Payload replies of the direct pipeline dispatches (#126 hash leg). */
    private final List<CustomPacketPayload> modeReplies = new ArrayList<>();
    /** Visible warnings recorded by the direct dispatch sink (#126, §22.7). */
    private final List<String> modeWarnings = new ArrayList<>();
    private long nextModeRequestId = 1_000_000L;
    /** Command source of the current mode leg. */
    private CapturingSource modeSource;
    private CapturingSource opSource;
    private CapturingSource nonOpSource;
    private CapturingSource undoFillSource;
    private CapturingSource bareUndoSource;
    private CapturingSource fill2Source;
    private CapturingSource conflictSource;
    private CapturingSource retrySource;
    private CapturingSource emptySource;
    private CapturingSource parkSource;
    private CapturingSource clipSource;
    private CapturingSource blueprintSource;
    private CapturingSource toolDenySource;
    private CapturingSource toolGrantSource;
    private CapturingSource toolCapSource;
    private CapturingSource bypassSource;
    private ServerPlayer undoPlayer;
    /** Pre-dispatch world state of the refused leg's box, keyed by position. */
    private final Map<BlockPos, BlockState> refusedSnapshot = new HashMap<>();
    /** Pre-dispatch world state of the admin target's box D, keyed by position. */
    private final Map<BlockPos, BlockState> adminTargetSnapshot = new HashMap<>();
    /** Pre-dispatch state of the claimed box, keyed by position (#147). */
    private final Map<BlockPos, BlockState> claimSnapshot = new HashMap<>();
    /** Pre-fill world state of the undo box (fixtures included), keyed by position. */
    private final Map<BlockPos, BlockState> undoSnapshot = new HashMap<>();
    /**
     * Pre-fill full-metadata NBT of every representative block entity in
     * the undo box (#124, §12 M6): chest items, sign text and the
     * synthetic custom-data payload. All three must survive the fill →
     * undo cycle byte-for-byte (§33.11).
     */
    private final Map<BlockPos, CompoundTag> beSnapshots = new LinkedHashMap<>();
    /** Pre-dispatch state of box A, keyed by position (#144 denial leg). */
    private final Map<BlockPos, BlockState> toolDenySnapshot = new HashMap<>();
    /** Pre-dispatch state of box C, keyed by position (#145 deny leg). */
    private final Map<BlockPos, BlockState> protectionDenySnapshot = new HashMap<>();
    /** Pre-leg respawn data + spawn radius, restored when the leg ends (#145). */
    private LevelData.RespawnData protectionOldRespawn;
    private int protectionOldRadius;
    /** First failure detail; the halt phase logs the FAIL line. */
    private String failure;
    private boolean ok = true;

    @SubscribeEvent
    public void onServerStarting(ServerStartingEvent event) {
        server = event.getServer();
        level = server.overworld();
        // The fake claim mod (#147) registers like a real claim mod
        // would — at the mod-bus moment, before the first admission
        // request (the SPI expects constructor-time registration; the
        // registry maps are not concurrent). The harness stands in for
        // the mod here; production runs never register it.
        DeltaClaims.register(level.dimension().identifier(), new FakeClaimProvider());
        LOGGER.info("E2E harness active; level={}", level);
    }

    /**
     * NeighborNotifyEvent counter (#126 strict-events proof): the harness
     * instance is registered on the game bus (DevHarnesses), so the
     * strict-events writes arrive here — flags-0 writes (raw, smart, and
     * every fixture setBlock) never do.
     */
    @SubscribeEvent
    public void onNeighborNotify(BlockEvent.NeighborNotifyEvent event) {
        neighborEvents++;
    }

    @SubscribeEvent
    public void onTick(ServerTickEvent.Post event) {
        switch (phase) {
            case 0 -> {
                // A dispatch error fast-forwards to halt next tick — there
                // is no job to wait for.
                phase = run() ? 1 : HALT_PHASE;
            }
            case 1 -> {
                // Since #47 the fills apply as budgeted multi-tick jobs:
                // wait for the scheduler to drain before verifying. The
                // completed notification fires inside the job's final
                // advance, so a drained scheduler implies it was sent.
                if (!drained("op fill job")) return;
                phase = verifyOpLeg() ? 2 : HALT_PHASE;
            }
            case 2 -> {
                if (!drained("undo fill job")) return;
                phase = verifyFill1() ? 3 : HALT_PHASE;
            }
            case 3 -> {
                if (!drained("undo job")) return;
                phase = verifyUndoRestore("first") && verifyUndoKeys() && dispatchFill2()
                        ? 4 : HALT_PHASE;
            }
            case 4 -> {
                if (!drained("second fill job")) return;
                phase = verifySecondFill() && conflictLeg() ? 5 : HALT_PHASE;
            }
            case 5 -> {
                if (!drained("retry undo job")) return;
                verifyUndoRestore("retry");
                verifyRetryKeys();
                emptyProbe();
                unresolvableProbe();
                // #69 park-leg precondition: the column must be COLD at
                // dispatch — beyond the natural load distance and never
                // preloaded — so only the ticket path can make it FULL.
                // OpJob holds no synchronous load call at all, which
                // makes the completion below proof of park-and-resume.
                if (level.getChunkSource().getChunkNow(PARK_CHUNK_X, PARK_CHUNK_Z) != null) {
                    fail("park leg precondition: column (" + PARK_CHUNK_X + ", "
                            + PARK_CHUNK_Z + ") unexpectedly loaded before dispatch");
                    phase = HALT_PHASE;
                } else {
                    // #69: the park leg dispatches last — every earlier job
                    // has drained, so the fresh-column fill runs alone.
                    phase = dispatchParkFill() ? 6 : HALT_PHASE;
                }
            }
            case 6 -> {
                // The park leg (#69, §21.13): the fill targets a column the
                // harness never preloaded and that sits beyond the natural
                // load distance, so the job parks on the async ticket load
                // before it can apply. The drain wait doubles as the proof:
                // a park that never resumes fails the job with the typed
                // E_UNLOADED after the timeout instead of completing (the
                // wait budget is 10 s, above the 5 s park timeout).
                if (!drained("park fill job")) return;
                verifyParkLeg();
                verifyPolicyDenialLeg();
                // #126: the placement-mode legs run last — the mode chunk
                // column is requested here; phase 7 gates on it being
                // FULL, lays the fixtures and dispatches the first leg.
                phase = modeLegStart() ? 7 : HALT_PHASE;
            }
            case 7 -> {
                // The mode chunk column must be FULL before the fixtures
                // land: a direct setBlock has no ticket path, unlike the
                // pipeline's jobs. The spin reuses the shared wait budget.
                int next = modeLegGate();
                if (next >= 0) {
                    phase = next;
                }
            }
            case 8 -> {
                if (!drained("smart fence job")) return;
                phase = verifySmartFence() && dispatchSmartLeg(SMART_RAIL_COMMAND, "SmartRail")
                        ? 9 : HALT_PHASE;
            }
            case 9 -> {
                if (!drained("smart rail job")) return;
                phase = verifySmartRail()
                        && dispatchSmartLeg(SMART_STAIRS_COMMAND, "SmartStairs")
                        ? 10 : HALT_PHASE;
            }
            case 10 -> {
                if (!drained("smart stairs job")) return;
                phase = verifySmartStairs() && dispatchSmartLeg(SMART_WALL_COMMAND, "SmartWall")
                        ? 11 : HALT_PHASE;
            }
            case 11 -> {
                if (!drained("smart wall job")) return;
                phase = verifySmartWall()
                        && dispatchSmartLeg(SMART_SYNTH_COMMAND, "SmartSynth")
                        ? 12 : HALT_PHASE;
            }
            case 12 -> {
                if (!drained("smart synthetic job")) return;
                phase = verifySmartSynth() && startRawControl() ? 13 : HALT_PHASE;
            }
            case 13 -> {
                if (!drained("raw control job")) return;
                phase = verifyRawControl() && startStrictLeg() ? 14 : HALT_PHASE;
            }
            case 14 -> {
                if (!drained("strict events job")) return;
                phase = verifyStrictLeg() && unsafeBlockLeg() && unsafeRawLeg()
                        ? 15 : HALT_PHASE;
            }
            case 15 -> {
                if (!drained("unsafe raw job")) return;
                phase = verifyUnsafeRawLeg() && fluidDenyLeg() && fluidAllowLeg()
                        ? 16 : HALT_PHASE;
            }
            case 16 -> {
                if (!drained("fluid allow job")) return;
                verifyFluidLeg();
                phase = ok && startClipboardLegs() ? 17 : HALT_PHASE;
            }
            case 17 -> {
                if (!drained("clipboard paste job")) return;
                phase = verifyClipboardPasteAndStartCut() ? 18 : HALT_PHASE;
            }
            case 18 -> {
                if (!drained("cut removal job")) return;
                phase = verifyCutAndPasteBack() ? 19 : HALT_PHASE;
            }
            case 19 -> {
                if (!drained("clipboard paste-back job")) return;
                phase = verifyCutPersistedAndStartOrientation() ? 20 : HALT_PHASE;
            }
            case 20 -> {
                if (!drained("orientation paste job")) return;
                phase = verifyOrientationAndStartSynthetic() ? 21 : HALT_PHASE;
            }
            case 21 -> {
                if (!drained("synthetic paste job")) return;
                verifySyntheticAndPolicyLegs();
                phase = verifyUploadLeg() ? 22 : HALT_PHASE;
            }
            case 22 -> {
                if (!drained("upload paste-back job")) return;
                verifyUploadPasteBack();
                phase = ok && startBlueprintLeg() ? 23 : HALT_PHASE;
            }
            case 23 -> {
                if (!drained("blueprint copy job")) return;
                phase = verifyBlueprintCopyAndStartSave() ? 24 : HALT_PHASE;
            }
            case 24 -> {
                if (!drained("blueprint decoy copy job")) return;
                phase = verifyBlueprintLoadAndStartPaste() ? 25 : HALT_PHASE;
            }
            case 25 -> {
                if (!drained("blueprint paste job")) return;
                verifyBlueprintLeg();
                // #144: the tool-gate leg starts here — its denial is
                // synchronous (a refused fill submits no job), its grant
                // fill is what phase 26 drains.
                phase = ok && startToolLeg() ? 26 : HALT_PHASE;
            }
            case 26 -> {
                if (!drained("tool grant fill job")) return;
                phase = verifyToolGrantAndStartBypass() ? 27 : HALT_PHASE;
            }
            case 27 -> {
                if (!drained("bypass fill job")) return;
                // #145: the protection leg starts here — its deny is
                // synchronous (a refused fill submits no job), its
                // regions-bypass fill is what phase 28 drains.
                phase = verifyBypassLeg() && startProtectionLeg() ? 28 : HALT_PHASE;
            }
            case 28 -> {
                if (!drained("protection bypass fill job")) return;
                verifyProtectionLeg();
                // #146: the admin leg starts here — the target player's
                // fill is what phase 29 drains; everything after it is
                // synchronous except the undo submission (phase 30) and
                // the second target fill (phase 31).
                phase = ok && startAdminTargetLeg() ? 29 : HALT_PHASE;
            }
            case 29 -> {
                if (!drained("admin target fill job")) return;
                runAdminLegs();
                phase = 30;
            }
            case 30 -> {
                if (!drained("admin undo job")) return;
                verifyAdminUndoLeg();
                phase = ok && startAdminSecondFill() ? 31 : HALT_PHASE;
            }
            case 31 -> {
                if (!drained("admin target second fill job")) return;
                verifyAdminPurgeLeg();
                // #147: the claim-mod leg starts here — the deny is
                // synchronous (a refused fill submits no job), its
                // regions-bypass fill is what phase 32 drains; the flag,
                // rows, history and purge checks after it are synchronous.
                phase = ok && startClaimLeg() ? 32 : HALT_PHASE;
            }
            case 32 -> {
                if (!drained("claim bypass fill job")) return;
                verifyClaimLeg();
                // #150: the replace leg starts here.
                phase = ok && startReplaceLeg() ? 33 : HALT_PHASE;
            }
            case 33 -> {
                if (!drained("replace setup fill job")) return;
                verifyReplaceSetupFill();
                phase = ok && dispatchReplaceOp() ? 34 : HALT_PHASE;
            }
            case 34 -> {
                if (!drained("replace job")) return;
                verifyReplaceSwap();
                phase = ok && dispatchReplaceUndo() ? 35 : HALT_PHASE;
            }
            case 35 -> {
                if (!drained("replace undo job")) return;
                verifyReplaceUndoAndRejections();
                phase = 36;
            }
            case 36 -> {
                // #152 UI4: the estimate leg (synchronous — estimate
                // never submits a job) and the pause-leg start.
                phase = startEstimateLeg() && startPauseLeg() ? 37 : HALT_PHASE;
            }
            case 37 -> {
                // A paused job yields at the advance() loop top BEFORE
                // applying: five server ticks in, the box is pristine.
                if (++pauseWaitTicks < 5) {
                    return;
                }
                if (verifyPausedLeg() && dispatchResume()) {
                    phase = 38;
                } else {
                    phase = HALT_PHASE;
                }
            }
            case 38 -> {
                if (!drained("pause resume job")) return;
                verifyResumedLeg();
                phase = ok && startCancelLeg() ? 39 : HALT_PHASE;
            }
            case 39 -> {
                if (!drained("cancel job")) return;
                verifyCancelLeg();
                phase = HALT_PHASE;
            }
            default -> {
                // One extra tick so the run's log lines land and the tick
                // completes before halting (FillApplyHarness's documented
                // shutdown-deadlock rationale).
                if (ok) {
                    LOGGER.info("E2E OK opBlocks={} mismatches=0 refusedUntouched=true bleed=0 "
                                    + "opFillRc={} nonOpFillRc={} notifications=accepted,completed "
                                    + "refusal=message,hint undoFillRc={} undoRcs={},{},{},{} "
                                    + "chestNbt={} beRoundTrip={} conflict={},{} empty={} consumed=true "
                     + "undoKeys=starting,accepted,completed "
                     + "park={},{} parkGold={} policyDenied={},{} "
                     + "clipboard={} cut={} orient={} synth={} policy={} "
                     + "upload={} uploadPaste={} uploadHostile={} "
                     + "blueprint={} blueprintBe={} "
                     + "toolDeny={},{} toolGrant={} capControl={},{} bypass={} "
                     + "spawnDeny={},{} spawnBypass={} admin={} claim={} replace={} "
                     + "estimate={} cancel={} pause={} resume={}",
                            EXPECTED_OP_BLOCKS, opFillRc, nonOpFillRc, undoFillRc,
                            bareUndoRc, conflictUndoRc, retryUndoRc, emptyUndoRc,
                            chestNbtMatch ? "match" : "mismatch",
                            beRoundTripMatch ? "match" : "mismatch",
                            conflictMessage ? "message" : "missing",
                            conflictHint ? "hint" : "missing",
                            emptyKey ? "key" : "missing",
                            parkAccepted ? "accepted" : "missing",
                            parkCompleted ? "completed" : "missing",
                            parkGold,
                            policyDenyMessage ? "message" : "missing",
                            policyDenyHint ? "hint" : "missing",
                            clipboardMatch ? "match" : "mismatch",
                            cutOk ? "ok" : "missing",
                            orientMatch ? "match" : "mismatch",
                            synthWarn ? "warn" : "missing",
                            policyClipboardRejected ? "rejected" : "missing",
                            uploadStored ? "stored" : "missing",
                            uploadPasteOk ? "ok" : "missing",
                            uploadHostile,
                            blueprintSaved && blueprintLoaded && blueprintPasteOk
                                    ? "match" : "mismatch",
                            blueprintBeMatch ? "match" : "mismatch",
                            toolDenyMessage ? "message" : "missing",
                            toolDenyHint ? "hint" : "missing",
                            toolGrantOk ? "granted" : "missing",
                            toolCapMessage ? "capped" : "missing",
                            toolCapHint ? "hint" : "missing",
                            bypassOk ? "bypassed" : "missing",
                            spawnDenyMessage ? "message" : "missing",
                            spawnDenyHint ? "hint" : "missing",
                            spawnBypassOk ? "bypassed" : "missing",
                            adminProof(), claimProof(), replaceProof(),
                            ui4Piece(estimateOk && estimateRejectOk, "estimate"),
                            ui4Piece(cancelOk, "cancel"),
                            ui4Piece(pauseOk, "pause"),
                            ui4Piece(pauseResumeOk, "resume"));
                } else {
                    LOGGER.error("E2E FAIL reason={} opBlocks={} opMismatches={} firstMismatch={} "
                                    + "refusedApplied={} bleed={} undoMismatches={} "
                                    + "undoFirstMismatch={} undoBleed={} chestNbtMatch={} "
                                    + "beRounds={}/{} firstBeMismatch={} "
                                    + "opFillRc={} nonOpFillRc={} undoFillRc={} "
                     + "undoRcs={},{},{},{} accepted={} completed={} refused={} "
                     + "hinted={} policyDenied={}",
                            failure, EXPECTED_OP_BLOCKS, opMismatches, opFirstMismatch,
                            refusedApplied, bleed, undoMismatches, undoFirstMismatch, undoBleed,
                            chestNbtMatch, beRoundsMatched, beRoundsTotal, firstBeMismatch,
                            opFillRc, nonOpFillRc, undoFillRc, bareUndoRc,
                            conflictUndoRc, retryUndoRc, emptyUndoRc, accepted, completed,
                            refused, hinted, policyDenyMessage && policyDenyHint);
                }
                Runtime.getRuntime().halt(ok ? 0 : 1);
            }
        }
    }

    /**
     * Sets up the fixtures and dispatches the operator fill (the run's only
     * job at this point — every dispatch is serialized) plus the refused
     * leg. Returns false on a dispatch error (the run halts next tick —
     * there is no job to wait for).
     */
    private boolean run() {
        // Synchronous chunk loads: both proof boxes and their bleed collars
        // span chunk columns (2..3, 2..3); the undo box (72..79) and its
        // collar span chunk column (4, 4) alone. The park leg's column
        // (14, 14) is deliberately NOT preloaded (#69): it must arrive via
        // the ticket path.
        level.getChunk(2, 2);
        level.getChunk(3, 2);
        level.getChunk(2, 3);
        level.getChunk(3, 3);
        level.getChunk(4, 4);
        // Operator leg: console-shaped source — the trusted operator channel
        // (§19.5), CONSOLE_FACTS passes every gate.
        opSource = new CapturingSource(server, level, null, "DeltaE2EOperator");
        // Refusal leg: offline-fabricated player with a fresh profile — not
        // an operator, no editor node, so the editor.use gate refuses. The
        // catch turns any fabrication surprise into a clean FAIL line
        // instead of a crash deep inside the tick loop. The node leg
        // fabricates in the same breath: same offline pattern, but its
        // permissions() resolves the three editor nodes (#62).
        ServerPlayer nonOp;
        try {
            nonOp = new ServerPlayer(server, level,
                    new GameProfile(NON_OP_UUID, "DeltaE2ENonOp"),
                    ClientInformation.createDefault());
            undoPlayer = new NodePlayer(server, level, UNDO_UUID, "DeltaE2EUndo");
        } catch (RuntimeException e) {
            fail("player fabrication: " + e);
            return false;
        }
        nonOpSource = new CapturingSource(server, level, nonOp, "DeltaE2ENonOp");
        // The refused leg's box is snapshotted BEFORE any dispatch: the
        // refusal must leave every position untouched (full-state
        // comparison, not merely "no gold appeared").
        for (int x = NO_MIN_X; x <= NO_MAX_X; x++) {
            for (int y = NO_MIN_Y; y <= NO_MAX_Y; y++) {
                for (int z = NO_MIN_Z; z <= NO_MAX_Z; z++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    refusedSnapshot.put(pos, level.getBlockState(pos));
                }
            }
        }
        // Undo fixtures: the representative block-entity set (#124, §12
        // M6) inside the undo box, snapshotted (state + full-metadata
        // NBT) before the player fill overwrites the box. The inverse
        // capture at apply time (#59) records each entity's NBT as a
        // blob; every restore must return it serialized byte-for-byte
        // (§33.11). The set covers the three fidelity shapes that
        // matter: vanilla container items, vanilla text and arbitrary
        // modded payload data.
        level.setBlock(CHEST_POS, Blocks.CHEST.defaultBlockState(), 0);
        if (!(level.getBlockEntity(CHEST_POS) instanceof ChestBlockEntity chest)) {
            fail("chest fixture did not materialise at " + CHEST_POS);
            return false;
        }
        chest.setItem(4, new ItemStack(Items.DIAMOND, 5));
        chest.setItem(13, new ItemStack(Items.GOLD_INGOT, 17));
        beSnapshots.put(CHEST_POS, chest.saveWithFullMetadata(level.registryAccess()));
        level.setBlock(SIGN_POS, Blocks.OAK_SIGN.defaultBlockState(), 0);
        if (!(level.getBlockEntity(SIGN_POS) instanceof SignBlockEntity sign)) {
            fail("sign fixture did not materialise at " + SIGN_POS);
            return false;
        }
        sign.setText(sign.getFrontText().setMessage(0, Component.literal("delta-e2e-sign")),
                false);
        sign.setChanged();
        beSnapshots.put(SIGN_POS, sign.saveWithFullMetadata(level.registryAccess()));
        BlockState syntheticState = SyntheticRegistry.SYNTHETIC_CONTAINER.get()
                .defaultBlockState();
        level.setBlock(SYNTH_POS, syntheticState, 0);
        if (!(level.getBlockEntity(SYNTH_POS) instanceof SyntheticContainerBlockEntity synth)) {
            fail("synthetic entity fixture did not materialise at " + SYNTH_POS);
            return false;
        }
        synth.setCharge(42);
        synth.setLabel("delta-e2e-payload");
        beSnapshots.put(SYNTH_POS, synth.saveWithFullMetadata(level.registryAccess()));
        // §33.11 default-data-on-place probe (#124): placement goes through
        // the same flags-0 setBlock primitive the apply path uses, so a
        // placed synthetic entity must materialise with its default
        // payload — proof that fill-placed entities start at defaults.
        // The scratch position sits outside every proof box; the probe
        // restores it afterwards.
        BlockState probeOriginal = level.getBlockState(PROBE_POS);
        level.setBlock(PROBE_POS, syntheticState, 0);
        if (!(level.getBlockEntity(PROBE_POS) instanceof SyntheticContainerBlockEntity probe)) {
            fail("synthetic entity did not materialise on placement (§33.11)");
            return false;
        }
        if (probe.getCharge() != SyntheticContainerBlockEntity.DEFAULT_CHARGE
                || !probe.getLabel().equals(SyntheticContainerBlockEntity.DEFAULT_LABEL)) {
            fail("synthetic entity default data mismatch: charge=" + probe.getCharge()
                    + " label=" + probe.getLabel());
            return false;
        }
        level.setBlock(PROBE_POS, probeOriginal, 0);
        for (int x = UNDO_MIN_X; x <= UNDO_MAX_X; x++) {
            for (int y = UNDO_MIN_Y; y <= UNDO_MAX_Y; y++) {
                for (int z = UNDO_MIN_Z; z <= UNDO_MAX_Z; z++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    undoSnapshot.put(pos, level.getBlockState(pos));
                }
            }
        }
        try {
            opFillRc = server.getCommands().getDispatcher().execute(OP_FILL_COMMAND, opSource);
            nonOpFillRc = server.getCommands().getDispatcher().execute(NON_OP_FILL_COMMAND,
                    nonOpSource);
        } catch (CommandSyntaxException e) {
            fail("dispatch: " + e.getMessage());
            return false;
        }
        return true;
    }

    /**
     * Phase 1: verifies the operator fill and the refused leg (box state
     * against the pre-dispatch snapshot, collar, keys, rc codes), then
     * dispatches the node-player fill #1 — serialized, so the op fill has
     * drained and any job capacity ≥ 1 suffices.
     */
    private boolean verifyOpLeg() {
        opMismatches = 0;
        for (int x = OP_MIN_X; x <= OP_MAX_X; x++) {
            for (int y = OP_MIN_Y; y <= OP_MAX_Y; y++) {
                for (int z = OP_MIN_Z; z <= OP_MAX_Z; z++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    if (!level.getBlockState(pos).is(Blocks.GOLD_BLOCK)) {
                        opMismatches++;
                        if (opFirstMismatch == null) {
                            opFirstMismatch = pos;
                        }
                    }
                }
            }
        }
        // The refused leg must have changed NOTHING in its box — any state
        // difference from the pre-dispatch snapshot counts, gold or not.
        refusedApplied = 0;
        for (Map.Entry<BlockPos, BlockState> entry : refusedSnapshot.entrySet()) {
            if (!level.getBlockState(entry.getKey()).equals(entry.getValue())) {
                refusedApplied++;
            }
        }
        // One-cell collar around the operator box: nothing bled out. Gold
        // never generates naturally, so any gold here is a patch overrun.
        bleed = collarGold(OP_MIN_X, OP_MIN_Y, OP_MIN_Z, OP_MAX_X, OP_MAX_Y, OP_MAX_Z);
        accepted = opSource.sawKey(ACCEPTED_KEY);
        completed = opSource.sawKey(COMPLETED_KEY);
        refused = nonOpSource.sawKey(REFUSED_KEY);
        hinted = nonOpSource.sawKey(REFUSAL_HINT_KEY);
        if (!(opMismatches == 0 && refusedApplied == 0 && bleed == 0
                && opFillRc == 1 && nonOpFillRc == 0 && accepted && completed && refused
                && hinted)) {
            fail("operator/refused leg verification: opMismatches=" + opMismatches
                    + " refusedApplied=" + refusedApplied + " bleed=" + bleed + " opFillRc="
                    + opFillRc + " nonOpFillRc=" + nonOpFillRc + " accepted=" + accepted
                    + " completed=" + completed + " refused=" + refused + " hinted=" + hinted);
            return false;
        }
        return dispatchFill1();
    }

    /** Dispatches the node-player fill #1 (phase 1 tail). */
    private boolean dispatchFill1() {
        undoFillSource = new CapturingSource(server, level, undoPlayer, "DeltaE2EUndo");
        try {
            undoFillRc = server.getCommands().getDispatcher().execute(UNDO_FILL_COMMAND,
                    undoFillSource);
        } catch (CommandSyntaxException e) {
            fail("undo fill dispatch: " + e.getMessage());
            return false;
        }
        if (undoFillRc != 1) {
            fail("undo fill rc=" + undoFillRc + " (expected 1)");
            return false;
        }
        return true;
    }

    /**
     * Phase 2: the undo box must be entirely gold after fill #1, with a
     * clean collar and the fill's keys captured — then the bare undo goes
     * out (serialized: fill #1 has drained).
     */
    private boolean verifyFill1() {
        undoMismatches = EXPECTED_OP_BLOCKS - countGold(UNDO_MIN_X, UNDO_MIN_Y, UNDO_MIN_Z,
                UNDO_MAX_X, UNDO_MAX_Y, UNDO_MAX_Z);
        undoBleed = collarGold(UNDO_MIN_X, UNDO_MIN_Y, UNDO_MIN_Z, UNDO_MAX_X, UNDO_MAX_Y,
                UNDO_MAX_Z);
        undoFillKeys = undoFillSource.sawKey(ACCEPTED_KEY)
                && undoFillSource.sawKey(COMPLETED_KEY);
        if (!(undoMismatches == 0 && undoBleed == 0 && undoFillRc == 1 && undoFillKeys)) {
            fail("fill #1 verification: undoMismatches=" + undoMismatches + " undoBleed="
                    + undoBleed + " undoFillRc=" + undoFillRc + " undoFillKeys=" + undoFillKeys);
            return false;
        }
        return dispatchBareUndo();
    }

    /**
     * Verifies an undo round trip restored the box exactly: every position
     * reads its pre-fill state, every representative entity (#124) reads
     * back its full-metadata NBT byte-for-byte, and the collar is still
     * clean. {@code stage} names the leg in the failure detail.
     */
    private boolean verifyUndoRestore(String stage) {
        undoMismatches = 0;
        undoFirstMismatch = null;
        for (Map.Entry<BlockPos, BlockState> entry : undoSnapshot.entrySet()) {
            if (!level.getBlockState(entry.getKey()).equals(entry.getValue())) {
                undoMismatches++;
                if (undoFirstMismatch == null) {
                    undoFirstMismatch = entry.getKey();
                }
            }
        }
        undoBleed = collarGold(UNDO_MIN_X, UNDO_MIN_Y, UNDO_MIN_Z, UNDO_MAX_X, UNDO_MAX_Y,
                UNDO_MAX_Z);
        // Representative-entity round trip (#124, §33.11): every fixture
        // entity's full-metadata NBT must come back byte-for-byte.
        beRoundsMatched = 0;
        beRoundsTotal = beSnapshots.size();
        firstBeMismatch = null;
        chestNbtMatch = false;
        for (Map.Entry<BlockPos, CompoundTag> entry : beSnapshots.entrySet()) {
            BlockPos bePos = entry.getKey();
            boolean match = false;
            if (level.getBlockEntity(bePos) instanceof BlockEntity be) {
                try {
                    match = Arrays.equals(nbtBytes(entry.getValue()),
                            nbtBytes(be.saveWithFullMetadata(level.registryAccess())));
                } catch (IOException e) {
                    fail("entity NBT serialization (" + stage + ") at " + bePos + ": " + e);
                    return false;
                }
            }
            if (match) {
                beRoundsMatched++;
            } else if (firstBeMismatch == null) {
                firstBeMismatch = bePos;
            }
            if (bePos.equals(CHEST_POS)) {
                chestNbtMatch = match;
            }
        }
        beRoundTripMatch = beRoundsTotal > 0 && beRoundsMatched == beRoundsTotal;
        if (!(undoMismatches == 0 && undoBleed == 0 && beRoundTripMatch)) {
            fail("undo restore (" + stage + "): mismatches=" + undoMismatches + " first="
                    + undoFirstMismatch + " undoBleed=" + undoBleed + " chestNbtMatch="
                    + chestNbtMatch + " beRounds=" + beRoundsMatched + "/" + beRoundsTotal
                    + " firstBeMismatch=" + firstBeMismatch);
            return false;
        }
        return true;
    }

    /** Phase 3: the bare undo's command + pipeline feedback keys. */
    private boolean verifyUndoKeys() {
        undoStarting = bareUndoSource.sawKey(UNDO_STARTING_KEY);
        undoAccepted = bareUndoSource.sawKey(UNDO_ACCEPTED_KEY);
        undoCompleted = bareUndoSource.sawKey(UNDO_COMPLETED_KEY);
        if (!(undoStarting && undoAccepted && undoCompleted)) {
            fail("undo feedback keys: starting=" + undoStarting + " accepted=" + undoAccepted
                    + " completed=" + undoCompleted);
            return false;
        }
        return true;
    }

    /** Phase 3 tail: the second node-player fill (re-arms history for the conflict leg). */
    private boolean dispatchFill2() {
        fill2Source = new CapturingSource(server, level, undoPlayer, "DeltaE2EUndo");
        try {
            fill2Rc = server.getCommands().getDispatcher().execute(UNDO_FILL_COMMAND, fill2Source);
        } catch (CommandSyntaxException e) {
            fail("second fill dispatch: " + e.getMessage());
            return false;
        }
        if (fill2Rc != 1) {
            fail("second fill rc=" + fill2Rc + " (expected 1)");
            return false;
        }
        return true;
    }

    /** Phase 4 head: the second fill repainted the box gold. */
    private boolean verifySecondFill() {
        undoMismatches = EXPECTED_OP_BLOCKS - countGold(UNDO_MIN_X, UNDO_MIN_Y, UNDO_MIN_Z,
                UNDO_MAX_X, UNDO_MAX_Y, UNDO_MAX_Z);
        if (!(undoMismatches == 0 && fill2Rc == 1 && fill2Source.sawKey(ACCEPTED_KEY)
                && fill2Source.sawKey(COMPLETED_KEY))) {
            fail("second fill verification: undoMismatches=" + undoMismatches + " fill2Rc="
                    + fill2Rc);
            return false;
        }
        return true;
    }

    /**
     * Phase 4 body: the §8.3 conflict leg. Diverge one position inside the
     * box — the stored fingerprints describe the POST-edit state, so the
     * pre-check must refuse the whole batch with the typed E_CONFLICT and
     * its hint. The refusal must be world-neutral: the box is verified
     * still exactly as the divergence left it (511 gold + the diverged
     * position) BEFORE the repair could mask any mutation. Repair to the
     * post-fill state and retry: the retry must be accepted (rc 1), which
     * also proves the refusal left the history untouched.
     */
    private boolean conflictLeg() {
        level.setBlock(DIVERGE_POS, Blocks.DIAMOND_BLOCK.defaultBlockState(), 0);
        conflictSource = new CapturingSource(server, level, undoPlayer, "DeltaE2EUndo");
        try {
            conflictUndoRc = server.getCommands().getDispatcher().execute(UNDO_ONE_COMMAND,
                    conflictSource);
        } catch (CommandSyntaxException e) {
            fail("conflict undo dispatch: " + e.getMessage());
            return false;
        }
        if (conflictUndoRc != 0) {
            fail("conflict undo rc=" + conflictUndoRc + " (expected refusal)");
            return false;
        }
        conflictMessage = conflictSource.sawKey(CONFLICT_KEY);
        conflictHint = conflictSource.sawKey(CONFLICT_HINT_KEY);
        if (!conflictMessage || !conflictHint) {
            fail("conflict feedback keys: message=" + conflictMessage + " hint=" + conflictHint);
            return false;
        }
        // The pre-check is a read-only scan: the refusal must have mutated
        // nothing. Assert the divergence is still standing before repairing.
        int goldAfterRefusal = countGold(UNDO_MIN_X, UNDO_MIN_Y, UNDO_MIN_Z, UNDO_MAX_X,
                UNDO_MAX_Y, UNDO_MAX_Z);
        refusalNeutral = goldAfterRefusal == EXPECTED_OP_BLOCKS - 1
                && level.getBlockState(DIVERGE_POS).is(Blocks.DIAMOND_BLOCK);
        if (!refusalNeutral) {
            fail("conflict refusal mutated the world: gold=" + goldAfterRefusal + " neutral="
                    + refusalNeutral);
            return false;
        }
        // Repair to the POST-fill state (the fingerprints' baseline), not the
        // pre-fill snapshot: the check compares against the edit's result.
        level.setBlock(DIVERGE_POS, Blocks.GOLD_BLOCK.defaultBlockState(), 0);
        retrySource = new CapturingSource(server, level, undoPlayer, "DeltaE2EUndo");
        try {
            retryUndoRc = server.getCommands().getDispatcher().execute(UNDO_ONE_COMMAND,
                    retrySource);
        } catch (CommandSyntaxException e) {
            fail("retry undo dispatch: " + e.getMessage());
            return false;
        }
        if (retryUndoRc != 1) {
            fail("retry undo rc=" + retryUndoRc + " (history not intact after refusal?)");
            return false;
        }
        return true;
    }

    /** Phase 5: the retry undo completed through the pipeline. */
    private boolean verifyRetryKeys() {
        undoStarting = undoStarting && retrySource.sawKey(UNDO_STARTING_KEY);
        undoCompleted = retrySource.sawKey(UNDO_COMPLETED_KEY);
        if (!(undoStarting && undoCompleted)) {
            fail("retry undo keys: starting=" + undoStarting + " completed=" + undoCompleted);
            return false;
        }
        return true;
    }

    /** Phase 5 tail: the consumed history refuses the empty probe. */
    private boolean emptyProbe() {
        emptySource = new CapturingSource(server, level, undoPlayer, "DeltaE2EUndo");
        try {
            emptyUndoRc = server.getCommands().getDispatcher().execute(UNDO_ONE_COMMAND,
                    emptySource);
        } catch (CommandSyntaxException e) {
            fail("empty probe dispatch: " + e.getMessage());
            return false;
        }
        emptyKey = emptySource.sawKey(UNDO_EMPTY_KEY);
        if (!(emptyUndoRc == 0 && emptyKey)) {
            fail("empty probe: rc=" + emptyUndoRc + " (expected 0) key=" + emptyKey);
            return false;
        }
        return true;
    }

    /**
     * §33.11 unresolvable-type probe (#124): a blob whose entity type
     * cannot be resolved in the live registry — the mod-removed-between-
     * capture-and-restore scenario — must not crash the restore path.
     * The position keeps the restored block state, no entity appears,
     * and {@link OpJob#restoreBlob} reports the failure through its
     * false return. The scratch position is restored afterwards; the
     * probe touches nothing any leg verifies.
     */
    private void unresolvableProbe() {
        BlockState original = level.getBlockState(PROBE_POS);
        BlockState stone = Blocks.STONE.defaultBlockState();
        level.setBlock(PROBE_POS, stone, 0);
        try {
            CompoundTag badBlob = new CompoundTag();
            badBlob.putString("id", "delta:definitely_not_a_block_entity");
            boolean restored = OpJob.restoreBlob(level, PROBE_POS, stone, badBlob);
            if (restored) {
                fail("unresolvable probe: blob reported restored");
            } else if (!level.getBlockState(PROBE_POS).is(Blocks.STONE)) {
                fail("unresolvable probe: position lost the target state");
            } else if (level.getBlockEntity(PROBE_POS) != null) {
                fail("unresolvable probe: unexpected entity at the position");
            }
        } finally {
            level.setBlock(PROBE_POS, original, 0);
        }
    }

    /**
     * Dispatches the park-leg fill (#69) from a console-shaped source —
     * the trusted operator channel, same shape as the operator leg.
     */
    private boolean dispatchParkFill() {
        parkSource = new CapturingSource(server, level, null, "DeltaE2EPark");
        try {
            parkFillRc = server.getCommands().getDispatcher().execute(PARK_FILL_COMMAND,
                    parkSource);
        } catch (CommandSyntaxException e) {
            fail("park fill dispatch: " + e.getMessage());
            return false;
        }
        return true;
    }

    /**
     * Verifies the park leg (#69): the fill completed with both terminal
     * keys and every position in the fresh-column box is gold — the job
     * parked on the async ticket load, resumed when the column reached
     * FULL, and applied all 512 positions.
     */
    private boolean verifyParkLeg() {
        parkGold = countGold(PARK_MIN_X, PARK_MIN_Y, PARK_MIN_Z, PARK_MAX_X, PARK_MAX_Y,
                PARK_MAX_Z);
        parkAccepted = parkSource.sawKey(ACCEPTED_KEY);
        parkCompleted = parkSource.sawKey(COMPLETED_KEY);
        if (!(parkGold == EXPECTED_PARK_BLOCKS && parkFillRc == 1 && parkAccepted
                && parkCompleted)) {
            fail("park leg: gold=" + parkGold + " (expected " + EXPECTED_PARK_BLOCKS
                    + ") rc=" + parkFillRc + " accepted=" + parkAccepted
                    + " completed=" + parkCompleted);
            return false;
        }
        return true;
    }

    /**
     * The policy-denial leg (#125, §33.9): a fill targeting a
     * default-denied technical block (command_block, §33.3 seed) is
     * rejected at the validation stage — typed E_UNSUPPORTED_BLOCK, the
     * player-facing message+hint keys (§22.7), and the world untouched.
     * Dispatched from a console-shaped source: unscoped default denies
     * bind the trusted operator channel too — enforcement is
     * server-side on every channel (§33.9). This also proves the §26.1
     * config defaults reach enforcement end-to-end. The rejection is
     * synchronous (plan-time), so no drain phase is needed.
     */
    private void verifyPolicyDenialLeg() {
        CapturingSource denySource = new CapturingSource(server, level, null, "DeltaE2EDeny");
        BlockState before = level.getBlockState(PROBE_POS);
        int rc;
        try {
            rc = server.getCommands().getDispatcher().execute(POLICY_DENY_COMMAND, denySource);
        } catch (CommandSyntaxException e) {
            fail("policy denial dispatch: " + e.getMessage());
            return;
        }
        boolean message = denySource.sawKey(DENIED_KEY);
        boolean hint = denySource.sawKey(DENIED_HINT_KEY);
        boolean untouched = level.getBlockState(PROBE_POS).equals(before);
        policyDenyMessage = message;
        policyDenyHint = hint;
        if (!(message && hint && untouched)) {
            fail("policy denial leg: message=" + message + " hint=" + hint + " untouched="
                    + untouched + " rc=" + rc);
        }
    }

    /**
     * #126 mode-leg start (phase 6 tail): request the mode chunk column
     * (async — the phase-7 gate waits for it to be FULL) and arm the
     * per-block MODE overrides. Fixtures and the first dispatch run in
     * phase 7: a direct setBlock has no ticket path, unlike the
     * pipeline's jobs, so the chunk must be loaded first.
     */
    private boolean modeLegStart() {
        level.getChunk(MODE_CHUNK_X, MODE_CHUNK_Z);
        DeltaConfig.POLICY_OVERRIDES.set(SMART_MODE_OVERRIDES);
        return true;
    }

    /**
     * Phase 7 spin: the mode chunk must be FULL before the fixtures land.
     * Returns -1 while waiting, HALT_PHASE on timeout (failure recorded),
     * or the next phase once the fixtures are laid and the smart fence
     * leg dispatched. Fixtures make every hook context deterministic
     * (§33.8): waterlogged states at the fence/wall cells (contained
     * fluid — the hooks read getFluidState at the position; no free
     * water means no ticking, no spread, no event contamination), a
     * stone floor below the stairs cell (clickFace=DOWN → top half), and
     * the synthetic cell's north neighbor cleared to air (the
     * active=false leg).
     */
    private int modeLegGate() {
        if (!level.getChunkSource().hasChunk(MODE_CHUNK_X, MODE_CHUNK_Z)) {
            if (++waitTicks > WAIT_TIMEOUT_TICKS) {
                fail("mode chunk (" + MODE_CHUNK_X + ", " + MODE_CHUNK_Z
                        + ") not loaded after " + waitTicks + " ticks");
                return HALT_PHASE;
            }
            return -1;
        }
        waitTicks = 0;
        level.setBlock(FENCE_POS, waterlogged(Blocks.OAK_FENCE.defaultBlockState()), 0);
        level.setBlock(WALL_POS, waterlogged(Blocks.COBBLESTONE_WALL.defaultBlockState()), 0);
        level.setBlock(STAIRS_POS.below(), Blocks.STONE.defaultBlockState(), 0);
        level.setBlock(SYNTH_A_NORTH, Blocks.AIR.defaultBlockState(), 0);
        // The smart fence leg dispatches DIRECTLY through the pipeline:
        // the reply consumer captures the S2COpCompleted payload whose
        // patch hash is the mode-flip identity baseline (§50 op identity).
        dispatchDirectFill(FENCE_POS, Blocks.OAK_FENCE.defaultBlockState());
        return 8;
    }

    /**
     * Dispatches a one-cell fill DIRECTLY through the pipeline (#126 hash
     * leg): the reply consumer captures payloads — S2COpCompleted carries
     * the patch hash (§50 op identity) — and the warning sink records
     * visible warnings (§22.7). Console shape (AgreementHarness's
     * pattern): owner null holds no JobTracker slot; unscoped rules bind.
     */
    private void dispatchDirectFill(BlockPos pos, BlockState target) {
        modeReplies.clear();
        modeWarnings.clear();
        Selection selection = Selection.box(pos.getX(), pos.getY(), pos.getZ(),
                pos.getX(), pos.getY(), pos.getZ());
        byte[] parameters =
                FillParameters.of(BlockStateResolver.descriptorOf(target)).toBytes();
        C2SOpRequest request = new C2SOpRequest(DeltaProtocol.PROTOCOL_VERSION,
                nextModeRequestId++, FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION,
                selection, parameters, 0L, 0, selection.volumeUpperBound());
        OpPipeline.execute(level, request, modeReplies::add, null, PolicySubject.CONSOLE,
                (key, argument) -> modeWarnings.add(key + ' ' + argument));
    }

    /** The patch hash of the captured completion payload, or null. */
    private String completedHash() {
        for (CustomPacketPayload reply : modeReplies) {
            if (reply instanceof S2COpCompleted completed) {
                return completed.patchHash();
            }
        }
        return null;
    }

    /**
     * Phase 8: the smart fence landed WATERLOGGED — the hook read the
     * fixture fluid at the position (context materialization, §33.8; the
     * deviation rule lets the hook's non-default value win) — with no
     * neighbor events (smart places with flags 0) and no warnings, and
     * the patch hash is captured for the mode-flip identity proof.
     */
    private boolean verifySmartFence() {
        BlockState fence = level.getBlockState(FENCE_POS);
        boolean wet = fence.is(Blocks.OAK_FENCE)
                && fence.getValue(BlockStateProperties.WATERLOGGED);
        smartFenceHash = completedHash();
        if (!(wet && neighborEvents == 0 && smartFenceHash != null
                && modeWarnings.isEmpty())) {
            fail("smart fence leg: waterlogged=" + wet + " events=" + neighborEvents
                    + " hash=" + smartFenceHash + " warnings=" + modeWarnings);
            return false;
        }
        return true;
    }

    /** Dispatches one command-path mode leg (console-shaped source). */
    private boolean dispatchSmartLeg(String command, String label) {
        modeSource = new CapturingSource(server, level, null, "DeltaE2E" + label);
        int rc;
        try {
            rc = server.getCommands().getDispatcher().execute(command, modeSource);
        } catch (CommandSyntaxException e) {
            fail(label + " dispatch: " + e.getMessage());
            return false;
        }
        if (rc != 1) {
            fail(label + " dispatch rc=" + rc + " (expected 1)");
            return false;
        }
        return true;
    }

    /**
     * Phase 9: the rail hook picked its shape from the simulated facing
     * (NORTH — SmartPlacer's documented constant): NORTH_SOUTH. The
     * fixture cell is dry, so waterlogging stays at its default.
     */
    private boolean verifySmartRail() {
        BlockState rail = level.getBlockState(RAIL_POS);
        boolean ok = rail.is(Blocks.RAIL)
                && rail.getValue(RailBlock.SHAPE) == RailShape.NORTH_SOUTH;
        if (!ok || neighborEvents != 0) {
            fail("smart rail leg: state=" + rail + " events=" + neighborEvents);
            return false;
        }
        return true;
    }

    /**
     * Phase 10: the stairs landed half=top (clickFace=DOWN from the
     * stone floor below), facing at the target's default (SmartPlacer's
     * facing rule), dry, and straight (the hook's shape read finds no
     * adjacent stairs).
     */
    private boolean verifySmartStairs() {
        BlockState stairs = level.getBlockState(STAIRS_POS);
        boolean ok = stairs.is(Blocks.OAK_STAIRS)
                && stairs.getValue(StairBlock.HALF) == Half.TOP
                && stairs.getValue(StairBlock.FACING) == Blocks.OAK_STAIRS.defaultBlockState()
                        .getValue(StairBlock.FACING)
                && !stairs.getValue(BlockStateProperties.WATERLOGGED)
                && stairs.getValue(StairBlock.SHAPE) == StairsShape.STRAIGHT;
        if (!ok || neighborEvents != 0) {
            fail("smart stairs leg: state=" + stairs + " events=" + neighborEvents);
            return false;
        }
        return true;
    }

    /** Phase 11: the wall landed WATERLOGGED (same fixture-fluid proof). */
    private boolean verifySmartWall() {
        BlockState wall = level.getBlockState(WALL_POS);
        boolean ok = wall.is(Blocks.COBBLESTONE_WALL)
                && wall.getValue(BlockStateProperties.WATERLOGGED);
        if (!ok || neighborEvents != 0) {
            fail("smart wall leg: state=" + wall + " events=" + neighborEvents);
            return false;
        }
        return true;
    }

    /**
     * Phase 12: the synthetic block's placement hook read its context —
     * cell A's north neighbor is air (active=false, the default) and
     * cell B's north neighbor is A, already written in the same job
     * (z-ascending scan order), so B landed active=true: a non-default
     * value the deviation rule lets the hook win.
     */
    private boolean verifySmartSynth() {
        Block synth = SyntheticRegistry.SYNTHETIC_CONTEXT.get();
        BlockState a = level.getBlockState(SYNTH_A_POS);
        BlockState b = level.getBlockState(SYNTH_B_POS);
        boolean aOff = a.is(synth) && !a.getValue(SyntheticContextBlock.ACTIVE);
        boolean bOn = b.is(synth) && b.getValue(SyntheticContextBlock.ACTIVE);
        if (!(aOff && bOn) || neighborEvents != 0) {
            fail("smart synthetic leg: A=" + a + " B=" + b + " events=" + neighborEvents);
            return false;
        }
        return true;
    }

    /**
     * Phase 12 tail: the RAW control — the same fence command and the
     * same waterlogged fixture, mode raw (overrides cleared): the cell
     * must land DRY (the hook never ran) and the patch hash must equal
     * the smart run's (§50 op identity: the mode never enters the patch).
     */
    private boolean startRawControl() {
        level.setBlock(FENCE_POS, waterlogged(Blocks.OAK_FENCE.defaultBlockState()), 0);
        DeltaConfig.POLICY_OVERRIDES.set(List.of());
        dispatchDirectFill(FENCE_POS, Blocks.OAK_FENCE.defaultBlockState());
        return true;
    }

    private boolean verifyRawControl() {
        BlockState fence = level.getBlockState(FENCE_POS);
        boolean dry = fence.is(Blocks.OAK_FENCE)
                && !fence.getValue(BlockStateProperties.WATERLOGGED);
        String rawHash = completedHash();
        boolean hashSame = rawHash != null && rawHash.equals(smartFenceHash);
        if (!dry || !hashSame || neighborEvents != 0 || !modeWarnings.isEmpty()) {
            fail("raw control leg: dry=" + dry + " hashSame=" + hashSame
                    + " smartHash=" + smartFenceHash + " rawHash=" + rawHash
                    + " events=" + neighborEvents + " warnings=" + modeWarnings);
            return false;
        }
        return true;
    }

    /** Phase 13 tail: global strict_events mode, counter reset, gold cell. */
    private boolean startStrictLeg() {
        DeltaConfig.PLACEMENT_MODE.set("strict_events");
        neighborEvents = 0;
        return dispatchSmartLeg(STRICT_COMMAND, "Strict");
    }

    /**
     * Phase 14: strict events = raw placement plus Block.UPDATE_NEIGHBORS
     * (§26.1's apply.strict_events subsumed): the gold landed AND exactly
     * one NeighborNotifyEvent fired — one write, one notification.
     */
    private boolean verifyStrictLeg() {
        BlockState gold = level.getBlockState(STRICT_POS);
        boolean landed = gold.is(Blocks.GOLD_BLOCK);
        DeltaConfig.PLACEMENT_MODE.set("raw");
        if (!(landed && neighborEvents == 1)) {
            fail("strict leg: gold=" + landed + " events=" + neighborEvents
                    + " (expected exactly one — one write)");
            return false;
        }
        return true;
    }

    /**
     * Phase 14: the unsafe leg, block stance (§33.8): the UNSAFE override
     * with the default unsafe_policy=block — the fill rejects at plan
     * time with the typed E_UNSUPPORTED_BLOCK keys and the cell stays
     * untouched (synchronous: no job ever runs).
     */
    private boolean unsafeBlockLeg() {
        DeltaConfig.POLICY_OVERRIDES.set(UNSAFE_OVERRIDES);
        modeSource = new CapturingSource(server, level, null, "DeltaE2EUnsafeBlock");
        BlockState before = level.getBlockState(UNSAFE_POS);
        try {
            server.getCommands().getDispatcher().execute(UNSAFE_COMMAND, modeSource);
        } catch (CommandSyntaxException e) {
            fail("unsafe block-leg dispatch: " + e.getMessage());
            return false;
        }
        boolean message = modeSource.sawKey(DENIED_KEY);
        boolean hint = modeSource.sawKey(DENIED_HINT_KEY);
        boolean untouched = level.getBlockState(UNSAFE_POS).equals(before);
        if (!(message && hint && untouched)) {
            fail("unsafe block stance: message=" + message + " hint=" + hint
                    + " untouched=" + untouched);
            return false;
        }
        return true;
    }

    /**
     * Phase 14 tail: raw stance — unsafe_policy=raw accepts the same
     * fill; the cell lands the resolved (raw) state and the visible
     * warning key (§22.7) reaches the source.
     */
    private boolean unsafeRawLeg() {
        DeltaConfig.UNSAFE_POLICY.set("raw");
        modeSource = new CapturingSource(server, level, null, "DeltaE2EUnsafeRaw");
        try {
            int rc = server.getCommands().getDispatcher().execute(UNSAFE_COMMAND, modeSource);
            if (rc != 1) {
                fail("unsafe raw-leg dispatch rc=" + rc + " (expected 1)");
                return false;
            }
        } catch (CommandSyntaxException e) {
            fail("unsafe raw-leg dispatch: " + e.getMessage());
            return false;
        }
        return true;
    }

    /** Phase 15: the unsafe-raw leg's world + warning proof. */
    private boolean verifyUnsafeRawLeg() {
        BlockState state = level.getBlockState(UNSAFE_POS);
        BlockState expected =
                SyntheticRegistry.SYNTHETIC_CONTEXT.get().defaultBlockState();
        boolean rawState = state.equals(expected);
        boolean warned = modeSource.sawKey(UNSAFE_WARNING_KEY);
        boolean keys = modeSource.sawKey(ACCEPTED_KEY) && modeSource.sawKey(COMPLETED_KEY);
        DeltaConfig.UNSAFE_POLICY.set("block");
        DeltaConfig.POLICY_OVERRIDES.set(List.of());
        if (!(rawState && warned && keys)) {
            fail("unsafe raw stance: rawState=" + rawState + " warned=" + warned
                    + " keys=" + keys + " state=" + state);
            return false;
        }
        return true;
    }

    /**
     * Phase 15 body: the fluid rule (§33.8) — allow_fluids=false (the
     * default): a water fill rejects at plan time with the typed keys,
     * the cell untouched. Waterlogged BLOCKS are not fluids: the smart
     * fence/wall legs above passed the same gate with waterlogged
     * fixtures in place, which proves the distinction end to end.
     */
    private boolean fluidDenyLeg() {
        modeSource = new CapturingSource(server, level, null, "DeltaE2EFluidDeny");
        fluidBefore = level.getBlockState(FLUID_POS);
        try {
            server.getCommands().getDispatcher().execute(FLUID_COMMAND, modeSource);
        } catch (CommandSyntaxException e) {
            fail("fluid deny dispatch: " + e.getMessage());
            return false;
        }
        boolean message = modeSource.sawKey(DENIED_KEY);
        boolean hint = modeSource.sawKey(DENIED_HINT_KEY);
        boolean untouched = level.getBlockState(FLUID_POS).equals(fluidBefore);
        if (!(message && hint && untouched)) {
            fail("fluid denial: message=" + message + " hint=" + hint
                    + " untouched=" + untouched);
            return false;
        }
        return true;
    }

    /** Phase 15 tail: allow_fluids=true — the same fill is accepted. */
    private boolean fluidAllowLeg() {
        DeltaConfig.ALLOW_FLUIDS.set(true);
        modeSource = new CapturingSource(server, level, null, "DeltaE2EFluidAllow");
        try {
            int rc = server.getCommands().getDispatcher().execute(FLUID_COMMAND, modeSource);
            if (rc != 1) {
                fail("fluid allow dispatch rc=" + rc + " (expected 1)");
                return false;
            }
        } catch (CommandSyntaxException e) {
            fail("fluid allow dispatch: " + e.getMessage());
            return false;
        }
        return true;
    }

    /**
     * Phase 16: the water landed; restore the cell and every config
     * value the legs touched (§33.8 defaults back in place).
     */
    private void verifyFluidLeg() {
        BlockState written = level.getBlockState(FLUID_POS);
        boolean water = written.is(Blocks.WATER);
        level.setBlock(FLUID_POS, fluidBefore, 0);
        DeltaConfig.PLACEMENT_MODE.set("raw");
        DeltaConfig.UNSAFE_POLICY.set("block");
        DeltaConfig.ALLOW_FLUIDS.set(false);
        DeltaConfig.POLICY_OVERRIDES.set(List.of());
        if (!water) {
            fail("fluid allow leg: state=" + written + " (expected water)");
        }
    }

    // ——— #135 clipboard legs (§19.5, §20.7, §21.6) ———

    /**
     * Phase 16 tail: lay the copy box (4×4×4 gold in column (7,7)), copy
     * it (synchronous — capture reads the world, stores, replies), and
     * dispatch the identity paste to box B. Both leg columns are
     * preloaded so the job finds them FULL — the ticket path is the park
     * leg's proof, not this one's.
     */
    private boolean startClipboardLegs() {
        level.getChunk(CLIP_CHUNK_X, CLIP_CHUNK_Z);
        level.getChunk(CLIP_CHUNK2_X, CLIP_CHUNK2_Z);
        clipSource = new CapturingSource(server, level, null, "DeltaE2EClipboard");
        for (int x = 0; x <= CLIP_SPAN; x++) {
            for (int y = 0; y <= CLIP_SPAN; y++) {
                for (int z = 0; z <= CLIP_SPAN; z++) {
                    level.setBlock(CLIP_MIN.offset(x, y, z),
                            Blocks.GOLD_BLOCK.defaultBlockState(), 0);
                }
            }
        }
        int rc;
        try {
            rc = server.getCommands().getDispatcher().execute(COPY_A_COMMAND, clipSource);
        } catch (CommandSyntaxException e) {
            fail("clipboard copy dispatch: " + e.getMessage());
            return false;
        }
        if (rc != 1 || !clipSource.sawKey(COPY_DONE_KEY)) {
            fail("copy leg: rc=" + rc + " done=" + clipSource.sawKey(COPY_DONE_KEY));
            return false;
        }
        try {
            rc = server.getCommands().getDispatcher().execute(PASTE_B_COMMAND, clipSource);
        } catch (CommandSyntaxException e) {
            fail("clipboard paste dispatch: " + e.getMessage());
            return false;
        }
        if (rc != 1) {
            fail("clipboard paste dispatch rc=" + rc + " (expected 1)");
            return false;
        }
        return true;
    }

    /**
     * Phase 17: the identity paste landed — every cell of box B equals
     * its box-A counterpart (paste is additive: the source stays) and
     * the paste lifecycle keys arrived. Then the cut leg dispatches:
     * save-then-remove; the removal job is what phase 18 drains.
     */
    private boolean verifyClipboardPasteAndStartCut() {
        int mismatches = 0;
        for (int x = 0; x <= CLIP_SPAN; x++) {
            for (int y = 0; y <= CLIP_SPAN; y++) {
                for (int z = 0; z <= CLIP_SPAN; z++) {
                    BlockState source = level.getBlockState(CLIP_MIN.offset(x, y, z));
                    BlockState target = level.getBlockState(PASTE_MIN.offset(x, y, z));
                    if (!source.equals(target)) {
                        mismatches++;
                    }
                }
            }
        }
        boolean accepted = clipSource.sawKey(PASTE_ACCEPTED_KEY);
        boolean completed = clipSource.sawKey(PASTE_COMPLETED_KEY);
        clipboardMatch = mismatches == 0;
        if (!clipboardMatch || !accepted || !completed) {
            fail("clipboard paste leg: mismatches=" + mismatches + " accepted="
                    + accepted + " completed=" + completed);
            return false;
        }
        try {
            int rc = server.getCommands().getDispatcher().execute(CUT_A_COMMAND, clipSource);
            if (rc != 1) {
                fail("cut dispatch rc=" + rc + " (expected 1)");
                return false;
            }
        } catch (CommandSyntaxException e) {
            fail("cut dispatch: " + e.getMessage());
            return false;
        }
        return true;
    }

    /**
     * Phase 18: the removal landed — box A is all air and the cut
     * lifecycle keys arrived. Then the bare paste (no destination = the
     * recorded origin) dispatches: refilling box A can only happen if
     * the cut's stored clipboard survived the removal (§19.5 cut = copy
     * + remove, save-first).
     */
    private boolean verifyCutAndPasteBack() {
        int gold = countGold(CLIP_MIN.getX(), CLIP_MIN.getY(), CLIP_MIN.getZ(),
                CLIP_MIN.getX() + CLIP_SPAN, CLIP_MIN.getY() + CLIP_SPAN,
                CLIP_MIN.getZ() + CLIP_SPAN);
        boolean accepted = clipSource.sawKey(CUT_ACCEPTED_KEY);
        boolean completed = clipSource.sawKey(CUT_COMPLETED_KEY);
        if (!(gold == 0 && accepted && completed)) {
            fail("cut leg: gold=" + gold + " (expected 0) accepted=" + accepted
                    + " completed=" + completed);
            return false;
        }
        try {
            int rc = server.getCommands().getDispatcher().execute(PASTE_BACK_COMMAND,
                    clipSource);
            if (rc != 1) {
                fail("paste-back dispatch rc=" + rc + " (expected 1)");
                return false;
            }
        } catch (CommandSyntaxException e) {
            fail("paste-back dispatch: " + e.getMessage());
            return false;
        }
        return true;
    }

    /**
     * Phase 19: the paste-back landed — box A is gold again, proving the
     * cut stored before it removed. Then the orientation leg: a
     * north-facing oak stairs, copied and pasted rotated k=1 with the
     * destination at the recorded origin — the §21.6 rewrite must land
     * it facing west (core k=1 maps N→W).
     */
    private boolean verifyCutPersistedAndStartOrientation() {
        int expected = (CLIP_SPAN + 1) * (CLIP_SPAN + 1) * (CLIP_SPAN + 1);
        int gold = countGold(CLIP_MIN.getX(), CLIP_MIN.getY(), CLIP_MIN.getZ(),
                CLIP_MIN.getX() + CLIP_SPAN, CLIP_MIN.getY() + CLIP_SPAN,
                CLIP_MIN.getZ() + CLIP_SPAN);
        cutOk = gold == expected;
        if (!cutOk) {
            fail("cut persistence leg: gold=" + gold + " (expected " + expected + ")");
            return false;
        }
        level.setBlock(STAIRS_ORIGIN, Blocks.OAK_STAIRS.defaultBlockState()
                .setValue(StairBlock.FACING, Direction.NORTH), 0);
        try {
            int rc = server.getCommands().getDispatcher().execute(COPY_C_COMMAND, clipSource);
            if (rc != 1) {
                fail("orientation copy dispatch rc=" + rc + " (expected 1)");
                return false;
            }
            rc = server.getCommands().getDispatcher().execute(PASTE_C_ROTATED, clipSource);
            if (rc != 1) {
                fail("orientation paste dispatch rc=" + rc + " (expected 1)");
                return false;
            }
        } catch (CommandSyntaxException e) {
            fail("orientation leg dispatch: " + e.getMessage());
            return false;
        }
        return true;
    }

    /**
     * Phase 20: the rotated paste landed — the stairs at the origin read
     * facing WEST (§21.6, k=1 = N→W through the block's own rotate).
     * Then the unimplemented leg: a synthetic cell (modded namespace, no
     * orientation declaration) copied and pasted rotated — the rewrite
     * skips it and the visible warning names it (§22.7); the state is
     * unchanged.
     */
    private boolean verifyOrientationAndStartSynthetic() {
        BlockState placed = level.getBlockState(STAIRS_ORIGIN);
        orientMatch = placed.is(Blocks.OAK_STAIRS)
                && placed.getValue(StairBlock.FACING) == Direction.WEST;
        if (!orientMatch) {
            fail("orientation leg: state=" + placed
                    + " (expected west-facing oak stairs)");
            return false;
        }
        level.setBlock(SYNTH_ORIGIN,
                SyntheticRegistry.SYNTHETIC_CONTEXT.get().defaultBlockState(), 0);
        try {
            int rc = server.getCommands().getDispatcher().execute(COPY_D_COMMAND, clipSource);
            if (rc != 1) {
                fail("synthetic copy dispatch rc=" + rc + " (expected 1)");
                return false;
            }
            rc = server.getCommands().getDispatcher().execute(PASTE_D_ROTATED, clipSource);
            if (rc != 1) {
                fail("synthetic paste dispatch rc=" + rc + " (expected 1)");
                return false;
            }
        } catch (CommandSyntaxException e) {
            fail("synthetic leg dispatch: " + e.getMessage());
            return false;
        }
        return true;
    }

    /**
     * Phase 21: the synthetic paste landed — the orientation warning
     * arrived (§22.7 key), the cell is unchanged. Then the policy leg,
     * synchronous like its fill precedent: a default-denied seed copies
     * fine (copy mutates no world — the query gate), but its paste is
     * refused with the typed {@code E_UNSUPPORTED_BLOCK} message+hint
     * and the destination stays untouched (the quality goal: denied
     * blocks are rejected through the clipboard too).
     */
    private void verifySyntheticAndPolicyLegs() {
        synthWarn = clipSource.sawKey(ORIENTATION_WARNING_KEY);
        BlockState placed = level.getBlockState(SYNTH_ORIGIN);
        boolean unchanged = placed.equals(
                SyntheticRegistry.SYNTHETIC_CONTEXT.get().defaultBlockState());
        if (!synthWarn || !unchanged) {
            fail("synthetic leg: warning=" + synthWarn + " unchanged=" + unchanged);
        }
        // Phase 21 runs ticks after the 17–20 burst: the clipboard columns
        // may already be dropped (no player, no ticket — spawned chunks
        // unload before the next dispatch, M4 record), and getChunkNow is
        // visibility-based, so a bare setBlock reload does not make them
        // visible to the capture's loaded check (observed: E_UNLOADED on
        // the policy copy). A real player edit runs under the player's
        // chunk ticket — the leg does the same: ticket both policy
        // columns (radius 0), force them FULL, then run the leg. The
        // tickets die with the server (fresh world per run).
        level.getChunkSource().addTicketWithRadius(TicketType.PLAYER_LOADING,
                new ChunkPos(CLIP_CHUNK2_X, CLIP_CHUNK2_Z), 0);
        level.getChunkSource().addTicketWithRadius(TicketType.PLAYER_LOADING,
                new ChunkPos(CLIP_CHUNK2_X + 1, CLIP_CHUNK2_Z + 1), 0);
        level.getChunk(CLIP_CHUNK2_X, CLIP_CHUNK2_Z);
        level.getChunk(CLIP_CHUNK2_X + 1, CLIP_CHUNK2_Z + 1);
        level.setBlock(POLICY_ORIGIN, Blocks.COMMAND_BLOCK.defaultBlockState(), 0);
        BlockState destBefore = level.getBlockState(POLICY_DEST);
        int copyRc;
        int pasteRc;
        try {
            copyRc = server.getCommands().getDispatcher().execute(COPY_E_COMMAND, clipSource);
            pasteRc = server.getCommands().getDispatcher().execute(PASTE_E_COMMAND,
                    clipSource);
        } catch (CommandSyntaxException e) {
            fail("policy clipboard dispatch: " + e.getMessage());
            return;
        }
        boolean message = clipSource.sawKey(DENIED_KEY);
        boolean hint = clipSource.sawKey(DENIED_HINT_KEY);
        boolean untouched = level.getBlockState(POLICY_DEST).equals(destBefore);
        policyClipboardRejected = copyRc == 1 && pasteRc == 0 && message && hint
                && untouched;
        if (!policyClipboardRejected) {
            fail("policy clipboard leg: copyRc=" + copyRc + " pasteRc=" + pasteRc
                    + " message=" + message + " hint=" + hint + " untouched="
                    + untouched);
        }
    }

    /**
     * Phase 21 tail: the upload leg (#136, §20.6) — the REAL protocol over
     * the production instance: a synthetic internal artifact is encoded,
     * split into wire chunks, and every payload round-trips through its
     * codec before {@link ClipboardTransfers} consumes it (wire safety,
     * state machine and production store wiring in one pass; real config
     * values apply). The happy path stores under the console actor — the
     * same actor {@code clipSource} dispatches as (§19.5) — then eight
     * bounded hostile legs prove the typed rejections: slot contention
     * (E_BUSY), sequence skip (E_MALFORMED), chunk checksum (E_MALFORMED),
     * missing mods through the REAL registry sweep (E_MISSING_BLOCKS),
     * declared oversize (E_TOO_LARGE), unknown format tag (E_MALFORMED),
     * data version (E_VERSION) and truncated stream (E_MALFORMED). A final
     * begin proves every hostile transfer freed its slot and re-stores the
     * artifact, then the paste-back dispatches. The idle timeout stays in
     * the unit tests (fake clock) — no live 60 s wait here.
     */
    private boolean verifyUploadLeg() {
        // Ticket + force-load the destination column first (the phase-21
        // pattern: spawned columns drop without tickets; the paste job
        // writes there and the verify leg reads back).
        level.getChunkSource().addTicketWithRadius(TicketType.PLAYER_LOADING,
                new ChunkPos(UPLOAD_DEST_CHUNK_X, UPLOAD_DEST_CHUNK_Z), 0);
        level.getChunk(UPLOAD_DEST_CHUNK_X, UPLOAD_DEST_CHUNK_Z);

        String actor = "console";
        byte[] envelope = uploadEnvelope();
        long envelopeCrc = crc32Of(envelope);
        List<S2CClipboardStatus> replies = new ArrayList<>();
        Consumer<S2CClipboardStatus> reply = replies::add;

        // --- happy path: begin, chunks, end (§20.6 steps 1-4) ---
        driveBegin(actor, reply, UPLOAD_TID, envelope.length,
                ClipboardArtifact.FORMAT_INTERNAL, envelopeCrc);
        if (replies.isEmpty() || replies.get(0).status() != ClipboardUploadStatus.ACCEPTED
                || replies.get(0).errorCode() != null) {
            fail("upload begin: " + replies);
            return false;
        }
        driveChunks(actor, reply, UPLOAD_TID, envelope);
        driveEnd(actor, reply, UPLOAD_TID);
        S2CClipboardStatus stored = replies.get(replies.size() - 1);
        boolean happy = stored.status() == ClipboardUploadStatus.ACCEPTED
                && stored.errorCode() == null
                && stored.receivedBytes() == envelope.length
                && stored.costBlocks() == 8;
        for (S2CClipboardStatus status : replies) {
            happy &= status.status() != ClipboardUploadStatus.REJECTED;
        }
        if (!happy) {
            fail("upload happy path: " + replies);
            return false;
        }
        uploadStored = true;

        // --- hostile legs: every typed rejection, one bounded pass each ---
        List<S2CClipboardStatus> hostileReplies = new ArrayList<>();
        Consumer<S2CClipboardStatus> hostileReply = hostileReplies::add;
        // H1: slot contention — a second concurrent begin is E_BUSY; the
        // first aborts on a sequence skip and frees its slot. The skip
        // payload is synthetic: the envelope is tiny, so seq 5 cannot be
        // a slice of it — the manager rejects on the sequence alone.
        byte[] skipPayload = {1, 2, 3, 4};
        driveBegin(actor, hostileReply, UPLOAD_TID + 1, envelope.length,
                ClipboardArtifact.FORMAT_INTERNAL, envelopeCrc);
        driveBegin(actor, hostileReply, UPLOAD_TID + 2, envelope.length,
                ClipboardArtifact.FORMAT_INTERNAL, envelopeCrc);
        driveChunkWithChecksum(actor, hostileReply, UPLOAD_TID + 1, 5, skipPayload, 0);
        // H2: sequence skip mid-stream.
        driveBegin(actor, hostileReply, UPLOAD_TID + 3, envelope.length,
                ClipboardArtifact.FORMAT_INTERNAL, envelopeCrc);
        driveChunkWithChecksum(actor, hostileReply, UPLOAD_TID + 3, 0, skipPayload, 0);
        driveChunkWithChecksum(actor, hostileReply, UPLOAD_TID + 3, 2, skipPayload, 0);
        // H3: per-chunk checksum corruption.
        driveBegin(actor, hostileReply, UPLOAD_TID + 4, envelope.length,
                ClipboardArtifact.FORMAT_INTERNAL, envelopeCrc);
        byte[] first = Arrays.copyOfRange(envelope, 0,
                Math.min(UPLOAD_CHUNK_BYTES, envelope.length));
        byte[] corrupt = first.clone();
        corrupt[0] ^= 0x7F;
        driveChunkWithChecksum(actor, hostileReply, UPLOAD_TID + 4, 0, corrupt,
                (int) crc32Of(first));
        // H4: missing mods through the REAL registry sweep.
        byte[] missing = missingModsEnvelope();
        driveBegin(actor, hostileReply, UPLOAD_TID + 5, missing.length,
                ClipboardArtifact.FORMAT_INTERNAL, crc32Of(missing));
        driveChunks(actor, hostileReply, UPLOAD_TID + 5, missing);
        driveEnd(actor, hostileReply, UPLOAD_TID + 5);
        // H5: declared oversize (the cap check precedes any allocation).
        driveBegin(actor, hostileReply, UPLOAD_TID + 6,
                DeltaConfig.UPLOAD_ARTIFACT_BYTES.get() + 1L,
                ClipboardArtifact.FORMAT_INTERNAL, 0L);
        // H6: unknown format tag.
        driveBegin(actor, hostileReply, UPLOAD_TID + 7, envelope.length, 99, envelopeCrc);
        // H7: data version above the store's (the store is on v2; v1 rides
        // the upgrade path, anything newer is refused).
        byte[] future = ClipboardArtifact.encode(ClipboardArtifact.FORMAT_INTERNAL, 3,
                UPLOAD_ORIGIN.getX(), UPLOAD_ORIGIN.getY(), UPLOAD_ORIGIN.getZ(),
                level.dimension().identifier().toString(), uploadPatch());
        driveBegin(actor, hostileReply, UPLOAD_TID + 8, future.length,
                ClipboardArtifact.FORMAT_INTERNAL, crc32Of(future));
        driveChunks(actor, hostileReply, UPLOAD_TID + 8, future);
        driveEnd(actor, hostileReply, UPLOAD_TID + 8);
        // H8: truncated stream — end sees a partial artifact.
        driveBegin(actor, hostileReply, UPLOAD_TID + 9, envelope.length,
                ClipboardArtifact.FORMAT_INTERNAL, envelopeCrc);
        int chunks = (envelope.length + UPLOAD_CHUNK_BYTES - 1) / UPLOAD_CHUNK_BYTES;
        for (int i = 0; i < chunks / 2; i++) {
            driveChunk(actor, hostileReply, UPLOAD_TID + 9, i, envelope);
        }
        driveEnd(actor, hostileReply, UPLOAD_TID + 9);

        Map<Long, ErrorCode> hostile = new HashMap<>();
        for (S2CClipboardStatus status : hostileReplies) {
            if (status.status() == ClipboardUploadStatus.REJECTED) {
                hostile.put(status.transferId(), status.errorCode());
            }
        }
        Map<Long, ErrorCode> expected = new LinkedHashMap<>();
        expected.put(UPLOAD_TID + 1, ErrorCode.E_MALFORMED);       // sequence skip abort
        expected.put(UPLOAD_TID + 2, ErrorCode.E_BUSY);            // slot contention
        expected.put(UPLOAD_TID + 3, ErrorCode.E_MALFORMED);       // sequence skip
        expected.put(UPLOAD_TID + 4, ErrorCode.E_MALFORMED);       // chunk checksum
        expected.put(UPLOAD_TID + 5, ErrorCode.E_MISSING_BLOCKS);  // registry sweep
        expected.put(UPLOAD_TID + 6, ErrorCode.E_TOO_LARGE);       // declared oversize
        expected.put(UPLOAD_TID + 7, ErrorCode.E_MALFORMED);       // unknown tag
        expected.put(UPLOAD_TID + 8, ErrorCode.E_VERSION);         // data version gate
        expected.put(UPLOAD_TID + 9, ErrorCode.E_MALFORMED);       // truncated stream
        if (!hostile.equals(expected)) {
            fail("upload hostile legs: " + hostile + " (expected " + expected + ")");
            return false;
        }
        uploadHostile = hostile.size();

        // --- slot-free proof + re-store, then the paste-back dispatch ---
        // Every hostile leg freed its transfer, so the default single slot
        // is free again: this begin only succeeds if nothing leaked.
        List<S2CClipboardStatus> proofReplies = new ArrayList<>();
        driveBegin(actor, proofReplies::add, UPLOAD_TID + 10, envelope.length,
                ClipboardArtifact.FORMAT_INTERNAL, envelopeCrc);
        driveChunks(actor, proofReplies::add, UPLOAD_TID + 10, envelope);
        driveEnd(actor, proofReplies::add, UPLOAD_TID + 10);
        S2CClipboardStatus reStored = proofReplies.get(proofReplies.size() - 1);
        if (reStored.status() != ClipboardUploadStatus.ACCEPTED
                || reStored.errorCode() != null) {
            fail("upload slot-free proof: " + proofReplies);
            return false;
        }
        try {
            int rc = server.getCommands().getDispatcher()
                    .execute(UPLOAD_PASTE_COMMAND, clipSource);
            if (rc != 1) {
                fail("upload paste-back dispatch rc=" + rc + " (expected 1)");
                return false;
            }
        } catch (CommandSyntaxException e) {
            fail("upload paste-back dispatch: " + e.getMessage());
            return false;
        }
        return true;
    }

    /**
     * Phase 22: the uploaded clipboard pasted back — the 2×2×2 dirt box
     * landed at the destination through the real command path, proving the
     * upload stored a pasteable §20.7 clipboard end to end.
     */
    private void verifyUploadPasteBack() {
        int dirt = 0;
        for (int dx = 0; dx < 2; dx++) {
            for (int dy = 0; dy < 2; dy++) {
                for (int dz = 0; dz < 2; dz++) {
                    if (level.getBlockState(UPLOAD_DEST.offset(dx, dy, dz)).is(Blocks.DIRT)) {
                        dirt++;
                    }
                }
            }
        }
        uploadPasteOk = dirt == 8;
        if (!uploadPasteOk) {
            fail("upload paste-back: dirt=" + dirt + " (expected 8)");
        }
    }

    /**
     * Phase 22 tail: the blueprint persistence leg (#137, §20.7) through
     * the real command path. Box A (a synthetic container with a
     * non-default payload plus seven dirt cells) gets copied; phases
     * 23–25 then save it under {@code bp-e2e}, replace the in-memory
     * clipboard with a decoy copy, load it back from disk, and paste:
     * the destination must show box A and the container payload must be
     * intact — charge 7 ≠ the default proves the blob rode the disk
     * round-trip.
     */
    private boolean startBlueprintLeg() {
        // Ticket + force-load the leg's column (box A, the decoy and the
        // destination all sit in chunk (15, 15); the phase-21 pattern).
        level.getChunkSource().addTicketWithRadius(TicketType.PLAYER_LOADING,
                new ChunkPos(BP_CHUNK_X, BP_CHUNK_Z), 0);
        level.getChunk(BP_CHUNK_X, BP_CHUNK_Z);
        BlockState synthetic = SyntheticRegistry.SYNTHETIC_CONTAINER.get()
                .defaultBlockState();
        level.setBlock(BP_ORIGIN, synthetic, 0);
        if (!(level.getBlockEntity(BP_ORIGIN) instanceof SyntheticContainerBlockEntity synth)) {
            fail("blueprint leg: synthetic fixture did not materialise at " + BP_ORIGIN);
            return false;
        }
        synth.setCharge(BP_CHARGE);
        synth.setLabel(BP_LABEL);
        BlockState dirt = Blocks.DIRT.defaultBlockState();
        for (int dx = 0; dx <= 1; dx++) {
            for (int dy = 0; dy <= 1; dy++) {
                for (int dz = 0; dz <= 1; dz++) {
                    BlockPos pos = BP_ORIGIN.offset(dx, dy, dz);
                    if (!pos.equals(BP_ORIGIN)) {
                        level.setBlock(pos, dirt, 0);
                    }
                }
            }
        }
        level.setBlock(BP_DECOY, dirt, 0);
        // A fresh capturing source: the leg's key proofs must not see the
        // clipboard leg's accumulated sends (sawKey is cumulative).
        blueprintSource = new CapturingSource(server, level, null, "DeltaE2EBlueprint");
        try {
            int rc = server.getCommands().getDispatcher()
                    .execute(BP_COPY_A_COMMAND, blueprintSource);
            if (rc != 1) {
                fail("blueprint copy A dispatch rc=" + rc + " (expected 1)");
                return false;
            }
        } catch (CommandSyntaxException e) {
            fail("blueprint copy A dispatch: " + e.getMessage());
            return false;
        }
        return true;
    }

    /**
     * Phase 23: the copy landed — save dispatches (synchronous: the
     * store write rides the command path) and its done key must arrive;
     * then the decoy copy dispatches, replacing the in-memory clipboard.
     * A load that does not restore from disk would paste the decoy.
     */
    private boolean verifyBlueprintCopyAndStartSave() {
        if (!blueprintSource.sawKey(COPY_DONE_KEY)) {
            fail("blueprint copy leg: done key missing");
            return false;
        }
        int rc;
        try {
            rc = server.getCommands().getDispatcher()
                    .execute(BP_SAVE_COMMAND, blueprintSource);
        } catch (CommandSyntaxException e) {
            fail("blueprint save dispatch: " + e.getClass().getSimpleName()
                    + " " + e.getMessage() + " cause=" + describeCause(e));
            return false;
        }
        blueprintSaved = rc == 1 && blueprintSource.sawKey(SAVE_DONE_KEY);
        if (!blueprintSaved) {
            fail("blueprint save: rc=" + rc
                    + " done=" + blueprintSource.sawKey(SAVE_DONE_KEY));
            return false;
        }
        try {
            rc = server.getCommands().getDispatcher()
                    .execute(BP_COPY_DECOY_COMMAND, blueprintSource);
        } catch (CommandSyntaxException e) {
            fail("blueprint decoy dispatch: " + e.getClass().getSimpleName()
                    + " " + e.getMessage() + " cause=" + describeCause(e));
            return false;
        }
        if (rc != 1) {
            fail("blueprint decoy copy dispatch rc=" + rc + " (expected 1)");
            return false;
        }
        return true;
    }

    /** Flattens the cause chain of a command exception into one line. */
    private static String describeCause(Throwable t) {
        StringBuilder sb = new StringBuilder();
        for (Throwable c = t.getCause(); c != null && sb.length() < 200;
                c = c.getCause()) {
            if (sb.length() > 0) {
                sb.append(" <- ");
            }
            sb.append(c.getClass().getSimpleName()).append(": ")
                    .append(c.getMessage());
        }
        return sb.toString();
    }

    /**
     * Phase 24: the decoy copy landed (the clipboard now holds one dirt
     * cell) — load dispatches (synchronous: disk read + clipboard
     * replace) and its done key must arrive; then the paste dispatches
     * at the fresh destination.
     */
    private boolean verifyBlueprintLoadAndStartPaste() {
        try {
            int rc = server.getCommands().getDispatcher()
                    .execute(BP_LOAD_COMMAND, blueprintSource);
            blueprintLoaded = rc == 1 && blueprintSource.sawKey(LOAD_DONE_KEY);
            if (!blueprintLoaded) {
                fail("blueprint load: rc=" + rc
                        + " done=" + blueprintSource.sawKey(LOAD_DONE_KEY));
                return false;
            }
            rc = server.getCommands().getDispatcher()
                    .execute(BP_PASTE_COMMAND, blueprintSource);
            if (rc != 1) {
                fail("blueprint paste dispatch rc=" + rc + " (expected 1)");
                return false;
            }
        } catch (CommandSyntaxException e) {
            fail("blueprint load/paste dispatch: " + e.getMessage());
            return false;
        }
        return true;
    }

    /**
     * Phase 25: the paste landed — every destination cell equals its
     * box-A counterpart (paste is additive: the source stays), the
     * paste lifecycle keys arrived, and the destination container kept
     * the saved payload (charge + label): the block-entity blob
     * round-tripped save → disk → load → paste (§4.5 order, #124).
     */
    private void verifyBlueprintLeg() {
        int mismatches = 0;
        for (int dx = 0; dx <= 1; dx++) {
            for (int dy = 0; dy <= 1; dy++) {
                for (int dz = 0; dz <= 1; dz++) {
                    BlockState source = level.getBlockState(BP_ORIGIN.offset(dx, dy, dz));
                    BlockState target = level.getBlockState(BP_DEST.offset(dx, dy, dz));
                    if (!source.equals(target)) {
                        mismatches++;
                    }
                }
            }
        }
        blueprintPasteOk = mismatches == 0
                && blueprintSource.sawKey(PASTE_ACCEPTED_KEY)
                && blueprintSource.sawKey(PASTE_COMPLETED_KEY);
        if (!blueprintPasteOk) {
            fail("blueprint paste leg: mismatches=" + mismatches
                    + " accepted=" + blueprintSource.sawKey(PASTE_ACCEPTED_KEY)
                    + " completed=" + blueprintSource.sawKey(PASTE_COMPLETED_KEY));
        }
        blueprintBeMatch = level.getBlockEntity(BP_DEST)
                instanceof SyntheticContainerBlockEntity be
                && be.getCharge() == BP_CHARGE
                && be.getLabel().equals(BP_LABEL);
        if (!blueprintBeMatch) {
            fail("blueprint paste leg: the block entity payload did not survive"
                    + " the disk round-trip");
        }
    }

    /**
     * Phase 25 tail: the #144 tool-gate leg (§19.4). Box A's column is
     * ticketed here and the four leg players fabricate in one breath.
     * The denial leg is synchronous — a refused fill submits no job — so
     * its rc, keys and untouched box are verified here; the granted fill
     * then dispatches, and phase 26 drains its job.
     */
    private boolean startToolLeg() {
        level.getChunkSource().addTicketWithRadius(TicketType.PLAYER_LOADING,
                new ChunkPos(TOOL_CHUNK_X, TOOL_CHUNK_Z), 0);
        level.getChunk(TOOL_CHUNK_X, TOOL_CHUNK_Z);
        for (int x = 0; x <= TOOL_SPAN; x++) {
            for (int y = 0; y <= TOOL_SPAN; y++) {
                for (int z = 0; z <= TOOL_SPAN; z++) {
                    BlockPos pos = TOOL_A_MIN.offset(x, y, z);
                    toolDenySnapshot.put(pos, level.getBlockState(pos));
                }
            }
        }
        ServerPlayer toolDenyPlayer;
        ServerPlayer toolGrantPlayer;
        ServerPlayer toolCapPlayer;
        ServerPlayer bypassPlayer;
        try {
            toolDenyPlayer = new NodePlayer(server, level, TOOL_DENY_UUID, "DeltaE2EToolDeny",
                    BASE_NODE_PERMISSIONS);
            toolGrantPlayer = new NodePlayer(server, level, TOOL_GRANT_UUID, "DeltaE2EToolGrant");
            toolCapPlayer = new NodePlayer(server, level, TOOL_CAP_UUID, "DeltaE2EToolCap");
            bypassPlayer = new NodePlayer(server, level, TOOL_BYPASS_UUID, "DeltaE2EBypass",
                    BYPASS_PERMISSIONS);
        } catch (RuntimeException e) {
            fail("tool leg player fabrication: " + e);
            return false;
        }
        toolDenySource = new CapturingSource(server, level, toolDenyPlayer, "DeltaE2EToolDeny");
        toolGrantSource = new CapturingSource(server, level, toolGrantPlayer,
                "DeltaE2EToolGrant");
        toolCapSource = new CapturingSource(server, level, toolCapPlayer, "DeltaE2EToolCap");
        bypassSource = new CapturingSource(server, level, bypassPlayer, "DeltaE2EBypass");
        try {
            toolDenyRc = server.getCommands().getDispatcher()
                    .execute(TOOL_DENY_FILL_COMMAND, toolDenySource);
        } catch (CommandSyntaxException e) {
            fail("tool denial dispatch: " + e);
            return false;
        }
        // The refused fill must have changed NOTHING in box A — the
        // refused leg's full-state pattern (#47).
        int touched = 0;
        for (Map.Entry<BlockPos, BlockState> entry : toolDenySnapshot.entrySet()) {
            if (!level.getBlockState(entry.getKey()).equals(entry.getValue())) {
                touched++;
            }
        }
        toolDenyUntouched = touched == 0;
        toolDenyMessage = toolDenySource.sawKey(REFUSED_KEY);
        toolDenyHint = toolDenySource.sawKey(REFUSAL_HINT_KEY);
        if (!(toolDenyRc == 0 && toolDenyUntouched && toolDenyMessage && toolDenyHint)) {
            fail("tool denial leg: rc=" + toolDenyRc + " touched=" + touched
                    + " message=" + toolDenyMessage + " hint=" + toolDenyHint);
            return false;
        }
        try {
            toolGrantRc = server.getCommands().getDispatcher()
                    .execute(TOOL_GRANT_FILL_COMMAND, toolGrantSource);
        } catch (CommandSyntaxException e) {
            fail("tool grant dispatch: " + e);
            return false;
        }
        if (toolGrantRc != 1) {
            fail("tool grant fill rc=" + toolGrantRc + " (expected 1)");
            return false;
        }
        return true;
    }

    /**
     * Phase 26: the granted fill landed — every box A cell is gold (the
     * denial leg left the box untouched, so gold here is the grant's
     * work). Then the cap/bypass sub-leg dispatches.
     */
    private boolean verifyToolGrantAndStartBypass() {
        int mismatches = 0;
        for (int x = 0; x <= TOOL_SPAN; x++) {
            for (int y = 0; y <= TOOL_SPAN; y++) {
                for (int z = 0; z <= TOOL_SPAN; z++) {
                    if (!level.getBlockState(TOOL_A_MIN.offset(x, y, z)).is(Blocks.GOLD_BLOCK)) {
                        mismatches++;
                    }
                }
            }
        }
        toolGrantOk = mismatches == 0;
        if (!toolGrantOk) {
            fail("tool grant leg: box A mismatches=" + mismatches);
            return false;
        }
        return startBypassLeg();
    }

    /**
     * The volume-cap control and the bypass dispatches (#144, §19.4
     * limits config + node grants). The cap is lowered at runtime —
     * {@code ConfigValue.set} writes the loaded config and drops the
     * cache — so box B (512 cells) overflows it: the control player (no
     * bypass node) must be refused E_TOO_LARGE, the bypass player (node
     * grant) must be admitted. The cap is restored the moment both
     * dispatches are in, so the lowered window never outlives the leg.
     */
    private boolean startBypassLeg() {
        int originalCap = DeltaConfig.MAX_SELECTION_BLOCKS.getAsInt();
        DeltaConfig.MAX_SELECTION_BLOCKS.set(BYPASS_TEST_CAP);
        DeltaConfig.MAX_SELECTION_BLOCKS.clearCache();
        try {
            try {
                toolCapRc = server.getCommands().getDispatcher()
                        .execute(TOOL_CAP_COMMAND, toolCapSource);
            } catch (CommandSyntaxException e) {
                fail("cap control dispatch: " + e);
                return false;
            }
            toolCapMessage = toolCapSource.sawKey(TOO_LARGE_KEY);
            toolCapHint = toolCapSource.sawKey(TOO_LARGE_HINT_KEY);
            if (!(toolCapRc == 0 && toolCapMessage && toolCapHint)) {
                fail("cap control leg: rc=" + toolCapRc + " message=" + toolCapMessage
                        + " hint=" + toolCapHint);
                return false;
            }
            bypassFillRc = server.getCommands().getDispatcher()
                    .execute(TOOL_BYPASS_COMMAND, bypassSource);
        } catch (CommandSyntaxException e) {
            fail("bypass dispatch: " + e);
            return false;
        } finally {
            DeltaConfig.MAX_SELECTION_BLOCKS.set(originalCap);
            DeltaConfig.MAX_SELECTION_BLOCKS.clearCache();
        }
        if (bypassFillRc != 1) {
            fail("bypass fill rc=" + bypassFillRc + " (expected 1)");
            return false;
        }
        return true;
    }

    /**
     * Phase 27: the bypass fill landed — every box B cell is gold: the
     * limits-bypass node carried the over-cap selection through
     * admission (#144, §19.4), past the cap that refused the control.
     */
    private boolean verifyBypassLeg() {
        int mismatches = 0;
        for (int x = 0; x <= TOOL_SPAN; x++) {
            for (int y = 0; y <= TOOL_SPAN; y++) {
                for (int z = 0; z <= TOOL_SPAN; z++) {
                    if (!level.getBlockState(TOOL_B_MIN.offset(x, y, z)).is(Blocks.GOLD_BLOCK)) {
                        mismatches++;
                    }
                }
            }
        }
        bypassOk = mismatches == 0;
        if (!bypassOk) {
            fail("bypass leg: box B mismatches=" + mismatches);
            return false;
        }
        return true;
    }

    /**
     * Phase 27 tail: the #145 protection leg (§19.8). Enable the built-in
     * spawn adapter at runtime ({@code ConfigValue.set} + cache drop — the
     * same seam as #144's cap leg), relocate the respawn data so the
     * radius-16 square covers box C, and set the radius explicitly
     * (deterministic across runners — never reads the server.properties
     * default). The deny dispatch is synchronous — a refused fill submits
     * no job — so its rc, keys and untouched box are verified here; the
     * regions-bypass player's fill then dispatches, and phase 28 drains
     * its job. Everything is restored the moment both dispatches are in,
     * so the protected window never outlives the leg.
     */
    private boolean startProtectionLeg() {
        if (!(server instanceof DedicatedServer dedicated)) {
            fail("protection leg: the server is not dedicated (spawn protection is "
                    + "dedicated-only)");
            return false;
        }
        level.getChunkSource().addTicketWithRadius(TicketType.PLAYER_LOADING,
                new ChunkPos(TOOL_CHUNK2_X, TOOL_CHUNK2_Z), 0);
        level.getChunk(TOOL_CHUNK2_X, TOOL_CHUNK2_Z);
        for (int x = 0; x <= TOOL_SPAN; x++) {
            for (int y = 0; y <= TOOL_SPAN; y++) {
                for (int z = 0; z <= TOOL_SPAN; z++) {
                    BlockPos pos = TOOL_C_MIN.offset(x, y, z);
                    protectionDenySnapshot.put(pos, level.getBlockState(pos));
                }
            }
        }
        ServerPlayer protectionDenyPlayer;
        ServerPlayer protectionBypassPlayer;
        try {
            protectionDenyPlayer = new NodePlayer(server, level, PROTECTION_DENY_UUID,
                    "DeltaE2EProtectionDeny");
            protectionBypassPlayer = new NodePlayer(server, level, PROTECTION_BYPASS_UUID,
                    "DeltaE2EProtectionBypass", PROTECTION_BYPASS_PERMISSIONS);
        } catch (RuntimeException e) {
            fail("protection leg player fabrication: " + e);
            return false;
        }
        // Fresh capture source per dispatch: the deny classification must
        // not see the earlier legs' keys (the sweep-harness lesson).
        CapturingSource protectionDenySource = new CapturingSource(server, level,
                protectionDenyPlayer, "DeltaE2EProtectionDeny");
        CapturingSource protectionBypassSource = new CapturingSource(server, level,
                protectionBypassPlayer, "DeltaE2EProtectionBypass");
        boolean originalSpawnEnabled = DeltaConfig.PROTECTION_SPAWN_ENABLED.get();
        protectionOldRespawn = level.getRespawnData();
        protectionOldRadius = dedicated.spawnProtectionRadius();
        DeltaConfig.PROTECTION_SPAWN_ENABLED.set(true);
        DeltaConfig.PROTECTION_SPAWN_ENABLED.clearCache();
        dedicated.setSpawnProtectionRadius(PROTECTION_RADIUS);
        level.setRespawnData(LevelData.RespawnData.of(
                level.dimension(), PROTECTION_RESPAWN, 0f, 0f));
        try {
            try {
                int denyRc;
                try {
                    denyRc = server.getCommands().getDispatcher()
                            .execute(PROTECTION_DENY_COMMAND, protectionDenySource);
                } catch (CommandSyntaxException e) {
                    fail("spawn deny dispatch: " + e);
                    return false;
                }
                int touched = 0;
                for (Map.Entry<BlockPos, BlockState> entry
                        : protectionDenySnapshot.entrySet()) {
                    if (!level.getBlockState(entry.getKey()).equals(entry.getValue())) {
                        touched++;
                    }
                }
                spawnDenyUntouched = touched == 0;
                spawnDenyMessage = protectionDenySource.sawKey(PROTECTED_KEY);
                spawnDenyHint = protectionDenySource.sawKey(PROTECTED_HINT_KEY);
                if (!(denyRc == 0 && spawnDenyUntouched && spawnDenyMessage
                        && spawnDenyHint)) {
                    fail("spawn deny leg: rc=" + denyRc + " touched=" + touched
                            + " message=" + spawnDenyMessage + " hint=" + spawnDenyHint);
                    return false;
                }
                int bypassRc;
                try {
                    bypassRc = server.getCommands().getDispatcher()
                            .execute(PROTECTION_BYPASS_COMMAND, protectionBypassSource);
                } catch (CommandSyntaxException e) {
                    fail("protection bypass dispatch: " + e);
                    return false;
                }
                if (bypassRc != 1) {
                    fail("protection bypass fill rc=" + bypassRc + " (expected 1)");
                    return false;
                }
            } finally {
                // Restore everything: the protected window never outlives
                // the leg (#144 cap-leg discipline).
                DeltaConfig.PROTECTION_SPAWN_ENABLED.set(originalSpawnEnabled);
                DeltaConfig.PROTECTION_SPAWN_ENABLED.clearCache();
                dedicated.setSpawnProtectionRadius(protectionOldRadius);
                level.setRespawnData(protectionOldRespawn);
            }
        } catch (RuntimeException e) {
            fail("protection leg: " + e);
            return false;
        }
        return true;
    }

    /**
     * Phase 28: the regions-bypass fill landed — every box C cell is
     * gold: the bypass.regions node carried the selection through the
     * spawn-protected region (#145, §19.8/§19.4). The deny leg already
     * proved the square refuses a non-bypass player with E_PROTECTED and
     * leaves box C untouched.
     */
    private void verifyProtectionLeg() {
        int mismatches = 0;
        for (int x = 0; x <= TOOL_SPAN; x++) {
            for (int y = 0; y <= TOOL_SPAN; y++) {
                for (int z = 0; z <= TOOL_SPAN; z++) {
                    if (!level.getBlockState(TOOL_C_MIN.offset(x, y, z)).is(Blocks.GOLD_BLOCK)) {
                        mismatches++;
                    }
                }
            }
        }
        spawnBypassOk = mismatches == 0;
        if (!spawnBypassOk) {
            fail("protection bypass leg: box C mismatches=" + mismatches);
        }
    }

    /**
     * Phase 28 tail: the #146 admin leg's target — a fresh node player
     * fills box D (4×4×4 gold), recording one history entry under its
     * UUID. The dispatch is synchronous (rc=1 submits the job); phase
     * 29 drains it and runs the admin rows. Same chunk column, same
     * ticket discipline as every prior leg.
     */
    private boolean startAdminTargetLeg() {
        level.getChunkSource().addTicketWithRadius(TicketType.PLAYER_LOADING,
                new ChunkPos(TOOL_CHUNK2_X, TOOL_CHUNK2_Z), 0);
        level.getChunk(TOOL_CHUNK2_X, TOOL_CHUNK2_Z);
        adminTargetSnapshot.clear();
        for (int x = 0; x <= ADMIN_SPAN; x++) {
            for (int y = 0; y <= ADMIN_SPAN; y++) {
                for (int z = 0; z <= ADMIN_SPAN; z++) {
                    BlockPos pos = ADMIN_TARGET_MIN.offset(x, y, z);
                    adminTargetSnapshot.put(pos, level.getBlockState(pos));
                }
            }
        }
        ServerPlayer target;
        try {
            target = new NodePlayer(server, level, ADMIN_TARGET_UUID, "DeltaE2EAdminTarget");
        } catch (RuntimeException e) {
            fail("admin target player fabrication: " + e);
            return false;
        }
        // Fresh capture source per dispatch: each leg's assertions must
        // see only its own keys (the sweep-harness lesson).
        CapturingSource source = new CapturingSource(server, level, target,
                "DeltaE2EAdminTarget");
        int rc;
        try {
            rc = server.getCommands().getDispatcher()
                    .execute(ADMIN_TARGET_FILL_COMMAND, source);
        } catch (CommandSyntaxException e) {
            fail("admin target dispatch: " + e);
            return false;
        }
        if (rc != 1) {
            fail("admin target fill rc=" + rc + " (expected 1)");
            return false;
        }
        return true;
    }

    /**
     * Phase 29: the #146 admin rows — console first (§19.5 trusted
     * operator channel: CONSOLE_FACTS passes the admin tier), then the
     * history rows over the target's UUID: inspect, the node-path pass,
     * the level-0 deny, and finally the undo submission (phase 30
     * drains its job, phase 31 proves the purge). A fresh capture
     * source per dispatch — the negative assertions (deny, purge) must
     * not see earlier legs' keys.
     */
    private void runAdminLegs() {
        CapturingSource queueSource = new CapturingSource(server, level, null,
                "DeltaE2EAdminQueue");
        adminQueueOk = dispatchAdmin("edit admin queue", queueSource) == 1
                && queueSource.sawKey(ADMIN_QUEUE_EMPTY_KEY);
        if (!adminQueueOk) {
            fail("admin queue leg: empty-key missing");
        }
        CapturingSource metricsSource = new CapturingSource(server, level, null,
                "DeltaE2EAdminMetrics");
        adminMetricsOk = dispatchAdmin("edit admin metrics", metricsSource) == 1
                && metricsSource.sawKey(ADMIN_METRICS_THROUGHPUT_KEY);
        if (!adminMetricsOk) {
            fail("admin metrics leg: throughput line missing");
        }
        CapturingSource auditSource = new CapturingSource(server, level, null,
                "DeltaE2EAdminAudit");
        adminAuditOk = dispatchAdmin("edit admin audit 20", auditSource) == 1
                && auditSource.sawKey(ADMIN_AUDIT_ENTRY_KEY);
        if (!adminAuditOk) {
            fail("admin audit leg: ring query returned no entries");
        }
        adminReloadOk = adminReloadLeg();
        String target = ADMIN_TARGET_UUID.toString();
        CapturingSource inspectSource = new CapturingSource(server, level, null,
                "DeltaE2EAdminInspect");
        adminHistoryOk = dispatchAdmin("edit admin history " + target, inspectSource) == 1
                && inspectSource.sawKey(ADMIN_HISTORY_ENTRY_KEY);
        if (!adminHistoryOk) {
            fail("admin history inspect leg: entry line missing");
        }
        ServerPlayer nodePlayer;
        try {
            nodePlayer = new NodePlayer(server, level, ADMIN_NODE_UUID, "DeltaE2EAdminNode",
                    ADMIN_HISTORY_PERMISSIONS);
        } catch (RuntimeException e) {
            fail("admin node player fabrication: " + e);
            return;
        }
        CapturingSource nodeSource = new CapturingSource(server, level, nodePlayer,
                "DeltaE2EAdminNode");
        adminNodeOk = dispatchAdmin("edit admin history " + target, nodeSource) == 1
                && nodeSource.sawKey(ADMIN_HISTORY_ENTRY_KEY);
        if (!adminNodeOk) {
            fail("admin node leg: the history.others node did not carry the row");
        }
        ServerPlayer denyPlayer;
        try {
            denyPlayer = new NodePlayer(server, level, ADMIN_DENY_UUID, "DeltaE2EAdminDeny");
        } catch (RuntimeException e) {
            fail("admin deny player fabrication: " + e);
            return;
        }
        CapturingSource denySource = new CapturingSource(server, level, denyPlayer,
                "DeltaE2EAdminDeny");
        CapturingSource denyQueueSource = new CapturingSource(server, level, denyPlayer,
                "DeltaE2EAdminDenyQueue");
        adminDenyOk = dispatchAdmin("edit admin history " + target, denySource) == 0
                && denySource.sawKey(REFUSED_KEY) && denySource.sawKey(REFUSAL_HINT_KEY)
                && dispatchAdmin("edit admin queue", denyQueueSource) == 0
                && denyQueueSource.sawKey(REFUSED_KEY);
        if (!adminDenyOk) {
            fail("admin deny leg: the level-0 player was not refused");
        }
        CapturingSource undoSource = new CapturingSource(server, level, null,
                "DeltaE2EAdminUndo");
        adminUndoSubmitted = dispatchAdmin("edit admin history " + target + " undo 1",
                undoSource) == 1;
        if (!adminUndoSubmitted) {
            fail("admin undo leg: submission rc != 1");
        }
    }

    /**
     * The reload leg: flip requests_per_second on disk (5 → 7), reload
     * through the admin row, assert the running config took it, then
     * restore the file and reload again — the baseline must be back
     * for every later leg (#144 cap-leg discipline: no mutation
     * outlives its leg).
     */
    private boolean adminReloadLeg() {
        Path configFile = FMLPaths.CONFIGDIR.get().resolve(DeltaMod.DELTA_COMMON_CONFIG_FILE);
        byte[] original;
        try {
            original = Files.readAllBytes(configFile);
        } catch (IOException e) {
            fail("admin reload leg: config unreadable: " + e);
            return false;
        }
        String content = new String(original, StandardCharsets.UTF_8);
        if (!content.contains("requests_per_second = 5")) {
            fail("admin reload leg: baseline drift (no 'requests_per_second = 5')");
            return false;
        }
        try {
            Files.writeString(configFile, content.replace("requests_per_second = 5",
                    "requests_per_second = 7"), StandardCharsets.UTF_8);
            int rc = dispatchAdmin("edit admin reload", new CapturingSource(server, level, null,
                    "DeltaE2EAdminReload"));
            boolean applied = rc == 1 && DeltaConfig.REQUESTS_PER_SECOND.getAsInt() == 7;
            // Malformed file: the parse must fail BEFORE anything touches
            // the running config — the applied 7 stands, rc 0 (#146).
            Files.writeString(configFile, "[general\nrequests_per_second = = 7\n",
                    StandardCharsets.UTF_8);
            int badRc = dispatchAdmin("edit admin reload", new CapturingSource(server, level,
                    null, "DeltaE2EAdminReloadBad"));
            boolean badStood = badRc == 0 && DeltaConfig.REQUESTS_PER_SECOND.getAsInt() == 7;
            Files.write(configFile, original);
            int restoreRc = dispatchAdmin("edit admin reload",
                    new CapturingSource(server, level, null, "DeltaE2EAdminReloadRestore"));
            boolean restored = restoreRc == 1 && DeltaConfig.REQUESTS_PER_SECOND.getAsInt() == 5;
            if (!applied || !badStood || !restored) {
                fail("admin reload leg: applied=" + applied + " badStood=" + badStood
                        + " restored=" + restored);
            }
            return applied && badStood && restored;
        } catch (IOException e) {
            fail("admin reload leg: " + e);
            return false;
        }
    }

    /** Dispatches one admin command; a syntax exception records the failure, returns -1. */
    private int dispatchAdmin(String command, CapturingSource source) {
        try {
            return server.getCommands().getDispatcher().execute(command, source);
        } catch (CommandSyntaxException e) {
            fail("admin dispatch '" + command + "': " + e);
            return -1;
        }
    }

    /**
     * Phase 30: the admin undo landed — box D is exactly as the target
     * player left it before the fill (restored through the §8.3
     * conflict-free path), and the history entry was consumed at
     * acceptance. The target then fills again: the purge leg needs a
     * fresh entry to prove §25.4's history half removes something.
     */
    private void verifyAdminUndoLeg() {
        int unrestored = 0;
        for (Map.Entry<BlockPos, BlockState> entry : adminTargetSnapshot.entrySet()) {
            if (!level.getBlockState(entry.getKey()).equals(entry.getValue())) {
                unrestored++;
            }
        }
        adminUndoOk = adminUndoSubmitted && unrestored == 0;
        if (!adminUndoOk) {
            fail("admin undo leg: submitted=" + adminUndoSubmitted
                    + " unrestored=" + unrestored);
        }
    }

    /** The second target fill of phase 30's tail — one fresh history entry. */
    private boolean startAdminSecondFill() {
        ServerPlayer target;
        try {
            target = new NodePlayer(server, level, ADMIN_TARGET_UUID, "DeltaE2EAdminTarget");
        } catch (RuntimeException e) {
            fail("admin second-fill player fabrication: " + e);
            return false;
        }
        CapturingSource source = new CapturingSource(server, level, target,
                "DeltaE2EAdminTarget");
        int rc;
        try {
            rc = server.getCommands().getDispatcher()
                    .execute(ADMIN_TARGET_FILL_COMMAND, source);
        } catch (CommandSyntaxException e) {
            fail("admin second-fill dispatch: " + e);
            return false;
        }
        if (rc != 1) {
            fail("admin second fill rc=" + rc + " (expected 1)");
            return false;
        }
        return true;
    }

    /**
     * Phase 31: the purge leg (§25.4) — inspect shows the target one
     * entry, purge removes history AND audit records in one action,
     * inspect answers the empty key, the ring query no longer shows
     * the target's records, and the audit FILE on disk carries none
     * either (the purge rewrites the rotation family). Other actors'
     * records survive: the file exists and is non-empty.
     */
    private void verifyAdminPurgeLeg() {
        String target = ADMIN_TARGET_UUID.toString();
        String marker = "actor=" + target + " (";
        CapturingSource inspectSource = new CapturingSource(server, level, null,
                "DeltaE2EAdminInspectBefore");
        boolean entryKey = dispatchAdmin("edit admin history " + target, inspectSource) == 1
                && inspectSource.sawKey(ADMIN_HISTORY_ENTRY_KEY);
        CapturingSource purgeSource = new CapturingSource(server, level, null,
                "DeltaE2EAdminPurge");
        boolean purgeRc = dispatchAdmin("edit admin history " + target + " purge",
                purgeSource) == 1;
        CapturingSource afterSource = new CapturingSource(server, level, null,
                "DeltaE2EAdminInspectAfter");
        boolean emptyKey = dispatchAdmin("edit admin history " + target, afterSource) == 1
                && afterSource.sawKey(ADMIN_HISTORY_EMPTY_KEY);
        CapturingSource auditSource = new CapturingSource(server, level, null,
                "DeltaE2EAdminAuditAfter");
        int auditRc = dispatchAdmin("edit admin audit 200", auditSource);
        boolean auditClean = auditRc == 1 && !auditSource.sawKey(marker);
        adminPurgeOk = entryKey && purgeRc && emptyKey && auditClean;
        if (!adminPurgeOk) {
            fail("admin purge leg: entryKey=" + entryKey + " purgeRc=" + purgeRc
                    + " emptyKey=" + emptyKey + " auditClean=" + auditClean);
        }
        Path auditFile = FMLPaths.GAMEDIR.get().resolve("logs").resolve("delta-audit.log");
        try {
            adminFileOk = Files.exists(auditFile) && Files.size(auditFile) > 0
                    && !Files.readString(auditFile, StandardCharsets.UTF_8).contains(marker);
        } catch (IOException e) {
            adminFileOk = false;
            fail("admin audit file leg: " + e);
            return;
        }
        if (!adminFileOk) {
            fail("admin audit file leg: missing, empty, or leaked the target marker");
        }
    }

    /**
     * Phase 31 tail → 32 (#147): the fake claim mod's leg. The deny
     * dispatch is synchronous — a level-0 node player's fill into the
     * claimed box is refused {@code E_PROTECTED} with message+hint, the
     * box stays untouched, and the rejection lands in the audit trail
     * with the typed code. The regions-bypass player's fill of the SAME
     * box is what phase 32 drains; its grant set is #145's
     * {@code PROTECTION_BYPASS_PERMISSIONS} (base + tool.fill +
     * editor.bypass.regions).
     */
    private boolean startClaimLeg() {
        level.getChunkSource().addTicketWithRadius(TicketType.PLAYER_LOADING,
                new ChunkPos(CLAIM_CHUNK_X, CLAIM_CHUNK_Z), 0);
        level.getChunk(CLAIM_CHUNK_X, CLAIM_CHUNK_Z);
        claimSnapshot.clear();
        for (int x = 0; x <= CLAIM_SPAN; x++) {
            for (int y = 0; y <= CLAIM_SPAN; y++) {
                for (int z = 0; z <= CLAIM_SPAN; z++) {
                    BlockPos pos = CLAIM_MIN.offset(x, y, z);
                    claimSnapshot.put(pos, level.getBlockState(pos));
                }
            }
        }
        ServerPlayer denyPlayer;
        ServerPlayer bypassPlayer;
        try {
            denyPlayer = new NodePlayer(server, level, CLAIM_DENY_UUID, "DeltaE2EClaimDeny");
            bypassPlayer = new NodePlayer(server, level, CLAIM_BYPASS_UUID, "DeltaE2EClaimBypass",
                    PROTECTION_BYPASS_PERMISSIONS);
        } catch (RuntimeException e) {
            fail("claim leg player fabrication: " + e);
            return false;
        }
        // Fresh capture source per dispatch: the deny classification must
        // not see the earlier legs' keys (the sweep-harness lesson).
        CapturingSource denySource = new CapturingSource(server, level, denyPlayer,
                "DeltaE2EClaimDeny");
        int denyRc;
        try {
            denyRc = server.getCommands().getDispatcher()
                    .execute(CLAIM_FILL_COMMAND, denySource);
        } catch (CommandSyntaxException e) {
            fail("claim deny dispatch: " + e);
            return false;
        }
        int touched = 0;
        for (Map.Entry<BlockPos, BlockState> entry : claimSnapshot.entrySet()) {
            if (!level.getBlockState(entry.getKey()).equals(entry.getValue())) {
                touched++;
            }
        }
        boolean message = denySource.sawKey(PROTECTED_KEY);
        boolean hint = denySource.sawKey(PROTECTED_HINT_KEY);
        claimDenyOk = denyRc == 0 && touched == 0 && message && hint;
        if (!claimDenyOk) {
            fail("claim deny leg: rc=" + denyRc + " touched=" + touched + " message=" + message
                    + " hint=" + hint);
            return false;
        }
        // The refusal is audited: one record carrying this actor's marker
        // AND the typed code (§25.3).
        claimAuditOk = auditLineHas("actor=" + CLAIM_DENY_UUID + " (", "E_PROTECTED");
        if (!claimAuditOk) {
            fail("claim audit leg: no rejected record for the actor");
            return false;
        }
        CapturingSource bypassSource = new CapturingSource(server, level, bypassPlayer,
                "DeltaE2EClaimBypass");
        int bypassRc;
        try {
            bypassRc = server.getCommands().getDispatcher()
                    .execute(CLAIM_FILL_COMMAND, bypassSource);
        } catch (CommandSyntaxException e) {
            fail("claim bypass dispatch: " + e);
            return false;
        }
        if (bypassRc != 1) {
            fail("claim bypass fill rc=" + bypassRc + " (expected 1)");
            return false;
        }
        return true;
    }

    /** True when one audit-file line carries both fragments (§25.3). */
    private static boolean auditLineHas(String marker, String content) {
        Path auditFile = FMLPaths.GAMEDIR.get().resolve("logs").resolve("delta-audit.log");
        try {
            for (String line : Files.readAllLines(auditFile, StandardCharsets.UTF_8)) {
                if (line.contains(marker) && line.contains(content)) {
                    return true;
                }
            }
        } catch (IOException e) {
            return false;
        }
        return false;
    }

    /**
     * Phase 32 (#147): the regions-bypass fill landed — every claimed-box
     * cell is gold through the fake claim mod's region. Then the §25.3
     * flag, the admin rows against the scenario, the history inspect and
     * the §25.4 purge — all synchronous, one phase.
     */
    private void verifyClaimLeg() {
        int mismatches = 0;
        for (int x = 0; x <= CLAIM_SPAN; x++) {
            for (int y = 0; y <= CLAIM_SPAN; y++) {
                for (int z = 0; z <= CLAIM_SPAN; z++) {
                    if (!level.getBlockState(CLAIM_MIN.offset(x, y, z)).is(Blocks.GOLD_BLOCK)) {
                        mismatches++;
                    }
                }
            }
        }
        claimBypassOk = mismatches == 0;
        if (!claimBypassOk) {
            fail("claim bypass leg: box mismatches=" + mismatches);
        }
        // §25.3: the accepted record for THIS actor carries the bypass
        // flag (granted AND the region check would have refused).
        claimFlagOk = auditLineHas("actor=" + CLAIM_BYPASS_UUID + " (", "bypassUsed=regions");
        if (!claimFlagOk) {
            fail("claim flag leg: no accepted record with bypassUsed=regions");
        }
        // The admin rows against the scenario (console: CONSOLE_FACTS
        // passes the admin tier — §19.5's trusted channel).
        CapturingSource queueSource = new CapturingSource(server, level, null,
                "DeltaE2EClaimQueue");
        CapturingSource metricsSource = new CapturingSource(server, level, null,
                "DeltaE2EClaimMetrics");
        CapturingSource auditSource = new CapturingSource(server, level, null,
                "DeltaE2EClaimAudit");
        claimRowsOk = dispatchAdmin("edit admin queue", queueSource) == 1
                && dispatchAdmin("edit admin metrics", metricsSource) == 1
                && dispatchAdmin("edit admin audit 100", auditSource) == 1;
        if (!claimRowsOk) {
            fail("claim rows leg: a row did not answer");
        }
        // §25.3 history: the accepted job left an entry for the bypass actor.
        String target = CLAIM_BYPASS_UUID.toString();
        CapturingSource inspectSource = new CapturingSource(server, level, null,
                "DeltaE2EClaimInspect");
        claimHistoryOk = dispatchAdmin("edit admin history " + target, inspectSource) == 1
                && inspectSource.sawKey(ADMIN_HISTORY_ENTRY_KEY);
        if (!claimHistoryOk) {
            fail("claim history leg: the accepted job left no entry");
        }
        // §25.4 purge: the history stack AND the audit records go.
        CapturingSource purgeSource = new CapturingSource(server, level, null,
                "DeltaE2EClaimPurge");
        boolean purgeRc = dispatchAdmin("edit admin history " + target + " purge",
                purgeSource) == 1;
        CapturingSource afterSource = new CapturingSource(server, level, null,
                "DeltaE2EClaimInspectAfter");
        boolean emptyKey = dispatchAdmin("edit admin history " + target, afterSource) == 1
                && afterSource.sawKey(ADMIN_HISTORY_EMPTY_KEY);
        String marker = "actor=" + target + " (";
        CapturingSource auditAfter = new CapturingSource(server, level, null,
                "DeltaE2EClaimAuditAfter");
        int auditRc = dispatchAdmin("edit admin audit 200", auditAfter);
        boolean ringClean = auditRc == 1 && !auditAfter.sawKey(marker);
        claimPurgeOk = purgeRc && emptyKey && ringClean;
        if (!claimPurgeOk) {
            fail("claim purge leg: purgeRc=" + purgeRc + " emptyKey=" + emptyKey
                    + " ringClean=" + ringClean);
        }
        Path auditFile = FMLPaths.GAMEDIR.get().resolve("logs").resolve("delta-audit.log");
        try {
            claimFileOk = Files.exists(auditFile) && Files.size(auditFile) > 0
                    && !Files.readString(auditFile, StandardCharsets.UTF_8).contains(marker);
        } catch (IOException e) {
            claimFileOk = false;
            fail("claim audit file leg: " + e);
            return;
        }
        if (!claimFileOk) {
            fail("claim audit file leg: missing, empty, or leaked the marker");
        }
    }

    /**
     * The synthetic internal artifact (§20.3 patch in a §20.7 envelope):
     * a 2×2×2 dirt box at the upload origin, everything else KEEP. The
     * data version is 1, one below the store's (package-private v2): the
     * transfer accepts it and upgrades the record in memory (#137).
     */
    private byte[] uploadEnvelope() {
        return ClipboardArtifact.encode(ClipboardArtifact.FORMAT_INTERNAL, 1,
                UPLOAD_ORIGIN.getX(), UPLOAD_ORIGIN.getY(), UPLOAD_ORIGIN.getZ(),
                level.dimension().identifier().toString(), uploadPatch());
    }

    /** The hostile missing-mods artifact: a real block id from a fake namespace. */
    private byte[] missingModsEnvelope() {
        int[] refs = new int[SectionDelta.SECTION_VOLUME];
        Arrays.fill(refs, -1);
        refs[0] = 0;
        Patch patch = Patch.of(new BlockDescriptor[] {BlockDescriptor.of("nosuchmod:foo")},
                List.of(SectionDelta.fromDescriptorRefs(12, -4, 12, refs)));
        return ClipboardArtifact.encode(ClipboardArtifact.FORMAT_INTERNAL, 1,
                UPLOAD_ORIGIN.getX(), UPLOAD_ORIGIN.getY(), UPLOAD_ORIGIN.getZ(),
                level.dimension().identifier().toString(), patch);
    }

    /** The upload patch: 2×2×2 dirt, section-local layout (§21.1) like the capture. */
    private Patch uploadPatch() {
        int sx = UPLOAD_ORIGIN.getX() >> 4;
        int sy = UPLOAD_ORIGIN.getY() >> 4;
        int sz = UPLOAD_ORIGIN.getZ() >> 4;
        int[] refs = new int[SectionDelta.SECTION_VOLUME];
        Arrays.fill(refs, -1);
        for (int dx = 0; dx < 2; dx++) {
            for (int dy = 0; dy < 2; dy++) {
                for (int dz = 0; dz < 2; dz++) {
                    int lx = UPLOAD_ORIGIN.getX() - (sx << 4) + dx;
                    int ly = UPLOAD_ORIGIN.getY() - (sy << 4) + dy;
                    int lz = UPLOAD_ORIGIN.getZ() - (sz << 4) + dz;
                    refs[(ly << 8) | (lz << 4) | lx] = 0;
                }
            }
        }
        return Patch.of(new BlockDescriptor[] {BlockDescriptor.of("minecraft:dirt")},
                List.of(SectionDelta.fromDescriptorRefs(sx, sy, sz, refs)));
    }

    /** Encode → decode through the real wire codec: the leg never fakes a payload. */
    private static <T> T wireRoundTrip(StreamCodec<FriendlyByteBuf, T> codec, T payload) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        codec.encode(buf, payload);
        return codec.decode(buf);
    }

    private void driveBegin(String actor, Consumer<S2CClipboardStatus> reply, long tid,
            long declared, int formatTag, long checksum) {
        C2SClipboardBegin payload = new C2SClipboardBegin(
                DeltaProtocol.PROTOCOL_VERSION, tid, declared, formatTag, checksum);
        C2SClipboardBegin decoded = wireRoundTrip(C2SClipboardBegin.CODEC, payload);
        if (!decoded.equals(payload)) {
            fail("upload begin wire round-trip drifted: " + decoded);
        }
        ClipboardTransfers.INSTANCE.begin(actor, reply, decoded.transferId(),
                decoded.declaredBytes(), decoded.formatTag(), decoded.artifactChecksum());
    }

    private void driveChunks(String actor, Consumer<S2CClipboardStatus> reply, long tid,
            byte[] envelope) {
        int chunks = (envelope.length + UPLOAD_CHUNK_BYTES - 1) / UPLOAD_CHUNK_BYTES;
        for (int i = 0; i < chunks; i++) {
            driveChunk(actor, reply, tid, i, envelope);
        }
    }

    /** Streams chunk {@code seq} of the envelope with its true CRC-32. */
    private void driveChunk(String actor, Consumer<S2CClipboardStatus> reply, long tid,
            int seq, byte[] envelope) {
        int offset = seq * UPLOAD_CHUNK_BYTES;
        byte[] data = Arrays.copyOfRange(envelope, offset,
                Math.min(offset + UPLOAD_CHUNK_BYTES, envelope.length));
        driveChunkWithChecksum(actor, reply, tid, seq, data, (int) crc32Of(data));
    }

    /** Streams one chunk with an explicit checksum — the corruption leg's seam. */
    private void driveChunkWithChecksum(String actor, Consumer<S2CClipboardStatus> reply,
            long tid, int seq, byte[] data, int checksum) {
        C2SClipboardChunk payload = new C2SClipboardChunk(
                DeltaProtocol.PROTOCOL_VERSION, tid, seq, checksum, data);
        C2SClipboardChunk decoded = wireRoundTrip(C2SClipboardChunk.CODEC, payload);
        if (decoded.sequenceNumber() != seq || !Arrays.equals(decoded.data(), data)) {
            fail("upload chunk wire round-trip drifted at seq " + seq);
        }
        ClipboardTransfers.INSTANCE.chunk(actor, reply, decoded.transferId(),
                decoded.sequenceNumber(), decoded.checksum(), decoded.data());
    }

    private void driveEnd(String actor, Consumer<S2CClipboardStatus> reply, long tid) {
        C2SClipboardEnd payload = new C2SClipboardEnd(DeltaProtocol.PROTOCOL_VERSION, tid);
        C2SClipboardEnd decoded = wireRoundTrip(C2SClipboardEnd.CODEC, payload);
        if (!decoded.equals(payload)) {
            fail("upload end wire round-trip drifted");
        }
        ClipboardTransfers.INSTANCE.end(actor, reply, decoded.transferId());
    }

    private static long crc32Of(byte[] data) {
        CRC32 crc = new CRC32();
        crc.update(data);
        return crc.getValue();
    }

    /** The waterlogged variant of a waterloggable state (fixture fluid). */
    private static BlockState waterlogged(BlockState state) {
        return state.setValue(BlockStateProperties.WATERLOGGED, true);
    }

    /** Dispatches the bare undo (default-count semantics) from the node player. */
    private boolean dispatchBareUndo() {
        bareUndoSource = new CapturingSource(server, level, undoPlayer, "DeltaE2EUndo");
        try {
            bareUndoRc = server.getCommands().getDispatcher()
                    .execute(UNDO_BARE_COMMAND, bareUndoSource);
        } catch (CommandSyntaxException e) {
            fail("bare undo dispatch: " + e.getMessage());
            return false;
        }
        if (bareUndoRc != 1) {
            fail("bare undo rc=" + bareUndoRc + " (expected 1)");
            return false;
        }
        return true;
    }

    /** Counts gold_block positions inside the inclusive box. */
    private int countGold(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        int count = 0;
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    if (level.getBlockState(new BlockPos(x, y, z)).is(Blocks.GOLD_BLOCK)) {
                        count++;
                    }
                }
            }
        }
        return count;
    }

    /** Counts stone positions inside the inclusive box (#150 replace leg). */
    private int countStone(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        int count = 0;
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    if (level.getBlockState(new BlockPos(x, y, z)).is(Blocks.STONE)) {
                        count++;
                    }
                }
            }
        }
        return count;
    }

    /** Counts gold_block positions in the one-cell collar around the box. */
    private int collarGold(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        int gold = 0;
        for (int x = minX - 1; x <= maxX + 1; x++) {
            for (int y = minY - 1; y <= maxY + 1; y++) {
                for (int z = minZ - 1; z <= maxZ + 1; z++) {
                    boolean inside = x >= minX && x <= maxX
                            && y >= minY && y <= maxY
                            && z >= minZ && z <= maxZ;
                    if (!inside
                            && level.getBlockState(new BlockPos(x, y, z)).is(Blocks.GOLD_BLOCK)) {
                        gold++;
                    }
                }
            }
        }
        return gold;
    }

    /** Serializes a tag to its NBT bytes — the issue's "byte-for-byte" bar. */
    private static byte[] nbtBytes(CompoundTag tag) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        NbtIo.write(tag, new DataOutputStream(out));
        return out.toByteArray();
    }

    /**
     * Drain-wait skeleton shared by the six job phases (#88): true once the
     * scheduler is drained (waitTicks reset). On timeout it records the
     * failure under the phase's label, moves to the halt phase and returns
     * false — the caller returns; the halt phase logs the FAIL line.
     */
    private boolean drained(String what) {
        if (OpScheduler.activeCount() != 0) {
            if (++waitTicks > WAIT_TIMEOUT_TICKS) {
                fail(what + " still active after " + waitTicks + " ticks");
                phase = HALT_PHASE;
            }
            return false;
        }
        waitTicks = 0;
        return true;
    }

    /** Records the first failure; the halt phase logs the FAIL line. */
    private void fail(String detail) {
        if (failure == null) {
            failure = detail;
        }
        ok = false;
    }

    /**
     * The #146 admin proof token: one comma-joined piece per row —
     * the row's name on success, {@code name=FAIL} otherwise, so a
     * regression names itself on the OK/FAIL line.
     */
    private String adminProof() {
        return adminPiece(adminQueueOk, "queue") + ","
                + adminPiece(adminMetricsOk, "metrics") + ","
                + adminPiece(adminAuditOk, "audit") + ","
                + adminPiece(adminReloadOk, "reload") + ","
                + adminPiece(adminHistoryOk, "history") + ","
                + adminPiece(adminUndoOk, "undo") + ","
                + adminPiece(adminPurgeOk, "purge") + ","
                + adminPiece(adminNodeOk, "node") + ","
                + adminPiece(adminDenyOk, "deny") + ","
                + adminPiece(adminFileOk, "file");
    }

    private static String adminPiece(boolean ok, String name) {
        return ok ? name : name + "=FAIL";
    }

    /**
     * The #147 claim-mod proof token: one comma-joined piece per proof —
     * the name on success, {@code name=FAIL} otherwise.
     */
    private String claimProof() {
        return claimPiece(claimDenyOk, "deny") + ","
                + claimPiece(claimAuditOk, "audit") + ","
                + claimPiece(claimBypassOk, "bypass") + ","
                + claimPiece(claimFlagOk, "flag") + ","
                + claimPiece(claimRowsOk, "rows") + ","
                + claimPiece(claimHistoryOk, "history") + ","
                + claimPiece(claimPurgeOk, "purge") + ","
                + claimPiece(claimFileOk, "file");
    }

    private static String claimPiece(boolean ok, String name) {
        return ok ? name : name + "=FAIL";
    }

    /**
     * Phase 32 tail (#150): the replace leg starts here. Force-load the
     * leg's chunk column (ticket discipline like the claim leg), fabricate
     * the operator (four-arg NodePlayer → the NODE_PERMISSIONS fallback
     * carries the §19.4 replace tool atom), and dispatch a stone setup
     * fill through the op channel — the same C2SOpRequest shape a client
     * sends, straight into the pipeline. Owner non-null → history
     * capture records the fill, so the later undo has something to undo.
     */
    private boolean startReplaceLeg() {
        level.getChunkSource().addTicketWithRadius(TicketType.PLAYER_LOADING,
                new ChunkPos(REPLACE_CHUNK_X, REPLACE_CHUNK_Z), 0);
        level.getChunk(REPLACE_CHUNK_X, REPLACE_CHUNK_Z);
        try {
            replacePlayer = new NodePlayer(server, level, REPLACE_UUID, "DeltaE2EReplace");
        } catch (RuntimeException e) {
            fail("replace leg player fabrication: " + e);
            return false;
        }
        replaceReplies.clear();
        replaceWarnings.clear();
        dispatchReplaceRequest(FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION,
                FillParameters.of(stoneDescriptor()).toBytes());
        return true;
    }

    /** Phase 33: the setup fill completed and the box is all stone. */
    private void verifyReplaceSetupFill() {
        boolean accepted = sawReplyType(replaceReplies, S2COpAccepted.class);
        boolean completed = sawReplyType(replaceReplies, S2COpCompleted.class);
        int stone = countStone(REPLACE_MIN_X, REPLACE_MIN_Y, REPLACE_MIN_Z,
                REPLACE_MAX_X, REPLACE_MAX_Y, REPLACE_MAX_Z);
        if (!(accepted && completed && stone == REPLACE_CELLS)) {
            fail("replace setup fill: accepted=" + accepted + " completed=" + completed
                    + " stone=" + stone + "/" + REPLACE_CELLS);
        }
    }

    /** Phase 33→34: dispatch the replace itself — stone mask → gold. */
    private boolean dispatchReplaceOp() {
        replaceReplies.clear();
        replaceWarnings.clear();
        dispatchReplaceRequest(ReplaceOperation.TYPE_ID, ReplaceOperation.SCHEMA_VERSION,
                ReplaceParameters.of(stoneDescriptor(), goldDescriptor()).toBytes());
        return true;
    }

    /** Phase 34: every masked cell swapped — 512 gold, accepted + completed. */
    private void verifyReplaceSwap() {
        boolean accepted = sawReplyType(replaceReplies, S2COpAccepted.class);
        boolean completed = sawReplyType(replaceReplies, S2COpCompleted.class);
        int gold = countGold(REPLACE_MIN_X, REPLACE_MIN_Y, REPLACE_MIN_Z,
                REPLACE_MAX_X, REPLACE_MAX_Y, REPLACE_MAX_Z);
        replaceSwapOk = accepted && completed && gold == REPLACE_CELLS;
        if (!replaceSwapOk) {
            fail("replace swap: accepted=" + accepted + " completed=" + completed
                    + " gold=" + gold + "/" + REPLACE_CELLS);
        }
    }

    /** Phase 34→35: undo the replace through the bare command channel. */
    private boolean dispatchReplaceUndo() {
        replaceUndoSource = new CapturingSource(server, level, replacePlayer,
                "DeltaE2EReplaceUndo");
        try {
            int rc = server.getCommands().getDispatcher()
                    .execute(UNDO_BARE_COMMAND, replaceUndoSource);
            if (rc != 1) {
                fail("replace undo dispatch rc=" + rc + " (expected 1)");
                return false;
            }
        } catch (CommandSyntaxException e) {
            fail("replace undo dispatch: " + e.getMessage());
            return false;
        }
        return true;
    }

    /**
     * Phase 35: undo restored the exact old state through the existing
     * inverse capture (§8.1), then the two plan-time typed rejections —
     * both fail synchronously inside OpPipeline.execute, so no job is
     * ever submitted and no drain applies:
     * <ul>
     *   <li>far box in a never-loaded column → E_UNLOADED (#150 plan-time
     *   mask evaluation cannot wait on #47's apply-time progressive load);
     *   <li>loaded box, unresolvable {@code to} → E_MISSING_BLOCKS (the
     *   #128 funnel inherited by every forward edit's table).
     * </ul>
     */
    private void verifyReplaceUndoAndRejections() {
        boolean undoKeys = replaceUndoSource.sawKey(UNDO_ACCEPTED_KEY)
                && replaceUndoSource.sawKey(UNDO_COMPLETED_KEY);
        int stone = countStone(REPLACE_MIN_X, REPLACE_MIN_Y, REPLACE_MIN_Z,
                REPLACE_MAX_X, REPLACE_MAX_Y, REPLACE_MAX_Z);
        replaceUndoOk = undoKeys && stone == REPLACE_CELLS;
        if (!replaceUndoOk) {
            fail("replace undo: keys=" + undoKeys + " stone=" + stone + "/" + REPLACE_CELLS);
        }
        byte[] params = ReplaceParameters.of(stoneDescriptor(), goldDescriptor()).toBytes();
        List<CustomPacketPayload> farReplies = new ArrayList<>();
        Selection farBox = Selection.box(REPLACE_FAR_MIN.getX(), REPLACE_FAR_MIN.getY(),
                REPLACE_FAR_MIN.getZ(), REPLACE_FAR_MIN.getX() + 3,
                REPLACE_FAR_MIN.getY() + 7, REPLACE_FAR_MIN.getZ() + 3);
        OpPipeline.execute(level, new C2SOpRequest(DeltaProtocol.PROTOCOL_VERSION,
                nextReplaceRequestId++, ReplaceOperation.TYPE_ID,
                ReplaceOperation.SCHEMA_VERSION, farBox, params, 0L, 0,
                farBox.volumeUpperBound()), farReplies::add, null, PolicySubject.CONSOLE);
        replaceUnloadedOk = sawRejection(farReplies, ErrorCode.E_UNLOADED);
        if (!replaceUnloadedOk) {
            fail("replace far-box rejection: expected E_UNLOADED, got "
                    + farReplies.size() + " replies");
        }
        // Missing-mod replacement over the (restored-stone) main box:
        // plan-time mask evaluation succeeds, the #128 funnel rejects.
        List<CustomPacketPayload> missingReplies = new ArrayList<>();
        byte[] missingParams = ReplaceParameters.of(stoneDescriptor(),
                BlockDescriptor.of("mymod:delta_e2e_missing_block")).toBytes();
        Selection box = Selection.box(REPLACE_MIN_X, REPLACE_MIN_Y, REPLACE_MIN_Z,
                REPLACE_MAX_X, REPLACE_MAX_Y, REPLACE_MAX_Z);
        OpPipeline.execute(level, new C2SOpRequest(DeltaProtocol.PROTOCOL_VERSION,
                nextReplaceRequestId++, ReplaceOperation.TYPE_ID,
                ReplaceOperation.SCHEMA_VERSION, box, missingParams, 0L, 0,
                box.volumeUpperBound()), missingReplies::add, null, PolicySubject.CONSOLE);
        replaceMissingOk = sawRejection(missingReplies, ErrorCode.E_MISSING_BLOCKS);
        if (!replaceMissingOk) {
            fail("replace missing-mod rejection: expected E_MISSING_BLOCKS, got "
                    + missingReplies.size() + " replies");
        }
    }

    /**
     * Phase 36a (#152 UI4, §31.14 "dry-run reports before committing"):
     * the confirm dialog's data source — OpPipeline.estimate, the SAME
     * plan() enforcement point as a real submit — verified against a
     * known box: 512 planned blocks, one section unit, positive undo
     * cost. Plus the typed rejection path: a far box in a never-loaded
     * column rejects with E_UNLOADED, exactly like the commit path.
     * Synchronous by contract: estimate never submits a job.
     */
    private boolean startEstimateLeg() {
        preloadUi4Column(EST_CHUNK_X, EST_CHUNK_Z);
        Selection box = Selection.box(EST_MIN_X, UI4_MIN_Y, EST_MIN_Z,
                EST_MAX_X, UI4_MAX_Y, EST_MAX_Z);
        try {
            OpPipeline.Estimate estimate = OpPipeline.estimate(
                    ui4FillRequest(box), PolicySubject.CONSOLE, level);
            estimateOk = estimate.estimatedBlocks() == UI4_CELLS
                    && estimate.sectionCount() == 1
                    && estimate.undoSpaceBytes() > 0L;
            if (!estimateOk) {
                fail("estimate: blocks=" + estimate.estimatedBlocks()
                        + " sections=" + estimate.sectionCount()
                        + " undoBytes=" + estimate.undoSpaceBytes());
            }
        } catch (DeltaException e) {
            estimateOk = false;
            fail("estimate threw " + e.code());
        }
        // The typed-rejection path: estimate shares the commit path's
        // plan() point, so the replace leg's far-box E_UNLOADED proof
        // applies to it too. (A FILL far box would estimate happily —
        // a uniform fill plans without reading blocks; the rejection
        // lives in the mask evaluation, replace-only.)
        Selection farBox = Selection.box(REPLACE_FAR_MIN.getX(), REPLACE_FAR_MIN.getY(),
                REPLACE_FAR_MIN.getZ(), REPLACE_FAR_MIN.getX() + 3,
                REPLACE_FAR_MIN.getY() + 7, REPLACE_FAR_MIN.getZ() + 3);
        C2SOpRequest farRequest = new C2SOpRequest(DeltaProtocol.PROTOCOL_VERSION,
                nextUi4RequestId++, ReplaceOperation.TYPE_ID,
                ReplaceOperation.SCHEMA_VERSION, farBox,
                ReplaceParameters.of(stoneDescriptor(), goldDescriptor()).toBytes(),
                0L, 0, farBox.volumeUpperBound());
        try {
            OpPipeline.estimate(farRequest, PolicySubject.CONSOLE, level);
            estimateRejectOk = false;
            fail("estimate far box: expected E_UNLOADED, no rejection");
        } catch (DeltaException e) {
            estimateRejectOk = e.code() == ErrorCode.E_UNLOADED;
            if (!estimateRejectOk) {
                fail("estimate far box: expected E_UNLOADED, got " + e.code());
            }
        }
        return estimateOk && estimateRejectOk;
    }

    /**
     * Phase 36b (#152 UI4, §31.14 "a pause is a first-class state"):
     * the pause leg starts here — a console-channel fill dispatched and
     * paused in the SAME tick. The scheduler consumes the pause flag at
     * the advance() loop top, BEFORE any unit applies: the job parks
     * with the box pristine and its slot/tickets held.
     */
    private boolean startPauseLeg() {
        preloadUi4Column(PAUSE_CHUNK_X, PAUSE_CHUNK_Z);
        dispatchUi4Fill(Selection.box(PAUSE_MIN_X, UI4_MIN_Y, PAUSE_MIN_Z,
                PAUSE_MAX_X, UI4_MAX_Y, PAUSE_MAX_Z), pauseReplies);
        pauseSource = new CapturingSource(server, level, null, "DeltaE2EPause");
        try {
            if (server.getCommands().getDispatcher().execute(PAUSE_COMMAND,
                    pauseSource) != 1
                    || !pauseSource.sawKey(PAUSE_REQUESTED_KEY)) {
                fail("pause dispatch: rc or requested-key missing");
                return false;
            }
        } catch (CommandSyntaxException e) {
            fail("pause dispatch: " + e.getMessage());
            return false;
        }
        return true;
    }

    /** Phase 37: five ticks in, the paused job has applied nothing. */
    private boolean verifyPausedLeg() {
        int gold = countGold(PAUSE_MIN_X, UI4_MIN_Y, PAUSE_MIN_Z,
                PAUSE_MAX_X, UI4_MAX_Y, PAUSE_MAX_Z);
        pauseOk = gold == 0 && OpScheduler.activeCount() == 1
                && sawReplyType(pauseReplies, S2COpAccepted.class);
        if (!pauseOk) {
            fail("pause leg: gold=" + gold + " active=" + OpScheduler.activeCount());
        }
        return pauseOk;
    }

    /** Phase 37→38: resume lifts the pause; the job runs to completion. */
    private boolean dispatchResume() {
        resumeSource = new CapturingSource(server, level, null, "DeltaE2EResume");
        try {
            if (server.getCommands().getDispatcher().execute(RESUME_COMMAND,
                    resumeSource) != 1
                    || !resumeSource.sawKey(RESUME_REQUESTED_KEY)) {
                fail("resume dispatch: rc or requested-key missing");
                return false;
            }
        } catch (CommandSyntaxException e) {
            fail("resume dispatch: " + e.getMessage());
            return false;
        }
        return true;
    }

    /** Phase 38: after resume the paused box fills — 512 gold, completed. */
    private void verifyResumedLeg() {
        int gold = countGold(PAUSE_MIN_X, UI4_MIN_Y, PAUSE_MIN_Z,
                PAUSE_MAX_X, UI4_MAX_Y, PAUSE_MAX_Z);
        pauseResumeOk = gold == UI4_CELLS
                && sawReplyType(pauseReplies, S2COpCompleted.class);
        if (!pauseResumeOk) {
            fail("pause resume: gold=" + gold + "/" + UI4_CELLS);
        }
    }

    /**
     * Phase 38→39 (#152 UI4): the cancel leg — a console-channel fill
     * dispatched and cancelled in the SAME tick. CommandHarness proves
     * the flag is consumed before any unit applies; the typed terminal
     * (E_CANCELLED on the job's reply channel) and the pristine box are
     * the proof here.
     */
    private boolean startCancelLeg() {
        preloadUi4Column(CANCEL_CHUNK_X, CANCEL_CHUNK_Z);
        dispatchUi4Fill(Selection.box(CANCEL_MIN_X, UI4_MIN_Y, CANCEL_MIN_Z,
                CANCEL_MAX_X, UI4_MAX_Y, CANCEL_MAX_Z), cancelReplies);
        cancelSource = new CapturingSource(server, level, null, "DeltaE2ECancel");
        try {
            if (server.getCommands().getDispatcher().execute(CANCEL_COMMAND,
                    cancelSource) != 1
                    || !cancelSource.sawKey(CANCEL_REQUESTED_KEY)) {
                fail("cancel dispatch: rc or requested-key missing");
                return false;
            }
        } catch (CommandSyntaxException e) {
            fail("cancel dispatch: " + e.getMessage());
            return false;
        }
        return true;
    }

    /** Phase 39: the cancelled job left the box pristine + E_CANCELLED. */
    private void verifyCancelLeg() {
        int gold = countGold(CANCEL_MIN_X, UI4_MIN_Y, CANCEL_MIN_Z,
                CANCEL_MAX_X, UI4_MAX_Y, CANCEL_MAX_Z);
        boolean rejected = sawRejection(cancelReplies, ErrorCode.E_CANCELLED);
        cancelOk = gold == 0 && rejected;
        if (!cancelOk) {
            fail("cancel leg: gold=" + gold + " eCancelled=" + rejected);
        }
    }

    /** One console-channel fill request, replies captured, console subject. */
    private void dispatchUi4Fill(Selection box, List<CustomPacketPayload> replies) {
        OpPipeline.execute(level, ui4FillRequest(box), replies::add, null,
                PolicySubject.CONSOLE);
    }

    /** The UI4 leg's fill request: gold fill, fresh request id. */
    private C2SOpRequest ui4FillRequest(Selection box) {
        return new C2SOpRequest(DeltaProtocol.PROTOCOL_VERSION, nextUi4RequestId++,
                FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION, box,
                FillParameters.of(goldDescriptor()).toBytes(), 0L, 0,
                box.volumeUpperBound());
    }

    /** Ticket-discipline column preload (mirrors the replace leg). */
    private void preloadUi4Column(int chunkX, int chunkZ) {
        level.getChunkSource().addTicketWithRadius(TicketType.PLAYER_LOADING,
                new ChunkPos(chunkX, chunkZ), 0);
        level.getChunk(chunkX, chunkZ);
    }

    /** #152 UI4 proof piece: name on success, name=FAIL otherwise. */
    private String ui4Piece(boolean legOk, String name) {
        return legOk ? name : name + "=FAIL";
    }

    /** One op request on the fabricated operator, replies captured. */
    private void dispatchReplaceRequest(int operationTypeId, int operationSchemaVersion,
            byte[] parameters) {
        Selection box = Selection.box(REPLACE_MIN_X, REPLACE_MIN_Y, REPLACE_MIN_Z,
                REPLACE_MAX_X, REPLACE_MAX_Y, REPLACE_MAX_Z);
        C2SOpRequest request = new C2SOpRequest(DeltaProtocol.PROTOCOL_VERSION,
                nextReplaceRequestId++, operationTypeId, operationSchemaVersion,
                box, parameters, 0L, 0, box.volumeUpperBound());
        // ofPlayer is package-private (server package) and the record ctor
        // is public — mirror its §19.4 group-atom semantics for the
        // fabricated operator instead of widening production visibility
        // for a test. The name literal matches the fabrication argument
        // (OpJob's audit path already guards fabricated-player name reads).
        PermissionSet permissions = replacePlayer.permissions();
        PolicySubject subject = new PolicySubject(REPLACE_UUID.toString(),
                "DeltaE2EReplace", group -> {
                    try {
                        return permissions.hasPermission(
                                Permission.Atom.create(Identifier.parse(group)));
                    } catch (RuntimeException e) {
                        // Malformed group node: the rule cannot apply —
                        // warn-and-skip, never crash a request (§26.1).
                        return false;
                    }
                });
        OpPipeline.execute(level, request, replaceReplies::add, replacePlayer.getUUID(),
                subject, (key, argument) -> replaceWarnings.add(key + ' ' + argument));
    }

    private static BlockDescriptor stoneDescriptor() {
        return BlockStateResolver.descriptorOf(Blocks.STONE.defaultBlockState());
    }

    private static BlockDescriptor goldDescriptor() {
        return BlockStateResolver.descriptorOf(Blocks.GOLD_BLOCK.defaultBlockState());
    }

    /** True when the captured replies contain a payload of this type. */
    private static boolean sawReplyType(List<CustomPacketPayload> replies,
            Class<? extends CustomPacketPayload> type) {
        for (CustomPacketPayload reply : replies) {
            if (type.isInstance(reply)) {
                return true;
            }
        }
        return false;
    }

    /** True when the captured replies contain a rejection with this code. */
    private static boolean sawRejection(List<CustomPacketPayload> replies,
            ErrorCode code) {
        for (CustomPacketPayload reply : replies) {
            if (reply instanceof S2COpRejected rejected && rejected.errorCode() == code) {
                return true;
            }
        }
        return false;
    }

    /**
     * The #150 replace proof token: one comma-joined piece per proof —
     * the name on success, {@code name=FAIL} otherwise, so a regression
     * names itself on the OK/FAIL line.
     */
    private String replaceProof() {
        return replacePiece(replaceSwapOk, "swap") + ","
                + replacePiece(replaceUndoOk, "undo") + ","
                + replacePiece(replaceUnloadedOk, "unloaded") + ","
                + replacePiece(replaceMissingOk, "missing");
    }

    private static String replacePiece(boolean ok, String name) {
        return ok ? name : name + "=FAIL";
    }

    /**
     * Offline-fabricated player holding a §19.4 node family through a
     * permission set (#62, #144): the node path, not op-list injection.
     * {@code permissions()} is the seam playerFacts reads; the four-arg
     * form falls back to the static full family, which keeps the override
     * safe during super-construction (the instance field is still null
     * there, and the static set is initialized). No connection, no
     * player-list membership, no client — the same offline pattern as the
     * refusal leg.
     */
    private static final class NodePlayer extends ServerPlayer {

        /** The leg's node family; null falls back to the static full set. */
        private final PermissionSet nodePermissions;

        NodePlayer(MinecraftServer server, ServerLevel level, UUID uuid, String name) {
            this(server, level, uuid, name, null);
        }

        NodePlayer(MinecraftServer server, ServerLevel level, UUID uuid, String name,
                PermissionSet nodePermissions) {
            super(server, level, new GameProfile(uuid, name), ClientInformation.createDefault());
            this.nodePermissions = nodePermissions;
        }

        @Override
        public PermissionSet permissions() {
            return nodePermissions != null ? nodePermissions : NODE_PERMISSIONS;
        }
    }

    /**
     * The fake claim mod (#147): a deterministic {@link ProtectionProvider}
     * over ONE known box at negative coordinates — §12 M8's "integration
     * tests with at least one claim mod" without a version-locked
     * external dependency (README decision 6). A real claim mod answers
     * from its own registry with owner/trust semantics; this one answers
     * from a single claimed box, which is enough to prove the composed
     * pipeline end-to-end: admission asks the registry, the registry
     * composes (any-true, registration order), the answer becomes the
     * typed {@code E_PROTECTED} rejection — and signed coordinates prove
     * the overlap geometry through the full path (the unit lane covers
     * boundary/straddle discipline for the built-in adapter).
     */
    private static final class FakeClaimProvider implements ProtectionProvider {
        @Override
        public boolean isRegionProtected(ServerPlayer player, ServerLevel level,
                Selection selection) {
            return selection.maxX() >= CLAIM_MIN.getX()
                    && selection.minX() <= CLAIM_MIN.getX() + CLAIM_SPAN
                    && selection.maxY() >= CLAIM_MIN.getY()
                    && selection.minY() <= CLAIM_MIN.getY() + CLAIM_SPAN
                    && selection.maxZ() >= CLAIM_MIN.getZ()
                    && selection.minZ() <= CLAIM_MIN.getZ() + CLAIM_SPAN;
        }
    }
}
