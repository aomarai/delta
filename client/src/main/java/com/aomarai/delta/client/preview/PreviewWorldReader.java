package com.aomarai.delta.client.preview;

import java.util.function.LongPredicate;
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
 * total — a position reports {@code false} when its chunk column is not
 * loaded client-side or when y falls outside the dimension's build
 * extent (§21.2), and the preview marks the region unknown (hatched),
 * never a guess or a garbage read. {@link #stateAt(long, long, long)}
 * requires a loaded position; a caller that skips the check gets a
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
     * negative-safe). y is not the probe's question — chunks are columns;
     * the height extent is the reader's own check (§21.2).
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
    private final LongPredicate yInWorld;

    public PreviewWorldReader(ChunkProbe probe, ChunkStates<S> states) {
        this(probe, states, y -> true);
    }

    public PreviewWorldReader(ChunkProbe probe, ChunkStates<S> states,
            LongPredicate yInWorld) {
        this.probe = probe;
        this.states = states;
        this.yInWorld = yInWorld;
    }

    /**
     * True when the position is readable client-side: its chunk column is
     * loaded AND y is inside the dimension's build extent (§21.2). The
     * total unknown signal for §5.3 marking; never throws.
     */
    public boolean isLoaded(long x, long y, long z) {
        return yInWorld.test(y) && probe.isChunkLoaded((int) (x >> 4), (int) (z >> 4));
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

    /**
     * Height-range predicate over a dimension's build extent (§21.2):
     * y is available inside {@code [minBuildHeight, minBuildHeight +
     * worldHeight)} — the same bounds admission enforces server-side
     * (E_OUT_OF_WORLD).
     */
    public static LongPredicate buildHeightRange(int minBuildHeight, int worldHeight) {
        return y -> y >= minBuildHeight && y < minBuildHeight + worldHeight;
    }

    /** Production binding over the client level (§Dist.CLIENT only). */
    public static PreviewWorldReader<BlockState> forLevel(ClientLevel level) {
        ChunkProbe probe = (chunkX, chunkZ) ->
                level.getChunkSource().getChunkNow(chunkX, chunkZ) != null;
        ChunkStates<BlockState> states = (x, y, z) ->
                level.getBlockState(new BlockPos((int) x, (int) y, (int) z));
        return new PreviewWorldReader<>(probe, states, buildHeightRange(
                level.dimensionType().minY(), level.dimensionType().logicalHeight()));
    }
}
