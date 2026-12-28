package com.aomarai.delta.client.ui.dock;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.aomarai.delta.client.ui.layout.LayoutEngine;
import com.aomarai.delta.client.ui.layout.LayoutNode;
import com.aomarai.delta.client.ui.layout.LayoutResult;
import com.aomarai.delta.client.ui.tokens.TokenTheme;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * The collapse geometry (#213): a collapsed panel's body is fixed at
 * 0 so the header alone remains, and siblings reflow into the freed
 * space. Pure — no Font, no Minecraft bootstrap.
 */
class DockRendererTest {

    private static final TokenTheme.Spacing SPACING =
            new TokenTheme.Spacing(4, 4, 8, 12, 16, 24, 24);

    private static List<Integer> heights(LayoutNode node, int w, int h) {
        LayoutResult result = new LayoutEngine().layout(node, w, h,
                n -> SPACING.rowHeight());
        return result.boxes().stream().mapToInt(b -> b.height()).boxed().toList();
    }

    @Test
    void expandedPanelGrowsItsBody() {
        // root box, header (24), body (rest of 200 - 24 - 4 gap)
        List<Integer> hs = heights(
                DockRenderer.dockToLayout(new DockNode.Panel("tool_settings"),
                        SPACING, Set.of()), 300, 200);
        assertEquals(List.of(200, 24, 172), hs);
    }

    @Test
    void collapsedPanelHasZeroBody() {
        List<Integer> hs = heights(
                DockRenderer.dockToLayout(new DockNode.Panel("tool_settings"),
                        SPACING, Set.of("tool_settings")), 300, 200);
        assertEquals(List.of(200, 24, 0), hs);
    }

    @Test
    void collapsingOnePanelFreesSpaceForItsSibling() {
        DockNode split = new DockNode.Split(DockNode.Split.Orientation.VERTICAL,
                0.5, new DockNode.Panel("a"), new DockNode.Panel("b"));
        // Expanded: each half of 200 is 98 (gap 4); bodies 98 - 24 - 4.
        List<Integer> expanded = heights(
                DockRenderer.dockToLayout(split, SPACING, Set.of()), 300, 200);
        assertEquals(List.of(200, 98, 24, 70, 98, 24, 70), expanded);
        // "a" collapsed: its box shrinks to header + gap (28), "b" reflows
        // into the freed space (168 tall, body 140).
        List<Integer> collapsed = heights(
                DockRenderer.dockToLayout(split, SPACING, Set.of("a")), 300, 200);
        assertEquals(List.of(200, 28, 24, 0, 168, 24, 140), collapsed);
    }
}
