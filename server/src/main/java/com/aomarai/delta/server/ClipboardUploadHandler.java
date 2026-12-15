package com.aomarai.delta.server;

import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.network.C2SClipboardBegin;
import com.aomarai.delta.network.C2SClipboardChunk;
import com.aomarai.delta.network.C2SClipboardEnd;
import com.aomarai.delta.network.ClipboardUploadStatus;
import com.aomarai.delta.network.DeltaProtocol;
import com.aomarai.delta.network.S2CClipboardStatus;
import com.aomarai.delta.core.ErrorCode;
import java.util.function.Consumer;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.permissions.Permission;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * Server-side handler for the clipboard-upload payloads (#136, §20.5/§20.6).
 * Thin pipeline around {@link ClipboardTransfers}, the {@link
 * OpRequestHandler} shape: identity from the connection and never from the
 * packet (§hard rule 4), permission before any state is touched, typed
 * rejection codes on the wire (§22.6) with player-facing keys derived
 * client-side (§22.7 CL-10).
 *
 * <p>Permission (§ design :1493, Operators group): the
 * {@code delta:editor.clipboard.import} node OR operator level ≥
 * {@link OpAdmission#DEFAULT_OPERATOR_LEVEL} — the same admission shape as
 * {@code editor.use}. The check runs on every upload packet: a mid-stream
 * permission change takes effect on the next chunk, not just the next begin.
 *
 * <p>Replies are connection-bound {@link PacketDistributor} sends (the
 * {@code deferredReply} pattern): {@code context::reply} is only valid
 * during the handler call, while the manager stores the reply for the idle
 * sweep and replies must survive across packets.
 */
public final class ClipboardUploadHandler {

    private ClipboardUploadHandler() {}

    public static void handle(C2SClipboardBegin payload, IPayloadContext context) {
        ServerPlayer player = serverPlayer(context);
        if (player == null) {
            return;
        }
        Consumer<S2CClipboardStatus> reply = statusReply(player);
        if (payload.protocolVersion() != DeltaProtocol.PROTOCOL_VERSION) {
            reject(reply, payload.transferId(), ErrorCode.E_VERSION);
            return;
        }
        if (!canImport(player)) {
            reject(reply, payload.transferId(), ErrorCode.E_NOT_PERMITTED);
            return;
        }
        if (payload.malformed()) {
            reject(reply, payload.transferId(), ErrorCode.E_MALFORMED);
            return;
        }
        ClipboardTransfers.INSTANCE.begin(actorId(player), reply, payload.transferId(),
                payload.declaredBytes(), payload.formatTag(), payload.artifactChecksum());
    }

    public static void handle(C2SClipboardChunk payload, IPayloadContext context) {
        ServerPlayer player = serverPlayer(context);
        if (player == null) {
            return;
        }
        Consumer<S2CClipboardStatus> reply = statusReply(player);
        if (payload.protocolVersion() != DeltaProtocol.PROTOCOL_VERSION) {
            reject(reply, payload.transferId(), ErrorCode.E_VERSION);
            return;
        }
        if (!canImport(player)) {
            reject(reply, payload.transferId(), ErrorCode.E_NOT_PERMITTED);
            return;
        }
        if (payload.malformed()) {
            reject(reply, payload.transferId(), ErrorCode.E_MALFORMED);
            return;
        }
        ClipboardTransfers.INSTANCE.chunk(actorId(player), reply, payload.transferId(),
                payload.sequenceNumber(), payload.checksum(), payload.data());
    }

    public static void handle(C2SClipboardEnd payload, IPayloadContext context) {
        ServerPlayer player = serverPlayer(context);
        if (player == null) {
            return;
        }
        Consumer<S2CClipboardStatus> reply = statusReply(player);
        if (payload.protocolVersion() != DeltaProtocol.PROTOCOL_VERSION) {
            reject(reply, payload.transferId(), ErrorCode.E_VERSION);
            return;
        }
        if (!canImport(player)) {
            reject(reply, payload.transferId(), ErrorCode.E_NOT_PERMITTED);
            return;
        }
        ClipboardTransfers.INSTANCE.end(actorId(player), reply, payload.transferId());
    }

    /**
     * Identity guard: a server-bound upload packet on a non-player
     * connection is a wiring bug or an attack — drop it (there is no player
     * to correlate a rejection to), the {@code OpRequestHandler} pattern.
     */
    private static ServerPlayer serverPlayer(IPayloadContext context) {
        Player sender = context.player();
        if (!(sender instanceof ServerPlayer player)) {
            DeltaMod.LOGGER.warn("Delta clipboard upload on non-player connection: {}",
                    sender.getName().getString());
            return null;
        }
        return player;
    }

    /**
     * The import decision, pure for testing (§21.9): the editor clipboard
     * import node OR operator level ≥ the default operator level.
     */
    static boolean canImport(int permissionLevelId, boolean hasImportNode) {
        return hasImportNode || permissionLevelId >= OpAdmission.DEFAULT_OPERATOR_LEVEL;
    }

    static boolean canImport(ServerPlayer player) {
        PermissionSet permissions = player.permissions();
        // Level id 0 is the everyone-level and the fallback for permission
        // sets that expose no level (OpRequestHandler.playerFacts pattern).
        int permissionLevelId = permissions instanceof LevelBasedPermissionSet levelSet
                ? levelSet.level().id()
                : 0;
        boolean hasImportNode = permissions.hasPermission(
                Permission.Atom.create(
                        Identifier.fromNamespaceAndPath(DeltaMod.MODID, "editor.clipboard.import")));
        return canImport(permissionLevelId, hasImportNode);
    }

    /**
     * The export decision, pure for testing (§21.9): the editor clipboard
     * export node OR operator level ≥ the default operator level — the
     * §19.5 permissions table (:1494 "Save clipboard to server or client
     * file — Operators"). Used by {@code /edit save} (#137).
     */
    static boolean canExport(int permissionLevelId, boolean hasExportNode) {
        return hasExportNode || permissionLevelId >= OpAdmission.DEFAULT_OPERATOR_LEVEL;
    }

    static boolean canExport(ServerPlayer player) {
        PermissionSet permissions = player.permissions();
        int permissionLevelId = permissions instanceof LevelBasedPermissionSet levelSet
                ? levelSet.level().id()
                : 0;
        boolean hasExportNode = permissions.hasPermission(
                Permission.Atom.create(
                        Identifier.fromNamespaceAndPath(DeltaMod.MODID, "editor.clipboard.export")));
        return canExport(permissionLevelId, hasExportNode);
    }

    /** The audit actor id (§25.3): a player uuid string, matching {@link ClipboardStore}. */
    private static String actorId(ServerPlayer player) {
        return player.getUUID().toString();
    }

    /**
     * Connection-bound reply sink: sends each status via
     * {@link PacketDistributor} and never throws — a failed send (closed
     * connection) must not fail the upload pipeline (OpRequestHandler
     * deferredReply pattern).
     */
    private static Consumer<S2CClipboardStatus> statusReply(ServerPlayer player) {
        return status -> {
            try {
                PacketDistributor.sendToPlayer(player, status);
            } catch (RuntimeException e) {
                DeltaMod.LOGGER.debug("Dropped Delta upload reply (connection closed)", e);
            }
        };
    }

    private static void reject(Consumer<S2CClipboardStatus> reply, long transferId,
            ErrorCode code) {
        reply.accept(new S2CClipboardStatus(DeltaProtocol.PROTOCOL_VERSION, transferId,
                ClipboardUploadStatus.REJECTED, 0L, 0L, code));
    }
}
