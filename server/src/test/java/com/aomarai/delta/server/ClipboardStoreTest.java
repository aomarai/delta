package com.aomarai.delta.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.Patch;
import com.aomarai.delta.core.SectionDelta;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import org.junit.jupiter.api.Test;

/**
 * Clipboard-store contract (#135): one entry per actor, replace-on-put,
 * §21.14 backpressure that never evicts (per-player and global caps both
 * checked BEFORE storing — the previous clipboard survives), serialized-
 * payload byte accounting, live cap reads and world-lifetime clear. The
 * caps are always an explicit test seam — DeltaConfig values are never
 * read in unit tests (the HistoryStoreTest pattern).
 */
class ClipboardStoreTest {

    private static final String ALICE = "alice-uuid";
    private static final String BOB = "bob-uuid";
    private static final BlockDescriptor STONE = BlockDescriptor.of("minecraft:stone");

    /** A store with explicit caps: no config reads inside (§21.14 seam). */
    private static ClipboardStore store(long perPlayerCap, long globalCap) {
        return new ClipboardStore(() -> perPlayerCap, () -> globalCap);
    }

    /** One cell of stone — the same shape for every fixture, sizes comparable. */
    private static Patch oneCellPatch() {
        int[] refs = new int[SectionDelta.SECTION_VOLUME];
        Arrays.fill(refs, -1);
        refs[0] = 0;
        return Patch.of(new BlockDescriptor[] {STONE},
                List.of(SectionDelta.fromDescriptorRefs(0, -4, 0, refs)));
    }

    private static ClipboardStore.Clipboard clipboard(Patch patch, String author) {
        return new ClipboardStore.Clipboard(patch, 1, 2, 3, "minecraft:overworld",
                123L, author, ClipboardStore.DATA_VERSION, List.of("examplemod"));
    }

    private static ClipboardStore.Clipboard padded(String pad, int length) {
        // sizeOf is the serialized patch length — pad the patch with extra
        // sections to reach a comparable size.
        Patch base = oneCellPatch();
        List<SectionDelta> sections = new java.util.ArrayList<>(base.sections());
        for (int i = 1; i < length; i++) {
            int[] refs = new int[SectionDelta.SECTION_VOLUME];
            Arrays.fill(refs, -1);
            refs[0] = 0;
            sections.add(SectionDelta.fromDescriptorRefs(0, -4 + i, 0, refs));
        }
        return clipboard(Patch.of(base.descriptorTable(), sections), pad);
    }

    @Test
    void storesAndGetsPerActor() {
        ClipboardStore store = store(1024, 4096);
        ClipboardStore.Clipboard alice = clipboard(oneCellPatch(), ALICE);
        assertEquals(ClipboardStore.STORED, store.put(ALICE, alice));
        assertEquals(alice, store.get(ALICE).orElseThrow());
        assertTrue(store.get(BOB).isEmpty(), "another actor's clipboard is empty");
        // §19.5: the console is a first-class actor ("console" key).
        assertEquals(ClipboardStore.STORED, store.put("console", clipboard(oneCellPatch(), "console")));
        assertTrue(store.get("console").isPresent());
        assertEquals(2, store.trackedActors());
    }

    @Test
    void putReplacesWithoutAccumulating() {
        ClipboardStore store = store(1024, 4096);
        ClipboardStore.Clipboard first = clipboard(oneCellPatch(), ALICE);
        store.put(ALICE, first);
        long size = ClipboardStore.sizeOf(first);
        ClipboardStore.Clipboard second = padded("second", 3);
        assertEquals(ClipboardStore.STORED, store.put(ALICE, second));
        assertNotEquals(first, store.get(ALICE).orElseThrow());
        // One clipboard per actor: the aggregate tracks the replacement.
        assertEquals(ClipboardStore.sizeOf(second), store.totalBytes());
        assertEquals(1, store.trackedActors());
    }

