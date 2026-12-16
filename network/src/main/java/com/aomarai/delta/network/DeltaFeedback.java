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

    /** Mid-job progress tick (§32.12 progress chip input). */
    record OpProgress(long requestId, long blocksDone, long blocksTotal)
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
}
