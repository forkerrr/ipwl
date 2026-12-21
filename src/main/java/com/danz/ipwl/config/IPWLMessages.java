package com.danz.ipwl.config;

import com.danz.ipwl.IPWLMod;
import com.google.gson.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * Loads and caches all user-facing strings from {@code config/ipwl-lang.json}.
 * Falls back to the built-in {@code lang/en_us.json} (jar resource) if the
 * external file does not exist or a key is missing.
 *
 * <p>Usage: {@code IPWLMessages.get("ipwl.disconnect.not_whitelisted")}
 * or with format args: {@code IPWLMessages.fmt("ipwl.cmd.add_ip", player, ip)}
 */
public final class IPWLMessages {

    private static final File OVERRIDE_FILE = new File("config/ipwl-lang.json");
    private static final String BUILTIN_RESOURCE = "/lang/en_us.json";

    private static Map<String, String> builtIn  = new HashMap<>();
    private static Map<String, String> overrides = new HashMap<>();

    static {
        reload();
    }

    private IPWLMessages() {}

    /** Reload both the built-in defaults and the server-owner override file. */
    public static void reload() {
        builtIn  = loadResource(BUILTIN_RESOURCE);
        overrides = loadFile(OVERRIDE_FILE);
    }

    /**
     * Return the message for {@code key}, preferring any server-owner override.
     * Returns the raw key string if not found anywhere (so nothing is silently swallowed).
     */
    public static String get(String key) {
        if (overrides.containsKey(key)) return overrides.get(key);
        if (builtIn.containsKey(key))   return builtIn.get(key);
        IPWLMod.LOGGER.warn("[IPWL] Missing lang key: {}", key);
        return key;
    }

    /**
     * Convenience: {@code String.format(get(key), args)}.
     */
    public static String fmt(String key, Object... args) {
        try {
            return String.format(get(key), args);
        } catch (java.util.IllegalFormatException e) {
            // A bad override must never break a login: fall back to the built-in text.
            String def = builtIn.get(key);
            if (def == null) return get(key);
            try { return String.format(def, args); } catch (Exception e2) { return def; }
        }
    }

    // -------------------------------------------------------------------------
    // Live editing (/ipwl msg ...)
    // -------------------------------------------------------------------------

    /** All known message keys, sorted. */
    public static java.util.Set<String> keys() { return new java.util.TreeSet<>(builtIn.keySet()); }

    public static String getDefault(String key) { return builtIn.get(key); }

    public static boolean isOverridden(String key) { return overrides.containsKey(key); }

    public static java.util.Map<String, String> getOverrides() { return new java.util.TreeMap<>(overrides); }

    /**
     * Overrides one message and saves it to config/ipwl-lang.json. {@code &c}-style codes become
     * colors. Returns null on success, otherwise an error text.
     */
    public static synchronized String set(String key, String text) {
        String def = builtIn.get(key);
        if (def == null) return "Unknown message key: " + key;
        String colored = text.replaceAll("&([0-9a-fk-orA-FK-OR])", "\u00a7$1");

        // Reject texts that cannot be formatted with the arguments the built-in text expects.
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("%(?:\\d+\\$)?[sd]").matcher(def);
        int needed = 0;
        while (m.find()) needed++;
        Object[] dummy = new Object[needed];
        java.util.Arrays.fill(dummy, 1);
        try {
            String.format(colored, dummy);
        } catch (java.util.IllegalFormatException e) {
            return "Invalid text: use %s only where the default has it, and %% for a literal percent sign";
        }
        overrides.put(key, colored);
        writeOverrides();
        return null;
    }

    /** Removes an override and goes back to the built-in text. */
    public static synchronized boolean reset(String key) {
        boolean had = overrides.remove(key) != null;
        if (had) writeOverrides();
        return had;
    }

    private static void writeOverrides() {
        try {
            File parent = OVERRIDE_FILE.getAbsoluteFile().getParentFile();
            if (parent != null) parent.mkdirs();
            JsonObject obj = new JsonObject();
            new java.util.TreeMap<>(overrides).forEach(obj::addProperty);
            try (Writer w = new OutputStreamWriter(new FileOutputStream(OVERRIDE_FILE), StandardCharsets.UTF_8)) {
                new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(obj, w);
            }
        } catch (Exception e) {
            IPWLMod.LOGGER.error("[IPWL] Failed to save lang override file: {}", e.getMessage());
        }
    }

    // -------------------------------------------------------------------------

    private static Map<String, String> loadResource(String path) {
        Map<String, String> map = new HashMap<>();
        try (InputStream in = IPWLMessages.class.getResourceAsStream(path)) {
            if (in == null) {
                IPWLMod.LOGGER.error("[IPWL] Built-in lang resource not found: {}", path);
                return map;
            }
            return parseJson(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (Exception e) {
            IPWLMod.LOGGER.error("[IPWL] Failed to load built-in lang: {}", e.getMessage());
            return map;
        }
    }

    private static Map<String, String> loadFile(File file) {
        if (!file.exists()) return new HashMap<>();
        try (FileReader reader = new FileReader(file, StandardCharsets.UTF_8)) {
            return parseJson(reader);
        } catch (Exception e) {
            IPWLMod.LOGGER.error("[IPWL] Failed to load lang override file: {}", e.getMessage());
            return new HashMap<>();
        }
    }

    private static Map<String, String> parseJson(Reader reader) {
        Map<String, String> map = new HashMap<>();
        JsonObject obj = JsonParser.parseReader(reader).getAsJsonObject();
        for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
            map.put(entry.getKey(), entry.getValue().getAsString());
        }
        return map;
    }
}