    @Test
    void metadataRoundTrips() {
        ClipboardStore store = store(1024, 4096);
        Patch patch = oneCellPatch();
        store.put(ALICE, new ClipboardStore.Clipboard(patch, -5, -64, 7,
                "minecraft:the_nether", 999L, ALICE, ClipboardStore.DATA_VERSION,
                List.of("zeta", "alpha")));
        ClipboardStore.Clipboard loaded = store.get(ALICE).orElseThrow();
        assertEquals(patch, loaded.patch());
        assertEquals(-5, loaded.originX());
        assertEquals(-64, loaded.originY());
        assertEquals(7, loaded.originZ());
        assertEquals("minecraft:the_nether", loaded.dimension());
        assertEquals(999L, loaded.createdMillis());
        assertEquals(ALICE, loaded.author());
        assertEquals(ClipboardStore.DATA_VERSION, loaded.dataVersion());
        assertEquals(List.of("zeta", "alpha"), loaded.referencedMods());
    }

    @Test
    void referencedModsAreImmutable() {
        List<String> mutable = new java.util.ArrayList<>(List.of("examplemod"));
        ClipboardStore.Clipboard clip = new ClipboardStore.Clipboard(oneCellPatch(),
                0, 0, 0, "minecraft:overworld", 0L, ALICE,
                ClipboardStore.DATA_VERSION, mutable);
        mutable.add("sneaky");
        assertEquals(List.of("examplemod"), clip.referencedMods(),
                "the record copies its mod list at construction");
    }

    @Test
    void oversizedCopyIsRejectedAndKeepsThePreviousClipboard() {
        // Size-relative caps: the serialized fixture sizes, not magic
        // numbers (§78 measure-don't-guess applies to tests too).
        long smallSize = ClipboardStore.sizeOf(clipboard(oneCellPatch(), ALICE));
        long bigSize = ClipboardStore.sizeOf(padded("huge", 40));
        ClipboardStore store = store(smallSize, smallSize + bigSize);
        ClipboardStore.Clipboard previous = clipboard(oneCellPatch(), ALICE);
        store.put(ALICE, previous);
        long before = store.totalBytes();
        assertEquals(ClipboardStore.NOT_RECORDED_OVER_CAP,
                store.put(ALICE, padded("huge", 40)),
                "a copy over the per-player cap is refused");
        assertEquals(previous, store.get(ALICE).orElseThrow(),
                "the previous clipboard survives (§21.14 backpressure)");
        assertEquals(before, store.totalBytes());
    }

    @Test
    void globalCapRejectsAndKeepsEveryClipboard() {
        // Per-player cap generous, global cap tight: two actors fit, a
        // third aggregate push does not. Caps derived from the fixture's
        // serialized sizes.
        long two = ClipboardStore.sizeOf(padded("x", 2));
        long three = ClipboardStore.sizeOf(padded("y", 3));
        ClipboardStore store = store(three, two * 2);
        ClipboardStore.Clipboard alice = padded("alice", 2);
        ClipboardStore.Clipboard bob = padded("bob", 2);
        assertEquals(ClipboardStore.STORED, store.put(ALICE, alice));
        assertEquals(ClipboardStore.STORED, store.put(BOB, bob));
        long before = store.totalBytes();
        assertEquals(ClipboardStore.REJECTED_GLOBAL_CAP,
                store.put("console", padded("third", 3)),
                "the aggregate cap bounds total resident clipboards");
        assertEquals(alice, store.get(ALICE).orElseThrow());
        assertEquals(bob, store.get(BOB).orElseThrow());
        assertEquals(before, store.totalBytes());
        assertEquals(2, store.trackedActors());
    }

