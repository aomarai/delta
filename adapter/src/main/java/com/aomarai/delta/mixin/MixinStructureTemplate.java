package com.aomarai.delta.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Structure template hook (M15, #286): records the most recent
 * placement origin so the LOD guard (#288) can refuse edits against
 * LOD-only regions. Observation only — placement itself is unchanged.
 */
@Mixin(StructureTemplate.class)
public class MixinStructureTemplate {

    @Unique
    private static BlockPos delta$lastPlacement;

    public static BlockPos delta$lastPlacement() {
        return delta$lastPlacement;
    }

    @Inject(method = "placeInWorld", at = @At("HEAD"))
    private void delta$onPlaceInWorld(ServerLevelAccessor level, BlockPos origin, BlockPos offset,
            StructurePlaceSettings settings, RandomSource random, int data, CallbackInfoReturnable<Boolean> cir) {
        delta$lastPlacement = origin.immutable();
    }
}
