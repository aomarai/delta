package com.aomarai.delta.client.dev;

import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

/**
 * #169 UI5d: the MC-facing half of the pseudo-locale lane — a
 * {@link Language} that resolves every shipped key through
 * {@link PseudoLocale}'s transformation (diacritics + «» markers +
 * ~40% expansion, %s placeholders preserved verbatim).
 *
 * <p>Injection point matters: the harness injects at the OPEN_SCREEN
 * seed (warm tick 20) — after every resource reload has run, so
 * nothing re-injects the real language before the shot, and before
 * the seed so even seed-time resolution sees transformed strings.
 * Dev-only: never injected outside the capture lane.
 */
final class PseudoLanguage extends Language {

    private final Map<String, String> data;

    private PseudoLanguage(Map<String, String> data) {
        this.data = data;
    }

    /**
     * Builds the pseudo-locale from the shipped en_us.json (classpath
     * resource), parsed by the vanilla loader.
     */
    static PseudoLanguage fromShippedLang() {
        Map<String, String> shipped = new LinkedHashMap<>();
        try (InputStream in = PseudoLanguage.class
                .getResourceAsStream("/assets/delta/lang/en_us.json")) {
            if (in == null) {
                throw new IllegalStateException("en_us.json not on the classpath");
            }
            Language.loadFromJson(in, shipped::put);
        } catch (IOException e) {
            throw new IllegalStateException("en_us.json unreadable", e);
        }
        return new PseudoLanguage(PseudoLocale.transformAll(shipped));
    }

    /** The transformed key count (the proof line's keys= token). */
    int keyCount() {
        return data.size();
    }

    @Override
    public String getOrDefault(String key, String fallback) {
        String value = data.get(key);
        return value == null ? fallback : value;
    }

    @Override
    public boolean has(String key) {
        return data.containsKey(key);
    }

    @Override
    public boolean isDefaultRightToLeft() {
        return false;
    }

    @Override
    public Map<String, String> getLanguageData() {
        return data;
    }

    @Override
    public FormattedCharSequence getVisualOrder(FormattedText text) {
        String s = text.getString();
        return FormattedCharSequence.forward(getOrDefault(s, s), Style.EMPTY);
    }
}
