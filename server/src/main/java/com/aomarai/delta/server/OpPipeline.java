package com.aomarai.delta.server;

import com.aomarai.delta.BlockStateResolver;
import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import com.aomarai.delta.core.FillOperation;
import com.aomarai.delta.core.FillParameters;
import com.aomarai.delta.core.Patch;
import com.aomarai.delta.core.SectionDelta;
import com.aomarai.delta.network.C2SOpRequest;
import com.aomarai.delta.network.DeltaProtocol;
import com.aomarai.delta.network.S2COpAccepted;
import com.aomarai.delta.network.S2COpRejected;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The M2 apply pipeline (§4.1, §4.2, §21.11), re-scoped by #47: plan →
 * accept → submit a budgeted multi-tick job. Huge pastes (tens of millions
 * of blocks) are applied across server ticks under the shared {@link
 * OpScheduler} time budget, so the server never freezes; progress and
 * completion stream to the client as the job advances.
 *
 * <p><b>Plan phase</b> (synchronous, before any reply): reject unsupported
 * flags (M5 implements dry-run/preview/strict — never half-implement them),
 * decode parameters, build the patch, resolve every block state up front
 * (fail-fast: an unresolvable target rejects the whole op, never a partial
 * fill), and estimate the work. Chunk loading is progressive (#47): each
 * section's chunk column is loaded on demand as the job applies it,
 * replacing the old plan-time {@link ErrorCode#E_UNLOADED} reject. Only a
 * fully valid plan earns {@code S2COpAccepted}.
 *
 * <p><b>Apply phase</b> ({@link OpJob}): whole-section units (§4.2 "one
 * section = natural atomic unit") written through the canonical
 * {@link Level#setBlock} path with flags 0 — heightmap, lighting, block
 * entities and dirty marking are handled internally, while neighbor and
 * client reactions stay suppressed during the bulk write. A per-tick client
 * fix-up pass batches {@code sendBlockUpdated(UPDATE_CLIENTS)} so clients
 * receive one consistent view per tick (§4.3). Lighting propagation is
 * deferred to the light engine's queue (no freeze during apply);
 * post-finalize neighbor/shape updates are omitted in M2 (documented §4.3
 * deferral). A failure after acceptance replies {@code S2COpRejected} — the
 * only typed failure channel (§22.6) — and leaves any partial writes in the
 * world; the recorded inverse (#59, §8.1) makes applied work undoable
 * (§21.5): the per-unit loop captures old states, block-entity blobs and
 * per-section conflict fingerprints as it writes.
 *
 * <p>Server thread only (hard rule, §AGENTS.md): the job slot is acquired
 * here at submission and released by the job itself when it completes,
 * fails, or is dropped (#60) — a failure between acquire and scheduler
 * ownership gives the slot straight back ({@link #submitUnderSlot}) — so
 * the in-flight cap sees real occupancy across ticks (§4.1).
 */
public final class OpPipeline {

    /** Validated plan: patch, resolved states, work estimate. */
    private record Plan(Patch patch, BlockState[] states, long estimatedBlocks) {}

    /**
     * Plans an admitted request and, on success, submits a multi-tick job.
     * {@code reply} receives accepted now, then progress/completed (or a
     * typed rejection) later as the job advances — the caller's reply
     * channel must stay valid across ticks (e.g. the player connection;
     * never rely on {@code IPayloadContext::reply} across ticks).
     * {@code owner} is the JobTracker slot owner, or null for console (no
     * slot); {@code subject} is the policy actor (§33.9 scoping, §25.3
     * audit — never null; console callers pass {@link PolicySubject#CONSOLE}).
     * Throws nothing: every failure becomes a typed rejection reply.
     */
    public static void execute(Level level, C2SOpRequest request,
            Consumer<CustomPacketPayload> reply, UUID owner, PolicySubject subject) {
        long requestId = request.requestId();
        try {
            Plan plan = plan(request, subject);
            reply.accept(new S2COpAccepted(DeltaProtocol.PROTOCOL_VERSION, requestId,
                    plan.estimatedBlocks()));
            submitUnderSlot(() -> new OpJob(level, requestId, reply, owner,
                    plan.patch(), plan.states(), plan.estimatedBlocks()), owner);
        } catch (DeltaException e) {
            // §25.3 audit line: actor, request id, typed code, and the
            // denied block(s) + rule that fired (carried in the message).
            DeltaMod.LOGGER.warn("Delta op rejected: requestId={} code={} reason={} actor={}",
                    requestId, e.code(), e.getMessage(), subject.auditLabel());
            reject(reply, requestId, e.code());
        } catch (RuntimeException e) {
            DeltaMod.LOGGER.error("Delta op pipeline failure: requestId={}", requestId, e);
            reject(reply, requestId, ErrorCode.E_INTERNAL);
        }
    }

    /**
     * Applies a captured inverse through the same budgeted pipeline —
     * the undo path (#61, §8.1 "undoing means applying the inverse patch
     * through the same budgeted pipeline"). The fill path's plan-phase
     * validation does not apply (the inverse was produced from real old
     * states at apply time, and its §8.3 conflict pre-check ran before
     * submission), so states resolve here and the job runs through the
     * same scheduler, budget, reply protocol and slot accounting. Block
     * policy does not gate undo either: §33.9 enforcement covers forward
     * edits, and re-gating §8.1 inverses would trap past edits under
     * later policy changes. The
     * capture's block-entity blobs are written back by the job (§8.1;
     * §12 M3 exit), and {@code dimension} is the world the entry was
     * recorded in — a failed job re-records it best-effort (OpJob).
     *
     * <p>Returns whether the job was submitted: a typed rejection here
     * (e.g. an unresolvable descriptor after a mod removal) leaves the
     * caller's history entry in place for a later retry.
     */
    public static boolean executePatch(Level level, InverseCapture capture, String dimension,
            Consumer<CustomPacketPayload> reply, UUID owner, long requestId) {
        try {
            Patch inverse = capture.inverse();
            BlockState[] states = BlockStateResolver.resolveAll(inverse.descriptorTable());
            long estimatedBlocks = estimateBlocks(inverse);
            reply.accept(new S2COpAccepted(DeltaProtocol.PROTOCOL_VERSION, requestId,
                    estimatedBlocks));
            submitUnderSlot(() -> OpJob.forUndo(level, requestId, reply, owner, capture,
                    dimension, states, estimatedBlocks), owner);
            return true;
        } catch (DeltaException e) {
            DeltaMod.LOGGER.warn("Delta op rejected: requestId={} code={} reason={}",
                    requestId, e.code(), e.getMessage());
            reject(reply, requestId, e.code());
        } catch (RuntimeException e) {
            DeltaMod.LOGGER.error("Delta op pipeline failure: requestId={}", requestId, e);
            reject(reply, requestId, ErrorCode.E_INTERNAL);
        }
        return false;
    }

    /**
     * Takes the owner's job slot (when there is one) and transfers it to
     * the scheduler. Anything that throws between acquire and scheduler
     * ownership — the job build or the queue itself, {@code RuntimeException}
     * or {@code Error} — gives the slot straight back before it propagates:
     * every failure path returns what it took (§26.1 in-flight accounting,
     * hard rule).
     */
    static void submitUnderSlot(Supplier<OpJob> jobBuilder, UUID owner) {
        boolean slotTaken = false;
        boolean handedOff = false;
        try {
            if (owner != null) {
                JobTracker.INSTANCE.acquire(owner);
                slotTaken = true;
            }
            OpScheduler.submit(jobBuilder.get());
            handedOff = true;
        } finally {
            if (slotTaken && !handedOff) {
                JobTracker.INSTANCE.release(owner);
            }
        }
    }

    /** Builds and validates the plan; throws typed {@link DeltaException}s. */
    private static Plan plan(C2SOpRequest request, PolicySubject subject) {
        if (request.flags() != 0) {
            // M5 implements dry-run/preview/strict (§19.5 flags); uniform
            // rejection in M2 — never half-implement FLAG_DRY_RUN.
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "flags not supported in M2: " + request.flags());
        }
        FillParameters parameters = FillParameters.parse(request.parameters());
        // typeId + schemaVersion were already checked by admission (#44):
        // the pipeline consumes an admitted request only.
        FillOperation operation = new FillOperation(parameters.target(),
                request.selection(), request.seed());
        Patch patch = operation.toPatch();
        // §6.4 + §33.10: every referenced block is checked against the
        // server-side policy BEFORE resolution — the server never trusts
        // the client's view of what may be placed (§33.9). Denied ids
        // reject the whole op with the typed code (§22.6), never a
        // partial fill.
        BlockPolicyEngine.checkTable(patch.descriptorTable(), subject);
        BlockState[] states = BlockStateResolver.resolveAll(patch.descriptorTable());
        return new Plan(patch, states, estimateBlocks(patch));
    }

    /** Cells the op will touch: every non-KEEP cell across all sections. */
    private static long estimateBlocks(Patch patch) {
        long count = 0;
        for (SectionDelta unit : patch.sections()) {
            for (int local : unit.states()) {
                if (local != SectionDelta.KEEP) {
                    count++;
                }
            }
        }
        return count;
    }

    /**
     * Builds the typed rejection reply (§22.6 catalog; protocol v3 carries
     * the code only — §22.7 keys derive from it client-side) and counts it
     * toward the §26.4 rejection metric (#68).
     */
    static void reject(Consumer<CustomPacketPayload> reply, long requestId,
            ErrorCode code) {
        TickMetrics.INSTANCE.recordRejection(code);
        reply.accept(new S2COpRejected(DeltaProtocol.PROTOCOL_VERSION, requestId, code));
    }
}
