package com.aomarai.delta.server;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import com.aomarai.delta.core.Patch;
import com.aomarai.delta.core.SectionDelta;
import com.aomarai.delta.network.ClipboardUploadStatus;
import com.aomarai.delta.network.S2CClipboardStatus;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.zip.CRC32;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import org.junit.jupiter.api.Test;

/**
 * Upload state machine contract (#136, §20.6): every cap, sequence rule,
 * checksum gate, version gate and descriptor check rejects with the typed
 * code and frees the buffer; the happy path stores the §20.7 clipboard
 * under the actor; the idle sweep and the disconnect hook release memory.
 * Every dependency is the seam (§21.9): injected caps, a fake clock, an
 * injected store and a injected descriptor checker — DeltaConfig is never
 * read (the ClipboardStoreTest pattern).
 */
class ClipboardTransfersTest {

    private static final String ACTOR = "alice-uuid";
    private static final String OTHER = "bob-uuid";
    private static final int CHUNK_CAP = 64;
    private static final long ARTIFACT_CAP = 64L * 1024;
    private static final long DECOMP_CAP = 1L * 1024 * 1024;
    private static final long BLOCK_ENTITIES_CAP = 4096L;
    private static final long BLOB_BYTES_CAP = 1L * 1024 * 1024;
    private static final long INFLIGHT_CAP = 1L * 1024 * 1024;
    private static final long TIMEOUT_MS = 1000L;
    private static final BlockDescriptor DIRT = BlockDescriptor.of("minecraft:dirt");
    private static final BlockDescriptor STONE = BlockDescriptor.of("minecraft:stone");
    private static final BlockDescriptor WIDGET = BlockDescriptor.of("examplemod:widget");

    private static final class FakeClock implements LongSupplier {
        long now = 0L;

        @Override
        public long getAsLong() {
            return now;
        }
    }

    /** The seam harness: injected caps, fake clock, capturing replies. */
    private static final class Harness {
        final FakeClock clock = new FakeClock();
        final List<S2CClipboardStatus> replies = new ArrayList<>();
        final Consumer<S2CClipboardStatus> reply = replies::add;
        final ClipboardStore store;
        final ClipboardTransfers transfers;

        Harness(int slots, long perPlayerCap, long globalCap, long inflightCap,
                Consumer<BlockDescriptor[]> checker) {
            store = new ClipboardStore(() -> perPlayerCap, () -> globalCap);
            transfers = new ClipboardTransfers(() -> CHUNK_CAP, () -> ARTIFACT_CAP,
                    () -> DECOMP_CAP, () -> BLOCK_ENTITIES_CAP, () -> BLOB_BYTES_CAP,
                    () -> inflightCap, () -> slots, () -> TIMEOUT_MS,
                    clock, store, checker);
        }

        Harness() {
            this(1, Long.MAX_VALUE, Long.MAX_VALUE, INFLIGHT_CAP, table -> {});
        }
    }

    // --- fixtures ---

    /** Deterministic incompressible-ish patch: random refs, 4096 cells. */
    private static Patch randomPatch(int sections) {
        Random random = new Random(42L);
        List<SectionDelta> deltas = new ArrayList<>();
        for (int s = 0; s < sections; s++) {
            int[] refs = new int[SectionDelta.SECTION_VOLUME];
            for (int i = 0; i < refs.length; i++) {
                int pick = random.nextInt(4);
                refs[i] = pick == 0 ? 0 : pick == 1 ? 1 : pick == 2 ? 2 : -1;
            }
            deltas.add(SectionDelta.fromDescriptorRefs(s * 16, -4, 0, refs));
        }
        return Patch.of(new BlockDescriptor[] {DIRT, STONE, WIDGET}, deltas);
    }

    private static byte[] envelopeOf(Patch patch) {
        return ClipboardArtifact.encode(ClipboardArtifact.FORMAT_INTERNAL,
                ClipboardStore.DATA_VERSION, 1, 2, 3, "minecraft:overworld", patch);
    }

