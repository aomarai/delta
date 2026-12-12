package com.aomarai.delta.client.dev;

import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.client.preview.GhostMeshEngine;
import com.aomarai.delta.client.preview.PreviewOverlay;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import javax.imageio.ImageIO;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ScreenshotEvent;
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
 * <p>State machine (client thread — {@link ClientTickEvent.Post} fires
 * there): wait for world ready (level + player) → settle N ticks so chunks
 * load, the {@code DELTA_DEV_PREVIEW} demo seeds and the ghost mesh job
 * completes → grab a screenshot through the vanilla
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

    private static final Logger LOGGER = LoggerFactory.getLogger("delta.client.smoke");

    private static final String worldId = gate();

    /** Read once at class init — the gate is fixed for the session. */
    private static final boolean ENABLED = worldId != null;

    static {
        if (ENABLED) {
            // Class init fires at bus registration (mod construction), so
            // this proves the gate wiring before the render loop starts.
            LOGGER.info("Delta client smoke: harness enabled (world={}, env={})",
                    worldId, DEV_ENV);
        }
    }

    // Budgets are wall-clock generous by design: a software-GL shared
    // runner (§17.14) boots and loads slowly, and a timeout must be an
    // infrastructure signal, never a false preview regression.
    /** Boot + quick-play join + level load, from the first client tick. */
    private static final int WORLD_READY_TIMEOUT_TICKS = 2400;
    /** Chunks + demo seed + mesh submit/build after the world is ready. */
    private static final int SETTLE_TICKS = 200;
    /** How long to wait for the demo's mesh job stats before shooting anyway. */
    private static final int STATS_TIMEOUT_TICKS = 120;
    /** GPU readback completion (ScreenshotEvent) after the grab. */
    private static final int COLLECT_TIMEOUT_TICKS = 240;
    /** PNG write stability: non-zero size unchanged for this many ticks. */
    private static final int STABLE_TICKS = 6;

    private enum Phase { WAIT_WORLD, SETTLE, WAIT_STATS, SHOOT, COLLECT, DONE }

    private static Phase phase = Phase.WAIT_WORLD;
    private static int ticks;
    /** Newest completed mesh job when the shot is taken (null → stats=none). */
    private static GhostMeshEngine.JobStats stats;

    /** Set by {@link #onScreenshot} on the readback thread; read on ticks. */
    private static volatile File capturedFile;
    /** Size-polling state for the COLLECT phase (client thread only). */
    private static long lastLen = -1;
    private static int stable;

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
                    phase = Phase.SETTLE;
                    ticks = 0;
                    LOGGER.info("Delta client smoke: world joined, settling");
                } else if (++ticks > WORLD_READY_TIMEOUT_TICKS) {
                    fail("world-not-ready",
                            "screen=" + (mc.screen == null ? "none"
                                    : mc.screen.getClass().getSimpleName()));
                }
            }
            case SETTLE -> {
                if (++ticks >= SETTLE_TICKS) {
                    phase = Phase.WAIT_STATS;
                    ticks = 0;
                }
            }
            case WAIT_STATS -> {
                stats = PreviewOverlay.meshEngine().lastStats();
                if (stats != null) {
                    phase = Phase.SHOOT;
                } else if (++ticks > STATS_TIMEOUT_TICKS) {
                    phase = Phase.SHOOT; // shoot anyway; proof says stats=none
                }
            }
            case SHOOT -> {
                capturedFile = null;
                lastLen = -1;
                stable = 0;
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
            File out = new File(mc.gameDirectory, SNAPSHOT_NAME);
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
            LOGGER.info("Delta client smoke: CLIENT SNAPSHOT OK world={} settleTicks={} "
                            + "stats={} snapshot={} bytes={} image={}x{}",
                    worldId, SETTLE_TICKS, describeStats(stats),
                    out.getAbsolutePath(), out.length(), img.getWidth(), img.getHeight());
        } catch (Exception e) {
            fail("snapshot-copy-failed", "error=" + e);
            return;
        }
        Runtime.getRuntime().halt(0);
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

    private static void fail(String reason, String detail) {
        LOGGER.error("Delta client smoke: CLIENT SNAPSHOT FAIL reason={} {} phase={} ticks={}",
                reason, detail, phase, ticks);
        Runtime.getRuntime().halt(1);
    }
}
