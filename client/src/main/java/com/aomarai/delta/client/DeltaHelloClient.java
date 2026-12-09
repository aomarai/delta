package com.aomarai.delta.client;

import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.network.C2SHello;
import com.aomarai.delta.network.DeltaProtocol;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;

/**
 * Client join sender (§6.1): sends {@link C2SHello} as soon as the local
 * player finishes login, so the server can accept or reject the session
 * before any operation request is possible.
 *
 * <p>Fires from {@link ClientPlayerNetworkEvent.LoggingIn}, which NeoForge
 * patches into {@code ClientPacketListener.handleLogin} (PLAY phase —
 * connection and payload registry are ready by then). FML routes the
 * handler to the game bus automatically (it is not an {@code IModBusEvent}).
 * Dist.CLIENT-guarded like {@code DeltaModClient}; singleplayer coverage is
 * confirmed by the #48 end-to-end tests.
 */
@EventBusSubscriber(modid = DeltaMod.MODID, value = Dist.CLIENT)
public final class DeltaHelloClient {

    private DeltaHelloClient() {}

    @SubscribeEvent
    public static void onLoggingIn(ClientPlayerNetworkEvent.LoggingIn event) {
        ClientPacketDistributor.sendToServer(new C2SHello(DeltaProtocol.PROTOCOL_VERSION));
        DeltaMod.LOGGER.info("Delta: sent hello (protocol version {}) for {}",
                DeltaProtocol.PROTOCOL_VERSION, event.getPlayer().getName().getString());
    }
}
