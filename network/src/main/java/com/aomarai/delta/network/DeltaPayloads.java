package com.aomarai.delta.network;

import com.aomarai.delta.DeltaMod;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadHandler;
import net.neoforged.neoforge.network.registration.HandlerThread;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * Payload registration (§6.1, ADR-06): every Delta payload is registered
 * as {@code optional()} — vanilla clients and servers are unaffected by
 * Delta's absence — and {@code executesOn(MAIN)} because the handlers
 * touch player-facing APIs.
 *
 * <p>FML routes {@code @SubscribeEvent} methods by event type:
 * {@link RegisterPayloadHandlersEvent} is an {@code IModBusEvent}, so the
 * handler lands on the mod bus automatically (FML 10 has no explicit bus
 * attribute).
 *
 * <p>{@link #PAYLOADS} is the single source of truth: the registration
 * loop below and the schema snapshot test (§12) both read this table, so
 * registration and snapshot can never diverge.
 */
@EventBusSubscriber(modid = DeltaMod.MODID)
public final class DeltaPayloads {

    /**
     * One registrable payload: channel, codec, direction, class and handler.
     *
     * @param type         channel identifier ({@code delta:<name>})
     * @param codec        wire codec, first field always the protocol version
     * @param direction    which side the payload travels toward
     * @param payloadClass the record class; the schema snapshot reflects it
     * @param handler      side-appropriate handler for this payload type
     */
    public record PayloadSpec<T extends CustomPacketPayload>(
            CustomPacketPayload.Type<T> type,
            StreamCodec<? super FriendlyByteBuf, T> codec,
            PayloadDirection direction,
            Class<T> payloadClass,
            IPayloadHandler<T> handler) {}

    /**
     * All Delta payloads in registration order. Wire-relevant facts (channel
     * names, directions, record component order, enum ordinals) are pinned
     * by the schema snapshot.
     */
    public static final List<PayloadSpec<? extends CustomPacketPayload>> PAYLOADS = List.of(
            new PayloadSpec<>(C2SHello.TYPE, C2SHello.CODEC, PayloadDirection.TO_SERVER,
                    C2SHello.class, HelloHandler::handle),
            new PayloadSpec<>(S2CHelloReply.TYPE, S2CHelloReply.CODEC, PayloadDirection.TO_CLIENT,
                    S2CHelloReply.class, HelloReplyHandler::handle),
            new PayloadSpec<>(C2SOpRequest.TYPE, C2SOpRequest.CODEC, PayloadDirection.TO_SERVER,
                    C2SOpRequest.class, OpRequestHandler::handle),
            new PayloadSpec<>(S2COpAccepted.TYPE, S2COpAccepted.CODEC, PayloadDirection.TO_CLIENT,
                    S2COpAccepted.class, S2COpsLogger::log),
            new PayloadSpec<>(S2COpRejected.TYPE, S2COpRejected.CODEC, PayloadDirection.TO_CLIENT,
                    S2COpRejected.class, S2COpsLogger::log),
            new PayloadSpec<>(S2CProgress.TYPE, S2CProgress.CODEC, PayloadDirection.TO_CLIENT,
                    S2CProgress.class, S2COpsLogger::log),
            new PayloadSpec<>(S2COpCompleted.TYPE, S2COpCompleted.CODEC, PayloadDirection.TO_CLIENT,
                    S2COpCompleted.class, S2COpsLogger::log));

    private DeltaPayloads() {}

    @SubscribeEvent
    public static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar(DeltaMod.MODID)
                .versioned(DeltaProtocol.PROTOCOL_VERSION_STRING)
                .optional()
                .executesOn(HandlerThread.MAIN);
        for (PayloadSpec<? extends CustomPacketPayload> spec : PAYLOADS) {
            registerOne(registrar, spec);
        }
        DeltaMod.LOGGER.info("Delta registered {} network payloads (protocol version {})",
                PAYLOADS.size(), DeltaProtocol.PROTOCOL_VERSION);
    }

    /**
     * Raw-typed dispatch: the spec table is heterogeneous, so the generic
     * parameters are cast to raw once, here. The cast is safe by
     * construction — each spec's type, codec and handler are built from the
     * same payload class.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void registerOne(PayloadRegistrar registrar,
            PayloadSpec<? extends CustomPacketPayload> spec) {
        if (spec.direction() == PayloadDirection.TO_SERVER) {
            registrar.playToServer((CustomPacketPayload.Type) spec.type(),
                    (StreamCodec) spec.codec(), (IPayloadHandler) spec.handler());
        } else {
            registrar.playToClient((CustomPacketPayload.Type) spec.type(),
                    (StreamCodec) spec.codec(), (IPayloadHandler) spec.handler());
        }
    }
}
