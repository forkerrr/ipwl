package com.danz.ipwl.mixin;

import com.danz.ipwl.events.PasswordFlow;
import net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Receives the buttons of the password screens. */
@Mixin(ServerCommonPacketListenerImpl.class)
public abstract class PasswordClickMixin {
    @Shadow @Final protected MinecraftServer server;

    @Inject(method = "handleCustomClickAction", at = @At("TAIL"))
    private void ipwl$onClick(ServerboundCustomClickActionPacket packet, CallbackInfo ci) {
        ServerCommonPacketListenerImpl self = (ServerCommonPacketListenerImpl) (Object) this;
        server.execute(() -> PasswordFlow.onClick(self, packet.id(), packet.payload()));
    }
}
