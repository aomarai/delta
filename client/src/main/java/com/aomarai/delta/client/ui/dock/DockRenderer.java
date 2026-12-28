package com.aomarai.delta.client.ui.dock;

import com.aomarai.delta.client.ui.icons.IconAtlas;
import com.aomarai.delta.client.ui.layout.LayoutBox;
import com.aomarai.delta.client.ui.layout.LayoutEngine;
import com.aomarai.delta.client.ui.layout.LayoutNode;
import com.aomarai.delta.client.ui.layout.LayoutResult;
import com.aomarai.delta.client.ui.layout.SizeMeasurer;
import com.aomarai.delta.client.ui.layout.SizeSpec;
import com.aomarai.delta.client.ui.tokens.TokenTheme;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.Identifier;

/**
 * The dock draw surface (§32.4 docks; §32.19 UI0→UI1 shared code):
 * maps a dock tree through the layout engine and paints it with theme
 * tokens. Extracted from the #148 spike screen for #149 — the spike and
 * the editor shell (plus its floating-window overlay, which draws
 * floaters as trees through the same methods) share one implementation.
 *
 * <p>Rules proven in the #148 capture review, kept verbatim:
 * <ul>
 *   <li>engine boxes are DOCK-LOCAL — every draw adds the (ox, oy)
 *       origin;</li>
 *   <li>the atlas identifier is the verbatim resource location carrying
 *       {@code textures/} and {@code .png} (misses fail SILENTLY —
 *       missingno magenta is the only symptom);</li>
 *   <li>the raw 9-arg {@code blit} takes destination CORNERS and
 *       NORMALIZED UVs (verified against the shipped bytecode).</li>
 * </ul>
 */
public final class DockRenderer {

    /** Mod-texture location of the build-time baked atlas (§32.5). */
    public static final Identifier ATLAS_ID =
            Identifier.parse("delta:textures/ui/icons/atlas.png");

    private final TokenTheme theme;
    private final Font font;
    /** #168 (§32.13): text-scale factor for the glyph draw seam. */
    private final float uiScale;
    private final LayoutEngine engine = new LayoutEngine();
    private final SizeMeasurer measurer;

    /**
     * The 2-arg form delegates at scale 1f: raw MC draw calls,
     * byte-identical to the pre-#168 path (ToolkitSpikeScreen relies
     * on it — the spike golden sha must not move).
     */
    public DockRenderer(TokenTheme theme, Font font) {
        this(theme, font, 1f);
    }

    public DockRenderer(TokenTheme theme, Font font, float uiScale) {
        this.theme = theme;
        this.font = font;
        this.uiScale = uiScale;
        this.measurer = node -> theme.spacing().rowHeight();
    }

    /** Scaled line height for centring text in scaled boxes. */
    private int textLineH() {
        return uiScale == 1f ? font.lineHeight
                : Math.max(1, Math.round(font.lineHeight * uiScale));
    }

    /** Scaled text-width metric. */
    private int textWidth(String text) {
        return uiScale == 1f ? font.width(text)
                : Math.max(0, Math.round(font.width(text) * uiScale));
    }

    /**
     * #168 glyph seam: at 1f the raw MC call; off 1f the pose scales
     * the glyphs by the SAME factor UiScale scaled the metrics by.
     */
    private void drawText(GuiGraphics gui, String text, float x, float y,
            int color) {
        if (uiScale == 1f) {
            gui.drawString(font, text, (int) x, (int) y, color);
            return;
        }
        // gui.pose() is this MC version's 2D matrix stack
        // (Matrix3x2fStack): two-arg translate/scale, pushMatrix/pop.
        gui.pose().pushMatrix();
        gui.pose().translate(x, y);
        gui.pose().scale(uiScale, uiScale);
        gui.drawString(font, text, 0, 0, color);
        gui.pose().popMatrix();
    }

    /**
     * The dock→layout mapping: panels are header + body, splits become
     * weighted rows/columns (weights = the dock ratio, so
     * largest-remainder rounding keeps the ratio px-identical on every
     * platform), tab groups a strip + the active body. A collapsed
     * panel's body is fixed at 0 — the header alone remains (§32.4
     * collapsible panels, #213).
     */
    public LayoutNode dockToLayout(DockNode node) {
        return dockToLayout(node, theme.spacing(), Set.of());
    }

