package com.aomarai.delta.server;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import com.aomarai.delta.core.Patch;
import com.aomarai.delta.core.SectionDelta;
import com.aomarai.delta.server.ClipboardStore.Clipboard;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Blueprint persistence contract (#137, §20.7): save → load field-stable
 * (patch bytes, origin, dimension, author, timestamp, blobs, versions),
 * server-generated storage names reused on overwrite and NEVER built from
 * user names, unknown names null, corrupt/future/oversized files reject
 * with the typed codes, and the §20.7 quality goal — a blueprint whose
 * mod vanished round-trips with its entries intact and the mod still
 * listed, so applying it rejects with E_MISSING_BLOCKS naming the mod.
 *
 * <p>Every cap is the seam constructor (no DeltaConfig reads, §21.9); the
 * directory is a @TempDir, so no server bootstrap is needed.
 */
class BlueprintStoreTest {

    private static final BlockDescriptor DIRT = BlockDescriptor.of("minecraft:dirt");
    private static final BlockDescriptor STONE = BlockDescriptor.of("minecraft:stone");
    private static final BlockDescriptor WIDGET = BlockDescriptor.of("examplemod:widget");

    private static BlueprintStore store() {
        return new BlueprintStore(() -> 1024L * 1024, () -> 64L * 1024 * 1024,
                () -> 4096L, () -> 1024L * 1024);
    }

    /** One section cycling dirt/stone/widget/keep — deterministic. */
    private static Patch smallPatch() {
        int[] refs = new int[SectionDelta.SECTION_VOLUME];
        for (int i = 0; i < refs.length; i++) {
            refs[i] = switch (i % 4) {
                case 0 -> 0;
                case 1 -> 1;
                case 2 -> 2;
                default -> -1;
            };
        }
        return Patch.of(new BlockDescriptor[] {DIRT, STONE, WIDGET},
                List.of(SectionDelta.fromDescriptorRefs(1, -4, 2, refs)));
    }

    /** A single cell of a mod that no longer exists (§quality goal fixture). */
    private static Patch missingModPatch() {
        int[] refs = new int[SectionDelta.SECTION_VOLUME];
        Arrays.fill(refs, -1);
        refs[0] = 0;
        return Patch.of(new BlockDescriptor[] {BlockDescriptor.of("nosuchmod:foo")},
                List.of(SectionDelta.fromDescriptorRefs(0, -4, 0, refs)));
    }

    private static CompoundTag blobTag() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("charge", 7);
        tag.putString("label", "delta");
        return tag;
    }

    private static byte[] serialize(CompoundTag tag) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream(64);
            NbtIo.write(tag, new DataOutputStream(out));
            return out.toByteArray();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    /** A record shaped like a real capture: origin (1,2,3), author, trailer. */
    private static Clipboard clipboard(Patch patch, Map<BlockPos, CompoundTag> blobs) {
        return new Clipboard(patch, 1, 2, 3, "minecraft:overworld", 42L, "alice",
                ClipboardStore.DATA_VERSION,
                ClipboardArtifact.referencedModsOf(patch.descriptorTable()),
                List.of("1.0", "2.0"), blobs);
    }

    @Test
    void saveLoadRoundTripIsFieldStable(@TempDir Path dir) throws IOException {
        Map<BlockPos, CompoundTag> blobs = new HashMap<>();
        blobs.put(new BlockPos(1, 2, 3), blobTag()); // origin-relative (0,0,0)
        Patch patch = smallPatch();
        BlueprintStore.Saved saved = store().save(dir, "bp1", "alice",
                clipboard(patch, blobs));
        assertEquals("bp1", saved.name());
        assertTrue(saved.storage().startsWith("bp-"),
                "the storage name is server-generated (§20.7 :1789-1790)");
        assertEquals(saved.bytes(), Files.size(dir.resolve(saved.storage()
                + BlueprintStore.EXTENSION)));

        // A fresh instance reads the disk, not memory: persistence, not cache.
        Clipboard loaded = store().load(dir, "bp1");
        assertNotNull(loaded);
        assertArrayEquals(patch.serialize(), loaded.patch().serialize());
        assertEquals(1, loaded.originX());
        assertEquals(2, loaded.originY());
        assertEquals(3, loaded.originZ());
        assertEquals("minecraft:overworld", loaded.dimension());
        assertEquals(42L, loaded.createdMillis());
        assertEquals("alice", loaded.author());
        assertEquals(ClipboardStore.DATA_VERSION, loaded.dataVersion());
        assertEquals(List.of("examplemod"), loaded.referencedMods());
        assertEquals(List.of("1.0", "2.0"), loaded.referencedModVersions());
        CompoundTag blob = loaded.blockEntities().get(new BlockPos(1, 2, 3));
        assertNotNull(blob, "the entry at origin-relative (0,0,0) materializes at (1,2,3)");
        assertEquals(7, blob.getIntOr("charge", 0));
        assertEquals("delta", blob.getStringOr("label", ""));
    }

    @Test
    void overwriteReusesTheStorageName(@TempDir Path dir) {
        BlueprintStore store = store();
        Patch first = smallPatch();
        BlueprintStore.Saved saved1 = store.save(dir, "bp1", "alice",
                clipboard(first, Map.of()));
        Patch second = missingModPatch();
        BlueprintStore.Saved saved2 = store.save(dir, "bp1", "bob",
                new Clipboard(second, 1, 2, 3, "minecraft:overworld", 99L, "bob",
                        ClipboardStore.DATA_VERSION, List.of("nosuchmod"),
                        List.of("3.0"), Map.of()));
        assertEquals(saved1.storage(), saved2.storage(),
                "overwriting a name replaces its file, not spawns a new one");
        Clipboard loaded = store.load(dir, "bp1");
        assertArrayEquals(second.serialize(), loaded.patch().serialize());
        assertEquals("bob", loaded.author());
        assertEquals(99L, loaded.createdMillis());
        assertEquals(List.of("3.0"), loaded.referencedModVersions());
    }

    @Test
    void distinctNamesGetDistinctStorage(@TempDir Path dir) {
        BlueprintStore store = store();
        BlueprintStore.Saved a = store.save(dir, "bp-a", "alice",
                clipboard(smallPatch(), Map.of()));
        BlueprintStore.Saved b = store.save(dir, "bp-b", "alice",
                clipboard(smallPatch(), Map.of()));
        assertNotEquals(a.storage(), b.storage());
        assertNotNull(store.load(dir, "bp-a"));
        assertNotNull(store.load(dir, "bp-b"));
    }

    @Test
    void unknownNameLoadsNull(@TempDir Path dir) {
        store().save(dir, "bp1", "alice", clipboard(smallPatch(), Map.of()));
        assertNull(store().load(dir, "nope"));
    }

    @Test
    void corruptFileRejectsTyped(@TempDir Path dir) throws IOException {
        BlueprintStore.Saved saved = store().save(dir, "bp1", "alice",
                clipboard(smallPatch(), Map.of()));
        Files.writeString(dir.resolve(saved.storage() + BlueprintStore.EXTENSION),
                "not an envelope at all", StandardCharsets.UTF_8);
        DeltaException e = assertThrows(DeltaException.class,
                () -> store().load(dir, "bp1"));
        assertEquals(ErrorCode.E_MALFORMED, e.code());
    }

    @Test
    void futureDataVersionRejects(@TempDir Path dir) throws IOException {
        BlueprintStore.Saved saved = store().save(dir, "bp1", "alice",
                clipboard(smallPatch(), Map.of()));
        byte[] future = ClipboardArtifact.encode(ClipboardArtifact.FORMAT_INTERNAL,
                ClipboardStore.DATA_VERSION + 1, 1, 2, 3, "minecraft:overworld",
                smallPatch(), List.of(), List.of());
        Files.write(dir.resolve(saved.storage() + BlueprintStore.EXTENSION), future);
        DeltaException e = assertThrows(DeltaException.class,
                () -> store().load(dir, "bp1"));
        assertEquals(ErrorCode.E_VERSION, e.code());
    }

    @Test
    void oversizedFileRejectsTooLarge(@TempDir Path dir) {
        store().save(dir, "bp1", "alice", clipboard(smallPatch(), Map.of()));
        BlueprintStore stingy = new BlueprintStore(() -> 16L,
                () -> 64L * 1024 * 1024, () -> 4096L, () -> 1024L * 1024);
        DeltaException e = assertThrows(DeltaException.class,
                () -> stingy.load(dir, "bp1"));
        assertEquals(ErrorCode.E_TOO_LARGE, e.code());
    }

    @Test
    void missingModDataSurvivesAndStaysListed(@TempDir Path dir) {
        // §20.7 quality goal (:5284-5285): "saved blueprints round-trip
        // with missing entries preserved" — the vanished mod's cell rides
        // through save/load untouched and the mod stays LISTED, so the
        // apply path rejects with E_MISSING_BLOCKS naming it (the checker
        // path itself is pinned by ClipboardTransfersTest).
        Patch patch = missingModPatch();
        store().save(dir, "bp-missing", "alice", clipboard(patch, Map.of()));
        Clipboard loaded = store().load(dir, "bp-missing");
        assertNotNull(loaded);
        boolean kept = false;
        for (BlockDescriptor desc : loaded.patch().descriptorTable()) {
            if ("nosuchmod:foo".equals(desc.name())) {
                kept = true;
            }
        }
        assertTrue(kept, "the missing mod's descriptor survives the round-trip");
        assertEquals(List.of("nosuchmod"), loaded.referencedMods());
    }
}
