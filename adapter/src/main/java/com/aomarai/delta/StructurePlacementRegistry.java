package com.aomarai.delta;

/**
 * Structure placement observability holder (M15, #286): records the
 * most recent structure-template placement origin so the LOD guard
 * (#288) can refuse edits against LOD-only regions. Plain holder
 * (not a mixin) for the same reason as {@link LightFastPathRegistry}.
 */
public final class StructurePlacementRegistry {

    private static net.minecraft.core.BlockPos lastPlacement;

    private StructurePlacementRegistry() {}

    /** Record a placement origin. */
    public static void recordPlacement(net.minecraft.core.BlockPos origin) {
        lastPlacement = origin.immutable();
    }

    /** The most recent placement origin, or {@code null}. */
    public static net.minecraft.core.BlockPos lastPlacement() {
        return lastPlacement;
    }
}
