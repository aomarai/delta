package com.aomarai.delta;

import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.BlockReference;
import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.Property;

/**
 * The descriptor ↔ state mapping home (§21.11), placed in the shared
 * adapter module so the server pipeline and the client preview resolve
 * against one implementation (#104): resolves {@link BlockDescriptor}s to
 * concrete {@link BlockState}s against the live block registry, and back —
 * {@link #descriptorOf} extracts the exact descriptor of a live state for
 * inverse capture (§8.1, #59). Server-side resolution runs on the server
 * thread inside the op pipeline before any write; client preview
 * resolution runs on the client thread. Fail-fast on both sides: an
 * unresolvable descriptor rejects the whole op with a typed code (§22.6),
 * never a partial fill.
 *
 * <p>Resolution is strict at every step: the name must parse
 * ({@link ErrorCode#E_MALFORMED}), exist in the registry, and every declared
 * property must exist with a legal value
 * ({@link ErrorCode#E_UNSUPPORTED_BLOCK}); the result is the registry's
 * canonical state whose property values match every declared pair (no such
 * combination → E_UNSUPPORTED_BLOCK). A name that is not in the registry
 * rejects with {@link ErrorCode#E_MISSING_BLOCKS} listing the missing mods
 * (§33.4 :4929-4930, §20.2 — the clipboard references blocks from mods
 * that are not installed; unknown references are never dropped silently).
 *
 * <p>{@link #resolveDescriptors(BlockReference)} expands any reference
 * kind (§33.4) to concrete descriptors in deterministic sorted order:
 * exact passes through, tag expands to the registry tag members,
 * constrained expands to every state matching all constraints (a
 * {@code "*"} value is unconstrained), and a namespace mask expands to
 * every state of every block in the namespace. Registry knowledge lives
 * here (adapter) and in the pipeline — never in the core model (§33.4
 * :4926-4928).
 */
public final class BlockStateResolver {

    /** Maximum unknown block names listed in a missing-mods message (bounded text). */
    private static final int MAX_LISTED_NAMES = 8;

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
            throw new DeltaException(ErrorCode.E_MISSING_BLOCKS,
                    missingModsMessage(List.of(descriptor.name())));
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

    /**
     * Resolves a whole descriptor table (patch index order preserved).
     *
     * <p>Strict order: malformed names first (per-entry, E_MALFORMED), then
     * the missing-blocks sweep ({@link #checkBlocksPresent}, E_MISSING_BLOCKS),
     * then per-entry resolution.
     */
    public static BlockState[] resolveAll(BlockDescriptor[] table) {
        checkBlocksPresent(table);
        BlockState[] states = new BlockState[table.length];
        for (int i = 0; i < table.length; i++) {
            states[i] = resolve(table[i]);
        }
        return states;
    }

    /**
     * Missing-mods sweep only (#136, §20.6 step 4): validates every name's
     * syntax and rejects unknown blocks once with the complete list (§33.4
     * :4929-4930) — the actor learns every missing mod at once. Used where
     * resolution is not wanted (clipboard uploads validate descriptors
     * without a registry round-trip per entry).
     *
     * @throws DeltaException {@link ErrorCode#E_MALFORMED} on invalid name
     *         syntax; {@link ErrorCode#E_MISSING_BLOCKS} for any name the
     *         block registry does not contain
     */
    public static void checkBlocksPresent(BlockDescriptor[] table) {
        TreeSet<String> unknown = new TreeSet<>();
        for (int i = 0; i < table.length; i++) {
            String name = table[i].name();
            Identifier id = Identifier.tryParse(name);
            if (id == null) {
                throw new DeltaException(ErrorCode.E_MALFORMED,
                        "invalid block name syntax: " + name);
            }
            if (!BuiltInRegistries.BLOCK.containsKey(id)) {
                unknown.add(name);
            }
        }
        if (!unknown.isEmpty()) {
            throw new DeltaException(ErrorCode.E_MISSING_BLOCKS, missingModsMessage(unknown));
        }
    }

    /**
     * Resolves one block reference to concrete descriptors (§33.4):
     * exact passes through unchanged (registry validation happens
     * downstream in the pipeline), tag expands to every state of every
     * registry member, constrained expands to every state matching all
     * non-wildcard constraints, and a namespace mask expands to every
     * state of every block in the namespace.
     *
     * <p>Order is deterministic (§21.9): descriptors are sorted by their
     * game string (stable index sort). Zero matches is legitimate for
     * tag, mask and constrained references (empty result); exact always
     * yields exactly one.
     *
     * <p>Unknown names reject with {@link ErrorCode#E_MISSING_BLOCKS}
     * listing the missing mods (§33.4 :4929-4930); unknown properties or
     * illegal values reject with {@link ErrorCode#E_UNSUPPORTED_BLOCK}
     * exactly like {@link #resolve}.
     */
    public static BlockDescriptor[] resolveDescriptors(BlockReference reference) {
        return switch (reference) {
            case BlockReference.Exact exact -> new BlockDescriptor[] {exact.descriptor()};
            case BlockReference.Constrained constrained -> sortedDescriptors(
                    constrainedStates(constrained));
            case BlockReference.Tag tag -> sortedDescriptors(tagStates(tag));
            case BlockReference.NamespaceMask mask -> sortedDescriptors(maskStates(mask));
        };
    }

