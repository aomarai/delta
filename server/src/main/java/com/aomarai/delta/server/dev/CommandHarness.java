package com.aomarai.delta.server.dev;

import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.server.OpScheduler;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

/**
 * Dev-world proof harness for the #46 command surface (§19.5; the basis of
 * #48's headless e2e test): executes {@code /edit fill}, {@code /edit status}
 * and {@code /edit cancel} through the real brigadier dispatcher from a
 * console {@link CommandSourceStack}, waits for the budgeted multi-tick
 * fill job (#47) to drain the scheduler, verifies every position reads back
 * as the target block, and logs the result — one run, no client.
 *
 * <p>Property-gated dev scaffolding (system property
 * {@code delta.dev.commands} or env {@code DELTA_DEV_COMMANDS}; registered by
 * {@link DevHarnesses}); default off, zero production impact. NOT production
 * code.
 *
 * <p>The box (x,z 4..12, y −59..−51) is a single chunk column (0, 0), section
 * y −4, entirely stone underground in a fresh world, and the target
 * ({@code minecraft:gold_block}) never generates naturally — so the expected
 * result is deterministic and the proof is exact. Termination follows
 * {@link FillApplyHarness}'s documented pattern: {@code Runtime.halt} without
 * shutdown hooks (stopServer() hangs the dev server; System.exit deadlocks
 * NeoForge shutdown hooks holding port 25565 and world/session.lock). World
 * persistence is irrelevant for a proof run.
 */
public final class CommandHarness {

    private static final Logger LOGGER = DeltaMod.LOGGER;

    /** Box corners, inclusive: 9×9×9 = 729 positions, one chunk column. */
    private static final int MIN_X = 4;
    private static final int MIN_Y = -59;
    private static final int MIN_Z = 4;
    private static final int MAX_X = 12;
    private static final int MAX_Y = -51;
    private static final int MAX_Z = 12;
    private static final int EXPECTED_BLOCKS = 729;

    /** Tick budget to wait for the fill job to finish before verifying. */
    private static final int WAIT_TIMEOUT_TICKS = 200;

    /** The commands under proof (§19.5): vanilla /fill syntax, console source. */
    private static final String FILL_COMMAND = "edit fill 4 -59 4 12 -51 12 minecraft:gold_block";
    private static final String STATUS_COMMAND = "edit status";
    private static final String CANCEL_COMMAND = "edit cancel";

    private MinecraftServer server;
    private ServerLevel level;
    private int phase; // 0 = execute commands, 1 = await job completion, 2 = halt
    private int waitTicks;
    private int fillRc;
    private int statusRc;
    private int cancelRc;
    private boolean ok;

    @SubscribeEvent
    public void onServerStarting(ServerStartingEvent event) {
        server = event.getServer();
        level = server.overworld();
        LOGGER.info("COMMANDS harness active; level={}", level);
    }

    @SubscribeEvent
    public void onTick(ServerTickEvent.Post event) {
        switch (phase) {
            case 0 -> {
                // A dispatch error fast-forwards to halt next tick — there
                // is no job to wait for.
                phase = run() ? 1 : 2;
            }
            case 1 -> {
                // Since #47 the fill applies as a budgeted multi-tick job:
                // wait for the scheduler to drain before verifying.
                if (OpScheduler.activeCount() == 0) {
                    verify();
                    phase = 2;
                } else if (++waitTicks > WAIT_TIMEOUT_TICKS) {
                    LOGGER.error("COMMANDHARNESS FAIL: fill job still active after {} ticks",
                            waitTicks);
                    ok = false;
                    phase = 2;
                }
            }
            default -> {
                // One extra tick so the run's log lines land and the tick
                // completes before halting (FillApplyHarness's documented
                // shutdown-deadlock rationale).
                Runtime.getRuntime().halt(ok ? 0 : 1);
            }
        }
    }

    /**
     * Executes the three commands under proof. Returns false on a dispatch
     * error (the run halts next tick — there is no job to wait for).
     */
    private boolean run() {
        level.getChunk(0, 0); // synchronous load, setup phase
        CommandSourceStack source = new CommandSourceStack(server, Vec3.ZERO, Vec2.ZERO, level,
                LevelBasedPermissionSet.OWNER, "DeltaHarness",
                Component.literal("DeltaHarness"), server, null);
        try {
            fillRc = server.getCommands().getDispatcher().execute(FILL_COMMAND, source);
            statusRc = server.getCommands().getDispatcher().execute(STATUS_COMMAND, source);
            cancelRc = server.getCommands().getDispatcher().execute(CANCEL_COMMAND, source);
        } catch (CommandSyntaxException e) {
            LOGGER.error("COMMANDHARNESS FAIL dispatch: {}", e.getMessage());
            ok = false;
            return false;
        }
        return true;
    }

    /** Verifies every fill position after the scheduler has drained the job. */
    private void verify() {
        int mismatches = 0;
        BlockPos firstMismatch = null;
        for (int x = MIN_X; x <= MAX_X; x++) {
            for (int y = MIN_Y; y <= MAX_Y; y++) {
                for (int z = MIN_Z; z <= MAX_Z; z++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    if (!level.getBlockState(pos).is(Blocks.GOLD_BLOCK)) {
                        mismatches++;
                        if (firstMismatch == null) {
                            firstMismatch = pos;
                        }
                    }
                }
            }
        }
        ok = mismatches == 0 && fillRc == 1 && statusRc == 1 && cancelRc == 1;
        if (ok) {
            LOGGER.info("COMMANDHARNESS OK blocks={} mismatches=0 fillRc={} statusRc={} cancelRc={}",
                    EXPECTED_BLOCKS, fillRc, statusRc, cancelRc);
        } else {
            LOGGER.error("COMMANDHARNESS FAIL blocks={} mismatches={} firstMismatch={} "
                            + "fillRc={} statusRc={} cancelRc={}",
                    EXPECTED_BLOCKS, mismatches, firstMismatch, fillRc, statusRc, cancelRc);
        }
    }
}
