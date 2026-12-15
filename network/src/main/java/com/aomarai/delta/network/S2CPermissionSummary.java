package com.aomarai.delta.network;

import com.aomarai.delta.core.DeltaIds;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * The player's effective permission summary (§19.3 item 2, §19.4, #144):
 * the server-resolved gates the client UI shows tool actions behind
 * (§19.3 item 4 — the client never re-derives permissions; it does not
 * know the server's configured operator/admin levels). Sent right after
 * an accepted handshake and re-sent on every permission change (§19.4
 * "the server re-sends the summary"), so the UI gate and the enforcement
 * always carry the same shape.
 *
 * <p>Every flag is the SERVER's resolution of the §19.4 order — explicit
 * node grant, then the operator/admin-level default, then deny — for the
 * current configuration. {@code canMutate} is the tool-independent
 * capability (base editor permission + the creative gate); the per-tool
 * flags carry the {@code editor.tool.*} resolution (§19.5 command table).
 * Protocol v5: additive — no existing payload changed shape.
 */
public record S2CPermissionSummary(
        int protocolVersion,
        int permissionLevelId,
        boolean canUse,
        boolean canMutate,
        boolean canFill,
        boolean canReplace,
        boolean canCopy,
        boolean canCut,
        boolean canPaste,
        boolean canUndo,
        boolean canBypassLimits,
        boolean canBypassRegions) implements CustomPacketPayload {

    public static final Type<S2CPermissionSummary> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(DeltaIds.MODID, "s2c_permission_summary"));

    public static final StreamCodec<FriendlyByteBuf, S2CPermissionSummary> CODEC = StreamCodec.of(
            (buf, msg) -> {
                buf.writeVarInt(msg.protocolVersion());
                buf.writeVarInt(msg.permissionLevelId());
                buf.writeBoolean(msg.canUse());
                buf.writeBoolean(msg.canMutate());
                buf.writeBoolean(msg.canFill());
                buf.writeBoolean(msg.canReplace());
                buf.writeBoolean(msg.canCopy());
                buf.writeBoolean(msg.canCut());
                buf.writeBoolean(msg.canPaste());
                buf.writeBoolean(msg.canUndo());
                buf.writeBoolean(msg.canBypassLimits());
                buf.writeBoolean(msg.canBypassRegions());
            },
            buf -> new S2CPermissionSummary(
                    buf.readVarInt(),
                    buf.readVarInt(),
                    buf.readBoolean(),
                    buf.readBoolean(),
                    buf.readBoolean(),
                    buf.readBoolean(),
                    buf.readBoolean(),
                    buf.readBoolean(),
                    buf.readBoolean(),
                    buf.readBoolean(),
                    buf.readBoolean(),
                    buf.readBoolean()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
