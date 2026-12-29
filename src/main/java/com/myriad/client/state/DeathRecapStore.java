package com.myriad.client.state;

import com.myriad.client.ClientDataHolder;
import com.myriad.client.gui.DeathRecapScreen;
import com.myriad.network.payload.DeathRecapPayload;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;

/** Private, bounded records for this connection and round only. Never follows the spectator camera. */
public final class DeathRecapStore {
    private DeathRecapStore() {}
    private static final List<DeathRecapPayload> LIVES = new ArrayList<>();
    private static ClientLevel world;
    private static boolean waiting, pending;

    private static boolean current() {
        var mc = Minecraft.getInstance();
        return mc.player != null && world == mc.level && !LIVES.isEmpty() && LIVES.getLast().belongsTo(mc.player.getUUID());
    }

    public static DeathRecapPayload latest() { return !pending && current() ? LIVES.getLast() : null; }

    public static List<DeathRecapPayload> lives() { return current() ? List.copyOf(LIVES) : List.of(); }

    public static void receive(DeathRecapPayload payload) {
        if (!payload.present()) { clear(); return; }
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || payload.life() == null || !payload.belongsTo(mc.player.getUUID())) return;
        if (!current()) LIVES.clear();
        if (!LIVES.isEmpty() && LIVES.getLast().life().tick() >= payload.life().tick()) return;
        world = mc.level;
        pending = false;
        LIVES.add(payload);
        if (LIVES.size() > 32) LIVES.removeFirst();
        if (!com.myriad.game.intro.Trial.active(mc.getSingleplayerServer())) MatchResultsStore.remember(payload);
    }

    /** The first spectator packet precedes the new snapshot. Ally changes must not dismiss an open recap. */
    public static void spectating(boolean active) {
        if (waiting == active) return;
        waiting = active;
        pending = active;
        var mc = Minecraft.getInstance();
        if (mc.gui.screen() instanceof DeathRecapScreen screen && screen.live()) mc.setScreenAndShow(null);
    }

    public static void clear() {
        LIVES.clear();
        world = null;
        waiting = pending = false;
        var mc = Minecraft.getInstance();
        if (mc.gui.screen() instanceof DeathRecapScreen) mc.setScreenAndShow(null);
    }
    public static void open() {
        var mc = Minecraft.getInstance();
        if (mc.player == null || !ClientDataHolder.modEnabled()) return;
        if (latest() == null) {
            mc.gui.chatListener().handleSystemMessage(Component.translatable(
                    pending ? "recap.myriad.pending" : "recap.myriad.unavailable"), false);
            return;
        }
        mc.setScreenAndShow(new DeathRecapScreen(lives(), null));
        var server = mc.getSingleplayerServer();
        if (com.myriad.game.intro.Trial.active(server)) server.execute(() -> com.myriad.game.intro.Trial.action(server, "recap"));
    }
}
