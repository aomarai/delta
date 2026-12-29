package com.aomarai.delta.client.ui.screens;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Display-entity creation screen (M15, #287): vanilla {@link Screen}
 * for creating a display entity. Holds the selected entity type; the
 * spawn itself goes through the gated {@code C2SSpawnEntity} packet.
 */
public final class CreateDisplayEntityScreen extends Screen {

    private String selectedType = "minecraft:item_display";

    public CreateDisplayEntityScreen() {
        super(Component.translatable("delta.screen.create_display_entity"));
    }

    public void selectType(String type) {
        this.selectedType = type;
    }

    public String selectedType() {
        return selectedType;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float deltaTicks) {
    }
}
