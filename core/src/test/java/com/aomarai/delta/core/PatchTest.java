package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Patch unit tests (§23): composition laws, canonical-form invariants,
 * wire-format round trips and hostile-input rejection.
 */
class PatchTest {

    private static final BlockDescriptor STONE = BlockDescriptor.of("minecraft:stone");
    private static final BlockDescriptor AIR = BlockDescriptor.of("minecraft:air");

    private static int[] refs() {
        int[] r = new int[SectionDelta.SECTION_VOLUME];
        Arrays.fill(r, -1);
        return r;
    }

    private static SectionDelta sec(int x, int y, int z, int[] r) {
        return SectionDelta.fromDescriptorRefs(x, y, z, r);
    }

    private static Patch patch(BlockDescriptor[] table, SectionDelta... sections) {
        return Patch.of(table, List.of(sections));
    }

    private static Patch samplePatch() {
        int[] r1 = refs();
        r1[0] = 0;
        r1[1] = 1;
        int[] r2 = refs();
        r2[100] = 1;
        r2[101] = 0;
        return patch(new BlockDescriptor[] {STONE, AIR}, sec(0, 0, 0, r1), sec(0, 0, 1, r2));
    }

    private static void writeIntBE(byte[] data, int offset, int value) {
        data[offset] = (byte) (value >>> 24);
        data[offset + 1] = (byte) (value >>> 16);
        data[offset + 2] = (byte) (value >>> 8);
        data[offset + 3] = (byte) value;
    }

    /** Descriptor-table index at {@code pos} of the section at the coords. */
    private static int refAt(Patch p, int x, int y, int z, int pos) {
        for (SectionDelta s : p.sections()) {
            if (s.sectionX() == x && s.sectionY() == y && s.sectionZ() == z) {
                int st = s.states()[pos];
                if (st == SectionDelta.KEEP) {
                    return -1;
                }
                return s.localToDescriptor()[st];
            }
        }
        throw new AssertionError("no section at (" + x + ", " + y + ", " + z + ")");
    }

    private static void expectCode(ErrorCode code, byte[] data) {
        DeltaException e = assertThrows(DeltaException.class, () -> Patch.parse(data));
        assertEquals(code, e.code());
    }

    @Test
    void emptyPatchRoundTrips() {
        Patch empty = Patch.empty();
        assertTrue(empty.isEmpty());
        byte[] bytes = empty.serialize();
        Patch parsed = Patch.parse(bytes);
        assertTrue(parsed.isEmpty());
        assertArrayEquals(bytes, parsed.serialize());
    }

    @Test
    void roundTripPreservesSectionsAndReSerializesIdentically() {
        int[] r = refs();
        r[5] = 0;
        r[6] = 1;
        r[4095] = 0;
        Patch p = patch(new BlockDescriptor[] {STONE, AIR}, sec(1, 2, 3, r));
        byte[] bytes = p.serialize();
        Patch parsed = Patch.parse(bytes);
        assertArrayEquals(bytes, parsed.serialize());
        assertEquals(1, parsed.sections().size());
        assertArrayEquals(new BlockDescriptor[] {STONE, AIR}, parsed.descriptorTable());
        SectionDelta ps = parsed.sections().get(0);
        assertEquals(1, ps.sectionX());
        assertEquals(2, ps.sectionY());
        assertEquals(3, ps.sectionZ());
        int[] local = ps.localToDescriptor();
        int[] states = ps.states();
        assertEquals(0, local[states[5]]);
        assertEquals(1, local[states[6]]);
        assertEquals(0, local[states[4095]]);
    }

    @Test
    void composeWithEmptyIsIdentityByteExact() {
        Patch p = samplePatch();
        byte[] bytes = p.serialize();
        assertArrayEquals(bytes, Patch.compose(p, Patch.empty()).serialize());
        assertArrayEquals(bytes, Patch.compose(Patch.empty(), p).serialize());
    }

    @Test
    void composeWithSelfIsIdempotentByteExact() {
        Patch p = samplePatch();
        assertArrayEquals(p.serialize(), Patch.compose(p, p).serialize());
    }

