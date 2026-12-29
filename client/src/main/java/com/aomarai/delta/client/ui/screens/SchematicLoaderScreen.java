package com.aomarai.delta.client.ui.screens;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Schematic loader screen (M15, #287): loads a schematic file into
 * the clipboard. The load itself is a pure core operation; this
 * screen only holds the chosen path. */
public final class SchematicLoaderScreen extends Screen {

    private String path;

    public SchematicLoaderScreen() {
        super(Component.translatable("delta.screen.schematic_loader"));
    }

    public void setPath(String path) {
        this.path = path;
    }

    public String path() {
        return path;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float deltaTicks) {
    }
}
