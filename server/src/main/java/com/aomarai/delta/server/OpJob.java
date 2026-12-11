package com.aomarai.delta.server;

import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import com.aomarai.delta.core.Patch;
import com.aomarai.delta.core.SectionDelta;
import com.aomarai.delta.network.DeltaProtocol;
import com.aomarai.delta.network.S2COpCompleted;
import com.aomarai.delta.network.S2CProgress;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * One admitted operation applied across server ticks under the shared
 * {@link OpScheduler} budget (#47). Whole sections are the atomic unit
 * (§4.2 "one section = natural atomic unit"): the budget is checked between
 * sections, never mid-section, so a section either fully applies or is not
 * started. Each tick's writes are flushed to clients together, preserving
 * the suppress-then-batch fix-up semantics (§4.3) while bounding memory to
 * one tick's changes instead of the whole patch.
 *
 * <p>Chunk loading is progressive (#47): a section's chunk column is loaded
 * on demand as the job reaches it, replacing the old plan-time
 * {@link ErrorCode#E_UNLOADED} reject — the load is budgeted between
 * sections and a chunk that still cannot load fails the job with a typed
 * rejection (the only post-acceptance failure channel, §22.6).
 *
 * <p>Two modes (#61): a forward job captures the inverse of what it
 * writes; an undo job ({@link #forUndo}) applies a captured inverse and
 * restores its block-entity blobs. A failed undo re-records its consumed
 * history entry best-effort rather than losing it.
 *
 * <p>The job owns its {@link JobTracker} slot: acquired by {@link
 * OpPipeline#execute} at submission, released here when the job completes,
 * fails, or is dropped because the server session ended (#60). Server
 * thread only (§AGENTS.md).
 */
final class OpJob {

    /**
     * One written position with its pre-write state — input to the client
     * fix-up pass. The parallel {@link InverseAccumulator} recording (#59)
     * extends this per-unit seam (§4.1 step 4, §21.5).
     */
    record ChangedBlock(BlockPos pos, BlockState before, BlockState after) {}

    private final Level level;
    private final long requestId;
    private final Consumer<CustomPacketPayload> reply;
    private final UUID owner; // null for console: no JobTracker slot
    private final Patch patch;
    private final List<SectionDelta> sections; // cached: sections() copies
    private final BlockState[] states;
    private final long blocksTotal; // plan estimate, for progress
    final long startNanos; // package-visible: scheduler oldest-job-age metric (#68)
    // Inverse capture (#59): player edits only — console edits record no
    // history (§19.5 trusted operator channel), so nothing is captured.
    private final InverseAccumulator capture;
    // Exact-descriptor cache for capture, keyed by canonical BlockState
    // identity (null for console jobs, which never capture).
    private final HashMap<BlockState, BlockDescriptor> descriptorCache;
    // Undo blob write-back (#61): captured block-entity NBT by position,
    // derived from the undo capture — null for a forward job (which
    // captures instead of restoring).
    private final Map<BlockPos, CompoundTag> restoreBlobs;
    // The captured inverse an undo job restores (#61) — null for a
    // forward job. On failure the consumed history entry is re-recorded
    // best-effort ({@link #reRecordUndoIfFailed}, #61 review).
    private final InverseCapture undoCapture;
    private final String undoDimension; // the dimension the entry was recorded in

    private int cursor; // next section index
    long blocksDone; // positions actually written so far; package-visible: scheduler throughput metric (#68)
    private long lastReported; // blocksDone at the last progress send
    private long lastProgressNanos;
    private boolean historyRecorded; // recordHistory runs at most once per job

    OpJob(Level level, long requestId, Consumer<CustomPacketPayload> reply, UUID owner,
            Patch patch, BlockState[] states, long blocksTotal) {
        this(level, requestId, reply, owner, patch, states, blocksTotal, owner != null, null,
                null);
    }

    /**
     * Undo job (#61, §8.1): applies a captured inverse through the same
     * budgeted pipeline. The history entry was consumed when the inverse
     * was submitted, so a FAILED job re-records it best-effort (#61
     * review); a completed undo job records nothing (redo retention is
     * out of M3 scope). The captured block-entity blobs are written back
     * at their positions. A position whose current state already equals
     * the restored state skips the write and its blob restore — the same
     * no-op invariant as forward apply (content-only divergence is the
     * documented cheap-fingerprint limit, CL-2).
     */
    static OpJob forUndo(Level level, long requestId, Consumer<CustomPacketPayload> reply,
            UUID owner, InverseCapture capture, String dimension, BlockState[] states,
            long blocksTotal) {
        return new OpJob(level, requestId, reply, owner, capture.inverse(), states, blocksTotal,
                false, capture, dimension);
    }

    private OpJob(Level level, long requestId, Consumer<CustomPacketPayload> reply, UUID owner,
            Patch patch, BlockState[] states, long blocksTotal, boolean captureEnabled,
            InverseCapture undoCapture, String undoDimension) {
        this.level = level;
        this.requestId = requestId;
        this.reply = reply;
        this.owner = owner;
        this.patch = patch;
        this.sections = patch.sections();
        this.states = states;
        this.blocksTotal = blocksTotal;
        this.startNanos = System.nanoTime();
        this.lastProgressNanos = this.startNanos;
        this.capture = captureEnabled ? new InverseAccumulator(patch) : null;
        this.descriptorCache = captureEnabled ? new HashMap<>() : null;
        this.restoreBlobs = undoCapture == null ? null : undoCapture.blockEntities();
        this.undoCapture = undoCapture;
        this.undoDimension = undoDimension;
    }

    /**
     * Advances the job under the shared tick deadline. Applies whole
     * sections until the deadline or the patch is exhausted, flushing this
     * tick's client fix-ups either way, and streams throttled progress.
     *
     * @return true when the job is finished — completed or failed, with the
     *         terminal reply sent and the job slot released
     */
    boolean advance(long deadlineNanos) {
        List<ChangedBlock> tickChanges = new ArrayList<>();
        boolean finished = false;
        try {
            while (cursor < sections.size()) {
                if (System.nanoTime() >= deadlineNanos) {
                    flush(tickChanges);
                    sendProgressIfDue(false);
                    return false; // yield; resume next tick, slot stays held
                }
                SectionDelta unit = sections.get(cursor);
                ensureChunkLoaded(unit);
                applyUnit(unit, states, tickChanges); // counts its own writes
                cursor++;
            }
            flush(tickChanges);
            sendProgressIfDue(true); // final counts before completion
            finished = true; // terminal: mark done before replying so a
            // failed send can never strand the job slot (§4.1).
            recordHistory();
            reply.accept(new S2COpCompleted(DeltaProtocol.PROTOCOL_VERSION, requestId,
                    blocksDone, (System.nanoTime() - startNanos) / 1_000_000L));
        } catch (DeltaException e) {
            DeltaMod.LOGGER.warn("Delta op failed mid-apply: requestId={} code={} reason={}",
                    requestId, e.code(), e.getMessage());
            flush(tickChanges);
            finished = true;
            recordHistory(); // partial capture: applied units stay undoable
            reRecordUndoIfFailed(); // undo jobs: the entry was consumed at submit
            OpPipeline.reject(reply, requestId, e.code());
        } catch (RuntimeException e) {
            DeltaMod.LOGGER.error("Delta op apply failure: requestId={}", requestId, e);
            flush(tickChanges);
            finished = true;
            recordHistory(); // partial capture: applied units stay undoable
            reRecordUndoIfFailed(); // undo jobs: the entry was consumed at submit
            OpPipeline.reject(reply, requestId, ErrorCode.E_INTERNAL);
        } finally {
            if (finished) {
                release();
            }
        }
        return finished;
    }

    /**
     * Ensures the section's chunk column is loaded, blocking on a synchronous
     * load when it is not (the harness-proven {@link Level#getChunk} path).
     * Throws {@link ErrorCode#E_UNLOADED} if the chunk still cannot load.
     */
    private void ensureChunkLoaded(SectionDelta unit) {
        int chunkX = unit.sectionX();
        int chunkZ = unit.sectionZ();
        if (level.getChunkSource().getChunkNow(chunkX, chunkZ) != null) {
            return; // already FULL
        }
        LevelChunk loaded = level.getChunk(chunkX, chunkZ);
        if (loaded == null) {
            throw new DeltaException(ErrorCode.E_UNLOADED,
                    "chunk (" + chunkX + ", " + chunkZ + ") could not be loaded");
        }
    }

    /** Client fix-up (§4.3): batch this tick's writes so clients see one
     * consistent view per tick; the flags-0 writes triggered no packets. */
    private void flush(List<ChangedBlock> tickChanges) {
        for (ChangedBlock entry : tickChanges) {
            level.sendBlockUpdated(entry.pos(), entry.before(), entry.after(),
                    Block.UPDATE_CLIENTS);
        }
    }

    /**
     * Writes one section unit and records its inverse as it goes (§8.1,
     * §4.1 step 4: record the inverse as each unit is applied). Old-state
     * snapshots are read before each write and committed after it
     * succeeds, so a failed write cannot poison the partial inverse.
     * Position index mapping mirrors the section build order: {@code
     * index = (ly << 8) | (lz << 4) | lx}. Each successful write counts
     * toward {@link #blocksDone} the moment it lands (#72 review): a
     * mid-section failure must not undercount the §26.4 throughput —
     * the partial section reached the world and its changed entries
     * still flush to clients on the failure path.
     */
    private void applyUnit(SectionDelta unit, BlockState[] states,
            List<ChangedBlock> changed) {
        int[] locals = unit.states();
        int[] localToDescriptor = unit.localToDescriptor();
        int baseX = unit.sectionX() << 4;
        int baseY = unit.sectionY() << 4;
        int baseZ = unit.sectionZ() << 4;
        if (capture != null) {
            capture.beginSection(unit);
        }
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
                // No-op writes stay out of the inverse too (AGENTS.md).
                continue;
            }
            BlockDescriptor oldDescriptor = null;
            BlockDescriptor targetDescriptor = null;
            CompoundTag blob = null;
            if (capture != null) {
                // Snapshots BEFORE the write: the flags-0 setBlock path
                // removes the old block entity (§8.1 blobs).
                oldDescriptor = descriptorOfCached(before);
                targetDescriptor = descriptorOfCached(target);
                blob = snapshotBlockEntity(pos);
            }
            level.setBlock(pos, target, 0);
            blocksDone++;
            if (restoreBlobs != null) {
                // Undo (#61, §8.1 blobs): the position's captured contents
                // go back with it — the write path removed the stale entity.
                // A failed blob restore is logged, never fatal: the state
                // write is committed and must still reach clients through
                // the per-tick fix-up (#61 review).
                try {
                    restoreBlockEntity(pos, target, restoreBlobs.get(pos));
                } catch (RuntimeException e) {
                    DeltaMod.LOGGER.error("Delta undo blob restore failed: requestId={} pos={}",
                            requestId, pos, e);
                }
            }
            if (capture != null) {
                // Commit AFTER the write succeeded: a failed setBlock must
                // not poison the partial inverse.
                capture.recordChange(i, pos, oldDescriptor, targetDescriptor, blob);
            }
            changed.add(new ChangedBlock(pos, before, target));
        }
        if (capture != null) {
            capture.endSection();
        }
    }

    /**
     * The block-entity blob for inverse capture (§8.1 block entity blobs),
     * or null when the position holds none. Read before the overwrite —
     * the write path removes the old entity.
     */
    private CompoundTag snapshotBlockEntity(BlockPos pos) {
        BlockEntity be = level.getBlockEntity(pos);
        return be == null ? null : be.saveWithFullMetadata(level.registryAccess());
    }

    /**
     * Writes a captured block-entity blob back at a restored position
     * (#61, §8.1 blobs): undo makes the world exactly what the capture
     * saw, contents included (§12 M3 exit). The blob is copied — loading
     * can consume tag material, and the stored capture stays read-only by
     * contract — and an unresolvable entity type leaves the position at
     * the restored block state. The per-tick §4.3 fix-up pass carries the
     * client view of both the state and the entity.
     */
    private void restoreBlockEntity(BlockPos pos, BlockState target, CompoundTag blob) {
        if (blob == null) {
            return;
        }
        BlockEntity be = BlockEntity.loadStatic(pos, target, blob.copy(), level.registryAccess());
        if (be != null) {
            level.setBlockEntity(be);
        }
    }

    /**
     * Exact descriptor of a canonical {@link BlockState} (#59), cached by
     * state identity: vanilla states are canonical instances (the no-op
     * check above relies on the same property), so a job touching many
     * positions of one block type allocates one descriptor, not one per
     * position. Only used when capture is active.
     */
    private BlockDescriptor descriptorOfCached(BlockState state) {
        BlockDescriptor cached = descriptorCache.get(state);
        if (cached == null) {
            cached = BlockStateResolver.descriptorOf(state);
            descriptorCache.put(state, cached);
        }
        return cached;
    }

    /**
     * Records the captured inverse in the owner's history (§8.2). Failed
     * jobs record their partial capture too: applied work stays undoable
     * (§19.4). Nothing is recorded when nothing changed — the inverse
     * would be the identity. Recording enforces the §8.2 byte cap:
     * evicted older entries and over-cap edits each surface their
     * visible notice (#60).
     *
     * <p>Runs at most once per job — a reply that throws after the
     * success-path record must not double-append — and never propagates:
     * an inverse-construction failure (E_TOO_LARGE on a pathological
     * old-state table) must not displace the terminal reply (§22.6). The
     * edit is applied either way: log and lose this job's undoability.
     */
    private void recordHistory() {
        if (capture == null || historyRecorded) {
            return;
        }
        historyRecorded = true;
        try {
            InverseCapture built = capture.build(requestId);
            if (built.blocksChanged() > 0) {
                int outcome = HistoryStore.INSTANCE.record(owner, built,
                        level.dimension().identifier().toString());
                if (outcome == HistoryStore.NOT_RECORDED) {
                    notifyNotUndoable();
                } else if (outcome > 0) {
                    notifyEviction(outcome);
                }
            }
        } catch (RuntimeException e) {
            DeltaMod.LOGGER.error("Delta history recording failed: requestId={}", requestId, e);
        }
    }

    /**
     * Best-effort re-recording of a FAILED undo job's entry (#61 review):
     * the entry was consumed when its inverse was submitted, so without
     * this a mid-apply failure would destroy the only record of the edit.
     * Re-recorded as newest — a multi-entry batch failure can reorder the
     * remaining entries (documented limitation, CL-6); a retry after the
     * world changed under it hits the §8.3 check and refuses, leaving the
     * record for admin tooling (M8). Same failure contract as recording:
     * never replaces the terminal reply; loss is logged and notified.
     */
    private void reRecordUndoIfFailed() {
        if (undoCapture == null || owner == null) {
            return;
        }
        try {
            int evicted = HistoryStore.INSTANCE.record(owner, undoCapture, undoDimension);
            if (evicted == HistoryStore.NOT_RECORDED) {
                DeltaMod.LOGGER.error("Delta undo re-record rejected (entry over cap): "
                        + "requestId={} owner={}", requestId, owner);
                notifyNotUndoable();
            } else {
                DeltaMod.LOGGER.info("Delta undo entry re-recorded after job failure: "
                        + "requestId={} owner={} evicted={}", requestId, owner, evicted);
                notifyEviction(evicted);
            }
        } catch (RuntimeException e) {
            DeltaMod.LOGGER.error("Delta undo re-record failed: requestId={}", requestId, e);
            notifyNotUndoable();
        }
    }

    /**
     * §8.2 "drop the oldest with a visible notice": the audit line always
     * fires (job id on every line, §AGENTS.md); the player-facing message
     * is a §22.7 key, never raw text.
     */
    private void notifyEviction(int evicted) {
        DeltaMod.LOGGER.info("Delta history eviction: owner={} entriesEvicted={} requestId={}",
                owner, evicted, requestId);
        sendToOwner("delta.history.evicted", evicted);
    }

    /**
     * The edit's own inverse exceeded the per-player cap (#60): nothing
     * was recorded and retained history is untouched, so the player is
     * told this edit cannot be undone. Same visible-notice contract as
     * {@link #notifyEviction}.
     */
    private void notifyNotUndoable() {
        DeltaMod.LOGGER.info("Delta history not recorded (entry over cap): owner={} requestId={}",
                owner, requestId);
        sendToOwner("delta.history.not_undoable");
    }

    /**
     * Sends a §22.7-keyed system message to the owning player. The lookup
     * can legitimately be null — the dev harness fabricates players that
     * are not in the player list, and a disconnect can race the notice.
     */
    private void sendToOwner(String key, Object... args) {
        MinecraftServer server = level.getServer();
        if (server == null) {
            return;
        }
        ServerPlayer player = server.getPlayerList().getPlayer(owner);
        if (player != null) {
            player.sendSystemMessage(Component.translatable(key, args));
        }
    }

    /**
     * Drops this job without a terminal reply because the server session
     * ended (#60): there is no world left to apply to and no connection
     * left to reply on. The slot is still released (§AGENTS.md rule 8:
     * every unit of work has a failure path that releases resources) and
     * the log line is the audit record (§25.3). No history is recorded:
     * the capture belongs to the stopped world.
     */
    void dropAtServerStop() {
        DeltaMod.LOGGER.info("Delta job dropped at server stop: requestId={} owner={}",
                requestId, owner);
        release();
    }

    /** Sends progress when the count advanced and the throttle allows; the
     * final send (force) always reports up-to-date counts before completion. */
    private void sendProgressIfDue(boolean force) {
        if (blocksDone <= lastReported) {
            return;
        }
        long now = System.nanoTime();
        if (!force && now - lastProgressNanos < OpScheduler.PROGRESS_INTERVAL_NANOS) {
            return;
        }
        reply.accept(new S2CProgress(DeltaProtocol.PROTOCOL_VERSION, requestId,
                blocksDone, blocksTotal));
        lastReported = blocksDone;
        lastProgressNanos = now;
    }

    private void release() {
        if (owner != null) {
            JobTracker.INSTANCE.release(owner);
        }
    }
}
