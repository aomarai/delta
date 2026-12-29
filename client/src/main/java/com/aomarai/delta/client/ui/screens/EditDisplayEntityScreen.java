package com.aomarai.delta.client.ui.screens;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Display-entity editing screen (M15, #287): edits a display entity's
 * transform and item. State is held locally; changes are applied
 * through the gated entity packets.
 */
public final class EditDisplayEntityScreen extends Screen {

    private final int entityId;
    private double x;
    private double y;
    private double z;

    public EditDisplayEntityScreen(int entityId, double x, double y, double z) {
        super(Component.translatable("delta.screen.edit_display_entity"));
        this.entityId = entityId;
        this.x = x;
        this.y = y;
        this.z = z;
    }

    public int entityId() {
        return entityId;
    }

    public void setPosition(double x, double y, double z) {
        this.x = x;
        this.y = y;
        this.z = z;
    }

    public double x() {
        return x;
    }

    public double y() {
        return y;
    }

    public double z() {
        return z;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float deltaTicks) {
    }
}
