package com.aomarai.delta.spike;

import io.netty.buffer.Unpooled;
import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

import com.aomarai.delta.DeltaMod;

/**
 * Spike B (#19): vanilla server write-path cost measurement, timeboxed per
 * §31.9. Writes 1M blocks section by section on the server thread and
 * reports per-section write cost plus tick-duration distribution.
 *
 * <p>Property-gated dev scaffolding (system property {@code delta.spike.b}
 * or env {@code DELTA_SPIKE_B}), removed after the spike; NOT production
 * code. Variants bracket the costs the M2 write path must budget for:</p>
 *
 * <ul>
 *   <li>{@code baseline} — raw chunk writes via {@code Level.setBlock} with
 *       flags 0 (includes chunk dirty-marking and heightmap maintenance,
 *       which {@code setBlock} performs internally)</li>
 *   <li>{@code lighting} — writes with {@code UPDATE_NEIGHBORS |
 *       UPDATE_CLIENTS} (immediate block-update + light propagation); the
 *       baseline↔lighting delta brackets the lighting cost that deferred
 *       recalculation (an M2 design lever) would avoid</li>
 *   <li>{@code blockEntities} — lighting variant with a chest block entity
 *       per block (worst-case BE density)</li>
 *   <li>{@code packets} — lighting variant plus clientbound block-update
 *       packet construction + serialization to a discarded buffer
 *       (simulated nearby clients; real channel send cost is network-thread
 *       and out of scope; fresh buffers per packet make this an upper bound)</li>
 * </ul>
 *
 * <p>Tick-duration histograms are recorded separately for the chunk-preload
 * phase (setup, synchronous chunk loads) and the measured write phase.</p>
 */
public final class ApplyPathSpike {

    /** Variant selected by the {@code delta.spike.b} system property. */
    public enum Variant {
        BASELINE,
        LIGHTING,
        BLOCK_ENTITIES,
        PACKETS
    }

    private static final Logger LOGGER = DeltaMod.LOGGER;

    /** 128×128 footprint × 4 sections tall ≈ 1.05M blocks per variant. */
    private static final int AREA = 128;
    private static final int SECTIONS = (AREA / 16) * (AREA / 16) * 4;
    private static final int BASE_Y = -60;

    private final Variant variant;
    private final int xOffset;
    private MinecraftServer server;
    private ServerLevel level;
    private RegistryAccess registryAccess;

    private int phase; // 0 = preload chunk columns, 1 = write, 2 = done
    private int chunkCol;
    private int sectionIdx;
    private long writeNs;
    private long lastTickNanos;
    private int beCount;
    private final long[] preloadSamples = new long[1024];
    private int preloadCount;
    private final long[] writeSamples = new long[SECTIONS + 8];
    private int writeCount;

    public ApplyPathSpike(Variant variant) {
        this.variant = variant;
        this.xOffset = variant.ordinal() * 256;
    }

    @SubscribeEvent
    public void onServerStarting(net.neoforged.neoforge.event.server.ServerStartingEvent event) {
        server = event.getServer();
        registryAccess = server.registryAccess();
        LOGGER.info("SPIKE-B variant={} start", variant);
    }

    @SubscribeEvent
    public void onTick(ServerTickEvent.Post event) {
        long now = System.nanoTime();
        if (lastTickNanos != 0 && phase < 2) {
            long gap = now - lastTickNanos;
            if (phase == 0 && preloadCount < preloadSamples.length) {
                preloadSamples[preloadCount++] = gap;
            } else if (phase == 1 && writeCount < writeSamples.length) {
                writeSamples[writeCount++] = gap;
            }
        }
        lastTickNanos = now;
        if (phase == 0) {
            preloadStep();
        } else if (phase == 1) {
            writeStep();
        }
    }

    private void preloadStep() {
        if (level == null) {
            level = server.overworld();
        }
        int colsPerRow = AREA / 16;
        if (chunkCol >= colsPerRow * colsPerRow) {
            phase = 1;
            LOGGER.info("SPIKE-B preload done; starting writes");
            return;
        }
        int col = chunkCol % colsPerRow;
        int row = chunkCol / colsPerRow;
        level.getChunk(xOffset + col * 16, row * 16); // sync load, setup phase
        chunkCol++;
    }

