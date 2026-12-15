package com.aomarai.delta;

import java.util.Set;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * Synthetic dev registry (#124, §33.15): registers one modded-style block
 * with a custom-data block entity, so the representative block-entity set
 * under round-trip proof (§12 M6) covers arbitrary mod payloads, not just
 * vanilla schemas.
 *
 * <p>Registration is gated on a dev-run environment variable — production
 * registries stay untouched and the class is never even loaded outside dev
 * runs. {@code DELTA_DEV_E2E=1} (the headless proof run) and
 * {@code DELTA_DEV_SYNTHETIC_REGISTRY=1} (registry-sweep runs, #127) both
 * enable it.</p>
 *
 * <p>#126 adds {@link #SYNTHETIC_CONTEXT}: a second synthetic block whose
 * placement hook reads the world (smart-placement proof on a non-vanilla
 * block, §33.8). The container block is untouched — #124's legs depend
 * on it exactly as it is.</p>
 *
 * <p>#127 adds the registry-sweep representatives — one synthetic block
 * per §33.15 class the set did not yet span: shelf (property-heavy /
 * huge-property-space), basin (fluid/waterloggable-style), lattice
 * (connection-style multi-part), relay (technical). All four are passive
 * state containers; the nightly sweep drives them through checks 4-6.
 */
public final class SyntheticRegistry {

    /** Registry id shared by the synthetic block and its entity type. */
    public static final String ID = "synthetic_container";

    /** Registry id of the context-sensitive synthetic block (#126). */
    public static final String CONTEXT_ID = "synthetic_context";

    /** Registry ids of the sweep representatives (#127). */
    public static final String SHELF_ID = "synthetic_shelf";
    public static final String BASIN_ID = "synthetic_basin";
    public static final String LATTICE_ID = "synthetic_lattice";
    public static final String RELAY_ID = "synthetic_relay";

    // The Blocks helper wires each Properties with its registry id before
    // construction (the 1.21.11 drop/loot defaults resolve against it) —
    // the generic DeferredRegister path does not, and the block
    // constructor NPEs ("Block id not set").
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(
            DeltaMod.MODID);
    private static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES = DeferredRegister
            .create(Registries.BLOCK_ENTITY_TYPE, DeltaMod.MODID);

    /** The synthetic block; its state materialises the entity on placement. */
    public static final DeferredBlock<SyntheticContainerBlock> SYNTHETIC_CONTAINER = BLOCKS
            .register(ID, SyntheticContainerBlock::new);

    /** The context-sensitive synthetic block (#126, §33.8): hook reads north. */
    public static final DeferredBlock<SyntheticContextBlock> SYNTHETIC_CONTEXT = BLOCKS
            .register(CONTEXT_ID, SyntheticContextBlock::new);

    /** Property-heavy / huge-property-space representative (#127). */
    public static final DeferredBlock<SyntheticShelfBlock> SYNTHETIC_SHELF = BLOCKS
            .register(SHELF_ID, SyntheticShelfBlock::new);

    /** Fluid/waterloggable-style representative (#127). */
    public static final DeferredBlock<SyntheticBasinBlock> SYNTHETIC_BASIN = BLOCKS
            .register(BASIN_ID, SyntheticBasinBlock::new);

    /** Connection-style multi-part representative (#127). */
    public static final DeferredBlock<SyntheticLatticeBlock> SYNTHETIC_LATTICE = BLOCKS
            .register(LATTICE_ID, SyntheticLatticeBlock::new);

    /** Technical (redstone-style machine) representative (#127). */
    public static final DeferredBlock<SyntheticRelayBlock> SYNTHETIC_RELAY = BLOCKS
            .register(RELAY_ID, SyntheticRelayBlock::new);

    /** The entity type — valid for the synthetic block only. */
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<SyntheticContainerBlockEntity>> SYNTHETIC_BE_TYPE = BLOCK_ENTITIES
            .register(ID, () -> new BlockEntityType<>(SyntheticContainerBlockEntity::new,
                    Set.of(SYNTHETIC_CONTAINER.get())));

    private SyntheticRegistry() {
    }

    /** True when the dev-run environment asks for the synthetic registry. */
    public static boolean enabled() {
        return System.getenv("DELTA_DEV_E2E") != null
                || System.getenv("DELTA_DEV_SYNTHETIC_REGISTRY") != null;
    }

    /** Subscribes both registries to the mod event bus (gated by the caller). */
    public static void register(IEventBus modEventBus) {
        BLOCKS.register(modEventBus);
        BLOCK_ENTITIES.register(modEventBus);
    }
}
