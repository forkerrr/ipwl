package com.danz.ipwl.manager;

import com.danz.ipwl.IPWLMod;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

import java.net.InetSocketAddress;

/** Who counts as a visitor right now. Used by the event handlers and mixins. */
public final class Visitors {

    private Visitors() {}

    public static String ipOf(ServerPlayer player) {
        if (player.connection.getRemoteAddress() instanceof InetSocketAddress addr
                && addr.getAddress() != null) {
            return addr.getAddress().getHostAddress();
        }
        return "unknown";
    }

    /** True for an IP listed with /ipwl visitorip: approval and visitorMode do not matter. */
    public static boolean isVisitorIp(String ip) {
        var cfg = IPWLMod.getConfig();
        var wm = IPWLMod.getWhitelistManager();
        if (cfg == null || wm == null) return false;
        for (String pattern : cfg.getVisitorIps()) {
            if (wm.matchesPattern(ip, pattern)) return true;
        }
        return false;
    }

    public static boolean isVisitor(Player player) {
        var cfg = IPWLMod.getConfig();
        if (cfg == null || !(player instanceof ServerPlayer sp)) return false;
        if (!cfg.getVisitorIps().isEmpty() && isVisitorIp(ipOf(sp))) return true;
        if (!cfg.isVisitorMode()) return false;
        return !Approvals.isApproved(IPWLMod.getWhitelistManager(), sp.getGameProfile().name(), ipOf(sp));
    }
}
