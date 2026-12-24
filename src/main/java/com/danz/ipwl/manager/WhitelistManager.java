package com.danz.ipwl.manager;

import com.google.gson.*;
import com.danz.ipwl.IPWLMod;
import com.danz.ipwl.config.IPWLMessages;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.net.InetAddress;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class WhitelistManager {

    // username (lower) -> set of IP patterns (exact / wildcard-suffix / CIDR)
    private final Map<String, Set<String>> whitelist = new ConcurrentHashMap<>();

    // username (lower) -> list of temp entries
    private final Map<String, List<TempEntry>> tempApprovals = new ConcurrentHashMap<>();

    private final File whitelistFile;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();

    /** Background scheduler that cleans up expired temp approvals. */
    private final ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "ipwl-temp-cleaner");
                t.setDaemon(true);
                return t;
            });

    public WhitelistManager() {
        whitelistFile = FabricLoader.getInstance().getConfigDir()
                .resolve("ipwl_whitelist.json").toFile();

        // Run cleanup every 30 seconds
        scheduler.scheduleAtFixedRate(this::cleanExpiredTempApprovals, 30, 30, TimeUnit.SECONDS);
    }

    // -------------------------------------------------------------------------
    // Persistence
    // -------------------------------------------------------------------------

    /** Set when the file exists but cannot be read: nobody gets in and the file is left untouched. */
    private volatile boolean loadFailed = false;

    public synchronized void load() {
        if (!whitelistFile.exists()) { loadFailed = false; save(); return; }

        Map<String, Set<String>> read = new HashMap<>();
        try (FileReader reader = new FileReader(whitelistFile)) {
            JsonObject json = JsonParser.parseReader(reader).getAsJsonObject();
            for (Map.Entry<String, JsonElement> entry : json.entrySet()) {
                Set<String> ips = new CopyOnWriteArraySet<>();
                for (JsonElement el : entry.getValue().getAsJsonArray()) {
                    ips.add(el.getAsString());
                }
                read.put(entry.getKey().trim().toLowerCase(), ips);
            }
        } catch (IOException | RuntimeException e) {
            loadFailed = true;
            whitelist.clear();
            IPWLMod.LOGGER.error("[IPWL] ipwl_whitelist.json is broken: NOBODY can join until it is fixed "
                    + "and '/ipwl reload' is run. The file was not changed.", e);
            return;
        }
        loadFailed = false;
        whitelist.clear();
        whitelist.putAll(read);
    }

    /** Writes a temporary file first, so a power cut cannot leave a half-written whitelist. */
    public synchronized void save() {
        if (loadFailed) {
            IPWLMod.LOGGER.error("[IPWL] Whitelist not saved: the file on disk is broken, fix it first");
            return;
        }
        java.nio.file.Path target = whitelistFile.toPath();
        java.nio.file.Path tmp = target.resolveSibling(whitelistFile.getName() + ".tmp");
        try {
            JsonObject json = new JsonObject();
            for (Map.Entry<String, Set<String>> entry : whitelist.entrySet()) {
                JsonArray arr = new JsonArray();
                entry.getValue().forEach(arr::add);
                json.add(entry.getKey(), arr);
            }
            try (FileWriter writer = new FileWriter(tmp.toFile())) {
                gson.toJson(json, writer);
            }
            try {
                java.nio.file.Files.move(tmp, target,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                java.nio.file.Files.move(tmp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            IPWLMod.LOGGER.error("Failed to save whitelist", e);
        }
    }

    public void reload() {
        load();
        IPWLMod.LOGGER.info("Whitelist reloaded from disk");
    }

    // -------------------------------------------------------------------------
    // Mutation
    // -------------------------------------------------------------------------

    public void addPlayer(String username, String ip) {
        whitelist.computeIfAbsent(username.trim().toLowerCase(), k -> new CopyOnWriteArraySet<>()).add(ip.trim());
        save();
    }

    public void addIpToPlayer(String username, String ip) {
        String key = username.trim().toLowerCase();
        if (whitelist.containsKey(key)) {
            whitelist.get(key).add(ip.trim());
            save();
        }
    }

    public void removeIpFromPlayer(String username, String ip) {
        String key = username.trim().toLowerCase();
        if (whitelist.containsKey(key)) {
            whitelist.get(key).remove(ip.trim());
            save();
        }
    }

    public void removePlayer(String username) {
        whitelist.remove(username.trim().toLowerCase());
        Approvals.remove(username);
        Passwords.reset(username);
        save();
    }

    /** True if this IP is one of the IPs written for this name ("any IP" does not count). */
    public boolean isLockedTo(String username, String ip) {
        for (String pattern : getPlayerIpList(username)) {
            if (!pattern.equals("*") && matchesPattern(ip, pattern)) return true;
        }
        return false;
    }

    public boolean hasPlayer(String username) {
        return whitelist.containsKey(username.trim().toLowerCase());
    }

    /** Whitelisted names, sorted (used by /ipwl list and tab-completion). */
    public List<String> getPlayerNames() {
        List<String> names = new ArrayList<>(whitelist.keySet());
        Collections.sort(names);
        return names;
    }

    /** IPs of a player in insertion order: position + 1 is the number shown by /ipwl list. */
    public List<String> getPlayerIpList(String username) {
        return new ArrayList<>(getPlayerIps(username));
    }

    public Set<String> getPlayerIps(String username) {
        return whitelist.getOrDefault(username.trim().toLowerCase(), new HashSet<>());
    }

    // -------------------------------------------------------------------------
    // Temporary approvals
    // -------------------------------------------------------------------------

    /**
     * Grant {@code username} access from {@code ip} for {@code durationMs} milliseconds.
     * Does NOT persist to disk - temp approvals live only for the current session
     * (or until they expire).
     */
    public void addTempApproval(String username, String ip, long durationMs) {
        long expiresAt = System.currentTimeMillis() + durationMs;
        tempApprovals.computeIfAbsent(username.toLowerCase(), k -> new ArrayList<>())
                     .add(new TempEntry(ip, expiresAt));

        // Schedule precise removal as well (belt-and-suspenders with the periodic cleanup)
        scheduler.schedule(() -> {
            cleanExpiredTempApprovals();
            // Notify admins
            String msg = IPWLMessages.fmt("ipwl.cmd.tempadd_expired", username, ip);
            notifyAdmins(msg);
        }, durationMs, TimeUnit.MILLISECONDS);

        IPWLMod.LOGGER.info("[IPWL] Temp approval granted: {} from {} for {}ms", username, ip, durationMs);
    }

    private void cleanExpiredTempApprovals() {
        long now = System.currentTimeMillis();
        tempApprovals.forEach((user, list) -> list.removeIf(e -> e.expiresAt <= now));
        tempApprovals.entrySet().removeIf(e -> e.getValue().isEmpty());
    }

    private boolean hasTempApproval(String username, String ip) {
        List<TempEntry> entries = tempApprovals.get(username.toLowerCase());
        if (entries == null) return false;
        long now = System.currentTimeMillis();
        return entries.stream().anyMatch(e -> e.expiresAt > now && matchesPattern(ip, e.ip));
    }

    // -------------------------------------------------------------------------
    // IP check - exact / wildcard-suffix / CIDR / temp
    // -------------------------------------------------------------------------

    public WhitelistResult checkPlayerIp(String username, String ip) {
        if (loadFailed) return new WhitelistResult(false, "Whitelist file is broken");

        // Temp approval takes priority (useful for admins granting on-the-fly access)
        if (hasTempApproval(username, ip)) {
            return new WhitelistResult(true, "Temporary approval");
        }

        Set<String> allowedIps = whitelist.get(username.trim().toLowerCase());
        if (allowedIps == null) {
            if (tryAutoLearn(username, ip)) {
                return new WhitelistResult(true, "Learned IP on first join");
            }
            // Open mode: with autoLearn OFF, unlisted names may join from trusted ranges (nothing is recorded).
            var cfg = IPWLMod.getConfig();
            if (cfg != null && !cfg.isAutoLearn() && cfg.isAllowUnlistedNames()
                    && VALID_NAME.matcher(username.trim()).matches() && isTrustedRange(ip)
                    && !isProtectedName(username.trim())) {
                return new WhitelistResult(true, "Unlisted name allowed (open mode)");
            }
            return new WhitelistResult(false, "Player not in whitelist");
        }

        // Wildcard - any IP
        if (allowedIps.contains("*") && IPWLMod.getConfig().isAllowWildcardIps()) {
            return new WhitelistResult(true, "Allowed by wildcard");
        }

        for (String pattern : allowedIps) {
            if (matchesPattern(ip, pattern)) {
                return new WhitelistResult(true, "Matched pattern: " + pattern);
            }
        }

        return new WhitelistResult(false, "IP mismatch. Connection attempted from: " + ip);
    }

    // -------------------------------------------------------------------------
    // Auto-learn (first join binds a new name to its IP)
    // -------------------------------------------------------------------------

    private static final java.util.regex.Pattern VALID_NAME =
            java.util.regex.Pattern.compile("^[A-Za-z0-9_]{1,16}$");

    /**
     * Names with power (game operators and IPWL admins). Open mode and auto-learn must never give
     * them to whoever types them: they only work once written in the whitelist with an IP.
     */
    public boolean isProtectedName(String name) {
        var cfg = IPWLMod.getConfig();
        if (cfg != null && cfg.isAdmin(name)) return true;
        var server = IPWLMod.getServer();
        if (server == null || server.getPlayerList() == null) return false;
        for (String op : server.getPlayerList().getOpNames()) {
            if (op.equalsIgnoreCase(name)) return true;
        }
        return false;
    }

    /** True when {@code ip} is inside one of the trusted ranges (autoLearnRanges). */
    public boolean isTrustedRange(String ip) {
        var cfg = IPWLMod.getConfig();
        if (cfg == null || ip == null || ip.equals("unknown")) return false;
        for (String range : cfg.getAutoLearnRanges()) {
            if (matchesPattern(ip, range)) return true;
        }
        return false;
    }

    public enum SelfLockResult {
        LOCKED, REPLACED_ANY, ALREADY_THIS_IP, ALREADY_PROTECTED, OUT_OF_RANGE, IP_FULL, INVALID_NAME, DISABLED
    }

    /**
     * /lockip: binds {@code username} to {@code ip}. Only possible for a name that is not locked yet
     * (or that accepts any IP), from a trusted range, within the per-IP name quota.
     */
    public synchronized SelfLockResult selfLock(String username, String ip) {
        var cfg = IPWLMod.getConfig();
        if (cfg == null || !cfg.isAllowSelfLock()) return SelfLockResult.DISABLED;
        String name = username == null ? "" : username.trim();
        if (!VALID_NAME.matcher(name).matches()) return SelfLockResult.INVALID_NAME;
        if (!isTrustedRange(ip)) return SelfLockResult.OUT_OF_RANGE;

        String key = name.toLowerCase();
        Set<String> current = whitelist.get(key);
        if (current != null && !current.contains("*")) {
            return current.contains(ip) ? SelfLockResult.ALREADY_THIS_IP : SelfLockResult.ALREADY_PROTECTED;
        }

        int namesOnIp = 0;
        for (Map.Entry<String, Set<String>> e : whitelist.entrySet()) {
            if (!e.getKey().equals(key) && e.getValue().contains(ip)) namesOnIp++;
        }
        if (namesOnIp >= cfg.getAutoLearnMaxNamesPerIp()) return SelfLockResult.IP_FULL;

        whitelist.put(key, new CopyOnWriteArraySet<>(Set.of(ip)));
        save();
        IPWLMod.LOGGER.info("[IPWL] Self-lock: {} locked to IP {}", name, ip);
        String msg = IPWLMessages.fmt("ipwl.lockip.notice", name, ip);
        var server = IPWLMod.getServer();
        if (server != null) server.execute(() -> notifyAdmins(msg));
        return current == null ? SelfLockResult.LOCKED : SelfLockResult.REPLACED_ANY;
    }

    public enum SelfIpResult {
        ADDED, REMOVED, NOT_LOCKED, HAS_ANY, INVALID_IP, OUT_OF_RANGE, ALREADY_THERE,
        IP_FULL, TOO_MANY_IPS, NOT_FOUND, IS_CURRENT_IP, LAST_IP, PROTECTED_ENTRY, DISABLED
    }

    /** Outcome of /lockip add|remove, with the IP that was acted on (used in messages). */
    public record SelfIpOutcome(SelfIpResult result, String ip) {}

    /** Plain dotted IPv4 -> normalized text (no leading zeros), or null. Never does a DNS lookup. */
    static String normalizeIpv4(String raw) {
        if (raw == null) return null;
        String[] parts = raw.trim().split("\\.", -1);
        if (parts.length != 4) return null;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 4; i++) {
            String p = parts[i];
            if (p.isEmpty() || p.length() > 3 || !p.chars().allMatch(c -> c >= '0' && c <= '9')) return null;
            int v = Integer.parseInt(p);
            if (v > 255) return null;
            if (i > 0) sb.append('.');
            sb.append(v);
        }
        return sb.toString();
    }

    /**
     * /lockip add &lt;ip&gt;: the owner of a locked name adds one more IP to it. Only plain IPv4 inside a
     * trusted range, within the per-player and per-IP limits.
     */
    public synchronized SelfIpOutcome selfAddIp(String username, String rawIp) {
        var cfg = IPWLMod.getConfig();
        if (cfg == null || !cfg.isAllowSelfLock()) return new SelfIpOutcome(SelfIpResult.DISABLED, rawIp);
        String name = username == null ? "" : username.trim();
        String key = name.toLowerCase();
        Set<String> current = whitelist.get(key);
        if (current == null) return new SelfIpOutcome(SelfIpResult.NOT_LOCKED, rawIp);
        if (current.contains("*")) return new SelfIpOutcome(SelfIpResult.HAS_ANY, rawIp);
        String ip = normalizeIpv4(rawIp);
        if (ip == null) return new SelfIpOutcome(SelfIpResult.INVALID_IP, rawIp);
        if (!isTrustedRange(ip)) return new SelfIpOutcome(SelfIpResult.OUT_OF_RANGE, ip);
        if (current.contains(ip)) return new SelfIpOutcome(SelfIpResult.ALREADY_THERE, ip);
        if (current.size() >= cfg.getMaxIpsPerPlayer()) return new SelfIpOutcome(SelfIpResult.TOO_MANY_IPS, ip);
        int namesOnIp = 0;
        for (Map.Entry<String, Set<String>> e : whitelist.entrySet()) {
            if (!e.getKey().equals(key) && e.getValue().contains(ip)) namesOnIp++;
        }
        if (namesOnIp >= cfg.getAutoLearnMaxNamesPerIp()) return new SelfIpOutcome(SelfIpResult.IP_FULL, ip);

        current.add(ip);
        save();
        IPWLMod.LOGGER.info("[IPWL] Self-service: {} added IP {}", name, ip);
        String msg = IPWLMessages.fmt("ipwl.lockip.notice_add", name, ip);
        var server = IPWLMod.getServer();
        if (server != null) server.execute(() -> notifyAdmins(msg));
        return new SelfIpOutcome(SelfIpResult.ADDED, ip);
    }

    /**
     * /lockip remove &lt;n|ip&gt;: the owner removes one of their own IPs (by list number or by IP).
     * Never the IP they are connected from, never the last one, never an admin-made pattern.
     */
    public synchronized SelfIpOutcome selfRemoveIp(String username, String currentIp, String target) {
        var cfg = IPWLMod.getConfig();
        if (cfg == null || !cfg.isAllowSelfLock()) return new SelfIpOutcome(SelfIpResult.DISABLED, target);
        String name = username == null ? "" : username.trim();
        Set<String> current = whitelist.get(name.toLowerCase());
        if (current == null) return new SelfIpOutcome(SelfIpResult.NOT_LOCKED, target);

        String ip;
        if (target.matches("\\d{1,3}")) {
            List<String> ordered = new ArrayList<>(current);
            int idx = Integer.parseInt(target);
            if (idx < 1 || idx > ordered.size()) return new SelfIpOutcome(SelfIpResult.NOT_FOUND, target);
            ip = ordered.get(idx - 1);
        } else {
            ip = normalizeIpv4(target);
            if (ip == null) return new SelfIpOutcome(SelfIpResult.INVALID_IP, target);
        }
        if (!current.contains(ip)) return new SelfIpOutcome(SelfIpResult.NOT_FOUND, ip);
        if (normalizeIpv4(ip) == null) return new SelfIpOutcome(SelfIpResult.PROTECTED_ENTRY, ip);
        if (ip.equals(currentIp)) return new SelfIpOutcome(SelfIpResult.IS_CURRENT_IP, ip);
        if (current.size() <= 1) return new SelfIpOutcome(SelfIpResult.LAST_IP, ip);

        current.remove(ip);
        save();
        IPWLMod.LOGGER.info("[IPWL] Self-service: {} removed IP {}", name, ip);
        String msg = IPWLMessages.fmt("ipwl.lockip.notice_remove", name, ip);
        var server = IPWLMod.getServer();
        if (server != null) server.execute(() -> notifyAdmins(msg));
        return new SelfIpOutcome(SelfIpResult.REMOVED, ip);
    }

    /**
     * If auto-learn is enabled, {@code username} is not in the whitelist yet, {@code ip}
     * is inside one of the trusted ranges and the IP has not used up its name quota,
     * bind the name to this IP. Returns true when the name was learned.
     */
    private synchronized boolean tryAutoLearn(String username, String ip) {
        var cfg = IPWLMod.getConfig();
        if (cfg == null || !cfg.isAutoLearn()) return false;
        if (ip == null || ip.equals("unknown")) return false;

        String name = username == null ? "" : username.trim();
        if (!VALID_NAME.matcher(name).matches()) return false;
        String key = name.toLowerCase();
        if (whitelist.containsKey(key)) return false; // learned meanwhile by another thread
        if (isProtectedName(name)) return false;

        if (!isTrustedRange(ip)) return false;

        int namesOnIp = 0;
        for (Set<String> ips : whitelist.values()) {
            if (ips.contains(ip)) namesOnIp++;
        }
        if (namesOnIp >= cfg.getAutoLearnMaxNamesPerIp()) {
            IPWLMod.LOGGER.warn("[IPWL] Auto-learn refused for {}: IP {} already has {} name(s) bound",
                    name, ip, namesOnIp);
            return false;
        }

        whitelist.put(key, new CopyOnWriteArraySet<>(Set.of(ip)));
        save();
        IPWLMod.LOGGER.info("[IPWL] Auto-learn: {} is now bound to IP {}", name, ip);
        String msg = IPWLMessages.fmt("ipwl.learn.notice", name, ip);
        var server = IPWLMod.getServer();
        if (server != null) server.execute(() -> notifyAdmins(msg));
        return true;
    }

    /**
     * Test whether {@code ip} satisfies {@code pattern}.
     * Supported formats:
     * <ul>
     *   <li>Exact:           {@code 203.0.113.5}</li>
     *   <li>Wildcard suffix: {@code 192.168.1.*}</li>
     *   <li>CIDR (v4/v6):   {@code 192.168.1.0/24}, {@code 2001:db8::/32}</li>
     * </ul>
     */
    boolean matchesPattern(String ip, String pattern) {
        if (pattern.equals(ip)) return true;

        // Legacy wildcard suffix  e.g. "192.168.1.*"
        if (IPWLMod.getConfig().isAllowSubnetPatterns() && pattern.endsWith(".*")) {
            String prefix = pattern.substring(0, pattern.length() - 2);
            if (ip.startsWith(prefix + ".") || ip.equals(prefix)) return true;
        }

        // CIDR notation
        if (pattern.contains("/")) {
            try {
                return cidrContains(pattern, ip);
            } catch (Exception e) {
                IPWLMod.LOGGER.warn("[IPWL] Invalid CIDR pattern '{}': {}", pattern, e.getMessage());
            }
        }

        return false;
    }

    /**
     * Pure-Java CIDR check - no external libraries required.
     * Works for both IPv4 ({@code x.x.x.x/n}) and IPv6 ({@code x:x:.../n}).
     */
    private static boolean cidrContains(String cidr, String ipStr) throws Exception {
        int slash = cidr.lastIndexOf('/');
        int prefixLen = Integer.parseInt(cidr.substring(slash + 1));
        InetAddress network = InetAddress.getByName(cidr.substring(0, slash));
        InetAddress target  = InetAddress.getByName(ipStr);

        byte[] netBytes = network.getAddress();
        byte[] tgtBytes = target.getAddress();

        if (netBytes.length != tgtBytes.length) return false; // v4 vs v6 mismatch

        int fullBytes = prefixLen / 8;
        int remainder = prefixLen % 8;

        for (int i = 0; i < fullBytes; i++) {
            if (netBytes[i] != tgtBytes[i]) return false;
        }
        if (remainder > 0 && fullBytes < netBytes.length) {
            int mask = (0xFF << (8 - remainder)) & 0xFF;
            if ((netBytes[fullBytes] & mask) != (tgtBytes[fullBytes] & mask)) return false;
        }
        return true;
    }

    // -------------------------------------------------------------------------
    // Formatted list
    // -------------------------------------------------------------------------

    public List<Component> getFormattedList() {
        List<Component> lines = new ArrayList<>();
        if (whitelist.isEmpty()) {
            lines.add(Component.literal(IPWLMessages.get("ipwl.cmd.whitelist_empty")));
            return lines;
        }
        lines.add(Component.literal(IPWLMessages.get("ipwl.cmd.whitelist_header")));
        for (String username : getPlayerNames()) {
            lines.add(Component.literal(IPWLMessages.fmt("ipwl.cmd.whitelist_player", username)));
            int n = 1;
            for (String ip : getPlayerIps(username)) {
                String shown = ip.equals("*") ? "* (any IP)" : ip;
                lines.add(Component.literal(IPWLMessages.fmt("ipwl.cmd.whitelist_ip_line", n++, shown)));
            }
        }
        // Show active temp approvals
        if (!tempApprovals.isEmpty()) {
            lines.add(Component.literal(IPWLMessages.get("ipwl.cmd.tempadd_list_header")));
            long now = System.currentTimeMillis();
            tempApprovals.forEach((user, list) -> {
                for (TempEntry e : list) {
                    if (e.expiresAt > now) {
                        long remaining = (e.expiresAt - now) / 1000;
                        lines.add(Component.literal(
                            IPWLMessages.fmt("ipwl.cmd.tempadd_list_entry", user, e.ip, remaining)));
                    }
                }
            });
        }
        return lines;
    }

    // -------------------------------------------------------------------------
    // Shutdown
    // -------------------------------------------------------------------------

    public void shutdown() {
        scheduler.shutdownNow();
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static void notifyAdmins(String message) {
    var server = IPWLMod.getServer();
    if (server == null) return;
    var playerManager = server.getPlayerList();
    if (playerManager == null) return;
        playerManager.getPlayers().forEach(p -> {
            if (IPWLMod.hasPermission(p.createCommandSourceStack())) {
                p.sendSystemMessage(Component.literal(message));
            }
        });
    }

    // -------------------------------------------------------------------------
    // Inner types
    // -------------------------------------------------------------------------

    private record TempEntry(String ip, long expiresAt) {}

    public static class WhitelistResult {
        public final boolean allowed;
        public final String  reason;

        public WhitelistResult(boolean allowed, String reason) {
            this.allowed = allowed;
            this.reason  = reason;
        }
    }
}
