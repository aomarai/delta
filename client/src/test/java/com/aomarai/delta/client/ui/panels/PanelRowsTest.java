package com.aomarai.delta.client.ui.panels;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.client.ui.palette.PaletteEntry;
import com.aomarai.delta.client.ui.shell.LayoutPresets;
import com.aomarai.delta.client.ui.tool.JobBoard;
import com.aomarai.delta.client.ui.tool.OwnHistory;
import com.aomarai.delta.client.ui.tool.ReplaceSettings;
import com.aomarai.delta.client.ui.tool.SelectionState;
import com.aomarai.delta.client.ui.tool.ShapeSettings;
import com.aomarai.delta.client.ui.tool.ToolState;
import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.Patch;
import com.aomarai.delta.core.Selection;
import com.aomarai.delta.network.JobPhase;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The pure composition half of the panel content layer (#151 UI2):
 * title-key mapping over the full §32.4 panel-id registry, tool_settings
 * row composition per tool, selection/history row composition, the paste
 * settings ↔ dropdown-option index mapping in both directions, and the
 * locale-independent coordinate formatting. No Minecraft bootstrap.
 */
class PanelRowsTest {

    private static final BlockDescriptor STONE =
            BlockDescriptor.of("minecraft:stone");
    private static final BlockDescriptor DIRT =
            BlockDescriptor.of("minecraft:dirt");

    // --- title-key mapping (all 8 registered panel ids) ---

    @Test
    void titleKeysCoverTheRealPanelsAndStubOutTheRest() {
        assertEquals(PanelRows.KEY_TITLE_TOOL_SETTINGS,
                PanelRows.titleKey(LayoutPresets.PANEL_TOOL_SETTINGS));
        assertEquals(PanelRows.KEY_TITLE_BLOCK_PALETTE,
                PanelRows.titleKey(LayoutPresets.PANEL_BLOCK_PALETTE));
        assertEquals(PanelRows.KEY_TITLE_SELECTION_INFO,
                PanelRows.titleKey(LayoutPresets.PANEL_SELECTION_INFO));
        assertEquals(PanelRows.KEY_TITLE_HISTORY,
                PanelRows.titleKey(LayoutPresets.PANEL_HISTORY));
        // Jobs landed with #152 UI4 (§32.7).
        assertEquals(PanelRows.KEY_TITLE_JOBS,
                PanelRows.titleKey(LayoutPresets.PANEL_JOBS));
        // The remaining stub panels keep the renderer's "panel:<id>" title.
        assertNull(PanelRows.titleKey(LayoutPresets.PANEL_BLUEPRINTS));
        assertNull(PanelRows.titleKey(LayoutPresets.PANEL_LAYERS));
        assertNull(PanelRows.titleKey(LayoutPresets.PANEL_HEIGHTMAP));
        assertNull(PanelRows.titleKey("something_else"));
        assertNull(PanelRows.titleKey(null));
    }

    // --- jobs row composition (#152 UI4, §32.7) ---

    @Test
    void jobRowsMirrorTheBoardStates() {
        JobBoard board = new JobBoard();
        board.onAccepted(1L, "delta.ui.verb.fill", 100L);
        board.markCancelling(1L);
        board.onAccepted(2L, "delta.ui.verb.replace", 100L);
        board.onJobControl(2L, true);
        board.onAccepted(3L, "delta.ui.verb.delete", 100L);
        board.onCompleted(3L);
        // #170: a fourth row whose progress tick carries the applying phase.
        board.onAccepted(4L, "delta.ui.verb.fill", 100L);
        board.onProgress(4L, 50L, 100L, JobPhase.APPLYING);
        List<PanelRows.JobRow> rows = PanelRows.jobRows(board);
        assertEquals(4, rows.size());
        assertEquals(1L, rows.get(0).requestId());
        assertEquals("delta.ui.verb.fill", rows.get(0).labelKey());
        assertEquals("delta.ui.panels.jobs.state.cancelling",
                rows.get(0).stateKey());
        assertEquals("delta.ui.panels.jobs.phase.waiting_for_chunks",
                rows.get(0).phaseKey());
        assertTrue(rows.get(0).live());
        assertTrue(rows.get(0).cancelling());
        assertEquals(2L, rows.get(1).requestId());
        assertEquals("delta.ui.panels.jobs.state.paused", rows.get(1).stateKey());
        assertEquals("delta.ui.panels.jobs.phase.waiting_for_chunks",
                rows.get(1).phaseKey());
        assertTrue(rows.get(1).resumable());
        assertEquals(3L, rows.get(2).requestId());
        assertEquals("delta.ui.panels.jobs.state.completed",
                rows.get(2).stateKey());
        assertFalse(rows.get(2).live());
        assertFalse(rows.get(2).resumable());
        // Terminal rows carry no phase (#170); the live applying row does.
        assertNull(rows.get(2).phaseKey());
        assertEquals("delta.ui.panels.jobs.phase.applying",
                rows.get(3).phaseKey());
        assertTrue(rows.get(3).live());
    }

    @Test
    void formatCountGroupsThousands() {
        assertEquals("0", PanelRows.formatCount(0L));
        assertEquals("999", PanelRows.formatCount(999L));
        assertEquals("1,000", PanelRows.formatCount(1_000L));
        assertEquals("12,480,000", PanelRows.formatCount(12_480_000L));
    }

    @Test
    void durationAndBytesFormatCompactly() {
        assertEquals("850 ms", PanelRows.formatDuration(850L));
        assertEquals("12 s", PanelRows.formatDuration(12_345L));
        assertEquals("1 m 05 s", PanelRows.formatDuration(65_000L));
        assertEquals("2 h 3 m", PanelRows.formatDuration(2 * 3600_000L
                + 3 * 60_000L));
        assertEquals("", PanelRows.formatDuration(JobBoard.ETA_UNKNOWN));
        assertEquals("512 B", PanelRows.formatBytes(512L));
        assertEquals("1.0 KiB", PanelRows.formatBytes(1024L));
        assertEquals("1.5 MiB", PanelRows.formatBytes(1572864L));
    }

    @Test
    void formattersStaySaneAtTheExtremes() {
        // #169 UI5d (§32.14 expansion tolerance): the pure formatters
        // feed the staged-fit job rows and the confirm dialog — extreme
        // inputs must produce bounded, sane strings, never throw.
        assertEquals("9,223,372,036,854,775,807", PanelRows.formatCount(Long.MAX_VALUE));
        String hours = PanelRows.formatDuration(Long.MAX_VALUE);
        assertTrue(hours.matches("\\d+ h \\d+ m"), hours);
        String bytes = PanelRows.formatBytes(Long.MAX_VALUE);
        assertTrue(bytes.endsWith(" GiB"), bytes);
        assertTrue(bytes.startsWith("8"), bytes);
    }

    // --- tool_settings row composition per tool id ---

    @Test
    void selectRowsComposeCountVolumeAndLegend() {
        ToolState ts = new ToolState();
        assertTrue(ts.selection().addBox(Selection.box(0, 0, 0, 1, 1, 1)));
        assertTrue(ts.selection().addBox(Selection.box(10, 10, 10, 11, 11, 11)));
        List<PanelRows.PanelRow> rows = PanelRows.toolSettingsRows("select", ts);
        assertEquals(5, rows.size());
        assertEquals(PanelRows.KEY_BOX_COUNT, rows.get(0).key());
        assertEquals(List.of(2), rows.get(0).args());
        assertEquals(PanelRows.KEY_VOLUME, rows.get(1).key());
        assertEquals(List.of(16L), rows.get(1).args()); // 8 + 8
        assertEquals(PanelRows.KEY_LEGEND_ADD, rows.get(2).key());
        assertEquals(PanelRows.KEY_LEGEND_SUBTRACT, rows.get(3).key());
        assertEquals(PanelRows.KEY_LEGEND_INTERSECT, rows.get(4).key());
        assertTrue(rows.get(2).caption());
        assertFalse(rows.get(0).caption());
    }

    @Test
    void fillRowsShowTheTargetNameOrTheNoneCaption() {
        ToolState ts = new ToolState();
        List<PanelRows.PanelRow> unset = PanelRows.toolSettingsRows("fill", ts);
        assertEquals(1, unset.size());
        assertEquals(PanelRows.KEY_NONE, unset.get(0).key());
        assertTrue(unset.get(0).caption());

        ts.selectFillTarget(STONE);
        List<PanelRows.PanelRow> set = PanelRows.toolSettingsRows("fill", ts);
        assertEquals(PanelRows.KEY_FILL_TARGET, set.get(0).key());
        assertEquals(List.of("minecraft:stone"), set.get(0).args());
    }

    @Test
    void replaceRowsShowBothSlotsOrBothNone() {
        ToolState ts = new ToolState();
        List<PanelRows.PanelRow> unset = PanelRows.toolSettingsRows("replace", ts);
        assertEquals(2, unset.size());
        assertEquals(PanelRows.KEY_NONE, unset.get(0).key());
        assertEquals(PanelRows.KEY_NONE, unset.get(1).key());

        ts.setReplace(new ReplaceSettings(STONE, DIRT));
        List<PanelRows.PanelRow> set = PanelRows.toolSettingsRows("replace", ts);
        assertEquals(PanelRows.KEY_REPLACE_FROM, set.get(0).key());
        assertEquals(List.of("minecraft:stone"), set.get(0).args());
        assertEquals(PanelRows.KEY_REPLACE_TO, set.get(1).key());
        assertEquals(List.of("minecraft:dirt"), set.get(1).args());
    }

    @Test
    void moveRowsShowTheBoundsOrTheEmptyCaption() {
        ToolState ts = new ToolState();
        List<PanelRows.PanelRow> empty = PanelRows.toolSettingsRows("move", ts);
        assertEquals(PanelRows.KEY_SELECTION_EMPTY, empty.get(0).key());

        ts.selection().addBox(Selection.box(1, 2, 3, 4, 5, 6));
        List<PanelRows.PanelRow> bounds = PanelRows.toolSettingsRows("move", ts);
        assertEquals(PanelRows.KEY_MOVE_BOUNDS, bounds.get(0).key());
        assertEquals(List.of("1 2 3 .. 4 5 6"), bounds.get(0).args());
    }

    @Test
    void brushUndoRedoAndNeutralRowsAreCaptions() {
        ToolState ts = new ToolState();
        assertEquals(PanelRows.KEY_BRUSH_UNAVAILABLE,
                PanelRows.toolSettingsRows("brush", ts).get(0).key());
        assertEquals(PanelRows.KEY_HISTORY_POINTER,
                PanelRows.toolSettingsRows("undo", ts).get(0).key());
        assertEquals(PanelRows.KEY_HISTORY_POINTER,
                PanelRows.toolSettingsRows("redo", ts).get(0).key());
        assertEquals(PanelRows.KEY_NEUTRAL,
                PanelRows.toolSettingsRows("select_neutral_check", ts).get(0).key());
        assertEquals(PanelRows.KEY_NEUTRAL,
                PanelRows.toolSettingsRows(null, ts).get(0).key());
    }

    // --- selection_info rows ---

    @Test
    void selectionInfoRowsComposePerBoxAndTotal() {
        SelectionState sel = new SelectionState();
        sel.addBox(Selection.box(0, 0, 0, 1, 1, 1)); // 8 blocks
        sel.addBox(Selection.box(4, 4, 4, 4, 4, 4)); // 1 block
        List<PanelRows.PanelRow> rows = PanelRows.selectionInfoRows(sel);
        assertEquals(5, rows.size());
        assertEquals(PanelRows.KEY_BOX, rows.get(0).key());
        assertEquals(List.of(1, "0 0 0 .. 1 1 1"), rows.get(0).args());
        assertEquals(PanelRows.KEY_BOX_VOLUME, rows.get(1).key());
        assertEquals(List.of(8L), rows.get(1).args());
        assertEquals(PanelRows.KEY_BOX, rows.get(2).key());
        assertEquals(List.of(2, "4 4 4 .. 4 4 4"), rows.get(2).args());
        assertEquals(PanelRows.KEY_BOX_VOLUME, rows.get(3).key());
        assertEquals(List.of(1L), rows.get(3).args());
        assertEquals(PanelRows.KEY_VOLUME, rows.get(4).key());
        assertEquals(List.of(9L), rows.get(4).args());
    }

    @Test
    void selectionInfoEmptyStateIsACaption() {
        List<PanelRows.PanelRow> rows =
                PanelRows.selectionInfoRows(new SelectionState());
        assertEquals(1, rows.size());
        assertEquals(PanelRows.KEY_SELECTION_EMPTY, rows.get(0).key());
        assertTrue(rows.get(0).caption());
    }

    // --- history rows ---

    @Test
    void historyRowsAreNewestFirstWithPendingAndCompletedCounts() {
        OwnHistory history = new OwnHistory();
        history.add(1L, "delta.ui.menu.op_fill", 100L);
        history.add(2L, "delta.ui.menu.op_move", 50L);
        assertTrue(history.markCompleted(1L, 97L));
        List<PanelRows.HistoryRow> rows = PanelRows.historyRows(history);
        assertEquals(2, rows.size());
        // Newest first: the move entry (id 2) leads.
        assertEquals("delta.ui.menu.op_move", rows.get(0).labelKey());
        assertEquals(50L, rows.get(0).estimatedBlocks());
        assertFalse(rows.get(0).completed());
        assertEquals(OwnHistory.Entry.PENDING, rows.get(0).actualBlocks());
        assertEquals("delta.ui.menu.op_fill", rows.get(1).labelKey());
        assertEquals(100L, rows.get(1).estimatedBlocks());
        assertTrue(rows.get(1).completed());
        assertEquals(97L, rows.get(1).actualBlocks());
    }

    @Test
    void historyRowsEmptyWhenNothingRecorded() {
        assertTrue(PanelRows.historyRows(new OwnHistory()).isEmpty());
    }

    // --- paste settings ↔ dropdown option index mapping ---

    @Test
    void rotateMappingIsTheIdentityOnTheValidatedDomain() {
        for (int turns = 0; turns <= 3; turns++) {
            assertEquals(turns, PanelRows.rotateIndex(turns));
            assertEquals(turns, PanelRows.rotateQuarterTurns(
                    PanelRows.rotateIndex(turns)));
        }
        assertEquals(4, PanelRows.ROTATE_OPTIONS.size());
        assertEquals(PanelRows.KEY_ROTATE_0, PanelRows.ROTATE_OPTIONS.get(0));
        assertEquals(PanelRows.KEY_ROTATE_3, PanelRows.ROTATE_OPTIONS.get(3));
        assertThrows(IllegalArgumentException.class, () -> PanelRows.rotateIndex(-1));
        assertThrows(IllegalArgumentException.class, () -> PanelRows.rotateIndex(4));
        assertThrows(IllegalArgumentException.class,
                () -> PanelRows.rotateQuarterTurns(4));
    }

    @Test
    void mirrorMappingRoundTripsThroughTheNoneOption() {
        assertEquals(0, PanelRows.mirrorIndex(null));
        assertEquals(1, PanelRows.mirrorIndex(Patch.MirrorAxis.X));
        assertEquals(2, PanelRows.mirrorIndex(Patch.MirrorAxis.Y));
        assertEquals(3, PanelRows.mirrorIndex(Patch.MirrorAxis.Z));
        assertNull(PanelRows.mirrorAxis(0));
        assertEquals(Patch.MirrorAxis.X, PanelRows.mirrorAxis(1));
        assertEquals(Patch.MirrorAxis.Y, PanelRows.mirrorAxis(2));
        assertEquals(Patch.MirrorAxis.Z, PanelRows.mirrorAxis(3));
        // Round trip through the index.
        for (Patch.MirrorAxis axis : Patch.MirrorAxis.values()) {
            assertEquals(axis, PanelRows.mirrorAxis(PanelRows.mirrorIndex(axis)));
        }
        assertEquals(4, PanelRows.MIRROR_OPTIONS.size());
        assertEquals(PanelRows.KEY_MIRROR_NONE, PanelRows.MIRROR_OPTIONS.get(0));
        assertThrows(IllegalArgumentException.class, () -> PanelRows.mirrorAxis(-1));
        assertThrows(IllegalArgumentException.class, () -> PanelRows.mirrorAxis(4));
    }

    @Test
    void shapeMappingRoundTripsInEnumOrder() {
        for (ShapeSettings.Shape shape : ShapeSettings.Shape.values()) {
            assertEquals(shape, PanelRows.shapeFromIndex(PanelRows.shapeIndex(shape)));
        }
        assertEquals(5, PanelRows.SHAPE_OPTIONS.size());
        assertEquals(PanelRows.KEY_SHAPE_BOX, PanelRows.SHAPE_OPTIONS.get(0));
        assertEquals(PanelRows.KEY_SHAPE_POLYGON_PRISM,
                PanelRows.SHAPE_OPTIONS.get(PanelRows.SHAPE_OPTIONS.size() - 1));
        assertThrows(IllegalArgumentException.class, () -> PanelRows.shapeFromIndex(-1));
        assertThrows(IllegalArgumentException.class, () -> PanelRows.shapeFromIndex(5));
    }

    @Test
    void radiusMappingSnapsToPresets() {
        assertEquals(0, PanelRows.radiusIndex(1));
        assertEquals(2, PanelRows.radiusIndex(3));
        assertEquals(PanelRows.RADIUS_VALUES.size() - 1, PanelRows.radiusIndex(99));
        assertEquals(3, PanelRows.radiusValue(PanelRows.radiusIndex(3)));
        assertThrows(IllegalArgumentException.class, () -> PanelRows.radiusValue(-1));
        assertThrows(IllegalArgumentException.class,
                () -> PanelRows.radiusValue(PanelRows.RADIUS_VALUES.size()));
    }

    @Test
    void heightMappingSnapsToPresetsWithAutoFirst() {
        assertEquals(0, PanelRows.heightIndex(0));
        assertEquals(1, PanelRows.heightIndex(1));
        assertEquals(PanelRows.HEIGHT_VALUES.size() - 1, PanelRows.heightIndex(99));
        assertEquals(0, PanelRows.heightValue(PanelRows.heightIndex(0)));
        assertEquals(PanelRows.KEY_HEIGHT_AUTO, PanelRows.HEIGHT_OPTIONS.get(0));
        assertThrows(IllegalArgumentException.class, () -> PanelRows.heightValue(-1));
        assertThrows(IllegalArgumentException.class,
                () -> PanelRows.heightValue(PanelRows.HEIGHT_VALUES.size()));
    }

    // --- palette row vocabulary ---

    @Test
    void rowLabelPrefixesFavoritesWithTheStar() {
        PaletteEntry entry = new PaletteEntry("minecraft:stone", "Stone", List.of());
        assertEquals("* Stone", PanelRows.rowLabel(entry, true));
        assertEquals("Stone", PanelRows.rowLabel(entry, false));
    }

    @Test
    void tagOptionsPutNoneFirstAndCapAtTheLimit() {
        List<String> three = List.of("#a", "#b", "#c");
        assertEquals(List.of(PanelRows.KEY_TAG_NONE, "#a", "#b", "#c"),
                PanelRows.tagOptions(three));
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 35; i++) {
            many.add("#tag" + i);
        }
        List<String> options = PanelRows.tagOptions(many);
        assertEquals(PanelRows.TAG_LIMIT + 1, options.size());
        assertEquals(PanelRows.KEY_TAG_NONE, options.get(0));
        assertEquals("#tag29", options.get(PanelRows.TAG_LIMIT));
    }

    // --- coordinate formatting ---

    @Test
    void formatCornersIsFixedDecimalAndLocaleIndependent() {
        assertEquals("1 -2 3 .. 10 20 30",
                PanelRows.formatCorners(Selection.box(1, -2, 3, 10, 20, 30)));
        assertEquals("0 0 0 .. 0 0 0",
                PanelRows.formatCorners(Selection.box(0, 0, 0, 0, 0, 0)));
    }
}
