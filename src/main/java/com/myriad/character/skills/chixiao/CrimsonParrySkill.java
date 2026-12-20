package com.myriad.character.skills.chixiao;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.ability.WarSpiritHandCues;
import com.myriad.combat.DamageCalc;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * 主要 A E-A「赤霄反锋」：
 * - 横刀架势 0.8s（16 刻）：非真实减伤 35%、承伤蓄势翻倍，地面预警 7 格扇形与 2.2 格中轴甜区；
 * - 架势结束必然泄空全部豪烈势：
 *   (1) 2.5s（50 刻）豪烈护盾：基础 70 + 22(r-1) + 0.35×额外物攻 + 每泄 1 势 +1.8% 最大生命；
 *   (2) 7 格 100° 扇形重刀反震波：基础 75 + 24(r-1) + 0.50×额外物攻 物理 + 每泄 1 势追加 1.2 + 0.2(r-1) + 0.008×额外物攻；
 *   (3) 宽 2.2 格中轴甜区内豪烈追加伤害全额转为真实伤害；若架势期间承伤或泄出 ≥50 势，中轴命中附加 0.75s（15 刻）眩晕。
 */
public final class CrimsonParrySkill extends AbilitySkill {
    public static final double RANGE = 7.0;
    public static final double DEGREES = 100.0;
    public static final double SWEETSPOT_WIDTH = 2.2;
    public static final double SWEETSPOT_HALF_WIDTH = SWEETSPOT_WIDTH * 0.5;
    public static final int SWEETSPOT_ANGLE = 213;
    public static final int SWEETSPOT_STUN_ANGLE = 214;
    public static final double DAMAGE_TAKEN_RATE = 0.65;
    public static final double BRACE_VALOR_MULTIPLIER = 2.0;
    public static final int BRACE_TICKS = 16;
    public static final int SHIELD_TICKS = 50;
    public static final float SHIELD_MAX_HP_PER_VALOR = 0.018f;
    public static final int STUN_TICKS = 15;
    public static final float VALOR_DAMAGE_BASE = 1.2f;
    public static final float VALOR_DAMAGE_GROWTH = 0.2f;
    public static final float VALOR_DAMAGE_SCALE = 0.008f;

    private static final SupportAmount SHIELD = new SupportAmount(
            SupportEffect.SHIELD, SupportScaling.BONUS_PHYSICAL, 70, 22, 0.35f);
    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.bonusPhysical(75, 24, 0.50f);

    public CrimsonParrySkill(Definition definition) {
        super(definition);
    }

    @Override
    public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    @Override
    public List<SupportAmount> supportAmounts() {
        return List.of(SHIELD);
    }

