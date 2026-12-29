package com.aomarai.delta.client.ui.screens;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Creative colour picker screen (M15, #287). */
public final class CreativeColourScreen extends Screen {

    private int rgb;

    public CreativeColourScreen() {
        super(Component.translatable("delta.screen.creative_colour"));
    }

    public void setRgb(int rgb) {
        this.rgb = rgb & 0xFFFFFF;
    }

    public int rgb() {
        return rgb;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float deltaTicks) {
    }
}
