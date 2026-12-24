package com.danz.ipwl.manager;

import com.danz.ipwl.IPWLMod;
import com.google.gson.*;
import net.fabricmc.loader.api.FabricLoader;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Players the admin approved for visitor mode, stored in {@code config/ipwl-approved.json}
 * (name in lower case -> IPs). Deliberately separate from the whitelist: an IP lock that a player
 * made with /lockip (or that auto-learn made) never counts as approval.
 */
public final class Approvals {

    private static final Map<String, List<String>> approved = new ConcurrentHashMap<>();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private Approvals() {}

    private static File file() {
        return FabricLoader.getInstance().getConfigDir().resolve("ipwl-approved.json").toFile();
    }

    public static synchronized void load() {
        approved.clear();
        File f = file();
        if (!f.exists()) return;
        try (Reader r = new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8)) {
            JsonObject obj = JsonParser.parseReader(r).getAsJsonObject();
            for (Map.Entry<String, JsonElement> e : obj.entrySet()) {
                List<String> ips = new ArrayList<>();
                for (JsonElement ip : e.getValue().getAsJsonArray()) ips.add(ip.getAsString().trim());
                approved.put(e.getKey().trim().toLowerCase(), List.copyOf(ips));
            }
        } catch (Exception e) {
            // Fails closed: an unreadable file approves nobody
            approved.clear();
            IPWLMod.LOGGER.error("[IPWL] Failed to load approved players: {}", e.getMessage());
        }
    }

    public static boolean isApproved(WhitelistManager wm, String username, String ip) {
        if (wm == null || username == null || ip == null) return false;
        List<String> ips = approved.get(username.trim().toLowerCase());
        if (ips == null) return false;
        for (String pattern : ips) {
            if (wm.matchesPattern(ip, pattern)) return true;
        }
        return false;
    }

    /** A single address, a CIDR range or "a.b.c.*". "Any IP" is refused on purpose. */
    public static boolean isValidIp(String ip) {
        if (ip == null) return false;
        String v4 = "(25[0-5]|2[0-4]\\d|1?\\d?\\d)";
        if (ip.matches("(" + v4 + "\\.){3}(" + v4 + "|\\*)")) return true;
        if (ip.matches("(" + v4 + "\\.){3}" + v4 + "/(3[0-2]|[12]?\\d)")) return !ip.endsWith("/0");
        return ip.contains(":") && ip.matches("[0-9a-fA-F:.]+(%\\w+)?");
    }

    public static synchronized void add(String username, String ip) {
        String key = username.trim().toLowerCase();
        List<String> ips = new ArrayList<>(approved.getOrDefault(key, List.of()));
        if (!ips.contains(ip)) ips.add(ip);
        approved.put(key, List.copyOf(ips));
        save();
    }

    public static synchronized boolean remove(String username) {
        boolean had = approved.remove(username.trim().toLowerCase()) != null;
        if (had) save();
        return had;
    }

    public static Map<String, List<String>> all() {
        return new TreeMap<>(approved);
    }

    private static void save() {
        try {
            File f = file();
            File parent = f.getAbsoluteFile().getParentFile();
            if (parent != null) parent.mkdirs();
            JsonObject obj = new JsonObject();
            new TreeMap<>(approved).forEach((name, ips) -> {
                JsonArray array = new JsonArray();
                ips.forEach(array::add);
                obj.add(name, array);
            });
            try (Writer w = new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8)) {
                GSON.toJson(obj, w);
            }
        } catch (Exception e) {
            IPWLMod.LOGGER.error("[IPWL] Failed to save approved players: {}", e.getMessage());
        }
    }
}