    /** Collapse-aware form of {@link #dockToLayout(DockNode)}. */
    public LayoutNode dockToLayout(DockNode node, Set<String> collapsed) {
        return dockToLayout(node, theme.spacing(), collapsed);
    }

    /**
     * The mapping itself, spacing-parameterized so the collapse geometry
     * is unit-testable without a Font.
     */
    public static LayoutNode dockToLayout(DockNode node, TokenTheme.Spacing spacing,
            Set<String> collapsed) {
        int gap = spacing.pad4();
        return switch (node) {
            case DockNode.Panel p -> LayoutNode.column(gap,
                    new LayoutNode.Child(SizeSpec.fixed(spacing.rowHeight()),
                            LayoutNode.leaf()),
                    new LayoutNode.Child(
                            collapsed.contains(p.id()) ? SizeSpec.fixed(0)
                                    : SizeSpec.grow(1, 0, 10000),
                            LayoutNode.leaf()));
            case DockNode.Split s -> {
                double w1 = s.ratio() * 100.0;
                double w2 = (1.0 - s.ratio()) * 100.0;
                LayoutNode first = dockToLayout(s.first(), spacing, collapsed);
                LayoutNode second = dockToLayout(s.second(), spacing, collapsed);
                if (s.orientation() == DockNode.Split.Orientation.HORIZONTAL) {
                    yield LayoutNode.row(gap,
                            splitChild(s.first(), w1, 80, first, spacing, collapsed),
                            splitChild(s.second(), w2, 80, second, spacing, collapsed));
                }
                yield LayoutNode.column(gap,
                        splitChild(s.first(), w1, 40, first, spacing, collapsed),
                        splitChild(s.second(), w2, 40, second, spacing, collapsed));
            }
            case DockNode.TabGroup t -> LayoutNode.column(gap,
                    new LayoutNode.Child(SizeSpec.fixed(spacing.rowHeight()),
                            LayoutNode.leaf()),
                    new LayoutNode.Child(SizeSpec.grow(1, 0, 10000),
                            LayoutNode.leaf()));
        };
    }

    /**
     * A split child: a fully-collapsed subtree takes its fixed content
     * height (header + gap, plus children for nested splits) so the
     * expanded sibling reflows into the freed space; anything else
     * grows by weight.
     */
    private static LayoutNode.Child splitChild(DockNode node, double weight, int min,
            LayoutNode child, TokenTheme.Spacing spacing, Set<String> collapsed) {
        Integer fixed = fixedHeight(node, spacing, collapsed);
        if (fixed != null) {
            return new LayoutNode.Child(SizeSpec.fixed(fixed), child);
        }
        return new LayoutNode.Child(SizeSpec.grow(weight, min, 10000), child);
    }

    /**
     * The fixed height a subtree needs when every leaf is collapsed
     * (header + gap per panel; nested splits sum/max), or null when
     * any leaf is expanded or a tab group (both must grow).
     */
    private static Integer fixedHeight(DockNode node, TokenTheme.Spacing spacing,
            Set<String> collapsed) {
        return switch (node) {
            case DockNode.Panel p -> collapsed.contains(p.id())
                    ? spacing.rowHeight() + spacing.pad4() : null;
            case DockNode.Split s -> {
                Integer first = fixedHeight(s.first(), spacing, collapsed);
                Integer second = fixedHeight(s.second(), spacing, collapsed);
                if (first == null || second == null) {
                    yield null;
                }
                yield s.orientation() == DockNode.Split.Orientation.VERTICAL
                        ? first + spacing.pad4() + second : Math.max(first, second);
            }
            case DockNode.TabGroup t -> null;
        };
    }

    /**
     * A panel-body painter (#151 UI2): the shell decorates the dock with
     * real content. {@link #drawPanelBody} returning true consumes the
     * body — the renderer then skips the stub ("elevation-1 body");
     * returning false keeps the stub. The box is the panel's BODY rect
     * (absolute, origin-adjusted), below the header.
     */
    public interface PanelDecorator {

        /** The panel's translated title; null → the stub "panel:&lt;id&gt;". */
        default String panelTitle(String panelId) {
            return null;
        }

