package com.danz.ipwl.commands;

import com.danz.ipwl.manager.Approvals;
import com.danz.ipwl.manager.Passwords;
import com.danz.ipwl.manager.Visitors;
import net.minecraft.network.chat.Component;
import java.util.List;
import java.util.ArrayList;
import com.danz.ipwl.IPWLMod;
import com.danz.ipwl.config.IPWLMessages;
import com.danz.ipwl.manager.BlockLog;
import com.danz.ipwl.compat.Cmd;
import com.danz.ipwl.compat.Suggester;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

import java.util.Map;

/**
 * Admin commands (OP or IPWL admin) to change the mod WITHOUT restarting the server.
 * They are added under the existing {@code /ipwl} command:
 * <ul>
 *   <li>{@code /ipwl config [option] [value]} - show or change simple options</li>
 *   <li>{@code /ipwl range list|add|remove <cidr>} - trusted ranges (autoLearnRanges)</li>
 *   <li>{@code /ipwl msg list|show|set|reset ...} - customize every message, including the kick text</li>
 * </ul>
 */
public final class ConfigCommands {

    private ConfigCommands() {}

    // --- Tab-completion ---------------------------------------------------------

    private static final Suggester OPTION_NAMES = c -> {
        var cfg = IPWLMod.getConfig();
        return cfg == null ? List.of() : new ArrayList<>(cfg.describeOptions().keySet());
    };

    private static final Suggester OPTION_VALUES = c -> {
        var cfg = IPWLMod.getConfig();
        String option = c.arg("option");
        List<String> out = new ArrayList<>();
        if (cfg != null && option != null) {
            for (Map.Entry<String, String> e : cfg.describeOptions().entrySet()) {
                if (!e.getKey().equalsIgnoreCase(option)) continue;
                if (e.getValue().equals("true") || e.getValue().equals("false")) {
                    out.add("true"); out.add("false");
                } else {
                    out.add(e.getValue());
                }
            }
        }
        return out;
    };

    private static final Suggester MESSAGE_KEYS = c -> new ArrayList<>(IPWLMessages.keys());

    private static final Suggester RANGES = c -> {
        var cfg = IPWLMod.getConfig();
        return cfg == null ? List.of() : new ArrayList<>(cfg.getAutoLearnRanges());
    };

    private static final Suggester ONLINE_NAMES = c -> {
        var server = IPWLMod.getServer();
        List<String> out = new ArrayList<>();
        if (server != null) server.getPlayerList().getPlayers().forEach(p -> out.add(p.getGameProfile().name()));
        return out;
    };

    private static final Suggester APPROVED_NAMES = c -> new ArrayList<>(Approvals.all().keySet());

    private static final Suggester PASSWORD_NAMES = c -> new ArrayList<>(Passwords.names());

