package com.danz.ipwl.compat;

import net.minecraft.commands.CommandSourceStack;

import java.util.function.Function;

/** What a {@link Suggester} may look at: who is typing and the arguments typed so far. */
public final class SuggestCtx {
    private final CommandSourceStack source;
    private final Function<String, String> args;

    public SuggestCtx(CommandSourceStack source, Function<String, String> args) {
        this.source = source;
        this.args = args;
    }

    public CommandSourceStack source() { return source; }

    /** A string argument typed earlier in the command, or null if it is not there (yet). */
    public String arg(String name) { return args.apply(name); }
}
