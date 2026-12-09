package com.aomarai.delta.network;

/**
 * Why the server rejected a join handshake (§6.1). Wire order is the
 * declaration order, pinned by the schema snapshot: extend with new codes
 * rather than redefining existing ones, and bump
 * {@link DeltaProtocol#PROTOCOL_VERSION} when the set changes (AGENTS.md).
 */
public enum RejectReason {

    /** Client and server protocol versions differ. */
    VERSION_MISMATCH,

    /** Player lacks permission for the editor. */
    NOT_PERMITTED,

    /** The server has the editor disabled. */
    SERVER_DISABLED,

    /** Client sent too many handshakes or requests too fast. */
    RATE_LIMITED,

    /** The handshake packet was malformed or hostile. */
    MALFORMED
}
