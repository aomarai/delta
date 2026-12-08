package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

/**
 * Section-delta unit tests (§23): encoding choice per pattern, per-encoding
 * body round trips, KEEP vs air, validation bounds and caps.
 */
class SectionDeltaTest {

    private static final int V = SectionDelta.SECTION_VOLUME;

    private static int[] states() {
        return new int[V];
    }

    private static int[] refStates(int... pattern) {
        // pattern[i % pattern.length] gives the descriptor ref at position i
        int[] refs = new int[V];
        for (int i = 0; i < V; i++) {
            refs[i] = pattern[i % pattern.length];
        }
        return refs;
    }

    @Test
    void encodingChoiceFollowsDensityPatterns() {
        // All KEEP -> UNIFORM (1 byte).
        int[] allKeep = states();
        assertEquals(SectionDelta.Encoding.UNIFORM, SectionDelta.chooseEncoding(allKeep, 1));
        // All one block -> UNIFORM.
        int[] allStone = states();
        Arrays.fill(allStone, 1);
        assertEquals(SectionDelta.Encoding.UNIFORM, SectionDelta.chooseEncoding(allStone, 2));
        // One scattered block -> SPARSE (cheaper than the 512-byte mask).
        int[] one = states();
        one[2000] = 1;
        assertEquals(SectionDelta.Encoding.SPARSE, SectionDelta.chooseEncoding(one, 2));
        // Many scattered single blocks -> MASKED_UNIFORM (mask beats sparse).
        int[] scattered = states();
        for (int i = 0; i < 200; i++) {
            scattered[i * 19 + 1] = 1; // spread, positions >= 128 -> 2-byte varints
        }
        assertEquals(SectionDelta.Encoding.MASKED_UNIFORM,
                SectionDelta.chooseEncoding(scattered, 3));
        // Long runs of many distinct values -> RLE.
        int[] runs = states();
        for (int i = 0; i < V; i++) {
            runs[i] = (i / 16) % 255 + 1;
        }
        assertEquals(SectionDelta.Encoding.RLE, SectionDelta.chooseEncoding(runs, 256));
        // Every position distinct-ish at scale -> DENSE.
        int[] dense = states();
        for (int i = 0; i < V; i++) {
            dense[i] = i % 255 + 1;
        }
        assertEquals(SectionDelta.Encoding.DENSE, SectionDelta.chooseEncoding(dense, 256));
    }

    @Test
    void everyEncodingRoundTripsThroughItsBody() {
        int[] uniform = states();
        Arrays.fill(uniform, 1);
        int[] masked = states();
        for (int i = 0; i < 300; i += 2) {
            masked[i] = 1;
        }
        int[] sparse = states();
        sparse[10] = 1;
        sparse[2000] = 2;
        sparse[4095] = 3;
        int[] dense = states();
        for (int i = 0; i < V; i++) {
            dense[i] = i % 255 + 1;
        }
        int[] rle = states();
        for (int i = 0; i < V; i++) {
            rle[i] = (i / 16) % 255 + 1;
        }
        Object[][] cases = {
            {SectionDelta.Encoding.UNIFORM, uniform, 2},
            {SectionDelta.Encoding.MASKED_UNIFORM, masked, 2},
            {SectionDelta.Encoding.SPARSE, sparse, 4},
            {SectionDelta.Encoding.DENSE, dense, 256},
            {SectionDelta.Encoding.RLE, rle, 256},
        };
        for (Object[] testCase : cases) {
            SectionDelta.Encoding e = (SectionDelta.Encoding) testCase[0];
            int[] src = (int[]) testCase[1];
            int localSize = (Integer) testCase[2];
            byte[] body = SectionDelta.encodeBody(e, src, localSize);
            assertEquals(body.length, SectionDelta.bodySize(e, src, localSize),
                    "bodySize must match encoded length for " + e);
            assertArrayEquals(src, SectionDelta.decodeStates(e, body, localSize),
                    "round trip failed for " + e);
        }
    }

