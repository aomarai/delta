package com.aomarai.delta;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;
import com.aomarai.delta.core.DeltaIds;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ConfigTracker;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartingEvent;

/**
 * Mod entry (§issue #7). Loads on both client and server; sided-code
 * safety is handled by the separate client class guarded by Dist.CLIENT.
 *
 * <p>Config wiring lands per §12 ordering. Registry registration arrives
 * with the milestone that needs it — the gated synthetic dev registry
 * (#124, §33.15) is the first registrant.</p>
 */
@Mod(DeltaMod.MODID)
public class DeltaMod {

    /** Mod id matching META-INF/neoforge.mods.toml; sourced from core (#89). */
    public static final String MODID = DeltaIds.MODID;

    /**
     * The COMMON config file name (§26.1) — registered here and resolved
     * by {@code /edit admin reload} (#146) through FMLPaths.CONFIGDIR;
     * one source so registration and reload cannot drift.
     */
    public static final String DELTA_COMMON_CONFIG_FILE = "delta-common.toml";

    /**
     * The registered COMMON {@link ModConfig} handle (§26.1), assigned
     * in the constructor — {@code /edit admin reload} (#146) re-reads
     * the file through it. Static because the mod instance itself is
     * not reachable from command code.
     */
    public static ModConfig COMMON_MOD_CONFIG;

    /** Logger shared across sided code (§structured logs carry job id later). */
    public static final Logger LOGGER = LogUtils.getLogger();

    /**
     * First code run when the mod loads. FML injects IEventBus and
     * ModContainer automatically (§MDK constructor-injection pattern).
     */
    public DeltaMod(IEventBus modEventBus, ModContainer modContainer) {
        // COMMON config (§26.1): the §4.6 backpressure limits in
        // delta-common.toml are read at request time (#47), so tuning them
        // needs no code change. Registered through ConfigTracker directly —
        // the exact delegate ModContainer.registerConfig calls
        // (javap-verified on loader 10.0.36) — so the ModConfig handle
        // survives for /edit admin reload (#146). The container's
        // empty-spec guard is moot: DeltaConfig.SPEC always defines the
        // knobs.
        COMMON_MOD_CONFIG = ConfigTracker.INSTANCE.registerConfig(
                ModConfig.Type.COMMON, DeltaConfig.SPEC, modContainer,
                DELTA_COMMON_CONFIG_FILE);
        // CLIENT config (§26.2): the preview mesh budgets and quality
        // ceiling (§5.2/§5.4, #106) — loaded on client distributions only;
        // a dedicated server never reads delta-client.toml (the E2E server
        // run proves the registration is harmless server-side).
        modContainer.registerConfig(ModConfig.Type.CLIENT, DeltaClientConfig.SPEC,
                "delta-client.toml");
        modEventBus.addListener(this::commonSetup);

        // Synthetic dev registry (#124, §33.15): representative modded-style
        // block entities for the round-trip proof runs. Gated on the dev-run
        // environment so shipped registries never see test blocks; the
        // headless E2E run sets DELTA_DEV_E2E=1.
        if (SyntheticRegistry.enabled()) {
            SyntheticRegistry.register(modEventBus);
        }

        // Register for server/game events we respond to directly (this class
        // has @SubscribeEvent methods below).
        NeoForge.EVENT_BUS.register(this);
    }

    private void commonSetup(FMLCommonSetupEvent event) {
        LOGGER.info("Delta common setup");
    }

    @SubscribeEvent
    public void onServerStarting(ServerStartingEvent event) {
        // Proof the mod loads on a dedicated server (§exit criterion).
        LOGGER.info("Delta loaded on server");
    }
}
