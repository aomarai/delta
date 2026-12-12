package com.aomarai.delta.core;

import java.io.ByteArrayOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.zip.CRC32;

/**
 * Content hash of a committed patch (§21.9): the SHA-256 of the patch's
 * serialized bytes — the same artifact the golden fixtures pin. One
 * implementation, two consumers: the fixture tests delegate here so the
 * pinned digests and the live artifacts cannot drift, and the completion
 * wire payload carries {@link #hexOf} so a dev-build client can compare
 * its preview hash against the server's committed patch (§6.1 runtime
 * agreement check, #109).
 *
 * <p>{@link #hexOf(Patch)} streams the §20.3 body through the digest as
 * it is written — the payload is never materialized — and mirrors the
 * §20.1 big-endian CRC32 footer byte-for-byte. Cost is O(1) heap and one
 * pass over the patch bytes (AGENTS L74: no full-size copy on the
 * terminal tick); §26.1 bounds the patch and the digest is one-shot per
 * job.
 *
 * <p>Hex is lowercase — byte-identical to the fixtures' per-digit
 * {@code Character.forDigit} formatting.
 */
public final class PatchHash {

    private static final String ALGORITHM = "SHA-256";

    private PatchHash() {}

    /** Hex SHA-256 of the patch's serialized bytes (§20.3 layout), streamed. */
    public static String hexOf(Patch patch) {
        try {
            MessageDigest digest = MessageDigest.getInstance(ALGORITHM);
            CRC32 crc = new CRC32();
            patch.writeBody(new DigestSink(digest, crc));
            // §20.1 footer: big-endian CRC32 over the body — the same four
            // bytes serialize() appends, fed to the digest without a copy.
            int checksum = (int) crc.getValue();
            digest.update((byte) (checksum >>> 24));
            digest.update((byte) (checksum >>> 16));
            digest.update((byte) (checksum >>> 8));
            digest.update((byte) checksum);
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /** Hex SHA-256 of arbitrary artifact bytes. */
    public static String hex(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance(ALGORITHM);
            return HexFormat.of().formatHex(digest.digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /**
     * Discarding sink that feeds every written byte to the digest and the
     * CRC accumulator. Extends {@link ByteArrayOutputStream} so the
     * existing writers take it unchanged — and its {@code write} overrides
     * drop the {@code IOException} declaration the base class narrows.
     */
    private static final class DigestSink extends ByteArrayOutputStream {

        private final MessageDigest digest;
        private final CRC32 crc;

        DigestSink(MessageDigest digest, CRC32 crc) {
            super(64);
            this.digest = digest;
            this.crc = crc;
        }

        @Override
        public synchronized void write(int b) {
            digest.update((byte) b);
            crc.update(b);
        }

        @Override
        public synchronized void write(byte[] b, int off, int len) {
            digest.update(b, off, len);
            crc.update(b, off, len);
        }
    }
}
