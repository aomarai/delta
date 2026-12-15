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
 * The technical synthetic representative (#127, §33.15 sweep): a
 * redstone-style machine block (mode × level × lit) — the archetype of
 * the "technical-ish" class §33.15 names. Passive by construction: no
 * neighbour reaction, no random tick — raw placement writes the declared
 * state verbatim, which is exactly what the sweep's round-trip legs
 * assert. Registration is gated like {@link SyntheticContextBlock}
 * (#126): production registries stay untouched outside dev runs.
 */
public class SyntheticRelayBlock extends Block {

    /** Machine mode. */
    public enum Mode implements StringRepresentable {
        IDLE, CHARGING, OVERDRIVE;

        @Override
        public String getSerializedName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** Signal level band. */
    public enum Level implements StringRepresentable {
        OFF, LOW, HIGH;

        @Override
        public String getSerializedName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public static final EnumProperty<Mode> MODE = EnumProperty.create("mode", Mode.class);
    public static final EnumProperty<Level> LEVEL = EnumProperty.create("level", Level.class);
    public static final BooleanProperty LIT = BooleanProperty.create("lit");

    public SyntheticRelayBlock(Identifier id) {
        // setId before construction: 1.21.11 Properties resolve drop/loot
        // defaults against the registry id (same pattern as #124).
        super(Block.Properties.of()
                .setId(ResourceKey.create(Registries.BLOCK, id))
                .strength(3.0F)
                .sound(SoundType.METAL));
        this.registerDefaultState(this.stateDefinition.any()
                .setValue(MODE, Mode.IDLE)
                .setValue(LEVEL, Level.OFF)
                .setValue(LIT, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(MODE, LEVEL, LIT);
    }
}
