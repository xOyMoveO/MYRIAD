package com.myriad.character.skills.huzuo;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.effect.KnockbackBuffer;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import net.minecraft.world.entity.LivingEntity;

final class Invitation extends HuzuoRework.Art {
    Invitation(Definition d) { super(d); }
    @Override public int commitWindupTicks(net.minecraft.server.level.ServerPlayer p) {
        return TwinState.of(p).wei?4:3;
    }
    @Override public void windupPose(Cast c, boolean winding) {
        if (!winding) return;
        var s = TwinState.of(c.player);
        int stage = (s.wei ? 100 : 0) + Math.round(99*c.windupProgress());
        AbilityVisuals.following(c,AbilityVfxGeometry.CHARGE,s.p,.48,stage,2);
    }
    static boolean linked(TwinState s) {
        var t=s.rope;
        var source=s.body(false);
        return source!=null && t!=null && t.isAlive() && source.distanceToSqr(t)<=144 && source.hasLineOfSight(t)
                && com.myriad.combat.SkillTargets.canAcquire(s.p,t);
    }
    static void pull(TwinState s,LivingEntity t,double distance) {
        var source=s.body(false);
        if (source==null || !source.hasLineOfSight(t) || !KnockbackBuffer.allow(t)) return;
        OperaCues.pull(s,s.context(2),t);
        var delta=source.position().subtract(t.position()).multiply(1,0,1);
        var step=delta.normalize().scale(Math.min(distance,Math.max(0,delta.length()-.8))/4);
        s.context(2).tickFor(4,i->{
            if (t.isAlive() && s.level.noCollision(t,t.getBoundingBox().expandTowards(step))) {
                var before=t.position();
                t.move(net.minecraft.world.entity.MoverType.SELF,step);
                if (t.position().distanceToSqr(before)>.0001) com.myriad.game.realm.SkyDescent.displaced(s.p,t);
                if (t instanceof net.minecraft.server.level.ServerPlayer hero) hero.teleportTo(t.getX(),t.getY(),t.getZ());
            }
        });
    }
    @Override boolean ready(TwinState s,Cast c) { return !s.wei || !s.controlled(); }
    @Override public boolean recastAvailable(Cast c) {
        var s=TwinState.of(c.player);
        return s.free() && s.rank(2)>0 && (s.wei?s.leap>s.now():s.ropeUntil>s.now() && linked(s));
    }
    @Override public void recast(Cast c) {
        var s=TwinState.of(c.player);
        c.offensiveAction();
        s.reveal();
        WeaponPosePayload.play(s.p, Move.CLOSE_FIELD, 11);
        if (!s.wei) {
            s.ropeUntil=0;
            s.cue("rope_pull",s.p.position(),s.strongRope?.66f:.56f,s.strongRope?.96f:1.04f);
            pull(s,s.rope,s.strongRope?3:1.5);
        } else {
            s.leap=0;
            s.cue("cross",s.p.position(),.64f,1.04f);
            c.actionDash(s.forward().scale(3),4,.45,(t,b)->c.damage(t,(float)(.5*TwinRules.q(true,c.rank,s.ad(true))),DamageCalc.Kind.PHYSICAL),()->{},false,false);
        }
    }
    @Override void cast(TwinState s,Cast c) {
        c.offensiveAction();
        WeaponPosePayload.play(s.p, Move.NEEDLE, 12);
        if (!s.wei) {
            s.cue("dart",s.p.position(),.56f,.96f);
            c.actionProjectile(11,1.2,.22,false,false,(t,b)->{
                if (!c.damage(t,(float)TwinRules.q(false,c.rank,s.ad(false)),DamageCalc.Kind.PHYSICAL)) return;
                var from=s.body(false);
                if (from==null) return;
                boolean joined=s.chain.contact(s,t,false,true,true,false);
                s.strongRope=joined && from.distanceToSqr(t)>=16;
                s.rope=t;
                s.ropeUntil=s.now()+30;
                AbilityVisuals.beam(c,from.getEyePosition(),t.getBoundingBox().getCenter(),.08);
            });
        } else {
            s.cue("blade",s.p.position(),.58f,.98f);
            c.actionDashFirst(s.forward().scale(4),4,.5,t->{
                boolean back=c.behind(t);
                if (c.damage(t,(float)(TwinRules.q(true,c.rank,s.ad(true))+(back?.25*s.bonusAd():0)),DamageCalc.Kind.PHYSICAL)) {
                    OperaCues.contact(s,t,OperaCues.CUT);
                    if (s.chain.contact(s,t,true,true,true,back)) s.leap=s.now()+30;
                    s.attack.hunt(t);
                }
            },()->{});
        }
    }
}
