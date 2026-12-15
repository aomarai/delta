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
 * The multi-part synthetic representative (#127, §33.15 sweep): a
 * connection-style block in the fence/wall family — four connection
 * properties whose default state (all detached) is the base of the
 * property product. True entity-level multi-part (door/bed pairing) is
 * updateShape-driven, not placement-hook-driven (§33.8's multi-part
 * scope note in #126); the connection family is the placement-relevant
 * representative, and the vanilla oak door leg covers the model-level
 * multipart case.
 *
 * <p>Passive by construction (connections are declared state, never
 * derived): the sweep's round-trip legs assert state identity.
 * Registration is gated like {@link SyntheticContextBlock} (#126).
 */
public class SyntheticLatticeBlock extends Block {

    public static final BooleanProperty NORTH = BooleanProperty.create("north");
    public static final BooleanProperty EAST = BooleanProperty.create("east");
    public static final BooleanProperty SOUTH = BooleanProperty.create("south");
    public static final BooleanProperty WEST = BooleanProperty.create("west");

    public SyntheticLatticeBlock(Identifier id) {
        // setId before construction: 1.21.11 Properties resolve drop/loot
        // defaults against the registry id (same pattern as #124).
        super(Block.Properties.of()
                .setId(ResourceKey.create(Registries.BLOCK, id))
                .strength(1.5F)
                .sound(SoundType.WOOD));
        this.registerDefaultState(this.stateDefinition.any()
                .setValue(NORTH, false)
                .setValue(EAST, false)
                .setValue(SOUTH, false)
                .setValue(WEST, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(NORTH, EAST, SOUTH, WEST);
    }
}
