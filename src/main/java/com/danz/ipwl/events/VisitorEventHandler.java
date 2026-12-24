package com.danz.ipwl.events;

import com.danz.ipwl.IPWLMod;
import com.danz.ipwl.config.IPWLMessages;
import com.danz.ipwl.manager.Visitors;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.TrapDoorBlock;

/** Blocks what visitors can do through Fabric API events (the rest is done by mixins). */
public final class VisitorEventHandler {

    private VisitorEventHandler() {}

    private static InteractionResult deny(Player player) {
        return Visitors.isVisitor(player) ? InteractionResult.FAIL : InteractionResult.PASS;
    }

    public static void register() {
        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, blockEntity) -> !Visitors.isVisitor(player));
        AttackBlockCallback.EVENT.register((player, level, hand, pos, direction) -> deny(player));
        UseItemCallback.EVENT.register((player, level, hand) -> deny(player));
        UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> deny(player));
        AttackEntityCallback.EVENT.register((player, level, hand, entity, hit) -> deny(player));

        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            if (!Visitors.isVisitor(player)) return InteractionResult.PASS;
            var block = level.getBlockState(hit.getBlockPos()).getBlock();
            boolean door = block instanceof DoorBlock || block instanceof TrapDoorBlock || block instanceof FenceGateBlock;
            // Empty hands only: otherwise the click could also place or use the held item
            if (door && IPWLMod.getConfig().isVisitorDoors()
                    && player.getMainHandItem().isEmpty() && player.getOffhandItem().isEmpty()) {
                return InteractionResult.PASS;
            }
            return InteractionResult.FAIL;
        });

        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) ->
                !(entity instanceof ServerPlayer p && Visitors.isVisitor(p)
                        && IPWLMod.getConfig().isVisitorInvulnerable()));

        ServerMessageEvents.ALLOW_CHAT_MESSAGE.register((message, sender, params) ->
                !Visitors.isVisitor(sender) || IPWLMod.getConfig().isVisitorChat());

        ServerPlayConnectionEvents.JOIN.register((handler, packetSender, server) -> {
            if (Visitors.isVisitor(handler.player)) {
                handler.player.sendSystemMessage(Component.literal(IPWLMessages.get("ipwl.visitor.join")));
                IPWLMod.LOGGER.info("[IPWL] {} joined as a visitor (IP {}). Approve with: ipwl approve {}",
                        handler.player.getGameProfile().name(), Visitors.ipOf(handler.player),
                        handler.player.getGameProfile().name());
            }
        });
    }
}
