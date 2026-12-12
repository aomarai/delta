package com.aomarai.delta.core;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;

/**
 * Shared serialization primitives for core formats (§20.1): fixed-width
 * big-endian ints, bounded unsigned varints for counts and small values, and
 * a bounds-checked reader cursor. Every declared size is validated against
 * hard limits and the remaining input before allocation (§20.1: no parser
 * trusts a declared size). Package-private: format internals, not API.
 */
final class FormatIO {

    /** Hard cap on varint encoding: 5 bytes covers int32. */
    static final int MAX_VARINT_BYTES = 5;

    /** Hard cap on long varint encoding: 10 bytes covers int64. */
    static final int MAX_LONG_VARINT_BYTES = 10;

    static void writeInt(ByteArrayOutputStream out, int value) {
        out.write(value >>> 24);
        out.write(value >>> 16);
        out.write(value >>> 8);
        out.write(value);
    }

    /** Unsigned LEB128; at most {@link #MAX_VARINT_BYTES} bytes for any int. */
    static void writeVarint(ByteArrayOutputStream out, int value) {
        if (value < 0) {
            throw new DeltaException(ErrorCode.E_MALFORMED, "negative count in format: " + value);
        }
        int v = value;
        while (true) {
            if ((v & ~0x7F) == 0) {
                out.write(v);
                return;
            }
            out.write((v & 0x7F) | 0x80);
            v >>>= 7;
        }
    }

    /** Unsigned LEB128 over 64 bits; at most 10 bytes. */
    static void writeLongVarint(ByteArrayOutputStream out, long value) {
        long v = value;
        while (true) {
            if ((v & ~0x7FL) == 0) {
                out.write((int) v);
                return;
            }
            out.write((int) ((v & 0x7F) | 0x80));
            v >>>= 7;
        }
    }

    /** Zigzag-encoded signed long: small-magnitude coordinates stay compact. */
    static void writeSignedLongVarint(ByteArrayOutputStream out, long value) {
        long zigzag = (value << 1) ^ (value >> 63);
        writeLongVarint(out, zigzag);
    }

    /** Appends the §20.1 CRC32 footer (big-endian) over the given payload. */
    static byte[] withCrcFooter(byte[] payload) {
        int checksum = crcOver(payload, 0, payload.length);
        byte[] result = new byte[payload.length + 4];
        System.arraycopy(payload, 0, result, 0, payload.length);
        result[payload.length] = (byte) (checksum >>> 24);
        result[payload.length + 1] = (byte) (checksum >>> 16);
        result[payload.length + 2] = (byte) (checksum >>> 8);
        result[payload.length + 3] = (byte) checksum;
        return result;
    }

    /** CRC32 over data[offset, offset+length) — no copy of the input. */
    static int crcOver(byte[] data, int offset, int length) {
        CRC32 crc = new CRC32();
        crc.update(data, offset, length);
        return (int) crc.getValue();
    }

    static final class Cursor {
        private final byte[] data;
        private int position;

        Cursor(byte[] data) {
            this.data = data;
        }

        boolean atEnd() {
            return position == data.length;
        }

        int readInt() {
            require(4);
            int value = ((data[position] & 0xFF) << 24)
                    | ((data[position + 1] & 0xFF) << 16)
                    | ((data[position + 2] & 0xFF) << 8)
                    | (data[position + 3] & 0xFF);
            position += 4;
            return value;
        }

        int readVarint() {
            int value = 0;
            int shift = 0;
            for (int i = 0; i < MAX_VARINT_BYTES; i++) {
                require(1);
                int b = data[position++];
                int payload = b & 0x7F;
                if (shift == 28 && payload > 0x07) {
                    // A fifth-byte payload above 0x07 overflows int32: the
                    // high bits would silently truncate and alias a different
                    // value, so declared sizes could disagree with the value
                    // used. Reject at the source (§6.4 hostile input).
                    throw new DeltaException(ErrorCode.E_MALFORMED,
                            "varint overflows int32 range");
                }
                value |= payload << shift;
                if ((b & 0x80) == 0) {
                    return value;
                }
                shift += 7;
            }
            throw new DeltaException(ErrorCode.E_MALFORMED, "varint exceeds 5 bytes");
        }

        long readLongVarint() {
            long value = 0;
            int shift = 0;
            for (int i = 0; i < MAX_LONG_VARINT_BYTES; i++) {
                require(1);
                int b = data[position++];
                value |= (long) (b & 0x7F) << shift;
                if ((b & 0x80) == 0) {
                    return value;
                }
                shift += 7;
            }
            throw new DeltaException(ErrorCode.E_MALFORMED, "long varint exceeds 10 bytes");
        }

        long readSignedLongVarint() {
            long v = readLongVarint();
            return (v >>> 1) ^ -(v & 1);
        }

        String readString(int maxBytes) {
            int length = readVarint();
            if (length > maxBytes) {
                throw new DeltaException(ErrorCode.E_TOO_LARGE,
                        "declared string length exceeds cap: " + length);
            }
            if (length > data.length - position) {
                throw new DeltaException(ErrorCode.E_MALFORMED, "string exceeds remaining input");
            }
            String s = new String(data, position, length, StandardCharsets.UTF_8);
            position += length;
            return s;
        }

        byte[] readBytes(int length) {
            require(length);
            byte[] out = new byte[length];
            System.arraycopy(data, position, out, 0, length);
            position += length;
            return out;
        }

        void require(int bytes) {
            if (bytes > data.length - position) {
                throw new DeltaException(ErrorCode.E_MALFORMED, "truncated input");
            }
        }

        /** Advances past {@code bytes} without copying. */
        void skip(int bytes) {
            require(bytes);
            position += bytes;
        }
    }
}
