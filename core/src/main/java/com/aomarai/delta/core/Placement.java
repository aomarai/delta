package com.aomarai.delta.core;

import java.util.function.Predicate;
import org.jspecify.annotations.NullMarked;

/**
 * The paste engine core (M15, #280): a gizmo-anchored placement over a
 * source {@link ChunkedBlockRegion} with a {@link PasteTransform},
 * paste options, and mask filtering. {@link #pasteInto} emits the
 * forward {@link BlockBuffer}; the caller captures the backwards buffer
 * from the world before applying (apply path, #279).
 */
@NullMarked
public final class Placement {

    private final ChunkedBlockRegion source;
    private final PasteTransform transform;
    private final boolean keepExisting;
    private final boolean prioritizeFullBlocks;
    private final boolean pasteAir;
    private final boolean pasteEntities;

    public Placement(ChunkedBlockRegion source, PasteTransform transform, boolean keepExisting,
            boolean prioritizeFullBlocks, boolean pasteAir, boolean pasteEntities) {
        this.source = source;
        this.transform = transform;
        this.keepExisting = keepExisting;
        this.prioritizeFullBlocks = prioritizeFullBlocks;
        this.pasteAir = pasteAir;
        this.pasteEntities = pasteEntities;
    }

    /**
     * Emit the forward buffer for a paste anchored at the target.
     * {@code mask} filters positions (e.g. the active tool mask);
     * {@code existingIsFull} reports whether the target cell currently
     * holds a full block (for {@code prioritizeFullBlocks}).
     */
    public BlockBuffer pasteInto(long targetX, long targetY, long targetZ,
            @org.jspecify.annotations.Nullable Predicate<long[]> mask,
            @org.jspecify.annotations.Nullable Predicate<long[]> existingIsFull) {
        BlockBuffer out = new BlockBuffer();
        int w = (int) (source.maxX() - source.minX() + 1);
        int h = (int) (source.maxY() - source.minY() + 1);
        int d = (int) (source.maxZ() - source.minZ() + 1);
        for (long sx = source.minX(); sx <= source.maxX(); sx++) {
            for (long sy = source.minY(); sy <= source.maxY(); sy++) {
                for (long sz = source.minZ(); sz <= source.maxZ(); sz++) {
                    int id = source.get(sx, sy, sz);
                    if (id == ChunkedBlockRegion.EMPTY) {
                        if (!pasteAir) {
                            continue;
                        }
                        id = -1;
                    }
                    int[] t = transform.transform((int) (sx - source.minX()), (int) (sy - source.minY()),
                            (int) (sz - source.minZ()), w, h, d);
                    long[] target = new long[]{targetX + t[0], targetY + t[1], targetZ + t[2]};
                    if (mask != null && !mask.test(target)) {
                        continue;
                    }
                    if (keepExisting && existingIsFull != null && existingIsFull.test(target)) {
                        continue;
                    }
                    if (prioritizeFullBlocks && existingIsFull != null && existingIsFull.test(target)) {
                        continue;
                    }
                    out.setBlock((int) target[0], (int) target[1], (int) target[2], id);
                }
            }
        }
        return out;
    }

    /** Whether a paste cell should replace the existing block (pure rule). */
    public static boolean shouldReplaceExisting(boolean keepExisting, boolean prioritizeFullBlocks,
            boolean existingFull, boolean pasteFull) {
        if (keepExisting) {
            return false;
        }
        if (prioritizeFullBlocks && existingFull && !pasteFull) {
            return false;
        }
        return true;
    }

    public ChunkedBlockRegion source() {
        return source;
    }

    public PasteTransform transform() {
        return transform;
    }

    public boolean keepExisting() {
        return keepExisting;
    }

    public boolean prioritizeFullBlocks() {
        return prioritizeFullBlocks;
    }

    public boolean pasteAir() {
        return pasteAir;
    }

    public boolean pasteEntities() {
        return pasteEntities;
    }
}