    private static long crcOf(byte[] data) {
        CRC32 crc = new CRC32();
        crc.update(data);
        return crc.getValue();
    }

    private static List<byte[]> chunksOf(byte[] envelope) {
        List<byte[]> chunks = new ArrayList<>();
        for (int offset = 0; offset < envelope.length; offset += CHUNK_CAP) {
            int end = Math.min(offset + CHUNK_CAP, envelope.length);
            chunks.add(Arrays.copyOfRange(envelope, offset, end));
        }
        return chunks;
    }

    private static void begin(Harness h, long tid, byte[] envelope) {
        h.transfers.begin(ACTOR, h.reply, tid, envelope.length,
                ClipboardArtifact.FORMAT_INTERNAL, crcOf(envelope));
    }

    private static void streamAll(Harness h, long tid, byte[] envelope) {
        List<byte[]> chunks = chunksOf(envelope);
        for (int i = 0; i < chunks.size(); i++) {
            h.transfers.chunk(ACTOR, h.reply, tid, i, (int) crcOf(chunks.get(i)),
                    chunks.get(i));
        }
    }

    // --- happy path ---

    @Test
    void happyPathStoresTheClipboard() {
        Harness h = new Harness();
        Patch patch = randomPatch(2);
        byte[] envelope = envelopeOf(patch);
        assertTrue(envelope.length <= ARTIFACT_CAP,
                "fixture must fit the artifact cap, got " + envelope.length);
        long tid = 1L;

        begin(h, tid, envelope);
        assertEquals(ClipboardUploadStatus.ACCEPTED, h.replies.get(0).status());
        assertNull(h.replies.get(0).errorCode());
        assertEquals(0L, h.replies.get(0).receivedBytes());

        streamAll(h, tid, envelope);
        for (S2CClipboardStatus reply : h.replies) {
            assertTrue(reply.status() == ClipboardUploadStatus.PROGRESS
                    || reply.status() == ClipboardUploadStatus.ACCEPTED,
                    "no rejection on the happy path: " + reply.status());
            assertNull(reply.errorCode());
        }
        // end replies last: ACCEPTED carrying the §20.6 step-4 cost estimate.
        h.transfers.end(ACTOR, h.reply, tid);
        S2CClipboardStatus stored = h.replies.get(h.replies.size() - 1);
        assertEquals(ClipboardUploadStatus.ACCEPTED, stored.status());
        assertEquals(envelope.length, stored.receivedBytes());
        long expectedCells = patch.sections().get(0).countChanged()
                + patch.sections().get(1).countChanged();
        assertEquals(expectedCells, stored.costBlocks());
        assertEquals(0, h.transfers.activeCount());
        assertEquals(0L, h.transfers.inFlightBytes());

        ClipboardStore.Clipboard clipboard = h.store.get(ACTOR).orElseThrow();
        assertArrayEquals(patch.serialize(), clipboard.patch().serialize());
        assertEquals(1, clipboard.originX());
        assertEquals(2, clipboard.originY());
        assertEquals(3, clipboard.originZ());
        assertEquals("minecraft:overworld", clipboard.dimension());
        assertEquals(ACTOR, clipboard.author());
        assertEquals(ClipboardStore.DATA_VERSION, clipboard.dataVersion());
        assertEquals(List.of("examplemod"), clipboard.referencedMods());
    }

