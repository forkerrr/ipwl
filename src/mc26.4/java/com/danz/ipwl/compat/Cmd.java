package com.danz.ipwl.compat;

import com.danz.ipwl.IPWLMod;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.synchronization.SuggestionProviders;
import net.minecraft.server.level.ServerPlayer;

/**
 * Minecraft 26.4 / 26.4.1.
 *
 * !! UNVERIFIED !! This file was written from the Fabric "Minecraft 26.4" blog post without being
 * compiled against 26.4. Package and method names below are the best guess; the first build on
 * GitHub Actions will show which ones need adjusting. Nothing outside this file should need to change.
 *
 * Changes from 26.3 (per the blog): Brigadier argument types are replaced by Minecraft's own
 * (StringArgument, IntegerArgument), `requires` takes a PermissionProviderCheck, and server-only
 * suggestions go through SuggestionProviders.serverOnly.
 */
public final class Cmd {
    private Cmd() { }

    public static net.minecraft.commands.arguments.StringArgument  word()   { return net.minecraft.commands.arguments.StringArgument.word(); }
    public static net.minecraft.commands.arguments.StringArgument  string() { return net.minecraft.commands.arguments.StringArgument.string(); }
    public static net.minecraft.commands.arguments.StringArgument  greedy() { return net.minecraft.commands.arguments.StringArgument.greedyString(); }
    public static net.minecraft.commands.arguments.IntegerArgument integer(int min, int max) {
        return net.minecraft.commands.arguments.IntegerArgument.integer(min, max);
    }

    public static String getString(CommandContext<CommandSourceStack> ctx, String name) {
        return net.minecraft.commands.arguments.StringArgument.getString(ctx, name);
    }
    public static int getInteger(CommandContext<CommandSourceStack> ctx, String name) {
        return net.minecraft.commands.arguments.IntegerArgument.getInteger(ctx, name);
    }

    /** For {@code .requires(...)}: OP or IPWL admin (the console always passes). */
    public static net.minecraft.server.permissions.PermissionProviderCheck<CommandSourceStack> admin() {
        return IPWLMod::hasPermission;
    }

    /** True when the player is a server operator. */
    public static boolean isOp(CommandSourceStack source) {
        var server = source.getServer();
        return server != null && source.getEntity() instanceof ServerPlayer p
                && server.getPlayerList().isOp(p.nameAndId());
    }

    public static SuggestionProvider<CommandSourceStack> provider(Suggester s) {
        return SuggestionProviders.serverOnly((ctx, builder) -> {
            String prefix = builder.getRemainingLowerCase();
            SuggestCtx sc = new SuggestCtx(ctx.getSource(), name -> {
                try { return net.minecraft.commands.arguments.StringArgument.getString(ctx, name); } catch (Exception e) { return null; }
            });
            for (String candidate : s.suggest(sc)) {
                if (candidate.toLowerCase().startsWith(prefix)) builder.suggest(candidate);
            }
            return builder.buildFuture();
        });
    }
}
