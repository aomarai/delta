package com.aomarai.delta.core;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Content hash of a committed patch (§21.9): the SHA-256 of the patch's
 * serialized bytes — the same artifact the golden fixtures pin. One
 * implementation, two consumers: the fixture tests delegate here so the
 * pinned digests and the live artifacts cannot drift, and the completion
 * wire payload carries {@link #hexOf} so a dev-build client can compare
 * its preview hash against the server's committed patch (§6.1 runtime
 * agreement check, #109).
 *
 * <p>Hex is lowercase — byte-identical to the fixtures' per-digit
 * {@code Character.forDigit} formatting.
 */
public final class PatchHash {

    private static final String ALGORITHM = "SHA-256";

    private PatchHash() {}

    /** Hex SHA-256 of the patch's serialized bytes (§20.3 layout). */
    public static String hexOf(Patch patch) {
        return hex(patch.serialize());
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
}
