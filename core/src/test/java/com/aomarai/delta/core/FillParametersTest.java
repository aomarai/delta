package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/**
 * Fill-parameter codec unit tests (§20.4 wire format, §22.6 typed errors):
 * round trips, strict-at-end decoding, caps enforced before allocation, and
 * byte-level determinism. Registry-dependent resolution lives server-side
 * and is proven by the dev-world harness + #48, not here.
 */
class FillParametersTest {

    private static final FillParameters PLAIN =
            FillParameters.of(BlockDescriptor.of("minecraft:stone"));

    private static void expectCode(ErrorCode code, Runnable r) {
        DeltaException e = assertThrows(DeltaException.class, r::run);
        assertEquals(code, e.code());
    }

    private static void writeString(ByteArrayOutputStream out, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        FormatIO.writeVarint(out, bytes.length);
        out.write(bytes, 0, bytes.length);
    }

    @Test
    void roundTripsPlainDescriptor() {
        FillParameters parsed = FillParameters.parse(PLAIN.toBytes());
        assertEquals(PLAIN, parsed);
        assertEquals("minecraft:stone", parsed.target().name());
        assertEquals(0, parsed.target().propertyCount());
    }

    @Test
    void roundTripsDescriptorWithProperties() {
        FillParameters params =
                FillParameters.of(BlockDescriptor.of("minecraft:dirt", "snowy", "false"));
        assertEquals(params, FillParameters.parse(params.toBytes()));
    }

    @Test
    void encodingIsDeterministicAndOrderIndependent() {
        assertArrayEquals(PLAIN.toBytes(), PLAIN.toBytes());
        // Canonical pair order: the same property set declared in a
        // different input order encodes byte-identically.
        FillParameters first = FillParameters.of(
                BlockDescriptor.of("minecraft:dirt", "snowy", "false", "layer", "0"));
        FillParameters second = FillParameters.of(
                BlockDescriptor.of("minecraft:dirt", "layer", "0", "snowy", "false"));
        assertArrayEquals(first.toBytes(), second.toBytes());
    }

    @Test
    void rejectsWrongSchemaVersion() {
        byte[] bytes = PLAIN.toBytes();
        bytes[0] = 2; // big-endian int32: 0x02000001 != SCHEMA_VERSION
        expectCode(ErrorCode.E_MALFORMED, () -> FillParameters.parse(bytes));
    }

    @Test
    void rejectsEveryTruncation() {
        byte[] bytes = PLAIN.toBytes();
        for (int cut = 0; cut < bytes.length; cut++) {
            byte[] truncated = Arrays.copyOf(bytes, cut);
            expectCode(ErrorCode.E_MALFORMED, () -> FillParameters.parse(truncated));
        }
    }

    @Test
    void rejectsTrailingBytes() {
        byte[] bytes = Arrays.copyOf(PLAIN.toBytes(), PLAIN.toBytes().length + 1);
        expectCode(ErrorCode.E_MALFORMED, () -> FillParameters.parse(bytes));
    }

    @Test
    void rejectsOverlongName() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        FormatIO.writeInt(out, FillParameters.SCHEMA_VERSION);
        FormatIO.writeVarint(out, BlockDescriptor.MAX_NAME_BYTES + 44);
        expectCode(ErrorCode.E_TOO_LARGE, () -> FillParameters.parse(out.toByteArray()));
    }

    @Test
    void rejectsTooManyProperties() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        FormatIO.writeInt(out, FillParameters.SCHEMA_VERSION);
        writeString(out, "minecraft:stone");
        FormatIO.writeVarint(out, BlockDescriptor.MAX_PROPERTIES + 1);
        expectCode(ErrorCode.E_TOO_LARGE, () -> FillParameters.parse(out.toByteArray()));
    }

    @Test
    void rejectsNegativePropertyCount() {
        // 0x7F << 28 lands in the sign bit: the 5-byte varint form can go
        // negative; the codec must reject, not allocate.
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        FormatIO.writeInt(out, FillParameters.SCHEMA_VERSION);
        writeString(out, "minecraft:stone");
        out.write(new byte[] {(byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, 0x7F}, 0, 5);
        expectCode(ErrorCode.E_MALFORMED, () -> FillParameters.parse(out.toByteArray()));
    }

    @Test
    void rejectsOverlongPropertyString() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        FormatIO.writeInt(out, FillParameters.SCHEMA_VERSION);
        writeString(out, "minecraft:stone");
        FormatIO.writeVarint(out, 1); // one property pair follows
        FormatIO.writeVarint(out, BlockDescriptor.MAX_PROPERTY_BYTES + 1);
        expectCode(ErrorCode.E_TOO_LARGE, () -> FillParameters.parse(out.toByteArray()));
    }
}
