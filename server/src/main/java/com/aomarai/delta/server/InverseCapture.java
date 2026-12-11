package com.aomarai.delta.server;

import com.aomarai.delta.core.Patch;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;

/**
 * The apply-time inverse of one edit (§8.1, §4.1 step 4): everything undo
 * needs, captured while the old states are still in the world. Produced by
 * {@link InverseAccumulator} as {@link OpJob} writes; stored per player by
 * {@link HistoryStore} (byte cap and eviction land with #60, the undo
 * command with #61).
 *
 * <p>{@link #fingerprints()} and the inverse patch's sections are
 * index-aligned: fingerprint k describes inverse section k (sections with
 * no recorded changes appear in neither — §20.3 identity). The fingerprint
 * is §8.3's cheap per-section hash of the expected after-state: the
 * conflict pre-check before undo (§22.6 E_CONFLICT). Block-entity blobs
 * keep apply order (deterministic iteration, hard rule 5).
 *
 * <p>Known limits of the §8.3 cheap fingerprint: it hashes the after-state
 * block descriptor only — a block-entity content change that leaves the
 * state identical is not detected, and the per-position hash material is
 * 32-bit ({@code BlockDescriptor.hashCode()} widened into the 64-bit
 * section mix), so two distinct descriptors sharing it are
 * indistinguishable. §8.3 asks for a cheap pre-check, not an audit; the
 * capture itself carries the exact descriptors and blobs. Block-entity
 * blobs are freshly saved per capture (never aliased to a live entity)
 * and read-only by contract.
 *
 * <p>Server thread only (hard rule 3). Immutable once built.
 */
record InverseCapture(long requestId, Patch inverse,
        List<InverseCapture.SectionFingerprint> fingerprints,
        Map<BlockPos, CompoundTag> blockEntities, long blocksChanged) {

    /** One section's expected after-state fingerprint (§8.3). */
    record SectionFingerprint(int sectionX, int sectionY, int sectionZ, long fingerprint) {}

    InverseCapture {
        fingerprints = List.copyOf(fingerprints);
        blockEntities = Collections.unmodifiableMap(new LinkedHashMap<>(blockEntities));
    }
}
