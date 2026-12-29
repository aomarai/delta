package com.aomarai.delta.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.core.ErrorCode;
import org.junit.jupiter.api.Test;

class PacketPermissionGateTest {

    @Test
    void permittedWhenNodeHeld() {
        assertTrue(PacketPermissionGate.check("c2s_tick_blocks", node -> true).isEmpty());
    }

    @Test
    void nonOpRefused() {
        var rejection = PacketPermissionGate.check("c2s_tick_blocks", node -> false).orElseThrow();
        assertEquals(ErrorCode.E_NOT_PERMITTED, rejection.code());
    }

    @Test
    void unknownPacketIsMalformed() {
        var rejection = PacketPermissionGate.check("c2s_nonexistent", node -> true).orElseThrow();
        assertEquals(ErrorCode.E_MALFORMED, rejection.code());
    }
}