    @Test
    void overlaySemanticsBWinningAndKeepPreservingA() {
        int[] ra = refs();
        ra[5] = 0;
        ra[7] = 0;
        Patch a = patch(new BlockDescriptor[] {STONE}, sec(0, 0, 0, ra));
        int[] rb = refs();
        rb[5] = 1;
        rb[20] = 1;
        Patch b = patch(new BlockDescriptor[] {STONE, AIR}, sec(0, 0, 0, rb));
        Patch c = Patch.compose(a, b);
        assertArrayEquals(new BlockDescriptor[] {STONE, AIR}, c.descriptorTable());
        assertEquals(1, c.sections().size());
        assertEquals(1, refAt(c, 0, 0, 0, 5)); // b wins with air
        assertEquals(0, refAt(c, 0, 0, 0, 7)); // b KEEP: stone survives
        assertEquals(1, refAt(c, 0, 0, 0, 20)); // new position from b
    }

    @Test
    void composeIsAssociativeAcrossGroupings() {
        int[] r1 = refs();
        r1[1] = 0;
        int[] r1b = refs();
        r1b[40] = 0;
        int[] r2 = refs();
        r2[2] = 0;
        int[] r2b = refs();
        r2b[41] = 0;
        int[] r3 = refs();
        r3[3] = 0;
        Patch a = patch(new BlockDescriptor[] {BlockDescriptor.of("x:a")},
                sec(0, 0, 0, r1), sec(0, 0, 1, r1b));
        Patch b = patch(new BlockDescriptor[] {BlockDescriptor.of("y:b")},
                sec(0, 0, 0, r2), sec(0, 1, 0, r2b));
        Patch c = patch(new BlockDescriptor[] {BlockDescriptor.of("z:c")}, sec(0, 0, 0, r3));
        Patch abC = Patch.compose(Patch.compose(a, b), c);
        Patch aBc = Patch.compose(a, Patch.compose(b, c));
        assertArrayEquals(abC.serialize(), aBc.serialize());
        // Unified table is [x:a, y:b, z:c]; each overlay lands at its index.
        assertEquals(3, abC.sections().size()); // (0,0,0), (0,0,1), (0,1,0)
        assertEquals(0, refAt(abC, 0, 0, 0, 1));
        assertEquals(1, refAt(abC, 0, 0, 0, 2));
        assertEquals(2, refAt(abC, 0, 0, 0, 3));
        assertEquals(0, refAt(abC, 0, 0, 1, 40));
        assertEquals(1, refAt(abC, 0, 1, 0, 41));
    }

    @Test
    void composeNormalizesNonCanonicalPalettes() {
        // Palette [-1, 1, 0] is valid but not first-seen order: position 0
        // uses local 2 (ref 0 = "x:a"), position 1 uses local 1 (ref 1).
        int[] states = new int[SectionDelta.SECTION_VOLUME];
        states[0] = 2;
        states[1] = 1;
        SectionDelta s = new SectionDelta(0, 0, 0, states, new int[] {-1, 1, 0});
        Patch raw = patch(new BlockDescriptor[] {BlockDescriptor.of("x:a"),
                BlockDescriptor.of("x:b")}, s);
        Patch normalized = Patch.compose(raw, Patch.empty());
        SectionDelta ns = normalized.sections().get(0);
        assertArrayEquals(new int[] {-1, 0, 1}, ns.localToDescriptor());
        assertArrayEquals(normalized.serialize(),
                Patch.compose(normalized, Patch.empty()).serialize());
    }

    @Test
    void canonicalFormRejections() {
        int[] r = refs();
        r[0] = 0;
        BlockDescriptor[] t = new BlockDescriptor[] {STONE};
        // Unsorted coordinates.
        assertThrows(DeltaException.class,
                () -> patch(t, sec(0, 0, 1, r), sec(0, 0, 0, r)));
        // Duplicate coordinates.
        assertThrows(DeltaException.class,
                () -> patch(t, sec(0, 0, 0, r), sec(0, 0, 0, r)));
        // All-KEEP section: empty patches are the identity.
        assertThrows(DeltaException.class, () -> patch(t, sec(0, 0, 0, refs())));
        // Unused local palette entry.
        int[] states = new int[SectionDelta.SECTION_VOLUME];
        states[0] = 1;
        SectionDelta unused = new SectionDelta(0, 0, 0, states, new int[] {-1, 5, 6});
        assertThrows(DeltaException.class, () -> patch(t, unused));
        // Ref outside the descriptor table.
        SectionDelta outside = new SectionDelta(0, 0, 0, states, new int[] {-1, 5});
        assertThrows(DeltaException.class, () -> patch(t, outside));
    }

