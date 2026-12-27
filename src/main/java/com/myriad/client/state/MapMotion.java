package com.myriad.client.state;

import com.myriad.network.NetworkSetup.MinimapMarker;
import com.myriad.network.payload.MapIntelPayload;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.util.Mth;

/** One segment between consecutive, authorized samples. Never a source of markers or target coordinates. */
public record MapMotion(double x, double z, float yaw) {
    private static final double MAX_BLOCKS_PER_TICK = 1.5;

    public static MapMotion between(MapMotion from, MapMotion to, double elapsed, int duration) {
        if (from == null || elapsed < 0 || elapsed >= duration) return to;
        double dx = to.x - from.x, dz = to.z - from.z;
        // Drop discontinuities such as teleports instead of drawing a fictitious route across the map.
        double limit = MAX_BLOCKS_PER_TICK * duration;
        if (dx * dx + dz * dz > limit * limit) return to;
        double t = elapsed / duration;
        float heading = Float.isFinite(from.yaw) && Float.isFinite(to.yaw)
                ? Mth.rotLerp((float)t, from.yaw, to.yaw) : to.yaw;
        return new MapMotion(from.x + dx * t, from.z + dz * t, heading);
    }

    public static MapMotion of(MinimapMarker marker) {
        return new MapMotion(marker.x(), marker.z(), marker.yaw());
    }

    public static MapMotion of(MapIntelPayload.Contact contact) {
        return new MapMotion(contact.x(), contact.z(), Float.NaN);
    }

    static Map<UUID, MapMotion> allies(List<MinimapMarker> previous, List<MinimapMarker> current) {
        var result = new HashMap<UUID, MapMotion>();
        for (var marker : current) {
            if (marker.kind() != 0 && marker.kind() != 1 || marker.playerId().equals(MinimapMarker.NO_PLAYER)) continue;
            for (var old : previous) {
                if (marker.kind() == old.kind() && marker.factionId() == old.factionId()
                        && marker.playerId().equals(old.playerId())) {
                    result.put(marker.playerId(), of(old));
                    break;
                }
            }
        }
        return result;
    }
}
