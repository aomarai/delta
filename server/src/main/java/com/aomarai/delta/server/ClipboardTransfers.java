package com.aomarai.delta.server;

import com.aomarai.delta.BlockStateResolver;
import com.aomarai.delta.DeltaConfig;
import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import com.aomarai.delta.core.Patch;
import com.aomarai.delta.core.SectionDelta;
import com.aomarai.delta.network.ClipboardUploadStatus;
import com.aomarai.delta.network.DeltaProtocol;
import com.aomarai.delta.network.S2CClipboardStatus;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.zip.CRC32;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * The chunked-upload state machine (#136, §20.6): begin/chunk/end over
 * bounded pre-allocated buffers, with every cap, sequence rule and checksum
 * enforced server-side (§hard rule 4 — the client is never trusted) and
 * every outcome reported as a typed {@link S2CClipboardStatus} (§22.6, §22.7
 * CL-10 — codes on the wire, keys client-side).
 *
 * <p>Protocol per §20.6 (:1765-1777):
 * <ol>
 * <li>begin: declared total, format tag and whole-artifact CRC-32.</li>
 * <li>slot check: per-player concurrent transfers
 *     ({@code limits.upload_slots_per_player}, one at a time by default),
 *     declared length against {@code limits.upload_artifact_bytes}, and the
 *     server-wide in-flight sum against
 *     {@code limits.upload_inflight_bytes_global} — all BEFORE allocation.</li>
 * <li>chunk: CONSECUTIVE sequence numbers only; any gap, duplicate,
 *     over-cap chunk, overrun or per-chunk CRC mismatch aborts the transfer
 *     with a typed rejection and frees the buffer.</li>
 * <li>end: received length and whole-artifact CRC-32, envelope decode
 *     ({@link ClipboardArtifact}, decompression-bomb guarded), format-tag
 *     agreement, data-version gate ({@link ClipboardStore#DATA_VERSION};
 *     a v1 artifact is accepted and upgraded — empty blobs, versions
 *     resolved from the loader), the v2 trailer's blob materialization
 *     under the §20.7 caps, the missing-mods descriptor sweep, then the
 *     §20.7 clipboard record into {@link ClipboardStore} under the actor.
 *     The step-4 cost estimate (cells not KEEP) rides the accept.</li>
 * <li>timeouts apply to every step: a transfer idle past
 *     {@code limits.upload_idle_timeout_ms} is swept from the server tick,
 *     freed, and rejected E_TIMEOUT. A disconnecting player frees without a
 *     reply (the client is gone); {@link PlayerEvent.PlayerLoggedOutEvent}
 *     is the prompt path, the sweep the backstop.</li>
 * <li>in-flight accounting is server-wide across all actors.</li>
 * </ol>
 *
 * <p>Logging discipline (§AGENTS.md L87): lifecycle lines only — begin,
 * store, abort and timeout; NEVER a per-chunk line. Status replies are
 * caller-supplied {@link Consumer}s so the manager stays MC-free and the
 * handler supplies the connection-bound send ({@code PacketDistributor},
 * the {@code OpRequestHandler.deferredReply} pattern — a stored reply must
 * stay valid across packets, which {@code context::reply} is not).
 *
 * <p>Server thread only (hard rule 3): the tick sweep, the event hooks and
 * the payload handlers all run on the main thread — single writer, no
 * locking. The internal {@link CRC32} is reused per instance on the same
 * single-writer assumption (L74: no per-chunk allocation).
 */
@EventBusSubscriber(modid = DeltaMod.MODID)
public final class ClipboardTransfers {

    /**
     * The production instance: config-read-at-use-time caps (#47 pattern),
     * the wall clock, the live store and the real registry sweep — the same
     * wiring shape as {@link ClipboardStore#INSTANCE}.
     */
    public static final ClipboardTransfers INSTANCE = new ClipboardTransfers(
            DeltaConfig.UPLOAD_CHUNK_BYTES::get,
            DeltaConfig.UPLOAD_ARTIFACT_BYTES::get,
            DeltaConfig.UPLOAD_DECOMPRESSED_BYTES::get,
            DeltaConfig.SCHEMATIC_MAX_BLOCK_ENTITIES::get,
            DeltaConfig.SCHEMATIC_MAX_BLOB_BYTES::get,
            DeltaConfig.UPLOAD_INFLIGHT_BYTES_GLOBAL::get,
            DeltaConfig.UPLOAD_SLOTS_PER_PLAYER::get,
            DeltaConfig.UPLOAD_IDLE_TIMEOUT_MS::get,
            System::currentTimeMillis,
            ClipboardStore.INSTANCE,
            BlockStateResolver::checkBlocksPresent);

    private final LongSupplier chunkCapBytes;
    private final LongSupplier artifactCapBytes;
    private final LongSupplier decompressedCapBytes;
    private final LongSupplier blockEntitiesCap;
    private final LongSupplier blobBytesCap;
    private final LongSupplier inflightCapBytes;
    private final LongSupplier slotsPerPlayer;
    private final LongSupplier idleTimeoutMs;
    private final LongSupplier clock;
    private final ClipboardStore store;
    private final Consumer<BlockDescriptor[]> descriptorChecker;
    private final CRC32 crc = new CRC32();

    private final HashMap<Long, Transfer> active = new HashMap<>();
    private long inFlightBytes;

    /**
     * Test seam: injected caps, clock, store and descriptor checker
     * (§21.9 determinism — the {@code ClipboardStore} seam shape).
     */
    ClipboardTransfers(LongSupplier chunkCapBytes, LongSupplier artifactCapBytes,
            LongSupplier decompressedCapBytes, LongSupplier blockEntitiesCap,
            LongSupplier blobBytesCap, LongSupplier inflightCapBytes,
            LongSupplier slotsPerPlayer, LongSupplier idleTimeoutMs, LongSupplier clock,
            ClipboardStore store,
            Consumer<BlockDescriptor[]> descriptorChecker) {
        this.chunkCapBytes = chunkCapBytes;
        this.artifactCapBytes = artifactCapBytes;
        this.decompressedCapBytes = decompressedCapBytes;
        this.blockEntitiesCap = blockEntitiesCap;
        this.blobBytesCap = blobBytesCap;
        this.inflightCapBytes = inflightCapBytes;
        this.slotsPerPlayer = slotsPerPlayer;
        this.idleTimeoutMs = idleTimeoutMs;
        this.clock = clock;
        this.store = store;
        this.descriptorChecker = descriptorChecker;
    }

    // --- protocol (§20.6) ---

    /**
     * Step 1-2: declares a transfer. The declared length is checked against
     * the artifact cap, the id against collisions, the actor against the
     * per-player slot count and the global in-flight sum — every check
     * BEFORE the buffer allocation. Permission is the handler's decision
     * (§19.5: the manager never touches MC APIs).
     */
    public void begin(String actor, Consumer<S2CClipboardStatus> reply, long transferId,
            long declaredBytes, int formatTag, long artifactChecksum) {
        long artifactCap = artifactCapBytes.getAsLong();
        if (declaredBytes <= 0L || declaredBytes > artifactCap) {
            reject(reply, transferId, ErrorCode.E_TOO_LARGE,
                    "declared " + declaredBytes + " bytes outside (0, " + artifactCap + "]");
            return;
        }
        if (!ClipboardArtifact.isKnownFormat(formatTag)) {
            reject(reply, transferId, ErrorCode.E_MALFORMED,
                    "unknown artifact format tag " + formatTag);
            return;
        }
        if (active.containsKey(transferId)) {
            reject(reply, transferId, ErrorCode.E_MALFORMED, "transfer id already active");
            return;
        }
        int actorTransfers = 0;
        for (Transfer transfer : active.values()) {
            if (transfer.actor.equals(actor)) {
                actorTransfers++;
            }
        }
        long slots = slotsPerPlayer.getAsLong();
        if (actorTransfers >= slots) {
            reject(reply, transferId, ErrorCode.E_BUSY,
                    "upload slot busy (" + slots + " per player)");
            return;
        }
        if (inFlightBytes + declaredBytes > inflightCapBytes.getAsLong()) {
            reject(reply, transferId, ErrorCode.E_TOO_LARGE,
                    "in-flight uploads would exceed the global cap");
            return;
        }
        int chunkCap = (int) chunkCapBytes.getAsLong();
        long chunkEstimate = (declaredBytes + chunkCap - 1L) / chunkCap;
        // Progress at most every 1/8 of the stream, never more often than
        // every chunk (§20.5 progress; L87 no per-chunk chatter).
        int progressEvery = (int) Math.max(1L, chunkEstimate / 8L);
        active.put(transferId, new Transfer(transferId, actor, declaredBytes, formatTag,
                artifactChecksum, reply, progressEvery, new byte[(int) declaredBytes],
                clock.getAsLong()));
        inFlightBytes += declaredBytes;
        reply.accept(status(transferId, ClipboardUploadStatus.ACCEPTED, 0L, 0L, null));
        DeltaMod.LOGGER.debug("Delta upload begin: actor={} id={} declared={}",
                actor, transferId, declaredBytes);
    }

    /**
     * Step 3: one chunk. Strictly consecutive sequence numbers; any rule
     * violation aborts the whole transfer (a gap cannot be healed without
     * retransmission machinery the protocol does not have).
     */
    public void chunk(String actor, Consumer<S2CClipboardStatus> reply, long transferId,
            int sequenceNumber, int checksum, byte[] data) {
        Transfer transfer = active.get(transferId);
        if (transfer == null || !transfer.actor.equals(actor)) {
            // Unknown id, or another actor's id: reject to the CALLER, never
            // touch the foreign transfer (§hard rule 4).
            reject(reply, transferId, ErrorCode.E_MALFORMED, "unknown or foreign transfer");
            return;
        }
        if (sequenceNumber != transfer.expectedSeq) {
            abort(transfer, reply, ErrorCode.E_MALFORMED,
                    "sequence " + sequenceNumber + " != expected " + transfer.expectedSeq);
            return;
        }
        int chunkCap = (int) chunkCapBytes.getAsLong();
        if (data.length > chunkCap) {
            abort(transfer, reply, ErrorCode.E_TOO_LARGE,
                    "chunk of " + data.length + " bytes exceeds cap " + chunkCap);
            return;
        }
        if (transfer.receivedBytes + data.length > transfer.declaredTotal) {
            abort(transfer, reply, ErrorCode.E_MALFORMED,
                    "stream overruns the declared total");
            return;
        }
        if (crc32(data) != (checksum & 0xFFFFFFFFL)) {
            abort(transfer, reply, ErrorCode.E_MALFORMED,
                    "chunk checksum mismatch at sequence " + sequenceNumber);
            return;
        }
        System.arraycopy(data, 0, transfer.buffer, (int) transfer.receivedBytes, data.length);
        transfer.receivedBytes += data.length;
        transfer.expectedSeq++;
        transfer.lastActivityMillis = clock.getAsLong();
        if (transfer.receivedBytes < transfer.declaredTotal
                && transfer.expectedSeq % transfer.progressEvery == 0) {
            reply.accept(status(transferId, ClipboardUploadStatus.PROGRESS,
                    transfer.receivedBytes, 0L, null));
        }
    }

    /**
     * Step 4-6: end of stream — whole-artifact verification, envelope
     * decode, version and descriptor gates, then the store put. The buffer
     * is freed on EVERY path (stored or rejected); nothing leaks on a
     * hostile envelope.
     */
    public void end(String actor, Consumer<S2CClipboardStatus> reply, long transferId) {
        Transfer transfer = active.get(transferId);
        if (transfer == null || !transfer.actor.equals(actor)) {
            reject(reply, transferId, ErrorCode.E_MALFORMED, "unknown or foreign transfer");
            return;
        }
        if (transfer.receivedBytes != transfer.declaredTotal) {
            abort(transfer, reply, ErrorCode.E_MALFORMED,
                    "received " + transfer.receivedBytes + " of declared " + transfer.declaredTotal);
            return;
        }
        if (crc32(transfer.buffer) != (transfer.checksum & 0xFFFFFFFFL)) {
            abort(transfer, reply, ErrorCode.E_MALFORMED, "artifact checksum mismatch");
            return;
        }
        ClipboardArtifact.Decoded decoded;
        try {
            // buffer.length == receivedBytes: the length check above passed.
            // The §20.7 v2-trailer caps (#137) ride the same decode call.
            decoded = ClipboardArtifact.decode(transfer.buffer,
                    decompressedCapBytes.getAsLong(),
                    (int) Math.min(blockEntitiesCap.getAsLong(), (long) Integer.MAX_VALUE),
                    blobBytesCap.getAsLong());
        } catch (DeltaException e) {
            abort(transfer, reply, e.code(), "artifact decode: " + e.getMessage());
            return;
        }
        if (decoded.formatTag() != transfer.formatTag) {
            abort(transfer, reply, ErrorCode.E_MALFORMED,
                    "envelope format tag " + decoded.formatTag()
                            + " disagrees with the begin's " + transfer.formatTag);
            return;
        }
        if (decoded.dataVersion() > ClipboardStore.DATA_VERSION) {
            abort(transfer, reply, ErrorCode.E_VERSION,
                    "artifact data version " + decoded.dataVersion() + " > "
                            + ClipboardStore.DATA_VERSION);
            return;
        }
        Patch patch = decoded.patch();
        try {
            descriptorChecker.accept(patch.descriptorTable());
        } catch (DeltaException e) {
            abort(transfer, reply, e.code(), "descriptor check: " + e.getMessage());
            return;
        }
        List<String> referencedMods = ClipboardArtifact.referencedModsOf(patch.descriptorTable());
        // §20.7 versions (#137): the v2 trailer carries them; a v1
        // artifact (the upgrade path) resolves them from the loader now.
        List<String> versions = decoded.referencedModVersions().isEmpty()
                ? ClipboardMetadata.resolveVersions(referencedMods)
                : decoded.referencedModVersions();
        long costBlocks = 0L;
        for (SectionDelta section : patch.sections()) {
            costBlocks += section.countChanged();
        }
        // §4.5 blobs: the decode bounds their bytes; parsing a corrupt
        // blob aborts typed (E_MALFORMED), never partially (§21.12
        // contents-are-captured).
        Map<BlockPos, CompoundTag> blobs;
        try {
            blobs = ClipboardMetadata.materialize(decoded.blockEntities(),
                    decoded.originX(), decoded.originY(), decoded.originZ());
        } catch (DeltaException e) {
            abort(transfer, reply, e.code(), "block-entity blobs: " + e.getMessage());
            return;
        }
        ClipboardStore.Clipboard clipboard = new ClipboardStore.Clipboard(patch,
                decoded.originX(), decoded.originY(), decoded.originZ(), decoded.dimension(),
                clock.getAsLong(), transfer.actor, ClipboardStore.DATA_VERSION, referencedMods,
                versions, blobs);
        int outcome = store.put(transfer.actor, clipboard);
        if (outcome == ClipboardStore.STORED) {
            free(transfer);
            reply.accept(status(transferId, ClipboardUploadStatus.ACCEPTED,
                    transfer.declaredTotal, costBlocks, null));
            DeltaMod.LOGGER.debug("Delta upload stored: actor={} id={} cells={} bytes={}",
                    transfer.actor, transferId, costBlocks, transfer.declaredTotal);
        } else {
            abort(transfer, reply, ErrorCode.E_TOO_LARGE,
                    outcome == ClipboardStore.NOT_RECORDED_OVER_CAP
                            ? "store refused: per-player clipboard cap"
                            : "store refused: global clipboard cap");
        }
    }

    // --- lifecycle hooks (§20.6 steps 5-6) ---

    /**
     * Frees every transfer of a disconnecting actor WITHOUT a reply — the
     * client is gone. The idle sweep is the backstop for a stalled but
     * connected client.
     */
    public void onPlayerDisconnected(String actor) {
        Iterator<Map.Entry<Long, Transfer>> iterator = active.entrySet().iterator();
        int freed = 0;
        while (iterator.hasNext()) {
            Transfer transfer = iterator.next().getValue();
            if (transfer.actor.equals(actor)) {
                iterator.remove();
                inFlightBytes -= transfer.declaredTotal;
                freed++;
            }
        }
        if (freed > 0) {
            DeltaMod.LOGGER.debug("Delta upload freed {} transfer(s) of disconnected actor {}",
                    freed, actor);
        }
    }

    /**
     * Idle sweep from the server tick: O(active), allocation-free. An idle
     * transfer is freed and rejected E_TIMEOUT through its stored reply
     * (valid while the connection lives — the handler's send is
     * connection-bound, never packet-bound).
     */
    public void sweepTimeouts() {
        long now = clock.getAsLong();
        long timeout = idleTimeoutMs.getAsLong();
        Iterator<Map.Entry<Long, Transfer>> iterator = active.entrySet().iterator();
        while (iterator.hasNext()) {
            Transfer transfer = iterator.next().getValue();
            if (now - transfer.lastActivityMillis > timeout) {
                iterator.remove();
                inFlightBytes -= transfer.declaredTotal;
                reject(transfer.reply, transfer.id, ErrorCode.E_TIMEOUT,
                        "idle beyond " + timeout + " ms");
            }
        }
    }

    /** Frees everything without replies (server stop — world-lifetime scope). */
    public void clear() {
        if (!active.isEmpty()) {
            DeltaMod.LOGGER.debug("Delta upload cleared {} transfer(s) at server stop",
                    active.size());
        }
        active.clear();
        inFlightBytes = 0L;
    }

    // --- seams (package-private: tests live in this package) ---

    int activeCount() {
        return active.size();
    }

    long inFlightBytes() {
        return inFlightBytes;
    }

    // --- internals ---

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post event) {
        INSTANCE.sweepTimeouts();
    }

    @SubscribeEvent
    public static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        INSTANCE.onPlayerDisconnected(event.getEntity().getUUID().toString());
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        INSTANCE.clear();
    }

    private void abort(Transfer transfer, Consumer<S2CClipboardStatus> reply,
            ErrorCode code, String reason) {
        free(transfer);
        reject(reply, transfer.id, code, reason);
    }

    private void free(Transfer transfer) {
        active.remove(transfer.id);
        inFlightBytes -= transfer.declaredTotal;
    }

    private static void reject(Consumer<S2CClipboardStatus> reply, long transferId,
            ErrorCode code, String reason) {
        reply.accept(status(transferId, ClipboardUploadStatus.REJECTED, 0L, 0L, code));
        DeltaMod.LOGGER.debug("Delta upload rejected id={} code={} reason={}",
                transferId, code, reason);
    }

    private long crc32(byte[] data) {
        crc.reset();
        crc.update(data);
        return crc.getValue();
    }

    private static S2CClipboardStatus status(long transferId, ClipboardUploadStatus state,
            long receivedBytes, long costBlocks, ErrorCode errorCode) {
        return new S2CClipboardStatus(DeltaProtocol.PROTOCOL_VERSION, transferId, state,
                receivedBytes, costBlocks, errorCode);
    }

    /**
     * One live upload. The buffer is pre-allocated at begin (bounded by the
     * artifact cap, checked BEFORE allocation) and freed on every end path.
     * Mutable, single-threaded (hard rule 3) — not a record.
     */
    private static final class Transfer {
        final long id;
        final String actor;
        final long declaredTotal;
        final int formatTag;
        final long checksum;
        final Consumer<S2CClipboardStatus> reply;
        final int progressEvery;
        final byte[] buffer;
        int expectedSeq;
        long receivedBytes;
        long lastActivityMillis;

        Transfer(long id, String actor, long declaredTotal, int formatTag, long checksum,
                Consumer<S2CClipboardStatus> reply, int progressEvery, byte[] buffer,
                long lastActivityMillis) {
            this.id = id;
            this.actor = actor;
            this.declaredTotal = declaredTotal;
            this.formatTag = formatTag;
            this.checksum = checksum;
            this.reply = reply;
            this.progressEvery = progressEvery;
            this.buffer = buffer;
            this.lastActivityMillis = lastActivityMillis;
        }
    }
}
