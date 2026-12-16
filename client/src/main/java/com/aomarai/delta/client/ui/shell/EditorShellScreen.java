package com.aomarai.delta.client.ui.shell;

import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.client.ui.dock.DockNode;
import com.aomarai.delta.client.ui.dock.DockRenderer;
import com.aomarai.delta.client.ui.dev.ShellKeybinds;
import com.aomarai.delta.client.ui.icons.IconAtlas;
import com.aomarai.delta.client.ui.input.KeybindRouter;
import com.aomarai.delta.client.ui.profiler.UiProfiler;
import com.aomarai.delta.client.ui.tokens.TokenTheme;
import com.aomarai.delta.client.ui.tokens.ThemeStore;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Abilities;
import net.neoforged.fml.loading.FMLPaths;

/**
 * The UI1 editor shell screen (§32.19 "UI1: Editor shell skeleton —
 * modes, rail, docks, hint bar, layouts"; design §32.3–§32.16):
 *
 * <ul>
 *   <li>top bar — the §32.4 menu set, mode indicator, search field
 *       (§32.15 text priority);</li>
 *   <li>tool rail — §32.4 categories with separators, active highlight,
 *       hover tooltips (name, shortcut, description), collapse toggle;</li>
 *   <li>viewport — NO full-screen fill: the world stays visible (§32.3
 *       the editor coexists with play); the screen is not a pause screen;</li>
 *   <li>dock — the §32.4 arrangement via the shared {@link DockRenderer};</li>
 *   <li>hint bar — §32.6 (mouse/key actions, modifier modes, fade, pin);</li>
 *   <li>overlays — menu dropdowns, settings window (§32.13), drag ghosts,
 *       drop-zone highlights (§32.7), status feedback.</li>
 * </ul>
 *
 * <p>Escape NEVER closes the editor (§32.6 cascade; exit is the mode
 * toggle's job). Keyboard: Tab/Shift+Tab walk the focus order (§32.13),
 * every routed binding dispatches through the UI0 {@link KeybindRouter}.
 *
 * <p>Flight (ADR-24, docs/adr/ADR-24-editor-camera.md): entering the
 * editor grants creative-style flight so the player can move around the
 * build; the camera is the player's body and movement stays subject to
 * the server. Previous ability values are restored on exit.
 *
 * <p>Dev-gated: opened by {@link ShellKeybinds} (Right Shift) only when
 * {@code DELTA_DEV_UI_SHELL=1}, and by the snapshot harness lane.
 */
public final class EditorShellScreen extends Screen {

    /**
     * §32.3 "leaving editor mode preserves tool and settings state":
     * one session survives close/reopen for the whole client run.
     */
    private static ShellSession SESSION;

    /** Harness-facing per-frame panel timings (shell capture proof). */
    public final UiProfiler profiler = new UiProfiler();

    // GLFW codes (org.lwjgl.glfw is not on the classpath — the
    // ToolkitKeybinds hardcode convention).
    private static final int KEY_ESCAPE = 256;
    private static final int KEY_TAB = 251;
    private static final int KEY_ENTER = 257;
    private static final int KEY_BACKSPACE = 259;

    private static final int RAIL_ROW = 22;
    private static final int RAIL_EXPANDED_W = 120;
    private static final int RAIL_COLLAPSED_W = 32;
    private static final int DOCK_MAX_W = 280;
    private static final int SEARCH_W = 110;
    private static final int SEARCH_MAX = 32;
    private static final int SETTINGS_W = 280;
    private static final int SETTINGS_ROWS = 6;
    private static final long STATUS_TTL_NS = 5_000_000_000L;
    private static final int DRAG_THRESHOLD = 4;

    private ShellConfig config;
    private ShellSession session;
    private Path configFile;
    private final KeybindRouter router = new KeybindRouter();
    private final FocusOrder focus = new FocusOrder();
    private List<MenuModel.Menu> menus;
    private TokenTheme theme;
    private IconAtlas.Atlas atlas;
    private DockRenderer dockRenderer;
    private boolean initialized;
    private String saveError;

    // UI state
    private int openMenu = -1;
    private boolean settingsOpen;
    private boolean searchFocused;
    private final StringBuilder search = new StringBuilder();
    private double mx;
    private double my;

    // Drag state (§32.7): panel-header press converts to a floater drag.
    private String draggingPanelId;
    private double dragOriginX;
    private double dragOriginY;
    private int dragFloatIndex = -1;
    private int dragGrabX;
    private int dragGrabY;
    private boolean moved;
    private DockDragController.Zone dropZone;

    // ADR-24 flight grant/restore.
    private boolean flightGranted;
    private boolean prevMayfly;
    private boolean prevFlying;

    // Status feedback (§32.6 last-action line, TTL).
    private String statusKey;
    private long statusUntilNs;

    // Hit rectangles computed during render, consumed by the input handlers.
    private final List<int[]> menuRects = new ArrayList<>();
    private final List<MenuRow> dropdownRows = new ArrayList<>();
    private final List<SettingsRow> settingsRows = new ArrayList<>();
    private final List<ToolRow> toolRows = new ArrayList<>();
    private int searchX;
    private int searchY;
    private int searchH;
    private int pinX;
    private int pinY;
    private int pinSize = 12;
    private int railToggleX;
    private int railToggleY;
    private int railToggleW;
    private int railToggleH;
    private int settingsCloseX;
    private int settingsCloseY;

    // Layout snapshot (set every render, read by the input handlers).
    private int layTopH;
    private int layRailW;
    private int layDockX;
    private int layDockW;
    private int layBodyBottom;

    private record MenuRow(int x, int y, int w, int h, MenuModel.Item item) {}

    private record SettingsRow(int x, int y, int w, int h, String rowId, int sub) {}

    private record ToolRow(ShellTools.ToolDef tool, int x, int y, int w, int h) {}

    /** Settings sub-button zones on the text-scale row. */
    private static final int SUB_NONE = 0;
    private static final int SUB_MINUS = 1;
    private static final int SUB_PLUS = 2;
    private static final int SCALE_BUTTON_W = 20;

    public EditorShellScreen() {
        super(Component.literal("Delta Editor"));
    }

    @Override
    public boolean isPauseScreen() {
        // §32.3: the editor coexists with play — the world keeps running.
        return false;
    }

    // ------------------------------------------------------------------
    // Init
    // ------------------------------------------------------------------