    @Test
    void progressIsThrottledAndNeverPerChunk() {
        Harness h = new Harness();
        // An opaque 4096-byte stream: 64 full chunks, so progressEvery =
        // 64/8 = 8. The stream is never ended (no envelope decode), which
        // keeps the fixture deterministic — gzip sizes are not.
        byte[] stream = new byte[4096];
        new Random(7L).nextBytes(stream);
        int chunkCount = 4096 / CHUNK_CAP;
        int progressEvery = chunkCount / 8;

        long tid = 2L;
        h.transfers.begin(ACTOR, h.reply, tid, stream.length,
                ClipboardArtifact.FORMAT_INTERNAL, crcOf(stream));
        for (int i = 0; i < chunkCount; i++) {
            byte[] chunk = Arrays.copyOfRange(stream, i * CHUNK_CAP, (i + 1) * CHUNK_CAP);
            h.transfers.chunk(ACTOR, h.reply, tid, i, (int) crcOf(chunk), chunk);
        }
        // Progress fires only on progressEvery boundaries before the end.
        long expectedProgress = 0;
        for (int i = 1; i < chunkCount; i++) {
            if (i % progressEvery == 0) {
                expectedProgress++;
            }
        }
        long progressCount = h.replies.stream()
                .filter(r -> r.status() == ClipboardUploadStatus.PROGRESS).count();
        assertEquals(expectedProgress, progressCount);
        assertTrue(progressCount < chunkCount - 1, "throttled, not per-chunk");
        // The boundary reply reports the bytes received at that point.
        S2CClipboardStatus boundary = h.replies.get(1);
        assertEquals((long) progressEvery * CHUNK_CAP, boundary.receivedBytes());
    }

    // --- slot and id rules ---

    @Test
    void secondConcurrentBeginIsBusy() {
        Harness h = new Harness();
        byte[] envelope = envelopeOf(randomPatch(1));
        begin(h, 1L, envelope);
        h.transfers.begin(ACTOR, h.reply, 2L, envelope.length,
                ClipboardArtifact.FORMAT_INTERNAL, 0L);
        assertEquals(ErrorCode.E_BUSY, h.replies.get(1).errorCode());
        assertEquals(ClipboardUploadStatus.REJECTED, h.replies.get(1).status());
        // Another actor is unaffected (§20.6 step 2: per-player slots).
        h.transfers.begin(OTHER, h.reply, 2L, envelope.length,
                ClipboardArtifact.FORMAT_INTERNAL, 0L);
        assertEquals(ClipboardUploadStatus.ACCEPTED, h.replies.get(2).status());
    }

    @Test
    void idCollisionIsMalformedNotBusy() {
        Harness h = new Harness();
        byte[] envelope = envelopeOf(randomPatch(1));
        begin(h, 5L, envelope);
        h.transfers.begin(ACTOR, h.reply, 5L, envelope.length,
                ClipboardArtifact.FORMAT_INTERNAL, 0L);
        assertEquals(ErrorCode.E_MALFORMED, h.replies.get(1).errorCode());
        assertEquals(1, h.transfers.activeCount());
    }

    @Test
    void inflightCapRejectsTheOverflow() {
        // Cap equals exactly one artifact: the first begin fits, a second
        // concurrent one overflows the global in-flight sum (§20.6 step 6).
        byte[] envelope = envelopeOf(randomPatch(1));
        Harness h = new Harness(2, Long.MAX_VALUE, Long.MAX_VALUE, envelope.length,
                table -> {});
        begin(h, 1L, envelope);
        assertEquals(ClipboardUploadStatus.ACCEPTED, h.replies.get(0).status());
        h.transfers.begin(OTHER, h.reply, 2L, envelope.length,
                ClipboardArtifact.FORMAT_INTERNAL, crcOf(envelope));
        assertEquals(ErrorCode.E_TOO_LARGE, h.replies.get(1).errorCode());
        assertEquals(1, h.transfers.activeCount());
        assertEquals(envelope.length, h.transfers.inFlightBytes());
    }

    // --- sequence and checksum rules ---

    @Test
    void sequenceSkipAbortsAndFrees() {
        Harness h = new Harness();
        byte[] envelope = envelopeOf(randomPatch(1));
        long tid = 3L;
        begin(h, tid, envelope);
        List<byte[]> chunks = chunksOf(envelope);
        h.transfers.chunk(ACTOR, h.reply, tid, 0, (int) crcOf(chunks.get(0)), chunks.get(0));
        h.transfers.chunk(ACTOR, h.reply, tid, 2, (int) crcOf(chunks.get(1)), chunks.get(1));
        S2CClipboardStatus rejected = h.replies.get(h.replies.size() - 1);
        assertEquals(ClipboardUploadStatus.REJECTED, rejected.status());
        assertEquals(ErrorCode.E_MALFORMED, rejected.errorCode());
        assertEquals(0, h.transfers.activeCount());
        assertEquals(0L, h.transfers.inFlightBytes());
        // The dead transfer stays dead.
        h.transfers.chunk(ACTOR, h.reply, tid, 1, 0, chunks.get(0));
        assertEquals(ErrorCode.E_MALFORMED, h.replies.get(h.replies.size() - 1).errorCode());
    }

