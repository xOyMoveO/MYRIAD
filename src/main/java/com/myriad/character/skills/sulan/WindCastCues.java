package com.myriad.character.skills.sulan;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.Packets;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import static com.myriad.character.ability.AbilityVfxGeometry.CHARGE;
import static com.myriad.character.skills.sulan.WindCastAnimation.*;

final class WindCastCues {
    private static final double OBSERVER_RANGE_SQR = 64.0 * 64.0;

    private WindCastCues(){}

    static void release(Cast cast){release(cast,cast.forward(1));}
    static void release(Cast cast,Vec3 direction){release(cast,direction,0);}
    /** Stage 0 = outward spin on domain open; stage 1 = inward feather reassemble on collapse. */
    static void release(Cast cast,Vec3 direction,double stage){emit(cast,CAST,stage,RELEASE_LIFE,direction);}

    static void windup(Cast cast,boolean active){
        if(!active||cast.windupProgress()==0||cast.now()%2==0)
            emit(cast,active?WINDUP:CANCEL,cast.windupProgress()*16,REFRESH_LIFE,cast.forward(1));
    }

    static void dash(Cast cast,AbilitySkill.DashPose phase,Vec3 direction){
        dash(cast,phase,direction,0);
    }

    /** Dash cues carry the leg stage (Q: 1/2/3; R-A finish: 1 = planned final eye detonated, 0 = aborted/stopped). */
    static void dash(Cast cast,AbilitySkill.DashPose phase,Vec3 direction,int stage){
        int signal=switch(phase){
            case START->DASH_START;case MOVING->DASH_HOLD;case FINISH->DASH_STOP;case CANCEL->CANCEL;
        };
        if(phase!=AbilitySkill.DashPose.MOVING||cast.now()%2==0)
            emit(cast,signal,stage,phase==AbilitySkill.DashPose.FINISH?RELEASE_LIFE:REFRESH_LIFE,direction);
    }

    /** Boomerang in-flight feather-detached hold: 0=outbound, 1=returning, 2=borrowed-wind boosted. */
    static void boomerangHold(Cast cast,boolean returning,boolean boosted,Vec3 direction){
        double state=boosted?2.0:(returning?1.0:0.0);
        emit(cast,BOOMERANG_HOLD,state,REFRESH_LIFE,direction);
    }

    /** Boomerang caught cleanly by owner: 0=normal catch, 1=boosted catch. */
    static void boomerangCatch(Cast cast,boolean boosted,Vec3 direction){
        emit(cast,BOOMERANG_CATCH,boosted?1.0:0.0,RELEASE_LIFE,direction);
    }

    /** Boomerang stopped by wind wall / solid wall / timeout without catching: never fakes catch recoil. */
    static void boomerangDissipate(Cast cast,boolean windBlocked,Vec3 direction){
        emit(cast,BOOMERANG_DISSIPATE,windBlocked?1.0:0.0,RELEASE_LIFE,direction);
    }

    /** Basic-attack swing cue (variant: 0=normal, 1=PA empowered, 2=PB empowered; radius: combo index 0..2). */
    static void basicSwing(ServerPlayer owner,int comboIndex,int empoweredKind){
        if(owner==null||!(owner.level() instanceof ServerLevel level))return;
        Vec3 from=owner.position();
        Vec3 look=owner.getLookAngle();
        Vec3 dir=look.lengthSqr()<1E-8?new Vec3(0,0,1):look.normalize();
        Vec3 to=from.add(dir);
        int variant=Math.clamp(empoweredKind,0,2);
        int combo=Math.floorMod(comboIndex,3);
        long now=level.getGameTime();
        if(owner.connection!=null){
            var personal=new AbilityVfxPayload(owner.getId(),-1,4,variant,CHARGE,
                    from,to,combo,BASIC_SWING,RELEASE_LIFE,now,true);
            if(personal.valid())Packets.sendToPlayer(owner,personal);
        }
        emitToObservers(owner,variant,BASIC_SWING,combo,RELEASE_LIFE,from,to,now);
    }

    private static void emit(Cast cast,int signal,double progress,int life,Vec3 direction){
        Vec3 from=cast.player.position();
        Vec3 dir=direction==null||direction.lengthSqr()<1E-8?cast.forward(1):direction.normalize();
        Vec3 to=from.add(dir);
        AbilityVisuals.emit(cast,CHARGE,from,to,progress,signal,life,true);
        emitToObservers(cast.player,cast.skill.index(),signal,progress,life,from,to,cast.wallTime());
    }

    private static void emitToObservers(ServerPlayer owner,int variant,int signal,double progress,int life,
                                        Vec3 from,Vec3 to,long started){
        if(owner==null||!(owner.level() instanceof ServerLevel level))return;
        // SERVER_STOPPED cancels active casts after chunk storage has closed. A sight ray can block there.
        if(level.getServer().isStopped())return;
        var payload=new AbilityVfxPayload(owner.getId(),-1,4,variant,CHARGE,
                from,to,(float)progress,signal,life,started,false);
        if(!payload.valid())return;
        Vec3 chest=owner.position().add(0,1.0,0);
        Vec3 eye=owner.getEyePosition();
        for(ServerPlayer viewer:level.players()){
            if(viewer==null||viewer==owner||viewer.connection==null)continue;
            if(viewer.level()!=level||owner.isInvisibleTo(viewer))continue;
            if(viewer.position().distanceToSqr(from)>OBSERVER_RANGE_SQR)continue;
            if(!VisionSystem.canSee(viewer,owner))continue;
            if(!lineOfSightClear(level,viewer,chest)&&!lineOfSightClear(level,viewer,eye))continue;
            Packets.sendToPlayer(viewer,payload);
        }
    }

    private static boolean lineOfSightClear(ServerLevel level,ServerPlayer viewer,Vec3 targetPoint){
        return level.clip(new ClipContext(viewer.getEyePosition(),targetPoint,
                ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,viewer))
                .getType()==HitResult.Type.MISS;
    }
}
