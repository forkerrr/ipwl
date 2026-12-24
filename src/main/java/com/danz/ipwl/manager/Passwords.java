package com.danz.ipwl.manager;

import com.danz.ipwl.IPWLMod;
import com.google.gson.*;
import net.fabricmc.loader.api.FabricLoader;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Passwords that let a locked name join from a new IP. Only salted PBKDF2 hashes are stored,
 * in {@code config/ipwl-passwords.json}. Wrong guesses are counted per IP (never per name, so
 * nobody can lock the real owner out by guessing).
 */
public final class Passwords {

    public static final int MIN_LENGTH = 4;
    public static final int MAX_LENGTH = 64;
    private static final int ITERATIONS = 120_000;

    private record Entry(String salt, String hash, int iterations) {}
    private static final class Guesses { int count; long lockedUntil; long last; }

    private static final Map<String, Entry> passwords = new ConcurrentHashMap<>();
    private static final Map<String, Guesses> guesses = new ConcurrentHashMap<>();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static boolean loadFailed = false;

    private Passwords() {}

    private static File file() {
        return FabricLoader.getInstance().getConfigDir().resolve("ipwl-passwords.json").toFile();
    }

    private static String key(String username) { return username.trim().toLowerCase(Locale.ROOT); }

    public static synchronized void load() {
        passwords.clear();
        loadFailed = false;
        File f = file();
        if (!f.exists()) return;
        try (Reader r = new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8)) {
            for (Map.Entry<String, JsonElement> e : JsonParser.parseReader(r).getAsJsonObject().entrySet()) {
                JsonObject o = e.getValue().getAsJsonObject();
                passwords.put(e.getKey(), new Entry(o.get("salt").getAsString(),
                        o.get("hash").getAsString(), o.get("iterations").getAsInt()));
            }
        } catch (Exception e) {
            // Fails closed (nobody gets in by password) and the file is never overwritten
            passwords.clear();
            loadFailed = true;
            IPWLMod.LOGGER.error("[IPWL] Failed to load passwords: {}", e.getMessage());
        }
    }

    public static boolean has(String username) { return passwords.containsKey(key(username)); }

    public static boolean validLength(String password) {
        return password != null && password.length() >= MIN_LENGTH && password.length() <= MAX_LENGTH;
    }

    public static synchronized boolean set(String username, String password) {
        if (loadFailed || !validLength(password)) return false;
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        passwords.put(key(username), new Entry(Base64.getEncoder().encodeToString(salt),
                Base64.getEncoder().encodeToString(hash(password, salt, ITERATIONS)), ITERATIONS));
        save();
        return true;
    }

    public static boolean matches(String username, String password) {
        Entry e = passwords.get(key(username));
        if (e == null || !validLength(password)) return false;
        byte[] expected = Base64.getDecoder().decode(e.hash());
        return MessageDigest.isEqual(expected, hash(password, Base64.getDecoder().decode(e.salt()), e.iterations()));
    }

    public static synchronized boolean reset(String username) {
        if (passwords.remove(key(username)) == null) return false;
        save();
        return true;
    }

    public static Set<String> names() { return new TreeSet<>(passwords.keySet()); }

    // --- Wrong guesses -----------------------------------------------------

    public static synchronized boolean isLocked(String ip) {
        Guesses g = guesses.get(ip);
        return g != null && g.lockedUntil > System.currentTimeMillis();
    }

    /** Whole minutes left on the lock, rounded up; 0 when the IP is not locked. */
    public static synchronized long minutesLeft(String ip) {
        Guesses g = guesses.get(ip);
        long left = g == null ? 0 : g.lockedUntil - System.currentTimeMillis();
        return left <= 0 ? 0 : (left + 59_999L) / 60_000L;
    }

    /** Counts a wrong guess and returns how many are left; 0 means the IP is now locked. */
    public static synchronized int recordWrong(String ip, int maxAttempts, int lockMinutes) {
        long now = System.currentTimeMillis();
        long window = Math.max(1, lockMinutes) * 60_000L;
        Guesses g = guesses.computeIfAbsent(ip, k -> new Guesses());
        if (now - g.last > window) g.count = 0;
        g.last = now;
        g.count++;
        int left = Math.max(1, maxAttempts) - g.count;
        if (left > 0) return left;
        g.count = 0;
        g.lockedUntil = now + window;
        return 0;
    }

    public static synchronized void clearGuesses(String ip) { guesses.remove(ip); }

    private static byte[] hash(String password, byte[] salt, int iterations) {
        try {
            PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, iterations, 256);
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void save() {
        try {
            File f = file();
            File parent = f.getAbsoluteFile().getParentFile();
            if (parent != null) parent.mkdirs();
            JsonObject root = new JsonObject();
            new TreeMap<>(passwords).forEach((name, e) -> {
                JsonObject o = new JsonObject();
                o.addProperty("salt", e.salt());
                o.addProperty("hash", e.hash());
                o.addProperty("iterations", e.iterations());
                root.add(name, o);
            });
            try (Writer w = new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8)) {
                GSON.toJson(root, w);
            }
        } catch (Exception e) {
            IPWLMod.LOGGER.error("[IPWL] Failed to save passwords: {}", e.getMessage());
        }
    }
}
