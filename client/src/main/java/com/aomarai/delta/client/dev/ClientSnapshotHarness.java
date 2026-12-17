package com.aomarai.delta.client.dev;

import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.client.preview.GhostMeshEngine;
import com.aomarai.delta.client.preview.PreviewCounts;
import com.aomarai.delta.client.preview.PreviewOp;
import com.aomarai.delta.client.preview.PreviewOverlay;
import com.aomarai.delta.client.ui.ToolkitSpikeScreen;
import com.aomarai.delta.client.ui.shell.EditorShellScreen;
import com.aomarai.delta.core.Selection;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Set;
import javax.imageio.ImageIO;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.tutorial.TutorialSteps;
import net.minecraft.core.BlockPos;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ScreenshotEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * #110: the gated client smoke + visual-snapshot harness for the nightly
 * preview lane (§17.13 "M5 client smoke test, preview visual snapshots
 * (nightly, non-blocking)"; §19 "visual regression snapshots, client
 * profiling").
 *
 * <p>Gate: {@code DELTA_DEV_CLIENT_SNAPSHOT=<worldId>} — the same env the
 * adapter build maps to the vanilla {@code --quickPlaySingleplayer} launch
 * argument, so the client joins the fixture world right after init and the
 * harness only has to observe. Unset, every handler is a no-op.
 *
 * <p>UI spike mode (#148): {@code DELTA_DEV_UI_SPIKE=1} (world gate still
 * required) opens {@link ToolkitSpikeScreen} after settle, lets it render
 * {@code SPIKE_WARM_TICKS} frames (fonts + profiler warm) and captures
 * THAT — proof line {@code Delta client smoke: UI SPIKE OK world=...
 * profiler=frames=N,avgNanos=N,maxNanos=N,top=... snapshot=... bytes=...}
 * → {@code snapshot-ui-spike.png}. The world-snapshot proof line is
 * untouched; the nightly lane compares nothing in UI0 (baselines land
 * with UI1's stable shell).
 *
 * <p>UI shell mode (#149): {@code DELTA_DEV_UI_SHELL=1} (world gate still
 * required) opens {@link EditorShellScreen} under the same warm-up and
 * capture contract — proof line {@code Delta client smoke: UI SHELL OK
 * world=... profiler=... snapshot=... bytes=... image=WxH} →
 * {@code snapshot-ui-shell.png}. The #152 UI4 leg additionally seeds the
 * Jobs board, the progress chip (through the real feedback queue) and
 * the confirm dialog via the screen's dev hook at warm tick 20 —
 * draw-only, no synthetic input.
 *
 * <p>State machine (client thread — {@link ClientTickEvent.Post} fires
 * there): wait for world ready (level + player), anchor the scene at the
 * world's stored spawn with a pinned rotation (join placement is not
 * deterministic across runs), settle N ticks so chunks load and the
 * {@code DELTA_DEV_PREVIEW} demo seeds, wait for session convergence
 * (mesh job queue idle + counts stable) and the absolute dayTime target
 * (pins sun/water phase across runs and machines) → grab a screenshot
 * through the vanilla
 * {@link Screenshot#grab} path (which fires {@link ScreenshotEvent}) →
 * wait for the PNG write to land (non-zero, stable size — the event
 * precedes the async write, see COLLECT) → decode-validate → copy to a
 * stable name in the game directory → log the proof line with the §26.4
 * mesh counters → halt. A timeout anywhere is an infrastructure failure:
 * {@code CLIENT SNAPSHOT FAIL} + exit 1, so the nightly workflow never
 * mistakes a dead client for a clean run.
 *
 * <p>Proof lines (the workflow greps these):
 * <ul>
 *   <li>{@code Delta client smoke: harness enabled (world=...)}</li>
 *   <li>{@code Delta client smoke: world joined, settling}</li>
 *   <li>{@code Delta client smoke: CLIENT SNAPSHOT OK world=... settleTicks=...
 *       stats=jobId:...,level:...,sections:...,quads:...,vertices:...,
 *       buildNanos:...,meshBytes:... snapshot=<abs path> bytes=...}</li>
 *   <li>{@code Delta client smoke: CLIENT SNAPSHOT FAIL reason=... ...}</li>
 * </ul>
 */
@EventBusSubscriber(modid = DeltaMod.MODID, value = Dist.CLIENT)
public final class ClientSnapshotHarness {

    /** Gate env; its value is the saves/ world id to quick-play. */
    static final String DEV_ENV = "DELTA_DEV_CLIENT_SNAPSHOT";

    /** Stable output name in the game directory for the collected PNG. */
    static final String SNAPSHOT_NAME = "snapshot-preview.png";

    /** UI spike gate (#148): "1" captures the toolkit screen, not the world. */
    static final String UI_SPIKE_ENV = "DELTA_DEV_UI_SPIKE";

    /** Stable output name for the UI spike capture. */
    static final String SPIKE_SNAPSHOT_NAME = "snapshot-ui-spike.png";

    /** UI shell gate (#149): "1" captures the editor shell, not the world. */
    static final String UI_SHELL_ENV = "DELTA_DEV_UI_SHELL";

    /** Stable output name for the UI shell capture. */
    static final String SHELL_SNAPSHOT_NAME = "snapshot-ui-shell.png";

    /** UI keybind gate (#162): "1" captures the keybind editor modal. */
    static final String UI_KEYBINDS_ENV = "DELTA_DEV_UI_KEYBINDS";

    /** Stable output name for the keybind editor capture. */
    static final String KB_SNAPSHOT_NAME = "snapshot-ui-keybinds.png";

    /** UI quick menu gate (#164): "1" captures the settings modal with the quick menu armed above it. */
    static final String UI_QUICKMENU_ENV = "DELTA_DEV_UI_QUICKMENU";

    /** Stable output name for the quick menu capture. */
    static final String QM_SNAPSHOT_NAME = "snapshot-ui-quickmenu.png";

    /** UI builder gate (#165): "1" captures the builder surface strip. */
    static final String UI_BUILDER_ENV = "DELTA_DEV_UI_BUILDER";

    /** Stable output name for the builder capture. */
    static final String BUILDER_SNAPSHOT_NAME = "snapshot-ui-builder.png";

    /** UI onboarding gate (#166): "1" captures the first-launch overlay. */
    static final String UI_ONBOARDING_ENV = "DELTA_DEV_UI_ONBOARDING";

    /** Stable output name for the onboarding capture. */
    static final String ONBOARDING_SNAPSHOT_NAME = "snapshot-ui-onboarding.png";

    /** UI help gate (#167): "1" captures the cheat-sheet modal. */
    static final String UI_HELP_ENV = "DELTA_DEV_UI_HELP";

    /** Stable output name for the help capture. */
    static final String HELP_SNAPSHOT_NAME = "snapshot-ui-help.png";

    /** UI text-scale gate (#168 UI5c): the percent captures the scaled UI. */
    static final String UI_TEXTSCALE_ENV = "DELTA_DEV_UI_TEXTSCALE";

    /** Stable output name for the text-scale capture. */
    static final String SCALE_SNAPSHOT_NAME = "snapshot-ui-scale.png";

    /** UI pseudo-locale gate (#169 UI5d): "1" captures the shell under the pseudo-locale. */
    static final String UI_PSEUDO_LOCALE_ENV = "DELTA_DEV_UI_PSEUDO_LOCALE";

    /** Stable output name for the pseudo-locale capture. */
    static final String PSEUDO_SNAPSHOT_NAME = "snapshot-ui-pseudo.png";

    private static final Logger LOGGER = LoggerFactory.getLogger("delta.client.smoke");

    private static final String worldId = gate();

    /** Read once at class init — the gate is fixed for the session. */
    private static final boolean ENABLED = worldId != null;

    /** UI spike mode (#148): read once — the gate is fixed for the session. */
    private static final boolean UI_SPIKE = "1".equals(System.getenv(UI_SPIKE_ENV));

    /** UI shell mode (#149): read once — the gate is fixed for the session. */
    private static final boolean UI_SHELL = "1".equals(System.getenv(UI_SHELL_ENV));

    /** UI keybind mode (#162): read once — the gate is fixed for the session. */
    private static final boolean UI_KEYBINDS = "1".equals(System.getenv(UI_KEYBINDS_ENV));

    /** UI quick menu mode (#164): read once — the gate is fixed for the session. */
    private static final boolean UI_QUICKMENU = "1".equals(System.getenv(UI_QUICKMENU_ENV));

    /** UI builder mode (#165): read once — the gate is fixed for the session. */
    private static final boolean UI_BUILDER = "1".equals(System.getenv(UI_BUILDER_ENV));

    /** UI onboarding mode (#166): read once — the gate is fixed for the session. */
    private static final boolean UI_ONBOARDING = "1".equals(System.getenv(UI_ONBOARDING_ENV));

    /** UI help mode (#167): read once — the gate is fixed for the session. */
    private static final boolean UI_HELP = "1".equals(System.getenv(UI_HELP_ENV));

    /** UI text-scale mode (#168 UI5c): read once — 0 (absent) = off. */
    private static final int UI_TEXTSCALE = textScalePct();

    /** UI pseudo-locale mode (#169 UI5d): read once — "1" = on. */
    private static final boolean UI_PSEUDO_LOCALE = "1".equals(System.getenv(UI_PSEUDO_LOCALE_ENV));

    /** Parse the scale lane's percent; missing or unparsable = off. */
    private static int textScalePct() {
        String raw = System.getenv(UI_TEXTSCALE_ENV);
        if (raw == null) {
            return 0;
        }
        try {
            int pct = Integer.parseInt(raw.trim());
            return pct > 0 ? pct : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    static {
        if (ENABLED) {
            // Class init fires at bus registration (mod construction), so
            // this proves the gate wiring before the render loop starts.
            LOGGER.info("Delta client smoke: harness enabled (world={}, env={})",
                    worldId, DEV_ENV);
            if (UI_SPIKE) {
                LOGGER.info("Delta client smoke: UI spike mode on (screen opens after settle)");
            }
            if (UI_SHELL) {
                LOGGER.info("Delta client smoke: UI shell mode on (screen opens after settle)");
            }
            if (UI_KEYBINDS) {
                LOGGER.info("Delta client smoke: UI keybind mode on (editor seeds after settle)");
            }
            if (UI_QUICKMENU) {
                LOGGER.info("Delta client smoke: UI quick menu mode on (settings modal + menu seed after settle)");
            }
            if (UI_BUILDER) {
                LOGGER.info("Delta client smoke: UI builder mode on (builder strip seed after settle)");
            }
            if (UI_ONBOARDING) {
                LOGGER.info("Delta client smoke: UI onboarding mode on (first-launch overlay seeded open after settle)");
            }
            if (UI_HELP) {
                LOGGER.info("Delta client smoke: UI help mode on (cheat-sheet modal seeded open after settle)");
            }
            if (UI_TEXTSCALE > 0) {
                LOGGER.info("Delta client smoke: UI text-scale mode on (pct={})"
                        + " (shell UI reflows at the scaled theme)", UI_TEXTSCALE);
            }
            if (UI_PSEUDO_LOCALE) {
                LOGGER.info("Delta client smoke: UI pseudo-locale mode on (shell UI "
                        + "rendered under diacritics + ~40% expansion + markers)");
            }
        } else if (UI_SPIKE || UI_SHELL || UI_KEYBINDS || UI_QUICKMENU || UI_BUILDER
                || UI_ONBOARDING || UI_HELP || UI_TEXTSCALE > 0 || UI_PSEUDO_LOCALE) {
            LOGGER.warn("Delta client smoke: {}=1 but world gate {} is unset — capture ignored",
                    UI_SPIKE ? UI_SPIKE_ENV
                            : UI_SHELL ? UI_SHELL_ENV
                                    : UI_KEYBINDS ? UI_KEYBINDS_ENV
                                            : UI_QUICKMENU ? UI_QUICKMENU_ENV
                                                    : UI_BUILDER ? UI_BUILDER_ENV
                                                            : UI_ONBOARDING ? UI_ONBOARDING_ENV
                                                    : UI_TEXTSCALE > 0
                                                            ? UI_TEXTSCALE_ENV
                                                            : UI_PSEUDO_LOCALE
                                                                    ? UI_PSEUDO_LOCALE_ENV
                                                                    : UI_HELP_ENV,
                    DEV_ENV);
        }
    }

    // Budgets are wall-clock generous by design: a software-GL shared
    // runner (§17.14) boots and loads slowly, and a timeout must be an
    // infrastructure signal, never a false preview regression.
    /** Boot + quick-play join + level load, from the first client tick. */
    private static final int WORLD_READY_TIMEOUT_TICKS = 2400;
    /** Chunks + demo seed + mesh submit/build after the world is ready. */
    private static final int SETTLE_TICKS = 200;
    /** How long to wait for convergence before shooting anyway. */
    private static final int STATS_TIMEOUT_TICKS = 240;
    /** Ticks of (jobId, counts) stability required before the shot. */
    private static final int CONVERGE_TICKS = 10;
    /**
     * Absolute dayTime target the shot waits for. A 100-tick boundary
     * modulus was not enough: it aligns the phase within a boundary, but
     * convergence pacing differs between machines, so the ABSOLUTE shot
     * dayTime still drifted — sun angle and water phase with it (measured
     * 2026-12-12: a same-class runner pair differed in 4.88% of pixels at
     * mean 10.86/255, the sky band alone at mean 25.34). Waiting for this
     * fixed absolute value pins sky, sun and water across runs. 2000 =
     * the fixture's stored DayTime (1199, level.dat) + margin covering
     * settle (200), the convergence timeout (240) and load jitter; a
     * timeout still shoots early with the real state. UPDATE THIS
     * CONSTANT if the fixture world is re-recorded.
     */
    private static final long SHOT_DAY_TIME = 2000L;
    /**
     * Pinned camera rotation: join yaw is not deterministic across runs
     * (measured 2026-12-12 — two pristine fixture runs differed in
     * viewpoint; 69% of pixels). A visual baseline needs one viewpoint.
     */
    private static final float CAMERA_Y_ROT = 0f;
    private static final float CAMERA_X_ROT = 0f;
    /** GPU readback completion (ScreenshotEvent) after the grab. */
    private static final int COLLECT_TIMEOUT_TICKS = 240;
    /** PNG write stability: non-zero size unchanged for this many ticks. */
    private static final int STABLE_TICKS = 6;
    /**
     * Ticks the UI spike screen renders before the shot (#148): font
     * atlases load and profiler frames accumulate, so the proof line
     * carries warmed numbers, not first-frame cost.
     */
    private static final int SPIKE_WARM_TICKS = 60;

    private enum Phase { WAIT_WORLD, SETTLE, OPEN_SCREEN, WAIT_STATS, SHOOT, COLLECT, DONE }

    private static Phase phase = Phase.WAIT_WORLD;
    private static int ticks;
    /** Newest completed mesh job when the shot is taken (null → stats=none). */
    private static GhostMeshEngine.JobStats stats;
    /** The opened spike screen (#148 UI mode); its profiler feeds the proof. */
    private static ToolkitSpikeScreen spikeScreen;

    /** The opened shell screen (#149 UI mode); its profiler feeds the proof. */
    private static EditorShellScreen shellScreen;

    /** Set by {@link #onScreenshot} on the readback thread; read on ticks. */
    private static volatile File capturedFile;
    /** Size-polling state for the COLLECT phase (client thread only). */
    private static long lastLen = -1;
    private static int stable;
    /** Convergence state for WAIT_STATS (client thread only). */
    private static long lastJobId = -1L;
    private static PreviewCounts.Counts lastCounts;
    private static int converged;

    private ClientSnapshotHarness() {}

    private static String gate() {
        String raw = System.getenv(DEV_ENV);
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        if (!ENABLED) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        switch (phase) {
            case WAIT_WORLD -> {
                if (mc.level != null && mc.player != null) {
                    // Deterministic scene staging BEFORE anything observes
                    // the scene: anchor the player at the world's stored
                    // spawn and pin the rotation. Join placement itself is
                    // not deterministic (measured 2026-12-12 — the same
                    // pristine fixture placed the player at (-10,69,-6)
                    // and (4,66,-6) on consecutive runs), and the demo
                    // box is player-centered.
                    stageDeterministicScene(mc);
                    if (UI_SPIKE || UI_SHELL) {
                        // Vanilla tutorial toasts draw ON TOP of screens
                        // (the first UI0 capture carried a MovementTutorial
                        // toast). Stop the tutorial from firing and clear
                        // the queue so the artifact shows only the toolkit
                        // screen. Dev-only, UI lanes only.
                        mc.options.tutorialStep = TutorialSteps.NONE;
                        mc.getToastManager().clear();
                    }
                    phase = Phase.SETTLE;
                    ticks = 0;
                    LOGGER.info("Delta client smoke: world joined, settling");
                    LOGGER.info("Delta client smoke: diag pin pos={} yaw={} pitch={} dayTime={}",
                            mc.player.blockPosition().toShortString(),
                            mc.player.getYRot(), mc.player.getXRot(),
                            mc.level.getDayTime());
                } else if (++ticks > WORLD_READY_TIMEOUT_TICKS) {
                    fail("world-not-ready",
                            "screen=" + (mc.screen == null ? "none"
                                    : mc.screen.getClass().getSimpleName()));
                }
            }
            case SETTLE -> {
                if (++ticks >= SETTLE_TICKS) {
                    ticks = 0;
                    if (UI_SPIKE) {
                        spikeScreen = new ToolkitSpikeScreen();
                        mc.getToastManager().clear();
                        mc.setScreen(spikeScreen);
                        phase = Phase.OPEN_SCREEN;
                        LOGGER.info("Delta client smoke: UI spike screen opened, warming {} ticks",
                                SPIKE_WARM_TICKS);
                    } else if (UI_SHELL || UI_KEYBINDS || UI_QUICKMENU || UI_BUILDER
                            || UI_ONBOARDING || UI_HELP || UI_TEXTSCALE > 0
                            || UI_PSEUDO_LOCALE) {
                        shellScreen = new EditorShellScreen();
                        mc.getToastManager().clear();
                        mc.setScreen(shellScreen);
                        phase = Phase.OPEN_SCREEN;
                        LOGGER.info("Delta client smoke: UI shell screen opened, warming {} ticks",
                                SPIKE_WARM_TICKS);
                    } else {
                        phase = Phase.WAIT_STATS;
                    }
                }
            }
            case OPEN_SCREEN -> {
                // The screen renders every frame here: font atlases load
                // and profiler frames accumulate before the shot.
                if ((UI_SHELL || UI_KEYBINDS || UI_QUICKMENU || UI_BUILDER
                        || UI_ONBOARDING || UI_HELP || UI_TEXTSCALE > 0
                        || UI_PSEUDO_LOCALE)
                        && ticks == 20 && shellScreen != null) {
                    // #152 UI4 / #162 UI3a / #164 UI3c / #165 UI3d / #166 UI5a:
                    // seed the capture state through the screen's dev hook —
                    // after the first render (ensureInit) so the session,
                    // feed and layout fields all exist. The keybind lane
                    // seeds the editor modal, the quick menu lane the
                    // settings modal with the menu above it, the builder
                    // lane the builder presentation with a selection, and
                    // the onboarding lane the first-launch overlay —
                    // instead of the Jobs panel.
                    // #166: close the first-launch overlay BEFORE the
                    // lane seed — ensureInit ran on the first render, so
                    // the model exists now; WITHOUT persisting (the
                    // config file is never touched; the next run still
                    // sees a fresh state). The ONB lane re-opens it
                    // with its own seed below.
                    shellScreen.closeOnboardingForCapture();
                    if (UI_KEYBINDS) {
                        shellScreen.seedKeybindEditorCaptureState();
                    } else if (UI_QUICKMENU) {
                        shellScreen.seedQuickMenuCaptureState();
                    } else if (UI_BUILDER) {
                        shellScreen.seedBuilderCaptureState();
                    } else if (UI_ONBOARDING) {
                        shellScreen.seedOnboardingCaptureState();
                    } else if (UI_HELP) {
                        shellScreen.seedHelpCaptureState();
                    } else if (UI_TEXTSCALE > 0) {
                        // #168 UI5c: the default UI4 content PLUS the text
                        // scale — set WITHOUT persisting (the config file is
                        // never touched; the next run still sees the saved
                        // scale). The screen reflows through the UiScale-
                        // derived theme; the glyph seam scales the text by
                        // the same factor.
                        shellScreen.seedUi4CaptureState();
                        shellScreen.seedTextScaleCaptureState(UI_TEXTSCALE);
                    } else if (UI_PSEUDO_LOCALE) {
                        // #169 UI5d: the default UI4 content under the
                        // pseudo-locale — injected BEFORE the seed so even
                        // seed-time resolution sees transformed strings.
                        // Nothing re-injects a language between here and
                        // the shot (the lane never reloads resources).
                        injectPseudoLocale();
                        shellScreen.seedUi4CaptureState();
                    } else {
                        shellScreen.seedUi4CaptureState();
                    }
                }
                if (++ticks >= SPIKE_WARM_TICKS) {
                    phase = Phase.SHOOT;
                }
            }
            case WAIT_STATS -> {
                // Convergence, not a fixed budget: the shot must land after
                // chunk delivery settles the counts (measured 2026-12-12 —
                // unknown flickered 9<->0 between pristine runs, an
                // unloaded-column race against the shot) and after the mesh
                // job queue is idle. A timeout still shoots: the proof line
                // carries the real state and the workflow's greps judge it.
                GhostMeshEngine.JobStats s = PreviewOverlay.meshEngine().lastStats();
                PreviewCounts.Counts c = PreviewOverlay.session().counts();
                boolean settled = s != null && c != null
                        && s.jobId() == lastJobId && c.equals(lastCounts);
                if (settled) {
                    converged++;
                    if (converged == CONVERGE_TICKS) {
                        LOGGER.info("Delta client smoke: diag converged dayTime={}",
                                mc.level.getDayTime());
                    }
                    if (converged >= CONVERGE_TICKS
                            && mc.level.getDayTime() >= SHOT_DAY_TIME) {
                        stats = s;
                        phase = Phase.SHOOT;
                    }
                } else {
                    converged = 0;
                    lastJobId = s == null ? -1L : s.jobId();
                    lastCounts = c;
                    if (++ticks > STATS_TIMEOUT_TICKS) {
                        stats = s; // shoot anyway; proof says stats=none
                        phase = Phase.SHOOT;
                    }
                }
            }
            case SHOOT -> {
                capturedFile = null;
                lastLen = -1;
                stable = 0;
                // Cross-run variance attribution: the shooter state and the
                // seeded box, straight from the session.
                PreviewOp op = PreviewOverlay.session().operation();
                LOGGER.info("Delta client smoke: diag shot pos={} yaw={} pitch={} counts={} job={} dayTime={}",
                        mc.player.blockPosition().toShortString(),
                        mc.player.getYRot(), mc.player.getXRot(),
                        describeCounts(PreviewOverlay.session().counts()),
                        stats == null ? "none" : "job" + stats.jobId(),
                        mc.level.getDayTime());
                if (op != null && op.selection() != null) {
                    Selection sel = op.selection();
                    LOGGER.info("Delta client smoke: diag box {} {} {} .. {} {} {}",
                            sel.minX(), sel.minY(), sel.minZ(),
                            sel.maxX(), sel.maxY(), sel.maxZ());
                }
                try {
                    // grab() expects the GAME DIRECTORY: it appends the
                    // screenshots/ subdirectory itself (mkdir in the grab
                    // path) and writes <date>.png there. Passing the
                    // screenshots dir pre-joined doubles the path — measured
                    // 2026-12-12 (screenshots/screenshots/<date>.png).
                    //
                    // RACE (measured, CI run 49029783950 recorded bytes=0):
                    // NeoForge fires ScreenshotEvent synchronously from the
                    // readback consumer, but the PNG write is dispatched
                    // async to Util.ioPool() (Screenshot lambda$grab$2
                    // bytecode). The event's file is 0 bytes when the event
                    // fires; COLLECT therefore waits for a non-zero, stable
                    // size instead of copying on the next tick.
                    Screenshot.grab(mc.gameDirectory, mc.getMainRenderTarget(),
                            ClientSnapshotHarness::logGrabMessage);
                } catch (RuntimeException e) {
                    fail("grab-failed", "error=" + e);
                }
                phase = Phase.COLLECT;
                ticks = 0;
            }
            case COLLECT -> {
                File file = capturedFile;
                if (file == null || !file.isFile() || file.length() == 0) {
                    if (++ticks > COLLECT_TIMEOUT_TICKS) {
                        // The event's image is only valid inside the
                        // readback callback ("Image is not allocated"
                        // afterwards), so the written FILE is the only
                        // viable artifact.
                        fail("no-screenshot-file", "captured=" + file);
                    }
                    return;
                }
                long len = file.length();
                if (len == lastLen) {
                    if (++stable >= STABLE_TICKS) {
                        copyAndProve(file, mc);
                    }
                } else {
                    lastLen = len;
                    stable = 0;
                }
            }
            default -> {
                // DONE: halted before reaching here in practice.
            }
        }
    }

    /** NeoForge wraps every vanilla grab (design doc §17.13 hook point). */
    @SubscribeEvent
    public static void onScreenshot(ScreenshotEvent event) {
        if (ENABLED && phase == Phase.COLLECT) {
            capturedFile = event.getScreenshotFile();
        }
    }

    /** grab()'s consumer reports the vanilla outcome as a Component; log it. */
    private static void logGrabMessage(Component msg) {
        try {
            LOGGER.info("Delta client smoke: grab message: {}", msg.getString());
        } catch (RuntimeException e) {
            LOGGER.info("Delta client smoke: grab message: <untranslatable {}>", msg);
        }
    }

    /** Copy the grab to the stable artifact name, prove, and halt(0). */
    private static void copyAndProve(File file, Minecraft mc) {
        phase = Phase.DONE;
        try {
            File out = new File(mc.gameDirectory, UI_SPIKE ? SPIKE_SNAPSHOT_NAME
                    : UI_QUICKMENU ? QM_SNAPSHOT_NAME
                            : UI_BUILDER ? BUILDER_SNAPSHOT_NAME
                                    : UI_ONBOARDING ? ONBOARDING_SNAPSHOT_NAME
                                            : UI_HELP ? HELP_SNAPSHOT_NAME
                                                    : UI_PSEUDO_LOCALE ? PSEUDO_SNAPSHOT_NAME
                                                            : UI_TEXTSCALE > 0 ? SCALE_SNAPSHOT_NAME
                                                                    : UI_KEYBINDS ? KB_SNAPSHOT_NAME
                                                                    : UI_SHELL ? SHELL_SNAPSHOT_NAME
                                                                            : SNAPSHOT_NAME);
            Files.copy(file.toPath(), out.toPath(), StandardCopyOption.REPLACE_EXISTING);
            if (out.length() == 0) {
                fail("empty-snapshot", "bytes=0");
                return;
            }
            // Decode validation: a truncated write (stalled ioPool) becomes
            // an explicit infrastructure failure instead of smuggling a
            // corrupt artifact into the comparison as a false regression.
            BufferedImage img = ImageIO.read(out);
            if (img == null || img.getWidth() == 0 || img.getHeight() == 0) {
                fail("snapshot-undecodable", "bytes=" + out.length());
                return;
            }
            if (UI_SPIKE) {
                // #148 UI0: the profiler token IS the payload — the nightly
                // lane records it against the §32.19 UI budget.
                LOGGER.info("Delta client smoke: UI SPIKE OK world={} profiler={} "
                                + "snapshot={} bytes={} image={}x{}",
                        worldId,
                        spikeScreen == null ? "none" : spikeScreen.profiler.proofToken(),
                        out.getAbsolutePath(), out.length(),
                        img.getWidth(), img.getHeight());
            } else if (UI_QUICKMENU) {
                // #164 UI3c: the settings modal with the quick menu
                // armed above it, seeded through the dev hook — same
                // contract as the shell lane (the profiler token is
                // the payload for the §32.19 budget).
                LOGGER.info("Delta client smoke: UI QUICKMENU OK world={} profiler={} "
                                + "snapshot={} bytes={} image={}x{}",
                        worldId,
                        shellScreen == null ? "none" : shellScreen.profiler.proofToken(),
                        out.getAbsolutePath(), out.length(),
                        img.getWidth(), img.getHeight());
            } else if (UI_BUILDER) {
                // #165 UI3d: the builder presentation (hotbar strip,
                // hint strip, selection-size and flight readouts),
                // seeded through the dev hook — same contract as the
                // shell lane (the profiler token is the payload for the
                // §32.19 budget).
                LOGGER.info("Delta client smoke: UI BUILDER OK world={} profiler={} "
                                + "snapshot={} bytes={} image={}x{}",
                        worldId,
                        shellScreen == null ? "none" : shellScreen.profiler.proofToken(),
                        out.getAbsolutePath(), out.length(),
                        img.getWidth(), img.getHeight());
            } else if (UI_ONBOARDING) {
                // #166 UI5a: the first-launch overlay (ring around the
                // real UI element + step card), seeded open through
                // the dev hook — same contract as the shell lane (the
                // profiler token is the payload for the §32.19 budget).
                LOGGER.info("Delta client smoke: UI ONBOARDING OK world={} profiler={} "
                                + "snapshot={} bytes={} image={}x{}",
                        worldId,
                        shellScreen == null ? "none" : shellScreen.profiler.proofToken(),
                        out.getAbsolutePath(), out.length(),
                        img.getWidth(), img.getHeight());
            } else if (UI_HELP) {
                // #167 UI5b: the cheat-sheet modal, seeded open through
                // the dev hook — same contract as the shell lane (the
                // profiler token is the payload for the §32.19 budget).
                LOGGER.info("Delta client smoke: UI HELP OK world={} profiler={} "
                                + "snapshot={} bytes={} image={}x{}",
                        worldId,
                        shellScreen == null ? "none" : shellScreen.profiler.proofToken(),
                        out.getAbsolutePath(), out.length(),
                        img.getWidth(), img.getHeight());
            } else if (UI_TEXTSCALE > 0) {
                // #168 UI5c: the shell UI at the configured text scale,
                // seeded through the dev hook (pct not persisted) — the
                // reflow-not-clip proof; the 75%/200% runs overwrite the
                // same artifact and each verifies its own capture.
                LOGGER.info("Delta client smoke: UI SCALE OK world={} pct={} "
                                + "profiler={} snapshot={} bytes={} image={}x{}",
                        worldId, UI_TEXTSCALE,
                        shellScreen == null ? "none" : shellScreen.profiler.proofToken(),
                        out.getAbsolutePath(), out.length(), img.getWidth(), img.getHeight());
            } else if (UI_PSEUDO_LOCALE) {
                // #169 UI5d: the shell UI under the pseudo-locale
                // (diacritics + ~40% expansion + «» markers), seeded
                // through the dev hook — the §32.14 expansion-tolerance
                // proof; exit 0 = no crash under long strings, the
                // no-clipping audit runs offline on the artifact.
                LOGGER.info("Delta client smoke: PSEUDO LOCALE OK world={} keys={} "
                                + "profiler={} snapshot={} bytes={} image={}x{}",
                        worldId, pseudoKeys,
                        shellScreen == null ? "none" : shellScreen.profiler.proofToken(),
                        out.getAbsolutePath(), out.length(), img.getWidth(), img.getHeight());
            } else if (UI_KEYBINDS) {
                // #162 UI3a: the keybind editor modal, seeded through the
                // dev hook — same contract as the shell lane (the
                // profiler token is the payload for the §32.19 budget).
                LOGGER.info("Delta client smoke: UI KEYBINDS OK world={} profiler={} "
                                + "snapshot={} bytes={} image={}x{}",
                        worldId,
                        shellScreen == null ? "none" : shellScreen.profiler.proofToken(),
                        out.getAbsolutePath(), out.length(),
                        img.getWidth(), img.getHeight());
            } else if (UI_SHELL) {
                // #149 UI1: same contract as the spike lane — the shell's
                // profiler token is the payload for the §32.19 UI budget.
                LOGGER.info("Delta client smoke: UI SHELL OK world={} profiler={} "
                                + "snapshot={} bytes={} image={}x{}",
                        worldId,
                        shellScreen == null ? "none" : shellScreen.profiler.proofToken(),
                        out.getAbsolutePath(), out.length(),
                        img.getWidth(), img.getHeight());
            } else {
                LOGGER.info("Delta client smoke: CLIENT SNAPSHOT OK world={} settleTicks={} "
                                + "stats={} snapshot={} bytes={} image={}x{}",
                        worldId, SETTLE_TICKS, describeStats(stats),
                        out.getAbsolutePath(), out.length(), img.getWidth(), img.getHeight());
            }
        } catch (Exception e) {
            fail("snapshot-copy-failed", "error=" + e);
            return;
        }
        Runtime.getRuntime().halt(0);
    }

    /** Space-free changed,unknown pairs for the diag lines. */
    private static String describeCounts(PreviewCounts.Counts c) {
        return c == null ? "none" : c.changed() + "," + c.unknown();
    }

    /**
     * Client-side half of the deterministic anchor: move the player to the
     * world's stored spawn and pin the rotation, so the player-centered
     * demo box seeds at the anchor and the camera starts there. Join
     * placement itself varies across runs (measured 2026-12-12 — the same
     * pristine fixture placed the player at (-10,69,-6) and (4,66,-6) on
     * consecutive runs), and the demo box seeds from
     * {@code player.blockPosition()}.
     *
     * <p>The server's copy of the player is anchored by
     * {@link #onServerTickPost}: without that half the integrated server
     * rubber-bands this one back to its own (varying) placement — measured
     * 2026-12-12: a client-side setPos alone left the camera 3 blocks off
     * the anchor at shot time.
     */
    private static void stageDeterministicScene(Minecraft mc) {
        LevelData.RespawnData rd = mc.level.getRespawnData();
        if (rd != null && rd.pos() != null) {
            anchorPos = rd.pos();
            mc.player.setPos(anchorPos.getX() + 0.5, anchorPos.getY(),
                    anchorPos.getZ() + 0.5);
            mc.player.setDeltaMovement(Vec3.ZERO);
            LOGGER.info("Delta client smoke: diag anchor={} clientSet=true",
                    anchorPos.toShortString());
        } else {
            LOGGER.warn("Delta client smoke: no respawn anchor; spawn lottery remains");
        }
        mc.player.setYRot(CAMERA_Y_ROT);
        mc.player.setXRot(CAMERA_X_ROT);
    }

    /** The anchor the client pinned; consumed by the server-side half. */
    private static BlockPos anchorPos;

    /** True once the server-side anchor teleport has run (server thread). */
    private static boolean serverAnchored;

    /**
     * Server-side half of the deterministic anchor: teleport the server's
     * copy of the player to the same stored-spawn anchor, so no position
     * correction pulls the client off it. {@code ServerTickEvent.Post}
     * fires on the server thread; entity mutation stays there. Retries
     * until login completes (the player may not be in the list yet).
     */
    @SubscribeEvent
    public static void onServerTickPost(ServerTickEvent.Post event) {
        if (serverAnchored || anchorPos == null) {
            return; // the client pin tick has not run yet; retry next tick
        }
        ServerPlayer serverPlayer = event.getServer().getPlayerList().getPlayers()
                .stream().findFirst().orElse(null);
        if (serverPlayer == null) {
            return; // login not complete yet; retry next tick
        }
        serverPlayer.teleportTo(event.getServer().overworld(),
                anchorPos.getX() + 0.5, anchorPos.getY(), anchorPos.getZ() + 0.5,
                Set.of(), CAMERA_Y_ROT, CAMERA_X_ROT, false);
        serverAnchored = true;
        LOGGER.info("Delta client smoke: diag server-anchor={} applied",
                anchorPos.toShortString());
    }

    /** Space-free key:value pairs so the proof line stays greppable. */
    private static String describeStats(GhostMeshEngine.JobStats s) {
        if (s == null) {
            return "none";
        }
        return "jobId:" + s.jobId() + ",level:" + s.level()
                + ",sections:" + s.sections() + ",quads:" + s.quads()
                + ",vertices:" + s.vertices() + ",buildNanos:" + s.buildNanos()
                + ",meshBytes:" + s.meshBytes();
    }

    /** Keys in the injected pseudo-locale (the proof line's keys= token). */
    private static int pseudoKeys;

    /**
     * #169 UI5d: inject the pseudo-locale Language and self-check it —
     * markers must survive resolution and %s placeholders must be
     * preserved exactly (MC formats arguments into the resolved string;
     * a mangled placeholder breaks the string). A failed self-check is
     * an infrastructure failure, never a silent pass.
     */
    private static void injectPseudoLocale() {
        PseudoLanguage lang = PseudoLanguage.fromShippedLang();
        Language.inject(lang);
        pseudoKeys = lang.keyCount();
        String probe = Language.getInstance().getOrDefault("delta.ui.menu.help", "?");
        String argsProbe = Language.getInstance()
                .getOrDefault("delta.command.fill.accepted", "?");
        boolean markers = probe.startsWith(PseudoLocale.LEFT_MARKER)
                && probe.endsWith(PseudoLocale.RIGHT_MARKER);
        boolean args = PseudoLocale.countPlaceholders(argsProbe) == 1;
        if (!markers || !args) {
            fail("pseudo-locale-verify", "markers=" + markers + " args=" + args);
        }
        LOGGER.info("Delta client smoke: pseudo-locale injected (keys={})", pseudoKeys);
    }

    private static void fail(String reason, String detail) {
        LOGGER.error("Delta client smoke: CLIENT SNAPSHOT FAIL reason={} {} phase={} ticks={}",
                reason, detail, phase, ticks);
        Runtime.getRuntime().halt(1);
    }
}
