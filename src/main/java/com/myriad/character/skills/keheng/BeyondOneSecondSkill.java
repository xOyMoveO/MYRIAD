package com.myriad.character.skills.keheng;

import com.myriad.character.*;
import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.*;
import com.myriad.game.duel.DuelClock;
import com.myriad.player.*;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.registry.*;
import java.util.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.*;

/** 逆时归零. History contains spatial samples and HP only. */
public final class BeyondOneSecondSkill extends KehengSkill {
    public static final double TRAIL_RADIUS = 1.25, ACTION_RATE = .4;
    public static final int SLOW_TICKS = 30;
    private static final AbilityDamageFormula TRAIL = AbilityDamageFormula.spellPower(DamageCalc.Kind.MAGIC, 300, 100, 1.2f);
    @Override public List<AbilityDamageFormula> damageFormulas() { return List.of(TRAIL); }

    public BeyondOneSecondSkill(Definition d){super(d);}
    @Override public void present(Cast c){}
    record Sample(long time,Vec3 pos,float yaw,float pitch,float health){}
    public static float restore(float past,float current,int rank){return Math.max(0,past-current)*(40+10*rank)/100;}
    static void sample(ServerPlayer p,KehengState s,long now){
        s.history.addLast(new Sample(now,p.position(),p.getYRot(),p.getXRot(),p.getHealth()));
        while(s.history.getFirst().time<now-60)s.history.removeFirst();
        var data=PlayerDataProvider.get(p);
        int rank=data.skillLevel("keheng_yimiao");
        boolean ready=rank>0&&data.getCooldown("keheng_yimiao")==0&&s.history.getFirst().time==now-60;
        if (ready && now % 2 == 0 && !(p instanceof com.myriad.game.ai.AiHeroPlayer)) {
            var at = landing(p);
            if (at != null) {
                var c = AbilityRuntime.context(p, FirstGroupSkills.node("keheng", 6));
                RewindTrail.preview(c, s.history, at);
                if (p.position().distanceToSqr(at) > 16) {
                    var heading=Vec3.directionFromRotation(0,s.history.getFirst().yaw);
                    AbilityVisuals.emit(c,AbilityVfxGeometry.TRAIL,at,at.add(heading),2.2,
                            restore(s.history.getFirst().health,p.getHealth(),rank)>p.getMaxHealth()*.25?87:86,3,true);
                } else if (p.position().distanceToSqr(at) > .4)
                    AbilityVisuals.emit(c,AbilityVfxGeometry.SEAL,at.add(0,.08,0),at.add(0,1,0),.68,0,3,true);
            }
        }
        data.setBuff("g1_keheng_heal",ready?Math.round(restore(s.history.getFirst().health,p.getHealth(),rank)):0);
    }
    public static Vec3 past(ServerPlayer p){
        var first=KehengState.of(p).history.peekFirst();
        return first==null||first.time>DuelClock.now(p)-60?null:first.pos;
    }
    /** The owner can evaluate its own history and terrain. Recheck on commit if the map changes. */
    public static Vec3 landing(ServerPlayer player){
        var at=past(player);
        return at==null?null:OffbeatStepSkill.safeNear(player,at,false);
    }
    @Override public boolean canRelease(Cast c){
        return landing(c.player)!=null;
    }
    @Override public void release(Cast c){
        var p=c.player;
        var state=KehengState.of(p);
        var path=List.copyOf(state.history);
        var past=path.getFirst();
        var end=OffbeatStepSkill.safeNear(p,past.pos,false);
        float heal=restore(past.health,p.getHealth(),c.rank);
        c.offensiveAction();
        RewindTrail.strike(c, path, end, TRAIL.value(c));
        KehengAudio.play(p,"reverse",.78f,1f);
        KehengAudio.play(p,"rewind",.85f,1);
        state.cutting=false;
        AbilityRuntime.cleanseSlows(p);
        WeaponPosePayload.play(p,Move.DOME,8);
        KehengState.vanish(c,8);
        c.repeat(8,1,i->{
            var sample=path.get((path.size()-1)*(8-i)/8);
            var to=i==8?end:sample.pos;
            if(AbilityTargeting.canStand(p,to)){
                p.connection.teleport(to.x,to.y,to.z,sample.yaw,sample.pitch);
            }
            if(i==8){c.heal(p,heal);KehengVisuals.pulse(c,p.position(),1.2);KehengAudio.play(p,"restore",.62f,1f);}
        });
    }
}
