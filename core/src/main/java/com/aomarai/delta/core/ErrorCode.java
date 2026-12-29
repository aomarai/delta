package com.aomarai.delta.core;

/**
 * Typed protocol error codes (§22.6). Codes are part of the protocol and
 * never change meaning (§hard rule 8): extend with new codes rather than
 * redefining existing ones. New codes are appended at the end — the wire
 * ordinal is part of the protocol (§20.1, {@code Wire.writeEnum}).
 */
public enum ErrorCode {

    /** Request denied by permissions or policy. */
    E_NOT_PERMITTED,

    /** Size or count exceeded a declared cap, enforced before allocation. */
    E_TOO_LARGE,

    /** Malformed input from a hostile or untrusted source. */
    E_MALFORMED,

    /** Protocol or schema mismatch (§22.6): shows client and server versions. */
    E_VERSION,

    /** Rate or volume quota exceeded (§22.6): shows when the quota resets. */
    E_QUOTA,

    /** Per-player job limit reached (§22.6): suggests waiting or cancelling a job. */
    E_BUSY,

    /**
     * Region not loaded and cannot be loaded within limits (§22.6): suggests
     * moving closer or shrinking the region.
     */
    E_UNLOADED,

    /**
     * Region protected by a claim or spawn protection (§22.6): names the
     * protection source if available.
     */
    E_PROTECTED,

    /**
     * Edit outside build height or world border (§22.6): reports the clipped
     * portion.
     */
    E_OUT_OF_WORLD,

    /**
     * Clipboard references blocks from mods that are not installed
     * (§22.6): lists missing mods.
     */
    E_MISSING_BLOCKS,

    /**
     * Block fails the modded-block policy (§9, §22.6): lists affected block
     * types.
     */
    E_UNSUPPORTED_BLOCK,

    /**
     * Undo target changed since the edit (§22.6): offers partial undo or
     * force undo (admins).
     */
    E_CONFLICT,

    /**
     * Unexpected failure (§22.6): gives a job id to report; full context is
     * in the server log.
     */
    E_INTERNAL,

    /**
     * Upload transfer deadline elapsed (§20.6 step 5 — #136): the client
     * stopped streaming within the idle window and the server freed the
     * upload buffer. Appended at the end per the wire-ordinal rule above.
     */
    E_TIMEOUT,

    /**
     * The job was cancelled by its owner or an administrator (§21.15,
     * #152 UI4): cooperative cancellation ended the job at its next unit
     * boundary; applied work stays undoable through the recorded partial
     * capture. Distinct from {@link #E_NOT_PERMITTED}, which stays the
     * code for a §19.4 permission revocation mid-flight. Appended at the
     * end per the wire-ordinal rule above.
     */
    E_CANCELLED,

    /**
     * Edit targets an LOD-only region (M15, #288): the chunk is rendered
     * by a distance-rendering mod but is not a real chunk. Appended at
     * the end per the wire-ordinal rule above.
     */
    E_LOD_REGION
}
