package com.aomarai.delta.server;

import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import java.util.Objects;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.Property;

/**
 * Resolves {@link BlockDescriptor}s to concrete {@link BlockState}s against
 * the live block registry (§21.11). Runs on the server thread inside the op
 * pipeline before any write — fail-fast: an unresolvable descriptor rejects
 * the whole op with a typed code (§22.6), never a partial fill.
 *
 * <p>Resolution is strict at every step: the name must parse
 * ({@link ErrorCode#E_MALFORMED}), exist in the registry, and every declared
 * property must exist with a legal value
 * ({@link ErrorCode#E_UNSUPPORTED_BLOCK}); the result is the registry's
 * canonical state whose property values match every declared pair (no such
 * combination → E_UNSUPPORTED_BLOCK).
 */
public final class BlockStateResolver {

    private BlockStateResolver() {}

    /** Resolves one descriptor to its canonical block state. */
    public static BlockState resolve(BlockDescriptor descriptor) {
        Identifier id;
        try {
            id = Identifier.parse(descriptor.name());
        } catch (RuntimeException e) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "invalid block name syntax: " + descriptor.name());
        }
        // containsKey first: BLOCK is a DefaultedRegistry whose getValue can
        // fall back to a default element for unknown ids — a typo'd name
        // must reject, never silently fill with the default.
        if (!BuiltInRegistries.BLOCK.containsKey(id)) {
            throw new DeltaException(ErrorCode.E_UNSUPPORTED_BLOCK,
                    "unknown block: " + descriptor.name());
        }
        Block block = BuiltInRegistries.BLOCK.getValue(id);
        StateDefinition<Block, BlockState> definition = block.getStateDefinition();
        String[] keys = descriptor.propertyKeys();
        String[] values = descriptor.propertyValues();
        Property<?>[] properties = new Property<?>[keys.length];
        Object[] resolvedValues = new Object[keys.length];
        for (int i = 0; i < keys.length; i++) {
            Property<?> property = definition.getProperty(keys[i]);
            if (property == null) {
                throw new DeltaException(ErrorCode.E_UNSUPPORTED_BLOCK,
                        "unknown property " + keys[i] + " for block " + descriptor.name());
            }
            properties[i] = property;
            resolvedValues[i] = resolveValue(property, values[i], descriptor.name(), keys[i]);
        }
        for (BlockState candidate : definition.getPossibleStates()) {
            boolean matches = true;
            for (int i = 0; i < keys.length; i++) {
                if (!Objects.equals(resolvedValues[i], candidate.getValue(properties[i]))) {
                    matches = false;
                    break;
                }
            }
            if (matches) {
                return candidate;
            }
        }
        throw new DeltaException(ErrorCode.E_UNSUPPORTED_BLOCK,
                "no state of block " + descriptor.name()
                        + " matches the declared properties");
    }

    /** Resolves a whole descriptor table (patch index order preserved). */
    public static BlockState[] resolveAll(BlockDescriptor[] table) {
        BlockState[] states = new BlockState[table.length];
        for (int i = 0; i < table.length; i++) {
            states[i] = resolve(table[i]);
        }
        return states;
    }

    private static <T extends Comparable<T>> Object resolveValue(
            Property<T> property, String value, String blockName, String key) {
        return property.getValue(value).orElseThrow(() -> new DeltaException(
                ErrorCode.E_UNSUPPORTED_BLOCK,
                "invalid value \"" + value + "\" for property " + key
                        + " of block " + blockName));
    }
}
