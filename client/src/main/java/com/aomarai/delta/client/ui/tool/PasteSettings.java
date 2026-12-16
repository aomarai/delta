package com.aomarai.delta.client.ui.tool;

import com.aomarai.delta.core.Patch;

/**
 * Paste-tool settings (#151, §32.6:4250-4252): quarter turns 0-3 and an
 * optional mirror axis — the SAME vocabulary the command channel carries
 * ({@code /edit paste ... rotate k [x|y|z]}, §19.5), applied server-side by
 * {@code ClipboardTransforms.apply}. The client never composes patches
 * (§hard rule 3: never trust the client) — the paste ghost is a display
 * outline only; the transform happens on the server at paste time.
 *
 * @param quarterTurns 0-3, clockwise around Y
 * @param mirrorAxis null = no mirror (the command grammar's absent axis);
 *     Patch.MirrorAxis values map 1:1 to the grammar's x|y|z
 * @param includeAir whether captured air cells paste (clipboard-side
 *     concern, §19.5 — P0 UI mirrors the flag for parity)
 */
public record PasteSettings(int quarterTurns, Patch.MirrorAxis mirrorAxis,
        boolean includeAir) {

    public PasteSettings {
        if (quarterTurns < 0 || quarterTurns > 3) {
            throw new IllegalArgumentException("quarterTurns out of range: " + quarterTurns);
        }
    }
}