    @Test
    void replacementFreesTheActorsShareOfTheGlobalCap() {
        // The aggregate is checked POST-replacement: a smaller re-copy of
        // an actor that already holds space fits even at a tight global cap.
        long two = ClipboardStore.sizeOf(padded("x", 2));
        long three = ClipboardStore.sizeOf(padded("y", 3));
        ClipboardStore store = store(three * 2, three);
        assertEquals(ClipboardStore.STORED, store.put(ALICE, padded("alice", 3)));
        assertEquals(ClipboardStore.STORED, store.put(ALICE, padded("alice", 2)),
                "shrinking within the cap is allowed");
        assertTrue(two < three);
    }

    @Test
    void capsAreReadAtEachPut() {
        AtomicLong perPlayer = new AtomicLong(64);
        ClipboardStore store = new ClipboardStore(perPlayer::get, () -> 4096);
        assertEquals(ClipboardStore.NOT_RECORDED_OVER_CAP,
                store.put(ALICE, padded("big", 40)));
        perPlayer.set(4096);
        assertEquals(ClipboardStore.STORED, store.put(ALICE, padded("big", 40)),
                "the cap is live config, read per put (#47 pattern)");
    }

    @Test
    void sizeAccountingIsTheSerializedPatchLength() {
        ClipboardStore.Clipboard clip = clipboard(oneCellPatch(), ALICE);
        assertEquals(clip.patch().serialize().length, ClipboardStore.sizeOf(clip));
    }

    @Test
    void clearDropsEverything() {
        ClipboardStore store = store(4096, 8192);
        store.put(ALICE, clipboard(oneCellPatch(), ALICE));
        store.put(BOB, clipboard(oneCellPatch(), BOB));
        store.clear();
        assertTrue(store.get(ALICE).isEmpty());
        assertTrue(store.get(BOB).isEmpty());
        assertEquals(0, store.totalBytes());
        assertEquals(0, store.trackedActors());
    }

    @Test
    void emptyPatchIsStoreable() {
        // A capture with zero cells is refused at the command layer
        // (delta.command.copy.empty) — but the store itself accepts an
        // empty patch (the identity, §20.3) without special cases.
        ClipboardStore store = store(1024, 4096);
        ClipboardStore.Clipboard empty = clipboard(Patch.empty(), ALICE);
        assertEquals(ClipboardStore.STORED, store.put(ALICE, empty));
        assertSame(empty, store.get(ALICE).orElseThrow());
    }

    @Test
    void putOnAFreshActorBelowBothCapsSucceeds() {
        ClipboardStore store = store(1024, 1024);
        assertEquals(ClipboardStore.STORED, store.put(ALICE, clipboard(oneCellPatch(), ALICE)));
        assertEquals(ClipboardStore.sizeOf(store.get(ALICE).orElseThrow()),
                store.totalBytes());
    }

    // --- #137: blob-carrying clipboards (§21.14 accounting) ---

    /** Serialized length of one NBT payload (the test-side mirror). */
    private static int nbtLength(CompoundTag tag) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream(64);
            NbtIo.write(tag, new DataOutputStream(out));
            return out.toByteArray().length;
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void sizeOfAddsTheSerializedBlobBytes() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("charge", 7);
        Map<BlockPos, CompoundTag> blobs = Map.of(new BlockPos(9, 9, 9), tag);
        ClipboardStore.Clipboard withBlobs = new ClipboardStore.Clipboard(oneCellPatch(),
                1, 2, 3, "minecraft:overworld", 123L, ALICE, ClipboardStore.DATA_VERSION,
                List.of("examplemod"), List.of("9.9.9"), blobs);
        long expected = oneCellPatch().serialize().length + nbtLength(tag);
        assertEquals(expected, ClipboardStore.sizeOf(withBlobs));
    }

    @Test
    void v1ShapeConstructorLeavesTheTrailerListsEmpty() {
        ClipboardStore.Clipboard v1 = clipboard(oneCellPatch(), ALICE);
        assertTrue(v1.blockEntities().isEmpty());
        assertTrue(v1.referencedModVersions().isEmpty());
    }
}
