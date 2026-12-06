package com.aomarai.delta;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;

/**
 * Client-only mod class (§issue #7). Guarded by Dist.CLIENT so it never
 * loads on a dedicated server (sided-code safety, §hard rule 2).
 * Accessing client code from here is safe.
 */
@Mod(value = DeltaMod.MODID, dist = Dist.CLIENT)
@EventBusSubscriber(modid = DeltaMod.MODID, value = Dist.CLIENT)
public class DeltaModClient {

    /** Container param reserved for config screens / client extensions later. */
    public DeltaModClient(ModContainer container) {
        // M5 client preview adds config-screen registration per §12 ordering.
    }

    @SubscribeEvent
    static void onClientSetup(FMLClientSetupEvent event) {
        // Proof the mod loads on the client side (§exit criterion).
        DeltaMod.LOGGER.info("Delta client setup");
    }
}