    @Test
    void duplicateSequenceAborts() {
        Harness h = new Harness();
        byte[] envelope = envelopeOf(randomPatch(1));
        long tid = 4L;
        begin(h, tid, envelope);
        List<byte[]> chunks = chunksOf(envelope);
        h.transfers.chunk(ACTOR, h.reply, tid, 0, (int) crcOf(chunks.get(0)), chunks.get(0));
        h.transfers.chunk(ACTOR, h.reply, tid, 0, (int) crcOf(chunks.get(0)), chunks.get(0));
        assertEquals(ErrorCode.E_MALFORMED, h.replies.get(h.replies.size() - 1).errorCode());
        assertEquals(0, h.transfers.activeCount());
    }

    @Test
    void foreignActorCannotTouchATransfer() {
        Harness h = new Harness();
        byte[] envelope = envelopeOf(randomPatch(1));
        long tid = 5L;
        begin(h, tid, envelope);
        h.transfers.chunk(OTHER, h.reply, tid, 0, 0, new byte[CHUNK_CAP]);
        assertEquals(ErrorCode.E_MALFORMED, h.replies.get(h.replies.size() - 1).errorCode());
        // Alice's transfer is untouched.
        assertEquals(1, h.transfers.activeCount());
        streamAll(h, tid, envelope);
        h.transfers.end(ACTOR, h.reply, tid);
        assertEquals(ClipboardUploadStatus.ACCEPTED, h.replies.get(h.replies.size() - 1).status());
    }

    @Test
    void overCapChunkAborts() {
        Harness h = new Harness();
        byte[] envelope = envelopeOf(randomPatch(1));
        long tid = 6L;
        begin(h, tid, envelope);
        byte[] oversized = new byte[CHUNK_CAP + 1];
        h.transfers.chunk(ACTOR, h.reply, tid, 0, (int) crcOf(oversized), oversized);
        assertEquals(ErrorCode.E_TOO_LARGE, h.replies.get(h.replies.size() - 1).errorCode());
        assertEquals(0, h.transfers.activeCount());
    }

    @Test
    void streamOverrunAborts() {
        Harness h = new Harness();
        byte[] envelope = envelopeOf(randomPatch(1));
        long tid = 7L;
        begin(h, tid, envelope);
        List<byte[]> chunks = chunksOf(envelope);
        // Stream every chunk, then one more: the sequence number matches
        // (expectedSeq advanced), so the overrun check must fire.
        for (int i = 0; i < chunks.size(); i++) {
            h.transfers.chunk(ACTOR, h.reply, tid, i, (int) crcOf(chunks.get(i)),
                    chunks.get(i));
        }
        byte[] extra = new byte[] {1};
        h.transfers.chunk(ACTOR, h.reply, tid, chunks.size(), (int) crcOf(extra), extra);
        assertEquals(ErrorCode.E_MALFORMED, h.replies.get(h.replies.size() - 1).errorCode());
        assertEquals(0, h.transfers.activeCount());
    }

    @Test
    void chunkChecksumMismatchAborts() {
        Harness h = new Harness();
        byte[] envelope = envelopeOf(randomPatch(1));
        long tid = 8L;
        begin(h, tid, envelope);
        List<byte[]> chunks = chunksOf(envelope);
        byte[] corrupt = chunks.get(0).clone();
        corrupt[0] ^= 0x7F;
        h.transfers.chunk(ACTOR, h.reply, tid, 0, (int) crcOf(chunks.get(0)), corrupt);
        assertEquals(ErrorCode.E_MALFORMED, h.replies.get(h.replies.size() - 1).errorCode());
        assertEquals(0, h.transfers.activeCount());
    }

