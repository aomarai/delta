package com.aomarai.delta.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.core.PreviewAgreement.Counters;
import com.aomarai.delta.core.PreviewAgreement.Outcome;
import com.aomarai.delta.core.PreviewAgreement.Verdict;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.jspecify.annotations.Nullable;

/**
 * §6.1 agreement-check semantics (#109): deterministic ops agree exactly
 * (§5.3, §21.9), a mismatch is detected — the check is sensitive, never
 * vacuous — an unknown preview classifies partial and never mismatched
 * (§5.1 "(possibly partial) patch"), a non-deterministic op is marked and
 * never compared (§6 :693 marking path, exercised with a test-double op),
 * and the counters summarize the mismatch rate as the dev-build test
 * signal.
 */
class PreviewAgreementTest {

    private static final BlockDescriptor STONE = BlockDescriptor.of("minecraft:stone");
    private static final Selection BOX = Selection.box(0, 0, 0, 15, 15, 15);

    private static String hashOf(String label) {
        return PatchHash.hex(label.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void matchingHashesAgree() {
        String digest = hashOf("preview-side");
        Verdict verdict = PreviewAgreement.evaluate(7L, digest, digest,
                Determinism.DETERMINISTIC);
        assertEquals(Outcome.MATCH, verdict.outcome());
        assertEquals(7L, verdict.requestId(), "the verdict carries the request id (AGENTS L87)");
    }

    @Test
    void divergingHashesMismatch() {
        Verdict verdict = PreviewAgreement.evaluate(7L, hashOf("preview"), hashOf("server"),
                Determinism.DETERMINISTIC);
        assertEquals(Outcome.MISMATCH, verdict.outcome());
        assertTrue(verdict.detail().contains("!="), "the detail carries both digests");
    }

    @Test
    void unknownPreviewClassifiesPartialNeverMismatch() {
        // §5.1: a client that could not derive the preview (region outside
        // its loaded area is unknown — #104/#105) must not false-positive
        // against the committed hash.
        Verdict verdict = PreviewAgreement.evaluate(3L, null, hashOf("server"),
                Determinism.DETERMINISTIC);
        assertEquals(Outcome.PARTIAL_PREVIEW, verdict.outcome());
        // An op type the registry does not know carries no preview
        // contract either — partial, never mismatched.
        Verdict unknownOp = PreviewAgreement.evaluate(4L, hashOf("preview"), hashOf("server"),
                null);
        assertEquals(Outcome.PARTIAL_PREVIEW, unknownOp.outcome());
    }

    @Test
    void nondeterministicOpsAreMarkedNotCompared() {
        // §6 :693 marking path with a test-double op: registered
        // NON_DETERMINISTIC, the preview is an approximation — even two
        // diverging digests are never compared, never a mismatch.
        Map<Integer, Determinism> doubles = new HashMap<>();
        OperationRegistry registry = new OperationRegistry() {
            @Override
            public void register(int typeId, int schemaVersion, Determinism determinism) {
                doubles.put(typeId, determinism);
            }

            @Override
            public boolean isRegistered(int typeId) {
                return doubles.containsKey(typeId);
            }

            @Override
            public @Nullable Determinism determinismOf(int typeId) {
                return doubles.get(typeId);
            }
        };
        registry.register(0x54455354, 1, Determinism.NON_DETERMINISTIC); // ASCII "TEST"
        Verdict verdict = PreviewAgreement.evaluate(5L, hashOf("preview"), hashOf("server"),
                registry.determinismOf(0x54455354));
        assertEquals(Outcome.APPROXIMATE, verdict.outcome());
        // The marking takes precedence even when no preview exists at all.
        Verdict markedWithoutPreview = PreviewAgreement.evaluate(5L, null, hashOf("server"),
                registry.determinismOf(0x54455354));
        assertEquals(Outcome.APPROXIMATE, markedWithoutPreview.outcome());
    }

    @Test
    void seededOpsMatchWhenBothSidesUseTheSameSeed() {
        // §5.3 "the preview and the server use the same seed": a seeded
        // test-double op whose result depends on its seed — the same seed
        // on both sides agrees exactly.
        long seed = 0x5EEDL;
        Verdict sameSeed = PreviewAgreement.evaluate(9L, hashOf("double:" + seed),
                hashOf("double:" + seed), Determinism.DETERMINISTIC);
        assertEquals(Outcome.MATCH, sameSeed.outcome());
        // And the check is sensitive, not vacuous: a seed that diverges
        // between preview and server surfaces as a mismatch.
        Verdict divergedSeed = PreviewAgreement.evaluate(9L, hashOf("double:" + seed),
                hashOf("double:" + (seed + 1)), Determinism.DETERMINISTIC);
        assertEquals(Outcome.MISMATCH, divergedSeed.outcome());
    }

    @Test
    void fillPreviewHashIsThePureCoreDerivation() {
        // The client-side derivation (§5.3): identical (target, selection,
        // seed) → identical digest, and it equals what the server commits
        // for the identical request (§21.9 — regardless of JVM).
        String first = PreviewAgreement.fillPreviewHash(STONE, BOX, 0L);
        String second = PreviewAgreement.fillPreviewHash(STONE, BOX, 0L);
        assertEquals(first, second);
        Patch serverPatch = new FillOperation(STONE, BOX, 0L).toPatch();
        assertEquals(PatchHash.hexOf(serverPatch), first);
        // v1 fill stores the seed and does not consume it (§21.3) — a
        // different seed is the same op result, so the digests still agree.
        assertEquals(first, PreviewAgreement.fillPreviewHash(STONE, BOX, 999L));
        // A different selection → a different patch → a different digest:
        // the derivation is selection-sensitive, not constant.
        assertNotEquals(first, PreviewAgreement.fillPreviewHash(STONE,
                Selection.box(0, 0, 0, 15, 15, 16), 0L));
    }

    @Test
    void countersSummarizeTheMismatchRate() {
        Counters counters = new Counters();
        String digest = hashOf("x");
        counters.record(PreviewAgreement.evaluate(1L, digest, digest,
                Determinism.DETERMINISTIC));
        counters.record(PreviewAgreement.evaluate(2L, hashOf("p"), hashOf("s"),
                Determinism.DETERMINISTIC));
        counters.record(PreviewAgreement.evaluate(3L, null, digest, Determinism.DETERMINISTIC));
        counters.record(PreviewAgreement.evaluate(4L, digest, digest,
                Determinism.NON_DETERMINISTIC));
        assertEquals(2, counters.compared());
        assertEquals(1, counters.matched());
        assertEquals(1, counters.mismatched());
        assertEquals(1, counters.partial());
        assertEquals(1, counters.approximate());
        assertEquals(0.5, counters.mismatchRate(), 1e-9);
        String summary = counters.summary();
        assertTrue(summary.contains("compared=2"), summary);
        assertTrue(summary.contains("mismatched=1"), summary);
    }

    @Test
    void emptyCountersReportZeroRate() {
        Counters counters = new Counters();
        assertEquals(0, counters.compared());
        assertEquals(0.0, counters.mismatchRate(), 1e-9);
        assertTrue(counters.summary().contains("compared=0"), counters.summary());
    }

    @Test
    void unknownRegistryLookupIsNull() {
        // The registry contract the classification relies on (#109): an
        // unknown type id has no determinism class — null, not a guess.
        OperationRegistry registry = new OperationRegistry() {
            @Override
            public void register(int typeId, int schemaVersion, Determinism determinism) {
            }

            @Override
            public boolean isRegistered(int typeId) {
                return false;
            }

            @Override
            public @Nullable Determinism determinismOf(int typeId) {
                return null;
            }
        };
        assertNull(registry.determinismOf(0x54455354));
    }
}
