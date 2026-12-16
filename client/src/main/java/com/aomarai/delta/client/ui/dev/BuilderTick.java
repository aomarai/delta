package com.aomarai.delta.client.ui.dev;

import com.aomarai.delta.DeltaMod;
import com.aomarai.delta.client.ui.shell.EditorShellScreen;
import com.aomarai.delta.client.ui.shell.ShellConfig;
import com.aomarai.delta.client.ui.shell.ShellStore;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.Level;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * Game-bus half of the builder toggle bind (#165 UI3d): {@code
 * consumeClick} on the registered V mapping opens the shell screen in
 * the builder presentation when no screen is up — the {@link ShellTick}
 * shape, but PRODUCTION (no dev-env gate: §32.3 mode table "Entry: a
 * toggle key"). Inside an open surface the same key is consumed by the
 * screen's own keyPressed (enter/exit), so the tick never double-fires —
 * the mutual exclusion is the {@code mc.screen == null} guard, exactly
 * like the {@code ShellKeybinds} + {@code ShellTick} pair.
 *
 * <p>Also the "automatically in builder mode in creative when
 * configured" entry (§32.3 mode table, #165 settings row): evaluated
 * EDGE-TRIGGERED per level join — the rule fires once per join and
 * disarms until the next one, so leaving the surface (V) cannot
 * immediately re-open it. The config is read once per level join
 * (cached here; §32.16 file semantics — a tick never hits disk).
 */
@EventBusSubscriber(modid = DeltaMod.MODID, value = Dist.CLIENT)
public final class BuilderTick {

    private BuilderTick() {}

    /** Cached config for the current level join (null until first read). */
    private static ShellConfig tickConfig;

    /** The level the latch belongs to (identity, not name). */
    private static Level tickLevel;

    /** True until auto-entry has fired once for this join. */
    private static boolean autoEligible;

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            return;
        }
        KeyMapping km = BuilderKeybinds.toggleBuilder();
        if (km != null && mc.screen == null && km.consumeClick()) {
            EditorShellScreen.openBuilder();
            return;
        }
        autoEnterBuilder(mc);
    }

    /** §32.3: "automatically in builder mode in creative when configured". */
    private static void autoEnterBuilder(Minecraft mc) {
        if (mc.screen != null) {
            return;
        }
        if (mc.level != tickLevel) {
            tickLevel = mc.level;
            autoEligible = true;
            tickConfig = loadConfig(mc);
        }
        if (!autoEligible || tickConfig == null
                || !tickConfig.builderAutoCreative()) {
            return;
        }
        if (!mc.player.isCreative()) {
            return;
        }
        // Once per join — leaving the surface must not re-open it.
        autoEligible = false;
        EditorShellScreen.openBuilder();
    }

    private static ShellConfig loadConfig(Minecraft mc) {
        ShellStore.Loaded loaded = ShellStore.load(ShellStore.playerFile(
                FMLPaths.CONFIGDIR.get(), mc.player.getPlainTextName()));
        if (loaded.fellBackToDefault()) {
            // §32.15: the fallback is recorded, never fatal, never
            // silent — the same contract as the screen's ensureInit.
            DeltaMod.LOGGER.warn("Delta builder config fallback: {}",
                    loaded.reason());
        }
        return loaded.config();
    }
}