    @Test
    void wholeArtifactChecksumMismatchAborts() {
        Harness h = new Harness();
        byte[] envelope = envelopeOf(randomPatch(1));
        long tid = 9L;
        h.transfers.begin(ACTOR, h.reply, tid, envelope.length,
                ClipboardArtifact.FORMAT_INTERNAL, crcOf(envelope) ^ 0xFFFFFFFFL);
        streamAll(h, tid, envelope);
        h.transfers.end(ACTOR, h.reply, tid);
        assertEquals(ErrorCode.E_MALFORMED, h.replies.get(h.replies.size() - 1).errorCode());
        assertEquals(0, h.transfers.activeCount());
    }

    @Test
    void truncatedStreamAbortsAtEnd() {
        Harness h = new Harness();
        byte[] envelope = envelopeOf(randomPatch(1));
        long tid = 10L;
        begin(h, tid, envelope);
        List<byte[]> chunks = chunksOf(envelope);
        for (int i = 0; i < chunks.size() / 2; i++) {
            h.transfers.chunk(ACTOR, h.reply, tid, i, (int) crcOf(chunks.get(i)),
                    chunks.get(i));
        }
        h.transfers.end(ACTOR, h.reply, tid);
        assertEquals(ErrorCode.E_MALFORMED, h.replies.get(h.replies.size() - 1).errorCode());
        assertEquals(0, h.transfers.activeCount());
        assertEquals(0L, h.transfers.inFlightBytes());
    }

    // --- begin gates ---

    @Test
    void declaredSizeGates() {
        Harness h = new Harness();
        byte[] envelope = envelopeOf(randomPatch(1));
        h.transfers.begin(ACTOR, h.reply, 1L, ARTIFACT_CAP + 1,
                ClipboardArtifact.FORMAT_INTERNAL, 0L);
        assertEquals(ErrorCode.E_TOO_LARGE, h.replies.get(0).errorCode());
        h.transfers.begin(ACTOR, h.reply, 2L, 0L,
                ClipboardArtifact.FORMAT_INTERNAL, 0L);
        assertEquals(ErrorCode.E_TOO_LARGE, h.replies.get(1).errorCode());
        h.transfers.begin(ACTOR, h.reply, 3L, -5L,
                ClipboardArtifact.FORMAT_INTERNAL, 0L);
        assertEquals(ErrorCode.E_TOO_LARGE, h.replies.get(2).errorCode());
        assertEquals(0, h.transfers.activeCount());
        assertEquals(0L, h.transfers.inFlightBytes());
    }

    @Test
    void unknownFormatTagRejectsAtBegin() {
        Harness h = new Harness();
        byte[] envelope = envelopeOf(randomPatch(1));
        h.transfers.begin(ACTOR, h.reply, 1L, envelope.length, 99, crcOf(envelope));
        assertEquals(ErrorCode.E_MALFORMED, h.replies.get(0).errorCode());
        // Reserved tags (#137) are not implemented yet.
        h.transfers.begin(ACTOR, h.reply, 2L, envelope.length,
                ClipboardArtifact.FORMAT_SPONGE_V1, crcOf(envelope));
        assertEquals(ErrorCode.E_MALFORMED, h.replies.get(1).errorCode());
        assertEquals(0, h.transfers.activeCount());
    }

    // --- end gates ---

    @Test
    void unknownTransferIdRejects() {
        Harness h = new Harness();
        h.transfers.end(ACTOR, h.reply, 999L);
        assertEquals(ErrorCode.E_MALFORMED, h.replies.get(0).errorCode());
    }