    @Test
    void hostileHeaderFieldsAreRejected() {
        byte[] base = samplePatch().serialize();
        // Bad magic.
        byte[] badMagic = base.clone();
        badMagic[0] ^= (byte) 0xFF;
        expectCode(ErrorCode.E_MALFORMED, badMagic);
        // Unsupported version.
        byte[] badVersion = base.clone();
        writeIntBE(badVersion, 4, Patch.FORMAT_VERSION + 1);
        expectCode(ErrorCode.E_MALFORMED, badVersion);
        // Unknown flags.
        byte[] badFlags = base.clone();
        writeIntBE(badFlags, 8, 1);
        expectCode(ErrorCode.E_MALFORMED, badFlags);
        // Block-entity payloads rejected before M6.
        byte[] withBe = base.clone();
        writeIntBE(withBe, 20, 1);
        expectCode(ErrorCode.E_MALFORMED, withBe);
        // Metadata unsupported in v1.
        byte[] withMetadata = base.clone();
        writeIntBE(withMetadata, 28, 1);
        expectCode(ErrorCode.E_MALFORMED, withMetadata);
        // Declared sizes beyond caps -> E_TOO_LARGE before allocation.
        byte[] empty = Patch.empty().serialize();
        byte[] hugeSections = empty.clone();
        writeIntBE(hugeSections, 16, Integer.MAX_VALUE);
        expectCode(ErrorCode.E_TOO_LARGE, hugeSections);
        byte[] hugeTable = empty.clone();
        writeIntBE(hugeTable, 24, Patch.MAX_DESCRIPTORS + 1);
        expectCode(ErrorCode.E_TOO_LARGE, hugeTable);
    }

