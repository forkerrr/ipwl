package com.danz.ipwl.mixin;

import com.danz.ipwl.manager.Visitors;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.InsideBlockEffectApplier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BasePressurePlateBlock;
import net.minecraft.world.level.block.TripWireBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Visitors do not activate pressure plates or tripwire. */
@Mixin({BasePressurePlateBlock.class, TripWireBlock.class})
public abstract class VisitorTriggerMixin {
    @Inject(method = "entityInside", at = @At("HEAD"), cancellable = true)
    private void ipwl$noTrigger(BlockState state, Level level, BlockPos pos, Entity entity,
                                InsideBlockEffectApplier effects, boolean intersects, CallbackInfo ci) {
        if (entity instanceof Player player && Visitors.isVisitor(player)) ci.cancel();
    }
}
