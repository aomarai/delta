package com.aomarai.delta.network;

import com.aomarai.delta.core.DeltaIds;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Editor warning (M15, #285): a server advisory to the client (e.g. an
 * edit beyond real chunk range). Player text is a translation key
 * (§22.7), never a concatenated string.
 */
public record S2CEditorWarning(int protocolVersion, long requestId, String warningKey)
        implements CustomPacketPayload {

    public static final Type<S2CEditorWarning> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(DeltaIds.MODID, "s2c_editor_warning"));

    public static final StreamCodec<FriendlyByteBuf, S2CEditorWarning> CODEC = StreamCodec.of(
            (buf, msg) -> {
                buf.writeVarInt(msg.protocolVersion());
                buf.writeVarLong(msg.requestId());
                buf.writeUtf(msg.warningKey());
            },
            buf -> new S2CEditorWarning(buf.readVarInt(), buf.readVarLong(), buf.readUtf()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
