package com.myriad.character.skills.huzuo;

import com.myriad.character.ability.*;
import com.myriad.combat.effect.SilenceSystem;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.lobby.RecallSystem;
import com.myriad.player.ModShieldSystem;
import com.myriad.registry.ModAttributes;
import java.util.*;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.*;
import net.minecraft.world.phys.*;
import net.minecraft.server.level.ServerPlayer;

/** No combat AI. A vanilla walking path is sampled one collision-checked step at a time. */
final class Partner {
    final TwinState s;
    int mode,priorLevel,stalled;
    long recall;
    private double fallSpeed;
    Vec3 destination,last,waypoint;
    boolean walking,blocked;
    Partner(TwinState state) { s=state; }
    void order(int value) {
        if (value<0 || value>4) return;
        mode=value==4?1:value;
        destination=switch(mode) {
            case 2 -> AbilityTargeting.ground(s.p,32,true);
            case 3 -> s.home();
            default -> null;
        };
        if (mode==2 && !s.legal(destination)) { mode=1; blocked=true; return; }
        if (mode==2 || mode==1 && s.lesson==1) s.learn(1);
        if (mode!=1) recall=0;
        blocked=false;
        stalled=0;
        waypoint=last=null;
    }
    void exchange() {
        var a=s.actor;
        var p=s.p;
        long now=s.now();
        for (int i=2;i<=5;i++) {
            String id=TwinState.node(i).getId(),other=id+"_reserve";
            int mine=s.data.getCooldown(id);
            s.data.setCooldown(id,s.data.getCooldown(other));
            s.data.setCooldown(other,mine);
        }
        long oldRecall=RecallSystem.pause(p);
        if (recall>now) RecallSystem.resume(p,a.position(),recall);
        recall=oldRecall;
        ModShieldSystem.exchange(p,a);
        int root=s.data.getBuff("g1_root"),stun=s.data.getBuff("g1_stun");
        s.data.setBuff("g1_root",(int)Math.max(0,a.root-now));
        s.data.setBuff("g1_stun",(int)Math.max(0,a.stun-now));
        a.root=now+root;
        a.stun=now+stun;
        SilenceSystem.exchange(p,a);
        var mine=p.getActiveEffects().stream().filter(e->!e.getEffect().value().isBeneficial()).map(MobEffectInstance::new).toList();
        var theirs=a.getActiveEffects().stream().filter(e->!e.getEffect().value().isBeneficial()).map(MobEffectInstance::new).toList();
        for (var e:mine) p.removeEffect(e.getEffect());
        for (var e:theirs) a.removeEffect(e.getEffect());
        for (var e:mine) a.addEffect(e);
        for (var e:theirs) p.addEffect(e);
        int hurt=p.damageCooldownTime;
        p.damageCooldownTime=a.damageCooldownTime;
        a.damageCooldownTime=hurt;
        int fire=p.getRemainingFireTicks();
        p.setRemainingFireTicks(a.getRemainingFireTicks());
        a.setRemainingFireTicks(fire);
        s.reveal();
    }
    void tick() {
        var a=s.actor;
        var p=s.p;
        walking=false;
        if (a.isRemoved()) {
            if (!s.level.hasChunkAt(net.minecraft.core.BlockPos.containing(a.position()))) return;
            var restored=s.spawn(a.position(),false);
            restored.setYRot(a.getYRot());
            restored.setXRot(a.getXRot());
            restored.stun=a.stun;
            restored.root=a.root;
            s.actor=a=restored;
        }
        if (s.now()%20==0) {
            double heal=p.getAttributeValue(ModAttributes.HEALTH_REGEN)*.5;
            if (s.home(a.position())) heal+=p.getMaxHealth()*LaneSystem.FOUNTAIN_RESTORE_RATIO;
            s.reserve=(float)Math.min(p.getMaxHealth(),s.reserve+heal);
        }
        if (s.now()%5==0 && !s.level.getEntitiesOfClass(ServerPlayer.class,a.getBoundingBox().inflate(3),
                e->(com.myriad.game.lane.VisionSystem.tactical(p) ? com.myriad.game.lane.VisionSystem.canLock(p,e) : !e.isInvisible()) && !e.isSpectator() && e.distanceToSqr(s.actor)<=9 && com.myriad.combat.SkillTargets.enemy(p,e)).isEmpty())
            s.alarm=s.now()+10;
        if (recall>0 && s.now()>=recall) {
            var base=LaneSystem.respawnPoint(s.data.getFaction());
            if (base!=null) {
                Vec3 at=Vec3.atBottomCenterOf(base).add(0,1,0);
                if (s.legal(at)) a.setPos(at);
            }
            recall=0;
        }
        // NoAI actors do not travel under vanilla gravity. A jump during possession
        // can otherwise strand the old body in mid-air, even on a hold order.
        if (fallSpeed>0 || !AbilityTargeting.supported(p,a.position())) {
            if (!s.level.hasChunkAt(a.blockPosition())) return;
            fallSpeed=Math.min(3.92,(fallSpeed+.08)*.98);
            a.move(MoverType.SELF,new Vec3(0,-fallSpeed,0));
            if (!a.onGround()) return;
        }
        fallSpeed=0;
        if (mode==1 || a.controlled() || s.show!=null || recall>0) return;
        var goal=mode==0?p.position().subtract(s.forward().scale(2)):destination;
        if (goal==null || goal.distanceToSqr(a.position())<.36) {
            if (mode!=0) order(1);
            stalled=0;
            return;
        }
        if (last==null || last.distanceToSqr(a.position())>.12) { last=a.position(); stalled=0; }
        if (++stalled>=40) { order(1); blocked=true; return; }
        if (waypoint==null || waypoint.distanceToSqr(a.position())<.15 || s.now()%8==0) {
            waypoint=goal;
            if (!s.clear(a.getEyePosition(),goal.add(0,1,0)) || !s.clear(a.position().add(0,.3,0),goal.add(0,.3,0))) {
                var next=a.position().add(goal.subtract(a.position()).normalize().scale(Math.min(14,goal.distanceTo(a.position()))));
                if (!s.level.hasChunkAt(net.minecraft.core.BlockPos.containing(next))) return;
                var path=a.getNavigation().createPath(next.x,next.y,next.z,0);
                if (path==null || path.getNodeCount()<2) return;
                waypoint=path.getEntityPosAtNode(a,1);
            }
        }
        Vec3 dir=waypoint.subtract(a.position()).multiply(1,0,1).normalize();
        Vec3 step=dir.scale(.21*(1+(s.hasteUntil>s.now()?TwinRules.speed(s.rank(1)):0))*ActionTime.multiplier(a.getUUID(),s.now()));
        var at=a.position().add(step);
        if (!s.legal(at)) {
            if (s.legal(at.add(0,1,0))) step=step.add(0,1,0);
            else if (s.legal(at.add(0,-1,0))) step=step.add(0,-1,0);
            else { waypoint=null; return; }
        }
        a.setYRot((float)Math.toDegrees(Math.atan2(-dir.x,dir.z)));
        a.setYHeadRot(a.getYRot());
        a.move(MoverType.SELF,step);
        walking=true;
    }
}