    // --- Registration -----------------------------------------------------------

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        // Same literal as WhitelistCommands: Brigadier merges the sub-commands into /ipwl.
        dispatcher.register(Commands.literal("ipwl")
            .requires(Cmd.admin())

            // /ipwl visitorip add|remove <ip>  |  list
            .then(Commands.literal("visitorip")
                .then(Commands.literal("list").executes(ConfigCommands::listVisitorIps))
                .then(Commands.literal("add")
                    .then(Commands.argument("ip", Cmd.greedy()).executes(ConfigCommands::addVisitorIp)))
                .then(Commands.literal("remove")
                    .then(Commands.argument("ip", Cmd.greedy()).executes(ConfigCommands::removeVisitorIp))))

            // /ipwl config  |  /ipwl config <option>  |  /ipwl config <option> <value>
            .then(Commands.literal("config")
                .executes(ConfigCommands::listOptions)
                .then(Commands.argument("option", Cmd.word()).suggests(Cmd.provider(OPTION_NAMES))
                    .executes(ConfigCommands::showOption)
                    .then(Commands.argument("value", Cmd.word()).suggests(Cmd.provider(OPTION_VALUES))
                        .executes(ConfigCommands::setOption))))

            // /ipwl blocked [count]  - the latest blocked attempts (also saved in config/ipwl_blocked.log)
            .then(Commands.literal("blocked")
                .executes(ctx -> showBlocked(ctx, 10))
                .then(Commands.argument("count", Cmd.integer(1, 50))
                    .executes(ctx -> showBlocked(ctx, Cmd.getInteger(ctx, "count")))))

            // /ipwl approve <player> [ip]  |  unapprove <player>  |  approved   (visitor mode)
            .then(Commands.literal("approve")
                .then(Commands.argument("player", Cmd.word()).suggests(Cmd.provider(ONLINE_NAMES))
                    .executes(ctx -> approve(ctx, null))
                    .then(Commands.argument("ip", Cmd.greedy())
                        .executes(ctx -> approve(ctx, Cmd.getString(ctx, "ip").trim())))))
            .then(Commands.literal("unapprove")
                .then(Commands.argument("player", Cmd.word()).suggests(Cmd.provider(APPROVED_NAMES))
                    .executes(ConfigCommands::unapprove)))
            .then(Commands.literal("approved")
                .executes(ConfigCommands::listApproved))

            // /ipwl password reset <player> | list
            .then(Commands.literal("password")
                .then(Commands.literal("list")
                    .executes(ctx -> {
                        IPWLMod.sendFeedback(ctx.getSource(), "[IPWL] Players with a password: "
                                + String.join(", ", Passwords.names()));
                        return 1;
                    }))
                .then(Commands.literal("reset")
                    .then(Commands.argument("player", Cmd.word()).suggests(Cmd.provider(PASSWORD_NAMES))
                        .executes(ctx -> {
                            String name = Cmd.getString(ctx, "player");
                            boolean had = Passwords.reset(name);
                            IPWLMod.sendFeedback(ctx.getSource(), had ? "[IPWL] Password of " + name + " removed"
                                    : "[IPWL] " + name + " has no password");
                            return had ? 1 : 0;
                        }))))

            // /ipwl range list | add <cidr> | remove <cidr>
            .then(Commands.literal("range")
                .then(Commands.literal("list")
                    .executes(ConfigCommands::listRanges))
                .then(Commands.literal("add")
                    .then(Commands.argument("cidr", Cmd.greedy())
                        .executes(ConfigCommands::addRange)))
                .then(Commands.literal("remove")
                    .then(Commands.argument("cidr", Cmd.greedy()).suggests(Cmd.provider(RANGES))
                        .executes(ConfigCommands::removeRange))))

            // /ipwl msg list | show <key> | set <key> <text> | reset <key>
            .then(Commands.literal("msg")
                .then(Commands.literal("list")
                    .executes(ConfigCommands::listMessages))
                .then(Commands.literal("show")
                    .then(Commands.argument("key", Cmd.word()).suggests(Cmd.provider(MESSAGE_KEYS))
                        .executes(ConfigCommands::showMessage)))
                .then(Commands.literal("set")
                    .then(Commands.argument("key", Cmd.word()).suggests(Cmd.provider(MESSAGE_KEYS))
                        .then(Commands.argument("text", Cmd.greedy())
                            .executes(ConfigCommands::setMessage))))
                .then(Commands.literal("reset")
                    .then(Commands.argument("key", Cmd.word()).suggests(Cmd.provider(MESSAGE_KEYS))
                        .executes(ConfigCommands::resetMessage))))
        );
    }

    // --- Visitor mode approvals -------------------------------------------------

    private static int approve(CommandContext<CommandSourceStack> ctx, String ip) {
        String name = Cmd.getString(ctx, "player");
        var server = IPWLMod.getServer();
        var online = server == null ? null : server.getPlayerList().getPlayerByName(name);
        if (ip == null) {
            if (online == null) {
                IPWLMod.sendFeedback(ctx.getSource(), "[IPWL] " + name + " is not online. Use: /ipwl approve " + name + " <ip>");
                return 0;
            }
            ip = Visitors.ipOf(online);
        }
        if (!Approvals.isValidIp(ip)) {
            IPWLMod.sendFeedback(ctx.getSource(), "[IPWL] Not a valid IP: " + ip);
            return 0;
        }
        Approvals.add(name, ip);
        IPWLMod.sendFeedback(ctx.getSource(), "[IPWL] Approved " + name + " from " + ip);
        if (online != null && !Visitors.isVisitor(online)) {
            online.sendSystemMessage(Component.literal(IPWLMessages.get("ipwl.visitor.approved")));
        }
        return 1;
    }

    private static int unapprove(CommandContext<CommandSourceStack> ctx) {
        String name = Cmd.getString(ctx, "player");
        boolean had = Approvals.remove(name);
        IPWLMod.sendFeedback(ctx.getSource(), had ? "[IPWL] " + name + " is no longer approved"
                : "[IPWL] " + name + " was not approved");
        return had ? 1 : 0;
    }

    private static int listApproved(CommandContext<CommandSourceStack> ctx) {
        var all = Approvals.all();
        IPWLMod.sendFeedback(ctx.getSource(), "[IPWL] Approved players: " + all.size()
                + (IPWLMod.getConfig().isVisitorMode() ? "" : "  (visitor mode is OFF)"));
        all.forEach((name, ips) -> IPWLMod.sendFeedback(ctx.getSource(), "  " + name + ": " + String.join(", ", ips)));
        return 1;
    }

    // --- /ipwl visitorip --------------------------------------------------------

    private static int addVisitorIp(CommandContext<CommandSourceStack> ctx) {
        String ip = Cmd.getString(ctx, "ip").trim();
        if (!Approvals.isValidIp(ip)) {
            say(ctx, "[IPWL] Not a valid IP: " + ip);
            return 0;
        }
        if (!IPWLMod.getConfig().addVisitorIp(ip)) {
            say(ctx, "[IPWL] " + ip + " is already a visitor IP");
            return 0;
        }
        say(ctx, "[IPWL] Anyone from " + ip + " is now a visitor");
        // An operator already online from that address would keep its commands
        for (var online : new ArrayList<>(ctx.getSource().getServer().getPlayerList().getPlayers())) {
            if (Visitors.isVisitorIp(Visitors.ipOf(online))
                    && IPWLMod.getWhitelistManager().isProtectedName(online.getGameProfile().name())) {
                online.connection.disconnect(Component.literal(IPWLMessages.get("ipwl.disconnect.visitor_admin")));
            }
        }
        return 1;
    }

    private static int removeVisitorIp(CommandContext<CommandSourceStack> ctx) {
        String ip = Cmd.getString(ctx, "ip").trim();
        boolean had = IPWLMod.getConfig().removeVisitorIp(ip);
        say(ctx, had ? "[IPWL] " + ip + " is no longer a visitor IP" : "[IPWL] " + ip + " was not on the list");
        return had ? 1 : 0;
    }

    private static int listVisitorIps(CommandContext<CommandSourceStack> ctx) {
        var ips = IPWLMod.getConfig().getVisitorIps();
        say(ctx, "[IPWL] Visitor IPs: " + (ips.isEmpty() ? "none" : String.join(", ", ips)));
        return 1;
    }

    // --- /ipwl config -----------------------------------------------------------

    private static void say(CommandContext<CommandSourceStack> ctx, String text) {
        IPWLMod.sendFeedback(ctx.getSource(), text);
    }

    private static int listOptions(CommandContext<CommandSourceStack> ctx) {
        say(ctx, "=== IPWL options  (/ipwl config <option> <value>) ===");
        for (Map.Entry<String, String> e : IPWLMod.getConfig().describeOptions().entrySet()) {
            say(ctx, "  " + e.getKey() + " = " + e.getValue());
        }
        return 1;
    }

    private static int showOption(CommandContext<CommandSourceStack> ctx) {
        String option = Cmd.getString(ctx, "option");
        for (Map.Entry<String, String> e : IPWLMod.getConfig().describeOptions().entrySet()) {
            if (e.getKey().equalsIgnoreCase(option)) {
                say(ctx, e.getKey() + " = " + e.getValue());
                return 1;
            }
        }
        say(ctx, "Unknown option: " + option + "  (see /ipwl config)");
        return 0;
    }

    private static int setOption(CommandContext<CommandSourceStack> ctx) {
        String option = Cmd.getString(ctx, "option");
        String value = Cmd.getString(ctx, "value");
        String error = IPWLMod.getConfig().setOption(option, value);
        if (error != null) {
            say(ctx, "Could not change " + option + ": " + error);
            return 0;
        }
        say(ctx, option + " = " + value + "  (applied, no restart needed)");
        return 1;
    }

    // --- /ipwl range ------------------------------------------------------------

    // --- /ipwl blocked ----------------------------------------------------------

    private static int showBlocked(CommandContext<CommandSourceStack> ctx, int count) {
        var entries = BlockLog.latest(count);
        if (entries.isEmpty()) {
            say(ctx, "No blocked attempts recorded yet.");
            return 1;
        }
        say(ctx, "=== Last " + entries.size() + " blocked attempts (newest first) ===");
        for (BlockLog.Entry e : entries) {
            say(ctx, "  " + e.time() + "  " + e.name() + " @ " + e.ip() + "  - " + e.reason());
        }
        say(ctx, "Full history: config/ipwl_blocked.log");
        return 1;
    }

    private static final java.util.regex.Pattern CIDR =
            java.util.regex.Pattern.compile("^[0-9a-fA-F:.]+(/\\d{1,3})?$");

    private static int listRanges(CommandContext<CommandSourceStack> ctx) {
        var ranges = new java.util.TreeSet<>(IPWLMod.getConfig().getAutoLearnRanges());
        if (ranges.isEmpty()) {
            say(ctx, "No trusted ranges set. Add one with /ipwl range add <cidr>");
        } else {
            say(ctx, "=== Trusted ranges ===");
            ranges.forEach(r -> say(ctx, "  " + r));
        }
        return 1;
    }

    private static int addRange(CommandContext<CommandSourceStack> ctx) {
        String range = Cmd.getString(ctx, "cidr").trim();
        if (!CIDR.matcher(range).matches()) {
            say(ctx, "Not a valid IP range. Example: 26.0.0.0/8");
            return 0;
        }
        say(ctx, IPWLMod.getConfig().addAutoLearnRange(range)
                ? "Added trusted range " + range
                : range + " was already in the list.");
        return 1;
    }

    private static int removeRange(CommandContext<CommandSourceStack> ctx) {
        String range = Cmd.getString(ctx, "cidr").trim();
        say(ctx, IPWLMod.getConfig().removeAutoLearnRange(range)
                ? "Removed trusted range " + range
                : range + " is not in the list.");
        return 1;
    }

    // --- /ipwl msg --------------------------------------------------------------

    private static int listMessages(CommandContext<CommandSourceStack> ctx) {
        var overrides = IPWLMessages.getOverrides();
        if (overrides.isEmpty()) {
            say(ctx, "No customized messages. Use /ipwl msg set <key> <text>  (Tab completes the keys).");
        } else {
            say(ctx, "=== Customized messages ===");
            overrides.forEach((k, v) -> say(ctx, "  " + k + " = " + v));
        }
        say(ctx, "Kick text for blocked players: ipwl.disconnect.not_whitelisted");
        return 1;
    }

    private static int showMessage(CommandContext<CommandSourceStack> ctx) {
        String key = Cmd.getString(ctx, "key");
        String def = IPWLMessages.getDefault(key);
        if (def == null) {
            say(ctx, "Unknown message key: " + key);
            return 0;
        }
        say(ctx, "Default: " + def);
        say(ctx, IPWLMessages.isOverridden(key) ? "Current : " + IPWLMessages.get(key) : "Current : (default)");
        return 1;
    }

    private static int setMessage(CommandContext<CommandSourceStack> ctx) {
        String key = Cmd.getString(ctx, "key");
        String text = Cmd.getString(ctx, "text");
        String error = IPWLMessages.set(key, text);
        if (error != null) {
            say(ctx, error);
            return 0;
        }
        say(ctx, key + " = " + IPWLMessages.get(key) + "  (applied, no restart needed)");
        return 1;
    }

    private static int resetMessage(CommandContext<CommandSourceStack> ctx) {
        String key = Cmd.getString(ctx, "key");
        if (IPWLMessages.getDefault(key) == null) {
            say(ctx, "Unknown message key: " + key);
            return 0;
        }
        say(ctx, IPWLMessages.reset(key) ? key + " is back to the default." : key + " was not customized.");
        return 1;
    }
}
