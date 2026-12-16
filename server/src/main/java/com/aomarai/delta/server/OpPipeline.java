package com.aomarai.delta.server;

import com.aomarai.delta.BlockStateResolver;
import com.aomarai.delta.DeltaConfig;
import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import com.aomarai.delta.core.FillOperation;
import com.aomarai.delta.core.FillParameters;
import com.aomarai.delta.core.Patch;
import com.aomarai.delta.core.PlacementMode;
import com.aomarai.delta.core.ReplaceOperation;
import com.aomarai.delta.core.ReplaceParameters;
import com.aomarai.delta.core.SectionDelta;
import com.aomarai.delta.core.Selection;
import com.aomarai.delta.network.C2SOpRequest;
import com.aomarai.delta.network.DeltaProtocol;
import com.aomarai.delta.network.S2COpAccepted;
import com.aomarai.delta.network.S2COpRejected;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerPlayer;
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
 * replacing the old plan-time {@link ErrorCode#E_UNLOADED} reject on the
 * fill path. Replace (#150) is the exception by nature: its mask
 * evaluation reads old states at plan time, so an unloaded selection
 * column rejects with {@link ErrorCode#E_UNLOADED} ({@code planReplace}).
 * Only a fully valid plan earns {@code S2COpAccepted}.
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

    /**
     * Validated plan: patch, resolved states, work estimate, per-descriptor
     * placement modes (#126, §33.8 — resolved at plan time, never part of
     * the patch or the wire), and plan-time visible warnings (§22.7).
     */
    private record Plan(Patch patch, BlockState[] states, long estimatedBlocks,
            PlacementMode[] modes, List<OpWarning> warnings) {}

    /**
     * One visible plan-time warning (#126, §22.7): a translation key plus
     * its data argument (an id list — data, not player text; the client
     * translates with its own locale).
     */
    record OpWarning(String messageKey, String argument) {}

    /** Delivers a visible warning to the acting player (§22.7 keys only). */
    @FunctionalInterface
    public interface WarningSink {

        void warn(String messageKey, String argument);
    }

    /**
     * The plan projection for the confirm-dialog estimate (#152 UI4,
     * §31.14): pure data derived from the validated plan — no world
     * reads here. The world-side half of the dialog stats (chunk columns
     * to load, block entities) is gathered by {@code EditEstimateHandler},
     * which owns the {@link Level}.
     *
     * @param estimatedBlocks cells the op touches (the plan estimate)
     * @param sectionCount    section units in the patch
     * @param undoSpaceBytes  the estimated history cost: the encoded
     *                        section bodies plus an 8 B per-section
     *                        fingerprint slot (§8.2 accounting shape — an
     *                        estimate, the way the §32.12 example is one)
     * @param warnings        plan-time visible warnings (§22.7), returned
     *                        as DATA for the dialog to render — not chat
     * @param sections        the patch's section units, for the caller's
     *                        chunk-column footprint; one list copy per
     *                        estimate (L74: no per-request caching)
     */
    public record Estimate(long estimatedBlocks, int sectionCount, long undoSpaceBytes,
            List<OpWarning> warnings, List<SectionDelta> sections) {}

    /**
     * Plans an uncommitted edit and returns its confirm-dialog estimate
     * (#152 UI4, §31.14 "dry-run reports before committing"): the SAME
     * {@link #plan} enforcement point as the commit path — identical
     * policy, validation and warnings, identical plan cost profile as a
     * real submit. Nothing is submitted, no job slot is taken, no world
     * state is written.
     *
     * @throws DeltaException the typed code (E_MALFORMED, E_TOO_LARGE,
     *         E_UNSUPPORTED_BLOCK, E_UNLOADED …) — the caller correlates
     *         it with the request id and sends the typed rejection
     */
    public static Estimate estimate(C2SOpRequest request, PolicySubject subject, Level level) {
        Plan plan = plan(request, subject, level);
        List<SectionDelta> sections = plan.patch().sections();
        return new Estimate(plan.estimatedBlocks(), sections.size(),
                undoSpaceBytes(sections), plan.warnings(), sections);
    }

    /**
     * Estimated undo history cost (§8.2 accounting shape): the sum of the
     * encoded section bodies plus an 8 B per-section fingerprint slot —
     * the {@code serialize() + 8×fingerprints} shape of
     * {@code HistoryStore.sizeOf} without recording the capture. Block-
     * entity blobs are unknown before the world read; the dialog's
     * chunk-columns line covers that side (§31.14).
     */
    private static long undoSpaceBytes(List<SectionDelta> sections) {
        long size = 0L;
        for (SectionDelta unit : sections) {
            size += unit.body().length;
        }
        return size + 8L * sections.size();
    }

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
        execute(level, request, reply, owner, subject, null);
    }

    /**
     * {@code warnings} is the caller's visible-warning channel (#126,
     * §22.7): the command channel renders through its own source, the
     * network channel through the player connection. Null falls back to
     * a best-effort player lookup by owner, else the server log — a
     * plan-time warning is never silently lost.
     */
    public static void execute(Level level, C2SOpRequest request,
            Consumer<CustomPacketPayload> reply, UUID owner, PolicySubject subject,
            WarningSink warnings) {
        long requestId = request.requestId();
        try {
            Plan plan = plan(request, subject, level);
            // Warnings land before acceptance (§22.7): the player sees
            // what the policy did before being told it was accepted.
            if (!plan.warnings().isEmpty()) {
                deliverWarnings(level, owner, plan.warnings(), warnings);
            }
            reply.accept(new S2COpAccepted(DeltaProtocol.PROTOCOL_VERSION, requestId,
                    plan.estimatedBlocks()));
            submitUnderSlot(() -> new OpJob(level, requestId, reply, owner,
                    plan.patch(), plan.states(), plan.estimatedBlocks(), plan.modes(),
                    // §19.4 tool gate key (#144): the job carries the tool
                    // its permission re-validation resolves against.
                    ServerOperations.toolKeyOf(request.operationTypeId())), owner);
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
     * Applies an already-composed forward patch — the command paste/cut
     * path (#135, §19.5): the same plan-phase validation as fill
     * ({@link #validate}: §33.9 policy, unsafe stance, resolution, fluid
     * gate, modes), the same budgeted multi-tick job, the same slot
     * accounting and reply protocol. The caller runs the command-side
     * gates (permission, busy caps, world bounds, rate) BEFORE calling,
     * the way the network path funnels through {@link OpAdmission} first.
     *
     * <p>{@code extraWarnings} are the caller's visible plan-phase
     * warnings (#135: the orientation list, §21.6) — delivered before
     * acceptance like the pipeline's own (§22.7), through the same sink
     * resolution as {@link #execute}. {@code owner} doubles as the history
     * capture owner: a paste is one undo step (§8.1 — the job captures the
     * inverse plus block-entity blobs before writing). {@code
     * forwardBlobs} carries the clipboard's captured block-entity data
     * (#137, §4.5) — written back at each position after its state write,
     * or null when the paste has none (a cut removal, a plain fill).
     * {@code toolKey} is the editor tool key (§19.5) the paste exercises
     * — "paste" or "cut" (#144) — so permission re-validation resolves
     * the job's tool gate against the player's current facts.
     *
     * <p>Returns whether the job was submitted: a typed rejection here
     * (denied descriptors, a state the registry can no longer name after
     * mod removal) has already replied through the caller's channel.
     */
    public static boolean executePaste(Level level, Patch patch, List<OpWarning> extraWarnings,
            Consumer<CustomPacketPayload> reply, UUID owner, long requestId,
            PolicySubject subject, WarningSink warnings, Map<BlockPos, CompoundTag> forwardBlobs,
            String toolKey) {
        try {
            Plan plan = validate(patch, subject);
            List<OpWarning> all = new ArrayList<>(extraWarnings);
            all.addAll(plan.warnings());
            // Warnings land before acceptance (§22.7), same ordering as execute.
            if (!all.isEmpty()) {
                deliverWarnings(level, owner, all, warnings);
            }
            reply.accept(new S2COpAccepted(DeltaProtocol.PROTOCOL_VERSION, requestId,
                    plan.estimatedBlocks()));
            submitUnderSlot(() -> new OpJob(level, requestId, reply, owner,
                    plan.patch(), plan.states(), plan.estimatedBlocks(), plan.modes(),
                    forwardBlobs, toolKey), owner);
            return true;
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

    /**
     * Visible warning delivery (#126, §22.7): the caller's sink when
     * given; else the owner's player when resolvable; else the server
     * log. Never throws — a warning is feedback, never a failure path.
     */
    private static void deliverWarnings(Level level, UUID owner, List<OpWarning> warnings,
            WarningSink sink) {
        if (sink != null) {
            for (OpWarning warning : warnings) {
                sink.warn(warning.messageKey(), warning.argument());
            }
            return;
        }
        ServerPlayer player = owner == null || level.getServer() == null
                ? null
                : level.getServer().getPlayerList().getPlayer(owner);
        for (OpWarning warning : warnings) {
            if (player != null) {
                player.sendSystemMessage(
                        Component.translatable(warning.messageKey(), warning.argument()));
            } else {
                DeltaMod.LOGGER.warn("Delta op warning: key={} argument={}",
                        warning.messageKey(), warning.argument());
            }
        }
    }

    /** Builds and validates the plan; throws typed {@link DeltaException}s. */
    private static Plan plan(C2SOpRequest request, PolicySubject subject, Level level) {
        if (request.flags() != 0) {
            // M5 implements dry-run/preview/strict (§19.5 flags); uniform
            // rejection in M2 — never half-implement FLAG_DRY_RUN.
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "flags not supported in M2: " + request.flags());
        }
        if (request.operationTypeId() == ReplaceOperation.TYPE_ID) {
            return planReplace(request, subject, level);
        }
        FillParameters parameters = FillParameters.parse(request.parameters());
        // typeId + schemaVersion were already checked by admission (#44):
        // the pipeline consumes an admitted request only.
        FillOperation operation = new FillOperation(parameters.target(),
                request.selection(), request.seed());
        Patch patch = operation.toPatch();
        return validate(patch, subject);
    }

    /**
     * The replace plan (#150): decode parameters, build the op, verify
     * every non-OUTSIDE selection section sits in a loaded chunk column,
     * evaluate the mask against old states through the level-backed
     * reader (§21.2 palette-first granularity, §21.3 step 2 — deltas are
     * built before apply), and run the SAME type-agnostic validation as
     * the fill path — one enforcement point for every forward edit.
     *
     * <p>The loaded-column check is passive: #47's progressive chunk
     * loading happens at apply time ({@link OpJob}), and plan time cannot
     * wait on async loads, so an unloaded column rejects the whole op
     * with the typed {@link ErrorCode#E_UNLOADED} (§22.6 — the client's
     * key for the code suggests moving closer or shrinking the region).
     * Unloaded-section handling at plan time is a documented v1
     * limitation; progressive replace rides the apply-time ticket path
     * once the patch can be streamed (#50 streamed generation, ADR-16).
     */
    private static Plan planReplace(C2SOpRequest request, PolicySubject subject,
            Level level) {
        ReplaceParameters parameters = ReplaceParameters.parse(request.parameters());
        // typeId + schemaVersion were already checked by admission (#44):
        // the pipeline consumes an admitted request only.
        ReplaceOperation operation = new ReplaceOperation(parameters.from(),
                parameters.to(), request.selection(), request.seed());
        ServerChunkCache cache = (ServerChunkCache) level.getChunkSource();
        operation.selection().forEachSection((sx, sy, sz, cls) -> {
            if (cls == Selection.SectionClass.OUTSIDE) {
                return;
            }
            // Sections and chunks share the 16-block horizontal grid: the
            // chunk column of section (sx, sz) is (sx, sz).
            if (cache.getChunkNow((int) sx, (int) sz) == null) {
                throw new DeltaException(ErrorCode.E_UNLOADED,
                        "section (" + sx + ", " + sy + ", " + sz
                                + ") chunk column is not loaded at plan time");
            }
        });
        Patch patch = operation.toPatch(new LevelOldStateReader(level));
        return validate(patch, subject);
    }

    /**
     * The plan-phase validation shared by the fill path and the
     * command-paste path (#135): §33.9 policy on every referenced block,
     * the §33.8 unsafe stance, resolution, the fluid gate and the
     * placement modes — one enforcement point for every forward edit, so
     * a pasted clipboard is gated exactly like a filled selection.
     * Throws typed {@link DeltaException}s; builds the {@link Plan}.
     */
    private static Plan validate(Patch patch, PolicySubject subject) {
        // §6.4 + §33.10: every referenced block is checked against the
        // server-side policy BEFORE resolution — the server never trusts
        // the client's view of what may be placed (§33.9). Denied ids
        // reject the whole op with the typed code (§22.6), never a
        // partial fill.
        BlockPolicyEngine.checkTable(patch.descriptorTable(), subject);
        // §33.8 unsafe-placement policy (#126): block (default) or
        // raw+warning, decided from SERVER config — never from the
        // client's view (§33.10). The rejection text lists the affected
        // types (§22.6); the raw stance feeds the visible warning (§22.7).
        BlockPolicyEngine.UnsafeCheck unsafe = BlockPolicyEngine.checkUnsafe(patch.descriptorTable());
        if (unsafe.rejectMessage() != null) {
            throw new DeltaException(ErrorCode.E_UNSUPPORTED_BLOCK, unsafe.rejectMessage());
        }
        BlockState[] states = BlockStateResolver.resolveAll(patch.descriptorTable());
        // §33.8 fluid rule (#126): pure fluid blocks are not offered for
        // placement unless the server policy allows. The gate is
        // STATE-level (after resolution): a waterlogged block is not a
        // fluid — its getFluidState is empty — so smart waterlogging and
        // this rule never collide.
        if (!DeltaConfig.ALLOW_FLUIDS.get()) {
            BlockDescriptor[] table = patch.descriptorTable();
            List<String> fluids = new ArrayList<>();
            for (int i = 0; i < states.length; i++) {
                String name = table[i].name();
                if (!fluids.contains(name) && !states[i].getFluidState().isEmpty()) {
                    fluids.add(name);
                }
            }
            if (!fluids.isEmpty()) {
                throw new DeltaException(ErrorCode.E_UNSUPPORTED_BLOCK,
                        "policy denied fluid placement for " + fluids.size()
                                + " block type(s): "
                                + BlockPolicyEngine.cappedIds(fluids));
            }
        }
        // #126: per-descriptor placement modes (override-first-then-global,
        // §33.8), resolved at plan time (submit = use time, #47 pattern).
        // The modes never enter the patch or the wire (§50 op identity):
        // a mode flip changes no op hash and no golden hash.
        PlacementMode[] modes = BlockPolicyEngine.modesFor(patch.descriptorTable());
        List<OpWarning> warnings = new ArrayList<>();
        if (unsafe.warningArgument() != null) {
            warnings.add(new OpWarning(DeltaMessages.UNSAFE_WARNING_KEY,
                    unsafe.warningArgument()));
        }
        return new Plan(patch, states, estimateBlocks(patch), modes, warnings);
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
