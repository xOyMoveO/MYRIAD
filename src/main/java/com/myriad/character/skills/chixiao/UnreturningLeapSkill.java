package com.myriad.character.skills.chixiao;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityTargeting;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.ability.WarSpiritHandCues;
import com.myriad.combat.DamageCalc;
import com.myriad.game.arena.JiarenManager;
import com.myriad.player.ModShieldSystem;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * 终极 A R-A「破军无回」：
 * - 保留 12 格选点 actionLeap 抛物线跃砸（ChixiaoLeapChecks 与 WarSpiritHandCues 契约）；
 * - 落地前先击碎 4.5 格内敌人 50% 护盾，随后泄空全部豪烈势造成 165 + 75(r-1) + 0.85×额外物攻 物理伤害
 *   （每泄 10 势 +6%，满势 +60%）+ 2s 40% 减速；
 * - 破军处决线：敌方英雄当前生命比例低于 16% + 1.2%×(泄势/10)（满势 28%）最大生命时改为结算等额真实斩杀伤害；
 * - 击杀刷新：落地击杀或落地后 1.5s（30t）内由赤霄击杀受击敌方英雄，立即拉满 100 豪烈势并在 8s 内免蓝再次施放（上限 2 次刷新）。
 */
public final class UnreturningLeapSkill extends AbilitySkill {
    public static final double RANGE = 12.0;
    public static final double RADIUS = 4.5;
    public static final double HEIGHT = 2.0;
    public static final int LEAP_TICKS = 14;
    public static final int SLOW_TICKS = 40;
    public static final float SLOW = 0.40f;
    public static final double SHIELD_SHATTER_RATIO = 0.50;
    public static final float DAMAGE_BONUS_PER_10_VALOR = 0.06f;
    public static final double EXECUTE_BASE_RATIO = 0.16;
    public static final double EXECUTE_PER_10_VALOR = 0.012;
    public static final int EXECUTE_HIT_ANGLE = 230;
    public static final int RECAST_READY_ANGLE = 231;

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.bonusPhysical(165, 75, 0.85f);

    public UnreturningLeapSkill(Definition definition) {
        super(definition);
    }

    @Override
    public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    @Override
    public boolean needsPoint() {
        return true;
    }

    @Override
    public boolean requiresStandingPoint() {
        return true;
    }

    @Override
    public double pointRange(Cast c) {
        return RANGE;
    }

    @Override
    public double previewRadius(Cast c) {
        return RADIUS;
    }

    @Override
    public boolean cooldownReady(Cast c) {
        return ChixiaoValor.hasUaRecast(c.player) || super.cooldownReady(c);
    }

    @Override
    public boolean canRelease(Cast c) {
        return c.data.getBuff("g1_root") == 0
                && c.point != null
                && AbilityTargeting.clearArc(c.player, c.point, LEAP_TICKS, HEIGHT);
    }

    @Override
    public void release(Cast c) {
        boolean freeRecast = ChixiaoValor.hasUaRecast(c.player);
        ChixiaoValor.beginUaCast(c.player, freeRecast);
        Vec3 at = c.point;
        c.actionLeap(at, LEAP_TICKS, HEIGHT, () -> {
            WarSpiritHandCues.landed(c);
            Vec3 impactPos = c.player.position();
            int vented = ChixiaoValor.ventAll(c.player);
            float impactDamage = DAMAGE.value(c) * (1.0f + (DAMAGE_BONUS_PER_10_VALOR / 10.0f) * vented);
            double executeThreshold = EXECUTE_BASE_RATIO + EXECUTE_PER_10_VALOR * (vented / 10.0);

            AbilityVisuals.burst(c, impactPos, RADIUS);
            AbilityVisuals.seal(c, impactPos, RADIUS, false);

            for (var target : c.enemies(impactPos, RADIUS)) {
                float shattered = ChixiaoValor.shatterShield(c.player, target, SHIELD_SHATTER_RATIO);
                if (shattered > 0.001f) {
                    boolean fullBreak = ModShieldSystem.value(target) <= 0.001f;
                    Vec3 hitPos = target.position().add(0, 0.9, 0);
                    AbilityVisuals.emit(c, AbilityVfxGeometry.BURST,
                            hitPos, hitPos.add(c.forward(1)),
                            fullBreak ? 1.05 : 0.72,
                            fullBreak ? MountainCleaveSkill.SHATTER_BREAK_ANGLE : MountainCleaveSkill.SHATTER_CRACK_ANGLE,
                            fullBreak ? 9 : 7, false);
                }
                boolean heroTarget = c.hero(target);
                if (heroTarget) {
                    ChixiaoValor.markUaTarget(c.player, target);
                }
                boolean execute = heroTarget && healthRatio(target) < executeThreshold;
                if (execute) {
                    Vec3 execPos = target.position().add(0, 0.85, 0);
                    AbilityVisuals.emit(c, AbilityVfxGeometry.BURST,
                            execPos, execPos.add(c.forward(1)),
                            1.2, EXECUTE_HIT_ANGLE, 10, false);
                }
                c.damage(target, impactDamage, execute ? DamageCalc.Kind.TRUE : DAMAGE.kind());
                if (target.isAlive()) {
                    c.slow(target, SLOW, SLOW_TICKS);
                }
            }
        });
    }

    private static double healthRatio(LivingEntity target) {
        if (JiarenManager.isJiaren(target.getUUID())) {
            return JiarenManager.hp(target.getUUID()) / Math.max(1.0, JiarenManager.MAX_HP);
        }
        return target.getHealth() / Math.max(1.0, target.getMaxHealth());
    }

    @Override
    public void present(Cast c) {
        AbilityVisuals.warning(c, c.point, RADIUS, LEAP_TICKS);
    }

    @Override
    public void selectionPose(Cast c, boolean selecting) {
        WarSpiritHandCues.aim(c, selecting);
    }

    @Override
    public void leapPose(Cast c, DashPose phase, double progress) {
        WarSpiritHandCues.leap(c, phase, progress);
    }
}
