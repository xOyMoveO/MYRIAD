package com.myriad.character.skills.yingxiao;

import static com.myriad.registry.ModSounds.Night.*;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.SkillTargets;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.payload.NightSkillViewPayload;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.world.phys.Vec3;
import java.util.List;
import java.util.Map;


/** R-A「绝影追击」：锁定 8 格内可见敌方英雄，0.8s 蓄势后于起手位留 5s 大招影分身（临时上限 2）并闪现背后刺击 + 挂 3s 死影印记，4s 内可二段回影脱场。 */
public final class ShadowExecutionSkill extends AbilitySkill {
    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.physicalFromSpell(180, 87.5f, 1.3f, .8f);

    public static final int WINDUP_TICKS = 16;
    public static final int RECAST_TICKS = 80;

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "range", 8.0,
                "windupSeconds", WINDUP_TICKS / 20.0,
                "ultCloneSeconds", ShadowClones.ULTIMATE_TICKS / 20.0,
                "markSeconds", DeathMark.DURATION_TICKS / 20.0,
                "markStorePercent", Math.round(100 * DeathMark.storeRatio(rank, false)),
                "markBackstabBonusPercent", Math.round(100 * DeathMark.BACKSTAB_BONUS_RATIO),
                "recastSeconds", RECAST_TICKS / 20.0);
    }

    @Override public boolean hasOwnCastSound() { return true; }

    public ShadowExecutionSkill(Definition definition){super(definition);}
    @Override public boolean canRelease(Cast c){
        var target=c.target(8,false);
        return c.data.getBuff("g1_root")==0&&target!=null&&c.hero(target)&&ShadowBehindLanding.find(c.player,target)!=null;
    }
    @Override public void release(Cast c){
        var target=c.target(8,false);if(target==null)return;
        NightVisuals.execution(c,target);
        NightSkillPresentation.play(c,NightSkillViewPayload.READY,WINDUP_TICKS);
        var warning = new NightWindup(c);
        boolean[] resolved={false};
        c.windup(WINDUP_TICKS,0,()->{
            warning.stop();
            resolved[0]=true;
            if(!target.isAlive()||target.isRemoved()||target.level()!=c.player.level()
                    ||!SkillTargets.enemy(c.player,target)||!VisionSystem.canSee(c.player,target)||target.isInvisibleTo(c.player)
                    ||target.distanceToSqr(c.player)>64||!c.player.hasLineOfSight(target)
                    ||c.data.getBuff("g1_root")>0||c.data.getBuff("g1_stun")>0){NightAudio.personal(c, CANCEL);NightSkillPresentation.cancel(c);return;}
            Vec3 at=ShadowBehindLanding.find(c.player,target);
            if(at==null){NightAudio.personal(c, CANCEL);NightSkillPresentation.cancel(c);NightVisuals.fizzle(c,c.player.position());return;}
            Vec3 from=c.player.position();Vec3 aim=target.getBoundingBox().getCenter().subtract(at.add(0,c.player.getEyeHeight(),0));
            float yaw=(float)Math.toDegrees(Math.atan2(-aim.x,aim.z));
            float pitch=(float)-Math.toDegrees(Math.atan2(aim.y,Math.max(.001,aim.horizontalDistance())));
            Vec3 cloneFacing = from.vectorTo(target.position()).multiply(1, 0, 1);
            // A genuine blink, not a dash and not a teleport fallback for a non-teleport ability.
            if(!c.player.teleportTo(c.player.level(),at.x,at.y,at.z,java.util.Set.of(),yaw,pitch,true)){
                NightAudio.personal(c, CANCEL);
                NightSkillPresentation.cancel(c);return;
            }
            c.player.setDeltaMovement(Vec3.ZERO);c.player.syncVelocity=true;c.player.resetFallDistance();
            ShadowClones.Clone ultClone = ShadowClones.spawnUltimate(c.player, from, cloneFacing);
            var m = c.memory();
            m.count = ultClone.id();
            m.point = ultClone.pos();
            m.until = c.now() + RECAST_TICKS;
            c.buff(getId() + "_recast", RECAST_TICKS);

            AbilityVisuals.burst(c,from.add(0,.4,0),.9);
            AbilityVisuals.burst(c,at.add(0,.35,0),.75);
            NightSkillPresentation.play(c,NightSkillViewPayload.STRIKE,10);
            NightAudio.play(c, at, BLINK);
            c.damage(target,DAMAGE.value(c),DAMAGE.kind()); // The passive owns the confirmed backstab accent.
            DeathMark.apply(c.player, target, c.rank);
            NightVisuals.executionHit(c,target);
        });
        warning.track();
        c.whileActive(WINDUP_TICKS,age->{
            if(resolved[0])return false;
            if(age>0&&!AbilityRuntime.channeling(c.player)){NightSkillPresentation.cancel(c);return false;}
            return true;
        });
    }

    @Override public boolean recastAvailable(Cast c) {
        var m = c.memory();
        if (m.until <= c.now() || m.count <= 0) return false;
        ShadowClones.Clone clone = ShadowClones.get(c.player, m.count);
        return clone != null && clone.level() == c.player.level() && c.safe(clone.pos());
    }

    @Override public void recast(Cast c) {
        var data = PlayerDataProvider.get(c.player);
        if (!recastAvailable(c) || data.getBuff("g1_root") > 0 || data.getBuff("g1_stun") > 0) return;
        var m = c.memory();
        ShadowClones.Clone clone = ShadowClones.get(c.player, m.count);
        if (clone == null || !c.safe(clone.pos())) return;
        Vec3 from = c.player.position();
        Vec3 dest = clone.pos();
        var departing = NightAudio.listeners(c, from);
        AbilityVisuals.beam(c, from.add(0, .45, 0), dest.add(0, .45, 0), .18);
        AbilityVisuals.burst(c, dest, .7);
        c.player.teleportTo(dest.x, dest.y, dest.z);
        if (c.player.position().distanceToSqr(dest) < 1.0e-6) {
            c.player.setDeltaMovement(Vec3.ZERO);
            c.player.syncVelocity = true;
            c.player.resetFallDistance();
            NightAudio.send(departing, from, RETURN_VANISH);
            NightAudio.play(c, dest, RETURN_ARRIVE);
        }
        m.until = 0;
        m.point = null;
        m.count = 0;
        c.buff(getId() + "_recast", 0);
        NightSkillPresentation.play(c, NightSkillViewPayload.RETURN, 8);
    }
}
