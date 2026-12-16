package com.aomarai.delta.client.ui.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The builder hotbar default set (#165 UI3d, §32.8 :4345-4346): the
 * fixed 9 slots mapping the frequent actions onto the number keys —
 * five P0 tools, three axis locks, the snap toggle — with the
 * permission-gate mapping and denial stamping (§32.3 :4075-4076,
 * §19.4) verified against fake facts.
 */
class BuilderHotbarTest {

    @Test
    void defaultSetCoversNineSlotsInOrder() {
        List<BuilderHotbar.Slot> set = BuilderHotbar.defaultSet();
        assertEquals(BuilderHotbar.SLOTS, set.size());
        for (int i = 0; i < set.size(); i++) {
            assertEquals(i, set.get(i).index());
        }
        assertEquals(List.of("tool.select", "tool.fill", "tool.brush", "tool.replace",
                "tool.move", "lock.x", "lock.y", "lock.z", "snap"),
                set.stream().map(BuilderHotbar.Slot::id).toList());
    }

    @Test
    void toolSlotsMapP0ToolsOntoTheirKeybindActions() {
        List<BuilderHotbar.Slot> tools = BuilderHotbar.defaultSet().subList(0, 5);
        String[] actions = {DefaultKeybinds.TOOL_SELECT, DefaultKeybinds.TOOL_FILL,
                DefaultKeybinds.TOOL_BRUSH, DefaultKeybinds.TOOL_REPLACE,
                DefaultKeybinds.TOOL_MOVE};
        for (int i = 0; i < tools.size(); i++) {
            BuilderHotbar.Slot s = tools.get(i);
            assertEquals(BuilderHotbar.Kind.TOOL, s.kind());
            assertEquals(actions[i], s.actionId());
            assertNotNull(s.icon(), "tool slots draw baked icons");
            assertTrue(ShellTools.byId(s.id().substring("tool.".length())).isPresent(),
                    s.id() + " must resolve to a registered tool");
        }
    }

    @Test
    void axisLockAndSnapSlotsCarryTheirActions() {
        List<BuilderHotbar.Slot> set = BuilderHotbar.defaultSet();
        String[] axes = {"X", "Y", "Z"};
        String[] lockActions = {DefaultKeybinds.AXIS_LOCK_X, DefaultKeybinds.AXIS_LOCK_Y,
                DefaultKeybinds.AXIS_LOCK_Z};
        for (int i = 0; i < 3; i++) {
            BuilderHotbar.Slot s = set.get(5 + i);
            assertEquals(BuilderHotbar.Kind.AXIS_LOCK, s.kind());
            assertEquals(lockActions[i], s.actionId());
            assertEquals(axes[i], s.glyph());
            assertNull(s.icon());
            assertEquals("delta.ui.builder.lock_" + axes[i].toLowerCase(), s.labelKey());
        }
        BuilderHotbar.Slot snap = set.get(8);
        assertEquals(BuilderHotbar.Kind.SNAP_TOGGLE, snap.kind());
        assertNull(snap.actionId(), "snap has no keybind row — the screen flips it");
        assertEquals("S", snap.glyph());
        assertEquals("delta.ui.builder.snap", snap.labelKey());
    }

    @Test
    void permissionGatesCoverExactlyTheToolSlots() {
        assertEquals(BuilderHotbar.ToolGate.CAN_USE,
                BuilderHotbar.gateOf("tool.select").orElseThrow());
        assertEquals(BuilderHotbar.ToolGate.CAN_FILL,
                BuilderHotbar.gateOf("tool.fill").orElseThrow());
        assertEquals(BuilderHotbar.ToolGate.CAN_MUTATE,
                BuilderHotbar.gateOf("tool.brush").orElseThrow());
        assertEquals(BuilderHotbar.ToolGate.CAN_REPLACE,
                BuilderHotbar.gateOf("tool.replace").orElseThrow());
        assertEquals(BuilderHotbar.ToolGate.CAN_MUTATE,
                BuilderHotbar.gateOf("tool.move").orElseThrow());
        // Axis locks and the snap toggle are client-side UI state —
        // never denied (§32.3: denials carry server permissions).
        assertTrue(BuilderHotbar.gateOf("lock.x").isEmpty());
        assertTrue(BuilderHotbar.gateOf("snap").isEmpty());
    }

    @Test
    void deniedReasonKeysFollowTheSlotId() {
        assertEquals("delta.ui.builder.denied.fill",
                BuilderHotbar.deniedReasonKey("tool.fill"));
        assertEquals("delta.ui.builder.denied.select",
                BuilderHotbar.deniedReasonKey("tool.select"));
    }

    @Test
    void applyDenialsStampsFakeFactsWithoutTouchingOthers() {
        // The MenuModel.ShellFacts pattern against fake facts: denied
        // slots carry the reason, allowed slots stay clean, and the
        // undecorated default set is never mutated.
        List<BuilderHotbar.Slot> set = BuilderHotbar.applyDenials(Map.of(
                "tool.fill", "delta.ui.builder.denied.fill",
                "tool.move", "delta.ui.builder.denied.move"));
        assertEquals(2, set.stream().filter(s -> s.deniedReasonKey() != null).count());
        assertEquals("delta.ui.builder.denied.fill", set.get(1).deniedReasonKey());
        assertEquals("delta.ui.builder.denied.move", set.get(4).deniedReasonKey());
        assertNull(set.get(0).deniedReasonKey());
        assertNull(set.get(8).deniedReasonKey());
        assertNull(BuilderHotbar.defaultSet().get(1).deniedReasonKey());
    }

    @Test
    void slotLookupIsRangeChecked() {
        assertTrue(BuilderHotbar.slot(-1).isEmpty());
        assertTrue(BuilderHotbar.slot(BuilderHotbar.SLOTS).isEmpty());
        assertEquals("snap", BuilderHotbar.slot(8).orElseThrow().id());
    }

    @Test
    void invalidSlotsAreRejectedAtConstruction() {
        assertThrows(IllegalArgumentException.class,
                () -> new BuilderHotbar.Slot(BuilderHotbar.SLOTS, "x", "k", null,
                        "X", null, BuilderHotbar.Kind.TOOL, null));
        assertThrows(IllegalArgumentException.class,
                () -> new BuilderHotbar.Slot(0, "", "k", null, "X", null,
                        BuilderHotbar.Kind.TOOL, null));
        assertThrows(IllegalArgumentException.class,
                () -> new BuilderHotbar.Slot(0, "x", "", null, "X", null,
                        BuilderHotbar.Kind.TOOL, null));
        assertThrows(IllegalArgumentException.class,
                () -> new BuilderHotbar.Slot(0, "x", "k", null, null, null,
                        BuilderHotbar.Kind.TOOL, null));
    }
}
