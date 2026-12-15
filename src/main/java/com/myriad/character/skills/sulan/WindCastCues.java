package com.myriad.character.skills.sulan;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
import net.minecraft.world.phys.Vec3;
import static com.myriad.character.ability.AbilityVfxGeometry.CHARGE;
import static com.myriad.character.skills.sulan.WindCastAnimation.*;

final class WindCastCues {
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

    /** Dash cues carry the leg stage (1/2/3) in the CHARGE radius slot; signal stays compatible. */
    static void dash(Cast cast,AbilitySkill.DashPose phase,Vec3 direction,int stage){
        int signal=switch(phase){
            case START->DASH_START;case MOVING->DASH_HOLD;case FINISH->DASH_STOP;case CANCEL->CANCEL;
        };
        if(phase!=AbilitySkill.DashPose.MOVING||cast.now()%2==0)
            emit(cast,signal,stage,phase==AbilitySkill.DashPose.FINISH?RELEASE_LIFE:REFRESH_LIFE,direction);
    }

    private static void emit(Cast cast,int signal,double progress,int life,Vec3 direction){
        Vec3 from=cast.player.position();
        Vec3 dir=direction==null||direction.lengthSqr()<1E-8?cast.forward(1):direction.normalize();
        AbilityVisuals.emit(cast,CHARGE,from,from.add(dir),progress,signal,life,true);
    }
}
