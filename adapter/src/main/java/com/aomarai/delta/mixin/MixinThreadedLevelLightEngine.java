package com.aomarai.delta.mixin;

import java.util.Set;
import net.minecraft.server.level.ThreadedLevelLightEngine;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Light fast-path mixin (M15, #286): chunks registered as fast-path
 * defer their light propagation to the batched queue (see
 * {@code server/LightFastPath}) instead of the vanilla per-chunk
 * propagation. Registration is server-side only; by default no chunk
 * is registered and behavior is unchanged.
 */
@Mixin(ThreadedLevelLightEngine.class)
public class MixinThreadedLevelLightEngine {

    @Unique
    private static final Set<ChunkPos> DELTA_FAST_CHUNKS = new java.util.HashSet<>();

    /** Register a chunk for fast-path light propagation. */
    public static void delta$registerFastChunk(ChunkPos chunk) {
        DELTA_FAST_CHUNKS.add(chunk);
    }

    /** Clear all fast-path registrations. */
    public static void delta$clearFastChunks() {
        DELTA_FAST_CHUNKS.clear();
    }

    @Inject(method = "propagateLightSources", at = @At("HEAD"), cancellable = true)
    private void delta$onPropagateLightSources(ChunkPos chunk, CallbackInfo ci) {
        if (DELTA_FAST_CHUNKS.contains(chunk)) {
            ci.cancel();
        }
    }
}
