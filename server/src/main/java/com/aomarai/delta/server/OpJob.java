package com.aomarai.delta.server;

import com.aomarai.delta.BlockStateResolver;
import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import com.aomarai.delta.core.Patch;
import com.aomarai.delta.core.PatchHash;
import com.aomarai.delta.core.PlacementMode;
import com.aomarai.delta.core.SectionDelta;
import com.aomarai.delta.network.DeltaProtocol;
import com.aomarai.delta.network.JobPhase;
import com.aomarai.delta.network.S2COpCompleted;
import com.aomarai.delta.network.S2CProgress;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * One admitted operation applied across server ticks under the shared
 * {@link OpScheduler} budget (#47). Whole sections are the atomic unit
 * (§4.2 "one section = natural atomic unit"): the budget is checked between
 * sections, never mid-section, so a section either fully applies or is not
 * started. Each tick's writes are flushed to clients together, preserving
 * the suppress-then-batch fix-up semantics (§4.3) while bounding memory to
 * one tick's changes instead of the whole patch.
 *
 * <p>Chunk loading is progressive (#47) and budget-safe (#69): a section's
 * chunk column is loaded on demand as the job reaches it, never blocking
 * the tick on a synchronous load (§21.13 — a cold column costs up to ~1 s,
 * Spike B finding #6). A column that is not FULL yet gets a job-scoped
 * load ticket and the job parks on it, resuming from the same section
 * cursor when the column reaches FULL. A column that still cannot load
 * within the park timeout fails the job with a typed
 * {@link ErrorCode#E_UNLOADED} (§22.6, the only post-acceptance failure
 * channel). Tickets are released when the job ends, completion and
 * failure alike; the pin is shared between jobs parked on the same
 * column by reference counting, so a finishing job never removes a pin
 * another job still needs (#69 review).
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
public final class OpJob {

    /**
     * One written position with its pre-write state — input to the client
     * fix-up pass. The parallel {@link InverseAccumulator} recording (#59)
     * extends this per-unit seam (§4.1 step 4, §21.5).
     */
    record ChangedBlock(BlockPos pos, BlockState before, BlockState after) {}

    /**
     * How long a job may park on one column before failing with the typed
     * {@link ErrorCode#E_UNLOADED} (#69). Origin: Spike B finding #6 —
     * synchronous loads cost p50 360–385 ms and p99 700–950 ms per column
     * on a cold world, and the async pipeline shares that generation
     * cost; 5 s is generous. A named constant per AGENTS.md (limits and
     * budgets carry a comment explaining their origin); no §26.1 config
     * key until the #70 benchmark says one is needed.
     */
    static final long CHUNK_PARK_TIMEOUT_NANOS = 5_000_000_000L;

    /**
     * Sentinel packed column key (#69): unreachable in practice — packing
     * chunk coordinates needs chunk z = -2^31, far outside any world — so
     * it marks "not parked" without ambiguity.
     */
    private static final long NO_PARK_KEY = Long.MIN_VALUE;

    private final Level level;
    final long requestId; // package-visible: scheduler drop log (#86 review)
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
    // Paste blob write-back (#137, §4.5): the clipboard's captured
    // block-entity snapshots by position, written back after each state
    // write — null when the paste carries no blobs (cut removals, plain
    // fills, undo).
    private final Map<BlockPos, CompoundTag> forwardBlobs;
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
    /**
     * Packed chunk keys whose shared ticket pin this job holds a share of
     * (#69, §21.13). The cursor is sequential, so a job parks on one
     * column at a time; the set bounds what a job leaves behind and what
     * release drops. Keys are packed coordinates (primitive long) so the
     * per-tick park check allocates nothing (AGENTS.md L74).
     */
    private final HashSet<Long> ticketedColumns = new HashSet<>();
    /** nanoTime when the current park began; 0 = not parked (#69). */
    private long parkedSinceNanos;
    /**
     * Per-descriptor placement modes (#126, §33.8); null = undo, which
     * always places raw (§8.1: an inverse restores captured states
     * exactly).
     */
    private final PlacementMode[] modes;
    /** Smart-placement simulator (#126); non-null only when a mode is SMART. */
    private final SmartPlacer smartPlacer;
    /** Cached descriptor table for smart cells (Patch clones per call, L74). */
    private final BlockDescriptor[] descriptors;
    /** Packed key of the column this job is parked on; {@link #NO_PARK_KEY} when not (#69). */
    private long parkedColumnKey = NO_PARK_KEY;
    /**
     * The §31.14 phase the job reports on progress ticks (#170 UI4): a
     * queued job opens WAITING_FOR_CHUNKS — its first unit parks on the
     * column load before any block is applied.
     */
    private JobPhase currentPhase = JobPhase.WAITING_FOR_CHUNKS;
    /**
     * The editor tool key (§19.5) this job exercises, or null for undo
     * jobs (#144): permission re-validation resolves the job's tool gate
     * against the player's CURRENT facts when the permission changes.
     */
    private final String toolKey;
    /**
     * §19.4: the player's permission was revoked mid-flight — consumed at
     * the next loop top in {@link #advance}, so the current unit finishes
     * and applied work stays undoable.
     */
    private boolean cancelRequested;
    /**
     * The typed terminal code for a pending cancel (#152 UI4): null = the
     * §19.4 default {@link ErrorCode#E_NOT_PERMITTED};
     * {@link ErrorCode#E_CANCELLED} when the owner or an administrator
     * cancelled through the command channel. Consumed together with
     * {@link #cancelRequested} at the loop top. Server thread only.
     */
    private ErrorCode cancelCode;
    /**
     * §31.14 (#152 UI4): "a pause is a first-class state, not a cancel" —
     * the job keeps its slot and chunk tickets and stops consuming budget
     * until resumed. Server thread only; consumed at the loop top AFTER
     * the cancel check (a cancel always wins over a pause).
     */
    private boolean pauseRequested;
    /**
     * Clearing flag for pause/resume (#152 UI4): consumed together with
     * {@link #pauseRequested} at the loop top. Server thread only.
     */
    private boolean resumeRequested;

    OpJob(Level level, long requestId, Consumer<CustomPacketPayload> reply, UUID owner,
            Patch patch, BlockState[] states, long blocksTotal, PlacementMode[] modes,
            String toolKey) {
        this(level, requestId, reply, owner, patch, states, blocksTotal, owner != null, null,
                null, modes, null, toolKey);
    }

    /**
     * Forward job carrying the clipboard's block-entity blobs (#137, §4.5):
     * each written position's captured entity data goes back after the
     * state write. {@code forwardBlobs} may be null or empty (a paste
     * without contents).
     */
    OpJob(Level level, long requestId, Consumer<CustomPacketPayload> reply, UUID owner,
            Patch patch, BlockState[] states, long blocksTotal, PlacementMode[] modes,
            Map<BlockPos, CompoundTag> forwardBlobs, String toolKey) {
        this(level, requestId, reply, owner, patch, states, blocksTotal, owner != null, null,
                null, modes, forwardBlobs, toolKey);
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
        // Undo never uses a placement mode (#126, §8.1): an inverse
        // restores the captured states exactly — raw by construction.
        // Undo is not tool-gated (#144): its gate is history.undo.
        return new OpJob(level, requestId, reply, owner, capture.inverse(), states, blocksTotal,
                false, capture, dimension, null, null, null);
    }

    private OpJob(Level level, long requestId, Consumer<CustomPacketPayload> reply, UUID owner,
            Patch patch, BlockState[] states, long blocksTotal, boolean captureEnabled,
            InverseCapture undoCapture, String undoDimension, PlacementMode[] modes,
            Map<BlockPos, CompoundTag> forwardBlobs, String toolKey) {
        this.level = level;
        this.requestId = requestId;
        this.reply = reply;
        this.owner = owner;
        this.toolKey = toolKey;
        this.patch = patch;
        this.sections = patch.sections();
        this.states = states;
        this.blocksTotal = blocksTotal;
        this.startNanos = System.nanoTime();
        this.lastProgressNanos = this.startNanos;
        this.capture = captureEnabled ? new InverseAccumulator(patch) : null;
        this.descriptorCache = captureEnabled ? new HashMap<>() : null;
        this.restoreBlobs = undoCapture == null ? null : undoCapture.blockEntities();
        this.forwardBlobs = forwardBlobs;
        this.undoCapture = undoCapture;
        this.undoDimension = undoDimension;
        // #126 placement modes (§33.8): null = undo (always raw). The
        // descriptor table is cloned ONCE per smart job (Patch clones per
        // call — AGENTS L74) and the placer is built only when a
        // descriptor actually resolves SMART.
        this.modes = modes;
        boolean needsSmart = false;
        if (modes != null) {
            for (PlacementMode mode : modes) {
                if (mode == PlacementMode.SMART) {
                    needsSmart = true;
                    break;
                }
            }
        }
        this.smartPlacer = needsSmart ? new SmartPlacer(level) : null;
        this.descriptors = needsSmart ? patch.descriptorTable() : null;
    }

    /**
     * The job's slot owner (§26.1), or null for console jobs — permission
     * re-validation (§19.4, {@link PermissionEvents}) matches on it.
     */
    UUID owner() {
        return owner;
    }

    /**
     * The editor tool key (§19.5) this job exercises, or null for undo
     * jobs — re-validation resolves the tool gate against the player's
     * current facts (#144).
     */
    String toolKey() {
        return toolKey;
    }

    /**
     * The plan estimate (§26.1): progress on the admin queue row is
     * {@code blocksDone}/this (§19.5, #146). Package-visible like the
     * scheduler's aggregates.
     */
    long blocksTotal() {
        return blocksTotal;
    }

    /**
     * Requests cancellation (§19.4 permission revoked mid-flight): the
     * flag is consumed between units at the next {@link #advance} — the
     * current unit completes, applied work stays undoable through
     * {@link #failTerminal}, and the job fails terminally with {@link
     * ErrorCode#E_NOT_PERMITTED}. Idempotent; server thread only.
     */
    void requestCancel() {
        requestCancel(ErrorCode.E_NOT_PERMITTED);
    }

    /**
     * Requests cancellation with an explicit typed terminal code (#152
     * UI4, §21.15): the owner/admin command path passes {@link
     * ErrorCode#E_CANCELLED}; §19.4 permission revocation keeps the
     * {@link ErrorCode#E_NOT_PERMITTED} default. The flag is consumed
     * between units at the next {@link #advance}. Idempotent; server
     * thread only.
     */
    void requestCancel(ErrorCode code) {
        cancelRequested = true;
        cancelCode = code;
    }

    /**
     * Requests a pause (§31.14, #152 UI4): consumed at the next
     * {@link #advance} loop top — the current unit completes, applied work
     * stays in place, and the job stops consuming budget while keeping
     * its slot and chunk tickets. Idempotent; server thread only.
     */
    void requestPause() {
        pauseRequested = true;
        resumeRequested = false;
    }

    /**
     * Requests a resume (§31.14, #152 UI4): clears a pending pause at the
     * next {@link #advance} loop top. A stray resume (the job is not
     * paused) is cleared harmlessly. Idempotent; server thread only.
     */
    void requestResume() {
        resumeRequested = true;
    }

    /**
     * Advances the job under the shared tick deadline. Applies whole
     * sections until the deadline, the patch is exhausted, the job parks
     * on an async chunk load (#69), or a cancellation request lands
     * (§19.4, #144), flushing this tick's client fix-ups either way, and
     * streams throttled progress.
     *
     * @return true when the job is finished — completed or failed, with the
     *         terminal reply sent and the job slot released; false when it
     *         yielded (deadline or park) and resumes next tick
     */
    boolean advance(long deadlineNanos) {
        List<ChangedBlock> tickChanges = new ArrayList<>();
        boolean finished = false;
        try {
            while (cursor < sections.size()) {
                if (cancelRequested) {
                    // §19.4 (#144): permission revoked mid-flight. The
                    // flag is checked at the loop TOP — before this
                    // tick's next unit and before the deadline — so a
                    // queued job cancels before its first unit and a
                    // running job right after its current one. The
                    // terminal tail keeps partial work undoable and
                    // releases the slot like any failure. The typed code
                    // (#152 UI4): an owner/admin cancel reports
                    // E_CANCELLED, a revocation keeps E_NOT_PERMITTED.
                    finished = true; // terminal before the reply can fail (§4.1)
                    failTerminal(tickChanges, cancelCode != null
                            ? cancelCode : ErrorCode.E_NOT_PERMITTED);
                    return true;
                }
                if (pauseRequested && !resumeRequested) {
                    // §31.14 (#152 UI4): a pause is a first-class state,
                    // not a cancel — the job keeps its slot and chunk
                    // tickets, flushes this tick's changes and stops
                    // consuming budget until resumed. The cancel check
                    // above runs first: a cancel always wins over a pause.
                    flush(tickChanges);
                    sendProgressIfDue(false);
                    return false; // paused; resume lands next tick
                }
                if (resumeRequested) {
                    pauseRequested = false;
                    resumeRequested = false;
                }
                if (System.nanoTime() >= deadlineNanos) {
                    flush(tickChanges);
                    sendProgressIfDue(false);
                    return false; // yield; resume next tick, slot stays held
                }
                SectionDelta unit = sections.get(cursor);
                if (!ensureChunkLoaded(unit)) {
                    // Parked on the async chunk load (#69, §21.13): the
                    // park consumes no budget — the deadline-yield shape
                    // above, minus the deadline. tickChanges may hold
                    // entries from sections applied earlier this tick.
                    currentPhase = JobPhase.WAITING_FOR_CHUNKS; // §31.14 (#170)
                    flush(tickChanges);
                    sendProgressIfDue(false);
                    return false;
                }
                currentPhase = JobPhase.APPLYING; // §31.14 (#170)
                applyUnit(unit, states, tickChanges); // counts its own writes
                cursor++;
            }
            currentPhase = JobPhase.FINALIZING; // §31.14 (#170): terminal tail
            flush(tickChanges);
            sendProgressIfDue(true); // final counts before completion
            finished = true; // terminal: mark done before replying so a
            // failed send can never strand the job slot (§4.1).
            recordHistory();
            // §25.3 completion record (#146) at the decision point —
            // counts, BE blob totals and duration; the actor name rides
            // the owner's online profile ("-" when fabricated/offline).
            ServerPlayer ownerPlayer = owner == null ? null : ownerPlayer();
            OpAudit.completed(owner == null ? "console" : owner.toString(),
                    ownerPlayer == null ? "-" : ownerPlayer.getGameProfile().name(),
                    requestId, toolKey, level.dimension().identifier().toString(), blocksDone,
                    forwardBlobs == null ? 0 : forwardBlobs.size(),
                    restoreBlobs == null ? 0 : restoreBlobs.size(),
                    (System.nanoTime() - startNanos) / 1_000_000L);
            // §6.1 dev-build agreement: one digest per job at the terminal
            // reply — PatchHash.hexOf streams the body through SHA-256 with
            // no full-size copy (AGENTS L74), one-shot, never per tick.
            reply.accept(new S2COpCompleted(DeltaProtocol.PROTOCOL_VERSION, requestId,
                    blocksDone, (System.nanoTime() - startNanos) / 1_000_000L,
                    PatchHash.hexOf(patch)));
        } catch (DeltaException e) {
            DeltaMod.LOGGER.warn("Delta op failed mid-apply: requestId={} code={} reason={}",
                    requestId, e.code(), e.getMessage());
            finished = true; // terminal: done before any reply can fail (§4.1)
            failTerminal(tickChanges, e.code());
        } catch (RuntimeException e) {
            DeltaMod.LOGGER.error("Delta op apply failure: requestId={}", requestId, e);
            finished = true;
            failTerminal(tickChanges, ErrorCode.E_INTERNAL);
        } finally {
            if (finished) {
                // §21.13: tickets live for the job's duration — released on
                // completion and on failure alike, before the slot.
                releaseTickets();
                release();
            }
        }
        return finished;
    }

    /**
     * The shared terminal tail of a failed apply: flush this tick's
     * changes, keep partial captures undoable (#59), re-record the undo
     * entry consumed at submit (#61), and send the typed rejection — the
     * only post-acceptance failure channel (§22.6). A cleanup failure is
     * logged and never suppresses the rejection; the caller marks the job
     * finished first so a failing reply send can never strand the slot
     * (§4.1), and OpScheduler drops the job if a throwable still escapes.
     */
    private void failTerminal(List<ChangedBlock> tickChanges, ErrorCode code) {
        try {
            flush(tickChanges);
            recordHistory(); // partial capture: applied units stay undoable
            reRecordUndoIfFailed(); // undo jobs: the entry was consumed at submit
        } catch (RuntimeException e) {
            DeltaMod.LOGGER.error("Delta op failure tail cleanup failed: requestId={}",
                    requestId, e);
        } finally {
            // §25.3 terminal record (#146): the cancelled-vs-failed
            // outcome plus the typed code and duration — cancellation
            // routes through here too (the flag is consumed in advance).
            ServerPlayer ownerPlayer = owner == null ? null : ownerPlayer();
            OpAudit.failed(owner == null ? "console" : owner.toString(),
                    ownerPlayer == null ? "-" : ownerPlayer.getGameProfile().name(),
                    requestId, toolKey, level.dimension().identifier().toString(), blocksDone,
                    code, (System.nanoTime() - startNanos) / 1_000_000L, cancelRequested);
            OpPipeline.reject(reply, requestId, code);
        }
    }

    /**
     * Makes the section's chunk column available for its writes (#69,
     * §21.13). A FULL column applies directly; a cold column gets this
     * job's share of a load-ticket pin that drives the distance manager's
     * async load pipeline, and the job parks — resuming from the same
     * cursor when the column reaches FULL, never blocking the tick on a
     * synchronous load (Spike B finding #6: up to ~1 s per column on a
     * cold world). Pins are shared between jobs by reference counting
     * ({@link #COLUMN_TICK_REFS}), so a job finishing next to another job
     * parked on the same column cannot steal its pin. A column that still
     * cannot load within {@link #CHUNK_PARK_TIMEOUT_NANOS} fails the job
     * with the typed {@link ErrorCode#E_UNLOADED} (§22.6, the only
     * post-acceptance failure channel). The timeout is evaluated each
     * time the scheduler reaches this job — under the shared-budget
     * priority order (§21.10), a job starved by earlier jobs simply
     * reports its failure later; its pin keeps the column ready either
     * way.
     *
     * @return true when the column is FULL and the section may apply; false
     *         when the job parked on this column this tick
     */
    private boolean ensureChunkLoaded(SectionDelta unit) {
        int chunkX = unit.sectionX();
        int chunkZ = unit.sectionZ();
        ServerChunkCache cache = (ServerChunkCache) level.getChunkSource();
        if (cache.getChunkNow(chunkX, chunkZ) != null) {
            parkedSinceNanos = 0L;
            parkedColumnKey = NO_PARK_KEY;
            return true; // already FULL
        }
        long key = packChunkKey(chunkX, chunkZ);
        if (key == parkedColumnKey) {
            // Same park episode: this job's share is already held — only
            // the timeout clock needs checking. Primitive compare only:
            // a parked tick allocates nothing (AGENTS.md L74).
            if (System.nanoTime() - parkedSinceNanos > CHUNK_PARK_TIMEOUT_NANOS) {
                throw new DeltaException(ErrorCode.E_UNLOADED,
                        "chunk (" + chunkX + ", " + chunkZ + ") could not be loaded");
            }
            return false;
        }
        // New park episode: start the clock, then take this job's share of
        // the pin. The ticket itself is added only when this share is the
        // first one ({@link #addColumnRef}).
        parkedColumnKey = key;
        parkedSinceNanos = System.nanoTime();
        if (ticketedColumns.add(key) && addColumnRef(key)) {
            cache.addTicketWithRadius(LoadTicketHolder.INSTANCE, unpackColumn(key), 0);
        }
        return false; // still loading; the park consumes no budget
    }

    /**
     * Drops every pin share this job holds (#69). Shares live for the
     * job's duration — released from {@link #advance}'s finally block, so
     * completion and failure alike free them; the ticket itself is removed
     * only when the last share leaves ({@link #removeColumnRef}), so a job
     * finishing beside another job parked on the same column cannot
     * steal its pin. Shares are NOT dropped in {@link #dropAtServerStop}:
     * the tickets live in the level's TicketStorage (no FLAG_PERSIST →
     * never persisted), die with the world, and calling into a stopping
     * level's distance manager would only risk a shutdown race — the
     * shared counts reset with the world in {@link
     * OpScheduler#onServerStopped} instead.
     */
    private void releaseTickets() {
        if (ticketedColumns.isEmpty()) {
            return;
        }
        ServerChunkCache cache = (ServerChunkCache) level.getChunkSource();
        for (Long key : ticketedColumns) {
            if (removeColumnRef(key)) {
                // Last share of this column: the pin goes with it.
                cache.removeTicketWithRadius(LoadTicketHolder.INSTANCE, unpackColumn(key), 0);
            }
        }
        ticketedColumns.clear();
        parkedColumnKey = NO_PARK_KEY;
    }

    /**
     * Packs chunk coordinates into one primitive key (#69): the per-tick
     * park check compares keys without allocating a {@link ChunkPos} or
     * boxing (AGENTS.md L74). Bijective over int pairs; unpacking happens
     * on episode transitions only.
     */
    private static long packChunkKey(int chunkX, int chunkZ) {
        return ((long) chunkZ << 32) | (chunkX & 0xFFFFFFFFL);
    }

    /** Unpacks a packed column key (#69) — ticket add/remove transitions only. */
    private static ChunkPos unpackColumn(long key) {
        return new ChunkPos((int) key, (int) (key >>> 32));
    }

    /**
     * Shared column-ticket pins (#69 review): tickets are keyed by
     * (type, column), so two jobs parked on the same column share one pin
     * — the first to finish must not remove it while the other still
     * needs it. Each job's {@link #ticketedColumns} holds its own share;
     * this map counts the shares, the ticket is added with the first and
     * removed with the last. Server-thread only (§AGENTS.md) — plain
     * HashMap, no locks. Keys are packed chunk keys, like the job sets.
     */
    private static final HashMap<Long, Integer> COLUMN_TICK_REFS = new HashMap<>();

    /** Takes this job's share of a column (#69); true when the pin must be added. */
    static boolean addColumnRef(long key) {
        return COLUMN_TICK_REFS.merge(key, 1, Integer::sum) == 1;
    }

    /** Drops this job's share (#69); true when the last share left and the pin must go. */
    static boolean removeColumnRef(long key) {
        int refs = COLUMN_TICK_REFS.get(key) - 1;
        if (refs <= 0) {
            COLUMN_TICK_REFS.remove(key);
            return true;
        }
        COLUMN_TICK_REFS.put(key, refs);
        return false;
    }

    /**
     * Drops every shared pin count — server stop (#69 review): tickets die
     * with the world, and stale counts would suppress ticket adds in the
     * next world opened in-process (§8.2). Called from {@link
     * OpScheduler#onServerStopped}.
     */
    static void clearColumnTicketRefs() {
        COLUMN_TICK_REFS.clear();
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
            int descriptorIndex = localToDescriptor[local];
            BlockState target = states[descriptorIndex];
            BlockPos pos = new BlockPos(baseX + (i & 15), baseY + ((i >> 8) & 15),
                    baseZ + ((i >> 4) & 15));
            // #126 placement-mode dispatch (§33.8): RAW writes the
            // resolved target exactly with flags 0 (byte-identical to
            // pre-#126); SMART asks the block's hook for its context
            // state; STRICT_EVENTS places raw with per-block neighbor
            // events (markAndNotifyBlock: flags & 1 → updateNeighborsAt →
            // NeighborNotifyEvent) so protection mods and redstone see
            // every write. Undo jobs carry no modes — always raw.
            PlacementMode mode = modes == null ? PlacementMode.RAW : modes[descriptorIndex];
            BlockState write = target;
            int flags = 0;
            if (mode == PlacementMode.SMART) {
                write = smartPlacer.place(pos, target, descriptors[descriptorIndex]);
                if (write == null) {
                    // §33.7 isolation: the hook declined or threw — skip
                    // the cell entirely (no write, no inverse entry, no
                    // count); the placer logged once per id.
                    continue;
                }
            } else if (mode == PlacementMode.STRICT_EVENTS) {
                flags = Block.UPDATE_NEIGHBORS;
            }
            BlockState before = level.getBlockState(pos);
            if (before == write) {
                // Already the target state (canonical instances compare by
                // identity, as vanilla does): nothing to write or notify.
                // No-op writes stay out of the inverse too (AGENTS.md).
                continue;
            }
            BlockDescriptor oldDescriptor = null;
            BlockDescriptor targetDescriptor = null;
            CompoundTag blob = null;
            if (capture != null) {
                // Snapshots BEFORE the write — §4.5 ordering (capture →
                // write → restore → record): the setBlock path removes the
                // old block entity (§8.1 blobs). Smart cells capture and
                // record the WRITTEN state, not the descriptor target —
                // the inverse must restore what actually landed (§8.1).
                oldDescriptor = descriptorOfCached(before);
                targetDescriptor = descriptorOfCached(write);
                blob = snapshotBlockEntity(pos);
            }
            level.setBlock(pos, write, flags);
            blocksDone++;
            if (restoreBlobs != null) {
                // Undo (#61, §8.1 blobs): the position's captured contents
                // go back with it — the write path removed the stale entity.
                // A failed blob restore is reported, never fatal (§33.11):
                // the state write is committed and must still reach clients
                // through the per-tick fix-up (#61 review).
                if (!restoreBlob(level, pos, write, restoreBlobs.get(pos))) {
                    DeltaMod.LOGGER.error("Delta undo blob restore failed: requestId={} pos={}",
                            requestId, pos);
                }
            }
            if (forwardBlobs != null) {
                // Paste (#137, §4.5 ordering): the clipboard blob goes back
                // AFTER the state write — the setBlock path removed any
                // existing entity. Same lenient failure stance as undo
                // (§33.11: unresolvable type logs, the state write stands).
                // Positions skipped by the no-op check above keep their
                // contents — the same cheap-fingerprint limit as undo, CL-2.
                if (!restoreBlob(level, pos, write, forwardBlobs.get(pos))) {
                    DeltaMod.LOGGER.error("Delta paste blob restore failed: requestId={} pos={}",
                            requestId, pos);
                }
            }
            if (capture != null) {
                // Commit AFTER the write succeeded: a failed setBlock must
                // not poison the partial inverse.
                capture.recordChange(i, pos, oldDescriptor, targetDescriptor, blob);
            }
            changed.add(new ChangedBlock(pos, before, write));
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
     * saw, contents included (§12 M3 exit). Returns false when the blob
     * is present but cannot be restored — an unresolvable entity type
     * (§33.11: a mod removed between capture and restore) leaves the
     * position at the restored block state, and the caller reports the
     * failure. The blob is copied — loading can consume tag material,
     * and the stored capture stays read-only by contract. Public static
     * so the E2E harness can probe the unresolvable-type path directly
     * (#124). The per-tick §4.3 fix-up pass carries the client view of
     * both the state and the entity.
     */
    public static boolean restoreBlob(Level level, BlockPos pos, BlockState target,
            CompoundTag blob) {
        if (blob == null) {
            return true;
        }
        try {
            BlockEntity be = BlockEntity.loadStatic(pos, target, blob.copy(),
                    level.registryAccess());
            if (be == null) {
                return false;
            }
            level.setBlockEntity(be);
            return true;
        } catch (RuntimeException e) {
            DeltaMod.LOGGER.warn("Delta blob restore: entity type unresolvable at {}",
                    pos, e);
            return false;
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
     * is a §22.7 key, never raw text, with the count locale-formatted
     * (#115).
     */
    private void notifyEviction(int evicted) {
        DeltaMod.LOGGER.info("Delta history eviction: owner={} entriesEvicted={} requestId={}",
                owner, evicted, requestId);
        ServerPlayer player = ownerPlayer();
        sendToOwner(player, "delta.history.evicted", DeltaMessages.number(player, evicted));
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
        sendToOwner(ownerPlayer(), "delta.history.not_undoable");
    }

    /**
     * The owning player if still online — the lookup can legitimately be
     * null: the dev harness fabricates players that are not in the player
     * list, and a disconnect can race the notice.
     */
    private ServerPlayer ownerPlayer() {
        MinecraftServer server = level.getServer();
        if (server == null) {
            return null;
        }
        return server.getPlayerList().getPlayer(owner);
    }

    /**
     * Sends a §22.7-keyed system message to {@code player} (null-safe).
     * Numeric arguments must arrive pre-formatted (#115): vanilla renders
     * non-Component translatable arguments with {@code Object.toString()},
     * no locale grouping.
     */
    private void sendToOwner(ServerPlayer player, String key, Object... args) {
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
     * the capture belongs to the stopped world. The load tickets are NOT
     * removed here (#69): they live in the stopping level's TicketStorage
     * and die with the world.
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
                blocksDone, blocksTotal, currentPhase));
        lastReported = blocksDone;
        lastProgressNanos = now;
    }

    private void release() {
        if (owner != null) {
            JobTracker.INSTANCE.release(owner);
        }
    }

    /**
     * Holder for the job-scoped chunk-load ticket (#69, §21.13).
     * FLAG_LOADING drives the distance manager's async load pipeline — the
     * same listener a player approach uses — so the column loads without a
     * blocking synchronous call; FLAG_SIMULATION matches the proven FORCED
     * behaviour of applying a section. FLAG_PERSIST is deliberately
     * excluded: a job ticket must never outlive the job (a crash mid-job
     * would otherwise leave permanently force-loaded columns). The public
     * constructor is the supported seam for an unregistered type:
     * behaviour is derived from the flags, and no codec exists without
     * FLAG_PERSIST.
     *
     * <p>An initialization-on-demand holder, not an eager constant:
     * touching {@link TicketType} — its constants or its constructor —
     * runs its static initializer, which registers the built-in ticket
     * types against {@code BuiltInRegistries}. A unit test fabricating a
     * job without the Minecraft runtime (TickMetricsTest's queue seams)
     * must not pay for that bootstrap; the holder initializes on the
     * first park, on the server thread only (§AGENTS.md), where the
     * registries are live.
     */
    private static final class LoadTicketHolder {
        static final TicketType INSTANCE = new TicketType(TicketType.NO_TIMEOUT,
                TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION);
    }
}
