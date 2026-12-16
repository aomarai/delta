package com.aomarai.delta.client.ui.layout;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/**
 * Golden hash fixtures for the §32.15 layout engine (mirrors the core
 * {@code GoldenHashTest} pattern): a canonical dump of the laid-out
 * box tree is pinned by SHA-256 so any geometry change — rounding,
 * stretch, clamp, overflow — is a deliberate, reviewed event.
 * Deterministic pure-integer math makes the digests platform-stable.
 */
class LayoutGoldenTest {

    private static final String FIXTURE_PATH = "/golden/layout-v1.txt";
    private static final int FIXTURE_FORMAT_VERSION = 1;
    private static final String HASH_ALGORITHM = "SHA-256";

    /**
     * Normal mode: every generator's digest must match its fixture.
     * Dump mode ({@code ./gradlew :client:test -PdumpGolden}): prints
     * {@code GOLDEN name=digest} lines instead — the regeneration path
     * when the layout format intentionally changes (same spirit as
     * core's hand-maintained fixture).
     */
    @Test
    void layoutTreesMatchTheirGoldenDigests() throws Exception {
        Map<String, Supplier<LayoutResult>> generators = generators();
        if (Boolean.getBoolean("delta.dumpGolden")) {
            for (Map.Entry<String, Supplier<LayoutResult>> g : generators.entrySet()) {
                System.out.println("GOLDEN " + g.getKey() + "="
                        + sha256Hex(dump(g.getValue().get())
                                .getBytes(StandardCharsets.UTF_8)));
            }
            return;
        }
        Map<String, String> fixtures = loadFixtures();
        assertEquals(fixtures.size(), generators.size(),
                "fixture and generator sets must mirror each other");
        for (Map.Entry<String, Supplier<LayoutResult>> g : generators.entrySet()) {
            String expected = fixtures.get(g.getKey());
            if (expected == null) {
                throw new AssertionError("fixture missing for " + g.getKey());
            }
            assertEquals(expected, sha256Hex(dump(g.getValue().get()).getBytes(
                    StandardCharsets.UTF_8)), "golden drift for " + g.getKey());
        }
    }

    // ---- Generators (tree + measurer + constraints → layout) ----

    private static Map<String, Supplier<LayoutResult>> generators() {
        Map<String, Supplier<LayoutResult>> g = new LinkedHashMap<>();
        g.put("row/fixed-auto-grow", () -> new LayoutEngine().layout(
                rowMixed(), 320, 48, node -> 77));
        g.put("row/measurer-sensitivity", () -> new LayoutEngine().layout(
                rowMixed(), 320, 48, node -> 78));
        g.put("column/grow-remainder", () -> new LayoutEngine().layout(
                LayoutNode.column(4,
                        new LayoutNode.Child(SizeSpec.grow(1, 0, 1000),
                                LayoutNode.leaf()),
                        new LayoutNode.Child(SizeSpec.grow(1, 0, 1000),
                                LayoutNode.leaf()),
                        new LayoutNode.Child(SizeSpec.grow(1, 0, 1000),
                                LayoutNode.leaf())),
                40, 101, node -> 0));
        g.put("nested/mixed-clamp", () -> new LayoutEngine().layout(
                LayoutNode.column(4,
                        new LayoutNode.Child(SizeSpec.grow(1, 0, 1000),
                                LayoutNode.row(4,
                                        new LayoutNode.Child(SizeSpec.auto(0, 100),
                                                LayoutNode.leaf()),
                                        new LayoutNode.Child(SizeSpec.fixed(20),
                                                LayoutNode.leaf()))),
                        new LayoutNode.Child(SizeSpec.auto(10, 30),
                                LayoutNode.leaf())),
                200, 80, node -> 500));
        g.put("overflow/shrink-auto", () -> new LayoutEngine().layout(
                LayoutNode.row(0,
                        new LayoutNode.Child(SizeSpec.auto(0, 100), LayoutNode.leaf()),
                        new LayoutNode.Child(SizeSpec.fixed(20), LayoutNode.leaf())),
                30, 20, node -> 40));
        return g;
    }

    private static LayoutNode rowMixed() {
        return LayoutNode.row(8,
                new LayoutNode.Child(SizeSpec.fixed(64), LayoutNode.leaf()),
                new LayoutNode.Child(SizeSpec.auto(10, 200), LayoutNode.leaf()),
                new LayoutNode.Child(SizeSpec.grow(2, 0, 100), LayoutNode.leaf()));
    }

    // ---- Canonical dump ----

    /**
     * Pre-order boxes as {@code path:x,y,w,h} joined by {@code ;} —
     * root path empty, child segments are 0-based indices. Identity
     * lookup requires unique node instances per tree (tests build
     * fresh trees; sharing nodes across trees would alias).
     */
    static String dump(LayoutResult result) {
        StringBuilder sb = new StringBuilder();
        dumpInto(result, result.root().node(), "", sb);
        return sb.toString();
    }

    private static void dumpInto(LayoutResult result, LayoutNode node, String path,
            StringBuilder sb) {
        if (sb.length() > 0) {
            sb.append(';');
        }
        LayoutBox box = result.boxOf(node);
        sb.append(path).append(':').append(box.x()).append(',').append(box.y())
                .append(',').append(box.width()).append(',').append(box.height());
        List<LayoutNode.Child> children = node.children();
        for (int i = 0; i < children.size(); i++) {
            dumpInto(result, children.get(i).node(),
                    path.isEmpty() ? String.valueOf(i) : path + "/" + i, sb);
        }
    }

    // ---- Fixture loading (core GoldenHashTest format) ----

    private static Map<String, String> loadFixtures() throws Exception {
        Map<String, String> entries = new LinkedHashMap<>();
        int formatVersion = -1;
        String algorithm = null;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                Objects.requireNonNull(
                        LayoutGoldenTest.class.getResourceAsStream(FIXTURE_PATH),
                        "missing golden fixture " + FIXTURE_PATH),
                StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                String t = line.strip();
                if (t.isEmpty() || t.startsWith("#")) {
                    if (t.startsWith("# format:")) {
                        formatVersion = Integer.parseInt(t.substring(9).strip());
                    } else if (t.startsWith("# algorithm:")) {
                        algorithm = t.substring(12).strip();
                    }
                    continue;
                }
                int eq = t.lastIndexOf('=');
                if (eq <= 0) {
                    throw new AssertionError("bad fixture line: " + line);
                }
                entries.put(t.substring(0, eq), t.substring(eq + 1));
            }
        }
        assertEquals(FIXTURE_FORMAT_VERSION, formatVersion,
                "unknown fixture format version");
        assertEquals("sha-256", algorithm, "unknown hash algorithm");
        return entries;
    }

    static String sha256Hex(byte[] data) throws NoSuchAlgorithmException {
        byte[] digest = MessageDigest.getInstance(HASH_ALGORITHM).digest(data);
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }
}
