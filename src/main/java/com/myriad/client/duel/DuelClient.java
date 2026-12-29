package com.myriad.client.duel;

import com.myriad.character.CharacterType;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.gui.lobby.DuelBuildScreen;
import com.myriad.client.gui.lobby.LobbyScreen;
import com.myriad.client.gui.lobby.TeamSignalWheel;
import com.myriad.client.input.TacticalMapInput;
import com.myriad.game.duel.DuelView;
import com.myriad.network.payload.DuelActionPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** The last authoritative projection belongs to one connection and one viewer. */
public final class DuelClient {
    private static DuelView current;
    private static boolean openStage;
    private static int age, stageTicks;
    private static long shownOffer = Long.MIN_VALUE;
    private static String pendingCamera;
    private DuelClient() {}

    public static DuelView view() { return current; }
    public static boolean active() { return current != null && !"LOBBY".equals(current.phase()); }
    public static boolean phase(String phase) { return current != null && current.phase().equals(phase); }
    static double visualTime(Minecraft mc) {
        return stageTicks + (paused() ? 0 : mc.getDeltaTracker().getGameTimeDeltaPartialTick(false));
    }
    public static boolean paused() { return phase("PAUSE") || phase("RESUME"); }
    public static boolean holdingHud() {
        return active() && !current.spectating() && fresh() && !phase("FIGHT")
                && current.self().visible();
    }
    static boolean fresh() { return age <= 20 && pendingCamera == null; }

    public static Component text(String key, Object... args) {
        return Component.translatable("duel.myriad.ui." + key, args);
    }

    static Component hero(String id) {
        var role = CharacterType.byId(id);
        return role == null ? text("unknown") : Component.translatable(role.nameKey());
    }

    static Component modifiers(DuelView view) {
        return text("modifiers", text("difficulty." + view.difficulty()), view.damage(), view.durability());
    }

    static boolean offer() {
        return phase("LOBBY") && ("invited".equals(current.status()) || "confirm".equals(current.status()));
    }

    public static void accept(DuelView next) {
        boolean change = current == null || next.bout() != current.bout() || !next.phase().equals(current.phase())
                || next.spectating() != current.spectating();
        if (change && !"LOBBY".equals(next.phase())) {
            TeamSignalWheel.cancel();
            TacticalMapInput.cancel();
        }
        if (change || next.camera().equals(pendingCamera)) pendingCamera = null;
        if (!active() || "LOBBY".equals(next.phase())) stageTicks = 0;
        current = next;
        age = 0;
        if (!offer()) shownOffer = Long.MIN_VALUE;
        if (change) openStage = active() && !next.spectating() && (phase("PICK") || phase("PREPARE"));
        DuelAudio.accept(next);
    }

    public static void reset() {
        current = null;
        openStage = false;
        shownOffer = Long.MIN_VALUE;
        pendingCamera = null;
        age = 0;
        DuelAudio.reset();
    }

    public static void send(String action) {
        var mc = Minecraft.getInstance();
        if (mc.getConnection() == null || !ClientPlayNetworking.canSend(DuelActionPayload.TYPE)
                || current == null && !"refresh".equals(action) && !action.startsWith("report_ack ")) return;
        if (action.startsWith("camera:")) pendingCamera = action.substring("camera:".length());
        ClientPlayNetworking.send(new DuelActionPayload(current == null ? 0 : current.revision(), action));
    }

    public static void open() { open(null); }
    public static void open(Screen parent) {
        var mc = Minecraft.getInstance();
        if (mc.player == null) return;
        if (active()) {
            if (current.spectating()) mc.setScreenAndShow(new DuelMenu(parent, false));
            else if (phase("PICK")) mc.setScreenAndShow(new DuelPick());
            else if (phase("PREPARE")) mc.setScreenAndShow(new DuelBuildScreen());
            return;
        }
        mc.setScreenAndShow(new DuelLobby(parent));
        send("refresh");
    }

    public static void pause(Screen parent) {
        if (!active()) return;
        if (current.spectating()) open(parent);
        else if (current.canSurrender()) {
            send("arm");
            Minecraft.getInstance().setScreenAndShow(new DuelMenu(parent, true));
        }
    }

    public static boolean owns(Screen s) {
        return s instanceof DuelResults || s instanceof DuelLobby || s instanceof DuelPick || s instanceof DuelMenu || s instanceof DuelBuildScreen;
    }

    public static void tick(Minecraft mc) {
        if (mc.player == null || mc.level == null || mc.getConnection() == null) return;
        var page = mc.gui.screen();
        if (!ClientDataHolder.modEnabled() && LobbyClient.snapshot() == null) return;
        DuelAudio.tick();
        if (active() && !paused() && !mc.isPaused()) stageTicks++;
        age++;
        // A retry asks only for state. Never replay an invite, consent change or purchase.
        if (age % (page instanceof DuelLobby || active() ? 40 : 100) == 0) send("refresh");
        if (current == null || mc.gui.overlay() != null || page instanceof net.minecraft.client.gui.screens.LevelLoadingScreen) return;
        if (openStage) {
            openStage = false;
            open();
            return;
        }
        if (page instanceof DuelPick && !phase("PICK") || page instanceof DuelBuildScreen && !phase("PREPARE")
                || page instanceof DuelMenu && !active() || page instanceof DuelLobby && active()) {
            mc.setScreenAndShow(null);
            return;
        }
        if (offer() && shownOffer != current.revision()
                && (page == null || page instanceof LobbyScreen || page instanceof DuelLobby)) {
            shownOffer = current.revision();
            if (!(page instanceof DuelLobby)) open(page);
        }
    }
}