    /** Builds a one-section patch header with hostile declared fields. */
    private static byte[] hostileSectionPatch(int encodingOrdinal, int localSize,
            int bodyLength) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        FormatIO.writeInt(b, Patch.MAGIC);
        FormatIO.writeInt(b, Patch.FORMAT_VERSION);
        FormatIO.writeInt(b, 0); // flags
        FormatIO.writeInt(b, 0); // data version
        FormatIO.writeInt(b, 1); // section count
        FormatIO.writeInt(b, 0); // block-entity count
        FormatIO.writeInt(b, 0); // descriptor table size
        FormatIO.writeInt(b, 0); // metadata length
        FormatIO.writeInt(b, 0);
        FormatIO.writeInt(b, 0);
        FormatIO.writeInt(b, 0); // x, y, z
        FormatIO.writeVarint(b, encodingOrdinal);
        FormatIO.writeVarint(b, localSize);
        FormatIO.writeVarint(b, bodyLength);
        FormatIO.writeInt(b, 0); // CRC: never reached for hostile input
        return b.toByteArray();
    }

    @Test
    void hostileSectionFieldsAreRejected() {
        // Body length beyond the cap.
        DeltaException e = assertThrows(DeltaException.class,
                () -> Patch.parse(hostileSectionPatch(0, 1, SectionDelta.MAX_BODY_BYTES + 1)));
        assertEquals(ErrorCode.E_TOO_LARGE, e.code());
        // Local palette size zero.
        e = assertThrows(DeltaException.class,
                () -> Patch.parse(hostileSectionPatch(0, 0, 1)));
        assertEquals(ErrorCode.E_TOO_LARGE, e.code());
        // Unknown encoding ordinal.
        e = assertThrows(DeltaException.class,
                () -> Patch.parse(hostileSectionPatch(
                        SectionDelta.Encoding.values().length, 1, 1)));
        assertEquals(ErrorCode.E_MALFORMED, e.code());
    }

    @Test
    void rejectsOverflowingDescriptorVarints() {
        // A 5-byte varint whose fifth-byte payload exceeds 0x07 overflows
        // int32 and would silently truncate to a different value; readVarint
        // rejects it at the source, so hostile forms never reach allocation
        // or indexing (§6.4).
        // Overflowing property count.
        ByteArrayOutputStream b = hostilePatchHeader(0, 1);
        FormatIO.writeVarint(b, 1); // name length
        b.write('x');
        writeOverflowVarint(b);
        DeltaException e = assertThrows(DeltaException.class,
                () -> Patch.parse(b.toByteArray()));
        assertEquals(ErrorCode.E_MALFORMED, e.code());
        // Overflowing descriptor name length.
        ByteArrayOutputStream b2 = hostilePatchHeader(0, 1);
        writeOverflowVarint(b2);
        e = assertThrows(DeltaException.class, () -> Patch.parse(b2.toByteArray()));
        assertEquals(ErrorCode.E_MALFORMED, e.code());
    }

    @Test
    void rejectsOverflowingSparsePosition() {
        // SPARSE body: count=1, overflowing 5-byte position, index=0.
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        FormatIO.writeVarint(body, 1); // one sparse entry
        writeOverflowVarint(body);
        FormatIO.writeVarint(body, 0); // local index 0 (the KEEP slot)
        byte[] bodyBytes = body.toByteArray();
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        FormatIO.writeInt(b, Patch.MAGIC);
        FormatIO.writeInt(b, Patch.FORMAT_VERSION);
        FormatIO.writeInt(b, 0); // flags
        FormatIO.writeInt(b, 0); // data version
        FormatIO.writeInt(b, 1); // section count
        FormatIO.writeInt(b, 0); // block-entity count
        FormatIO.writeInt(b, 0); // descriptor table size
        FormatIO.writeInt(b, 0); // metadata length
        FormatIO.writeInt(b, 0); // x, y, z
        FormatIO.writeInt(b, 0);
        FormatIO.writeInt(b, 0);
        FormatIO.writeVarint(b, SectionDelta.Encoding.SPARSE.ordinal());
        FormatIO.writeVarint(b, 1); // localSize 1 (KEEP slot only, no refs)
        FormatIO.writeVarint(b, bodyBytes.length);
        b.write(bodyBytes, 0, bodyBytes.length);
        FormatIO.writeInt(b, 0); // CRC: never reached for hostile input
        DeltaException e = assertThrows(DeltaException.class,
                () -> Patch.parse(b.toByteArray()));
        assertEquals(ErrorCode.E_MALFORMED, e.code());
    }

    @Test
    void acceptsMaxIntVarintBoundary() {
        // The fifth-byte payload 0x07 is the largest legal 5-byte form:
        // 0x7FFFFFFF. Pins the cap boundary.
        byte[] data = {(byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, 0x07};
        FormatIO.Cursor cursor = new FormatIO.Cursor(data);
        assertEquals(Integer.MAX_VALUE, cursor.readVarint());
    }

    /**
     * The 5-byte varint form whose fifth-byte payload (0x7F) exceeds int32
     * range: {@code readVarint} rejects it instead of truncating to a
     * different value (§6.4).
     */
    private static void writeOverflowVarint(ByteArrayOutputStream out) {
        out.write(new byte[] {(byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, 0x7F}, 0, 5);
    }

    /** Builds a v1 patch header with the given declared counts. */
    private static ByteArrayOutputStream hostilePatchHeader(int sectionCount, int tableSize) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        FormatIO.writeInt(b, Patch.MAGIC);
        FormatIO.writeInt(b, Patch.FORMAT_VERSION);
        FormatIO.writeInt(b, 0); // flags
        FormatIO.writeInt(b, 0); // data version
        FormatIO.writeInt(b, sectionCount);
        FormatIO.writeInt(b, 0); // block-entity count
        FormatIO.writeInt(b, tableSize);
        FormatIO.writeInt(b, 0); // metadata length
        return b;
    }

    @Test
    void checksumAndFramingErrorsAreRejected() {
        byte[] bytes = samplePatch().serialize();
        // Corrupted checksum.
        byte[] badChecksum = bytes.clone();
        badChecksum[badChecksum.length - 1] ^= (byte) 0xFF;
        expectCode(ErrorCode.E_MALFORMED, badChecksum);
        // Trailing bytes.
        byte[] withTrailer = Arrays.copyOf(bytes, bytes.length + 1);
        expectCode(ErrorCode.E_MALFORMED, withTrailer);
        // Truncated input.
        byte[] truncated = Arrays.copyOf(bytes, bytes.length / 2);
        expectCode(ErrorCode.E_MALFORMED, truncated);
    }

    @Test
    void invertRestoresForwardChanges() {
        int[] refs = refs();
        refs[0] = 0;
        Patch forward = patch(new BlockDescriptor[] {STONE}, sec(0, 0, 0, refs));
        Patch inverse = Patch.invert(forward,
                List.of(new Patch.OldStates(new int[] {0}, new BlockDescriptor[] {AIR})));
        // The inverse is non-KEEP exactly where forward is, carrying the
        // recorded old descriptor.
        assertEquals(0, refAt(inverse, 0, 0, 0, 0));
        assertArrayEquals(new BlockDescriptor[] {AIR}, inverse.descriptorTable());
        // Inverting back with the original state reproduces forward's shape.
        Patch round = Patch.invert(inverse,
                List.of(new Patch.OldStates(new int[] {0}, new BlockDescriptor[] {STONE})));
        assertEquals(0, refAt(round, 0, 0, 0, 0));
        assertArrayEquals(new BlockDescriptor[] {STONE}, round.descriptorTable());
    }

    @Test
    void invertSkipsSectionsWithoutRecordedChanges() {
        int[] refs = refs();
        refs[0] = 0;
        Patch forward = patch(new BlockDescriptor[] {STONE}, sec(0, 0, 0, refs));
        // No-op writes stay out of the inverse: a section whose recorded
        // changes are empty contributes no inverse section (§20.3).
        assertTrue(Patch.invert(forward,
                List.of(new Patch.OldStates(new int[0], new BlockDescriptor[0]))).isEmpty());
        assertTrue(Patch.invert(Patch.empty(), List.of()).isEmpty());
    }

    @Test
    void invertValidationRejections() {
        int[] refs = refs();
        refs[0] = 0;
        Patch forward = patch(new BlockDescriptor[] {STONE}, sec(0, 0, 0, refs));
        int[] refsTwo = refs();
        refsTwo[0] = 0;
        refsTwo[1] = 0;
        Patch forwardTwo = patch(new BlockDescriptor[] {STONE}, sec(0, 0, 0, refsTwo));
        // oldStates count must match the forward section count.
        assertThrows(DeltaException.class, () -> Patch.invert(forward, List.of()));
        assertThrows(DeltaException.class, () -> Patch.invert(Patch.empty(),
                List.of(new Patch.OldStates(new int[] {0}, new BlockDescriptor[] {AIR}))));
        // changedLocals/oldDescriptors length mismatch.
        assertThrows(DeltaException.class, () -> Patch.invert(forward,
                List.of(new Patch.OldStates(new int[] {0, 1}, new BlockDescriptor[] {AIR}))));
        // Local index outside the section.
        assertThrows(DeltaException.class, () -> Patch.invert(forward,
                List.of(new Patch.OldStates(new int[] {SectionDelta.SECTION_VOLUME},
                        new BlockDescriptor[] {AIR}))));
        // changedLocals must be strictly increasing.
        assertThrows(DeltaException.class, () -> Patch.invert(forwardTwo,
                List.of(new Patch.OldStates(new int[] {1, 0},
                        new BlockDescriptor[] {AIR, AIR}))));
        // Position the forward section does not change.
        assertThrows(DeltaException.class, () -> Patch.invert(forward,
                List.of(new Patch.OldStates(new int[] {5}, new BlockDescriptor[] {AIR}))));
    }
}
