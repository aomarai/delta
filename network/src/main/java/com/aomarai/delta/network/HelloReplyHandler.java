package com.aomarai.delta.network;

import com.mojang.logging.LogUtils;
import java.util.Locale;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.slf4j.Logger;

/**
 * Client-side handler for {@link S2CHelloReply} (registered play-to-client,
 * §6.1): shows the rejection reason in chat when the handshake was refused.
 * Side-safe — {@code Player#displayClientMessage} is common API, so this
 * lives in the shared module without violating §hard rule 2.
 */
public final class HelloReplyHandler {

    private static final Logger LOGGER = LogUtils.getLogger();

    private HelloReplyHandler() {}

    public static void handle(S2CHelloReply payload, IPayloadContext context) {
        if (payload.accepted()) {
            LOGGER.info("Delta handshake complete: protocolVersion={}",
                    payload.protocolVersion());
            return;
        }
        RejectReason reason = payload.rejectReason().orElse(RejectReason.MALFORMED);
        // The log line stays a literal (server log, not player copy); the
        // player-facing text is a lang key (§22.7), never concatenated copy.
        LOGGER.warn("Delta: handshake rejected ({})", reason.name());
        context.player().displayClientMessage(Component.translatable(
                "delta.handshake_rejected." + reason.name().toLowerCase(Locale.ROOT)), true);
    }
}
