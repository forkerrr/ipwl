package com.danz.ipwl.commands;

import com.danz.ipwl.IPWLMod;
import com.danz.ipwl.config.IPWLMessages;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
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

    private static final SuggestionProvider<CommandSourceStack> OPTION_NAMES = (ctx, builder) -> {
        var cfg = IPWLMod.getConfig();
        if (cfg != null) {
            String prefix = builder.getRemainingLowerCase();
            for (String name : cfg.describeOptions().keySet()) {
                if (name.toLowerCase().startsWith(prefix)) builder.suggest(name);
            }
        }
        return builder.buildFuture();
    };

    private static final SuggestionProvider<CommandSourceStack> OPTION_VALUES = (ctx, builder) -> {
        var cfg = IPWLMod.getConfig();
        if (cfg != null) {
            try {
                String option = StringArgumentType.getString(ctx, "option");
                for (Map.Entry<String, String> e : cfg.describeOptions().entrySet()) {
                    if (!e.getKey().equalsIgnoreCase(option)) continue;
                    if (e.getValue().equals("true") || e.getValue().equals("false")) {
                        builder.suggest("true");
                        builder.suggest("false");
                    } else {
                        builder.suggest(e.getValue());
                    }
                }
            } catch (Exception ignored) { }
        }
        return builder.buildFuture();
    };

    private static final SuggestionProvider<CommandSourceStack> MESSAGE_KEYS = (ctx, builder) -> {
        String prefix = builder.getRemainingLowerCase();
        for (String key : IPWLMessages.keys()) {
            if (key.toLowerCase().startsWith(prefix)) builder.suggest(key);
        }
        return builder.buildFuture();
    };

    private static final SuggestionProvider<CommandSourceStack> RANGES = (ctx, builder) -> {
        var cfg = IPWLMod.getConfig();
        if (cfg != null) {
            String prefix = builder.getRemainingLowerCase();
            for (String range : cfg.getAutoLearnRanges()) {
                if (range.toLowerCase().startsWith(prefix)) builder.suggest(range);
            }
        }
        return builder.buildFuture();
    };

    // --- Registration -----------------------------------------------------------

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        // Same literal as WhitelistCommands: Brigadier merges the sub-commands into /ipwl.
        dispatcher.register(Commands.literal("ipwl")
            .requires(IPWLMod::hasPermission)

            // /ipwl config  |  /ipwl config <option>  |  /ipwl config <option> <value>
            .then(Commands.literal("config")
                .executes(ConfigCommands::listOptions)
                .then(Commands.argument("option", StringArgumentType.word()).suggests(OPTION_NAMES)
                    .executes(ConfigCommands::showOption)
                    .then(Commands.argument("value", StringArgumentType.word()).suggests(OPTION_VALUES)
                        .executes(ConfigCommands::setOption))))

            // /ipwl range list | add <cidr> | remove <cidr>
            .then(Commands.literal("range")
                .then(Commands.literal("list")
                    .executes(ConfigCommands::listRanges))
                .then(Commands.literal("add")
                    .then(Commands.argument("cidr", StringArgumentType.greedyString())
                        .executes(ConfigCommands::addRange)))
                .then(Commands.literal("remove")
                    .then(Commands.argument("cidr", StringArgumentType.greedyString()).suggests(RANGES)
                        .executes(ConfigCommands::removeRange))))

            // /ipwl msg list | show <key> | set <key> <text> | reset <key>
            .then(Commands.literal("msg")
                .then(Commands.literal("list")
                    .executes(ConfigCommands::listMessages))
                .then(Commands.literal("show")
                    .then(Commands.argument("key", StringArgumentType.word()).suggests(MESSAGE_KEYS)
                        .executes(ConfigCommands::showMessage)))
                .then(Commands.literal("set")
                    .then(Commands.argument("key", StringArgumentType.word()).suggests(MESSAGE_KEYS)
                        .then(Commands.argument("text", StringArgumentType.greedyString())
                            .executes(ConfigCommands::setMessage))))
                .then(Commands.literal("reset")
                    .then(Commands.argument("key", StringArgumentType.word()).suggests(MESSAGE_KEYS)
                        .executes(ConfigCommands::resetMessage))))
        );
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
        String option = StringArgumentType.getString(ctx, "option");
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
        String option = StringArgumentType.getString(ctx, "option");
        String value = StringArgumentType.getString(ctx, "value");
        String error = IPWLMod.getConfig().setOption(option, value);
        if (error != null) {
            say(ctx, "Could not change " + option + ": " + error);
            return 0;
        }
        say(ctx, option + " = " + value + "  (applied, no restart needed)");
        return 1;
    }

    // --- /ipwl range ------------------------------------------------------------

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
        String range = StringArgumentType.getString(ctx, "cidr").trim();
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
        String range = StringArgumentType.getString(ctx, "cidr").trim();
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
        String key = StringArgumentType.getString(ctx, "key");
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
        String key = StringArgumentType.getString(ctx, "key");
        String text = StringArgumentType.getString(ctx, "text");
        String error = IPWLMessages.set(key, text);
        if (error != null) {
            say(ctx, error);
            return 0;
        }
        say(ctx, key + " = " + IPWLMessages.get(key) + "  (applied, no restart needed)");
        return 1;
    }

    private static int resetMessage(CommandContext<CommandSourceStack> ctx) {
        String key = StringArgumentType.getString(ctx, "key");
        if (IPWLMessages.getDefault(key) == null) {
            say(ctx, "Unknown message key: " + key);
            return 0;
        }
        say(ctx, IPWLMessages.reset(key) ? key + " is back to the default." : key + " was not customized.");
        return 1;
    }
}
