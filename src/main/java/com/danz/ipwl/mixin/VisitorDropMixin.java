package com.danz.ipwl.mixin;

import com.danz.ipwl.manager.Visitors;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Visitors cannot drop items with the drop key or stab with a spear. */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class VisitorDropMixin {
    @Shadow public ServerPlayer player;

    @Inject(method = "handlePlayerAction", at = @At("HEAD"), cancellable = true)
    private void ipwl$noDrop(ServerboundPlayerActionPacket packet, CallbackInfo ci) {
        var action = packet.getAction();
        // STAB is the spear's piercing attack: it does not go through the attack-entity event.
        // Compared by name so it still builds on versions without it.
        if (action != ServerboundPlayerActionPacket.Action.DROP_ITEM
                && action != ServerboundPlayerActionPacket.Action.DROP_ALL_ITEMS
                && !action.name().equals("STAB")) return;
        // HEAD first runs on the network thread; vanilla then calls the method again on the server thread
        if (!player.level().getServer().isSameThread()) return;
        if (Visitors.isVisitor(player)) {
            ci.cancel();
            player.containerMenu.sendAllDataToRemote();
        }
    }
}
