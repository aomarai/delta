package com.aomarai.delta.mixin;

import com.aomarai.delta.DeltaExt;

import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * no_physical_trigger mixin (M15, #286): adds the server-authoritative
 * no-physical-trigger flag to {@code ServerPlayer}. The flag is set by
 * the server only, after the {@code editor.capability.phantom}
 * permission check (see {@code PacketPermissionGate}).
 */
@Mixin(ServerPlayer.class)
public class MixinServerPlayer implements DeltaExt {

    @Unique
    private boolean delta$noPhysics;

    @Override
    public boolean delta$noPhysics() {
        return delta$noPhysics;
    }

    @Override
    public void delta$setNoPhysics(boolean value) {
        this.delta$noPhysics = value;
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void delta$onTick(CallbackInfo ci) {
        // Hook point for future per-tick phantom handling; the flag
        // itself is consulted by MixinServerGamePacketListenerImpl.
    }
}
