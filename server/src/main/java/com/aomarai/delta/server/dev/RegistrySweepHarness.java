package com.aomarai.delta.server.dev;

import com.aomarai.delta.BlockStateResolver;
import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.SyntheticRegistry;
import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.BlockReference;
import com.aomarai.delta.server.OpScheduler;
import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permission;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

/**
 * The registry-sweep runner (#127, §33.15 checks 4-6): a nightly dev run
 * ({@code DELTA_DEV_SYNTHETIC_REGISTRY=1 DELTA_DEV_REGISTRY_SWEEP=1
 * ./gradlew :adapter:runServer}) drives every representative block —
 * the synthetic registry (block-entity-bearing, context-driven,
 * property-heavy/huge-property-space, fluid/waterloggable-style,
 * connection-style multi-part, technical) plus the vanilla families
 * (BE family, tag member, model-level multipart, property-heavy) —
 * through:
 *
 * <ol>
 *   <li><b>check 4</b> — the default state places through the core
 *   pipeline (command path, budgeted job), reads back, and undoes
 *   byte-for-byte back to the pre-fill state;</li>
 *   <li><b>check 5</b> — for block-entity-bearing blocks, the default
 *   payload is captured and restored through the fill → undo cycle
 *   byte-for-byte (#124's production path); blocks the default policy
 *   classifies are reported instead (the command_block probe);</li>
 *   <li><b>check 6</b> — the block resolves through every reference kind
 *   it participates in: exact, constrained (unconstrained values),
 *   namespace mask (#128's {@code resolveDescriptors} seam) and tag
 *   (where tag membership exists — the synthetic set has none, reported
 *   honestly per block).</li>
 * </ol>
 *
 * <p>The quality goal is verbatim (:5278-5279): <b>zero uncaught
 * exceptions across the sweep</b> — any escape is caught, counted and
 * fails the run. The sweep report (per-block outcomes + the fallback /
 * unsafe / failure listing, :5263-5264) lands in {@code
 * sweep-report.json} for the §17.8 compatibility list; checks 1-3 (index,
 * icons, property editor) are UI2-gated and documented as deferred.
 *
 * <p>Follows {@link EndToEndHarness}'s documented pattern: one serialized
 * job in flight, a drain wait per job, first-failure-wins, and a
 * {@code Runtime.halt} with the proof line after one extra tick so the
 * log lands (the shutdown-deadlock rationale in FillApplyHarness).
 */
public final class RegistrySweepHarness {

    private static final Logger LOGGER = DeltaMod.LOGGER;

    /** Proof line prefix the nightly workflow greps (§17.8 triage input). */
    static final String PROOF_PREFIX = "REGISTRY SWEEP";

    /** Sweep row: block i gets cell A at (X0+i, Y, Z_A) and (BE) cell B at (X0+i, Y, Z_B). */
    private static final int SWEEP_X0 = 289;
    private static final int SWEEP_Y = -59;
    private static final int SWEEP_Z_A = 300;
    private static final int SWEEP_Z_B = 301;
    /** The classified-probe cell (command_block — default policy denial). */
    private static final BlockPos PROBE_POS = new BlockPos(301, SWEEP_Y, SWEEP_Z_A);
    /** One chunk column covers every cell (288..303 × 288..303). */
    private static final int CHUNK_X = SWEEP_X0 >> 4;
    private static final int CHUNK_Z = SWEEP_Z_A >> 4;

    private static final int WAIT_TIMEOUT_TICKS = 200;

    /**
     * Cadence between block cycles: §26.1 {@code limits.requests_per_second}
     * defaults to 5 (1 token/200ms, burst 10). A cycle spends 2 tokens (4
     * for a BE block); 12 ticks return 3 — the single fabricated owner's
     * bucket stays healthy. The limiter itself is proven in #125; the sweep
     * tests the pipeline, so it behaves like a well-mannered client.
     */
    private static final int PACE_WAIT_TICKS = 12;

    /** Stable offline identity for the fabricated node-holding owner. */
    private static final UUID OWNER_UUID =
            UUID.nameUUIDFromBytes("delta-sweep-owner".getBytes(StandardCharsets.UTF_8));

