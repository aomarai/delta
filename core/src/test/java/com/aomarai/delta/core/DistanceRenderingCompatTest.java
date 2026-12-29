package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import org.junit.jupiter.api.Test;

class DistanceRenderingCompatTest {

    @Test
    void lodGuardAllowsRealChunksOnly() {
        LodGuard guard = new LodGuard();
        guard.registerRealChunk(1, 1);
        assertTrue(guard.mayRaycast(1, 1));
        assertFalse(guard.mayRaycast(2, 2));
        LodGuard.LodRefusal refusal = assertThrows(LodGuard.LodRefusal.class, () -> guard.checkEdit(2, 2));
        assertEquals(ErrorCode.E_LOD_REGION, refusal.code());
    }

    @Test
    void modPresenceIsLocalAndReplayModGatesOverlays() {
        ModCompat.ModPresence presence = new ModCompat.ModPresence(Set.of(ModCompat.DISTANT_HORIZONS,
                ModCompat.REPLAY_MOD, ModCompat.SODIUM));
        assertTrue(presence.hasLodMod());
        assertTrue(presence.has(ModCompat.SODIUM));
        assertFalse(presence.overlaysEnabled());
        ModCompat.ModPresence noReplay = new ModCompat.ModPresence(Set.of(ModCompat.IRIS));
        assertTrue(noReplay.overlaysEnabled());
        assertFalse(noReplay.hasLodMod());
    }
}
