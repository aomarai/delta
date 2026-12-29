package com.aomarai.delta.network;

import com.aomarai.delta.core.DeltaIds;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * Custom-block registration sync (M15, #285): the server's
 * {@code CustomBlockRegistry} pushed to the client. Unknown ids are
 * rejected with typed errors (§22.6).
 */
public record S2CCustomBlockSync(int protocolVersion, long requestId, String[] blockIds)
        implements CustomPacketPayload {

    public static final Type<S2CCustomBlockSync> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(DeltaIds.MODID, "s2c_custom_block_sync"));

    public static final StreamCodec<FriendlyByteBuf, S2CCustomBlockSync> CODEC = StreamCodec.of(
            (buf, msg) -> {
                buf.writeVarInt(msg.protocolVersion());
                buf.writeVarLong(msg.requestId());
                buf.writeVarInt(msg.blockIds().length);
                for (String id : msg.blockIds()) {
                    buf.writeUtf(id);
                }
            },
            buf -> {
                int protocolVersion = buf.readVarInt();
                long requestId = buf.readVarLong();
                String[] ids = new String[buf.readVarInt()];
                for (int i = 0; i < ids.length; i++) {
                    ids[i] = buf.readUtf();
                }
                return new S2CCustomBlockSync(protocolVersion, requestId, ids);
            });

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
