package com.danz.ipwl.config;

import com.google.gson.*;
import com.danz.ipwl.IPWLMod;
import net.fabricmc.loader.api.FabricLoader;

import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

public class IPWLConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final File CONFIG_FILE = FabricLoader.getInstance().getConfigDir().resolve("ipwl.json").toFile();

    private int maxConnectionsPerIp = 5;
    private long rateLimitWindowMs = 1000;
    private int maxFailuresBeforeTempBan = 5;
    private long tempBanDurationMs = 300000;
    private boolean enableRateLimit = true;
    private boolean enableDuplicateCheck = true;
    private boolean logAllAttempts = false;
    private boolean kickOnWhitelistRemoval = true;
    private boolean allowWildcardIps = true;
    private boolean allowSubnetPatterns = true;
    private boolean verboseLogging = false;

    // --- Unknown-player join alerts ---
    /** Send clickable alert to admins when an unknown player tries to join. */
    private boolean enableJoinAlerts = true;
    /** Minimum milliseconds between alerts for the same IP (anti-spam). */
    private long alertCooldownMs = 30000;

    // --- Persistent banned IPs (permanent bans via /ipwl banip) ---
    private Set<String> bannedIps = new HashSet<>();
    /** Anyone connecting from these is a visitor, whatever name they use. */
    private Set<String> visitorIps = new HashSet<>();

    private Set<String> admins = new HashSet<>();

    // --- Auto-learn: bind a NEW name to the IP it first connects from ---
    /** When true, an unknown name connecting from an IP inside autoLearnRanges is bound to that IP. */
    private boolean autoLearn = false;
    /** CIDR ranges trusted for learning. Defaults: Radmin VPN and Tailscale. */
    private Set<String> autoLearnRanges = new HashSet<>(Set.of("26.0.0.0/8", "100.64.0.0/10"));
    /** Max different names that may be learned (or already bound) on a single IP. */
    private int autoLearnMaxNamesPerIp = 1;
    /** Max IPs a player can have on their own name when using /lockip add. */
    private int maxIpsPerPlayer = 5;
    /** When autoLearn is OFF: let names that are not in the whitelist in WITHOUT binding an IP (trusted ranges only). */
    private boolean allowUnlistedNames = false;
    /** Let any player run /lockip to bind their own name to their current IP. */
    private boolean allowSelfLock = true;
    /** Let a player with a locked name set the message shown to someone who tries to join as them (/lockmsg). */
    private boolean allowPlayerMessages = true;

    // --- Password for new IPs ---
    /** A locked name that set a password may join from a new IP by typing it. */
    private boolean passwordLogin = true;
    /** Wrong passwords allowed per IP before it must wait. */
    private int passwordMaxAttempts = 5;
    /** How long that wait is, in minutes. */
    private int passwordLockMinutes = 15;
    /** Time to type the password before being disconnected. */
    private int passwordTimeoutSeconds = 90;

    // --- Visitor mode (off by default) ---
    /** Players the admin did not approve (/ipwl approve) can join and walk, but cannot interact. */
    private boolean visitorMode = false;
    /** Let visitors open doors, trapdoors and fence gates with empty hands. */
    private boolean visitorDoors = true;
    /** Let visitors talk in chat. */
    private boolean visitorChat = true;
    /** Visitors take no damage, so they cannot die and drop their items. */
    private boolean visitorInvulnerable = true;

    /** Config format version, used to migrate old defaults once (not editable by command). */
    private int configVersion = 0;
    private static final int CONFIG_VERSION = 2;
    /** A login that never reaches the game holds its connection slot for at most this long (ms). */
    private long loginPendingTimeoutMs = 60_000L;
    /** Different names from one IP within a minute before it is banned as brute force. */
    private int bruteForceNameThreshold = 5;
    /** How long a brute-force ban lasts (ms). */
    private long bruteForceBanMs = 3_600_000L;
    /** Write every blocked attempt to config/ipwl_blocked.log. */
    private boolean logBlockedToFile = true;
    /** How many blocked attempts are kept for /ipwl blocked (10-1000). */
    private int blockedHistorySize = 100;

    public static IPWLConfig load() {
        if (!CONFIG_FILE.exists()) {
            CONFIG_FILE.getParentFile().mkdirs();
            IPWLConfig config = new IPWLConfig();
            config.configVersion = CONFIG_VERSION;
            config.save();
            return config;
        }

        try {
            // The reader must be closed before save(): Windows refuses to replace a file that is open
            IPWLConfig loaded;
            try (FileReader reader = new FileReader(CONFIG_FILE)) {
                loaded = GSON.fromJson(reader, IPWLConfig.class);
            }
            if (loaded == null) throw new IllegalStateException("configuration file is empty");
            // Null-guard collections in case the JSON predates these fields
            if (loaded.admins    == null) loaded.admins    = new HashSet<>();
            if (loaded.bannedIps == null) loaded.bannedIps = new HashSet<>();
            if (loaded.visitorIps == null) loaded.visitorIps = new HashSet<>();
            if (loaded.autoLearnRanges == null) loaded.autoLearnRanges = new HashSet<>();
            // One-time migration: the old default of 2 connections per IP is too low once logins
            // can fail halfway and players share VPN addresses.
            if (loaded.configVersion < CONFIG_VERSION) {
                if (loaded.maxConnectionsPerIp == 2) loaded.maxConnectionsPerIp = 5;
                loaded.configVersion = CONFIG_VERSION;
            }
            loaded.save(); // writes any newly added options into the file
            return loaded;
        } catch (IOException | RuntimeException e) {
            // A broken file must never stop the server from starting: keep a copy and use defaults.
            IPWLMod.LOGGER.error("Failed to load configuration - the file was kept as "
                    + CONFIG_FILE.getName() + ".broken and defaults are used", e);
            try {
                java.nio.file.Files.move(CONFIG_FILE.toPath(),
                        CONFIG_FILE.toPath().resolveSibling(CONFIG_FILE.getName() + ".broken"),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException ignored) { }
            IPWLConfig fresh = new IPWLConfig();
            fresh.configVersion = CONFIG_VERSION;
            fresh.save();
            return fresh;
        }
    }

    /** Writes to a temporary file first, so a crash while saving cannot leave a half-written config. */
    public synchronized void save() {
        java.nio.file.Path target = CONFIG_FILE.toPath();
        java.nio.file.Path tmp = target.resolveSibling(CONFIG_FILE.getName() + ".tmp");
        try {
            try (FileWriter writer = new FileWriter(tmp.toFile())) {
                GSON.toJson(this, writer);
            }
            try {
                java.nio.file.Files.move(tmp, target,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                java.nio.file.Files.move(tmp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            IPWLMod.LOGGER.error("Failed to save configuration", e);
        }
    }

    // --- Admins ---
    public boolean isAdmin(String username) {
        if (username == null) return false;
        return admins.stream().anyMatch(a -> a.equalsIgnoreCase(username.trim()));
    }
    public void addAdmin(String username)    { admins.add(username.trim().toLowerCase()); save(); }
    public void removeAdmin(String username) { admins.removeIf(a -> a.equalsIgnoreCase(username.trim())); save(); }
    public Set<String> getAdmins()           { return new HashSet<>(admins); }

    // --- Permanent IP bans ---
    public boolean isBannedIp(String ip)  { return bannedIps.contains(ip); }
    public void banIp(String ip)          { bannedIps.add(ip); save(); }
    public void unbanIp(String ip)        { bannedIps.remove(ip); save(); }
    public Set<String> getBannedIps()     { return new HashSet<>(bannedIps); }
    public boolean addVisitorIp(String ip)    { boolean added = visitorIps.add(ip); if (added) save(); return added; }
    public boolean removeVisitorIp(String ip) { boolean had = visitorIps.remove(ip); if (had) save(); return had; }
    public Set<String> getVisitorIps()        { return new HashSet<>(visitorIps); }

    // --- Logging ---
    public boolean isVerboseLogging()              { return verboseLogging; }
    public void setVerboseLogging(boolean verbose) { this.verboseLogging = verbose; save(); }

    // --- Alerts ---
    public boolean isEnableJoinAlerts() { return enableJoinAlerts; }
    public long    getAlertCooldownMs() { return alertCooldownMs; }

    // --- Auto-learn ---
    public boolean     isAutoLearn()               { return autoLearn; }
    public synchronized Set<String> getAutoLearnRanges() { return new HashSet<>(autoLearnRanges); }
    public int         getAutoLearnMaxNamesPerIp() { return Math.max(1, autoLearnMaxNamesPerIp); }
    public int         getMaxIpsPerPlayer()        { return Math.max(1, maxIpsPerPlayer); }
    public long        getLoginPendingTimeoutMs()  { return Math.max(1_000L, loginPendingTimeoutMs); }
    public int         getBruteForceNameThreshold(){ return Math.max(2, bruteForceNameThreshold); }
    public long        getBruteForceBanMs()        { return Math.max(1_000L, bruteForceBanMs); }
    public boolean     isLogBlockedToFile()        { return logBlockedToFile; }
    public int         getBlockedHistorySize()     { return Math.min(1000, Math.max(10, blockedHistorySize)); }
    public boolean     isAllowUnlistedNames()      { return allowUnlistedNames; }
    public boolean     isPasswordLogin()           { return passwordLogin; }
    public int         getPasswordMaxAttempts()    { return passwordMaxAttempts; }
    public int         getPasswordLockMinutes()    { return passwordLockMinutes; }
    public int         getPasswordTimeoutSeconds() { return passwordTimeoutSeconds; }
    public boolean     isVisitorMode()             { return visitorMode; }
    public boolean     isVisitorDoors()            { return visitorDoors; }
    public boolean     isVisitorChat()             { return visitorChat; }
    public boolean     isVisitorInvulnerable()     { return visitorInvulnerable; }
    public boolean     isAllowSelfLock()           { return allowSelfLock; }
    public boolean     isAllowPlayerMessages()     { return allowPlayerMessages; }

    public synchronized boolean addAutoLearnRange(String range) {
        boolean changed = autoLearnRanges.add(range.trim());
        save();
        return changed;
    }
    public synchronized boolean removeAutoLearnRange(String range) {
        boolean changed = autoLearnRanges.remove(range.trim());
        save();
        return changed;
    }

    // --- Live editing of simple options (/ipwl config) ---
    private static boolean isEditable(java.lang.reflect.Field f) {
        if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) return false;
        if (f.getName().equals("configVersion")) return false;
        Class<?> t = f.getType();
        return t == boolean.class || t == int.class || t == long.class;
    }

    /** All simple options (true/false and numbers) with their current values, sorted by name. */
    public java.util.Map<String, String> describeOptions() {
        java.util.Map<String, String> out = new java.util.TreeMap<>();
        for (java.lang.reflect.Field f : IPWLConfig.class.getDeclaredFields()) {
            if (!isEditable(f)) continue;
            try {
                f.setAccessible(true);
                out.put(f.getName(), String.valueOf(f.get(this)));
            } catch (Exception ignored) { }
        }
        return out;
    }

    /** Sets one option by name, applies it immediately and saves. Returns null on success, else an error text. */
    public synchronized String setOption(String name, String value) {
        for (java.lang.reflect.Field f : IPWLConfig.class.getDeclaredFields()) {
            if (!isEditable(f) || !f.getName().equalsIgnoreCase(name)) continue;
            try {
                f.setAccessible(true);
                Class<?> t = f.getType();
                if (t == boolean.class) {
                    if (!value.equalsIgnoreCase("true") && !value.equalsIgnoreCase("false")) {
                        return "Expected true or false";
                    }
                    f.setBoolean(this, Boolean.parseBoolean(value));
                } else if (t == int.class) {
                    int v = Integer.parseInt(value.trim());
                    if (v < 0) return "Must be 0 or higher";
                    f.setInt(this, v);
                } else {
                    long v = Long.parseLong(value.trim());
                    if (v < 0) return "Must be 0 or higher";
                    f.setLong(this, v);
                }
                save();
                return null;
            } catch (NumberFormatException e) {
                return "Not a valid number";
            } catch (Exception e) {
                return "Could not set option: " + e.getMessage();
            }
        }
        return "Unknown option: " + name;
    }

    // --- Other getters ---
    public int     getMaxConnectionsPerIp()      { return maxConnectionsPerIp; }
    public long    getRateLimitWindowMs()         { return rateLimitWindowMs; }
    public int     getMaxFailuresBeforeTempBan()  { return maxFailuresBeforeTempBan; }
    public long    getTempBanDurationMs()          { return tempBanDurationMs; }
    public boolean isEnableRateLimit()            { return enableRateLimit; }
    public boolean isEnableDuplicateCheck()       { return enableDuplicateCheck; }
    public boolean isLogAllAttempts()             { return logAllAttempts; }
    public boolean isKickOnWhitelistRemoval()     { return kickOnWhitelistRemoval; }
    public boolean isAllowWildcardIps()           { return allowWildcardIps; }
    public boolean isAllowSubnetPatterns()        { return allowSubnetPatterns; }
}