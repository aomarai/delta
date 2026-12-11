package com.aomarai.delta.server.dev;

import com.aomarai.delta.DeltaMod;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.common.NeoForge;

/**
 * Registers the property-gated dev harnesses on the game bus during mod
 * setup (#45 proof; #46 command proof; #48 end-to-end proof; #70 benchmark).
 * The {@code @EventBusSubscriber} scan
 * reaches this class through the same mechanism as
 * {@link com.aomarai.delta.server.PayloadRegistration}; the harnesses stay
 * off the bus unless their gate is set, so production runs register nothing
 * extra.
 */
@EventBusSubscriber(modid = DeltaMod.MODID)
public final class DevHarnesses {

    private DevHarnesses() {}

    @SubscribeEvent
    public static void onCommonSetup(FMLCommonSetupEvent event) {
        String gate = System.getProperty("delta.dev.fillapply",
                System.getenv("DELTA_DEV_FILLAPPLY"));
        if (gate != null) {
            NeoForge.EVENT_BUS.register(new FillApplyHarness());
            DeltaMod.LOGGER.info("Delta fill-apply dev harness enabled (gate={})", gate);
        }
        String commandGate = System.getProperty("delta.dev.commands",
                System.getenv("DELTA_DEV_COMMANDS"));
        if (commandGate != null) {
            NeoForge.EVENT_BUS.register(new CommandHarness());
            DeltaMod.LOGGER.info("Delta command dev harness enabled (gate={})", commandGate);
        }
        String e2eGate = System.getProperty("delta.dev.e2e", System.getenv("DELTA_DEV_E2E"));
        if (e2eGate != null) {
            NeoForge.EVENT_BUS.register(new EndToEndHarness());
            DeltaMod.LOGGER.info("Delta end-to-end dev harness enabled (gate={})", e2eGate);
        }
        String benchGate = System.getProperty("delta.dev.bench", System.getenv("DELTA_DEV_BENCH"));
        if (benchGate != null) {
            NeoForge.EVENT_BUS.register(new BenchmarkHarness());
            DeltaMod.LOGGER.info("Delta benchmark dev harness enabled (gate={})", benchGate);
        }
    }
}
