package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/**
 * {@link ReplaceParameters} wire contract (#150, §20.4): the fill
 * descriptor encoding applied twice — from-mask, then to-palette. Strict
 * boundary: every truncation, trailing byte, overlong declaration, or
 * schema mismatch is a typed rejection (§22.6), never a raw error or an
 * allocation against a hostile length.
 */
class ReplaceParametersTest {

    private static final ReplaceParameters PLAIN = ReplaceParameters.of(
            BlockDescriptor.of("minecraft:stone"),
            BlockDescriptor.of("minecraft:gold_block"));

    @Test
    void roundTripsPlainDescriptors() {
        ReplaceParameters params = ReplaceParameters.of(
                BlockDescriptor.of("minecraft:stone"),
                BlockDescriptor.of("minecraft:dirt"));
        assertEquals(params, ReplaceParameters.parse(params.toBytes()));
    }

    @Test
    void roundTripsDescriptorsWithProperties() {
        ReplaceParameters params = ReplaceParameters.of(
                BlockDescriptor.of("minecraft:stone", "snowy", "false"),
                BlockDescriptor.of("minecraft:gold_block"));
        assertEquals(params, ReplaceParameters.parse(params.toBytes()));
        // Both descriptors carry pairs: position on the wire, never
        // inferred — each side decodes independently.
        ReplaceParameters both = ReplaceParameters.of(
                BlockDescriptor.of("minecraft:dirt", "layer", "0"),
                BlockDescriptor.of("minecraft:grass_block", "snowy", "true"));
        assertEquals(both, ReplaceParameters.parse(both.toBytes()));
    }

    @Test
    void encodingIsDeterministicAndOrderIndependent() {
        assertArrayEquals(PLAIN.toBytes(), PLAIN.toBytes());
        // Canonical pair order: the same pair set declared in a different
        // input order encodes byte-identically — for both descriptors.
        ReplaceParameters first = ReplaceParameters.of(
                BlockDescriptor.of("minecraft:stone", "snowy", "false", "layer", "0"),
                BlockDescriptor.of("minecraft:dirt", "powered", "true"));
        ReplaceParameters second = ReplaceParameters.of(
                BlockDescriptor.of("minecraft:stone", "layer", "0", "snowy", "false"),
                BlockDescriptor.of("minecraft:dirt", "powered", "true"));
        assertArrayEquals(first.toBytes(), second.toBytes());
    }

    @Test
    void fromAndToAreNotInterchangeable() {
        // from encodes first on the wire: swapping the pair changes the
        // artifact, so a parse can never silently invert mask and target.
        byte[] a = PLAIN.toBytes();
        byte[] b = ReplaceParameters.of(PLAIN.to(), PLAIN.from()).toBytes();
        assertTrue(!Arrays.equals(a, b), "from/to must not encode identically");
        ReplaceParameters parsed = ReplaceParameters.parse(a);
        assertEquals(PLAIN.from(), parsed.from());
        assertEquals(PLAIN.to(), parsed.to());
    }

    @Test
    void rejectsWrongSchemaVersion() {
        byte[] bytes = PLAIN.toBytes();
        bytes[0] = 2; // big-endian int32: 0x02000001 != SCHEMA_VERSION
        expectCode(ErrorCode.E_MALFORMED, () -> ReplaceParameters.parse(bytes));
    }

    @Test
    void rejectsEveryTruncation() {
        byte[] bytes = PLAIN.toBytes();
        for (int cut = 0; cut < bytes.length; cut++) {
            byte[] truncated = Arrays.copyOf(bytes, cut);
            expectCode(ErrorCode.E_MALFORMED, () -> ReplaceParameters.parse(truncated));
        }
    }

    @Test
    void rejectsTrailingBytes() {
        byte[] bytes = Arrays.copyOf(PLAIN.toBytes(), PLAIN.toBytes().length + 1);
        expectCode(ErrorCode.E_MALFORMED, () -> ReplaceParameters.parse(bytes));
    }

    @Test
    void rejectsOverlongName() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        FormatIO.writeInt(out, ReplaceParameters.SCHEMA_VERSION);
        FormatIO.writeVarint(out, BlockDescriptor.MAX_NAME_BYTES + 44);
        expectCode(ErrorCode.E_TOO_LARGE, () -> ReplaceParameters.parse(out.toByteArray()));
    }

    @Test
    void rejectsTooManyProperties() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        FormatIO.writeInt(out, ReplaceParameters.SCHEMA_VERSION);
        writeString(out, "minecraft:stone");
        FormatIO.writeVarint(out, BlockDescriptor.MAX_PROPERTIES + 1);
        expectCode(ErrorCode.E_TOO_LARGE, () -> ReplaceParameters.parse(out.toByteArray()));
    }

    @Test
    void rejectsNegativePropertyCount() {
        // 0x7F << 28 lands in the sign bit: the 5-byte varint form can go
        // negative; the codec must reject, not allocate.
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        FormatIO.writeInt(out, ReplaceParameters.SCHEMA_VERSION);
        writeString(out, "minecraft:stone");
        out.write(new byte[] {(byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, 0x7F}, 0, 5);
        expectCode(ErrorCode.E_MALFORMED, () -> ReplaceParameters.parse(out.toByteArray()));
    }

    @Test
    void rejectsOverlongPropertyString() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        FormatIO.writeInt(out, ReplaceParameters.SCHEMA_VERSION);
        writeString(out, "minecraft:stone");
        FormatIO.writeVarint(out, 1); // one property pair follows
        FormatIO.writeVarint(out, BlockDescriptor.MAX_PROPERTY_BYTES + 1);
        expectCode(ErrorCode.E_TOO_LARGE, () -> ReplaceParameters.parse(out.toByteArray()));
    }

    private static void expectCode(ErrorCode code, Runnable r) {
        DeltaException thrown = assertThrows(DeltaException.class, r::run);
        assertEquals(code, thrown.code());
    }

    private static void writeString(ByteArrayOutputStream out, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        FormatIO.writeVarint(out, bytes.length);
        out.write(bytes, 0, bytes.length);
    }
}
