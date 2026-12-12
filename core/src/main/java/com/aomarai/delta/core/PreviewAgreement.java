package com.aomarai.delta.core;

import java.util.Objects;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * The §6.1 dev-build agreement check: "compare the client's preview hash
 * with the server's patch hash and log mismatches" — the mismatch rate is
 * "a test signal" (§6 :691-694, #109). Pure verdict logic: no logging, no
 * world access, no MC types. The caller (the dev-build harness today, the
 * client editor runtime once client-driven ops exist) supplies the hashes
 * and the determinism class, and does the structured logging carrying the
 * request id (AGENTS L87).
 *
 * <p>Both sides derive the preview through the same pure core path
 * (§5.3): the client runs {@link FillOperation#toPatch()} over the
 * request's (target, selection, seed) and digests it with
 * {@link PatchHash#hexOf}; the server commits the patch its own pipeline
 * derived from the identical request bytes. For a deterministic op the
 * digests must be equal — golden-hash stable regardless of seed or JVM
 * (§21.9).
 *
 * <p>Classification (§6 :693, §5.1):
 * <ul>
 *   <li>{@link Determinism#NON_DETERMINISTIC} — never compared: the
 *       preview is an approximation and the UI says so
 *       ({@link Outcome#APPROXIMATE});</li>
 *   <li>no preview derivable — unknown region (§5.1 "(possibly partial)
 *       patch": ops reading outside the client's loaded area mark regions
 *       unknown, #104/#105) or an op type the registry does not know —
 *       {@link Outcome#PARTIAL_PREVIEW}, never a mismatch, so partial
 *       previews cannot false-positive;</li>
 *   <li>otherwise the digests decide: {@link Outcome#MATCH} or
 *       {@link Outcome#MISMATCH} — {@link Counters} summarizes the rate.</li>
 * </ul>
 */
@NullMarked
public final class PreviewAgreement {

    /** How one op's preview stood against the committed result (§6.1). */
    public enum Outcome {
        /** The preview hash equals the committed patch hash. */
        MATCH,
        /** A derivable preview disagreed — the dev-build mismatch signal. */
        MISMATCH,
        /** No preview to compare (unknown region / unknown op): a partial outcome, not a mismatch (§5.1). */
        PARTIAL_PREVIEW,
        /** Op marked non-deterministic (§6 :693): preview approximate, never compared; the UI says so. */
        APPROXIMATE
    }

    /**
     * One op's verdict. {@code detail} is dev-log text — never
     * player-facing §22.7 text; for a mismatch it carries the two digests
     * (evidence, never block payloads).
     */
    public record Verdict(long requestId, Outcome outcome, String detail) {

        public Verdict {
            Objects.requireNonNull(detail, "detail");
        }
    }

    private PreviewAgreement() {}

    /**
     * Compares one completed op. {@code previewHash} is {@code null} when
     * the client could not derive a preview; {@code determinism} is
     * {@code null} for an op type the registry does not know — both
     * classify partial, never mismatched. {@code serverHash} is the
     * committed patch's digest from the completion payload (§20.5).
     */
    public static Verdict evaluate(long requestId, @Nullable String previewHash,
            String serverHash, @Nullable Determinism determinism) {
        Objects.requireNonNull(serverHash, "serverHash");
        if (determinism == Determinism.NON_DETERMINISTIC) {
            return new Verdict(requestId, Outcome.APPROXIMATE,
                    "op marked non-deterministic; preview approximate, not compared");
        }
        if (previewHash == null || determinism == null) {
            return new Verdict(requestId, Outcome.PARTIAL_PREVIEW,
                    "preview not derivable (unknown region or unknown op); partial outcome");
        }
        if (previewHash.equals(serverHash)) {
            return new Verdict(requestId, Outcome.MATCH,
                    "preview hash equals committed patch hash");
        }
        return new Verdict(requestId, Outcome.MISMATCH,
                "preview hash " + previewHash + " != committed patch hash " + serverHash);
    }

    /**
     * The client-side preview hash for a fill op (§5.3): the same pure
     * derivation the client editor runs — (target, selection, seed)
     * through {@link FillOperation#toPatch()} into {@link PatchHash}.
     * A deterministic op's digest equals what the server commits for the
     * identical request (§21.9).
     */
    public static String fillPreviewHash(BlockDescriptor target, Selection selection, long seed) {
        return PatchHash.hexOf(new FillOperation(target, selection, seed).toPatch());
    }

    /**
     * Rate counters for the §6.1 test signal ("log mismatch rates in dev
     * builds as a test signal"): one verdict per op event — never an inner
     * loop (AGENTS L87). Single-threaded caller: the dev check runs where
     * the completion payload is consumed.
     */
    public static final class Counters {

        private int matched;
        private int mismatched;
        private int partial;
        private int approximate;

        /** Folds one verdict in; a match counts as compared-and-equal. */
        public void record(Verdict verdict) {
            Objects.requireNonNull(verdict, "verdict");
            switch (verdict.outcome()) {
                case MATCH -> matched++;
                case MISMATCH -> mismatched++;
                case PARTIAL_PREVIEW -> partial++;
                case APPROXIMATE -> approximate++;
            }
        }

        /** Ops that were compared ({@code MATCH + MISMATCH}) — the rate's denominator. */
        public int compared() {
            return matched + mismatched;
        }

        public int matched() {
            return matched;
        }

        public int mismatched() {
            return mismatched;
        }

        public int partial() {
            return partial;
        }

        public int approximate() {
            return approximate;
        }

        /** Mismatch rate over compared ops; {@code 0.0} when nothing was compared. */
        public double mismatchRate() {
            return compared() == 0 ? 0.0 : (double) mismatched / compared();
        }

        /** Structured summary payload: counts plus rate — no block data. */
        public String summary() {
            return "compared=" + compared() + " matched=" + matched
                    + " mismatched=" + mismatched + " partial=" + partial
                    + " approximate=" + approximate
                    + " mismatchRate=" + String.format("%.4f", mismatchRate());
        }
    }
}
