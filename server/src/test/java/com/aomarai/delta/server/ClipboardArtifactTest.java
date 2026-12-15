package com.aomarai.delta.server;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.ErrorCode;
import com.aomarai.delta.core.Patch;
import com.aomarai.delta.core.SectionDelta;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Envelope codec contract (#136, §20.6/§20.7): field round-trip, and every
 * hostile shape rejects as a typed {@link DeltaException} — bad magic,
 * truncation, an over-range dimension field, a decompression bomb over the
 * caller's cap, an unknown format tag and a corrupt gzip tail. Pure core
 * types: no Minecraft, no config (§21.9).
 */
class ClipboardArtifactTest {

    private static final BlockDescriptor DIRT = BlockDescriptor.of("minecraft:dirt");
    private static final BlockDescriptor STONE = BlockDescriptor.of("minecraft:stone");
    private static final long DECOMP_CAP = 64L * 1024 * 1024;

    /** One section cycling dirt/stone/keep — deterministic cell counts. */
    private static Patch smallPatch() {
        int[] refs = new int[SectionDelta.SECTION_VOLUME];
        for (int i = 0; i < refs.length; i++) {
            refs[i] = switch (i % 3) {
                case 0 -> 0;
                case 1 -> 1;
                default -> -1;
            };
        }
        return Patch.of(new BlockDescriptor[] {DIRT, STONE},
                List.of(SectionDelta.fromDescriptorRefs(1, -4, 2, refs)));
    }

    private static byte[] envelope(int formatTag, int dataVersion) {
        return ClipboardArtifact.encode(formatTag, dataVersion, 10, -64, 200,
                "minecraft:overworld", smallPatch());
    }

    @Test
    void roundTripPreservesEveryField() {
        byte[] env = envelope(ClipboardArtifact.FORMAT_INTERNAL, 1);
        ClipboardArtifact.Decoded decoded = ClipboardArtifact.decode(env, DECOMP_CAP);
        assertEquals(ClipboardArtifact.FORMAT_INTERNAL, decoded.formatTag());
        assertEquals(1, decoded.dataVersion());
        assertEquals(10, decoded.originX());
        assertEquals(-64, decoded.originY());
        assertEquals(200, decoded.originZ());
        assertEquals("minecraft:overworld", decoded.dimension());
        assertArrayEquals(smallPatch().serialize(), decoded.patch().serialize());
    }

    @Test
    void badMagicRejects() {
        byte[] env = envelope(ClipboardArtifact.FORMAT_INTERNAL, 1);
        env[3] ^= (byte) 0xFF;
        DeltaException e = assertThrows(DeltaException.class,
                () -> ClipboardArtifact.decode(env, DECOMP_CAP));
        assertEquals(ErrorCode.E_MALFORMED, e.code());
    }

    @Test
    void truncationRejects() {
        byte[] env = envelope(ClipboardArtifact.FORMAT_INTERNAL, 1);
        byte[] truncated = Arrays.copyOf(env, env.length - 5);
        DeltaException e = assertThrows(DeltaException.class,
                () -> ClipboardArtifact.decode(truncated, DECOMP_CAP));
        assertEquals(ErrorCode.E_MALFORMED, e.code());
    }

    @Test
    void oversizedDimensionFieldRejects() {
        String longDimension = "x".repeat(300);
        byte[] env = ClipboardArtifact.encode(ClipboardArtifact.FORMAT_INTERNAL, 1,
                0, 0, 0, longDimension, smallPatch());
        DeltaException e = assertThrows(DeltaException.class,
                () -> ClipboardArtifact.decode(env, DECOMP_CAP));
        assertEquals(ErrorCode.E_MALFORMED, e.code());
    }

    @Test
    void decompressionBombOverTheCapRejects() {
        // §20.7 :1787-1790: the byte count is enforced BEFORE the buffer
        // grows — a valid gzip stream over the caller's cap is a bomb.
        byte[] env = envelope(ClipboardArtifact.FORMAT_INTERNAL, 1);
        DeltaException e = assertThrows(DeltaException.class,
                () -> ClipboardArtifact.decode(env, 64L));
        assertEquals(ErrorCode.E_TOO_LARGE, e.code());
    }

    @Test
    void unknownFormatTagRejects() {
        byte[] env = envelope(99, 1);
        DeltaException e = assertThrows(DeltaException.class,
                () -> ClipboardArtifact.decode(env, DECOMP_CAP));
        assertEquals(ErrorCode.E_MALFORMED, e.code());
        assertTrue(ClipboardArtifact.isKnownFormat(ClipboardArtifact.FORMAT_INTERNAL));
        // Reserved for #137 (§20.7): not implemented until then.
        assertFalse(ClipboardArtifact.isKnownFormat(ClipboardArtifact.FORMAT_SPONGE_V1));
        assertFalse(ClipboardArtifact.isKnownFormat(ClipboardArtifact.FORMAT_STRUCTURE_V1));
    }

    @Test
    void corruptGzipTailRejects() {
        byte[] env = envelope(ClipboardArtifact.FORMAT_INTERNAL, 1);
        // Flip the trailing ISIZE byte: the gzip stream ends corrupted.
        env[env.length - 1] ^= (byte) 0xFF;
        DeltaException e = assertThrows(DeltaException.class,
                () -> ClipboardArtifact.decode(env, DECOMP_CAP));
        assertEquals(ErrorCode.E_MALFORMED, e.code());
    }
}
