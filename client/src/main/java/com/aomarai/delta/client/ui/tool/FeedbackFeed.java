package com.aomarai.delta.client.ui.tool;

import com.aomarai.delta.core.ErrorCode;
import com.aomarai.delta.network.DeltaFeedback;
import com.aomarai.delta.network.DeltaFeedbackQueue;
import com.aomarai.delta.network.OpFeedbackKeys;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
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
 * <p>The feed also folds the op-lifecycle events into the {@link JobBoard}
 * (#152 UI4, §32.7) — the Jobs panel and the progress chip consume it —
 * and holds the latest {@link DeltaFeedback.EditEstimate} for the
 * confirm dialog, consume-once exactly like the status line.
 */
public final class FeedbackFeed {

    /** A rejection toast: message + hint keys (CL-10 derivation) + code. */
    public record Toast(String messageKey, String hintKey, String codeName) {}

    /** Latest in-flight progress numbers (chip input; UI4 renders). */
    public record Progress(long requestId, long blocksDone, long blocksTotal) {}

    /**
     * A confirm-dialog estimate's rejection (#152 UI4): the dialog shows
     * the failure in place (§31.14) — it never reaches the toast stack.
     */
    public record EstimateRejection(long requestId, ErrorCode code) {}

    /**
     * A status-line event: a lang key plus raw arguments (numbers stay
     * raw — the screen formats with the player's locale at composition).
     */
    public record Status(String key, List<Object> args) {}

    private final OwnHistory history;
    private final JobBoard board = new JobBoard();
    private final Map<Long, String> pendingLabels = new HashMap<>();
    private Status status;
    private Progress progress;
    private DeltaFeedback.EditEstimate estimate;
    /** Estimate ids the dialog waits on — their rejections route there. */
    private final Set<Long> estimatePending = new HashSet<>();
    private EstimateRejection estimateRejected;
    private boolean expectUndo;

    public FeedbackFeed(OwnHistory history) {
        this.history = Objects.requireNonNull(history, "history");
    }

    /** The job-tracking model the Jobs panel and chip render (#152 UI4). */
    public JobBoard board() {
        return board;
    }

    /**
     * Consume-once estimate for the confirm dialog (#152 UI4, §31.14):
     * the latest {@link DeltaFeedback.EditEstimate}, cleared on read —
     * the dialog opens once per estimate, the same discipline as
     * {@link #takeStatus()}. Null when no estimate is pending.
     */
    public DeltaFeedback.EditEstimate takeEstimate() {
        DeltaFeedback.EditEstimate taken = estimate;
        estimate = null;
        return taken;
    }

    /**
     * Arm the estimate-rejection routing (#152 UI4): an estimate id's
     * {@link DeltaFeedback.OpRejected} goes to {@link
     * #takeEstimateRejection} instead of the toast stack — the confirm
     * dialog shows the failure in place (§31.14).
     */
    public void registerEstimatePending(long requestId) {
        estimatePending.add(requestId);
    }

    /** Consume-once estimate rejection (null when none is pending). */
    public EstimateRejection takeEstimateRejection() {
        EstimateRejection taken = estimateRejected;
        estimateRejected = null;
        return taken;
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
                    board.onAccepted(accepted.requestId(),
                            label == null ? "" : label, accepted.estimatedCostBlocks());
                }
                case DeltaFeedback.OpProgress tick -> {
                    progress = new Progress(tick.requestId(), tick.blocksDone(),
                            tick.blocksTotal());
                    board.onProgress(tick.requestId(), tick.blocksDone(),
                            tick.blocksTotal(), tick.phase());
                }
                case DeltaFeedback.OpCompleted completed -> {
                    onCompleted(completed);
                }
                case DeltaFeedback.OpRejected rejected -> {
                    if (estimatePending.remove(rejected.requestId())) {
                        // The confirm dialog owns this failure (§31.14):
                        // no toast, no board row, no pending label.
                        estimateRejected =
                                new EstimateRejection(rejected.requestId(),
                                        rejected.code());
                        break;
                    }
                    pendingLabels.remove(rejected.requestId());
                    if (progress != null && progress.requestId() == rejected.requestId()) {
                        progress = null;
                    }
                    board.onRejected(rejected.requestId(), rejected.code());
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
                case DeltaFeedback.OpJobControl control -> {
                    // The Jobs panel's pause/resume state (#152 UI4); the
                    // job's own terminal record stays the authority on
                    // what happened to the work.
                    board.onJobControl(control.requestId(), control.paused());
                }
                case DeltaFeedback.EditEstimate estimateEvent -> {
                    // The confirm dialog's input (§31.14): held consume-once
                    // for the screen's drain, latest wins while pending.
                    estimate = estimateEvent;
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
        board.onCompleted(completed.requestId());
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
