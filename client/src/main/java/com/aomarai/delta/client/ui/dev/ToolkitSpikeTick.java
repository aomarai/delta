package com.aomarai.delta.client.ui.dev;

import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.client.ui.ToolkitSpikeScreen;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * Game-bus half of the dev keybind (#148): {@code consumeClick} on the
 * registered mapping opens the spike screen when no screen is up. A
 * separate class because {@link ToolkitKeybinds} lives on the MOD bus —
 * one subscriber per bus.
 */
@EventBusSubscriber(modid = DeltaMod.MODID, value = Dist.CLIENT)
public final class ToolkitSpikeTick {

    private ToolkitSpikeTick() {}

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        if (!ToolkitKeybinds.DEV_ENABLED) {
            return;
        }
        KeyMapping km = ToolkitKeybinds.openSpike();
        Minecraft mc = Minecraft.getInstance();
        if (km != null && mc.screen == null && km.consumeClick()) {
            mc.setScreen(new ToolkitSpikeScreen());
        }
    }
}
