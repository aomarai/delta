package com.aomarai.delta.server;

import com.aomarai.delta.core.LodGuard;
import com.aomarai.delta.core.Selection;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.jspecify.annotations.NullMarked;

/**
 * LOD protection adapter (M15, #288): treats LOD-only regions as
 * protected so admission refuses edits against them with
 * {@code E_PROTECTED} (§22.6), complementing the typed
 * {@link LodGuard.LodRefusal} at the edit layer. Extends the
 * {@link DeltaClaims} / {@link ProtectionProvider} composition.
 */
@NullMarked
public final class LodProtectionAdapter implements ProtectionProvider {

    private final LodGuard guard;

    public LodProtectionAdapter(LodGuard guard) {
        this.guard = guard;
    }

    @Override
    public boolean isRegionProtected(ServerPlayer player, ServerLevel level, Selection selection) {
        // Section coordinates are chunk coordinates for x/z (16 blocks).
        return !guard.isRealChunk(selection.sectionMinX(), selection.sectionMinZ())
                || !guard.isRealChunk(selection.sectionMaxX(), selection.sectionMaxZ());
    }
}
