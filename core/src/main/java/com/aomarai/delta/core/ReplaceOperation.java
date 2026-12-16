package com.aomarai.delta.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * The replace operation (#150, §22.2 "Swap blocks matching a mask for
 * others"): blocks whose current state matches the {@code from} mask
 * exactly are swapped for {@code to} inside the selection. Registered
 * through {@link OperationRegistry} as (type id, schema version); an
 * operation is (type id, schema version, parameters, selection, seed)
 * (§data model).
 *
 * <p>Mask granularity v1: exact {@link BlockDescriptor} match (name plus
 * every property, canonical form). The §33.12 full mask vision (tag, mod
 * namespace, property-subset and has-block-entity masks; family mapping
 * with keep-properties) is post-v1 — the single-target v1 follows the
 * fill precedent (§21.3 shipped one target against the "weighted
 * palette" vision).
 *
 * <p>Per-section output (§21.3 "masked uniform or sparse for replaces"):
 * old states are read through the caller's {@link OldStateReader} at
 * plan time (§21.3 step 2 — deltas are built before apply; apply-time
 * work is capture and write), one batched read per section (§21.2
 * palette-first granularity; the section is the scheduling unit, §4.2).
 * Sections with no match contribute no delta. The descriptor table is
 * {@code {to}} only: {@code from} blocks are removed, never placed, so
 * they never enter the table — §33.9 policy governs what gets placed,
 * and the shared plan-time validation runs on exactly this table.
 *
 * <p>Determinism (§21.9 checklist, §6:693 enum contract):
 * NON_DETERMINISTIC — the patch depends on old world state read through
 * the caller's reader; identical (from, to, selection, seed) over
 * different worlds yields different patches. §6.5/§6:693: the preview
 * shows only an approximation and the UI says so; the §6.1 agreement
 * check never compares a non-deterministic op. What the op itself
 * contributes is still disciplined: iteration order is the documented
 * stable order (sections y → z → x, positions y-major x-minor — exactly
 * the canonical order {@link Patch} requires); no clocks, thread ids or
 * environment reads; the seed is stored for the operation record (§20.4)
 * and unused by the v1 exact-match mask (fill precedent); the same
 * reader answers over the same world yield byte-identical patches
 * (golden-hash stable against a fake-world fixture, §6.5).
 */
@NullMarked
public final class ReplaceOperation {

    /**
     * Stable operation type id for #150: ASCII "REPL" — mirrors the "FILL"
     * constant convention. The wire protocol may reassign ids at handshake
     * (§20.4); this constant anchors registry wiring and golden-hash tests.
     */
    public static final int TYPE_ID = 0x5245504C;

    /** Parameter schema version of this op (§20.4). */
    public static final int SCHEMA_VERSION = 1;

    /** Descriptor-table index of the replacement in a generated patch. */
    private static final int TARGET_REF = 0;

    private final BlockDescriptor from;
    private final BlockDescriptor to;
    private final Selection selection;
    private final long seed;

    public ReplaceOperation(BlockDescriptor from, BlockDescriptor to,
            Selection selection, long seed) {
        this.from = from;
        this.to = to;
        this.selection = selection;
        this.seed = seed;
    }

    /**
     * Registers this op in the given registry (§data model):
     * non-deterministic — the patch depends on old world state read
     * through the caller's {@link OldStateReader} (§6:693 "depends on
     * world state"; §6.5 preview approximation).
     */
    public static void register(OperationRegistry registry) {
        registry.register(TYPE_ID, SCHEMA_VERSION, Determinism.NON_DETERMINISTIC);
    }

    /** The mask: a block whose state matches exactly is replaced. */
    public BlockDescriptor from() {
        return from;
    }

    /** The replacement every matched block is swapped for. */
    public BlockDescriptor to() {
        return to;
    }

    public Selection selection() {
        return selection;
    }

    public long seed() {
        return seed;
    }

    /** True when {@code old} matches the from-mask exactly (§33.12 v1). */
    public boolean matches(BlockDescriptor old) {
        return old.equals(from);
    }

    /**
     * Declared read set (AGENTS hard rule 5, §21.5, §5.3): empty — with a
     * different justification than fill's. Replace reads old states at
     * plan time, but every read is bounded by the selection's membership
     * predicate: the data model mandates a selection as bounding box plus
     * predicate and never an explicit position set, and a materialized
     * position-level read-set array would be O(selection volume) — up to
     * 2^28 entries at the cap — the same prohibition in array form. The
     * section-batched {@link OldStateReader} keeps reads at the §21.2
     * palette-first granularity inside the declared selection. The
     * preview/agreement path consumes this op as non-deterministic: the
     * §6.5 approximation applies and §5.3 hatching derives unknown
     * regions from the selection geometry; the poisoning-harness pattern
     * ({@link WorldReadView}) applies when an op is wired to the
     * scripting sandbox view (post-v1, §23.2).
     */
    public long[] declaredReadSet() {
        return new long[0];
    }

    /**
     * Builds the patch that swaps mask-matching blocks for the
     * replacement (§21.3). Sections iterate in the stable order (§21.1);
     * the reader is called once per non-OUTSIDE section with a reused
     * window buffer; sections with no match contribute no delta.
     *
     * @throws DeltaException if the selection geometry is invalid
     *     (already rejected at selection construction/parse) or the
     *     reader rejects a section
     */
    public Patch toPatch(OldStateReader reader) {
        BlockDescriptor[] table = new BlockDescriptor[] {to};
        List<SectionDelta> sections = new ArrayList<>();
        // One window reused across sections: readSection fills it entirely
        // on every call and each section is consumed before the next read
        // (AGENTS L74: no per-section allocation beyond fill's refs array).
        BlockDescriptor[] window = new BlockDescriptor[SectionDelta.SECTION_VOLUME];
        selection.forEachSection((sx, sy, sz, cls) -> {
            if (cls == Selection.SectionClass.OUTSIDE) {
                return; // reachable: a sphere's bbox corners classify OUTSIDE
            }
            reader.readSection(sx, sy, sz, window);
            SectionDelta unit = buildSection(sx, sy, sz, cls, window);
            if (unit != null) {
                sections.add(unit);
            }
        });
        return Patch.of(table, sections);
    }

    /**
     * Builds one section's delta from the window; {@code null} when no
     * position in the section matches the mask — an all-KEEP section
     * writes nothing, so the patch omits it.
     */
    private @Nullable SectionDelta buildSection(long sx, long sy, long sz,
            Selection.SectionClass cls, BlockDescriptor[] window) {
        // Section coords are bounded by the coordinate-space caps (±2^27),
        // so the int cast is safe.
        int sectionX = (int) sx;
        int sectionY = (int) sy;
        int sectionZ = (int) sz;
        int[] refs = new int[SectionDelta.SECTION_VOLUME];
        // -1 = KEEP in descriptor refs (SectionDelta.fromDescriptorRefs);
        // 0 = TARGET_REF.
        Arrays.fill(refs, -1);
        if (cls == Selection.SectionClass.INSIDE) {
            for (int i = 0; i < refs.length; i++) {
                if (matches(window[i])) {
                    refs[i] = TARGET_REF;
                }
            }
        } else {
            long baseX = sx << 4;
            long baseY = sy << 4;
            long baseZ = sz << 4;
            selection.forEachPositionInSection(sx, sy, sz, (x, y, z) -> {
                int index = (int) (((y - baseY) << 8) | ((z - baseZ) << 4)
                        | (x - baseX));
                if (matches(window[index])) {
                    refs[index] = TARGET_REF;
                }
            });
        }
        boolean anyWrite = false;
        for (int ref : refs) {
            if (ref != -1) {
                anyWrite = true;
                break;
            }
        }
        return anyWrite
                ? SectionDelta.fromDescriptorRefs(sectionX, sectionY, sectionZ, refs)
                : null;
    }
}