    /** Expected notification keys (§22.7) — same single sources as #124-#126. */
    private static final String ACCEPTED_KEY = "delta.command.fill.accepted";
    private static final String COMPLETED_KEY = "delta.command.fill.completed";
    private static final String UNDO_ACCEPTED_KEY = "delta.command.undo.accepted";
    private static final String UNDO_COMPLETED_KEY = "delta.command.undo.completed";
    private static final String DENIED_KEY = "delta.op_rejected.e_unsupported_block";
    private static final String DENIED_HINT_KEY = "delta.op_hint.e_unsupported_block";
    private static final String QUOTA_REJECTED_KEY = "delta.op_rejected.e_quota";

    /**
     * Quota backoff (§26.1: 5 tokens/s refill, burst 10). The bucket is
     * wall-clock based; a cold-world tick stall makes the server catch up
     * in bursts, and tick-paced dispatches then outrun the refill. A
     * well-mannered client waits for tokens instead of failing — the
     * rejected op applied nothing, so re-dispatching is idempotent. The
     * clock is wall time here on purpose: the sweep is a diagnostic run,
     * never a determinism-sensitive path (§21.9 governs ops, not this).
     */
    private static final long QUOTA_BACKOFF_NANOS = 500_000_000L;
    private static final int QUOTA_MAX_RETRIES = 20;

    /**
     * The §19.4 editor nodes the fabricated owner holds (#62, #144 — same
     * atoms as E2E): the base nodes plus the full tool family, so the
     * sweep's fills pass the per-tool gate.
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

    private static final PermissionSet NODE_PERMISSIONS = new PermissionSet() {
        @Override
        public boolean hasPermission(Permission permission) {
            return permission.equals(EDITOR_USE_ATOM)
                    || permission.equals(EDITOR_SURVIVAL_ATOM)
                    || permission.equals(EDITOR_HISTORY_UNDO_ATOM)
                    || permission.equals(EDITOR_TOOL_FILL_ATOM)
                    || permission.equals(EDITOR_TOOL_REPLACE_ATOM)
                    || permission.equals(EDITOR_TOOL_COPY_ATOM)
                    || permission.equals(EDITOR_TOOL_CUT_ATOM)
                    || permission.equals(EDITOR_TOOL_PASTE_ATOM);
        }
    };

    /** Tag candidates probed for per-block membership (unknown tags resolve empty). */
    private static final List<String> TAG_CANDIDATES = List.of(
            "#minecraft:planks", "#minecraft:stairs", "#minecraft:fences",
            "#minecraft:walls", "#minecraft:doors", "#minecraft:rails");

    /** The overwrite target for the check-5 fixture cycle. */
    private static final String GOLD_ID = "minecraft:gold_block";

    private enum Step {
        PRELOAD,
        CLEAR_A, FILL_A, DRAIN_A, VERIFY_A, UNDO_A, DRAIN_A2, VERIFY_A2,
        FIXTURE_B, FILL_B, DRAIN_B, VERIFY_B, UNDO_B, DRAIN_B2, VERIFY_B2,
        NEXT, PACE, QUOTA_BACKOFF, CLASSIFIED, HALT
    }

    /** Dispatch outcome: advance, wait-for-tokens-and-retry, or fail. */
    private enum DispatchResult { DONE, QUOTA_RETRY, FAIL }

    /** One sweep entry: the block plus its recorded leg outcomes. */
    private static final class Record {
        final Block block;
        final String label;
        /** The classified probe never round-trips through the world. */
        final boolean probe;
        /** Computed, not asserted: does the default state carry an entity. */
        final boolean beCycle;
        String id = "?";
        String check4 = "—";
        String check5 = "—";
        String exact = "—";
        String constrained = "—";
        String mask = "—";
        String tag = "—";
        byte[] beSnapshot;

        Record(Block block, String label, boolean probe) {
            this.block = block;
            this.label = label;
            this.probe = probe;
            this.beCycle = block.defaultBlockState().hasBlockEntity();
        }
    }

    private MinecraftServer server;
    private ServerLevel level;
    private Step step = Step.PRELOAD;
    private int blockIndex;
    private int waitTicks;
    private int paceTicks;
    /** Where to re-enter after a quota backoff (the dispatch step itself). */
    private Step retryStep;
    private long quotaDeadlineNanos;
    private int quotaRetries;
    private ServerPlayer ownerPlayer;
    private CapturingSource blockSourceA;
    private CapturingSource blockSourceB;
    private final List<Record> records = new ArrayList<>();
    /** The command_block probe entry (set in preload; last record). */
    private Record probeRecord;
    private final Map<String, BlockDescriptor[]> maskCache = new HashMap<>();
    private final Map<String, BlockDescriptor[]> tagCache = new HashMap<>();
    private int beRoundTripped;
    private int classified;
    private int failed;
    private int uncaught;
    private String failure;
    private boolean ok = true;

