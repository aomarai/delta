package com.aomarai.delta.client.dev;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * #169 UI5d: the pure pseudo-locale transformer's contract (§32.14
 * "Layouts tolerate roughly 40 percent text expansion; use flexible
 * widths and wrapping, tested with a pseudo-locale of long strings in
 * CI"). No Minecraft bootstrap.
 */
class PseudoLocaleTest {

    @Test
    void placeholdersSurviveVerbatim() {
        String[] values = {
            "Fill accepted: %s blocks.",
            "Delta limits: %s blocks per selection, %s parameter bytes, %s concurrent jobs.",
            "Copied %s block(s) to the clipboard (origin %s, %s, %s).",
            "Job %s",
            "no placeholders here",
        };
        for (String v : values) {
            int before = PseudoLocale.countPlaceholders(v);
            String t = PseudoLocale.transform(v);
            assertEquals(before, PseudoLocale.countPlaceholders(t), v);
        }
    }

    @Test
    void markersWrapNonEmptyValuesAndEmptyPassesThrough() {
        String t = PseudoLocale.transform("Help");
        assertTrue(t.startsWith(PseudoLocale.LEFT_MARKER), t);
        assertTrue(t.endsWith(PseudoLocale.RIGHT_MARKER), t);
        assertNull(PseudoLocale.transform(null));
        assertEquals("", PseudoLocale.transform(""));
    }

    @Test
    void expansionReachesFortyPercent() {
        String[] values = {
            "Play",
            "Search",
            "Arrows select · Enter runs · Escape closes",
            "The clipboard is empty — copy a region first.",
            "Fill progress: %s of %s blocks.",
        };
        for (String v : values) {
            int target = (int) Math.ceil(v.length() * PseudoLocale.EXPANSION);
            assertTrue(PseudoLocale.transform(v).length() >= target,
                    v + " -> " + PseudoLocale.transform(v));
        }
    }

    @Test
    void diacriticsReplaceMappedLettersAndUnmappedPassThrough() {
        assertTrue(PseudoLocale.transform("a").contains("à"));
        assertTrue(PseudoLocale.transform("Y").contains("Ý"));
        assertTrue(PseudoLocale.transform("b").contains("b"));
        assertTrue(PseudoLocale.transform("z").contains("z"));
        assertNotEquals("Help", PseudoLocale.transform("Help"));
    }

    @Test
    void fillerIsVisibleAndDeterministic() {
        String v = "The clipboard is empty — copy a region first.";
        String t1 = PseudoLocale.transform(v);
        assertEquals(t1, PseudoLocale.transform(v));
        boolean fillerSeen = false;
        for (char c : t1.toCharArray()) {
            assertTrue(c >= 0x20 && c != '\u00A0' && c != '\u00AD', "invisible char in " + t1);
            if (PseudoLocale.FILLER.indexOf(c) >= 0) {
                fillerSeen = true;
            }
        }
        assertTrue(fillerSeen, t1);
    }

    @Test
    void symbolOnlyValueSurvives() {
        String t = PseudoLocale.transform("—");
        assertTrue(t.startsWith(PseudoLocale.LEFT_MARKER), t);
        assertTrue(t.endsWith(PseudoLocale.RIGHT_MARKER), t);
        assertTrue(t.contains("—"), t);
    }

    @Test
    void trailingPlaceholderKeepsMarkersOutside() {
        String t = PseudoLocale.transform("Job %s");
        assertTrue(t.contains("%s"), t);
        assertTrue(t.endsWith(PseudoLocale.RIGHT_MARKER), t);
        assertEquals(1, PseudoLocale.countPlaceholders(t));
    }

    @Test
    void transformAllKeepsKeysOrderAndDoesNotMutateInput() {
        Map<String, String> in = new LinkedHashMap<>();
        in.put("delta.a", "Alpha");
        in.put("delta.b", "Beta: %s");
        in.put("delta.c", "");
        Map<String, String> out = PseudoLocale.transformAll(in);
        assertEquals(List.of("delta.a", "delta.b", "delta.c"), new ArrayList<>(out.keySet()));
        assertNotEquals("Alpha", out.get("delta.a"));
        assertTrue(out.get("delta.b").contains("%s"));
        assertEquals("", out.get("delta.c"));
        assertEquals("Alpha", in.get("delta.a"));
    }

    @Test
    void shippedKeyShapesTransformCleanly() {
        // Representative real en_us.json shapes (§32.14 audit):
        // dimension symbols, the middot separator, degrees, quoted args.
        String[] values = {
            "Selection: %s × %s × %s",
            "Est. %s left",
            "0°",
            "Arrows select · Enter runs · Escape closes",
            "Saved blueprint '%s' (%s bytes) to the server.",
        };
        for (String v : values) {
            String t = PseudoLocale.transform(v);
            assertEquals(PseudoLocale.countPlaceholders(v), PseudoLocale.countPlaceholders(t), v);
            assertTrue(t.startsWith(PseudoLocale.LEFT_MARKER), v);
            assertTrue(t.endsWith(PseudoLocale.RIGHT_MARKER), v);
            assertTrue(t.length() >= Math.ceil(v.length() * PseudoLocale.EXPANSION), v);
        }
    }
}
