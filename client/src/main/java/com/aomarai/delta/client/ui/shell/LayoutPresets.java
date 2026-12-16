package com.aomarai.delta.client.ui.shell;

import com.aomarai.delta.client.ui.dock.DockNode;
import java.util.Locale;

/**
 * The four layout presets of §32.4: "Simple (rail, one settings dock,
 * palette), Build (adds history and selection info), Terrain (adds
 * layers and heightmap panels), Minimal (rail only, panels pop up on
 * demand). Layouts can be saved by name, reset with one click, and are
 * stored per player" (§32.16 persistence lives in {@link ShellConfig}/
 * {@link ShellStore}).
 *
 * <p>Pure: each preset is a dock tree over the panel-id registry below.
 * The jobs/blueprints panels of the §32.4 default-right set join the
 * presets when their content lands (UI2/UI4) — the ids are registered
 * here so the vocabulary is stable.
 */
public final class LayoutPresets {

    /** Panel ids (§32.4 default-right set; stub bodies in UI1). */
    public static final String PANEL_TOOL_SETTINGS = "tool_settings";
    public static final String PANEL_BLOCK_PALETTE = "block_palette";
    public static final String PANEL_SELECTION_INFO = "selection_info";
    public static final String PANEL_HISTORY = "history";
    public static final String PANEL_JOBS = "jobs";
    public static final String PANEL_BLUEPRINTS = "blueprints";
    public static final String PANEL_LAYERS = "layers";
    public static final String PANEL_HEIGHTMAP = "heightmap";

    /** Preset names as stored in the config file. */
    public enum Preset {
        SIMPLE("simple"),
        BUILD("build"),
        TERRAIN("terrain"),
        MINIMAL("minimal");

        private final String wire;

        Preset(String wire) {
            this.wire = wire;
        }

        public String wire() {
            return wire;
        }

        public static Preset fromWire(String s) {
            for (Preset p : values()) {
                if (p.wire.equals(s)) {
                    return p;
                }
            }
            return null;
        }
    }

    private LayoutPresets() {}

    /** The tree a preset installs (also the "reset layout" target). */
    public static DockNode treeFor(Preset preset) {
        return switch (preset) {
            case SIMPLE -> new DockNode.Split(DockNode.Split.Orientation.VERTICAL, 0.5,
                    new DockNode.Panel(PANEL_TOOL_SETTINGS),
                    new DockNode.Panel(PANEL_BLOCK_PALETTE));
            case BUILD -> new DockNode.Split(DockNode.Split.Orientation.VERTICAL, 0.5,
                    treeFor(Preset.SIMPLE),
                    new DockNode.Split(DockNode.Split.Orientation.VERTICAL, 0.5,
                            new DockNode.Panel(PANEL_SELECTION_INFO),
                            new DockNode.Panel(PANEL_HISTORY)));
            case TERRAIN -> new DockNode.Split(DockNode.Split.Orientation.VERTICAL, 0.5,
                    treeFor(Preset.BUILD),
                    new DockNode.Split(DockNode.Split.Orientation.VERTICAL, 0.5,
                            new DockNode.Split(DockNode.Split.Orientation.VERTICAL, 0.5,
                                    new DockNode.Panel(PANEL_LAYERS),
                                    new DockNode.Panel(PANEL_HEIGHTMAP)),
                            new DockNode.Panel(PANEL_JOBS)));
            case MINIMAL -> new DockNode.Panel(PANEL_TOOL_SETTINGS);
        };
    }

    /** The default preset: Build (§32.4 shows it as the worked example). */
    public static Preset defaultPreset() {
        return Preset.BUILD;
    }

    /** Resolve a stored preset name; unknown → the default (§32.16 fallback). */
    public static Preset presetOrDefault(String wire) {
        Preset p = wire == null ? null : Preset.fromWire(wire.toLowerCase(Locale.ROOT));
        return p != null ? p : defaultPreset();
    }
}
