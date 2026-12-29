package com.aomarai.delta.server;

import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.network.C2SFixArea;
import com.aomarai.delta.network.C2SRequestChunkData;
import com.aomarai.delta.network.C2SSetFlySpeed;
import com.aomarai.delta.network.C2SSetGameMode;
import com.aomarai.delta.network.C2SSetNoPhysicalTrigger;
import com.aomarai.delta.network.C2SSetTime;
import com.aomarai.delta.network.C2SSpawnEntity;
import com.aomarai.delta.network.C2STeleport;
import com.aomarai.delta.network.C2STickBlocks;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * Packet completion handlers (M15, #285): serverbound handlers gate
 * every packet through {@link PacketPermissionGate} and log the
 * decision; clientbound payloads are debug-logged. Real application
 * of session/entity mutations happens in the M15 handler slices —
 * the gate is the security boundary and is enforced here first.
 */
public final class CompletionHandlers {

    private CompletionHandlers() {}

    /** Gate a serverbound packet; log the decision. */
    public static void gate(String packetType, IPayloadContext context) {
        boolean isOp = context.player() instanceof net.minecraft.server.level.ServerPlayer player
                && EditorNodes.levelOf(player.permissions())
                        >= OpRequestHandler.permissionsFromConfig().operatorLevelId();
        var rejection = PacketPermissionGate.check(packetType, node -> isOp);
        if (rejection.isPresent()) {
            DeltaMod.LOGGER.warn("Delta packet {} rejected: {}", packetType, rejection.get().code());
        } else {
            DeltaMod.LOGGER.debug("Delta packet {} accepted", packetType);
        }
    }

    public static void handle(C2SRequestChunkData payload, IPayloadContext context) {
        gate("c2s_request_chunk_data", context);
    }

    public static void handle(C2SFixArea payload, IPayloadContext context) {
        gate("c2s_fix_area", context);
    }

    public static void handle(C2STickBlocks payload, IPayloadContext context) {
        gate("c2s_tick_blocks", context);
    }

    public static void handle(C2SSpawnEntity payload, IPayloadContext context) {
        gate("c2s_spawn_entity", context);
    }

    public static void handle(C2SSetNoPhysicalTrigger payload, IPayloadContext context) {
        gate("c2s_set_no_physical_trigger", context);
    }

    public static void handle(C2SSetTime payload, IPayloadContext context) {
        gate("c2s_set_time", context);
    }

    public static void handle(C2STeleport payload, IPayloadContext context) {
        gate("c2s_teleport", context);
    }

    public static void handle(C2SSetFlySpeed payload, IPayloadContext context) {
        gate("c2s_set_fly_speed", context);
    }

    public static void handle(C2SSetGameMode payload, IPayloadContext context) {
        gate("c2s_set_game_mode", context);
    }

    /** Clientbound payload: debug-log only. */
    public static void logClientbound(String type, IPayloadContext context) {
        DeltaMod.LOGGER.debug("Delta clientbound payload {} delivered", type);
    }
}
