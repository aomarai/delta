package com.aomarai.delta.client.ui.overlay;

import org.jspecify.annotations.NullMarked;

/**
 * The 29 overlay window types (M11, #229): id, label key,
 * open-by-default, and dock. Content arrives with the tool issues
 * (#232–#239); the registry owns open/dock/focus state.
 */
@NullMarked
public enum WindowType {
    TOOLS("tools", "delta.ui.window.tools", true, Dock.LEFT),
    PALETTE("palette", "delta.ui.window.palette", true, Dock.LEFT),
    SETTINGS("settings", "delta.ui.window.settings", false, Dock.RIGHT),
    KEYBINDS("keybinds", "delta.ui.window.keybinds", false, Dock.RIGHT),
    HELP("help", "delta.ui.window.help", false, Dock.RIGHT),
    HISTORY("history", "delta.ui.window.history", true, Dock.RIGHT),
    SELECTION("selection", "delta.ui.window.selection", true, Dock.LEFT),
    SHAPE("shape", "delta.ui.window.shape", false, Dock.LEFT),
    PATH("path", "delta.ui.window.path", false, Dock.LEFT),
    MODEL("model", "delta.ui.window.model", false, Dock.LEFT),
    SCULPT("sculpt", "delta.ui.window.sculpt", false, Dock.LEFT),
    PAINTER("painter", "delta.ui.window.painter", false, Dock.LEFT),
    SURFACE("surface", "delta.ui.window.surface", false, Dock.LEFT),
    NOISE("noise", "delta.ui.window.noise", false, Dock.LEFT),
    BIOME("biome", "delta.ui.window.biome", false, Dock.LEFT),
    GRADIENT("gradient", "delta.ui.window.gradient", false, Dock.LEFT),
    SCRIPT("script", "delta.ui.window.script", false, Dock.LEFT),
    OPERATIONS("operations", "delta.ui.window.operations", false, Dock.LEFT),
    BUILDER("builder", "delta.ui.window.builder", false, Dock.LEFT),
    CAPABILITIES("capabilities", "delta.ui.window.capabilities", false, Dock.RIGHT),
    MASK_EDITOR("mask-editor", "delta.ui.window.mask-editor", false, Dock.RIGHT),
    BLUEPRINTS("blueprints", "delta.ui.window.blueprints", false, Dock.RIGHT),
    ANNOTATIONS("annotations", "delta.ui.window.annotations", false, Dock.RIGHT),
    DISPLAY_ENTITIES("display-entities", "delta.ui.window.display-entities", false, Dock.RIGHT),
    MARKERS("markers", "delta.ui.window.markers", false, Dock.RIGHT),
    WORLD_PROPERTIES("world-properties", "delta.ui.window.world-properties", false, Dock.RIGHT),
    CUSTOM_BLOCKS("custom-blocks", "delta.ui.window.custom-blocks", false, Dock.RIGHT),
    PERMISSIONS("permissions", "delta.ui.window.permissions", false, Dock.RIGHT),
    DEBUG("debug", "delta.ui.window.debug", false, Dock.FREE);

    private final String id;
    private final String labelKey;
    private final boolean openByDefault;
    private final Dock dock;

    WindowType(String id, String labelKey, boolean openByDefault, Dock dock) {
        this.id = id;
        this.labelKey = labelKey;
        this.openByDefault = openByDefault;
        this.dock = dock;
    }

    public String id() {
        return id;
    }

    public String labelKey() {
        return labelKey;
    }

    public boolean openByDefault() {
        return openByDefault;
    }

    public Dock dock() {
        return dock;
    }
}
