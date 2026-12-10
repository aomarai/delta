package com.aomarai.delta.server;

import com.aomarai.delta.core.ErrorCode;
import java.util.Locale;

/**
 * Player-facing message translation keys (§22.7): rejection payloads carry
 * KEYS, never concatenated text — the client translates with its own
 * locale. Key layout: {@code delta.op_rejected.<CODE>} for the explanation
 * and {@code delta.op_hint.<CODE>} for the actionable follow-up.
 *
 * <p>{@link ErrorCode#E_MALFORMED} has no hint: a malformed request has no
 * actionable follow-up beyond "the client is broken or hostile", and the
 * server-side audit log (§25.3) carries the detail.
 */
public final class DeltaMessages {

    private DeltaMessages() {}

    /** Translation key for a rejection code's player-facing message. */
    public static String messageKey(ErrorCode code) {
        return "delta.op_rejected." + code.name().toLowerCase(Locale.ROOT);
    }

    /**
     * Translation key for a rejection code's hint, or {@code null} when the
     * code has none (currently only {@link ErrorCode#E_MALFORMED}).
     */
    public static String hintKey(ErrorCode code) {
        return code == ErrorCode.E_MALFORMED
                ? null
                : "delta.op_hint." + code.name().toLowerCase(Locale.ROOT);
    }
}
