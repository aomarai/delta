package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * Block reference model tests (#128 acceptance, §33.4): the grammar
 * (all four kinds + malformed forms), canonical serialization
 * (game block-state string style, order-independent pair sorting),
 * round trips, wildcard semantics, the caps, and the
 * missing-preservation rule — an unknown reference is data that
 * survives serialization untouched, never dropped silently.
 *
 * <p>Property style follows {@link CorePropertyTest}: seeded
 * generators (fixed origin XOR the spec-defined hashCode of the
 * property name), zero new dependencies, reproducible from the seed
 * alone (§21.9).
 */
class BlockReferenceTest {

    private static final long SEED_ORIGIN = 0x444C544BL;

    private static final int TRIALS = 150;

    private static final String[] NAMES = {
        "minecraft:stone", "minecraft:oak_stairs", "mymod:widget", "delta:gadget"};
    private static final String[] KEYS = {"facing", "half", "waterlogged", "powered"};
    private static final String[] VALUES = {"north", "south", "bottom", "top", "true", "false",
        "3"};
    private static final String[] WILDCARDABLE = {"north", "bottom", "true", "*"};

    private static Random seeded(String property) {
        return new Random(SEED_ORIGIN ^ property.hashCode());
    }

    private static DeltaException parseFailure(String text) {
        DeltaException thrown = assertThrows(DeltaException.class,
                () -> BlockReference.parse(text));
        return thrown;
    }

    @Test
    void parsesEveryKind() {
        BlockReference bare = BlockReference.parse("minecraft:stone");
        BlockReference.Exact bareExact = assertInstanceOf(BlockReference.Exact.class, bare);
        assertEquals(0, bareExact.descriptor().propertyCount());

        // Shuffled pair order still yields the canonical (sorted) exact.
        BlockReference shuffled = BlockReference.parse(
                "minecraft:oak_stairs[waterlogged=false,facing=north,shape=straight,half=bottom]");
        BlockReference.Exact exact = assertInstanceOf(BlockReference.Exact.class, shuffled);
        assertArrayEquals(new String[] {"facing", "half", "shape", "waterlogged"},
                exact.descriptor().propertyKeys());
        assertEquals("minecraft:oak_stairs[facing=north,half=bottom,shape=straight,"
                + "waterlogged=false]", exact.serialize());

        BlockReference.Tag tag = assertInstanceOf(BlockReference.Tag.class,
                BlockReference.parse("#delta:tags/forbidden"));
        assertEquals("delta:tags/forbidden", tag.tagKey());
        assertEquals("#delta:tags/forbidden", tag.serialize());

        BlockReference.Constrained constrained = assertInstanceOf(BlockReference.Constrained.class,
                BlockReference.parse("minecraft:oak_stairs[shape=*,facing=north]"));
        assertArrayEquals(new String[] {"facing", "shape"}, constrained.keys());
        assertArrayEquals(new String[] {"north", "*"}, constrained.values());

        BlockReference.NamespaceMask mask = assertInstanceOf(BlockReference.NamespaceMask.class,
                BlockReference.parse("somemod:*"));
        assertEquals("somemod", mask.namespace());
        assertEquals("somemod:*", mask.serialize());
    }

    @Test
    void serializeRoundTripsEveryKind() {
        String[] texts = {
                "minecraft:stone",
                "minecraft:oak_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]",
                "#minecraft:planks",
                "minecraft:oak_stairs[facing=north,shape=*]",
                "minecraft:*",
        };
        for (String text : texts) {
            BlockReference reference = BlockReference.parse(text);
            assertEquals(text, reference.serialize());
            // Round trip: the serialization parses back to an equal
            // reference that re-serializes identically (§20.2 stable
            // identity; §21.9 determinism).
            BlockReference reparsed = BlockReference.parse(reference.serialize());
            assertEquals(reference, reparsed);
            assertEquals(reference.serialize(), reparsed.serialize());
        }
    }

    @Test
    void fullyConstrainedSerializesAsExactAndParsesBackAsExact() {
        // Documented normalization: a constrained reference with no
        // wildcards is a full state string — resolution yields the same
        // single state either way (§33.4 grammar).
        BlockReference constrained = BlockReference.Constrained.of("minecraft:glass",
                "broken", "false");
        assertEquals("minecraft:glass[broken=false]", constrained.serialize());
        BlockReference reparsed = BlockReference.parse(constrained.serialize());
        assertInstanceOf(BlockReference.Exact.class, reparsed);
        assertEquals(constrained.serialize(), reparsed.serialize());
    }

    @Test
    void pairOrderNeverAffectsSerialization() {
        // Property-style: every permutation of the same constraint set
        // produces identical bytes (canonical sorted keys, §20.2).
        String[][] orders = {
            {"facing", "north", "half", "bottom"},
            {"half", "bottom", "facing", "north"},
            {"facing", "north", "half", "bottom", "facing", "north"},
        };
        String expected = "minecraft:oak_stairs[facing=north,half=bottom]";
        for (String[] order : orders) {
            if (order.length == 4) {
                assertEquals(expected,
                        BlockReference.Constrained.of("minecraft:oak_stairs", order)
                                .serialize());
            }
        }
        // The duplicate-pair order still serializes deterministically
        // (duplicates keep input order, mirroring BlockDescriptor.of).
        assertEquals("minecraft:oak_stairs[facing=north,facing=north,half=bottom]",
                BlockReference.Constrained.of("minecraft:oak_stairs", orders[2]).serialize());
        // And an exact reference built from shuffled pairs matches.
        assertEquals(expected,
                new BlockReference.Exact(
                        BlockDescriptor.of("minecraft:oak_stairs", "half", "bottom", "facing",
                                "north"))
                        .serialize());
    }

    @Test
    void malformedFormsThrowTypedErrors() {
        String[] malformed = {
                "",                       // empty
                "stone",                  // no namespace
                ":path",                  // empty namespace
                "ns:path:extra",          // second colon
                "NS:upper",               // case is never folded
                "ns space:path",          // whitespace
                "#tag",                   // tag without a namespace
                "#:path",                 // tag with an empty namespace
                "#ns:path:extra",         // tag with a second colon
                "ns:*:*",                 // mask namespace contains a colon
                "ns:path[",               // unclosed bracket
                "ns:path]",               // stray closer
                "ns:path[]",              // empty constraints
                "ns:[k=v]",               // empty path
                "ns:path[k]",             // value-less property
                "ns:path[k=]",            // empty value
                "ns:path[=v]",            // empty key
                "ns:path[k=v,junk]",      // value-less property in a list
                "ns:path[k=v]]",          // trailing closer
                "[k=v]",                  // no name
                "ns:path[a=b|c=d]",       // '|' is not pair syntax
        };
        for (String text : malformed) {
            DeltaException thrown = parseFailure(text);
            assertEquals(ErrorCode.E_MALFORMED, thrown.code(), "expected malformed: " + text);
        }
        // Hostile size: bounded before any split allocates (hard rule 4).
        DeltaException tooLong = parseFailure("minecraft:" + "a".repeat(5000));
        assertEquals(ErrorCode.E_TOO_LARGE, tooLong.code());
    }

    @Test
    void capsMirrorTheDescriptorLimits() {
        assertEquals(ErrorCode.E_TOO_LARGE,
                assertThrows(DeltaException.class,
                        () -> BlockReference.parse("minecraft:" + "a".repeat(300))).code());
        StringBuilder manyPairs = new StringBuilder("minecraft:oak_stairs[");
        for (int i = 0; i < BlockDescriptor.MAX_PROPERTIES + 2; i++) {
            if (i > 0) {
                manyPairs.append(',');
            }
            manyPairs.append("k").append(i).append("=v");
        }
        manyPairs.append(']');
        assertEquals(ErrorCode.E_TOO_LARGE,
                assertThrows(DeltaException.class,
                        () -> BlockReference.parse(manyPairs.toString())).code());
        assertEquals(ErrorCode.E_TOO_LARGE, assertThrows(DeltaException.class,
                () -> BlockReference.parse("minecraft:oak_stairs[k=" + "v".repeat(100) + "]"))
                .code());
        assertEquals(ErrorCode.E_TOO_LARGE,
                assertThrows(DeltaException.class,
                        () -> BlockReference.parse("a".repeat(100) + ":*")).code());
    }

    @Test
    void wildcardsBelongToConstrainedOnly() {
        // Exact construction rejects wildcard values: they would parse
        // back as a different kind (round-trip integrity).
        assertEquals(ErrorCode.E_MALFORMED, assertThrows(DeltaException.class,
                () -> new BlockReference.Exact(
                        BlockDescriptor.of("minecraft:stone", "powered", "*")))
                .code());
        // Embedded wildcards are malformed even in constrained position;
        // only the whole-value "*" is the unconstrained marker.
        assertEquals(ErrorCode.E_MALFORMED, assertThrows(DeltaException.class,
                () -> BlockReference.Constrained.of("minecraft:oak_stairs", "shape", "a*b"))
                .code());
        assertEquals(ErrorCode.E_MALFORMED,
                parseFailure("minecraft:oak_stairs[shape=west*]").code());
        // A lone "*" is the unconstrained marker.
        BlockReference.Constrained any = assertInstanceOf(BlockReference.Constrained.class,
                BlockReference.parse("minecraft:oak_stairs[facing=*,half=*,shape=*,"
                        + "waterlogged=*]"));
        assertArrayEquals(new String[] {"*", "*", "*", "*"}, any.values());
    }

    @Test
    void constraintsAreStoredNotCombinations() {
        // §33.4 :4931-4932 — the reference stores the constraint set,
        // never the expanded state combinations: 4 constraints here,
        // not the 80 states oak_stairs has.
        BlockReference.Constrained constrained = assertInstanceOf(
                BlockReference.Constrained.class,
                BlockReference.parse("minecraft:oak_stairs[facing=north,shape=*]"));
        assertEquals(2, constrained.keys().length);
        assertTrue(constrained.serialize().contains("*"));
    }

    @Test
    void missingReferencesArePreservedNeverDropped() {
        // §33.4 :4929-4930 / §20.2: a block from a mod that is not
        // installed is data — every kind round-trips the unknown
        // namespace byte-identically; the model never consults a
        // registry, so nothing can silently drop it.
        String[] unknown = {
                "mymod:not_installed",
                "mymod:widget[facing=north]",
                "mymod:widget[shape=*]",
                "#mymod:tags/gone",
                "mymod:*",
        };
        for (String text : unknown) {
            BlockReference reference = BlockReference.parse(text);
            assertEquals(text, reference.serialize());
            assertEquals(reference, BlockReference.parse(reference.serialize()));
            assertTrue(reference.serialize().contains("mymod"),
                    "unknown namespace must survive: " + text);
        }
    }

    @Test
    void seededRoundTripProperty() {
        // Property law (§33.4 + §21.9): for every generated reference —
        // any kind, any pair order, wildcards included — serialization
        // is canonical (order-independent), deterministic, and parses
        // back to an equal reference.
        Random random = seeded("BlockReferenceRoundTrip");
        List<BlockReference> generated = new ArrayList<>(TRIALS);
        for (int trial = 0; trial < TRIALS; trial++) {
            String name = NAMES[random.nextInt(NAMES.length)];
            int kind = random.nextInt(4);
            if (kind == 0) {
                generated.add(new BlockReference.Exact(BlockDescriptor.of(name)));
            } else if (kind == 1) {
                generated.add(new BlockReference.Exact(
                        BlockDescriptor.of(name, randomPairs(random, false))));
            } else if (kind == 2) {
                String[] pairs = randomPairs(random, true);
                // At least one wildcard, or the parse would (by design)
                // normalize a full state string back to Exact.
                int wildcardAt = random.nextInt(pairs.length / 2);
                pairs[2 * wildcardAt + 1] = "*";
                generated.add(BlockReference.Constrained.of(name, pairs));
            } else {
                generated.add(random.nextBoolean()
                        ? new BlockReference.Tag(name)
                        : new BlockReference.NamespaceMask(
                                name.substring(0, name.indexOf(':'))));
            }
        }
        for (BlockReference reference : generated) {
            String once = reference.serialize();
            String twice = reference.serialize();
            assertEquals(once, twice, "serialization must be deterministic");
            BlockReference reparsed = BlockReference.parse(once);
            assertEquals(reference, reparsed, "round trip must be lossless: " + once);
            assertEquals(once, reparsed.serialize(), "canonical bytes must be stable: " + once);
        }
    }

    /** Random shuffled key/value pairs; wildcards come from the pool when allowed. */
    private static String[] randomPairs(Random random, boolean allowWildcards) {
        int count = 1 + random.nextInt(4);
        String[] pool = allowWildcards ? WILDCARDABLE : VALUES;
        String[] pairs = new String[count * 2];
        for (int i = 0; i < count; i++) {
            pairs[2 * i] = KEYS[random.nextInt(KEYS.length)];
            pairs[2 * i + 1] = pool[random.nextInt(pool.length)];
        }
        // Shuffle pair order: serialization must canonicalize it away.
        for (int i = pairs.length - 2; i >= 2; i -= 2) {
            int j = 2 * random.nextInt((i / 2) + 1);
            for (int k = 0; k < 2; k++) {
                String tmp = pairs[i + k];
                pairs[i + k] = pairs[j + k];
                pairs[j + k] = tmp;
            }
        }
        return pairs;
    }
}
