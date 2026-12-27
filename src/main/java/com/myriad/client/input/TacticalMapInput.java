package com.myriad.client.input;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.InputConstants.Key;
import com.myriad.MyriadClient;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.TeamSignalClient;
import com.myriad.client.gui.lobby.TacticalSupplyWheel;
import com.myriad.client.gui.lobby.TeamSignalWheel;
import com.myriad.client.overlay.TacticalMapOverlay;
import com.myriad.client.render.MinimapOverlay;
import com.myriad.client.state.MatchScene;
import com.myriad.client.state.MinimapClientState;
import com.myriad.network.NetworkSetup.MinimapSnapshotPayload;
import com.myriad.network.Packets;
import com.myriad.network.payload.MapSignalRequest;
import com.myriad.network.payload.SignalAckRequest;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.entity.Entity;

/** HUD pointer. Never pauses, changes the OS mouse grab or writes to gameplay key mappings. */
public final class TacticalMapInput {
    private static final boolean ENABLED = !Boolean.getBoolean("myriad.disableTacticalMap");
    private static final Set<Key> captured = new HashSet<>();
    private static TacticalMapInput active;

    private final Key key;
    private final Entity camera;
    private final long version;
    private final TacticalMapOverlay.Layout layout;
    private final TacticalMapGesture gesture;
    private MinimapSnapshotPayload snapshot;
    private List<TeamSignalClient.MapSignal> signals;

    private TacticalMapInput(Key key, Minecraft mc, MinimapSnapshotPayload data, TacticalMapOverlay.Layout layout) {
        this.key = key;
        this.camera = mc.getCameraEntity();
        this.version = data.mapVersion();
        this.layout = layout;
        this.gesture = new TacticalMapGesture(layout.area().view(), mc.player.getUUID());
        refresh(data);
    }

    public static boolean enabled() { return ENABLED; }
    public static boolean isOpen() { return active != null; }
    public static void cancel() { active = null; }
    public static int cursorX() { return active == null ? -1 : active.gesture.x(); }
    public static int cursorY() { return active == null ? -1 : active.gesture.y(); }
    public static long targetSerial() {
        var target = active == null ? null : active.gesture.target();
        return target == null || target.signal() == null ? 0 : target.signal().serial();
    }
    public static MinimapOverlay.Area area() { return active == null ? null : active.layout.area(); }

    public static Key recommend(Options options) {
        for (int code : new int[]{InputConstants.KEY_M, InputConstants.KEY_N, InputConstants.KEY_Y,
                InputConstants.KEY_U, InputConstants.KEY_I, InputConstants.KEY_O, InputConstants.KEY_K}) {
            Key candidate = InputConstants.Type.KEYBOARD.getOrCreate(code);
            if (free(options, candidate)) return candidate;
        }
        return null;
    }

    private static boolean free(Options options, Key candidate) {
        for (var mapping : options.keyMappings)
            if (mapping != MyriadClient.KEY_TACTICAL_MAP && mapping.matches(candidate)) return false;
        return true;
    }

    private static boolean allowed(Minecraft mc, MinimapSnapshotPayload data) {
        if (!ENABLED || data == null || !data.configured() || data.mapVersion() <= 0
                || mc.gui.screen() != null || mc.gui.overlay() != null || mc.gui.hud.isHidden()
                || !mc.isWindowActive() || mc.options.keyPlayerList.isDown()
                || MatchScene.cinematic() || MatchScene.preparing() || BattleControls.mapHeld()
                || ClientDataHolder.isTraining() || ClientDataHolder.pickActive() || LobbyClient.drafting()
                || ClientDataHolder.placementType() != 0 || TacticalBeltInput.isPreviewActive()
                || TacticalSupplyWheel.isOpen() || TeamSignalWheel.isOpen()
                || !ClientDataHolder.canFight() || !TeamSignalClient.available()
                || !ClientPlayNetworking.canSend(MapSignalRequest.TYPE)
                || !ClientPlayNetworking.canSend(SignalAckRequest.TYPE)) return false;
        var eye = mc.getCameraEntity();
        return eye != null && eye.isAlive() && !eye.isSpectator()
                && (mc.player.isSpectator() ? eye != mc.player : eye == mc.player && ClientDataHolder.buffTicks("hero_respawn") <= 0);
    }

