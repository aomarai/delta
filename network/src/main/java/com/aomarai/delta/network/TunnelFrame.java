package com.aomarai.delta.network;

import org.jspecify.annotations.NullMarked;

/**
 * Tunnel framing (M13, #240): loader-neutral framing — a flags
 * byte first (FIRST/LAST/COMPRESSED), then a payload. Messages
 * under 256 bytes go raw (no compression flag set); larger
 * payloads carry the compression flag. Zstd at the default level
 * is the compression codec (the codec lives in the transport;
 * the framer only marks it).
 */
@NullMarked
public final class TunnelFrame {

    public static final int FLAG_FIRST = 1;
    public static final int FLAG_LAST = 2;
    public static final int FLAG_COMPRESSED = 4;

    /** Raw payloads under this size skip compression. */
    public static final int RAW_THRESHOLD = 256;

    private TunnelFrame() {}

    /** Encode one frame: flags byte + payload. */
    public static byte[] encode(byte[] payload, boolean first, boolean last,
            boolean compressed) {
        int flags = (first ? FLAG_FIRST : 0) | (last ? FLAG_LAST : 0)
                | (compressed ? FLAG_COMPRESSED : 0);
        byte[] out = new byte[payload.length + 1];
        out[0] = (byte) flags;
        System.arraycopy(payload, 0, out, 1, payload.length);
        return out;
    }

    /** Split {@code data} into frames of at most {@code maxFrame} payload bytes. */
    public static java.util.List<byte[]> split(byte[] data, int maxFrame, boolean compressed) {
        if (maxFrame < 1) {
            throw new IllegalArgumentException("maxFrame must be >= 1");
        }
        java.util.List<byte[]> frames = new java.util.ArrayList<>();
        int offset = 0;
        while (offset < data.length) {
            int len = Math.min(maxFrame, data.length - offset);
            byte[] chunk = java.util.Arrays.copyOfRange(data, offset, offset + len);
            boolean first = offset == 0;
            boolean last = offset + len >= data.length;
            frames.add(encode(chunk, first, last, compressed));
            offset += len;
        }
        if (data.length == 0) {
            frames.add(encode(new byte[0], true, true, compressed));
        }
        return frames;
    }

    /** Decode one frame into its payload and flags. */
    public record Decoded(byte[] payload, int flags) {
        public boolean first() {
            return (flags & FLAG_FIRST) != 0;
        }

        public boolean last() {
            return (flags & FLAG_LAST) != 0;
        }

        public boolean compressed() {
            return (flags & FLAG_COMPRESSED) != 0;
        }
    }

    public static Decoded decode(byte[] frame) {
        if (frame.length < 1) {
            throw new IllegalArgumentException("empty frame");
        }
        return new Decoded(java.util.Arrays.copyOfRange(frame, 1, frame.length), frame[0]);
    }
}
