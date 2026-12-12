package com.aomarai.delta.network;

import com.mojang.logging.LogUtils;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.slf4j.Logger;

/**
 * Dev-verification logger for the server-to-client operation payloads: one
 * debug line per received payload, so the round trip is observable in dev
 * runs until the client editor UI replaces it (rejection-display boundary:
 * {@link S2COpRejected}).
 */
public final class S2COpsLogger {

    private static final Logger LOGGER = LogUtils.getLogger();

    private S2COpsLogger() {}

    public static void log(CustomPacketPayload payload, IPayloadContext context) {
        LOGGER.debug("Delta s2c payload received: {} (player={})",
                payload.type().id(), context.player().getName().getString());
    }
}
