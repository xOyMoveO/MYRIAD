package com.myriad.character.skills.chixiao;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.ability.WarSpiritHandCues;
import com.myriad.combat.DamageCalc;
import com.myriad.player.ModShieldSystem;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * 主要 B E-B「裂阵刀罡」：
 * - 15 格高速贯穿刀罡（风墙可挡），基础 85 + 26(r-1) + 0.55×额外物攻 物理 + 2s 30% 减速；
 * - 释放时泄空全部豪烈势，每 10 势增伤 +8%（满 100 势 +80%）；
 * - 泄出 ≥50 势时先碎 35% 护盾并对命中敌方英雄施加 4s 破甲（受到赤霄全伤害 +15%）；
 * - 泄出 100 势时在命中的最远敌方英雄处爆开 4 格裂地冲击（追加 40% 范围物理伤害 + 0.6s/12t 禁锢）。
 */
public final class RendingWaveSkill extends AbilitySkill {
    public static final double RANGE = 15.0;
    public static final double SPEED = 1.2;
    public static final double RADIUS = 1.1;
    public static final int SLOW_TICKS = 40;
    public static final float SLOW = 0.30f;
    public static final float DAMAGE_BONUS_PER_10_VALOR = 0.08f;
    public static final int SUNDER_TICKS = 80;
    public static final double SHIELD_SHATTER_RATIO = 0.35;
    public static final double FISSURE_RADIUS = 4.0;
    public static final float FISSURE_DAMAGE_RATIO = 0.40f;
    public static final int FISSURE_ROOT_TICKS = 12;
    public static final int WAVE_LOW_ANGLE = 220;
    public static final int WAVE_HALF_ANGLE = 221;
    public static final int WAVE_FULL_ANGLE = 222;
    public static final int SUNDER_MARK_ANGLE = 223;

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.bonusPhysical(85, 26, 0.55f);

    public RendingWaveSkill(Definition definition) {
        super(definition);
    }

    @Override
    public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    @Override
    public void release(Cast c) {
        int vented = ChixiaoValor.ventAll(c.player);
        float waveDamage = DAMAGE.value(c) * (1.0f + (DAMAGE_BONUS_PER_10_VALOR / 10.0f) * vented);
        boolean empowered = vented >= ChixiaoValor.EMPOWERED_THRESHOLD;
        boolean fullValor = vented >= ChixiaoValor.MAX_VALOR;
        int waveAngle = fullValor ? WAVE_FULL_ANGLE : (empowered ? WAVE_HALF_ANGLE : WAVE_LOW_ANGLE);
        AbilityVisuals.emit(c, AbilityVfxGeometry.ARC,
                c.player.position().add(0, 0.65, 0),
                c.player.position().add(c.forward(1)).add(0, 0.65, 0),
                3.0, waveAngle, 8, false);
        Vec3 launchPos = c.player.position();
        LivingEntity[] farthestHero = {null};
        Vec3[] farthestPos = {null};
        double[] farthestDistSqr = {-1.0};

        c.actionProjectile(RANGE, SPEED, RADIUS, true, false, (target, back) -> {
            if (empowered) {
                float shattered = ChixiaoValor.shatterShield(c.player, target, SHIELD_SHATTER_RATIO);
                if (shattered > 0.001f) {
                    boolean fullBreak = ModShieldSystem.value(target) <= 0.001f;
                    Vec3 hitPos = target.position().add(0, 0.9, 0);
                    AbilityVisuals.emit(c, AbilityVfxGeometry.BURST,
                            hitPos, hitPos.add(c.forward(1)),
                            fullBreak ? 0.95 : 0.68,
                            fullBreak ? MountainCleaveSkill.SHATTER_BREAK_ANGLE : MountainCleaveSkill.SHATTER_CRACK_ANGLE,
                            fullBreak ? 9 : 7, false);
                }
            }
            c.damage(target, waveDamage, DAMAGE.kind());
            if (target.isAlive()) {
                c.slow(target, SLOW, SLOW_TICKS);
            }
            if (empowered && c.hero(target)) {
                ChixiaoValor.applySunder(c.player, target, SUNDER_TICKS);
                Vec3 markPos = target.position().add(0, 0.8, 0);
                AbilityVisuals.emit(c, AbilityVfxGeometry.SEAL,
                        markPos, markPos.add(c.forward(1)),
                        0.65, SUNDER_MARK_ANGLE, 14, false);
            }
            if (fullValor && c.hero(target)) {
                double d2 = target.position().distanceToSqr(launchPos);
                if (d2 >= farthestDistSqr[0]) {
                    farthestDistSqr[0] = d2;
                    farthestHero[0] = target;
                    farthestPos[0] = target.position();
                }
            }
        }, () -> {
            if (!fullValor || farthestPos[0] == null) return;
            Vec3 epicenter = (farthestHero[0] != null && farthestHero[0].isAlive())
                    ? farthestHero[0].position() : farthestPos[0];
            float fissureDamage = waveDamage * FISSURE_DAMAGE_RATIO;
            for (var enemy : c.enemies(epicenter, FISSURE_RADIUS)) {
                c.damage(enemy, fissureDamage, DamageCalc.Kind.PHYSICAL, false);
                if (enemy.isAlive()) {
                    c.root(enemy, FISSURE_ROOT_TICKS, false);
                }
            }
            AbilityVisuals.burst(c, epicenter, FISSURE_RADIUS);
            AbilityVisuals.seal(c, epicenter, FISSURE_RADIUS, false);
        });
    }

    @Override
    public void present(Cast c) {
        WarSpiritHandCues.cast(c);
    }
}
