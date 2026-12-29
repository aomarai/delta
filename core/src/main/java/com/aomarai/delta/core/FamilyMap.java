package com.aomarai.delta.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.NullMarked;

/**
 * Block family classification (M15, #282): groups block ids into
 * families (wood sets, dyed variants, signs, beds, carpets, glass/panes)
 * so painters can replace by family instead of by exact id. Pure model
 * over string block ids; the adapter resolves vanilla
 * {@code BlockFamilies} data-gen into these families at load time.
 */
@NullMarked
public final class FamilyMap {

    /** A family: a name plus the block ids that belong to it. */
    public record Family(String name, List<String> blockIds) {}

    private final Map<String, Family> families = new HashMap<>();
    private final Map<String, String> idToFamily = new HashMap<>();

    /** Register a family (replaces any family with the same name). */
    public void register(String name, List<String> blockIds) {
        Family family = new Family(name, List.copyOf(blockIds));
        families.put(name, family);
        for (String id : blockIds) {
            idToFamily.put(id, name);
        }
    }

    /** Family name for a block id, or {@code null} when unclassified. */
    public @org.jspecify.annotations.Nullable String familyOf(String blockId) {
        return idToFamily.get(blockId);
    }

    /** All block ids in a family, in registration order. */
    public List<String> members(String familyName) {
        Family family = families.get(familyName);
        return family == null ? List.of() : family.blockIds();
    }

    /** Family names in sorted order (deterministic). */
    public List<String> familyNames() {
        List<String> names = new ArrayList<>(families.keySet());
        names.sort(String::compareTo);
        return names;
    }

    /** Convert a block id to the matching id in another family (same index), or null. */
    public @org.jspecify.annotations.Nullable String convert(String blockId, String targetFamily) {
        String sourceFamily = idToFamily.get(blockId);
        if (sourceFamily == null || sourceFamily.equals(targetFamily)) {
            return null;
        }
        Family source = families.get(sourceFamily);
        Family target = families.get(targetFamily);
        if (source == null || target == null) {
            return null;
        }
        int index = source.blockIds().indexOf(blockId);
        if (index < 0 || index >= target.blockIds().size()) {
            return null;
        }
        return target.blockIds().get(index);
    }
}
