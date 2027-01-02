package com.myriad.client.input;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.InputConstants.Key;
import com.myriad.MyriadClient;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import com.myriad.client.hud.TeamHudOverlay;
import com.myriad.client.input.TacticalMapGesture.Share;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.network.payload.SignalStatusRequest;
import com.myriad.client.TeamSignalClient;
import com.myriad.client.gui.lobby.TacticalSupplyWheel;
import com.myriad.client.gui.lobby.TeamSignalWheel;
import com.myriad.client.overlay.TacticalMapOverlay;
import com.myriad.client.render.MinimapOverlay;
import com.myriad.client.render.RealmMapLayer;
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
    private final Set<Key> held = new HashSet<>();
    private final boolean toggle;
    private final long opened = net.minecraft.util.Util.getMillis();
    private boolean stable;
    private final Entity camera;
    private Share pressedShare;
    private RealmMapLayer.Selection realmPoint;
    private Set<java.util.UUID> lowAllies = Set.of();
    private int refreshedTick = -1;
    private final long version;
    private final TacticalMapOverlay.Layout layout;
    private final TacticalMapGesture gesture;
    private MinimapSnapshotPayload snapshot;
    private com.myriad.network.payload.MapIntelPayload intel;
    private List<TeamSignalClient.MapSignal> signals;

    private TacticalMapInput(Key key, Minecraft mc, MinimapSnapshotPayload data, TacticalMapOverlay.Layout layout) {
        this.key = key;
        this.camera = mc.getCameraEntity();
        this.toggle = data.expanded() && Option.MAP_TOGGLE.on();
        this.stable = !data.expanded() || Option.MAP_LOW.on() || !Option.ANIMATIONS.on() || LobbyClient.reducedMotion();
        this.version = data.mapVersion();
        this.layout = layout;
        this.gesture = new TacticalMapGesture(layout.area().view(), mc.player.getUUID(), data.expanded(), net.minecraft.util.Util::getMillis);
        gesture.terrainDistance(point -> RealmMapLayer.distanceSquared(layout.area(),point));
        refresh(data);
    }

    public static boolean enabled() { return ENABLED; }
    public static boolean isOpen() { return active != null; }
    public static void cancel() { active = null; RealmMapLayer.follow(); }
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
            if (free(options, candidate) && java.util.Arrays.stream(options.debugKeys).noneMatch(k -> k.matches(candidate)))
                return candidate;
        }
        return null;
    }

    private static boolean free(Options options, Key candidate) {
        return TacticalMapKeys.conflict(options, candidate, false) == null;
    }

    private static boolean allowed(Minecraft mc, MinimapSnapshotPayload data) {
        if (!ENABLED || data == null || !data.configured() || data.mapVersion() <= 0
                || mc.gui.screen() != null || mc.gui.overlay() != null || mc.gui.hud.isHidden()
                || !mc.isWindowActive() || mc.options.keyPlayerList.isDown()
                || MatchScene.cinematic() || MatchScene.preparing() || BattleControls.mapHeld()
                || ClientDataHolder.isTraining() || ClientDataHolder.pickActive() || LobbyClient.drafting()
                || ClientDataHolder.isChanneling() || LuoxiaInput.drawing() || mc.player == null || mc.player.isUsingItem()
                || ClientDataHolder.placementType() != 0 || TacticalBeltInput.isPreviewActive()
                || TacticalSupplyWheel.isOpen() || TeamSignalWheel.isOpen() || com.myriad.client.gui.lobby.TwinWheel.isOpen()
                || !ClientDataHolder.canFight() || !TeamSignalClient.available()
                || !ClientPlayNetworking.canSend(MapSignalRequest.TYPE)
                || data.expanded() && !ClientPlayNetworking.canSend(SignalStatusRequest.TYPE)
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
        int tick = Minecraft.getInstance().player.tickCount;
        var live = MinimapClientState.intel();
        var frame = live == null ? null : live.frame();
        if (snapshot == data && intel == frame && signals == next && refreshedTick == tick) return;
        refreshedTick = tick;
        var low = new HashSet<java.util.UUID>();
        for (var ally : TeamHudOverlay.members()) {
            if (ally.online() && ally.health() > 0 && ally.health() < ally.maxHealth() * .25f) low.add(ally.id());
        }
        if (snapshot != data || intel != frame || signals != next || !lowAllies.equals(low)) {
            intel = frame;
            snapshot = data;
            signals = next;
            lowAllies = low;
            gesture.targets(layout.area().projection(), data.markers(), next, ClientDataHolder.get().factionId(), low, intel);
        }
    }

    public static void tick(Minecraft mc) {
        if (active == null) return;
        var data = MinimapClientState.snapshot();
        if (!allowed(mc, data) || data.mapVersion() != active.version || mc.getCameraEntity() != active.camera
                || data.expanded() != active.gesture.expanded() || !active.layout.matches(mc, data)) {
            cancel();
            return;
        }
        active.refresh(data);
    }

    /** A release is consumed iff we ate its press. This outlives Esc, focus loss and screen changes. */
    public static boolean handle(Key key, int action) {
        if (action == InputConstants.RELEASE) {
            if (!captured.remove(key)) return false;
            if (active != null && active.held.remove(key)) {
                tick(Minecraft.getInstance());
                if (active == null) return true;
                if (active.key.equals(key)) {
                    if (!active.toggle) cancel();
                } else if (key.getType() == InputConstants.Type.MOUSE && key.getValue() == InputConstants.MOUSE_BUTTON_LEFT) {
                    active.confirm(true);
                }
                if (active != null && active.toggle && active.held.isEmpty()) active.gesture.rearm();
            }
            return true;
        }
        if (action == InputConstants.REPEAT) {
            if (!captured.contains(key)) return false;
            if (active != null && active.held.contains(key) && !active.key.equals(key)
                    && key.getType() == InputConstants.Type.KEYBOARD)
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
            if (active != null) {
                if (active.key.equals(key)) {
                    if (active.toggle) cancel();
                } else if (movement(mc.options, key)) {
                    return false; // Vanilla owns both edges, even when the player releases after closing.
                } else active.press(key);
            }
        }
        if (active != null) active.held.add(key);
        captured.add(key);
        return true;
    }

    private static boolean movement(Options o, Key key) {
        if (!(o.keyUp.matches(key) || o.keyDown.matches(key) || o.keyLeft.matches(key) || o.keyRight.matches(key)))
            return false;
        for (var mapping : o.keyMappings) {
            if (mapping != o.keyUp && mapping != o.keyDown && mapping != o.keyLeft && mapping != o.keyRight
                    && mapping.matches(key) && !java.util.Arrays.asList(o.debugKeys).contains(mapping)) return false;
        }
        return true;
    }

    private Share hover() {
        if (!gesture.expanded()) return null;
        var choices = TacticalStatus.choices();
        int row = layout.statusRow(gesture.x(), gesture.y());
        return row >= 0 && row < choices.size() ? choices.get(row) : null;
    }

    private RealmMapLayer.Selection realmPoint() {
        var target = gesture.target();
        return target == null || target.facility() != -1 || target.signal() != null ? null
                : RealmMapLayer.select(layout.area(), target.point());
    }

    private void press(Key input) {
        if (MyriadClient.KEY_BATTLEFIELD.matches(input) && RealmMapLayer.cycle()) {
            pressedShare = null;
            realmPoint = null;
            gesture.cancelDraft();
            return;
        }
        int code = input.getValue();
        if (input.getType() == InputConstants.Type.MOUSE) {
            if (code == InputConstants.MOUSE_BUTTON_RIGHT) cancel();
            else if (code == InputConstants.MOUSE_BUTTON_LEFT && stable) {
                pressedShare = hover();
                if (pressedShare == null) {
                    gesture.press();
                    realmPoint = realmPoint();
                }
            }
        } else if (code == InputConstants.KEY_ESCAPE) {
            if (gesture.submitted() || !gesture.cancelDraft()) cancel();
            pressedShare = null;
        } else if (code == InputConstants.KEY_8) gesture.openMenu();
        else if (code == InputConstants.KEY_9 && gesture.expanded()) {
            var choices = TacticalStatus.choices();
            int index = choices.indexOf(gesture.share());
            gesture.status(choices.get((index + 1) % choices.size()), false);
        } else if (code == InputConstants.KEY_TAB) gesture.cycle();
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
        if (!stable) return;
        TacticalMapGesture.Command command;
        var selected = mouseRelease ? realmPoint : realmPoint();
        if (mouseRelease) realmPoint = null;
        if (mouseRelease && pressedShare != null) {
            var current = hover();
            var previous = pressedShare;
            pressedShare = null;
            if (current == null || current.status() != previous.status()) return;
            command = gesture.status(current, true);
        } else if (!mouseRelease && gesture.share() != null) {
            var current = TacticalStatus.choices().stream()
                    .filter(choice -> choice.status() == gesture.share().status()).findFirst().orElse(null);
            command = gesture.status(current, true);
        } else command = gesture.confirm(mouseRelease);
        if (command == null) return;
        if (command.status() != null) {
            Packets.sendToServer(new SignalStatusRequest(version, command.status()));
        } else if (command.acknowledge() > 0) {
            Packets.sendToServer(new SignalAckRequest(version, command.acknowledge(), command.reply()));
        } else {
            var point = selected == null || command.session() != 0 ? command.point() : RealmMapLayer.resolve(layout.area(), selected);
            if (point == null) return;
            Packets.sendToServer(new MapSignalRequest(version, point.u(), point.v(), command.kind(),
                    command.session(), command.observed()));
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
        if (active == null) return;
        var map = active;
        float t = map.stable ? 1 : Math.clamp((net.minecraft.util.Util.getMillis() - map.opened)/150f, 0f, 1f);
        if (t < 1) {
            TacticalMapOverlay.opening(gui, map.layout, map.snapshot, t);
            return;
        }
        TacticalMapOverlay.render(gui, map.layout, map.gesture, map.snapshot);
        map.stable = true;
    }
}
