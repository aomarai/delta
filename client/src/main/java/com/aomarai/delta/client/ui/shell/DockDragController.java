package com.aomarai.delta.client.ui.shell;

import com.aomarai.delta.client.ui.dock.DockNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The dock drag & drop model (§32.7 "docking with visible drop targets,
 * tabbing, floating windows remember position, collapse to title bar";
 * §32.4 "panels are dockable"). Pure: the screen owns the pointer state
 * machine (drag start, ghost painting, drop-target highlight from
 * {@link #zoneAt}), this class decides the outcomes — detach to
 * floating, move/collapse floaters, re-dock at an edge or tabify at
 * center — and keeps the dock tree well-formed at every step.
 *
 * <p>Tree surgery rules (§32.4 "the dock area is ... split into panels"):
 * <ul>
 *   <li>detaching a direct Panel node replaces it with nothing — the
 *       parent Split collapses to its remaining child, a lone child of a
 *       root Split becomes that child, a root Panel detaches to a null
 *       (empty) tree;</li>
 *   <li>detaching a TabGroup member shrinks the group; a group reduced
 *       to one member becomes that member's bare panel;</li>
 *   <li>re-docking at an edge wraps the tree in a Split giving the
 *       incoming content {@link #EDGE_RATIO}; CENTER tabifies — the
 *       content's panel ids merge into the first Panel/TabGroup found
 *       pre-order (tree null → the content becomes the tree).</li>
 * </ul>
 * Surgery matches DockNode instances by identity ({@code ==}) — the
 * screen always passes instances from the current tree; panel ids are
 * matched by value (they are unique per tree by the codec invariant).
 */
public final class DockDragController {

    /** Drop-zone edge thickness in logical px (§32.7 "visible drop targets"). */
    public static final int EDGE = 24;

    /** Share an edge re-dock gives the incoming content (the dock keeps the rest). */
    public static final double EDGE_RATIO = 0.3;

    /** The five drop zones (§32.7). */
    public enum Zone { LEFT, RIGHT, TOP, BOTTOM, CENTER }

    /** A successful detach: the tree without the panel + its floating window. */
    public record Detached(DockNode tree, FloatingWindow floating) {}

    /** A successful re-dock: the new tree + the floaters minus the source. */
    public record Redocked(DockNode tree, List<FloatingWindow> floaters) {}

    private DockDragController() {}

    /**
     * The zone under pointer (px, py) within the dock rectangle at
     * (dockX, dockY, dockW, dockH): edge strips win over center;
     * corners go to the horizontal edges (matching the dock's default
     * side-by-side split); outside the rectangle → empty.
     */
    public static Optional<Zone> zoneAt(int dockX, int dockY, int dockW, int dockH,
            double px, double py) {
        if (px < dockX || px >= dockX + dockW || py < dockY || py >= dockY + dockH) {
            return Optional.empty();
        }
        if (px < dockX + EDGE) {
            return Optional.of(Zone.LEFT);
        }
        if (px >= dockX + dockW - EDGE) {
            return Optional.of(Zone.RIGHT);
        }
        if (py < dockY + EDGE) {
            return Optional.of(Zone.TOP);
        }
        if (py >= dockY + dockH - EDGE) {
            return Optional.of(Zone.BOTTOM);
        }
        return Optional.of(Zone.CENTER);
    }

    /**
     * Detach the panel {@code panelId} into a floating window at (x, y)
     * (clamped ≥ 0 by the screen; negative input here is rejected by
     * FloatingWindow's validation). Empty when the id is not in the tree
     * or the tree is null.
     */
    public static Optional<Detached> detach(DockNode tree, String panelId, int x, int y) {
        if (tree == null || panelId == null) {
            return Optional.empty();
        }
        Detached d = detachRec(tree, panelId, x, y);
        return Optional.ofNullable(d);
    }

    private static Detached detachRec(DockNode node, String panelId, int x, int y) {
        if (node instanceof DockNode.Panel p) {
            if (p.id().equals(panelId)) {
                return new Detached(null, floatingFor(p, x, y));
            }
            return null;
        }
        if (node instanceof DockNode.Split s) {
            if (s.first() instanceof DockNode.Panel p1 && p1.id().equals(panelId)) {
                return new Detached(s.second(), floatingFor(p1, x, y));
            }
            if (s.second() instanceof DockNode.Panel p2 && p2.id().equals(panelId)) {
                return new Detached(s.first(), floatingFor(p2, x, y));
            }
            Detached inFirst = detachRec(s.first(), panelId, x, y);
            if (inFirst != null) {
                return inFirst.tree() == null
                        ? new Detached(s.second(), inFirst.floating())
                        : new Detached(new DockNode.Split(s.orientation(), s.ratio(),
                                inFirst.tree(), s.second()), inFirst.floating());
            }
            Detached inSecond = detachRec(s.second(), panelId, x, y);
            if (inSecond != null) {
                return inSecond.tree() == null
                        ? new Detached(s.first(), inSecond.floating())
                        : new Detached(new DockNode.Split(s.orientation(), s.ratio(),
                                s.first(), inSecond.tree()), inSecond.floating());
            }
            return null;
        }
        if (node instanceof DockNode.TabGroup g) {
            int idx = g.panelIds().indexOf(panelId);
            if (idx < 0) {
                return null;
            }
            List<String> remaining = new ArrayList<>(g.panelIds());
            remaining.remove(idx);
            DockNode shrunk;
            if (remaining.isEmpty()) {
                shrunk = null;
            } else if (remaining.size() == 1) {
                shrunk = new DockNode.Panel(remaining.get(0));
            } else {
                shrunk = new DockNode.TabGroup(remaining, 0);
            }
            return new Detached(shrunk,
                    floatingForTab(new DockNode.TabGroup(List.of(panelId), 0), x, y));
        }
        return null;
    }

    private static FloatingWindow floatingFor(DockNode.Panel panel, int x, int y) {
        return new FloatingWindow(Math.max(0, x), Math.max(0, y),
                FloatingWindow.DEFAULT_W, FloatingWindow.DEFAULT_H, false, panel);
    }

    /**
     * A TabGroup member detach floats the member as a single-tab group
     * (the tab strip stays usable inside the floating window).
     */
    private static FloatingWindow floatingForTab(DockNode.TabGroup single,
            int x, int y) {
        return new FloatingWindow(Math.max(0, x), Math.max(0, y),
                FloatingWindow.DEFAULT_W, FloatingWindow.DEFAULT_H, false, single);
    }

    /** The floaters list with entry {@code index} moved to (nx, ny). */
    public static List<FloatingWindow> moved(List<FloatingWindow> floaters, int index,
            int nx, int ny) {
        List<FloatingWindow> out = new ArrayList<>(floaters);
        out.set(index, out.get(index).moved(nx, ny));
        return List.copyOf(out);
    }

    /** The floaters list with entry {@code index} collapse-toggled. */
    public static List<FloatingWindow> toggled(List<FloatingWindow> floaters, int index) {
        List<FloatingWindow> out = new ArrayList<>(floaters);
        out.set(index, out.get(index).toggled());
        return List.copyOf(out);
    }

    /**
     * Re-dock floaters entry {@code index}: remove it from the list and
     * place its content per {@code zone} — edge wrap or center tabify
     * (see class javadoc). A null tree accepts the content as the new
     * tree. The result's tree is never null when floaters was non-empty.
     */
    public static Redocked redock(DockNode tree, List<FloatingWindow> floaters,
            int index, Zone zone) {
        FloatingWindow f = floaters.get(index);
        List<FloatingWindow> rest = new ArrayList<>(floaters);
        rest.remove(index);
        DockNode content = f.content();
        DockNode tree2 = switch (zone) {
            case LEFT -> wrap(tree, content, DockNode.Split.Orientation.HORIZONTAL,
                    EDGE_RATIO, true);
            case RIGHT -> wrap(tree, content, DockNode.Split.Orientation.HORIZONTAL,
                    1.0 - EDGE_RATIO, false);
            case TOP -> wrap(tree, content, DockNode.Split.Orientation.VERTICAL,
                    EDGE_RATIO, true);
            case BOTTOM -> wrap(tree, content, DockNode.Split.Orientation.VERTICAL,
                    1.0 - EDGE_RATIO, false);
            case CENTER -> tabify(tree, content);
        };
        return new Redocked(tree2, List.copyOf(rest));
    }

    /** Split-wrap helper: {@code incomingFirst} decides which side the content lands. */
    private static DockNode wrap(DockNode tree, DockNode content,
            DockNode.Split.Orientation orientation, double ratio, boolean incomingFirst) {
        if (tree == null) {
            return content;
        }
        return incomingFirst
                ? new DockNode.Split(orientation, ratio, content, tree)
                : new DockNode.Split(orientation, ratio, tree, content);
    }

    /**
     * Center tabify (§32.7 "tabbing"): merge the content's panel ids into
     * the first Panel/TabGroup found pre-order, replacing that node with
     * the merged group (active index 0). A null tree becomes the content.
     * Split content (not tabifiable) docks at the bottom edge instead.
     */
    private static DockNode tabify(DockNode tree, DockNode content) {
        if (tree == null) {
            return content;
        }
        if (content instanceof DockNode.Split) {
            return new DockNode.Split(DockNode.Split.Orientation.VERTICAL,
                    1.0 - EDGE_RATIO, tree, content);
        }
        return tabifyRec(tree, panelIdsOf(content));
    }

    private static DockNode tabifyRec(DockNode node, List<String> contentIds) {
        if (node instanceof DockNode.Panel p) {
            List<String> merged = new ArrayList<>();
            merged.add(p.id());
            merged.addAll(contentIds);
            return new DockNode.TabGroup(merged, 0);
        }
        if (node instanceof DockNode.TabGroup g) {
            List<String> merged = new ArrayList<>(g.panelIds());
            for (String id : contentIds) {
                if (!merged.contains(id)) {
                    merged.add(id);
                }
            }
            return new DockNode.TabGroup(merged, 0);
        }
        if (node instanceof DockNode.Split s) {
            DockNode first = tabifyRec(s.first(), contentIds);
            if (first != s.first()) {
                return new DockNode.Split(s.orientation(), s.ratio(), first, s.second());
            }
            DockNode second = tabifyRec(s.second(), contentIds);
            return new DockNode.Split(s.orientation(), s.ratio(), s.first(), second);
        }
        throw new IllegalStateException("unreachable");
    }

    /** The panel ids a floating content carries, in tab order. */
    private static List<String> panelIdsOf(DockNode node) {
        List<String> out = new ArrayList<>();
        collectIds(node, out);
        return out;
    }

    private static void collectIds(DockNode node, List<String> out) {
        switch (node) {
            case DockNode.Panel p -> out.add(p.id());
            case DockNode.TabGroup g -> out.addAll(g.panelIds());
            case DockNode.Split s -> {
                collectIds(s.first(), out);
                collectIds(s.second(), out);
            }
            default -> throw new IllegalStateException("unreachable");
        }
    }
}
