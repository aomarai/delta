package com.aomarai.delta.client.ui.dev;

import com.aomarai.delta.DeltaMod;
import net.minecraft.client.KeyMapping;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;

/**
 * Dev-only keybind for the UI0 spike screen (#148, §32.19): G opens
 * {@link com.aomarai.delta.client.ui.ToolkitSpikeScreen}. Registered ONLY
 * when {@code DELTA_DEV_UI=1} — production users never see it.
 *
 * <p>MOD bus by event type: {@link RegisterKeyMappingsEvent} implements
 * {@code IModBusEvent} (javap-verified against NeoForge 21.11.48), and
 * FML 10 has no explicit bus attribute — the handler lands on the mod
 * bus automatically (the {@code :server} PayloadRegistration pattern
 * from #43).
 */
@EventBusSubscriber(modid = DeltaMod.MODID, value = Dist.CLIENT)
public final class ToolkitKeybinds {

    static final String DEV_ENV = "DELTA_DEV_UI";

    static final boolean DEV_ENABLED = "1".equals(System.getenv(DEV_ENV));

    /** GLFW_KEY_G (71) — org.lwjgl.glfw is not on the client classpath. */
    static final int KEY_G = 71;

    private static KeyMapping openSpike;

    private ToolkitKeybinds() {}

    @SubscribeEvent
    public static void onRegisterKeyMappings(RegisterKeyMappingsEvent event) {
        if (!DEV_ENABLED) {
            return;
        }
        openSpike = new KeyMapping("key.delta.dev_ui_spike", KEY_G,
                KeyMapping.Category.MISC);
        event.register(openSpike);
        DeltaMod.LOGGER.info("Delta dev UI: spike keybind registered (G)");
    }

    static KeyMapping openSpike() {
        return openSpike;
    }
}
