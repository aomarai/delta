package com.aomarai.delta.client.ui.tool;

/**
 * Move-tool (gizmo) settings (#151, §32.6:4239-4242, §32.11 snapping):
 * block coordinates are integers, so sub-block "fine steps" do not exist
 * for the move gizmo — the documented P0 semantics are integer translate
 * with an optional snap-to-section-grid toggle (16-block sections, the
 * world's natural grid). Fine sub-block stepping is a placement concern
 * (shape tools, P1), not a P0 move concern.
 *
 * @param snapToGrid when true, drags round the translation to the
 *     16-block section grid instead of single blocks
 */
public record MoveSettings(boolean snapToGrid) {

    /** Section edge in blocks (§21.1 sectioning). */
    public static final int SECTION = 16;

    /** Snap a translated coordinate to the grid when snapping is on. */
    public long snap(long coordinate) {
        return snapToGrid ? Math.round(coordinate / (double) SECTION) * SECTION : coordinate;
    }
}
