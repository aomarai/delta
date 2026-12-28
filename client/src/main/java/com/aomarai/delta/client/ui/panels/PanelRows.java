package com.aomarai.delta.client.ui.panels;

import com.aomarai.delta.client.ui.palette.PaletteEntry;
import com.aomarai.delta.client.ui.shell.LayoutPresets;
import com.aomarai.delta.client.ui.tool.JobBoard;
import com.aomarai.delta.client.ui.tool.OwnHistory;
import com.aomarai.delta.client.ui.tool.SelectionState;
import com.aomarai.delta.client.ui.tool.ShapeSettings;
import com.aomarai.delta.client.ui.tool.ToolState;
import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.Patch;
import com.aomarai.delta.core.Selection;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * The pure composition half of the dock panel content (#151 UI2):
 * title-key mapping, per-tool row descriptors, history rows, the paste
 * settings ↔ dropdown-option index mapping and the locale-independent
 * coordinate formatting. Everything here is unit-testable without a
 * Minecraft bootstrap — {@link PanelContent} owns the drawing and the
 * input routing, this class owns WHAT the panels say.
 *
 * <p>All user-facing text is a translation key ({@code delta.*} naming,
 * §32.14); {@link PanelRow#args} carries the pre-formatted values the
 * screen resolves at draw time via {@code Component.translatable}.
 */
public final class PanelRows {

    // --- panel title keys (§32.4 default-right set) ---

    /** tool_settings panel title. */
    public static final String KEY_TITLE_TOOL_SETTINGS = "delta.ui.panel.tool_settings";
    /** block_palette panel title. */
    public static final String KEY_TITLE_BLOCK_PALETTE = "delta.ui.panel.block_palette";
    /** selection_info panel title. */
    public static final String KEY_TITLE_SELECTION_INFO = "delta.ui.panel.selection_info";
    /** history panel title. */
    public static final String KEY_TITLE_HISTORY = "delta.ui.panel.history";
    /** jobs panel title (#152 UI4). */
    public static final String KEY_TITLE_JOBS = "delta.ui.panel.jobs";

    // --- tool_settings row keys ---

    /** "Boxes: %s" (select tool + selection_info total). */
    public static final String KEY_BOX_COUNT = "delta.ui.panels.selection.box_count";
    /** "Total volume: %s blocks". */
    public static final String KEY_VOLUME = "delta.ui.panels.selection.volume";
    /** Selection-mode legend caption rows (§32.6 modifiers). */
    public static final String KEY_LEGEND_ADD = "delta.ui.panels.select.legend_add";
    public static final String KEY_LEGEND_SUBTRACT = "delta.ui.panels.select.legend_subtract";
    public static final String KEY_LEGEND_INTERSECT = "delta.ui.panels.select.legend_intersect";
    /** "Target: %s" — the fill tool's current target. */
    public static final String KEY_FILL_TARGET = "delta.ui.panels.fill.target";
    /** "From: %s" — the replace tool's mask slot. */
    public static final String KEY_REPLACE_FROM = "delta.ui.panels.replace.from";
    /** "To: %s" — the replace tool's replacement slot. */
    public static final String KEY_REPLACE_TO = "delta.ui.panels.replace.to";
    /** The em-dash "none" value of an unset slot. */
    public static final String KEY_NONE = "delta.ui.panels.none";
    /** "Bounds: %s" — the move tool's selection-bounds readout. */
    public static final String KEY_MOVE_BOUNDS = "delta.ui.panels.move.bounds";
    /** Brush caption row (§32.4: brushes are UI3). */
    public static final String KEY_BRUSH_UNAVAILABLE = "delta.ui.panels.brush.unavailable";
    /** undo/redo caption row pointing at the History panel. */
    public static final String KEY_HISTORY_POINTER = "delta.ui.panels.history.pointer";
    /** Neutral-cursor caption (reuses the shell's rail hint key). */
    public static final String KEY_NEUTRAL = "delta.ui.hint.tool.neutral";

    // --- paste / move control keys ---

    /** "Rotate" — the paste rotate dropdown's row label. */
    public static final String KEY_ROTATE = "delta.ui.settings.rotate";
    /** Quarter-turn options 0-3 of the rotate dropdown. */
    public static final String KEY_ROTATE_0 = "delta.ui.settings.rotate.0";
    public static final String KEY_ROTATE_1 = "delta.ui.settings.rotate.1";
    public static final String KEY_ROTATE_2 = "delta.ui.settings.rotate.2";
    public static final String KEY_ROTATE_3 = "delta.ui.settings.rotate.3";
    /** "Mirror" — the paste mirror dropdown's row label. */
    public static final String KEY_MIRROR = "delta.ui.settings.mirror";
    /** Mirror options: none + the three axes. */
    public static final String KEY_MIRROR_NONE = "delta.ui.settings.mirror.none";
    public static final String KEY_MIRROR_X = "delta.ui.settings.mirror.x";
    public static final String KEY_MIRROR_Y = "delta.ui.settings.mirror.y";
    public static final String KEY_MIRROR_Z = "delta.ui.settings.mirror.z";
    /** "Include air" — the paste toggle label. */
    public static final String KEY_INCLUDE_AIR = "delta.ui.settings.include_air";
    /** "Snap to grid" — the move toggle label. */
    public static final String KEY_SNAP_TO_GRID = "delta.ui.settings.snap_to_grid";
    /** "Shape" — the select shape dropdown's row label. */
    public static final String KEY_SHAPE = "delta.ui.settings.shape";
    /** "Radius" — the select radius dropdown's row label. */
    public static final String KEY_RADIUS = "delta.ui.settings.radius";
    /** "Height" — the select height dropdown's row label. */
    public static final String KEY_HEIGHT = "delta.ui.settings.height";
    /** "Hollow" — the select hollow toggle label. */
    public static final String KEY_HOLLOW = "delta.ui.settings.hollow";
    /** Shape option keys: one per {@link ShapeSettings.Shape}. */
    public static final String KEY_SHAPE_BOX = "delta.ui.shape.box";
    public static final String KEY_SHAPE_SPHERE = "delta.ui.shape.sphere";
    public static final String KEY_SHAPE_CYLINDER = "delta.ui.shape.cylinder";
    public static final String KEY_SHAPE_ELLIPSOID = "delta.ui.shape.ellipsoid";
    public static final String KEY_SHAPE_POLYGON_PRISM = "delta.ui.shape.polygon_prism";
    /** "Auto" — the height dropdown's auto option (2 * radius + 1). */
    public static final String KEY_HEIGHT_AUTO = "delta.ui.settings.height.auto";

    // --- button keys ---

    /** "Reset" — clears the fill target / replace pair. */
    public static final String KEY_RESET = "delta.ui.panels.reset";
    /** "Pick block" — the eyedropper button label. */
    public static final String KEY_EYEDROPPER = "delta.ui.panels.eyedropper";

    // --- palette keys ---

    /** Palette search placeholder (reuses the shell's search key). */
    public static final String KEY_SEARCH_PLACEHOLDER = "delta.ui.search.placeholder";
    /** The tag filter's "no filter" option. */
    public static final String KEY_TAG_NONE = "delta.ui.panels.palette.tag.none";
    /** "+%s more tags" — overflow caption when the tag list is truncated. */
    public static final String KEY_TAG_OVERFLOW = "delta.ui.panels.palette.tag.overflow";

    // --- selection_info keys ---

    /** "Box %s: %s" — per-box coordinates row. */
    public static final String KEY_BOX = "delta.ui.panels.selection.box";
    /** "Volume: %s blocks" — per-box volume row. */
    public static final String KEY_BOX_VOLUME = "delta.ui.panels.selection.box_volume";
    /** Empty-state caption of selection_info. */
    public static final String KEY_SELECTION_EMPTY = "delta.ui.panels.selection.empty";

    // --- history keys ---

    /** Completed entry: "%s: estimated %s blocks, %s blocks". */
    public static final String KEY_HISTORY_ENTRY = "delta.ui.panels.history.entry";
    /** Pending entry: "%s: estimated %s blocks, pending". */
    public static final String KEY_HISTORY_ENTRY_PENDING = "delta.ui.panels.history.entry_pending";
    /** Empty-state caption of the History panel. */
    public static final String KEY_HISTORY_EMPTY = "delta.ui.panels.history.empty";

    // --- jobs keys (#152 UI4, §32.7) ---

    /** Empty-state caption of the Jobs panel. */
    public static final String KEY_JOBS_EMPTY = "delta.ui.panels.jobs.empty";
    /** "%s of %s blocks" — the row's progress line. */
    public static final String KEY_JOBS_PROGRESS = "delta.ui.panels.jobs.progress";
    /** "%s blocks/s" — the measured rate (two samples in). */
    public static final String KEY_JOBS_RATE = "delta.ui.panels.jobs.rate";
    /** "Est. %s left" — the projected remainder. */
    public static final String KEY_JOBS_ETA = "delta.ui.panels.jobs.eta";
    /** "measuring" — the labeled loading state before the second sample
     * (§32.12: never an unexplained blank). */
    public static final String KEY_JOBS_MEASURING = "delta.ui.panels.jobs.measuring";
    /** State-key prefix: the row state's enum name lowercased. */
    public static final String KEY_JOB_STATE = "delta.ui.panels.jobs.state.";
    public static final String KEY_JOB_PHASE = "delta.ui.panels.jobs.phase.";
    /** "Pause" — a live row's pause button. */
    public static final String KEY_JOBS_PAUSE = "delta.ui.panels.jobs.pause";
    /** "Resume" — a paused row's resume button (§31.14). */
    public static final String KEY_JOBS_RESUME = "delta.ui.panels.jobs.resume";
    /** "Cancel" — a live row's cancel button (§21.15); the confirm
     * dialog's dismiss button reuses it. */
    public static final String KEY_JOBS_CANCEL = "delta.ui.panels.jobs.cancel";

    /** The rotate dropdown's option keys, in quarter-turn order. */
    public static final List<String> ROTATE_OPTIONS = List.of(
            KEY_ROTATE_0, KEY_ROTATE_1, KEY_ROTATE_2, KEY_ROTATE_3);

    /** The shape dropdown's option keys, in enum order. */
    public static final List<String> SHAPE_OPTIONS = List.of(
            KEY_SHAPE_BOX, KEY_SHAPE_SPHERE, KEY_SHAPE_CYLINDER,
            KEY_SHAPE_ELLIPSOID, KEY_SHAPE_POLYGON_PRISM);

    /** The radius dropdown's preset values. */
    public static final List<Integer> RADIUS_VALUES = List.of(1, 2, 3, 4, 5, 8, 12, 16);

    /** The radius dropdown's option keys (the values, locale-free). */
    public static final List<String> RADIUS_OPTIONS = List.of(
            "delta.ui.settings.radius.1", "delta.ui.settings.radius.2",
            "delta.ui.settings.radius.3", "delta.ui.settings.radius.4",
            "delta.ui.settings.radius.5", "delta.ui.settings.radius.8",
            "delta.ui.settings.radius.12", "delta.ui.settings.radius.16");

    /** The height dropdown's preset values, 0 = auto first. */
    public static final List<Integer> HEIGHT_VALUES = List.of(0, 1, 2, 3, 4, 6, 8, 12, 16);

    /** The height dropdown's option keys, auto first. */
    public static final List<String> HEIGHT_OPTIONS = List.of(
            KEY_HEIGHT_AUTO, "delta.ui.settings.height.1",
            "delta.ui.settings.height.2", "delta.ui.settings.height.3",
            "delta.ui.settings.height.4", "delta.ui.settings.height.6",
            "delta.ui.settings.height.8", "delta.ui.settings.height.12",
            "delta.ui.settings.height.16");

    /** The mirror dropdown's option keys: none first, then X/Y/Z. */
    public static final List<String> MIRROR_OPTIONS = List.of(
            KEY_MIRROR_NONE, KEY_MIRROR_X, KEY_MIRROR_Y, KEY_MIRROR_Z);

    /**
     * §32.7 cap on the tag filter dropdown: the sorted tag list is
     * truncated to this many entries, with an overflow caption row for
     * the rest.
     */
    public static final int TAG_LIMIT = 30;

    /**
     * One composed panel row: the translation key, whether it is a
     * caption (secondary text) or a data row (primary text), and the
     * pre-formatted arguments {@code Component.translatable} receives.
     */
    public record PanelRow(String key, boolean caption, List<Object> args) {
        public PanelRow {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(args, "args");
            args = List.copyOf(args);
        }

        /** A primary-text data row. */
        public static PanelRow of(String key, Object... args) {
            return new PanelRow(key, false, List.of(args));
        }

        /** A secondary-text caption row. */
        public static PanelRow caption(String key, Object... args) {
            return new PanelRow(key, true, List.of(args));
        }
    }

    /**
     * One History panel row: the entry's label key plus the block counts
     * — the draw layer picks the pending or completed key from
     * {@code completed}.
     */
    public record HistoryRow(String labelKey, long estimatedBlocks,
            boolean completed, long actualBlocks) {
        public HistoryRow {
            Objects.requireNonNull(labelKey, "labelKey");
        }
    }

    /**
     * One Jobs panel row (§32.7): the job's label key, its state's lang
     * key, the raw counts and the measured rate/ETA — the draw layer
     * formats and composes. {@code phaseKey} is the live row's §31.14
     * stage key (#170); terminal rows carry null — a finished job has no
     * current phase. {@code live} rows carry the control buttons
     * (pause/resume unless {@code cancelling}, plus cancel).
     */
    public record JobRow(long requestId, String labelKey, String stateKey,
            String phaseKey, long blocksDone, long blocksTotal,
            double rateBlocksPerSecond, long etaMillis, boolean live,
            boolean resumable, boolean cancelling) {
        public JobRow {
            Objects.requireNonNull(labelKey, "labelKey");
            Objects.requireNonNull(stateKey, "stateKey");
        }
    }

    /**
     * The Jobs panel rows in submission order — the {@link JobBoard}'s
     * rows projected onto what the panel says (§32.7).
     */
    public static List<JobRow> jobRows(JobBoard board) {
        List<JobRow> rows = new ArrayList<>(board.size());
        for (int i = 0; i < board.size(); i++) {
            JobBoard.Row row = board.rowAt(i);
            JobBoard.State state = row.state();
            boolean live = state == JobBoard.State.RUNNING
                    || state == JobBoard.State.PAUSED
                    || state == JobBoard.State.CANCELLING;
            rows.add(new JobRow(row.requestId(), row.labelKey(),
                    KEY_JOB_STATE + state.name().toLowerCase(Locale.ROOT),
                    live ? KEY_JOB_PHASE + row.phase().name().toLowerCase(Locale.ROOT)
                            : null,
                    row.blocksDone(), row.blocksTotal(), row.rateBlocksPerSecond(),
                    row.etaMillis(), live, state == JobBoard.State.PAUSED,
                    state == JobBoard.State.CANCELLING));
        }
        return rows;
    }

    /**
     * Compact duration for the Jobs ETA and the confirm dialog: "850 ms",
     * "12 s", "1 m 05 s", "2 h 3 m". Locale-independent like the
     * coordinate formatting; negative (ETA_UNKNOWN) yields "" — callers
     * check the sentinel before asking.
     */
    public static String formatDuration(long millis) {
        if (millis < 0) {
            return "";
        }
        if (millis < 1000) {
            return millis + " ms";
        }
        long seconds = millis / 1000;
        if (seconds < 60) {
            return seconds + " s";
        }
        long minutes = seconds / 60;
        if (minutes < 60) {
            return minutes + " m " + String.format(Locale.ROOT, "%02d", seconds % 60)
                    + " s";
        }
        return (minutes / 60) + " h " + (minutes % 60) + " m";
    }

    /**
     * Grouped block count for the Jobs rows: "90,000" — locale-
     * independent like the sibling formatters (this class stays MC-
     * free); the locale-aware status/dialog formatting lives in the
     * shell screen, where the language manager is already loaded.
     */
    public static String formatCount(long count) {
        return String.format(Locale.ROOT, "%,d", count);
    }

    /**
     * Human-readable bytes for the confirm dialog's undo-space row:
     * "512 B", "1.0 KiB", "1.5 MiB", "3.0 GiB" — binary units, one
     * decimal, locale-independent (the unit token carries the meaning).
     */
    public static String formatBytes(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        double value = bytes;
        String[] units = {"KiB", "MiB", "GiB"};
        int unit = -1;
        while (value >= 1024.0 && unit < units.length - 1) {
            value /= 1024.0;
            unit++;
        }
        return String.format(Locale.ROOT, "%.1f %s", value, units[unit]);
    }

    private PanelRows() {}

    /**
     * The panel title key of a panel id, or null for the stub panels
     * (blueprints/layers/heightmap keep the stub "panel:&lt;id&gt;"
     * title and body until their content lands). Jobs landed with
     * #152 UI4 (§32.7).
     */
    public static String titleKey(String panelId) {
        return switch (panelId == null ? "" : panelId) {
            case LayoutPresets.PANEL_TOOL_SETTINGS -> KEY_TITLE_TOOL_SETTINGS;
            case LayoutPresets.PANEL_BLOCK_PALETTE -> KEY_TITLE_BLOCK_PALETTE;
            case LayoutPresets.PANEL_SELECTION_INFO -> KEY_TITLE_SELECTION_INFO;
            case LayoutPresets.PANEL_HISTORY -> KEY_TITLE_HISTORY;
            case LayoutPresets.PANEL_JOBS -> KEY_TITLE_JOBS;
            default -> null;
        };
    }

    /**
     * The tool_settings text rows of the active tool. Paste/move rows
     * that are widgets (dropdowns, toggles) are NOT here — this is the
     * text-row composition only; {@link PanelContent} draws the controls
     * around these rows.
     */
    public static List<PanelRow> toolSettingsRows(String toolId, ToolState ts) {
        List<PanelRow> rows = new ArrayList<>(5);
        switch (toolId == null ? "" : toolId) {
            case "select" -> {
                rows.add(PanelRow.of(KEY_BOX_COUNT, ts.selection().boxes().size()));
                rows.add(PanelRow.of(KEY_VOLUME, ts.selection().volume()));
                rows.add(PanelRow.caption(KEY_LEGEND_ADD));
                rows.add(PanelRow.caption(KEY_LEGEND_SUBTRACT));
                rows.add(PanelRow.caption(KEY_LEGEND_INTERSECT));
            }
            case "fill" -> rows.add(slotRow(KEY_FILL_TARGET,
                    ts.fill() == null ? null : ts.fill().target()));
            case "replace" -> {
                rows.add(slotRow(KEY_REPLACE_FROM,
                        ts.replace() == null ? null : ts.replace().from()));
                rows.add(slotRow(KEY_REPLACE_TO,
                        ts.replace() == null ? null : ts.replace().to()));
            }
            case "move" -> rows.add(boundingBoxRow(ts.selection()));
            case "brush" -> rows.add(PanelRow.caption(KEY_BRUSH_UNAVAILABLE));
            case "undo", "redo" -> rows.add(PanelRow.caption(KEY_HISTORY_POINTER));
            default -> rows.add(PanelRow.caption(KEY_NEUTRAL));
        }
        return List.copyOf(rows);
    }

    /** A slot row: the descriptor's name, or the em-dash "none" caption. */
    private static PanelRow slotRow(String key, BlockDescriptor descriptor) {
        return descriptor == null
                ? PanelRow.caption(KEY_NONE)
                : PanelRow.of(key, descriptor.name());
    }

    /** The move tool's bounds readout, or the shared empty caption. */
    private static PanelRow boundingBoxRow(SelectionState selection) {
        return selection.boundingBox()
                .map(box -> PanelRow.of(KEY_MOVE_BOUNDS, formatCorners(box)))
                .orElseGet(() -> PanelRow.caption(KEY_SELECTION_EMPTY));
    }

    /**
     * The selection_info rows: per-box coordinates + per-box volume,
     * then the total; the empty-state caption when no box is selected.
     */
    public static List<PanelRow> selectionInfoRows(SelectionState selection) {
        List<Selection> boxes = selection.boxes();
        if (boxes.isEmpty()) {
            return List.of(PanelRow.caption(KEY_SELECTION_EMPTY));
        }
        List<PanelRow> rows = new ArrayList<>(boxes.size() * 2 + 1);
        for (int i = 0; i < boxes.size(); i++) {
            Selection box = boxes.get(i);
            rows.add(PanelRow.of(KEY_BOX, i + 1, formatCorners(box)));
            rows.add(PanelRow.caption(KEY_BOX_VOLUME, box.volumeUpperBound()));
        }
        rows.add(PanelRow.of(KEY_VOLUME, selection.volume()));
        return List.copyOf(rows);
    }

    /** The History panel rows, newest first. */
    public static List<HistoryRow> historyRows(OwnHistory history) {
        List<OwnHistory.Entry> entries = history.listNewestFirst();
        List<HistoryRow> rows = new ArrayList<>(entries.size());
        for (OwnHistory.Entry entry : entries) {
            rows.add(new HistoryRow(entry.labelKey(), entry.estimatedBlocks(),
                    entry.completed(), entry.actualBlocks()));
        }
        return List.copyOf(rows);
    }

    /**
     * A palette row's label: the entry name as built by the screen, with
     * the favorite star prefix when the id is a favorite.
     */
    public static String rowLabel(PaletteEntry entry, boolean favorite) {
        Objects.requireNonNull(entry, "entry");
        return (favorite ? "* " : "") + entry.name();
    }

    /**
     * The tag filter's option keys: the "none" option first, then the
     * tag list capped at {@value #TAG_LIMIT}. Tags are registry tag keys
     * (identifiers, not copy) and are offered verbatim.
     */
    public static List<String> tagOptions(List<String> tags) {
        Objects.requireNonNull(tags, "tags");
        List<String> options = new ArrayList<>(Math.min(tags.size(), TAG_LIMIT) + 1);
        options.add(KEY_TAG_NONE);
        options.addAll(tags.subList(0, Math.min(tags.size(), TAG_LIMIT)));
        return List.copyOf(options);
    }

    /**
     * The paste quarter-turns ↔ rotate-dropdown index mapping. The
     * options are ordered 0-3, so the mapping is the identity on the
     * validated domain — kept explicit so both directions are tested.
     */
    public static int rotateIndex(int quarterTurns) {
        if (quarterTurns < 0 || quarterTurns > 3) {
            throw new IllegalArgumentException("quarterTurns out of range: " + quarterTurns);
        }
        return quarterTurns;
    }

    /** Inverse of {@link #rotateIndex}; the value goes into {@code PasteSettings}. */
    public static int rotateQuarterTurns(int index) {
        if (index < 0 || index > 3) {
            throw new IllegalArgumentException("rotate option index out of range: " + index);
        }
        return index;
    }

    /** The mirror axis ↔ dropdown index mapping: 0 = none, 1-3 = X/Y/Z. */
    public static int mirrorIndex(Patch.MirrorAxis axis) {
        return axis == null ? 0 : axis.ordinal() + 1;
    }

    /** The shape ↔ dropdown index mapping: the enum order. */
    public static int shapeIndex(ShapeSettings.Shape shape) {
        return shape.ordinal();
    }

    /** Inverse of {@link #shapeIndex}. */
    public static ShapeSettings.Shape shapeFromIndex(int index) {
        if (index < 0 || index >= ShapeSettings.Shape.values().length) {
            throw new IllegalArgumentException("shape option index out of range: " + index);
        }
        return ShapeSettings.Shape.values()[index];
    }

    /** The nearest radius preset index for a value (exact, else closest). */
    public static int radiusIndex(int radius) {
        int best = 0;
        for (int i = 0; i < RADIUS_VALUES.size(); i++) {
            if (Math.abs(RADIUS_VALUES.get(i) - radius)
                    < Math.abs(RADIUS_VALUES.get(best) - radius)) {
                best = i;
            }
        }
        return best;
    }

    /** Inverse of {@link #radiusIndex}: the preset value at the index. */
    public static int radiusValue(int index) {
        if (index < 0 || index >= RADIUS_VALUES.size()) {
            throw new IllegalArgumentException("radius option index out of range: " + index);
        }
        return RADIUS_VALUES.get(index);
    }

    /** The nearest height preset index for a value (0 = auto first). */
    public static int heightIndex(int height) {
        int best = 0;
        for (int i = 0; i < HEIGHT_VALUES.size(); i++) {
            if (Math.abs(HEIGHT_VALUES.get(i) - height)
                    < Math.abs(HEIGHT_VALUES.get(best) - height)) {
                best = i;
            }
        }
        return best;
    }

    /** Inverse of {@link #heightIndex}: the preset value at the index. */
    public static int heightValue(int index) {
        if (index < 0 || index >= HEIGHT_VALUES.size()) {
            throw new IllegalArgumentException("height option index out of range: " + index);
        }
        return HEIGHT_VALUES.get(index);
    }

    /** Inverse of {@link #mirrorIndex}; index 0 yields null (no mirror). */
    public static Patch.MirrorAxis mirrorAxis(int index) {
        if (index < 0 || index > 3) {
            throw new IllegalArgumentException("mirror option index out of range: " + index);
        }
        return index == 0 ? null : Patch.MirrorAxis.values()[index - 1];
    }

    /**
     * Locale-independent coordinate formatting: "x1 y1 z1 .. x2 y2 z2"
     * with plain decimal concatenation (§22.7 — numbers in the UI follow
     * the player's locale, but panel coordinates are world identifiers;
     * fixed decimals keep them comparable and test-stable).
     */
    public static String formatCorners(Selection box) {
        Objects.requireNonNull(box, "box");
        return box.minX() + " " + box.minY() + " " + box.minZ()
                + " .. " + box.maxX() + " " + box.maxY() + " " + box.maxZ();
    }
}
