package com.aomarai.delta.server.dev;

import com.aomarai.delta.BlockStateResolver;
import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.Determinism;
import com.aomarai.delta.core.FillOperation;
import com.aomarai.delta.core.FillParameters;
import com.aomarai.delta.core.PatchHash;
import com.aomarai.delta.core.PreviewAgreement;
import com.aomarai.delta.core.PreviewAgreement.Counters;
import com.aomarai.delta.core.PreviewAgreement.Verdict;
import com.aomarai.delta.core.Selection;
import com.aomarai.delta.network.C2SOpRequest;
import com.aomarai.delta.network.DeltaProtocol;
import com.aomarai.delta.network.S2COpCompleted;
import com.aomarai.delta.network.S2COpRejected;
import com.aomarai.delta.server.OpPipeline;
import com.aomarai.delta.server.PolicySubject;
import com.aomarai.delta.server.ServerOperations;
import com.aomarai.delta.server.SimpleOperationRegistry;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

/**
 * §6.1 dev-build agreement proof (#109): "compare the client's preview
 * hash with the server's patch hash and log mismatches" — the M5 exit
 * criterion's runtime check (§12: "Preview matches result on deterministic
 * ops in test worlds"). Deterministic fill ops run through the real apply
 * pipeline on a headless dev world; the committed patch hash is consumed
 * from the completion payload (the same wire object a client consumes,
 * §20.5/#107); the client-side preview hash is derived through the same
 * pure core path the client editor runs (§5.3,
 * {@link PreviewAgreement#fillPreviewHash}); {@link PreviewAgreement}
 * classifies the pair. Every verdict is one structured log line carrying
 * the request id (AGENTS L87 — never block payloads), and the run ends
 * with the rate summary (§6.1: the mismatch rate is the test signal).
 *
 * <p>Legs:
 * <ol>
 *   <li><b>deterministic</b> — a fill at seed 0 through the real pipeline;
 *       the verdict must be MATCH (the §12 exit criterion, proven in a
 *       test world);</li>
 *   <li><b>seeded</b> — a fill carrying an op seed (§5.3: "the preview and
 *       the server use the same seed"); v1 fill stores the seed and does
 *       not consume it (§21.3), so the digests agree exactly;</li>
 *   <li><b>unknown-preview</b> — a client that could not derive a preview
 *       (region outside its loaded area is unknown, #104/#105) classifies
 *       PARTIAL against leg 2's REAL committed digest — never MISMATCH, so
 *       unknown regions cannot false-positive (§5.1 "(possibly partial)
 *       patch");</li>
 *   <li><b>nondeterministic</b> — the §6 :693 marking path, exercised with
 *       a test-double type id registered NON_DETERMINISTIC in a
 *       harness-local registry: even diverging digests stay APPROXIMATE —
 *       a marked op is never compared.</li>
 * </ol>
 *
 * <p>The real client runtime consumption lands with client-driven ops (the
 * editor UI milestone — {@code S2COpsLogger}'s javadoc: until then the
 * payload has no client consumer); this harness plays the client role
 * headless, the same pattern as the other dev harnesses. The verdict logic
 * itself is production-pure core ({@link PreviewAgreement}), so the harness
 * exercises exactly the code the client will run.
 *
 * <p>Requires a FRESH world: the legs assert {@code blocksChanged} equals
 * the box volume (a re-run over already-gold cells would skip them).
 * Property-gated dev scaffolding (system property {@code delta.dev.agreement}
 * or env {@code DELTA_DEV_AGREEMENT}; registered by {@link DevHarnesses});
 * default off, zero production impact. NOT production code. Termination
 * follows {@link FillApplyHarness}'s documented halt pattern.
 */
public final class AgreementHarness {

    private static final Logger LOGGER = DeltaMod.LOGGER;

    /** Leg 1 box (deterministic fill), inclusive: 4×4×4 = 64 positions, chunk column (6, 6). */
    private static final int A_MIN_X = 100;
    private static final int A_MIN_Y = -59;
    private static final int A_MIN_Z = 100;
    private static final int A_MAX_X = 103;
    private static final int A_MAX_Y = -56;
    private static final int A_MAX_Z = 103;

    /** Leg 2 box (seeded fill), inclusive: 64 positions, chunk column (7, 7). */
    private static final int B_MIN_X = 112;
    private static final int B_MIN_Y = -59;
    private static final int B_MIN_Z = 112;
    private static final int B_MAX_X = 115;
    private static final int B_MAX_Y = -56;
    private static final int B_MAX_Z = 115;

    private static final int EXPECTED_BLOCKS = 64;

    /** Leg 1 runs unseeded (the command channel's seed, 0); leg 2 carries an op seed (§5.3). */
    private static final long SEED_UNSEEDED = 0L;
    private static final long SEED_OPS = 0x5EEDL;