    @Override
    public void release(Cast c) {
        var m = c.memory();
        m.until = c.now() + BRACE_TICKS;
        m.count = 0;
        ChixiaoValor.startBrace(c.player, BRACE_TICKS);
        WarSpiritHandCues.brace(c);

        // 0.8s 地面预警：7 格 100° 扇形与正中 2.2 格真伤甜区。
        c.whileActive(BRACE_TICKS, age -> {
            if (age % 4 == 0) emitTelegraph(c);
            return true;
        }, () -> {
            m.until = 0;
            ChixiaoValor.endBrace(c.player);
        });

        c.later(BRACE_TICKS, false, () -> {
            m.until = 0;
            boolean tookHit = m.count > 0 || ChixiaoValor.tookBraceHit(c.player);
            ChixiaoValor.endBrace(c.player);
            int vented = ChixiaoValor.ventAll(c.player);
            WarSpiritHandCues.follow(c);

            float shieldAmount = SHIELD.value(c) + c.player.getMaxHealth() * SHIELD_MAX_HP_PER_VALOR * vented;
            c.shield(c.player, shieldAmount, SHIELD_TICKS);

            Vec3 origin = c.player.position();
            Vec3 facing = c.forward(1);
            Vec3 right = new Vec3(-facing.z, 0, facing.x);
            double cos = Math.cos(Math.toRadians(DEGREES * 0.5));
            float baseDamage = DAMAGE.value(c);
            float valorDamage = (VALOR_DAMAGE_BASE + VALOR_DAMAGE_GROWTH * (c.rank - 1)
                    + VALOR_DAMAGE_SCALE * c.bonusPhysicalAttack) * vented;
            boolean stunCenter = tookHit || vented >= ChixiaoValor.EMPOWERED_THRESHOLD;

            for (var target : c.enemies(origin, RANGE)) {
                Vec3 to = target.position().subtract(origin).multiply(1, 0, 1);
                boolean inCone = to.lengthSqr() < 0.01 || to.normalize().dot(facing) >= cos;
                double forward = to.dot(facing);
                double lateral = Math.abs(to.dot(right));
                boolean inSweetspot = forward >= -0.25 && forward <= RANGE && lateral <= SWEETSPOT_HALF_WIDTH;
                if (!inCone && !inSweetspot) continue;

                if (inSweetspot) {
                    c.damage(target, baseDamage, DAMAGE.kind());
                    if (valorDamage > 0.0f && target.isAlive()) {
                        c.damage(target, valorDamage, DamageCalc.Kind.TRUE, false);
                    }
                    if (stunCenter && target.isAlive()) {
                        c.root(target, STUN_TICKS, true);
                    }
                } else {
                    c.damage(target, baseDamage + valorDamage, DAMAGE.kind());
                }
            }

            AbilityVisuals.arc(c, origin, RANGE, DEGREES);
            AbilityVisuals.emit(c, AbilityVfxGeometry.BEAM, origin.add(0, 0.35, 0),
                    origin.add(facing.scale(RANGE)).add(0, 0.35, 0),
                    SWEETSPOT_HALF_WIDTH, stunCenter ? SWEETSPOT_STUN_ANGLE : SWEETSPOT_ANGLE, 6, false);
        });
    }

    private void emitTelegraph(Cast c) {
        if (!(c.player.level() instanceof ServerLevel level)) return;
        Vec3 origin = c.player.position();
        Vec3 facing = c.forward(1);
        Vec3 right = new Vec3(-facing.z, 0, facing.x);
        var centerDust = new DustParticleOptions(0xFFF5DF, 1.15f);
        var coneDust = new DustParticleOptions(0xF84963, 0.95f);

        for (double dist = 1.0; dist <= RANGE; dist += 1.2) {
            Vec3 center = origin.add(facing.scale(dist)).add(0, 0.12, 0);
            level.sendParticles(centerDust, center.x, center.y, center.z, 1, 0, 0, 0, 0);
            for (int sign : new int[]{-1, 1}) {
                Vec3 edge = center.add(right.scale(sign * SWEETSPOT_HALF_WIDTH));
                level.sendParticles(centerDust, edge.x, edge.y, edge.z, 1, 0, 0, 0, 0);
            }
        }
        double halfRad = Math.toRadians(DEGREES * 0.5);
        for (int i = -4; i <= 4; i++) {
            double ang = halfRad * (i / 4.0);
            Vec3 ray = facing.scale(Math.cos(ang)).add(right.scale(Math.sin(ang)));
            Vec3 rim = origin.add(ray.scale(RANGE)).add(0, 0.12, 0);
            level.sendParticles(coneDust, rim.x, rim.y, rim.z, 1, 0, 0, 0, 0);
        }
    }

    @Override
    public double incomingMultiplier(Cast c) {
        if (c.memory().until > c.now()) {
            c.memory().count = 1;
            ChixiaoValor.markBraceHit(c.player);
            return DAMAGE_TAKEN_RATE;
        }
        return 1.0;
    }

    @Override
    public void present(Cast c) {
        AbilityVisuals.following(c, AbilityVfxGeometry.SHIELD, c.player, 0.8, BRACE_TICKS);
    }
}
