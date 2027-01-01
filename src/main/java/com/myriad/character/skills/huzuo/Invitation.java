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
        pullToward(s,t,distance,.8);
    }
    static void pullTo(TwinState s,LivingEntity t,double stopDistance) {
        pullToward(s,t,Double.POSITIVE_INFINITY,stopDistance);
    }
    private static void pullToward(TwinState s,LivingEntity t,double maxDistance,double stopDistance) {
        var source=s.body(false);
        if (source==null || !source.hasLineOfSight(t)) return;
        var delta=source.position().subtract(t.position()).multiply(1,0,1);
        double total=Math.min(maxDistance,Math.max(0,delta.length()-stopDistance));
        if (total<=1e-4) {
            OperaCues.pull(s,s.context(2),t);
            return;
        }
        if (!KnockbackBuffer.allow(t)) return;
        OperaCues.pull(s,s.context(2),t);
        var direction=delta.normalize();
        double perTick=total/4.0;
        int substeps=Math.max(1,(int)Math.ceil(perTick/.5));
        var sub=direction.scale(perTick/substeps);
        s.context(2).tickFor(4,i->{
            if (!t.isAlive()) return;
            var before=t.position();
            boolean moved=false;
            for (int k=0;k<substeps;k++) {
                if (!s.level.noCollision(t,t.getBoundingBox().expandTowards(sub))) break;
                t.move(net.minecraft.world.entity.MoverType.SELF,sub);
                moved=true;
            }
            if (moved && before.distanceToSqr(t.position())>.0001) com.myriad.game.realm.SkyDescent.displaced(s.p,t);
            if (moved && t instanceof net.minecraft.server.level.ServerPlayer hero) {
                hero.teleportTo(t.getX(),t.getY(),t.getZ());
            }
        });
    }
    @Override boolean ready(TwinState s,Cast c) { return !s.wei || !s.controlled(); }
    @Override public boolean recastAvailable(Cast c) {
        var s=TwinState.of(c.player);
        return s.free() && s.rank(2)>0 && !s.wei && s.ropeUntil>s.now() && linked(s);
    }
    @Override public void recast(Cast c) {
        var s=TwinState.of(c.player);
        c.offensiveAction();
        s.reveal();
        WeaponPosePayload.play(s.p, Move.CLOSE_FIELD, 11);
        s.ropeUntil=0;
        s.cue("rope_pull",s.p.position(),.62f,1f);
        pullTo(s,s.rope,TwinRules.ROPE_STOP_DISTANCE);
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
                s.chain.contact(s,t,false,true,true,false);
                s.rope=t;
                s.ropeUntil=s.now()+TwinRules.ROPE_WINDOW_TICKS;
                AbilityVisuals.beam(c,from.getEyePosition(),t.getBoundingBox().getCenter(),.08);
            });
        } else {
            s.cue("blade",s.p.position(),.58f,.98f);
            c.actionDashFirst(s.forward().scale(TwinRules.WEI_Q_DASH_RANGE),6,.5,t->{
                boolean back=c.behind(t);
                if (c.damage(t,(float)(TwinRules.q(true,c.rank,s.ad(true))+(back?.25*s.bonusAd():0)),DamageCalc.Kind.PHYSICAL)) {
                    OperaCues.contact(s,t,OperaCues.CUT);
                    s.chain.contact(s,t,true,true,true,back);
                    s.attack.hunt(t);
                }
            },()->{});
        }
    }
}
