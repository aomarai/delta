package com.aomarai.delta.client.ui.panels;

import com.aomarai.delta.client.ui.dock.DockRenderer;
import com.aomarai.delta.client.ui.icons.IconAtlas;
import com.aomarai.delta.client.ui.layout.LayoutBox;
import com.aomarai.delta.client.ui.layout.LayoutNode;
import com.aomarai.delta.client.ui.palette.PaletteEntry;
import com.aomarai.delta.client.ui.palette.PaletteModel;
import com.aomarai.delta.client.ui.shell.LayoutPresets;
import com.aomarai.delta.client.ui.shell.ShellSession;
import com.aomarai.delta.client.ui.tokens.TokenTheme;
import com.aomarai.delta.client.ui.tool.JobBoard;
import com.aomarai.delta.client.ui.tool.MoveSettings;
import com.aomarai.delta.client.ui.tool.PasteSettings;
import com.aomarai.delta.client.ui.tool.ShapeSettings;
import com.aomarai.delta.client.ui.tool.ToolState;
import com.aomarai.delta.client.ui.widgets.ButtonWidget;
import com.aomarai.delta.client.ui.widgets.DropdownWidget;
import com.aomarai.delta.client.ui.widgets.ScrollListWidget;
import com.aomarai.delta.client.ui.widgets.TextFieldWidget;
import com.aomarai.delta.client.ui.widgets.TextFit;
import com.aomarai.delta.client.ui.widgets.ToggleWidget;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * The dock panel content layer (#151 UI2): real panel bodies for the
 * P0 panels of §32.4 — tool_settings, block_palette, selection_info,
 * history and jobs (#152 UI4, §32.7) — plus the mouse/key routing the
 * editor shell feeds them. Implements {@link DockRenderer.PanelDecorator}:
 * {@link #panelTitle} resolves the translated title, {@link
 * #drawPanelBody} consumes the body of the known panels and leaves the
 * stub panels (blueprints/layers/heightmap) to the renderer.
 *
 * <p><b>Coordinate convention (ONE convention, absolute GUI pixels):</b>
 * every rect here is in screen GUI pixels — the same space the screen's
 * {@code mouseClicked}/{@code mouseMoved}/... events arrive in and the
 * space {@link DockRenderer#panelBoxes} reports. Widget bounds are set
 * during the draw call from the body rect the renderer hands
 * {@link #drawPanelBody}, so bounds and events share one space and no
 * origin bookkeeping leaks in. The routing methods derive each panel's
 * BODY rect from its {@link DockRenderer.PanelBox}: the engine's panel
 * column is header (fixed {@code rowHeight}) + {@code pad4} gap + body
 * (grow), matching {@code DockRenderer.dockToLayout}.
 *
 * <p><b>Scrollable bodies:</b> the dock hands each panel a fixed-height
 * body — four panels in the Build preset leave roughly one row at
 * 800p — so every body draws as ONE scrollable column: content taller
 * than the body is clipped by the body scissor and reached with the
 * wheel (one row per notch). Open dropdown popups are deferred to a
 * post-walk pass ({@link DockRenderer.PanelDecorator#drawPopups}) so
 * they float above the panels drawn after their owner (§32.7).
 *
 * <p><b>Widget lifetime:</b> the tool_settings controls and the palette
 * search field are created ONCE in the constructor (their option lists
 * and labels are fixed); the tag dropdown and the results list are
 * created LAZILY on first draw because the tag enumeration and the list
 * viewport height are only known then. Widgets not drawn in a frame get
 * {@code null} bounds, so a stale press can never hit an invisible
 * control; press/release routing is additionally gated on the point
 * being inside the owning panel's body rect (release is broadcast so a
 * pending press always completes or cancels — see {@link
 * #mouseReleased}).
 *
 * <p>Game-facing by design: ui/panels draws with {@code GuiGraphics}/
 * {@code Font} (MC imports allowed here, unlike the pure ui/palette and
 * ui/tool layers). All user-facing copy is a translation key resolved at
 * draw time (§32.14); the pure composition lives in {@link PanelRows}.
 */
public final class PanelContent implements DockRenderer.PanelDecorator {

    /** GLFW key codes used by the routing (glfw3 keys group). */
    private static final int KEY_ESCAPE = DropdownWidget.KEY_ESCAPE;
    private static final int KEY_ENTER = DropdownWidget.KEY_ENTER;
    private static final int KEY_SPACE = DropdownWidget.KEY_SPACE;
    private static final int KEY_UP = DropdownWidget.KEY_UP;
    private static final int KEY_DOWN = DropdownWidget.KEY_DOWN;
    /** GLFW_KEY_F — the palette list's favorite toggle (§32.7). */
    private static final int KEY_F = 70;
    /** GLFW mouse button left. */
    private static final int BUTTON_LEFT = 0;

    // Widget action ids (the fire values the routing handles).
    static final String ACT_FILL_RESET = "panels.fill.reset";
    static final String ACT_FILL_PICK = "panels.fill.pick";
    static final String ACT_REPLACE_RESET = "panels.replace.reset";
    static final String ACT_REPLACE_PICK = "panels.replace.pick";
    static final String ACT_PASTE_ROTATE = "panels.paste.rotate";
    static final String ACT_PASTE_MIRROR = "panels.paste.mirror";
    static final String ACT_PASTE_INCLUDE_AIR = "panels.paste.include_air";
    static final String ACT_MOVE_SNAP = "panels.move.snap";
    static final String ACT_SELECT_SHAPE = "panels.select.shape";
    static final String ACT_SELECT_RADIUS = "panels.select.radius";
    static final String ACT_SELECT_HEIGHT = "panels.select.height";
    static final String ACT_SELECT_HOLLOW = "panels.select.hollow";
    static final String ACT_PALETTE_SEARCH = "panels.palette.search";
    static final String ACT_PALETTE_TAG = "panels.palette.tag";
    static final String ACT_PALETTE_PICK = "panels.palette.pick";
    // Jobs row controls (#152 UI4): fired straight at the PanelHost —
    // they carry a request id, so they are not fixed widget actions.
    static final String ACT_JOB_PAUSE = "panels.jobs.pause";
    static final String ACT_JOB_RESUME = "panels.jobs.resume";
    static final String ACT_JOB_CANCEL = "panels.jobs.cancel";

    /** Search-field input cap (§20.1 parameter-size discipline). */
    private static final int SEARCH_MAX_LENGTH = 64;
    /** The rail icon size drawn beside the tool_settings rows. */
    private static final int ICON_SIZE = 16;
    /** Hover/selected row tints (alpha overlays, the shell's pattern). */
    private static final int HOVER_TINT = 0x20000000;
    private static final int SELECTED_TINT = 0x40000000;

    private final TokenTheme theme;
    private final Font font;
    private final IconAtlas.Atlas atlas;
    private final ShellSession session;
    private final PaletteModel palette;
    private final PanelHost host;

    // --- tool_settings widgets (constructed once: fixed option lists) ---
    private final ButtonWidget fillResetButton;
    private final ButtonWidget fillPickButton;
    private final ButtonWidget replaceResetButton;
    private final ButtonWidget replacePickButton;
    private final DropdownWidget rotateDropdown;
    private final DropdownWidget mirrorDropdown;
    private final ToggleWidget includeAirToggle;
    private final ToggleWidget snapGridToggle;
    private final DropdownWidget shapeDropdown;
    private final DropdownWidget radiusDropdown;
    private final DropdownWidget heightDropdown;
    private final ToggleWidget hollowToggle;

    // --- block_palette widgets ---
    private final TextFieldWidget searchField;
    /** Lazy: the tag enumeration is only known at first draw. */
    private DropdownWidget tagDropdown;
    /** Lazy: the viewport height is only known at first draw. */
    private ScrollListWidget paletteList;

    /** Last cursor position (screen GUI px) for the list's hover query. */
    private double lastMouseX = -1;
    private double lastMouseY = -1;
    /** Caret column width approximation for the search field. */
    private final float charWidthPx;
    /** #168 (§32.13): text-scale factor for the glyph draw seam. */
    private final float uiScale;

    // --- per-panel body scroll (offset in px + content height) ---
    // Content heights are measured during the draw; routing clamps
    // against the PREVIOUS frame's measurement — a one-frame lag is
    // invisible and keeps the draw path allocation-free (L74).
    private int toolScroll;
    private int paletteScroll;
    private int selectionScroll;
    private int historyScroll;
    private int jobsScroll;
    private int toolContentH;
    private int paletteContentH;
    private int selectionContentH;
    private int historyContentH;
    private int jobsContentH;
    /** Previous-frame palette geometry for the keyboard follow-scroll. */
    private int paletteBodyY = -1;
    private int paletteBodyH = -1;
    private int paletteListTop = -1;
    /** Dropdowns registered during the clipped pass; flushed post-walk. */
    private final List<DropdownWidget> popupPass = new ArrayList<>();

    // --- jobs panel (#152 UI4) ---
    /** The job-tracking model the rows project ({@link PanelRows#jobRows}). */
    private final JobBoard board;
    /** Row-button hits recorded during the draw, fired on the press. */
    private record JobButtonHit(int x, int y, int w, int h, long requestId,
            String action) {}
    private final List<JobButtonHit> jobButtons = new ArrayList<>();

    public PanelContent(TokenTheme theme, Font font, float uiScale,
            IconAtlas.Atlas atlas, ShellSession session, PaletteModel palette,
            PanelHost host, JobBoard board) {
        this.theme = Objects.requireNonNull(theme, "theme");
        this.font = Objects.requireNonNull(font, "font");
        this.uiScale = uiScale;
        this.atlas = Objects.requireNonNull(atlas, "atlas");
        this.session = Objects.requireNonNull(session, "session");
        this.palette = Objects.requireNonNull(palette, "palette");
        this.host = Objects.requireNonNull(host, "host");
        this.board = Objects.requireNonNull(board, "board");
        // #168 (§32.13): the caret column rides the SAME scale factor as
        // the glyphs; at 1f this is the raw metric (byte-identical).
        this.charWidthPx = Math.max(1, Math.round(font.width("n") * uiScale));
        fillResetButton = new ButtonWidget(ACT_FILL_RESET, PanelRows.KEY_RESET);
        fillPickButton = new ButtonWidget(ACT_FILL_PICK, PanelRows.KEY_EYEDROPPER);
        replaceResetButton = new ButtonWidget(ACT_REPLACE_RESET, PanelRows.KEY_RESET);
        replacePickButton = new ButtonWidget(ACT_REPLACE_PICK, PanelRows.KEY_EYEDROPPER);
        rotateDropdown = new DropdownWidget(ACT_PASTE_ROTATE, PanelRows.ROTATE_OPTIONS);
        mirrorDropdown = new DropdownWidget(ACT_PASTE_MIRROR, PanelRows.MIRROR_OPTIONS);
        includeAirToggle = new ToggleWidget(
                ACT_PASTE_INCLUDE_AIR, PanelRows.KEY_INCLUDE_AIR, false);
        snapGridToggle = new ToggleWidget(ACT_MOVE_SNAP, PanelRows.KEY_SNAP_TO_GRID, false);
        shapeDropdown = new DropdownWidget(ACT_SELECT_SHAPE, PanelRows.SHAPE_OPTIONS);
        radiusDropdown = new DropdownWidget(ACT_SELECT_RADIUS, PanelRows.RADIUS_OPTIONS);
        heightDropdown = new DropdownWidget(ACT_SELECT_HEIGHT, PanelRows.HEIGHT_OPTIONS);
        hollowToggle = new ToggleWidget(ACT_SELECT_HOLLOW, PanelRows.KEY_HOLLOW, false);
        searchField = new TextFieldWidget(ACT_PALETTE_SEARCH,
                PanelRows.KEY_SEARCH_PLACEHOLDER, SEARCH_MAX_LENGTH, charWidthPx);
    }

    // ------------------------------------------------------------------
    // #168 (§32.13) text-scale seam — same pattern as the shell screen:
    // at 1f the raw MC calls (byte-identical), off 1f the pose scales
    // the glyphs by the factor UiScale scaled the metrics by.
    // ------------------------------------------------------------------

    private int textLineH() {
        return uiScale == 1f ? font.lineHeight
                : Math.max(1, Math.round(font.lineHeight * uiScale));
    }

    private int textWidth(String text) {
        return uiScale == 1f ? font.width(text)
                : Math.max(0, Math.round(font.width(text) * uiScale));
    }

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

    // =================================================================
    // PanelDecorator
    // =================================================================

    @Override
    public String panelTitle(String panelId) {
        String key = PanelRows.titleKey(panelId);
        return key == null ? null : trans(key);
    }

    @Override
    public boolean drawPanelBody(GuiGraphics gui, String panelId,
            int x, int y, int w, int h) {
        switch (panelId == null ? "" : panelId) {
            case LayoutPresets.PANEL_TOOL_SETTINGS -> {
                drawToolSettings(gui, x, y, w, h);
                return true;
            }
            case LayoutPresets.PANEL_BLOCK_PALETTE -> {
                drawBlockPalette(gui, x, y, w, h);
                return true;
            }
            case LayoutPresets.PANEL_SELECTION_INFO -> {
                drawSelectionInfo(gui, x, y, w, h);
                return true;
            }
            case LayoutPresets.PANEL_HISTORY -> {
                drawHistory(gui, x, y, w, h);
                return true;
            }
            case LayoutPresets.PANEL_JOBS -> {
                drawJobs(gui, x, y, w, h);
                return true;
            }
            default -> {
                // blueprints/layers/heightmap (and anything else):
                // the stub body stays.
                return false;
            }
        }
    }

    /** Post-walk popup flush (#151 UI2): popups float above every panel. */
    @Override
    public void drawPopups(GuiGraphics gui) {
        for (DropdownWidget dd : popupPass) {
            drawDropdownPopup(gui, dd);
        }
        popupPass.clear();
    }

    /**
     * The body scissor. MC 1.21.11's {@code GuiGraphics.enableScissor}
     * takes INCLUSIVE CORNERS (left, top, right, bottom) — vanilla
     * widgets pass {@code x + width - 1} / {@code y + height - 1}.
     * Passing a width/height instead yields a degenerate (often
     * negative-sized) rect that clips everything.
     */
    private static void enableScissorRect(GuiGraphics gui, int x, int y,
            int w, int h) {
        gui.enableScissor(x, y, x + w - 1, y + h - 1);
    }

    /** Clamps a panel scroll offset to {@code [0, max(0, contentH - bodyH)]}. */
    private static int clampScroll(int offset, int contentH, int bodyH) {
        return Math.max(0, Math.min(offset, Math.max(0, contentH - bodyH)));
    }

    // =================================================================
    // Drawing — tool_settings
    // =================================================================

    private void drawToolSettings(GuiGraphics gui, int x, int y, int w, int h) {
        if (w <= 0 || h <= 0) {
            return;
        }
        TokenTheme.Spacing s = theme.spacing();
        String toolId = session.activeToolId();
        ToolState ts = session.toolState();
        clearToolWidgetBounds();
        int cx = x + s.pad8();
        int innerW = w - 2 * s.pad8();
        int top = y + s.pad4();
        int scroll = clampScroll(toolScroll, toolContentH, h);
        toolScroll = scroll;
        int cy = top - scroll;
        enableScissorRect(gui, x, y, w, h);
        if (toolId != null) {
            Optional<IconAtlas.IconRect> icon = atlas.find(toolId, ICON_SIZE);
            if (icon.isPresent()) {
                DockRenderer.drawAtlasRect(gui, atlas, cx, cy, icon.get());
                cy += ICON_SIZE + s.pad8();
            }
        }
        if ("move".equals(toolId)) {
            syncMoveControl(ts);
            cy = drawToggle(gui, snapGridToggle, cx, cy, innerW);
        }
        for (PanelRows.PanelRow row : PanelRows.toolSettingsRows(toolId, ts)) {
            cy = drawRow(gui, row, cx, cy, innerW);
        }
        switch (toolId == null ? "" : toolId) {
            case "fill" -> cy = drawButtonRow(gui, cx, cy, innerW,
                    fillResetButton, fillPickButton);
            case "replace" -> cy = drawButtonRow(gui, cx, cy, innerW,
                    replaceResetButton, replacePickButton);
            case "paste" -> cy = drawPasteControls(gui, cx, cy, innerW, ts);
            case "select" -> cy = drawSelectControls(gui, cx, cy, innerW, ts);
            default -> {
                // brush/undo/redo/neutral: text rows only.
            }
        }
        toolContentH = Math.max(0, cy + scroll - top);
        gui.disableScissor();
    }

    /**
     * One text row, fitted to {@code maxW}: a row never paints past
     * the panel body (the legend captions are the long ones — narrow
     * docks ellipsize instead of overflowing).
     */
    private int drawRow(GuiGraphics gui, PanelRows.PanelRow row, int x, int y,
            int maxW) {
        int color = row.caption()
                ? theme.colors().textSecondary()
                : theme.colors().textPrimary();
        String text = TextFit.fit(trans(row.key(), row.args().toArray()),
                this::textWidth, maxW, TextFit.ELLIPSIS);
        drawText(gui, text, x, y, color);
        return y + theme.spacing().rowHeight();
    }

    private int drawButtonRow(GuiGraphics gui, int x, int y, int maxW,
            ButtonWidget... buttons) {
        TokenTheme.Spacing s = theme.spacing();
        int bh = Math.max(s.rowHeight(), s.controlMin());
        int cx = x;
        for (ButtonWidget b : buttons) {
            int bw = Math.max(textWidth(trans(b.label())) + 2 * s.pad8(),
                    s.controlMin());
            drawButton(gui, b, cx, y, bw, bh);
            cx += bw + s.pad8();
        }
        return y + bh + s.pad4();
    }

    private void drawButton(GuiGraphics gui, ButtonWidget b, int x, int y,
            int bw, int bh) {
        b.setBounds(new LayoutBox(LayoutNode.leaf(), x, y, bw, bh));
        TokenTheme.Colors c = theme.colors();
        int bg = b.state() == ButtonWidget.State.DEFAULT
                ? c.surface1() : c.surface2();
        gui.fill(x, y, x + bw, y + bh, bg);
        String label = trans(b.label());
        drawText(gui, label, x + (bw - textWidth(label)) / 2,
                y + (bh - textLineH()) / 2,
                b.isEnabled() ? c.textPrimary() : c.textDisabled());
        int border = b.isFocused() ? c.focus()
                : b.state() == ButtonWidget.State.PRESSED ? c.accent()
                : c.border();
        gui.renderOutline(x, y, bw, bh, border);
    }

    private int drawPasteControls(GuiGraphics gui, int x, int y, int innerW,
            ToolState ts) {
        PasteSettings p = ts.paste();
        // Model → widget sync, gated so keyboard navigation inside an
        // open/focused dropdown is never stomped mid-interaction.
        if (!rotateDropdown.isFocused() && !rotateDropdown.isOpen()) {
            rotateDropdown.setSelectedIndex(PanelRows.rotateIndex(p.quarterTurns()));
        }
        if (!mirrorDropdown.isFocused() && !mirrorDropdown.isOpen()) {
            mirrorDropdown.setSelectedIndex(PanelRows.mirrorIndex(p.mirrorAxis()));
        }
        if (includeAirToggle.state() != ButtonWidget.State.PRESSED) {
            includeAirToggle.setValue(p.includeAir());
        }
        int cy = y;
        cy = drawLabeledDropdown(gui, PanelRows.KEY_ROTATE, rotateDropdown, x, cy, innerW);
        cy = drawLabeledDropdown(gui, PanelRows.KEY_MIRROR, mirrorDropdown, x, cy, innerW);
        cy = drawToggle(gui, includeAirToggle, x, cy, innerW);
        return cy;
    }

    /**
     * The four select controls compose ONE {@link ShapeSettings} — every
     * change rewrites the whole record (the settings are a value type,
     * never per-field mutation). Model → widget sync is gated so
     * keyboard navigation inside an open/focused dropdown is never
     * stomped mid-interaction.
     */
    private int drawSelectControls(GuiGraphics gui, int x, int y, int innerW,
            ToolState ts) {
        ShapeSettings s = ts.shape();
        if (!shapeDropdown.isFocused() && !shapeDropdown.isOpen()) {
            shapeDropdown.setSelectedIndex(PanelRows.shapeIndex(s.shape()));
        }
        if (!radiusDropdown.isFocused() && !radiusDropdown.isOpen()) {
            radiusDropdown.setSelectedIndex(PanelRows.radiusIndex(s.radius()));
        }
        if (!heightDropdown.isFocused() && !heightDropdown.isOpen()) {
            heightDropdown.setSelectedIndex(PanelRows.heightIndex(s.height()));
        }
        if (hollowToggle.state() != ButtonWidget.State.PRESSED) {
            hollowToggle.setValue(s.hollow());
        }
        int cy = y;
        cy = drawLabeledDropdown(gui, PanelRows.KEY_SHAPE, shapeDropdown, x, cy, innerW);
        cy = drawLabeledDropdown(gui, PanelRows.KEY_RADIUS, radiusDropdown, x, cy, innerW);
        cy = drawLabeledDropdown(gui, PanelRows.KEY_HEIGHT, heightDropdown, x, cy, innerW);
        cy = drawToggle(gui, hollowToggle, x, cy, innerW);
        return cy;
    }

    private void syncMoveControl(ToolState ts) {
        if (snapGridToggle.state() != ButtonWidget.State.PRESSED) {
            snapGridToggle.setValue(ts.move().snapToGrid());
        }
    }

    private int drawLabeledDropdown(GuiGraphics gui, String labelKey,
            DropdownWidget dd, int x, int y, int innerW) {
        TokenTheme.Spacing s = theme.spacing();
        int labelW = textWidth(trans(labelKey)) + s.pad8();
        drawText(gui, trans(labelKey), x,
                y + (s.rowHeight() - textLineH()) / 2,
                theme.colors().textSecondary());
        drawDropdown(gui, dd, x + labelW, y,
                Math.max(innerW - labelW, s.controlMin()));
        return y + s.rowHeight() + s.pad4();
    }

    private void drawDropdown(GuiGraphics gui, DropdownWidget dd, int x, int y, int w) {
        TokenTheme.Spacing s = theme.spacing();
        TokenTheme.Colors c = theme.colors();
        int h = s.rowHeight();
        dd.setBounds(new LayoutBox(LayoutNode.leaf(), x, y, w, h));
        gui.fill(x, y, x + w, y + h, c.surface1());
        String selected = TextFit.fit(trans(dd.selected()), this::textWidth,
                w - 2 * s.pad8(), TextFit.ELLIPSIS);
        drawText(gui, selected, x + s.pad8(),
                y + (h - textLineH()) / 2, c.textPrimary());
        gui.renderOutline(x, y, w, h, dd.isFocused() ? c.focus() : c.border());
        if (dd.isOpen()) {
            // A popup legitimately extends past the panel body — defer
            // it to the post-walk flush so neither the body scissor nor
            // the panels drawn after this one clip or cover it.
            popupPass.add(dd);
        }
    }

    /** One dropdown's popup rows — drawn unclipped, above every panel. */
    private void drawDropdownPopup(GuiGraphics gui, DropdownWidget dd) {
        TokenTheme.Spacing s = theme.spacing();
        TokenTheme.Colors c = theme.colors();
        List<LayoutBox> popups = dd.popupBoxes();
        for (int i = 0; i < popups.size(); i++) {
            LayoutBox pb = popups.get(i);
            gui.fill(pb.x(), pb.y(), pb.x() + pb.width(), pb.y() + pb.height(),
                    c.surface1());
            if (i == dd.selectedIndex()) {
                gui.fill(pb.x(), pb.y(), pb.x() + pb.width(), pb.y() + pb.height(),
                        SELECTED_TINT);
            }
            String option = TextFit.fit(trans(dd.options().get(i)), this::textWidth,
                    pb.width() - 2 * s.pad8(), TextFit.ELLIPSIS);
            drawText(gui, option, pb.x() + s.pad8(),
                    pb.y() + (pb.height() - textLineH()) / 2, c.textPrimary());
            gui.renderOutline(pb.x(), pb.y(), pb.width(), pb.height(), c.border());
        }
    }

    private int drawToggle(GuiGraphics gui, ToggleWidget t, int x, int y, int innerW) {
        TokenTheme.Spacing s = theme.spacing();
        TokenTheme.Colors c = theme.colors();
        int rowH = s.rowHeight();
        int side = textLineH() + 4;
        int bw = Math.min(innerW, side + s.pad8()
                + textWidth(trans(t.labelKey())) + s.pad4());
        t.setBounds(new LayoutBox(LayoutNode.leaf(), x, y, bw, rowH));
        int boxY = y + (rowH - side) / 2;
        gui.fill(x, boxY, x + side, boxY + side, c.surface1());
        if (t.value()) {
            gui.fill(x + 3, boxY + 3, x + side - 3, boxY + side - 3, c.accent());
        }
        gui.renderOutline(x, boxY, side, side, t.isFocused() ? c.focus() : c.border());
        String label = TextFit.fit(trans(t.labelKey()), this::textWidth,
                Math.max(0, innerW - side - s.pad8()), TextFit.ELLIPSIS);
        drawText(gui, label, x + side + s.pad8(),
                y + (rowH - textLineH()) / 2,
                t.isEnabled() ? c.textPrimary() : c.textDisabled());
        return y + rowH + s.pad4();
    }

    // =================================================================
    // Drawing — block_palette
    // =================================================================

    private void drawBlockPalette(GuiGraphics gui, int x, int y, int w, int h) {
        if (w <= 0 || h <= 0) {
            return;
        }
        TokenTheme.Spacing s = theme.spacing();
        clearPaletteWidgetBounds();
        // Query sync: the widget's text is the source of truth while
        // typing; the model trims (setQuery), so compare trimmed.
        String text = searchField.text();
        if (!text.trim().equals(palette.query())) {
            palette.setQuery(text);
        }
        int cx = x + s.pad8();
        int innerW = w - 2 * s.pad8();
        int top = y + s.pad4();
        int scroll = clampScroll(paletteScroll, paletteContentH, h);
        paletteScroll = scroll;
        int cy = top - scroll;
        ensurePaletteList(s.rowHeight(), h);
        syncListRows();
        enableScissorRect(gui, x, y, w, h);
        searchField.setBounds(new LayoutBox(LayoutNode.leaf(), cx, cy, innerW, s.rowHeight()));
        drawSearchField(gui, cx, cy, innerW);
        cy += s.rowHeight() + s.pad4();
        cy = drawTagRow(gui, cx, cy, innerW);
        int listTop = cy;
        // Result rows draw FLAT inside the scroll column: the widget
        // owns row/selection/hover state, the panel offset owns
        // scrolling — the widget's internal offset stays pinned to 0
        // (see followPaletteSelection).
        String hoveredId = paletteList.hoveredRowId(lastMouseX, lastMouseY);
        int rowCount = paletteList.rows().size();
        for (int i = 0; i < rowCount; i++) {
            int rowTop = listTop + i * s.rowHeight();
            if (rowTop >= y + h - 1) {
                break;
            }
            if (rowTop + s.rowHeight() <= y) {
                continue;
            }
            ScrollListWidget.Row row = paletteList.rowAt(i);
            if (i == paletteList.selectedIndex()) {
                gui.fill(cx, rowTop, cx + innerW, rowTop + s.rowHeight(), SELECTED_TINT);
            } else if (hoveredId != null && hoveredId.equals(row.id())) {
                gui.fill(cx, rowTop, cx + innerW, rowTop + s.rowHeight(), HOVER_TINT);
            }
            drawText(gui, row.label(), cx + s.pad8(),
                    rowTop + (s.rowHeight() - textLineH()) / 2,
                    theme.colors().textPrimary());
        }
        gui.disableScissor();
        // The widget's hit rect follows the shifted column; presses
        // outside the body are gated earlier by bodyAt, so the rect may
        // span rows the clip hides.
        paletteList.setBounds(new LayoutBox(LayoutNode.leaf(), cx, listTop, innerW,
                Math.max(s.rowHeight(), rowCount * s.rowHeight())));
        paletteListTop = listTop + scroll;
        paletteBodyY = y;
        paletteBodyH = h;
        paletteContentH = Math.max(0, paletteListTop + rowCount * s.rowHeight() - top);
    }

    private void drawSearchField(GuiGraphics gui, int x, int y, int w) {
        TokenTheme.Spacing s = theme.spacing();
        TokenTheme.Colors c = theme.colors();
        int h = s.rowHeight();
        gui.fill(x, y, x + w, y + h, c.surface1());
        boolean empty = searchField.text().isEmpty();
        drawText(gui, trans(searchField.displayText()), x + s.pad8(),
                y + (h - textLineH()) / 2,
                empty ? c.textDisabled() : c.textPrimary());
        if (searchField.isFocused()) {
            int caretX = x + s.pad8()
                    + (int) Math.round(searchField.caret() * charWidthPx);
            gui.fill(caretX, y + 2, caretX + 1, y + h - 2, c.textPrimary());
        }
        gui.renderOutline(x, y, w, h, searchField.isFocused() ? c.focus() : c.border());
    }

    /**
     * The tag filter row (§32.7 "tags"): a dropdown of the sorted tag
     * list capped at {@link PanelRows#TAG_LIMIT} with a "none" option
     * first and an overflow caption when truncated. Skipped entirely
     * when the index carries no tags. Returns the cursor below the row.
     */
    private int drawTagRow(GuiGraphics gui, int cx, int cy, int innerW) {
        List<String> all = palette.tags();
        if (all.isEmpty()) {
            return cy;
        }
        TokenTheme.Spacing s = theme.spacing();
        int limit = Math.min(all.size(), PanelRows.TAG_LIMIT);
        List<String> options = PanelRows.tagOptions(all);
        String active = palette.tag();
        if (active != null && !options.contains(active)) {
            // An active tag truncated out of the cap stays reachable.
            options = new ArrayList<>(options);
            options.add(active);
        }
        if (tagDropdown == null || !tagDropdown.options().equals(options)) {
            int prevIndex = tagDropdown == null ? -1 : tagDropdown.selectedIndex();
            boolean prevFocus = tagDropdown != null && tagDropdown.isFocused();
            boolean prevOpen = tagDropdown != null && tagDropdown.isOpen();
            tagDropdown = new DropdownWidget(ACT_PALETTE_TAG, options);
            if (prevIndex >= 0) {
                tagDropdown.setSelectedIndex(prevIndex);
            }
            tagDropdown.setFocused(prevFocus);
            tagDropdown.setOpen(prevOpen);
        }
        if (!tagDropdown.isFocused() && !tagDropdown.isOpen()) {
            tagDropdown.setSelectedIndex(active == null ? 0
                    : Math.max(0, tagDropdown.options().indexOf(active)));
        }
        int ddW = 0;
        for (String opt : tagDropdown.options()) {
            ddW = Math.max(ddW, textWidth(trans(opt)));
        }
        ddW = Math.min(innerW, ddW + 2 * s.pad8());
        drawDropdown(gui, tagDropdown, cx, cy, ddW);
        cy += s.rowHeight() + s.pad4();
        int overflow = all.size() - limit;
        if (overflow > 0) {
            enableScissorRect(gui, cx, cy, innerW, s.rowHeight());
            cy = drawRow(gui, PanelRows.PanelRow.caption(
                    PanelRows.KEY_TAG_OVERFLOW, overflow), cx, cy, innerW);
            gui.disableScissor();
        }
        return cy;
    }

    /**
     * Rebuilds the list widget when the row height or the viewport
     * height changed (panel resizes), carrying rows/selection/scroll/
     * focus over — the widget's geometry is constructor-fixed.
     */
    private void ensurePaletteList(int rowH, int viewportH) {
        if (paletteList == null || paletteList.rowHeight() != rowH
                || paletteList.viewportHeight() != viewportH) {
            ScrollListWidget old = paletteList;
            paletteList = new ScrollListWidget(ACT_PALETTE_PICK, rowH, viewportH);
            if (old != null) {
                paletteList.setRows(old.rows());
                paletteList.setSelectedIndex(old.selectedIndex());
                if (old.scrollOffset() > 0) {
                    paletteList.scrollBy(old.scrollOffset());
                }
                paletteList.setFocused(old.isFocused());
            }
        }
    }

    /**
     * Rows = {@code palette.results()} mapped to (id, label). The list
     * is only replaced when the rows actually changed — {@code
     * setRows} clears the selection, and a per-frame replace would kill
     * keyboard navigation and mid-interaction presses.
     */
    private void syncListRows() {
        List<ScrollListWidget.Row> rows = new ArrayList<>();
        for (PaletteEntry e : palette.results()) {
            rows.add(new ScrollListWidget.Row(e.id(),
                    PanelRows.rowLabel(e, palette.isFavorite(e.id()))));
        }
        if (!rows.equals(paletteList.rows())) {
            int selected = paletteList.selectedIndex();
            paletteList.setRows(rows);
            if (selected >= 0) {
                paletteList.setSelectedIndex(selected);
            }
        }
    }

    // =================================================================
    // Drawing — selection_info / history
    // =================================================================

    private void drawSelectionInfo(GuiGraphics gui, int x, int y, int w, int h) {
        if (w <= 0 || h <= 0) {
            return;
        }
        TokenTheme.Spacing s = theme.spacing();
        List<PanelRows.PanelRow> selRows =
                PanelRows.selectionInfoRows(session.toolState().selection());
        int top = y + s.pad4();
        int scroll = clampScroll(selectionScroll, selectionContentH, h);
        selectionScroll = scroll;
        int cy = top - scroll;
        enableScissorRect(gui, x, y, w, h);
        for (PanelRows.PanelRow row : selRows) {
            cy = drawRow(gui, row, x + s.pad8(), cy, w - 2 * s.pad8());
        }
        selectionContentH = selRows.size() * s.rowHeight();
        gui.disableScissor();
    }

    private void drawHistory(GuiGraphics gui, int x, int y, int w, int h) {
        if (w <= 0 || h <= 0) {
            return;
        }
        TokenTheme.Spacing s = theme.spacing();
        List<PanelRows.HistoryRow> rows =
                PanelRows.historyRows(session.toolState().history());
        int top = y + s.pad4();
        int scroll = clampScroll(historyScroll, historyContentH, h);
        historyScroll = scroll;
        int cy = top - scroll;
        enableScissorRect(gui, x, y, w, h);
        if (rows.isEmpty()) {
            drawRow(gui, PanelRows.PanelRow.caption(PanelRows.KEY_HISTORY_EMPTY),
                    x + s.pad8(), cy, w - 2 * s.pad8());
        } else {
            for (PanelRows.HistoryRow row : rows) {
                cy = drawRow(gui, historyRow(row), x + s.pad8(), cy,
                        w - 2 * s.pad8());
            }
        }
        historyContentH = (rows.isEmpty() ? 1 : rows.size()) * s.rowHeight();
        gui.disableScissor();
    }

    /** Resolves one history entry to its pending/completed row. */
    private PanelRows.PanelRow historyRow(PanelRows.HistoryRow row) {
        return row.completed()
                ? PanelRows.PanelRow.of(PanelRows.KEY_HISTORY_ENTRY,
                        trans(row.labelKey()), row.estimatedBlocks(),
                        row.actualBlocks())
                : PanelRows.PanelRow.of(PanelRows.KEY_HISTORY_ENTRY_PENDING,
                        trans(row.labelKey()), row.estimatedBlocks());
    }

    // =================================================================
    // Drawing — jobs (#152 UI4, §32.7)
    // =================================================================

    private void drawJobs(GuiGraphics gui, int x, int y, int w, int h) {
        if (w <= 0 || h <= 0) {
            return;
        }
        TokenTheme.Spacing s = theme.spacing();
        jobButtons.clear();
        List<PanelRows.JobRow> rows = PanelRows.jobRows(board);
        int top = y + s.pad4();
        int scroll = clampScroll(jobsScroll, jobsContentH, h);
        jobsScroll = scroll;
        int cy = top - scroll;
        int rowH = 2 * font.lineHeight + s.pad4();
        enableScissorRect(gui, x, y, w, h);
        if (rows.isEmpty()) {
            drawRow(gui, PanelRows.PanelRow.caption(PanelRows.KEY_JOBS_EMPTY),
                    x + s.pad8(), cy, w - 2 * s.pad8());
        } else {
            for (PanelRows.JobRow row : rows) {
                cy = drawJobRow(gui, row, x + s.pad8(), cy, w - 2 * s.pad8(), rowH);
            }
        }
        jobsContentH = (rows.isEmpty() ? 1 : rows.size()) * rowH;
        gui.disableScissor();
    }

    /**
     * One jobs row: "label · state" over the progress/rate/ETA line,
     * with the control buttons anchored to the right edge (§32.7). The
     * text yields to the button column — hit-target honesty (§32.13).
     */
    private int drawJobRow(GuiGraphics gui, PanelRows.JobRow row, int x, int y,
            int maxW, int rowH) {
        TokenTheme.Colors c = theme.colors();
        TokenTheme.Spacing s = theme.spacing();
        int lineH = textLineH();
        // The button column: cancel rightmost, pause/resume beside it.
        int bx = x + maxW - s.pad8();
        int by = y + (rowH - lineH) / 2;
        // #168 (§32.13 hit-target audit): the button hit heights WERE
        // lineH+4 ≈ 13 px — under the floor; controlMin now, the rect
        // recentred on the label baseline.
        int hitH = Math.max(s.controlMin(), lineH + 4);
        int hy = by - (hitH - lineH) / 2;
        if (row.live()) {
            String cancelLabel = trans(PanelRows.KEY_JOBS_CANCEL);
            int cancelW = textWidth(cancelLabel);
            bx -= cancelW;
            drawText(gui, cancelLabel, bx, by, c.accent());
            jobButtons.add(new JobButtonHit(bx - s.pad4(), hy,
                    cancelW + 2 * s.pad4(), hitH, row.requestId(),
                    ACT_JOB_CANCEL));
            if (!row.cancelling()) {
                String pauseLabel = trans(row.resumable()
                        ? PanelRows.KEY_JOBS_RESUME : PanelRows.KEY_JOBS_PAUSE);
                int pauseW = textWidth(pauseLabel);
                bx -= s.pad8() + pauseW;
                drawText(gui, pauseLabel, bx, by, c.accent());
                jobButtons.add(new JobButtonHit(bx - s.pad4(), hy,
                        pauseW + 2 * s.pad4(), hitH, row.requestId(),
                        row.resumable() ? ACT_JOB_RESUME : ACT_JOB_PAUSE));
            }
        }
        int textW = Math.max(0, bx - s.pad4() - x);
        String label = row.labelKey().isEmpty()
                ? trans(PanelRows.KEY_NONE)
                : trans(row.labelKey());
        String firstLine = TextFit.fit(label + " · " + trans(row.stateKey()),
                this::textWidth, textW, TextFit.ELLIPSIS);
        drawText(gui, firstLine, x, y, c.textPrimary());
        // The stats line: progress, then the measured rate/ETA — or the
        // labeled "measuring" state before the second sample (§32.12).
        // Segments append only when they FIT the text column: overflow
        // clips at the body scissor, it never covers the buttons.
        String stats = trans(PanelRows.KEY_JOBS_PROGRESS,
                PanelRows.formatCount(row.blocksDone()),
                PanelRows.formatCount(row.blocksTotal()));
        if (row.live()) {
            if (row.rateBlocksPerSecond() > 0.0) {
                String ratePart = " · " + trans(PanelRows.KEY_JOBS_RATE,
                        formatRate(row.rateBlocksPerSecond()));
                String etaPart = row.etaMillis() != JobBoard.ETA_UNKNOWN
                        ? " · " + trans(PanelRows.KEY_JOBS_ETA,
                                PanelRows.formatDuration(row.etaMillis()))
                        : "";
                if (textWidth(stats + ratePart + etaPart) <= textW) {
                    stats = stats + ratePart + etaPart;
                } else if (textWidth(stats + ratePart) <= textW) {
                    stats = stats + ratePart;
                } else if (!etaPart.isEmpty()
                        && textWidth(stats + etaPart) <= textW) {
                    stats = stats + etaPart;
                }
            } else {
                String measuring = " · " + trans(PanelRows.KEY_JOBS_MEASURING);
                if (textWidth(stats + measuring) <= textW) {
                    stats = stats + measuring;
                }
            }
        }
        // #170 UI4 (§31.14): the live row's phase rides the stats line as
        // the LOWEST-priority segment — it drops first when the column is
        // tight, and the clip never covers the buttons (hit-target honesty).
        if (row.phaseKey() != null) {
            String phasePart = " · " + trans(row.phaseKey());
            if (textWidth(stats + phasePart) <= textW) {
                stats = stats + phasePart;
            }
        }
        drawText(gui, stats, x, y + lineH, c.textSecondary());
        return y + rowH;
    }

    /** The rate's display form: one decimal below 10, rounded above. */
    private static String formatRate(double rate) {
        return rate < 10.0
                ? String.format(java.util.Locale.ROOT, "%.1f", rate)
                : String.valueOf(Math.round(rate));
    }

    // =================================================================
    // Input routing (the screen passes the per-frame panel rects)
    // =================================================================

    /**
     * The id of the panel whose BODY rect contains (x, y) — absolute GUI
     * pixels, body derived as header + gap below the {@link
     * DockRenderer.PanelBox} top. Empty when the point is outside every
     * panel body (headers and the world are not panel bodies).
     */
    public Optional<String> hitPanelBody(List<DockRenderer.PanelBox> rects,
            double x, double y) {
        DockRenderer.PanelBox box = bodyAt(rects, x, y);
        return box == null ? Optional.empty() : Optional.of(box.id());
    }

    /**
     * A press at (x, y), screen GUI pixels. Left presses actuate the
     * panel's widgets; any press inside a panel body is consumed (the
     * world behind a panel never sees it). Returns true when consumed.
     *
     * @param modifiers held GLFW modifier bits — accepted for call-site
     *     symmetry; P0 panel widgets carry no modifier semantics (the
     *     selection-mode modifiers are a world-gesture concern).
     */
    public boolean mouseClicked(List<DockRenderer.PanelBox> rects,
            double x, double y, int button, int modifiers) {
        DockRenderer.PanelBox box = bodyAt(rects, x, y);
        if (button != BUTTON_LEFT) {
            // Consumed inside a panel body (no world leak), never actuates.
            return box != null;
        }
        DropdownWidget popup = dropdownAtPopup(x, y);
        if (popup != null) {
            // An open popup row extends past the body — it is part of
            // its dropdown's hit area.
            popup.mousePressed(x, y);
            popup.setFocused(true);
            unfocusAllExcept(popup);
            return true;
        }
        if (box == null) {
            return false;
        }
        switch (box.id()) {
            case LayoutPresets.PANEL_TOOL_SETTINGS -> pressToolSettings(x, y);
            case LayoutPresets.PANEL_BLOCK_PALETTE -> pressPalette(x, y);
            case LayoutPresets.PANEL_JOBS -> pressJobs(x, y);
            default -> {
                // selection_info has no widgets; the jobs row buttons
                // are raw hit rects, not widget instances.
            }
        }
        return true;
    }

    /**
     * A press on the jobs body (#152 UI4): the row buttons recorded at
     * the last draw fire straight at the host — pause/resume ride the
     * command channel, cancel is optimistic (§31.14). A press elsewhere
     * in the body is consumed, never leaks to the world.
     */
    private void pressJobs(double x, double y) {
        for (JobButtonHit hit : jobButtons) {
            if (x < hit.x() || x >= hit.x() + hit.w() || y < hit.y()
                    || y >= hit.y() + hit.h()) {
                continue;
            }
            switch (hit.action()) {
                case ACT_JOB_PAUSE -> host.onJobPause(hit.requestId());
                case ACT_JOB_RESUME -> host.onJobResume(hit.requestId());
                default -> host.onJobCancel(hit.requestId());
            }
            return;
        }
    }

    /**
     * A release at (x, y). The release is BROADCAST to every widget: a
     * press that started inside a widget must complete or cancel
     * (drag-out) wherever the release lands, and only the widget's own
     * state machine decides. Returns true when a widget fired an action
     * or the release landed inside a panel body.
     */
    public boolean mouseReleased(List<DockRenderer.PanelBox> rects,
            double x, double y, int button) {
        if (button != BUTTON_LEFT) {
            return bodyAt(rects, x, y) != null;
        }
        String fired = null;
        fired = coalesce(fired, rotateDropdown.mouseReleased(x, y));
        fired = coalesce(fired, mirrorDropdown.mouseReleased(x, y));
        fired = coalesce(fired, includeAirToggle.mouseReleased(x, y));
        fired = coalesce(fired, snapGridToggle.mouseReleased(x, y));
        fired = coalesce(fired, fillResetButton.mouseReleased(x, y));
        fired = coalesce(fired, fillPickButton.mouseReleased(x, y));
        fired = coalesce(fired, replaceResetButton.mouseReleased(x, y));
        fired = coalesce(fired, replacePickButton.mouseReleased(x, y));
        if (tagDropdown != null) {
            fired = coalesce(fired, tagDropdown.mouseReleased(x, y));
        }
        if (paletteList != null) {
            fired = coalesce(fired, paletteList.mouseReleased(x, y));
        }
        if (fired != null) {
            handleAction(fired);
            return true;
        }
        return bodyAt(rects, x, y) != null;
    }

    /**
     * Hover update. Broadcast to every widget: each resets its own hover
     * from its bounds, the only way a stale highlight on a panel the
     * cursor left can clear. Also records the cursor for the list's
     * hover query at draw time.
     */
    public void mouseMoved(double x, double y) {
        lastMouseX = x;
        lastMouseY = y;
        fillResetButton.mouseMoved(x, y);
        fillPickButton.mouseMoved(x, y);
        replaceResetButton.mouseMoved(x, y);
        replacePickButton.mouseMoved(x, y);
        rotateDropdown.mouseMoved(x, y);
        mirrorDropdown.mouseMoved(x, y);
        includeAirToggle.mouseMoved(x, y);
        snapGridToggle.mouseMoved(x, y);
        if (tagDropdown != null) {
            tagDropdown.mouseMoved(x, y);
        }
        if (paletteList != null) {
            paletteList.mouseMoved(x, y);
        }
    }

    /**
     * Wheel scroll: scrolls the panel body column under the cursor —
     * one row per notch — clamped against the previous frame's
     * measured content height.
     */
    public void mouseScrolled(List<DockRenderer.PanelBox> rects,
            double x, double y, double scrollX, double scrollY) {
        DockRenderer.PanelBox box = bodyAt(rects, x, y);
        if (box == null) {
            return;
        }
        TokenTheme.Spacing s = theme.spacing();
        int step = (int) (-scrollY * s.rowHeight());
        int bodyH = box.h() - s.rowHeight() - s.pad4();
        switch (box.id()) {
            case LayoutPresets.PANEL_TOOL_SETTINGS ->
                toolScroll = clampScroll(toolScroll + step, toolContentH, bodyH);
            case LayoutPresets.PANEL_BLOCK_PALETTE ->
                paletteScroll = clampScroll(paletteScroll + step, paletteContentH, bodyH);
            case LayoutPresets.PANEL_SELECTION_INFO ->
                selectionScroll = clampScroll(selectionScroll + step, selectionContentH, bodyH);
            case LayoutPresets.PANEL_HISTORY ->
                historyScroll = clampScroll(historyScroll + step, historyContentH, bodyH);
            case LayoutPresets.PANEL_JOBS ->
                jobsScroll = clampScroll(jobsScroll + step, jobsContentH, bodyH);
            default -> {
                // stub panels (blueprints/layers/heightmap): no body.
            }
        }
    }

    /**
     * A key press. Order (§32.13): ESC closes panel popups and releases
     * the search focus BEFORE anything else; F toggles the favorite of
     * the selected palette row while the list is focused; then the
     * focused widget consumes its key set. Returns true when consumed —
     * false lets the screen's escape cascade / keybinds run.
     */
    public boolean keyPressed(int keyCode) {
        if (keyCode == KEY_ESCAPE) {
            boolean consumed = closePopups();
            if (consumed) {
                return true;
            }
            if (searchField.isFocused()) {
                searchField.setFocused(false);
                return true;
            }
            return false;
        }
        if (keyCode == KEY_F && paletteList != null && paletteList.isFocused()) {
            ScrollListWidget.Row row = paletteList.rowAt(paletteList.selectedIndex());
            if (row != null) {
                palette.toggleFavorite(row.id());
                return true;
            }
            return false;
        }
        if (searchField.isFocused()) {
            String action = searchField.keyPressed(keyCode);
            if (action != null) {
                handleAction(action);
            }
            // §32.15: the focused field eats the keys — the same
            // contract as the screen's rail search. A letter that is
            // also a tool bind must TYPE, never switch tools.
            return true;
        }
        if (paletteList != null && paletteList.isFocused()) {
            String action = paletteList.keyPressed(keyCode);
            if (action != null) {
                handleAction(action);
            }
            followPaletteSelection();
            return keyCode == KEY_ENTER || keyCode == KEY_UP || keyCode == KEY_DOWN;
        }
        DropdownWidget[] dropdowns = {rotateDropdown, mirrorDropdown, shapeDropdown,
                radiusDropdown, heightDropdown, tagDropdown};
        for (DropdownWidget dd : dropdowns) {
            if (dd != null && dd.isFocused()) {
                String action = dd.keyPressed(keyCode);
                if (action != null) {
                    handleAction(action);
                }
                return keyCode == KEY_ENTER || keyCode == KEY_SPACE
                        || keyCode == KEY_UP || keyCode == KEY_DOWN;
            }
        }
        ButtonWidget[] buttons = {fillResetButton, fillPickButton,
                replaceResetButton, replacePickButton};
        for (ButtonWidget b : buttons) {
            if (b.isFocused()) {
                String action = b.keyPressed(keyCode);
                if (action != null) {
                    handleAction(action);
                }
                return keyCode == KEY_ENTER || keyCode == KEY_SPACE;
            }
        }
        ToggleWidget[] toggles = {includeAirToggle, snapGridToggle, hollowToggle};
        for (ToggleWidget t : toggles) {
            if (t.isFocused()) {
                String action = t.keyPressed(keyCode);
                if (action != null) {
                    handleAction(action);
                }
                return keyCode == KEY_ENTER || keyCode == KEY_SPACE;
            }
        }
        return false;
    }

    /**
     * Translates the list widget's keyboard scroll-into-view into the
     * palette column offset: the widget's internal offset stays pinned
     * to 0 (the panel owns scrolling), so after any key navigation the
     * selected row is brought into the body by moving the column.
     */
    private void followPaletteSelection() {
        if (paletteList == null) {
            return;
        }
        int internal = paletteList.scrollOffset();
        if (internal != 0) {
            paletteList.scrollBy(-internal);
        }
        TokenTheme.Spacing s = theme.spacing();
        int sel = paletteList.selectedIndex();
        if (sel < 0 || paletteListTop < 0 || paletteBodyH <= 0) {
            return;
        }
        int rowTop = paletteListTop + sel * s.rowHeight();
        int rowBottom = rowTop + s.rowHeight();
        int scroll = paletteScroll;
        if (rowTop < scroll + paletteBodyY) {
            scroll = rowTop - paletteBodyY;
        }
        if (rowBottom > scroll + paletteBodyY + paletteBodyH) {
            scroll = rowBottom - paletteBodyY - paletteBodyH;
        }
        paletteScroll = clampScroll(scroll, paletteContentH, paletteBodyH);
    }

    /** Character input goes to the focused search field only. */
    public boolean charTyped(int codepoint) {
        return searchField.isFocused() && searchField.charTyped(codepoint);
    }

    /**
     * The Ctrl+K bind's panel half (§32.15 / §32.7): give the palette
     * search field keyboard focus. The screen calls this from its
     * PALETTE action; ESC releases the focus again like anywhere else.
     */
    public void focusSearch() {
        searchField.setFocused(true);
        unfocusAllExcept(searchField);
    }

    // =================================================================
    // Routing internals
    // =================================================================

    /**
     * Dismiss the open popups and the search focus — the modal
     * confirm dialog's entry (#152 UI4): the dialog owns the screen,
     * no panel popup may float over it (§32.13).
     */
    public void dismissPopups() {
        closePopups();
        if (searchField.isFocused()) {
            searchField.setFocused(false);
        }
    }

    private boolean closePopups() {
        boolean consumed = false;
        if (rotateDropdown.isOpen()) {
            rotateDropdown.setOpen(false);
            consumed = true;
        }
        if (mirrorDropdown.isOpen()) {
            mirrorDropdown.setOpen(false);
            consumed = true;
        }
        if (shapeDropdown.isOpen()) {
            shapeDropdown.setOpen(false);
            consumed = true;
        }
        if (radiusDropdown.isOpen()) {
            radiusDropdown.setOpen(false);
            consumed = true;
        }
        if (heightDropdown.isOpen()) {
            heightDropdown.setOpen(false);
            consumed = true;
        }
        if (tagDropdown != null && tagDropdown.isOpen()) {
            tagDropdown.setOpen(false);
            consumed = true;
        }
        return consumed;
    }

    private static String coalesce(String first, String candidate) {
        return first != null ? first : candidate;
    }

    /** The panel box whose derived body rect contains (x, y), or null. */
    private DockRenderer.PanelBox bodyAt(List<DockRenderer.PanelBox> rects,
            double x, double y) {
        if (rects == null) {
            return null;
        }
        for (DockRenderer.PanelBox box : rects) {
            if (inBody(box, x, y)) {
                return box;
            }
        }
        return null;
    }

    /**
     * The engine's panel column (DockRenderer.dockToLayout) is header
     * (fixed rowHeight) + pad4 gap + body (grow) — the body rect the
     * routing gates on, derived from the panel's full box.
     */
    private boolean inBody(DockRenderer.PanelBox box, double x, double y) {
        TokenTheme.Spacing s = theme.spacing();
        int bodyY = box.y() + s.rowHeight() + s.pad4();
        int bodyH = box.h() - s.rowHeight() - s.pad4();
        return bodyH > 0
                && x >= box.x() && x < box.x() + box.w()
                && y >= bodyY && y < bodyY + bodyH;
    }

    /** The open dropdown whose popup box contains (x, y), or null. */
    private DropdownWidget dropdownAtPopup(double x, double y) {
        DropdownWidget[] dropdowns = {rotateDropdown, mirrorDropdown, shapeDropdown,
                radiusDropdown, heightDropdown, tagDropdown};
        for (DropdownWidget dd : dropdowns) {
            if (dd == null || !dd.isOpen()) {
                continue;
            }
            for (LayoutBox pb : dd.popupBoxes()) {
                if (pb.contains(x, y)) {
                    return dd;
                }
            }
        }
        return null;
    }

    private void pressToolSettings(double x, double y) {
        String toolId = session.activeToolId();
        if ("fill".equals(toolId)) {
            if (pressButton(fillResetButton, x, y)) {
                return;
            }
            pressButton(fillPickButton, x, y);
        } else if ("replace".equals(toolId)) {
            if (pressButton(replaceResetButton, x, y)) {
                return;
            }
            pressButton(replacePickButton, x, y);
        } else if ("paste".equals(toolId)) {
            if (pressDropdown(rotateDropdown, x, y)) {
                return;
            }
            if (pressDropdown(mirrorDropdown, x, y)) {
                return;
            }
            pressToggle(includeAirToggle, x, y);
        } else if ("move".equals(toolId)) {
            pressToggle(snapGridToggle, x, y);
        } else if ("select".equals(toolId)) {
            if (pressDropdown(shapeDropdown, x, y)) {
                return;
            }
            if (pressDropdown(radiusDropdown, x, y)) {
                return;
            }
            if (pressDropdown(heightDropdown, x, y)) {
                return;
            }
            pressToggle(hollowToggle, x, y);
        }
    }

    private void pressPalette(double x, double y) {
        if (tagDropdown != null && tagDropdown.bounds() != null
                && tagDropdown.bounds().contains(x, y)) {
            pressDropdown(tagDropdown, x, y);
            return;
        }
        if (searchField.bounds() != null && searchField.bounds().contains(x, y)) {
            searchField.mousePressed(x, y); // takes focus itself
            unfocusAllExcept(searchField);
            return;
        }
        if (paletteList != null && paletteList.bounds() != null
                && paletteList.bounds().contains(x, y)) {
            paletteList.mousePressed(x, y);
            paletteList.setFocused(true);
            unfocusAllExcept(paletteList);
        }
    }

    private boolean pressButton(ButtonWidget b, double x, double y) {
        if (!b.mousePressed(x, y)) {
            return false;
        }
        b.setFocused(true);
        unfocusAllExcept(b);
        return true;
    }

    private boolean pressDropdown(DropdownWidget dd, double x, double y) {
        if (!dd.mousePressed(x, y)) {
            return false;
        }
        dd.setFocused(true);
        unfocusAllExcept(dd);
        return true;
    }

    private void pressToggle(ToggleWidget t, double x, double y) {
        if (t.mousePressed(x, y)) {
            t.setFocused(true);
            unfocusAllExcept(t);
        }
    }

    private void unfocusAllExcept(Object keep) {
        if (fillResetButton != keep) {
            fillResetButton.setFocused(false);
        }
        if (fillPickButton != keep) {
            fillPickButton.setFocused(false);
        }
        if (replaceResetButton != keep) {
            replaceResetButton.setFocused(false);
        }
        if (replacePickButton != keep) {
            replacePickButton.setFocused(false);
        }
        if (rotateDropdown != keep) {
            rotateDropdown.setFocused(false);
        }
        if (mirrorDropdown != keep) {
            mirrorDropdown.setFocused(false);
        }
        if (includeAirToggle != keep) {
            includeAirToggle.setFocused(false);
        }
        if (snapGridToggle != keep) {
            snapGridToggle.setFocused(false);
        }
        if (shapeDropdown != keep) {
            shapeDropdown.setFocused(false);
        }
        if (radiusDropdown != keep) {
            radiusDropdown.setFocused(false);
        }
        if (heightDropdown != keep) {
            heightDropdown.setFocused(false);
        }
        if (hollowToggle != keep) {
            hollowToggle.setFocused(false);
        }
        if (searchField != keep) {
            searchField.setFocused(false);
        }
        if (tagDropdown != null && tagDropdown != keep) {
            tagDropdown.setFocused(false);
        }
        if (paletteList != null && paletteList != keep) {
            paletteList.setFocused(false);
        }
    }

    /**
     * Stale-hit hygiene: widgets not drawn this frame carry null bounds,
     * so no press can hit an invisible control after a tool switch, a
     * resize or a panel detach.
     */
    private void clearToolWidgetBounds() {
        fillResetButton.setBounds(null);
        fillPickButton.setBounds(null);
        replaceResetButton.setBounds(null);
        replacePickButton.setBounds(null);
        rotateDropdown.setBounds(null);
        mirrorDropdown.setBounds(null);
        includeAirToggle.setBounds(null);
        snapGridToggle.setBounds(null);
        shapeDropdown.setBounds(null);
        radiusDropdown.setBounds(null);
        heightDropdown.setBounds(null);
        hollowToggle.setBounds(null);
    }

    private void clearPaletteWidgetBounds() {
        searchField.setBounds(null);
        if (tagDropdown != null) {
            tagDropdown.setBounds(null);
        }
        if (paletteList != null) {
            paletteList.setBounds(null);
        }
    }

    // =================================================================
    // Actions
    // =================================================================

    private void handleAction(String actionId) {
        switch (actionId) {
            case ACT_FILL_RESET -> session.toolState().clearFill();
            case ACT_FILL_PICK -> host.onEyedropper(PanelHost.SLOT_FILL);
            case ACT_REPLACE_RESET -> session.toolState().clearReplace();
            case ACT_REPLACE_PICK -> host.onEyedropper(PanelHost.SLOT_REPLACE);
            case ACT_PASTE_ROTATE, ACT_PASTE_MIRROR, ACT_PASTE_INCLUDE_AIR ->
                    applyPasteSettings();
            case ACT_SELECT_SHAPE, ACT_SELECT_RADIUS, ACT_SELECT_HEIGHT, ACT_SELECT_HOLLOW ->
                    applyShapeSettings();
            case ACT_MOVE_SNAP -> session.toolState()
                    .setMove(new MoveSettings(snapGridToggle.value()));
            case ACT_PALETTE_TAG -> applyTagFilter();
            case ACT_PALETTE_PICK -> pickSelectedPaletteRow();
            case ACT_PALETTE_SEARCH -> {
                // The query is live-synced from the field's text every
                // draw; ENTER consumes, nothing further to fire.
            }
            default -> {
                // An action id from a widget this class did not create:
                // nothing to do (defensive; all ids above are ours).
            }
        }
    }

    /**
     * The three paste controls compose ONE {@link PasteSettings} — every
     * change rewrites the whole record (the settings are a value type,
     * never per-field mutation).
     */
    private void applyPasteSettings() {
        session.toolState().setPaste(new PasteSettings(
                PanelRows.rotateQuarterTurns(rotateDropdown.selectedIndex()),
                PanelRows.mirrorAxis(mirrorDropdown.selectedIndex()),
                includeAirToggle.value()));
    }

    /** The four select controls compose ONE {@link ShapeSettings}. */
    private void applyShapeSettings() {
        ShapeSettings current = session.toolState().shape();
        session.toolState().setShape(new ShapeSettings(
                PanelRows.shapeFromIndex(shapeDropdown.selectedIndex()),
                PanelRows.radiusValue(radiusDropdown.selectedIndex()),
                PanelRows.heightValue(heightDropdown.selectedIndex()),
                current.axis(), hollowToggle.value(), current.sides()));
    }

    private void applyTagFilter() {
        int index = tagDropdown.selectedIndex();
        // Option 0 is the "none" key; every other option is a tag key
        // offered verbatim (built from palette.tags(), so always known).
        palette.setTag(index == 0 ? null : tagDropdown.options().get(index));
    }

    private void pickSelectedPaletteRow() {
        ScrollListWidget.Row row = paletteList.rowAt(paletteList.selectedIndex());
        if (row != null) {
            host.onPaletteEntryPicked(row.id());
        }
    }

    private static String trans(String key, Object... args) {
        return args.length == 0
                ? Component.translatable(key).getString()
                : Component.translatable(key, args).getString();
    }
}
