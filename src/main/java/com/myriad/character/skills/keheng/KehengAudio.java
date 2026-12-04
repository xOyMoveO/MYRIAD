package com.myriad.character.skills.keheng;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;
public final class KehengAudio {
    private KehengAudio(){}
    public static void play(ServerPlayer p,String cue){play(p,cue,cue.equals("pulse")?.22f:.42f,1);}
    public static void play(ServerPlayer p,String cue,float volume,float pitch){
        p.level().playSound(null,p.blockPosition(),com.myriad.registry.ModSounds.keheng(cue),SoundSource.PLAYERS,volume,pitch);
    }
    public static void playAt(ServerLevel level,Vec3 pos,String cue,float volume,float pitch){
        level.playSound(null,pos.x,pos.y,pos.z,com.myriad.registry.ModSounds.keheng(cue),SoundSource.PLAYERS,volume,pitch);
    }
}
