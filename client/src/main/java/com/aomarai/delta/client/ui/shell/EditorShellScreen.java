package com.aomarai.delta.client.ui.shell;

import com.aomarai.delta.BlockStateResolver;
import com.aomarai.delta.DeltaClientConfig;
import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.client.edit.Commands;
import com.aomarai.delta.client.edit.CursorPick;
import com.aomarai.delta.client.edit.MoveGizmo;
import com.aomarai.delta.client.edit.OpSender;
import com.aomarai.delta.client.edit.dispatch.ActionResult;
import com.aomarai.delta.client.edit.dispatch.EditDispatch;
import com.aomarai.delta.client.edit.dispatch.EditEvent;
import com.aomarai.delta.client.edit.tool.BrushTool;
import com.aomarai.delta.client.edit.tool.FillTool;
import com.aomarai.delta.client.edit.tool.MoveTool;
import com.aomarai.delta.client.edit.tool.RedoTool;
import com.aomarai.delta.client.edit.tool.ReplaceTool;
import com.aomarai.delta.client.edit.tool.ShapeTool;
import com.aomarai.delta.client.edit.tool.SelectionTool;
import com.aomarai.delta.client.edit.tool.Tool;
import com.aomarai.delta.client.edit.tool.ToolContext;
import com.aomarai.delta.client.edit.tool.ToolRegistry;
import com.aomarai.delta.client.edit.tool.UndoTool;
import com.aomarai.delta.client.preview.FillPreviewOp;
import com.aomarai.delta.client.preview.PreviewOverlay;
import com.aomarai.delta.client.preview.ReplacePreviewOp;
import com.aomarai.delta.client.ui.command.CommandPaletteModel;
import com.aomarai.delta.client.ui.dock.DockNode;
import com.aomarai.delta.client.ui.dock.DockRenderer;
import com.aomarai.delta.client.ui.dev.ShellKeybinds;
import com.aomarai.delta.client.ui.icons.IconAtlas;
import com.aomarai.delta.client.ui.input.KeybindRouter;
import com.aomarai.delta.client.ui.palette.PaletteEntry;
import com.aomarai.delta.client.ui.palette.PaletteIndex;
import com.aomarai.delta.client.ui.palette.PaletteModel;
import com.aomarai.delta.client.ui.panels.PanelContent;
import com.aomarai.delta.client.ui.panels.PanelHost;
import com.aomarai.delta.client.ui.panels.PanelRows;
import com.aomarai.delta.client.ui.profiler.UiProfiler;
import com.aomarai.delta.client.ui.quick.QuickMenuModel;
import com.aomarai.delta.client.ui.tokens.Motion;
import com.aomarai.delta.client.ui.tokens.TokenTheme;
import com.aomarai.delta.client.ui.tokens.ThemeStore;
import com.aomarai.delta.client.ui.tokens.UiScale;
import com.aomarai.delta.client.ui.tool.FeedbackFeed;
import com.aomarai.delta.client.ui.tool.JobBoard;
import com.aomarai.delta.client.ui.tool.MoveSettings;
import com.aomarai.delta.client.ui.tool.ReplaceSettings;
import com.aomarai.delta.client.ui.tool.SelectionState;
import com.aomarai.delta.client.ui.tool.ShapeSettings;
import com.aomarai.delta.client.ui.tool.ToolState;
import com.aomarai.delta.client.ui.widgets.TextFit;
import com.aomarai.delta.core.BlockClass;
import com.aomarai.delta.core.BlockDescriptor;
import com.aomarai.delta.core.BlockPolicy;
import com.aomarai.delta.core.DeltaException;
import com.aomarai.delta.core.FillOperation;
import com.aomarai.delta.core.FillParameters;
import com.aomarai.delta.core.ReplaceOperation;
import com.aomarai.delta.core.ReplaceParameters;
import com.aomarai.delta.core.Selection;
import com.aomarai.delta.network.DeltaFeedback;
import com.aomarai.delta.network.DeltaFeedbackQueue;
import com.aomarai.delta.network.JobPhase;
import com.aomarai.delta.network.S2CEditEstimate;
import java.awt.Desktop;
import java.io.IOException;
import java.lang.reflect.Field;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.client.GameNarrator;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.resources.Identifier;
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
 * <p>UI2 (#151) tool wiring: selection corners pick through the cursor
 * ray (click-click or drag), fill/replace commit through the C2S op
 * path, clipboard/undo through the command channel, and the structured
 * feedback (§32.12) folds into the status line and the toast stack.
 * Panel CONTENT lands with the panel layer.
 *
 * <p>Dev-gated: opened by {@link ShellKeybinds} (Right Shift) only when
 * {@code DELTA_DEV_UI_SHELL=1}, and by the snapshot harness lane.
 */
public final class EditorShellScreen extends Screen implements PanelHost, ToolContext {

    /**
     * §32.3 "leaving editor mode preserves tool and settings state":
     * one session survives close/reopen for the whole client run.
     */
    private static ShellSession SESSION;

    /**
     * The feedback feed (#151, §32.12): static with SESSION — status,
     * toasts and the undo expectation survive mode exit within the run.
     */
    private static FeedbackFeed FEED;

    /**
     * The open shell instance, for the world-pass move gizmo
     * ({@link MoveGizmo}); nulled on close.
     */
    private static EditorShellScreen openShell;

    /** Harness-facing per-frame panel timings (shell capture proof). */
    public final UiProfiler profiler = new UiProfiler();

    // GLFW codes (org.lwjgl.glfw is not on the classpath — the
    // ToolkitKeybinds hardcode convention).
    private static final int KEY_ESCAPE = 256;
    private static final int KEY_TAB = 251;
    private static final int KEY_ENTER = 257;
    private static final int KEY_BACKSPACE = 259;
    private static final int KEY_LEFT = 263;
    private static final int KEY_RIGHT = 262;
    private static final int KEY_UP = 265;
    private static final int KEY_DOWN = 264;

    private static final int RAIL_EXPANDED_W = 120;
    private static final int RAIL_COLLAPSED_W = 32;
    private static final int DOCK_MAX_W = 280;
    private static final int SEARCH_W = 110;
    private static final int SEARCH_MAX = 32;
    private static final int SETTINGS_W = 280;
    private static final int SETTINGS_ROWS = 10;
    private static final long STATUS_TTL_NS = 5_000_000_000L;
    private static final int DRAG_THRESHOLD = 4;

    private ShellConfig config;
    private ShellSession session;
    private Path configFile;
    // Non-final (#162): a captured bind REPLACES the old one by rebuilding
    // the router — KeybindRouter has no unregister.
    private KeybindRouter router = new KeybindRouter();

    /**
     * The priority input-dispatch chain (#221): viewport clicks enter
     * here — bound-action dispatch first (placement stage), then the
     * active tool (tool stage). Other stages register as their issues
     * land.
     */
    private final EditDispatch editDispatch = new EditDispatch(
            event -> {
                Optional<String> bound = router.dispatch(0, event.modifiers());
                if (bound.isPresent()) {
                    handleAction(bound.get());
                    return ActionResult.USED_STOP;
                }
                return ActionResult.NOT_HANDLED;
            },
            event -> handleViewportToolClick(event.x(), event.y(), event));
    private final FocusOrder focus = new FocusOrder();
    private List<MenuModel.Menu> menus;
    private TokenTheme theme;

    /** #168 (§32.13): the base bundle; {@code theme} is it scaled by textScalePct. */
    private TokenTheme baseTheme;
    private IconAtlas.Atlas atlas;
    private DockRenderer dockRenderer;
    // The block palette (#151 §32.7): built once from the registry at
    // init, session-only — persistence is a documented deferral.
    private PaletteModel palette;
    // The dock panel content layer (#151 UI2): real panel bodies plus
    // the input routing; constructed with the theme/font/atlas/session.
    private PanelContent panelContent;
    private boolean initialized;
    private String saveError;

    // UI state
    private int openMenu = -1;
    private boolean settingsOpen;
    /** The settings modal's drawn row window (#164: height-driven now). */
    private int settingsScroll;
    private int settingsVisible = SETTINGS_ROWS;
    private boolean searchFocused;
    private final StringBuilder search = new StringBuilder();
    /**
     * The GuiGraphics of the CURRENT frame (#168): render() sets it once
     * per frame; the text-scale seam helpers draw against it (the same
     * convention as the mx/my fields above).
     */
    private GuiGraphics frameGui;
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

    // Keybind editor (#162 UI3a, §32.3 :4490-4496): a modal over the
    // shell — search, press-to-capture, per-key/reset-all, conflict
    // warnings, import/export. The model is pure; this layer renders,
    // routes clicks/keys and persists through ShellConfig.
    private boolean keybindEditorOpen;
    private KeybindEditorModel kbModel;
    private Map<Integer, String> kbVanilla = Map.of();
    private final StringBuilder kbSearch = new StringBuilder();
    private int kbStop;
    private int kbScroll;
    /**
     * The drawn row-window size (#172): height-driven at draw, so the
     * scroll helpers (keys, wheel) clamp against the SAME window the
     * user sees instead of re-deriving it from the constant.
     */
    private int kbVisible = KB_VISIBLE_ROWS;
    private int kbBoxX;
    private int kbBoxY;
    private int kbBoxW;
    private int kbBoxH;
    private int kbCloseX;
    private int kbCloseY;
    private final List<KbRow> kbRows = new ArrayList<>();
    private final List<KbButton> kbButtons = new ArrayList<>();

    private record KbRow(int x, int y, int w, int h, String actionId) {}

    private record KbButton(int x, int y, int w, int h, int id) {}

    /** The keybind editor's footer button ids (visual left-to-right). */
    private static final int KB_BTN_RESET_KEY = 0;
    private static final int KB_BTN_RESET_ALL = 1;
    private static final int KB_BTN_EXPORT = 2;
    private static final int KB_BTN_IMPORT = 3;
    private static final int KB_BTN_COUNT = 4;
    private static final int KB_EDITOR_W = 460;
    private static final int KB_VISIBLE_ROWS = 8;
    private static final int KB_SEARCH_MAX = 32;

    private static final int CP_PALETTE_W = 460;
    private static final int CP_VISIBLE_ROWS = 7;
    private static final int CP_SEARCH_MAX = 32;

    private static final int QM_W = 220;
    private static final int QM_VISIBLE_ROWS = 12;

    /**
     * The frequent-action subset (§32.19 "All frequent actions
     * reachable by mouse, shortcut and search"): the five tool
     * selects, history, selection cleanup and the axis locks. Every
     * id is a keybind action — labels resolve through {@link
     * #labelOf(String)} and activation routes through {@link
     * #handleAction(String)} like every other entry.
     */
    private static final List<String> QM_ENTRY_ACTIONS = List.of(
            DefaultKeybinds.TOOL_SELECT, DefaultKeybinds.TOOL_FILL,
            DefaultKeybinds.TOOL_BRUSH, DefaultKeybinds.TOOL_REPLACE,
            DefaultKeybinds.TOOL_MOVE, DefaultKeybinds.UNDO,
            DefaultKeybinds.REDO, DefaultKeybinds.DESELECT,
            DefaultKeybinds.DELETE, DefaultKeybinds.AXIS_LOCK_X,
            DefaultKeybinds.AXIS_LOCK_Y, DefaultKeybinds.AXIS_LOCK_Z);

    // Command palette (#163 UI3b, §32.2 :4020-4022, §32.3 :4500): the
    // modal "search anything" surface over the shell. The model is pure
    // (CommandPaletteModel — ranking + selection); this layer resolves
    // labels/descriptions/shortcut displays at index build (L74: the
    // draw path allocates no Components) and routes activation through
    // handleAction.
    private boolean commandPaletteOpen;
    private CommandPaletteModel cpModel;
    private final StringBuilder cpQuery = new StringBuilder();
    private int cpScroll;
    /** The selection the last draw pulled into the window (pan gate). */
    private int cpLastSel = -1;
    /** The drawn row-window size (the wheel pans within it). */
    private int cpVisible = CP_VISIBLE_ROWS;
    private int cpBoxX;
    private int cpBoxY;
    private int cpBoxW;
    private int cpBoxH;
    private int cpCloseX;
    private int cpCloseY;
    private final List<CpRow> cpRows = new ArrayList<>();

    private record CpRow(int x, int y, int w, int h, int index) {}

    /**
     * Menu rows the palette index skips: their activation is already an
     * index entry — exit routes to the toggle-editor keybind action, the
     * op rows to the tool-select keybind actions — so a second entry
     * would duplicate the same route.
     */
    private static final Set<String> CP_MENU_SKIP = Set.of(
            "ui.exit_editor", "ui.op.fill", "ui.op.replace", "ui.op.move");

    // Quick menu (#164 UI3c, §32.3 :4064-4066, :4495, :4498-4499): the
    // hold-to-open quick actions menu with its toggle alternative. The
    // model is pure (QuickMenuModel — the hold/toggle state machine);
    // this layer resolves labels and live shortcut displays at open
    // (L74: the draw path allocates no Components), anchors the menu
    // at the tracked cursor in hold mode / centered in toggle mode,
    // and routes activation through handleAction.
    private boolean quickMenuOpen;
    private QuickMenuModel qmModel;
    private int qmScroll;
    /** The selection the last draw pulled into the window (pan gate). */
    private int qmLastSel = -1;
    /** The drawn row-window size (the wheel pans within it). */
    private int qmVisible = QM_VISIBLE_ROWS;
    private final List<QmRow> qmRows = new ArrayList<>();

    private record QmRow(int x, int y, int w, int h, int index) {}

    // Onboarding (#166 UI5a, §32.9): the skippable first-launch
    // overlay — the pure model (OnboardingModel) owns the steps and
    // the once-per-key hint channel; this layer draws the card + the
    // target highlight and persists transitions through the config.
    // The wrapped body lines are cached per step AND per card width
    // (L74: the draw path allocates only while the overlay is open).
    private OnboardingModel onboarding;
    private final List<String> obLines = new ArrayList<>();
    private String obCacheKey;
    private final List<int[]> obButtons = new ArrayList<>(); // {x,y,w,h,id}

    /**
     * The overlay card width in logical px (§32.9 :4353-4354 "no
     * wall-of-text": the body wraps inside this budget; the strings
     * themselves are audited to one hint-bar line).
     */
    private static final int OB_CARD_W = 240;

    // Help panel (#167 UI5b, §32.9): ONE modal, TWO views — the cheat
    // sheet (every action, label + live bind) or the tip list (curated,
    // wrapped). Rows resolve ONCE at open (L74: the draw path renders
    // pre-resolved strings); the window is height-driven like settings
    // (#172 lesson). Help mode itself (F1) hovers plain-language
    // descriptions from HelpDescriptions' single table.
    private boolean helpModalOpen;
    private String helpTitleKey;
    private List<HelpModel.Row> helpRows = List.of();
    private int helpScroll;
    private int helpVisible;

    /**
     * The help modal width in logical px (#167): cheat-sheet rows
     * (label + bind) and wrapped tip lines fit this budget.
     */
    private static final int HELP_W = 260;

    // ADR-24 flight grant/restore — pure bookkeeping
    // ({@link FlightGrant}): the saved state includes the flying speed
    // the shell adjusts (Shift+wheel), so the exit restores it too —
    // the acceptance regression is unit-tested pure.
    private final FlightGrant flight = new FlightGrant();

    // #202 free camera (ADR-24 revisit): WASD flight in tick(), C+drag
    // orbits a pivot (Shift pans it), C+wheel zooms the FOV, J jumps
    // to the crosshair block. Player-body camera — server-subject,
    // chunk-safe. The pure geometry lives in {@link CameraRig}.
    private boolean cameraHeld;
    private boolean orbitDrag;
    private double orbitLastX;
    private double orbitLastY;
    private double orbitYaw;
    private double orbitPitch;
    private double orbitPivotX;
    private double orbitPivotY;
    private double orbitPivotZ;
    private double orbitDistance;
    private Integer savedFov;
    private boolean wasMoving;

    // Status feedback (§32.6 last-action line, TTL). UI2 (#151): the
    // feed's structured events compose into Components — numbers are
    // locale-formatted at composition, never baked into lang keys.
    private Component statusComponent;
    private long statusUntilNs;

    // Toast stack (§32.12): op rejections surface as message + hint +
    // error code, stacked top-right below the top bar, TTL'd.
    private record ToastView(String message, String hint, String codeName,
            long untilNs) {}

    private static final long TOAST_TTL_NS = 6_000_000_000L;
    private static final int MAX_TOASTS = 4;
    private final List<ToastView> toasts = new ArrayList<>();

    // Selection gesture (#151 §32.6): the first-corner press, resolved
    // on release as a drag (complete the pair) or a click (stay pending).
    private boolean selectDragArmed;
    private double selectDragOriginX;
    private double selectDragOriginY;

    // Live-preview change detection (L74): the corner-to-cursor outline
    // list is only re-set when the pick moves. Sentinel: none pending.
    private long livePreviewX1 = Long.MIN_VALUE;
    private long livePreviewY1;
    private long livePreviewZ1;
    private long livePreviewX2;
    private long livePreviewY2;
    private long livePreviewZ2;

    // Hit rectangles computed during render, consumed by the input handlers.
    private final List<int[]> menuRects = new ArrayList<>();
    private final List<MenuRow> dropdownRows = new ArrayList<>();
    private final List<SettingsRow> settingsRows = new ArrayList<>();
    private final List<ToolRow> toolRows = new ArrayList<>();
    // Panel body rects for routing (#151 UI2): dock panels first, then
    // floater-hosted panels; rebuilt every render frame. Input events
    // between frames read the last draw's snapshot (empty pre-first-draw:
    // the panel layer no-ops safely).
    private final List<DockRenderer.PanelBox> panelRects = new ArrayList<>();
    /** The dock panels' rects (floaters excluded) for header hit-tests. */
    private final List<DockRenderer.PanelBox> dockPanelRects = new ArrayList<>();
    /** Collapsed docked panel ids (#213): header-only until re-expanded. */
    private final Set<String> collapsedPanels = new HashSet<>();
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

    public EditorShellScreen() {
        super(Component.literal("Delta Editor"));
        openShell = this;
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
        if (FEED == null) {
            FEED = new FeedbackFeed(session.toolState().history());
        }
        if (palette == null) {
            palette = buildPalette();
        }
        session.applyLayout(config);
        session.hintFade().setPinned(config.hintPinned());
        atlas = IconAtlas.loadBaked();
        // #168 (§32.13): the active theme is the base bundle at the
        // current text scale — every layout site reflows through it.
        refreshTheme(config.theme());
        menus = MenuModel.standardMenus(MenuModel.ShellFacts.none());
        registerRouter();
        rebuildFocusOrder();
        grantFlight();
        // #166: the first-launch overlay (§32.9) — open once, ever;
        // the safe-practice tip fires on opens when it is eligible.
        onboarding = new OnboardingModel(config.onboarding());
        onboarding.open();
        maybeShowOnboardingTip();
    }

    /**
     * The registry-derived palette (#151 §32.7): every non-TECHNICAL
     * block id, display name from the block's own lang key. Tags are
     * empty — the tag UI belongs to the panel layer. Built once per
     * client run; favorites/recents are session-only (documented).
     */
    private static PaletteModel buildPalette() {
        List<PaletteEntry> entries = new ArrayList<>();
        for (Identifier id : BuiltInRegistries.BLOCK.keySet()) {
            // Explicit namespace:path — the descriptor id convention
            // (BlockStateResolver parses the same shape back).
            String blockId = id.getNamespace() + ":" + id.getPath();
            if (BlockPolicy.defaultClassify(blockId) == BlockClass.TECHNICAL) {
                continue;
            }
            String name = Component.translatable("block." + id.getNamespace()
                    + "." + id.getPath()).getString();
            entries.add(new PaletteEntry(blockId, name, List.of()));
        }
        return new PaletteModel(PaletteIndex.build(entries));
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

    /**
     * #168 (§32.13 text scaling): EVERY theme mutation rides this one
     * path — resolve the base bundle (validate-on-entry), derive the
     * ACTIVE theme at the current {@code textScalePct} so layouts
     * reflow rather than clip ({@link UiScale}), and rebuild the
     * renderers that capture the theme. Also fixes the pre-#168 staleness:
     * a theme cycle left the panel bodies on the old theme's colors.
     */
    private void refreshTheme(String themeName) {
        baseTheme = resolveTheme(themeName); // §32.13 validate-on-entry
        theme = UiScale.theme(baseTheme, config.textScalePct());
        dockRenderer = new DockRenderer(theme, font, uiScale());
        panelContent = new PanelContent(theme, font, uiScale(), atlas, session,
                palette, this, FEED.board());
    }

    // ------------------------------------------------------------------
    // §32.13 text-scale seam (#168 UI5c): every glyph draw and width
    // read goes through here. At 100% these are the raw MC calls —
    // byte-identical draws; off 100% the pose scales the glyphs by the
    // SAME factor UiScale scaled the metrics by, so text and layout
    // reflow together instead of clipping.
    // ------------------------------------------------------------------

    /** The §32.13 UI scale factor (config textScalePct, clamped 75-200). */
    private float uiScale() {
        return UiScale.factor(config.textScalePct());
    }

    private int textLineH() {
        float f = uiScale();
        return f == 1f ? font.lineHeight
                : Math.max(1, Math.round(font.lineHeight * f));
    }

    private int textWidth(String text) {
        float f = uiScale();
        return f == 1f ? font.width(text)
                : Math.max(0, Math.round(font.width(text) * f));
    }

    // gui.pose() is this MC version's 2D matrix stack (Matrix3x2fStack):
    // two-arg translate/scale, pushMatrix/popMatrix.
    private void drawText(String text, float x, float y, int color) {
        float f = uiScale();
        if (f == 1f) {
            frameGui.drawString(font, text, (int) x, (int) y, color);
            return;
        }
        frameGui.pose().pushMatrix();
        frameGui.pose().translate(x, y);
        frameGui.pose().scale(f, f);
        frameGui.drawString(font, text, 0, 0, color);
        frameGui.pose().popMatrix();
    }

    private void drawText(Component text, float x, float y, int color) {
        float f = uiScale();
        if (f == 1f) {
            frameGui.drawString(font, text, (int) x, (int) y, color);
            return;
        }
        frameGui.pose().pushMatrix();
        frameGui.pose().translate(x, y);
        frameGui.pose().scale(f, f);
        frameGui.drawString(font, text, 0, 0, color);
        frameGui.pose().popMatrix();
    }

    private void drawTextBackdrop(Component text, float x, float y, int color,
            int backdrop) {
        float f = uiScale();
        if (f == 1f) {
            frameGui.drawStringWithBackdrop(font, text, (int) x, (int) y,
                    color, backdrop);
            return;
        }
        frameGui.pose().pushMatrix();
        frameGui.pose().translate(x, y);
        frameGui.pose().scale(f, f);
        frameGui.drawStringWithBackdrop(font, text, 0, 0, color, backdrop);
        frameGui.pose().popMatrix();
    }

    /**
     * §32.13 assistive technology (#168): announce through the game's
     * built-in narrator when it is ACTIVE — the capability check the
     * spec asks for ("verify capabilities"). The narrator option
     * defaults OFF and the Linux backend needs flite (absent on the
     * capture lanes); inactive = a silent no-op, never a crash.
     * Known limits: docs/ui-accessibility.md.
     */
    private void narrate(Component message) {
        GameNarrator narrator = Minecraft.getInstance().getNarrator();
        if (narrator != null && narrator.isActive()) {
            narrator.saySystemQueued(message);
        }
    }

    /**
     * #168 (§32.13 hit-target audit): the close-glyph hit rect — at
     * least controlMin square, grown around the drawn glyph so the
     * visual stays identical while the hit target meets the floor.
     */
    private boolean inHitRect(double px, double py, int rx, int ry, int rw,
            int rh) {
        int hit = theme.spacing().controlMin();
        int gx = rx - Math.max(0, hit - rw) / 2;
        int gy = ry - Math.max(0, hit - rh) / 2;
        return px >= gx && px < gx + Math.max(rw, hit)
                && py >= gy && py < gy + Math.max(rh, hit);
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
                        layRailW() - 2 * theme.spacing().pad4(), railRowH()));
                y += railRowH() + 2;
            }
            y += theme.spacing().pad8();
        }
        return rows;
    }

    private int layRailW() {
        return config.railExpanded() ? RAIL_EXPANDED_W : RAIL_COLLAPSED_W;
    }

    /**
     * #168 (§32.13 hit-target audit): the rail row height WAS 22 — under
     * the 24-logical-px floor. Rows ride the rowHeight token now (24,
     * scales with textScalePct like every other row).
     */
    private int railRowH() {
        return theme.spacing().rowHeight();
    }

    // ------------------------------------------------------------------
    // ADR-24 flight
    // ------------------------------------------------------------------

    private void grantFlight() {
        Minecraft mc = Minecraft.getInstance();
        if (flight.granted() || mc.player == null) {
            return;
        }
        Abilities ab = mc.player.getAbilities();
        flight.grant(ab.mayfly, ab.flying, ab.getFlyingSpeed());
        // ADR-24: the editor camera is the player's body; creative-style
        // flight keeps the player mobile while movement stays
        // server-subject. One grant covers the whole shell session.
        ab.mayfly = true;
        ab.flying = true;
        mc.player.onUpdateAbilities();
    }

    private void restoreFlight() {
        if (!flight.restore()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }
        Abilities ab = mc.player.getAbilities();
        ab.mayfly = flight.mayfly();
        ab.flying = flight.flying();
        ab.setFlyingSpeed(flight.flySpeed());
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
        setStatusComponent(Component.translatable(key));
    }

    /** Status with composed content (#151): feed events compose with
     * locale-formatted numbers and nested verb labels. */
    private void setStatusComponent(Component component) {
        statusComponent = component;
        statusUntilNs = System.nanoTime() + STATUS_TTL_NS;
    }

    /**
     * Leaves the editor: mode → normal play, config saved, flight
     * restored (speed included — ADR-24), screen closed.
     */
    private void exitEditor() {
        session.setMode(EditorMode.NORMAL);
        syncConfig();
        saveConfig();
        restoreFlight();
        restoreCamera();
        Minecraft.getInstance().setScreen(null);
    }

    /** #202: put the pre-zoom FOV back (saved on the first zoom). */
    private void restoreCamera() {
        if (savedFov != null) {
            Minecraft.getInstance().options.fov().set(savedFov);
            savedFov = null;
        }
    }

    @Override
    public void onClose() {
        if (initialized) {
            syncConfig();
            saveConfig();
            restoreFlight();
            restoreCamera();
        }
        if (openShell == this) {
            openShell = null;
        }
        super.onClose();
    }

    /**
     * #202: WASD flight. The shell consumes keys, so vanilla movement
     * never runs while it is open — drive the player body from the
     * vanilla key mappings (remap-friendly) instead: W/S fly along
     * the look vector, A/D strafe, Space/Shift vertical, at the
     * granted flight speed. Server-subject (ADR-24).
     */
    @Override
    public void tick() {
        super.tick();
        if (!initialized) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || !flight.granted()) {
            return;
        }
        boolean fwd = mc.options.keyUp.isDown();
        boolean back = mc.options.keyDown.isDown();
        boolean left = mc.options.keyLeft.isDown();
        boolean right = mc.options.keyRight.isDown();
        boolean up = mc.options.keyJump.isDown();
        boolean down = mc.options.keyShift.isDown();
        if (fwd || back || left || right || up || down) {
            double[] v = CameraRig.movementVelocity(mc.player.getYRot(),
                    mc.player.getXRot(), fwd, back, left, right, up, down,
                    mc.player.getAbilities().getFlyingSpeed());
            mc.player.setDeltaMovement(v[0], v[1], v[2]);
            wasMoving = true;
        } else if (wasMoving) {
            // Hands off: stop the body (it flies, so it would not
            // fall — zeroing is the stop signal).
            mc.player.setDeltaMovement(0.0, 0.0, 0.0);
            wasMoving = false;
        }
    }

    // ------------------------------------------------------------------
    // Render
    // ------------------------------------------------------------------

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        ensureInit();
        frameGui = gui; // #168: the seam helpers draw against this frame
        mx = mouseX;
        my = mouseY;
        drainFeedback();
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
        if (keybindEditorOpen) {
            drawKeybindEditor(gui, w, h);
        }
        if (helpModalOpen) {
            drawHelpModal(gui, w, h);
        }
        drawStatus(gui);
        drawChip(gui);
        drawToasts(gui);
        drawConfirmDialog(gui, w, h);
        if (commandPaletteOpen) {
            drawCommandPalette(gui, w, h); // topmost: last modal opened
        }
        if (quickMenuOpen) {
            // Topmost: the hold menu floats over everything (#164).
            drawQuickMenu(gui, w, h);
        }
        drawSelectionReadout(gui, mouseX, mouseY);
        if (onboarding != null && onboarding.isOpen()) {
            // Topmost: the first-launch overlay floats over everything
            // (§32.9) — the shell underneath stays visible BECAUSE the
            // highlight is the point.
            drawOnboarding(gui, w, h);
        }
        drawHelpTooltip(gui, w, h);
        profiler.endPanel();
        profiler.endFrame(frameStart);
        drawImguiProofWindow();
    }

    // M11 spike (#228): proof window over the live world, gated
    // behind -Ddelta.imguiSpike=1. Default shell is untouched.
    private final com.aomarai.delta.client.ui.imgui.ImguiBackend imguiBackend =
            new com.aomarai.delta.client.ui.imgui.ImguiBackend();
    private final com.aomarai.delta.client.ui.imgui.ImguiRenderer imguiRenderer =
            new com.aomarai.delta.client.ui.imgui.ImguiRenderer();
    private final com.aomarai.delta.client.ui.imgui.ImguiProofWindow imguiProof =
            new com.aomarai.delta.client.ui.imgui.ImguiProofWindow();

    private final com.aomarai.delta.client.ui.overlay.EditorOverlay overlay =
            new com.aomarai.delta.client.ui.overlay.EditorOverlay();

    private void drawImguiProofWindow() {
        boolean overlayEnabled = Boolean.getBoolean("delta.overlay");
        if (!overlayEnabled
                && !com.aomarai.delta.client.ui.imgui.ImguiProofWindow.enabled()) {
            return;
        }
        if (!imguiBackend.initialized()) {
            imguiBackend.init(Minecraft.getInstance().getWindow().handle());
            imgui.type.ImInt fontWidth = new imgui.type.ImInt();
            imgui.type.ImInt fontHeight = new imgui.type.ImInt();
            imguiRenderer.uploadFontAtlas(
                    imguiBackend.fontAtlas().getTexDataAsRGBA32(fontWidth, fontHeight),
                    fontWidth.get(), fontHeight.get());
        }
        imguiBackend.newFrame();
        if (overlayEnabled) {
            // Activation gate (#229): spectator + enabled + the
            // player is the camera. editor.use is the shell-open
            // signal client-side; the server enforces authoritatively.
            net.minecraft.client.Minecraft minecraft = Minecraft.getInstance();
            boolean spectator = minecraft.player != null
                    && minecraft.gameMode.getPlayerMode() == net.minecraft.world.level.GameType.SPECTATOR;
            boolean playerIsCamera = minecraft.getCameraEntity() == minecraft.player;
            if (com.aomarai.delta.client.ui.overlay.EditorOverlay
                    .shouldActivate(spectator, true, playerIsCamera, true)) {
                overlay.activate();
                overlay.draw(imguiBackend);
                if (overlay.windows().isOpen(
                        com.aomarai.delta.client.ui.overlay.WindowType.TOOLS)) {
                    com.aomarai.delta.client.ui.panels.ToolPanels.draw(session.toolState());
                }
            } else {
                overlay.deactivate();
            }
        } else {
            imguiProof.draw(imguiBackend);
        }
        imguiRenderer.draw(imguiBackend.render());
    }

    private void drawTopBar(GuiGraphics gui, int w) {
        TokenTheme.Colors c = theme.colors();
        TokenTheme.Spacing s = theme.spacing();
        gui.fill(0, 0, w, layTopH, c.surface2());
        menuRects.clear();
        int x = s.pad8();
        for (int i = 0; i < menus.size(); i++) {
            String label = Component.translatable(menus.get(i).labelKey()).getString();
            int lw = textWidth(label);
            drawText(label, x, (layTopH - textLineH()) / 2,
                    openMenu == i ? c.accent() : c.textPrimary());
            menuRects.add(new int[] {x - s.pad4(), lw + s.pad8()});
            x += lw + s.pad8();
        }
        // Mode indicator (§32.3): centered between the menus and the search.
        String modeText = modeIndicatorText();
        int right = w - SEARCH_W - s.pad16();
        int tw = textWidth(modeText);
        int tx = Math.max(x, (x + right) / 2 - tw / 2);
        if (tx + tw <= right) {
            drawText(modeText, tx, (layTopH - textLineH()) / 2,
                    c.textSecondary());
        }
        // Search field (§32.15 text priority lives in charTyped).
        searchX = w - SEARCH_W - s.pad8();
        // #168 (§32.13 hit-target audit): the field WAS 16 logical px
        // tall (layTopH - 8) — under the 24 floor. It fills the bar
        // now (rowHeight token, scales with textScalePct).
        searchY = 0;
        searchH = layTopH;
        gui.fill(searchX, searchY, searchX + SEARCH_W, searchY + searchH, c.surface1());
        boolean searchHot = searchFocused || "search".equals(focus.current().orElse(null));
        gui.renderOutline(searchX, searchY, SEARCH_W, searchH,
                searchHot ? c.focus() : c.border());
        if (search.length() == 0 && !searchFocused) {
            // #200: placeholder is body text — textSecondary (≥4.5:1),
            // not textDisabled (3:1 component target, reads as black).
            drawText(
                    Component.translatable("delta.ui.search.placeholder").getString(),
                    searchX + s.pad4(), searchY + (searchH - textLineH()) / 2,
                    c.textSecondary());
        } else {
            drawText(search.toString(), searchX + s.pad4(),
                    searchY + (searchH - textLineH()) / 2, c.textPrimary());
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
            int iy = row.y() + (railRowH() - 16) / 2;
            if (icon != null) {
                DockRenderer.drawAtlasRect(gui, atlas, ix, iy, icon);
            } else {
                // A missing icon must be a VISIBLE defect (§32.5), never silence.
                gui.fill(ix, iy, ix + 16, iy + 16, c.remove());
            }
            if (railW >= RAIL_EXPANDED_W) {
                drawText(
                        Component.translatable(row.tool().labelKey()).getString(),
                        ix + 16 + s.pad4(),
                        row.y() + (railRowH() - textLineH()) / 2,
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
            y += count * (railRowH() + 2);
            gui.fill(s.pad4(), y + 2, railW - s.pad4(), y + 3, c.border());
            y += s.pad8();
        }
        // Rail collapse toggle (bottom of the rail).
        railToggleX = s.pad4();
        railToggleY = layBodyBottom - railRowH() - s.pad4();
        railToggleW = railW - 2 * s.pad4();
        railToggleH = railRowH();
        boolean toggleHot = "rail_toggle".equals(focus.current().orElse(null));
        gui.fill(railToggleX, railToggleY, railToggleX + railToggleW,
                railToggleY + railToggleH, c.surface2());
        gui.renderOutline(railToggleX, railToggleY, railToggleW, railToggleH,
                toggleHot ? c.focus() : c.border());
        String mark = config.railExpanded() ? "\u00bb" : "\u00ab";
        drawText(mark,
                railToggleX + (railToggleW - textWidth(mark)) / 2,
                railToggleY + (railToggleH - textLineH()) / 2,
                c.textPrimary());
        // Hover tooltip (§32.4): name, shortcut, one-line description.
        if (hovered != null) {
            StringBuilder tip = new StringBuilder(
                    Component.translatable(hovered.descriptionKey()).getString());
            if (hovered.shortcutAction() != null) {
                tip.append(" (").append(shortcutDisplay(hovered.shortcutAction()))
                        .append(')');
            }
            int ty = Math.max(layTopH + 2, (int) my - textLineH());
            drawTextBackdrop(Component.literal(tip.toString()),
                    railW + s.pad4(), ty, c.textPrimary(), c.surface0());
        }
    }

    private void drawDockArea(GuiGraphics gui) {
        panelRects.clear();
        DockNode root = session.dockRoot();
        if (root == null) {
            // §32.4: an empty dock is legitimate (everything detached) —
            // say so instead of drawing nothing.
            String empty = Component.translatable("delta.ui.dock.empty").getString();
            drawTextBackdrop(Component.literal(empty),
                    layDockX + theme.spacing().pad8(), layTopH + theme.spacing().pad8(),
                    theme.colors().textSecondary(), theme.colors().surface0());
            return;
        }
        dockPanelRects.clear();
        dockPanelRects.addAll(dockRenderer.panelBoxes(root, layDockX, layTopH,
                layDockW, layBodyBottom - layTopH, collapsedPanels));
        panelRects.addAll(dockPanelRects);
        dockRenderer.drawDock(gui, root, layDockX, layTopH, layDockW,
                layBodyBottom - layTopH, panelContent, collapsedPanels);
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

    // ------------------------------------------------------------------
    // Flight speed (Shift+wheel)
    // ------------------------------------------------------------------

    /**
     * Flight-speed bounds + step for the Shift+wheel adjustment
     * ("scroll adjusts when a modifier is held"). Origin of
     * the numbers (AGENTS: "limits and budgets come from configuration
     * or named constants with comments explaining their origin"):
     * vanilla creative flight runs ≈0.05–1.0, the max leaves headroom
     * for fast traversal, and the 0.05 step is one wheel click — ~40
     * clicks span the range. v1 persists nothing (session-scoped); a
     * slider widget is polish over the same value.
     */
    private static final float FLY_SPEED_MIN = 0.05f;
    private static final float FLY_SPEED_MAX = 2.0f;
    private static final float FLY_SPEED_STEP = 0.05f;

    /** Shift+wheel adjusts the granted flight speed. */
    private void adjustFlySpeed(float delta) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }
        Abilities ab = mc.player.getAbilities();
        float next = Math.max(FLY_SPEED_MIN,
                Math.min(FLY_SPEED_MAX, ab.getFlyingSpeed() + delta));
        ab.setFlyingSpeed(next);
        mc.player.onUpdateAbilities();
    }

    // ------------------------------------------------------------------
    // #202 free camera
    // ------------------------------------------------------------------

    /**
     * The orbit pivot: the selection's bounding-box centre when a
     * selection is committed, else the block under the cursor, else
     * the player. Returns {@code {x, y, z}}.
     */
    private double[] cameraPivot(Minecraft mc, double x, double y) {
        List<Selection> boxes = session.toolState().selection().all();
        if (!boxes.isEmpty()) {
            long minX = Long.MAX_VALUE;
            long minY = Long.MAX_VALUE;
            long minZ = Long.MAX_VALUE;
            long maxX = Long.MIN_VALUE;
            long maxY = Long.MIN_VALUE;
            long maxZ = Long.MIN_VALUE;
            for (Selection box : boxes) {
                minX = Math.min(minX, box.minX());
                minY = Math.min(minY, box.minY());
                minZ = Math.min(minZ, box.minZ());
                maxX = Math.max(maxX, box.maxX());
                maxY = Math.max(maxY, box.maxY());
                maxZ = Math.max(maxZ, box.maxZ());
            }
            return new double[] {(minX + maxX + 1) / 2.0,
                    (minY + maxY + 1) / 2.0, (minZ + maxZ + 1) / 2.0};
        }
        Optional<BlockPos> hit = CursorPick.pickAtMouse(mc, x, y, width, height);
        if (hit.isPresent()) {
            return new double[] {hit.get().getX() + 0.5,
                    hit.get().getY() + 0.5, hit.get().getZ() + 0.5};
        }
        return new double[] {mc.player.getX(), mc.player.getY(), mc.player.getZ()};
    }

    /** Begin an orbit drag (C+LMB): capture the pivot and the orbit. */
    private void startOrbitDrag(double x, double y) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }
        double[] pivot = cameraPivot(mc, x, y);
        orbitPivotX = pivot[0];
        orbitPivotY = pivot[1];
        orbitPivotZ = pivot[2];
        orbitYaw = mc.player.getYRot();
        orbitPitch = CameraRig.clampPitch(mc.player.getXRot());
        double dx = mc.player.getX() - orbitPivotX;
        double dy = mc.player.getY() - orbitPivotY;
        double dz = mc.player.getZ() - orbitPivotZ;
        orbitDistance = CameraRig.clampDistance(Math.sqrt(dx * dx + dy * dy + dz * dz));
        orbitLastX = x;
        orbitLastY = y;
        orbitDrag = true;
    }

    /**
     * Advance an orbit drag: plain drag rotates around the pivot;
     * Shift+drag pans the pivot in the ground plane. The player body
     * is placed on the orbit and aimed at the pivot each step.
     */
    private void updateOrbitDrag(double x, double y) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }
        double dx = x - orbitLastX;
        double dy = y - orbitLastY;
        orbitLastX = x;
        orbitLastY = y;
        if (mc.options.keyShift.isDown()) {
            double[] p = CameraRig.panPivot(orbitPivotX, orbitPivotY,
                    orbitPivotZ, orbitYaw, dx, dy);
            orbitPivotX = p[0];
            orbitPivotY = p[1];
            orbitPivotZ = p[2];
        } else {
            orbitYaw -= dx * 0.25;
            orbitPitch = CameraRig.clampPitch(orbitPitch - dy * 0.25);
        }
        double[] pos = CameraRig.orbitPosition(orbitPivotX, orbitPivotY,
                orbitPivotZ, orbitYaw, orbitPitch, orbitDistance);
        mc.player.setPos(pos[0], pos[1], pos[2]);
        double[] look = CameraRig.lookAt(pos[0], pos[1], pos[2],
                orbitPivotX, orbitPivotY, orbitPivotZ);
        mc.player.setYRot((float) look[0]);
        mc.player.setXRot((float) look[1]);
    }

    /** J: teleport the body onto the crosshair block's top. */
    private void jumpToBlock() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || !flight.granted()) {
            return;
        }
        Optional<BlockPos> hit = CursorPick.pickAtMouse(mc,
                width / 2.0, height / 2.0, width, height);
        hit.ifPresent(pos -> mc.player.setPos(
                pos.getX() + 0.5, pos.getY() + 1.01, pos.getZ() + 0.5));
    }

    /** C+wheel: zoom the FOV (pre-zoom value saved for restore). */
    private void zoomFov(int delta) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }
        if (savedFov == null) {
            savedFov = mc.options.fov().get();
        }
        mc.options.fov().set(CameraRig.clampFov(mc.options.fov().get() + delta));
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
        int ty = y + (layTopH - textLineH()) / 2;
        int x = s.pad8();
        int budget = w - s.pad8() * 2 - pinSize - s.pad8();
        List<HintBar.Hint> hints = HintBar.hintsFor(session.activeToolId(),
                session.shiftHeld(), session.ctrlHeld(), session.axisLock(), null);
        for (HintBar.Hint hint : hints) {
            String text = Component.translatable(hint.textKey()).getString();
            int labelW = hint.keyLabel() == null ? 0 : textWidth(hint.keyLabel());
            int textW = textWidth(text);
            int sep = s.pad8();
            if (x + labelW + (labelW == 0 ? 0 : s.pad4()) + textW + sep > budget
                    && x > s.pad8()) {
                break; // truncate: the tool hint is the one that must stay
            }
            if (hint.keyLabel() != null) {
                gui.fill(x, y + 4, x + labelW + s.pad4(), y + layTopH - 4, keyBg);
                drawText(hint.keyLabel(), x + s.pad4() / 2, ty, keyText);
                x += labelW + s.pad4() + s.pad4();
            }
            drawText(text, x, ty, textColor);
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
            drawText(floaterTitle(f.content()), f.x() + s.pad4(),
                    f.y() + (titleH - textLineH()) / 2, c.textPrimary());
            String mark = f.collapsed() ? "+" : "-";
            drawText(mark,
                    f.x() + f.w() - textWidth(mark) - s.pad4(),
                    f.y() + (titleH - textLineH()) / 2, c.textSecondary());
            if (!f.collapsed()) {
                int bodyY = f.y() + titleH;
                int bodyH = drawH - titleH;
                if (bodyH > 0) {
                    // Floaters host the same dock trees — one draw path.
                    dockRenderer.drawDock(gui, f.content(), f.x(), bodyY, f.w(),
                            bodyH, panelContent);
                    panelRects.addAll(dockRenderer.panelBoxes(f.content(),
                            f.x(), bodyY, f.w(), bodyH));
                }
            }
            gui.renderOutline(f.x(), f.y(), f.w(), drawH, c.border());
            if (dragFloatIndex == i) {
                gui.renderOutline(f.x() - 1, f.y() - 1, f.w() + 2, drawH + 2,
                        c.accent());
            }
        }
    }

    private String floaterTitle(DockNode content) {
        if (content instanceof DockNode.Panel p) {
            // The translated panel title when the content layer knows
            // the panel (§32.14); the raw id only for unknown panels.
            String title = panelContent == null ? null
                    : panelContent.panelTitle(p.id());
            return title != null ? title : "panel:" + p.id();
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
                wMax = Math.max(wMax, textWidth(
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
                // Section title row — body text: textSecondary (#200).
                drawText(sectionTitleAt(menu, row.y() - layTopH),
                        row.x() + s.pad8(), row.y() + (rowH - textLineH()) / 2,
                        c.textSecondary());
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
            drawText(Component.translatable(item.labelKey()).getString(),
                    row.x() + s.pad8(), row.y() + (rowH - textLineH()) / 2, color);
            String shortcut = shortcutDisplay(item.shortcut());
            int sw = textWidth(shortcut);
            drawText(shortcut, row.x() + row.w() - s.pad8() - sw,
                    row.y() + (rowH - textLineH()) / 2,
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
            drawTextBackdrop(Component.literal(reason),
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
                + textWidth(Component.translatable(item.labelKey()).getString());
        if (!item.isSeparator()) {
            String shortcut = shortcutDisplay(item.shortcut());
            w += theme.spacing().pad16() + textWidth(shortcut);
        }
        return w;
    }

    private void drawSettings(GuiGraphics gui, int w, int h) {
        settingsRows.clear();
        TokenTheme.Colors c = theme.colors();
        TokenTheme.Spacing s = theme.spacing();
        int rowH = s.rowHeight();
        int lineH = textLineH();
        int sw = Math.min(SETTINGS_W, w - 2 * s.pad16());
        // HEIGHT-DRIVEN window (#172 lesson, #164): the quick-menu-mode
        // row pushed the modal past the fixed height — rows now fit
        // what is left and the wheel pans, like the palette and the
        // keybind editor.
        int chrome = s.pad8() + lineH + s.pad4() + s.pad8();
        int heightFit = clamp((h - layTopH - 2 * s.pad8() - chrome) / rowH, 1,
                SETTINGS_ROWS);
        int visible = Math.min(heightFit, SETTINGS_ROWS);
        int sh = chrome + visible * rowH; // fits by construction
        int sx = (w - sw) / 2;
        int sy = Math.max(layTopH + s.pad4(), (h - sh) / 2);
        settingsVisible = visible;
        settingsScroll = clamp(settingsScroll, 0,
                Math.max(0, SETTINGS_ROWS - visible));
        gui.fill(sx, sy, sx + sw, sy + sh, c.surface2());
        gui.renderOutline(sx, sy, sw, sh, c.border());
        drawText(
                Component.translatable("delta.ui.settings.title").getString(),
                sx + s.pad8(), sy + s.pad8(), c.textPrimary());
        settingsCloseX = sx + sw - s.pad8() - textWidth("x");
        settingsCloseY = sy + s.pad8();
        drawText("x", settingsCloseX, settingsCloseY, c.textSecondary());
        int y = sy + s.pad8() + lineH + s.pad4();
        // §32.3 "a keybind editor (Help and Settings)": the keybinds
        // row opens the editor modal (§32.3 :4490) — the Help menu row
        // does too. The quick-menu row carries the invocation mode
        // (#164, §32.3 :4495/:4498-4499): clicking it cycles
        // hold ↔ toggle and persists through ShellConfig.
        List<SettingsDef> defs = List.of(
                new SettingsDef("theme",
                        Component.translatable("delta.ui.settings.theme").getString(),
                        theme.name(), SUB_NONE, SUB_NONE),
                new SettingsDef("reduce_motion",
                        Component.translatable("delta.ui.settings.reduce_motion")
                                .getString(),
                        onOff(config.reduceMotion()), SUB_NONE, SUB_NONE),
                new SettingsDef("text_scale",
                        Component.translatable("delta.ui.settings.text_scale")
                                .getString(),
                        config.textScalePct() + "%", SUB_MINUS, SUB_PLUS),
                new SettingsDef("hint_pin",
                        Component.translatable("delta.ui.settings.hint_pin")
                                .getString(),
                        onOff(config.hintPinned()), SUB_NONE, SUB_NONE),
                new SettingsDef("rail",
                        Component.translatable("delta.ui.settings.rail").getString(),
                        onOff(config.railExpanded()), SUB_NONE, SUB_NONE),
                new SettingsDef("hud",
                        Component.translatable("delta.ui.settings.hud").getString(),
                        onOff(config.hudVisible()), SUB_NONE, SUB_NONE),
                new SettingsDef("mouse_swap",
                        Component.translatable("delta.ui.settings.mouse_swap")
                                .getString(),
                        onOff(config.mouseSwapButtons()), SUB_NONE, SUB_NONE),
                new SettingsDef("quick_menu_mode",
                        Component.translatable("delta.ui.settings.quick_menu_mode")
                                .getString(),
                        quickMenuModeName(), SUB_NONE, SUB_NONE),
                new SettingsDef("editor_auto",
                        Component.translatable("delta.ui.settings.editor_auto")
                                .getString(),
                        onOff(config.editorAutoCreative()), SUB_NONE, SUB_NONE),
                new SettingsDef("keybinds",
                        Component.translatable("delta.ui.settings.keybinds")
                                .getString(),
                        "", SUB_NONE, SUB_NONE));
        for (int i = settingsScroll; i < defs.size() && i < settingsScroll + visible;
                i++) {
            SettingsDef d = defs.get(i);
            addSettingsRow(gui, c, s, sx, y + (i - settingsScroll) * rowH, sw, rowH,
                    d.id(), d.label(), d.value(), d.subMinus(), d.subPlus());
        }
    }

    /** One settings row's display data (drawSettings builds these per frame). */
    private record SettingsDef(String id, String label, String value,
            int subMinus, int subPlus) {}

    /** The invocation mode's display name (#164). */
    private String quickMenuModeName() {
        return Component.translatable(
                ShellConfig.QM_MODE_TOGGLE.equals(config.quickMenuMode())
                        ? "delta.ui.quickmenu.mode.toggle"
                        : "delta.ui.quickmenu.mode.hold").getString();
    }

    private static String onOff(boolean value) {
        return value ? "on" : "off";
    }

    private void addSettingsRow(GuiGraphics gui, TokenTheme.Colors c,
            TokenTheme.Spacing s, int sx, int y, int sw, int rowH, String rowId,
            String label, String value, int subMinus, int subPlus) {
        drawText(label, sx + s.pad8(), y + (rowH - textLineH()) / 2,
                c.textSecondary());
        int vw = textWidth(value);
        if (subMinus == SUB_MINUS) {
            // Scale row: − value + buttons at the edges. #168
            // (§32.13 hit-target audit): the buttons WERE 20 px wide —
            // under the floor; they ride controlMin now (scales too).
            int btnW = s.controlMin();
            drawText("-", sx + sw - s.pad8() - 2 * btnW - vw,
                    y + (rowH - textLineH()) / 2, c.accent());
            drawText("+", sx + sw - s.pad8() - btnW,
                    y + (rowH - textLineH()) / 2, c.accent());
            drawText(value, sx + sw - s.pad8() - btnW - vw
                    - btnW / 2, y + (rowH - textLineH()) / 2,
                    c.textPrimary());
            settingsRows.add(new SettingsRow(sx + sw - s.pad8() - 2 * btnW,
                    y, btnW, rowH, rowId, SUB_MINUS));
            settingsRows.add(new SettingsRow(sx + sw - s.pad8() - btnW,
                    y, btnW, rowH, rowId, SUB_PLUS));
        } else {
            drawText(value, sx + sw - s.pad8() - vw,
                    y + (rowH - textLineH()) / 2, c.textPrimary());
        }
        // The full row never carries a sub-button: value-area clicks must
        // NOT trigger the scale buttons (§32.13 hit-target honesty).
        settingsRows.add(new SettingsRow(sx, y, sw, rowH, rowId, SUB_NONE));
    }

    // ------------------------------------------------------------------
    // Keybind editor (#162 UI3a, §32.3 :4490-4496)
    // ------------------------------------------------------------------

    private void openKeybindEditor() {
        panelContent.dismissPopups(); // the modal owns the screen (#152 precedent)
        kbVanilla = harvestVanillaByCode();
        kbModel = new KeybindEditorModel(config.keybindOverrides(), kbVanilla);
        kbSearch.setLength(0);
        kbStop = 0;
        kbScroll = 0;
        openMenu = -1;
        commandPaletteOpen = false; // one modal at a time (#163)
        keybindEditorOpen = true;
    }

    /**
     * §32.3 :4492 "conflict warnings ... where detectable": the vanilla
     * KeyMapping fields are harvested once at open — the same
     * conservative code-level scan {@code ShellKeybinds} logs at
     * registration. A scan failure degrades to delta-internal warnings
     * only; it never throws.
     */
    private static Map<Integer, String> harvestVanillaByCode() {
        Map<Integer, String> vanillaByCode = new LinkedHashMap<>();
        try {
            Minecraft mc = Minecraft.getInstance();
            for (Field f : Options.class.getFields()) {
                if (KeyMapping.class.isAssignableFrom(f.getType())) {
                    KeyMapping km = (KeyMapping) f.get(mc.options);
                    int code = km.getKey().getValue();
                    if (code >= 0) {
                        vanillaByCode.putIfAbsent(code, "options." + f.getName());
                    }
                }
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            DeltaMod.LOGGER.warn("Delta keybind editor: vanilla scan skipped: {}",
                    e.toString());
        }
        return vanillaByCode;
    }

    private void drawKeybindEditor(GuiGraphics gui, int w, int h) {
        kbRows.clear();
        kbButtons.clear();
        KeybindEditorModel model = kbModel;
        if (model == null) {
            keybindEditorOpen = false;
            return;
        }
        TokenTheme.Colors c = theme.colors();
        TokenTheme.Spacing s = theme.spacing();
        int rowH = s.rowHeight();
        int lineH = textLineH();
        int btnH = Math.max(lineH + 8, s.controlMin());
        List<KeybindEditorModel.Entry> rows = model.filtered();
        int sw = Math.min(KB_EDITOR_W, w - 2 * s.pad16());
        // The row window is HEIGHT-DRIVEN (#172): a fixed 8-row box
        // wants 262 logical px, short windows clamp it, and the
        // footer — positioned from the clamped height — then covers
        // the last rows. Fit the rows to the available height
        // instead (L78 — measure, don't guess); the box then fits by
        // construction and KB_VISIBLE_ROWS is only the ceiling.
        int chrome = s.pad8() + lineH + s.pad4() // title
                + lineH + s.pad4() // search / capture prompt
                + s.pad4() // list gap
                + btnH + s.pad8(); // footer
        int heightFit = clamp((h - layTopH - 2 * s.pad8() - chrome) / rowH, 1,
                KB_VISIBLE_ROWS);
        int visible = Math.min(heightFit, Math.max(rows.size(), 1));
        int sh = chrome + visible * rowH;
        kbVisible = visible;
        int sx = (w - sw) / 2;
        int sy = Math.max(layTopH + s.pad4(), (h - sh) / 2);
        kbBoxX = sx;
        kbBoxY = sy;
        kbBoxW = sw;
        kbBoxH = sh;
        gui.fill(sx, sy, sx + sw, sy + sh, c.surface2());
        gui.renderOutline(sx, sy, sw, sh, c.border());
        drawText(
                Component.translatable("delta.ui.keybinds.title").getString(),
                sx + s.pad8(), sy + s.pad8(), c.textPrimary());
        kbCloseX = sx + sw - s.pad8() - textWidth("x");
        kbCloseY = sy + s.pad8();
        drawText("x", kbCloseX, kbCloseY, c.textSecondary());
        int y = sy + s.pad8() + lineH + s.pad4();
        String capturing = model.capturing();
        if (capturing != null) {
            drawText(Component.translatable(
                    "delta.ui.keybinds.capture_prompt", labelOf(capturing)).getString(),
                    sx + s.pad8(), y, c.accent());
        } else {
            drawText(Component
                            .translatable("delta.ui.keybinds.search").getString()
                    + ": " + kbSearch + (kbStop == 0 ? "|" : ""),
                    sx + s.pad8(), y,
                    kbStop == 0 ? c.textPrimary() : c.textSecondary());
            drawKbInfoSlot(gui, c, s, sx, sw, y, rows);
        }
        y += lineH + s.pad4();
        // Keep the focused stop visible before drawing the window.
        scrollKbStopIntoView(rows.size());
        for (int i = kbScroll; i < rows.size() && i < kbScroll + visible; i++) {
            KeybindEditorModel.Entry e = rows.get(i);
            int ry = y + (i - kbScroll) * rowH;
            boolean focused = kbStop == 1 + i;
            if (focused) {
                gui.fill(sx + 2, ry, sx + sw - 2, ry + rowH, c.surface1());
            }
            String label = Component.translatable(e.labelKey()).getString();
            drawText(label, sx + s.pad8(), ry + (rowH - lineH) / 2,
                    focused ? c.textPrimary() : c.textSecondary());
            String cat = Component.translatable(e.categoryKey()).getString();
            int catW = textWidth(cat);
            int rightEdge = sx + sw - s.pad8();
            // Body text — textSecondary (#200), not textDisabled.
            drawText(cat, rightEdge - catW,
                    ry + (rowH - lineH) / 2, c.textSecondary());
            // §32.13 not-color-alone: the clash also carries a "!" marker.
            String bindText = modifierPrefix(e.effective().modifier())
                    + keyName(e.effective().keyCode());
            String marks = (e.overridden() ? " *" : "")
                    + (e.conflicts().isEmpty() ? "" : " !");
            int color = !e.conflicts().isEmpty() ? c.remove()
                    : e.overridden() ? c.accent() : c.textSecondary();
            int marksW = marks.isEmpty() ? 0 : textWidth(marks);
            int marksX = rightEdge - catW - s.pad8() - marksW;
            int bindX = marksX - s.pad4() - textWidth(bindText);
            drawText(bindText, bindX, ry + (rowH - lineH) / 2, color);
            if (!marks.isEmpty()) {
                drawText(marks, marksX, ry + (rowH - lineH) / 2, color);
            }
            kbRows.add(new KbRow(sx, ry, sw, rowH, e.actionId()));
            if (focused) {
                gui.renderOutline(sx + 1, ry, sw - 2, rowH, c.focus());
            }
        }
        if (rows.isEmpty()) {
            // §32.9 empty state: say what happened, never a blank list.
            drawText(Component.translatable(
                    "delta.ui.keybinds.no_matches").getString(),
                    sx + s.pad8(), y + (rowH - lineH) / 2, c.textSecondary());
        }
        // Footer buttons, right-aligned (§32.13: hit targets ≥ controlMin).
        int by = sy + sh - s.pad8() - btnH;
        int bx = sx + sw - s.pad8();
        bx = addKbButton(gui, c, s, bx, by, btnH, KB_BTN_IMPORT, rows.size(),
                Component.translatable("delta.ui.keybinds.import").getString());
        bx = addKbButton(gui, c, s, bx, by, btnH, KB_BTN_EXPORT, rows.size(),
                Component.translatable("delta.ui.keybinds.export").getString());
        bx = addKbButton(gui, c, s, bx, by, btnH, KB_BTN_RESET_ALL, rows.size(),
                Component.translatable("delta.ui.keybinds.reset_all").getString());
        bx = addKbButton(gui, c, s, bx, by, btnH, KB_BTN_RESET_KEY, rows.size(),
                Component.translatable("delta.ui.keybinds.reset_key").getString());
    }

    /** The info slot: selected-row clash names (§32.3 warn, never hide). */
    private void drawKbInfoSlot(GuiGraphics gui, TokenTheme.Colors c,
            TokenTheme.Spacing s, int sx, int sw, int y,
            List<KeybindEditorModel.Entry> rows) {
        String text;
        int color = c.textSecondary(); // info slot is body text (#200)
        if (kbModel != null && kbStop >= 1 && kbStop <= rows.size()) {
            List<String> conflicts = rows.get(kbStop - 1).conflicts();
            if (!conflicts.isEmpty()) {
                text = Component.translatable("delta.ui.keybinds.conflicts",
                        clashNames(conflicts)).getString();
                color = c.remove();
            } else {
                text = rows.size() + "/" + DefaultKeybinds.actions().size();
            }
        } else {
            text = rows.size() + "/" + DefaultKeybinds.actions().size();
        }
        drawText(text, sx + sw - s.pad8() - textWidth(text), y, color);
    }

    /**
     * Resolve clash descriptors to names. Two shapes arrive here: the
     * row conflicts ("delta:a,b" / "vanilla:owner" from
     * {@code KeybindConflicts}) and the model's bare action ids
     * ({@code lastOutcomeClashes}) — the latter resolve through the
     * same label keys.
     */
    private static String clashNames(List<String> conflicts) {
        List<String> names = new ArrayList<>();
        for (String conflict : conflicts) {
            if (conflict.startsWith("delta:")) {
                for (String action
                        : conflict.substring("delta:".length()).split(",")) {
                    names.add(Component.translatable(
                            KeybindEditorModel.labelKeyOf(action)).getString());
                }
            } else if (conflict.startsWith("vanilla:")) {
                names.add(conflict.substring("vanilla:".length()));
            } else {
                names.add(Component.translatable(
                        KeybindEditorModel.labelKeyOf(conflict)).getString());
            }
        }
        return String.join(", ", names);
    }

    /** One footer button, recorded at draw (§32.13 hit-target honesty). */
    private int addKbButton(GuiGraphics gui, TokenTheme.Colors c,
            TokenTheme.Spacing s, int rightX, int y, int h, int id, int rowCount,
            String label) {
        int bw = Math.max(textWidth(label) + 2 * s.pad8(), s.controlMin());
        int x = rightX - bw;
        gui.fill(x, y, x + bw, y + h, c.surface1());
        boolean focused = kbStop == 1 + rowCount + id;
        gui.renderOutline(x, y, bw, h, focused ? c.focus() : c.border());
        drawText(label, x + (bw - textWidth(label)) / 2,
                y + (h - textLineH()) / 2,
                focused ? c.textPrimary() : c.textSecondary());
        kbButtons.add(new KbButton(x, y, bw, h, id));
        return x - s.pad4();
    }

    private static String labelOf(String actionId) {
        return Component.translatable(KeybindEditorModel.labelKeyOf(actionId))
                .getString();
    }

    // ------------------------------------------------------------------
    // Command palette (#163 UI3b, §32.2 :4020-4022, §32.3 :4500)
    // ------------------------------------------------------------------

    /**
     * Open the palette: build the index ONCE per open — labels, tool
     * descriptions and LIVE shortcut displays resolve here, so the draw
     * path stays allocation-free (L74) — and take the modal. The
     * keybind editor and settings close: one modal at a time (§32.3
     * layering; the palette draws topmost).
     */
    private void openCommandPalette() {
        panelContent.dismissPopups(); // the modal owns the screen (#152 precedent)
        keybindEditorOpen = false;
        settingsOpen = false;
        openMenu = -1;
        commandPaletteOpen = true;
        cpQuery.setLength(0);
        cpScroll = 0;
        cpLastSel = -1;
        cpModel = new CommandPaletteModel(buildCommandEntries());
    }

    /**
     * The index (§32.2 "everything frequent"): the keybind actions —
     * with their tool descriptions and live shortcut displays (§32.9
     * item 7 "the command palette reveals them as people search") —
     * then every menu row the router accepts that is not already an
     * entry. Skips: separators, disabled rows (§32.5 — the cheat sheet
     * and the ruler) and ids whose activation duplicates a keybind
     * action's route ({@link #CP_MENU_SKIP}).
     */
    private List<CommandPaletteModel.Entry> buildCommandEntries() {
        List<CommandPaletteModel.Entry> out = new ArrayList<>();
        for (String action : DefaultKeybinds.actions()) {
            ShellTools.ToolDef tool = ShellTools.byShortcutAction(action);
            out.add(new CommandPaletteModel.Entry(action, labelOf(action),
                    tool == null ? null
                            : Component.translatable(tool.descriptionKey())
                                    .getString(),
                    shortcutDisplay(action)));
        }
        Set<String> seen = new HashSet<>(DefaultKeybinds.actions());
        seen.addAll(CP_MENU_SKIP);
        for (MenuModel.Menu menu : menus) {
            for (MenuModel.Section section : menu.sections()) {
                for (MenuModel.Item item : section.items()) {
                    if (item.isSeparator() || !item.enabled()
                            || item.actionId() == null
                            || !seen.add(item.actionId())) {
                        continue;
                    }
                    out.add(new CommandPaletteModel.Entry(item.actionId(),
                            Component.translatable(item.labelKey()).getString(),
                            null, null));
                }
            }
        }
        return out;
    }

    /** Run the selected entry: the palette closes, the action routes. */
    private void activateCommandPalette() {
        CommandPaletteModel.Entry entry =
                cpModel == null ? null : cpModel.selected();
        closeCommandPalette();
        if (entry != null) {
            handleAction(entry.id());
        }
    }

    private void closeCommandPalette() {
        commandPaletteOpen = false;
        cpModel = null;
    }

    private void handleCommandPaletteClick(MouseButtonEvent event) {
        double x = event.x();
        double y = event.y();
        if (x < cpBoxX || x >= cpBoxX + cpBoxW || y < cpBoxY
                || y >= cpBoxY + cpBoxH) {
            closeCommandPalette(); // outside the box closes (#162 precedent)
            return;
        }
        if (inHitRect(x, y, cpCloseX, cpCloseY, textWidth("x"), textLineH())) {
            closeCommandPalette();
            return;
        }
        for (CpRow row : cpRows) {
            if (x >= row.x() && x < row.x() + row.w() && y >= row.y()
                    && y < row.y() + row.h()) {
                if (cpModel != null) {
                    cpModel.setSelection(row.index());
                }
                activateCommandPalette(); // a click RUNS the entry
                return;
            }
        }
        // Search-line and footer clicks change nothing — the query is
        // edited by typing (§32.15 text priority), never by focus.
    }

    private boolean handleCommandPaletteKey(KeyEvent event) {
        CommandPaletteModel model = cpModel;
        if (model == null) {
            closeCommandPalette();
            return true;
        }
        int key = event.key();
        if (key == KEY_UP || key == KEY_DOWN) {
            model.moveSelection(key == KEY_UP ? -1 : 1);
            return true; // the draw pulls the selection into the window
        }
        if (key == KEY_ENTER) {
            activateCommandPalette();
            return true;
        }
        if (key == KEY_BACKSPACE && cpQuery.length() > 0) {
            cpQuery.deleteCharAt(cpQuery.length() - 1);
            model.setSearch(cpQuery.toString());
            cpScroll = 0;
        }
        return true; // the modal consumes everything else
    }

    private void drawCommandPalette(GuiGraphics gui, int w, int h) {
        cpRows.clear();
        CommandPaletteModel model = cpModel;
        if (model == null) {
            closeCommandPalette();
            return;
        }
        TokenTheme.Colors c = theme.colors();
        TokenTheme.Spacing s = theme.spacing();
        int rowH = s.rowHeight();
        int lineH = textLineH();
        List<CommandPaletteModel.Entry> rows = model.results();
        int sw = Math.min(CP_PALETTE_W, w - 2 * s.pad16());
        // HEIGHT-DRIVEN window (#172 lesson applied up front): the
        // chrome is fixed, the rows fit what is left — the box never
        // clamps and the footer never overlaps a row.
        int chrome = s.pad8() + lineH + s.pad4() // title
                + lineH + s.pad4() // search / info slot
                + s.pad4() // list gap
                + lineH + s.pad8(); // purpose footer
        int heightFit = clamp((h - layTopH - 2 * s.pad8() - chrome) / rowH, 1,
                CP_VISIBLE_ROWS);
        int visible = Math.min(heightFit, Math.max(rows.size(), 1));
        int sh = chrome + visible * rowH; // fits by construction
        int sx = (w - sw) / 2;
        int sy = Math.max(layTopH + s.pad4(), (h - sh) / 2);
        cpBoxX = sx;
        cpBoxY = sy;
        cpBoxW = sw;
        cpBoxH = sh;
        cpVisible = visible;
        gui.fill(sx, sy, sx + sw, sy + sh, c.surface2());
        gui.renderOutline(sx, sy, sw, sh, c.border());
        drawText(
                Component.translatable("delta.ui.palette.title").getString(),
                sx + s.pad8(), sy + s.pad8(), c.textPrimary());
        cpCloseX = sx + sw - s.pad8() - textWidth("x");
        cpCloseY = sy + s.pad8();
        drawText("x", cpCloseX, cpCloseY, c.textSecondary());
        int y = sy + s.pad8() + lineH + s.pad4();
        drawText(Component.translatable("delta.ui.palette.search")
                .getString() + ": " + cpQuery + "|", sx + s.pad8(), y,
                c.textPrimary());
        // Info slot: matches / index size — the palette counts what it
        // found, the way the keybind editor counts its rows.
        String info = rows.size() + "/" + model.all().size();
        drawText(info, sx + sw - s.pad8() - textWidth(info), y,
                c.textSecondary()); // body text (#200)
        y += lineH + s.pad4();
        // Pull the selection into the window WHEN IT MOVES; wheel panning
        // persists until the next selection change (the cpLastSel gate).
        int sel = model.selection();
        if (sel != cpLastSel) {
            cpLastSel = sel;
            if (!rows.isEmpty()) {
                if (sel < cpScroll) {
                    cpScroll = sel;
                } else if (sel >= cpScroll + visible) {
                    cpScroll = sel - visible + 1;
                }
            }
        }
        cpScroll = clamp(cpScroll, 0, Math.max(0, rows.size() - visible));
        for (int i = cpScroll; i < rows.size() && i < cpScroll + visible; i++) {
            CommandPaletteModel.Entry e = rows.get(i);
            int ry = y + (i - cpScroll) * rowH;
            boolean focused = sel == i;
            if (focused) {
                gui.fill(sx + 2, ry, sx + sw - 2, ry + rowH, c.surface1());
            }
            drawText(e.label(), sx + s.pad8(),
                    ry + (rowH - lineH) / 2,
                    focused ? c.textPrimary() : c.textSecondary());
            if (e.shortcut() != null) {
                int scW = textWidth(e.shortcut());
                drawText(e.shortcut(),
                        sx + sw - s.pad8() - scW, ry + (rowH - lineH) / 2,
                        c.textSecondary()); // body text (#200)
            }
            cpRows.add(new CpRow(sx, ry, sw, rowH, i));
            if (focused) {
                gui.renderOutline(sx + 1, ry, sw - 2, rowH, c.focus());
            }
        }
        if (rows.isEmpty()) {
            // §32.9 item 3: a no-results state WITH the next action.
            drawText(Component.translatable(
                    "delta.ui.palette.no_matches", cpQuery).getString(),
                    sx + s.pad8(), y + (rowH - lineH) / 2, c.textSecondary());
        }
        // Purpose footer (§32.9 item 7): the selected entry's
        // description; the keyboard hint when there is nothing to say.
        CommandPaletteModel.Entry selected = model.selected();
        String footer = selected == null || selected.description() == null
                ? Component.translatable("delta.ui.palette.hint").getString()
                : selected.description();
        // #170 UI4 follow-up (#168 measurement): the footer carried no
        // width clamp — at 2× metrics the hint painted past the
        // palette's right edge and the screen edge cut it. Truncate to
        // fit with the ellipsis; the scale-aware textWidth is the
        // measure (§32.13 reflow-not-clip).
        drawText(TextFit.fit(footer, this::textWidth, sw - 2 * s.pad8(),
                        TextFit.ELLIPSIS),
                sx + s.pad8(), sy + sh - s.pad8() - lineH, c.textSecondary());
    }

    // ------------------------------------------------------------------
    // Quick menu (#164 UI3c, §32.3 :4064-4066, :4495, :4498-4499)
    // ------------------------------------------------------------------

    /** The quick menu's bind key (live override — §32.11 remap storage). */
    private int quickMenuKeyCode() {
        return DefaultKeybinds.effective(DefaultKeybinds.QUICK_MENU,
                config.keybindOverrides()).keyCode();
    }

    /**
     * Open the quick menu: build the frequent-action subset ONCE per
     * open — labels and LIVE shortcut displays resolve here, so the
     * draw path stays allocation-free (L74) — and take the modal.
     * Everything else closes: one modal at a time (§32.3 layering;
     * the quick menu draws topmost).
     */
    private void openQuickMenu() {
        panelContent.dismissPopups(); // the modal owns the screen (#152 precedent)
        keybindEditorOpen = false;
        settingsOpen = false;
        openMenu = -1;
        commandPaletteOpen = false;
        qmScroll = 0;
        qmLastSel = -1;
        QuickMenuModel.Mode mode =
                QuickMenuModel.Mode.fromWire(config.quickMenuMode());
        qmModel = new QuickMenuModel(
                mode == null ? QuickMenuModel.Mode.HOLD : mode,
                buildQuickMenuEntries());
        qmModel.press();
        quickMenuOpen = true;
    }

    /**
     * The action route (palette row, Help menu): §32.3 :4493 "no
     * hidden gestures" — the menu's contents and both invocation
     * modes stay queryable: every entry is a keybind action the
     * editor lists with its live bind, and the mode is a settings
     * row. The raw hold key never reaches the router (the
     * keyPressed intercept owns it).
     */
    private void toggleQuickMenu() {
        if (quickMenuOpen) {
            if (qmModel != null) {
                qmModel.escape();
            }
            closeQuickMenu();
        } else {
            openQuickMenu();
        }
    }

    private void closeQuickMenu() {
        quickMenuOpen = false;
        qmModel = null; // the next open rebuilds (live mode + overrides)
        qmScroll = 0;
        qmLastSel = -1;
        qmVisible = QM_VISIBLE_ROWS;
    }

    /** The frequent-action subset — see {@link #QM_ENTRY_ACTIONS}. */
    private List<QuickMenuModel.Entry> buildQuickMenuEntries() {
        List<QuickMenuModel.Entry> out = new ArrayList<>();
        for (String action : QM_ENTRY_ACTIONS) {
            out.add(new QuickMenuModel.Entry(action, labelOf(action),
                    shortcutDisplay(action)));
        }
        return out;
    }

    /**
     * Quick-menu keys while open: toggle mode walks the selection and
     * runs with Enter; hold mode consumes everything else (the
     * release is the only activation path while the key is down —
     * arrows must not fire actions mid-gesture). Escape is handled by
     * the cascade above it.
     */
    private boolean handleQuickMenuKey(KeyEvent event) {
        QuickMenuModel model = qmModel;
        if (model == null) {
            closeQuickMenu();
            return true;
        }
        int key = event.key();
        if (model.mode() == QuickMenuModel.Mode.TOGGLE) {
            if (key == KEY_UP || key == KEY_DOWN) {
                model.moveSelection(key == KEY_UP ? -1 : 1);
                return true; // the draw pulls the selection into the window
            }
            if (key == KEY_ENTER) {
                QuickMenuModel.Entry ran = model.activateSelected();
                if (ran != null) {
                    closeQuickMenu();
                    handleAction(ran.id());
                }
                return true;
            }
        }
        return true; // the modal consumes everything else
    }

    /**
     * Quick-menu clicks (#164): hold mode ignores them — the release
     * owns activation there (the key is still down, and running on
     * click would beat the release to it); toggle mode runs the
     * clicked row and closes, and a press outside the rows closes.
     */
    private void handleQuickMenuClick(double x, double y) {
        QuickMenuModel model = qmModel;
        if (model == null) {
            closeQuickMenu();
            return;
        }
        if (model.mode() != QuickMenuModel.Mode.TOGGLE) {
            return;
        }
        int row = qmRowAt((int) x, (int) y);
        if (row >= 0) {
            QuickMenuModel.Entry ran = model.click(row);
            if (ran != null) {
                closeQuickMenu();
                handleAction(ran.id());
            }
        } else {
            model.outsideClick();
            closeQuickMenu();
        }
    }

    /** The row index under a point, or -1 (the drawn window decides). */
    private int qmRowAt(int x, int y) {
        for (QmRow r : qmRows) {
            if (x >= r.x() && x < r.x() + r.w() && y >= r.y() && y < r.y() + r.h()) {
                return r.index();
            }
        }
        return -1;
    }

    private void drawQuickMenu(GuiGraphics gui, int w, int h) {
        qmRows.clear();
        QuickMenuModel model = qmModel;
        if (model == null) {
            closeQuickMenu();
            return;
        }
        TokenTheme.Colors c = theme.colors();
        TokenTheme.Spacing s = theme.spacing();
        int rowH = s.rowHeight();
        int lineH = textLineH();
        List<QuickMenuModel.Entry> rows = model.entries();
        int sw = Math.min(QM_W, w - 2 * s.pad16());
        // HEIGHT-DRIVEN window (#172 lesson applied up front, #163
        // precedent): the chrome is fixed — no title, no footer, the
        // compact list IS the menu — and the rows fit what is left.
        int chrome = 2 * s.pad4();
        int heightFit = clamp((h - layTopH - 2 * s.pad8() - chrome) / rowH, 1,
                QM_VISIBLE_ROWS);
        int visible = Math.min(heightFit, Math.max(rows.size(), 1));
        int sh = chrome + visible * rowH; // fits by construction
        boolean hold = model.mode() == QuickMenuModel.Mode.HOLD;
        int sx;
        int sy;
        if (hold) {
            // Anchored at the cursor (§32.3 :4498 — the menu appears
            // where the gesture is), clamped into the body area so the
            // box never leaves the screen.
            sx = clamp((int) mx, s.pad8(), w - sw - s.pad8());
            sy = clamp((int) my, layTopH + s.pad4(), h - s.pad8() - sh);
        } else {
            sx = (w - sw) / 2;
            sy = Math.max(layTopH + s.pad4(), (h - sh) / 2);
        }
        qmVisible = visible;
        // Pull the selection into the window WHEN IT MOVES (toggle);
        // wheel panning persists until the next selection change.
        int sel = model.selected();
        if (sel != qmLastSel) {
            qmLastSel = sel;
            if (sel >= 0 && !rows.isEmpty()) {
                if (sel < qmScroll) {
                    qmScroll = sel;
                } else if (sel >= qmScroll + visible) {
                    qmScroll = sel - visible + 1;
                }
            }
        }
        qmScroll = clamp(qmScroll, 0, Math.max(0, rows.size() - visible));
        gui.fill(sx, sy, sx + sw, sy + sh, c.surface2());
        gui.renderOutline(sx, sy, sw, sh, c.border());
        int y = sy + s.pad4();
        // Hold mode highlights the row under the cursor (the release
        // will run it — computed arithmetically so it does not depend
        // on this frame's half-built hit rects); toggle mode
        // highlights the keyboard selection.
        int hover = -1;
        if (hold && (int) mx >= sx && (int) mx < sx + sw) {
            int rel = (int) my - y;
            if (rel >= 0 && rel < visible * rowH) {
                hover = qmScroll + rel / rowH;
            }
        }
        for (int i = qmScroll; i < rows.size() && i < qmScroll + visible; i++) {
            QuickMenuModel.Entry e = rows.get(i);
            int ry = y + (i - qmScroll) * rowH;
            boolean lit = hold ? hover == i : sel == i;
            if (lit) {
                gui.fill(sx + 2, ry, sx + sw - 2, ry + rowH, c.surface1());
            }
            drawText(e.label(), sx + s.pad8(),
                    ry + (rowH - lineH) / 2,
                    lit ? c.textPrimary() : c.textSecondary());
            if (e.shortcut() != null) {
                int scW = textWidth(e.shortcut());
                drawText(e.shortcut(),
                        sx + sw - s.pad8() - scW, ry + (rowH - lineH) / 2,
                        c.textSecondary()); // body text (#200)
            }
            qmRows.add(new QmRow(sx, ry, sw, rowH, i));
            if (lit) {
                gui.renderOutline(sx + 1, ry, sw - 2, rowH, c.focus());
            }
        }
    }

    private void drawStatus(GuiGraphics gui) {
        if (statusComponent == null || System.nanoTime() > statusUntilNs) {
            return;
        }
        int y = layBodyBottom - textLineH() - theme.spacing().pad4();
        int x = layRailW + theme.spacing().pad8();
        drawTextBackdrop(statusComponent, x, y,
                theme.colors().textPrimary(), theme.colors().surface0());
    }

    /**
     * #152 UI4 progress chip (§32.12): the live job's measured progress
     * as a bar + counts, bottom-right of the viewport; the click
     * expands it into the Jobs panel floater. The modal dialog consumes
     * every press while open, so the chip stays VISIBLE underneath it
     * (passive indicator, no click path) instead of blinking out.
     */
    private void drawChip(GuiGraphics gui) {
        chipRect = null;
        if (FEED == null) {
            return;
        }
        Optional<FeedbackFeed.Progress> progress = FEED.progress();
        if (progress.isEmpty()) {
            return;
        }
        FeedbackFeed.Progress p = progress.get();
        TokenTheme.Colors c = theme.colors();
        TokenTheme.Spacing s = theme.spacing();
        String text = Component.translatable("delta.ui.chip.progress",
                formatCount(p.blocksDone()), formatCount(p.blocksTotal())).getString();
        int lineH = textLineH();
        int barW = 64;
        int chipW = 2 * s.pad8() + barW + s.pad8() + textWidth(text);
        // #168 (§32.13 hit-target audit): ≥ controlMin (was 17 px).
        int chipH = Math.max(s.controlMin(), lineH + 2 * s.pad4());
        // Bottom band, right-aligned: clamped into the viewport, and one
        // status band ABOVE the status line — the chip (live surface)
        // and the status line (history surface) never overlap (§32.12).
        int chipX = Math.max(s.pad4(), layDockX - s.pad8() - chipW);
        int chipY = layBodyBottom - s.pad4() - chipH - lineH - s.pad4();
        gui.fill(chipX, chipY, chipX + chipW, chipY + chipH,
                withAlpha(c.surface0(), 90));
        gui.renderOutline(chipX, chipY, chipW, chipH, c.border());
        // The bar: track + proportional fill — measured, never guessed.
        int barX = chipX + s.pad8();
        int barY = chipY + (chipH - 6) / 2;
        gui.fill(barX, barY, barX + barW, barY + 6, c.surface1());
        double frac = p.blocksTotal() > 0
                ? Math.min(1.0, (double) p.blocksDone() / p.blocksTotal())
                : 0.0;
        int filled = (int) Math.round(barW * frac);
        gui.fill(barX, barY, barX + filled, barY + 6, c.accent());
        drawText(text, barX + barW + s.pad8(),
                chipY + (chipH - lineH) / 2, c.textPrimary());
        chipRect = new int[] {chipX, chipY, chipW, chipH};
        if (mx >= chipX && mx < chipX + chipW && my >= chipY
                && my < chipY + chipH) {
            gui.drawStringWithBackdrop(font,
                    Component.translatable("delta.ui.hint.jobs_panel"),
                    chipX, chipY - lineH - 4, c.textPrimary(), c.surface0());
        }
    }

    /**
     * The large-edit confirm dialog (#152 UI4, §31.14 + §32.12): the
     * heading carries the exact client-side block count, then the
     * measured stats — or the labeled measuring state / the in-place
     * estimate failure — then [Cancel][verb]. Modal: {@link
     * #mouseClicked} consumes every press while it is open, Escape
     * cancels (§32.6's cancel-a-layer precedent).
     */
    private void drawConfirmDialog(GuiGraphics gui, int w, int h) {
        confirmButtons.clear();
        PendingConfirm pending = pendingConfirm;
        if (pending == null) {
            return;
        }
        TokenTheme.Colors c = theme.colors();
        TokenTheme.Spacing s = theme.spacing();
        int lineH = textLineH();
        List<String> bodyLines = new ArrayList<>(6);
        if (confirmEstimateFailed) {
            bodyLines.add(Component
                    .translatable("delta.ui.confirm.estimate_failed").getString());
        } else if (confirmEstimate == null) {
            // §32.12: a labeled measuring state, never an unexplained blank.
            bodyLines.add(Component.translatable("delta.ui.confirm.pending")
                    // §32.13: reduce-motion freezes the busy-dot cycle
                    // (2.5 Hz < 3 Hz ceiling audited in Motion).
                    .getString() + DOT_PHASES[Motion.dotPhaseIndex(
                    System.nanoTime(), config.reduceMotion())]);
        } else {
            DeltaFeedback.EditEstimate est = confirmEstimate;
            bodyLines.add(Component.translatable("delta.ui.confirm.sections",
                    formatCount(est.sectionCount())).getString());
            bodyLines.add(Component.translatable("delta.ui.confirm.chunks",
                    formatCount(est.chunksToLoad())).getString());
            bodyLines.add(Component.translatable("delta.ui.confirm.block_entities",
                    formatCount(est.blockEntities())).getString());
            bodyLines.add(Component.translatable("delta.ui.confirm.undo_space",
                    PanelRows.formatBytes(est.undoSpaceBytes())).getString());
            bodyLines.add(est.etaMillis() == S2CEditEstimate.ETA_UNKNOWN
                    ? Component.translatable("delta.ui.confirm.eta_unknown")
                            .getString()
                    : Component.translatable("delta.ui.confirm.eta",
                            PanelRows.formatDuration(est.etaMillis())).getString());
        }
        // §32.12 (:4561-4562): the dialog ALWAYS states how to undo —
        // every branch commits through the same undoable path.
        bodyLines.add(Component.translatable("delta.ui.confirm.undo").getString());
        int sw = Math.min(CONFIRM_W, w - 2 * s.pad16());
        // #170 UI4 follow-up (#168 measurement, §32.13 reflow-not-clip):
        // at 2× metrics the 320-wide dialog cannot hold the longest line
        // (~354 logical vs 288 available) and the content-sized height
        // reaches ~46 logical px below the screen. The fix wraps every
        // line to the dialog width (MC's splitter works in RAW font
        // pixels — the draw seam scales the result back up) and caps the
        // height; the wrapped body then pans WHOLE rows per wheel notch
        // (confirmBodyScroll — the same shape as the other modals'
        // row-index scroll). The wrap allocates per frame like the
        // bodyLines list it grows from: a transient modal, not a
        // per-frame render path (L74).
        int maxTextW = sw - 2 * s.pad8();
        int rawMax = Math.max(1, (int) (maxTextW / uiScale()));
        List<String> headingLines = wrapToRawWidth(Component.translatable(
                "delta.ui.confirm.heading",
                Component.translatable(pending.verbKey()).getString(),
                formatCount(pending.blocks())).getString(), rawMax);
        List<String> wrapped = new ArrayList<>(bodyLines.size() * 2);
        for (String line : bodyLines) {
            wrapped.addAll(wrapToRawWidth(line, rawMax));
        }
        int pitch = lineH + s.pad4();
        int headingH = headingLines.size() * lineH
                + (headingLines.size() - 1) * s.pad4();
        int contentSh = s.pad8() + headingH + s.pad8()
                + wrapped.size() * pitch + lineH + 2 * s.pad8();
        // The height cap: the dialog never reaches below the screen.
        int availH = h - layTopH - 2 * s.pad4();
        int sh = Math.min(contentSh, Math.max(availH, 0));
        int sx = (w - sw) / 2;
        int sy = Math.max(layTopH + s.pad4(), (h - sh) / 2);
        gui.fill(sx, sy, sx + sw, sy + sh, c.surface2());
        gui.renderOutline(sx, sy, sw, sh, c.border());
        int headingY = sy + s.pad8();
        for (String headingLine : headingLines) {
            drawText(headingLine, sx + s.pad8(), headingY, c.textPrimary());
            headingY += pitch;
        }
        // Buttons bottom-right: [Cancel][verb] (§32.12's example layout).
        int by = sy + sh - s.pad8() - lineH - 4;
        // #168 (§32.13 hit-target audit): the button rect WAS lineH+8 ≈
        // 17 px — under the floor; it rides controlMin now. The label
        // keeps its baseline; the rect recentres around it.
        int bh = Math.max(s.controlMin(), lineH + 8);
        int byTop = by - (bh - lineH) / 2;
        // The body viewport: whole rows between the heading and the
        // button row; the scroll index clamps to the previous frame's
        // measured overflow (the panel bodies' L74 shape).
        int bodyTop = sy + s.pad8() + headingH + s.pad8();
        int visibleRows = Math.max(0, (byTop - bodyTop + s.pad4()) / pitch);
        confirmBodyMaxScroll = Math.max(0, wrapped.size() - visibleRows);
        confirmBodyScroll = clamp(confirmBodyScroll, 0, confirmBodyMaxScroll);
        int y = bodyTop - confirmBodyScroll * pitch;
        int drawn = Math.min(wrapped.size(), confirmBodyScroll + visibleRows);
        for (int i = confirmBodyScroll; i < drawn; i++) {
            drawText(wrapped.get(i), sx + s.pad8(), y,
                    confirmEstimateFailed ? c.textPrimary() : c.textSecondary());
            y += pitch;
        }
        String confirmLabel = Component.translatable(pending.verbKey()).getString();
        String cancelLabel = Component
                .translatable("delta.ui.panels.jobs.cancel").getString();
        int bx = sx + sw - s.pad8();
        int cw = textWidth(confirmLabel) + 2 * s.pad8();
        bx -= cw;
        gui.fill(bx, byTop, bx + cw, byTop + bh, c.surface1());
        gui.renderOutline(bx, byTop, cw, bh, c.accent());
        drawText(confirmLabel, bx + s.pad8(), by, c.textPrimary());
        confirmButtons.add(new ConfirmButton(bx, byTop, cw, bh,
                CONFIRM_ACTION_COMMIT));
        int kw = textWidth(cancelLabel) + 2 * s.pad8();
        bx -= s.pad8() + kw;
        gui.fill(bx, byTop, bx + kw, byTop + bh, c.surface1());
        gui.renderOutline(bx, byTop, kw, bh, c.border());
        drawText(cancelLabel, bx + s.pad8(), by, c.textSecondary());
        confirmButtons.add(new ConfirmButton(bx, byTop, kw, bh,
                CONFIRM_ACTION_CANCEL));
    }

    /**
     * Wraps one logical line to {@code rawMax} RAW font pixels (#170):
     * MC's language splitter, so pseudo-locale filler and RTL text wrap
     * on real word boundaries. The draw seam scales the wrapped lines up
     * by the UI factor, so the caller passes the scaled budget divided
     * by it — one wrap pass serves every text scale.
     */
    private List<String> wrapToRawWidth(String line, int rawMax) {
        List<FormattedText> parts = font.splitIgnoringLanguage(
                Component.literal(line), rawMax);
        List<String> out = new ArrayList<>(parts.size());
        for (FormattedText part : parts) {
            out.add(part.getString());
        }
        return out;
    }

    /** The dialog's recorded button rects: commit runs, cancel dismisses. */
    private boolean handleConfirmClick(double x, double y) {
        for (ConfirmButton b : confirmButtons) {
            if (x < b.x() || x >= b.x() + b.w() || y < b.y() || y >= b.y() + b.h()) {
                continue;
            }
            if (b.action() == CONFIRM_ACTION_COMMIT) {
                // §31.14: the confirm press is the only path to the send.
                pendingConfirm.commit().run();
                pendingConfirm = null;
                confirmEstimate = null;
                confirmEstimateFailed = false;
                confirmButtons.clear();
                confirmBodyScroll = 0;
            } else {
                closeConfirmDialog();
            }
            return true;
        }
        return false;
    }

    /**
     * §32.12: the chip expands into the Jobs panel — a floater hosts it
     * in every preset (Build's dock carries no jobs panel of its own;
     * the floater is the §32.7-sanctioned route and rides the persisted
     * layout like any drag-detached panel).
     */
    private void toggleJobsFloater() {
        List<FloatingWindow> floaters = session.floaters();
        for (int i = 0; i < floaters.size(); i++) {
            if (floaters.get(i).content() instanceof DockNode.Panel p
                    && LayoutPresets.PANEL_JOBS.equals(p.id())) {
                List<FloatingWindow> next = new ArrayList<>(floaters);
                next.remove(i);
                session.setFloaters(next);
                syncConfig();
                saveConfig();
                return;
            }
        }
        TokenTheme.Spacing s = theme.spacing();
        int fx = Math.max(0, layDockX - FloatingWindow.DEFAULT_W - s.pad8());
        int fy = Math.max(layTopH + s.pad4(),
                layBodyBottom - FloatingWindow.DEFAULT_H - 2 * s.pad8());
        List<FloatingWindow> next = new ArrayList<>(floaters);
        next.add(new FloatingWindow(fx, fy, FloatingWindow.DEFAULT_W,
                FloatingWindow.DEFAULT_H, false,
                new DockNode.Panel(LayoutPresets.PANEL_JOBS)));
        session.setFloaters(next);
        syncConfig();
        saveConfig();
    }

    /**
     * Dev-only capture seeding (#152 UI4, nightly shell lane): fills the
     * Jobs board with one row per state shape, feeds the progress chip
     * through the REAL feedback queue (accepted + progress for a fourth
     * row), opens the Jobs floater and the confirm dialog in its
     * measured-stats state, and opens the command palette over the top
     * (#163 UI3b) with a searched query — the UI4 surfaces AND the
     * palette overlay in one deterministic frame. The shipping input
     * path never reaches this; only
     * {@code ClientSnapshotHarness} (env-gated) calls it.
     */
    public void seedUi4CaptureState() {
        if (FEED == null || session == null) {
            return;
        }
        JobBoard board = FEED.board();
        // Running row: one progress sample → the labeled "measuring"
        // state before a second sample can derive a rate (§32.12).
        board.onAccepted(9001L, "delta.ui.verb.fill", 250_000L);
        board.onProgress(9001L, 90_000L, 250_000L, JobPhase.APPLYING);
        // Paused row: §31.14's first-class pause, ack-driven.
        board.onAccepted(9002L, "delta.ui.verb.replace", 80_000L);
        board.onJobControl(9002L, true);
        // Completed row: terminal, frozen, no controls.
        board.onAccepted(9003L, "delta.ui.verb.fill", 1_000L);
        board.onCompleted(9003L);
        // The chip rides the REAL drain path: queue accepted + progress
        // for the local player, folded by the next render's drain. (No
        // pending label was registered: the fourth row reads KEY_NONE.)
        Minecraft mc = Minecraft.getInstance();
        DeltaFeedbackQueue.offer(mc.player.getUUID(),
                new DeltaFeedback.OpAccepted(9004L, 500_000L));
        DeltaFeedbackQueue.offer(mc.player.getUUID(),
                new DeltaFeedback.OpProgress(9004L, 250_000L, 500_000L,
                        JobPhase.APPLYING));
        // The Jobs floater (§32.7 route) — only if no panel hosts it.
        boolean hosted = false;
        for (FloatingWindow floater : session.floaters()) {
            if (floater.content() instanceof DockNode.Panel panel
                    && LayoutPresets.PANEL_JOBS.equals(panel.id())) {
                hosted = true;
                break;
            }
        }
        if (!hosted) {
            toggleJobsFloater();
        }
        // The modal dialog in its measured-stats state: a synthetic
        // estimate with an id no real request can collide with (-1;
        // real ids start at 1), so the drain correlation stays inert.
        panelContent.dismissPopups();
        pendingConfirm = new PendingConfirm("delta.ui.verb.fill", 12_480_000L, -1L,
                () -> { });
        confirmEstimate = new DeltaFeedback.EditEstimate(-1L, 12_480_000L, 3_072,
                12, 3, 1_048_576L, 24_000L, List.of());
        confirmEstimateFailed = false;
        confirmBodyScroll = 0;
        confirmBodyMaxScroll = 0;
        // The command palette overlay (#163 UI3b): topmost modal over
        // the UI4 surfaces, searched — the shell lane proves the
        // composition (the confirm dialog draws beneath it). The query
        // matches nearly the whole index, so the row window draws at
        // its height-driven ceiling (CP_VISIBLE_ROWS).
        openCommandPalette();
        cpQuery.append("e");
        cpModel.setSearch("e");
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
            // modifierPrefix already carries the trailing "+" — the
            // editor's bind column (:1223) formats the same way; a
            // second "+" here rendered "Ctrl++K" / "+Del" (the palette
            // capture caught it, #163).
            return modifierPrefix(bind.modifier()) + keyName(bind.keyCode());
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
        if (code >= 0 && code <= 7) {
            // GLFW mouse buttons (MOUSE_BUTTON_LEFT=0 …): Mouse1..Mouse8.
            return "Mouse" + (code + 1);
        }
        if (code >= 65 && code <= 90) {
            return String.valueOf((char) code);
        }
        if (code >= 48 && code <= 57) {
            return String.valueOf((char) code);
        }
        if (code >= 290 && code <= 301) {
            // GLFW F1..F12 (#167's help-mode bind; no other Delta
            // bind uses an F-key).
            return "F" + (code - 289);
        }
        return switch (code) {
            case 32 -> "Space";
            case 251, 258 -> "Tab";
            case 256 -> "Esc";
            case 257 -> "Enter";
            case 259 -> "Bksp";
            case 261 -> "Del";
            case 262 -> "Right";
            case 263 -> "Left";
            case 264 -> "Down";
            case 265 -> "Up";
            case 340 -> "LShift";
            case 341 -> "LCtrl";
            case 342 -> "LAlt";
            case 343 -> "LSuper";
            case 344 -> "RShift";
            case 345 -> "RCtrl";
            case 346 -> "RAlt";
            case 347 -> "RSuper";
            case 348 -> "Menu";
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
        // #166: the first-launch overlay is the true topmost (§32.9) —
        // it takes every press while open (buttons activate; the rest
        // is consumed), so no modal can open underneath it.
        if (onboarding != null && onboarding.isOpen()) {
            for (int[] b : obButtons) {
                if (x >= b[0] && x < b[0] + b[2] && y >= b[1] && y < b[1] + b[3]) {
                    onboardingAction(b[4]);
                    return true;
                }
            }
            return true;
        }
        // The quick menu is topmost (#164): in hold mode a click never
        // activates (the release owns it — the key is still down); in
        // toggle mode a click runs the row and an outside press closes.
        if (quickMenuOpen) {
            handleQuickMenuClick(x, y);
            return true;
        }
        // The command palette is the topmost modal (#163): it consumes
        // every press, and a press outside its box closes it.
        if (commandPaletteOpen) {
            handleCommandPaletteClick(event);
            return true;
        }
        // The keybind editor is modal (#162): it consumes every press.
        if (keybindEditorOpen) {
            handleKeybindEditorClick(x, y, event);
            return true;
        }
        // The help modal is read-only (#167): ANY press closes it.
        if (helpModalOpen) {
            closeHelpModal();
            return true;
        }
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
        // #152 UI4: the confirm dialog is modal (§31.14) — it consumes
        // every press; the chip toggles the Jobs floater above panels.
        if (pendingConfirm != null) {
            handleConfirmClick(x, y);
            return true;
        }
        if (chipRect != null && x >= chipRect[0]
                && x < chipRect[0] + chipRect[2] && y >= chipRect[1]
                && y < chipRect[1] + chipRect[3]) {
            toggleJobsFloater();
            return true;
        }
        // #213: a press on a docked panel's header strip toggles its
        // collapse (header-only ↔ full body) before the body routing.
        int panelHeaderH = theme.spacing().rowHeight();
        for (DockRenderer.PanelBox pb : dockPanelRects) {
            if (x >= pb.x() && x < pb.x() + pb.w()
                    && y >= pb.y() && y < pb.y() + panelHeaderH) {
                if (!collapsedPanels.remove(pb.id())) {
                    collapsedPanels.add(pb.id());
                }
                return true;
            }
        }
        // #151 UI2: panel widgets and open dropdown popups take the
        // press before the chrome below — a popup can extend past its
        // panel body, so this is not gated to the dock strip.
        if (panelContent.mouseClicked(panelRects, x, y, event.button(),
                event.modifiers())) {
            // The press moved keyboard focus into the panel layer:
            // release the rail search's stale focus.
            searchFocused = false;
            return true;
        }
        int btn = swapButton(event.button());
        if (btn != 0
                && y >= layTopH && y < layBodyBottom && x >= layRailW && x < layDockX) {
            // §32.6 :4245-4249: the secondary button cancels a pending
            // gesture (swap-aware since #162) and is consumed — never
            // world input. A mouse-button bind dispatches on the same
            // press (capture records the perceived button); no default
            // binds a mouse code, so this stays inert unless the user
            // remapped one.
            if (btn == 1) {
                cancelPendingGesture();
            }
            Optional<String> bound = router.dispatch(btn, event.modifiers());
            if (bound.isPresent()) {
                handleAction(bound.get());
            }
            return true;
        }
        if (btn != 0) {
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
                    // #168 (§32.13): collapse zone ≥ controlMin.
                    if (x >= f.x() + f.w() - s.controlMin()) {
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
        // #202: C + LMB orbits around a pivot (Shift pans it). The
        // drag owns the pointer until release or C release.
        if (cameraHeld && swapButton(event.button()) == 0) {
            startOrbitDrag(x, y);
            return true;
        }
        // Viewport (#151): the active tool acts through the cursor-ray
        // pick — the shell consumes its own viewport area. The world
        // keeps RUNNING behind the screen (§32.3 non-modal), but input
        // belongs to the editor while it is open (docs/ui-shell.md).
        if (y >= layTopH && y < layBodyBottom && x >= layRailW
                && x < layDockX) {
            return handleViewportClick(x, y, event);
        }
        return false;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (!initialized) {
            return false;
        }
        // #202: release ends an orbit drag.
        if (orbitDrag) {
            orbitDrag = false;
            return true;
        }
        if (selectDragArmed && swapButton(event.button()) == 0) {
            // §32.6 dual mode: a drag past the threshold completes the
            // pair at the release point; a same-spot release stays
            // pending (click-click mode finishes on the next click).
            selectDragArmed = false;
            double dragDist = Math.abs(event.x() - selectDragOriginX)
                    + Math.abs(event.y() - selectDragOriginY);
            if (dragDist > DRAG_THRESHOLD) {
                finishSelectionDrag(event);
            }
            return true;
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
        // #151 UI2: a release completes (or drag-out cancels) a pending
        // panel widget press — the broadcast reaches it wherever it lands.
        if (panelContent.mouseReleased(panelRects, event.x(), event.y(),
                event.button())) {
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
        // #202: an orbit drag owns the pointer until release.
        if (orbitDrag) {
            updateOrbitDrag(x, y);
            return;
        }
        // #212: hover-open — while a menu is open, moving across the
        // menu bar switches the open menu without a click (the first
        // entry still opens on click, so casual pointer travel never
        // opens a menu).
        if (openMenu >= 0 && y < layTopH) {
            for (int i = 0; i < menuRects.size(); i++) {
                int[] r = menuRects.get(i);
                if (x >= r[0] && x < r[0] + r[1]) {
                    if (i != openMenu) {
                        openMenu = i;
                    }
                    break;
                }
            }
        }
        // #151 UI2: hover broadcast — each widget resets its own hover
        // from its bounds (the only way a stale highlight clears).
        panelContent.mouseMoved(x, y);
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
        // The quick menu's list pans under its own modal (#164).
        if (quickMenuOpen) {
            if (qmModel != null) {
                qmScroll = clamp(qmScroll + (int) -scrollY, 0,
                        Math.max(0, qmModel.entries().size() - qmVisible));
            }
            return true;
        }
        // The palette's list pans under its own modal (#163).
        if (commandPaletteOpen) {
            if (cpModel != null) {
                List<CommandPaletteModel.Entry> rows = cpModel.results();
                cpScroll = clamp(cpScroll + (int) -scrollY, 0,
                        Math.max(0, rows.size() - cpVisible));
            }
            return true;
        }
        // The keybind editor's list scrolls under its own modal (#162).
        if (keybindEditorOpen) {
            if (kbModel != null) {
                List<KeybindEditorModel.Entry> rows = kbModel.filtered();
                int visible = Math.min(kbVisible, Math.max(rows.size(), 1));
                kbScroll = clamp(kbScroll + (int) -scrollY, 0,
                        Math.max(0, rows.size() - visible));
            }
            return true;
        }
        // The help modal's list pans under its own modal (#167).
        if (helpModalOpen) {
            helpScroll = clamp(helpScroll + (int) -scrollY, 0,
                    Math.max(0, helpRows.size() - helpVisible));
            return true;
        }
        // The settings modal scrolls when its rows outgrow the window
        // (#164: the quick-menu-mode row pushed it past the fixed
        // height — the same height-driven window as the palette).
        if (settingsOpen) {
            settingsScroll = clamp(settingsScroll + (int) -scrollY, 0,
                    Math.max(0, SETTINGS_ROWS - settingsVisible));
            return true;
        }
        // The confirm dialog's body pans under its own modal (#170 UI4
        // follow-up, #168 measurement): at 2× metrics the wrapped
        // estimate lines outgrow the capped height — one notch = one
        // body row, clamped to the previous frame's measured overflow
        // (the modals' shape above).
        if (pendingConfirm != null) {
            confirmBodyScroll = clamp(confirmBodyScroll + (int) -scrollY, 0,
                    confirmBodyMaxScroll);
            return true;
        }
        // #202: C + wheel zooms the FOV (saved/restored on exit).
        if (cameraHeld) {
            zoomFov(scrollY > 0 ? 5 : -5);
            return true;
        }
        // Shift + wheel adjusts the granted flight speed.
        if (Minecraft.getInstance().options.keyShift.isDown()) {
            adjustFlySpeed(scrollY > 0 ? FLY_SPEED_STEP : -FLY_SPEED_STEP);
            return true;
        }
        // #151 UI2: the palette results list scrolls under the cursor.
        panelContent.mouseScrolled(panelRects, x, y, scrollX, scrollY);
        // Consume over the dock so a scroll wheel never leaks a world
        // action behind the shell.
        return x >= layDockX && y >= layTopH && y < layBodyBottom;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        ensureInit();
        int key = event.key();
        // #166: the first-launch overlay eats EVERY key while open
        // (§32.9 topmost): Enter/→ next, ← back, Escape skips.
        if (onboarding != null && onboarding.isOpen()) {
            if (key == KEY_ENTER || key == KEY_RIGHT) {
                onboardingAction(2);
            } else if (key == KEY_LEFT) {
                onboardingAction(1);
            } else if (key == KEY_ESCAPE) {
                onboardingAction(0);
            }
            return true;
        }
        if (key == KEY_ESCAPE) {
            // §32.6 (amended #204): Escape cancels layers first, then
            // exits the editor when nothing is left to cancel. The
            // quick menu draws topmost (#164), so its ESC goes first;
            // then the command palette (#163); then the modal confirm
            // dialog's ESC cancels the dialog (§31.14); then the panel
            // layer's ESC (open popups, palette search focus) — it
            // owns those semantics (§32.13).
            if (quickMenuOpen) {
                if (qmModel != null) {
                    qmModel.escape();
                }
                closeQuickMenu();
                return true;
            }
            if (commandPaletteOpen) {
                closeCommandPalette();
                return true;
            }
            if (pendingConfirm != null) {
                closeConfirmDialog();
                return true;
            }
            // §32.3 :4493 — Escape first cancels a capture, then closes
            // the editor (#162); it never reaches the global router.
            if (keybindEditorOpen) {
                if (kbModel != null && kbModel.cancelCapture()) {
                    setStatus("delta.ui.status.keybind_capture_cancelled");
                } else {
                    keybindEditorOpen = false;
                }
                return true;
            }
            if (helpModalOpen) {
                // Escape closes the read-only help modal (#167).
                closeHelpModal();
                return true;
            }
            if (panelContent.keyPressed(key)) {
                return true;
            }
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
            if (session.toolState().selection().hasFirstCorner()) {
                // §32.6:4249 — the pending corner cancels before the
                // generic cascade steps.
                cancelPendingGesture();
                return true;
            }
            // #204: the cascade is exhausted — nothing left to cancel.
            // Esc exits the editor (inner layers closed above, in order).
            if (!session.advanceEscape()) {
                exitEditor();
            }
            return true;
        }
        if (keybindEditorOpen) {
            return handleKeybindEditorKey(event);
        }
        if (commandPaletteOpen) {
            return handleCommandPaletteKey(event);
        }
        if (helpModalOpen) {
            // Read-only modal (#167): every key is consumed (Escape
            // closed above) — nothing leaks to the world.
            return true;
        }
        if (quickMenuOpen) {
            return handleQuickMenuKey(event);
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
        // #202: C holds the free-camera modifier (drag orbits, wheel
        // zooms); J jumps to the crosshair block. Both bare — COPY is
        // Ctrl+C, so bare C is free. The modal branches above keep
        // priority.
        if (key == DefaultKeybinds.KEY_C) {
            cameraHeld = true;
            return true;
        }
        if (key == DefaultKeybinds.KEY_J) {
            jumpToBlock();
            return true;
        }
        // V exits the shell from the world entry bind (EditorTick
        // opens from the world). Bare V matches no Delta bind (PASTE
        // is Ctrl+V) and the modal branches above keep priority
        // (capture, palette, quick menu).
        if (key == DefaultKeybinds.KEY_V) {
            exitEditor();
            return true;
        }
        // #151 UI2: a focused panel widget consumes its keys before the
        // global router runs (F favorites the selected palette row,
        // Enter confirms a dropdown, arrows walk the list).
        if (panelContent.keyPressed(key)) {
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
        // #164 §32.3 :4064-4066: the quick menu's bind key IS the hold
        // gesture — pressed, it arms the menu (hold mode) or toggles
        // it (toggle mode). Consumed HERE so the router never
        // double-fires the action on the same press. v1 intercepts the
        // key code only (modifiers ignored); a mouse-button remap
        // still routes through the router (click-select, no hold
        // semantics — a documented v1 limitation).
        if (key == quickMenuKeyCode()) {
            if (!quickMenuOpen) {
                openQuickMenu();
            } else if (qmModel != null
                    && qmModel.mode() == QuickMenuModel.Mode.TOGGLE) {
                qmModel.escape();
                closeQuickMenu();
            }
            return true;
        }
        Optional<String> action = router.dispatch(key, event.modifiers());
        if (action.isPresent()) {
            handleAction(action.get());
            return true;
        }
        if ("move".equals(session.activeToolId())) {
            // Arrow keys nudge camera-relative on XZ (§32.6 move row);
            // Y rides the gizmo arrows — P0 has no key for it.
            long[] delta = arrowNudge(key);
            if (delta != null) {
                applyNudge(delta[0], 0, delta[1]);
                return true;
            }
        }
        return super.keyPressed(event);
    }

    /**
     * #164: the hold gesture's other half — the quick menu's bind key
     * coming up. In hold mode the row under the cursor runs (the
     * release is the ONLY activation path while the key is down);
     * releasing anywhere else cancels. Toggle mode has no release
     * semantics. {@code mx}/{@code my} track the cursor every frame
     * (render), so the release hits the row the user sees.
     */
    @Override
    public boolean keyReleased(KeyEvent event) {
        // #202: releasing C ends the camera modifier and any orbit.
        if (event.key() == DefaultKeybinds.KEY_C) {
            cameraHeld = false;
            orbitDrag = false;
            return true;
        }
        if (event.key() == quickMenuKeyCode() && quickMenuOpen && qmModel != null
                && qmModel.mode() == QuickMenuModel.Mode.HOLD) {
            QuickMenuModel.Entry ran = qmModel.release(qmRowAt((int) mx, (int) my));
            if (ran != null) {
                handleAction(ran.id());
            }
            closeQuickMenu();
            return true;
        }
        return super.keyReleased(event);
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        ensureInit();
        if (onboarding != null && onboarding.isOpen()) {
            // The overlay is topmost (§32.9): typing goes nowhere.
            return true;
        }
        if (keybindEditorOpen) {
            // Typing lands in the editor's search field only (#162).
            if (kbStop == 0 && kbSearch.length() < KB_SEARCH_MAX) {
                String s = event.codepointAsString();
                if (!s.isEmpty() && !s.chars().anyMatch(ch -> ch < 32 || ch == 127)) {
                    kbSearch.append(s);
                    kbScroll = 0;
                }
            }
            return true;
        }
        if (commandPaletteOpen) {
            // Typing lands in the palette's query field only (#163).
            if (cpQuery.length() < CP_SEARCH_MAX) {
                String s = event.codepointAsString();
                if (!s.isEmpty() && !s.chars().anyMatch(ch -> ch < 32 || ch == 127)) {
                    cpQuery.append(s);
                    if (cpModel != null) {
                        cpModel.setSearch(cpQuery.toString());
                    }
                    cpScroll = 0;
                }
            }
            return true;
        }
        if (helpModalOpen) {
            // Read-only modal (#167): typing goes nowhere.
            return true;
        }
        if (searchFocused && search.length() < SEARCH_MAX) {
            String s = event.codepointAsString();
            if (!s.isEmpty() && !s.chars().anyMatch(ch -> ch < 32 || ch == 127)) {
                search.append(s);
                return true;
            }
        }
        // #151 UI2: the palette search field types characters.
        if (panelContent.charTyped(event.codepoint())) {
            return true;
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
            case "ui.keybinds" -> openKeybindEditor();
            case "ui.cycle_theme" -> cycleTheme();
            case "ui.toggle_hud" -> {
                config = config.with(config.reduceMotion(), config.textScalePct(),
                        config.railExpanded(), config.hintPinned(),
                        !config.hudVisible(), config.mouseSwapButtons(),
                        config.theme());
                saveConfig();
            }
            case "ui.reduce_motion" -> {
                config = config.with(!config.reduceMotion(), config.textScalePct(),
                        config.railExpanded(), config.hintPinned(),
                        config.hudVisible(), config.mouseSwapButtons(),
                        config.theme());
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
            // #167 UI5b (§32.9's help panel): the help-mode toggle
            // (F1 or menu row), the tour replay, the tip list, the
            // cheat sheet and the docs link.
            case DefaultKeybinds.HELP_MODE -> toggleHelpMode();
            case "ui.tour" -> replayTour();
            case "ui.tips" -> openTips();
            case "ui.cheat_sheet" -> openCheatSheet();
            case "ui.docs" -> openDocs();
            // #151: undo/clipboard/paste/delete carry real behavior
            // (command channel + C2S op path); the palette bind opens
            // the command palette (#163 UI3b — it used to focus the
            // panel layer's search field, still reachable by click/Tab).
            // Redo stays pending until M9 (§22.2), confirm until the
            // UI4 large-edit dialog — feedback, never silence.
            case DefaultKeybinds.UNDO -> undoSelection();
            case DefaultKeybinds.REDO -> setStatus("delta.ui.status.redo_pending");
            case DefaultKeybinds.COPY -> clipboardCommand(true);
            case DefaultKeybinds.CUT -> clipboardCommand(false);
            case DefaultKeybinds.PASTE -> pasteAtCursor();
            case DefaultKeybinds.DELETE -> deleteSelection();
            case DefaultKeybinds.DESELECT -> deselectAll();
            case DefaultKeybinds.CONFIRM -> setStatus("delta.ui.status.confirm");
            case DefaultKeybinds.PALETTE -> openCommandPalette();
            // #164: palette/menu routes land here — the raw hold key is
            // intercepted in keyPressed before the router sees it.
            case DefaultKeybinds.QUICK_MENU -> toggleQuickMenu();
            case "ui.op.fill" -> selectTool("fill");
            case "ui.op.replace" -> selectTool("replace");
            case "ui.op.move" -> selectTool("move");
            default -> {
                // Rows without an action are not routed.
            }
        }
    }

    // ------------------------------------------------------------------
    // UI2 tool wiring (#151)
    // ------------------------------------------------------------------

    /** The delete op's fill target (§32.6: delete = an air fill). */
    private static final BlockDescriptor AIR = BlockDescriptor.of("minecraft:air");

    /** The open shell instance, for the world-pass move gizmo. */
    public static EditorShellScreen openShell() {
        return openShell;
    }

    /**
     * The selection the move gizmo draws and hit-tests, or null when
     * the move tool is not active (the world pass reads this per frame).
     */
    public Selection moveGizmoSelection() {
        if (session == null || !"move".equals(session.activeToolId())) {
            return null;
        }
        return session.toolState().selection().boundingBox().orElse(null);
    }

    /** The block palette, built at init from the registry (§32.7). */
    public PaletteModel palette() {
        return palette;
    }

    // --- PanelHost (#151 UI2: the dock panel content layer) ---

    /**
     * A palette row was activated (§32.7): record the use, then apply
     * the block to the active tool's slot — the replace tool's to-slot,
     * the fill target otherwise. The panel shows the result and the
     * preview reseeds; the row activation is the feedback.
     */
    @Override
    public void onPaletteEntryPicked(String entryId) {
        BlockDescriptor desc = BlockDescriptor.of(entryId);
        palette.recordUse(entryId);
        ToolState state = session.toolState();
        if ("replace".equals(session.activeToolId())) {
            state.selectReplaceTarget(desc);
        } else {
            state.selectFillTarget(desc);
        }
        syncPreviewOp();
        session.hintSuccess();
    }

    /**
     * The eyedropper button (§32.7): pick the block under the last
     * cursor position. Fill slot: the picked block becomes the target.
     * Replace slot: the picked block becomes the FROM mask (the block
     * being replaced); with no mask yet it seeds both slots.
     */
    @Override
    public void onEyedropper(String targetSlot) {
        Minecraft mc = Minecraft.getInstance();
        Optional<BlockPos> hit = CursorPick.pickAtMouse(mc, mx, my,
                width, height);
        if (hit.isEmpty()) {
            setStatus("delta.ui.status.pick_no_target");
            return;
        }
        BlockDescriptor desc = BlockStateResolver
                .descriptorOf(mc.level.getBlockState(hit.get()));
        ToolState state = session.toolState();
        if (PanelHost.SLOT_REPLACE.equals(targetSlot)) {
            ReplaceSettings current = state.replace();
            if (current == null) {
                state.selectReplaceTarget(desc);
            } else {
                state.setReplace(new ReplaceSettings(desc, current.to()));
            }
        } else {
            state.selectFillTarget(desc);
        }
        syncPreviewOp();
        session.hintSuccess();
    }

    /**
     * Jobs panel row buttons (#152 UI4, §32.7): the command channel
     * carries them — §31.14's pause is a first-class state, §21.15's
     * cancel is user-initiated cooperative cancellation.
     */
    @Override
    public void onJobPause(long requestId) {
        sendJobCommand(Commands.pause(requestId));
    }

    @Override
    public void onJobResume(long requestId) {
        sendJobCommand(Commands.resume(requestId));
    }

    @Override
    public void onJobCancel(long requestId) {
        sendJobCommand(Commands.cancel(requestId));
        // Optimistic (§31.14): the row shows Cancelling now; the job's
        // terminal record corrects it — E_CANCELLED confirms, a record
        // the cancel raced (e.g. it already completed) rewrites.
        FEED.board().markCancelling(requestId);
    }

    /** Send one job-control command through the connection. */
    private void sendJobCommand(String command) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.getConnection() == null) {
            return;
        }
        mc.getConnection().sendCommand(command);
        session.hintSuccess();
    }

    /** Undo the newest own-history entry (§32.6 undo row, §8.1). */
    private void undoSelection() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.getConnection() == null) {
            return;
        }
        FEED.setExpectUndo(true);
        mc.getConnection().sendCommand(Commands.undo());
        session.hintSuccess();
    }

    /**
     * Copy or cut the selection (§32.6 clipboard rows) through the
     * command channel. The grammar carries ONE box — a multi-box
     * selection copies its bounding box (PR-body documented); air is
     * not copied (grammar default).
     */
    private void clipboardCommand(boolean copy) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.getConnection() == null) {
            return;
        }
        Optional<Selection> box = session.toolState().selection().boundingBox();
        if (box.isEmpty()) {
            setStatus("delta.ui.status.no_selection");
            return;
        }
        Selection sel = box.get();
        mc.getConnection().sendCommand(copy
                ? Commands.copy(sel.minX(), sel.minY(), sel.minZ(),
                        sel.maxX(), sel.maxY(), sel.maxZ())
                : Commands.cut(sel.minX(), sel.minY(), sel.minZ(),
                        sel.maxX(), sel.maxY(), sel.maxZ()));
        session.hintSuccess();
    }

    /** Paste the clipboard at the cursor pick (§32.6 paste row). */
    private void pasteAtCursor() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.getConnection() == null) {
            return;
        }
        Optional<BlockPos> hit = CursorPick.pickAtMouse(mc, mx, my, width, height);
        if (hit.isEmpty()) {
            setStatus("delta.ui.status.paste_no_target");
            return;
        }
        BlockPos pos = hit.get();
        mc.getConnection().sendCommand(Commands.paste(pos.getX(), pos.getY(),
                pos.getZ(), session.toolState().paste()));
        session.hintSuccess();
    }

    /**
     * Delete the selection (§32.6: delete = an air fill — the wire has
     * no removal op, #106's deferral; removal previews as outline +
     * counts, commits as an air-fill C2S op). Multi-box selections
     * commit as sequential single-box ops; the rate limiter may
     * refuse some (PR-body documented).
     */
    private void deleteSelection() {
        List<Selection> boxes = session.toolState().selection().all();
        if (boxes.isEmpty()) {
            setStatus("delta.ui.status.no_selection");
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }
        ToolState tools = session.toolState();
        Selection bbox = tools.selection().boundingBox().orElseThrow();
        gateConfirm("delta.ui.verb.delete", boxes, bbox,
                FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION,
                FillParameters.of(AIR).toBytes(), () -> {
                    for (Selection box : boxes) {
                        OpSender.sendFill(tools, FEED, AIR, box,
                                "delta.ui.verb.delete");
                    }
                    session.hintSuccess();
                });
    }

    /**
     * §31.2 tier M + §31.14: above the configured threshold an edit
     * confirms FIRST — the estimate round trip fills the dialog and the
     * commit runs only on the confirm press. Below it the send is
     * direct. The threshold total is the exact per-box sum (what the
     * commit sends); the ESTIMATE covers the bounding box — a
     * documented approximation consistent with the preview seeding
     * (single-box selections, the common case, are exact).
     */
    private void gateConfirm(String verbKey, List<Selection> boxes,
            Selection bbox, int operationTypeId, int operationSchemaVersion,
            byte[] parameters, Runnable commit) {
        long total = 0;
        for (Selection box : boxes) {
            total += box.volumeUpperBound();
        }
        if (total <= DeltaClientConfig.CONFIRM_THRESHOLD_BLOCKS.get()) {
            commit.run();
            return;
        }
        openConfirmDialog(verbKey, total, bbox, operationTypeId,
                operationSchemaVersion, parameters, commit);
    }

    /** Open the confirm dialog and fire the estimate request (§31.14). */
    private void openConfirmDialog(String verbKey, long totalBlocks,
            Selection estimateRegion, int operationTypeId,
            int operationSchemaVersion, byte[] parameters, Runnable commit) {
        panelContent.dismissPopups(); // the modal owns the screen
        long estimateId = OpSender.sendEstimate(estimateRegion, operationTypeId,
                operationSchemaVersion, parameters);
        FEED.registerEstimatePending(estimateId);
        pendingConfirm = new PendingConfirm(verbKey, totalBlocks, estimateId,
                commit);
        confirmEstimate = null;
        confirmEstimateFailed = false;
        confirmButtons.clear();
        confirmBodyScroll = 0;
        confirmBodyMaxScroll = 0;
    }

    /** §31.14: dismiss — Escape or the Cancel button. */
    private void closeConfirmDialog() {
        pendingConfirm = null;
        confirmEstimate = null;
        confirmEstimateFailed = false;
        confirmButtons.clear();
        confirmBodyScroll = 0;
        confirmBodyMaxScroll = 0;
        setStatus("delta.ui.status.confirm_cancelled");
    }

    /** The confirm dialog's buttons, recorded at draw (§32.13 honesty). */
    private record ConfirmButton(int x, int y, int w, int h, int action) {}

    /** The modal dialog's action ids. */
    private static final int CONFIRM_ACTION_CANCEL = 0;
    private static final int CONFIRM_ACTION_COMMIT = 1;

    /** The measuring spinner's dot phases (L74: static, zero-alloc). */
    private static final String[] DOT_PHASES = {"", ".", "..", "..."};

    /** The dialog's button row width cap. */
    private static final int CONFIRM_W = 320;

    /** The pending large-edit confirmation (#152 UI4, §31.14). */
    private record PendingConfirm(String verbKey, long blocks, long estimateId,
            Runnable commit) {}

    private PendingConfirm pendingConfirm;
    /** The server's estimate for the open dialog (null = measuring). */
    private DeltaFeedback.EditEstimate confirmEstimate;
    private boolean confirmEstimateFailed;
    private final List<ConfirmButton> confirmButtons = new ArrayList<>();
    /** The confirm dialog's body scroll: whole rows, one per wheel notch (#170). */
    private int confirmBodyScroll;
    /** The previous frame's measured body overflow in rows (the clamp source, L74 shape). */
    private int confirmBodyMaxScroll;
    /** The progress chip's rect (recorded at draw; click = Jobs floater). */
    private int[] chipRect;

    /** Deselect everything and disarm pending gestures (§32.6). */
    private void deselectAll() {
        SelectionState selection = session.toolState().selection();
        if (selection.isEmpty() && !selection.hasFirstCorner()) {
            setStatus("delta.ui.status.deselect");
            return;
        }
        selection.clear();
        selection.clearCorner();
        selectDragArmed = false;
        session.setToolStatePending(false);
        session.setGesturePending(false);
        syncSelectionVisuals();
        session.hintSuccess();
    }

    /**
     * Sync the display layer with the selection (#151): display
     * outlines = the selection's boxes; the ghost preview op follows
     * the active tool. The preview seeds from the bounding box — an
     * approximation of the per-box commit (PR-body documented).
     */
    private void syncSelectionVisuals() {
        PreviewOverlay.session().setDisplayOutlines(
                session.toolState().selection().all());
        syncPreviewOp();
    }

    /** Seed or clear the ghost preview op for the active tool. */
    private void syncPreviewOp() {
        String tool = session.activeToolId();
        Optional<Selection> bbox = session.toolState().selection().boundingBox();
        if (tool == null || bbox.isEmpty()) {
            PreviewOverlay.session().setOperation(null);
            return;
        }
        ToolState tools = session.toolState();
        if ("fill".equals(tool) && tools.fill() != null) {
            PreviewOverlay.session().setOperation(new FillPreviewOp(
                    new FillOperation(tools.fill().target(), bbox.get(), 0L)));
        } else if ("replace".equals(tool) && tools.replace() != null) {
            ReplaceSettings replace = tools.replace();
            PreviewOverlay.session().setOperation(new ReplacePreviewOp(
                    new ReplaceOperation(replace.from(), replace.to(),
                            bbox.get(), 0L)));
        } else {
            PreviewOverlay.session().setOperation(null);
        }
    }

    /**
     * A viewport click (#151): the active tool acts through the
     * cursor-ray pick. The secondary-button cancel (§32.6:4245-4249)
     * lives at the mouseClicked gate — swap-aware since #162 — so the
     * raw event must NOT be re-checked here (with swap on, raw button
     * 1 arrives as btn 0 and a raw check would mis-cancel).
     */
    private boolean handleViewportClick(double x, double y, MouseButtonEvent event) {
        // Viewport input enters through the dispatch chain (#221):
        // bound-action dispatch (placement stage) first, then the
        // active tool (tool stage). No tool active → neutral, the
        // viewport belongs to the world.
        return editDispatch.dispatch(
                EditEvent.click(event.button(), x, y, event.modifiers()));
    }

    /** The fixed-order tool registry (#227). */
    private final ToolRegistry toolRegistry = buildToolRegistry();

    private ToolRegistry buildToolRegistry() {
        ToolRegistry registry = new ToolRegistry();
        registry.register(new SelectionTool(this));
        registry.register(new FillTool(this));
        registry.register(new ReplaceTool(this));
        registry.register(new MoveTool(this));
        registry.register(new BrushTool());
        registry.register(new ShapeTool());
        registry.register(new UndoTool(this));
        registry.register(new RedoTool(this));
        return registry;
    }

    /** The tool stage of the dispatch chain: the active tool acts. */
    private ActionResult handleViewportToolClick(double x, double y, EditEvent event) {
        String toolId = session.activeToolId();
        if (toolId == null) {
            return ActionResult.NOT_HANDLED;
        }
        Optional<Tool> tool = toolRegistry.byId(toolId);
        if (tool.isEmpty()) {
            return ActionResult.NOT_HANDLED;
        }
        return tool.get().handle(event);
    }

    // --- ToolContext (#227) -------------------------------------------

    @Override
    public ToolState toolState() {
        return session.toolState();
    }

    @Override
    public void commit(String op) {
        commitToolOp(op);
    }

    @Override
    public void moveClick(EditEvent event) {
        moveGizmoClick(event.x(), event.y(), event);
    }

    @Override
    public void selectClick(EditEvent event) {
        Optional<BlockPos> hit = CursorPick.pickAtMouse(
                Minecraft.getInstance(), event.x(), event.y(), width, height);
        hit.ifPresent(pos -> selectionClick(pos, event));
    }

    @Override
    public void triggerUndo() {
        undoSelection();
    }

    @Override
    public void triggerRedo() {
        setStatus("delta.ui.status.redo_pending");
    }

    /**
     * The select tool's click (§32.6 two-corner flow): the first click
     * arms a corner and the drag gesture; the second completes the
     * pair in the modifier mode (Shift adds, Ctrl subtracts,
     * Shift+Ctrl intersects).
     */
    private void selectionClick(BlockPos pos, EditEvent event) {
        SelectionState selection = session.toolState().selection();
        if (!selection.hasFirstCorner()) {
            selection.beginCorner(pos.getX(), pos.getY(), pos.getZ());
            session.setToolStatePending(true);
            selectDragArmed = true;
            selectDragOriginX = event.x();
            selectDragOriginY = event.y();
            return;
        }
        finishCornerPair(selection, pos, event);
    }

    /** The drag gesture's release (§32.6): complete at the release pick. */
    private void finishSelectionDrag(MouseButtonEvent event) {
        SelectionState selection = session.toolState().selection();
        if (!selection.hasFirstCorner()) {
            return;
        }
        Optional<BlockPos> hit = CursorPick.pickAtMouse(Minecraft.getInstance(),
                event.x(), event.y(), width, height);
        if (hit.isPresent()) {
            finishCornerPair(selection, hit.get(),
                    EditEvent.release(event.button(), event.x(), event.y(),
                            event.modifiers()));
        }
        // A release over the sky leaves the corner pending (click-click).
    }

    /** Complete the pair at a pick, with the event's modifier mode. */
    private void finishCornerPair(SelectionState selection, BlockPos pos,
            EditEvent event) {
        ShapeSettings shapeSettings = session.toolState().shape();
        if (shapeSettings.shape() != ShapeSettings.Shape.BOX) {
            // #216: a shape drag centers on the first pick; the radius
            // is the drag distance (a bare click uses the panel default).
            int radius = dragRadius(selection, pos);
            boolean ok;
            try {
                ok = selection.addShape(shapeSettings.toSelection(
                        selection.firstCornerX(), selection.firstCornerY(),
                        selection.firstCornerZ(), radius));
            } catch (DeltaException rejected) {
                ok = false;
            }
            session.setToolStatePending(false);
            if (ok) {
                syncSelectionVisuals();
                session.hintSuccess();
            } else {
                setStatus("delta.ui.status.selection_cap");
            }
            return;
        }
        boolean ok = selection.addCornerPair(selection.firstCornerX(),
                selection.firstCornerY(), selection.firstCornerZ(),
                pos.getX(), pos.getY(), pos.getZ(),
                SelectionState.modeFor(
                        (event.modifiers() & Keybind.MOD_SHIFT) != 0,
                        (event.modifiers() & Keybind.MOD_CONTROL) != 0));
        session.setToolStatePending(false);
        if (ok) {
            syncSelectionVisuals();
            session.hintSuccess();
        } else {
            setStatus("delta.ui.status.selection_cap");
        }
    }

    /** The drag radius: integer-rounded Euclidean distance from the
     * first pick to the release pick (#216). */
    private static int dragRadius(SelectionState selection, BlockPos pos) {
        long dx = pos.getX() - selection.firstCornerX();
        long dy = pos.getY() - selection.firstCornerY();
        long dz = pos.getZ() - selection.firstCornerZ();
        return (int) Math.round(Math.sqrt(dx * dx + dy * dy + dz * dz));
    }

    /**
     * Right-button cancel (§32.6:4249 "right-click or Escape
     * cancels"): disarm the pending corner and the gesture state.
     */
    private void cancelPendingGesture() {
        SelectionState selection = session.toolState().selection();
        selection.clearCorner();
        selectDragArmed = false;
        session.setToolStatePending(false);
        session.setGesturePending(false);
        syncSelectionVisuals();
    }

    /**
     * Commit the active tool's op (§32.6 fill/replace rows): every
     * selected box is ONE sequential C2S op — the wire carries a
     * single Selection; the rate limiter may refuse some (PR-body).
     * Above the confirm threshold (§31.2 tier M) the send routes
     * through the dialog first (§31.14).
     */
    private void commitToolOp(String tool) {
        List<Selection> regions = session.toolState().selection().all();
        if (regions.isEmpty()) {
            setStatus("delta.ui.status.no_selection");
            return;
        }
        ToolState tools = session.toolState();
        Selection bbox = tools.selection().boundingBox().orElseThrow();
        if ("fill".equals(tool)) {
            if (tools.fill() == null) {
                setStatus("delta.ui.status.fill_no_target");
                return;
            }
            FillParameters parameters = FillParameters.of(tools.fill().target());
            gateConfirm("delta.ui.verb.fill", regions, bbox,
                    FillOperation.TYPE_ID, FillOperation.SCHEMA_VERSION,
                    parameters.toBytes(), () -> {
                        for (Selection region : regions) {
                            OpSender.sendFill(tools, FEED, parameters.target(),
                                    region, "delta.ui.verb.fill");
                        }
                        session.hintSuccess();
                    });
        } else {
            if (tools.replace() == null) {
                setStatus("delta.ui.status.replace_no_mask");
                return;
            }
            ReplaceParameters parameters = ReplaceParameters.of(
                    tools.replace().from(), tools.replace().to());
            gateConfirm("delta.ui.verb.replace", regions, bbox,
                    ReplaceOperation.TYPE_ID, ReplaceOperation.SCHEMA_VERSION,
                    parameters.toBytes(), () -> {
                        for (Selection region : regions) {
                            OpSender.sendReplace(tools, FEED, parameters.from(),
                                    parameters.to(), region, "delta.ui.verb.replace");
                        }
                        session.hintSuccess();
                    });
        }
    }

    /**
     * A viewport click while the move tool is active: hit-test the
     * gizmo's arrow tips in screen space — click nudges +1 along the
     * axis, Shift+click nudges −1. A miss is a no-op (§32.11: never a
     * hidden gesture, never a guess).
     */
    private void moveGizmoClick(double x, double y, EditEvent event) {
        Optional<Selection> bbox = session.toolState().selection().boundingBox();
        if (bbox.isEmpty()) {
            setStatus("delta.ui.status.no_selection");
            return;
        }
        boolean shift = (event.modifiers() & Keybind.MOD_SHIFT) != 0;
        Optional<String> axis = MoveGizmo.hitAxis(Minecraft.getInstance(),
                bbox.get(), x, y, shift);
        if (axis.isEmpty()) {
            return;
        }
        String hit = axis.get();
        long sign = hit.charAt(0) == '-' ? -1L : 1L;
        long dx = hit.charAt(1) == 'X' ? sign : 0;
        long dy = hit.charAt(1) == 'Y' ? sign : 0;
        long dz = hit.charAt(1) == 'Z' ? sign : 0;
        applyNudge(dx, dy, dz);
    }

    /**
     * Translate the whole selection (gizmo clicks, arrow keys — §32.6
     * move rows). Snap-to-grid snaps the bounding box's min corner to
     * the 16-block section grid first; one delta moves every box,
     * keeping the inter-box geometry.
     */
    private void applyNudge(long dx, long dy, long dz) {
        if (dx == 0 && dy == 0 && dz == 0) {
            return;
        }
        SelectionState selection = session.toolState().selection();
        if (session.toolState().move().snapToGrid()) {
            Optional<Selection> bbox = selection.boundingBox();
            if (bbox.isPresent()) {
                Selection box = bbox.get();
                MoveSettings move = session.toolState().move();
                dx += move.snap(box.minX()) - box.minX();
                dy += move.snap(box.minY()) - box.minY();
                dz += move.snap(box.minZ()) - box.minZ();
            }
        }
        if (!selection.translate(dx, dy, dz)) {
            setStatus("delta.ui.status.selection_cap");
            return;
        }
        syncSelectionVisuals();
        session.hintSuccess();
    }

    /**
     * Camera-relative arrow nudge (§32.6 move row): the arrow maps to
     * a cardinal XZ direction snapped to the camera yaw — UP is
     * "away, facing-direction". {@code {dx, dz}} or null for other
     * keys. Y has no key in P0 (the gizmo arrows own it).
     */
    private long[] arrowNudge(int key) {
        int idx;
        if (key == KEY_UP) {
            idx = yawCardinal();
        } else if (key == KEY_RIGHT) {
            idx = (yawCardinal() + 1) % 4;
        } else if (key == KEY_DOWN) {
            idx = (yawCardinal() + 2) % 4;
        } else if (key == KEY_LEFT) {
            idx = (yawCardinal() + 3) % 4;
        } else {
            return null;
        }
        return switch (idx) {
            case 0 -> new long[] {0, 1}; // +Z
            case 1 -> new long[] {-1, 0}; // -X
            case 2 -> new long[] {0, -1}; // -Z
            default -> new long[] {1, 0}; // +X
        };
    }

    /** The camera yaw snapped to the nearest 90° cardinal (0..3). */
    private static int yawCardinal() {
        float yaw = Minecraft.getInstance().gameRenderer.getMainCamera().yRot();
        double normalized = ((yaw % 360) + 360) % 360;
        return (int) Math.round(normalized / 90.0) % 4;
    }

    /**
     * Fold the feedback queue into the UI (#151, §32.12): rejections
     * push toasts; the newest status event composes into the status
     * line. Main thread only (render pass) — the queue is thread-safe,
     * the feed is not.
     */
    private void drainFeedback() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || FEED == null) {
            return;
        }
        long now = System.nanoTime();
        for (FeedbackFeed.Toast toast : FEED.drain(mc.player.getUUID())) {
            Component message = Component.translatable(toast.messageKey());
            toasts.add(new ToastView(
                    message.getString(),
                    toast.hintKey() == null ? null
                            : Component.translatable(toast.hintKey()).getString(),
                    toast.codeName(), now + TOAST_TTL_NS));
            // §32.13: rejection toasts ARE the error announcements.
            narrate(message);
        }
        while (toasts.size() > MAX_TOASTS) {
            toasts.remove(0); // the oldest goes first
        }
        FeedbackFeed.Status status = FEED.takeStatus();
        if (status != null) {
            Component composed = composeStatus(status);
            setStatusComponent(composed);
            // §32.13: job results announce through the narrator too.
            narrate(composed);
        }
        // #152 UI4: the estimate round trip feeds the confirm dialog —
        // its rejection routes to the dialog in place, never the toast
        // stack (§31.14). Stale estimates (dialog closed first) drop.
        DeltaFeedback.EditEstimate estimate = FEED.takeEstimate();
        if (estimate != null && pendingConfirm != null
                && estimate.requestId() == pendingConfirm.estimateId()) {
            confirmEstimate = estimate;
        }
        FeedbackFeed.EstimateRejection rejection = FEED.takeEstimateRejection();
        if (rejection != null && pendingConfirm != null
                && rejection.requestId() == pendingConfirm.estimateId()) {
            confirmEstimateFailed = true;
        }
    }

    /**
     * Compose a feed status into the status line: numbers are
     * locale-formatted Strings (§22.7 — vanilla renders translatable
     * arguments with plain toString, the PreviewOverlay HUD precedent);
     * verb labels resolve through delta.ui.verb.*.
     */
    private Component composeStatus(FeedbackFeed.Status status) {
        List<Object> args = status.args();
        return switch (status.key()) {
            case "delta.ui.status.op_accepted", "delta.ui.status.op_done",
                 "delta.ui.status.undone" ->
                    Component.translatable(status.key(), translatableArg(args.get(0)),
                            formatCount((Long) args.get(1)));
            case "delta.ui.status.command_done" ->
                    Component.translatable(status.key(), formatCount((Long) args.get(0)));
            case "delta.ui.status.clipboard_saved" ->
                    Component.translatable(status.key(), verbLabel(args.get(0)),
                            formatCount((Long) args.get(1)),
                            coordinate((Long) args.get(2)),
                            coordinate((Long) args.get(3)),
                            coordinate((Long) args.get(4)));
            case "delta.ui.status.clipboard_empty" ->
                    Component.translatable(status.key(), verbLabel(args.get(0)));
            default -> Component.translatable(status.key());
        };
    }

    /** A pending verb label key → its translated name (empty → blank). */
    private static Component translatableArg(Object label) {
        String key = (String) label;
        return key.isEmpty() ? Component.literal("") : Component.translatable(key);
    }

    /** The server's raw clipboard action word → the verb label. */
    private static Component verbLabel(Object action) {
        String word = String.valueOf(action);
        return switch (word) {
            case "copy", "cut", "paste" ->
                    Component.translatable("delta.ui.verb." + word);
            default -> Component.literal(word);
        };
    }

    /** A raw coordinate — no grouping: "(1,234, …)" would read wrong. */
    private static String coordinate(long value) {
        return String.valueOf(value);
    }

    /** Locale-formatted count (§22.7; the PreviewOverlay HUD precedent). */
    private static String formatCount(long count) {
        String tag = Minecraft.getInstance().getLanguageManager().getSelected();
        return NumberFormat.getInstance(Locale.forLanguageTag(tag.replace('_', '-')))
                .format(count);
    }

    /**
     * The toast stack (§32.12): rejections as message + hint + code,
     * stacked top-right below the top bar, TTL'd, oldest dropped.
     */
    private void drawToasts(GuiGraphics gui) {
        if (toasts.isEmpty()) {
            return;
        }
        long now = System.nanoTime();
        toasts.removeIf(toast -> now > toast.untilNs());
        if (toasts.isEmpty()) {
            return;
        }
        TokenTheme.Colors c = theme.colors();
        TokenTheme.Spacing s = theme.spacing();
        int y = layTopH + s.pad8();
        for (ToastView toast : toasts) {
            int textW = textWidth(toast.message());
            int hintW = toast.hint() == null ? 0 : textWidth(toast.hint());
            int codeW = toast.codeName() == null ? 0
                    : textWidth("[" + toast.codeName() + "]");
            int boxW = Math.max(textW, Math.max(hintW, codeW)) + 2 * s.pad8();
            int lines = 1 + (toast.hint() == null ? 0 : 1)
                    + (toast.codeName() == null ? 0 : 1);
            int boxH = lines * textLineH() + 2 * s.pad4();
            int boxX = width - s.pad8() - boxW;
            gui.fill(boxX, y, boxX + boxW, y + boxH, withAlpha(c.surface0(), 90));
            gui.renderOutline(boxX, y, boxW, boxH, c.border());
            int ty = y + s.pad4();
            drawText(toast.message(), boxX + s.pad8(), ty,
                    c.textPrimary());
            ty += textLineH();
            if (toast.hint() != null) {
                drawText(toast.hint(), boxX + s.pad8(), ty,
                        c.textSecondary());
                ty += textLineH();
            }
            if (toast.codeName() != null) {
                drawText("[" + toast.codeName() + "]",
                        boxX + s.pad8(), ty, c.textSecondary()); // body text (#200)
            }
            y += boxH + s.pad4();
        }
    }

    /**
     * The size readout near the cursor (§32.6:4245 "size is shown near
     * the cursor") while a first corner is pending: the live
     * corner-to-cursor box joins the display outlines, and the
     * dimensions ride beside the mouse. Change-detected — the outline
     * list is only re-set when the pick moves (L74).
     */
    private void drawSelectionReadout(GuiGraphics gui, int mouseX, int mouseY) {
        SelectionState selection = session.toolState().selection();
        boolean live = "select".equals(session.activeToolId())
                && selection.hasFirstCorner()
                && mouseX >= layRailW && mouseX < layDockX
                && mouseY >= layTopH && mouseY < layBodyBottom;
        Optional<BlockPos> hit = live
                ? CursorPick.pickAtMouse(Minecraft.getInstance(), mouseX, mouseY,
                        width, height)
                : Optional.empty();
        if (hit.isEmpty()) {
            clearLivePreview();
            return;
        }
        BlockPos p = hit.get();
        long x1 = selection.firstCornerX();
        long y1 = selection.firstCornerY();
        long z1 = selection.firstCornerZ();
        long x2 = p.getX();
        long y2 = p.getY();
        long z2 = p.getZ();
        ShapeSettings shapeSettings = session.toolState().shape();
        boolean shapeMode = shapeSettings.shape() != ShapeSettings.Shape.BOX;
        if (x1 != livePreviewX1 || y1 != livePreviewY1 || z1 != livePreviewZ1
                || x2 != livePreviewX2 || y2 != livePreviewY2 || z2 != livePreviewZ2) {
            livePreviewX1 = x1;
            livePreviewY1 = y1;
            livePreviewZ1 = z1;
            livePreviewX2 = x2;
            livePreviewY2 = y2;
            livePreviewZ2 = z2;
            List<Selection> outlines = new ArrayList<>(selection.all());
            if (shapeMode) {
                // The shape's bounding box is the live outline; the
                // committed region is the exact shape (#216).
                Selection liveSelection = shapeSettings.toSelection(x1, y1, z1,
                        dragRadius(selection, p));
                outlines.add(Selection.box(liveSelection.minX(),
                        liveSelection.minY(), liveSelection.minZ(),
                        liveSelection.maxX(), liveSelection.maxY(),
                        liveSelection.maxZ()));
            } else {
                outlines.add(Selection.box(
                        Math.min(x1, x2), Math.min(y1, y2), Math.min(z1, z2),
                        Math.max(x1, x2), Math.max(y1, y2), Math.max(z1, z2)));
            }
            PreviewOverlay.session().setDisplayOutlines(outlines);
        }
        Component text = shapeMode
                ? Component.translatable("delta.ui.status.selection_shape",
                        Component.translatable("delta.ui.shape."
                                + shapeSettings.shape().name().toLowerCase()),
                        formatCount(dragRadius(selection, p)))
                : Component.translatable("delta.ui.status.selection_size",
                        formatCount(Math.abs(x2 - x1) + 1),
                        formatCount(Math.abs(y2 - y1) + 1),
                        formatCount(Math.abs(z2 - z1) + 1));
        drawTextBackdrop(text, mouseX + 12,
                mouseY - textLineH() - 4, theme.colors().textPrimary(),
                theme.colors().surface0());
    }

    /** Drop the live corner-preview outline (nothing pending). */
    private void clearLivePreview() {
        if (livePreviewX1 != Long.MIN_VALUE) {
            livePreviewX1 = Long.MIN_VALUE;
            PreviewOverlay.session().setDisplayOutlines(
                    session.toolState().selection().all());
        }
    }

    private void selectTool(String toolId) {
        session.setActiveToolId(toolId);
        focus.focus("tool:" + toolId);
        // Display outlines and the preview op follow the tool (#151).
        syncSelectionVisuals();
        firstUseHint(toolId);
        // §32.13: a tool change announces through the narrator (#168).
        ShellTools.byId(toolId).ifPresent(
                t -> narrate(Component.translatable(t.labelKey())));
    }

    private void toggleRail() {
        config = config.with(config.reduceMotion(), config.textScalePct(),
                !config.railExpanded(), config.hintPinned(), config.hudVisible(),
                config.mouseSwapButtons(), config.theme());
        saveConfig();
    }

    private void cycleTheme() {
        List<String> bundled = ThemeStore.BUNDLED_THEMES;
        int idx = bundled.indexOf(config.theme());
        String next = bundled.get((idx + 1) % bundled.size());
        config = config.with(config.reduceMotion(), config.textScalePct(),
                config.railExpanded(), config.hintPinned(), config.hudVisible(),
                config.mouseSwapButtons(), next);
        saveConfig();
        refreshTheme(next); // #168: ONE theme path — also rebuilds panels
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
        refreshTheme(config.theme()); // #168: ONE theme path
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
        if (inHitRect(x, y, settingsCloseX, settingsCloseY, textWidth("x"),
                textLineH())) {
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
                            config.mouseSwapButtons(), config.theme());
                    session.hintFade().setPinned(config.hintPinned());
                    saveConfig();
                }
                case "mouse_swap" -> {
                    config = config.with(config.reduceMotion(),
                            config.textScalePct(), config.railExpanded(),
                            config.hintPinned(), config.hudVisible(),
                            !config.mouseSwapButtons(), config.theme());
                    saveConfig();
                    setStatus("delta.ui.status.mouse_swap");
                }
                // #164: the invocation mode cycles hold ↔ toggle and
                // persists (§32.3 :4495 "hold-to-open interactions
                // always have a toggle alternative"). The row redraws
                // with the new value — that IS the feedback.
                case "quick_menu_mode" -> {
                    config = config.withQuickMenuMode(
                            ShellConfig.QM_MODE_TOGGLE.equals(config.quickMenuMode())
                                    ? ShellConfig.QM_MODE_HOLD
                                    : ShellConfig.QM_MODE_TOGGLE);
                    saveConfig();
                }
                // Auto-entry in creative (§32.3 mode table "Entry: a
                // toggle key, or automatically in creative when
                // configured"). The row redraws with the new value —
                // that IS the feedback.
                case "editor_auto" -> {
                    config = config.withEditorAutoCreative(
                            !config.editorAutoCreative());
                    saveConfig();
                }
                case "keybinds" -> {
                    settingsOpen = false;
                    openKeybindEditor();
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
                config.hintPinned(), config.hudVisible(), config.mouseSwapButtons(),
                config.theme());
        // #168: re-derive the scaled theme — layout reflows live, the
        // glyph seam scales by the same factor. No re-open needed.
        refreshTheme(config.theme());
        saveConfig();
    }

    // ------------------------------------------------------------------
    // Keybind editor input + persistence (#162)
    // ------------------------------------------------------------------

    /** The swap-aware primary/secondary mapping for a raw GLFW button. */
    private int swapButton(int raw) {
        return config.mouseSwapButtons() ? 1 - raw : raw;
    }

    private void handleKeybindEditorClick(double x, double y,
            MouseButtonEvent event) {
        KeybindEditorModel model = kbModel;
        if (model != null && model.capturing() != null) {
            // Any press during capture becomes the candidate bind —
            // the mouse button (perceived position, swap-aware)
            // included: the scope promises "key OR mouse press".
            applyCaptureOutcome(model.capture(swapButton(event.button()),
                    event.modifiers()));
            return;
        }
        if (x < kbBoxX || x >= kbBoxX + kbBoxW || y < kbBoxY
                || y >= kbBoxY + kbBoxH) {
            keybindEditorOpen = false; // outside the box closes (§32.13)
            return;
        }
        if (inHitRect(x, y, kbCloseX, kbCloseY, textWidth("x"), textLineH())) {
            keybindEditorOpen = false;
            return;
        }
        for (KbButton b : kbButtons) {
            if (x >= b.x() && x < b.x() + b.w() && y >= b.y()
                    && y < b.y() + b.h()) {
                activateKbButton(b.id());
                return;
            }
        }
        for (KbRow r : kbRows) {
            if (x >= r.x() && x < r.x() + r.w() && y >= r.y()
                    && y < r.y() + r.h()) {
                kbStop = 1 + indexOfDrawnRow(r.actionId());
                kbModel.startCapture(r.actionId()); // press-to-capture
                return;
            }
        }
    }

    private int indexOfDrawnRow(String actionId) {
        List<KeybindEditorModel.Entry> rows = kbModel.filtered();
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).actionId().equals(actionId)) {
                return i;
            }
        }
        return 0;
    }

    private void activateKbButton(int id) {
        switch (id) {
            case KB_BTN_RESET_KEY -> {
                String action = selectedKbAction();
                if (action != null
                        && config.keybindOverrides().containsKey(action)) {
                    kbModel.reset(action);
                    applyKeybindOverrides();
                    setStatus("delta.ui.status.keybind_reset");
                }
            }
            case KB_BTN_RESET_ALL -> {
                kbModel.resetAll();
                applyKeybindOverrides();
                setStatus("delta.ui.status.keybind_reset_all");
            }
            case KB_BTN_EXPORT -> exportKeybinds();
            case KB_BTN_IMPORT -> importKeybinds();
            default -> {
            }
        }
    }

    /** The actionId of the focused row, or null (search/footer focus). */
    private String selectedKbAction() {
        if (kbModel == null) {
            return null;
        }
        List<KeybindEditorModel.Entry> rows = kbModel.filtered();
        if (kbStop >= 1 && kbStop <= rows.size()) {
            return rows.get(kbStop - 1).actionId();
        }
        return null;
    }

    /**
     * The editor's key routing (#162). Capture first: any key press
     * becomes the new bind of the capturing row. Otherwise keyboard
     * navigation: Tab wraps, arrows walk, Enter/Space activates,
     * Backspace edits the search field.
     */
    private boolean handleKeybindEditorKey(KeyEvent event) {
        KeybindEditorModel model = kbModel;
        if (model == null) {
            keybindEditorOpen = false;
            return true;
        }
        int key = event.key();
        if (model.capturing() != null) {
            applyCaptureOutcome(model.capture(key, event.modifiers()));
            return true;
        }
        List<KeybindEditorModel.Entry> rows = model.filtered();
        int stopCount = 1 + rows.size() + KB_BTN_COUNT;
        switch (key) {
            case KEY_BACKSPACE -> {
                if (kbStop == 0 && kbSearch.length() > 0) {
                    kbSearch.deleteCharAt(kbSearch.length() - 1);
                    kbScroll = 0;
                }
            }
            case KEY_TAB -> {
                boolean back = (event.modifiers() & Keybind.MOD_SHIFT) != 0;
                kbStop = (back ? kbStop + stopCount - 1 : kbStop + 1) % stopCount;
                scrollKbStopIntoView(rows.size());
            }
            case KEY_UP -> {
                if (kbStop >= 1 && kbStop <= rows.size()) {
                    kbStop = Math.max(1, kbStop - 1);
                } else if (kbStop > rows.size()) {
                    kbStop = rows.size();
                }
                scrollKbStopIntoView(rows.size());
            }
            case KEY_DOWN -> {
                if (kbStop >= 1 && kbStop <= rows.size()) {
                    kbStop = Math.min(rows.size(), kbStop + 1);
                } else if (kbStop == 0 && rows.size() > 0) {
                    kbStop = 1;
                }
                scrollKbStopIntoView(rows.size());
            }
            case KEY_ENTER, 32 -> {
                if (kbStop == 0 && rows.size() > 0) {
                    kbStop = 1;
                    scrollKbStopIntoView(rows.size());
                } else if (kbStop <= rows.size()) {
                    model.startCapture(rows.get(kbStop - 1).actionId());
                } else {
                    activateKbButton(kbStop - 1 - rows.size());
                }
            }
            default -> {
            }
        }
        return true;
    }

    /** Keep the focused stop inside the visible window (recomputes scroll). */
    private void scrollKbStopIntoView(int rowCount) {
        // The window the last draw used (#172) — never the constant.
        int visible = Math.min(kbVisible, Math.max(rowCount, 1));
        int maxScroll = Math.max(0, rowCount - visible);
        if (kbStop >= 1 && kbStop <= rowCount) {
            int r = kbStop - 1;
            if (r < kbScroll) {
                kbScroll = r;
            } else if (r >= kbScroll + visible) {
                kbScroll = r - visible + 1;
            }
        }
        kbScroll = clamp(kbScroll, 0, maxScroll);
    }

    /** The shared capture-outcome handling: commit, refuse or retry. */
    private void applyCaptureOutcome(KeybindEditorModel.CaptureOutcome outcome) {
        switch (outcome) {
            case COMMITTED -> {
                applyKeybindOverrides();
                setStatus("delta.ui.status.keybind_saved");
            }
            case REJECTED_CLASH -> setStatusComponent(Component.translatable(
                    "delta.ui.status.keybind_not_applied",
                    clashNames(kbModel.lastOutcomeClashes())));
            case NOT_A_KEY -> setStatus("delta.ui.status.keybind_multi_modifier");
            case IDLE -> {
            }
        }
    }

    /**
     * Persist the overrides and rebuild the router — a replaced bind
     * takes effect immediately (§32.11); KeybindRouter has no
     * unregister, so a fresh instance is the honest swap.
     */
    private void applyKeybindOverrides() {
        config = config.withKeybinds(kbModel.overrides());
        saveConfig();
        router = new KeybindRouter();
        registerRouter();
    }

    /** §32.16: the editor exports its own data-only file (layout ≠ binds). */
    private void exportKeybinds() {
        try {
            Files.writeString(keybindsFile(), kbModel.exportJson(),
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING);
            setStatus("delta.ui.status.keybind_export_done");
        } catch (IOException | RuntimeException e) {
            DeltaMod.LOGGER.warn("Delta keybind export failed", e);
            setStatus("delta.ui.status.keybind_export_failed");
        }
    }

    /**
     * Import from the same file the export wrote. §32.16: codec
     * fallbacks are REJECTED (an import that silently drops binds is a
     * lie), as is an internally-clashing override set.
     */
    private void importKeybinds() {
        String json;
        try {
            json = Files.readString(keybindsFile());
        } catch (IOException | RuntimeException e) {
            DeltaMod.LOGGER.warn("Delta keybind import failed: no file", e);
            setStatus("delta.ui.status.keybind_import_failed");
            return;
        }
        KeybindCodec.Result r = KeybindCodec.parse(json);
        if (r.fellBack()) {
            DeltaMod.LOGGER.warn("Delta keybind import: codec fell back ({})",
                    r.reason());
            setStatus("delta.ui.status.keybind_import_failed");
            return;
        }
        if (KeybindEditorModel.hasInternalClash(r.overrides())) {
            DeltaMod.LOGGER.warn("Delta keybind import: internally clashing set");
            setStatus("delta.ui.status.keybind_import_failed");
            return;
        }
        kbModel = new KeybindEditorModel(r.overrides(), kbVanilla);
        applyKeybindOverrides();
        kbStop = 0;
        kbScroll = 0;
        setStatus("delta.ui.status.keybind_import_done");
    }

    /** The standalone export path, sibling to the shell config file. */
    private Path keybindsFile() {
        return configFile.resolveSibling(configFile.getFileName().toString()
                .replace("-shell.json", "-keybinds-export.json"));
    }

    /**
     * DEV-ONLY capture-lane seed (#162): opens the editor with a seeded
     * override set — COPY rebound clean, PASTE colliding with the Fill
     * default — so the local UI capture proves the modal, rows, markers
     * and conflict slot. NEVER called from a release path; NEVER saves
     * config. Mirrors {@code seedUi4CaptureState}.
     */
    public void seedKeybindEditorCaptureState() {
        if (session == null) {
            return;
        }
        kbVanilla = harvestVanillaByCode();
        Map<String, Keybind> seeded = new LinkedHashMap<>();
        seeded.put(DefaultKeybinds.COPY,
                new Keybind(DefaultKeybinds.COPY, 71,
                        Keybind.MOD_CONTROL_OR_COMMAND_NAME));
        seeded.put(DefaultKeybinds.PASTE,
                new Keybind(DefaultKeybinds.PASTE, 70, Keybind.MOD_NONE_NAME));
        kbModel = new KeybindEditorModel(seeded, kbVanilla);
        keybindEditorOpen = true;
        kbStop = 0;
        kbScroll = 0;
        kbSearch.setLength(0);
    }

    /**
     * DEV-ONLY capture-lane seed (#164): composites the settings modal
     * BELOW and the quick menu ABOVE in TOGGLE mode. The mode's
     * centered box + first-row selection are cursor-independent (the
     * lane has no mouse, and render() tracks the real cursor every
     * frame), so the crop is deterministic; runtime mutual exclusion
     * means only one modal is ever open — the seed proves both
     * renderings (the height-driven settings window with the mode
     * row, and the quick menu) in one capture. The hold-mode anchor
     * and release semantics are covered by QuickMenuModelTest. NEVER
     * called from a release path; NEVER saves config. Mirrors
     * {@code seedKeybindEditorCaptureState}.
     */
    public void seedQuickMenuCaptureState() {
        if (session == null) {
            return;
        }
        settingsOpen = true;
        settingsScroll = 0;
        qmModel = new QuickMenuModel(QuickMenuModel.Mode.TOGGLE,
                buildQuickMenuEntries());
        qmModel.press();
        quickMenuOpen = true;
        qmScroll = 0;
        qmLastSel = -1;
    }

    // ------------------------------------------------------------------
    // Onboarding (#166 UI5a, §32.9 "the UI teaches itself")
    // ------------------------------------------------------------------

    /**
     * §32.9 :4377-4378 safe practice (#166): the one-time tip
     * suggesting a creative test world — ONE status line (the status
     * channel is transient by design; showing it IS the dismissal),
     * persisted so it never repeats. Eligible only after the overlay
     * is done.
     */
    private void maybeShowOnboardingTip() {
        if (onboarding != null && onboarding.shouldShowTip()) {
            onboarding.dismissTip();
            persistOnboarding();
            setStatus("delta.ui.onboarding.tip.sandbox");
        }
    }

    /** #166: persist onboarding transitions (rare user actions only). */
    private void persistOnboarding() {
        if (onboarding != null) {
            config = config.withOnboarding(onboarding.toState());
            saveConfig();
        }
    }

    /** One overlay control (#166): 0 skip, 1 back, 2 next/finish. */
    private void onboardingAction(int id) {
        switch (id) {
            case 0 -> onboarding.skip();
            case 1 -> onboarding.back();
            default -> onboarding.next();
        }
        if (!onboarding.isOpen()) {
            // Done or skipped: the state is persistent — save it, and
            // the tip becomes eligible exactly once.
            persistOnboarding();
            maybeShowOnboardingTip();
        }
    }

    /**
     * §32.9 learning-by-doing (#166): the first time a tool is chosen,
     * a one-line hint explains its first action — the tool's existing
     * description key (translated, one hint-bar line by construction;
     * no new strings, no wall of text). Once per tool, persisted.
     */
    private void firstUseHint(String toolId) {
        if (onboarding == null || !onboarding.firstUse(toolId)) {
            return;
        }
        ShellTools.ToolDef tool = ShellTools.byId(toolId).orElse(null);
        if (tool == null) {
            return;
        }
        onboarding.markSeen(toolId);
        persistOnboarding();
        setStatus(tool.descriptionKey());
    }

    /**
     * DEV-ONLY capture hook (#166): close the first-launch overlay
     * WITHOUT persisting — the lanes seed the presentation they prove,
     * not the onboarding; the config file is never touched (the next
     * run still sees a fresh state).
     */
    public void closeOnboardingForCapture() {
        if (onboarding != null) {
            onboarding.skip();
        }
    }

    /**
     * DEV-ONLY capture hook (#166): force the first-launch overlay
     * open at the "tool" step — a FRESH model regardless of any
     * persisted state (the lanes must be deterministic; the config
     * file is NEVER written). Mirrors the other seeds' contract.
     */
    public void seedOnboardingCaptureState() {
        onboarding = new OnboardingModel(OnboardingState.fresh());
        onboarding.open();
        onboarding.next(); // step 2: "tool" — the rail highlight.
    }

    // ------------------------------------------------------------------
    // Help panel (#167 UI5b, §32.9): cheat sheet, tips, tour replay,
    // docs link and help mode's hover tooltip.
    // ------------------------------------------------------------------

    /**
     * #167 (§32.9 item 4 "help mode explains every control in plain
     * language"): toggle the hover-explanation mode — persisted
     * additive config, status feedback, zero chrome while off.
     */
    private void toggleHelpMode() {
        config = config.withHelpMode(!config.helpMode());
        saveConfig();
        setStatus(config.helpMode()
                ? "delta.ui.status.help_mode_on"
                : "delta.ui.status.help_mode_off");
    }

    /** #167: the cheat-sheet view — every action, label + live bind. */
    private void openCheatSheet() {
        openHelpModal("delta.ui.help.cheat_sheet_title",
                HelpModel.cheatSheet(EditorShellScreen::labelOf,
                        this::shortcutDisplay));
    }

    /**
     * #167: the tip list — HelpModel's curated keys resolved and
     * wrapped ONCE here (L74: the draw path renders pre-resolved
     * rows; a wrapped tip becomes one Row per display line).
     */
    private void openTips() {
        int innerW = Math.min(HELP_W, width - 2 * theme.spacing().pad16())
                - 2 * theme.spacing().pad8();
        List<HelpModel.Row> tips = new ArrayList<>();
        for (HelpModel.Row tip : HelpModel.tips()) {
            String text = Component.translatable(tip.text()).getString();
            if (tip.header()) {
                tips.add(new HelpModel.Row(text, null, true));
                continue;
            }
            for (String line : wrapBody(text, innerW)) {
                tips.add(new HelpModel.Row(line, null, false));
            }
        }
        openHelpModal("delta.ui.help.tips_title", tips);
    }

    /** #167: open the help modal — the one-modal-at-a-time rule (#163). */
    private void openHelpModal(String titleKey, List<HelpModel.Row> rows) {
        panelContent.dismissPopups(); // the modal owns the screen (#152 precedent)
        openMenu = -1;
        commandPaletteOpen = false;
        keybindEditorOpen = false;
        settingsOpen = false;
        helpTitleKey = titleKey;
        helpRows = rows;
        helpScroll = 0;
        helpModalOpen = true;
    }

    private void closeHelpModal() {
        helpModalOpen = false;
    }

    /**
     * #167 (§32.9's help panel "interactive tour"): replay the
     * first-launch overlay — {@link OnboardingModel#replay()} bypasses
     * the overlayDone gate; the replay never changes persisted state.
     */
    private void replayTour() {
        if (onboarding == null || !onboarding.replay()) {
            return;
        }
        panelContent.dismissPopups();
        helpModalOpen = false;
        settingsOpen = false;
        keybindEditorOpen = false;
        commandPaletteOpen = false;
        openMenu = -1;
    }

    /**
     * #167 (§32.9's help panel "link to the docs"): the repo docs tree
     * in the platform browser (§32.12 "open in browser" precedent);
     * with no browser path the status names the URL — never silence.
     */
    private void openDocs() {
        try {
            if (Desktop.isDesktopSupported()
                    && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI.create(HelpModel.DOCS_URL));
                setStatus("delta.ui.status.docs_opened");
            } else {
                setStatusComponent(Component.literal(HelpModel.DOCS_URL));
            }
        } catch (IOException | UnsupportedOperationException e) {
            setStatusComponent(Component.literal(HelpModel.DOCS_URL));
        }
    }

    /**
     * The help modal (#167): height-driven like settings (#172 lesson) —
     * rows fit what is left and the wheel pans; ANY press or Escape
     * closes it (read-only).
     */
    private void drawHelpModal(GuiGraphics gui, int w, int h) {
        TokenTheme.Colors c = theme.colors();
        TokenTheme.Spacing s = theme.spacing();
        int rowH = s.rowHeight();
        int lineH = textLineH();
        int sw = Math.min(HELP_W, w - 2 * s.pad16());
        int chrome = s.pad8() + lineH + s.pad4() + s.pad8();
        int heightFit = clamp((h - layTopH - 2 * s.pad8() - chrome) / rowH, 1,
                Math.max(1, helpRows.size()));
        int visible = Math.min(heightFit, Math.max(1, helpRows.size()));
        int sh = chrome + visible * rowH; // fits by construction
        int sx = (w - sw) / 2;
        int sy = Math.max(layTopH + s.pad4(), (h - sh) / 2);
        helpVisible = visible;
        helpScroll = clamp(helpScroll, 0, Math.max(0, helpRows.size() - visible));
        gui.fill(sx, sy, sx + sw, sy + sh, c.surface2());
        gui.renderOutline(sx, sy, sw, sh, c.border());
        drawText(Component.translatable(helpTitleKey).getString(),
                sx + s.pad8(), sy + s.pad8(), c.textPrimary());
        int y = sy + s.pad8() + lineH + s.pad4();
        for (int i = helpScroll; i < helpRows.size()
                && i < helpScroll + visible; i++) {
            HelpModel.Row row = helpRows.get(i);
            int ry = y + (i - helpScroll) * rowH;
            drawText(row.text(), sx + s.pad8(),
                    ry + (rowH - textLineH()) / 2,
                    row.header() ? c.accent() : c.textSecondary());
            if (row.trailing() != null) {
                int tw = textWidth(row.trailing());
                drawText(row.trailing(), sx + sw - s.pad8() - tw,
                        ry + (rowH - textLineH()) / 2, c.textPrimary());
            }
        }
    }

    /**
     * Help mode's hover tooltip (#167, §32.9 item 4): the ONE generic
     * path — every control routes through HelpDescriptions' single
     * table. Rail tool rows keep their OWN richer hover tooltip (#149)
     * and are never routed here: one table, no double tooltip.
     */
    private void drawHelpTooltip(GuiGraphics gui, int w, int h) {
        String id = helpHoverTarget();
        if (id == null) {
            return;
        }
        String key = HelpDescriptions.keyFor(id);
        if (key == null) {
            return;
        }
        TokenTheme.Colors c = theme.colors();
        TokenTheme.Spacing s = theme.spacing();
        Component tip = Component.translatable(key);
        int tw = textWidth(tip.getString());
        int lineH = textLineH();
        drawTextBackdrop(tip,
                clamp((int) mx + s.pad8(), s.pad4(),
                        Math.max(s.pad4(), w - tw - s.pad4())),
                clamp((int) my + s.pad16(), layTopH + 2,
                        Math.max(layTopH + 2, h - layTopH - lineH - s.pad4())),
                c.textPrimary(), c.surface0());
    }

    /**
     * The control under the cursor for help mode's tooltip, or null.
     * Guards: help mode off, any open modal/overlay (the tooltip
     * describes the chrome, never a dialog). Tool rows are NOT routed:
     * the rail's own tooltip is a superset (#149).
     */
    private String helpHoverTarget() {
        if (session == null || !initialized || !config.helpMode()) {
            return null;
        }
        if (helpModalOpen || settingsOpen || keybindEditorOpen || commandPaletteOpen
                || quickMenuOpen || pendingConfirm != null
                || (onboarding != null && onboarding.isOpen())) {
            return null;
        }
        double x = mx;
        double y = my;
        if (openMenu >= 0) {
            // Over an open dropdown: rows only, and only actionable
            // enabled ones (a disabled row explains itself — §32.5).
            for (MenuRow row : dropdownRows) {
                MenuModel.Item item = row.item();
                if (item != null && !item.isSeparator() && item.enabled()
                        && item.actionId() != null
                        && x >= row.x() && x < row.x() + row.w()
                        && y >= row.y() && y < row.y() + row.h()) {
                    return "menu:" + item.actionId();
                }
            }
            return null;
        }
        for (ConfirmButton b : confirmButtons) {
            if (x >= b.x() && x < b.x() + b.w() && y >= b.y() && y < b.y() + b.h()) {
                return b.action() == CONFIRM_ACTION_COMMIT
                        ? "confirm:commit" : "confirm:cancel";
            }
        }
        if (chipRect != null && x >= chipRect[0] && x < chipRect[0] + chipRect[2]
                && y >= chipRect[1] && y < chipRect[1] + chipRect[3]) {
            return "chip:progress";
        }
        if (x >= railToggleX && x < railToggleX + railToggleW
                && y >= railToggleY && y < railToggleY + railToggleH) {
            return "control:rail_toggle";
        }
        // Dock panel HEADERS: the tooltip describes the panel, not
        // its body widgets (those carry their own affordances).
        int headerH = theme.spacing().rowHeight();
        for (DockRenderer.PanelBox box : panelRects) {
            if (x >= box.x() && x < box.x() + box.w()
                    && y >= box.y() && y < box.y() + headerH) {
                return "panel:" + box.id();
            }
        }
        return null;
    }

    /**
     * DEV-ONLY capture hook (#167): help mode ON with the cheat-sheet
     * modal open — the lane proves the modal, its rows and the LIVE
     * bind column (the help-mode row renders its F1 bind) through the
     * dev hook. The hover tooltip itself needs a cursor the lane does
     * not have; its table is audited by HelpDescriptionsTest instead.
     * Mirrors the other seeds' contract: NEVER called from a release
     * path; NEVER saves config.
     */
    public void seedHelpCaptureState() {
        if (session == null) {
            return;
        }
        config = config.withHelpMode(true);
        openCheatSheet();
    }

    /**
     * #168 capture-lane seed: set the text scale WITHOUT persisting
     * (the config dir survives lane runs — seeds stay authoritative,
     * the #166 convention), then re-derive the scaled theme.
     */
    public void seedTextScaleCaptureState(int pct) {
        if (session == null) {
            return;
        }
        config = config.with(config.reduceMotion(), pct, config.railExpanded(),
                config.hintPinned(), config.hudVisible(), config.mouseSwapButtons(),
                config.theme());
        refreshTheme(config.theme());
    }

    /**
     * The first-launch overlay (§32.9 :4353-4354): skippable, four
     * steps, each highlighting the REAL UI element. Dim the screen,
     * ring + tint the target, card with the step text and the
     * Skip/Back/Next controls.
     */
    private void drawOnboarding(GuiGraphics gui, int w, int h) {
        Optional<OnboardingModel.Step> stepOpt = onboarding.current();
        if (stepOpt.isEmpty()) {
            return;
        }
        OnboardingModel.Step step = stepOpt.get();
        TokenTheme.Colors c = theme.colors();
        TokenTheme.Spacing s = theme.spacing();
        int lineH = textLineH();
        // The target rect — the real element (§32.9 :4354).
        int tx;
        int ty;
        int tw;
        int th;
        switch (step.target()) {
            case TOPBAR -> {
                tx = 0;
                ty = 0;
                tw = w;
                th = layTopH;
            }
            case RAIL -> {
                tx = 0;
                ty = layTopH;
                tw = layRailW;
                th = layBodyBottom - layTopH;
            }
            case VIEWPORT -> {
                tx = layRailW;
                ty = layTopH;
                tw = w - layRailW;
                th = layBodyBottom - layTopH;
            }
            default -> { // HINTBAR.
                tx = 0;
                ty = h - layTopH;
                tw = w;
                th = layTopH;
            }
        }
        // The card — body wrapped, cached per step AND width (L74).
        int cardW = Math.min(OB_CARD_W, w - 2 * s.pad16());
        String cacheKey = step.id() + "/" + cardW;
        if (!cacheKey.equals(obCacheKey)) {
            obCacheKey = cacheKey;
            obLines.clear();
            obLines.addAll(wrapBody(
                    Component.translatable(step.bodyKey()).getString(),
                    cardW - 2 * s.pad8()));
        }
        int btnH = Math.max(lineH + 8, s.controlMin());
        int cardH = s.pad8() + lineH + s.pad4() + obLines.size() * lineH
                + s.pad4() + btnH + s.pad8();
        int cx;
        int cy;
        switch (step.target()) {
            case RAIL -> {
                // Beside the rail column — the card never covers it.
                cx = tx + tw + s.pad8();
                cy = ty + s.pad16();
            }
            case VIEWPORT -> {
                cx = tx + Math.max(s.pad8(), (tw - cardW) / 2);
                cy = ty + Math.max(s.pad8(), (th - cardH) / 2);
            }
            case HINTBAR -> {
                cx = (w - cardW) / 2;
                cy = ty - cardH - s.pad8();
            }
            default -> { // TOPBAR — under the bar.
                cx = (w - cardW) / 2;
                cy = ty + th + s.pad8();
            }
        }
        cx = clamp(cx, s.pad8(), Math.max(s.pad8(), w - cardW - s.pad8()));
        cy = clamp(cy, s.pad8(), Math.max(s.pad8(), h - cardH - s.pad8()));
        // Dim, ring + tint the target (§32.9 "highlights the real UI
        // element" — the tint keeps it legible through the dim), then
        // the card.
        // withAlpha takes a PERCENT (0-100), not an alpha byte: 55 ≈
        // alpha 140/255 (the shell underneath stays legible — the
        // highlight is the point), 14 ≈ alpha 36/255 tint.
        gui.fill(0, 0, w, h, withAlpha(c.surface0(), 55));
        gui.fill(tx, ty, tx + tw, ty + th, withAlpha(c.accent(), 14));
        gui.renderOutline(tx, ty, tw, th, c.focus());
        gui.fill(cx, cy, cx + cardW, cy + cardH, c.surface2());
        gui.renderOutline(cx, cy, cardW, cardH, c.border());
        drawText(Component.translatable(step.titleKey()).getString(),
                cx + s.pad8(), cy + s.pad8(), c.accent());
        int y = cy + s.pad8() + lineH + s.pad4();
        for (String line : obLines) {
            drawText(line, cx + s.pad8(), y, c.textPrimary());
            y += lineH;
        }
        // Buttons (§32.13 hit-target floor): Skip left, Back + Next right.
        obButtons.clear();
        int stepIdx = OnboardingModel.steps().indexOf(step);
        String nextKey = stepIdx == OnboardingModel.steps().size() - 1
                ? "delta.ui.onboarding.finish"
                : "delta.ui.onboarding.next";
        String skipLabel = Component.translatable(
                "delta.ui.onboarding.skip").getString();
        String backLabel = Component.translatable(
                "delta.ui.onboarding.back").getString();
        String nextLabel = Component.translatable(nextKey).getString();
        int gap = s.pad4();
        int skipW = Math.max(textWidth(skipLabel) + 2 * s.pad8(), s.controlMin());
        int backW = Math.max(textWidth(backLabel) + 2 * s.pad8(), s.controlMin());
        int nextW = Math.max(textWidth(nextLabel) + 2 * s.pad8(), s.controlMin());
        int by = cy + cardH - s.pad8() - btnH;
        int nextX = cx + cardW - s.pad8() - nextW;
        int backX = nextX - gap - backW;
        int skipX = cx + s.pad8();
        drawObButton(gui, c, skipX, by, skipW, btnH, "delta.ui.onboarding.skip");
        obButtons.add(new int[] {skipX, by, skipW, btnH, 0});
        drawObButton(gui, c, backX, by, backW, btnH, "delta.ui.onboarding.back");
        obButtons.add(new int[] {backX, by, backW, btnH, 1});
        drawObButton(gui, c, nextX, by, nextW, btnH, nextKey);
        obButtons.add(new int[] {nextX, by, nextW, btnH, 2});
    }

    /** Greedy word wrap for the overlay body (cached per step — L74). */
    private List<String> wrapBody(String text, int maxWidth) {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            if (line.length() > 0 && textWidth(line + " " + word) > maxWidth) {
                lines.add(line.toString());
                line.setLength(0);
            }
            if (line.length() > 0) {
                line.append(' ');
            }
            line.append(word);
        }
        if (line.length() > 0) {
            lines.add(line.toString());
        }
        return lines.isEmpty() ? List.of("") : lines;
    }

    /** One overlay button (§32.13 hit-target honesty; hover = focus ring). */
    private void drawObButton(GuiGraphics gui, TokenTheme.Colors c,
            int x, int y, int bw, int bh, String labelKey) {
        gui.fill(x, y, x + bw, y + bh, c.surface1());
        boolean hover = mx >= x && mx < x + bw && my >= y && my < y + bh;
        gui.renderOutline(x, y, bw, bh, hover ? c.focus() : c.border());
        String label = Component.translatable(labelKey).getString();
        drawText(label, x + (bw - textWidth(label)) / 2,
                y + (bh - textLineH()) / 2,
                hover ? c.textPrimary() : c.textSecondary());
    }

}
