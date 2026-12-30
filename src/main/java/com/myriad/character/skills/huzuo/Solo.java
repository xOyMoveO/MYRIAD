package com.myriad.character.skills.huzuo;

import com.myriad.character.ability.*;
import com.myriad.combat.DeathEventSystem;
import com.myriad.game.GameManager;
import com.myriad.player.ModShieldSystem;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import java.util.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/** Resolve at the end of the server tick, after both hit boxes have accepted that tick's damage. */
public final class Solo {
    final TwinState s;
    long deadline,fatigue,speedUntil,huntUntil,escape,interrupted=-1;
    int channel;
    boolean kill,playerDown,partnerDown,finalizing,paid;
    Vec3 mask;
    Entity killer,last;
    Solo(TwinState state) { s=state; }
    public static boolean intercept(ServerPlayer p,Entity killer) {
        var s=TwinState.ACTIVE.get(p.getUUID());
        if (s==null || s.solo.finalizing) return false;
        s.solo.down(true,killer);
        p.setHealth(1);
        return true;
    }
    public static void takedown(ServerPlayer p) {
        var s=TwinState.ACTIVE.get(p.getUUID());
        if (s!=null && s.solo()) s.solo.kill=true;
        else if (s!=null) s.lines.kill();
    }
    boolean pending() { return playerDown || partnerDown; }
    void down(boolean current,Entity attacker) {
        if (current?playerDown:partnerDown) return;
        if (current) playerDown=true; else partnerDown=true;
        last=attacker;
        s.transition=null;
        if (s.show!=null) s.show.finish();
        s.pressed=-1;
        s.buffer=false;
    }
    void interrupt() { interrupted=s.now(); channel=0; }
    void resolve() {
        if (finalizing) return;
        long now=s.now();
        if (pending()) {
            if (playerDown && partnerDown || now<fatigue || deadline>0) { die(last); return; }
            killer=last;
            var point=playerDown?s.p.position():s.actor.position();
            mask=s.nearest(point,4);
            if (mask==null) mask=point;
            if (!paid && !com.myriad.game.duel.Duels.participant(s.p.getUUID())
                    && killer instanceof ServerPlayer hero && GameManager.get()!=null)
                paid=GameManager.get().advanceTwinReward(s.p,hero);
            if (playerDown) {
                s.context(2).stopMotion();
                s.swap(true);
            }
            s.removeActor();
            s.partner.recall=0;
            playerDown=partnerDown=false;
            deadline=now+TwinRules.SOLO;
            s.sequence=TwinState.newEpoch();
            s.disguise=s.arrival=s.lineUntil=s.busy=s.rollUntil=0;
            if (s.wei) s.ropeUntil=0; else s.leap=0;
            s.chain.enhanced=false;
            s.chain.count=0;
            s.company.cancelSwaps();
            s.reveal();
            ModShieldSystem.grant(s.p,"opera_solo",s.p.getMaxHealth()*.12f,60);
            speedUntil=now+80;
            s.lines.say(s.wei?"fallen_zuo":"fallen_wei",true);
            s.cue("drum",point,.74f,.86f);
            OperaCues.costume(s.context(0),point,OperaCues.SHATTER,true);
            return;
        }
        if (deadline==0) return;
        if (s.now()%6==0) AbilityVisuals.emit(s.context(0),AbilityVfxGeometry.PILLAR,mask,mask.add(0,1.2,0),.75,s.wei?0:1,6,false);
        if (s.p.position().distanceToSqr(mask)>4 || s.controlled() || interrupted==now) channel=0;
        else channel++;
        var route=TwinRules.rescue(s.home(s.p.position()),channel,kill);
        if (route!=TwinRules.Rescue.NONE) {
            Vec3 spawn=route==TwinRules.Rescue.MASK?mask:s.p.position().add(1,0,0);
            spawn=s.nearest(spawn,3);
            if (spawn!=null) {
                s.actor=s.spawn(spawn,false);
                s.reserve=(float)(s.p.getMaxHealth()*route.health);
                s.partner.order(1);
                s.stats();
                deadline=huntUntil=escape=speedUntil=0;
                fatigue=now+TwinRules.FATIGUE;
                kill=false;
                channel=0;
                mask=null;
                killer=null;
                s.reveal();
                OperaCues.costume(s.context(0),spawn,s.wei ? OperaCues.SWAP_RED : OperaCues.SWAP_JADE,true);
                s.lines.say("reunion",true);
                s.cue("bell",spawn,.68f,1.02f);
                s.learn(6);
                return;
            }
        }
        if (now>=deadline) die(killer);
    }
    void die(Entity source) {
        finalizing=true;
        s.lines.say("finale",true);
        s.cue("drum",s.p.position(),.78f,.78f);
        DeathEventSystem.onLivingDeath(s.p,source instanceof ServerPlayer hero?
                s.p.damageSources().playerAttack(hero):s.p.damageSources().generic());
    }
    double speed() {
        if (deadline==0) return 0;
        double result=s.now()<speedUntil?.15:0;
        if (escape>s.now() && s.veilUntil>s.now()) result+=.15+.05*Math.max(s.rank(6),s.rank(7));
        if (s.wei && killer!=null && killer.level()==s.level && killer.isAlive()
                && killer.position().subtract(s.p.position()).dot(s.p.getDeltaMovement())>0) result+=.10;
        return result;
    }
    boolean canCast() {
        return !s.wei || killer instanceof ServerPlayer hero && hero.isAlive() && hero.level()==s.level
                && com.myriad.game.lane.VisionSystem.canLock(s.p,hero) && !s.controlled();
    }
    void cast(AbilityRuntime.Cast c) {
        if (s.wei) {
            c.offensiveAction();
            var toward=killer.position().subtract(s.p.position());
            OperaCues.costume(c,s.p.position(),OperaCues.HUNT,false);
            s.cue("solo_chase",s.p.position(),.78f,1f);
            WeaponPosePayload.play(s.p, Move.IAI_DASH, 12);
            c.actionDash(toward.normalize().scale(Math.min(6,toward.length())),5,.4,(t,b)->{},()->{},false,true);
            huntUntil=s.now()+80;
        } else {
            for (int i=0;i<3;i++) s.company.add(s.p.position(),false,Company.Kind.WHITE,60,s.forward().yRot((float)(2*Math.PI*i/3)).scale(.18));
            OperaCues.costume(c,s.p.position(),OperaCues.PAPER,false);
            escape=s.now()+40;
            s.hide(40);
            s.cue("solo_curtain",s.p.position(),.76f,1f);
            WeaponPosePayload.play(s.p, Move.SHEATHE, 13);
        }
    }
}
