package com.aomarai.delta.server;

import com.aomarai.delta.core.ErrorCode;
import com.aomarai.delta.network.OpFeedbackKeys;
import java.text.NumberFormat;
import java.util.Locale;
import net.minecraft.server.level.ServerPlayer;

/**
 * Player-facing message translation keys (§22.7): rejection payloads carry
 * KEYS, never concatenated text — the client translates with its own
 * locale. Key layout: {@code delta.op_rejected.<CODE>} for the explanation
 * and {@code delta.op_hint.<CODE>} for the actionable follow-up.
 *
 * <p>{@link ErrorCode#E_MALFORMED} has no hint: a malformed request has no
 * actionable follow-up beyond "the client is broken or hostile", and the
 * server-side audit log (§25.3) carries the detail.
 *
 * <p>Numeric arguments compose through {@link #number(long, String)} /
 * {@link #number(ServerPlayer, long)} (§22.7 locale formatting, #115):
 * vanilla's chat argument path has no NumberFormat, so numbers are
 * formatted here at composition time, never as raw longs.
 */
public final class DeltaMessages {

    private DeltaMessages() {}

    /**
     * Visible plan-time warning key (#126, §33.8/§22.7): unsafe blocks
     * placed raw under {@code blocks.unsafe_policy=raw}. The argument is
     * a capped id list — data, not player text — so no locale number
     * formatting is involved. Single source: the pipeline composes the
     * warning, both channels render through this key.
     */
    public static final String UNSAFE_WARNING_KEY = "delta.op_warning.unsafe_blocks";

    /**
     * Visible orientation warning key (#135, §21.6/§22.7): a pasted
     * clipboard whose rotation or mirror hit block types that declare no
     * orientation implementation. The argument is a capped id list —
     * data, not player text — so no locale number formatting is involved.
     * Single source: the command composes the warning, the client renders
     * it through this key.
     */
    public static final String ORIENTATION_WARNING_KEY = "delta.op_warning.orientation_unsupported";

    /**
     * Translation key for a rejection code's player-facing message —
     * delegates to {@link OpFeedbackKeys} (#151): the client UI derives
     * the same keys from the shared single source (§22.7 CL-10, no
     * drift; identical output).
     */
    public static String messageKey(ErrorCode code) {
        return OpFeedbackKeys.messageKey(code);
    }

    /**
     * Translation key for a rejection code's hint, or {@code null} when
     * the code has none (currently only {@link ErrorCode#E_MALFORMED}) —
     * delegates to {@link OpFeedbackKeys} (#151).
     */
    public static String hintKey(ErrorCode code) {
        return OpFeedbackKeys.hintKey(code);
    }

    /**
     * Locale-formats a numeric argument for player-facing text (§22.7:
     * "number and unit formatting follows the player's locale"). Vanilla
     * renders non-Component translatable arguments with plain
     * {@code Object.toString()} ({@code TranslatableContents#getArgument})
     * — no NumberFormat in the chat argument path — so a raw long would
     * show ungrouped digits in every locale. Same pattern as the client
     * HUD readout (#108, {@code PreviewOverlay#formatCount}): grouping per
     * the player's language tag; the lang file's {@code %s} style is
     * unchanged because the argument arrives pre-formatted. Pure over the
     * tag so the seam is headless-testable (#115 acceptance).
     */
    public static String number(long value, String languageTag) {
        return NumberFormat.getInstance(localeOf(languageTag)).format(value);
    }

    /**
     * {@link #number(long, String)} with the player's synced client
     * language ({@code ClientInformation} → {@code getLanguage}); a null
     * player (console) or one without a language (dev harness) falls back
     * to {@link Locale#ROOT} grouping.
     */
    public static String number(ServerPlayer player, long value) {
        return number(value, player != null ? player.getLanguage() : null);
    }

    /** The locale for a vanilla language tag ({@code "en_us"}), or ROOT when absent. */
    private static Locale localeOf(String languageTag) {
        return languageTag == null || languageTag.isEmpty()
                ? Locale.ROOT
                : Locale.forLanguageTag(languageTag.replace('_', '-'));
    }
}