    @Test
    void densePackingUsesPaletteSizeBits() {
        assertEquals(0, SectionDelta.bitsPerEntry(1));
        assertEquals(1, SectionDelta.bitsPerEntry(2));
        assertEquals(8, SectionDelta.bitsPerEntry(256));
        // localSize=256 -> 8 bits -> exactly 4096 bytes for 4096 entries.
        int[] dense = states();
        byte[] body = SectionDelta.encodeBody(SectionDelta.Encoding.DENSE, dense, 256);
        assertEquals(4096, body.length);
    }

    @Test
    void keepIsDistinctFromAir() {
        // Descriptor 0 = air, descriptor 1 = stone; refs mix KEEP and air.
        int[] refs = new int[V];
        Arrays.fill(refs, -1);
        refs[5] = 0; // air (an explicit descriptor)
        refs[6] = 1; // stone
        SectionDelta delta = SectionDelta.fromDescriptorRefs(0, 0, 0, refs);
        int[] states = delta.states();
        assertEquals(SectionDelta.KEEP, states[0]);
        assertEquals(3, delta.localToDescriptor().length); // [-1, air, stone]
        assertEquals(-1, delta.localToDescriptor()[0]);
        // Air maps to local 1, stone to local 2 — never the KEEP slot.
        int[] local = delta.localToDescriptor();
        assertEquals(0, local[states[5]]);
        assertEquals(1, local[states[6]]);
        assertFalse(delta.isAllKeep());
        // All-KEEP section reports so and reserves the palette.
        SectionDelta empty = SectionDelta.fromDescriptorRefs(0, 0, 0, refs());
        assertTrue(empty.isAllKeep());
        assertEquals(1, empty.localToDescriptor().length);
        assertEquals(SectionDelta.Encoding.UNIFORM, empty.encoding());
    }

    private static int[] refs() {
        int[] all = new int[V];
        Arrays.fill(all, -1);
        return all;
    }

    @Test
    void descriptorRefsAssignLocalIndicesInFirstSeenOrder() {
        int[] refs = new int[V];
        Arrays.fill(refs, -1);
        refs[100] = 7;
        refs[200] = 3;
        refs[300] = 7;
        SectionDelta delta = SectionDelta.fromDescriptorRefs(-1, 2, 0, refs);
        assertArrayEquals(new int[] {-1, 7, 3}, delta.localToDescriptor());
        int[] states = delta.states();
        int[] local = delta.localToDescriptor();
        assertEquals(7, local[states[100]]);
        assertEquals(3, local[states[200]]);
        assertEquals(7, local[states[300]]);
        assertEquals(states[100], states[300]); // duplicate ref reuses local index
        assertEquals(SectionDelta.KEEP, states[0]);
        // Deterministic: same refs -> identical palette and body.
        SectionDelta again = SectionDelta.fromDescriptorRefs(-1, 2, 0, refs);
        assertArrayEquals(delta.localToDescriptor(), again.localToDescriptor());
        assertArrayEquals(delta.body(), again.body());
        assertArrayEquals(new int[] {-1, 2, 0},
                new int[] {delta.sectionX(), delta.sectionY(), delta.sectionZ()});
    }

    @Test
    void constructorRejectsInvalidShapes() {
        int[] good = states();
        int[] goodPalette = new int[] {-1};
        assertThrows(DeltaException.class,
                () -> new SectionDelta(0, 0, 0, new int[V - 1], goodPalette));
        // Palette entry 0 must be KEEP.
        assertThrows(DeltaException.class,
                () -> new SectionDelta(0, 0, 0, good, new int[] {0}));
        // Negative descriptor reference in palette.
        assertThrows(DeltaException.class,
                () -> new SectionDelta(0, 0, 0, good, new int[] {-1, -5}));
        // State outside the local palette.
        assertThrows(DeltaException.class,
                () -> new SectionDelta(0, 0, 0, new int[] {1}, new int[] {-1}));
        // States of wrong length.
        assertThrows(DeltaException.class,
                () -> new SectionDelta(0, 0, 0, new int[V + 1], new int[] {-1}));
    }

