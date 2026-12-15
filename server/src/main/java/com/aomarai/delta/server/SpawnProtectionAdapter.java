package com.aomarai.delta.server;

import com.aomarai.delta.core.Selection;
import net.minecraft.core.BlockPos;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelData;

/**
 * Built-in spawn-region adapter (#145, §19.8 :1572-1573: "vanilla spawn
 * protection and adventure-mode restrictions are honored through the
 * region permission check unless the player holds editor.bypass.regions").
 *
 * <p>The geometry mirrors the vanilla mechanic, javap-verified against
 * 1.21.11 / NeoForge 21.11.48: {@code MinecraftServer.isUnderSpawnProtection}
 * is a stub in the base class (the real override lives in
 * {@code DedicatedServer}) — the respawn data's dimension must equal the
 * current level's, {@code spawnProtectionRadius()} must be positive, and
 * the protected area is the Chebyshev SQUARE around the respawn position
 * ({@code max(|dx|, |dz|) <= radius}; no y check; square corners are
 * protected). This adapter answers that as an O(1) AABB overlap against
 * the selection — no per-position loop (L74), no allocation per request.
 *
 * <p><b>Deliberate deviation from vanilla:</b> the vanilla method also
 * gates on a non-empty ops list and a non-op player. Those gates govern
 * vanilla's own interaction protection — a separate admission funnel.
 * Here, editor admission (§19.4) governs who passes: the level/node
 * system ({@code editor.bypass.regions}, admin-level default) exempts
 * players in {@link OpAdmission}, so this adapter answers for every
 * player and vanilla's spawn protection keeps governing vanilla
 * interactions untouched.
 *
 * <p>Enablement is a config concern checked at use time by
 * {@link DeltaClaims} ({@code protection.spawn_enabled}, default false —
 * until an admin enables it the behavior is exactly
 * {@link ProtectionProvider#ALLOW_ALL}). The radius comes from the
 * server's own spawn-protection setting (L86 origin:
 * {@code DedicatedServer.spawnProtectionRadius()}, mirroring the
 * {@code spawn-protection} server property) — Delta adds no second knob.
 */
public final class SpawnProtectionAdapter implements ProtectionProvider {

    @Override
    public boolean isRegionProtected(ServerPlayer player, ServerLevel level, Selection selection) {
        // Base-class mechanics are a stub (javap: iconst_0/ireturn) —
        // vanilla spawn protection is dedicated-server-only. A
        // non-dedicated server protects nothing through this adapter.
        if (!(level.getServer() instanceof DedicatedServer dedicated)) {
            return false;
        }
        int radius = dedicated.spawnProtectionRadius();
        if (radius <= 0) {
            return false;
        }
        LevelData.RespawnData respawn = level.getRespawnData();
        // Vanilla compares the dimension keys by identity; equals is
        // strictly safer (key instances are value-equal across reloads).
        if (!respawn.dimension().equals(level.dimension())) {
            return false;
        }
        BlockPos spawn = respawn.pos();
        return overlapsSquare(selection.minX(), selection.maxX(), selection.minZ(),
                selection.maxZ(), spawn.getX(), spawn.getZ(), radius);
    }

    /**
     * Pure Chebyshev-square overlap (package-private: the unit-test seam —
     * negative coordinates, boundary distances, containment in both
     * directions). A selection overlaps the protected square iff their
     * axis-aligned intervals intersect on both axes: a position is
     * protected iff {@code max(|dx|, |dz|) <= radius}, which is exactly
     * the square {@code [spawnX-radius, spawnX+radius] x [spawnZ-radius,
     * spawnZ+radius]}. No y check — vanilla ignores y too. A non-positive
     * radius protects nothing (vanilla gate 4).
     */
    static boolean overlapsSquare(long minX, long maxX, long minZ, long maxZ,
            long spawnX, long spawnZ, int radius) {
        if (radius <= 0) {
            return false;
        }
        long r = radius;
        return minX <= spawnX + r && maxX >= spawnX - r
                && minZ <= spawnZ + r && maxZ >= spawnZ - r;
    }
}
