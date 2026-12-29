package com.aomarai.delta.client.edit.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.core.PermissionDecision;
import com.aomarai.delta.core.PermissionNode;
import com.aomarai.delta.core.PermissionSet;
import com.aomarai.delta.client.ui.tool.ToolState;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The tool registry contract (#227): fixed slot order, duplicate and
 * unknown-slot rejection, keybind lookup, and permission-checked
 * selection.
 */
class ToolRegistryTest {

    /** Minimal context for tests. */
    private static final class FakeContext implements ToolContext {
        private final ToolState state = new ToolState();

        @Override
        public ToolState toolState() {
            return state;
        }

        @Override
        public void commit(String op) {}

        @Override
        public void moveClick(com.aomarai.delta.client.edit.dispatch.EditEvent event) {}

        @Override
        public void selectClick(com.aomarai.delta.client.edit.dispatch.EditEvent event) {}

        @Override
        public void triggerUndo() {}

        @Override
        public void triggerRedo() {}
    }

    private static ToolRegistry registryWith(ToolContext context) {
        ToolRegistry registry = new ToolRegistry();
        registry.register(new SelectionTool(context));
        registry.register(new FillTool(context));
        registry.register(new BrushTool());
        return registry;
    }

    @Test
    void toolsComeOutInSlotOrder() {
        ToolRegistry registry = registryWith(new FakeContext());
        assertEquals(3, registry.tools().size());
        assertEquals("select", registry.tools().get(0).id());
        assertEquals("fill", registry.tools().get(1).id());
        assertEquals("brush", registry.tools().get(2).id());
    }

    @Test
    void duplicateIdAndKeybindRejected() {
        ToolRegistry registry = registryWith(new FakeContext());
        assertThrows(IllegalArgumentException.class,
                () -> registry.register(new SelectionTool(new FakeContext())));
    }

    @Test
    void unknownSlotRejected() {
        ToolRegistry registry = new ToolRegistry();
        AbstractTool unknown = new AbstractTool("nope", "l", "d", "i", "k",
                ToolCategory.EDIT, java.util.List.of()) {
            @Override
            public com.aomarai.delta.client.edit.dispatch.ActionResult handle(
                    com.aomarai.delta.client.edit.dispatch.EditEvent event) {
                return com.aomarai.delta.client.edit.dispatch.ActionResult.NOT_HANDLED;
            }
        };
        assertThrows(IllegalArgumentException.class, () -> registry.register(unknown));
    }

    @Test
    void byKeybindFindsTool() {
        ToolRegistry registry = registryWith(new FakeContext());
        assertTrue(registry.byKeybind("ui.tool.fill").isPresent());
        assertEquals("fill", registry.byKeybind("ui.tool.fill").orElseThrow().id());
        assertTrue(registry.byKeybind("ui.nope").isEmpty());
    }

    @Test
    void canSelectChecksPermissions() {
        ToolRegistry registry = registryWith(new FakeContext());
        PermissionSet granted = new PermissionSet(
                Map.of(PermissionNode.TOOL_FILL, PermissionDecision.ALLOW), 2, 1, 4);
        PermissionSet denied = new PermissionSet(Map.of(), 0, 1, 4);
        Tool fill = registry.byId("fill").orElseThrow();
        assertTrue(registry.canSelect(fill, granted));
        assertFalse(registry.canSelect(fill, denied));
    }
}
