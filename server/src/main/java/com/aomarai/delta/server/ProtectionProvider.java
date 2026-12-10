package com.aomarai.delta.server;

import com.aomarai.delta.core.Selection;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * Whether a selection intersects a protected region (§19.4, §22.6
 * {@code E_PROTECTED}). M2 has no claim system: the only implementation is
 * {@link #ALLOW_ALL}. M8 lands the claim adapters (protected spawn,
 * fake-player regions, mod claims) behind this seam, and #47 makes the
 * provider pluggable per world.
 *
 * <p>Implementations must be cheap and side-effect free — admission calls
 * them per request, and the answer feeds a typed rejection (§22.6), never
 * a world change.
 */
public interface ProtectionProvider {

    /**
     * The M2 default: nothing is protected until the claim system lands
     * (§19.4, M8).
     */
    ProtectionProvider ALLOW_ALL = new ProtectionProvider() {
        @Override
        public boolean isRegionProtected(ServerPlayer player, ServerLevel level,
                Selection selection) {
            return false;
        }

        @Override
        public String sourceName() {
            return "none";
        }
    };

    /** True when the selection intersects a region protected for this player. */
    boolean isRegionProtected(ServerPlayer player, ServerLevel level, Selection selection);

    /**
     * Human-readable name of the protection source, for the audit log
     * (§25.3) — the rejection names the source when available (§22.6).
     */
    String sourceName();
}
