package com.aomarai.delta.client.ui.dock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * §32.15 dock serialization contract: versioned JSON, round trip, and
 * the validated fallback — a corrupt or foreign layout file degrades to
 * the default arrangement with a reason, never an exception, never a
 * bricked editor.
 */
class DockLayoutCodecTest {

    @Test
    void defaultLayoutRoundTrips() {
        DockNode defaultRoot = DockLayoutCodec.defaultLayout();
        DockLayoutCodec.DockLayout layout =
                DockLayoutCodec.parse(DockLayoutCodec.serialize(defaultRoot));
        assertFalse(layout.fellBackToDefault());
        assertEquals(defaultRoot, layout.root());
    }

    @Test
    void roundTripsASyntheticTree() {
        DockNode tree = new DockNode.Split(DockNode.Split.Orientation.VERTICAL, 0.25,
                new DockNode.TabGroup(List.of("a", "b", "c"), 2),
                new DockNode.Panel("z"));
        DockLayoutCodec.DockLayout layout =
                DockLayoutCodec.parse(DockLayoutCodec.serialize(tree));
        assertFalse(layout.fellBackToDefault(), layout.reason());
        assertEquals(tree, layout.root());
    }

    @Test
    void corruptJsonFallsBack() {
        DockLayoutCodec.DockLayout layout = DockLayoutCodec.parse("{oops");
        assertTrue(layout.fellBackToDefault());
        assertEquals(DockLayoutCodec.defaultLayout(), layout.root());
        assertTrue(layout.reason().contains("not valid JSON"), layout.reason());
    }

    @Test
    void unknownVersionFallsBack() {
        // Serialize with the real codec, then forge the version field —
        // the migration dispatch point (§32.15 versioned layout).
        String forged = DockLayoutCodec.serialize(new DockNode.Panel("x"))
                .replace("\"version\":1", "\"version\":99");
        DockLayoutCodec.DockLayout layout = DockLayoutCodec.parse(forged);
        assertTrue(layout.fellBackToDefault());
        assertTrue(layout.reason().contains("unsupported version 99"),
                layout.reason());
    }

    @Test
    void missingVersionFallsBack() {
        String json = DockLayoutCodec.serialize(new DockNode.Panel("x"))
                .replace("\"version\":1,", "");
        assertTrue(DockLayoutCodec.parse(json).fellBackToDefault());
    }

    @Test
    void ratioOutOfBoundsFallsBack() {
        String forged = "{\"version\":1,\"root\":{\"type\":\"split\","
                + "\"orientation\":\"horizontal\",\"ratio\":1.5,"
                + "\"first\":{\"type\":\"panel\",\"id\":\"a\"},"
                + "\"second\":{\"type\":\"panel\",\"id\":\"b\"}}}";
        DockLayoutCodec.DockLayout layout = DockLayoutCodec.parse(forged);
        assertTrue(layout.fellBackToDefault());
        assertTrue(layout.reason().contains("ratio"), layout.reason());
    }

    @Test
    void badActiveIndexFallsBack() {
        String forged = "{\"version\":1,\"root\":{\"type\":\"tabs\","
                + "\"panels\":[\"a\",\"b\"],\"active\":5}}";
        DockLayoutCodec.DockLayout layout = DockLayoutCodec.parse(forged);
        assertTrue(layout.fellBackToDefault());
        assertTrue(layout.reason().contains("activeIndex"), layout.reason());
    }

    @Test
    void emptyTabGroupFallsBack() {
        String forged = "{\"version\":1,\"root\":{\"type\":\"tabs\","
                + "\"panels\":[],\"active\":0}}";
        assertTrue(DockLayoutCodec.parse(forged).fellBackToDefault());
    }

    @Test
    void unknownNodeTypeFallsBack() {
        String forged = "{\"version\":1,\"root\":{\"type\":\"waffle\"}}";
        assertTrue(DockLayoutCodec.parse(forged).fellBackToDefault());
    }

    @Test
    void pathologicalNestingFallsBack() {
        DockNode deep = new DockNode.Panel("bottom");
        for (int i = 0; i < 40; i++) {
            deep = new DockNode.Split(DockNode.Split.Orientation.HORIZONTAL, 0.5,
                    deep, new DockNode.Panel("leaf" + i));
        }
        DockLayoutCodec.DockLayout layout =
                DockLayoutCodec.parse(DockLayoutCodec.serialize(deep));
        assertTrue(layout.fellBackToDefault());
        assertTrue(layout.reason().contains("deeper"), layout.reason());
    }

}
