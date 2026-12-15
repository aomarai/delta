package com.aomarai.delta.network;

import com.mojang.logging.LogUtils;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.slf4j.Logger;

/**
 * Client-side handler for {@link S2CPermissionSummary} (registered
 * play-to-client, §6.1): logs the summary the server sent — the same
 * side-safe logger shape as {@link S2COpsLogger}. The editor UI gates
 * (§19.3 item 4: tool availability per the summary) read these flags
 * when the UI ladder lands; until then the receipt is the proof the
 * summary channel carries. Side-safe — logging only, no client state.
 */
public final class PermissionSummaryHandler {

    private static final Logger LOGGER = LogUtils.getLogger();

    private PermissionSummaryHandler() {}

    public static void handle(S2CPermissionSummary payload, IPayloadContext context) {
        LOGGER.info("Delta permission summary: level={} use={} mutate={} undo={} "
                        + "fill={} replace={} copy={} cut={} paste={} bypassLimits={} "
                        + "bypassRegions={}",
                payload.permissionLevelId(), payload.canUse(), payload.canMutate(),
                payload.canUndo(), payload.canFill(), payload.canReplace(), payload.canCopy(),
                payload.canCut(), payload.canPaste(), payload.canBypassLimits(),
                payload.canBypassRegions());
    }
}
