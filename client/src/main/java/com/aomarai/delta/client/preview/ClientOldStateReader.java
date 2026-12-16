package com.aomarai.delta.client.preview;

import com.aomarai.delta.BlockStateResolver;
import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.OldStateReader;
import java.util.HashMap;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The client-side {@link OldStateReader} (#151, §6.5): replace previews
 * read old states through the client's loaded-world view instead of the
 * server's. Contract per {@link OldStateReader}: every one of the 4096
 * positions of the section filled in the canonical layout
 * ({@code (localY << 8) | (localZ << 4) | localX}), positions with no
 * real state — unloaded chunk columns or y outside the build extent
 * (§21.2) — carrying the air descriptor.
 *
 * <p>Air-for-unloaded is safe for the mask semantics: {@link
 * com.aomarai.delta.core.ReplaceOperation#matches} compares descriptors
 * exactly, so an air descriptor never matches a non-air from-mask —
 * unloaded regions contribute no deltas rather than guesses (§5.3
 * unknown-vs-real; the §5.3 hatching is the preview's marking for them).
 *
 * <p>Threading: client thread only (§hard rule 3) — recompute calls it
 * there, and the mesh worker never sees live state. Descriptor
 * conversion is cached per canonical state (interned reference equality,
 * §20.2 — the same pattern as the server's undo conflict check): a
 * 4096-position section of repeated states resolves each distinct state
 * once (AGENTS L74).
 */
public final class ClientOldStateReader implements OldStateReader {

    /** The contract's descriptor for absent state (§21.2). */
    private static final BlockDescriptor AIR = BlockDescriptor.of("minecraft:air");

    private final PreviewWorldReader<BlockState> reader;
    private final HashMap<BlockState, BlockDescriptor> descriptorCache = new HashMap<>();

    public ClientOldStateReader(PreviewWorldReader<BlockState> reader) {
        this.reader = reader;
    }

    @Override
    public void readSection(long sectionX, long sectionY, long sectionZ,
            BlockDescriptor[] out) {
        long baseX = sectionX << 4;
        long baseY = sectionY << 4;
        long baseZ = sectionZ << 4;
        for (int localY = 0; localY < 16; localY++) {
            long worldY = baseY + localY;
            for (int localZ = 0; localZ < 16; localZ++) {
                long worldZ = baseZ + localZ;
                int row = (localY << 8) | (localZ << 4);
                for (int localX = 0; localX < 16; localX++) {
                    long worldX = baseX + localX;
                    if (!reader.isLoaded(worldX, worldY, worldZ)) {
                        out[row | localX] = AIR;
                        continue;
                    }
                    BlockState state = reader.stateAt(worldX, worldY, worldZ);
                    out[row | localX] = descriptorCache.computeIfAbsent(state,
                            BlockStateResolver::descriptorOf);
                }
            }
        }
        // The loops cover exactly SECTION_VOLUME positions (16³);
        // out.length is guaranteed by the OldStateReader contract.
    }
}
