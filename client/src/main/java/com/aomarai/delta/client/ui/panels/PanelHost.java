package com.aomarai.delta.client.ui.panels;

/**
 * The callbacks the editor shell implements for the dock panel content
 * layer (#151 UI2). Everything that is pure settings state
 * (paste/move toggles, fill/replace resets, tag filters)
 * {@link PanelContent} applies directly to {@code session.toolState()} /
 * the {@code PaletteModel}; only the two world-facing acts come back
 * through this interface:
 *
 * <ul>
 *   <li>a palette row activation (the screen maps the id to a
 *       {@code BlockDescriptor}, applies it to the active tool's slot,
 *       records the recent and reseeds the preview — the screen owns
 *       {@code recordUse} so it happens in exactly one place);</li>
 *   <li>an eyedropper pick (the screen does the world pick at the last
 *       cursor position and applies the descriptor to the given slot);</li>
 *   <li>a Jobs panel row button (#152 UI4, §32.7): the screen carries
 *       pause/resume/cancel through the command channel and marks the
 *       board's optimistic cancel state — the job's own terminal record
 *       stays the authority on what happened (§31.14, §21.15).</li>
 * </ul>
 */
public interface PanelHost {

    /** The fill tool's target slot ( {@link #onEyedropper} argument). */
    String SLOT_FILL = "fill";

    /** The replace tool's from-or-to slot ( {@link #onEyedropper} argument). */
    String SLOT_REPLACE = "replace";

    /**
     * A palette row was activated. {@code entryId} is the palette entry
     * id (a {@code BlockDescriptor} name, possibly property-carrying).
     * The screen resolves it, applies it to the active tool's slot and
     * records the use.
     */
    void onPaletteEntryPicked(String entryId);

    /**
     * The eyedropper button of the {@code targetSlot} ("fill" or
     * "replace", the {@code SLOT_*} constants) was pressed: pick the
     * block under the last cursor position and apply it to that slot.
     */
    void onEyedropper(String targetSlot);

    /**
     * A Jobs row's Pause button (#152 UI4, §32.7): the screen sends the
     * command-channel pause; the row flips when the server's control
     * ack arrives through the feed.
     */
    void onJobPause(long requestId);

    /** A Jobs row's Resume button (§31.14): same ack-driven flip. */
    void onJobResume(long requestId);

    /**
     * A Jobs row's Cancel button (§21.15 cooperative cancel): the
     * screen sends the command AND marks the board's row Cancelling —
     * optimistic, because the user's press is the fact; the job's
     * terminal record (E_CANCELLED, or whichever record the cancel
     * raced) corrects it.
     */
    void onJobCancel(long requestId);
}
