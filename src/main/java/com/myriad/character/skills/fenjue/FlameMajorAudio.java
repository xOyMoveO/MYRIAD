package com.myriad.character.skills.fenjue;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.registry.ModSounds;
import net.minecraft.network.protocol.game.ClientboundStopSoundPacket;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

/** Skill-owned recorded cues. Positional server playback, no client echo or persistent audio loop. */
public final class FlameMajorAudio {
    private FlameMajorAudio(){}
    public static void cageCast(Cast c,Vec3 at){play(c,at,ModSounds.FENJUE_CAGE_CAST.get(),.48f);}
    public static void cageOpen(Cast c,Vec3 at){play(c,at,ModSounds.FENJUE_CAGE_OPEN.get(),.64f);}
    public static void cageRim(Cast c,Vec3 at,boolean redBlade){
        play(c,at,SoundEvents.CHAIN_PLACE,.55f,.72f);
        if(redBlade)play(c,at,SoundEvents.GENERIC_EXPLODE.value(),.48f,1.45f);
    }
    public static void cageExpire(Cast c,Vec3 at){play(c,at,SoundEvents.FIRE_EXTINGUISH,.18f,.95f);}
    public static void burstCharge(Cast c){play(c,c.player.position(),ModSounds.FENJUE_BURST_CHARGE.get(),.48f);}
    public static void stopBurstCharge(Cast c){
        var stop=new ClientboundStopSoundPacket(ModSounds.FENJUE_BURST_CHARGE.get().location(),SoundSource.PLAYERS);
        var origin=c.player.position();
        if(c.player.connection!=null)c.player.connection.send(stop);
        for(var viewer:c.player.level().players()){
            if(viewer!=c.player&&viewer.position().distanceToSqr(origin)<=48*48)viewer.connection.send(stop);
        }
    }
    public static void burstRelease(Cast c){play(c,c.player.position(),ModSounds.FENJUE_BURST_RELEASE.get(),.74f);}
    public static void seaJump(Cast c){play(c,c.player.position(),ModSounds.FENJUE_SEA_JUMP.get(),.52f);}
    public static void seaImpact(Cast c,Vec3 at){play(c,at,ModSounds.FENJUE_SEA_IMPACT.get(),.78f);}
    public static void seaOverheatStun(Cast c,Vec3 at){play(c,at,SoundEvents.ANVIL_LAND,.24f,.62f);}
    public static void armor(Cast c){play(c,c.player.position(),ModSounds.FENJUE_ARMOR_IGNITE.get(),.58f);}
    public static void armorBreak(Cast c){play(c,c.player.position(),SoundEvents.GLASS_BREAK,.42f,.78f);}
    public static void burning(Cast c,Vec3 at){play(c,at,SoundEvents.FIRE_AMBIENT,.22f);}
    private static void play(Cast c,Vec3 at,SoundEvent sound,float volume){play(c,at,sound,volume,1f);}
    private static void play(Cast c,Vec3 at,SoundEvent sound,float volume,float pitch){
        if(!AbilityRuntime.valid(c.player))return;
        c.player.level().playSound(null,at.x,at.y,at.z,sound,SoundSource.PLAYERS,volume,pitch);
    }
}
