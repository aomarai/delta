package com.aomarai.delta.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import com.aomarai.delta.server.ClipboardArtifact.BlockEntityEntry;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import org.junit.jupiter.api.Test;

/**
 * §20.7 metadata services (#137): the blob codec round-trip
 * (world-coordinate blobs ↔ origin-relative trailer entries), the byte
 * accounting, and the loader-degradation contract — a bare JVM (no mod
 * loader) resolves every version to "unknown" instead of failing:
 * metadata is informational, never a failure path. Value types only, no
 * game bootstrap, no config (§21.9).
 */
class ClipboardMetadataTest {

    private static byte[] serialize(CompoundTag tag) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream(64);
            NbtIo.write(tag, new DataOutputStream(out));
            return out.toByteArray();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private static CompoundTag fixtureTag() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("charge", 7);
        tag.putString("label", "delta");
        return tag;
    }

    @Test
    void entriesAndMaterializeRoundTrip() {
        Map<BlockPos, CompoundTag> blobs = new HashMap<>();
        blobs.put(new BlockPos(12, -64, 201), fixtureTag());
        blobs.put(new BlockPos(10, -64, 200), fixtureTag());
        List<BlockEntityEntry> entries =
                ClipboardMetadata.entriesOf(blobs, 10, -64, 200);
        assertEquals(2, entries.size());
        boolean sawOffset = false;
        for (BlockEntityEntry entry : entries) {
            if (entry.x() == 2 && entry.y() == 0 && entry.z() == 1) {
                sawOffset = true;
            }
        }
        assertTrue(sawOffset, "the (12,-64,201) blob is origin-relative (2,0,1)");
        Map<BlockPos, CompoundTag> back =
                ClipboardMetadata.materialize(entries, 10, -64, 200);
        assertEquals(blobs.keySet(), back.keySet());
        CompoundTag parsed = back.get(new BlockPos(12, -64, 201));
        assertEquals(7, parsed.getIntOr("charge", 0));
        assertEquals("delta", parsed.getStringOr("label", ""));
    }

    @Test
    void blobBytesCountsSerializedLengths() {
        assertEquals(0L, ClipboardMetadata.blobBytes(Map.of()));
        Map<BlockPos, CompoundTag> one = Map.of(new BlockPos(1, 2, 3), fixtureTag());
        assertEquals((long) serialize(fixtureTag()).length,
                ClipboardMetadata.blobBytes(one));
        Map<BlockPos, CompoundTag> two = new HashMap<>();
        two.put(new BlockPos(1, 2, 3), fixtureTag());
        two.put(new BlockPos(4, 5, 6), fixtureTag());
        assertEquals(2L * serialize(fixtureTag()).length,
                ClipboardMetadata.blobBytes(two));
    }

    @Test
    void modVersionDegradesWithoutTheLoader() {
        assertEquals(ClipboardMetadata.UNKNOWN_VERSION,
                ClipboardMetadata.modVersion("delta"));
        assertEquals(List.of("unknown", "unknown"),
                ClipboardMetadata.resolveVersions(List.of("examplemod", "othermod")));
    }

    @Test
    void garbageBlobRejectsTyped() {
        DeltaException empty = assertThrows(DeltaException.class,
                () -> ClipboardMetadata.parseBlob(new byte[0]));
        assertEquals(ErrorCode.E_MALFORMED, empty.code());
        byte[] truncated = Arrays.copyOf(serialize(fixtureTag()), 3);
        DeltaException cut = assertThrows(DeltaException.class,
                () -> ClipboardMetadata.parseBlob(truncated));
        assertEquals(ErrorCode.E_MALFORMED, cut.code());
    }

    @Test
    void emptyMapsStayEmpty() {
        assertTrue(ClipboardMetadata.entriesOf(Map.of(), 0, 0, 0).isEmpty());
        assertTrue(ClipboardMetadata.materialize(List.of(), 0, 0, 0).isEmpty());
    }
}
