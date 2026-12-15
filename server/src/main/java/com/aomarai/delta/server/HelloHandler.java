package com.aomarai.delta.server;

import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.network.C2SHello;
import com.aomarai.delta.network.HandshakePolicy;
import com.aomarai.delta.network.RejectReason;
import com.aomarai.delta.network.S2CHelloReply;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * Server-side handler for {@link C2SHello} (§6.1): decides acceptance via
 * the pure {@link HandshakePolicy} and replies. Runs on the main thread —
 * the registration uses {@link net.neoforged.neoforge.network.registration.HandlerThread#MAIN}
 * because handlers touch player-facing APIs.
 *
 * <p>#44 moved this out of {@code :network}: handshake handling is
 * server-side logic (§hard rule 2) and belongs with the rest of the
 * server pipeline. The decision logic itself is pure and already
 * unit-tested in {@code :network}.
 *
 * <p>An accepted handshake also carries the player's effective permission
 * summary (§19.3 item 2, §19.4, #144 — protocol v5): the client UI gate
 * (§19.3 item 4) and {@link PermissionEvents} re-sends on every permission
 * change keep one shape.
 */
public final class HelloHandler {

    /**
     * Whether the server currently allows editor operations. Always true:
     * the server config (DeltaConfig) has landed but defines no
     * editor-enabled key; adding one is a design decision left open. The
     * decision logic itself is pure and already unit-tested.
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
        if (reply.accepted() && context.player() instanceof ServerPlayer summaryTarget) {
            PermissionSummary.send(summaryTarget);
        }
    }
}
