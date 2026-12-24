package com.danz.ipwl.mixin;

import net.minecraft.network.Connection;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The configuration-phase listener has no getRemoteAddress(), so the address is read from its connection. */
@Mixin(ServerCommonPacketListenerImpl.class)
public interface ConnectionAccessor {
    @Accessor("connection")
    Connection ipwl$getConnection();
}
