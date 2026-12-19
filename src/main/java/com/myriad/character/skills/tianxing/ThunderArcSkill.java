package com.myriad.character.skills.tianxing;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.ActionTime;
import com.myriad.combat.HeroProjectileTuning;
import com.myriad.combat.ProjectileBasicAttack;
import com.myriad.combat.SkillTargets;
import com.myriad.network.payload.ThunderSkillViewPayload;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * W: 雷电劫 — 6-action-tick windup, throws an 18-block high-speed arc (blocked by walls & Wind Wall).
 * Can hit an enemy OR directly strike a friendly Thunder Wedge to conduct around walls/Wind Walls!
 * Triggers 9-block BFS circuit (40% conduction + 1 Charged + 45% wedge relay bounce-back).
 */
public final class ThunderArcSkill extends AbilitySkill {
    public static final double CHAIN_RADIUS = ThunderCircuit.CIRCUIT_RANGE;
    private static final double MUZZLE_OFFSET = .4;
    public static final double RANGE = 18, SPEED = 2.5, RADIUS = .9;
    public static final int WINDUP = 6, SLOW_TICKS = 30, MAX_CHAIN_NODES = ThunderCircuit.MAX_CIRCUIT_NODES;
    public static final float SLOW_RATE = .25f, CHAIN_RATIO = .40f, WEDGE_RELAY_RATIO = ThunderCircuit.WEDGE_RELAY_RATIO;

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.physicalFromSpell(55, 20, .60f, .5f).segment("skill.myriad.damage.segment.primary", 1);
    private static final AbilityDamageFormula CHAIN =
            DAMAGE.scaled(CHAIN_RATIO).segment("skill.myriad.damage.segment.chain", 1);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE, CHAIN);
    }

    public ThunderArcSkill(Definition definition) {
        super(definition);
    }

    @Override public boolean hasOwnCastSound() { return true; }

    @Override public void windupPose(Cast c, boolean winding) {
        if (!winding) return;
        Vec3 eye = c.player.getEyePosition();
        var line = ProjectileBasicAttack.clip(c.player, eye, eye.add(c.player.getLookAngle().scale(MUZZLE_OFFSET + RANGE)));
        AbilityVisuals.emit(c, AbilityVfxGeometry.CHARGE, eye, line.end(), .19 - .14 * c.windupProgress(), 0, 2, false);
    }

    @Override public void release(Cast c) {
        ThunderSkillPresentation.charged(c, WINDUP, ThunderSkillViewPayload.ARC_READY,
                ThunderSkillViewPayload.ARC_FIRE, () -> {
                    ThunderAudio.play(c, ThunderAudio.Cue.CAST);
                    launchArc(c);
                });
    }

    private void launchArc(Cast c) {
        Vec3 aim = c.player.getLookAngle();
        Vec3 direction = aim.lengthSqr() < 1.0E-8 ? c.forward(1) : aim.normalize();
        final Vec3 launchEye = c.player.getEyePosition();
        final double velocity = SPEED * HeroProjectileTuning.SPEED;
        final double padding = RADIUS * HeroProjectileTuning.ENTITY_PADDING;
        final UUID flightId = UUID.randomUUID();
        final int visual = c.newVisualInstance();
        final int safetyTicks = Math.max(40, 4 * (int) Math.ceil(RANGE / velocity));

        final Vec3[] pos = {launchEye.add(direction.scale(MUZZLE_OFFSET))};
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

            // Check closest enemy contact vs closest friendly wedge contact strictly before wall/wind-wall end.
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

            ThunderCircuit.Wedge hitWedge = ThunderCircuit.findWedgeOnSegment(
                    c.player, pos[0], end, ThunderCircuit.WEDGE_HIT_RADIUS, 0);
            double wedgeDistSqr = hitWedge == null ? Double.MAX_VALUE
                    : pos[0].distanceToSqr(hitWedge.pos().add(0, 0.9, 0));

            if (bestEnemy != null && bestEnemy.distSqr() <= wedgeDistSqr) {
                AbilityVisuals.flight(c, pos[0], bestEnemy.point(), stepIndex[0], false, visual);
                dischargeEnemy(c, bestEnemy.target());
                finish.run();
                return false;
            }
            if (hitWedge != null) {
                Vec3 wCenter = hitWedge.pos().add(0, 0.9, 0);
                AbilityVisuals.flight(c, pos[0], wCenter, stepIndex[0], false, visual);
                dischargeWedge(c, hitWedge);
                finish.run();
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

    private void dischargeEnemy(Cast c, LivingEntity primary) {
        ThunderAudio.play(c, ThunderAudio.Cue.HIT, primary.position());
        float primaryDmg = DAMAGE.value(c);
        c.damage(primary, primaryDmg, DAMAGE.kind());
        c.slow(primary, SLOW_RATE, SLOW_TICKS);
        AbilityVisuals.burst(c, primary.position().add(0, .5, 0), .65);
        ThunderCircuit.addCharged(c, primary, 1);
        ThunderCircuit.propagateCircuit(c, primary, null, CHAIN.value(c), primaryDmg * WEDGE_RELAY_RATIO);
    }

    private void dischargeWedge(Cast c, ThunderCircuit.Wedge wedge) {
        ThunderAudio.play(c, ThunderAudio.Cue.HIT, wedge.pos());
        AbilityVisuals.burst(c, wedge.pos().add(0, .6, 0), 1.0);
        float primaryDmg = DAMAGE.value(c);
        ThunderCircuit.propagateCircuit(c, null, wedge, CHAIN.value(c), primaryDmg * WEDGE_RELAY_RATIO);
    }
}
