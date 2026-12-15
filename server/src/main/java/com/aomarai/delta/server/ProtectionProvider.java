package com.aomarai.delta.server;

import com.aomarai.delta.core.Selection;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * Whether a selection intersects a protected region (§19.4, §22.6
 * {@code E_PROTECTED}). Landed in M8 (#145): the built-in
 * {@link SpawnProtectionAdapter} (config-gated) and the mod-claim
 * registry {@link DeltaClaims} compose behind this seam. #47 makes the
 * provider pluggable per world (registration is per dimension).
 *
 * <p>Implementations must be cheap and side-effect free — admission calls
 * them per request, and the answer feeds a typed rejection (§22.6), never
 * a world change.
 */
public interface ProtectionProvider {

    /**
     * The default semantics: nothing is protected until an admin enables
     * the built-in adapter or a claim mod registers (#145, §19.4).
     * {@link DeltaClaims} composes to exactly this behavior while the
     * spawn gate is off and no adapters are registered.
     */
    ProtectionProvider ALLOW_ALL = new ProtectionProvider() {
        @Override
        public boolean isRegionProtected(ServerPlayer player, ServerLevel level,
                Selection selection) {
            return false;
        }
    };

    /** True when the selection intersects a region protected for this player. */
    boolean isRegionProtected(ServerPlayer player, ServerLevel level, Selection selection);
}