    @Test
    void decodeRejectsHostileBodies() {
        // Sparse count beyond section volume -> E_TOO_LARGE before use.
        byte[] tooMany = new ByteArrayOutputStreamHelper()
                .varint(SectionDelta.SECTION_VOLUME + 1).toByteArray();
        assertThrows(DeltaException.class,
                () -> SectionDelta.decodeStates(SectionDelta.Encoding.SPARSE, tooMany, 2));
        // Position out of range.
        byte[] badPos = new ByteArrayOutputStreamHelper()
                .varint(1).varint(SectionDelta.SECTION_VOLUME).varint(1).toByteArray();
        DeltaException e = assertThrows(DeltaException.class,
                () -> SectionDelta.decodeStates(SectionDelta.Encoding.SPARSE, badPos, 2));
        assertEquals(ErrorCode.E_MALFORMED, e.code());
        // Index outside local palette.
        byte[] badIndex = new ByteArrayOutputStreamHelper()
                .varint(1).varint(0).varint(5).toByteArray();
        e = assertThrows(DeltaException.class,
                () -> SectionDelta.decodeStates(SectionDelta.Encoding.SPARSE, badIndex, 2));
        assertEquals(ErrorCode.E_MALFORMED, e.code());
        // Truncated input.
        e = assertThrows(DeltaException.class,
                () -> SectionDelta.decodeStates(SectionDelta.Encoding.UNIFORM, new byte[0], 2));
        assertEquals(ErrorCode.E_MALFORMED, e.code());
        // Trailing bytes after a complete body.
        byte[] uniformBody = SectionDelta.encodeBody(SectionDelta.Encoding.UNIFORM,
                new int[] {1, 1}, 2);
        byte[] withTail = Arrays.copyOf(uniformBody, uniformBody.length + 1);
        e = assertThrows(DeltaException.class,
                () -> SectionDelta.decodeStates(SectionDelta.Encoding.UNIFORM, withTail, 2));
        assertEquals(ErrorCode.E_MALFORMED, e.code());
    }

    @Test
    void rleMustCoverExactlyTheSection() {
        byte[] shortRuns = new ByteArrayOutputStreamHelper()
                .varint(1).varint(1).varint(SectionDelta.SECTION_VOLUME - 1).toByteArray();
        DeltaException e = assertThrows(DeltaException.class,
                () -> SectionDelta.decodeStates(SectionDelta.Encoding.RLE, shortRuns, 2));
        assertEquals(ErrorCode.E_MALFORMED, e.code());
        byte[] zeroRun = new ByteArrayOutputStreamHelper()
                .varint(1).varint(1).varint(0).toByteArray();
        e = assertThrows(DeltaException.class,
                () -> SectionDelta.decodeStates(SectionDelta.Encoding.RLE, zeroRun, 2));
        assertEquals(ErrorCode.E_MALFORMED, e.code());
    }

    /** Small varint writer for hostile-body fixtures. */
    private static final class ByteArrayOutputStreamHelper {
        private final java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();

        ByteArrayOutputStreamHelper varint(int value) {
            FormatIO.writeVarint(out, value);
            return this;
        }

        byte[] toByteArray() {
            return out.toByteArray();
        }
    }

    @Test
    void bodyAccessorsDefendAgainstMutation() {
        int[] refs = new int[V];
        refs[0] = 1;
        SectionDelta delta = SectionDelta.fromDescriptorRefs(0, 0, 0, refs);
        delta.states()[0] = SectionDelta.KEEP;
        byte[] bodyCopy = delta.body();
        bodyCopy[0] ^= 0x7F;
        delta.localToDescriptor()[0] = 99;
        assertEquals(1, delta.states()[0]);
        assertNotEquals(bodyCopy, delta.body());
        assertEquals(-1, delta.localToDescriptor()[0]);
    }
}
