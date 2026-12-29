package com.myriad.character.skills.fenjue.vfx;

import com.myriad.character.skills.fenjue.FlameBurstSkill;
import com.myriad.character.skills.fenjue.FlameMajorAudio;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.network.payload.FlameSkillViewPayload;
import com.myriad.network.Packets;
import java.util.concurrent.atomic.AtomicInteger;
import static com.myriad.network.payload.FlameSkillViewPayload.*;

/** Per-role cosmetics only. Each independent skill still owns its gameplay and timing. */
public final class FlameSkillPresentation {
    private static final AtomicInteger SEQUENCE=new AtomicInteger();
    private FlameSkillPresentation(){}
    public static int play(Cast c,int action,int ticks){int token=SEQUENCE.updateAndGet(n->n==Integer.MAX_VALUE?1:n+1);play(c,action,ticks,token);return token;}
    public static void play(Cast c,int action,int ticks,int token){Packets.sendToPlayer(c.player,new FlameSkillViewPayload(action,ticks,c.wallTime(),token));}
    public static void mobileBurst(Cast c,Runnable release){
        int token=play(c,BURST_READY,FlameBurstSkill.WINDUP_TICKS);boolean[] resolved={false};
        Runnable abort=()->{
            if(resolved[0])return;
            resolved[0]=true;
            play(c,CANCEL,0,token);
            AbilityVisuals.cancelSkill(c);
            FlameMajorAudio.stopBurstCharge(c);
        };
        c.windup(FlameBurstSkill.WINDUP_TICKS,FlameBurstSkill.WINDUP_MOVE_RATE,()->{resolved[0]=true;play(c,BURST_FIRE,10,token);release.run();});
        c.whileActive(FlameBurstSkill.WINDUP_TICKS*4+2,age->{if(resolved[0])return false;
            if(age>0&&!AbilityRuntime.channeling(c.player)){abort.run();return false;}return true;},abort);
    }
}
