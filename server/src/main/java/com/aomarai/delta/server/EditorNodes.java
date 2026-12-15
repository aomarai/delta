package com.aomarai.delta.server;

import com.aomarai.delta.core.DeltaIds;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.resources.Identifier;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.permissions.Permission;
import net.minecraft.server.permissions.PermissionSet;

/**
 * The §19.4 permission-node family (#144): names, tool keys, cached
 * atoms, and the two queries every channel resolves through — {@link
 * #has} (the explicit-grant side) and {@link #levelOf} (the
 * operator-level side). One source so the network handler, the command
 * channel, the upload gates and the re-validation path can never drift
 * on atom construction (§19.4 "both channels gather facts through
 * shared atom helpers").
 *
 * <p>Atoms are cached per name: {@link Permission.Atom} is a record
 * (structural equals), so the per-request fact gathering would otherwise
 * allocate one Identifier + Atom per node query — the L74 no-allocation
 * inner-loop rule applies to every admitted request's fact pass.
 *
 * <p>Backend note (§19.4 "verify the current API", javap-verified
 * against 1.21.11/NeoForge 21.11.48): vanilla's {@link PermissionSet}
 * is boolean-only — {@code hasPermission} has no numeric or per-value
 * deny surface — so the §19.4 resolution order's "explicit deny" step
 * is not representable: a grant is a grant, absence falls through to
 * the operator/admin-level default, and everything else denies.
 * Permission mods supply values through NeoForge's node API
 * ({@code PermissionGatherEvent$Nodes}), which composes into the
 * player's set; Delta reads the composed set through {@link #has}.
 */
final class EditorNodes {

    // ——— node names (§19.4 node table) ———
    static final String USE = "editor.use";
    static final String SURVIVAL = "editor.survival";
    static final String HISTORY_UNDO = "editor.history.undo";
    static final String HISTORY_OTHERS = "editor.history.others";
    static final String BYPASS_LIMITS = "editor.bypass.limits";
    static final String BYPASS_REGIONS = "editor.bypass.regions";
    static final String CLIPBOARD_IMPORT = "editor.clipboard.import";
    static final String CLIPBOARD_EXPORT = "editor.clipboard.export";

    /** Tool-node prefix: {@code delta:editor.tool.<key>} (§19.4 node family). */
    static final String TOOL_PREFIX = "editor.tool.";

    // ——— tool keys (§19.5 command table; #150 adds "replace") ———
    static final String TOOL_FILL = "fill";
    static final String TOOL_REPLACE = "replace";
    static final String TOOL_COPY = "copy";
    static final String TOOL_CUT = "cut";
    static final String TOOL_PASTE = "paste";

    /** Every known node name → its cached atom (class init; single-threaded). */
    private static final Map<String, Permission> ATOMS = new HashMap<>();

    static {
        for (String name : new String[] {USE, SURVIVAL, HISTORY_UNDO, HISTORY_OTHERS,
                BYPASS_LIMITS, BYPASS_REGIONS, CLIPBOARD_IMPORT, CLIPBOARD_EXPORT,
                TOOL_PREFIX + TOOL_FILL, TOOL_PREFIX + TOOL_REPLACE, TOOL_PREFIX + TOOL_COPY,
                TOOL_PREFIX + TOOL_CUT, TOOL_PREFIX + TOOL_PASTE}) {
            ATOMS.put(name, createAtom(name));
        }
    }

    private EditorNodes() {}

    /** The atom for a node name ({@code delta:<name>}), cached per name. */
    static Permission atom(String name) {
        Permission cached = ATOMS.get(name);
        if (cached != null) {
            return cached;
        }
        Permission created = createAtom(name);
        ATOMS.put(name, created);
        return created;
    }

    /** The tool node's atom ({@code delta:editor.tool.<toolKey>}). */
    static Permission toolAtom(String toolKey) {
        return atom(TOOL_PREFIX + toolKey);
    }

    private static Permission createAtom(String name) {
        return Permission.Atom.create(Identifier.fromNamespaceAndPath(DeltaIds.MODID, name));
    }

    /** Whether the set explicitly grants the named node (§19.4 step 1). */
    static boolean has(PermissionSet set, String name) {
        return set != null && set.hasPermission(atom(name));
    }

    /** Whether the set explicitly grants an already-resolved atom (§19.4 step 1). */
    static boolean has(PermissionSet set, Permission permission) {
        return set != null && set.hasPermission(permission);
    }

    /**
     * The player's operator level id (§19.4 step 2): {@code 0} for the
     * everyone-level ({@code PermissionLevel.ALL}) and for permission
     * sets that expose no level (modded unions) — the fact-gathering
     * convention {@link OpRequestHandler#playerFacts} documents.
     */
    static int levelOf(PermissionSet set) {
        return set instanceof LevelBasedPermissionSet levelSet ? levelSet.level().id() : 0;
    }
}