    private void ensureInit() {
        if (initialized) {
            return;
        }
        initialized = true;
        Minecraft mc = Minecraft.getInstance();
        String playerName = mc.player != null ? mc.player.getPlainTextName() : "player";
        configFile = ShellStore.playerFile(FMLPaths.CONFIGDIR.get(), playerName);
        ShellStore.Loaded loaded = ShellStore.load(configFile);
        config = loaded.config();
        if (loaded.fellBackToDefault()) {
            // §32.15: the fallback is recorded, never fatal, never silent.
            DeltaMod.LOGGER.warn("Delta shell config fallback: {}", loaded.reason());
        }
        if (SESSION == null) {
            SESSION = new ShellSession(config);
        }
        session = SESSION;
        session.applyLayout(config);
        session.hintFade().setPinned(config.hintPinned());
        theme = resolveTheme(config.theme());
        atlas = IconAtlas.loadBaked();
        dockRenderer = new DockRenderer(theme, font);
        menus = MenuModel.standardMenus(MenuModel.ShellFacts.none());
        registerRouter();
        rebuildFocusOrder();
        grantFlight();
    }

    private TokenTheme resolveTheme(String name) {
        try {
            return ThemeStore.loadBundled(name);
        } catch (RuntimeException e) {
            // §32.13: a broken bundle falls back, never bricks the screen.
            DeltaMod.LOGGER.warn("Delta shell: theme '{}' unusable ({}), using current",
                    name, e.toString());
            return ThemeStore.current();
        }
    }

    private void registerRouter() {
        for (String action : DefaultKeybinds.actions()) {
            Keybind bind = DefaultKeybinds.effective(action, config.keybindOverrides());
            for (int mask : bind.routerMasks()) {
                router.register(action, bind.keyCode(), mask);
            }
        }
    }

    private void rebuildFocusOrder() {
        focus.clear();
        for (ToolRow row : toolRows()) {
            focus.add("tool:" + row.tool().id());
        }
        focus.add("search");
        focus.add("rail_toggle");
        focus.add("hint_pin");
        for (MenuModel.Menu menu : menus) {
            for (MenuModel.Section section : menu.sections()) {
                for (MenuModel.Item item : section.items()) {
                    if (item.actionId() != null && item.enabled()) {
                        focus.add("menu:" + item.actionId());
                    }
                }
            }
        }
    }

    /** The rail entries in display order (category grouping, §32.4). */
    private List<ToolRow> toolRows() {
        List<ToolRow> rows = new ArrayList<>();
        int y = layTopH + theme.spacing().pad8();
        for (String category : ShellTools.categoriesIn(ShellTools.all())) {
            for (ShellTools.ToolDef tool : ShellTools.inCategory(category)) {
                rows.add(new ToolRow(tool, theme.spacing().pad4(), y,
                        layRailW() - 2 * theme.spacing().pad4(), RAIL_ROW));
                y += RAIL_ROW + 2;
            }
            y += theme.spacing().pad8();
        }
        return rows;
    }

    private int layRailW() {
        return config.railExpanded() ? RAIL_EXPANDED_W : RAIL_COLLAPSED_W;
    }

    // ------------------------------------------------------------------
    // ADR-24 flight
    // ------------------------------------------------------------------

    private void grantFlight() {
        Minecraft mc = Minecraft.getInstance();
        if (flightGranted || mc.player == null) {
            return;
        }
        Abilities ab = mc.player.getAbilities();
        prevMayfly = ab.mayfly;
        prevFlying = ab.flying;
        // ADR-24: the editor camera is the player's body; creative-style
        // flight keeps the builder mobile while movement stays server-subject.
        ab.mayfly = true;
        ab.flying = true;
        mc.player.onUpdateAbilities();
        flightGranted = true;
    }

