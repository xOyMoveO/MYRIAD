package com.myriad.character.skills.hanze;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.ability.StaffHandCues;
import com.myriad.combat.HeroProjectileTuning;
import com.myriad.combat.ProjectileBasicAttack;
import com.myriad.combat.SkillTargets;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.registry.ModSounds;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import static com.myriad.combat.DamageCalc.Kind.*;

/** Q: 冰锥术 — fires 3 icicles (4t gap); every icicle stacks +1 Frost, 3rd Heavy Icicle shatters Brittle or friendly IceBarriers. */
public final class IceVolleySkill extends AbilitySkill {
    public static final int SHOTS = 3, SHOT_GAP_TICKS = 4, SLOW_TICKS = 20;
    public static final double RANGE = 15, SPEED = 1.5, HIT_RADIUS = .75;
    public static final float SLOW = .18f;

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.spellPower(MAGIC, 18, 6, .13f)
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

    @Override public boolean hasOwnCastSound() { return true; }

    @Override public void release(Cast c) {
        c.offensiveAction();
        float dmg = DAMAGE.value(c);
        for (int i = 0; i < SHOTS; i++) {
            int shot = i;
            c.actionLater(shot * SHOT_GAP_TICKS, () -> {
                if (shot < SHOTS - 1) {
                    c.player.level().playSound(null, c.player.getX(), c.player.getY() + 1.0, c.player.getZ(),
                            ModSounds.HANZE_ICE_SPIKE_CAST.get(), SoundSource.PLAYERS, 0.48f, 1.32f + shot * 0.08f);
                    c.actionProjectile(RANGE, SPEED, HIT_RADIUS, false, false, (t, back) -> hitIcicle(c, t, dmg, false));
                } else {
                    c.player.level().playSound(null, c.player.getX(), c.player.getY() + 1.0, c.player.getZ(),
                            ModSounds.HANZE_ICE_SPIKE_CAST.get(), SoundSource.PLAYERS, 0.92f, 0.72f);
                    launchHeavyThirdIcicle(c, dmg);
                }
                StaffHandCues.volley(c, shot);
                Move poseMove = shot == 0 ? Move.NEEDLE : (shot == 1 ? Move.BOUNDARY : Move.CLEAVE);
                WeaponPosePayload.aimed(c.player, poseMove, shot == 2 ? 11 : 6, c.forward(1));
            });
        }
    }

    private static void hitIcicle(Cast c, LivingEntity target, float dmg, boolean heavy) {
        FrostShatter.damageThen(c, target, dmg, DAMAGE.kind(), true, () -> {
            c.slow(target, SLOW, SLOW_TICKS);
            if (heavy && FrostShatter.isBrittle(c.player, target)) {
                FrostShatter.shatterBrittle(c, target);
                WeaponPosePayload.play(c.player, Move.MARK_TICK, 3);
            } else {
                FrostShatter.addStacks(c, target, 1);
                if (heavy) WeaponPosePayload.play(c.player, Move.MARK_TICK, 3);
            }
        });
    }

    private static void launchHeavyThirdIcicle(Cast c, float dmg) {
        Vec3 aim = c.player.getLookAngle();
        Vec3 direction = aim.lengthSqr() < 1.0E-8 ? c.forward(1) : aim.normalize();
        final Vec3 launchEye = c.player.getEyePosition();
        final double velocity = SPEED * HeroProjectileTuning.SPEED;
        final double padding = HIT_RADIUS * HeroProjectileTuning.ENTITY_PADDING;
        final UUID flightId = UUID.randomUUID();
        final int visual = c.newVisualInstance();
        final int safetyTicks = Math.max(40, HeroProjectileTuning.timeout(RANGE / velocity));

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
                var barrierMuzzle = IceBarriers.firstFriendlyContact(c.player, launchEye, muzzle.end(), HIT_RADIUS * 0.5);
                if (barrierMuzzle != null) {
                    emitHeavyFlight(c, launchEye, barrierMuzzle.point(), visual);
                    finish.run();
                    IceBarriers.shatter(c, barrierMuzzle.barrier(), direction, false, 0f, null);
                    WeaponPosePayload.play(c.player, Move.MARK_TICK, 3);
                    return false;
                }
                if (muzzle.blocked()) {
                    emitHeavyFlight(c, launchEye, muzzle.end(), visual);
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

            var hitBarrier = IceBarriers.firstFriendlyContact(c.player, pos[0], end, HIT_RADIUS * 0.5);
            double barrierDistSqr = hitBarrier == null ? Double.POSITIVE_INFINITY
                    : pos[0].distanceToSqr(hitBarrier.point());
            double enemyDistSqr = bestEnemy == null ? Double.POSITIVE_INFINITY : bestEnemy.distSqr();

            if (bestEnemy != null && enemyDistSqr <= barrierDistSqr) {
                emitHeavyFlight(c, pos[0], bestEnemy.point(), visual);
                AbilityVisuals.burst(c, bestEnemy.target().position().add(0, 0.5, 0), 0.55);
                finish.run();
                hitIcicle(c, bestEnemy.target(), dmg, true);
                return false;
            }

            if (hitBarrier != null) {
                emitHeavyFlight(c, pos[0], hitBarrier.point(), visual);
                finish.run();
                IceBarriers.shatter(c, hitBarrier.barrier(), direction, false, 0f, null);
                WeaponPosePayload.play(c.player, Move.MARK_TICK, 3);
                return false;
            }

            emitHeavyFlight(c, pos[0], end, visual);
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

    private static void emitHeavyFlight(Cast c, Vec3 from, Vec3 to, int instance) {
        AbilityVisuals.fieldLayer(c, AbilityVfxGeometry.FLIGHT, from, to,
                0.38, IceVfxGeometry.ANGLE_HEAVY_ICICLE, 3, instance);
    }

    @Override public void present(Cast c) {
        AbilityVisuals.seal(c, c.player.position(), .75, false);
    }
}
