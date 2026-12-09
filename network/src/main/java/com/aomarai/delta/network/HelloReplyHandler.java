package com.aomarai.delta.network;

import com.aomarai.delta.DeltaMod;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * Client-side handler for {@link S2CHelloReply} (registered play-to-client,
 * §6.1): shows the rejection reason in chat when the handshake was refused.
 * Side-safe — {@code Player#displayClientMessage} is common API, so this
 * lives in the shared module without violating §hard rule 2.
 */
public final class HelloReplyHandler {

    private HelloReplyHandler() {}

    public static void handle(S2CHelloReply payload, IPayloadContext context) {
        if (payload.accepted()) {
            DeltaMod.LOGGER.info("Delta handshake complete: protocolVersion={}",
                    payload.protocolVersion());
            return;
        }
        RejectReason reason = payload.rejectReason().orElse(RejectReason.MALFORMED);
        String message = "Delta: handshake rejected (" + reason.name() + ")";
        DeltaMod.LOGGER.warn(message);
        context.player().displayClientMessage(Component.literal(message), true);
    }
}
