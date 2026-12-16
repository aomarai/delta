package com.aomarai.delta.client.ui;

import com.aomarai.delta.client.ui.dock.DockLayoutCodec;
import com.aomarai.delta.client.ui.dock.DockNode;
import com.aomarai.delta.client.ui.icons.IconAtlas;
import com.aomarai.delta.client.ui.input.KeybindRouter;
import com.aomarai.delta.client.ui.layout.LayoutBox;
import com.aomarai.delta.client.ui.layout.LayoutEngine;
import com.aomarai.delta.client.ui.layout.LayoutNode;
import com.aomarai.delta.client.ui.layout.LayoutResult;
import com.aomarai.delta.client.ui.layout.SizeMeasurer;
import com.aomarai.delta.client.ui.layout.SizeSpec;
import com.aomarai.delta.client.ui.profiler.UiProfiler;
import com.aomarai.delta.client.ui.tokens.TokenTheme;
import com.aomarai.delta.client.ui.tokens.ThemeStore;
import com.aomarai.delta.client.ui.widgets.ButtonWidget;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * The #148 UI0 spike screen (§32.19 UI0 row): one dev surface that
 * exercises the whole pure toolkit live — dock tree from
 * {@link DockLayoutCodec#defaultLayout()} laid out by the engine,
 * bundled theme tokens, typography/spacing samples, the baked icon
 * atlas at both sizes, the widget state machine, the keybind router
 * and the in-dev profiler.
 *
 * <p>This class is the THIN game-facing adapter the spike design calls
 * for: every decision it makes is delegated to tested pure code
 * ({@code com.aomarai.delta.client.ui.*} — zero MC imports there);
 * here we only translate MC events into toolkit calls and toolkit
 * boxes into {@link GuiGraphics} draws. It is not unit-tested (the
 * no-server-bootstrap convention); it is proven by the nightly UI-spike
 * capture ({@code DELTA_DEV_UI_SPIKE=1} → {@code UI SPIKE OK} proof).
 *
 * <p>Not a production screen: opened by the dev keybind
 * ({@code DELTA_DEV_UI=1}, G) or the snapshot harness.
 */
public final class ToolkitSpikeScreen extends Screen {

    /**
     * Mod-texture location of the build-time baked atlas (§32.5). The path is
     * the verbatim resource location — {@code assets/<ns>/<path>} with the
     * file extension included (FilePackResources.getPathFromLocation), so the
     * identifier carries {@code textures/} and {@code .png}.
     */
    private static final Identifier ATLAS_ID =
            Identifier.parse("delta:textures/ui/icons/atlas.png");

    /** Icon names in draw order — matches client/icons/*.json. */
    private static final String[] ICON_NAMES = {"fill", "replace", "select", "move", "undo"};

    /** Token chips on the elevation/semantic row, in draw order. */
    private static final String[] COLOR_TOKENS = {
            "surface0", "surface1", "surface2", "accent",
            "add", "remove", "change", "info", "focus", "border"};

    /** Screen-level demo binding (the global dev keybind owns G). */
    private static final int KEY_INFO_DEMO = 66; // GLFW_KEY_B

    /** Widget bounds identity (widgets self-hit-test; node is inert). */
    private static final LayoutNode WIDGET_NODE = LayoutNode.leaf();

    /** The profiler the nightly capture reads for its proof line. */
    public final UiProfiler profiler = new UiProfiler();

    private final KeybindRouter router = new KeybindRouter();
    private final LayoutEngine engine = new LayoutEngine();
    private final TokenTheme theme;
    private final List<ButtonWidget> buttons = new ArrayList<>(3);
    private final SizeMeasurer dockMeasurer;
    private final StringBuilder typed = new StringBuilder();

    private ButtonWidget fillButton;
    private ButtonWidget replaceButton;
    private ButtonWidget undoButton;
    private ButtonWidget pressed;

    private IconAtlas.Atlas atlas;
    private DockNode dockRoot;
    private LayoutNode dockTree;
    private DockLayoutCodec.DockLayout dock;
    private boolean initialized;

    private int demoActions;
    private int misses;
    private double scrollSum;
    private boolean infoOpen;

    public ToolkitSpikeScreen() {
        super(Component.literal("Delta UI Spike"));
        this.theme = ThemeStore.current();
        this.dockMeasurer = node -> theme.spacing().rowHeight();
    }

    @Override
    public boolean isPauseScreen() {
        // An in-world dev screen: the world keeps running (§32.15 editor
        // coexistence), and the harness needs ticks flowing.
        return false;
    }

    /** Lazy init: the first render frame (or harness open) wires everything. */
    private void ensureInit() {
        if (initialized) {
            return;
        }
        initialized = true;
        atlas = IconAtlas.loadBaked();
        dock = DockLayoutCodec.parse(
                DockLayoutCodec.serialize(DockLayoutCodec.defaultLayout()));
        dockRoot = dock.root();
        dockTree = dockToLayout(dockRoot);
        router.register("spike.info", KEY_INFO_DEMO, 0);
        fillButton = new ButtonWidget("tool.fill", "Fill");
        replaceButton = new ButtonWidget("tool.replace", "Replace");
        // Rendered strings avoid the '§' character: the vanilla font pipeline
        // parses it as a formatting code (observed in the #148 spike capture).
        replaceButton.disable("selection required (design 22.2)");
        undoButton = new ButtonWidget("tool.undo", "Undo");
        undoButton.setFocused(true); // focus-ring demo (§32.13 visible focus)
        buttons.add(fillButton);
        buttons.add(replaceButton);
        buttons.add(undoButton);
    }

    // ---- Layout mapping: dock tree → layout tree ----

    /**
     * The spike's dock→layout mapping: panels are header + body, splits
     * become weighted rows/columns (weights = the dock ratio, so
     * largest-remainder rounding keeps the ratio px-identical on every
     * platform), tab groups a strip + the active body.
     */
    private LayoutNode dockToLayout(DockNode node) {
        int gap = theme.spacing().pad4();
        return switch (node) {
            case DockNode.Panel p -> LayoutNode.column(gap,
                    new LayoutNode.Child(SizeSpec.fixed(theme.spacing().rowHeight()),
                            LayoutNode.leaf()),
                    new LayoutNode.Child(SizeSpec.grow(1, 0, 10000),
                            LayoutNode.leaf()));
            case DockNode.Split s -> {
                double w1 = s.ratio() * 100.0;
                double w2 = (1.0 - s.ratio()) * 100.0;
                LayoutNode first = dockToLayout(s.first());
                LayoutNode second = dockToLayout(s.second());
                if (s.orientation() == DockNode.Split.Orientation.HORIZONTAL) {
                    yield LayoutNode.row(gap,
                            new LayoutNode.Child(SizeSpec.grow(w1, 80, 10000), first),
                            new LayoutNode.Child(SizeSpec.grow(w2, 80, 10000), second));
                }
                yield LayoutNode.column(gap,
                        new LayoutNode.Child(SizeSpec.grow(w1, 40, 10000), first),
                        new LayoutNode.Child(SizeSpec.grow(w2, 40, 10000), second));
            }
            case DockNode.TabGroup t -> LayoutNode.column(gap,
                    new LayoutNode.Child(SizeSpec.fixed(theme.spacing().rowHeight()),
                            LayoutNode.leaf()),
                    new LayoutNode.Child(SizeSpec.grow(1, 0, 10000),
                            LayoutNode.leaf()));
        };
    }

    // ---- Rendering ----

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        ensureInit();
        long start = System.nanoTime();
        profiler.beginFrame(start);

        int w = this.width;
        int h = this.height;
        gui.fill(0, 0, w, h, theme.colors().surface0());
        if (w < 160 || h < 160) {
            profiler.endFrame(start);
            return; // window smaller than the demo — nothing sensible to draw
        }

        TokenTheme.Spacing s = theme.spacing();
        int buttonH = Math.max(s.rowHeight(), s.controlMin());
        int widgetY = h - buttonH - s.pad8();
        int iconRowH = 32 + s.pad4() + font.lineHeight;
        int iconY = widgetY - s.pad8() - iconRowH;
        int tokenRowH = 16 + s.pad4() + font.lineHeight;
        int tokenY = iconY - s.pad8() - tokenRowH;
        int typeRowH = 2 * font.lineHeight + s.pad4();
        int typeY = tokenY - s.pad8() - typeRowH;
        int dockTop = s.rowHeight() + s.pad4();
        int dockBottom = typeY - s.pad8();

        drawTitleBar(gui, w);
        if (dockBottom - dockTop >= 60) {
            profiler.beginPanel("dock");
            drawDock(gui, s.pad8(), dockTop, w - 2 * s.pad8(), dockBottom - dockTop);
            profiler.endPanel();
            if (infoOpen) {
                // The dev overlay (profiler token, demo counters, router
                // info) sits inside the dock area; at the capture window's
                // short dock it would cover panel bodies, so it rides the
                // same B-key gate as the router lines (title bar hint).
                drawOverlay(gui, s.pad8(), dockBottom);
            }
        }
        profiler.beginPanel("typography");
        drawTypography(gui, typeY, w);
        profiler.endPanel();
        profiler.beginPanel("tokens");
        drawTokens(gui, tokenY, w);
        profiler.endPanel();
        profiler.beginPanel("icons");
        drawIcons(gui, iconY);
        profiler.endPanel();
        profiler.beginPanel("widgets");
        drawWidgets(gui, widgetY, w, buttonH);
        profiler.endPanel();

        profiler.endFrame(start);
    }

    private void drawTitleBar(GuiGraphics gui, int w) {
        TokenTheme.Spacing s = theme.spacing();
        gui.fill(0, 0, w, s.rowHeight(), theme.colors().surface2());
        int y = (s.rowHeight() - font.lineHeight) / 2;
        gui.drawString(font, "Delta UI Spike — UI0 toolkit (design 32.19)",
                s.pad8(), y, theme.colors().textPrimary());
        String right = "theme=" + theme.name() + " · mode=UI · captured=false"
                + " · B=info";
        gui.drawString(font, right, w - s.pad8() - font.width(right), y,
                theme.colors().textSecondary());
        gui.renderOutline(0, 0, w, s.rowHeight(), theme.colors().border());
    }

    /** Walks the dock tree in lockstep with the engine's pre-order boxes. */
    private void drawDock(GuiGraphics gui, int ox, int oy, int w, int h) {
        LayoutResult result = engine.layout(dockTree, w, h, dockMeasurer);
        drawDockNode(gui, dockRoot, result.boxes().iterator(), ox, oy);
    }

    private void drawDockNode(GuiGraphics gui, DockNode node,
            Iterator<LayoutBox> boxes, int ox, int oy) {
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
                gui.drawString(font, "panel:" + p.id(),
                        hx + theme.spacing().pad4(),
                        hy + (header.height() - font.lineHeight) / 2,
                        theme.colors().textPrimary());
                gui.fill(bx + theme.spacing().pad4(),
                        by + theme.spacing().pad4(),
                        bx + theme.spacing().pad4() + 16,
                        by + theme.spacing().pad4() + 16,
                        theme.colors().accent());
                gui.drawString(font, "elevation-1 body",
                        bx + theme.spacing().pad4() + 24,
                        by + theme.spacing().pad4() + 4,
                        theme.colors().textSecondary());
                gui.renderOutline(x, y, box.width(), box.height(),
                        theme.colors().border());
            }
            case DockNode.Split s -> {
                // The node's own box was consumed at the top of this method;
                // it tiles into its children, and each child consumes its own
                // box at the top of its recursive call (engine pre-order
                // emits exactly one box per LayoutNode — LayoutEngine.place).
                drawDockNode(gui, s.first(), boxes, ox, oy);
                drawDockNode(gui, s.second(), boxes, ox, oy);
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
                    int tw = font.width(id) + theme.spacing().pad8();
                    boolean active = i == t.activeIndex();
                    gui.fill(cx, sy, cx + tw, sy + strip.height(),
                            active ? theme.colors().accent()
                                    : theme.colors().surface1());
                    gui.drawString(font, id, cx + theme.spacing().pad4(),
                            sy + (strip.height() - font.lineHeight) / 2,
                            active ? theme.colors().accentText()
                                    : theme.colors().textSecondary());
                    cx += tw + theme.spacing().pad4();
                }
                String activeId = t.panelIds().get(t.activeIndex());
                int bx = ox + body.x();
                int by = oy + body.y();
                gui.fill(bx, by, bx + body.width(), by + body.height(),
                        theme.colors().surface1());
                gui.drawString(font, "tabs: active=" + activeId,
                        bx + theme.spacing().pad4(),
                        by + theme.spacing().pad4(),
                        theme.colors().textPrimary());
                gui.renderOutline(bx, by, body.width(), body.height(),
                        theme.colors().border());
            }
        }
    }

    private void drawTypography(GuiGraphics gui, int y, int w) {
        TokenTheme.Typography t = theme.typography();
        String samples = "caption(" + t.caption() + ") · body(" + t.body()
                + ") · subhead(" + t.subhead() + ") · title(" + t.title() + ")";
        gui.drawString(font, samples, theme.spacing().pad8(), y,
                theme.colors().textPrimary());
        gui.drawString(font, "The quick brown fox jumps over the lazy dog",
                theme.spacing().pad8(), y + font.lineHeight + theme.spacing().pad4(),
                theme.colors().textSecondary());
    }

    private void drawTokens(GuiGraphics gui, int y, int w) {
        int x = theme.spacing().pad8();
        for (String name : COLOR_TOKENS) {
            int color = colorOf(name);
            gui.fill(x, y, x + 16, y + 16, color);
            gui.renderOutline(x, y, 16, 16, theme.colors().border());
            gui.drawString(font, name, x, y + 16 + theme.spacing().pad4(),
                    theme.colors().textSecondary());
            x += Math.max(16 + theme.spacing().pad8(), font.width(name) + theme.spacing().pad8());
            if (x > w - 40) {
                break; // narrow window: chips truncate, never overlap the edge
            }
        }
    }

    private int colorOf(String name) {
        TokenTheme.Colors c = theme.colors();
        return switch (name) {
            case "surface0" -> c.surface0();
            case "surface1" -> c.surface1();
            case "surface2" -> c.surface2();
            case "accent" -> c.accent();
            case "add" -> c.add();
            case "remove" -> c.remove();
            case "change" -> c.change();
            case "info" -> c.info();
            case "focus" -> c.focus();
            default -> c.border();
        };
    }

    private void drawIcons(GuiGraphics gui, int y) {
        int x = theme.spacing().pad8();
        for (String name : ICON_NAMES) {
            IconAtlas.IconRect r16 = atlas.find(name, 16).orElse(null);
            IconAtlas.IconRect r32 = atlas.find(name, 32).orElse(null);
            if (r16 != null) {
                drawAtlasRect(gui, x, y + 16, r16);
            }
            if (r32 != null) {
                drawAtlasRect(gui, x + 16 + theme.spacing().pad4(), y, r32);
            }
            gui.drawString(font, name, x, y + 32 + theme.spacing().pad4(),
                    theme.colors().textSecondary());
            x += 16 + theme.spacing().pad4() + 32 + theme.spacing().pad12();
        }
        gui.drawString(font, "icons (baked atlas, design 32.5)",
                x + theme.spacing().pad8(), y + 32 + theme.spacing().pad4(),
                theme.colors().textDisabled());
    }

    /**
     * Blits one square icon rect from the baked atlas. <p>
     *
     * *GuiGraphics.blit(Identifier, …)* (NeoForge 21.11 / MC 1.21) takes the
     * destination as two corners {@code (x0, y0, x1, y1)} and the texture
     * region as <b>normalized</b> UVs {@code (u0, u1, v0, v1)} in {@code [0,1]}
     * — verified against the shipped bytecode (the convenience overloads divide
     * by the texture size to normalize; this raw overload does not). The old
     * call passed atlas pixel offsets as the destination corner and raw pixel
     * sizes as UVs, which produced degenerate negative-width rects and
     * out-of-range UVs (the black bands in the #148 spike capture).
     */
    private void drawAtlasRect(GuiGraphics gui, int dx, int dy, IconAtlas.IconRect r) {
        float aw = atlas.width();
        float ah = atlas.height();
        int size = r.w();
        gui.blit(ATLAS_ID,
                dx, dy, dx + size, dy + size,
                r.x() / aw, (r.x() + r.w()) / aw,
                r.y() / ah, (r.y() + r.h()) / ah);
    }

    private void drawWidgets(GuiGraphics gui, int y, int w, int h) {
        int x = theme.spacing().pad8();
        for (ButtonWidget b : buttons) {
            int bw = Math.max(font.width(b.label()) + 2 * theme.spacing().pad8(),
                    theme.spacing().controlMin());
            drawButton(gui, b, x, y, bw, h);
            x += bw + theme.spacing().pad8();
            if (!b.isEnabled() && b.disabledReason() != null) {
                // §32.5 disabled-WITH-REASON: the payload is visible, not
                // swallowed — and the row RESERVES its width, so the next
                // button never lands on top of it (UI0 capture review).
                String reason = "— " + b.disabledReason();
                gui.drawString(font, reason, x, y + (h - font.lineHeight) / 2,
                        theme.colors().textDisabled());
                x += font.width(reason) + theme.spacing().pad8();
            }
        }
        String hint = "hover/press · Enter/Space when focused · B = router demo";
        int hintX = w - theme.spacing().pad8() - font.width(hint);
        if (hintX > x) {
            gui.drawString(font, hint, hintX, y + (h - font.lineHeight) / 2,
                    theme.colors().textSecondary());
        }
        // Narrow windows: the hint drops out instead of overlapping the
        // row — same rule as the token chip row.
    }

    private void drawButton(GuiGraphics gui, ButtonWidget b, int x, int y,
            int bw, int bh) {
        b.setBounds(new LayoutBox(WIDGET_NODE, x, y, bw, bh));
        int bg = switch (b.state()) {
            case DEFAULT -> theme.colors().surface1();
            case HOVER, PRESSED -> theme.colors().surface2();
            case DISABLED -> theme.colors().surface1();
        };
        gui.fill(x, y, x + bw, y + bh, bg);
        int fg = b.isEnabled() ? theme.colors().textPrimary()
                : theme.colors().textDisabled();
        gui.drawString(font, b.label(), x + (bw - font.width(b.label())) / 2,
                y + (bh - font.lineHeight) / 2, fg);
        int border = b.isFocused() ? theme.colors().focus()
                : b.state() == ButtonWidget.State.PRESSED ? theme.colors().accent()
                        : theme.colors().border();
        gui.renderOutline(x, y, bw, bh, border);
    }

    /** Dev overlay: the profiler token + demo counters (+ router info). */
    private void drawOverlay(GuiGraphics gui, int x, int dockBottom) {
        List<String> lines = new ArrayList<>();
        lines.add("ui " + profiler.proofToken());
        lines.add("actions=" + demoActions + " misses=" + misses
                + " scroll=" + (long) scrollSum + " typed=" + typed);
        lines.add("theme=" + theme.name() + " dock=" + (dock.fellBackToDefault()
                ? "fallback:" + dock.reason() : "version=1 ok"));
        if (infoOpen) {
            lines.add("router: spike.info=key" + KEY_INFO_DEMO + "/mods0");
            lines.add("bindings=" + router.bindings().size()
                    + " fill-keys=" + router.bindingCountFor("tool.fill"));
        }
        int lw = 0;
        for (String line : lines) {
            lw = Math.max(lw, font.width(line));
        }
        int ph = lines.size() * font.lineHeight + 2 * theme.spacing().pad4();
        int px = x;
        int py = dockBottom - ph - theme.spacing().pad4();
        gui.fill(px, py, px + lw + 2 * theme.spacing().pad8(), py + ph,
                theme.colors().surface2());
        gui.renderOutline(px, py, lw + 2 * theme.spacing().pad8(), ph,
                theme.colors().border());
        int ty = py + theme.spacing().pad4();
        for (String line : lines) {
            gui.drawString(font, line, px + theme.spacing().pad8(), ty,
                    theme.colors().textPrimary());
            ty += font.lineHeight;
        }
    }

    // ---- Input (MC events → toolkit calls) ----

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double x = event.x();
        double y = event.y();
        for (ButtonWidget b : buttons) {
            if (b.mousePressed(x, y)) {
                pressed = b;
                return true;
            }
        }
        misses++; // InputRules: a miss never flips the mode (§32.15)
        return false;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (pressed != null) {
            String action = pressed.mouseReleased(event.x(), event.y());
            pressed = null;
            if (action != null) {
                handleAction(action);
            }
            return true;
        }
        return false;
    }

    @Override
    public void mouseMoved(double x, double y) {
        for (ButtonWidget b : buttons) {
            b.mouseMoved(x, y);
        }
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX,
            double scrollY) {
        scrollSum += scrollY;
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = event.key();
        for (ButtonWidget b : buttons) {
            String action = b.keyPressed(key);
            if (action != null) {
                handleAction(action);
                return true;
            }
        }
        Optional<String> routed = router.dispatch(key, event.modifiers());
        if (routed.isPresent()) {
            handleAction(routed.get());
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        // Text-field priority (§32.15) belongs to UI1; the spike proves
        // the plumbing arrives: typed characters land here, never in the
        // keybind router.
        if (typed.length() < 16) {
            typed.append(event.codepointAsString());
        }
        return true;
    }

    private void handleAction(String actionId) {
        demoActions++;
        if ("spike.info".equals(actionId)) {
            infoOpen = !infoOpen;
        }
        // tool.* actions: counted, not executed — the tools themselves
        // are UI2 (#151) work on top of this seed.
    }

    @Override
    public void onClose() {
        pressed = null;
        super.onClose();
    }
}
