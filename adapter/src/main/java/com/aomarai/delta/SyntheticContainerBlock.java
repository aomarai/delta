package com.aomarai.delta;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The synthetic modded-style block (#124, §33.15): a full cube whose state
 * materialises {@link SyntheticContainerBlockEntity} on placement. The
 * 1.21.11 placement path tests {@code BlockState.hasBlockEntity()}, which
 * reduces to {@code getBlock() instanceof EntityBlock} — implementing the
 * interface is what makes the flags-0 {@code setBlock} write create the
 * entity (§33.11 default data on place).
 */
public class SyntheticContainerBlock extends Block implements EntityBlock {

    public SyntheticContainerBlock(Identifier id) {
        // The 1.21.11 Properties resolve their drop/loot defaults against
        // the block's registry id — setId must happen before construction
        // (DeferredRegister.Blocks hands the id to the factory).
        super(Block.Properties.of()
                .setId(ResourceKey.create(Registries.BLOCK, id))
                .strength(1.5F)
                .sound(SoundType.STONE));
        this.registerDefaultState(this.stateDefinition.any());
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new SyntheticContainerBlockEntity(pos, state);
    }
}
