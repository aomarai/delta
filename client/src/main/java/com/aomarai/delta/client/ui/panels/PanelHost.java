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
 *       cursor position and applies the descriptor to the given slot).</li>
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
}
