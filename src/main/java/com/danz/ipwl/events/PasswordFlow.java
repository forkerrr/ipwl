package com.danz.ipwl.events;

import com.danz.ipwl.IPWLMod;
import com.danz.ipwl.config.IPWLMessages;
import com.danz.ipwl.manager.*;
import com.danz.ipwl.mixin.ConnectionAccessor;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.core.Holder;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundClearDialogPacket;
import net.minecraft.network.protocol.common.ClientboundShowDialogPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dialog.*;
import net.minecraft.server.dialog.action.CustomAll;
import net.minecraft.server.dialog.body.DialogBody;
import net.minecraft.server.dialog.body.PlainMessage;
import net.minecraft.server.dialog.input.TextInput;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ConfigurationTask;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.ServerConfigurationPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** The password screens: asked before entering the world from a new IP, and created in game. */
public final class PasswordFlow {

    private static final Identifier LOGIN  = Identifier.parse("ipwl:password_login");
    private static final Identifier CANCEL = Identifier.parse("ipwl:password_cancel");
    private static final Identifier SAVE   = Identifier.parse("ipwl:password_save");
    private static final ConfigurationTask.Type TASK = new ConfigurationTask.Type("ipwl:password");

    /** Connections that have the login screen open right now. */
    private static final Map<ServerCommonPacketListenerImpl, String> waiting = new ConcurrentHashMap<>();
    private static final ScheduledExecutorService TIMER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "ipwl-password-timeout");
        t.setDaemon(true);
        return t;
    });

    /** Each save hashes a password on the server thread, so a modified client must not spam it. */
    private static final Map<String, Long> lastSave = new ConcurrentHashMap<>();

    private PasswordFlow() {}

    public static void register() {
        ServerConfigurationConnectionEvents.CONFIGURE.register((handler, server) -> {
            String name = handler.getOwner().name();
            String ip = ip(address(handler));
            if (!PendingPasswords.contains(name, ip)) return;
            handler.addTask(new ConfigurationTask() {
                @Override
                public void start(Consumer<Packet<?>> sender) {
                    if (Passwords.isLocked(ip)) {
                        handler.disconnect(Component.literal(lockedText(ip)));
                        return;
                    }
                    waiting.put(handler, name);
                    sender.accept(loginScreen(name, null));
                    startTimeout(server, handler);
                }

                @Override
                public ConfigurationTask.Type type() { return TASK; }
            });
        });
        ServerConfigurationConnectionEvents.DISCONNECT.register((handler, server) -> waiting.remove(handler));

        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> remind(handler.player));
    }

    private static void startTimeout(MinecraftServer server, ServerConfigurationPacketListenerImpl handler) {
        int seconds = Math.max(15, IPWLMod.getConfig().getPasswordTimeoutSeconds());
        TIMER.schedule(() -> server.execute(() -> {
            if (waiting.remove(handler) != null) {
                handler.disconnect(Component.literal(IPWLMessages.get("ipwl.password.timeout")));
            }
        }), seconds, TimeUnit.SECONDS);
    }

    /** Called (on the server thread) for every custom button click a client sends. */
    public static void onClick(ServerCommonPacketListenerImpl listener, Identifier id, Optional<Tag> payload) {
        if (!id.getNamespace().equals("ipwl")) return;
        CompoundTag data = payload.orElse(null) instanceof CompoundTag tag ? tag : new CompoundTag();
        if (listener instanceof ServerConfigurationPacketListenerImpl config) {
            onLoginClick(config, id, data);
        } else if (listener instanceof ServerGamePacketListenerImpl game && id.equals(SAVE)) {
            onSave(game.player, data);
        }
    }

    private static void onLoginClick(ServerConfigurationPacketListenerImpl handler, Identifier id, CompoundTag data) {
        // Only connections that were actually asked for a password are listened to
        String name = waiting.get(handler);
        if (name == null) return;
        String ip = ip(address(handler));

        if (id.equals(CANCEL)) {
            waiting.remove(handler);
            handler.disconnect(Component.literal(IPWLMessages.get("ipwl.password.cancelled")));
            return;
        }
        if (!id.equals(LOGIN)) return;

        if (IPWLMod.getConfig().isBannedIp(ip) || Passwords.isLocked(ip)) {
            waiting.remove(handler);
            handler.disconnect(Component.literal(lockedText(ip)));
            return;
        }
        if (!Passwords.matches(name, data.getStringOr("password", ""))) {
            int left = Passwords.recordWrong(ip, IPWLMod.getConfig().getPasswordMaxAttempts(),
                    IPWLMod.getConfig().getPasswordLockMinutes());
            BlockLog.add(name, ip, "wrong password");
            if (left == 0) {
                waiting.remove(handler);
                handler.disconnect(Component.literal(lockedText(ip)));
            } else {
                handler.send(loginScreen(name, IPWLMessages.fmt("ipwl.password.wrong", left)));
            }
            return;
        }

        waiting.remove(handler);
        Passwords.clearGuesses(ip);
        PendingPasswords.remove(name, ip);
        IPWLMod.getWhitelistManager().addPlayer(name, ip);
        if (Approvals.all().containsKey(name.toLowerCase())) Approvals.add(name, ip);
        IPWLMod.LOGGER.info("[IPWL] {} gave the right password from new IP {}; the IP was added", name, ip);
        handler.send(ClientboundClearDialogPacket.INSTANCE);
        handler.completeTask(TASK);
    }

    // --- Creating / changing the password in game ----------------------------

    public static boolean maySetPassword(ServerPlayer player) {
        var cfg = IPWLMod.getConfig();
        var wm = IPWLMod.getWhitelistManager();
        return cfg != null && cfg.isPasswordLogin() && wm != null && !Visitors.isVisitorIp(Visitors.ipOf(player))
                && wm.isLockedTo(player.getGameProfile().name(), Visitors.ipOf(player));
    }

    public static void remind(ServerPlayer player) {
        if (!maySetPassword(player) || Passwords.has(player.getGameProfile().name())) return;
        player.sendSystemMessage(Component.literal(IPWLMessages.get("ipwl.password.reminder") + " ")
                .append(Component.literal(IPWLMessages.get("ipwl.password.button_create"))
                        .withStyle(style -> style.withClickEvent(new ClickEvent.RunCommand("/senha")))));
    }

    public static void openSetScreen(ServerPlayer player, String error) {
        boolean has = Passwords.has(player.getGameProfile().name());
        List<Input> inputs = new ArrayList<>();
        if (has) inputs.add(input("current", "ipwl.password.label_current"));
        inputs.add(input("new1", "ipwl.password.label_new"));
        inputs.add(input("new2", "ipwl.password.label_confirm"));
        player.connection.send(screen("ipwl.password.title_create", "ipwl.password.prompt_create", error, inputs,
                button("ipwl.password.button_save", SAVE), new ActionButton(new CommonButtonData(
                        Component.literal(IPWLMessages.get("ipwl.password.button_later")), 150), Optional.empty())));
    }

    private static void onSave(ServerPlayer player, CompoundTag data) {
        if (!maySetPassword(player)) return;
        String name = player.getGameProfile().name();
        String ip = Visitors.ipOf(player);
        long now = System.currentTimeMillis();
        Long previous = lastSave.put(name, now);
        if (previous != null && now - previous < 2_000L) return;
        if (Passwords.has(name)) {
            if (Passwords.isLocked(ip)) {
                player.sendSystemMessage(Component.literal(lockedText(ip)));
                return;
            }
            if (!Passwords.matches(name, data.getStringOr("current", ""))) {
                Passwords.recordWrong(ip, IPWLMod.getConfig().getPasswordMaxAttempts(),
                        IPWLMod.getConfig().getPasswordLockMinutes());
                openSetScreen(player, IPWLMessages.get("ipwl.password.wrong_current"));
                return;
            }
        }
        String first = data.getStringOr("new1", "");
        if (!Passwords.validLength(first)) {
            openSetScreen(player, IPWLMessages.get("ipwl.password.too_short"));
        } else if (!first.equals(data.getStringOr("new2", ""))) {
            openSetScreen(player, IPWLMessages.get("ipwl.password.mismatch"));
        } else {
            say(player, Passwords.set(name, first) ? "ipwl.password.saved" : "ipwl.password.save_failed");
        }
    }

    // --- Screen building -----------------------------------------------------

    private static String lockedText(String ip) {
        // A banned IP gets here without a lock; it is shown the full lock time
        long minutes = Passwords.minutesLeft(ip);
        if (minutes == 0) minutes = Math.max(1, IPWLMod.getConfig().getPasswordLockMinutes());
        return IPWLMessages.fmt("ipwl.password.locked", minutes);
    }

    private static void say(ServerPlayer player, String key) {
        player.sendSystemMessage(Component.literal(IPWLMessages.get(key)));
    }

    private static Input input(String key, String labelKey) {
        return new Input(key, new TextInput(200, Component.literal(IPWLMessages.get(labelKey)), true, "",
                Passwords.MAX_LENGTH, Optional.empty()));
    }

    private static ActionButton button(String labelKey, Identifier id) {
        return new ActionButton(new CommonButtonData(Component.literal(IPWLMessages.get(labelKey)), 150),
                Optional.of(new CustomAll(id, Optional.empty())));
    }

    private static ClientboundShowDialogPacket loginScreen(String name, String error) {
        return screen("ipwl.password.title_login", "ipwl.password.prompt_login", error,
                List.of(input("password", "ipwl.password.label_password")),
                button("ipwl.password.button_join", LOGIN), button("ipwl.password.button_disconnect", CANCEL));
    }

    private static ClientboundShowDialogPacket screen(String titleKey, String promptKey, String error,
                                                      List<Input> inputs, ActionButton yes, ActionButton no) {
        List<DialogBody> body = new ArrayList<>();
        body.add(new PlainMessage(Component.literal(IPWLMessages.get(promptKey)), 250));
        if (error != null) body.add(new PlainMessage(Component.literal(error), 250));
        return new ClientboundShowDialogPacket(Holder.direct(new ConfirmationDialog(
                new CommonDialogData(Component.literal(IPWLMessages.get(titleKey)), Optional.empty(), false, false,
                        DialogAction.CLOSE, body, inputs),
                yes, no)));
    }

    private static SocketAddress address(ServerConfigurationPacketListenerImpl handler) {
        return ((ConnectionAccessor) (Object) handler).ipwl$getConnection().getRemoteAddress();
    }

    private static String ip(SocketAddress address) {
        if (address instanceof InetSocketAddress a && a.getAddress() != null) return a.getAddress().getHostAddress();
        return "unknown";
    }
}
