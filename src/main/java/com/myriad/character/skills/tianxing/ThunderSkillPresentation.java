package com.myriad.character.skills.tianxing;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.network.payload.ThunderSkillViewPayload;
import com.myriad.network.Packets;
import java.util.concurrent.atomic.AtomicInteger;

/** Role-owned first-person cue scheduling. Gameplay still belongs to each separate skill. */
public final class ThunderSkillPresentation {
    private static final AtomicInteger SEQUENCE=new AtomicInteger();
    private ThunderSkillPresentation(){}
    public static int play(Cast c,int action,int ticks){
        int token=SEQUENCE.updateAndGet(n->n==Integer.MAX_VALUE?1:n+1);play(c,action,ticks,token);return token;
    }
    public static void play(Cast c,int action,int ticks,int token){
        Packets.sendToPlayer(c.player,new ThunderSkillViewPayload(action,ticks,c.now(),token));
    }
    /** Same interruptible charge/lock as existing skills; the completion cue is never predicted. */
    public static void charged(Cast c,int ticks,int ready,int fire,Runnable release){
        ThunderAudio.play(c,ThunderAudio.Cue.CHARGE);
        int token = play(c, ready, ticks);
        c.windup(ticks, 0, () -> {
            play(c, fire, 10, token);
            release.run();
        });
        // Local action time can stretch the windup past its nominal world-tick duration.
        c.whileActive(Integer.MAX_VALUE, age -> {
            if (c.phase() == AbilityRuntime.Phase.CANCELLED) play(c, ThunderSkillViewPayload.CANCEL, 0, token);
            return c.phase() == AbilityRuntime.Phase.WINDUP;
        });
    }
}
