package com.aomarai.delta.network;

import com.aomarai.delta.DeltaMod;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * Dev-verification logger for the server-to-client operation payloads: one
 * debug line per received payload, so the round trip is observable in dev
 * runs before the M5 UI replaces it.
 */
public final class S2COpsLogger {

    private S2COpsLogger() {}

    public static void log(CustomPacketPayload payload, IPayloadContext context) {
        DeltaMod.LOGGER.debug("Delta s2c payload received: {} (player={})",
                payload.type().id(), context.player().getName().getString());
    }
}