    @Test
    void dataVersionGateRejects() {
        Harness h = new Harness();
        byte[] envelope = ClipboardArtifact.encode(ClipboardArtifact.FORMAT_INTERNAL,
                ClipboardStore.DATA_VERSION + 1, 0, 0, 0, "minecraft:overworld",
                randomPatch(1));
        long tid = 11L;
        h.transfers.begin(ACTOR, h.reply, tid, envelope.length,
                ClipboardArtifact.FORMAT_INTERNAL, crcOf(envelope));
        streamAll(h, tid, envelope);
        h.transfers.end(ACTOR, h.reply, tid);
        assertEquals(ErrorCode.E_VERSION, h.replies.get(h.replies.size() - 1).errorCode());
        assertEquals(0, h.transfers.activeCount());
    }

    @Test
    void missingBlocksRejectsWithTheTypedCode() {
        Harness h = new Harness(1, Long.MAX_VALUE, Long.MAX_VALUE, INFLIGHT_CAP,
                table -> {
                    throw new DeltaException(ErrorCode.E_MISSING_BLOCKS, "nosuchmod");
                });
        byte[] envelope = envelopeOf(randomPatch(1));
        long tid = 12L;
        begin(h, tid, envelope);
        streamAll(h, tid, envelope);
        h.transfers.end(ACTOR, h.reply, tid);
        assertEquals(ErrorCode.E_MISSING_BLOCKS, h.replies.get(h.replies.size() - 1).errorCode());
        assertEquals(0, h.transfers.activeCount());
        assertEquals(0L, h.transfers.inFlightBytes());
    }

    @Test
    void corruptEnvelopeRejectsTyped() {
        Harness h = new Harness();
        byte[] envelope = envelopeOf(randomPatch(1));
        envelope[3] ^= (byte) 0xFF; // magic
        long tid = 13L;
        begin(h, tid, envelope);
        streamAll(h, tid, envelope);
        h.transfers.end(ACTOR, h.reply, tid);
        assertEquals(ErrorCode.E_MALFORMED, h.replies.get(h.replies.size() - 1).errorCode());
        assertEquals(0, h.transfers.activeCount());
    }

    @Test
    void storeCapsRejectWithTooLarge() {
        Patch patch = randomPatch(1);
        byte[] envelope = envelopeOf(patch);
        long serialized = patch.serialize().length;
        Harness tight = new Harness(1, serialized - 1, Long.MAX_VALUE, INFLIGHT_CAP,
                table -> {});
        long tid = 14L;
        begin(tight, tid, envelope);
        streamAll(tight, tid, envelope);
        tight.transfers.end(ACTOR, tight.reply, tid);
        assertEquals(ErrorCode.E_TOO_LARGE,
                tight.replies.get(tight.replies.size() - 1).errorCode());
        assertEquals(0, tight.transfers.activeCount());
        assertTrue(tight.store.get(ACTOR).isEmpty());

        Harness global = new Harness(1, Long.MAX_VALUE, serialized - 1, INFLIGHT_CAP,
                table -> {});
        begin(global, tid, envelope);
        streamAll(global, tid, envelope);
        global.transfers.end(ACTOR, global.reply, tid);
        assertEquals(ErrorCode.E_TOO_LARGE,
                global.replies.get(global.replies.size() - 1).errorCode());
        assertEquals(0, global.transfers.activeCount());
    }

    // --- lifecycle ---

    @Test
    void idleTimeoutSweeps() {
        Harness h = new Harness();
        byte[] envelope = envelopeOf(randomPatch(1));
        long tid = 15L;
        begin(h, tid, envelope);
        h.clock.now = TIMEOUT_MS; // exactly at the deadline: not idle yet
        h.transfers.sweepTimeouts();
        assertEquals(1, h.transfers.activeCount());
        h.clock.now = TIMEOUT_MS + 1;
        h.transfers.sweepTimeouts();
        assertEquals(0, h.transfers.activeCount());
        assertEquals(0L, h.transfers.inFlightBytes());
        S2CClipboardStatus timeout = h.replies.get(h.replies.size() - 1);
        assertEquals(ClipboardUploadStatus.REJECTED, timeout.status());
        assertEquals(ErrorCode.E_TIMEOUT, timeout.errorCode());
        assertEquals(tid, timeout.transferId());
    }