    private static final long REQUEST_DETERMINISTIC = 1L;
    private static final long REQUEST_SEEDED = 2L;
    private static final long REQUEST_UNKNOWN_PREVIEW = 3L;
    private static final long REQUEST_NONDETERMINISTIC = 4L;

    /** Test-double type id for the marking path (§6 :693): ASCII "TEST". */
    private static final int TEST_TYPE_ID = 0x54455354;

    /** Tick budget to wait for a terminal reply before declaring failure. */
    private static final int WAIT_TIMEOUT_TICKS = 200;

    private ServerLevel level;
    /** 0 submit leg 1, 1 await+evaluate leg 1, 2 submit leg 2, 3 await+evaluate leg 2, 4 synthetic legs, 5 halt. */
    private int phase;
    private int waitTicks;
    private boolean ok = true;
    private String failure;
    private final List<CustomPacketPayload> leg1Replies = new ArrayList<>();
    private final List<CustomPacketPayload> leg2Replies = new ArrayList<>();
    private final Counters counters = new Counters();
    /** Leg 2's committed digest — leg 3 proves partial classification against a real hash. */
    private String lastServerHash;
    /** Harness-local registry for the non-deterministic test double (#109 marking path). */
    private final SimpleOperationRegistry doubleRegistry = new SimpleOperationRegistry();

    @SubscribeEvent
    public void onServerStarting(ServerStartingEvent event) {
        level = event.getServer().overworld();
        LOGGER.info("AGREEMENT harness active; level={}", level);
    }

    @SubscribeEvent
    public void onTick(ServerTickEvent.Post event) {
        switch (phase) {
            case 0 -> {
                // Synchronous chunk loads: both legs' columns ((6, 6) and
                // (7, 7)) must be FULL before the jobs dispatch.
                level.getChunk(A_MIN_X >> 4, A_MIN_Z >> 4);
                level.getChunk(B_MIN_X >> 4, B_MIN_Z >> 4);
                submit(REQUEST_DETERMINISTIC, boxA(), SEED_UNSEEDED, leg1Replies);
                phase = 1;
            }
            case 1 -> {
                if (!terminal(leg1Replies)) {
                    awaitTimeout("deterministic");
                } else {
                    phase = evaluateRealLeg("deterministic", REQUEST_DETERMINISTIC, boxA(),
                            SEED_UNSEEDED, leg1Replies) ? 2 : 5;
                }
            }
            case 2 -> {
                waitTicks = 0;
                submit(REQUEST_SEEDED, boxB(), SEED_OPS, leg2Replies);
                phase = 3;
            }
            case 3 -> {
                if (!terminal(leg2Replies)) {
                    awaitTimeout("seeded");
                } else {
                    phase = evaluateRealLeg("seeded", REQUEST_SEEDED, boxB(), SEED_OPS,
                            leg2Replies) ? 4 : 5;
                }
            }
            case 4 -> {
                syntheticLegs();
                phase = 5;
            }
            default -> {
                // One extra tick so the run's log lines land and the tick
                // completes before halting (FillApplyHarness's documented
                // shutdown-deadlock rationale).
                if (ok) {
                    LOGGER.info("AGREEMENT OK {}", counters.summary());
                } else {
                    LOGGER.error("AGREEMENT FAIL reason={} {}", failure, counters.summary());
                }
                Runtime.getRuntime().halt(ok ? 0 : 1);
            }
        }
    }

    /** Submits one fill leg through the real pipeline; owner null = console-shaped trusted channel. */
    private void submit(long requestId, Selection selection, long seed,
            List<CustomPacketPayload> replies) {
        C2SOpRequest request = new C2SOpRequest(DeltaProtocol.PROTOCOL_VERSION, requestId,
                FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION, selection,
                FillParameters.of(target()).toBytes(), seed, 0, EXPECTED_BLOCKS);
        // owner = null: the harness job holds no JobTracker slot
        // (FillApplyHarness's pattern) — it cannot interact with the
        // in-flight cap.
        OpPipeline.execute(level, request, replies::add, null, PolicySubject.CONSOLE);
    }

    /** True once a terminal reply (completed or rejected) has been received. */
    private static boolean terminal(List<CustomPacketPayload> replies) {
        for (CustomPacketPayload reply : replies) {
            if (reply instanceof S2COpCompleted || reply instanceof S2COpRejected) {
                return true;
            }
        }
        return false;
    }

