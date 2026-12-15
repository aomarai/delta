package com.aomarai.delta.server.dev;

import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.FillOperation;
import com.aomarai.delta.core.FillParameters;
import com.aomarai.delta.core.Selection;
import com.aomarai.delta.network.C2SOpRequest;
import com.aomarai.delta.network.DeltaProtocol;
import com.aomarai.delta.network.S2COpCompleted;
import com.aomarai.delta.network.S2COpRejected;
import com.aomarai.delta.server.OpPipeline;
import com.aomarai.delta.server.PolicySubject;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

/**
 * Dev-world proof harness for the #45 apply pipeline (§4.3; the basis of
 * #48's headless e2e test): fills an underground 32×32×32 box with dirt
 * through {@link OpPipeline} on a dedicated server, verifies every position
 * reads back as dirt, and logs the reply sequence — one run, no client.
 *
 * <p>Since #47 {@link OpPipeline#execute} plans synchronously and then
 * submits a budgeted multi-tick job, so the harness runs as an async phase
 * machine: submit → wait for a terminal reply (or a tick-budget timeout) →
 * verify the world → halt. The 32768-block box completes in a handful of
 * ticks at the scheduler's 10 ms budget.
 *
 * <p>Property-gated dev scaffolding (system property
 * {@code delta.dev.fillapply} or env {@code DELTA_DEV_FILLAPPLY}; registered
 * by {@link DevHarnesses}); default off, zero production impact. NOT
 * production code.
 *
 * <p>The box (x,z 4..35, y −59..−28) is entirely stone/bedrock underground
 * in a fresh world, so every cell changes — exercising the write + fix-up
 * paths rather than the skip path. Termination follows the halt pattern
 * Spike B established: {@code Runtime.halt} without shutdown hooks
 * (stopServer() hangs the dev server; System.exit deadlocks NeoForge
 * shutdown hooks holding port 25565 and world/session.lock). World
 * persistence is irrelevant for a proof run.
 */
public final class FillApplyHarness {

    private static final Logger LOGGER = DeltaMod.LOGGER;

    /** Box corners, inclusive: 32×32×32 = 32768 positions, sections y −4..−2. */
    private static final int MIN_X = 4;
    private static final int MIN_Y = -59;
    private static final int MIN_Z = 4;
    private static final int MAX_X = 35;
    private static final int MAX_Y = -28;
    private static final int MAX_Z = 35;
    private static final int EXPECTED_BLOCKS = 32768;

    /** Chunk columns covering the box: x,z ∈ {0,1,2} → 9 columns. */
    private static final int CHUNKS_PER_AXIS = 3;

    /** Tick budget to wait for a terminal reply before declaring failure. */
    private static final int WAIT_TIMEOUT_TICKS = 200;

    private ServerLevel level;
    private final List<CustomPacketPayload> replies = new ArrayList<>();
    private int phase; // 0 = submit, 1 = await terminal reply, 2 = halt
    private int waitTicks;
    private boolean ok;

    @SubscribeEvent
    public void onServerStarting(ServerStartingEvent event) {
        level = event.getServer().overworld();
        LOGGER.info("FILLAPPLY harness active; level={}", level);
    }

    @SubscribeEvent
    public void onTick(ServerTickEvent.Post event) {
        switch (phase) {
            case 0 -> submit();
            case 1 -> {
                if (terminalReceived()) {
                    verify();
                    phase = 2;
                } else if (++waitTicks > WAIT_TIMEOUT_TICKS) {
                    LOGGER.error("FILLAPPLY FAIL: no terminal reply after {} ticks; replies={}",
                            waitTicks, replies);
                    ok = false;
                    phase = 2;
                }
            }
            default -> {
                // One extra tick so the run's log lines land and the tick
                // completes before halting (Spike B's documented
                // shutdown-deadlock rationale).
                Runtime.getRuntime().halt(ok ? 0 : 1);
            }
        }
    }

    private void submit() {
        preloadChunks();
        C2SOpRequest request = new C2SOpRequest(DeltaProtocol.PROTOCOL_VERSION, 1L,
                FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION,
                Selection.box(MIN_X, MIN_Y, MIN_Z, MAX_X, MAX_Y, MAX_Z),
                FillParameters.of(BlockDescriptor.of("minecraft:dirt")).toBytes(),
                0L, 0, EXPECTED_BLOCKS);
        // owner = null: the harness job holds no JobTracker slot (console-like
        // trusted channel), so it cannot interact with the in-flight cap.
        OpPipeline.execute(level, request, replies::add, null, PolicySubject.CONSOLE);
        phase = 1;
    }

    /** True once a terminal reply (completed or rejected) has been received. */
    private boolean terminalReceived() {
        for (CustomPacketPayload reply : replies) {
            if (reply instanceof S2COpCompleted || reply instanceof S2COpRejected) {
                return true;
            }
        }
        return false;
    }

    private void verify() {
        int mismatches = 0;
        BlockPos firstMismatch = null;
        for (int x = MIN_X; x <= MAX_X; x++) {
            for (int y = MIN_Y; y <= MAX_Y; y++) {
                for (int z = MIN_Z; z <= MAX_Z; z++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    if (!level.getBlockState(pos).is(Blocks.DIRT)) {
                        mismatches++;
                        if (firstMismatch == null) {
                            firstMismatch = pos;
                        }
                    }
                }
            }
        }
        ok = mismatches == 0;
        if (ok) {
            LOGGER.info("FILLAPPLY OK blocks={} mismatches=0 replies={}",
                    EXPECTED_BLOCKS, replies);
        } else {
            LOGGER.error("FILLAPPLY FAIL blocks={} mismatches={} firstMismatch={} replies={}",
                    EXPECTED_BLOCKS, mismatches, firstMismatch, replies);
        }
    }

    private void preloadChunks() {
        for (int cx = 0; cx < CHUNKS_PER_AXIS; cx++) {
            for (int cz = 0; cz < CHUNKS_PER_AXIS; cz++) {
                level.getChunk(cx, cz); // synchronous load, setup phase
            }
        }
    }
}
