package com.aomarai.delta.server;

import com.aomarai.delta.BlockStateResolver;
import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.OldStateReader;
import java.util.HashMap;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

/**
 * Server-side {@link OldStateReader} over a live {@link Level} (#150):
 * the section-batched old-state reads behind the replace op's plan-time
 * mask evaluation (§21.2 palette-first granularity, §21.3 step 2).
 *
 * <p>Server thread only (AGENTS hard rule 3): the replace plan runs
 * synchronously on the server thread inside {@link OpPipeline#execute};
 * nothing here is reachable from a worker thread.
 *
 * <p>Hot-path discipline (AGENTS L74 — no allocation in inner loops):
 * reads go through the primitive {@link LevelChunkSection#getBlockState(int,
 * int, int)} path with local masked coordinates — exactly the call vanilla
 * {@code LevelChunk.getBlockState(BlockPos)} makes once its debug-state
 * detour misses — and the descriptor cache is keyed by canonical
 * {@link BlockState} identity (vanilla states are canonical instances;
 * OpJob's {@code descriptorCache} uses the same property), so one
 * descriptor is allocated per block type per reader, not per position.
 *
 * <p>Air semantics match vanilla's: an unloaded column, a null or
 * {@code hasOnlyAir()} section, or a Y outside the chunk's section range
 * reads as air (below/above the world is air). The replace plan
 * pre-checks every selection column with a typed {@code E_UNLOADED}
 * rejection before this reader exists, so the unloaded fallback is a
 * degradation path, never the expected one — a plan-phase read never
 * writes, and degrading to air cannot corrupt the world.
 */
final class LevelOldStateReader implements OldStateReader {

    private final Level level;
    private final HashMap<BlockState, BlockDescriptor> descriptorCache = new HashMap<>();
    private final BlockDescriptor air;

    LevelOldStateReader(Level level) {
        this.level = level;
        this.air = BlockDescriptor.of("minecraft:air");
    }

    @Override
    public void readSection(long sx, long sy, long sz, BlockDescriptor[] out) {
        int chunkX = (int) sx; // sections and chunks share the 16-block
        int chunkZ = (int) sz; // horizontal grid
        LevelChunkSection section = sectionAt(chunkX, chunkZ, (int) sy);
        // Canonical y-major storage layout: ((y << 8) | (z << 4) | x) in
        // section-local coordinates — the layout SectionDelta refs use.
        int index = 0;
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    BlockState state =
                            section == null ? null : section.getBlockState(x, y, z);
                    out[index++] = state == null ? air : descriptorOf(state);
                }
            }
        }
    }

    /**
     * The section at absolute section coordinates, or {@code null} when
     * the section reads as air: unloaded column (the caller pre-checked),
     * null or air-only section, or a Y outside the chunk's section range
     * (vanilla {@code LevelChunk.getBlockState} semantics: a negative or
     * too-large section index is air).
     */
    private LevelChunkSection sectionAt(int chunkX, int chunkZ, int sectionY) {
        ServerChunkCache cache = (ServerChunkCache) level.getChunkSource();
        LevelChunk chunk = cache.getChunkNow(chunkX, chunkZ);
        if (chunk == null) {
            return null;
        }
        LevelChunkSection[] sections = chunk.getSections();
        // getSectionIndex maps a block Y to the chunk's section array index
        // (world-min-section offset included); the section's base block Y
        // is sectionY << 4. An overflowing shift degrades to an index the
        // bounds check rejects — air, never a wild access.
        int index = chunk.getSectionIndex(sectionY << 4);
        if (index < 0 || index >= sections.length) {
            return null;
        }
        LevelChunkSection section = sections[index];
        return section == null || section.hasOnlyAir() ? null : section;
    }

    /**
     * Exact descriptor of a canonical {@link BlockState}, cached by state
     * identity — the OpJob capture-cache pattern (#59): vanilla states are
     * canonical instances, so a section of one block type allocates one
     * descriptor, not 4096.
     */
    private BlockDescriptor descriptorOf(BlockState state) {
        BlockDescriptor cached = descriptorCache.get(state);
        if (cached == null) {
            cached = BlockStateResolver.descriptorOf(state);
            descriptorCache.put(state, cached);
        }
        return cached;
    }
}
