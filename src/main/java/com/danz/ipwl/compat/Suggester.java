package com.danz.ipwl.compat;

import java.util.List;

/**
 * Version-neutral tab-completion: returns every candidate, the per-version layer filters them by
 * what the player already typed and turns them into whatever the Minecraft version needs.
 */
@FunctionalInterface
public interface Suggester {
    List<String> suggest(SuggestCtx ctx);
}