    private void writeStep() {
        if (sectionIdx >= SECTIONS) {
            finish();
            return;
        }
        int sectionX = (sectionIdx % (AREA / 16)) * 16 + xOffset;
        int sectionZ = (sectionIdx / (AREA / 16)) * 16;
        int sectionY = BASE_Y + (sectionIdx / ((AREA / 16) * (AREA / 16))) * 16;
        long t0 = System.nanoTime();
        for (int dy = 0; dy < 16; dy++) {
            for (int dz = 0; dz < 16; dz++) {
                for (int dx = 0; dx < 16; dx++) {
                    writeOne(sectionX + dx, sectionY + dy, sectionZ + dz);
                }
            }
        }
        long elapsed = System.nanoTime() - t0;
        writeNs += elapsed;
        LOGGER.info("SPIKE-B {} section={}/{} blocks=4096 writeMs={}",
            variant, sectionIdx + 1, SECTIONS, String.format("%.3f", elapsed / 1e6));
        sectionIdx++;
    }

    private void writeOne(int x, int y, int z) {
        BlockPos pos = new BlockPos(x, y, z);
        switch (variant) {
            case BASELINE -> level.setBlock(pos, Blocks.STONE.defaultBlockState(), 0);
            case LIGHTING ->
                level.setBlock(pos, Blocks.STONE.defaultBlockState(),
                    Block.UPDATE_NEIGHBORS | Block.UPDATE_CLIENTS);
            case BLOCK_ENTITIES -> {
                level.setBlock(pos, Blocks.CHEST.defaultBlockState(),
                    Block.UPDATE_NEIGHBORS | Block.UPDATE_CLIENTS);
                if (level.getBlockEntity(pos) == null) {
                    BlockEntity be = new ChestBlockEntity(pos,
                        Blocks.CHEST.defaultBlockState());
                    level.setBlockEntity(be);
                    be.setChanged();
                    beCount++;
                }
            }
            case PACKETS -> {
                level.setBlock(pos, Blocks.STONE.defaultBlockState(),
                    Block.UPDATE_NEIGHBORS | Block.UPDATE_CLIENTS);
                ClientboundBlockUpdatePacket packet =
                    new ClientboundBlockUpdatePacket(pos, Blocks.STONE.defaultBlockState());
                RegistryFriendlyByteBuf buf =
                    new RegistryFriendlyByteBuf(Unpooled.buffer(), registryAccess);
                ClientboundBlockUpdatePacket.STREAM_CODEC.encode(buf, packet);
                buf.release();
            }
            default -> throw new IllegalStateException("unknown variant " + variant);
        }
    }

    private void finish() {
        phase = 2;
        long[] preload = Arrays.copyOf(preloadSamples, preloadCount);
        long[] write = Arrays.copyOf(writeSamples, writeCount);
        Arrays.sort(preload);
        Arrays.sort(write);
        LOGGER.info("SPIKE-B {} DONE sections={} totalWriteMs={} avgWriteMsPerSection={} "
                + "avgMsPerBlock={} bePlaced={} writeTickMs[n={} min={} p50={} p90={} p99={} max={}] "
                + "preloadTickMs[n={} min={} p50={} p90={} p99={} max={}]",
            variant, SECTIONS, String.format("%.1f", writeNs / 1e6),
            String.format("%.3f", writeNs / 1e6 / SECTIONS),
            String.format("%.6f", writeNs / 1e6 / (SECTIONS * 4096L)), beCount,
            write.length, fmtMs(minMs(write)), fmtMs(percentileMs(write, 50)),
            fmtMs(percentileMs(write, 90)), fmtMs(percentileMs(write, 99)),
            fmtMs(maxMs(write)),
            preload.length, fmtMs(minMs(preload)), fmtMs(percentileMs(preload, 50)),
            fmtMs(percentileMs(preload, 90)), fmtMs(percentileMs(preload, 99)),
            fmtMs(maxMs(preload)));
        LOGGER.info("SPIKE-B exiting");
        // stopServer() from inside a tick event can hang the dev server's
        // shutdown (empty-server pause interferes). System.exit(0) hung too:
        // NeoForge shutdown hooks deadlocked and the JVM stayed alive holding
        // port 25565 and world/session.lock, breaking every later run. All
        // measurements are already flushed (logback immediateFlush), world
        // persistence is irrelevant, so halt without hooks.
        Runtime.getRuntime().halt(0);
    }

    private static double minMs(long[] sortedNanos) {
        return sortedNanos.length == 0 ? 0 : sortedNanos[0] / 1e6;
    }

    private static double maxMs(long[] sortedNanos) {
        return sortedNanos.length == 0 ? 0 : sortedNanos[sortedNanos.length - 1] / 1e6;
    }

    private static double percentileMs(long[] sortedNanos, int pct) {
        if (sortedNanos.length == 0) {
            return 0;
        }
        int idx = (int) Math.min(sortedNanos.length - 1L,
            Math.round(pct / 100.0 * (sortedNanos.length - 1)));
        return sortedNanos[idx] / 1e6;
    }

    private static String fmtMs(double ms) {
        return String.format("%.2f", ms);
    }
}
