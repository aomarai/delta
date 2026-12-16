package com.aomarai.delta.client.ui.layout;

import java.util.ArrayList;
import java.util.List;

/**
 * The flexbox-like layout engine (§32.15): rows and columns with gap,
 * grow and shrink, min and max sizes — pure, deterministic and cached
 * between frames ("recomputed only on change": a changed layout IS a new
 * immutable tree, so the single-slot cache keys on node identity plus
 * constraints plus measurer).
 *
 * <p>Documented v1 simplifications (spike scope, seeded for UI1/UI2):
 *
 * <ul>
 *   <li>cross axis: children stretch to the full cross size (the flexbox
 *       default) — no per-child cross alignment yet;</li>
 *   <li>grow distribution uses largest-remainder rounding (integer px,
 *   identical on every platform);</li>
 *   <li>GROW children have zero basis: the leftover splits by weight
 *   and each share then clamps to [min, max] — min is a floor, not a
 *   base, so weights keep their ratio (flexbox semantics). A min that
 *   pushes past the container overflows visibly, never silently;</li>
 *   <li>overflow (children wider than the container) shrinks AUTO
 *   children toward their min first, then gives up: FIXED children
 *   are exact and GROW children already sit at their min. Panels
 *   must size themselves — the overflow is visible, never silent.</li>
 * </ul>
 */
public final class LayoutEngine {

    private LayoutNode cachedRoot;
    private SizeMeasurer cachedMeasurer;
    private int cachedWidth = -1;
    private int cachedHeight = -1;
    private LayoutResult cachedResult;

    /** Lay out {@code root} into {@code width × height}; cached until changed. */
    public LayoutResult layout(LayoutNode root, int width, int height,
            SizeMeasurer measurer) {
        if (root == cachedRoot && measurer == cachedMeasurer
                && width == cachedWidth && height == cachedHeight
                && cachedResult != null) {
            return cachedResult;
        }
        if (root == null) {
            throw new IllegalArgumentException("root");
        }
        if (width < 0 || height < 0) {
            throw new IllegalArgumentException("negative constraints: "
                    + width + "x" + height);
        }
        List<LayoutBox> boxes = new ArrayList<>();
        LayoutBox rootBox = place(root, 0, 0, width, height, measurer, boxes);
        LayoutResult result = new LayoutResult(rootBox, boxes);
        cachedRoot = root;
        cachedMeasurer = measurer;
        cachedWidth = width;
        cachedHeight = height;
        cachedResult = result;
        return result;
    }

    private LayoutBox place(LayoutNode node, int x, int y, int availW, int availH,
            SizeMeasurer measurer, List<LayoutBox> out) {
        LayoutBox box = new LayoutBox(node, x, y, availW, availH);
        out.add(box);
        int n = node.children().size();
        if (n == 0) {
            return box;
        }
        boolean row = node.orientation() == LayoutNode.Orientation.ROW;
        int mainAvail = row ? availW : availH;
        int cross = row ? availH : availW;

        SizeSpec[] specs = new SizeSpec[n];
        int[] sizes = new int[n];
        List<Integer> growIdx = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            LayoutNode.Child child = node.children().get(i);
            SizeSpec spec = child.spec();
            specs[i] = spec;
            switch (spec.mode()) {
                case FIXED -> sizes[i] = spec.fixedPx();
                case AUTO -> sizes[i] = clamp(
                        measurer.mainAxisSize(child.node()), spec.minPx(), spec.maxPx());
                case GROW -> {
                    sizes[i] = 0; // zero basis; min clamps the share below
                    growIdx.add(i);
                }
                default -> throw new IllegalStateException("unknown mode " + spec.mode());
            }
        }

        int total = node.gap() * (n - 1);
        for (int s : sizes) {
            total += s;
        }
        if (total < mainAvail) {
            distributeLeftover(sizes, specs, growIdx, mainAvail - total);
        } else if (total > mainAvail) {
            shrinkAuto(sizes, specs, total - mainAvail);
        }
        for (int i : growIdx) {
            sizes[i] = clamp(sizes[i], specs[i].minPx(), specs[i].maxPx());
        }

        int cursor = 0;
        for (int i = 0; i < n; i++) {
            LayoutNode.Child child = node.children().get(i);
            int cx = row ? x + cursor : x;
            int cy = row ? y : y + cursor;
            int cw = row ? sizes[i] : cross;
            int ch = row ? cross : sizes[i];
            place(child.node(), cx, cy, Math.max(0, cw), Math.max(0, ch), measurer, out);
            cursor += sizes[i] + node.gap();
        }
        return box;
    }

    /**
     * Largest-remainder grow distribution: floor each share, then hand
     * the leftover pixels to the heaviest weights first (ties broken by
     * child order). No GROW child → the extra simply stays trailing
     * space (main-axis start alignment).
     */
    private static void distributeLeftover(int[] sizes, SizeSpec[] specs,
            List<Integer> growIdx, int extra) {
        if (growIdx.isEmpty() || extra <= 0) {
            return;
        }
        double totalWeight = 0.0;
        for (int i : growIdx) {
            totalWeight += specs[i].grow();
        }
        if (totalWeight <= 0.0) {
            return;
        }
        int[] shares = new int[growIdx.size()];
        int assigned = 0;
        for (int k = 0; k < shares.length; k++) {
            shares[k] = (int) (extra * specs[growIdx.get(k)].grow() / totalWeight);
            assigned += shares[k];
        }
        int remainder = extra - assigned;
        Integer[] order = new Integer[shares.length];
        for (int k = 0; k < order.length; k++) {
            order[k] = k;
        }
        // Stable sort by weight descending → ties keep child order.
        java.util.Arrays.sort(order, (a, b) -> Double.compare(
                specs[growIdx.get(b)].grow(), specs[growIdx.get(a)].grow()));
        for (int k = 0; k < order.length && remainder > 0; k++, remainder--) {
            shares[order[k]]++;
        }
        for (int k = 0; k < shares.length; k++) {
            sizes[growIdx.get(k)] += shares[k];
        }
    }

    /** Overflow: pull AUTO children toward their min; FIXED/GROW stay. */
    private static void shrinkAuto(int[] sizes, SizeSpec[] specs, int deficit) {
        for (int i = 0; i < sizes.length && deficit > 0; i++) {
            if (specs[i].mode() == SizeSpec.Mode.AUTO) {
                int room = sizes[i] - specs[i].minPx();
                int take = Math.min(room, deficit);
                sizes[i] -= take;
                deficit -= take;
            }
        }
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}
