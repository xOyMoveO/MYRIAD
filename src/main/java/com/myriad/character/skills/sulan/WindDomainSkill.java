package com.myriad.character.skills.sulan;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.combat.effect.KnockbackBuffer;
import com.myriad.game.arena.MatchAssists;
import com.myriad.game.lane.VisionSystem;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * R-B: 风域归阵 — 7-block following wind domain for 100t (+15% ally haste, -25% enemy slow),
 * opening burst + 2 symmetric Wind Eyes at ~4.5 blocks left/right edge.
 * Recastable after 10t (or auto-triggers on 100t expiry) to pull nearby enemies inward (wall-clipped)
 * and pull/detonate all friendly Wind Eyes within 14 blocks (100% / 65% / 50% repeat scaling).
 */
public final class WindDomainSkill extends AbilitySkill {
    public static final int FIELD_TICKS = 100, RECAST_DELAY_TICKS = 10, REFRESH_TICKS = 4, STATUS_TICKS = 8;
    private static final int AUTO_COLLAPSE_WARNING_TICKS = FIELD_TICKS - 20;
    private static final int SEAL_REFRESH_LIFE = 6;
    public static final double RADIUS = 7, SPAWN_EYE_OFFSET = 4.5, CONVERGE_EYE_RANGE = 14,
            CONVERGE_BURST_RADIUS = 4.5, PULL_ENEMY_RADIUS = 5.5, MAX_PULL_DISTANCE = 2.2;
    public static final float HASTE_RATE = .15f, SLOW_RATE = .25f;

    public static float repeatScale(int hitIndex) {
        return hitIndex <= 1 ? 1.0f : hitIndex == 2 ? 0.65f : 0.50f;
    }

