package com.aomarai.delta.client.ui.screens;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Creative gradient screen (M15, #287): two-stop colour gradient. */
public final class CreativeGradientScreen extends Screen {

    private int fromRgb;
    private int toRgb;

    public CreativeGradientScreen() {
        super(Component.translatable("delta.screen.creative_gradient"));
    }

    public void setGradient(int fromRgb, int toRgb) {
        this.fromRgb = fromRgb & 0xFFFFFF;
        this.toRgb = toRgb & 0xFFFFFF;
    }

    public int fromRgb() {
        return fromRgb;
    }

    public int toRgb() {
        return toRgb;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float deltaTicks) {
    }
}
