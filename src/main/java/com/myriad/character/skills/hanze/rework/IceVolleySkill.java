package com.myriad.character.skills.hanze.rework;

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
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import static com.myriad.combat.DamageCalc.Kind.*;

/** Q: 冰锥术 — fires 3 icicles (4t gap); every icicle stacks +1 Frost, 3rd Heavy Icicle shatters Brittle or friendly IceBarriers. */
public final class IceVolleySkill extends AbilitySkill {
    public static final int SHOTS = 3, SHOT_GAP_TICKS = 4, SLOW_TICKS = 24;
    public static final double RANGE = 15, SPEED = 1.5, HIT_RADIUS = .75;
    public static final float SLOW = .25f;

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.spellPower(MAGIC, 28, 10, .22f)
                    .segment("skill.myriad.damage.segment.projectile", SHOTS);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of("range", RANGE, "shots", SHOTS, "gap", SHOT_GAP_TICKS / 20.0, "slow_pct", SLOW * 100);
    }

    public IceVolleySkill(Definition definition) {
        super(definition);
    }

    @Override public void release(Cast c) {
        float dmg = DAMAGE.value(c);
        for (int i = 0; i < SHOTS; i++) {
            int shot = i;
            c.actionLater(shot * SHOT_GAP_TICKS, () -> {
                if (shot < SHOTS - 1) {
                    c.actionProjectile(RANGE, SPEED, HIT_RADIUS, false, false, (t, back) -> {
                        c.damage(t, dmg, DAMAGE.kind());
                        c.slow(t, SLOW, SLOW_TICKS);
                        FrostShatter.addStacks(c, t, 1);
                    });
                } else {
                    launchHeavyThirdIcicle(c, dmg);
                }
                StaffHandCues.volley(c, shot);
            });
        }
    }

    private static void launchHeavyThirdIcicle(Cast c, float dmg) {
        Vec3 aim = c.player.getLookAngle();
        Vec3 direction = aim.lengthSqr() < 1.0E-8 ? c.forward(1) : aim.normalize();
        final Vec3 launchEye = c.player.getEyePosition();
        final double velocity = SPEED * HeroProjectileTuning.SPEED;
        final double padding = HIT_RADIUS * HeroProjectileTuning.ENTITY_PADDING;
        final UUID flightId = UUID.randomUUID();
        final int visual = c.newVisualInstance();
        final int safetyTicks = Math.max(40, 4 * (int) Math.ceil(RANGE / velocity));

        final Vec3[] pos = {launchEye.add(direction.scale(0.4))};
        final double[] traveled = {0.0};
        final double[] flightAge = {0.0};
        final int[] stepIndex = {0};
        final long[] lastTick = {c.now()};
        final boolean[] ended = {false};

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
                if (barrierMuzzle != null) {
                    AbilityVisuals.flight(c, launchEye, barrierMuzzle.center, stepIndex[0], false, visual);
                    finish.run();
                    IceBarriers.shatter(c, barrierMuzzle, direction, false, 0f, null);
                    return false;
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

            record EnemyHit(LivingEntity target, Vec3 point, double distSqr) {}
            EnemyHit bestEnemy = c.player.level().getEntitiesOfClass(LivingEntity.class,
                            new AABB(pos[0], end).inflate(padding),
                            t -> SkillTargets.enemy(c.player, t))
                    .stream()
                    .map(t -> segment.contact(t.getBoundingBox(), padding, remaining)
                            .map(pt -> new EnemyHit(t, pt, pos[0].distanceToSqr(pt))).orElse(null))
                    .filter(java.util.Objects::nonNull)
                    .min(Comparator.comparingDouble(EnemyHit::distSqr))
                    .orElse(null);

            var hitBarrier = IceBarriers.firstFriendlyHit(c.player, pos[0], end, HIT_RADIUS * 0.5);
            double barrierDistSqr = hitBarrier == null ? Double.POSITIVE_INFINITY
                    : pos[0].distanceToSqr(hitBarrier.center);
            double enemyDistSqr = bestEnemy == null ? Double.POSITIVE_INFINITY : bestEnemy.distSqr();

            if (bestEnemy != null && enemyDistSqr <= barrierDistSqr) {
                AbilityVisuals.flight(c, pos[0], bestEnemy.point(), stepIndex[0], false, visual);
                AbilityVisuals.burst(c, bestEnemy.target().position().add(0, 0.5, 0), 0.55);
                finish.run();
                c.damage(bestEnemy.target(), dmg, DAMAGE.kind());
                c.slow(bestEnemy.target(), SLOW, SLOW_TICKS);
                if (FrostShatter.isBrittle(c.player, bestEnemy.target())) {
                    FrostShatter.shatterBrittle(c, bestEnemy.target());
                } else {
                    FrostShatter.addStacks(c, bestEnemy.target(), 1);
                }
                return false;
            }

            if (hitBarrier != null) {
                AbilityVisuals.flight(c, pos[0], hitBarrier.center, stepIndex[0], false, visual);
                finish.run();
                IceBarriers.shatter(c, hitBarrier, direction, false, 0f, null);
                return false;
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

    @Override public void present(Cast c) {
        AbilityVisuals.seal(c, c.player.position(), .75, false);
    }
}
