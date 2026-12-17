package com.aomarai.delta.client.ui.widgets;

import java.util.function.ToIntFunction;

/**
 * Fit-to-width text truncation (#170 UI4 follow-up): the pure width
 * predicate behind the truncating draw sites — today the command
 * palette's purpose footer (#168 measured it painting past the palette's
 * right edge at 2× text metrics). Drop code points from the end until
 * the ellipsized prefix measures within the budget, or the budget
 * cannot hold the ellipsis at all.
 *
 * <p>The width function is INJECTED (the shell passes its scale-aware
 * {@code textWidth}): this class stays MC-free and unit-testable, per
 * the client-pure convention (§21.9). L74: the happy path (text fits)
 * costs one width call and zero allocation; only overflowing text
 * allocates the candidate substrings — a scale-extreme event, not a
 * per-frame render cost.
 */
public final class TextFit {

    /** The standard truncation marker. */
    public static final String ELLIPSIS = "…";

    private TextFit() {
    }

    /**
     * @param text the candidate; null yields "" and empty passes through
     * @param widthFn the scale-aware width of a candidate string (px)
     * @param maxWidth the budget; a budget below the ellipsis truncates everything
     * @param ellipsis appended to the kept prefix when truncation happens
     * @return {@code text} when it fits, else the longest code-point-boundary
     *         prefix {@code p} with {@code width(p + ellipsis) <= maxWidth},
     *         plus the ellipsis — or "" when even the ellipsis overflows
     */
    public static String fit(String text, ToIntFunction<String> widthFn,
            int maxWidth, String ellipsis) {
        if (text == null) {
            return "";
        }
        if (text.isEmpty() || widthFn.applyAsInt(text) <= maxWidth) {
            return text;
        }
        if (widthFn.applyAsInt(ellipsis) > maxWidth) {
            return ""; // the budget cannot hold even the marker
        }
        // Drop whole code points from the end — never a surrogate half.
        int end = text.length();
        while (end > 0
                && widthFn.applyAsInt(text.substring(0, end) + ellipsis) > maxWidth) {
            end = text.offsetByCodePoints(end, -1);
        }
        return text.substring(0, end) + ellipsis;
    }
}
