package com.danz.ipwl.mixin;

import com.danz.ipwl.manager.Visitors;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Visitors cannot move, craft or throw items from any inventory screen. */
@Mixin(AbstractContainerMenu.class)
public abstract class ContainerMenuVisitorMixin {
    @Inject(method = "clicked", at = @At("HEAD"), cancellable = true)
    private void ipwl$noClick(int slot, int button, ContainerInput input, Player player, CallbackInfo ci) {
        if (Visitors.isVisitor(player)) {
            ci.cancel();
            // The client already moved the item on screen: send the real contents back
            ((AbstractContainerMenu) (Object) this).sendAllDataToRemote();
        }
    }
}
