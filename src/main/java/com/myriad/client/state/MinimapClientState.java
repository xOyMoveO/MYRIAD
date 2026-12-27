package com.myriad.client.state;

import com.myriad.network.NetworkSetup;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.Identifier;

/** 客户端最近一次服务端小地图快照。 */
public final class MinimapClientState {
    private MinimapClientState() {}

    private static volatile NetworkSetup.MinimapSnapshotPayload snapshot;

    private static ClientLevel level;
    private static ClientLevel backdropLevel;
    private static Identifier backdrop;

    public static void update(NetworkSetup.MinimapSnapshotPayload payload) {
        if (payload == null || level != Minecraft.getInstance().level
                || snapshot != null && snapshot.mapVersion() != payload.mapVersion()) {
            com.myriad.client.input.TacticalMapInput.cancel();
            com.myriad.client.render.MinimapOverlay.releasePointer();
        }
        level = payload == null ? null : Minecraft.getInstance().level;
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