    private static final AbilityDamageFormula OPENING_DAMAGE =
            AbilityDamageFormula.bonusPhysical(75, 35, .55f).segment("skill.myriad.damage.segment.primary", 1);
    private static final AbilityDamageFormula DETONATE_DAMAGE =
            AbilityDamageFormula.bonusPhysical(55, 25, .35f).segment("skill.myriad.damage.segment.splash", 1);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(OPENING_DAMAGE, DETONATE_DAMAGE);
    }

    public WindDomainSkill(Definition definition) {
        super(definition);
    }

    @Override public boolean hasOwnCastSound() { return true; }

    @Override public boolean recastWhileMoving() { return true; }

    @Override public boolean recastWhileRooted() { return true; }

    @Override public boolean recastAvailable(Cast c) {
        var m = c.memory();
        return m.until > c.now() && c.now() >= m.last;
    }

    @Override public void recast(Cast c) {
        c.offensiveAction();
        converge(c, c.memory().count);
    }

    @Override public void present(Cast c) {
        AbilityVisuals.following(c, AbilityVfxGeometry.SEAL, c.player, RADIUS, 0, SEAL_REFRESH_LIFE);
    }

    @Override public void release(Cast c) {
        c.offensiveAction();
        WindCastCues.release(c, c.forward(1), 0);
        SulanAudio.play(c.player, "domain_open", 0.78f, 1.0f, false);
        Vec3 origin = c.player.position();
        c.area(origin, RADIUS, OPENING_DAMAGE.value(c), OPENING_DAMAGE.kind());

        Vec3 forward = c.forward(1);
        Vec3 right = new Vec3(-forward.z, 0, forward.x);
        right = right.lengthSqr() < 1.0E-6 ? new Vec3(1, 0, 0) : right.normalize();
        WindEyes.spawn(c.player, origin.add(right.scale(SPAWN_EYE_OFFSET)), origin);
        WindEyes.spawn(c.player, origin.add(right.scale(-SPAWN_EYE_OFFSET)), origin);

        var m = c.memory();
        int token = ++m.count;
        m.last = c.now() + RECAST_DELAY_TICKS;
        m.until = c.now() + FIELD_TICKS;
        c.buff(getId(), FIELD_TICKS);
        refreshField(c, 0);

        c.whileActive(FIELD_TICKS, age -> {
            if (m.count != token || m.until <= 0) return false;
            if (age == RECAST_DELAY_TICKS) {
                c.buff(getId() + "_recast", FIELD_TICKS - RECAST_DELAY_TICKS);
                if (c.player.connection != null) com.myriad.player.PlayerDataProvider.syncToClient(c.player);
            }
            if (age == AUTO_COLLAPSE_WARNING_TICKS) {
                c.buff(getId() + "_recast", FIELD_TICKS - AUTO_COLLAPSE_WARNING_TICKS);
                if (c.player.connection != null) com.myriad.player.PlayerDataProvider.syncToClient(c.player);
            }
            int phase = age < RECAST_DELAY_TICKS ? 0 : (age >= AUTO_COLLAPSE_WARNING_TICKS ? 2 : 1);
            if (age > 0 && age < FIELD_TICKS && (age == RECAST_DELAY_TICKS
                    || age == AUTO_COLLAPSE_WARNING_TICKS || age % REFRESH_TICKS == 0)) {
                AbilityVisuals.following(c, AbilityVfxGeometry.SEAL, c.player, RADIUS, phase, SEAL_REFRESH_LIFE);
            }
            if (age > 0 && age < FIELD_TICKS && age % REFRESH_TICKS == 0) {
                refreshField(c, age);
            }
            if (age >= FIELD_TICKS) {
                converge(c, token);
                return false;
            }
            return true;
        }, () -> {
            if (m.count == token) {
                m.until = 0;
                c.buff(getId(), 0);
                c.buff(getId() + "_recast", 0);
                AbilityVisuals.cancelSkill(c);
            }
        });
    }

    private void refreshField(Cast c, int age) {
        Vec3 at = c.player.position();
        boolean visual = age % 8 == 0;
        for (var ally : c.allies(at, RADIUS)) {
            c.slow(ally, -HASTE_RATE, STATUS_TICKS);
            if (visual) WindVisuals.domainWind(c, ally, false);
        }
        for (var t : c.enemies(at, RADIUS)) {
            c.slow(t, SLOW_RATE, STATUS_TICKS);
            if (visual) WindVisuals.domainWind(c, t, true);
        }
    }

    private void converge(Cast c, int token) {
        var m = c.memory();
        // At-most-once settlement: clear the active token before any pull, damage or visual side effect.
        if (m.count != token || m.until <= 0) return;
        m.until = 0;
        c.buff(getId(), 0);
        c.buff(getId() + "_recast", 0);
        AbilityVisuals.cancelSkill(c);
        WindCastCues.release(c, c.forward(1), 1);

        Vec3 center = c.player.position();
        for (LivingEntity enemy : c.enemies(center, PULL_ENEMY_RADIUS)) {
            if (VisionSystem.canSee(c.player, enemy)) {
                pullInward(c, enemy, center);
            }
        }

        // Burst membership is evaluated strictly after the wall-clipped inward pull has moved targets.
        List<LivingEntity> targets = c.enemies(center, CONVERGE_BURST_RADIUS);
        List<WindEyes.Eye> eyes = WindEyes.withinRange(c.player, center, CONVERGE_EYE_RANGE, false);
        Map<UUID, Integer> hitCounts = new HashMap<>();
        float baseDamage = DETONATE_DAMAGE.value(c);
        int detonatedCount = 0;
        for (WindEyes.Eye eye : eyes) {
            if (!WindEyes.detonate(c.player, eye.id())) continue;
            detonatedCount++;
            WindVisuals.convergeEye(c, eye.pos(), center);
            for (LivingEntity target : targets) {
                if (!target.isAlive()) continue;
                int hitIndex = hitCounts.merge(target.getUUID(), 1, Integer::sum);
                c.damageRapid(target, baseDamage * repeatScale(hitIndex), DETONATE_DAMAGE.kind());
            }
        }
        WindVisuals.convergeBurst(c, center, CONVERGE_BURST_RADIUS, detonatedCount);
    }

    private void pullInward(Cast c, LivingEntity enemy, Vec3 center) {
        Vec3 delta = center.subtract(enemy.position()).multiply(1, 0, 1);
        double dist = delta.length();
        if (dist <= 0.35) return;
        double wanted = Math.min(MAX_PULL_DISTANCE, Math.max(0.0, dist - 0.5));
        if (wanted <= 0.05) return;

        Vec3 dir = delta.scale(1.0 / dist);
        ServerLevel level = (ServerLevel) enemy.level();
        int steps = Math.max(1, (int) Math.ceil(wanted / 0.2));
        Vec3 safeOffset = Vec3.ZERO;
        Vec3 prevBody = enemy.position().add(0, 0.6, 0);
        for (int i = 1; i <= steps; i++) {
            Vec3 candidateOffset = dir.scale(wanted * i / steps);
            Vec3 candidatePos = enemy.position().add(candidateOffset);
            BlockPos blockPos = BlockPos.containing(candidatePos);
            if (!level.hasChunkAt(blockPos) || !level.getWorldBorder().isWithinBounds(blockPos)) break;
            if (!level.noCollision(enemy, enemy.getBoundingBox().move(candidateOffset))) break;
            Vec3 nextBody = candidatePos.add(0, 0.6, 0);
            if (level.clip(new ClipContext(prevBody, nextBody, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, enemy))
                    .getType() != HitResult.Type.MISS) {
                break;
            }
            safeOffset = candidateOffset;
            prevBody = nextBody;
        }
        if (safeOffset.lengthSqr() <= 0.0025) return;

        Vec3 oldPos = enemy.position();
        KnockbackBuffer.beginIndependent(enemy);
        enemy.move(MoverType.SHULKER, safeOffset);
        if (enemy.position().distanceToSqr(oldPos)>.0001)
            com.myriad.game.realm.SkyDescent.displaced(c.player,enemy);
        enemy.resetFallDistance();
        if (enemy instanceof ServerPlayer sp && sp.connection != null) {
            sp.connection.teleport(sp.getX(), sp.getY(), sp.getZ(), sp.getYRot(), sp.getXRot());
        }
        MatchAssists.controlled(c.player, enemy);
        c.trail(oldPos.add(0, .6, 0), enemy.position().add(0, .6, 0));
    }
}
