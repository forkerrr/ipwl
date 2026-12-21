package com.danz.ipwl.manager;

import com.danz.ipwl.IPWLMod;
import com.google.gson.*;
import net.fabricmc.loader.api.FabricLoader;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Text that a player picked (/lockmsg) to be shown to anyone who tries to join with
 * that player's name from an IP that is not allowed. Stored in
 * {@code config/ipwl_player_messages.json} (name in lower case -> text).
 */
public final class PlayerMessages {

    public static final int MAX_LENGTH = 100;

    private static final Map<String, String> messages = new ConcurrentHashMap<>();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private PlayerMessages() {}

    private static File file() {
        return FabricLoader.getInstance().getConfigDir().resolve("ipwl_player_messages.json").toFile();
    }

    public static synchronized void load() {
        messages.clear();
        File f = file();
        if (!f.exists()) return;
        try (Reader r = new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8)) {
            JsonObject obj = JsonParser.parseReader(r).getAsJsonObject();
            for (Map.Entry<String, JsonElement> e : obj.entrySet()) {
                messages.put(e.getKey().trim().toLowerCase(), e.getValue().getAsString());
            }
        } catch (Exception e) {
            IPWLMod.LOGGER.error("[IPWL] Failed to load player messages: {}", e.getMessage());
        }
    }

    /** The player's custom text, or null when none is set. */
    public static String get(String username) {
        return username == null ? null : messages.get(username.trim().toLowerCase());
    }

    /**
     * Stores a message ({@code &c}-style codes become colors, length is capped).
     * Returns the stored text, or null when the text was empty and the message was removed.
     */
    public static synchronized String set(String username, String raw) {
        String key = username.trim().toLowerCase();
        String clean = sanitize(raw);
        if (clean.isEmpty()) {
            messages.remove(key);
            save();
            return null;
        }
        messages.put(key, clean);
        save();
        return clean;
    }

    public static synchronized boolean clear(String username) {
        boolean had = messages.remove(username.trim().toLowerCase()) != null;
        if (had) save();
        return had;
    }

    private static String sanitize(String raw) {
        StringBuilder sb = new StringBuilder();
        for (char c : raw.toCharArray()) {
            if (c >= 0x20 && c != 0x7f) sb.append(c); // drop control characters
        }
        String s = sb.toString().trim();
        if (s.length() > MAX_LENGTH) s = s.substring(0, MAX_LENGTH);
        return s.replaceAll("&([0-9a-fk-orA-FK-OR])", "\u00a7$1");
    }

    private static void save() {
        try {
            File f = file();
            File parent = f.getAbsoluteFile().getParentFile();
            if (parent != null) parent.mkdirs();
            JsonObject obj = new JsonObject();
            new TreeMap<>(messages).forEach(obj::addProperty);
            try (Writer w = new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8)) {
                GSON.toJson(obj, w);
            }
        } catch (Exception e) {
            IPWLMod.LOGGER.error("[IPWL] Failed to save player messages: {}", e.getMessage());
        }
    }
}
