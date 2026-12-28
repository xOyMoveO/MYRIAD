package com.myriad.character.skills.jie;

import com.myriad.registry.ModSounds;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

public final class JieAudio {
    private JieAudio() {}

    static void pose(ServerPlayer p, com.myriad.network.payload.WeaponPosePayload.Move move,int duration) {
        com.myriad.network.payload.WeaponPosePayload.play(p,move,duration);
    }

    static void contact(ServerPlayer p,int ms) {
        pose(p,com.myriad.network.payload.WeaponPosePayload.Move.MARK_TICK,ms);
    }

    static void play(ServerPlayer p, String cue, float pitch) {
        play(p, cue, .58f, pitch);
    }

    static void play(ServerPlayer p, String cue, float volume, float pitch) {
        p.level().playSound(null,p,ModSounds.jie(cue),SoundSource.PLAYERS,volume,pitch);
    }

    static void play(ServerPlayer p, Vec3 at, String cue, float volume, float pitch) {
        p.level().playSound(null,at.x,at.y,at.z,ModSounds.jie(cue),SoundSource.PLAYERS,volume,pitch);
    }

    public static void voice(ServerPlayer p, String cue) {
        var s = JieState.of(p);
        long now = p.level().getGameTime();
        if (now < s.nextVoice && !cue.equals("alone")) return;
        s.nextVoice = now + 65;
        p.connection.send(new net.minecraft.network.protocol.game.ClientboundSoundPacket(
                net.minecraft.core.registries.BuiltInRegistries.SOUND_EVENT.wrapAsHolder(ModSounds.jie(cue)),
                SoundSource.VOICE,p.getX(),p.getEyeY(),p.getZ(),.7f,1,p.getRandom().nextLong()));
    }
}
