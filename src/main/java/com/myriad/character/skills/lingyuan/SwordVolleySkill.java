package com.myriad.character.skills.lingyuan;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.HeroProjectileTuning;
import com.myriad.combat.ProjectileBasicAttack;
import com.myriad.combat.SkillTargets;
import java.util.ArrayList;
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

/**
 * E-A: 万剑诀 — fires 3 independently aimed piercing swords every 3 action ticks (range 16, speed 1.6).
 * Each sword flies ~2.5 blocks past the first enemy hero pierced and embeds (or at range end / solid wall).
 * Enemy Wind Wall destroys the sword without embedding.
 */
public final class SwordVolleySkill extends AbilitySkill {
    public static final int SHOTS = 3, SHOT_GAP_TICKS = 3;
    public static final double RANGE = 16, SPEED = 1.6, HIT_RADIUS = .7, BEHIND_HERO_OFFSET = 2.5;

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.spellPower(MAGIC, 36, 12, .26f).segment("skill.myriad.damage.segment.sword", SHOTS);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of("range", RANGE, "shots", SHOTS, "gap", SHOT_GAP_TICKS / 20.0, "behind", BEHIND_HERO_OFFSET);
    }

    public SwordVolleySkill(Definition definition) {
        super(definition);
    }

    @Override public void release(Cast c) {
        c.offensiveAction();
        float dmg = DAMAGE.value(c);
        for (int i = 0; i < SHOTS; i++) {
            int shot = i;
            c.actionLater(shot * SHOT_GAP_TICKS, () -> {
                LingyuanHandCues.volley(c, shot);
                launchPiercingSword(c, dmg);
            });
        }
    }

    private void launchPiercingSword(Cast c, float dmg) {
        Vec3 aim = c.player.getLookAngle();
        Vec3 direction = aim.lengthSqr() < 1.0E-8 ? c.forward(1) : aim.normalize();
        final Vec3 launchEye = c.player.getEyePosition();
        SwordVisuals.volley(c, launchEye, direction);
        final double eyeOffset = launchEye.y - c.player.getY();
        final double velocity = SPEED * HeroProjectileTuning.SPEED;
        final double padding = HIT_RADIUS * HeroProjectileTuning.ENTITY_PADDING;
        final UUID flightId = UUID.randomUUID();
        final int visual = c.newVisualInstance();
        final int safetyTicks = Math.max(40, HeroProjectileTuning.timeout(RANGE / velocity));

        final Vec3[] pos = {launchEye.add(direction.scale(0.4))};
        final double[] traveled = {0.0};
        final double[] maxTravel = {RANGE};
        final double[] flightAge = {0.0};
        final int[] stepIndex = {0};
        final long[] lastTick = {c.now()};
        final boolean[] hitHero = {false};
        final boolean[] ended = {false};
        final Set<UUID> hit = new HashSet<>();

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
                    if (muzzle.windBlocked()) {
                        muzzle.showWindIntercept();
                    } else {
                        EmbeddedSwords.embed(c.player, c.player.position(), c.player.position());
                    }
                    finish.run();
                    AbilityVisuals.dissipate(c, pos[0]);
                    return false;
                }
            }

            double remaining = Math.max(0.0, maxTravel[0] - traveled[0]);
            double step = Math.min(velocity * rate, remaining);
            Vec3 desiredEnd = pos[0].add(direction.scale(step));
            var segment = ProjectileBasicAttack.clip(c.player, pos[0], desiredEnd);
            Vec3 end = segment.end();

            record Contact(LivingEntity target, Vec3 point) {}
            List<Contact> targets = new ArrayList<>();
            for (var target : c.player.level().getEntitiesOfClass(LivingEntity.class,
                    new AABB(pos[0], end).inflate(padding),
                    t -> SkillTargets.enemy(c.player, t) && !hit.contains(t.getUUID()))) {
                segment.contact(target.getBoundingBox(), padding, remaining)
                        .ifPresent(at -> targets.add(new Contact(target, at)));
            }
            targets.sort(Comparator.comparingDouble(contact -> contact.point().distanceToSqr(pos[0])));

            for (var contact : targets) {
                LivingEntity target = contact.target();
                hit.add(target.getUUID());
                c.damageRapid(target, dmg, DAMAGE.kind());
                AbilityVisuals.burst(c, target.position().add(0, .5, 0), .55);
                if (!hitHero[0] && c.hero(target)) {
                    hitHero[0] = true;
                    double atDist = traveled[0] + pos[0].distanceTo(contact.point());
                    maxTravel[0] = Math.min(RANGE, atDist + BEHIND_HERO_OFFSET);
                }
            }

            Vec3 prev = pos[0];
            double stepDist = prev.distanceTo(end);
            if (traveled[0] + stepDist > maxTravel[0] && stepDist > 1.0E-6) {
                double keep = Math.max(0.0, maxTravel[0] - traveled[0]);
                end = prev.add(end.subtract(prev).scale(keep / stepDist));
                stepDist = keep;
            }
            AbilityVisuals.flight(c, prev, end, stepIndex[0], false, visual);
            traveled[0] += stepDist;
            pos[0] = end;

            if (segment.windBlocked()) {
                segment.showWindIntercept();
                finish.run();
                AbilityVisuals.dissipate(c, end);
                return false;
            }
            if (segment.blocked()) {
                Vec3 preWall = end.subtract(direction.scale(0.35));
                Vec3 feetDesired = new Vec3(preWall.x, Math.min(preWall.y, c.player.getY()), preWall.z);
                Vec3 feetPrev = new Vec3(prev.x, Math.min(prev.y, c.player.getY()), prev.z);
                EmbeddedSwords.embed(c.player, feetDesired, feetPrev);
                finish.run();
                AbilityVisuals.dissipate(c, end);
                return false;
            }
            if (traveled[0] + 1.0E-7 >= maxTravel[0]) {
                Vec3 feetEnd = new Vec3(pos[0].x, pos[0].y - eyeOffset, pos[0].z);
                Vec3 feetPrev = new Vec3(prev.x, prev.y - eyeOffset, prev.z);
                EmbeddedSwords.embed(c.player, feetEnd, feetPrev);
                finish.run();
                AbilityVisuals.dissipate(c, pos[0]);
                return false;
            }
            return true;
        }, finish);
    }

}
