package com.myriad.character.skills.keheng;

import com.myriad.character.*;
import com.myriad.character.ability.*;
import com.myriad.combat.*;
import com.myriad.game.duel.DuelClock;
import com.myriad.player.*;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.registry.*;
import java.util.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.*;

public final class KehengBasic {
    public static final double RANGE=5.5;
    public static float raw(ServerPlayer p,LivingEntity target){
        return (float)(60+.5*p.getAttributeValue(ModAttributes.SPELL_POWER))*KehengTimeFields.bonus(p,target);
    }
    public static int total(ServerPlayer p){
        var s=KehengState.of(p);
        return s.attack==null?(int)Math.ceil(20/Math.max(.1,p.getAttributeValue(ModAttributes.ATTACK_SPEED))):s.recovery;
    }
    public static int remaining(ServerPlayer p){
        var s=KehengState.of(p);
        return s.attack==null?0:(int)Math.ceil(s.recovery-s.attack.completed());
    }
    static LivingEntity pick(ServerPlayer p,boolean buildings){
        Vec3 eye=p.getEyePosition(),end=eye.add(p.getLookAngle().scale(RANGE));
        return p.level().getEntitiesOfClass(LivingEntity.class,new AABB(eye,end).inflate(.55),
                t->t!=p&&t.isAlive()&&!t.isSpectator()&&SkillTargets.hostile(p,t)&&(buildings||SkillTargets.alive(t))
                    &&SkillTargets.canAcquire(p,t)&&!com.myriad.character.skills.jie.JieState.hiddenFromLock(t)
                    &&AbilityTargeting.unobstructedHit(p,t.getBoundingBox(),eye,end,.16).isPresent())
                .stream().min(Comparator.comparingDouble(t->t.getBoundingBox().distanceToSqr(eye))).orElse(null);
    }
    public static void start(ServerPlayer p){
        var d=PlayerDataProvider.get(p);
        if(!AbilityRuntime.valid(p)||d.getBuff("g1_stun")>0||!p.getMainHandItem().is(ModItems.HENGKE.get())
                ||remaining(p)>0||KehengState.buffer(p,-1))return;
        var target=pick(p,true);
        var state=KehengState.of(p);
        state.basic=true;
        state.recovery=total(p);
        state.attack=new ActionTime.Progress(DuelClock.now(p));
        BasicAttackSystem.released(p);
        swing(p);
        AbilityRuntime.context(p,FirstGroupSkills.node("keheng",2)).actionWhile(3,age->{
            if(d.getBuff("g1_stun")>0){state.basic=false;return false;}
            if(age<3)return true;
            state.basic=false;
            if(target!=null&&target==pick(p,true))
                DamageCalc.dealRapidMagicBasic(p,target,raw(p,target));
            return false;
        });
        PlayerDataProvider.syncToClient(p);
    }
    private KehengBasic(){}

    public static Vec3 tipContactPoint(ServerPlayer p, LivingEntity target) {
        Vec3 eye = p.getEyePosition();
        Vec3 center = target.getBoundingBox().getCenter();
        var clipped = target.getBoundingBox().inflate(0.06).clip(eye, center);
        if (clipped.isPresent()) return clipped.get();
        Vec3 delta = center.subtract(eye);
        if (delta.lengthSqr() < 1E-8) return center;
        return eye.add(delta.normalize().scale(Math.max(0.35, delta.length() - target.getBbWidth() * 0.45)));
    }

    public static void contact(ServerPlayer p, LivingEntity target) {
        if (!"keheng".equals(com.myriad.player.PlayerDataProvider.get(p).getCharacterId())) return;
        var c = AbilityRuntime.context(p, com.myriad.character.FirstGroupSkills.node("keheng", 2));
        Vec3 eye = p.getEyePosition();
        Vec3 at = tipContactPoint(p, target);
        Vec3 dir = at.subtract(eye);
        Vec3 heading = dir.lengthSqr() < 1E-8 ? p.getLookAngle() : dir.normalize();
        Vec3 tipStart = eye.add(heading.scale(Math.min(0.45, dir.length() * 0.4)));
        AbilityVisuals.emit(c, AbilityVfxGeometry.BEAM, tipStart, at, .025, KehengVfx.BASIC, 2, false);
        AbilityVisuals.emit(c, AbilityVfxGeometry.BURST, at, at.add(heading), .3, KehengVfx.BASIC, 3, false);
        KehengAudio.playAt(p.level(), at, "hit", 0.46f, 1.02f);
    }

    public static void swing(ServerPlayer p) {
        if (!"keheng".equals(com.myriad.player.PlayerDataProvider.get(p).getCharacterId())) return;
        var c = AbilityRuntime.context(p, com.myriad.character.FirstGroupSkills.node("keheng", 2));
        WeaponPosePayload.play(p, Move.RAPIER, 7);
        AbilityVisuals.emit(c, AbilityVfxGeometry.BEAM, p.getEyePosition().add(p.getLookAngle().scale(.3)),
                p.getEyePosition().add(p.getLookAngle().scale(1.1)), .03, KehengVfx.BASIC, 3, false);
        KehengAudio.play(p, "thrust", 0.44f, 1.0f);
    }
}
