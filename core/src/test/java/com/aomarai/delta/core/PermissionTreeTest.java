package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The permission tree contract (#223): parent-chain allow/deny
 * resolution, default-level inheritance, and operator/admin sentinels.
 */
class PermissionTreeTest {

    private static PermissionSet set(int level, int operator, int admin,
            Map<PermissionNode, PermissionDecision> explicit) {
        return new PermissionSet(explicit, level, operator, admin);
    }

    @Test
    void parentAllowGrantsChildren() {
        PermissionSet set = set(0, 1, 4, Map.of(
                PermissionNode.TOOL, PermissionDecision.ALLOW));
        assertTrue(set.isAllowed(PermissionNode.TOOL_FILL));
        assertTrue(set.isAllowed(PermissionNode.TOOL_MAGIC_SELECT));
    }

    @Test
    void childDenyOverridesParentAllow() {
        PermissionSet set = set(0, 1, 4, Map.of(
                PermissionNode.TOOL, PermissionDecision.ALLOW,
                PermissionNode.TOOL_SCRIPT_BRUSH, PermissionDecision.DENY));
        assertTrue(set.isAllowed(PermissionNode.TOOL_FILL));
        assertFalse(set.isAllowed(PermissionNode.TOOL_SCRIPT_BRUSH));
        assertTrue(set.isDenied(PermissionNode.TOOL_SCRIPT_BRUSH));
    }

    @Test
    void childAllowOverridesParentDeny() {
        PermissionSet set = set(0, 1, 4, Map.of(
                PermissionNode.ENTITY, PermissionDecision.DENY,
                PermissionNode.ENTITY_MARKER, PermissionDecision.ALLOW));
        assertFalse(set.isAllowed(PermissionNode.ENTITY_SPAWN));
        assertTrue(set.isAllowed(PermissionNode.ENTITY_MARKER));
    }

    @Test
    void defaultsResolveAgainstLevels() {
        // EDITOR_USE defaults to the operator level (1).
        assertFalse(set(0, 1, 4, Map.of()).isAllowed(PermissionNode.EDITOR_USE));
        assertTrue(set(1, 1, 4, Map.of()).isAllowed(PermissionNode.EDITOR_USE));
        // DANGEROUS_BUILD defaults to the admin level (4).
        assertFalse(set(3, 1, 4, Map.of()).isAllowed(PermissionNode.DANGEROUS_VOID));
        assertTrue(set(4, 1, 4, Map.of()).isAllowed(PermissionNode.DANGEROUS_VOID));
        // BUILD root defaults to level 1; children inherit it.
        assertFalse(set(0, 1, 4, Map.of()).isAllowed(PermissionNode.BUILD_FILL));
        assertTrue(set(1, 1, 4, Map.of()).isAllowed(PermissionNode.BUILD_FILL));
    }

    @Test
    void explicitDecisionBeatsDefault() {
        PermissionSet set = set(4, 1, 4, Map.of(
                PermissionNode.EDITOR_HISTORY_OTHERS, PermissionDecision.DENY));
        assertFalse(set.isAllowed(PermissionNode.EDITOR_HISTORY_OTHERS));
    }

    @Test
    void treeShapeIsComplete() {
        assertEquals(12, PermissionNode.roots().size());
        assertTrue(PermissionNode.values().length >= 100);
        for (PermissionNode node : PermissionNode.values()) {
            assertTrue(node.root().isRoot(), node + " root is not a root");
            if (node.isRoot()) {
                assertEquals(node, node.root());
            }
            if (!node.isRoot()) {
                PermissionNode parent = java.util.Objects.requireNonNull(node.parent());
                assertTrue(parent.children().contains(node),
                        node + " missing from parent's children");
            }
        }
    }

    @Test
    void idsAreDottedLowercase() {
        assertEquals("editor.use", PermissionNode.EDITOR_USE.id());
        assertEquals("dangerous.build", PermissionNode.DANGEROUS_BUILD.id());
        assertEquals("tool.magic.select", PermissionNode.TOOL_MAGIC_SELECT.id());
    }
}
