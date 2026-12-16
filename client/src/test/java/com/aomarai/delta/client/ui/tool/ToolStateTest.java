package com.aomarai.delta.client.ui.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.Patch;
import org.junit.jupiter.api.Test;

/**
 * The tool settings records and the aggregate state (#151, §32.7 panels):
 * validation bounds, snap semantics, defaults, and identity stability.
 */
class ToolStateTest {

    private static final BlockDescriptor STONE =
            BlockDescriptor.of("minecraft:stone");

    @Test
    void settingsRejectNullDescriptorsAndBadTurns() {
        assertThrows(NullPointerException.class, () -> new FillSettings(null));
        assertThrows(NullPointerException.class, () -> new ReplaceSettings(null, STONE));
        assertThrows(NullPointerException.class, () -> new ReplaceSettings(STONE, null));
        assertNotNull(new FillSettings(STONE));
        assertNotNull(new ReplaceSettings(STONE, STONE));
        assertThrows(IllegalArgumentException.class, () -> new PasteSettings(4, null, false));
        assertThrows(IllegalArgumentException.class, () -> new PasteSettings(-1, null, false));
        assertNotNull(new PasteSettings(3, Patch.MirrorAxis.X, true));
        assertNotNull(new PasteSettings(0, null, false));
    }

    @Test
    void moveSnapRoundsToSectionGrid() {
        assertFalse(new MoveSettings(false).snapToGrid());
        MoveSettings free = new MoveSettings(false);
        assertEquals(20L, free.snap(20));
        MoveSettings snapped = new MoveSettings(true);
        assertTrue(snapped.snapToGrid());
        assertEquals(16L, snapped.snap(20));
        assertEquals(16L, snapped.snap(8)); // rounds up at the half
        assertEquals(0L, snapped.snap(0));
        assertEquals(-16L, snapped.snap(-20));
        assertEquals(MoveSettings.SECTION, 16);
    }

    @Test
    void toolStateDefaultsAndAccessors() {
        ToolState state = new ToolState();
        assertNotNull(state.selection());
        assertNotNull(state.history());
        assertNull(state.fill());
        assertNull(state.replace());
        assertEquals(new PasteSettings(0, null, false), state.paste());
        assertFalse(state.move().snapToGrid());

        state.selectFillTarget(STONE);
        assertEquals(STONE, state.fill().target());
        assertSame(state.selection(), state.selection());
        assertSame(state.history(), state.history());

        // Replace without a from-slot picks the same block for both.
        state.selectReplaceTarget(STONE);
        assertEquals(STONE, state.replace().from());
        assertEquals(STONE, state.replace().to());

        state.selectFillTarget(BlockDescriptor.of("minecraft:dirt"));
        assertEquals("minecraft:dirt", state.fill().target().name());

        state.setPaste(new PasteSettings(2, Patch.MirrorAxis.Y, true));
        assertEquals(2, state.paste().quarterTurns());
        state.setMove(new MoveSettings(true));
        assertTrue(state.move().snapToGrid());
    }

    @Test
    void clearFillAndReplaceReturnToUnsetState() {
        ToolState state = new ToolState();
        state.selectFillTarget(STONE);
        state.selectReplaceTarget(STONE);
        state.clearFill();
        state.clearReplace();
        assertNull(state.fill());
        assertNull(state.replace());
        // The setters keep their non-null contract: clearing is the
        // explicit path (the panel Reset buttons use it).
        assertThrows(NullPointerException.class, () -> state.setFill(null));
        assertThrows(NullPointerException.class, () -> state.setReplace(null));
    }
}