    @Test
    void disconnectFreesWithoutReply() {
        Harness h = new Harness(2, Long.MAX_VALUE, Long.MAX_VALUE, INFLIGHT_CAP,
                table -> {});
        byte[] envelope = envelopeOf(randomPatch(1));
        begin(h, 1L, envelope);
        h.transfers.begin(OTHER, h.reply, 2L, envelope.length,
                ClipboardArtifact.FORMAT_INTERNAL, crcOf(envelope));
        int repliesBefore = h.replies.size();
        h.transfers.onPlayerDisconnected(ACTOR);
        assertEquals(repliesBefore, h.replies.size(), "no reply: the client is gone");
        assertEquals(1, h.transfers.activeCount());
        assertEquals(envelope.length, h.transfers.inFlightBytes());
    }

    @Test
    void clearFreesEverythingWithoutReply() {
        Harness h = new Harness();
        byte[] envelope = envelopeOf(randomPatch(1));
        begin(h, 1L, envelope);
        int repliesBefore = h.replies.size();
        h.transfers.clear();
        assertEquals(repliesBefore, h.replies.size());
        assertEquals(0, h.transfers.activeCount());
        assertEquals(0L, h.transfers.inFlightBytes());
    }

    // --- #137: the v2 trailer and the v1 upgrade path (§20.7) ---

    /** A valid NBT payload for the v2 trailer entries. */
    private static byte[] tagBytes() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("charge", 7);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream(64);
            NbtIo.write(tag, new DataOutputStream(out));
            return out.toByteArray();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void v2UploadStoresMaterializedBlobsAndVersions() {
        Harness h = new Harness();
        Patch patch = randomPatch(1);
        byte[] envelope = ClipboardArtifact.encode(ClipboardArtifact.FORMAT_INTERNAL,
                ClipboardStore.DATA_VERSION, 1, 2, 3, "minecraft:overworld", patch,
                List.of(new ClipboardArtifact.BlockEntityEntry(0, 0, 0, tagBytes())),
                List.of("9.9.9"));
        long tid = 20L;
        begin(h, tid, envelope);
        streamAll(h, tid, envelope);
        h.transfers.end(ACTOR, h.reply, tid);
        S2CClipboardStatus stored = h.replies.get(h.replies.size() - 1);
        assertEquals(ClipboardUploadStatus.ACCEPTED, stored.status());

        ClipboardStore.Clipboard clip = h.store.get(ACTOR).orElseThrow();
        assertEquals(ClipboardStore.DATA_VERSION, clip.dataVersion());
        CompoundTag blob = clip.blockEntities().get(new BlockPos(1, 2, 3));
        assertNotNull(blob, "origin-relative (0,0,0) materializes at the origin");
        assertEquals(7, blob.getIntOr("charge", 0));
        assertEquals(List.of("9.9.9"), clip.referencedModVersions());
    }

    @Test
    void v1UploadUpgradesTheRecordInMemory() {
        Harness h = new Harness();
        byte[] envelope = ClipboardArtifact.encode(ClipboardArtifact.FORMAT_INTERNAL, 1,
                1, 2, 3, "minecraft:overworld", randomPatch(1));
        long tid = 21L;
        begin(h, tid, envelope);
        streamAll(h, tid, envelope);
        h.transfers.end(ACTOR, h.reply, tid);
        assertEquals(ClipboardUploadStatus.ACCEPTED,
                h.replies.get(h.replies.size() - 1).status());

        ClipboardStore.Clipboard clip = h.store.get(ACTOR).orElseThrow();
        assertEquals(ClipboardStore.DATA_VERSION, clip.dataVersion(),
                "a v1 artifact is accepted and stamped with the store's version");
        assertTrue(clip.blockEntities().isEmpty(), "v1 carries no blobs (the upgrade path)");
        assertEquals(List.of("unknown"), clip.referencedModVersions(),
                "no trailer versions: resolved from the loader — bare JVM degrades");
    }
}
