package com.aomarai.delta.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Unit tests for the join-handshake decision table (§6.1): pure logic, no
 * game runtime needed.
 */
class HandshakePolicyTest {

    @Test
    void acceptsMatchingVersionWhenEditorEnabled() {
        S2CHelloReply reply = HandshakePolicy.decide(DeltaProtocol.PROTOCOL_VERSION, true);
        assertTrue(reply.accepted());
        assertTrue(reply.rejectReason().isEmpty());
        assertEquals(DeltaProtocol.PROTOCOL_VERSION, reply.protocolVersion());
    }

    @Test
    void rejectsVersionMismatch() {
        S2CHelloReply reply = HandshakePolicy.decide(DeltaProtocol.PROTOCOL_VERSION + 1, true);
        assertFalse(reply.accepted());
        assertEquals(RejectReason.VERSION_MISMATCH, reply.rejectReason().orElseThrow());
    }

    @Test
    void rejectsWhenEditorDisabled() {
        S2CHelloReply reply = HandshakePolicy.decide(DeltaProtocol.PROTOCOL_VERSION, false);
        assertFalse(reply.accepted());
        assertEquals(RejectReason.SERVER_DISABLED, reply.rejectReason().orElseThrow());
    }

    @Test
    void versionMismatchTakesPrecedenceOverDisabled() {
        S2CHelloReply reply = HandshakePolicy.decide(-1, false);
        assertFalse(reply.accepted());
        assertEquals(RejectReason.VERSION_MISMATCH, reply.rejectReason().orElseThrow());
    }
}
