package com.myriad.character.skills.hanze;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.ability.StaffHandCues;
import com.myriad.combat.HeroProjectileTuning;
import com.myriad.combat.ProjectileBasicAttack;
import com.myriad.combat.SkillTargets;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import static com.myriad.combat.DamageCalc.Kind.*;

/** E-B: 裂冰长棱 — 18b piercing lance; 165% Brittle primary + 60deg/6b behind-target shotgun on Brittle; pierces own wall for 6x7 super shotgun. */
public final class GlacierLanceSkill extends AbilitySkill {
    public static final float BRITTLE_PRIMARY_MULTIPLIER = 1.40f;
    public static final int SLOW_TICKS = 30;
    public static final double RANGE = 18, SPEED = 1.2, HIT_RADIUS = 1;
    public static final double CONE_ANGLE = 60.0, CONE_RANGE = 6.0;
    public static final float SLOW = .28f, CONE_RATIO = .50f;

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.spellPower(MAGIC, 48, 14, .28f)
                    .segment("skill.myriad.damage.segment.primary", 1);
    private static final AbilityDamageFormula WALL_SHATTER =
            AbilityDamageFormula.spellPower(MAGIC, 52, 15, .32f)
                    .segment("skill.myriad.damage.segment.shatter", 1);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE, WALL_SHATTER);
    }

    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "range", RANGE,
                "slow_pct", SLOW * 100,
                "slow_time", SLOW_TICKS / 20.0,
                "cone_angle", CONE_ANGLE,
                "cone_range", CONE_RANGE);
    }

    public GlacierLanceSkill(Definition definition) {
        super(definition);
    }

    @Override public void release(Cast c) {
        c.offensiveAction();
        StaffHandCues.release(c);
        WeaponPosePayload.aimed(c.player, Move.PURSUE, 12, c.forward(1));
        launchLance(c);
    }

    private static void launchLance(Cast c) {
        Vec3 aim = c.player.getLookAngle();
        Vec3 direction = aim.lengthSqr() < 1.0E-8 ? c.forward(1) : aim.normalize();
        Vec3 flatDir = new Vec3(direction.x, 0, direction.z);
        Vec3 shotgunDir = flatDir.lengthSqr() < 1.0E-6 ? c.forward(1) : flatDir.normalize();

        final Vec3 launchEye = c.player.getEyePosition();
        final double velocity = SPEED * HeroProjectileTuning.SPEED;
        final double padding = HIT_RADIUS * HeroProjectileTuning.ENTITY_PADDING;
        final UUID flightId = UUID.randomUUID();
        final int visual = c.newVisualInstance();
        final int safetyTicks = Math.max(40, HeroProjectileTuning.timeout(RANGE / velocity));
        final float baseDmg = DAMAGE.value(c);
        final float wallDmg = WALL_SHATTER.value(c);

        final Vec3[] pos = {launchEye.add(direction.scale(0.4))};
        final double[] traveled = {0.0};
        final double[] flightAge = {0.0};
        final int[] stepIndex = {0};
        final long[] lastTick = {c.now()};
        final boolean[] ended = {false};
        final Set<UUID> hitTargets = new HashSet<>();
        final Set<Integer> hitBarriers = new HashSet<>();

        Runnable finish = () -> {
            if (!ended[0]) {
                ended[0] = true;
                ActionTime.clearTarget(flightId);
                AbilityVisuals.finishFlight(c, visual);
            }
        };

        c.whileActive(safetyTicks, age -> {
            long now = c.now();
            if (now <= lastTick[0]) return true;
            lastTick[0] = now;
            double rate = AbilityRuntime.projectileRate(c.player, flightId, pos[0], now);
            flightAge[0] += rate;
            if (++stepIndex[0] > safetyTicks || flightAge[0] > 160) {
                finish.run();
                AbilityVisuals.dissipate(c, pos[0]);
                return false;
            }
            if (stepIndex[0] == 1) {
                var muzzle = ProjectileBasicAttack.clip(c.player, launchEye, pos[0]);
                var barrierMuzzle = IceBarriers.firstFriendlyHit(c.player, launchEye, muzzle.end(), HIT_RADIUS * 0.5);
                if (barrierMuzzle != null && hitBarriers.add(barrierMuzzle.id)) {
                    IceBarriers.shatter(c, barrierMuzzle, shotgunDir, true, wallDmg, null);
                    WeaponPosePayload.play(c.player, Move.MARK_TICK, 3);
                }
                if (muzzle.blocked()) {
                    AbilityVisuals.flight(c, launchEye, muzzle.end(), stepIndex[0], false, visual);
                    pos[0] = muzzle.end();
                    if (muzzle.windBlocked()) muzzle.showWindIntercept();
                    finish.run();
                    AbilityVisuals.dissipate(c, pos[0]);
                    return false;
                }
            }

            double remaining = Math.max(0.0, RANGE - traveled[0]);
            double step = Math.min(velocity * rate, remaining);
            Vec3 desiredEnd = pos[0].add(direction.scale(step));
            var segment = ProjectileBasicAttack.clip(c.player, pos[0], desiredEnd);
            Vec3 end = segment.end();

            var barrier = IceBarriers.firstFriendlyHit(c.player, pos[0], end, HIT_RADIUS * 0.5);
            if (barrier != null && hitBarriers.add(barrier.id)) {
                IceBarriers.shatter(c, barrier, shotgunDir, true, wallDmg, null);
                WeaponPosePayload.play(c.player, Move.MARK_TICK, 3);
            }

            record HitTarget(LivingEntity target, Vec3 point, double distSqr) {}
            List<HitTarget> hits = c.player.level().getEntitiesOfClass(LivingEntity.class,
                            new AABB(pos[0], end).inflate(padding),
                            t -> SkillTargets.enemy(c.player, t) && !hitTargets.contains(t.getUUID()))
                    .stream()
                    .map(t -> segment.contact(t.getBoundingBox(), padding, remaining)
                            .map(pt -> new HitTarget(t, pt, pos[0].distanceToSqr(pt))).orElse(null))
                    .filter(java.util.Objects::nonNull)
                    .sorted(Comparator.comparingDouble(HitTarget::distSqr))
                    .toList();

            for (HitTarget hit : hits) {
                LivingEntity target = hit.target();
                if (!hitTargets.add(target.getUUID())) continue;
                AbilityVisuals.burst(c, target.position().add(0, 0.5, 0), 0.55);
                c.slow(target, SLOW, SLOW_TICKS);
                if (FrostShatter.consumeBrittleForCustomShatter(c, target)) {
                    float critDmg = baseDmg * BRITTLE_PRIMARY_MULTIPLIER + FrostShatter.paBonusDamage(c);
                    c.damage(target, critDmg, DAMAGE.kind());
                    sprayBehindShotgun(c, target, shotgunDir, baseDmg * CONE_RATIO);
                    WeaponPosePayload.play(c.player, Move.MARK_TICK, 3);
                } else {
                    FrostShatter.damageThen(c, target, baseDmg, DAMAGE.kind(), true,
                            () -> FrostShatter.addStacks(c, target, 1));
                    WeaponPosePayload.play(c.player, Move.MARK_TICK, 3);
                }
            }

            AbilityVisuals.flight(c, pos[0], end, stepIndex[0], false, visual);
            traveled[0] += pos[0].distanceTo(end);
            pos[0] = end;
            if (segment.windBlocked()) {
                segment.showWindIntercept();
                finish.run();
                AbilityVisuals.dissipate(c, end);
                return false;
            }
            if (segment.blocked() || traveled[0] + 1.0E-7 >= RANGE) {
                finish.run();
                AbilityVisuals.dissipate(c, end);
                return false;
            }
            return true;
        }, finish);
    }

    private static void sprayBehindShotgun(Cast c, LivingEntity sourceTarget, Vec3 dir, float splashDmg) {
        Vec3 origin = sourceTarget.position();
        Vec3 blastEye = sourceTarget.getBoundingBox().getCenter();
        double cosHalf = Math.cos(Math.toRadians(CONE_ANGLE * 0.5));
        List<LivingEntity> others = c.player.level().getEntitiesOfClass(LivingEntity.class,
                new AABB(origin, origin).inflate(CONE_RANGE, 2.5, CONE_RANGE),
                t -> t != sourceTarget && SkillTargets.enemy(c.player, t)
                        && FrostShatter.hasBlockLos(c.player.level(), c.player, blastEye, t.getBoundingBox().getCenter()));
        for (LivingEntity other : others) {
            Vec3 flat = other.position().subtract(origin).multiply(1, 0, 1);
            if (flat.lengthSqr() > CONE_RANGE * CONE_RANGE + 1.0E-6) continue;
            if (flat.lengthSqr() >= 1.0E-6 && flat.normalize().dot(dir) < cosHalf - 1.0E-6) continue;
            AbilityVisuals.beam(c, blastEye, other.getBoundingBox().getCenter(), 0.12);
            FrostShatter.damageThen(c, other, splashDmg, DAMAGE.kind(), false,
                    () -> FrostShatter.addStacks(c, other, 2));
        }
        AbilityVisuals.emit(c, com.myriad.character.ability.AbilityVfxGeometry.ARC,
                origin.add(0, 0.7, 0), origin.add(dir).add(0, 0.7, 0), CONE_RANGE, CONE_ANGLE, 10, false);
    }

    @Override public void present(Cast c) {
        AbilityVisuals.arc(c, c.player.position(), 1.3, 80);
    }
}
