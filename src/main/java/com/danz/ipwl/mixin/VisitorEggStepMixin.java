package com.danz.ipwl.mixin;

import com.danz.ipwl.manager.Visitors;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.TurtleEggBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Visitors do not break turtle eggs by walking on them. */
@Mixin(TurtleEggBlock.class)
public abstract class VisitorEggStepMixin {
    @Inject(method = "stepOn", at = @At("HEAD"), cancellable = true)
    private void ipwl$noEggStep(Level level, BlockPos pos, BlockState state, Entity entity, CallbackInfo ci) {
        if (entity instanceof Player player && Visitors.isVisitor(player)) ci.cancel();
    }
}
