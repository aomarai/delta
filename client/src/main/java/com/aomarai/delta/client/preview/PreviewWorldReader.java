package com.aomarai.delta.client.preview;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Read-only preview view of the client's loaded world (§5.1, §5.3): the
 * seam the preview renderer uses to tell real block states apart from
 * unknown regions, and to read current states for patch diffing and
 * changed-block counts.
 *
 * <p>Threading (§hard rule 3): preview computation runs on the client
 * thread against this reader; worker-thread meshing (#106) consumes
 * finished geometry handed over from it, never this reader itself.
 *
 * <p>Unknown vs real (§5.3): {@link #isLoaded(long, long, long)} is
 * total — a position whose chunk column is not loaded client-side
 * reports {@code false} and the preview marks the region unknown
 * (hatched), never a guess. {@link #stateAt(long, long, long)} requires
 * a loaded position; a caller that skips the check gets a
 * programming-error exception, never a silently wrong state.
 *
 * <p>The state type parameter {@code S} lets unit tests fake states
 * without bootstrapping the block registry; production binds
 * {@code S = BlockState} via {@link #forLevel(ClientLevel)}.
 */
public final class PreviewWorldReader<S> {

    /**
     * Chunk-column availability probe. Chunk coordinates are the
     * arithmetic shift of block coordinates (§21.1: floorDiv by 16,
     * negative-safe); y is not part of the question — chunks are columns.
     */
    public interface ChunkProbe {
        boolean isChunkLoaded(int chunkX, int chunkZ);
    }

    /** Current-state source for positions known loaded. */
    public interface ChunkStates<S> {
        S stateAt(long x, long y, long z);
    }

    private final ChunkProbe probe;
    private final ChunkStates<S> states;

    public PreviewWorldReader(ChunkProbe probe, ChunkStates<S> states) {
        this.probe = probe;
        this.states = states;
    }

    /**
     * True when the position's chunk column is loaded client-side. The
     * total unknown signal for §5.3 marking; never throws.
     */
    public boolean isLoaded(long x, long y, long z) {
        return probe.isChunkLoaded((int) (x >> 4), (int) (z >> 4));
    }

    /**
     * Current state at a position. Precondition: {@link #isLoaded}
     * returned true for it.
     */
    public S stateAt(long x, long y, long z) {
        if (!isLoaded(x, y, z)) {
            throw new IllegalStateException(
                    "stateAt on an unloaded position: " + x + ", " + y + ", " + z);
        }
        return states.stateAt(x, y, z);
    }

    /** Production binding over the client level (§Dist.CLIENT only). */
    public static PreviewWorldReader<BlockState> forLevel(ClientLevel level) {
        ChunkProbe probe = (chunkX, chunkZ) ->
                level.getChunkSource().getChunkNow(chunkX, chunkZ) != null;
        ChunkStates<BlockState> states = (x, y, z) ->
                level.getBlockState(new BlockPos((int) x, (int) y, (int) z));
        return new PreviewWorldReader<>(probe, states);
    }
}
