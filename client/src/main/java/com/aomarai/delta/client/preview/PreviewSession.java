package com.aomarai.delta.client.preview;

import com.aomarai.delta.core.Selection;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Preview operation state (§5.5: "Keep UI state separate from operation
 * state so that presets, macros and scripting can later drive the same
 * code path"): the operation being previewed, its outline geometry and
 * the last computed counts, plus the dirty flag event-driven
 * invalidation (§5.2 step 5) sets.
 *
 * <p>Client-thread only (§hard rule 3): mutated and read from the client
 * thread; worker-thread meshing (#106) consumes handed-over snapshots,
 * never this. Instance-based (no static singleton) so tests stay
 * isolated; the overlay owns one instance per client session.
 */
public final class PreviewSession {

    private PreviewOp operation;
    private SelectionOutline outline;
    private List<SelectionOutline> displayOutlines = List.of();
    private PreviewCounts.Counts counts;
    private boolean dirty;

    /** Starts (or replaces) the previewed operation; {@code null} clears. */
    public void setOperation(PreviewOp operation) {
        this.operation = operation;
        this.outline = operation == null ? null : SelectionOutline.of(operation.selection());
        this.counts = null;
        this.dirty = operation != null;
    }

    /** The previewed operation, or {@code null} when no preview is active. */
    public PreviewOp operation() {
        return operation;
    }

    /**
     * Display-only outlines for the selection tool (#151, §32.6): the
     * region itself, drawn through the same gizmo path as the op
     * outline. Independent of the operation — a selection with no
     * committed op yet still shows. Callers clear this on level change
     * (the overlay does, alongside {@code setOperation(null)}).
     */
    public void setDisplayOutlines(List<Selection> regions) {
        List<SelectionOutline> outlines = new ArrayList<>(regions.size());
        for (Selection region : regions) {
            outlines.add(SelectionOutline.of(region));
        }
        displayOutlines = List.copyOf(outlines);
    }

    /** The display-only outlines (#151), never null. */
    public List<SelectionOutline> displayOutlines() {
        return displayOutlines;
    }

    /** Outline geometry of the current operation, or {@code null}. */
    public SelectionOutline outline() {
        return outline;
    }

    /** Last published counts, or {@code null} before the first compute. */
    public PreviewCounts.Counts counts() {
        return counts;
    }

    /** True when the counts are stale and must be recomputed. */
    public boolean isDirty() {
        return dirty;
    }

    /** Marks the counts stale (parameters, selection or chunks changed). */
    public void markDirty() {
        if (operation != null) {
            dirty = true;
        }
    }

    /**
     * Publishes freshly computed counts and clears the dirty flag. Never
     * null: a null publish would clear the flag while leaving the counts
     * absent, hiding the readout until the next invalidation.
     */
    public void publishCounts(PreviewCounts.Counts counts) {
        this.counts = Objects.requireNonNull(counts, "counts");
        this.dirty = false;
    }
}
