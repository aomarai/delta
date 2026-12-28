package com.aomarai.delta.client.ui.tool;

import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.Selection;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The pure selection region model (#151, §32.6:4243-4246): a region is an
 * ordered list of axis-aligned box {@link Selection}s — the core wire type
 * is a SINGLE shape (sealed box|sphere, no CSG), so add/subtract/intersect
 * compose at this client layer instead. Modifiers map per §32.6 and the
 * UI1 menu indicators: Shift = {@link Mode#ADD}, Ctrl = {@link
 * Mode#SUBTRACT}, Shift+Ctrl = {@link Mode#INTERSECT}.
 *
 * <p>Subtraction decomposes each existing box around the subtracted box
 * into the disjoint slab frame (§32.6): per axis, the ranges before /
 * overlap / after the subtracted span; a point of the difference lies
 * outside the subtracted box on at least one axis, so the six slabs
 * (two per axis — the x pair spans a's full y/z, the y pair the x
 * overlap and a's full z, the z pair both overlaps) cover it exactly —
 * a punch-through yields the 6-slab frame, a partial cut fewer slabs, a
 * disjoint box is a no-op. Intersect keeps the per-box intersection and
 * drops empties.
 *
 * <p>Rejection semantics: coordinate-caps and volume limits are core's
 * (§20.1 — {@code Selection.box} validates and throws typed
 * {@link DeltaException}); this model catches them and returns {@code
 * false} with the state UNCHANGED, and adds its own UI-complexity cap
 * {@link #MAX_BOXES}. The screen turns a rejection into a status line —
 * never an exception in the render/tick path.
 *
 * <p>Multi-box commit: the op channel carries ONE selection per request
 * (§20.2), so the screen sends one C2S op per box. Boxes added by
 * {@link Mode#ADD} may overlap (dedup only drops identical boxes); fill
 * is idempotent, and subtract/intersect run at edit time, so overlap only
 * affects the volume readout (an upper bound, §20.12).
 */
public final class SelectionState {

    /** UI-complexity cap on the box list (one C2S op per box; §26.1). */
    public static final int MAX_BOXES = 16;

    /** UI-complexity cap on the shape list (one C2S op per shape; §26.1). */
    public static final int MAX_SHAPES = 16;

    /** How a new two-corner selection composes with the existing region. */
    public enum Mode { ADD, SUBTRACT, INTERSECT }

    private final List<Selection> boxes = new ArrayList<>();
    private final List<Selection> shapes = new ArrayList<>();
    private boolean hasFirstCorner;
    private long firstX;
    private long firstY;
    private long firstZ;

    public boolean isEmpty() {
        return boxes.isEmpty() && shapes.isEmpty();
    }

    /** The region's boxes, oldest first; an immutable view. */
    public List<Selection> boxes() {
        return List.copyOf(boxes);
    }

    /** The region's shape selections (sphere/cylinder/ellipsoid/prism),
     * oldest first; an immutable view. */
    public List<Selection> shapes() {
        return List.copyOf(shapes);
    }

    /** Every region entry — boxes then shapes, oldest first. */
    public List<Selection> all() {
        List<Selection> out = new ArrayList<>(boxes.size() + shapes.size());
        out.addAll(boxes);
        out.addAll(shapes);
        return List.copyOf(out);
    }

    /**
     * Append one shape selection (#216). Shapes compose append-only:
     * the slab-frame subtract/intersect math is box-specific, so shape
     * entries are never decomposed — only added or cleared wholesale.
     *
     * @return false when the shape cap is hit or a core cap rejects —
     *     the state is unchanged
     */
    public boolean addShape(Selection shape) {
        if (shapes.size() >= MAX_SHAPES) {
            return false;
        }
        shapes.add(shape);
        return true;
    }

    /** The sole box when the region is exactly one box (the common case). */
    public Optional<Selection> single() {
        return boxes.size() == 1 ? Optional.of(boxes.get(0)) : Optional.empty();
    }

    /**
     * Modifier mapping (§32.6): Shift+Ctrl intersects, Shift adds,
     * Ctrl subtracts, bare selection adds.
     */
    public static Mode modeFor(boolean shiftHeld, boolean ctrlHeld) {
        if (shiftHeld && ctrlHeld) {
            return Mode.INTERSECT;
        }
        return ctrlHeld ? Mode.SUBTRACT : Mode.ADD;
    }

    // --- two-corner flow (§32.6: first corner, then the second) ---

    public boolean hasFirstCorner() {
        return hasFirstCorner;
    }

    public long firstCornerX() {
        return firstX;
    }

    public long firstCornerY() {
        return firstY;
    }

    public long firstCornerZ() {
        return firstZ;
    }

    /** Arm the first corner (replaces any pending one). */
    public void beginCorner(long x, long y, long z) {
        hasFirstCorner = true;
        firstX = x;
        firstY = y;
        firstZ = z;
    }

    /** Disarm a pending first corner without touching the region. */
    public void clearCorner() {
        hasFirstCorner = false;
    }

    /**
     * Complete a two-corner selection: normalizes the corners to an
     * inclusive bbox and applies {@code mode}. Clears the pending first
     * corner either way.
     *
     * @return false when the result would violate {@link #MAX_BOXES} or a
     *     core cap — the state is unchanged
     */
    public boolean addCornerPair(long x1, long y1, long z1, long x2, long y2, long z2,
            Mode mode) {
        clearCorner();
        Selection box = Selection.box(
                Math.min(x1, x2), Math.min(y1, y2), Math.min(z1, z2),
                Math.max(x1, x2), Math.max(y1, y2), Math.max(z1, z2));
        try {
            switch (mode) {
                case ADD -> {
                    return addBox(box);
                }
                case SUBTRACT -> {
                    return subtractBox(box);
                }
                case INTERSECT -> {
                    return intersectBox(box);
                }
                default -> throw new IllegalStateException(mode.toString());
            }
        } catch (DeltaException rejected) {
            return false;
        }
    }

    /**
     * Append one box (identical boxes dedup by coordinates — {@link
     * Selection} carries no equals contract; cap {@link #MAX_BOXES}).
     */
    public boolean addBox(Selection box) {
        for (Selection existing : boxes) {
            if (sameBox(existing, box)) {
                return true; // identical box already selected — no-op
            }
        }
        if (boxes.size() >= MAX_BOXES) {
            return false;
        }
        boxes.add(box);
        return true;
    }

    /**
     * Subtract one box from every box in the region: the disjoint slab
     * frame documented on the class (≤ 6 fragments per box). Rejects
     * (unchanged) when the total fragment count would exceed
     * {@link #MAX_BOXES}.
     */
    public boolean subtractBox(Selection b) {
        List<Selection> result = new ArrayList<>(boxes.size() + 8);
        for (Selection a : boxes) {
            result.addAll(subtractOne(a, b));
            if (result.size() > MAX_BOXES) {
                return false;
            }
        }
        boxes.clear();
        boxes.addAll(result);
        return true;
    }

    private static List<Selection> subtractOne(Selection a, Selection b) {
        if (b.maxX() < a.minX() || b.minX() > a.maxX()
                || b.maxY() < a.minY() || b.minY() > a.maxY()
                || b.maxZ() < a.minZ() || b.minZ() > a.maxZ()) {
            return List.of(a); // disjoint — the box survives untouched
        }
        long[][] x = axisSplit(a.minX(), a.maxX(), b.minX(), b.maxX());
        long[][] y = axisSplit(a.minY(), a.maxY(), b.minY(), b.maxY());
        long[][] z = axisSplit(a.minZ(), a.maxZ(), b.minZ(), b.maxZ());
        // x/y/z = {low, middle, high} per axis; empty ranges are null. After
        // the disjoint early-return every axis overlaps, so each middle is
        // valid. The x pair spans a's FULL y/z, the y pair the x overlap and
        // a's full z, the z pair both overlaps — the nesting levels are
        // pairwise disjoint and cover every point outside b exactly once.
        long[] fullY = {a.minY(), a.maxY()};
        long[] fullZ = {a.minZ(), a.maxZ()};
        List<Selection> out = new ArrayList<>(6);
        addSlab(out, x[0], fullY, fullZ); // x-low
        addSlab(out, x[2], fullY, fullZ); // x-high
        addSlab(out, x[1], y[0], fullZ); // y-low
        addSlab(out, x[1], y[2], fullZ); // y-high
        addSlab(out, x[1], y[1], z[0]); // z-low
        addSlab(out, x[1], y[1], z[2]); // z-high
        return out;
    }

    /**
     * Splits [aMin, aMax] relative to [bMin, bMax] into {low, middle,
     * high} inclusive ranges; an empty side is null. The middle is the
     * overlap (or the full range when the axes are disjoint — callers
     * early-return in that case).
     */
    private static long[][] axisSplit(long aMin, long aMax, long bMin, long bMax) {
        long ovLo = Math.max(aMin, bMin);
        long ovHi = Math.min(aMax, bMax);
        long[] low = ovLo > aMin ? new long[] {aMin, ovLo - 1} : null;
        long[] mid = new long[] {ovLo, ovHi};
        long[] high = ovHi < aMax ? new long[] {ovHi + 1, aMax} : null;
        return new long[][] {low, mid, high};
    }

    private static void addSlab(List<Selection> out, long[] xRange, long[] yRange,
            long[] zRange) {
        if (xRange == null || yRange == null || zRange == null) {
            return;
        }
        if (xRange[0] > xRange[1] || yRange[0] > yRange[1] || zRange[0] > zRange[1]) {
            return;
        }
        out.add(Selection.box(xRange[0], yRange[0], zRange[0],
                xRange[1], yRange[1], zRange[1]));
    }

    /** Intersect every box with {@code b}; empties drop (region may empty). */
    public boolean intersectBox(Selection b) {
        List<Selection> result = new ArrayList<>(boxes.size());
        for (Selection a : boxes) {
            long minX = Math.max(a.minX(), b.minX());
            long minY = Math.max(a.minY(), b.minY());
            long minZ = Math.max(a.minZ(), b.minZ());
            long maxX = Math.min(a.maxX(), b.maxX());
            long maxY = Math.min(a.maxY(), b.maxY());
            long maxZ = Math.min(a.maxZ(), b.maxZ());
            if (minX <= maxX && minY <= maxY && minZ <= maxZ) {
                result.add(Selection.box(minX, minY, minZ, maxX, maxY, maxZ));
            }
        }
        boxes.clear();
        boxes.addAll(result);
        return true;
    }

    /** Inflate every box by {@code n} blocks per side (§32.6 expand). */
    public boolean expand(long n) {
        if (n < 0) {
            throw new IllegalArgumentException("expand delta must be >= 0: " + n);
        }
        List<Selection> result = inflate(boxes, n);
        if (result == null) {
            return false;
        }
        boxes.clear();
        boxes.addAll(result);
        return true;
    }

    /**
     * Deflate every box by {@code n} blocks per side (§32.6 contract);
     * boxes that vanish are dropped.
     */
    public boolean contract(long n) {
        if (n < 0) {
            throw new IllegalArgumentException("contract delta must be >= 0: " + n);
        }
        List<Selection> result = inflate(boxes, -n);
        boxes.clear();
        boxes.addAll(result);
        return true;
    }

    /**
     * Shared inflate/deflate: positive {@code delta} expands outward,
     * negative contracts inward. Returns null when a cap rejects
     * (expand); contract drops vanishing boxes and never rejects.
     */
    private static List<Selection> inflate(List<Selection> src, long delta) {
        boolean expanding = delta > 0;
        long magnitude = Math.abs(delta);
        List<Selection> out = new ArrayList<>(src.size());
        try {
            for (Selection box : src) {
                if (!expanding && vanishes(box, magnitude)) {
                    continue; // a span narrower than 2n drops on contract
                }
                out.add(Selection.box(
                        expanding ? box.minX() - magnitude : box.minX() + magnitude,
                        expanding ? box.minY() - magnitude : box.minY() + magnitude,
                        expanding ? box.minZ() - magnitude : box.minZ() + magnitude,
                        expanding ? box.maxX() + magnitude : box.maxX() - magnitude,
                        expanding ? box.maxY() + magnitude : box.maxY() - magnitude,
                        expanding ? box.maxZ() + magnitude : box.maxZ() - magnitude));
            }
        } catch (DeltaException rejected) {
            return null;
        }
        return out;
    }

    /** True when deflating every axis by {@code n} empties the box. */
    private static boolean vanishes(Selection box, long n) {
        long need = 2 * n; // deflation eats n from each side
        return box.maxX() - box.minX() < need
                || box.maxY() - box.minY() < need
                || box.maxZ() - box.minZ() < need;
    }

    /**
     * Translate every box (gizmo drag and arrow-key nudge, §32.6:4239-
     * 4242): integer block coordinates, all boxes move together.
     *
     * @return false when a core cap rejects — unchanged
     */
    public boolean translate(long dx, long dy, long dz) {
        List<Selection> out = new ArrayList<>(boxes.size());
        try {
            for (Selection box : boxes) {
                out.add(Selection.box(
                        box.minX() + dx, box.minY() + dy, box.minZ() + dz,
                        box.maxX() + dx, box.maxY() + dy, box.maxZ() + dz));
            }
        } catch (DeltaException rejected) {
            return false;
        }
        boxes.clear();
        boxes.addAll(out);
        return true;
    }

    /** Drop the region and any pending corner. */
    public void clear() {
        boxes.clear();
        shapes.clear();
        clearCorner();
    }

    /**
     * The union bbox of the region (gizmo anchor, size readout, paste
     * placement); empty when the region is empty.
     */
    public Optional<Selection> boundingBox() {
        if (boxes.isEmpty() && shapes.isEmpty()) {
            return Optional.empty();
        }
        long minX = Long.MAX_VALUE;
        long minY = Long.MAX_VALUE;
        long minZ = Long.MAX_VALUE;
        long maxX = Long.MIN_VALUE;
        long maxY = Long.MIN_VALUE;
        long maxZ = Long.MIN_VALUE;
        for (Selection box : all()) {
            minX = Math.min(minX, box.minX());
            minY = Math.min(minY, box.minY());
            minZ = Math.min(minZ, box.minZ());
            maxX = Math.max(maxX, box.maxX());
            maxY = Math.max(maxY, box.maxY());
            maxZ = Math.max(maxZ, box.maxZ());
        }
        return Optional.of(Selection.box(minX, minY, minZ, maxX, maxY, maxZ));
    }

    /** Sum of per-entry volume upper bounds (§20.12; overlaps overcount). */
    public long volume() {
        long total = 0;
        for (Selection entry : all()) {
            total += entry.volumeUpperBound();
        }
        return total;
    }

    private static boolean sameBox(Selection a, Selection b) {
        return a.minX() == b.minX() && a.minY() == b.minY() && a.minZ() == b.minZ()
                && a.maxX() == b.maxX() && a.maxY() == b.maxY() && a.maxZ() == b.maxZ();
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof SelectionState that)) {
            return false;
        }
        if (boxes.size() != that.boxes.size() || hasFirstCorner != that.hasFirstCorner
                || firstX != that.firstX || firstY != that.firstY || firstZ != that.firstZ) {
            return false;
        }
        for (int i = 0; i < boxes.size(); i++) {
            if (!sameBox(boxes.get(i), that.boxes.get(i))) {
                return false;
            }
        }
        return true;
    }

    @Override
    public int hashCode() {
        int result = boxes.size();
        for (Selection box : boxes) {
            result = 31 * result + Long.hashCode(box.minX());
            result = 31 * result + Long.hashCode(box.minY());
            result = 31 * result + Long.hashCode(box.minZ());
            result = 31 * result + Long.hashCode(box.maxX());
            result = 31 * result + Long.hashCode(box.maxY());
            result = 31 * result + Long.hashCode(box.maxZ());
        }
        result = 31 * result + (hasFirstCorner ? 1 : 0);
        result = 31 * result + Long.hashCode(firstX);
        result = 31 * result + Long.hashCode(firstY);
        result = 31 * result + Long.hashCode(firstZ);
        return result;
    }
}
