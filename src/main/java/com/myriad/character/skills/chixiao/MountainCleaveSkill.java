package com.myriad.character.skills.chixiao;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityFormulaText;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.ability.WarSpiritHandCues;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.player.ModShieldSystem;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * 常规一 Q「断岳斩」：
 * - 6 格 100° 扇形重斩造成 88 + 26(r-1) + 0.55×额外物攻 物理伤害（不消耗豪烈势）；
 * - 命中敌方英雄获得 +15 豪烈势（每多命中 1 名额外 +5）；
 * - 豪烈势 ≥50 时结算伤害前先击碎 50% 护盾（满 100 势击碎 100%），成功破盾目标额外受 +20% 物理伤害。
 */
public final class MountainCleaveSkill extends AbilitySkill {
    public static final int WINDUP_TICKS = 4;
    public static final double RANGE = 6.0;
    public static final double DEGREES = 100.0;
    public static final int FIRST_HERO_VALOR = 15;
    public static final int EXTRA_HERO_VALOR = 5;
    public static final double EMPOWERED_SHATTER_RATIO = 0.50;
    public static final double FULL_SHATTER_RATIO = 1.00;
    public static final float SHIELD_BREAK_BONUS = 0.20f;
    public static final int SHATTER_CRACK_ANGLE = 211;
    public static final int SHATTER_BREAK_ANGLE = 212;

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.bonusPhysical(88, 26, 0.55f);

    public MountainCleaveSkill(Definition definition) {
        super(definition);
    }

    @Override
    public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    @Override
    public String evaluatedDescription(int rank, double skillPower, double bonusPhysicalAttack) {
        var currentDamage = AbilityFormulaText.number(
                DAMAGE.value(Math.clamp(rank, 1, maxRank()), 0, skillPower, bonusPhysicalAttack, 0));
        var perStrength = AbilityFormulaText.number(DAMAGE.perPoint(rank));
        return description() + Component.translatableWithFallback("skill.myriad.g2_chixiao_n1.current_damage",
                "当前造成 %s 物理伤害。技能每升一级增加 %s 伤害，每点力量增加 %s 伤害，临时物攻也计入。",
                currentDamage, AbilityFormulaText.number(DAMAGE.rankGrowth()), perStrength).getString();
    }

    @Override
    public void release(Cast cast) {
        Vec3 facing = cast.forward(1);
        cast.memory().point = facing;
        cast.memory().until = cast.now();
        WarSpiritHandCues.brace(cast);
        cast.windup(WINDUP_TICKS, 1f, () -> strike(cast, facing));
    }

    @Override
    public void windupPose(Cast cast, boolean active) {
        WeaponPosePayload.windup(cast, Move.CLEAVE_READY, WINDUP_TICKS, active);
        if (!active) {
            AbilityVisuals.cancelSkill(cast);
            return;
        }
        // Refresh during local slow time. The warning translates with the caster but never turns.
        if (cast.now() < cast.memory().until) return;
        cast.memory().until = cast.now() + WINDUP_TICKS;
        AbilityVisuals.following(cast, AbilityVfxGeometry.CHARGE, cast.player, cast.memory().point,
                RANGE, DEGREES, WINDUP_TICKS + 2);
    }

    private void strike(Cast cast, Vec3 facing) {
        cast.offensiveAction();
        AbilityVisuals.cancelSkill(cast);
        WeaponPosePayload.aimed(cast.player, Move.CLEAVE, 7, facing);
        WarSpiritHandCues.cast(cast);
        int valor = ChixiaoValor.valor(cast.player);
        double shatterRatio = valor >= ChixiaoValor.MAX_VALOR ? FULL_SHATTER_RATIO
                : valor >= ChixiaoValor.EMPOWERED_THRESHOLD ? EMPOWERED_SHATTER_RATIO : 0.0;
        float baseDamage = DAMAGE.value(cast);
        double cos = Math.cos(Math.toRadians(DEGREES * 0.5));
        int heroHits = 0;

        for (var target : cast.enemies(cast.player.position(), RANGE)) {
            Vec3 to = target.position().subtract(cast.player.position()).multiply(1, 0, 1);
            if (to.lengthSqr() >= 0.01 && to.normalize().dot(facing) < cos) continue;

            float shattered = ChixiaoValor.shatterShield(cast, target, shatterRatio);
            float amount = shattered > 0.0f ? baseDamage * (1.0f + SHIELD_BREAK_BONUS) : baseDamage;
            float hpBefore = target.getHealth();
            float shieldBefore = ModShieldSystem.value(target);
            boolean confirmed = com.myriad.combat.IncomingDamage.melee(cast.player, target,
                    () -> cast.damage(target, amount, DAMAGE.kind()));
            boolean landed = confirmed || shattered > 0.0f || !target.isAlive()
                    || target.getHealth() != hpBefore || ModShieldSystem.value(target) != shieldBefore;
            if (landed && cast.hero(target)) {
                heroHits++;
            }
        }
        Vec3 at = cast.player.position().add(0, .65, 0);
        AbilityVisuals.emit(cast, AbilityVfxGeometry.ARC, at, at.add(facing), RANGE, DEGREES, 8, false);

        if (heroHits > 0) {
            int gain = FIRST_HERO_VALOR + EXTRA_HERO_VALOR * (heroHits - 1);
            ChixiaoValor.addValor(cast.player, gain, true);
        }
    }
}
