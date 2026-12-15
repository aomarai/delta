package com.aomarai.delta;

import java.util.Locale;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.util.StringRepresentable;

/**
 * The property-heavy synthetic representative (#127, §33.15 sweep): a
 * modded-style storage block spanning the "property-heavy" and
 * "huge-property-space (constraint-only)" classes — four properties whose
 * product (72 states) is never enumerated as exact references; constrained
 * references with unconstrained values (§33.4) are the natural form, and
 * the sweep's check-6 leg proves the expansion.
 *
 * <p>Passive by construction: no placement hook, no tick logic — the
 * sweep's round-trip legs assert state identity, not behaviour.
 * Registration is gated like {@link SyntheticContextBlock} (#126):
 * production registries stay untouched outside dev runs.
 */
public class SyntheticShelfBlock extends Block {

    /** The shelf's tier — its primary identity property. */
    public enum Tier implements StringRepresentable {
        PLAIN, OAKED, REINFORCED;

        @Override
        public String getSerializedName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** Decoration style. */
    public enum Style implements StringRepresentable {
        BARE, BANNED, CARVED, GILDED;

        @Override
        public String getSerializedName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** Mount class — the fourth, connection-adjacent property. */
    public enum Mount implements StringRepresentable {
        FLOOR, WALL, CORNER;

        @Override
        public String getSerializedName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public static final EnumProperty<Tier> TIER = EnumProperty.create("tier", Tier.class);
    public static final EnumProperty<Style> STYLE = EnumProperty.create("style", Style.class);
    public static final EnumProperty<Mount> MOUNT = EnumProperty.create("mount", Mount.class);
    public static final BooleanProperty ACTIVE = BooleanProperty.create("active");

    public SyntheticShelfBlock(Identifier id) {
        // setId before construction: 1.21.11 Properties resolve drop/loot
        // defaults against the registry id (same pattern as #124).
        super(Block.Properties.of()
                .setId(ResourceKey.create(Registries.BLOCK, id))
                .strength(2.0F)
                .sound(SoundType.WOOD));
        this.registerDefaultState(this.stateDefinition.any()
                .setValue(TIER, Tier.PLAIN)
                .setValue(STYLE, Style.BARE)
                .setValue(MOUNT, Mount.FLOOR)
                .setValue(ACTIVE, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(TIER, STYLE, MOUNT, ACTIVE);
    }
}
