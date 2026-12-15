package com.aomarai.delta.server;

import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.Patch;
import com.aomarai.delta.core.SectionDelta;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;

/**
 * Paste-transform composition (#135, §21.6 "translation, rotation by
 * multiples of 90 degrees about the vertical axis, mirroring across any
 * axis" + §22.2's copy/cut/paste parameters: offset, rotation, mirror).
 *
 * <p>The transform anchors at the clipboard's recorded origin: the patch is
 * translated so the copy region's minimum corner sits at the world origin,
 * the rotation and mirror compose there (rotation FIRST, then mirror — the
 * same order as {@link Patch}'s compositional chaining), and the anchor is
 * translated to the destination. Without a destination the anchor returns
 * to the recorded origin, so an in-place paste lands exactly where it was
 * copied from. With no destination and no transform the identity is the raw
 * patch — untouched, byte-exact (§20.3), which also lets the caller skip
 * the orientation rewrite entirely.
 *
 * <p>Pure over core types (no Minecraft): the composition laws are
 * unit-testable headless ({@code ClipboardTransformsTest}), and every
 * primitive is an exact integer operation (§21.6: "no rounding").
 */
final class ClipboardTransforms {

    /**
     * The exact bounding box of every non-KEEP cell of a patch, plus its
     * cell count. Empty for a patch with no cells ({@link #scan} returns
     * {@link Optional#empty()}).
     */
    record Bounds(long minX, long minY, long minZ, long maxX, long maxY, long maxZ,
            long cellCount) {}

    private ClipboardTransforms() {}

    /**
     * Composes the paste transform for the clipboard entry.
     *
     * @param destination the paste anchor in world coordinates, or null to
     *     paste back at the recorded origin
     * @param quarterTurns rotation about +Y in quarter turns, normalized
     *     modulo 4 by the command grammar (0..3)
     * @param mirrorAxis mirror plane, or null for none
     * @return the transformed patch — the raw instance when the transform is
     *     the identity
     */
    static Patch apply(Patch patch, int originX, int originY, int originZ,
            int destX, int destY, int destZ, boolean hasDestination,
            int quarterTurns, Patch.MirrorAxis mirrorAxis) {
        if (!hasDestination && quarterTurns == 0 && mirrorAxis == null) {
            // Identity: the paste lands exactly where it was copied from.
            return patch;
        }
        Patch transformed = patch.translated(-originX, -originY, -originZ);
        if (quarterTurns != 0) {
            transformed = transformed.rotatedVertical(quarterTurns);
        }
        if (mirrorAxis != null) {
            transformed = transformed.mirrored(mirrorAxis);
        }
        if (hasDestination) {
            return transformed.translated(destX, destY, destZ);
        }
        return transformed.translated(originX, originY, originZ);
    }

    /**
     * Composes the SAME paste transform for a clipboard's block-entity
     * blobs (#137, §4.5): translate to the origin, rotate, mirror, then
     * translate to the destination (or back to the origin) — position math
     * identical to {@link Patch}'s compositional chaining, exact integers
     * (§21.6, no rounding). An empty or identity-transformed input returns
     * the raw instance (AGENTS L74: no allocation on the identity path).
     *
     * <p>Only POSITIONS transform: the blob DATA is written back verbatim
     * — editing entity contents is out of scope (§20.7's clipboard carries
     * block descriptors and their entities' data as captured; rotating a
     * chest's contents is not a paste transform).
     */
    static Map<BlockPos, CompoundTag> applyBlockEntities(Map<BlockPos, CompoundTag> blobs,
            int originX, int originY, int originZ,
            int destX, int destY, int destZ, boolean hasDestination,
            int quarterTurns, Patch.MirrorAxis mirrorAxis) {
        if (blobs.isEmpty()) {
            return blobs;
        }
        if (!hasDestination && quarterTurns == 0 && mirrorAxis == null) {
            // Identity: the blobs land exactly where they were captured.
            return blobs;
        }
        HashMap<BlockPos, CompoundTag> out = new HashMap<>(blobs.size() * 2);
        int turns = quarterTurns & 3;
        for (Map.Entry<BlockPos, CompoundTag> blob : blobs.entrySet()) {
            BlockPos pos = blob.getKey();
            int x = pos.getX() - originX;
            int y = pos.getY() - originY;
            int z = pos.getZ() - originZ;
            // Patch.rotatedVertical's exact mapping (right-handed +Y).
            switch (turns) {
                case 1: {
                    int nx = z;
                    int nz = -x;
                    x = nx;
                    z = nz;
                    break;
                }
                case 2: {
                    x = -x;
                    z = -z;
                    break;
                }
                case 3: {
                    int nx = -z;
                    int nz = x;
                    x = nx;
                    z = nz;
                    break;
                }
                default:
                    break; // 0: no rotation
            }
            // Patch.mirrored's exact mapping, composed AFTER rotation.
            if (mirrorAxis != null) {
                switch (mirrorAxis) {
                    case X:
                        x = -x;
                        break;
                    case Y:
                        y = -y;
                        break;
                    default:
                        z = -z;
                        break;
                }
            }
            if (hasDestination) {
                x += destX;
                y += destY;
                z += destZ;
            } else {
                x += originX;
                y += originY;
                z += originZ;
            }
            out.put(new BlockPos(x, y, z), blob.getValue());
        }
        return Map.copyOf(out);
    }

