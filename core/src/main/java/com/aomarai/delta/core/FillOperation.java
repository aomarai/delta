package com.aomarai.delta.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.NullMarked;

/**
 * The fill operation (§21.3): fills a selection with one target block,
 * producing the patch sections that apply would write. Registered through
 * {@link OperationRegistry} as (type id, schema version); an operation is
 * (type id, schema version, parameters, selection, seed) (§data model).
 *
 * <p>Per-section output (§21.3): sections fully inside the selection become
 * a single uniform delta without per-block work (bulk path, §21.1);
 * straddling sections get per-block membership tests, encoded as
 * masked-uniform when the encoder picks it.
 *
 * <p>Determinism (§21.9 checklist):
 * <ul>
 *   <li>read set is empty ({@link #declaredReadSet()}) — the op never
 *       touches the world; old states are captured at apply time
 *       (§21.5);</li>
 *   <li>smart placement (#126, §33.8) reads the world at APPLY time —
 *       materialization, not patch computation. The declared read set
 *       stays empty because the contract covers the patch and the
 *       preview/agreement path ({@code PlacementMode} never enters the
 *       patch or the wire, §50 op identity); these are the same class
 *       of apply-time world reads as inverse capture (§8.1);</li>
 *   <li>no clocks, thread ids or environment reads;</li>
 *   <li>integer math only; iteration order is the documented stable order
 *       (sections y → z → x, positions y-major x-minor), which is exactly
 *       the canonical (y, z, x) order {@link Patch} requires;</li>
 *   <li>v1 fill uses no randomness: the seed is stored for the operation
 *       record (§20.4) and future patterned fills (noise, scatter, §21.8).
 *       Identical (target, selection) yield byte-identical patches
 *       regardless of seed or JVM — golden-hash stable.</li>
 * </ul>
 */
@NullMarked
public final class FillOperation {

    /**
     * Stable operation type id for M1: ASCII "FILL". The wire protocol may
     * reassign ids at handshake (§20.4); this constant anchors registry
     * wiring and golden-hash tests.
     */
    public static final int TYPE_ID = 0x46494C4C;

    /** Parameter schema version of this op (§20.4). */
    public static final int SCHEMA_VERSION = 1;

    /** Descriptor-table index of the fill target in a generated patch. */
    private static final int TARGET_REF = 0;

    private final BlockDescriptor target;
    private final Selection selection;
    private final long seed;

    public FillOperation(BlockDescriptor target, Selection selection, long seed) {
        this.target = target;
        this.selection = selection;
        this.seed = seed;
    }

    /**
     * Registers this op in the given registry (§data model): deterministic
     * — the patch depends only on (target, selection); the seed is stored
     * for the operation record (§20.4) and identical inputs are
     * golden-hash stable (§21.9).
     */
    public static void register(OperationRegistry registry) {
        registry.register(TYPE_ID, SCHEMA_VERSION, Determinism.DETERMINISTIC);
    }

    public BlockDescriptor target() {
        return target;
    }

    public Selection selection() {
        return selection;
    }

    public long seed() {
        return seed;
    }

    /**
     * Declared position-level read set (AGENTS hard rule 5, §21.5): empty
     * by design — fill never reads the world; old states are captured at
     * apply time. The poisoning harness (core tests) validates reads
     * against this declaration.
     */
    public long[] declaredReadSet() {
        return new long[0];
    }

    /**
     * Builds the patch that fills the selection with the target (§21.3).
     * Sections iterate in the stable order (§21.1), classify before
     * per-block work, and the bulk path writes one uniform delta for fully
     * inside sections.
     *
     * @throws DeltaException if the selection geometry is invalid (already
     *     rejected at selection construction/parse)
     */
    public Patch toPatch() {
        BlockDescriptor[] table = new BlockDescriptor[] {target};
        List<SectionDelta> sections = new ArrayList<>();
        selection.forEachSection((sx, sy, sz, cls) -> {
            if (cls == Selection.SectionClass.OUTSIDE) {
                return; // reachable: a sphere's bbox corners classify OUTSIDE
            }
            sections.add(buildSection(sx, sy, sz, cls));
        });
        return Patch.of(table, sections);
    }

    private SectionDelta buildSection(long sx, long sy, long sz,
            Selection.SectionClass cls) {
        // Section coords are bounded by the coordinate-space caps (±2^27),
        // so the int cast is safe.
        int sectionX = (int) sx;
        int sectionY = (int) sy;
        int sectionZ = (int) sz;
        int[] refs = new int[SectionDelta.SECTION_VOLUME];
        if (cls == Selection.SectionClass.INSIDE) {
            Arrays.fill(refs, TARGET_REF);
        } else {
            // 0 is a valid descriptor ref; unvisited positions must be -1.
            Arrays.fill(refs, -1);
            long baseX = sx << 4;
            long baseY = sy << 4;
            long baseZ = sz << 4;
            selection.forEachPositionInSection(sx, sy, sz, (x, y, z) -> {
                int index = (int) (((y - baseY) << 8) | ((z - baseZ) << 4)
                        | (x - baseX));
                refs[index] = TARGET_REF;
            });
        }
        return SectionDelta.fromDescriptorRefs(sectionX, sectionY, sectionZ, refs);
    }
}
