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

    public static boolean isVisitor(Player player) {
        var cfg = IPWLMod.getConfig();
        if (cfg == null || !cfg.isVisitorMode() || !(player instanceof ServerPlayer sp)) return false;
        return !Approvals.isApproved(IPWLMod.getWhitelistManager(), sp.getGameProfile().name(), ipOf(sp));
    }
}
