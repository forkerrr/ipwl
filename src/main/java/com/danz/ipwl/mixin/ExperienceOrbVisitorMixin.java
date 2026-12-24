package com.danz.ipwl.mixin;

import com.danz.ipwl.manager.Visitors;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Visitors cannot collect experience. */
@Mixin(ExperienceOrb.class)
public abstract class ExperienceOrbVisitorMixin {
    @Inject(method = "playerTouch", at = @At("HEAD"), cancellable = true)
    private void ipwl$noExperience(Player player, CallbackInfo ci) {
        if (Visitors.isVisitor(player)) ci.cancel();
    }
}
