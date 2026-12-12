package com.aomarai.delta.network;

import com.aomarai.delta.core.LimitDefaults;

/**
 * Wire-protocol constants (§6.1, §20.4): the protocol version every payload
 * carries and the message-size caps both directions enforce. The caps are
 * part of the schema snapshot — changing one is a protocol change and
 * requires a {@link #PROTOCOL_VERSION} bump.
 */
public final class DeltaProtocol {

    /**
     * Current wire protocol version. Bump whenever the schema changes:
     * every message carries it, and the schema snapshot test fails if a
     * schema changes without a version bump (AGENTS.md).
     */
    public static final int PROTOCOL_VERSION = 2;

    /** String form of {@link #PROTOCOL_VERSION} for registrar metadata. */
    public static final String PROTOCOL_VERSION_STRING = Integer.toString(PROTOCOL_VERSION);

    /**
     * Hard cap on a single client-to-server message. Enforced before any
     * allocation (§hard rule 4); full message-size accounting lands with
     * the backpressure work (#47). C2S caps stay far below S2C caps (§6.1).
     * Fixed at core's §26.1 parameter default ({@code
     * LimitDefaults.MAX_PARAMETER_BYTES}, #87) — the value is unchanged,
     * so this is not a protocol change.
     */
    public static final int MAX_C2S_PAYLOAD_BYTES = LimitDefaults.MAX_PARAMETER_BYTES;

    /**
     * Hard cap on a single server-to-client message. S2C may carry progress
     * and completion streams, so it is larger than the C2S cap; the exact
     * per-payload limits are enforced with the backpressure work (#47).
     */
    public static final int MAX_S2C_PAYLOAD_BYTES = 1_048_576;

    private DeltaProtocol() {}
}
