package com.aomarai.delta.client.ui.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.client.ui.dock.DockNode;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * §32.3 session contract: "leaving editor mode preserves tool and
 * settings state" — the toggle round trip keeps every live field and
 * the escape cascade advances layers.
 */
class ShellSessionTest {

    @Test
    void freshSessionSeedsFromConfig() {
        ShellConfig config = ShellConfig.defaults();
        ShellSession session = new ShellSession(config);
        assertEquals(EditorMode.NORMAL, session.mode());
        assertEquals("select", session.activeToolId());
        assertSame(config.dockRoot(), session.dockRoot());
        assertEquals(config.floaters(), session.floaters());
        assertEquals(config.preset(), session.preset());
        assertEquals(EscapeCascade.Stage.TOOL_ACTIVE, session.escapeStage());
    }

    @Test
    void modeTogglePreservesEverything() {
        ShellSession session = new ShellSession(ShellConfig.defaults());
        session.setActiveToolId("fill");
        session.toggleAxisLock("Y");
        session.updateModifiers(true, false, false);
        DockNode tree = session.dockRoot();
        session.hintSuccess();
        session.setLastAction("undid: fill");

        session.toggleMode();
        assertEquals(EditorMode.EDITOR, session.mode());
        session.toggleMode();
        assertEquals(EditorMode.NORMAL, session.mode());

        // §32.3: nothing was reset by the round trip.
        assertEquals("fill", session.activeToolId());
        assertEquals("Y", session.axisLock());
        assertTrue(session.shiftHeld());
        assertSame(tree, session.dockRoot());
        assertEquals("undid: fill", session.lastAction());
        assertTrue(session.hintFade().visible());
    }

    @Test
    void toggleModeOnlyNormalAndEditor() {
        ShellSession session = new ShellSession(ShellConfig.defaults());
        for (int i = 0; i < 6; i++) {
            session.toggleMode();
            assertTrue(session.mode() == EditorMode.NORMAL
                    || session.mode() == EditorMode.EDITOR);
        }
    }

    @Test
    void toggleModeRoundTripPreservesEverything() {
        ShellSession session = new ShellSession(ShellConfig.defaults());
        session.setActiveToolId("move");
        session.toggleAxisLock("X");
        session.updateModifiers(false, true, false);
        session.setLastAction("moved");

        session.toggleMode();
        assertEquals(EditorMode.EDITOR, session.mode());
        session.toggleMode();
        assertEquals(EditorMode.NORMAL, session.mode());

        // §32.3 :4073-4076: mode changes are immediate — nothing was
        // reset by the mode round trip.
        assertEquals("move", session.activeToolId());
        assertEquals("X", session.axisLock());
        assertTrue(session.ctrlHeld());
        assertEquals("moved", session.lastAction());
    }

    @Test
    void toolSelectionIsValidated() {
        ShellSession session = new ShellSession(ShellConfig.defaults());
        assertThrows(IllegalArgumentException.class, () -> session.setActiveToolId("nope"));
        session.clearTool();
        assertNull(session.activeToolId());
        assertEquals(EscapeCascade.Stage.NEUTRAL, session.escapeStage());
    }

    @Test
    void axisLockTogglesAndSwitches() {
        ShellSession session = new ShellSession(ShellConfig.defaults());
        session.toggleAxisLock("X");
        assertEquals("X", session.axisLock());
        session.toggleAxisLock("Z");
        assertEquals("Z", session.axisLock());
        session.toggleAxisLock("Z");
        assertNull(session.axisLock());
        assertThrows(IllegalArgumentException.class, () -> session.toggleAxisLock(null));
    }

    @Test
    void modifierChangeRestartsHintFade() {
        ShellSession session = new ShellSession(ShellConfig.defaults());
        for (int i = 0; i < 11; i++) {
            session.hintSuccess();
        }
        assertEquals(50, session.hintFade().alphaPercent(), "fade in progress");
        session.updateModifiers(true, false, false); // change → fade restarts
        assertEquals(100, session.hintFade().alphaPercent());
        session.updateModifiers(true, false, false); // unchanged → no restart
        for (int i = 0; i < 5; i++) {
            session.hintSuccess();
        }
        assertEquals(100, session.hintFade().alphaPercent(), "below fade threshold");
    }

    @Test
    void escapeCascadeAdvancesThroughTheLayers() {
        ShellSession session = new ShellSession(ShellConfig.defaults());
        session.setGesturePending(true);
        session.setToolStatePending(true);
        assertEquals(EscapeCascade.Stage.GESTURE, session.escapeStage());
        assertTrue(session.advanceEscape());
        assertFalse(session.gesturePending());
        assertTrue(session.toolStatePending());

        assertTrue(session.advanceEscape()); // TOOL_PENDING
        assertFalse(session.toolStatePending());
        assertEquals(EscapeCascade.Stage.TOOL_ACTIVE, session.escapeStage());

        assertTrue(session.advanceEscape()); // TOOL_ACTIVE → neutral cursor
        assertNull(session.activeToolId());
        assertEquals(EscapeCascade.Stage.NEUTRAL, session.escapeStage());

        // Exhausted: returns false so the screen exits (#204); the
        // session itself never changes mode on Escape.
        assertFalse(session.advanceEscape());
        assertEquals(EditorMode.NORMAL, session.mode());
        assertEquals(EscapeCascade.Stage.NEUTRAL, session.escapeStage());
    }

    @Test
    void presetIsValidatedOnSwitch() {
        ShellSession session = new ShellSession(ShellConfig.defaults());
        session.setPreset("terrain");
        assertEquals("terrain", session.preset());
        assertThrows(IllegalArgumentException.class, () -> session.setPreset("nope"));
    }

    @Test
    void applyLayoutResyncsFromConfigWithoutTouchingVolatileState() {
        ShellSession session = new ShellSession(ShellConfig.defaults());
        session.setActiveToolId("brush");
        DockNode terrain = LayoutPresets.treeFor(LayoutPresets.Preset.TERRAIN);
        ShellConfig reloaded = ShellConfig.defaults().withDock(terrain,
                List.of(new FloatingWindow(1, 2, 30, 40, true,
                        new DockNode.Panel("f"))),
                "terrain");
        session.applyLayout(reloaded);
        assertSame(terrain, session.dockRoot());
        assertEquals(1, session.floaters().size());
        assertEquals("terrain", session.preset());
        assertEquals("brush", session.activeToolId());
        assertEquals(EditorMode.NORMAL, session.mode());
    }
}