    /**
     * Evaluates one real leg: consumes the committed patch hash from the
     * completion payload, derives the client-side preview hash through the
     * pure core path, looks the determinism flag up in the REAL registry
     * (#109 marking path), logs the structured verdict, and sanity-checks
     * {@code blocksChanged} against the box volume. Returns false on any
     * failure (the run halts with the FAIL line).
     */
    private boolean evaluateRealLeg(String leg, long requestId, Selection selection, long seed,
            List<CustomPacketPayload> replies) {
        S2COpCompleted completed = null;
        for (CustomPacketPayload reply : replies) {
            if (reply instanceof S2COpCompleted c) {
                completed = c;
            } else if (reply instanceof S2COpRejected) {
                fail(leg + " leg rejected instead of completing: requestId=" + requestId);
                return false;
            }
        }
        if (completed == null) {
            fail(leg + " leg produced no completion payload");
            return false;
        }
        String previewHash = PreviewAgreement.fillPreviewHash(target(), selection, seed);
        Determinism determinism = ServerOperations.REGISTRY.determinismOf(FillOperation.TYPE_ID);
        logVerdict(leg, PreviewAgreement.evaluate(requestId, previewHash,
                completed.patchHash(), determinism));
        if (completed.blocksChanged() != EXPECTED_BLOCKS) {
            fail(leg + " leg blocksChanged=" + completed.blocksChanged() + " (expected "
                    + EXPECTED_BLOCKS + "; run on a fresh world)");
            return false;
        }
        lastServerHash = completed.patchHash();
        return true;
    }

    /**
     * The two classification legs that need no world op: unknown preview
     * (partial against leg 2's real committed digest — the no-false-positive
     * proof, §5.1) and the non-deterministic marking path (§6 :693, a
     * test-double type id registered NON_DETERMINISTIC in a harness-local
     * registry — never compared, even with diverging digests).
     */
    private void syntheticLegs() {
        Verdict partial = PreviewAgreement.evaluate(REQUEST_UNKNOWN_PREVIEW, null,
                lastServerHash, Determinism.DETERMINISTIC);
        logVerdict("unknown-preview", partial);
        if (partial.outcome() != PreviewAgreement.Outcome.PARTIAL_PREVIEW) {
            fail("unknown preview must classify partial, got " + partial.outcome());
        }
        doubleRegistry.register(TEST_TYPE_ID, 1, Determinism.NON_DETERMINISTIC);
        String previewSide = PatchHash.hex("double:preview".getBytes(StandardCharsets.UTF_8));
        String serverSide = PatchHash.hex("double:server".getBytes(StandardCharsets.UTF_8));
        Verdict approximate = PreviewAgreement.evaluate(REQUEST_NONDETERMINISTIC, previewSide,
                serverSide, doubleRegistry.determinismOf(TEST_TYPE_ID));
        logVerdict("nondeterministic", approximate);
        if (approximate.outcome() != PreviewAgreement.Outcome.APPROXIMATE) {
            fail("non-deterministic double must classify approximate, got "
                    + approximate.outcome());
        }
    }

    /** Logs one structured verdict (request id carried, AGENTS L87) and folds it into the counters. */
    private void logVerdict(String leg, Verdict verdict) {
        counters.record(verdict);
        LOGGER.info("Delta agreement: leg={} requestId={} verdict={} detail={}",
                leg, verdict.requestId(), verdict.outcome(), verdict.detail());
        if (verdict.outcome() == PreviewAgreement.Outcome.MISMATCH) {
            fail("preview mismatch: leg=" + leg + " requestId=" + verdict.requestId()
                    + " " + verdict.detail());
        }
    }

    /** Records a wait-phase timeout as the failure; the caller jumps to the halt phase. */
    private void awaitTimeout(String leg) {
        if (++waitTicks > WAIT_TIMEOUT_TICKS) {
            fail(leg + " leg: no terminal reply after " + waitTicks + " ticks");
            phase = 5;
        }
    }

    private static Selection boxA() {
        return Selection.box(A_MIN_X, A_MIN_Y, A_MIN_Z, A_MAX_X, A_MAX_Y, A_MAX_Z);
    }

    private static Selection boxB() {
        return Selection.box(B_MIN_X, B_MIN_Y, B_MIN_Z, B_MAX_X, B_MAX_Y, B_MAX_Z);
    }

    /**
     * The fill target: the canonical descriptor the request carries — the
     * same instance the preview derivation uses, so both sides digest
     * identical bytes (§21.9). Gold never generates naturally (§17.5
     * fixture policy, as in the E2E harness).
     */
    private static BlockDescriptor target() {
        return BlockStateResolver.descriptorOf(Blocks.GOLD_BLOCK.defaultBlockState());
    }

    /** Records the first failure; the halt phase logs the FAIL line. */
    private void fail(String detail) {
        if (failure == null) {
            failure = detail;
        }
        ok = false;
    }
}