    /** Tag members' states (§33.4): every possible state of every member block. */
    private static List<BlockDescriptor> tagStates(BlockReference.Tag tag) {
        Identifier tagId = Identifier.tryParse(tag.tagKey());
        if (tagId == null) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "invalid tag key syntax: " + tag.tagKey());
        }
        List<BlockDescriptor> out = new ArrayList<>();
        for (Holder<Block> member : BuiltInRegistries.BLOCK
                .getTagOrEmpty(TagKey.create(Registries.BLOCK, tagId))) {
            addAllStates(out, member.value());
        }
        return out;
    }

    /**
     * Constraint expansion (§33.4 :4931-4932): every state matching all
     * non-wildcard constraint values. The reference stores constraints,
     * never combinations — expansion happens here, at resolution.
     */
    private static List<BlockDescriptor> constrainedStates(BlockReference.Constrained constrained) {
        Identifier id = Identifier.tryParse(constrained.name());
        if (id == null) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "invalid block name syntax: " + constrained.name());
        }
        if (!BuiltInRegistries.BLOCK.containsKey(id)) {
            throw new DeltaException(ErrorCode.E_MISSING_BLOCKS,
                    missingModsMessage(List.of(constrained.name())));
        }
        Block block = BuiltInRegistries.BLOCK.getValue(id);
        StateDefinition<Block, BlockState> definition = block.getStateDefinition();
        String[] keys = constrained.keys();
        String[] values = constrained.values();
        Property<?>[] properties = new Property<?>[keys.length];
        Object[] resolvedValues = new Object[keys.length];
        for (int i = 0; i < keys.length; i++) {
            if (BlockReference.WILDCARD.equals(values[i])) {
                continue; // unconstrained property
            }
            Property<?> property = definition.getProperty(keys[i]);
            if (property == null) {
                throw new DeltaException(ErrorCode.E_UNSUPPORTED_BLOCK,
                        "unknown property " + keys[i] + " for block " + constrained.name());
            }
            properties[i] = property;
            resolvedValues[i] = resolveValue(property, values[i], constrained.name(), keys[i]);
        }
        List<BlockDescriptor> out = new ArrayList<>();
        for (BlockState candidate : definition.getPossibleStates()) {
            boolean matches = true;
            for (int i = 0; i < keys.length; i++) {
                if (properties[i] != null && !Objects.equals(resolvedValues[i],
                        candidate.getValue(properties[i]))) {
                    matches = false;
                    break;
                }
            }
            if (matches) {
                out.add(descriptorOf(candidate));
            }
        }
        return out;
    }

    /** Namespace mask (§33.12): every state of every block in the namespace. */
    private static List<BlockDescriptor> maskStates(BlockReference.NamespaceMask mask) {
        String namespace = mask.namespace();
        List<BlockDescriptor> out = new ArrayList<>();
        for (Identifier key : BuiltInRegistries.BLOCK.keySet()) {
            if (!key.getNamespace().equals(namespace)) {
                continue;
            }
            // keySet only yields registered ids — no DefaultedRegistry
            // fallback trap here (the containsKey discipline above).
            addAllStates(out, BuiltInRegistries.BLOCK.getValue(key));
        }
        return out;
    }

    /** Every possible state of one block as descriptors. */
    private static void addAllStates(List<BlockDescriptor> out, Block block) {
        for (BlockState state : block.getStateDefinition().getPossibleStates()) {
            out.add(descriptorOf(state));
        }
    }

    /**
     * Deterministic order (§21.9): sorted by game string with a stable
     * index sort (mirrors {@code BlockDescriptor.of}); sort keys are
     * precomputed once so comparisons never re-serialize.
     */
    private static BlockDescriptor[] sortedDescriptors(List<BlockDescriptor> descriptors) {
        BlockDescriptor[] out = descriptors.toArray(new BlockDescriptor[0]);
        String[] keys = new String[out.length];
        for (int i = 0; i < out.length; i++) {
            keys[i] = new BlockReference.Exact(out[i]).serialize();
        }
        Integer[] order = new Integer[out.length];
        for (int i = 0; i < out.length; i++) {
            order[i] = i;
        }
        Arrays.sort(order, (a, b) -> keys[a].compareTo(keys[b]));
        BlockDescriptor[] sorted = new BlockDescriptor[out.length];
        for (int i = 0; i < out.length; i++) {
            sorted[i] = out[order[i]];
        }
        return sorted;
    }

    /**
     * Missing-mods message (§22.6 E_MISSING_BLOCKS, §33.4 :4929-4930):
     * deduplicated sorted namespaces, then the capped, sorted unknown
     * block names ("+N more" beyond the cap — bounded dev/log text).
     */
    private static String missingModsMessage(Collection<String> unknownNames) {
        TreeSet<String> namespaces = new TreeSet<>();
        TreeSet<String> sortedNames = new TreeSet<>(unknownNames);
        for (String name : unknownNames) {
            int colon = name.indexOf(':');
            namespaces.add(colon >= 0 ? name.substring(0, colon) : name);
        }
        StringBuilder text = new StringBuilder();
        text.append("missing mods: ").append(String.join(", ", namespaces));
        text.append(" (unknown blocks: ");
        int listed = Math.min(sortedNames.size(), MAX_LISTED_NAMES);
        int i = 0;
        for (String name : sortedNames) {
            if (i++ >= listed) {
                break;
            }
            if (i > 1) {
                text.append(", ");
            }
            text.append(name);
        }
        if (sortedNames.size() > MAX_LISTED_NAMES) {
            text.append(", +").append(sortedNames.size() - MAX_LISTED_NAMES).append(" more");
        }
        return text.append(")").toString();
    }

    private static <T extends Comparable<T>> Object resolveValue(
            Property<T> property, String value, String blockName, String key) {
        return property.getValue(value).orElseThrow(() -> new DeltaException(
                ErrorCode.E_UNSUPPORTED_BLOCK,
                "invalid value \"" + value + "\" for property " + key
                        + " of block " + blockName));
    }

    /**
     * Smart-placement merge (#126, §33.8) — the deviation rule: for
     * every property the descriptor declares, the hook's value wins
     * when it deviates from the block's default state (the deviation IS
     * the context effect — waterlogged above water, the half from the
     * clicked face); otherwise the declared value wins (fidelity: a
     * fully constrained descriptor — every command-path fill — keeps
     * its exact states wherever the hook merely returned defaults, and
     * blocks without a hook override keep exactly what was asked). A
     * descriptor that declares nothing (bare id) lets the hook decide
     * everything.
     *
     * @param hookResult the state the block's placement hook returned
     * @param declared   the op's descriptor for the block
     * @throws DeltaException E_UNSUPPORTED_BLOCK if a declared value is
     *     not valid for the block — unreachable from the pipeline (the
     *     table resolved before apply); loud, never silent
     */
    public static BlockState applySmart(BlockState hookResult, BlockDescriptor declared) {
        BlockState result = hookResult;
        BlockState defaultState = hookResult.getBlock().defaultBlockState();
        String[] keys = declared.propertyKeys();
        String[] values = declared.propertyValues();
        for (int i = 0; i < keys.length; i++) {
            Property<?> property =
                    hookResult.getBlock().getStateDefinition().getProperty(keys[i]);
            if (property == null) {
                throw new DeltaException(ErrorCode.E_UNSUPPORTED_BLOCK,
                        "unknown property " + keys[i] + " for block " + declared.name());
            }
            if (Objects.equals(hookResult.getValue(property), defaultState.getValue(property))) {
                // Hook at default for this property: the declared value wins.
                result = setDeclared(result, property, values[i], declared.name(), keys[i]);
            }
            // Otherwise the hook deviated — that deviation is the context
            // effect (§33.8) and wins over the declared value.
        }
        return result;
    }

    /** Applies one declared value through the typed generic property API. */
    private static <T extends Comparable<T>> BlockState setDeclared(BlockState state,
            Property<T> property, String value, String blockName, String key) {
        return state.setValue(property, property.getValue(value).orElseThrow(() -> new DeltaException(
                ErrorCode.E_UNSUPPORTED_BLOCK,
                "invalid value \"" + value + "\" for property " + key
                        + " of block " + blockName)));
    }

    /**
     * Exact descriptor of a live block state: the registry key name plus
     * every varying property at its effective value, so resolution is an
     * exact match (no first-candidate ambiguity). Inverse capture (#59)
     * records the old descriptor of every position it writes (§8.1).
     *
     * @throws DeltaException E_UNSUPPORTED_BLOCK if the block has no
     *     registry name
     */
    public static BlockDescriptor descriptorOf(BlockState state) {
        Block block = state.getBlock();
        Identifier id = BuiltInRegistries.BLOCK.getKey(block);
        if (id == null) {
            throw new DeltaException(ErrorCode.E_UNSUPPORTED_BLOCK,
                    "block has no registry name: " + block);
        }
        String name = id.getNamespace() + ':' + id.getPath();
        Collection<Property<?>> properties = block.getStateDefinition().getProperties();
        String[] pairs = new String[properties.size() * 2];
        int i = 0;
        for (Property<?> property : properties) {
            pairs[i++] = property.getName();
            pairs[i++] = valueName(property, state);
        }
        return BlockDescriptor.of(name, pairs);
    }

    /** Value name for one property (capture helper for {@code Property<?>}). */
    private static <T extends Comparable<T>> String valueName(Property<T> property,
            BlockState state) {
        return property.getName(state.getValue(property));
    }
}
