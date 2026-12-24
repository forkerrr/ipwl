package com.danz.ipwl.mixin;

import com.danz.ipwl.IPWLMod;
import com.danz.ipwl.manager.Visitors;
import com.danz.ipwl.config.IPWLMessages;
import com.danz.ipwl.manager.AlertManager;
import com.danz.ipwl.manager.BlockLog;
import com.danz.ipwl.manager.Passwords;
import com.danz.ipwl.manager.PendingPasswords;
import com.danz.ipwl.manager.PlayerMessages;
import com.danz.ipwl.manager.WhitelistManager;
import com.danz.ipwl.manager.SecurityManager;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.login.ServerboundHelloPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.net.InetSocketAddress;

@Mixin(ServerLoginPacketListenerImpl.class)
public abstract class ServerLoginNetworkHandlerMixin {

    @Shadow @Final private MinecraftServer server;
    @Shadow @Final private Connection connection;
    @Shadow public abstract void disconnect(Component reason);

    @Unique private boolean ipwl$verificationChecked = false;

    @Inject(method = "handleHello", at = @At("HEAD"), cancellable = true)
    public void ipwl$onHello(ServerboundHelloPacket packet, CallbackInfo ci) {
        if (ipwl$verificationChecked) return;
        ipwl$verificationChecked = true;

        String username = packet.name();
        String ip       = ipwl$getIpAddress();

        // This runs before vanilla validates the name: a name with spaces or line breaks would end
        // up inside log lines and the clickable [Accept] command
        if (username.isEmpty() || username.length() > 16 || username.chars().anyMatch(c -> c <= 32 || c >= 127)) {
            disconnect(Component.literal(IPWLMessages.get("ipwl.disconnect.not_whitelisted")));
            ci.cancel();
            return;
        }

        SecurityManager security = IPWLMod.getSecurityManager();
        if (security == null) {
            IPWLMod.LOGGER.warn("[IPWL] SecurityManager not yet initialized, allowing {} through mixin", username);
            return;
        }

        // 1. Lockdown
        if (security.isLockdownMode() && !IPWLMod.getConfig().isAdmin(username)) {
            security.recordBlockedConnection();
            BlockLog.add(username, ip, "lockdown mode");
            disconnect(Component.literal(IPWLMessages.get("ipwl.disconnect.lockdown")));
            ci.cancel();
            return;
        }

        // 2. Permanent IP ban
        if (IPWLMod.getConfig().isBannedIp(ip)) {
            security.recordBlockedConnection();
            IPWLMod.LOGGER.warn("[IPWL SECURITY] Permanently banned IP {} tried to connect as {}", ip, username);
            BlockLog.add(username, ip, "permanently banned IP");
            disconnect(Component.literal(IPWLMessages.get("ipwl.disconnect.banned_ip")));
            ci.cancel();
            return;
        }

        // An operator account would keep its commands, so a visitor IP may not use one at all
        if (Visitors.isVisitorIp(ip) && IPWLMod.getWhitelistManager().isProtectedName(username)) {
            security.recordBlockedConnection();
            BlockLog.add(username, ip, "visitor IP tried to use an admin name");
            disconnect(Component.literal(IPWLMessages.get("ipwl.disconnect.visitor_admin")));
            ci.cancel();
            return;
        }

        // 3. Temp ban (covers both rate-limit and bruteforce escalations)
        if (security.isTempBanned(ip)) {
            security.recordBlockedConnection();
            BlockLog.add(username, ip, "temporarily banned IP");
            disconnect(Component.literal(IPWLMessages.get("ipwl.disconnect.temp_banned")));
            ci.cancel();
            return;
        }

        // 4. Bruteforce detection - IP trying many different names (bot behaviour)
        //    Must run BEFORE rate-limit so we catch multi-name attempts that individually
        //    pass the 1-per-second rate check.
        if (!security.checkBruteForce(ip, username)) {
            security.recordBlockedConnection();
            BlockLog.add(username, ip, "brute force: too many different names from this IP");
            disconnect(Component.literal(IPWLMessages.get("ipwl.disconnect.temp_banned")));
            ci.cancel();
            return;
        }

        // 5. Rate limit (single name hammering)
        if (!security.checkRateLimit(ip)) {
            security.recordBlockedConnection();
            BlockLog.add(username, ip, "rate limit: connecting too fast");
            disconnect(Component.literal(IPWLMessages.get("ipwl.disconnect.rate_limit")));
            ci.cancel();
            return;
        }

        // 6. Duplicate session
        if (IPWLMod.getConfig().isEnableDuplicateCheck() && ipwl$isPlayerAlreadyOnline(username)) {
            security.recordDuplicateAttempt();
            IPWLMod.LOGGER.warn("[IPWL SECURITY] Blocked duplicate login for {} from {}", username, ip);
            BlockLog.add(username, ip, "duplicate login: name already online");
            disconnect(Component.literal(IPWLMessages.get("ipwl.disconnect.duplicate")));
            ci.cancel();
            return;
        }

        // 7. Whitelist check
        WhitelistManager.WhitelistResult result = IPWLMod.getWhitelistManager().checkPlayerIp(username, ip);
        boolean askPassword = !result.allowed
                && IPWLMod.getConfig().isPasswordLogin()
                && !ip.equals("unknown")
                && Passwords.has(username)
                && IPWLMod.getWhitelistManager().hasPlayer(username)
                && !Passwords.isLocked(ip);
        // Whoever only knows the name must not be able to knock the real player off the server,
        // so this is refused even with the duplicate check turned off
        if (askPassword && ipwl$isPlayerAlreadyOnline(username)) {
            security.recordBlockedConnection();
            BlockLog.add(username, ip, "password login while the name is online");
            disconnect(Component.literal(IPWLMessages.get("ipwl.disconnect.duplicate")));
            ci.cancel();
            return;
        }
        if (askPassword) PendingPasswords.add(username, ip);
        else PendingPasswords.remove(username, ip);

        if (!result.allowed && !askPassword) {
            security.recordBlockedConnection();
            if (IPWLMod.getConfig().isLogAllAttempts() || IPWLMod.getConfig().isVerboseLogging()) {
                IPWLMod.LOGGER.warn("[IPWL SECURITY] Blocked {} from {}: {}", username, ip, result.reason);
            }
            boolean knownName = IPWLMod.getWhitelistManager().hasPlayer(username);
            AlertManager.getInstance().fireAlert(username, ip, knownName);
            BlockLog.add(username, ip, knownName
                    ? "name locked to other IP(s): "
                        + String.join(", ", IPWLMod.getWhitelistManager().getPlayerIps(username))
                    : "name not on the list");
            // What the person sees: the owner's own text (/lockmsg) first, then the text for a
            // locked name (ipwl.disconnect.wrong_ip) if it was customized, then the general one.
            String shown;
            String ownerMsg = knownName && IPWLMod.getConfig().isAllowPlayerMessages()
                    ? PlayerMessages.get(username) : null;
            if (ownerMsg != null) {
                shown = ownerMsg;
            } else if (knownName && IPWLMessages.isOverridden("ipwl.disconnect.wrong_ip")) {
                shown = IPWLMessages.get("ipwl.disconnect.wrong_ip");
            } else {
                shown = IPWLMessages.get("ipwl.disconnect.not_whitelisted");
            }
            disconnect(Component.literal(shown));
            ci.cancel();
            return;
        }

        // 8. Max connections per IP
        if (!security.addConnection(ip)) {
            security.recordBlockedConnection();
            IPWLMod.LOGGER.warn("[IPWL SECURITY] Max connections reached for {} from {}", username, ip);
            BlockLog.add(username, ip, "max connections per IP (" + IPWLMod.getConfig().getMaxConnectionsPerIp() + ")");
            disconnect(Component.literal(IPWLMessages.get("ipwl.disconnect.max_connections")));
            ci.cancel();
            return;
        }

        security.recordAllowedConnection();
        if (IPWLMod.getConfig().isLogAllAttempts() || IPWLMod.getConfig().isVerboseLogging()) {
            IPWLMod.LOGGER.info("[IPWL] Allowed connection for {} from {}", username, ip);
        }
    }

    @Unique
    private String ipwl$getIpAddress() {
        try {
            if (connection.getRemoteAddress() instanceof InetSocketAddress addr) {
                return addr.getAddress().getHostAddress();
            }
        } catch (Exception e) {
            IPWLMod.LOGGER.warn("[IPWL] Failed to get player IP: {}", e.getMessage());
        }
        return "unknown";
    }

    @Unique
    private boolean ipwl$isPlayerAlreadyOnline(String username) {
        try {
            var playerManager = server.getPlayerList();
            if (playerManager == null) return false;
            for (ServerPlayer player : playerManager.getPlayers()) {
                if (player.getGameProfile().name().equalsIgnoreCase(username)) return true;
            }
        } catch (Exception e) {
            IPWLMod.LOGGER.warn("[IPWL] Error checking online players: {}", e.getMessage());
        }
        return false;
    }
}
