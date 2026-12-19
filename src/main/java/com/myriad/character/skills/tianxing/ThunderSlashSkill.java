package com.myriad.character.skills.tianxing;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.HeroProjectileTuning;
import com.myriad.combat.ProjectileBasicAttack;
import com.myriad.combat.SkillTargets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import static com.myriad.combat.DamageCalc.Kind.MAGIC;
import static com.myriad.network.payload.ThunderSkillViewPayload.*;

/**
 * E-B: 斩雷 — 10-action-tick charged 20-block piercing sword wave (blocked by walls & Wind Wall).
 * Deals magic damage (+25% if target already has >=2 Charged) + 1 Charged + 0.6s root on first enemy hero.
 * Piercing a friendly wedge overloads & consumes it (60% 9-block circuit + 1 Charged).
 * Plants 1 distant wedge ~2 blocks behind first enemy hero hit (or at end/pre-wall if no hero hit; none on Wind Wall).
 */
public final class ThunderSlashSkill extends AbilitySkill {
    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.spellPower(MAGIC, 90, 28, .85f);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    private static final double MUZZLE_OFFSET = .4;
    public static final int WINDUP = 10, ROOT_TICKS = 12, CHARGED_BONUS_THRESHOLD = 2;
    public static final double RANGE = 20, SPEED = 4, RADIUS = 1, BEHIND_HERO_OFFSET = 2.0;
    public static final float CHARGED_BONUS_RATE = 0.25f, OVERLOAD_RATIO = 0.60f;

    public ThunderSlashSkill(Definition definition) {
        super(definition);
    }

    @Override public boolean hasOwnCastSound() { return true; }

    @Override public void windupPose(Cast c, boolean winding) {
        if (!winding) return;
        Vec3 eye = c.player.getEyePosition();
        var line = ProjectileBasicAttack.clip(c.player, eye, eye.add(c.player.getLookAngle().scale(MUZZLE_OFFSET + RANGE)));
        AbilityVisuals.emit(c, AbilityVfxGeometry.CHARGE, eye, line.end(), .32 - .22 * c.windupProgress(), 0, 2, false);
    }

    @Override public void release(Cast c) {
        ThunderSkillPresentation.charged(c, WINDUP, SLASH_READY, SLASH_FIRE, () -> {
            ThunderAudio.play(c, ThunderAudio.Cue.CAST);
            launchWave(c);
        });
    }

    private void launchWave(Cast c) {
        Vec3 aim = c.player.getLookAngle();
        Vec3 direction = aim.lengthSqr() < 1.0E-8 ? c.forward(1) : aim.normalize();
        final Vec3 launchEye = c.player.getEyePosition();
        final double eyeOffset = launchEye.y - c.player.getY();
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
        final boolean[] rooted = {false};
        final boolean[] plantedWedge = {false};
        final int[] newlyPlantedId = {0};
        final boolean[] ended = {false};
        final Set<UUID> hit = new HashSet<>();
        final float baseDmg = DAMAGE.value(c);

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
                    } else if (!plantedWedge[0]) {
                        plantedWedge[0] = true;
                        ThunderCircuit.plantWedge(c.player, c.player.position(), c.player.position());
                    }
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

            // Check & overload-detonate any existing friendly wedge pierced along this step.
            while (true) {
                ThunderCircuit.Wedge pierced = ThunderCircuit.findWedgeOnSegment(
                        c.player, pos[0], end, ThunderCircuit.WEDGE_HIT_RADIUS, newlyPlantedId[0]);
                if (pierced == null) break;
                if (!ThunderCircuit.consumeWedge(c.player, pierced.id())) break;
                AbilityVisuals.emit(c, AbilityVfxGeometry.BURST, pierced.pos().add(0, .9, 0), pierced.pos(),
                        1.6, ThunderVfxGeometry.OVERLOAD, 6, false);
                ThunderAudio.play(c, ThunderAudio.Cue.JUDGMENT, pierced.pos());
                float overloadDmg = baseDmg * OVERLOAD_RATIO;
                ThunderCircuit.propagateCircuit(c, null, pierced, overloadDmg, overloadDmg);
            }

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
                ThunderAudio.play(c, ThunderAudio.Cue.HIT, target.position());
                int existingCharged = ThunderCircuit.charged(c.player, target);
                float dmg = baseDmg * (existingCharged >= CHARGED_BONUS_THRESHOLD ? 1.0f + CHARGED_BONUS_RATE : 1.0f);
                c.damage(target, dmg, DAMAGE.kind());
                AbilityVisuals.burst(c, target.position().add(0, .5, 0), .6);
                ThunderCircuit.addCharged(c, target, 1);

                if (!rooted[0] && c.hero(target)) {
                    rooted[0] = true;
                    c.root(target, ROOT_TICKS, false);
                    if (!plantedWedge[0]) {
                        plantedWedge[0] = true;
                        Vec3 flatDir = new Vec3(direction.x, 0, direction.z);
                        Vec3 horiz = flatDir.lengthSqr() < 1.0E-6 ? c.forward(1) : flatDir.normalize();
                        ThunderCircuit.Wedge placed = ThunderCircuit.plantWedge(
                                c.player, target.position().add(horiz.scale(BEHIND_HERO_OFFSET)), target.position());
                        newlyPlantedId[0] = placed == null ? 0 : placed.id();
                    }
                }
            }

            Vec3 prev = pos[0];
            AbilityVisuals.flight(c, prev, end, stepIndex[0], false, visual);
            traveled[0] += prev.distanceTo(end);
            pos[0] = end;

            if (segment.windBlocked()) {
                segment.showWindIntercept();
                finish.run();
                AbilityVisuals.dissipate(c, end);
                return false;
            }
            if (segment.blocked()) {
                if (!plantedWedge[0]) {
                    plantedWedge[0] = true;
                    Vec3 preWall = end.subtract(direction.scale(0.35));
                    Vec3 feetDesired = new Vec3(preWall.x, Math.min(preWall.y, c.player.getY()), preWall.z);
                    Vec3 feetPrev = new Vec3(prev.x, Math.min(prev.y, c.player.getY()), prev.z);
                    ThunderCircuit.plantWedge(c.player, feetDesired, feetPrev);
                }
                finish.run();
                AbilityVisuals.dissipate(c, end);
                return false;
            }
            if (traveled[0] + 1.0E-7 >= RANGE) {
                if (!plantedWedge[0]) {
                    plantedWedge[0] = true;
                    Vec3 feetEnd = new Vec3(pos[0].x, pos[0].y - eyeOffset, pos[0].z);
                    Vec3 feetPrev = new Vec3(prev.x, prev.y - eyeOffset, prev.z);
                    ThunderCircuit.plantWedge(c.player, feetEnd, feetPrev);
                }
                finish.run();
                AbilityVisuals.dissipate(c, pos[0]);
                return false;
            }
            return true;
        }, finish);
    }
}
