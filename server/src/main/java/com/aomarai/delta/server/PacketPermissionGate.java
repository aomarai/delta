package com.aomarai.delta.server;

import com.aomarai.delta.core.ErrorCode;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.NullMarked;

/**
 * Packet → permission gate (M15, #285): every serverbound packet maps
 * to the permission node the sender must hold; the server re-checks on
 * every {@code handle} (hard rule 4). Clientbound packets are never
 * gated. Unknown packets are rejected as malformed.
 */
@NullMarked
public final class PacketPermissionGate {

    /** Packet type id → required permission node. */
    public static final Map<String, String> REQUIRED = Map.ofEntries(
            Map.entry("c2s_request_chunk_data", "editor.chunk_request"),
            Map.entry("c2s_fix_area", "editor.build.dangerous"),
            Map.entry("c2s_tick_blocks", "editor.build.dangerous_tick"),
            Map.entry("c2s_spawn_entity", "editor.entity.spawn"),
            Map.entry("c2s_set_no_physical_trigger", "editor.capability.phantom"),
            Map.entry("c2s_set_time", "editor.session.time"),
            Map.entry("c2s_teleport", "editor.session.teleport"),
            Map.entry("c2s_set_fly_speed", "editor.session.fly_speed"),
            Map.entry("c2s_set_game_mode", "editor.session.game_mode"));

    private PacketPermissionGate() {}

    /**
     * Check a serverbound packet: empty when permitted, otherwise a
     * typed rejection. {@code hasPermission} is the server's own
     * permission lookup (never a client claim).
     */
    public static Optional<OpAdmission.Rejection> check(String packetType,
            java.util.function.Predicate<String> hasPermission) {
        String node = REQUIRED.get(packetType);
        if (node == null) {
            return Optional.of(new OpAdmission.Rejection(ErrorCode.E_MALFORMED));
        }
        if (!hasPermission.test(node)) {
            return Optional.of(new OpAdmission.Rejection(ErrorCode.E_NOT_PERMITTED));
        }
        return Optional.empty();
    }
}
