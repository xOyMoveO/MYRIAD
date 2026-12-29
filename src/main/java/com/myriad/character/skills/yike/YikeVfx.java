package com.myriad.character.skills.yike;

import com.myriad.character.ability.*;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.game.lane.VisionSystem;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import com.myriad.network.Packets;
import static com.myriad.character.ability.AbilityVfxGeometry.*;

/** Original prismatic recipes: explicit stages, owned flights and visibility-safe attached marks. */
public final class YikeVfx {
    public static final int THEME=12;
    public static final int BASIC=1,IMPACT=2,DENIAL_WARNING=3,DENIAL_BURST=4,FIXED=5,MOBILE=6,
        MUZZLE=7,HEAVY=8,HEAVY_WARNING=9,HEAVY_IMPACT=10,BEAM=11,BEAM_HIT=12,BEAM_CHARGE=13,
        MARK1=14,MARK2=15,MARK_BURST=16,BARRIER=17,DEPLOY=18,EXIT=19,DISSIPATE=20,LAST_MUZZLE=21,
        BASIC_HIT=22,MUZZLE_CHARGE=23,BEAM_END=24,PRISM=25,REFRACT_BURST=26,
        SHELL_REFRACT_1=27,SHELL_REFRACT_2=28,SPLIT_BEAM=29,MOBILE_HASTE=30,PRISM_SHATTER=31,SHRAPNEL=32, FIXED_SHELL=33, MOBILE_SHELL=34;
    private YikeVfx(){}
    private static int signal(String name){return switch(name){
        case "basic_muzzle"->BASIC;case "basic_hit"->BASIC_HIT;case "muzzle_charge"->MUZZLE_CHARGE;
        case "impact"->IMPACT;case "denial_warning"->DENIAL_WARNING;case "denial_burst"->DENIAL_BURST;
        case "fixed"->FIXED;case "mobile"->MOBILE;case "muzzle"->MUZZLE;case "last_muzzle"->LAST_MUZZLE;
        case "heavy"->HEAVY;case "heavy_warning"->HEAVY_WARNING;case "heavy_impact"->HEAVY_IMPACT;
        case "beam"->BEAM;case "beam_hit"->BEAM_HIT;case "beam_charge"->BEAM_CHARGE;case "beam_end"->BEAM_END;
        case "mark_1"->MARK1;case "mark_2"->MARK2;case "mark_burst"->MARK_BURST;case "barrier"->BARRIER;
        case "deploy"->DEPLOY;case "exit"->EXIT;case "prism"->PRISM;case "refract_burst"->REFRACT_BURST;
        case "split_beam"->SPLIT_BEAM;case "mobile_haste"->MOBILE_HASTE;case "prism_shatter"->PRISM_SHATTER;
        default->DISSIPATE;};}
    /** Clip a short muzzle effect segment so near-wall shots never flash behind a solid block. */
    public static Vec3 clipMuzzleAhead(ServerPlayer p,Vec3 from,Vec3 direction,double maxLength){
        Vec3 dir=direction.lengthSqr()<1E-10?new Vec3(0,0,1):direction.normalize();
        Vec3 target=from.add(dir.scale(maxLength));
        var hit=p.level().clip(new ClipContext(from,target,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p));
        if(hit.getType()==HitResult.Type.MISS)return target;
        double dist=Math.max(.02,from.distanceTo(hit.getLocation())-.025);
        return from.add(dir.scale(dist));
    }
    public static void event(AbilityRuntime.Cast c,String name,Vec3 from,Vec3 to,float radius,int life){
        int signal=signal(name);if(signal==EXIT){cancel(c.player,c.skill.index());YikeAudio.play(c.player,"close",from,.4f,1);return;}
        boolean preparing=signal==MUZZLE_CHARGE||signal==BEAM_CHARGE||signal==DEPLOY;
        int kind=signal==BEAM||signal==BEAM_END||signal==SPLIT_BEAM?AbilityVfxGeometry.BEAM:preparing?CHARGE:signal==DENIAL_WARNING||signal==HEAVY_WARNING?SEAL:signal==BARRIER||signal==MOBILE_HASTE?SHIELD:BURST;
        int anchor=-1;
        if(signal==FIXED||signal==MOBILE){Vec3 direction=to.subtract(from);from=c.player.position().add(0,.055,0);to=from.add(direction);anchor=c.player.getId();}
        int instance=preparing||signal==MUZZLE||signal==LAST_MUZZLE||signal==BEAM||signal==BEAM_END||signal==HEAVY_WARNING?Math.max(1,c.castId()):0;
        send(c.player,new AbilityVfxPayload(c.player.getId(),anchor,THEME,c.skill.index(),kind,from,to,radius,signal,preparing?3:Math.clamp(life,1,120),c.wallTime(),false,instance));
        if(signal==FIXED||signal==MOBILE)YikeAudio.play(c.player,"deploy",from,.5f,signal==MOBILE?1.1f:1);
    }
    /** Called by the existing state sync: the server's local-action progress owns every preparation frame. */
    public static void preparingFrame(AbilityRuntime.Cast c){
        if(c==null||c.phase()!=AbilityRuntime.Phase.WINDUP)return;
        int signal=switch(c.skill.index()){case 2,6->MUZZLE_CHARGE;case 4,5->DEPLOY;case 7->BEAM_CHARGE;default->0;};
        if(signal==0)return;
        Vec3 from=c.player.getEyePosition();
        Vec3 direction=c.skill.index()==6&&c.point!=null?YikeProjectiles.launchAim(c)
                :YikeStance.active(c.player)?YikeStance.aim(c.player):c.player.getLookAngle();
        Vec3 to=clipMuzzleAhead(c.player,from,direction,.45);
        float phase=signal+.4f*Math.clamp(c.windupProgress(),0,1);
        float radius=signal==BEAM_CHARGE?.625f:c.skill.index()==6?.46f:.35f;
        send(c.player,new AbilityVfxPayload(c.player.getId(),-1,THEME,c.skill.index(),CHARGE,from,to,radius,phase,3,c.wallTime(),false,Math.max(1,c.castId())));
    }
    public static void prism(AbilityRuntime.Cast c,int instance,Vec3 pos,Vec3 forward,int hitsTaken){
        Vec3 from=pos.add(0,.05,0),to=from.add(forward.scale(2.0));
        float integrity=hitsTaken>0?.85f:1.15f;
        send(c.player,new AbilityVfxPayload(c.player.getId(),-1,THEME,3,BURST,from,to,integrity,PRISM,6,c.wallTime(),false,instance));
    }
    public static void splitBeam(AbilityRuntime.Cast c,int instance,Vec3 from,Vec3 to){
        send(c.player,new AbilityVfxPayload(c.player.getId(),-1,THEME,7,AbilityVfxGeometry.BEAM,from,to,.625f,SPLIT_BEAM,2,c.wallTime(),false,instance));
    }
    /** A visual-only four-tick contraction follows the cancellation; it never emits a hit accent. */
    public static void beamEnd(AbilityRuntime.Cast c,Vec3 from,Vec3 to){event(c,"beam_end",from,to,.625f,4);}
    public static void target(AbilityRuntime.Cast c,String name,LivingEntity target,float radius,int life){
        var from=target.position().add(0,target.getBbHeight()*.55,0);
        send(c.player,new AbilityVfxPayload(c.player.getId(),target.getId(),THEME,c.skill.index(),SHIELD,from,from.add(c.player.getLookAngle()),radius,signal(name),life,c.wallTime(),false));
    }
    public static void flight(AbilityRuntime.Cast c,Vec3 from,Vec3 to,boolean heavy,int instance){
        flight(c,from,to,heavy?HEAVY:0,heavy?.36f:.14f,instance);
    }
    public static void flight(AbilityRuntime.Cast c,Vec3 from,Vec3 to,int flightSignal,float radius,int instance){
        send(c.player,new AbilityVfxPayload(c.player.getId(),-1,THEME,c.skill.index(),FLIGHT,from,to,radius,flightSignal,3,c.wallTime(),false,instance));
    }
    public static void basicFlight(AbilityRuntime.Cast c,Vec3 from,Vec3 to,int instance){send(c.player,new AbilityVfxPayload(c.player.getId(),-1,THEME,2,FLIGHT,from,to,.10f,BASIC,2,c.wallTime(),false,instance));}
    public static void finish(AbilityRuntime.Cast c,int instance){sendAll(c.player,new AbilityVfxPayload(c.player.getId(),-1,THEME,c.skill.index(),CANCEL,Vec3.ZERO,Vec3.ZERO,0,2,1,c.wallTime(),false,instance));}
    public static void cancel(ServerPlayer p,int index){sendAll(p,new AbilityVfxPayload(p.getId(),-1,THEME,index,CANCEL,Vec3.ZERO,Vec3.ZERO,0,1,1,p.level().getGameTime(),false));}
    private static void sendAll(ServerPlayer p,AbilityVfxPayload packet){for(var viewer:p.level().players())Packets.sendToPlayer(viewer,packet);}
    private static void send(ServerPlayer p,AbilityVfxPayload packet){
        if(!packet.valid())return;
        for(var viewer:p.level().players()){
            if(viewer.position().distanceToSqr(packet.from())>Math.pow(64+packet.radius(),2)&&viewer.position().distanceToSqr(packet.to())>Math.pow(64+packet.radius(),2))continue;
            if(viewer!=p&&!VisionSystem.canSeePosition(viewer,packet.from())&&!VisionSystem.canSeePosition(viewer,packet.to()))continue;
            if(packet.anchor()>=0&&p.level().getEntity(packet.anchor()) instanceof LivingEntity target&&!VisionSystem.canSee(viewer,target))continue;
            Packets.sendToPlayer(viewer,packet);
        }
    }
}
