package com.aomarai.delta.server;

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
import com.aomarai.delta.network.S2COpCompleted;
import com.aomarai.delta.network.S2COpRejected;
import com.aomarai.delta.network.S2CProgress;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The M2 apply pipeline (§4.1, §4.2, §21.11): plan → accept → apply in one
 * tick → client fix-up → complete, all on the server thread. Replaces the
 * #44 stub.
 *
 * <p><b>Plan phase</b> (before any reply): reject unsupported flags (M5
 * implements dry-run/preview/strict — never half-implement them), decode
 * parameters, build the patch, resolve every block state up front
 * (fail-fast: an unresolvable target rejects the whole op, never a partial
 * fill), estimate the work, and verify every touched chunk is loaded
 * ({@link ErrorCode#E_UNLOADED}; loading-within-limits is §21.13/M4
 * territory). Only a fully valid plan earns {@code S2COpAccepted}.
 *
 * <p><b>Apply phase</b>: one synchronous per-section unit loop (§4.2 "one
 * section = natural atomic unit"), writing through the canonical
 * {@link Level#setBlock} path with flags 0 — heightmap, lighting, block
 * entities and dirty marking are handled internally, while neighbor and
 * client reactions stay suppressed during the bulk write. A client fix-up
 * pass then batches {@code sendBlockUpdated(UPDATE_CLIENTS)} after all
 * writes so clients receive one consistent view of the region (§4.3).
 * Lighting propagation is deferred to the light engine's queue (no freeze
 * during apply); post-finalize neighbor/shape updates are omitted in M2
 * (documented §4.3 deferral). Direct section writes are infeasible on
 * 1.21.11: {@code BulkSectionAccess.close()} only releases palettes (no
 * fixups) and there is no public heightmap-update API.
 *
 * <p>A failure after acceptance replies {@code S2COpRejected} — the only
 * typed failure channel (§22.6) — and leaves any partial writes in the
 * world; rollback is M3's inverse capture (§21.5). The per-unit loop is
 * the seam M3 attaches inverse capture to.
 *
 * <p>Server thread only (caller contract: the op payload handler runs on
 * the main thread); world mutation there is a hard rule (§AGENTS.md).
 */
public final class OpPipeline {

    /**
     * One written position with its pre-write state — input to the client
     * fix-up pass and the per-unit seam M3's inverse capture extends
     * (§21.5).
     */
    record ChangedBlock(BlockPos pos, BlockState before, BlockState after) {}

    /** Validated plan: patch, resolved states, work estimate. */
    private record Plan(Patch patch, BlockState[] states, long estimatedBlocks) {}

    /** Outcome of the apply phase. */
    private record ApplyResult(long blocksChanged, long elapsedMillis) {}

    /**
     * Runs the full pipeline for an admitted request. {@code reply} receives
     * accepted/progress/completed, or rejected, payloads in order. Throws
     * nothing: every failure becomes a typed rejection reply.
     */
    public void execute(Level level, C2SOpRequest request, Consumer<CustomPacketPayload> reply) {
        long requestId = request.requestId();
        try {
            Plan plan = plan(level, request);
            reply.accept(new S2COpAccepted(DeltaProtocol.PROTOCOL_VERSION, requestId,
                    plan.estimatedBlocks()));
            ApplyResult result = apply(level, plan.patch(), plan.states());
            reply.accept(new S2CProgress(DeltaProtocol.PROTOCOL_VERSION, requestId,
                    result.blocksChanged(), plan.estimatedBlocks()));
            reply.accept(new S2COpCompleted(DeltaProtocol.PROTOCOL_VERSION, requestId,
                    result.blocksChanged(), result.elapsedMillis()));
        } catch (DeltaException e) {
            DeltaMod.LOGGER.warn("Delta op rejected: requestId={} code={} reason={}",
                    requestId, e.code(), e.getMessage());
            reject(reply, requestId, e.code());
        } catch (RuntimeException e) {
            DeltaMod.LOGGER.error("Delta op pipeline failure: requestId={}", requestId, e);
            reject(reply, requestId, ErrorCode.E_INTERNAL);
        }
    }

    /** Builds and validates the plan; throws typed {@link DeltaException}s. */
    private Plan plan(Level level, C2SOpRequest request) {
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
        BlockState[] states = BlockStateResolver.resolveAll(patch.descriptorTable());
        requireChunksLoaded(level, patch);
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

    private static void requireChunksLoaded(Level level, Patch patch) {
        // Distinct (x, z) chunk columns, insertion-ordered for determinism
        // (§hard rule: no unordered iteration). A section's X/Z is its
        // chunk's X/Z (a chunk spans blocks [16c, 16c+16)). getChunkNow is
        // non-null only for FULL-status chunks.
        LinkedHashSet<Long> columns = new LinkedHashSet<>();
        for (SectionDelta unit : patch.sections()) {
            columns.add(((long) unit.sectionX() << 32) | (unit.sectionZ() & 0xFFFFFFFFL));
        }
        for (long column : columns) {
            int chunkX = (int) (column >> 32);
            int chunkZ = (int) column;
            if (level.getChunkSource().getChunkNow(chunkX, chunkZ) == null) {
                throw new DeltaException(ErrorCode.E_UNLOADED,
                        "chunk (" + chunkX + ", " + chunkZ + ") is not loaded");
            }
        }
    }

    private ApplyResult apply(Level level, Patch patch, BlockState[] states) {
        long startNanos = System.nanoTime();
        List<ChangedBlock> changed = new ArrayList<>();
        for (SectionDelta unit : patch.sections()) {
            applyUnit(level, unit, states, changed);
        }
        // Client fix-up (§4.3): batched after all writes so clients receive
        // one consistent view of the region. The flags-0 writes above
        // triggered no client packets; UPDATE_CLIENTS sends each changed
        // block exactly once.
        for (ChangedBlock entry : changed) {
            level.sendBlockUpdated(entry.pos(), entry.before(), entry.after(),
                    Block.UPDATE_CLIENTS);
        }
        long elapsedMillis = (System.nanoTime() - startNanos) / 1_000_000L;
        return new ApplyResult(changed.size(), elapsedMillis);
    }

    /**
     * Writes one section unit. Position index mapping mirrors the section
     * build order: {@code index = (ly << 8) | (lz << 4) | lx}. This
     * per-unit loop is the seam M3's inverse capture attaches to
     * (§4.1 step 4, §21.5).
     */
    private static void applyUnit(Level level, SectionDelta unit, BlockState[] states,
            List<ChangedBlock> changed) {
        int[] locals = unit.states();
        int[] localToDescriptor = unit.localToDescriptor();
        int baseX = unit.sectionX() << 4;
        int baseY = unit.sectionY() << 4;
        int baseZ = unit.sectionZ() << 4;
        for (int i = 0; i < locals.length; i++) {
            int local = locals[i];
            if (local == SectionDelta.KEEP) {
                continue;
            }
            BlockState target = states[localToDescriptor[local]];
            BlockPos pos = new BlockPos(baseX + (i & 15), baseY + ((i >> 8) & 15),
                    baseZ + ((i >> 4) & 15));
            BlockState before = level.getBlockState(pos);
            if (before == target) {
                // Already the target state (canonical instances compare by
                // identity, as vanilla does): nothing to write or notify.
                continue;
            }
            level.setBlock(pos, target, 0);
            changed.add(new ChangedBlock(pos, before, target));
        }
    }

    private static void reject(Consumer<CustomPacketPayload> reply, long requestId,
            ErrorCode code) {
        reply.accept(new S2COpRejected(DeltaProtocol.PROTOCOL_VERSION, requestId, code,
                DeltaMessages.messageKey(code),
                Optional.ofNullable(DeltaMessages.hintKey(code))));
    }
}
