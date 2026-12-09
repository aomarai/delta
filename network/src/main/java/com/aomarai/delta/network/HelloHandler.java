package com.aomarai.delta.network;

import com.aomarai.delta.DeltaMod;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * Server-side handler for {@link C2SHello} (§6.1): decides acceptance via
 * {@link HandshakePolicy} and replies. Runs on the main thread — the
 * registration uses {@link net.neoforged.neoforge.network.registration.HandlerThread#MAIN}
 * because handlers touch player-facing APIs.
 */
public final class HelloHandler {

    /**
     * Whether the server currently allows editor operations. Hardcoded
     * until the server config lands (#46, #47); the decision logic itself
     * is pure and already unit-tested.
     */
    private static final boolean EDITOR_ENABLED = true;

    private HelloHandler() {}

    public static void handle(C2SHello payload, IPayloadContext context) {
        S2CHelloReply reply = HandshakePolicy.decide(payload.protocolVersion(), EDITOR_ENABLED);
        String player = context.player().getName().getString();
        if (reply.accepted()) {
            DeltaMod.LOGGER.info("Delta handshake accepted: player={} protocolVersion={}",
                    player, payload.protocolVersion());
        } else {
            DeltaMod.LOGGER.warn("Delta handshake rejected: player={} protocolVersion={} reason={}",
                    player, payload.protocolVersion(),
                    reply.rejectReason().orElse(RejectReason.MALFORMED));
        }
        context.reply(reply);
    }
}
