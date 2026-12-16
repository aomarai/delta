package com.aomarai.delta.client.ui.dev;

import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.client.ui.shell.EditorShellScreen;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * Game-bus half of the shell keybind (#149): {@code consumeClick} on
 * the registered Right Shift mapping opens the editor shell screen when
 * no screen is up. A separate class because {@link ShellKeybinds}
 * lives on the MOD bus — one subscriber per bus (the {@code
 * ToolkitSpikeTick} pattern from #148).
 *
 * <p>Inside an open screen the same key is consumed by the shell's own
 * keybind router (§32.3 mode toggle), so the tick never double-fires.
 */
@EventBusSubscriber(modid = DeltaMod.MODID, value = Dist.CLIENT)
public final class ShellTick {

    private ShellTick() {}

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        if (!ShellKeybinds.DEV_ENABLED) {
            return;
        }
        KeyMapping km = ShellKeybinds.toggleEditor();
        Minecraft mc = Minecraft.getInstance();
        if (km != null && mc.screen == null && km.consumeClick()) {
            mc.setScreen(new EditorShellScreen());
        }
    }
}
