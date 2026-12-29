package com.myriad.player;

import com.myriad.client.particle.ParticleEffects;
import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.lane.VisionSystem;
import com.myriad.registry.ModSounds;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

/** Drinking and recalling never grant sight. Vanilla particle and sound packets carry exact positions. */
public final class PlayerCues {
    private PlayerCues() {}

    public static void drink(ServerPlayer player, ParticleOptions particle) {
        var level = player.level();
        var sound = SoundEvents.HONEY_DRINK.value();
        if (!VisionSystem.tactical(player)) {
            level.sendParticles(particle, player.getX(), player.getY() + 1, player.getZ(), 12, .35, .5, .35, .03);
            level.playSound(null, player.blockPosition(), sound, SoundSource.PLAYERS, .8f, 1.2f);
            return;
        }
        var viewers = observers(player);
        for (var viewer : viewers)
            level.sendParticles(viewer, particle, false, false, player.getX(), player.getY() + 1, player.getZ(),
                    12, .35, .5, .35, .03);
        sound(player, viewers, sound, .8f, 1.2f);
    }

    public static void recallRing(ServerPlayer player) {
        // One visibility check per nearby observer per pulse, independent of the number of motes.
        var viewers = VisionSystem.tactical(player) ? observers(player) : null;
        ParticleEffects.ring(player.level(), player.position(), .7, 12, .35f, .8f, .9f, viewers);
    }

    public static void arrival(ServerPlayer player) {
        var wind = ModSounds.foley("wind");
        if (VisionSystem.tactical(player)) sound(player, observers(player), wind, .5f, 1f);
        else player.level().playSound(null, player.blockPosition(), wind, SoundSource.PLAYERS, .5f, 1f);
    }

    private static List<ServerPlayer> observers(ServerPlayer player) {
        var result = new ArrayList<ServerPlayer>();
        for (var viewer : player.level().players()) {
            // Vanilla normal particles reach 32 blocks. Allow for the particle offset and block rounding.
            if (viewer instanceof AiHeroPlayer || viewer.connection == null || viewer.distanceToSqr(player) > 35 * 35
                    || !VisionSystem.tactical(viewer)) continue;
            var eye = HeroRespawnSystem.isWaiting(viewer) ? HeroRespawnSystem.followedAlly(viewer) : viewer;
            if (eye != null && VisionSystem.canSee(eye, player)) result.add(viewer);
        }
        return result;
    }

    private static void sound(ServerPlayer player, List<ServerPlayer> viewers, SoundEvent sound, float volume, float pitch) {
        Vec3 at = Vec3.atCenterOf(player.blockPosition());
        var packet = new ClientboundSoundPacket(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(sound), SoundSource.PLAYERS,
                at.x, at.y, at.z, volume, pitch, player.level().getRandom().nextLong());
        for (var viewer : viewers) {
            if (viewer.distanceToSqr(at) < 16 * 16) viewer.connection.send(packet);
        }
    }
}
