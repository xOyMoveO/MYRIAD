package com.myriad.character.skills.sulan;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.ability.ActionTime;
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

/** W: 灵风掷刃 — non-targeted piercing wind blade that plants 1 Wind Eye behind first hero hit or at range/wall stop. */
public final class SpiritWindMarkSkill extends AbilitySkill {
    public static final double RANGE = 14, BLOCKS_PER_SECOND = 34.0, PROJECTILE_RADIUS = 0.95, BEHIND_HERO_OFFSET = 2.0;
    public static final double PROJECTILE_SPEED = (BLOCKS_PER_SECOND / 20.0) / HeroProjectileTuning.SPEED;
    public static final int SLOW_TICKS = 30;
    public static final float SLOW_RATE = .20f;

    private static final AbilityDamageFormula DAMAGE = AbilityDamageFormula.bonusPhysical(35, 14, .45f);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    public SpiritWindMarkSkill(Definition definition) {
        super(definition);
    }

    @Override public void release(Cast c) {
        c.offensiveAction();
        Vec3 aim = c.player.getLookAngle();
        Vec3 direction = aim.lengthSqr() < 1.0E-8 ? c.forward(1) : aim.normalize();
        WindCastCues.release(c, direction);
        SulanAudio.play(c.player, "throw", .52f, 1.0f, false);

        final Vec3 launchEye = c.player.getEyePosition();
        final double eyeOffset = launchEye.y - c.player.getY();
        final double velocity = BLOCKS_PER_SECOND / 20.0;
        final double padding = PROJECTILE_RADIUS * HeroProjectileTuning.ENTITY_PADDING;
        final UUID flightId = UUID.randomUUID();
        final int visual = c.newVisualInstance();
        final int safetyTicks = Math.max(40, HeroProjectileTuning.timeout(RANGE / velocity));

        final Vec3[] pos = {launchEye.add(direction.scale(0.4))};
        final double[] traveled = {0.0};
        final double[] flightAge = {0.0};
        final int[] stepIndex = {0};
        final long[] lastTick = {c.now()};
        final boolean[] spawnedEye = {false};
        final boolean[] ended = {false};
        final Set<UUID> hit = new HashSet<>();

        Runnable finishNoDissipate = () -> {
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
                finishNoDissipate.run();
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
                        WindVisuals.windBladeBlocked(c, muzzle.end(), direction);
                    } else if (!spawnedEye[0]) {
                        spawnedEye[0] = true;
                        WindEyes.spawn(c.player, c.player.position(), c.player.position());
                    }
                    finishNoDissipate.run();
                    if (!muzzle.windBlocked()) AbilityVisuals.dissipate(c, pos[0]);
                    return false;
                }
            }

            double remaining = Math.max(0.0, RANGE - traveled[0]);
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

            float dmg = DAMAGE.value(c);
            for (var contact : targets) {
                LivingEntity target = contact.target();
                hit.add(target.getUUID());
                if (c.damage(target, dmg, DAMAGE.kind())) {
                    WindVisuals.cut(c, target, .72, 110);
                }
                c.slow(target, SLOW_RATE, SLOW_TICKS);
                AbilityVisuals.burst(c, target.position().add(0, .5, 0), .55);
                if (!spawnedEye[0] && c.hero(target)) {
                    spawnedEye[0] = true;
                    Vec3 flatDir = new Vec3(direction.x, 0, direction.z);
                    Vec3 horiz = flatDir.lengthSqr() < 1.0E-6 ? c.forward(1) : flatDir.normalize();
                    Vec3 behind = target.position().add(horiz.scale(BEHIND_HERO_OFFSET));
                    WindEyes.spawn(c.player, behind, target.position());
                }
            }

            Vec3 prev = pos[0];
            AbilityVisuals.flight(c, prev, end, stepIndex[0], false, visual);
            traveled[0] += prev.distanceTo(end);
            pos[0] = end;

            if (segment.windBlocked()) {
                segment.showWindIntercept();
                WindVisuals.windBladeBlocked(c, end, direction);
                finishNoDissipate.run();
                return false;
            }
            if (segment.blocked()) {
                if (!spawnedEye[0]) {
                    spawnedEye[0] = true;
                    Vec3 preWall = end.subtract(direction.scale(0.35));
                    Vec3 feetDesired = new Vec3(preWall.x, Math.min(preWall.y, c.player.getY()), preWall.z);
                    Vec3 feetPrev = new Vec3(prev.x, Math.min(prev.y, c.player.getY()), prev.z);
                    WindEyes.spawn(c.player, feetDesired, feetPrev);
                }
                finishNoDissipate.run();
                AbilityVisuals.dissipate(c, end);
                return false;
            }
            if (traveled[0] + 1.0E-7 >= RANGE) {
                if (!spawnedEye[0]) {
                    spawnedEye[0] = true;
                    Vec3 feetEnd = new Vec3(pos[0].x, pos[0].y - eyeOffset, pos[0].z);
                    Vec3 feetPrev = new Vec3(prev.x, prev.y - eyeOffset, prev.z);
                    WindEyes.spawn(c.player, feetEnd, feetPrev);
                }
                finishNoDissipate.run();
                AbilityVisuals.dissipate(c, pos[0]);
                return false;
            }
            return true;
        }, finishNoDissipate);
    }
}
