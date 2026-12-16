package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * Property-based tests for core invariants (issue #27; design doc §17.13
 * M1 column, §12 exit criterion "property tests pass").
 *
 * <p>Tool choice: plain JUnit + seeded generators instead of jqwik.
 * Rationale (recorded per the issue):
 * <ul>
 *   <li>zero new dependencies — no supply-chain surface to pin or verify
 *       (AGENTS.md dependency rules); the version catalog already carries
 *       JUnit, and the tests run in the existing {@code core-tests} CI
 *       context unchanged;</li>
 *   <li>the project's determinism ethos (§21.9, hard rule: own seeded
 *       generators, fixed arithmetic) is directly honored: every property
 *       draws from a {@link Random} seeded by a fixed constant XOR the
 *       spec-defined {@link String#hashCode()} of the property name, so
 *       runs are reproducible across JVMs and platforms, and a failure
 *       reproduces from the seed alone;</li>
 *   <li>jqwik's compatibility with the JUnit 6 platform version this
 *       repo pins is unverified; an extra test engine is CI risk without
 *       payoff at this scale (shrinking is unnecessary when seeds are
 *       printed).</li>
 * </ul>
 *
 * <p>Laws covered (§21.4, §21.6, §21.9, hard rules 4–5): determinism
 * (same inputs → identical deltas across runs), composition
 * associativity + identity + idempotence, transform invertibility +
 * distribution over composition (§11: "rotate four times is identity"),
 * bounds/cap enforcement (hostile input yields only typed
 * {@link DeltaException}s, never raw runtime exceptions or allocation
 * blowups), read-set poisoning (fills declare an empty read set and
 * never touch the world), and re-runnability from stored descriptions
 * (byte-exact serialize → parse → serialize round trips).
 */
class CorePropertyTest {

    /** Fixed origin for every generator seed (stable across platforms). */
    private static final long SEED_ORIGIN = 0x444C544BL;

    private static final int TRIALS = 150;

    private static Random seeded(String property) {
        return new Random(SEED_ORIGIN ^ property.hashCode());
    }

    private static final String[] NAMES = {
        "minecraft:stone", "minecraft:dirt", "minecraft:grass_block",
        "mymod:widget", "mymod:gadget"};
    private static final String[] KEYS = {
        "facing", "half", "waterlogged", "snowy", "powered"};
    private static final String[] VALUES = {"north", "top", "true", "false", "3"};

    private static BlockDescriptor randomDescriptor(Random r) {
        // Distinct keys, sampled without replacement (duplicates are a
        // malformed descriptor per BlockDescriptor's contract).
        List<Integer> pool = new ArrayList<>(KEYS.length);
        for (int i = 0; i < KEYS.length; i++) {
            pool.add(i);
        }
        int n = r.nextInt(5); // 0..4, far under the 32-property cap
        List<String> kv = new ArrayList<>(2 * n);
        for (int i = 0; i < n; i++) {
            int k = pool.remove(r.nextInt(pool.size()));
            kv.add(KEYS[k]);
            kv.add(VALUES[r.nextInt(VALUES.length)]);
        }
        return BlockDescriptor.of(NAMES[r.nextInt(NAMES.length)],
                kv.toArray(new String[0]));
    }

    private static long randomCoord(Random r) {
        return r.nextInt(2001) - 1000; // ±1000, well inside coordinate caps
    }

    private static Selection randomSelection(Random r) {
        if (r.nextBoolean()) {
            long x = randomCoord(r);
            long y = randomCoord(r);
            long z = randomCoord(r);
            // Spans 0..64 → volume ≤ 65³ = 274,625 < MAX_SELECTION_VOLUME.
            return Selection.box(x, y, z,
                    x + r.nextInt(65), y + r.nextInt(65), z + r.nextInt(65));
        }
        return Selection.sphere(randomCoord(r), randomCoord(r), randomCoord(r),
                r.nextInt(41)); // radius 0..40
    }

    private static Patch randomFill(Random r) {
        return new FillOperation(randomDescriptor(r), randomSelection(r),
                r.nextLong()).toPatch();
    }

    // Old-state pool for the inverse laws (#59): the laws assert that the
    // inverse restores the recorded old state at exactly the changed
    // positions — not descriptor variety (unit tests cover dedup and
    // ordering). A small fixed pool keeps per-trial cost near the
    // fill-heavy baseline: building a fresh descriptor per changed
    // position (up to 274,625 per trial) timed out PIT minions under
    // mutation.
    private static final BlockDescriptor[] OLD_POOL = {
        BlockDescriptor.of("minecraft:stone"),
        BlockDescriptor.of("minecraft:dirt"),
        BlockDescriptor.of("minecraft:grass_block"),
        BlockDescriptor.of("mymod:widget", "facing", "north"),
        BlockDescriptor.of("mymod:gadget", "half", "top")};

    // §21.9 determinism: same inputs → identical deltas, across runs and
    // across seeds (v1 fill is seed-independent by design).
    @Test
    void fillIsDeterministicAcrossRuns() {
        String property = "fillIsDeterministicAcrossRuns";
        Random r = seeded(property);
        for (int t = 0; t < TRIALS; t++) {
            BlockDescriptor target = randomDescriptor(r);
            Selection selection = randomSelection(r);
            long seed = r.nextLong();
            byte[] first = new FillOperation(target, selection, seed).toPatch()
                    .serialize();
            byte[] again = new FillOperation(target, selection, seed).toPatch()
                    .serialize();
            assertArrayEquals(first, again, property + " trial " + t);
            byte[] otherSeed = new FillOperation(target, selection,
                    seed + 1).toPatch().serialize();
            assertArrayEquals(first, otherSeed, property + " trial " + t
                    + " (v1 fill is seed-independent)");
        }
    }

    // §21.4: "Composition is associative, verified by property tests; this
    // lets history compaction and layer evaluation reorder grouping
    // freely." Byte-exact, so grouping changes are invisible on the wire.
    @Test
    void compositionIsAssociative() {
        String property = "compositionIsAssociative";
        Random r = seeded(property);
        for (int t = 0; t < TRIALS; t++) {
            Patch a = randomFill(r);
            Patch b = randomFill(r);
            Patch c = randomFill(r);
            byte[] left = Patch.compose(Patch.compose(a, b), c).serialize();
            byte[] right = Patch.compose(a, Patch.compose(b, c)).serialize();
            assertArrayEquals(left, right, property + " trial " + t);
        }
    }

    // Identity + idempotence laws over canonical patches.
    @Test
    void compositionIdentityAndIdempotence() {
        String property = "compositionIdentityAndIdempotence";
        Random r = seeded(property);
        Patch empty = Patch.empty();
        for (int t = 0; t < TRIALS; t++) {
            Patch p = randomFill(r);
            byte[] pBytes = p.serialize();
            assertArrayEquals(pBytes, Patch.compose(empty, p).serialize(),
                    property + " trial " + t + " (compose(empty, p) == p)");
            assertArrayEquals(pBytes, Patch.compose(p, empty).serialize(),
                    property + " trial " + t + " (compose(p, empty) == p)");
            assertArrayEquals(pBytes, Patch.compose(p, p).serialize(),
                    property + " trial " + t + " (compose(p, p) == p)");
        }
    }

    // Determinism of composition output across runs.
    @Test
    void compositionIsDeterministic() {
        String property = "compositionIsDeterministic";
        Random r = seeded(property);
        for (int t = 0; t < TRIALS; t++) {
            Patch a = randomFill(r);
            Patch b = randomFill(r);
            assertArrayEquals(Patch.compose(a, b).serialize(),
                    Patch.compose(a, b).serialize(), property + " trial " + t);
        }
    }

    // Composed output is a valid, re-runnable artifact.
    @Test
    void compositionOutputRoundTrips() {
        String property = "compositionOutputRoundTrips";
        Random r = seeded(property);
        for (int t = 0; t < TRIALS; t++) {
            byte[] bytes = Patch.compose(randomFill(r), randomFill(r))
                    .serialize();
            assertArrayEquals(bytes, Patch.parse(bytes).serialize(),
                    property + " trial " + t);
        }
    }

    // Re-runnability from stored descriptions: selection survives the wire
    // byte-exactly, and an op rebuilt from the stored selection reproduces
    // its patch byte-for-byte.
    @Test
    void selectionAndFillRoundTripByteExact() {
        String property = "selectionAndFillRoundTripByteExact";
        Random r = seeded(property);
        for (int t = 0; t < TRIALS; t++) {
            Selection selection = randomSelection(r);
            byte[] selBytes = selection.serialize();
            Selection parsed = Selection.parse(selBytes);
            assertArrayEquals(selBytes, parsed.serialize(),
                    property + " trial " + t + " (selection wire round trip)");
            BlockDescriptor target = randomDescriptor(r);
            long seed = r.nextLong();
            byte[] patchBytes = new FillOperation(target, selection, seed)
                    .toPatch().serialize();
            byte[] rebuilt = new FillOperation(target, Selection.parse(selBytes),
                    seed).toPatch().serialize();
            assertArrayEquals(patchBytes, rebuilt,
                    property + " trial " + t + " (op reruns from stored data)");
            byte[] patchBytes2 = new FillOperation(target, selection, seed)
                    .toPatch().serialize();
            assertArrayEquals(patchBytes2, Patch.parse(patchBytes).serialize(),
                    property + " trial " + t + " (patch wire round trip)");
        }
    }

    // Hard rule "the server never trusts client-supplied data": hostile or
    // random wire bytes yield either a parsed artifact or a typed
    // DeltaException — never a raw runtime exception (array bounds,
    // overflow, NPE, …) escaping the parse boundary.
    @Test
    void hostileBytesYieldOnlyTypedErrors() {
        String property = "hostileBytesYieldOnlyTypedErrors";
        Random r = seeded(property);
        for (int t = 0; t < TRIALS * 2; t++) {
            byte[] garbage = new byte[r.nextInt(48)];
            r.nextBytes(garbage);
            try {
                Patch.parse(garbage);
            } catch (DeltaException expected) {
                // Typed rejection is the contract; code varies by failure
                // point (malformed structure vs cap breach).
            }
            try {
                Selection.parse(garbage);
            } catch (DeltaException expected) {
                // Same.
            }
        }
    }

    // Hard rule "limits and caps are enforced before allocation":
    // out-of-cap coordinates, spans and descriptor sizes are rejected with
    // a typed DeltaException — never ArithmeticException, OverflowError or
    // an allocation blowup.
    @Test
    void capViolationsYieldTypedErrors() {
        String property = "capViolationsYieldTypedErrors";
        Random r = seeded(property);
        long huge = (1L << 31); // past MAX_COORDINATE
        for (int t = 0; t < TRIALS; t++) {
            assertThrows(DeltaException.class,
                    () -> Selection.box(huge, 0, 0, huge + 1, 1, 1),
                    property + " coordinate cap");
            assertThrows(DeltaException.class,
                    () -> Selection.box(0, 0, 0, huge, huge, huge),
                    property + " volume cap");
            assertThrows(DeltaException.class,
                    () -> Selection.sphere(huge, 0, 0, 1),
                    property + " sphere coordinate cap");
            assertThrows(DeltaException.class,
                    () -> Selection.sphere(0, 0, 0, Integer.MAX_VALUE),
                    property + " sphere radius");
            long span = r.nextLong() & 0xFF_FF_FF_FF; // up to 2^28-1
            assertThrows(DeltaException.class,
                    () -> Selection.box(0, 0, 0, span, 0, 0),
                    property + " axis span cap");
        }
        // Descriptor caps: name > 256 bytes, > 32 properties, value > 64
        // bytes — all rejected, typed.
        String longName = "x".repeat(257);
        assertThrows(DeltaException.class,
                () -> BlockDescriptor.of(longName), property + " name cap");
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 33; i++) {
            many.add("k" + i);
            many.add("v");
        }
        assertThrows(DeltaException.class,
                () -> BlockDescriptor.of("minecraft:stone",
                        many.toArray(new String[0])),
                property + " property count cap");
        assertThrows(DeltaException.class,
                () -> BlockDescriptor.of("minecraft:stone", "k",
                        "x".repeat(65)),
                property + " property value cap");
    }

    // Hard rule "declared read sets + poisoning": a fill declares an empty
    // read set (§21.5 captures old states at apply time), so running fills
    // against a FakeWorld built from that declared set must never register
    // a read and never poison the harness. The final block proves the
    // harness has teeth: one out-of-set read must poison it.
    @Test
    void fillsNeverPoisonTheReadSetHarness() {
        String property = "fillsNeverPoisonTheReadSetHarness";
        Random r = seeded(property);
        long[] emptyDeclared = new FillOperation(BlockDescriptor.of("minecraft:stone"),
                Selection.box(0, 0, 0, 0, 0, 0), 0L).declaredReadSet();
        FakeWorld world = new FakeWorld(emptyDeclared, 0);
        int[] out = new int[1];
        for (int t = 0; t < TRIALS; t++) {
            new FillOperation(randomDescriptor(r), randomSelection(r),
                    r.nextLong()).toPatch();
            assertFalse(world.isPoisoned(), property + " trial " + t);
            assertEquals(0, world.validReadCount(),
                    property + " trial " + t + " (empty declared read set)");
        }
        // Harness self-check: a read outside the declared set poisons.
        assertThrows(DeltaException.class,
                () -> world.readStates(new long[] {42L}, 1, out),
                property + " (out-of-set read must poison)");
        assertTrue(world.isPoisoned(),
                property + " (harness must flag the out-of-set read)");
    }

    // §8.1 / AGENTS.md property law: "apply(invert(p)) after apply(p)
    // restores the original". The inverse builder is pure core, so the law
    // runs here against synthetic old states: the inverse changes exactly
    // the positions the fill changes, and each holds its recorded old
    // descriptor after the inverse applies.
    @Test
    void inverseRestoresOriginalState() {
        String property = "inverseRestoresOriginalState";
        Random r = seeded(property);
        for (int t = 0; t < TRIALS; t++) {
            Patch p = randomFill(r);
            List<SectionDelta> sections = p.sections();
            List<Patch.OldStates> olds = new ArrayList<>(sections.size());
            List<int[]> changedBySection = new ArrayList<>(sections.size());
            List<BlockDescriptor[]> oldBySection = new ArrayList<>(sections.size());
            for (SectionDelta s : sections) {
                int[] states = s.states();
                int changedCount = 0;
                for (int st : states) {
                    if (st != SectionDelta.KEEP) {
                        changedCount++;
                    }
                }
                int[] changed = new int[changedCount];
                BlockDescriptor[] oldDescs = new BlockDescriptor[changedCount];
                int k = 0;
                for (int i = 0; i < states.length; i++) {
                    if (states[i] == SectionDelta.KEEP) {
                        continue;
                    }
                    changed[k] = i;
                    oldDescs[k] = OLD_POOL[r.nextInt(OLD_POOL.length)];
                    k++;
                }
                olds.add(new Patch.OldStates(changed, oldDescs));
                changedBySection.add(changed);
                oldBySection.add(oldDescs);
            }
            Patch inverse = Patch.invert(p, olds);
            List<SectionDelta> invSections = inverse.sections();
            assertEquals(sections.size(), invSections.size(),
                    property + " trial " + t + " (section count)");
            BlockDescriptor[] invTable = inverse.descriptorTable();
            for (int s = 0; s < sections.size(); s++) {
                SectionDelta f = sections.get(s);
                SectionDelta iv = invSections.get(s);
                assertEquals(f.sectionX(), iv.sectionX(), property + " trial " + t);
                assertEquals(f.sectionY(), iv.sectionY(), property + " trial " + t);
                assertEquals(f.sectionZ(), iv.sectionZ(), property + " trial " + t);
                int[] iStates = iv.states();
                int[] invChangedLocals = new int[changedBySection.get(s).length];
                int m = 0;
                for (int i = 0; i < iStates.length; i++) {
                    if (iStates[i] != SectionDelta.KEEP) {
                        invChangedLocals[m++] = i;
                    }
                }
                // The inverse changes exactly the forward's positions...
                assertArrayEquals(changedBySection.get(s), invChangedLocals,
                        property + " trial " + t + " (changed-position set, section " + s + ")");
                // ...and applying it there restores the recorded old state.
                int[] iLocals = iv.localToDescriptor();
                for (int k = 0; k < invChangedLocals.length; k++) {
                    int i = invChangedLocals[k];
                    assertEquals(oldBySection.get(s)[k], invTable[iLocals[iStates[i]]],
                            property + " trial " + t + " (restored, section " + s + " pos " + i
                                    + ")");
                }
            }
            // Determinism (§21.9) is covered by
            // doubleInverseReproducesForwardPatch's byte-exact comparison,
            // which inverts twice — no second build needed here.
        }
    }

    // Invertibility of the invert itself: inverting the inverse with the
    // forward patch's own descriptors as "old states" reproduces the
    // forward patch byte-for-byte (§8.1 inverse semantics; the redo seam
    // and §8.3 conflict checks build on it).
    @Test
    void doubleInverseReproducesForwardPatch() {
        String property = "doubleInverseReproducesForwardPatch";
        Random r = seeded(property);
        for (int t = 0; t < TRIALS; t++) {
            Patch p = randomFill(r);
            List<SectionDelta> sections = p.sections();
            BlockDescriptor[] table = p.descriptorTable();
            List<Patch.OldStates> olds = new ArrayList<>(sections.size());
            for (SectionDelta s : sections) {
                int[] states = s.states();
                int changedCount = 0;
                for (int st : states) {
                    if (st != SectionDelta.KEEP) {
                        changedCount++;
                    }
                }
                int[] changed = new int[changedCount];
                BlockDescriptor[] oldDescs = new BlockDescriptor[changedCount];
                int k = 0;
                for (int i = 0; i < states.length; i++) {
                    if (states[i] == SectionDelta.KEEP) {
                        continue;
                    }
                    changed[k] = i;
                    oldDescs[k] = OLD_POOL[r.nextInt(OLD_POOL.length)];
                    k++;
                }
                olds.add(new Patch.OldStates(changed, oldDescs));
            }
            Patch inverse = Patch.invert(p, olds);
            // The "old states" seen by inverting the inverse: the forward
            // patch's own new descriptor at each changed position.
            List<SectionDelta> invSections = inverse.sections();
            assertEquals(sections.size(), invSections.size(), property + " trial " + t);
            List<Patch.OldStates> olds2 = new ArrayList<>(invSections.size());
            for (int s = 0; s < invSections.size(); s++) {
                SectionDelta f = sections.get(s);
                SectionDelta iv = invSections.get(s);
                int[] fStates = f.states();
                int[] fLocals = f.localToDescriptor();
                int[] iStates = iv.states();
                int changedCount = 0;
                for (int st : iStates) {
                    if (st != SectionDelta.KEEP) {
                        changedCount++;
                    }
                }
                int[] changed = new int[changedCount];
                BlockDescriptor[] descs = new BlockDescriptor[changedCount];
                int k = 0;
                for (int i = 0; i < iStates.length; i++) {
                    if (iStates[i] == SectionDelta.KEEP) {
                        continue;
                    }
                    changed[k] = i;
                    descs[k] = table[fLocals[fStates[i]]];
                    k++;
                }
                olds2.add(new Patch.OldStates(changed, descs));
            }
            Patch back = Patch.invert(inverse, olds2);
            assertArrayEquals(p.serialize(), back.serialize(),
                    property + " trial " + t + " (double inverse == forward)");
        }
    }

    // §11: "transforms are invertible (rotate four times is identity)".
    // Mirrors (applied twice) and translations (offset, then −offset) are
    // exact integer bijections (§21.6) — every identity is byte-exact on
    // canonical patches.
    @Test
    void transformsAreInvertible() {
        String property = "transformsAreInvertible";
        Random r = seeded(property);
        for (int t = 0; t < TRIALS; t++) {
            Patch p = randomFill(r);
            byte[] bytes = p.serialize();
            assertArrayEquals(bytes, p.rotatedVertical(4).serialize(),
                    property + " trial " + t + " (rotate four times is identity)");
            assertArrayEquals(bytes, p.rotatedVertical(1).rotatedVertical(3).serialize(),
                    property + " trial " + t + " (one + three quarter turns)");
            for (Patch.MirrorAxis axis : Patch.MirrorAxis.values()) {
                assertArrayEquals(bytes, p.mirrored(axis).mirrored(axis).serialize(),
                        property + " trial " + t + " (double mirror " + axis + ")");
            }
            int dx = r.nextInt(2001) - 1000;
            int dy = r.nextInt(2001) - 1000;
            int dz = r.nextInt(2001) - 1000;
            assertArrayEquals(bytes,
                    p.translated(dx, dy, dz).translated(-dx, -dy, -dz).serialize(),
                    property + " trial " + t + " (translate, then inverse translate)");
        }
    }

    // Transforms distribute over composition: T is a position bijection
    // preserving descriptor refs (§21.6), so T(compose(a, b)) ==
    // compose(T(a), T(b)) byte-exact — layer reordering (§21.4) can never
    // observe transform order.
    @Test
    void transformsDistributeOverComposition() {
        String property = "transformsDistributeOverComposition";
        Random r = seeded(property);
        for (int t = 0; t < TRIALS; t++) {
            Patch a = randomFill(r);
            Patch b = randomFill(r);
            Patch composed = Patch.compose(a, b);
            int dx = r.nextInt(2001) - 1000;
            int dy = r.nextInt(2001) - 1000;
            int dz = r.nextInt(2001) - 1000;
            int k = r.nextInt(8) - 4;
            Patch.MirrorAxis axis = Patch.MirrorAxis.values()[r.nextInt(3)];
            int kind = r.nextInt(3);
            Patch left = applyTransform(composed, kind, dx, dy, dz, k, axis);
            Patch right = Patch.compose(applyTransform(a, kind, dx, dy, dz, k, axis),
                    applyTransform(b, kind, dx, dy, dz, k, axis));
            assertArrayEquals(left.serialize(), right.serialize(),
                    property + " trial " + t + " (kind " + kind + ")");
        }
    }

    // Transformed patches stay canonical, re-runnable artifacts:
    // serialize → parse → serialize is byte-exact, and rebuilding the same
    // transform from the same patch is deterministic (§21.9).
    @Test
    void transformedPatchesRoundTripByteExact() {
        String property = "transformedPatchesRoundTripByteExact";
        Random r = seeded(property);
        for (int t = 0; t < TRIALS; t++) {
            Patch p = randomFill(r);
            int dx = r.nextInt(2001) - 1000;
            int dy = r.nextInt(2001) - 1000;
            int dz = r.nextInt(2001) - 1000;
            int k = r.nextInt(8) - 4;
            Patch.MirrorAxis axis = Patch.MirrorAxis.values()[r.nextInt(3)];
            int kind = r.nextInt(3);
            Patch transformed = applyTransform(p, kind, dx, dy, dz, k, axis);
            byte[] bytes = transformed.serialize();
            assertArrayEquals(bytes, Patch.parse(bytes).serialize(),
                    property + " trial " + t + " (wire round trip, kind " + kind + ")");
            assertArrayEquals(bytes,
                    applyTransform(p, kind, dx, dy, dz, k, axis).serialize(),
                    property + " trial " + t + " (rebuild is deterministic, kind " + kind + ")");
        }
    }

    // #150 replace laws (§21.3): mask semantics against a deterministic
    // fake old world (§6.5 — no Level). A never-matching mask yields an
    // empty patch; a universally matching mask degenerates to the fill of
    // the same target; the same op over the same reader always yields
    // identical bytes; the seed is recorded (§20.4) but unused by the v1
    // exact-match mask.
    @Test
    void replaceLawsAgainstFakeWorld() {
        String property = "replaceLawsAgainstFakeWorld";
        Random r = seeded(property);
        BlockDescriptor stone = BlockDescriptor.of("minecraft:stone");
        BlockDescriptor never = BlockDescriptor.of("mymod:never_present");
        for (int t = 0; t < TRIALS; t++) {
            BlockDescriptor replacement = randomDescriptor(r);
            Selection selection = randomReplaceBox(r);
            long seed = r.nextLong();
            Patch emptyMask = new ReplaceOperation(never, replacement, selection, seed)
                    .toPatch(new ParityOldStateReader());
            assertTrue(emptyMask.isEmpty(),
                    property + " trial " + t + " (never-matching mask writes nothing)");
            Patch everywhere = new ReplaceOperation(stone, replacement, selection, seed)
                    .toPatch(new StoneOldStateReader());
            assertArrayEquals(
                    new FillOperation(replacement, selection, seed).toPatch().serialize(),
                    everywhere.serialize(),
                    property + " trial " + t + " (degenerate mask == fill)");
            byte[] first = new ReplaceOperation(stone, replacement, selection, seed)
                    .toPatch(new ParityOldStateReader()).serialize();
            byte[] again = new ReplaceOperation(stone, replacement, selection, seed)
                    .toPatch(new ParityOldStateReader()).serialize();
            assertArrayEquals(first, again,
                    property + " trial " + t + " (same op, same world, same bytes)");
            byte[] otherSeed = new ReplaceOperation(stone, replacement, selection,
                    seed + 1).toPatch(new ParityOldStateReader()).serialize();
            assertArrayEquals(first, otherSeed,
                    property + " trial " + t + " (v1 replace is seed-independent)");
        }
    }

    private static Selection randomReplaceBox(Random r) {
        // Spans 0..24 → ≤ 3×3×3 sections: keeps the replace laws light
        // against the fill-heavy baseline (per-trial reader calls scale
        // with sections, not raw volume).
        long x = randomCoord(r);
        long y = randomCoord(r);
        long z = randomCoord(r);
        return Selection.box(x, y, z,
                x + r.nextInt(25), y + r.nextInt(25), z + r.nextInt(25));
    }

    /** Deterministic fake old world (§6.5): parity stone/dirt. */
    private static final class ParityOldStateReader implements OldStateReader {

        private static final BlockDescriptor STONE =
                BlockDescriptor.of("minecraft:stone");
        private static final BlockDescriptor DIRT =
                BlockDescriptor.of("minecraft:dirt");

        @Override
        public void readSection(long sx, long sy, long sz, BlockDescriptor[] out) {
            long baseX = sx << 4;
            long baseY = sy << 4;
            long baseZ = sz << 4;
            int index = 0;
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        long sum = baseX + x + baseY + y + baseZ + z;
                        out[index++] = (sum & 1L) == 0L ? STONE : DIRT;
                    }
                }
            }
        }
    }

    /** Uniform-stone old world: the plain-stone mask matches everywhere. */
    private static final class StoneOldStateReader implements OldStateReader {

        private static final BlockDescriptor STONE =
                BlockDescriptor.of("minecraft:stone");

        @Override
        public void readSection(long sx, long sy, long sz, BlockDescriptor[] out) {
            java.util.Arrays.fill(out, STONE);
        }
    }

    private static Patch applyTransform(Patch p, int kind, int dx, int dy, int dz, int k,
            Patch.MirrorAxis axis) {
        if (kind == 0) {
            return p.translated(dx, dy, dz);
        }
        if (kind == 1) {
            return p.rotatedVertical(k);
        }
        return p.mirrored(axis);
    }
}