    @SubscribeEvent
    public void onServerStarting(ServerStartingEvent event) {
        server = event.getServer();
        level = server.overworld();
        LOGGER.info("Registry sweep harness active; level={}", level);
    }

    @SubscribeEvent
    public void onTick(ServerTickEvent.Post event) {
        try {
            tick();
        } catch (RuntimeException t) {
            // The quality goal (:5278-5279): zero uncaught exceptions across
            // the sweep — an escape is counted, recorded and fails the run.
            if (step != Step.HALT) {
                uncaught++;
                fail("uncaught exception during " + step + ": " + t);
                step = Step.HALT;
            } else {
                throw t;
            }
        }
    }

    private void tick() {
        // Keep the sweep's chunk column present. §8.3's conflict check
        // refuses unloaded sections (correct production policy — an apply
        // job force-loads, but a quota backoff or a tick stall can idle
        // past the unload grace, and the next undo would then be refused
        // E_CONFLICT against an unloaded column). A real client holds
        // tickets around itself; the sweep re-touches the column every
        // tick instead — cheap when present, a synchronous load when not.
        level.getChunk(CHUNK_X, CHUNK_Z);
        switch (step) {
            case PRELOAD -> step = preload() ? Step.PACE : Step.HALT;
            case CLEAR_A -> {
                level.setBlock(cellA(blockIndex), Blocks.AIR.defaultBlockState(), 0);
                step = Step.FILL_A;
            }
            case FILL_A -> step = next(dispatchFillA(cellA(blockIndex), current().id),
                    Step.DRAIN_A, Step.FILL_A);
            case DRAIN_A -> {
                if (drained("fill job A #" + blockIndex)) {
                    step = Step.VERIFY_A;
                } else if (!ok) {
                    // drained() recorded the timeout via fail().
                    step = Step.HALT;
                }
                // Still in flight: stay put (serialized one-job cadence).
            }
            case VERIFY_A -> step = verifyFillA() ? Step.UNDO_A : Step.HALT;
            case UNDO_A -> {
                // A fresh source per attempt: the accumulating `sent` list
                // would otherwise let attempt #1's quota key misclassify a
                // later attempt's rejection (the run that caught this
                // retried an E_CONFLICT as quota until the counter ran out).
                blockSourceA = new CapturingSource(server, level, ownerPlayer,
                        "DeltaSweepUA" + blockIndex);
                step = next(dispatchUndo(blockSourceA, "undo A #" + blockIndex),
                        Step.DRAIN_A2, Step.UNDO_A);
            }
            case DRAIN_A2 -> {
                if (drained("undo job A #" + blockIndex)) {
                    step = Step.VERIFY_A2;
                } else if (!ok) {
                    step = Step.HALT;
                }
            }
            case VERIFY_A2 -> {
                if (!verifyUndoA()) {
                    step = Step.HALT;
                } else {
                    current().check4 = "pass";
                    step = current().beCycle ? Step.FIXTURE_B : Step.NEXT;
                }
            }
            case FIXTURE_B -> {
                if (!fixtureB()) {
                    step = Step.HALT;
                } else {
                    step = Step.FILL_B;
                }
            }
            case FILL_B -> step = next(dispatchFillB(cellB(blockIndex), GOLD_ID),
                    Step.DRAIN_B, Step.FILL_B);
            case DRAIN_B -> {
                if (drained("fill job B #" + blockIndex)) {
                    step = Step.VERIFY_B;
                } else if (!ok) {
                    step = Step.HALT;
                }
            }
            case VERIFY_B -> step = verifyFillB() ? Step.UNDO_B : Step.HALT;
            case UNDO_B -> {
                blockSourceB = new CapturingSource(server, level, ownerPlayer,
                        "DeltaSweepUB" + blockIndex);
                step = next(dispatchUndo(blockSourceB, "undo B #" + blockIndex),
                        Step.DRAIN_B2, Step.UNDO_B);
            }
            case DRAIN_B2 -> {
                if (drained("undo job B #" + blockIndex)) {
                    step = Step.VERIFY_B2;
                } else if (!ok) {
                    step = Step.HALT;
                }
            }
            case VERIFY_B2 -> {
                if (!verifyUndoB()) {
                    step = Step.HALT;
                } else {
                    current().check5 = "capture-restore (byte-exact)";
                    beRoundTripped++;
                    step = Step.NEXT;
                }
            }
            case NEXT -> {
                blockIndex++;
                paceTicks = 0;
                // The last record is the classified probe — never round-tripped.
                step = blockIndex < records.size() - 1 ? Step.PACE : Step.CLASSIFIED;
            }
            case PACE -> {
                if (++paceTicks >= PACE_WAIT_TICKS) {
                    step = Step.CLEAR_A;
                }
            }
            case QUOTA_BACKOFF -> {
                if (System.nanoTime() >= quotaDeadlineNanos) {
                    step = retryStep;
                }
            }
            case CLASSIFIED -> {
                classifiedProbe();
                step = Step.HALT;
            }
            default -> halt();
        }
    }

