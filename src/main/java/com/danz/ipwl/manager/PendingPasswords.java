package com.danz.ipwl.manager;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Logins that were let through the login phase only to answer the password screen.
 * The entry stays until the right password is given, so every other path fails closed:
 * the IP is not on the list, and the join verification kicks such a player.
 */
public final class PendingPasswords {

    private static final long EXPIRY_MS = 10 * 60_000L;
    private static final Map<String, Long> pending = new ConcurrentHashMap<>();

    private PendingPasswords() {}

    private static String key(String username, String ip) {
        return username.trim().toLowerCase(java.util.Locale.ROOT) + "|" + ip;
    }

    public static void add(String username, String ip) {
        pending.put(key(username, ip), System.currentTimeMillis() + EXPIRY_MS);
    }

    public static boolean contains(String username, String ip) {
        Long until = pending.get(key(username, ip));
        return until != null && until > System.currentTimeMillis();
    }

    public static void remove(String username, String ip) { pending.remove(key(username, ip)); }
}
