package com.aomarai.delta.client.ui.palette;

import imgui.ImGui;
import imgui.type.ImString;
import org.jspecify.annotations.NullMarked;

/**
 * The palette window (M11, #231): search, favorites, recents, and
 * the active block over the {@link PaletteModel}, drawn through the
 * ImGui backend. Picking an entry makes it active (and records the
 * use); the model owns the history, the window only renders it.
 */
@NullMarked
public final class PaletteWindow {

    private final PaletteModel model;
    private final ImString searchText = new ImString("", 256);

    public PaletteWindow(PaletteModel model) {
        this.model = model;
    }

    public PaletteModel model() {
        return model;
    }

    /** Draw the window for one frame. */
    public void draw() {
        if (!ImGui.begin("delta.ui.window.palette")) {
            ImGui.end();
            return;
        }
        ImGui.inputText("Search", searchText);
        model.setQuery(searchText.get());
        String active = model.activeBlock();
        ImGui.text("Active: " + (active == null ? "—" : active));
        ImGui.separator();
        ImGui.text("Favorites:");
        for (String id : model.favorites()) {
            ImGui.text("  " + id);
        }
        ImGui.separator();
        ImGui.text("Recents:");
        for (String id : model.recents()) {
            ImGui.text("  " + id);
        }
        ImGui.separator();
        ImGui.text("Results:");
        for (PaletteEntry entry : model.results()) {
            ImGui.text("  " + entry.id() + " — " + entry.name());
        }
        ImGui.end();
    }
}
