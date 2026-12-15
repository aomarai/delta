package com.aomarai.delta;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;

/**
 * The context-sensitive synthetic block (#126, §33.8): a modded-style
 * test double whose placement hook reads the world — it lights up when a
 * non-air block sits to its north. Deterministic by construction (the
 * read is a single neighbor state, §5.2) and the §33.8 "blocks that
 * choose their state from context" case the smart-placement leg proves
 * on a non-vanilla block: the hook is the block's own standard API, so
 * no mod special-casing exists anywhere in Delta (§33.2 principle 2).
 *
 * <p>Registration is gated like {@link SyntheticContainerBlock} (#124):
 * production registries stay untouched outside dev runs.
 */
public class SyntheticContextBlock extends Block {

    /** Whether a non-air block sits north of this one; default off. */
    public static final BooleanProperty ACTIVE = BooleanProperty.create("active");

    public SyntheticContextBlock(Identifier id) {
        // setId before construction: 1.21.11 Properties resolve drop/loot
        // defaults against the registry id (same pattern as #124).
        super(Block.Properties.of()
                .setId(ResourceKey.create(Registries.BLOCK, id))
                .strength(1.5F)
                .sound(SoundType.STONE));
        this.registerDefaultState(this.stateDefinition.any().setValue(ACTIVE, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(ACTIVE);
    }

    /**
     * §33.8 smart-placement hook: {@code active} when the northern
     * neighbor is non-air. The context arrives through a
     * {@code BlockPlaceContext} the server simulates ({@code SmartPlacer}
     * rules — documented constants, no player), so the result is
     * world-deterministic (§5.2).
     */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        Level level = context.getLevel();
        BlockPos north = context.getClickedPos().north();
        boolean active = !level.getBlockState(north).isAir();
        return this.defaultBlockState().setValue(ACTIVE, active);
    }
}
