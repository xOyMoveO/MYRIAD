package com.myriad.character.skills.chixiao;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityRuntime.DashOutcome;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityTargeting;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.character.ability.WarSpiritHandCues;
import com.myriad.combat.effect.KnockbackBuffer;
import com.myriad.game.arena.MatchAssists;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;

/**
 * 常规二 W「追魂踏」：
 * - 移除刺客式二段回起点，改为有进无退冲阵重踏：向前猛冲 7.5 格（6 行动刻，遇实心障碍停，兼容岑渡拦截）；
 * - 沿途敌人受 55 + 18(r-1) + 0.45×额外物攻 物理伤害 + 1.5s 35% 减速；
 * - 撞中敌方英雄立即获得 +20 豪烈势与 1.5s 15% 非真实减伤（不消耗豪烈势）；
 * - 终点震出 3.5 格重踏波，将周围敌人向赤霄身前轻拉约 1.5 格（墙体截断，不穿墙）。
 */
public final class SoulPursuitSkill extends AbilitySkill {
    public static final double DASH_RANGE = 7.5;
    public static final double HIT_RADIUS = 1.2;
    public static final int DASH_TICKS = 6;
    public static final int SLOW_TICKS = 30;
    public static final float SLOW = 0.35f;
    public static final int HERO_VALOR = 20;
    public static final int GUARD_TICKS = 30;
    public static final double DAMAGE_TAKEN_RATE = 0.85;
    public static final double STOMP_RADIUS = 3.5;
    public static final double PULL_DISTANCE = 1.5;

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.bonusPhysical(55, 18, 0.45f);

    public SoulPursuitSkill(Definition definition) {
        super(definition);
    }

    @Override
    public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    @Override
    public Map<String, Number> descriptionFields(int rank) {
        return Map.of("dash_range_blocks", DASH_RANGE,
                "slow_percent", 100 * SLOW,
                "slow_seconds", SLOW_TICKS / 20.0);
    }

    @Override
    public boolean canRelease(Cast c) {
        return c.data.getBuff("g1_root") == 0
                && AbilityTargeting.clearSweep(c.player, c.forward(DASH_RANGE / DASH_TICKS));
    }

    @Override
    public void release(Cast c) {
        c.offensiveAction();
        c.memory("dashCanceled").count = 0;
        boolean[] heroHit = {false};
        c.actionDash(c.forward(DASH_RANGE), DASH_TICKS, HIT_RADIUS, (target, first) -> {
            Vec3 contact = target.position().add(0, target.getBbHeight() * .48, 0);
            AbilityVisuals.targeted(c.player, new AbilityVfxPayload(c.player.getId(), -1, 8, c.skill.index(),
                    AbilityVfxGeometry.BURST, contact, contact.add(c.forward(1)), .52f, 360, 5, c.wallTime(), false), target);
            c.damage(target, DAMAGE.value(c), DAMAGE.kind());
            c.slow(target, SLOW, SLOW_TICKS);
            if (!heroHit[0] && c.hero(target)) {
                heroHit[0] = true;
                ChixiaoValor.addValor(c.player, HERO_VALOR, true);
                c.memory("guard").until = c.now() + GUARD_TICKS;
                AbilityVisuals.seal(c, c.player.position(), 1.15, true);
            }
        }, (from, to) -> {}, outcome -> {
            if (outcome == DashOutcome.COMPLETED || outcome == DashOutcome.WALL_STOPPED) {
                stomp(c);
            }
        }, false, false);
    }

    private void stomp(Cast c) {
        Vec3 center = c.player.position();
        Vec3 pullTarget = center.add(c.forward(1.0));
        AbilityVisuals.burst(c, center, STOMP_RADIUS);
        AbilityVisuals.seal(c, center, STOMP_RADIUS, false);
        for (LivingEntity enemy : c.enemies(center, STOMP_RADIUS)) {
            pullToward(c, enemy, pullTarget);
        }
    }

    private void pullToward(Cast c, LivingEntity enemy, Vec3 targetPoint) {
        Vec3 delta = targetPoint.subtract(enemy.position()).multiply(1, 0, 1);
        double dist = delta.length();
        if (dist <= 0.35) return;
        double wanted = Math.min(PULL_DISTANCE, Math.max(0.0, dist - 0.35));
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
        c.trail(oldPos.add(0, 0.6, 0), enemy.position().add(0, 0.6, 0));
    }

    @Override
    public double incomingMultiplier(Cast c) {
        return c.memory("guard").until > c.now() ? DAMAGE_TAKEN_RATE : 1.0;
    }

    @Override
    public void present(Cast c) {
        AbilityVisuals.seal(c, c.player.position(), 0.85, false);
    }

    @Override
    public void dashPose(Cast c, DashPose phase, Vec3 direction) {
        if (phase == DashPose.CANCEL) {
            c.memory("dashCanceled").count = 1;
        }
        WarSpiritHandCues.dash(c, phase, false);
    }
}
