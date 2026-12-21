package com.danz.ipwl.commands;

import com.danz.ipwl.IPWLMod;
import com.danz.ipwl.config.IPWLMessages;
import com.danz.ipwl.manager.PlayerMessages;
import com.danz.ipwl.manager.WhitelistManager.SelfLockResult;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerPlayer;

import java.net.InetSocketAddress;

/**
 * Commands that EVERY player can use (no permission required), and that only ever act on
 * the caller's own name:
 * <ul>
 *   <li>{@code /lockip} - lock my name to the IP I am connected from</li>
 *   <li>{@code /lockmsg [text|clear]} - the text shown to someone who tries to join as me</li>
 * </ul>
 */
public final class PlayerCommands {

    private PlayerCommands() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("lockip")
            .executes(PlayerCommands::lockIp));

        dispatcher.register(Commands.literal("lockmsg")
            .executes(PlayerCommands::showMessage)
            .then(Commands.literal("clear")
                .executes(PlayerCommands::clearMessage))
            .then(Commands.argument("text", StringArgumentType.greedyString())
                .executes(PlayerCommands::setMessage)));
    }

    // -------------------------------------------------------------------------

    private static String ipOf(ServerPlayer player) {
        if (player.connection.getRemoteAddress() instanceof InetSocketAddress addr
                && addr.getAddress() != null) {
            return addr.getAddress().getHostAddress();
        }
        return "unknown";
    }

    private static int lockIp(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            IPWLMod.sendFeedback(source, "Only players can use this command.");
            return 0;
        }
        String name = player.getGameProfile().name();
        String ip = ipOf(player);

        SelfLockResult result = IPWLMod.getWhitelistManager().selfLock(name, ip);
        String key = switch (result) {
            case LOCKED            -> "ipwl.lockip.locked";
            case REPLACED_ANY      -> "ipwl.lockip.replaced_any";
            case ALREADY_THIS_IP   -> "ipwl.lockip.already_this_ip";
            case ALREADY_PROTECTED -> "ipwl.lockip.already_protected";
            case OUT_OF_RANGE      -> "ipwl.lockip.out_of_range";
            case IP_FULL           -> "ipwl.lockip.ip_full";
            case INVALID_NAME      -> "ipwl.lockip.invalid_name";
            case DISABLED          -> "ipwl.lockip.disabled";
        };
        IPWLMod.sendFeedback(source, IPWLMessages.fmt(key, name, ip));
        return (result == SelfLockResult.LOCKED
                || result == SelfLockResult.REPLACED_ANY
                || result == SelfLockResult.ALREADY_THIS_IP) ? 1 : 0;
    }

    /** Returns the caller's name if /lockmsg may be used, otherwise tells why and returns null. */
    private static String messageOwner(CommandSourceStack source) {
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            IPWLMod.sendFeedback(source, "Only players can use this command.");
            return null;
        }
        if (!IPWLMod.getConfig().isAllowPlayerMessages()) {
            IPWLMod.sendFeedback(source, IPWLMessages.get("ipwl.lockmsg.disabled"));
            return null;
        }
        String name = player.getGameProfile().name();
        if (!IPWLMod.getWhitelistManager().hasPlayer(name)) {
            IPWLMod.sendFeedback(source, IPWLMessages.get("ipwl.lockmsg.need_lock"));
            return null;
        }
        return name;
    }

    private static int showMessage(CommandContext<CommandSourceStack> ctx) {
        String name = messageOwner(ctx.getSource());
        if (name == null) return 0;
        String current = PlayerMessages.get(name);
        if (current == null) {
            IPWLMod.sendFeedback(ctx.getSource(), IPWLMessages.get("ipwl.lockmsg.none"));
        } else {
            IPWLMod.sendFeedback(ctx.getSource(), IPWLMessages.fmt("ipwl.lockmsg.current", current));
        }
        return 1;
    }

    private static int setMessage(CommandContext<CommandSourceStack> ctx) {
        String name = messageOwner(ctx.getSource());
        if (name == null) return 0;
        String stored = PlayerMessages.set(name, StringArgumentType.getString(ctx, "text"));
        if (stored == null) {
            IPWLMod.sendFeedback(ctx.getSource(), IPWLMessages.get("ipwl.lockmsg.cleared"));
        } else {
            IPWLMod.sendFeedback(ctx.getSource(), IPWLMessages.fmt("ipwl.lockmsg.set", stored));
        }
        return 1;
    }

    private static int clearMessage(CommandContext<CommandSourceStack> ctx) {
        String name = messageOwner(ctx.getSource());
        if (name == null) return 0;
        PlayerMessages.clear(name);
        IPWLMod.sendFeedback(ctx.getSource(), IPWLMessages.get("ipwl.lockmsg.cleared"));
        return 1;
    }
}
