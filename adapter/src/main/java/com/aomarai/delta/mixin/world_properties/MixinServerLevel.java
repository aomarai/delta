package com.aomarai.delta.mixin;

import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * World properties hook (M15, #286): holds the server's
 * {@code WorldProperties} handle on the level so editor operations can
 * read world-level settings without a global registry. Set only by
 * server code at world load.
 */
@Mixin(ServerLevel.class)
public class MixinServerLevel {

    @Unique
    private Object delta$worldProperties;

    public Object delta$worldProperties() {
        return delta$worldProperties;
    }

    public void delta$setWorldProperties(Object properties) {
        this.delta$worldProperties = properties;
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void delta$onTick(java.util.function.BooleanSupplier hasTimeLeft, CallbackInfo ci) {
        // Hook point: world-properties consumers read the holder directly.
    }
}
