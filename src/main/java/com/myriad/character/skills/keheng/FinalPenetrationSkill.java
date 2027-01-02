package com.myriad.character.skills.keheng;

import com.myriad.character.*;
import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.*;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.*;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.registry.*;
import java.util.*;
import net.minecraft.world.phys.*;

/** 独立时间. The interruption receipt is consumed once even on death during startup. */
public final class FinalPenetrationSkill extends KehengSkill {
    public FinalPenetrationSkill(Definition d){super(d);}
    @Override public void present(Cast c){}
    @Override public void windupPose(Cast c,boolean active){WeaponPosePayload.windup(c,Move.LINE_READY,8,active);}
    @Override public void release(Cast c){
        var state=KehengState.of(c.player);
        int id=c.newVisualInstance();
        KehengAudio.play(c.player,"unlock",.66f,1f);
        KehengVisuals.warning(c,c.player.position(),7,0,id);
        state.interrupt=()->{
            state.interrupt=null;
            KehengVisuals.finish(c,id);
            if(!TrainingMode.isNoMana(c.player))c.data.setMana(c.data.getMana()+manaCost(c)*.5f);
            if(!TrainingMode.isNoCooldown(c.player))c.data.setCooldown(getId(),Math.round(getCooldownTicks(c.rank)*.3f));
            PlayerDataProvider.syncToClient(c.player);
        };
        c.windup(8,0,()->{
            state.interrupt=null;
            KehengVisuals.finish(c,id);
            c.offensiveAction();
            WeaponPosePayload.play(c.player,Move.LINE,40);
            KehengAudio.play(c.player,"suspend",.9f,1);
            KehengTimeFields.open(c);
        });
        c.whileActive(200,age->{
            if(state.interrupt==null)return false;
            if(c.phase()==AbilityRuntime.Phase.CANCELLED){state.interrupt.run();return false;}
            if(age%3==0)KehengVisuals.warning(c,c.player.position(),7,age,id);
            return true;
        });
    }
}