    /**
     * Re-describes every non-KEEP cell with a single replacement descriptor
     * — cut's air-fill removal (#135, §19.5 "cut": copy then remove): the
     * captured positions and sections are preserved exactly; only the
     * descriptor table collapses to the one entry. Canonical form holds
     * (a single-entry table is trivially all-used per section), and an
     * input without cells yields the empty patch (the identity, §20.3).
     */
    static Patch replaceWith(Patch source, BlockDescriptor replacement) {
        if (source.isEmpty()) {
            return Patch.empty();
        }
        List<SectionDelta> sections = new ArrayList<>();
        for (SectionDelta section : source.sections()) {
            int[] locals = section.states();
            int[] refs = new int[locals.length];
            for (int i = 0; i < locals.length; i++) {
                refs[i] = locals[i] == SectionDelta.KEEP ? -1 : 0;
            }
            boolean any = false;
            for (int ref : refs) {
                if (ref != -1) {
                    any = true;
                    break;
                }
            }
            if (any) {
                sections.add(SectionDelta.fromDescriptorRefs(section.sectionX(),
                        section.sectionY(), section.sectionZ(), refs));
            }
        }
        return Patch.of(new BlockDescriptor[] {replacement}, sections);
    }

    /**
     * Scans every non-KEEP cell once for the command-side world checks:
     * the exact cell bounding box feeds the build-height/world-border and
     * protection checks (§19.5, §21.2 — the funnel REJECTS out-of-world
     * pastes, it never clips), and the cell count feeds the selection-volume
     * cap. One pass per paste invocation (command-time validation, the same
     * budget class as the pipeline's estimate — L74's inner-loop budget is
     * the per-block job path, not this).
     */
    static Optional<Bounds> scan(Patch patch) {
        long minX = Long.MAX_VALUE;
        long minY = Long.MAX_VALUE;
        long minZ = Long.MAX_VALUE;
        long maxX = Long.MIN_VALUE;
        long maxY = Long.MIN_VALUE;
        long maxZ = Long.MIN_VALUE;
        long cellCount = 0;
        for (SectionDelta section : patch.sections()) {
            long baseX = (long) section.sectionX() << 4;
            long baseY = (long) section.sectionY() << 4;
            long baseZ = (long) section.sectionZ() << 4;
            int[] states = section.states();
            for (int i = 0; i < states.length; i++) {
                if (states[i] == SectionDelta.KEEP) {
                    continue;
                }
                // Local layout: (ly << 8) | (lz << 4) | lx (§21.1).
                long lx = baseX + (i & 15);
                long ly = baseY + (i >> 8);
                long lz = baseZ + ((i >> 4) & 15);
                if (lx < minX) {
                    minX = lx;
                }
                if (ly < minY) {
                    minY = ly;
                }
                if (lz < minZ) {
                    minZ = lz;
                }
                if (lx > maxX) {
                    maxX = lx;
                }
                if (ly > maxY) {
                    maxY = ly;
                }
                if (lz > maxZ) {
                    maxZ = lz;
                }
                cellCount++;
            }
        }
        return cellCount == 0
                ? Optional.empty()
                : Optional.of(new Bounds(minX, minY, minZ, maxX, maxY, maxZ, cellCount));
    }
}
