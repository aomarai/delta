package com.aomarai.delta.client.ui.screens;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Hotbar switch screen (M15, #287): switch the active hotbar. */
public final class SwitchHotbarScreen extends Screen {

    private int activeHotbar;

    public SwitchHotbarScreen() {
        super(Component.translatable("delta.screen.switch_hotbar"));
    }

    public void switchTo(int hotbar) {
        this.activeHotbar = hotbar;
    }

    public int activeHotbar() {
        return activeHotbar;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float deltaTicks) {
    }
}
