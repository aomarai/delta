package com.aomarai.delta;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;

/**
 * The fluid/waterloggable synthetic representative (#127, §33.15 sweep):
 * a modded-style basin carrying the waterlogging property. Waterlogged
 * blocks are not fluids (§33.8's fluid rule — #126): the basin is a
 * waterloggable-style block, never a fluid block, so the policy fluid
 * gate and this representative cannot collide.
 *
 * <p>Passive by construction (property-level waterlogging, no fluid
 * logic): the sweep's round-trip legs assert state identity, including
 * the waterlogged value surviving descriptor serialization. Registration
 * is gated like {@link SyntheticContextBlock} (#126).
 */
public class SyntheticBasinBlock extends Block {

    public static final BooleanProperty WATERLOGGED = BooleanProperty.create("waterlogged");

    public SyntheticBasinBlock(Identifier id) {
        // setId before construction: 1.21.11 Properties resolve drop/loot
        // defaults against the registry id (same pattern as #124).
        super(Block.Properties.of()
                .setId(ResourceKey.create(Registries.BLOCK, id))
                .strength(2.0F)
                .sound(SoundType.STONE));
        this.registerDefaultState(this.stateDefinition.any().setValue(WATERLOGGED, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(WATERLOGGED);
    }
}
