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
     *
     * <p>v5 (#144, §19.3/§19.4): the additive {@code s2c_permission_summary}
     * payload — the permission summary the accepted handshake carries and
     * every permission change re-sends. Additive only: no existing payload
     * changed shape, and client and server ship in lockstep in one jar
     * (§6.1 CL discipline — an older client is refused at the handshake,
     * never mismatched mid-session).
     *
     * <p>v6 (#152 UI4, §31.14/§32.7): the additive large-edit estimate
     * payload pair ({@code c2s_edit_estimate} / {@code s2c_edit_estimate})
     * that feeds the confirm dialog's server-truth stats, and the appended
     * {@code E_CANCELLED} rejection code distinguishing a user-initiated
     * job cancel from a §19.4 permission revocation. Additive only: no
     * existing payload changed shape and no existing enum ordinal moved.
     *
     * <p>v7 (#170 UI4 follow-up, §31.14): {@code s2c_progress} carries the
     * job's observable phase — the {@link JobPhase} ordinal
     * (WAITING_FOR_CHUNKS / APPLYING / FINALIZING; the design's lighting
     * stage is not a Delta job stage, CL-13). Additive only: the payload
     * grew one trailing field and no existing enum ordinal moved —
     * lockstep jar keeps client and server in step (§6.1).
     */
    public static final int PROTOCOL_VERSION = 7;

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
