package com.aomarai.delta.core;

import java.util.Map;
import org.jspecify.annotations.NullMarked;

/**
 * A player's resolved permission view (M10, #223): explicit
 * allow/deny decisions plus the level defaults. Resolution walks
 * from the node to the root — the nearest explicit decision wins;
 * with no explicit decision, the node's effective default level
 * decides against the player's permission level. An explicit deny
 * on a child overrides a parent allow, and vice versa.
 *
 * <p>Defaults: {@link PermissionNode#DEFAULT_OPERATOR} resolves
 * against {@code operatorLevelId}, {@link PermissionNode#DEFAULT_ADMIN}
 * against {@code adminLevelId}; concrete levels (0–4) compare
 * directly against {@code permissionLevelId}.
 */
@NullMarked
public final class PermissionSet {

    private final Map<PermissionNode, PermissionDecision> explicit;
    private final int permissionLevelId;
    private final int operatorLevelId;
    private final int adminLevelId;

    public PermissionSet(Map<PermissionNode, PermissionDecision> explicit,
            int permissionLevelId, int operatorLevelId, int adminLevelId) {
        this.explicit = Map.copyOf(explicit);
        this.permissionLevelId = permissionLevelId;
        this.operatorLevelId = operatorLevelId;
        this.adminLevelId = adminLevelId;
    }

    /** True when {@code node} resolves to allow. */
    public boolean isAllowed(PermissionNode node) {
        PermissionNode current = node;
        while (current != null) {
            PermissionDecision decision = explicit.get(current);
            if (decision == PermissionDecision.ALLOW) {
                return true;
            }
            if (decision == PermissionDecision.DENY) {
                return false;
            }
            current = current.parent();
        }
        int effective = node.effectiveDefaultLevel();
        return switch (effective) {
            case PermissionNode.DEFAULT_OPERATOR -> permissionLevelId >= operatorLevelId;
            case PermissionNode.DEFAULT_ADMIN -> permissionLevelId >= adminLevelId;
            default -> permissionLevelId >= effective;
        };
    }

    /** True when any explicit decision on the chain is a deny. */
    public boolean isDenied(PermissionNode node) {
        PermissionNode current = node;
        while (current != null) {
            if (explicit.get(current) == PermissionDecision.DENY) {
                return true;
            }
            current = current.parent();
        }
        return false;
    }

    public int permissionLevelId() {
        return permissionLevelId;
    }

    public int operatorLevelId() {
        return operatorLevelId;
    }

    public int adminLevelId() {
        return adminLevelId;
    }
}
