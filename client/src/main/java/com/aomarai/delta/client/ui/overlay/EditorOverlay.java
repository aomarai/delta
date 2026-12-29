package com.aomarai.delta.client.ui.overlay;

import com.aomarai.delta.client.ui.imgui.ImguiBackend;
import imgui.ImGui;
import org.jspecify.annotations.NullMarked;

/**
 * The overlay editor (M11, #229): not a {@code Screen} — an
 * immediate-mode editor over the live world, gated behind
 * {@code -Ddelta.overlay=1} alongside {@code EditorShellScreen}.
 * Activation requires spectator mode, the overlay enabled, the
 * player being the camera, and the {@code editor.use} permission.
 * Hotbar override: while the overlay is active, the hotbar is
 * replaced by the palette window.
 */
@NullMarked
public final class EditorOverlay {

    private final WindowRegistry windows = new WindowRegistry();
    private boolean hotbarOverride = false;

    public WindowRegistry windows() {
        return windows;
    }

    /** Should the overlay activate? Pure gate over the four conditions. */
    public static boolean shouldActivate(boolean spectatorMode, boolean enabled,
            boolean playerIsCamera, boolean editorUseGranted) {
        return spectatorMode && enabled && playerIsCamera && editorUseGranted;
    }

    public boolean hotbarOverride() {
        return hotbarOverride;
    }

    /** Mark the overlay active: the hotbar is overridden. */
    public void activate() {
        hotbarOverride = true;
    }

    public void deactivate() {
        hotbarOverride = false;
    }

    /** Draw every open window for one frame. */
    public void draw(ImguiBackend backend) {
        for (WindowType type : windows.openWindows()) {
            if (ImGui.begin(type.labelKey())) {
                ImGui.text("Window: " + type.id());
                ImGui.text("Dock: " + windows.dockOf(type).name());
                ImGui.text("Focused: " + (windows.focused() == type));
            }
            ImGui.end();
        }
    }
}
