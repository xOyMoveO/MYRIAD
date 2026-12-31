package com.myriad.client.render;

import com.myriad.client.ClientDataHolder;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.state.MinimapClientState;
import com.myriad.game.GameManager;
import com.myriad.network.NetworkSetup.MinimapMarker;
import com.myriad.registry.ModParticles;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.util.Mth;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/** Static public sites only. Occupants, timers and fog observations never affect the motes. */
public final class CampMotes {
    // Minimap pins carry X/Z only. This terrain revision places every camp on the Y81 walking plane.
    private static final Identifier COVE = Identifier.parse("myriad:minimap/maps/cherry_rift_frontline_3v3_cove");
    private static final int FLOOR = 81;

    private CampMotes() {}

    public static void tick(Minecraft mc) {
        if (mc.level == null || mc.player == null || mc.isPaused() || mc.getCameraEntity() != mc.player
                || !mc.player.isAlive() || mc.player.isSpectator() || ClientDataHolder.phase() != GameManager.Phase.PLAYING
                || !COVE.equals(MinimapClientState.backdrop())) return;
        var owner = ClientDataHolder.currentPlayerSnapshot(mc);
        var map = MinimapClientState.snapshot();
        if (owner == null || !owner.modEnabled() || owner.training() || !owner.combatActive() || owner.factionId() <= 0
                || map == null || map.mapVersion() == 0) return;

        var density = mc.options.particles().get();
        int period = switch (density) {
            case MINIMAL -> 12;
            case DECREASED -> 8;
            default -> Option.EFFECTS.value() <= 1 ? 8 : 4;
        };
        long tick = mc.level.getGameTime();
        for (var pin : map.markers()) {
            boolean boss = pin.kind() == MinimapMarker.BOSS;
            if (!boss && pin.kind() != MinimapMarker.CAMP) continue;
            if (mc.player.distanceToSqr(pin.x(), FLOOR, pin.z()) > 22 * 22) continue;
            int x = Mth.floor(pin.x()), z = Mth.floor(pin.z());
            long phase = tick + 31L * x + 17L * z;
            if (phase % period != 0 || mc.level.getChunkSource().getChunk(x >> 4, z >> 4, ChunkStatus.FULL, false) == null)
                continue;

            // Successive specks drift up from different patches of soil. No solid perimeter.
            double angle = (phase / period) * 2.399963;
            double radius = (boss ? 2.8 : .95) * (.82 + .24 * Math.sin(angle * 1.7));
            var mote = mc.particleEngine.createParticle(ModParticles.SPIRIT_MOTE.get(),
                    pin.x() + radius * Math.cos(angle), FLOOR + .11, pin.z() + radius * Math.sin(angle),
                    1.0, .83, .46);
            if (mote != null) mote.setLifetime(24);
        }
    }
}
