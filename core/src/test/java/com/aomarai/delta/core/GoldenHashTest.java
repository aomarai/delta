package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/**
 * Golden hash fixtures for every operation and shape (§21.9, issue #26):
 * each fixture pins the SHA-256 of a serialized artifact (fill outputs,
 * delta composition outputs) so a hash change is a deliberate, reviewed
 * event — the fixture-file diff is the review surface. Fixtures run on all
 * OSes in CI (the {@code golden-hash-tests} matrix job), which is how
 * cross-platform determinism is verified: identical seed + input must
 * produce identical bytes on every platform.
 *
 * <p>The fixture format and hash algorithm are versioned per §20.1: the
 * fixture declares {@code format: 1} and {@code algorithm: sha-256}; an
 * unknown version or algorithm is a hard failure, and changing the digest
 * scheme requires bumping the fixture format.
 */
class GoldenHashTest {

    private static final String FIXTURE_PATH = "/golden/operations-v1.txt";
    private static final int FIXTURE_FORMAT_VERSION = 1;
    private static final String HASH_ALGORITHM = "SHA-256";

    static String sha256Hex(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance(HASH_ALGORITHM);
            StringBuilder sb = new StringBuilder();
            for (byte b : digest.digest(data)) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static byte[] fill(BlockDescriptor target, Selection selection, long seed) {
        return new FillOperation(target, selection, seed).toPatch().serialize();
    }

    private static byte[] compose(Patch a, Patch b) {
        return Patch.compose(a, b).serialize();
    }

    /**
     * Every operation × shape fixture: name -> artifact bytes. Names are
     * stable identifiers; the fixture file mirrors them one-to-one.
     */
    public static Map<String, Supplier<byte[]>> generators() {
        Map<String, Supplier<byte[]>> g = new LinkedHashMap<>();
        BlockDescriptor stone = BlockDescriptor.of("minecraft:stone");
        BlockDescriptor dirt = BlockDescriptor.of("minecraft:dirt", "snowy", "false");

        // Fill × box.
        g.put("fill/box/single-section/seed=1",
                () -> fill(stone, Selection.box(0, 0, 0, 15, 15, 15), 1));
        g.put("fill/box/straddling-negative/seed=2",
                () -> fill(stone, Selection.box(-17, 40, -8, 5, 77, 3), 2));
        g.put("fill/box/single-block/seed=3",
                () -> fill(stone, Selection.box(3, 3, 3, 3, 3, 3), 3));
        g.put("fill/box/wide-flat/seed=4",
                () -> fill(stone, Selection.box(-64, -64, -64, 64, -64, 64), 4));

        // Fill × sphere.
        g.put("fill/sphere/radius-zero/seed=5",
                () -> fill(stone, Selection.sphere(0, 0, 0, 0), 5));
        g.put("fill/sphere/straddling/seed=6",
                () -> fill(stone, Selection.sphere(8, 8, 8, 20), 6));
        g.put("fill/sphere/large/seed=7",
                () -> fill(stone, Selection.sphere(0, 0, 0, 60), 7));

        // Delta composition (patch-level op output): boxes, sphere, empty,
        // repeated. compose(a, a) must equal a byte-exactly for canonical
        // fills; compose(a, empty) must equal a.
        Patch a = new FillOperation(stone, Selection.box(0, 0, 0, 15, 15, 15), 1)
                .toPatch();
        Patch b = new FillOperation(dirt, Selection.box(16, 0, 0, 31, 15, 15), 2)
                .toPatch();
        g.put("compose/disjoint-boxes/seed=8", () -> compose(a, b));
        g.put("compose/overlapping-boxes/seed=9", () -> compose(
                new FillOperation(stone, Selection.box(0, 0, 0, 15, 15, 15), 1).toPatch(),
                new FillOperation(dirt, Selection.box(8, 8, 8, 23, 23, 23), 2).toPatch()));
        g.put("compose/box-and-sphere/seed=10", () -> compose(
                new FillOperation(stone, Selection.box(0, 0, 0, 31, 15, 15), 1).toPatch(),
                new FillOperation(dirt, Selection.sphere(16, 8, 8, 12), 2).toPatch()));
        g.put("compose/with-empty/seed=11", () -> compose(a, Patch.empty()));
        g.put("compose/repeated/seed=12", () -> compose(a,
                new FillOperation(stone, Selection.box(0, 0, 0, 15, 15, 15), 2)
                        .toPatch()));
        // Fill-parameter wire format (§20.4): the request bytes a client
        // sends for a fill op — pinned for cross-platform determinism
        // (§17.13) and format stability (§20.1).
        g.put("fillparams/plain/seed=0",
                () -> FillParameters.of(stone).toBytes());
        return g;
    }

    /**
     * Parses the versioned fixture: header declares format and algorithm,
     * entries are {@code name=digest} (digest is the last '=' field; names
     * may contain '=' themselves, e.g. {@code seed=1}).
     */
    private static Map<String, String> loadFixtures() {
        Map<String, String> entries = new LinkedHashMap<>();
        int formatVersion = -1;
        String algorithm = null;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                Objects.requireNonNull(
                        GoldenHashTest.class.getResourceAsStream(FIXTURE_PATH),
                        "missing golden fixture " + FIXTURE_PATH),
                StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                String t = line.strip();
                if (t.isEmpty()) {
                    continue;
                }
                if (t.startsWith("#")) {
                    String h = t.substring(1).strip();
                    if (h.startsWith("format:")) {
                        formatVersion = Integer.parseInt(h.substring(7).strip());
                    } else if (h.startsWith("algorithm:")) {
                        algorithm = h.substring(10).strip();
                    }
                    continue;
                }
                int eq = t.lastIndexOf('=');
                if (eq <= 0 || eq == t.length() - 1) {
                    throw new DeltaException(ErrorCode.E_MALFORMED,
                            "bad fixture line: " + t);
                }
                String name = t.substring(0, eq);
                String digest = t.substring(eq + 1);
                if (!digest.matches("[0-9a-f]{64}")) {
                    throw new DeltaException(ErrorCode.E_MALFORMED,
                            "digest is not lowercase SHA-256 hex: " + digest);
                }
                if (entries.put(name, digest) != null) {
                    throw new DeltaException(ErrorCode.E_MALFORMED,
                            "duplicate fixture name: " + name);
                }
            }
        } catch (IOException e) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "unreadable golden fixture: " + e.getMessage());
        }
        if (formatVersion != FIXTURE_FORMAT_VERSION) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "unsupported fixture format version: " + formatVersion);
        }
        if (!HASH_ALGORITHM.equalsIgnoreCase(algorithm)) {
            throw new DeltaException(ErrorCode.E_MALFORMED,
                    "unsupported fixture hash algorithm: " + algorithm);
        }
        return entries;
    }

    @Test
    void fixturesMatchLiveArtifacts() {
        Map<String, String> fixtures = loadFixtures();
        Map<String, String> live = new TreeMap<>();
        generators().forEach((name, gen) -> live.put(name, sha256Hex(gen.get())));
        // Bidirectional: a fixture without a generator, or a generator
        // without a fixture, fails here — coverage of ops × shapes stays
        // honest.
        assertEquals(new TreeMap<>(fixtures), live,
                "golden fixture mismatch — a digest change is a deliberate, "
                        + "reviewed event (§21.9); update the fixture in the "
                        + "same PR that intentionally changes the output");
    }
}
