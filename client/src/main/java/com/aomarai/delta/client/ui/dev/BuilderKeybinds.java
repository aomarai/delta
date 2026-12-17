package com.aomarai.delta.client.ui.dev;

import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.client.ui.shell.DefaultKeybinds;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.KeyMapping.Category;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;

/**
 * Production builder-toggle bind (#165 UI3d, §32.3 mode table "Entry: a
 * toggle key"): a bare-V {@link KeyMapping} registered unconditionally —
 * NOT dev-gated like {@link ShellKeybinds}. The bind is remappable
 * through vanilla controls (Options → Controls, where it appears as
 * "Toggle builder mode"); integration with the Delta keybind table and
 * overrides storage is a follow-up (the table's router only runs inside
 * a screen — the toggle must work from the world, which is the
 * {@code ShellKeybinds} shape's reason for existing).
 *
 * <p>Conflict posture: bare V matches no vanilla default binding and no
 * Delta router bind (PASTE is Ctrl+V), so the surface toggle never
 * eats an existing action. {@link ShellTick} consumes the click only
 * while no screen is open; inside the surface the screen's own
 * keyPressed handles V (enter/exit) — the two paths are mutually
 * exclusive by that guard, mirroring the {@code ShellKeybinds} +
 * {@code ShellTick} pair exactly.
 */
@EventBusSubscriber(modid = DeltaMod.MODID, value = Dist.CLIENT)
public final class BuilderKeybinds {

    private static KeyMapping toggleBuilder;

    private BuilderKeybinds() {}

    @SubscribeEvent
    public static void onRegisterKeyMappings(RegisterKeyMappingsEvent event) {
        // V — free in vanilla 1.21.11 and unused by the Delta router.
        toggleBuilder = new KeyMapping("key.delta.builder", DefaultKeybinds.KEY_V,
                Category.MISC);
        event.register(toggleBuilder);
        DeltaMod.LOGGER.info(
                "Delta builder toggle registered (V — remap in Options -> Controls)");
    }

    /** The registered toggle bind, or null before registration. */
    public static KeyMapping toggleBuilder() {
        return toggleBuilder;
    }
}
