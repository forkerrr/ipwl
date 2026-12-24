package com.danz.ipwl.mixin;

import com.danz.ipwl.manager.Visitors;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.FarmlandBlock;
import net.minecraft.world.level.block.TurtleEggBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Visitors do not trample farmland or turtle eggs when they land on them. */
@Mixin({FarmlandBlock.class, TurtleEggBlock.class})
public abstract class VisitorTrampleMixin {
    @Inject(method = "fallOn", at = @At("HEAD"), cancellable = true)
    private void ipwl$noTrample(Level level, BlockState state, BlockPos pos, Entity entity, double distance, CallbackInfo ci) {
        if (entity instanceof Player player && Visitors.isVisitor(player)) ci.cancel();
    }
}
