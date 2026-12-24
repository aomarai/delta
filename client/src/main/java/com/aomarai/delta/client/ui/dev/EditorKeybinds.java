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
 * Production editor-toggle bind (§32.3 mode table "Entry: a toggle
 * key"): a bare-V {@link KeyMapping} registered unconditionally — NOT
 * dev-gated like {@link ShellKeybinds}. The bind is remappable through
 * vanilla controls (Options → Controls, where it appears as "Toggle
 * editor"); integration with the Delta keybind table and overrides
 * storage is a follow-up (the table's router only runs inside a screen
 * — the toggle must work from the world, which is the {@code
 * ShellKeybinds} shape's reason for existing).
 *
 * <p>Conflict posture: bare V matches no vanilla default binding and no
 * Delta router bind (PASTE is Ctrl+V), so the toggle never eats an
 * existing action. {@link EditorTick} consumes the click only while no
 * screen is open; inside the shell the screen's own keyPressed handles
 * V (exit) — the two paths are mutually exclusive by that guard,
 * mirroring the {@code ShellKeybinds} + {@code ShellTick} pair exactly.
 */
@EventBusSubscriber(modid = DeltaMod.MODID, value = Dist.CLIENT)
public final class EditorKeybinds {

    private static KeyMapping toggleEditor;

    private EditorKeybinds() {}

    @SubscribeEvent
    public static void onRegisterKeyMappings(RegisterKeyMappingsEvent event) {
        // V — free in vanilla 1.21.11 and unused by the Delta router.
        toggleEditor = new KeyMapping("key.delta.editor", DefaultKeybinds.KEY_V,
                Category.MISC);
        event.register(toggleEditor);
        DeltaMod.LOGGER.info(
                "Delta editor toggle registered (V — remap in Options -> Controls)");
    }

    /** The registered toggle bind, or null before registration. */
    public static KeyMapping toggleEditor() {
        return toggleEditor;
    }
}