        /** Draws the panel body; true = consumed (the stub is skipped). */
        boolean drawPanelBody(GuiGraphics gui, String panelId,
                int x, int y, int w, int h);

        /**
         * Flushes the popups the walk deferred (#151 UI2): called after
         * every panel is drawn so an open dropdown floats above the
         * panels drawn after its owner (§32.7 "windows and panels").
         */
        default void drawPopups(GuiGraphics gui) {
        }
    }

    /** Lay the tree out for (w, h) and draw it at the (ox, oy) origin. */
    public void drawDock(GuiGraphics gui, DockNode root, int ox, int oy, int w, int h) {
        drawDock(gui, root, ox, oy, w, h, null);
    }

    /**
     * {@link #drawDock} with a panel decorator (#151 UI2). The null
     * decorator is the UI1 path: the spike and the shell's stub panels
     * draw byte-identically to #149.
     */
    public void drawDock(GuiGraphics gui, DockNode root, int ox, int oy, int w, int h,
            PanelDecorator decorator) {
        drawDock(gui, root, ox, oy, w, h, decorator, Set.of());
    }

    /** The collapse-aware form: collapsed panels draw header-only. */
    public void drawDock(GuiGraphics gui, DockNode root, int ox, int oy, int w, int h,
            PanelDecorator decorator, Set<String> collapsed) {
        LayoutResult result = engine.layout(dockToLayout(root, collapsed), w, h, measurer);
        drawDockNode(gui, root, result.boxes().iterator(), ox, oy, decorator, collapsed);
        if (decorator != null) {
            decorator.drawPopups(gui);
        }
    }

    /** One docked panel's on-screen rectangle (absolute, origin-adjusted). */
    public record PanelBox(String id, int x, int y, int w, int h) {}

    /**
     * The panel rectangles under (ox, oy, w, h) in pre-order — the shell
     * hit-tests panel headers against these. Same lockstep walk as
     * {@link #drawDock}: every node consumes its own box(es), results are
     * made absolute.
     */
    public List<PanelBox> panelBoxes(DockNode root, int ox, int oy, int w, int h) {
        return panelBoxes(root, ox, oy, w, h, Set.of());
    }

    /** The collapse-aware form of {@link #panelBoxes}. */
    public List<PanelBox> panelBoxes(DockNode root, int ox, int oy, int w, int h,
            Set<String> collapsed) {
        List<PanelBox> out = new ArrayList<>();
        collectPanels(root, engine.layout(dockToLayout(root, collapsed), w, h, measurer)
                .boxes().iterator(), ox, oy, out);
        return out;
    }

    private void collectPanels(DockNode node, Iterator<LayoutBox> boxes,
            int ox, int oy, List<PanelBox> out) {
        LayoutBox box = boxes.next();
        switch (node) {
            case DockNode.Panel p -> {
                boxes.next(); // header leaf
                boxes.next(); // body leaf
                out.add(new PanelBox(p.id(), ox + box.x(), oy + box.y(),
                        box.width(), box.height()));
            }
            case DockNode.Split s -> {
                collectPanels(s.first(), boxes, ox, oy, out);
                collectPanels(s.second(), boxes, ox, oy, out);
            }
            case DockNode.TabGroup t -> {
                boxes.next(); // strip leaf
                boxes.next(); // body leaf
            }
            default -> throw new IllegalStateException("unreachable");
        }
    }

    /**
     * Blits one square icon rect from the baked atlas — destination
     * corners + normalized UVs, the raw-overload contract above.
     */
    public static void drawAtlasRect(GuiGraphics gui, IconAtlas.Atlas atlas,
            int dx, int dy, IconAtlas.IconRect r) {
        float aw = atlas.width();
        float ah = atlas.height();
        int size = r.w();
        gui.blit(ATLAS_ID,
                dx, dy, dx + size, dy + size,
                r.x() / aw, (r.x() + r.w()) / aw,
                r.y() / ah, (r.y() + r.h()) / ah);
    }

