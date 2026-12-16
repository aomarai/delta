package com.aomarai.delta.client.ui.dock;

import java.util.List;

/**
 * The docking model of §32.15: "a tree of nodes (split with orientation
 * and ratio, tab group, floating window)". The spike implements splits
 * and tab groups — floating windows arrive with UI1's shell — and the
 * tree is pure immutable data, serialized by {@link DockLayoutCodec} to
 * versioned JSON with a validated fallback.
 */
public sealed interface DockNode {

    /** A leaf: one dockable panel, by stable id. */
    record Panel(String id) implements DockNode {
        public Panel {
            if (id == null || id.isEmpty()) {
                throw new IllegalArgumentException("panel id");
            }
        }
    }

    /** A split with orientation and ratio; ratio is the first child's share in (0,1). */
    record Split(Orientation orientation, double ratio, DockNode first, DockNode second)
            implements DockNode {

        public enum Orientation { HORIZONTAL, VERTICAL }

        public Split {
            if (orientation == null || first == null || second == null) {
                throw new IllegalArgumentException("split parts");
            }
            if (!(ratio > 0.0) || !(ratio < 1.0)) {
                throw new IllegalArgumentException("ratio out of (0,1): " + ratio);
            }
        }
    }

    /** A tab group: ordered panel ids plus the active index. */
    record TabGroup(List<String> panelIds, int activeIndex) implements DockNode {
        public TabGroup {
            panelIds = List.copyOf(panelIds);
            if (panelIds.isEmpty()) {
                throw new IllegalArgumentException("tab group needs panels");
            }
            if (activeIndex < 0 || activeIndex >= panelIds.size()) {
                throw new IllegalArgumentException("activeIndex out of range: "
                        + activeIndex);
            }
            for (String id : panelIds) {
                if (id == null || id.isEmpty()) {
                    throw new IllegalArgumentException("tab panel id");
                }
            }
        }
    }
}
