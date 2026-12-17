package com.aomarai.delta.network;

import com.aomarai.delta.core.ErrorCode;

/**
 * Structured editor-feedback records (#151, §32.12): the UI-facing
 * projection of the op lifecycle (accepted / progress / completed /
 * rejected) and of clipboard outcomes. Pure data — no Minecraft types
 * beyond nothing at all — produced by the side-safe handlers (network
 * module) and the command-channel bridge (server module), drained by the
 * client on the main thread via {@link DeltaFeedbackQueue}.
 *
 * <p>This is NOT a wire type (§6.1): the record shapes mirror the payload
 * fields one-to-one so the protocol schema stays unchanged; the queue
 * never leaves the JVM. Command-channel events that have no client-side
 * correlation id use {@link #COMMAND_REQUEST_ID} (the synthetic ids in
 * {@code EditCommands} are server-internal and never travel).
 */
public sealed interface DeltaFeedback {

    /**
     * Correlation id for command-channel events with no client-side
     * request: {@code /edit undo} synthesizes per-entry ids that the
     * client never sees (§8.1), and direct refusals (empty region, tool
     * gate) carry none at all. The client UI treats 0 as "unattributed".
     */
    long COMMAND_REQUEST_ID = 0L;

    /** The op was admitted; the estimate is the server's, never the client's. */
    record OpAccepted(long requestId, long estimatedCostBlocks) implements DeltaFeedback {}

    /**
     * Mid-job progress tick (§32.12 progress chip input); {@code phase} is
     * the job's observable §31.14 stage as the server reported it (#170).
     */
    record OpProgress(long requestId, long blocksDone, long blocksTotal, JobPhase phase)
            implements DeltaFeedback {}

    /** Terminal success; blocksChanged is the real count for status lines. */
    record OpCompleted(long requestId, long blocksChanged, long elapsedMillis)
            implements DeltaFeedback {}

    /**
     * Typed refusal (§22.6): the code alone — key derivation lives on the
     * client at render time ({@code DeltaMessages}), never stored composed.
     */
    record OpRejected(long requestId, ErrorCode code) implements DeltaFeedback {}

    /**
     * A clipboard save landed (copy or cut). {@code action} is the command
     * word ("copy" / "cut"); origin is the recorded clip origin.
     */
    record ClipboardSaved(String action, long cellCount, int originX, int originY,
            int originZ) implements DeltaFeedback {}

    /**
     * The command channel refused an empty region or empty clipboard
     * (§19.5): {@code action} is "copy", "cut" or "paste". Status-line
     * input, not a toast — the chat already carries the failure text.
     */
    record ClipboardEmpty(String action) implements DeltaFeedback {}

    /**
     * A job-control request landed (#152 UI4, §32.7): the server accepted
     * the owner's pause or resume for {@code requestId}. The Jobs panel
     * reflects the state; the job's own terminal reply (progress,
     * completion or the typed {@link OpRejected}) remains the authority
     * on what happened to the work. Command-channel events reach the
     * owning client's in-JVM queue like the clipboard records above —
     * the single-client limitation is the bridge's, documented in UI1/UI2.
     */
    record OpJobControl(long requestId, boolean paused) implements DeltaFeedback {}

    /**
     * The server's estimate for an uncommitted edit (#152 UI4, §31.14
     * confirm-dialog input): the projection of {@link S2CEditEstimate},
     * drained by the editor UI on the main thread. Every number is the
     * server's plan result — the client never estimates its own commit
     * (§22.1).
     */
    record EditEstimate(long requestId, long estimatedBlocks, int sectionCount,
            int chunksToLoad, int blockEntities, long undoSpaceBytes, long etaMillis,
            java.util.List<S2CEditEstimate.EditWarning> warnings) implements DeltaFeedback {}
}
