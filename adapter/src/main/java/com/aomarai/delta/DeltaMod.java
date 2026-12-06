package com.aomarai.delta;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;
import com.aomarai.delta.spike.ApplyPathSpike;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartingEvent;

/**
 * Mod entry (§issue #7). Loads on both client and server; sided-code
 * safety is handled by the separate client class guarded by Dist.CLIENT.
 *
 * <p>M0 skeleton only: registration APIs and config wiring land in later
 * milestones per §12 ordering.</p>
 */
@Mod(DeltaMod.MODID)
public class DeltaMod {

    /** Mod id matching META-INF/neoforge.mods.toml. */
    public static final String MODID = "delta";

    /** Logger shared across sided code (§structured logs carry job id later). */
    public static final Logger LOGGER = LogUtils.getLogger();

    /**
     * First code run when the mod loads. FML injects IEventBus and
     * ModContainer automatically (§MDK constructor-injection pattern).
     */
    public DeltaMod(IEventBus modEventBus, ModContainer modContainer) {
        // modContainer is reserved for config registration in later milestones.
        modEventBus.addListener(this::commonSetup);

        // Register for server/game events we respond to directly (this class
        // has @SubscribeEvent methods below).
        NeoForge.EVENT_BUS.register(this);

        // Spike B (#19): property-gated dev harness; removed after the spike.
        String spikeB = System.getProperty("delta.spike.b", System.getenv("DELTA_SPIKE_B"));
        if (spikeB != null) {
            NeoForge.EVENT_BUS.register(new ApplyPathSpike(
                ApplyPathSpike.Variant.valueOf(spikeB.toUpperCase(java.util.Locale.ROOT))));
        }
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
