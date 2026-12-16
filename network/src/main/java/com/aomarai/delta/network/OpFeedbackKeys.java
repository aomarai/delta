package com.aomarai.delta.network;

import com.aomarai.delta.core.ErrorCode;
import java.util.Locale;

/**
 * Single source for the rejection-code translation keys (§22.7, CL-10):
 * the wire carries typed codes only, and keys derive from them at render
 * time — never stored composed. Lives in {@code :network} (#151) because
 * BOTH sides derive: the server's chat path ({@code DeltaMessages}
 * delegates here, same output, one layout) and the client's editor UI
 * ({@code FeedbackFeed} renders rejection toasts directly).
 *
 * <p>Layout: {@code delta.op_rejected.<CODE>} explains the refusal,
 * {@code delta.op_hint.<CODE>} gives the actionable follow-up. {@link
 * ErrorCode#E_MALFORMED} has no hint: a malformed request has no
 * actionable follow-up beyond "the client is broken or hostile", and the
 * server-side audit log (§25.3) carries the detail.
 */
public final class OpFeedbackKeys {

    private OpFeedbackKeys() {}

    /** Translation key for a rejection code's player-facing message. */
    public static String messageKey(ErrorCode code) {
        return "delta.op_rejected." + code.name().toLowerCase(Locale.ROOT);
    }

    /**
     * Translation key for a rejection code's hint, or {@code null} when
     * the code has none (currently only {@link ErrorCode#E_MALFORMED}).
     */
    public static String hintKey(ErrorCode code) {
        return code == ErrorCode.E_MALFORMED
                ? null
                : "delta.op_hint." + code.name().toLowerCase(Locale.ROOT);
    }
}
