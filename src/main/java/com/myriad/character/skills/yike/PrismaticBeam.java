package com.myriad.character.skills.yike;

import com.myriad.game.duel.DuelClock;
import com.myriad.combat.effect.KnockbackBuffer;
import com.myriad.combat.effect.SilenceSystem;
import com.myriad.combat.effect.WindWallSystem;
import com.myriad.character.ability.*;
import com.myriad.combat.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.*;
import java.util.*;

/** Charge follows local action time; the five damage opportunities use real ticks only. */
public final class PrismaticBeam extends AbilitySkill {
    public static final int WINDUP_TICKS = 12;
    public static final double RANGE = 22;
    public static final double HALF_WIDTH = .625;
    public static final double TURN_DEGREES_PER_SECOND = 45;
    public static final int PULSE_INTERVAL_TICKS = 10;
    public static final int PULSE_COUNT = 5;
    public static final int DURATION_TICKS = PULSE_INTERVAL_TICKS * PULSE_COUNT;
    public static final double SPLIT_ANGLE_DEGREES = 25.0;
    public static final double SPLIT_RANGE = 16.0;
    public static final float SPLIT_DAMAGE_SHARE = 0.55f;
    public static final float OVERLAP_BONUS_SHARE = 0.25f;

    private static final AbilityDamageFormula DAMAGE = AbilityDamageFormula.spellPower(DamageCalc.Kind.MAGIC, 70, 23, .25f)
            .segment("skill.myriad.damage.per_pulse", PULSE_COUNT);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    private static final class Beam {
        AbilityRuntime.Cast cast;
        Vec3 direction,origin,visualFrom,visualTo;
        long start,last,impulse;
        int jumps;
        final Set<Integer> activeSplits=new HashSet<>();
    }
    private static final Map<UUID,Beam> BEAMS=new HashMap<>();
    public PrismaticBeam(Definition d){super(d);}
    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of("range_blocks", RANGE, "beam_width_blocks", HALF_WIDTH * 2,
                "windup_seconds", WINDUP_TICKS / 20.0, "beam_seconds", DURATION_TICKS / 20.0,
                "pulse_count", PULSE_COUNT, "turn_degrees_per_second", TURN_DEGREES_PER_SECOND,
                "split_angle_degrees", SPLIT_ANGLE_DEGREES, "split_range_blocks", SPLIT_RANGE,
                "split_damage_percent", SPLIT_DAMAGE_SHARE * 100.0,
                "overlap_bonus_percent", OVERLAP_BONUS_SHARE * 100.0);
    }
    @Override public boolean hasOwnCastSound(){return true;}
    @Override public boolean recastAvailable(AbilityRuntime.Cast c){return active(c.player)||AbilityRuntime.preparingSkill(c.player).equals(getId())||SkillChargeSystem.active(c.player)&&YikeState.beamCharging(c.player);}
    @Override public boolean recastDuringChannel(){return true;}
    @Override public boolean recastWhileRooted(){return true;}
    @Override public void recast(AbilityRuntime.Cast c){AbilityRuntime.cancel(c.player);clear(c.player);}
    @Override public void release(AbilityRuntime.Cast c){
        YikeStance.exit(c.player,"ultimate");YikeState.chargingBeam(c.player,true);
        YikeVfx.event(c,"beam_charge",c.player.getEyePosition(),c.player.getEyePosition().add(c.player.getLookAngle().scale(2)),(float) HALF_WIDTH,WINDUP_TICKS);
        YikeAudio.play(c.player,"beam_charge",c.player.position(),.5f,1);
        c.windup(WINDUP_TICKS,0,()->{
            c.offensiveAction();
            YikeState.chargingBeam(c.player,false);var b=new Beam();b.cast=c;b.direction=c.player.getLookAngle().normalize();b.start=c.now();b.last=b.start;b.origin=c.player.position();b.impulse=KnockbackBuffer.impulseToken(c.player);
            BEAMS.put(c.player.getUUID(),b);SkillChargeSystem.start(c.player,getId(),DURATION_TICKS+1,0);
            YikeAudio.loop(c.player,true);
        });
    }
    public static boolean active(ServerPlayer p){return BEAMS.containsKey(p.getUUID());}
    public static Vec3 aim(ServerPlayer p){var b=BEAMS.get(p.getUUID());return b==null?p.getLookAngle():b.direction;}
    public static int remaining(ServerPlayer p){var b=BEAMS.get(p.getUUID());return b==null?0:(int)Math.max(0,DURATION_TICKS-(DuelClock.now(p)-b.start));}
    public static int jumps(ServerPlayer p){var b=BEAMS.get(p.getUUID());return b==null?0:b.jumps;}
    public static void tick(ServerPlayer p){
        var b=BEAMS.get(p.getUUID());if(b==null)return;long now=DuelClock.now(p);var c=b.cast;
        if(!AbilityRuntime.valid(p)||c.data.getBuff("g1_stun")>0||SilenceSystem.isSilenced(p)
                ||KnockbackBuffer.impulseToken(p)!=b.impulse||p.position().subtract(b.origin).lengthSqr()>.64){clear(p);return;}
        if(now<=b.last)return;b.last=now;b.direction=YikeGeometry.rotate(b.direction,p.getLookAngle(),Math.toRadians(TURN_DEGREES_PER_SECOND/20));
        Vec3 from=p.getEyePosition(),to=YikeGeometry.end(c,from,b.direction,RANGE);long age=now-b.start;
        b.visualFrom=from;b.visualTo=to;
        if(age>DURATION_TICKS){clear(p);return;}
        List<Vec3[]> splitSegments = new ArrayList<>();
        Set<Integer> currentSplits = new HashSet<>();
        for (var prism : RefractionPrisms.active(p)) {
            if (AbilityTargeting.unobstructedHit(p, prism.bodyBox(0.35), from, to, HALF_WIDTH).isPresent()
                    && WindWallSystem.firstEnemyHit(p, from, prism.center()) == null) {
                Vec3 splitOrigin = prism.outboundOrigin(from.y);
                for (int sign : new int[]{-1, 1}) {
                    Vec3 splitDir = YikeGeometry.rotateHorizontal(prism.forward(), Math.toRadians(sign * SPLIT_ANGLE_DEGREES));
                    Vec3 splitTo = YikeGeometry.end(c, splitOrigin, splitDir, SPLIT_RANGE);
                    int splitId = 200000 + prism.id() * 2 + (sign > 0 ? 1 : 0);
                    currentSplits.add(splitId);
                    splitSegments.add(new Vec3[]{splitOrigin, splitTo});
                    YikeVfx.splitBeam(c, splitId, splitOrigin, splitTo);
                }
            }
        }
        for (int oldSplit : b.activeSplits) {
            if (!currentSplits.contains(oldSplit)) {
                YikeVfx.finish(c, oldSplit);
            }
        }
        b.activeSplits.clear();
        b.activeSplits.addAll(currentSplits);
        if(age>0&&age%PULSE_INTERVAL_TICKS==0&&b.jumps<PULSE_COUNT){
            b.jumps++;
            Set<LivingEntity> mainTargets = collectSegmentTargets(p, from, to);
            RefractionPrisms.onSkillSegment(c, from, to, HALF_WIDTH);
            com.myriad.character.skills.rivet.RivetBarricades.onSkillLine(c, from, to.add(b.direction.scale(0.4)), HALF_WIDTH);
            Set<LivingEntity> splitTargets = new LinkedHashSet<>();
            for (var seg : splitSegments) {
                splitTargets.addAll(collectSegmentTargets(p, seg[0], seg[1]));
                RefractionPrisms.onSkillSegment(c, seg[0], seg[1], HALF_WIDTH);
                com.myriad.character.skills.rivet.RivetBarricades.onSkillLine(c, seg[0], seg[1], HALF_WIDTH);
            }
            Set<LivingEntity> allTargets = new LinkedHashSet<>(mainTargets);
            allTargets.addAll(splitTargets);
            float baseDmg = DAMAGE.value(c);
            for (var t : allTargets) {
                boolean hitMain = mainTargets.contains(t);
                boolean hitSplit = splitTargets.contains(t);
                float dmg = hitMain
                        ? (hitSplit ? baseDmg * (1.0f + OVERLAP_BONUS_SHARE) : baseDmg)
                        : baseDmg * SPLIT_DAMAGE_SHARE;
                RainbowCalibration.withRefractedHit(hitSplit, () -> c.damage(t, dmg, DamageCalc.Kind.MAGIC));
                YikeVfx.target(c, "beam_hit", t, .4f, 4);
            }
            YikeAudio.play(p,"beam_tick",to,.25f,1+(b.jumps%2)*.06f);
        }
        YikeVfx.event(c,"beam",from,to,(float) HALF_WIDTH,2);
        if(age==DURATION_TICKS)clear(p);
    }
    private static Set<LivingEntity> collectSegmentTargets(ServerPlayer p, Vec3 from, Vec3 to) {
        Set<LivingEntity> hits = new LinkedHashSet<>();
        for (var t : p.level().getEntitiesOfClass(LivingEntity.class, new AABB(from, to).inflate(HALF_WIDTH),
                target -> SkillTargets.enemy(p, target)
                        && AbilityTargeting.unobstructedHit(p, target.getBoundingBox(), from, to, HALF_WIDTH).isPresent()
                        && WindWallSystem.firstEnemyHit(p, from, target.getBoundingBox().getCenter()) == null)) {
            hits.add(t);
        }
        return hits;
    }
    public static void clear(ServerPlayer p){clear(p,true);}
    public static void clear(ServerPlayer p,boolean visualTail){
        var old=BEAMS.remove(p.getUUID());boolean charge=YikeState.beamCharging(p);YikeState.chargingBeam(p,false);
        if(old!=null||charge){
            if(old!=null){
                for(int splitId:old.activeSplits)YikeVfx.finish(old.cast,splitId);
                old.activeSplits.clear();
            }
            SkillChargeSystem.clear(p);YikeVfx.cancel(p,7);
            if(visualTail&&old!=null&&old.visualFrom!=null&&old.visualTo!=null)YikeVfx.beamEnd(old.cast,old.visualFrom,old.visualTo);
            YikeAudio.loop(p,false);if(old!=null)YikeAudio.play(p,"beam_end",p.position(),.25f,1);}
    }
}
