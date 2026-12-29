package com.aomarai.delta.mixin;

import com.aomarai.delta.LightFastPathRegistry;
import net.minecraft.server.level.ThreadedLevelLightEngine;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Light fast-path mixin (M15, #286): chunks registered in
 * {@link LightFastPathRegistry} defer their light propagation to the
 * batched queue (see {@code server/LightFastPath}) instead of the
 * vanilla per-chunk propagation. By default no chunk is registered
 * and behavior is unchanged.
 */
@Mixin(ThreadedLevelLightEngine.class)
public class MixinThreadedLevelLightEngine {

    @Inject(method = "propagateLightSources", at = @At("HEAD"), cancellable = true)
    private void delta$onPropagateLightSources(ChunkPos chunk, CallbackInfo ci) {
        if (LightFastPathRegistry.isFastChunk(chunk)) {
            ci.cancel();
        }
    }
}
