package com.aomarai.delta.client.ui.dev;

import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.client.ui.shell.DefaultKeybinds;
import com.aomarai.delta.client.ui.shell.EditorShellScreen;
import com.aomarai.delta.client.ui.shell.KeybindConflicts;
import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;

/**
 * Dev-only keybind for the UI1 editor shell (#149, §32.3): Right Shift
 * toggles editor mode — from the world it opens {@link EditorShellScreen},
 * inside the screen the shell router consumes the same key to exit.
 * Registered ONLY when {@code DELTA_DEV_UI_SHELL=1} — production users
 * never see it (same gating as the #148 spike bind).
 *
 * <p>MOD bus by event type — the {@link ToolkitKeybinds} pattern (one
 * subscriber per bus; the tick half lives in {@link ShellTick}).
 *
 * <p>Registration also runs the §32.11 conflict detection: the vanilla
 * bindings are harvested from {@code Options}' public KeyMapping fields
 * (code → field name) and checked against the default table. Report
 * only — detection never rebinds, the user decides (the keybind editor
 * is UI3).
 */
@EventBusSubscriber(modid = DeltaMod.MODID, value = Dist.CLIENT)
public final class ShellKeybinds {

    static final String DEV_ENV = "DELTA_DEV_UI_SHELL";

    static final boolean DEV_ENABLED = "1".equals(System.getenv(DEV_ENV));

    /** GLFW_KEY_RIGHT_SHIFT (344) — org.lwjgl.glfw is not on the classpath. */
    static final int KEY_RIGHT_SHIFT = 344;

    private static KeyMapping toggleEditor;

    private ShellKeybinds() {}

    @SubscribeEvent
    public static void onRegisterKeyMappings(RegisterKeyMappingsEvent event) {
        if (!DEV_ENABLED) {
            return;
        }
        toggleEditor = new KeyMapping("key.delta.toggle_editor", KEY_RIGHT_SHIFT,
                KeyMapping.Category.MISC);
        event.register(toggleEditor);
        DeltaMod.LOGGER.info("Delta dev UI: shell keybind registered (Right Shift)");
        logVanillaConflicts();
    }

    static KeyMapping toggleEditor() {
        return toggleEditor;
    }

    /**
     * §32.11 "defaults ... checked against vanilla ... for conflicts":
     * scan the vanilla key fields once at registration and log every
     * clash. A code-level clash is reported conservatively (vanilla
     * modifier contexts are not comparable here); known candidates:
     * F (fill vs keySwapOffhand in 1.21), Tab-adjacent letters.
     */
    private static void logVanillaConflicts() {
        try {
            Minecraft mc = Minecraft.getInstance();
            Map<Integer, String> vanillaByCode = new LinkedHashMap<>();
            for (Field f : Options.class.getFields()) {
                if (KeyMapping.class.isAssignableFrom(f.getType())) {
                    KeyMapping km = (KeyMapping) f.get(mc.options);
                    int code = km.getKey().getValue();
                    if (code >= 0) {
                        vanillaByCode.putIfAbsent(code, "options." + f.getName());
                    }
                }
            }
            List<KeybindConflicts.Conflict> conflicts =
                    KeybindConflicts.detect(DefaultKeybinds.table(), vanillaByCode);
            if (conflicts.isEmpty()) {
                DeltaMod.LOGGER.info(
                        "Delta shell keybinds: no vanilla conflicts ({} binds scanned)",
                        vanillaByCode.size());
            } else {
                DeltaMod.LOGGER.warn(
                        "Delta shell keybinds: {} conflict(s) vs vanilla:",
                        conflicts.size());
                for (KeybindConflicts.Conflict c : conflicts) {
                    DeltaMod.LOGGER.warn("Delta shell keybinds:   {} key{} {} vs {}",
                            c.action(), c.keyCode(), c.modifier(), c.other());
                }
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            DeltaMod.LOGGER.warn("Delta shell keybinds: conflict scan skipped: {}",
                    e.toString());
        }
    }
}
