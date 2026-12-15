package com.aomarai.delta.server.dev;

import com.aomarai.delta.DeltaMod;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.common.NeoForge;

/**
 * Registers the property-gated dev harnesses on the game bus during mod
 * setup (#45 proof; #46 command proof; #48 end-to-end proof; #70 benchmark;
 * #109 agreement proof).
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
        String commandGate = System.getProperty("delta.dev.commands",
                System.getenv("DELTA_DEV_COMMANDS"));
        String e2eGate = System.getProperty("delta.dev.e2e", System.getenv("DELTA_DEV_E2E"));
        String agreementGate =
                System.getProperty("delta.dev.agreement", System.getenv("DELTA_DEV_AGREEMENT"));
        String benchGate = System.getProperty("delta.dev.bench", System.getenv("DELTA_DEV_BENCH"));
        String sweepGate = System.getProperty("delta.dev.registrysweep",
                System.getenv("DELTA_DEV_REGISTRY_SWEEP"));
        if (benchGate != null
                && (gate != null || commandGate != null || e2eGate != null
                        || agreementGate != null || sweepGate != null)) {
            // The benchmark needs exclusive control of the scheduler and the
            // world: one job, cold measured columns, and a process halt when
            // done. Overlapping harnesses contaminate the measurement.
            throw new IllegalStateException(
                    "delta.dev.bench is mutually exclusive with the other dev harness gates");
        }
        if (gate != null) {
            NeoForge.EVENT_BUS.register(new FillApplyHarness());
            DeltaMod.LOGGER.info("Delta fill-apply dev harness enabled (gate={})", gate);
        }
        if (commandGate != null) {
            NeoForge.EVENT_BUS.register(new CommandHarness());
            DeltaMod.LOGGER.info("Delta command dev harness enabled (gate={})", commandGate);
        }
        if (e2eGate != null) {
            NeoForge.EVENT_BUS.register(new EndToEndHarness());
            DeltaMod.LOGGER.info("Delta end-to-end dev harness enabled (gate={})", e2eGate);
        }
        if (agreementGate != null) {
            NeoForge.EVENT_BUS.register(new AgreementHarness());
            DeltaMod.LOGGER.info("Delta agreement dev harness enabled (gate={})", agreementGate);
        }
        if (benchGate != null) {
            NeoForge.EVENT_BUS.register(new BenchmarkHarness());
            DeltaMod.LOGGER.info("Delta benchmark dev harness enabled (gate={})", benchGate);
        }
        if (sweepGate != null) {
            NeoForge.EVENT_BUS.register(new RegistrySweepHarness());
            DeltaMod.LOGGER.info("Delta registry-sweep dev harness enabled (gate={})",
                    sweepGate);
        }
    }
}