    /**
     * Phase 0: synchronous chunk preload (every cell lives in one chunk
     * column), the representative set, the check-6 reference legs for all
     * entries (pure API — no world interaction), and the fabricated owner.
     * Any failure halts with the reason recorded.
     */
    private boolean preload() {
        level.getChunk(CHUNK_X, CHUNK_Z);
        try {
            ownerPlayer = new NodePlayer(server, level, OWNER_UUID, "DeltaSweepOwner");
        } catch (RuntimeException e) {
            fail("owner fabrication: " + e.getMessage());
            return false;
        }
        records.add(new Record(SyntheticRegistry.SYNTHETIC_CONTAINER.get(),
                "synthetic: block-entity-bearing (mod payload)", false));
        records.add(new Record(SyntheticRegistry.SYNTHETIC_CONTEXT.get(),
                "synthetic: context-driven (#126)", false));
        records.add(new Record(SyntheticRegistry.SYNTHETIC_SHELF.get(),
                "synthetic: property-heavy / huge-property-space", false));
        records.add(new Record(SyntheticRegistry.SYNTHETIC_BASIN.get(),
                "synthetic: fluid/waterloggable-style", false));
        records.add(new Record(SyntheticRegistry.SYNTHETIC_LATTICE.get(),
                "synthetic: connection-style multi-part", false));
        records.add(new Record(SyntheticRegistry.SYNTHETIC_RELAY.get(),
                "synthetic: technical (redstone-style)", false));
        records.add(new Record(Blocks.CHEST, "vanilla: BE family (container)", false));
        records.add(new Record(Blocks.FURNACE, "vanilla: BE family (smelting)", false));
        records.add(new Record(Blocks.BARREL, "vanilla: BE family (container)", false));
        records.add(new Record(Blocks.OAK_PLANKS, "vanilla: tag member", false));
        records.add(new Record(Blocks.OAK_DOOR, "vanilla: model-level multipart", false));
        records.add(new Record(Blocks.OAK_STAIRS, "vanilla: property-heavy", false));
        records.add(new Record(Blocks.COMMAND_BLOCK,
                "vanilla: classified probe (default policy denial)", true));
        probeRecord = records.get(records.size() - 1);
        for (Record record : records) {
            runCheck6(record);
        }
        for (Record record : records) {
            if (record.exact.startsWith("FAIL") || record.constrained.startsWith("FAIL")
                    || record.mask.startsWith("FAIL")) {
                fail(record.id + " reference legs: exact=" + record.exact + " constrained="
                        + record.constrained + " mask=" + record.mask);
                return false;
            }
        }
        return true;
    }

    private Record current() {
        return records.get(blockIndex);
    }

    private static BlockPos cellA(int index) {
        return new BlockPos(SWEEP_X0 + index, SWEEP_Y, SWEEP_Z_A);
    }

    private static BlockPos cellB(int index) {
        return new BlockPos(SWEEP_X0 + index, SWEEP_Y, SWEEP_Z_B);
    }

    // ------------------------------------------------------------------
    // Check 6 — reference-kind resolution (§33.4 / #128 seam), pure API.
    // ------------------------------------------------------------------

