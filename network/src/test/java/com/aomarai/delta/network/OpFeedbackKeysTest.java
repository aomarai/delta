package com.aomarai.delta.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.aomarai.delta.core.ErrorCode;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/**
 * The single-source rejection-key layout (§22.7, CL-10): pinned over
 * EVERY code so a new enum constant can never drift from the lang file
 * silently — the client UI derives the same keys (#151).
 */
class OpFeedbackKeysTest {

    @Test
    void everyCodeDerivesThePinnedLayout() {
        for (ErrorCode code : ErrorCode.values()) {
            String lower = code.name().toLowerCase(Locale.ROOT);
            assertEquals("delta.op_rejected." + lower, OpFeedbackKeys.messageKey(code));
            if (code == ErrorCode.E_MALFORMED) {
                // The no-hint contract (§22.7): a malformed request has no
                // actionable follow-up; the audit log carries the detail.
                assertNull(OpFeedbackKeys.hintKey(code));
            } else {
                assertEquals("delta.op_hint." + lower, OpFeedbackKeys.hintKey(code));
            }
        }
    }
}
