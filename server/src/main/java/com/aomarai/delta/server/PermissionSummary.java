package com.aomarai.delta.server;

import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.network.DeltaProtocol;
import com.aomarai.delta.network.S2CPermissionSummary;
import com.aomarai.delta.server.OpAdmission.PermissionSettings;
import com.aomarai.delta.server.OpAdmission.PlayerFacts;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionSet;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Builds and sends the §19.3 permission summary (protocol v5, #144): the
 * server-resolved gates the client UI shows tool actions behind (§19.3
 * item 4 — the client never re-derives permissions; it does not know the
 * server's configured operator/admin levels). Sent on the accepted
 * handshake ({@link HelloHandler}) and re-sent on every permission change
 * (§19.4, {@link PermissionEvents}).
 *
 * <p>Every flag resolves through the SAME pure {@link OpAdmission} gates
 * enforcement uses — the summary can never disagree with the decision.
 */
final class PermissionSummary {

    private PermissionSummary() {}

    /** The summary for a player under the current configured policy. */
    static S2CPermissionSummary forPlayer(ServerPlayer player) {
        PermissionSet permissions = player.permissions();
        // No tool key: the summary carries EVERY tool's resolution, and
        // the tool-independent flags (use, mutate, undo, bypass) do not
        // depend on one (§19.4).
        PlayerFacts facts = OpRequestHandler.playerFacts(player, null);
        PermissionSettings policy = OpRequestHandler.permissionsFromConfig();
        int levelId = facts.permissionLevelId();
        boolean canUse = OpAdmission.hasEditorUse(facts, policy);
        return new S2CPermissionSummary(DeltaProtocol.PROTOCOL_VERSION, levelId,
                canUse,
                // canMutate is tool-independent: base permission + the
                // creative gate (the per-tool flags carry tool resolution).
                canUse && OpAdmission.creativeGate(facts, policy),
                toolCan(permissions, facts, policy, EditorNodes.TOOL_FILL),
                toolCan(permissions, facts, policy, EditorNodes.TOOL_REPLACE),
                toolCan(permissions, facts, policy, EditorNodes.TOOL_COPY),
                toolCan(permissions, facts, policy, EditorNodes.TOOL_CUT),
                toolCan(permissions, facts, policy, EditorNodes.TOOL_PASTE),
                OpAdmission.hasHistoryUndo(facts, policy),
                OpAdmission.bypassLimits(facts, policy),
                OpAdmission.bypassRegions(facts, policy));
    }

    /** One tool's §19.4 resolution: explicit node OR operator-level default. */
    private static boolean toolCan(PermissionSet permissions, PlayerFacts facts,
            PermissionSettings policy, String toolKey) {
        return OpAdmission.toolGranted(
                EditorNodes.has(permissions, EditorNodes.toolAtom(toolKey)),
                facts.permissionLevelId(), policy);
    }

    /**
     * Connection-bound send (the {@code deferredReply} pattern): a closed
     * connection never fails the caller — a summary for a player who just
     * dropped is dropped with it.
     */
    static void send(ServerPlayer player) {
        try {
            PacketDistributor.sendToPlayer(player, forPlayer(player));
        } catch (RuntimeException e) {
            DeltaMod.LOGGER.debug("Dropped Delta permission summary (connection closed)", e);
        }
    }
}