    private void restoreFlight() {
        if (!flightGranted) {
            return;
        }
        flightGranted = false;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }
        Abilities ab = mc.player.getAbilities();
        ab.mayfly = prevMayfly;
        ab.flying = prevFlying;
        mc.player.onUpdateAbilities();
    }

    // ------------------------------------------------------------------
    // Config persistence
    // ------------------------------------------------------------------

    /** Fold the session's live layout into the persisted config. */
    private void syncConfig() {
        config = config.withDock(session.dockRoot(), session.floaters(),
                session.preset());
    }

    private void saveConfig() {
        if (configFile == null) {
            return;
        }
        Optional<String> err = ShellStore.save(configFile, config);
        if (err.isPresent() && saveError == null) {
            saveError = err.get();
            DeltaMod.LOGGER.warn("Delta shell config save failed: {}", err.get());
        }
    }

    private Path exportFile() {
        String name = configFile.getFileName().toString();
        return configFile.resolveSibling(name.replace("-shell.json", "-export.json"));
    }

    private void setStatus(String key) {
        statusKey = key;
        statusUntilNs = System.nanoTime() + STATUS_TTL_NS;
    }

    private void exitEditor() {
        session.setMode(EditorMode.NORMAL);
        syncConfig();
        saveConfig();
        restoreFlight();
        Minecraft.getInstance().setScreen(null);
    }

    @Override
    public void onClose() {
        if (initialized) {
            syncConfig();
            saveConfig();
            restoreFlight();
        }
        super.onClose();
    }

    // ------------------------------------------------------------------
    // Render
    // ------------------------------------------------------------------

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        ensureInit();
        mx = mouseX;
        my = mouseY;
        int w = width;
        int h = height;
        if (w < 240 || h < 140) {
            // Degenerate window: draw nothing rather than a broken shell.
            return;
        }
        layTopH = theme.spacing().rowHeight();
        layRailW = layRailW();
        layDockW = Math.min(DOCK_MAX_W, w / 2);
        layDockX = w - layDockW;
        layBodyBottom = h - layTopH;

        long frameStart = System.nanoTime();
        profiler.beginFrame(frameStart);
        profiler.beginPanel("topbar");
        drawTopBar(gui, w);
        profiler.endPanel();
        profiler.beginPanel("rail");
        drawRail(gui);
        profiler.endPanel();
        profiler.beginPanel("dock");
        drawDockArea(gui);
        profiler.endPanel();
        profiler.beginPanel("hintbar");
        drawHintBar(gui, w, h);
        profiler.endPanel();
        profiler.beginPanel("floaters");
        drawFloaters(gui);
        profiler.endPanel();
        profiler.beginPanel("overlay");
        drawDropHighlight(gui);
        drawMenuDropdown(gui);
        if (settingsOpen) {
            drawSettings(gui, w, h);
        }
        drawStatus(gui);
        profiler.endPanel();
        profiler.endFrame(frameStart);
    }

    private void drawTopBar(GuiGraphics gui, int w) {
        TokenTheme.Colors c = theme.colors();
        TokenTheme.Spacing s = theme.spacing();
        gui.fill(0, 0, w, layTopH, c.surface2());
        menuRects.clear();
        int x = s.pad8();
        for (int i = 0; i < menus.size(); i++) {
            String label = Component.translatable(menus.get(i).labelKey()).getString();
            int lw = font.width(label);
            gui.drawString(font, label, x, (layTopH - font.lineHeight) / 2,
                    openMenu == i ? c.accent() : c.textPrimary());
            menuRects.add(new int[] {x - s.pad4(), lw + s.pad8()});
            x += lw + s.pad8();
        }
        // Mode indicator (§32.3): centered between the menus and the search.
        String modeText = modeIndicatorText();
        int right = w - SEARCH_W - s.pad16();
        int tw = font.width(modeText);
        int tx = Math.max(x, (x + right) / 2 - tw / 2);
        if (tx + tw <= right) {
            gui.drawString(font, modeText, tx, (layTopH - font.lineHeight) / 2,
                    c.textSecondary());
        }
        // Search field (§32.15 text priority lives in charTyped).
        searchX = w - SEARCH_W - s.pad8();
        searchY = 4;
        searchH = layTopH - 8;
        gui.fill(searchX, searchY, searchX + SEARCH_W, searchY + searchH, c.surface1());
        boolean searchHot = searchFocused || "search".equals(focus.current().orElse(null));
        gui.renderOutline(searchX, searchY, SEARCH_W, searchH,
                searchHot ? c.focus() : c.border());
        if (search.length() == 0 && !searchFocused) {
            gui.drawString(font,
                    Component.translatable("delta.ui.search.placeholder").getString(),
                    searchX + s.pad4(), searchY + (searchH - font.lineHeight) / 2,
                    c.textDisabled());
        } else {
            gui.drawString(font, search.toString(), searchX + s.pad4(),
                    searchY + (searchH - font.lineHeight) / 2, c.textPrimary());
        }
    }

    private String modeIndicatorText() {
        String mode = Component.translatable(session.mode() == EditorMode.EDITOR
                ? "delta.ui.mode.editor" : "delta.ui.mode.normal").getString();
        String tool = session.activeToolId() == null
                ? Component.translatable("delta.ui.tool.neutral").getString()
                : Component.translatable("delta.ui.tool." + session.activeToolId())
                        .getString();
        StringBuilder sb = new StringBuilder(mode).append(" · ").append(tool);
        if (session.axisLock() != null) {
            sb.append(" · ").append(session.axisLock());
        }
        return sb.toString();
    }

    private void drawRail(GuiGraphics gui) {
        TokenTheme.Colors c = theme.colors();
        TokenTheme.Spacing s = theme.spacing();
        int railW = layRailW;
        gui.fill(0, layTopH, railW, layBodyBottom, c.surface1());
        toolRows.clear();
        ShellTools.ToolDef hovered = null;
        for (ToolRow row : toolRows()) {
            boolean active = row.tool().id().equals(session.activeToolId());
            boolean hover = mx >= row.x() && mx < row.x() + row.w()
                    && my >= row.y() && my < row.y() + row.h();
            if (active) {
                gui.fill(row.x(), row.y(), row.x() + row.w(), row.y() + row.h(),
                        c.accent());
            } else if (hover) {
                gui.fill(row.x(), row.y(), row.x() + row.w(), row.y() + row.h(),
                        c.surface2());
            }
            IconAtlas.IconRect icon = atlas.find(row.tool().icon(), 16).orElse(null);
            int ix = row.x() + s.pad4();
            int iy = row.y() + (RAIL_ROW - 16) / 2;
            if (icon != null) {
                DockRenderer.drawAtlasRect(gui, atlas, ix, iy, icon);
            } else {
                // A missing icon must be a VISIBLE defect (§32.5), never silence.
                gui.fill(ix, iy, ix + 16, iy + 16, c.remove());
            }
            if (railW >= RAIL_EXPANDED_W) {
                gui.drawString(font,
                        Component.translatable(row.tool().labelKey()).getString(),
                        ix + 16 + s.pad4(),
                        row.y() + (RAIL_ROW - font.lineHeight) / 2,
                        active ? c.accentText() : c.textPrimary());
            }
            if (("tool:" + row.tool().id()).equals(focus.current().orElse(null))) {
                gui.renderOutline(row.x(), row.y(), row.w(), row.h(), c.focus());
            }
            toolRows.add(row);
            if (hover) {
                hovered = row.tool();
            }
        }
        // Category separators (§32.4 "small separators"): hairline between groups.
        int y = layTopH + s.pad8();
        for (String category : ShellTools.categoriesIn(ShellTools.all())) {
            int count = ShellTools.inCategory(category).size();
            y += count * (RAIL_ROW + 2);
            gui.fill(s.pad4(), y + 2, railW - s.pad4(), y + 3, c.border());
            y += s.pad8();
        }
        // Rail collapse toggle (bottom of the rail).
        railToggleX = s.pad4();
        railToggleY = layBodyBottom - RAIL_ROW - s.pad4();
        railToggleW = railW - 2 * s.pad4();
        railToggleH = RAIL_ROW;
        boolean toggleHot = "rail_toggle".equals(focus.current().orElse(null));
        gui.fill(railToggleX, railToggleY, railToggleX + railToggleW,
                railToggleY + railToggleH, c.surface2());
        gui.renderOutline(railToggleX, railToggleY, railToggleW, railToggleH,
                toggleHot ? c.focus() : c.border());
        String mark = config.railExpanded() ? "\u00bb" : "\u00ab";
        gui.drawString(font, mark,
                railToggleX + (railToggleW - font.width(mark)) / 2,
                railToggleY + (railToggleH - font.lineHeight) / 2,
                c.textPrimary());
        // Hover tooltip (§32.4): name, shortcut, one-line description.
        if (hovered != null) {
            StringBuilder tip = new StringBuilder(
                    Component.translatable(hovered.descriptionKey()).getString());
            if (hovered.shortcutAction() != null) {
                tip.append(" (").append(shortcutDisplay(hovered.shortcutAction()))
                        .append(')');
            }
            int ty = Math.max(layTopH + 2, (int) my - font.lineHeight);
            gui.drawStringWithBackdrop(font, Component.literal(tip.toString()),
                    railW + s.pad4(), ty, c.textPrimary(), c.surface0());
        }
    }

    private void drawDockArea(GuiGraphics gui) {
        DockNode root = session.dockRoot();
        if (root == null) {
            // §32.4: an empty dock is legitimate (everything detached) —
            // say so instead of drawing nothing.
            String empty = Component.translatable("delta.ui.dock.empty").getString();
            gui.drawStringWithBackdrop(font, Component.literal(empty),
                    layDockX + theme.spacing().pad8(), layTopH + theme.spacing().pad8(),
                    theme.colors().textSecondary(), theme.colors().surface0());
            return;
        }
        dockRenderer.drawDock(gui, root, layDockX, layTopH, layDockW,
                layBodyBottom - layTopH);
    }

    private void drawDropHighlight(GuiGraphics gui) {
        if (dropZone == null) {
            return;
        }
        TokenTheme.Colors c = theme.colors();
        int highlight = (c.accent() & 0x00FFFFFF) | 0x60000000;
        int e = DockDragController.EDGE;
        int top = layTopH;
        int dockH = layBodyBottom - layTopH;
        switch (dropZone) {
            case LEFT -> gui.fill(layDockX, top, layDockX + e, top + dockH, highlight);
            case RIGHT -> gui.fill(layDockX + layDockW - e, top,
                    layDockX + layDockW, top + dockH, highlight);
            case TOP -> gui.fill(layDockX, top, layDockX + layDockW, top + e,
                    highlight);
            case BOTTOM -> gui.fill(layDockX, top + dockH - e,
                    layDockX + layDockW, top + dockH, highlight);
            case CENTER -> gui.renderOutline(layDockX, top, layDockW, dockH,
                    c.accent());
        }
    }

    private void drawHintBar(GuiGraphics gui, int w, int h) {
        TokenTheme.Colors c = theme.colors();
        TokenTheme.Spacing s = theme.spacing();
        int y = h - layTopH;
        gui.fill(0, y, w, h, c.surface2());
        HintBar.Fade fade = session.hintFade();
        int alpha = fade.alphaPercent();
        int textColor = withAlpha(c.textPrimary(), alpha);
        int keyText = withAlpha(c.accentText(), alpha);
        int keyBg = withAlpha(c.accent(), alpha);
        int ty = y + (layTopH - font.lineHeight) / 2;
        int x = s.pad8();
        int budget = w - s.pad8() * 2 - pinSize - s.pad8();
        List<HintBar.Hint> hints = HintBar.hintsFor(session.activeToolId(),
                session.shiftHeld(), session.ctrlHeld(), session.axisLock(), null);
        for (HintBar.Hint hint : hints) {
            String text = Component.translatable(hint.textKey()).getString();
            int labelW = hint.keyLabel() == null ? 0 : font.width(hint.keyLabel());
            int textW = font.width(text);
            int sep = s.pad8();
            if (x + labelW + (labelW == 0 ? 0 : s.pad4()) + textW + sep > budget
                    && x > s.pad8()) {
                break; // truncate: the tool hint is the one that must stay
            }
            if (hint.keyLabel() != null) {
                gui.fill(x, y + 4, x + labelW + s.pad4(), y + layTopH - 4, keyBg);
                gui.drawString(font, hint.keyLabel(), x + s.pad4() / 2, ty, keyText);
                x += labelW + s.pad4() + s.pad4();
            }
            gui.drawString(font, text, x, ty, textColor);
            x += textW + sep;
        }
        // Pin button (§32.6 "can be pinned"): drawn, not glyphed.
        pinX = w - s.pad8() - pinSize;
        pinY = y + (layTopH - pinSize) / 2;
        boolean pinned = fade.isPinned();
        gui.renderOutline(pinX, pinY, pinSize, pinSize,
                pinned ? c.accent() : c.textDisabled());
        if (pinned) {
            gui.fill(pinX + 3, pinY + 3, pinX + pinSize - 3, pinY + pinSize - 3,
                    c.accent());
        }
        if ("hint_pin".equals(focus.current().orElse(null))) {
            gui.renderOutline(pinX - 2, pinY - 2, pinSize + 4, pinSize + 4, c.focus());
        }
    }

    private void drawFloaters(GuiGraphics gui) {
        TokenTheme.Colors c = theme.colors();
        TokenTheme.Spacing s = theme.spacing();
        int titleH = s.rowHeight();
        List<FloatingWindow> floaters = session.floaters();
        for (int i = 0; i < floaters.size(); i++) {
            FloatingWindow f = floaters.get(i);
            int drawH = f.drawHeight(titleH);
            // Elevation shadow (§32.5) — an offset copy; no blur available.
            gui.fill(f.x() + 2, f.y() + 2, f.x() + f.w() + 2, f.y() + drawH + 2,
                    0x50000000);
            gui.fill(f.x(), f.y(), f.x() + f.w(), f.y() + drawH, c.surface2());
            gui.fill(f.x(), f.y(), f.x() + f.w(), f.y() + titleH, c.surface1());
            gui.drawString(font, floaterTitle(f.content()), f.x() + s.pad4(),
                    f.y() + (titleH - font.lineHeight) / 2, c.textPrimary());
            String mark = f.collapsed() ? "+" : "-";
            gui.drawString(font, mark,
                    f.x() + f.w() - font.width(mark) - s.pad4(),
                    f.y() + (titleH - font.lineHeight) / 2, c.textSecondary());
            if (!f.collapsed()) {
                int bodyY = f.y() + titleH;
                int bodyH = drawH - titleH;
                if (bodyH > 0) {
                    // Floaters host the same dock trees — one draw path.
                    dockRenderer.drawDock(gui, f.content(), f.x(), bodyY, f.w(),
                            bodyH);
                }
            }
            gui.renderOutline(f.x(), f.y(), f.w(), drawH, c.border());
            if (dragFloatIndex == i) {
                gui.renderOutline(f.x() - 1, f.y() - 1, f.w() + 2, drawH + 2,
                        c.accent());
            }
        }
    }

    private static String floaterTitle(DockNode content) {
        if (content instanceof DockNode.Panel p) {
            return "panel:" + p.id();
        }
        if (content instanceof DockNode.TabGroup g) {
            return "tabs: " + String.join(",", g.panelIds());
        }
        return "window";
    }

    private void drawMenuDropdown(GuiGraphics gui) {
        dropdownRows.clear();
        if (openMenu < 0 || openMenu >= menus.size() || menuRects.isEmpty()) {
            return;
        }
        MenuModel.Menu menu = menus.get(openMenu);
        TokenTheme.Colors c = theme.colors();
        TokenTheme.Spacing s = theme.spacing();
        int rowH = s.rowHeight();
        // Measure first: the widest row sets the dropdown width.
        int wMax = 140;
        for (MenuModel.Section section : menu.sections()) {
            if (section.titleKey() != null) {
                wMax = Math.max(wMax, font.width(
                        Component.translatable(section.titleKey()).getString())
                        + s.pad16());
            }
            for (MenuModel.Item item : section.items()) {
                if (!item.isSeparator()) {
                    wMax = Math.max(wMax, itemRowWidth(item));
                }
            }
        }
        wMax += s.pad16();
        int originX = menuRects.get(openMenu)[0];
        if (originX + wMax > width) {
            originX = Math.max(0, width - wMax);
        }
        // Layout pass: rows stack under the menu label.
        int y = layTopH;
        List<MenuRow> rows = new ArrayList<>();
        for (MenuModel.Section section : menu.sections()) {
            if (section.titleKey() != null) {
                rows.add(new MenuRow(originX, y, wMax, rowH, null));
                y += rowH;
            }
            for (MenuModel.Item item : section.items()) {
                rows.add(new MenuRow(originX, y, wMax, rowH, item));
                y += rowH;
            }
        }
        dropdownRows.addAll(rows);
        // Backdrop, then rows.
        gui.fill(originX, layTopH - 2, originX + wMax, y, c.surface1());
        gui.renderOutline(originX, layTopH - 2, wMax, y - layTopH + 2, c.border());
        MenuModel.Item hoveredDisabled = null;
        int hoveredX = 0;
        int hoveredY = 0;
        for (MenuRow row : rows) {
            if (row.item() == null) {
                // Section title row.
                gui.drawString(font, sectionTitleAt(menu, row.y() - layTopH),
                        row.x() + s.pad8(), row.y() + (rowH - font.lineHeight) / 2,
                        c.textDisabled());
                continue;
            }
            MenuModel.Item item = row.item();
            if (item.isSeparator()) {
                gui.fill(row.x() + s.pad4(), row.y() + rowH / 2,
                        row.x() + row.w() - s.pad4(), row.y() + rowH / 2 + 1,
                        c.border());
                continue;
            }
            boolean hover = mx >= row.x() && mx < row.x() + row.w()
                    && my >= row.y() && my < row.y() + row.h();
            if (hover && item.enabled()) {
                gui.fill(row.x() + 2, row.y(), row.x() + row.w() - 2,
                        row.y() + rowH, c.surface2());
            }
            int color = item.enabled() ? c.textPrimary() : c.textDisabled();
            gui.drawString(font, Component.translatable(item.labelKey()).getString(),
                    row.x() + s.pad8(), row.y() + (rowH - font.lineHeight) / 2, color);
            String shortcut = shortcutDisplay(item.shortcut());
            int sw = font.width(shortcut);
            gui.drawString(font, shortcut, row.x() + row.w() - s.pad8() - sw,
                    row.y() + (rowH - font.lineHeight) / 2,
                    item.enabled() ? c.textSecondary() : c.textDisabled());
            if (hover && !item.enabled() && item.disabledReasonKey() != null) {
                hoveredDisabled = item;
                hoveredX = row.x();
                hoveredY = row.y() + rowH;
            }
        }
        if (hoveredDisabled != null) {
            // §32.5: the disabled reason is the tooltip, never silence.
            String reason = Component.translatable(hoveredDisabled.disabledReasonKey())
                    .getString();
            gui.drawStringWithBackdrop(font, Component.literal(reason),
                    hoveredX + s.pad8(), hoveredY + 2, c.textPrimary(), c.surface0());
        }
    }

    /** The section title at a dropdown row offset (null-title sections skip). */
    private String sectionTitleAt(MenuModel.Menu menu, int rowOffset) {
        int y = 0;
        for (MenuModel.Section section : menu.sections()) {
            if (section.titleKey() != null) {
                if (y == rowOffset) {
                    return Component.translatable(section.titleKey()).getString();
                }
                y += theme.spacing().rowHeight();
            }
            y += section.items().size() * theme.spacing().rowHeight();
        }
        return "";
    }

    private int itemRowWidth(MenuModel.Item item) {
        int w = theme.spacing().pad8()
                + font.width(Component.translatable(item.labelKey()).getString());
        if (!item.isSeparator()) {
            String shortcut = shortcutDisplay(item.shortcut());
            w += theme.spacing().pad16() + font.width(shortcut);
        }
        return w;
    }

    private void drawSettings(GuiGraphics gui, int w, int h) {
        settingsRows.clear();
        TokenTheme.Colors c = theme.colors();
        TokenTheme.Spacing s = theme.spacing();
        int rowH = s.rowHeight();
        int sw = Math.min(SETTINGS_W, w - 2 * s.pad16());
        int sh = s.pad8() + font.lineHeight + s.pad4() + SETTINGS_ROWS * rowH
                + s.pad8();
        int sx = (w - sw) / 2;
        int sy = Math.max(layTopH + s.pad4(), (h - sh) / 2);
        gui.fill(sx, sy, sx + sw, sy + sh, c.surface2());
        gui.renderOutline(sx, sy, sw, sh, c.border());
        gui.drawString(font,
                Component.translatable("delta.ui.settings.title").getString(),
                sx + s.pad8(), sy + s.pad8(), c.textPrimary());
        settingsCloseX = sx + sw - s.pad8() - font.width("x");
        settingsCloseY = sy + s.pad8();
        gui.drawString(font, "x", settingsCloseX, settingsCloseY, c.textSecondary());
        int y = sy + s.pad8() + font.lineHeight + s.pad4();
        addSettingsRow(gui, c, s, sx, y, sw, rowH, "theme",
                Component.translatable("delta.ui.settings.theme").getString(),
                theme.name(), SUB_NONE);
        addSettingsRow(gui, c, s, sx, y + rowH, sw, rowH, "reduce_motion",
                Component.translatable("delta.ui.settings.reduce_motion").getString(),
                onOff(config.reduceMotion()), SUB_NONE);
        addSettingsRow(gui, c, s, sx, y + 2 * rowH, sw, rowH, "text_scale",
                Component.translatable("delta.ui.settings.text_scale").getString(),
                config.textScalePct() + "%", SUB_MINUS, SUB_PLUS);
        addSettingsRow(gui, c, s, sx, y + 3 * rowH, sw, rowH, "hint_pin",
                Component.translatable("delta.ui.settings.hint_pin").getString(),
                onOff(config.hintPinned()), SUB_NONE);
        addSettingsRow(gui, c, s, sx, y + 4 * rowH, sw, rowH, "rail",
                Component.translatable("delta.ui.settings.rail").getString(),
                onOff(config.railExpanded()), SUB_NONE);
        addSettingsRow(gui, c, s, sx, y + 5 * rowH, sw, rowH, "hud",
                Component.translatable("delta.ui.settings.hud").getString(),
                onOff(config.hudVisible()), SUB_NONE);
    }

    private static String onOff(boolean value) {
        return value ? "on" : "off";
    }

    private void addSettingsRow(GuiGraphics gui, TokenTheme.Colors c,
            TokenTheme.Spacing s, int sx, int y, int sw, int rowH, String rowId,
            String label, String value, int sub) {
        addSettingsRow(gui, c, s, sx, y, sw, rowH, rowId, label, value, sub, SUB_NONE);
    }

    private void addSettingsRow(GuiGraphics gui, TokenTheme.Colors c,
            TokenTheme.Spacing s, int sx, int y, int sw, int rowH, String rowId,
            String label, String value, int subMinus, int subPlus) {
        gui.drawString(font, label, sx + s.pad8(), y + (rowH - font.lineHeight) / 2,
                c.textSecondary());
        int vw = font.width(value);
        if (subMinus == SUB_MINUS) {
            // Scale row: − value + buttons at the edges.
            gui.drawString(font, "-", sx + sw - s.pad8() - 2 * SCALE_BUTTON_W - vw,
                    y + (rowH - font.lineHeight) / 2, c.accent());
            gui.drawString(font, "+", sx + sw - s.pad8() - SCALE_BUTTON_W,
                    y + (rowH - font.lineHeight) / 2, c.accent());
            gui.drawString(font, value, sx + sw - s.pad8() - SCALE_BUTTON_W - vw
                    - SCALE_BUTTON_W / 2, y + (rowH - font.lineHeight) / 2,
                    c.textPrimary());
            settingsRows.add(new SettingsRow(sx + sw - s.pad8() - 2 * SCALE_BUTTON_W,
                    y, SCALE_BUTTON_W, rowH, rowId, SUB_MINUS));
            settingsRows.add(new SettingsRow(sx + sw - s.pad8() - SCALE_BUTTON_W,
                    y, SCALE_BUTTON_W, rowH, rowId, SUB_PLUS));
        } else {
            gui.drawString(font, value, sx + sw - s.pad8() - vw,
                    y + (rowH - font.lineHeight) / 2, c.textPrimary());
        }
        // The full row never carries a sub-button: value-area clicks must
        // NOT trigger the scale buttons (§32.13 hit-target honesty).
        settingsRows.add(new SettingsRow(sx, y, sw, rowH, rowId, SUB_NONE));
    }

    private void drawStatus(GuiGraphics gui) {
        if (statusKey == null || System.nanoTime() > statusUntilNs) {
            return;
        }
        String text = Component.translatable(statusKey).getString();
        int y = layBodyBottom - font.lineHeight - theme.spacing().pad4();
        gui.drawStringWithBackdrop(font, Component.literal(text),
                layRailW + theme.spacing().pad8(), y, theme.colors().textPrimary(),
                theme.colors().surface0());
    }

    private static int withAlpha(int argb, int percent) {
        if (percent >= 100) {
            return argb;
        }
        int base = (argb >>> 24) * percent / 100;
        int a = Math.max(0, Math.min(255, base));
        return (a << 24) | (argb & 0x00FFFFFF);
    }

    /** §32.11 shortcut token → display ("Ctrl+Z", "Cmd+Z", "Shift", "—"). */
    private String shortcutDisplay(String token) {
        if (token.startsWith("ui.")) {
            Keybind bind = DefaultKeybinds.effective(token, config.keybindOverrides());
            return modifierPrefix(bind.modifier()) + "+" + keyName(bind.keyCode());
        }
        return token;
    }

    private static String modifierPrefix(String modifier) {
        return switch (modifier) {
            case Keybind.MOD_CONTROL_NAME -> "Ctrl+";
            case Keybind.MOD_CONTROL_OR_COMMAND_NAME -> isMac() ? "Cmd+" : "Ctrl+";
            case Keybind.MOD_SHIFT_NAME -> "Shift+";
            case Keybind.MOD_ALT_NAME -> "Alt+";
            default -> "";
        };
    }

    private static boolean isMac() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac");
    }

    private static String keyName(int code) {
        if (code >= 65 && code <= 90) {
            return String.valueOf((char) code);
        }
        return switch (code) {
            case 257 -> "Enter";
            case 261 -> "Del";
            case 344 -> "RShift";
            default -> "Key" + code;
        };
    }

    // ------------------------------------------------------------------
    // Input
    // ------------------------------------------------------------------

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        ensureInit();
        double x = event.x();
        double y = event.y();
        moved = false;
        // Settings panel first (topmost overlay).
        if (settingsOpen) {
            if (handleSettingsClick(x, y)) {
                return true;
            }
            settingsOpen = false;
            return true;
        }
        if (openMenu >= 0) {
            if (handleMenuClick(x, y)) {
                return true;
            }
            openMenu = -1;
            return true;
        }
        if (event.button() != 0) {
            return false;
        }
        // Top bar: menus + search.
        if (y < layTopH) {
            for (int i = 0; i < menuRects.size(); i++) {
                int[] r = menuRects.get(i);
                if (x >= r[0] && x < r[0] + r[1]) {
                    openMenu = openMenu == i ? -1 : i;
                    return true;
                }
            }
            if (x >= searchX && x < searchX + SEARCH_W && y >= searchY
                    && y < searchY + searchH) {
                searchFocused = true;
                focus.focus("search");
                return true;
            }
            searchFocused = false;
            return true; // the bar consumes the rest of its strip
        }
        // Rail: toggle button + tool rows.
        if (x < layRailW && y >= layTopH && y < layBodyBottom) {
            if (x >= railToggleX && x < railToggleX + railToggleW
                    && y >= railToggleY && y < railToggleY + railToggleH) {
                toggleRail();
                return true;
            }
            for (ToolRow row : toolRows) {
                if (x >= row.x() && x < row.x() + row.w() && y >= row.y()
                        && y < row.y() + row.h()) {
                    selectTool(row.tool().id());
                    return true;
                }
            }
            return true;
        }
        // Floaters: topmost first; the title bar drags (or collapses), the
        // body focuses.
        TokenTheme.Spacing s = theme.spacing();
        int titleH = s.rowHeight();
        List<FloatingWindow> floaters = session.floaters();
        for (int i = floaters.size() - 1; i >= 0; i--) {
            FloatingWindow f = floaters.get(i);
            int drawH = f.drawHeight(titleH);
            if (x >= f.x() && x < f.x() + f.w() && y >= f.y() && y < f.y() + drawH) {
                if (y < f.y() + titleH) {
                    if (x >= f.x() + f.w() - 20) {
                        session.setFloaters(
                                DockDragController.toggled(session.floaters(), i));
                        syncConfig();
                        saveConfig();
                        return true;
                    }
                    dragFloatIndex = i;
                    dragGrabX = (int) x - f.x();
                    dragGrabY = (int) y - f.y();
                    return true;
                }
                focus.focus("floater:" + i);
                return true;
            }
        }
        // Dock: a panel-header press starts a potential detach-drag (§32.7).
        if (x >= layDockX && y >= layTopH && y < layBodyBottom) {
            DockNode root = session.dockRoot();
            if (root != null) {
                for (DockRenderer.PanelBox pb : dockRenderer.panelBoxes(root,
                        layDockX, layTopH, layDockW, layBodyBottom - layTopH)) {
                    int headerH = Math.min(titleH, pb.h());
                    if (x >= pb.x() && x < pb.x() + pb.w() && y >= pb.y()
                            && y < pb.y() + headerH) {
                        draggingPanelId = pb.id();
                        dragOriginX = x;
                        dragOriginY = y;
                        return true;
                    }
                }
            }
            return true; // the dock strip consumes non-header clicks
        }
        // Viewport: the screen does not consume (§32.3 non-modal editor).
        // Whether MC forwards world input behind an open screen is
        // UNVERIFIED — recorded honestly in docs/ui-shell.md.
        return false;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (!initialized) {
            return false;
        }
        if (dragFloatIndex >= 0) {
            int i = dragFloatIndex;
            dragFloatIndex = -1;
            DockDragController.Zone zone = dropZone;
            dropZone = null;
            if (moved && i < session.floaters().size()) {
                if (zone != null) {
                    // §32.7 re-dock: edge wrap or center tabify.
                    DockDragController.Redocked r = DockDragController.redock(
                            session.dockRoot(), session.floaters(), i, zone);
                    session.setDockRoot(r.tree());
                    session.setFloaters(r.floaters());
                }
                // Position memory: mouseMoved already committed each step.
                syncConfig();
                saveConfig();
            }
            moved = false;
            return true;
        }
        if (draggingPanelId != null) {
            draggingPanelId = null;
            moved = false;
            return true;
        }
        return false;
    }

    @Override
    public void mouseMoved(double x, double y) {
        if (!initialized) {
            return;
        }
        mx = x;
        my = y;
        if (dragFloatIndex >= 0) {
            moved = true;
            FloatingWindow f = session.floaters().get(dragFloatIndex);
            int nx = clamp((int) (x - dragGrabX), 0, Math.max(0, width - f.w()));
            int ny = clamp((int) (y - dragGrabY), 0,
                    Math.max(0, height - f.drawHeight(theme.spacing().rowHeight())));
            session.setFloaters(DockDragController.moved(session.floaters(),
                    dragFloatIndex, nx, ny));
            dropZone = zoneOverDock(x, y);
            return;
        }
        if (draggingPanelId != null && !moved
                && Math.abs(x - dragOriginX) + Math.abs(y - dragOriginY)
                        > DRAG_THRESHOLD) {
            // The press became a drag: detach the panel under the pointer
            // into a floater and continue the drag as one (§32.7).
            Optional<DockDragController.Detached> d = DockDragController.detach(
                    session.dockRoot(), draggingPanelId, (int) x - 8, (int) y - 8);
            draggingPanelId = null;
            if (d.isPresent()) {
                List<FloatingWindow> floaters = new ArrayList<>(session.floaters());
                floaters.add(d.get().floating());
                session.setFloaters(floaters);
                session.setDockRoot(d.get().tree());
                dragFloatIndex = floaters.size() - 1;
                dragGrabX = (int) x - d.get().floating().x();
                dragGrabY = (int) y - d.get().floating().y();
                moved = true;
                dropZone = zoneOverDock(x, y);
            }
        }
    }

    private DockDragController.Zone zoneOverDock(double x, double y) {
        if (x < layDockX || x >= layDockX + layDockW || y < layTopH
                || y >= layBodyBottom) {
            return null;
        }
        return DockDragController.zoneAt(layDockX, layTopH, layDockW,
                layBodyBottom - layTopH, x, y).orElse(null);
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        if (!initialized) {
            return false;
        }
        // Dock scrolling (panel content) arrives with UI2; consume over the
        // dock so a scroll wheel never leaks a world action behind the shell.
        return x >= layDockX && y >= layTopH && y < layBodyBottom;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        ensureInit();
        int key = event.key();
        if (key == KEY_ESCAPE) {
            // §32.6: Escape cancels layers, NEVER closes the editor.
            if (settingsOpen) {
                settingsOpen = false;
                return true;
            }
            if (openMenu >= 0) {
                openMenu = -1;
                return true;
            }
            if (searchFocused && search.length() > 0) {
                search.setLength(0);
                return true;
            }
            session.advanceEscape();
            return true;
        }
        if (searchFocused) {
            // §32.15 text priority: the focused field eats the keys.
            if (key == KEY_BACKSPACE && search.length() > 0) {
                search.deleteCharAt(search.length() - 1);
                return true;
            }
            if (key == KEY_ENTER) {
                setStatus("delta.ui.status.search_pending");
                return true;
            }
            return true;
        }
        if (key == KEY_TAB) {
            // §32.13: deterministic Tab order, wrapping both ends.
            if ((event.modifiers() & Keybind.MOD_SHIFT) != 0) {
                focus.prev();
            } else {
                focus.next();
            }
            return true;
        }
        Optional<String> action = router.dispatch(key, event.modifiers());
        if (action.isPresent()) {
            handleAction(action.get());
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        ensureInit();
        if (searchFocused && search.length() < SEARCH_MAX) {
            String s = event.codepointAsString();
            if (!s.isEmpty() && !s.chars().anyMatch(ch -> ch < 32 || ch == 127)) {
                search.append(s);
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------
    // Actions
    // ------------------------------------------------------------------

    private void handleAction(String action) {
        switch (action) {
            case DefaultKeybinds.TOGGLE_EDITOR, "ui.exit_editor" -> exitEditor();
            case DefaultKeybinds.TOOL_SELECT, DefaultKeybinds.TOOL_FILL,
                 DefaultKeybinds.TOOL_BRUSH, DefaultKeybinds.TOOL_REPLACE,
                 DefaultKeybinds.TOOL_MOVE -> {
                ShellTools.ToolDef tool = ShellTools.byShortcutAction(action);
                if (tool != null) {
                    selectTool(tool.id());
                }
            }
            case DefaultKeybinds.AXIS_LOCK_X -> session.toggleAxisLock("X");
            case DefaultKeybinds.AXIS_LOCK_Y -> session.toggleAxisLock("Y");
            case DefaultKeybinds.AXIS_LOCK_Z -> session.toggleAxisLock("Z");
            case "ui.settings" -> {
                settingsOpen = !settingsOpen;
                openMenu = -1;
            }
            case "ui.cycle_theme" -> cycleTheme();
            case "ui.toggle_hud" -> {
                config = config.with(config.reduceMotion(), config.textScalePct(),
                        config.railExpanded(), config.hintPinned(),
                        !config.hudVisible(), config.theme());
                saveConfig();
            }
            case "ui.reduce_motion" -> {
                config = config.with(!config.reduceMotion(), config.textScalePct(),
                        config.railExpanded(), config.hintPinned(),
                        config.hudVisible(), config.theme());
                saveConfig();
            }
            case "ui.toggle_rail" -> toggleRail();
            case "ui.reset_layout" -> {
                config = ShellStore.resetLayout(config);
                session.applyLayout(config);
                saveConfig();
                setStatus("delta.ui.status.layout_reset");
            }
            case "ui.preset.simple" -> applyPreset(LayoutPresets.Preset.SIMPLE);
            case "ui.preset.build" -> applyPreset(LayoutPresets.Preset.BUILD);
            case "ui.preset.terrain" -> applyPreset(LayoutPresets.Preset.TERRAIN);
            case "ui.preset.minimal" -> applyPreset(LayoutPresets.Preset.MINIMAL);
            case "ui.export_layout" -> exportLayout();
            case "ui.import_layout" -> importLayout();
            case "ui.about" -> setStatus("delta.ui.status.about");
            // Binds whose feature has not landed: feedback, never silence
            // (§32.11 "no hidden gestures"). The wiring lands with UI2/UI4.
            case DefaultKeybinds.UNDO -> setStatus("delta.ui.status.undo_pending");
            case DefaultKeybinds.REDO -> setStatus("delta.ui.status.redo_pending");
            case DefaultKeybinds.COPY -> setStatus("delta.ui.status.copy_pending");
            case DefaultKeybinds.CUT -> setStatus("delta.ui.status.cut_pending");
            case DefaultKeybinds.PASTE -> setStatus("delta.ui.status.paste_pending");
            case DefaultKeybinds.DELETE -> setStatus("delta.ui.status.delete_pending");
            case DefaultKeybinds.DESELECT -> setStatus("delta.ui.status.deselect");
            case DefaultKeybinds.CONFIRM -> setStatus("delta.ui.status.confirm");
            case DefaultKeybinds.PALETTE -> setStatus("delta.ui.status.palette_pending");
            default -> {
                // Rows without an action are not routed.
            }
        }
    }

    private void selectTool(String toolId) {
        session.setActiveToolId(toolId);
        focus.focus("tool:" + toolId);
    }

    private void toggleRail() {
        config = config.with(config.reduceMotion(), config.textScalePct(),
                !config.railExpanded(), config.hintPinned(), config.hudVisible(),
                config.theme());
        saveConfig();
    }

    private void cycleTheme() {
        List<String> bundled = ThemeStore.BUNDLED_THEMES;
        int idx = bundled.indexOf(config.theme());
        String next = bundled.get((idx + 1) % bundled.size());
        theme = resolveTheme(next); // §32.13 validate-on-entry
        dockRenderer = new DockRenderer(theme, font);
        config = config.with(config.reduceMotion(), config.textScalePct(),
                config.railExpanded(), config.hintPinned(), config.hudVisible(),
                next);
        saveConfig();
        setStatus("delta.ui.status.theme_set");
    }

    private void applyPreset(LayoutPresets.Preset preset) {
        session.setPreset(preset.wire());
        session.setDockRoot(LayoutPresets.treeFor(preset));
        session.setFloaters(List.of());
        syncConfig();
        saveConfig();
        setStatus("delta.ui.status.preset_applied");
    }

    private void exportLayout() {
        Optional<String> err = ShellStore.export(exportFile(), config);
        if (err.isPresent()) {
            DeltaMod.LOGGER.warn("Delta shell export failed: {}", err.get());
            setStatus("delta.ui.status.export_failed");
        } else {
            setStatus("delta.ui.status.export_done");
        }
    }

    private void importLayout() {
        ShellStore.Loaded loaded = ShellStore.importFrom(exportFile());
        if (loaded.fellBackToDefault()) {
            setStatus("delta.ui.status.import_failed");
            return;
        }
        config = loaded.config();
        theme = resolveTheme(config.theme());
        dockRenderer = new DockRenderer(theme, font);
        session.applyLayout(config);
        session.hintFade().setPinned(config.hintPinned());
        saveConfig();
        setStatus("delta.ui.status.import_done");
    }

    private boolean handleMenuClick(double x, double y) {
        for (MenuRow row : dropdownRows) {
            if (x >= row.x() && x < row.x() + row.w() && y >= row.y()
                    && y < row.y() + row.h()) {
                MenuModel.Item item = row.item();
                if (item == null || item.isSeparator()) {
                    return true; // consume, stay open
                }
                if (item.enabled() && item.actionId() != null) {
                    handleAction(item.actionId());
                    openMenu = -1;
                }
                return true; // disabled rows stay open (tooltip shows why)
            }
        }
        return false;
    }

    private boolean handleSettingsClick(double x, double y) {
        if (x >= settingsCloseX && x < settingsCloseX + font.width("x")
                && y >= settingsCloseY && y < settingsCloseY + font.lineHeight) {
            settingsOpen = false;
            return true;
        }
        for (SettingsRow row : settingsRows) {
            if (x < row.x() || x >= row.x() + row.w() || y < row.y()
                    || y >= row.y() + row.h()) {
                continue;
            }
            switch (row.rowId()) {
                case "theme" -> cycleTheme();
                case "reduce_motion" -> handleAction("ui.reduce_motion");
                case "hint_pin" -> {
                    config = config.with(config.reduceMotion(),
                            config.textScalePct(), config.railExpanded(),
                            !config.hintPinned(), config.hudVisible(),
                            config.theme());
                    session.hintFade().setPinned(config.hintPinned());
                    saveConfig();
                }
                case "rail" -> toggleRail();
                case "hud" -> handleAction("ui.toggle_hud");
                case "text_scale" -> {
                    if (row.sub() == SUB_MINUS) {
                        scaleText(-25);
                    } else if (row.sub() == SUB_PLUS) {
                        scaleText(25);
                    }
                }
                default -> {
                    // Full-row sub-buttons already handled above.
                }
            }
            return true;
        }
        return false;
    }

    private void scaleText(int delta) {
        // §32.13: 75%..200% bounds.
        int next = clamp(config.textScalePct() + delta, ShellConfig.MIN_TEXT_SCALE,
                ShellConfig.MAX_TEXT_SCALE);
        config = config.with(config.reduceMotion(), next, config.railExpanded(),
                config.hintPinned(), config.hudVisible(), config.theme());
        saveConfig();
    }
}
