package com.aomarai.delta.client.preview;

import com.aomarai.delta.core.Patch;
import com.aomarai.delta.core.SectionDelta;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiPredicate;

/**
 * §5.2 steps 1–2: diff the patch against the current world view and
 * cull hidden faces, producing the deterministic face list the mesh
 * worker consumes. Pure and generic (the {@link PreviewCounts} seam
 * pattern): world reads happen on the calling thread through
 * {@link PreviewWorldReader}; only immutable {@link GhostFace} records
 * cross to the worker (§hard rule 3 — no live game state off-thread).
 *
 * <p>Walk order (§5.2 determinism): patch section order, then canonical
 * position order (§21.1 {@code (ly << 8) | (lz << 4) | lx}), then
 * {@link GhostDirection} declaration order.</p>
 *
 * <p>Cull rules (the §5.2 step 2 invariant, "changed-only geometry —
 * no interior faces"):</p>
 * <ul>
 *   <li>Only CHANGED positions emit faces: non-KEEP patch positions whose
 *     current loaded state differs from the target. Positions the world
 *     view cannot answer (§5.3 unknown — unloaded chunk column or y
 *     outside the build extent) emit nothing here; the count readout
 *     (#105) covers them and v1 hatching does not.</li>
 *   <li>A face against a neighbor that is a changed position of this
 *     patch is culled: both sides become target material after apply, so
 *     the boundary is interior.</li>
 *   <li>A face against a loaded neighbor whose current state already
 *     equals the target is culled: unchanged material that already shows
 *     the target — invisible boundary.</li>
 *   <li>Any other loaded neighbor (different material) emits a face; an
 *     unloaded neighbor also emits one — conservative §5.3: the face may
 *     turn out hidden, but never guess a cull from unknown geometry.</li>
 * </ul>
 *
 * <p>Allocation: recomputation is event-driven (§5.2 step 5 — dirty flag
 * on operation/selection/chunk changes), not per-frame, so the per-pass
 * sets stay outside the per-frame allocation rule (AGENTS L74; the
 * {@link PreviewCounts} precedent applies equally). The diff itself is
 * bounded by the loaded-chunk set — §5.3 unknown positions emit nothing
 * — the direction array is read once per diff, and the mesh side bounds
 * its allocation by the vertex cap ({@link GhostMeshEngine}).</p>
 */
public final class GhostDiff {

    private GhostDiff() {}

    /**
     * Visible ghost faces after diff and cull. {@code target} is the
     * resolved target state every changed position becomes;
     * {@code sameState} is the state identity test (production: interned
     * BlockState reference equality).
     */
    public static <S> List<GhostFace> visibleFaces(Patch patch, PreviewWorldReader<S> reader,
            S target, BiPredicate<S, S> sameState) {
        // Pass 1: the changed-position set (cull keys) plus the canonical-
        // order list pass 2 iterates — HashSet order is not the §5.2
        // deterministic walk order.
        Set<Position> changed = new HashSet<>();
        List<Position> changedPositions = new ArrayList<>();
        for (SectionDelta section : patch.sections()) {
            int[] locals = section.states();
            long baseX = (long) section.sectionX() << 4;
            long baseY = (long) section.sectionY() << 4;
            long baseZ = (long) section.sectionZ() << 4;
            for (int i = 0; i < locals.length; i++) {
                if (locals[i] == SectionDelta.KEEP) {
                    continue;
                }
                long x = baseX + (i & 15);
                long y = baseY + ((i >> 8) & 15);
                long z = baseZ + ((i >> 4) & 15);
                if (!reader.isLoaded(x, y, z)) {
                    continue; // §5.3 unknown: counts cover it, no geometry.
                }
                if (!sameState.test(reader.stateAt(x, y, z), target)) {
                    Position pos = new Position(x, y, z);
                    changed.add(pos);
                    changedPositions.add(pos);
                }
            }
        }
        // Pass 2: emit faces for changed positions in canonical order,
        // culling hidden ones. The direction array is read ONCE per diff —
        // values() clones per call, which would be per-changed-block
        // garbage (AGENTS L74).
        GhostDirection[] directions = GhostDirection.values();
        List<GhostFace> faces = new ArrayList<>();
        for (Position pos : changedPositions) {
            long x = pos.x();
            long y = pos.y();
            long z = pos.z();
            for (GhostDirection dir : directions) {
                long nx = x + dir.dx();
                long ny = y + dir.dy();
                long nz = z + dir.dz();
                if (changed.contains(new Position(nx, ny, nz))) {
                    continue; // interior boundary — both sides become target.
                }
                if (reader.isLoaded(nx, ny, nz)
                        && sameState.test(reader.stateAt(nx, ny, nz), target)) {
                    continue; // unchanged neighbor already shows target.
                }
                faces.add(new GhostFace(x, y, z, dir));
            }
        }
        return faces;
    }

    /** Packed position key — the cull-set entry (records hash by value). */
    private record Position(long x, long y, long z) {
    }
}