    /** Walks the dock tree in lockstep with the engine's pre-order boxes. */
    private void drawDockNode(GuiGraphics gui, DockNode node,
            Iterator<LayoutBox> boxes, int ox, int oy, PanelDecorator decorator,
            Set<String> collapsed) {
        LayoutBox box = boxes.next();
        int x = ox + box.x();
        int y = oy + box.y();
        switch (node) {
            case DockNode.Panel p -> {
                // Engine boxes are dock-local; EVERY draw must add the
                // dock origin (ox, oy) — run6's capture review caught the
                // header/body/swatch drawing raw box coords.
                LayoutBox header = boxes.next();
                LayoutBox body = boxes.next();
                int hx = ox + header.x();
                int hy = oy + header.y();
                int bx = ox + body.x();
                int by = oy + body.y();
                gui.fill(x, y, x + box.width(), y + box.height(),
                        theme.colors().surface2());
                gui.fill(hx, hy, hx + header.width(), hy + header.height(),
                        theme.colors().surface1());
                String title = decorator == null ? null : decorator.panelTitle(p.id());
                drawText(gui, title != null ? title : "panel:" + p.id(),
                        hx + theme.spacing().pad4(),
                        hy + (header.height() - textLineH()) / 2,
                        theme.colors().textPrimary());
                // The collapse chevron (#213): right-aligned, clickable
                // anywhere on the header strip (the shell hit-tests it).
                boolean isCollapsed = collapsed.contains(p.id());
                String chevron = isCollapsed ? "▸" : "▾";
                drawText(gui, chevron,
                        hx + header.width() - theme.spacing().pad4() - textWidth(chevron),
                        hy + (header.height() - textLineH()) / 2,
                        theme.colors().textSecondary());
                boolean bodyDrawn = false;
                if (body.height() > 0) {
                    bodyDrawn = decorator != null && decorator.drawPanelBody(
                            gui, p.id(), bx, by, body.width(), body.height());
                    if (!bodyDrawn) {
                        gui.fill(bx + theme.spacing().pad4(),
                                by + theme.spacing().pad4(),
                                bx + theme.spacing().pad4() + 16,
                                by + theme.spacing().pad4() + 16,
                                theme.colors().accent());
                        drawText(gui, "elevation-1 body",
                                bx + theme.spacing().pad4() + 24,
                                by + theme.spacing().pad4() + 4,
                                theme.colors().textSecondary());
                    }
                }
                gui.renderOutline(x, y, box.width(), box.height(),
                        theme.colors().border());
            }
            case DockNode.Split s -> {
                // The node's own box was consumed at the top of this method;
                // it tiles into its children, and each child consumes its own
                // box at the top of its recursive call (engine pre-order
                // emits exactly one box per LayoutNode — LayoutEngine.place).
                drawDockNode(gui, s.first(), boxes, ox, oy, decorator, collapsed);
                drawDockNode(gui, s.second(), boxes, ox, oy, decorator, collapsed);
            }
            case DockNode.TabGroup t -> {
                // Container box consumed above; strip and body are the two
                // leaf children dockToLayout gives the tab group. Raw
                // engine boxes are dock-local — add the (ox, oy) origin.
                LayoutBox strip = boxes.next();
                LayoutBox body = boxes.next();
                int sx = ox + strip.x();
                int sy = oy + strip.y();
                int cx = sx;
                for (int i = 0; i < t.panelIds().size(); i++) {
                    String id = t.panelIds().get(i);
                    int tw = textWidth(id) + theme.spacing().pad8();
                    boolean active = i == t.activeIndex();
                    gui.fill(cx, sy, cx + tw, sy + strip.height(),
                            active ? theme.colors().accent()
                                    : theme.colors().surface1());
                    drawText(gui, id, cx + theme.spacing().pad4(),
                            sy + (strip.height() - textLineH()) / 2,
                            active ? theme.colors().accentText()
                                    : theme.colors().textSecondary());
                    cx += tw + theme.spacing().pad4();
                }
                String activeId = t.panelIds().get(t.activeIndex());
                int bx = ox + body.x();
                int by = oy + body.y();
                gui.fill(bx, by, bx + body.width(), by + body.height(),
                        theme.colors().surface1());
                drawText(gui, "tabs: active=" + activeId,
                        bx + theme.spacing().pad4(),
                        by + theme.spacing().pad4(),
                        theme.colors().textPrimary());
                gui.renderOutline(bx, by, body.width(), body.height(),
                        theme.colors().border());
            }
        }
    }
}
