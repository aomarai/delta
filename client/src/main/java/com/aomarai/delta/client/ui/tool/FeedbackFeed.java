package com.aomarai.delta.client.ui.tool;

import com.aomarai.delta.network.DeltaFeedback;
import com.aomarai.delta.network.DeltaFeedbackQueue;
import com.aomarai.delta.network.OpFeedbackKeys;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * The client-side feedback consumer (#151, §32.12): drains the in-JVM
 * {@link DeltaFeedbackQueue} on the main thread and turns structured
 * events into the three UI channels — the status line, the toast stack,
 * and the History panel's completion counts. Key DERIVATION stays here
 * ({@link OpFeedbackKeys} for rejection codes); composition into
 * Components is the screen's job (lang keys, never literal copy).
 *
 * <p>Correlation: the screen calls {@link #registerPending} with its own
 * request id at C2S submission; a completed record for a registered id
 * updates {@link OwnHistory} and names the verb. Command-channel events
 * carry server-synthetic ids (§8.1) — an unknown id with {@link
 * #setExpectUndo} armed pops the newest own-history entry for the "Undid"
 * status line (§32.6:4255-4256); otherwise the completion is generic.
 * The single-client assumption is documented in the PR body.
 *
 * <p>Progress records are tracked but the progress CHIP is UI4 (§32.12
 * split, README decision): the feed keeps the latest in-flight numbers;
 * the P0 screen does not render a chip.
 */
public final class FeedbackFeed {

    /** A rejection toast: message + hint keys (CL-10 derivation) + code. */
    public record Toast(String messageKey, String hintKey, String codeName) {}

    /** Latest in-flight progress numbers (chip input; UI4 renders). */
    public record Progress(long requestId, long blocksDone, long blocksTotal) {}

    /**
     * A status-line event: a lang key plus raw arguments (numbers stay
     * raw — the screen formats with the player's locale at composition).
     */
    public record Status(String key, List<Object> args) {}

    private final OwnHistory history;
    private final Map<Long, String> pendingLabels = new HashMap<>();
    private Status status;
    private Progress progress;
    private boolean expectUndo;

    public FeedbackFeed(OwnHistory history) {
        this.history = Objects.requireNonNull(history, "history");
    }

    /** Bind a client-submitted request id to its verb label key. */
    public void registerPending(long requestId, String labelKey) {
        pendingLabels.put(requestId, labelKey);
    }

    /** Arm/disarm the undo correlation for a {@code /edit undo} (§8.1). */
    public void setExpectUndo(boolean value) {
        expectUndo = value;
    }

    /** The latest status event (null before the first drain with events). */
    public Status status() {
        return status;
    }

    /**
     * Consume-once status for the screen's render loop: returns the
     * pending event and clears it — the screen composes it into the
     * status line exactly once (a re-delivered event would refresh
     * the TTL forever). {@link #status()} reports the current pending
     * value; null once consumed.
     */
    public Status takeStatus() {
        Status taken = status;
        status = null;
        return taken;
    }

    /** The latest progress numbers, if any in-flight record arrived. */
    public Optional<Progress> progress() {
        return Optional.ofNullable(progress);
    }

    /**
     * Drain {@code player}'s queue and fold the events into feed state.
     *
     * @return the rejections collected by this drain (the screen pushes
     *     them onto its toast stack with dismissal timing)
     */
    public List<Toast> drain(UUID player) {
        List<DeltaFeedback> events = DeltaFeedbackQueue.drain(player);
        List<Toast> toasts = new ArrayList<>();
        for (DeltaFeedback event : events) {
            switch (event) {
                case DeltaFeedback.OpAccepted accepted -> {
                    String label = pendingLabels.get(accepted.requestId());
                    status = new Status("delta.ui.status.op_accepted",
                            List.of(label == null ? "" : label, accepted.estimatedCostBlocks()));
                }
                case DeltaFeedback.OpProgress tick -> {
                    progress = new Progress(tick.requestId(), tick.blocksDone(),
                            tick.blocksTotal());
                }
                case DeltaFeedback.OpCompleted completed -> {
                    onCompleted(completed);
                }
                case DeltaFeedback.OpRejected rejected -> {
                    pendingLabels.remove(rejected.requestId());
                    if (progress != null && progress.requestId() == rejected.requestId()) {
                        progress = null;
                    }
                    toasts.add(new Toast(
                            OpFeedbackKeys.messageKey(rejected.code()),
                            OpFeedbackKeys.hintKey(rejected.code()),
                            rejected.code().name()));
                }
                case DeltaFeedback.ClipboardSaved saved -> {
                    status = new Status("delta.ui.status.clipboard_saved",
                            List.of(saved.action(), saved.cellCount(),
                                    (long) saved.originX(), (long) saved.originY(),
                                    (long) saved.originZ()));
                }
                case DeltaFeedback.ClipboardEmpty empty -> {
                    status = new Status("delta.ui.status.clipboard_empty",
                            List.of(empty.action()));
                }
            }
        }
        return toasts;
    }

    private void onCompleted(DeltaFeedback.OpCompleted completed) {
        String label = pendingLabels.remove(completed.requestId());
        if (progress != null && progress.requestId() == completed.requestId()) {
            progress = null;
        }
        if (label != null) {
            history.markCompleted(completed.requestId(), completed.blocksChanged());
            status = new Status("delta.ui.status.op_done",
                    List.of(label, completed.blocksChanged()));
        } else if (expectUndo) {
            expectUndo = false;
            Optional<OwnHistory.Entry> popped = history.popNewest();
            status = popped.isPresent()
                    ? new Status("delta.ui.status.undone",
                            List.of(popped.get().labelKey(), completed.blocksChanged()))
                    : new Status("delta.ui.status.command_done",
                            List.of(completed.blocksChanged()));
        } else {
            status = new Status("delta.ui.status.command_done",
                    List.of(completed.blocksChanged()));
        }
    }
}
