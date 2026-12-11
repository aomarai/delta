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
