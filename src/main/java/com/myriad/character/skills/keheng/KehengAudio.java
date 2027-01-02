package com.myriad.character.skills.keheng;

import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.lane.VisionSystem;
import com.myriad.registry.ModSounds;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

/** Sound packets carry coordinates. Keep unseen origins and pending-hit cues private. */
public final class KehengAudio {
    private KehengAudio() {}

    public static void play(ServerPlayer p, String cue) {
        play(p, cue, cue.equals("pulse") ? .32f : .52f, 1);
    }

    public static void play(ServerPlayer p, String cue, float volume, float pitch) {
        playAt(p.level(), p.position(), cue, volume, pitch);
    }

    static void receipt(ServerPlayer p) {
        if (p.connection != null && !(p instanceof AiHeroPlayer))
            p.connection.send(packet(p.level(), p.position(), "receipt", .30f, 1f));
    }

    public static void playAt(ServerLevel level, Vec3 pos, String cue, float volume, float pitch) {
        var sound = packet(level, pos, cue, volume, pitch);
        for (var viewer : level.players()) {
            if (viewer instanceof AiHeroPlayer || viewer.connection == null || viewer.distanceToSqr(pos) > 256) continue;
            if (!VisionSystem.tactical(viewer) || VisionSystem.canSeePosition(viewer, pos))
                viewer.connection.send(sound);
        }
    }

    private static ClientboundSoundPacket packet(ServerLevel level, Vec3 pos, String cue, float volume, float pitch) {
        return new ClientboundSoundPacket(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(ModSounds.keheng(cue)),
                SoundSource.PLAYERS, pos.x, pos.y, pos.z, volume, pitch, level.getGameTime());
    }
}
