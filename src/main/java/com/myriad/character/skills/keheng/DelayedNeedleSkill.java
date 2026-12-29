package com.myriad.character.skills.keheng;

import com.myriad.character.ability.*;
import com.myriad.character.skills.yike.RefractionPrisms;
import com.myriad.combat.*;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import java.util.*;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** 常规一 Q：迟针 — 穿己方缓时域触发时差校准（+25% 弹速、15 格射程），命中域内敌人延长 +0.5s 缓时并窃时。 */
public final class DelayedNeedleSkill extends KehengSkill {
    public static final int WINDUP_TICKS = 4;
    public static final int FIELD_EXTEND_TICKS = 10;
    public static final double RANGE = 12, CALIBRATED_RANGE = 15;
    public static final double BASE_SPEED = 1.2, CALIBRATED_SPEED = 1.5;
    public static final double HIT_RADIUS = .40;

    public static double actionRate(int rank) { return 1 - .05 * (rank + 2); }
    private static final AbilityDamageFormula DAMAGE = AbilityDamageFormula.spellPower(DamageCalc.Kind.MAGIC, 80, 24.3f, .50f);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "windup", WINDUP_TICKS / 20.0,
                "range", RANGE,
                "calibrated_range", CALIBRATED_RANGE,
                "speed_bps", BASE_SPEED * HeroProjectileTuning.SPEED * 20,
                "calibrated_speed_bps", CALIBRATED_SPEED * HeroProjectileTuning.SPEED * 20,
                "hit_radius", HIT_RADIUS * HeroProjectileTuning.ENTITY_PADDING,
                "slow_rate", actionRate(rank),
                "slow_time", KehengTimeFields.NEEDLE_TICKS / 20.0,
                "field_extend", FIELD_EXTEND_TICKS / 20.0);
    }

    public DelayedNeedleSkill(Definition d) { super(d); }

    @Override public void windupPose(AbilityRuntime.Cast c, boolean active) {
        WeaponPosePayload.windup(c, Move.NEEDLE_READY, 4, active);
    }

    @Override public void release(AbilityRuntime.Cast c) {
        int windupVisual = c.newVisualInstance();
        KehengVisuals.needleWindup(c, windupVisual);
        c.whileActive(WINDUP_TICKS + 1, age -> {
            if (!AbilityRuntime.channeling(c.player)) {
                KehengVisuals.finish(c, windupVisual);
                return false;
            }
            if (age > 0 && age % 2 == 0) KehengVisuals.needleWindup(c, windupVisual);
            return true;
        }, () -> KehengVisuals.finish(c, windupVisual));
        c.windup(WINDUP_TICKS, .5f, () -> {
            c.offensiveAction();
            KehengVisuals.finish(c, windupVisual);
            WeaponPosePayload.play(c.player, Move.NEEDLE, 6);
            launchNeedle(c);
        });
    }

    private void launchNeedle(AbilityRuntime.Cast c) {
        Vec3 aim = c.player.getLookAngle();
        Vec3 direction = aim.lengthSqr() < 1E-8 ? c.forward(1) : aim.normalize();
        Vec3 launchEye = c.player.getEyePosition();
        double padding = HIT_RADIUS * HeroProjectileTuning.ENTITY_PADDING;
        UUID flightId = UUID.randomUUID();
        int visual = c.newVisualInstance();
        int safetyTicks = 160;

        Vec3[] pos = {launchEye.add(direction.scale(.4))};
        double[] traveled = {0.0};
        double[] maxRange = {RANGE};
        double[] speedMultiplier = {BASE_SPEED};
        double[] flightAge = {0.0};
        long[] lastTick = {c.now()};
        int[] stepIndex = {0};
        boolean[] calibrated = {false};
        boolean[] ended = {false};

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
                Vec3 prism = RefractionPrisms.onSkillSegment(c, launchEye, muzzle.end(), padding);
                if (prism != null) {
                    AbilityVisuals.flight(c, launchEye, prism, stepIndex[0], false, visual);
                    finish.run();
                    return false;
                }
                Vec3 barricadeHit = com.myriad.character.skills.rivet.RivetBarricades.onSkillSegment(
                        c, launchEye, muzzle.end(), padding);
                if (barricadeHit != null) {
                    AbilityVisuals.flight(c, launchEye, barricadeHit, stepIndex[0], false, visual);
                    finish.run();
                    AbilityVisuals.dissipate(c, barricadeHit);
                    return false;
                }
                if (muzzle.blocked()) {
                    if (muzzle.windBlocked()) {
                        muzzle.showWindIntercept();
                        projectileBlockedByWind(c, muzzle.end());
                    }
                    AbilityVisuals.flight(c, launchEye, muzzle.end(), stepIndex[0], false, visual);
                    pos[0] = muzzle.end();
                    finish.run();
                    AbilityVisuals.dissipate(c, pos[0]);
                    return false;
                }
            }

            double remaining = Math.max(0.0, maxRange[0] - traveled[0]);
            double baseStep = Math.min(speedMultiplier[0] * HeroProjectileTuning.SPEED * rate, remaining);
            double step = baseStep;
            if (!calibrated[0]) {
                Vec3 probeStart = stepIndex[0] == 1 ? launchEye : pos[0];
                Vec3 probeEnd = pos[0].add(direction.scale(baseStep));
                Vec3 entry = KehengTimeFields.fieldEntryPoint(c.player, probeStart, probeEnd, now);
                if (entry != null) {
                    calibrated[0] = true;
                    maxRange[0] = CALIBRATED_RANGE;
                    speedMultiplier[0] = CALIBRATED_SPEED;
                    remaining = Math.max(0.0, maxRange[0] - traveled[0]);
                    WeaponPosePayload.play(c.player, Move.CALIBRATE, 5);
                    KehengVisuals.calibrate(c, entry, direction);
                    KehengAudio.playAt(c.player.level(), entry, "echo", 0.35f, 1.35f);
                    double preDist = Math.max(0.0, entry.subtract(pos[0]).dot(direction));
                    double fracUsed = baseStep > 1E-7 ? Math.clamp(preDist / baseStep, 0.0, 1.0) : 0.0;
                    double postStep = (1.0 - fracUsed) * CALIBRATED_SPEED * HeroProjectileTuning.SPEED * rate;
                    step = Math.min(preDist + postStep, remaining);
                }
            }
            Vec3 desiredEnd = pos[0].add(direction.scale(step));
            var segment = ProjectileBasicAttack.clip(c.player, pos[0], desiredEnd);
            Vec3 end = segment.end();

            record Contact(LivingEntity target, Vec3 point) {}
            var targets = new ArrayList<Contact>();
            for (var target : c.player.level().getEntitiesOfClass(LivingEntity.class, new AABB(pos[0], end).inflate(padding),
                    t -> SkillTargets.enemy(c.player, t))) {
                segment.contact(target.getBoundingBox(), padding, remaining)
                        .ifPresent(at -> targets.add(new Contact(target, at)));
            }
            targets.sort(Comparator.comparingDouble(t -> t.point().distanceToSqr(pos[0])));

            Vec3 prism = RefractionPrisms.onSkillSegment(c, pos[0],
                    targets.isEmpty() ? end : targets.getFirst().point(), padding);
            if (prism != null) {
                AbilityVisuals.flight(c, pos[0], prism, stepIndex[0], false, visual);
                finish.run();
                return false;
            }
            Vec3 barricadeHit = com.myriad.character.skills.rivet.RivetBarricades.onSkillSegment(
                    c, pos[0], targets.isEmpty() ? end : targets.getFirst().point(), padding);
            if (barricadeHit != null) {
                AbilityVisuals.flight(c, pos[0], barricadeHit, stepIndex[0], false, visual);
                finish.run();
                AbilityVisuals.dissipate(c, barricadeHit);
                return false;
            }
            if (!targets.isEmpty()) {
                var collision = targets.getFirst();
                LivingEntity target = collision.target();
                Vec3 contact = collision.point();
                AbilityVisuals.flight(c, pos[0], contact, stepIndex[0], false, visual);
                boolean inField = KehengTimeFields.isTargetInOwnField(c.player, target, now);
                float before = KehengTimeFields.health(target);
                c.damage(target, DAMAGE.value(c), DamageCalc.Kind.MAGIC);
                if (KehengTimeFields.health(target) < before) {
                    KehengTimeFields.needle(c, target, actionRate(c.rank), inField ? FIELD_EXTEND_TICKS : 0);
                    if (inField) TimeTheft.tryHeroTimeTheft(c.player, target, now);
                    KehengAudio.playAt(c.player.level(), contact, "hit", 0.42f, 1.0f);
                }
                AbilityVisuals.burst(c, target.position().add(0, .5, 0), .55);
                finish.run();
                return false;
            }

            AbilityVisuals.flight(c, pos[0], end, stepIndex[0], false, visual);
            traveled[0] += pos[0].distanceTo(end);
            pos[0] = end;
            if (segment.windBlocked()) {
                segment.showWindIntercept();
                projectileBlockedByWind(c, end);
            }
            if (segment.blocked() || traveled[0] + 1E-7 >= maxRange[0]) {
                finish.run();
                AbilityVisuals.dissipate(c, pos[0]);
                return false;
            }
            return true;
        }, finish);
    }
}