    /**
     * Resolves the block through every reference kind it participates in.
     * Exact always yields one member; constrained (all values unconstrained)
     * expands to the block's full state product; the namespace mask is
     * resolved once per namespace (cache); tag membership is probed against
     * a fixed candidate list — a block no candidate tag holds reports
     * {@code none} (the synthetic set has no tag membership; §33.15's
     * per-block tag leg applies where membership exists).
     */
    private void runCheck6(Record record) {
        BlockState def = record.block.defaultBlockState();
        BlockDescriptor descriptor = BlockStateResolver.descriptorOf(def);
        String id = descriptor.name();
        record.id = id;

        String exactText = new BlockReference.Exact(descriptor).serialize();
        BlockDescriptor[] exactMembers = BlockStateResolver
                .resolveDescriptors(BlockReference.parse(exactText));
        record.exact = exactMembers.length == 1 && exactMembers[0].equals(descriptor)
                ? "pass(1)" : "FAIL(members=" + exactMembers.length + ")";

        if (descriptor.propertyCount() == 0) {
            record.constrained = "n/a(0 properties)";
        } else {
            StringBuilder text = new StringBuilder(id).append('[');
            String[] keys = descriptor.propertyKeys();
            for (int k = 0; k < keys.length; k++) {
                if (k > 0) {
                    text.append(',');
                }
                text.append(keys[k]).append("=*");
            }
            text.append(']');
            BlockDescriptor[] members = BlockStateResolver
                    .resolveDescriptors(BlockReference.parse(text.toString()));
            int possible = record.block.getStateDefinition().getPossibleStates().size();
            boolean contains = containsDescriptor(members, descriptor);
            record.constrained = members.length == possible && contains
                    ? "pass(" + members.length + ")"
                    : "FAIL(members=" + members.length + " possible=" + possible
                            + " containsDefault=" + contains + ")";
        }

        String namespace = id.substring(0, id.indexOf(':'));
        BlockDescriptor[] maskMembers = maskCache.computeIfAbsent(namespace, ns -> {
            try {
                return BlockStateResolver.resolveDescriptors(
                        BlockReference.parse(ns + ":*"));
            } catch (RuntimeException e) {
                return new BlockDescriptor[0];
            }
        });
        record.mask = maskMembers.length > 0 && containsId(maskMembers, id)
                ? "pass(" + maskMembers.length + ")" : "FAIL";

        record.tag = "none";
        for (String tag : TAG_CANDIDATES) {
            BlockDescriptor[] members = tagCache.computeIfAbsent(tag, t -> {
                try {
                    return BlockStateResolver.resolveDescriptors(BlockReference.parse(t));
                } catch (RuntimeException e) {
                    return new BlockDescriptor[0];
                }
            });
            if (containsId(members, id)) {
                record.tag = tag + " (pass, " + members.length + " members)";
                break;
            }
        }
    }

