package com.aomarai.delta.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.aomarai.delta.core.ErrorCode;
import org.junit.jupiter.api.Test;

/**
 * The key-layout contract (§22.7) every render site and the lang file
 * depend on: {@code delta.op_rejected.<CODE>} / {@code delta.op_hint.<CODE>}
 * with the code's enum name lowercased. CL-10 (protocol v3): nothing
 * stores composed keys — render sites derive from the typed code through
 * these two methods, so the layout has exactly one implementation.
 */
class DeltaMessagesTest {

    @Test
    void messageKeysFollowTheLayout() {
        assertEquals("delta.op_rejected.e_not_permitted",
                DeltaMessages.messageKey(ErrorCode.E_NOT_PERMITTED));
        assertEquals("delta.op_rejected.e_too_large",
                DeltaMessages.messageKey(ErrorCode.E_TOO_LARGE));
        assertEquals("delta.op_rejected.e_malformed",
                DeltaMessages.messageKey(ErrorCode.E_MALFORMED));
        assertEquals("delta.op_rejected.e_version",
                DeltaMessages.messageKey(ErrorCode.E_VERSION));
        assertEquals("delta.op_rejected.e_quota",
                DeltaMessages.messageKey(ErrorCode.E_QUOTA));
        assertEquals("delta.op_rejected.e_busy",
                DeltaMessages.messageKey(ErrorCode.E_BUSY));
        assertEquals("delta.op_rejected.e_unloaded",
                DeltaMessages.messageKey(ErrorCode.E_UNLOADED));
        assertEquals("delta.op_rejected.e_protected",
                DeltaMessages.messageKey(ErrorCode.E_PROTECTED));
        assertEquals("delta.op_rejected.e_out_of_world",
                DeltaMessages.messageKey(ErrorCode.E_OUT_OF_WORLD));
        assertEquals("delta.op_rejected.e_missing_blocks",
                DeltaMessages.messageKey(ErrorCode.E_MISSING_BLOCKS));
        assertEquals("delta.op_rejected.e_unsupported_block",
                DeltaMessages.messageKey(ErrorCode.E_UNSUPPORTED_BLOCK));
        assertEquals("delta.op_rejected.e_conflict",
                DeltaMessages.messageKey(ErrorCode.E_CONFLICT));
        assertEquals("delta.op_rejected.e_internal",
                DeltaMessages.messageKey(ErrorCode.E_INTERNAL));
        assertEquals("delta.op_rejected.e_timeout",
                DeltaMessages.messageKey(ErrorCode.E_TIMEOUT));
        assertEquals("delta.op_rejected.e_cancelled",
                DeltaMessages.messageKey(ErrorCode.E_CANCELLED));
    }

    @Test
    void hintKeysFollowTheLayoutWithTheMalformedException() {
        assertNull(DeltaMessages.hintKey(ErrorCode.E_MALFORMED),
                "E_MALFORMED has no actionable hint (§22.7)");
        assertEquals("delta.op_hint.e_not_permitted",
                DeltaMessages.hintKey(ErrorCode.E_NOT_PERMITTED));
        assertEquals("delta.op_hint.e_too_large",
                DeltaMessages.hintKey(ErrorCode.E_TOO_LARGE));
        assertEquals("delta.op_hint.e_version",
                DeltaMessages.hintKey(ErrorCode.E_VERSION));
        assertEquals("delta.op_hint.e_quota",
                DeltaMessages.hintKey(ErrorCode.E_QUOTA));
        assertEquals("delta.op_hint.e_busy",
                DeltaMessages.hintKey(ErrorCode.E_BUSY));
        assertEquals("delta.op_hint.e_unloaded",
                DeltaMessages.hintKey(ErrorCode.E_UNLOADED));
        assertEquals("delta.op_hint.e_protected",
                DeltaMessages.hintKey(ErrorCode.E_PROTECTED));
        assertEquals("delta.op_hint.e_out_of_world",
                DeltaMessages.hintKey(ErrorCode.E_OUT_OF_WORLD));
        assertEquals("delta.op_hint.e_missing_blocks",
                DeltaMessages.hintKey(ErrorCode.E_MISSING_BLOCKS));
        assertEquals("delta.op_hint.e_unsupported_block",
                DeltaMessages.hintKey(ErrorCode.E_UNSUPPORTED_BLOCK));
        assertEquals("delta.op_hint.e_conflict",
                DeltaMessages.hintKey(ErrorCode.E_CONFLICT));
        assertEquals("delta.op_hint.e_internal",
                DeltaMessages.hintKey(ErrorCode.E_INTERNAL));
        assertEquals("delta.op_hint.e_timeout",
                DeltaMessages.hintKey(ErrorCode.E_TIMEOUT));
        assertEquals("delta.op_hint.e_cancelled",
                DeltaMessages.hintKey(ErrorCode.E_CANCELLED));
    }

    @Test
    void numericArgumentsRenderWithLocaleGrouping() {
        // §22.7 / #115: vanilla renders non-Component translatable args
        // with Object.toString() (no grouping) — the seam formats before
        // composition; the lang file's %s style is unchanged. Two distinct
        // locales per the acceptance.
        assertEquals("1,024", DeltaMessages.number(1024L, "en_us"));
        assertEquals("1.024", DeltaMessages.number(1024L, "de_de"));
        assertEquals("1,234,567", DeltaMessages.number(1234567L, "en_us"));
        assertEquals("268,435,456", DeltaMessages.number(1 << 28, "en_us"));
        assertEquals("0", DeltaMessages.number(0L, "en_us"));
    }

    @Test
    void absentLanguageTagsFallBackToRootGrouping() {
        // Console players and dev-harness players have no synced language.
        assertEquals("1,024", DeltaMessages.number(1024L, (String) null));
        assertEquals("1,024", DeltaMessages.number(1024L, ""));
        assertEquals("1.024", DeltaMessages.number(1024L, "de"));
    }
}
