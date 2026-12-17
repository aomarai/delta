package com.aomarai.delta.client.dev;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * #169 UI5d: the pure pseudo-locale string transformer for §32.14's
 * expansion-tolerance criterion ("Layouts tolerate roughly 40 percent
 * text expansion; use flexible widths and wrapping, tested with a
 * pseudo-locale of long strings in CI").
 *
 * <p>The transformation is deterministic (no randomness — the capture
 * lane must stay reproducible):
 * <ul>
 *   <li>Diacritic substitution: a fixed set of ASCII letters maps to
 *       Latin-1 accented equivalents — the vanilla font covers
 *       Latin-1, so the capture lane renders real glyphs instead of
 *       missingno boxes. Uppercase Y maps to Ý (U+00DD), NOT Ÿ
 *       (U+0178, Latin Extended-A — a font-coverage risk).</li>
 *   <li>Safe markers: transformed values are wrapped in « … » so the
 *       transformation is visible in pixels and assertable in tests.</li>
 *   <li>Expansion: visible filler pads the value until its length
 *       reaches at least 1.4× the original.</li>
 *   <li>Placeholder preservation: literal {@code %s} tokens are split
 *       out and passed through verbatim — MC formats arguments into
 *       the resolved string, so a mangled placeholder breaks the
 *       string.</li>
 * </ul>
 *
 * <p>Pure: no MC imports, unit-tested without bootstrap
 * ({@code PseudoLocaleTest}). The MC-facing injection half is
 * {@link PseudoLanguage}; the capture lane lives in
 * {@link ClientSnapshotHarness} ({@code DELTA_DEV_UI_PSEUDO_LOCALE=1}
 * → {@code snapshot-ui-pseudo.png} + {@code PSEUDO LOCALE OK}).
 */
public final class PseudoLocale {

    /** Safe left/right markers — visible in captures, assertable in tests. */
    public static final String LEFT_MARKER = "«";
    public static final String RIGHT_MARKER = "»";

    /** The only placeholder token the shipped lang files use (§32.14 audit). */
    private static final String PLACEHOLDER = "%s";

    /** The expansion target factor — §32.14's "roughly 40 percent". */
    static final double EXPANSION = 1.4;

    /**
     * Filler cycle: visible Latin-1 punctuation, excluding the marker
     * characters themselves and the invisible 00A0 (NBSP) / 00AD (SHY).
     */
    static final String FILLER = "¡¢£¤¥¦§¨©ª¬®¯°±²³´µ¶·¸¹º¼½¾¿";

    /** Lowercase a–z → Latin-1 equivalents (index = c − 'a'); unmapped = identity. */
    private static final char[] LOWER = new char[26];

    /** Uppercase A–Z → Latin-1 equivalents (index = c − 'A'); unmapped = identity. */
    private static final char[] UPPER = new char[26];

    static {
        for (int i = 0; i < 26; i++) {
            LOWER[i] = (char) ('a' + i);
            UPPER[i] = (char) ('A' + i);
        }
        LOWER['a' - 'a'] = 'à';
        LOWER['c' - 'a'] = 'ç';
        LOWER['e' - 'a'] = 'è';
        LOWER['i' - 'a'] = 'ì';
        LOWER['n' - 'a'] = 'ñ';
        LOWER['o' - 'a'] = 'ò';
        LOWER['u' - 'a'] = 'ù';
        LOWER['y' - 'a'] = 'ÿ';
        UPPER['A' - 'A'] = 'À';
        UPPER['C' - 'A'] = 'Ç';
        UPPER['E' - 'A'] = 'È';
        UPPER['I' - 'A'] = 'Ì';
        UPPER['N' - 'A'] = 'Ñ';
        UPPER['O' - 'A'] = 'Ò';
        UPPER['U' - 'A'] = 'Ù';
        UPPER['Y' - 'A'] = 'Ý';
    }

    /**
     * Transforms one shipped value: diacritics + «» markers + filler
     * padding to at least {@code EXPANSION}× the original length, with
     * every {@code %s} placeholder preserved verbatim. Null/empty
     * passes through unchanged.
     */
    public static String transform(String value) {
        if (value == null || value.isEmpty()) {
            return value;
        }
        StringBuilder body = new StringBuilder(value.length());
        int i = 0;
        while (i < value.length()) {
            int ph = value.indexOf(PLACEHOLDER, i);
            if (ph < 0) {
                body.append(mapSegment(value.substring(i)));
                break;
            }
            body.append(mapSegment(value.substring(i, ph)));
            body.append(PLACEHOLDER);
            i = ph + PLACEHOLDER.length();
        }
        int target = (int) Math.ceil(value.length() * EXPANSION);
        StringBuilder out = new StringBuilder(target + 2);
        out.append(LEFT_MARKER).append(body);
        int pad = target - out.length() - RIGHT_MARKER.length();
        for (int p = 0; p < pad; p++) {
            out.append(FILLER.charAt(p % FILLER.length()));
        }
        out.append(RIGHT_MARKER);
        return out.toString();
    }

    /**
     * Transforms every value in {@code data}, preserving keys and
     * iteration order; the input map is not mutated.
     */
    public static Map<String, String> transformAll(Map<String, String> data) {
        Map<String, String> out = new LinkedHashMap<>(data.size());
        for (Map.Entry<String, String> e : data.entrySet()) {
            out.put(e.getKey(), transform(e.getValue()));
        }
        return out;
    }

    /** Counts the literal {@code %s} placeholders in {@code value}. */
    public static int countPlaceholders(String value) {
        if (value == null) {
            return 0;
        }
        int n = 0;
        int i = 0;
        while ((i = value.indexOf(PLACEHOLDER, i)) >= 0) {
            n++;
            i += PLACEHOLDER.length();
        }
        return n;
    }

    /** Maps one placeholder-free segment: accented letters, everything else verbatim. */
    private static String mapSegment(String segment) {
        StringBuilder sb = new StringBuilder(segment.length());
        for (int i = 0; i < segment.length(); i++) {
            char ch = segment.charAt(i);
            if (ch >= 'a' && ch <= 'z') {
                sb.append(LOWER[ch - 'a']);
            } else if (ch >= 'A' && ch <= 'Z') {
                sb.append(UPPER[ch - 'A']);
            } else {
                sb.append(ch);
            }
        }
        return sb.toString();
    }

    private PseudoLocale() {}
}