    private static boolean containsDescriptor(BlockDescriptor[] members,
            BlockDescriptor descriptor) {
        for (BlockDescriptor member : members) {
            if (member.equals(descriptor)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsId(BlockDescriptor[] members, String id) {
        for (BlockDescriptor member : members) {
            if (member.name().equals(id)) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------
    // Check 4 — default-state round trip through the core pipeline.
    // ------------------------------------------------------------------

    private DispatchResult dispatchFillA(BlockPos cell, String id) {
        blockSourceA = new CapturingSource(server, level, ownerPlayer,
                "DeltaSweepA" + blockIndex);
        return dispatchFill(cell, id, "fill A #" + blockIndex, blockSourceA);
    }

    private DispatchResult dispatchFillB(BlockPos cell, String id) {
        blockSourceB = new CapturingSource(server, level, ownerPlayer,
                "DeltaSweepB" + blockIndex);
        return dispatchFill(cell, id, "fill B #" + blockIndex, blockSourceB);
    }

    /** Maps a dispatch outcome to the next step; QUOTA_RETRY arms the backoff. */
    private Step next(DispatchResult result, Step doneStep, Step retryTo) {
        if (result == DispatchResult.DONE) {
            return doneStep;
        }
        if (result == DispatchResult.QUOTA_RETRY) {
            retryStep = retryTo;
            return Step.QUOTA_BACKOFF;
        }
        return Step.HALT;
    }

    /** One fill dispatch: rc==1 is the accepted-and-applied proof (§8.1). */
    private DispatchResult dispatchFill(BlockPos cell, String id, String what,
            CapturingSource source) {
        String command = "edit fill " + cell.getX() + " " + cell.getY() + " " + cell.getZ()
                + " " + cell.getX() + " " + cell.getY() + " " + cell.getZ() + " " + id;
        return execute(command, source, what);
    }

    private DispatchResult dispatchUndo(CapturingSource source, String what) {
        // rc==1 on success is the E2E-proven shape for "edit undo 1"; the
        // keys and the restored world state remain the primary proof (§8.1).
        return execute("edit undo 1", source, what);
    }

    /**
     * Executes one command dispatch. rc==1 is success; an E_QUOTA rejection
     * (§26.1 token bucket, wall-clock refill) arms the backoff and retries —
     * the rejected op applied nothing, so re-dispatching is idempotent. Any
     * other failure is final (first-failure-wins).
     */
    private DispatchResult execute(String command, CapturingSource source, String what) {
        int rc;
        try {
            rc = server.getCommands().getDispatcher().execute(command, source);
        } catch (CommandSyntaxException e) {
            fail(what + " dispatch: " + e.getMessage());
            return DispatchResult.FAIL;
        }
        if (rc == 1) {
            quotaRetries = 0;
            return DispatchResult.DONE;
        }
        if (source.sawKey(QUOTA_REJECTED_KEY) && quotaRetries < QUOTA_MAX_RETRIES) {
            quotaRetries++;
            quotaDeadlineNanos = System.nanoTime() + QUOTA_BACKOFF_NANOS;
            LOGGER.info("{} rate-limited (§26.1 bucket) — backing off {} ms "
                    + "(retry {}/{})", what, QUOTA_BACKOFF_NANOS / 1_000_000L,
                    quotaRetries, QUOTA_MAX_RETRIES);
            return DispatchResult.QUOTA_RETRY;
        }
        fail(what + " dispatch rc=" + rc + " (expected 1)"
                + (source.sawKey(QUOTA_REJECTED_KEY) ? " quota retries exhausted" : ""));
        return DispatchResult.FAIL;
    }

    private boolean verifyFillA() {
        Record record = current();
        BlockState landed = level.getBlockState(cellA(blockIndex));
        BlockState expected = record.block.defaultBlockState();
        boolean keys = blockSourceA.sawKey(ACCEPTED_KEY) && blockSourceA.sawKey(COMPLETED_KEY);
        if (!landed.equals(expected) || !keys) {
            fail(record.id + " fill A leg: landed=" + landed + " expected=" + expected
                    + " keys=" + keys);
            return false;
        }
        return true;
    }

    private boolean verifyUndoA() {
        Record record = current();
        BlockState restored = level.getBlockState(cellA(blockIndex));
        boolean keys = blockSourceA.sawKey(UNDO_ACCEPTED_KEY)
                && blockSourceA.sawKey(UNDO_COMPLETED_KEY);
        if (!restored.isAir() || !keys) {
            fail(record.id + " undo A leg: restored=" + restored + " keys=" + keys);
            return false;
        }
        return true;
    }

    // ------------------------------------------------------------------
    // Check 5 — block-entity capture/restore with default data (#124 path).
    // ------------------------------------------------------------------

    /**
     * Lays the fixture: the block's default state placed through the
     * flags-0 primitive (#124's "default data on place" — the entity
     * materialises with its default payload), then the full-metadata NBT
     * snapshot the restore must match byte-for-byte.
     */
    private boolean fixtureB() {
        Record record = current();
        BlockPos cell = cellB(blockIndex);
        level.setBlock(cell, Blocks.AIR.defaultBlockState(), 0);
        level.setBlock(cell, record.block.defaultBlockState(), 0);
        BlockEntity be = level.getBlockEntity(cell);
        if (be == null) {
            fail(record.id + " fixture: no block entity materialised");
            return false;
        }
        try {
            record.beSnapshot = nbtBytes(be.saveWithFullMetadata(level.registryAccess()));
        } catch (IOException e) {
            fail(record.id + " fixture: NBT serialization: " + e.getMessage());
            return false;
        }
        return true;
    }

    private boolean verifyFillB() {
        Record record = current();
        BlockState landed = level.getBlockState(cellB(blockIndex));
        boolean keys = blockSourceB.sawKey(ACCEPTED_KEY) && blockSourceB.sawKey(COMPLETED_KEY);
        if (!landed.is(Blocks.GOLD_BLOCK) || !keys) {
            fail(record.id + " fill B leg: landed=" + landed + " keys=" + keys);
            return false;
        }
        return true;
    }

    private boolean verifyUndoB() {
        Record record = current();
        BlockState restored = level.getBlockState(cellB(blockIndex));
        BlockEntity be = level.getBlockEntity(cellB(blockIndex));
        boolean keys = blockSourceB.sawKey(UNDO_ACCEPTED_KEY)
                && blockSourceB.sawKey(UNDO_COMPLETED_KEY);
        boolean stateOk = restored.equals(record.block.defaultBlockState());
        boolean nbtOk = false;
        if (be != null && record.beSnapshot != null) {
            try {
                nbtOk = Arrays.equals(record.beSnapshot,
                        nbtBytes(be.saveWithFullMetadata(level.registryAccess())));
            } catch (IOException e) {
                nbtOk = false;
            }
        }
        if (!stateOk || !nbtOk || !keys) {
            fail(record.id + " undo B leg: state=" + stateOk + " nbt=" + nbtOk + " keys=" + keys);
            return false;
        }
        return true;
    }

    /** Serializes a tag to its NBT bytes — the byte-for-byte bar (#124). */
    private static byte[] nbtBytes(CompoundTag tag) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        NbtIo.write(tag, new DataOutputStream(out));
        return out.toByteArray();
    }

    // ------------------------------------------------------------------
    // Check 5 alternative branch — classified and reported (§33.15).
    // ------------------------------------------------------------------

    /**
     * The command_block probe: a block-entity-bearing block the default
     * policy classifies (the §33.3 seed denial). The fill is rejected at
     * plan time — typed {@code E_UNSUPPORTED_BLOCK}, the message+hint keys
     * (§22.7), the world untouched: "classified and reported" satisfies
     * check 5 without capture/restore (#125/#126 proved the denial path
     * end-to-end; the sweep proves the default classification reaches it).
     */
    private boolean classifiedProbe() {
        CapturingSource probe = new CapturingSource(server, level, null, "DeltaSweepClassified");
        BlockState before = level.getBlockState(PROBE_POS);
        String command = "edit fill " + PROBE_POS.getX() + " " + PROBE_POS.getY() + " "
                + PROBE_POS.getZ() + " " + PROBE_POS.getX() + " " + PROBE_POS.getY() + " "
                + PROBE_POS.getZ() + " minecraft:command_block";
        try {
            server.getCommands().getDispatcher().execute(command, probe);
        } catch (CommandSyntaxException e) {
            fail("classified probe dispatch: " + e.getMessage());
            return false;
        }
        boolean message = probe.sawKey(DENIED_KEY);
        boolean hint = probe.sawKey(DENIED_HINT_KEY);
        boolean untouched = level.getBlockState(PROBE_POS).equals(before);
        Record record = probeRecord;
        if (message && hint && untouched) {
            record.check4 = "skipped (default policy denial)";
            record.check5 = "classified+reported (denied keys, untouched)";
            classified = 1;
            return true;
        }
        fail("classified probe: message=" + message + " hint=" + hint + " untouched="
                + untouched);
        return false;
    }

    // ------------------------------------------------------------------
    // Drain wait + halt + report (EndToEndHarness pattern).
    // ------------------------------------------------------------------

    private boolean drained(String what) {
        if (OpScheduler.activeCount() != 0) {
            if (++waitTicks > WAIT_TIMEOUT_TICKS) {
                fail(what + " still active after " + waitTicks + " ticks");
                return false;
            }
            return false;
        }
        waitTicks = 0;
        return true;
    }

    private void fail(String detail) {
        if (failure == null) {
            failure = detail;
        }
        failed++;
        ok = false;
    }

    /** Writes the report, logs the proof line, halts with the exit code. */
    private void halt() {
        writeReport();
        int exactPass = 0;
        int constrainedPass = 0;
        int maskPass = 0;
        int tagLegs = 0;
        int roundTripped = 0;
        for (Record record : records) {
            if (record.exact.startsWith("pass")) {
                exactPass++;
            }
            if (record.constrained.startsWith("pass")) {
                constrainedPass++;
            }
            if (record.mask.startsWith("pass")) {
                maskPass++;
            }
            if (record.tag.startsWith("#")) {
                tagLegs++;
            }
            if ("pass".equals(record.check4)) {
                roundTripped++;
            }
        }
        if (ok) {
            // failed/uncaught are 0 on this path by construction (fail()
            // clears ok) — the literals keep the proof line greppable.
            LOGGER.info(PROOF_PREFIX + " OK blocks={} roundTripped={} beTested={} "
                            + "beRoundTripped={} classified={} exact={} constrained={} mask={} "
                            + "tagLegs={} namespaces={} failed=0 uncaught=0 report=sweep-report.json",
                    records.size(), roundTripped, beTestedOf(), beRoundTripped,
                    classified, exactPass, constrainedPass, maskPass, tagLegs,
                    maskCache.size());
        } else {
            LOGGER.error(PROOF_PREFIX + " FAIL reason={} blocks={} beRoundTripped={} "
                            + "classified={} failed={} uncaught={} report=sweep-report.json",
                    failure, records.size(), beRoundTripped, classified, failed, uncaught);
        }
        Runtime.getRuntime().halt(ok ? 0 : 1);
    }

    /** BE-bearing blocks in the round-trip set (the probe is classified). */
    private int beTestedOf() {
        int count = 0;
        for (Record record : records) {
            if (record.beCycle && !record.probe) {
                count++;
            }
        }
        return count;
    }

    /** The §17.8 report: per-block outcomes + the fallback/unsafe/failure listing. */
    private void writeReport() {
        StringBuilder json = new StringBuilder();
        json.append("{\n");
        json.append("  \"sweep\": \"delta-registry\",\n");
        json.append("  \"blocks\": [\n");
        for (int i = 0; i < records.size(); i++) {
            Record record = records.get(i);
            if (i > 0) {
                json.append(",\n");
            }
            json.append("    {\"id\": \"").append(record.id)
                    .append("\", \"class\": \"").append(record.label)
                    .append("\", \"check4\": \"").append(record.check4)
                    .append("\", \"check5\": \"").append(record.check5)
                    .append("\", \"check6\": {\"exact\": \"").append(record.exact)
                    .append("\", \"constrained\": \"").append(record.constrained)
                    .append("\", \"mask\": \"").append(record.mask)
                    .append("\", \"tag\": \"").append(record.tag).append("\"}}");
        }
        json.append("\n  ],\n");
        json.append("  \"summary\": {\"entries\": ").append(records.size())
                .append(", \"failed\": ").append(failed)
                .append(", \"uncaught\": ").append(uncaught)
                .append(", \"classified\": ").append(classified).append("},\n");
        // :5263-5264: the report feeds the documented compatibility list.
        json.append("  \"compatibilityList\": \"docs/compatibility.md\",\n");
        json.append("  \"deferred\": {\n");
        json.append("    \"checks1-3\": \"index/icons/property-editor — UI2-gated (§33.15)\",\n");
        json.append("    \"iconFallbacks\": \"n/a — the icon pipeline does not exist yet (UI2)\",\n");
        json.append("    \"realPacks\": \"deferred — synthetic representative set (decision 2026-12-13)\",\n");
        json.append("    \"claimMatrix\": \"M8 (§17.8)\"\n");
        json.append("  }\n");
        json.append("}\n");
        try {
            Files.writeString(Path.of("sweep-report.json"), json.toString());
        } catch (IOException e) {
            fail("report write: " + e.getMessage());
        }
    }

    /**
     * Offline-fabricated owner holding the §19.4 editor nodes — the same
     * pattern as {@link EndToEndHarness}'s undo player (#62): no
     * connection, no player-list membership, no client. Duplicated (not
     * shared) deliberately: the E2E harness is byte-proof territory and
     * stays untouched (#127 does not refactor proven legs).
     */
    private static final class NodePlayer extends ServerPlayer {

        NodePlayer(MinecraftServer server, ServerLevel level, UUID uuid, String name) {
            super(server, level, new GameProfile(uuid, name), ClientInformation.createDefault());
        }

        @Override
        public PermissionSet permissions() {
            return NODE_PERMISSIONS;
        }
    }
}
