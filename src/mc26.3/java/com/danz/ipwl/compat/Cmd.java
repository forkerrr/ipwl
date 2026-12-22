package com.danz.ipwl.compat;

import com.danz.ipwl.IPWLMod;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;

import java.util.function.Predicate;

/**
 * Minecraft 26.1 - 26.3: plain Brigadier. Everything that differs between Minecraft versions in the
 * command layer goes through this class; the other versions have their own copy in src/mc&lt;version&gt;.
 */
public final class Cmd {
    private Cmd() { }

    public static ArgumentType<String>  word()                { return StringArgumentType.word(); }
    public static ArgumentType<String>  string()              { return StringArgumentType.string(); }
    public static ArgumentType<String>  greedy()              { return StringArgumentType.greedyString(); }
    public static ArgumentType<Integer> integer(int min, int max) { return IntegerArgumentType.integer(min, max); }

    public static String getString(CommandContext<CommandSourceStack> ctx, String name)  { return StringArgumentType.getString(ctx, name); }
    public static int    getInteger(CommandContext<CommandSourceStack> ctx, String name) { return IntegerArgumentType.getInteger(ctx, name); }

    /** For {@code .requires(...)}: OP or IPWL admin (the console always passes). */
    public static Predicate<CommandSourceStack> admin() { return IPWLMod::hasPermission; }

    /** True when the player is a server operator. */
    public static boolean isOp(CommandSourceStack source) {
        var server = source.getServer();
        return server != null && source.getEntity() instanceof ServerPlayer p
                && server.getPlayerList().isOp(p.nameAndId());
    }

    public static SuggestionProvider<CommandSourceStack> provider(Suggester s) {
        return (ctx, builder) -> {
            String prefix = builder.getRemainingLowerCase();
            SuggestCtx sc = new SuggestCtx(ctx.getSource(), name -> {
                try { return StringArgumentType.getString(ctx, name); } catch (Exception e) { return null; }
            });
            for (String candidate : s.suggest(sc)) {
                if (candidate.toLowerCase().startsWith(prefix)) builder.suggest(candidate);
            }
            return builder.buildFuture();
        };
    }
}
