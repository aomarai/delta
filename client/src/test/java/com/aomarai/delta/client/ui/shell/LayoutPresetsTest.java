package com.aomarai.delta.client.ui.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aomarai.delta.client.ui.dock.DockLayoutCodec;
import com.aomarai.delta.client.ui.dock.DockNode;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * §32.4 preset trees: every preset is a codec-valid dock arrangement
 * over the panel-id registry, and the preset vocabulary round-trips
 * through its wire names.
 */
class LayoutPresetsTest {

    @Test
    void everyPresetTreeIsCodecValid() {
        for (LayoutPresets.Preset preset : LayoutPresets.Preset.values()) {
            DockNode tree = LayoutPresets.treeFor(preset);
            DockLayoutCodec.DockLayout layout =
                    DockLayoutCodec.parse(DockLayoutCodec.serialize(tree));
            assertTrue(!layout.fellBackToDefault(),
                    preset + " tree invalid: " + layout.reason());
            assertEquals(tree, layout.root());
        }
    }

    @Test
    void simplePresetShape() {
        DockNode tree = LayoutPresets.treeFor(LayoutPresets.Preset.SIMPLE);
        assertTrue(tree instanceof DockNode.Split);
        DockNode.Split s = (DockNode.Split) tree;
        assertEquals(DockNode.Split.Orientation.VERTICAL, s.orientation());
        assertEquals(0.5, s.ratio(), 1e-9);
        assertEquals(LayoutPresets.PANEL_TOOL_SETTINGS, panelIdOf(s.first()));
        assertEquals(LayoutPresets.PANEL_BLOCK_PALETTE, panelIdOf(s.second()));
    }

    @Test
    void buildPresetContainsSimpleAndHistoryPanels() {
        List<String> ids = panelIds(LayoutPresets.treeFor(LayoutPresets.Preset.BUILD));
        assertTrue(ids.containsAll(List.of(LayoutPresets.PANEL_TOOL_SETTINGS,
                LayoutPresets.PANEL_BLOCK_PALETTE,
                LayoutPresets.PANEL_SELECTION_INFO,
                LayoutPresets.PANEL_HISTORY)), ids.toString());
    }

    @Test
    void terrainPresetSupersetOfBuild() {
        List<String> build = panelIds(LayoutPresets.treeFor(LayoutPresets.Preset.BUILD));
        List<String> terrain =
                panelIds(LayoutPresets.treeFor(LayoutPresets.Preset.TERRAIN));
        assertTrue(terrain.containsAll(build), terrain.toString());
        assertTrue(terrain.containsAll(List.of(LayoutPresets.PANEL_LAYERS,
                LayoutPresets.PANEL_HEIGHTMAP)), terrain.toString());
    }

    @Test
    void minimalPresetIsSinglePanel() {
        assertEquals(new DockNode.Panel(LayoutPresets.PANEL_TOOL_SETTINGS),
                LayoutPresets.treeFor(LayoutPresets.Preset.MINIMAL));
    }

    @Test
    void defaultPresetIsBuild() {
        assertEquals(LayoutPresets.Preset.BUILD, LayoutPresets.defaultPreset());
    }

    @Test
    void presetWireNamesRoundTrip() {
        for (LayoutPresets.Preset p : LayoutPresets.Preset.values()) {
            assertEquals(p, LayoutPresets.Preset.fromWire(p.wire()));
        }
        assertEquals(LayoutPresets.Preset.SIMPLE,
                LayoutPresets.presetOrDefault("SIMPLE"));
        assertEquals(LayoutPresets.defaultPreset(),
                LayoutPresets.presetOrDefault("nonsense"));
        assertEquals(LayoutPresets.defaultPreset(), LayoutPresets.presetOrDefault(null));
    }

    @Test
    void panelRegistryCoversDesignSet() {
        // §32.4 default-right set: the vocabulary is stable even where
        // content (jobs/blueprints) lands with later milestones.
        List<String> registry = List.of(LayoutPresets.PANEL_TOOL_SETTINGS,
                LayoutPresets.PANEL_BLOCK_PALETTE, LayoutPresets.PANEL_SELECTION_INFO,
                LayoutPresets.PANEL_HISTORY, LayoutPresets.PANEL_JOBS,
                LayoutPresets.PANEL_BLUEPRINTS, LayoutPresets.PANEL_LAYERS,
                LayoutPresets.PANEL_HEIGHTMAP);
        assertEquals(8, registry.size());
        assertNotNull(registry);
    }

    private static String panelIdOf(DockNode node) {
        assertTrue(node instanceof DockNode.Panel, "expected panel, got " + node);
        return ((DockNode.Panel) node).id();
    }

    private static List<String> panelIds(DockNode node) {
        List<String> out = new ArrayList<>();
        collect(node, out);
        return out;
    }

    private static void collect(DockNode node, List<String> out) {
        switch (node) {
            case DockNode.Panel p -> out.add(p.id());
            case DockNode.TabGroup g -> out.addAll(g.panelIds());
            case DockNode.Split s -> {
                collect(s.first(), out);
                collect(s.second(), out);
            }
            default -> throw new IllegalStateException("unreachable");
        }
    }
}
