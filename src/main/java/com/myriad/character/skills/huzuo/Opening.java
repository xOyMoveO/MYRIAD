package com.myriad.character.skills.huzuo;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.DamageCalc;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

final class Opening extends HuzuoRework.Art {
    Opening(Definition d) { super(d); }
    static LivingEntity target(TwinState s,Cast c) {
        var t=c.target(7+c.rank,false);
        return t!=null && c.hero(t) && s.partnerAlive() && !s.actor.controlled() && !s.controlled()
                && s.actor.distanceTo(t)<=14+2*c.rank && s.actor.hasLineOfSight(t)?t:null;
    }
    @Override boolean ready(TwinState s,Cast c) { return target(s,c)!=null; }
    @Override void cast(TwinState s,Cast c) {
        var t=target(s,c);
        if (t!=null) s.show=new Show(s,c,t);
    }
    static boolean flank(TwinState s,LivingEntity t) {
        if (!s.partnerAlive() || s.controlled() || s.actor.controlled()) return false;
        Vec3 side=Vec3.directionFromRotation(0,t.getYRot()+90).scale(1.35);
        Vec3 a=t.position().add(side),b=t.position().subtract(side);
        if (!s.legal(a) || !s.legal(b) || !s.clear(s.p.getEyePosition(),a.add(0,1,0))
                || !s.clear(s.actor.getEyePosition(),b.add(0,1,0))) return false;
        s.move(a,s.p.getYRot(),s.p.getXRot());
        s.actor.setPos(b);
        return true;
    }
    static final class Show {
        final TwinState s;
        final Cast c;
        LivingEntity target;
        final Vec3 origin,back;
        final float amount;
        double progress;
        int phase;
        boolean crossed;
        Show(TwinState s,Cast c,LivingEntity t) {
            this.s=s; this.c=c; target=t;
            origin=t.position();
            back=Vec3.directionFromRotation(0,t.getYRot()).scale(-1);
            amount=(float)TwinRules.ultimate(c.rank,s.bonusAd());
            s.cue("drum",origin,.76f,1f);
            WeaponPosePayload.play(s.p, Move.LINE_READY, 12);

            var foot = origin.add(0,.056,0);
            AbilityVisuals.emit(c,AbilityVfxGeometry.SEAL,foot,foot.add(back),3,360,120,false);
        }
        void finish() {
            // Only the stage uses this skill's epoch. Hit and duet accents have their own lifetime.
            AbilityVisuals.cancelSkill(c);
            s.show=null;
        }
        void tick() {
            if (!s.partnerAlive() || s.actor.controlled() || s.controlled() || !c.enemy(target)
                    || phase==0 && !c.canAcquire(target) || !s.p.hasLineOfSight(target) || !s.actor.hasLineOfSight(target) || target.position().distanceToSqr(origin)>9) {
                finish();
                return;
            }
            progress+=ActionTime.multiplier(s.p.getUUID(),s.now());
            if (s.wei && phase>=1 && !crossed && target.position().subtract(origin).dot(back)>1) {
                crossed=true;
                c.slow(target,35,20);
            }
            if (progress<10*(phase+1)) return;
            if (phase==0) {
                c.offensiveAction();
                if (com.myriad.game.lane.VisionSystem.tactical(s.p))
                    com.myriad.game.lane.VisionSystem.revealCombatant(s.actor);
            }
            if (phase==2 && !flank(s,target)) { finish(); return; }
            if (phase==1) {
                var to=target.position().add(back.scale(1.4));
                if (!s.legal(to) || !s.clear(s.actor.getEyePosition(),to.add(0,1,0))) { finish(); return; }
                s.actor.setPos(to);
            }
            boolean hit=c.damageRapid(target,amount*(phase==2?.4f:.3f),DamageCalc.Kind.PHYSICAL);
            if (phase==0) { s.cue(s.wei?"cross":"rope_pull",target.position(),.64f,1f); WeaponPosePayload.play(s.p, Move.THIRD, 11); }
            else if (phase==1) { s.cue(s.wei?"blade":"dart",target.position(),.62f,1.05f); WeaponPosePayload.play(s.p, Move.CLEAVE, 11); }
            else { s.cue("applause",target.position(),.84f,.98f); WeaponPosePayload.play(s.p, Move.IAI_WIN, 14); }
            if (phase==0 && hit && !s.wei) c.root(target,12,false);
            if (phase==0 && s.wei) {
                var mid=origin.add(back);
                var side=new Vec3(back.z,0,-back.x).scale(2.5);
                AbilityVisuals.beam(c,mid.add(side),mid.subtract(side),.13);
            }
            if (hit) OperaCues.contact(s,target,phase==2 ? OperaCues.FINALE
                    : s.wei == (phase==0) ? OperaCues.CUT : OperaCues.DART);
            if (++phase==3) finish();
        }
    }
}
