package com.aomarai.delta.server;

import com.aomarai.delta.BlockStateResolver;
import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.core.BlockDescriptor;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.DirectionalPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

/**
 * Smart-placement context simulation (#126, §33.8): builds the
 * {@link DirectionalPlaceContext} a real player would produce at the
 * target position, asks the block's placement hook for its context
 * state, and merges with the op's declared descriptor via the deviation
 * rule ({@link BlockStateResolver#applySmart}).
 *
 * <p>Context rules — documented constants, deterministic by
 * construction (§5.2):
 * <ul>
 *   <li><b>facing</b>: the target state's {@code facing} property when
 *       it exists and holds a horizontal {@link Direction}; else
 *       {@link Direction#NORTH}. Vanilla's {@code
 *       DirectionalPlaceContext.getHorizontalDirection()} returns the
 *       facing parameter directly (bytecode-verified), so this is
 *       exactly what a player-facing placement hands the hook.</li>
 *   <li><b>click face</b>: the first non-air neighbor in the fixed
 *       order {@code {DOWN, UP, NORTH, SOUTH, WEST, EAST}}, else
 *       {@link Direction#UP} — "the face the player hit"; with no
 *       player there is no hit vector, so the order documents the
 *       simulation. Stairs read HALF from it (DOWN → top half);
 *       waterlogged blocks read the fluid AT the position, not the
 *       face.</li>
 *   <li><b>held stack</b>: {@code new ItemStack(target.getBlock())} —
 *       the item form of what is being placed, cached per job (AGENTS
 *       L74: no allocation in inner loops).</li>
 * </ul>
 *
 * <p>Isolation (§33.7): a hook that returns null (the block declines
 * the context) or throws (a mod hook failure) skips the cell — no
 * write, no inverse entry, no count — logged once per block id, never
 * fatal to the job.
 *
 * <p>Per-job state: the stack cache and the warned-id set. Server
 * thread only (hard rule).
 */
final class SmartPlacer {

    /** Click-face probe order — fixed and documented (§33.8 simulation). */
    private static final Direction[] FACE_ORDER = {
            Direction.DOWN, Direction.UP, Direction.NORTH, Direction.SOUTH,
            Direction.WEST, Direction.EAST };

    private final Level level;
    private final Map<Block, ItemStack> stacks = new HashMap<>();
    private final Set<String> warnedIds = new HashSet<>();

    SmartPlacer(Level level) {
        this.level = level;
    }

    /**
     * The smart-placed state for one cell, or null when the cell is
     * skipped (the hook declined or threw — §33.7 isolation, logged
     * once per id).
     */
    BlockState place(BlockPos pos, BlockState target, BlockDescriptor descriptor) {
        try {
            BlockState placed = target.getBlock().getStateForPlacement(
                    new DirectionalPlaceContext(level, pos, facingOf(target),
                            stackOf(target), clickFaceOf(pos)));
            if (placed == null) {
                // The hook declined the context: skip, never substitute
                // (§33.7 — a null from a hook is a decline, not an error).
                return null;
            }
            return BlockStateResolver.applySmart(placed, descriptor);
        } catch (RuntimeException e) {
            if (warnedIds.add(descriptor.name())) {
                DeltaMod.LOGGER.warn("Delta smart placement skipped {} at {} (hook failure "
                        + "isolated, §33.7)", descriptor.name(), pos, e);
            }
            return null;
        }
    }

    /** The hook's facing: the target's own horizontal facing, else NORTH. */
    private Direction facingOf(BlockState target) {
        Property<?> facing = target.getBlock().getStateDefinition().getProperty("facing");
        if (facing != null) {
            Object value = target.getValue(facing);
            if (value instanceof Direction direction
                    && direction.getAxis() != Direction.Axis.Y) {
                return direction;
            }
        }
        return Direction.NORTH;
    }

    /** The simulated clicked face: the first non-air neighbor, else UP. */
    private Direction clickFaceOf(BlockPos pos) {
        for (Direction face : FACE_ORDER) {
            if (!level.getBlockState(pos.relative(face)).isAir()) {
                return face;
            }
        }
        return Direction.UP;
    }

    /** The held stack for the target block, cached per job (L74). */
    private ItemStack stackOf(BlockState target) {
        return stacks.computeIfAbsent(target.getBlock(), ItemStack::new);
    }
}
