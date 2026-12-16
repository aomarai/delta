package com.aomarai.delta.client.edit;

import com.aomarai.delta.client.ui.tool.FeedbackFeed;
import com.aomarai.delta.client.ui.tool.ToolState;
import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.FillOperation;
import com.aomarai.delta.core.FillParameters;
import com.aomarai.delta.core.ReplaceOperation;
import com.aomarai.delta.core.ReplaceParameters;
import com.aomarai.delta.core.Selection;
import com.aomarai.delta.network.C2SEditEstimate;
import com.aomarai.delta.network.C2SOpRequest;
import com.aomarai.delta.network.DeltaProtocol;
import java.util.concurrent.atomic.AtomicLong;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;

/**
 * The C2S submission path for committed edits (#151, §6.1): builds the
 * {@link C2SOpRequest} wire record and hands it to the network layer
 * ({@code ClientPacketDistributor.sendToServer}, the {@code DeltaHelloClient}
 * pattern), then records the own-session bookkeeping the feedback
 * correlation needs: an {@link com.aomarai.delta.client.ui.tool.OwnHistory}
 * entry and a {@link FeedbackFeed} pending label.
 *
 * <p>Request ids start at 1 — 0 is the command channel's sentinel
 * ({@code DeltaFeedback.COMMAND_REQUEST_ID}), kept distinct so command
 * feedback never collides with op feedback. The estimate is the
 * selection's volume upper bound (§20.2); the SERVER's cost model is the
 * authority (§hard rule 4) — the accepted record carries the real number.
 *
 * <p>Rejections (permission, rate limit, caps, conflicts) arrive as
 * structured feedback and surface as toasts — the sender never blocks
 * and never trusts its own submission (§hard rule 4). Multi-box commits
 * are sequential single-box requests (the wire carries one Selection per
 * request); the rate limiter may refuse some — documented in the PR body.
 *
 * <p>Main-thread caller (screen click handlers); the distributor is
 * thread-safe but the tool-state bookkeeping is not.
 */
public final class OpSender {

    /** Client request ids: see the class javadoc (0 is the command sentinel). */
    private static final AtomicLong NEXT_REQUEST_ID = new AtomicLong(1L);

    /** Fill is deterministic (seed unused); replace reads old world state. */
    private static final long SEED = 0L;

    /** Committed edits: no dry-run, no preview-only, no strict flag. */
    private static final int FLAGS = 0;

    private OpSender() {}

    /**
     * Submit a fill (including the delete keybind's air fill — the caller
     * passes {@code minecraft:air}; undo restores the old blocks).
     *
     * @param labelKey the verb label key recorded for the status line
     * @return the client request id, for correlation bookkeeping
     */
    public static long sendFill(ToolState tools, FeedbackFeed feed,
            BlockDescriptor target, Selection selection, String labelKey) {
        long requestId = NEXT_REQUEST_ID.getAndIncrement();
        long estimate = selection.volumeUpperBound();
        C2SOpRequest request = new C2SOpRequest(
                DeltaProtocol.PROTOCOL_VERSION,
                requestId,
                FillOperation.TYPE_ID,
                FillOperation.SCHEMA_VERSION,
                selection,
                FillParameters.of(target).toBytes(),
                SEED,
                FLAGS,
                estimate);
        ClientPacketDistributor.sendToServer(request);
        tools.history().add(requestId, labelKey, estimate);
        feed.registerPending(requestId, labelKey);
        return requestId;
    }

    /**
     * Request the server-side estimate for the confirm dialog (#152
     * UI4, §31.14): read-only — no history entry, no pending label, no
     * board row; the caller arms the feed's estimate-pending set so the
     * rejection routes to the dialog instead of the toast stack. The id
     * shares {@link #NEXT_REQUEST_ID}: ids stay globally unique, and an
     * estimate never creates a server job.
     *
     * @return the estimate request id, for the caller's correlation
     */
    public static long sendEstimate(Selection selection, int operationTypeId,
            int operationSchemaVersion, byte[] parameters) {
        long requestId = NEXT_REQUEST_ID.getAndIncrement();
        ClientPacketDistributor.sendToServer(new C2SEditEstimate(
                DeltaProtocol.PROTOCOL_VERSION,
                requestId,
                operationTypeId,
                operationSchemaVersion,
                selection,
                parameters,
                SEED));
        return requestId;
    }

    /**
     * Submit a replace (#150 op, non-deterministic — the server reads old
     * states; the client sends only the mask pair and the selection).
     */
    public static long sendReplace(ToolState tools, FeedbackFeed feed,
            BlockDescriptor from, BlockDescriptor to, Selection selection,
            String labelKey) {
        long requestId = NEXT_REQUEST_ID.getAndIncrement();
        long estimate = selection.volumeUpperBound();
        C2SOpRequest request = new C2SOpRequest(
                DeltaProtocol.PROTOCOL_VERSION,
                requestId,
                ReplaceOperation.TYPE_ID,
                ReplaceOperation.SCHEMA_VERSION,
                selection,
                ReplaceParameters.of(from, to).toBytes(),
                SEED,
                FLAGS,
                estimate);
        ClientPacketDistributor.sendToServer(request);
        tools.history().add(requestId, labelKey, estimate);
        feed.registerPending(requestId, labelKey);
        return requestId;
    }
}