    private static boolean open(Key key) {
        var mc = Minecraft.getInstance();
        var data = MinimapClientState.snapshot();
        if (MyriadClient.KEY_TACTICAL_MAP.isUnbound() || !MyriadClient.KEY_TACTICAL_MAP.matches(key)
                || !allowed(mc, data) || !free(mc.options, key)) return false;
        // A previously held button belongs to its original cast, attack or placement until release.
        if (mc.options.keyAttack.isDown() || mc.options.keyUse.isDown() || MyriadClient.KEY_SUPPLY_POTION.isDown()
                || MyriadClient.KEY_SKILL_Q.isDown() || MyriadClient.KEY_SKILL_W.isDown()
                || MyriadClient.KEY_SKILL_E.isDown() || MyriadClient.KEY_SKILL_R.isDown()
                || MyriadClient.KEY_SKILL_F.isDown()) return false;
        var layout = TacticalMapOverlay.layout(mc, data);
        if (layout == null) return false;
        active = new TacticalMapInput(key, mc, data, layout);
        return true;
    }

    private void refresh(MinimapSnapshotPayload data) {
        var next = TeamSignalClient.mapSignals(version);
        if (snapshot != data || signals != next) {
            snapshot = data;
            signals = next;
            gesture.targets(layout.area().projection(), data.markers(), next);
        }
    }

    public static void tick(Minecraft mc) {
        if (active == null) return;
        var data = MinimapClientState.snapshot();
        if (!allowed(mc, data) || data.mapVersion() != active.version || mc.getCameraEntity() != active.camera
                || !active.layout.matches(mc, data)) {
            cancel();
            return;
        }
        active.refresh(data);
    }

    /** A release is consumed iff we ate its press. This outlives Esc, focus loss and screen changes. */
    public static boolean handle(Key key, int action) {
        if (action == InputConstants.RELEASE) {
            if (!captured.remove(key)) return false;
            if (active != null) {
                if (active.key.equals(key)) cancel();
                else if (key.getType() == InputConstants.Type.MOUSE && key.getValue() == InputConstants.MOUSE_BUTTON_LEFT) {
                    tick(Minecraft.getInstance());
                    if (active != null) active.confirm(true);
                }
            }
            return true;
        }
        if (action == InputConstants.REPEAT) {
            if (!captured.contains(key)) return false;
            if (active != null && !active.key.equals(key) && key.getType() == InputConstants.Type.KEYBOARD)
                active.arrow(key.getValue());
            return true;
        }
        if (action != InputConstants.PRESS) return false;
        // Some platforms drop releases on focus loss. A new physical press starts a new ownership interval.
        captured.remove(key);
        if (active == null) {
            if (!open(key)) return false;
        } else {
            var mc = Minecraft.getInstance();
            tick(mc);
            if (mc.gui.screen() != null) return false;
            // A press arriving as the visible map becomes invalid must not become an attack.
            if (active != null && !active.key.equals(key)) active.press(key);
        }
        captured.add(key);
        return true;
    }

    private void press(Key input) {
        int code = input.getValue();
        if (input.getType() == InputConstants.Type.MOUSE) {
            if (code == InputConstants.MOUSE_BUTTON_RIGHT) cancel();
            else if (code == InputConstants.MOUSE_BUTTON_LEFT) gesture.press();
        } else if (code == InputConstants.KEY_ESCAPE) cancel();
        else if (code == InputConstants.KEY_TAB) gesture.cycle();
        else if (code == InputConstants.KEY_RETURN || code == InputConstants.KEY_NUMPADENTER) confirm(false);
        else if (code >= InputConstants.KEY_1 && code <= InputConstants.KEY_7) gesture.choose(code - InputConstants.KEY_1);
        else if (code >= InputConstants.KEY_NUMPAD1 && code <= InputConstants.KEY_NUMPAD7) gesture.choose(code - InputConstants.KEY_NUMPAD1);
        else arrow(code);
    }

    private void arrow(int code) {
        int dx = code == InputConstants.KEY_RIGHT ? 3 : code == InputConstants.KEY_LEFT ? -3 : 0;
        int dy = code == InputConstants.KEY_DOWN ? 3 : code == InputConstants.KEY_UP ? -3 : 0;
        gesture.move(dx, dy, layout.width(), layout.height());
    }

    private void confirm(boolean mouseRelease) {
        var command = gesture.confirm(mouseRelease);
        if (command == null) return;
        if (command.acknowledge() > 0) {
            Packets.sendToServer(new SignalAckRequest(version, command.acknowledge()));
        } else {
            Packets.sendToServer(new MapSignalRequest(version, command.point().u(), command.point().v(), command.kind()));
        }
    }

    public static void move(Minecraft mc, double dx, double dy) {
        if (active == null) return;
        var win = mc.getWindow();
        double sx = win.getGuiScaledWidth() / (double) Math.max(1, win.getScreenWidth());
        double sy = win.getGuiScaledHeight() / (double) Math.max(1, win.getScreenHeight());
        active.gesture.move(dx * sx, dy * sy, active.layout.width(), active.layout.height());
    }

    public static void draw(GuiGraphicsExtractor gui) {
        tick(Minecraft.getInstance());
        if (active != null) TacticalMapOverlay.render(gui, active.layout, active.gesture, active.snapshot);
    }
}
