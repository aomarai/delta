package com.aomarai.delta.network;

import java.util.Optional;

/**
 * Join-handshake decision logic (§6.1), extracted from the handler so it
 * is pure and unit-testable without a game runtime.
 */
public final class HandshakePolicy {

    private HandshakePolicy() {}

    /**
     * Decides whether to accept a client hello.
     *
     * @param clientProtocolVersion protocol version reported by the client
     * @param serverEditorEnabled   whether the server currently allows
     *        editor operations
     * @return the reply payload; {@code rejectReason} is present exactly
     *         when the reply is not accepted
     */
    public static S2CHelloReply decide(int clientProtocolVersion, boolean serverEditorEnabled) {
        if (clientProtocolVersion != DeltaProtocol.PROTOCOL_VERSION) {
            return new S2CHelloReply(DeltaProtocol.PROTOCOL_VERSION, false,
                    Optional.of(RejectReason.VERSION_MISMATCH));
        }
        if (!serverEditorEnabled) {
            return new S2CHelloReply(DeltaProtocol.PROTOCOL_VERSION, false,
                    Optional.of(RejectReason.SERVER_DISABLED));
        }
        return new S2CHelloReply(DeltaProtocol.PROTOCOL_VERSION, true, Optional.empty());
    }
}
