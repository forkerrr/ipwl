package com.danz.ipwl.commands;

import java.util.ArrayList;
import com.danz.ipwl.IPWLMod;
import com.danz.ipwl.events.PasswordFlow;
import com.danz.ipwl.config.IPWLMessages;
import com.danz.ipwl.manager.PlayerMessages;
import com.danz.ipwl.manager.Visitors;
import com.danz.ipwl.manager.WhitelistManager.SelfIpOutcome;
import com.danz.ipwl.manager.WhitelistManager.SelfIpResult;
import com.danz.ipwl.manager.WhitelistManager.SelfLockResult;
import com.danz.ipwl.compat.Cmd;
import com.danz.ipwl.compat.Suggester;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerPlayer;

import java.net.InetSocketAddress;
import java.util.List;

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

    /** Tab-completion for /lockip remove: the numbers and IPs of the caller's own name. */
    private static final Suggester OWN_IPS = c -> {
        var wm = IPWLMod.getWhitelistManager();
        List<String> out = new ArrayList<>();
        if (wm != null && c.source().getEntity() instanceof ServerPlayer p) {
            List<String> ips = wm.getPlayerIpList(p.getGameProfile().name());
            for (int i = 0; i < ips.size(); i++) out.add(String.valueOf(i + 1));
            out.addAll(ips);
        }
        return out;
    };

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("lockip")
            .executes(PlayerCommands::lockIp)
            .then(Commands.literal("list")
                .executes(PlayerCommands::listIps))
            .then(Commands.literal("add")
                .then(Commands.argument("ip", Cmd.word())
                    .executes(PlayerCommands::addIp)))
            .then(Commands.literal("remove")
                .then(Commands.argument("ip", Cmd.word()).suggests(Cmd.provider(OWN_IPS))
                    .executes(PlayerCommands::removeIp))));

        dispatcher.register(Commands.literal("senha")
            .executes(PlayerCommands::password));

        dispatcher.register(Commands.literal("lockmsg")
            .executes(PlayerCommands::showMessage)
            .then(Commands.literal("clear")
                .executes(PlayerCommands::clearMessage))
            .then(Commands.argument("text", Cmd.greedy())
                .executes(PlayerCommands::setMessage)));
    }

    // -------------------------------------------------------------------------

    private static int password(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            IPWLMod.sendFeedback(source, "Only players can use this command.");
            return 0;
        }
        if (!PasswordFlow.maySetPassword(player)) {
            IPWLMod.sendFeedback(source, IPWLMessages.get("ipwl.password.not_locked"));
            return 0;
        }
        PasswordFlow.openSetScreen(player, null);
        return 1;
    }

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
        if (blocked(source, player)) return 0;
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

    /** Visitor IPs may be using someone else's account, so they cannot change anything about it. */
    private static boolean blocked(CommandSourceStack source, ServerPlayer player) {
        if (!Visitors.isVisitorIp(ipOf(player))) return false;
        IPWLMod.sendFeedback(source, IPWLMessages.get("ipwl.visitor.no_account"));
        return true;
    }

    private static ServerPlayer playerOrNull(CommandSourceStack source) {
        if (source.getEntity() instanceof ServerPlayer player) return blocked(source, player) ? null : player;
        IPWLMod.sendFeedback(source, "Only players can use this command.");
        return null;
    }

    private static int listIps(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = playerOrNull(ctx.getSource());
        if (player == null) return 0;
        String name = player.getGameProfile().name();
        var wm = IPWLMod.getWhitelistManager();
        if (!wm.hasPlayer(name)) {
            IPWLMod.sendFeedback(ctx.getSource(), IPWLMessages.get("ipwl.lockip.list_none"));
            return 0;
        }
        IPWLMod.sendFeedback(ctx.getSource(), IPWLMessages.fmt("ipwl.lockip.list_header", name));
        int n = 1;
        for (String ip : wm.getPlayerIpList(name)) {
            String shown = ip.equals("*") ? "* (any IP)" : ip;
            IPWLMod.sendFeedback(ctx.getSource(), IPWLMessages.fmt("ipwl.cmd.whitelist_ip_line", n++, shown));
        }
        return 1;
    }

    private static int addIp(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = playerOrNull(ctx.getSource());
        if (player == null) return 0;
        String name = player.getGameProfile().name();
        SelfIpOutcome out = IPWLMod.getWhitelistManager()
                .selfAddIp(name, Cmd.getString(ctx, "ip"));
        IPWLMod.sendFeedback(ctx.getSource(), IPWLMessages.fmt(selfIpKey(out.result()), name, out.ip()));
        return out.result() == SelfIpResult.ADDED ? 1 : 0;
    }

    private static int removeIp(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = playerOrNull(ctx.getSource());
        if (player == null) return 0;
        String name = player.getGameProfile().name();
        SelfIpOutcome out = IPWLMod.getWhitelistManager()
                .selfRemoveIp(name, ipOf(player), Cmd.getString(ctx, "ip"));
        IPWLMod.sendFeedback(ctx.getSource(), IPWLMessages.fmt(selfIpKey(out.result()), name, out.ip()));
        return out.result() == SelfIpResult.REMOVED ? 1 : 0;
    }

    private static String selfIpKey(SelfIpResult result) {
        return switch (result) {
            case ADDED           -> "ipwl.lockip.ip_added";
            case REMOVED         -> "ipwl.lockip.ip_removed";
            case NOT_LOCKED      -> "ipwl.lockip.ip_not_locked";
            case HAS_ANY         -> "ipwl.lockip.ip_has_any";
            case INVALID_IP      -> "ipwl.lockip.ip_invalid";
            case OUT_OF_RANGE    -> "ipwl.lockip.ip_out_of_range";
            case ALREADY_THERE   -> "ipwl.lockip.ip_already";
            case IP_FULL         -> "ipwl.lockip.ip_full";
            case TOO_MANY_IPS    -> "ipwl.lockip.ip_too_many";
            case NOT_FOUND       -> "ipwl.lockip.ip_not_found";
            case IS_CURRENT_IP   -> "ipwl.lockip.ip_current";
            case LAST_IP         -> "ipwl.lockip.ip_last";
            case PROTECTED_ENTRY -> "ipwl.lockip.ip_protected";
            case DISABLED        -> "ipwl.lockip.disabled";
        };
    }

    /** Returns the caller's name if /lockmsg may be used, otherwise tells why and returns null. */
    private static String messageOwner(CommandSourceStack source) {
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            IPWLMod.sendFeedback(source, "Only players can use this command.");
            return null;
        }
        if (blocked(source, player)) return null;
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
        String stored = PlayerMessages.set(name, Cmd.getString(ctx, "text"));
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
