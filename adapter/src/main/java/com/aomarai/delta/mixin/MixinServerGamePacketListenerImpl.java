package com.aomarai.delta.mixin;

import com.aomarai.delta.DeltaExt;

import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Movement bypass for the no-physical-trigger flag (M15, #286):
 * when the player has the server-set no-physics flag, movement packets
 * teleport the player directly and skip the physics validation path.
 * The flag is never trusted from the client — only the server sets it.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public class MixinServerGamePacketListenerImpl {

    @Inject(method = "handleMovePlayer", at = @At("HEAD"), cancellable = true)
    private void delta$onMovePlayer(ServerboundMovePlayerPacket packet, CallbackInfo ci) {
        ServerGamePacketListenerImpl self = (ServerGamePacketListenerImpl) (Object) this;
        if (!(self.getPlayer() instanceof DeltaExt ext) || !ext.delta$noPhysics()) {
            return;
        }
        self.getPlayer().teleportTo(packet.getX(self.getPlayer().getX()), packet.getY(self.getPlayer().getY()),
                packet.getZ(self.getPlayer().getZ()));
        ci.cancel();
    }
}
