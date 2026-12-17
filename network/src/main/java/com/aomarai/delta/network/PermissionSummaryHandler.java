package com.aomarai.delta.network;

import com.mojang.logging.LogUtils;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.slf4j.Logger;

/**
 * Client-side handler for {@link S2CPermissionSummary} (registered
 * play-to-client, §6.1): logs the summary the server sent — the same
 * side-safe logger shape as {@link S2COpsLogger} — and retains the
 * latest one for the UI gates (§19.3 item 4: tool availability per the
 * summary), which landed with the builder surface (#165 UI3d: the
 * builder hotbar dims the slots the server denies, reason on hover).
 * Thread safety: the payload handler and {@link #latest()} are both
 * main-thread; the AtomicReference only documents that intent (AGENTS:
 * every type crossing a thread boundary says so here).
 */
public final class PermissionSummaryHandler {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** Latest received summary; empty until the server sends one. */
    private static final AtomicReference<S2CPermissionSummary> LATEST =
            new AtomicReference<>();

    private PermissionSummaryHandler() {}

    public static void handle(S2CPermissionSummary payload, IPayloadContext context) {
        LATEST.set(payload);
        LOGGER.info("Delta permission summary: level={} use={} mutate={} undo={} "
                        + "fill={} replace={} copy={} cut={} paste={} bypassLimits={} "
                        + "bypassRegions={}",
                payload.permissionLevelId(), payload.canUse(), payload.canMutate(),
                payload.canUndo(), payload.canFill(), payload.canReplace(), payload.canCopy(),
                payload.canCut(), payload.canPaste(), payload.canBypassLimits(),
                payload.canBypassRegions());
    }

    /** The latest summary the server sent, or empty before the first. */
    public static Optional<S2CPermissionSummary> latest() {
        return Optional.ofNullable(LATEST.get());
    }
}
