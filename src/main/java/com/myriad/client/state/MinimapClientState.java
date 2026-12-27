package com.myriad.client.state;

import com.myriad.network.NetworkSetup;
import com.myriad.client.ClientDataHolder;
import com.myriad.network.payload.MapIntelPayload;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.Identifier;

/** 客户端最近一次服务端小地图快照。 */
public final class MinimapClientState {
    private MinimapClientState() {}

    private static volatile NetworkSetup.MinimapSnapshotPayload snapshot;

    private static Map<UUID, MapMotion> allies = Map.of();
    private static long received;
    private static ClientLevel level;
    private static ClientLevel backdropLevel;
    private static Identifier backdrop;
    private static final MapKnowledge intel = new MapKnowledge();

    private static boolean matches(MapIntelPayload p) {
        var mc = Minecraft.getInstance();
        var map = snapshot();
        var eye = mc.getCameraEntity();
        var owner = ClientDataHolder.currentPlayerSnapshot(mc);
        return map != null && p != null && map.mapVersion() == p.version() && map.sightSession() == p.session()
                && mc.level != null && mc.level.dimension().identifier().toString().equals(p.dimension())
                && owner != null && owner.factionId() == p.faction() && owner.combatActive() && !owner.training()
                && eye != null && eye.getId() == p.eye() && eye.isAlive() && !eye.isSpectator()
                && (mc.player.isSpectator() ? eye != mc.player && ClientDataHolder.buffTicks("hero_respawn") > 0
                        : eye == mc.player);
    }

    public static void receive(MapIntelPayload payload) {
        if (matches(payload)) intel.accept(payload, level.getGameTime());
    }

    public static MapKnowledge intel() {
        if (!matches(intel.frame())) {
            if (intel.frame() != null) intel.reset();
            return null;
        }
        return intel.fresh(level.getGameTime()) ? intel : null;
    }

    public static MapMotion position(NetworkSetup.MinimapMarker marker, double now) {
        return MapMotion.between(allies.get(marker.playerId()), MapMotion.of(marker), now - received, 1);
    }

    public static void update(NetworkSetup.MinimapSnapshotPayload payload) {
        var current = Minecraft.getInstance().level;
        long now = current == null ? 0 : current.getGameTime();
        allies = Map.of();
        if (payload == null || level != current
                || snapshot != null && (snapshot.mapVersion() != payload.mapVersion()
                    || snapshot.sightSession() != payload.sightSession())) {
            intel.reset();
            com.myriad.client.input.TacticalMapInput.cancel();
            com.myriad.client.render.MinimapOverlay.releasePointer();
        } else if (payload.sightSession() > 0 && snapshot != null && now == received + 1) {
            allies = MapMotion.allies(snapshot.markers(), payload.markers());
        }
        received = now;
        level = payload == null ? null : current;
        snapshot = payload;
        if (payload == null) updateBackdrop(null);
    }

    public static NetworkSetup.MinimapSnapshotPayload snapshot() {
        return level == Minecraft.getInstance().level ? snapshot : null;
    }

    public static void updateBackdrop(Identifier texture) {
        backdropLevel = Minecraft.getInstance().level;
        backdrop = texture;
    }

    public static Identifier backdrop() {
        return backdropLevel == Minecraft.getInstance().level && configured() ? backdrop : null;
    }

    public static boolean configured() {
        var current = snapshot();
        return current != null && current.configured();
    }

}
