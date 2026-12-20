package com.myriad.character.skills.chixiao;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.ability.WarSpiritHandCues;
import com.myriad.combat.SkillTargets;
import com.myriad.player.ModShieldSystem;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * 终极 B R-B「横刀镇岳」：
 * - 5 格震岳咆哮造成 90 + 40(r-1) + 0.50×额外物攻 物理伤害 + 1.0s 40% 减速，将豪烈势补足至 ≥60（不泄势）；
 * - 进入 6s（120 刻）战神态：
 *   (1) 获得 220 + 85(r-1) + 0.90×额外物攻 护盾（开启时已带 ≥50 势则护盾 +25%）；
 *   (2) 免疫减速并获得 40% 韧性；
 *   (3) 前 4 次有效普攻化作 5.5 格范围大横劈，额外造成 50 + 22(r-1) + 0.35×额外物攻 物理伤害、
 *       每次命中 +15 豪烈势且先击碎目标 40% 护盾。
 */
public final class WarBladeSkill extends AbilitySkill {
    public static final double ROAR_RADIUS = 5.0;
    public static final float ROAR_SLOW = 0.40f;
    public static final int ROAR_SLOW_TICKS = 20;
    public static final int VALOR_FLOOR = 60;
    public static final int WINDOW_TICKS = 120;
    public static final float SHIELD_EMPOWERED_BONUS = 0.25f;
    public static final double TENACITY_BONUS = 40.0;
    public static final int BONUS_HITS = 4;
    public static final double CLEAVE_RANGE = 5.5;
    public static final double CLEAVE_DEGREES = 130.0;
    public static final int CLEAVE_VALOR = 15;
    public static final double CLEAVE_SHATTER_RATIO = 0.40;
    public static final int HIT_INTERVAL_TICKS = 4;

    private static final SupportAmount SHIELD = new SupportAmount(
            SupportEffect.SHIELD, SupportScaling.BONUS_PHYSICAL, 220, 85, 0.90f);
    private static final AbilityDamageFormula ROAR_DAMAGE =
            AbilityDamageFormula.bonusPhysical(90, 40, 0.50f)
                    .segment("skill.myriad.damage.segment.primary", 1);
    private static final AbilityDamageFormula CLEAVE_DAMAGE =
            AbilityDamageFormula.bonusPhysical(50, 22, 0.35f)
                    .segment("skill.myriad.damage.segment.bonus_basic", BONUS_HITS);

    public WarBladeSkill(Definition definition) {
        super(definition);
    }

    @Override
    public List<SupportAmount> supportAmounts() {
        return List.of(SHIELD);
    }

    @Override
    public List<AbilityDamageFormula> damageFormulas() {
        return List.of(ROAR_DAMAGE, CLEAVE_DAMAGE);
    }

    @Override
    public void release(Cast c) {
        boolean empoweredShield = ChixiaoValor.valor(c.player) >= ChixiaoValor.EMPOWERED_THRESHOLD;
        ChixiaoValor.ensureAtLeast(c.player, VALOR_FLOOR);

        float shieldAmount = SHIELD.value(c) * (empoweredShield ? (1.0f + SHIELD_EMPOWERED_BONUS) : 1.0f);
        c.shield(c.player, shieldAmount, WINDOW_TICKS);
        ChixiaoValor.enterWarGodForm(c.player, WINDOW_TICKS, BONUS_HITS);

        Vec3 center = c.player.position();
        c.area(center, ROAR_RADIUS, ROAR_DAMAGE.value(c), ROAR_DAMAGE.kind());
        for (var enemy : c.enemies(center, ROAR_RADIUS)) {
            if (enemy.isAlive()) {
                c.slow(enemy, ROAR_SLOW, ROAR_SLOW_TICKS);
            }
        }

        var m = c.memory();
        long until = c.now() + WINDOW_TICKS;
        m.until = until;
        AbilityVisuals.following(c, AbilityVfxGeometry.SEAL, c.player, 0.62, BONUS_HITS, 7);
        c.whileActive(WINDOW_TICKS, age -> {
            int left = ChixiaoValor.remainingUbCleaves(c.player);
            if (m.until != until || !ChixiaoValor.isWarGodActive(c.player) || left <= 0) return false;
            if (age > 0 && age % 7 == 0) {
                AbilityVisuals.following(c, AbilityVfxGeometry.SEAL, c.player, 0.62, left, 7);
            }
            return true;
        });
    }

    @Override
    public void onHit(AbilityRuntime.Hit h) {
        if (!h.basic()) return;
        if (!ChixiaoValor.isWarGodActive(h.player()) || ChixiaoValor.remainingUbCleaves(h.player()) <= 0) return;
        Cast c = AbilityRuntime.context(h.player(), this);
        var m = c.memory();
        if (c.now() - m.last < HIT_INTERVAL_TICKS) return;
        m.last = c.now();
        if (!ChixiaoValor.consumeUbCleave(h.player())) return;

        Vec3 origin = c.player.position();
        Vec3 facing = c.forward(1);
        double cos = Math.cos(Math.toRadians(CLEAVE_DEGREES * 0.5));
        List<LivingEntity> targets = new ArrayList<>();
        if (h.target().isAlive() && SkillTargets.enemy(c.player, h.target())) {
            targets.add(h.target());
        }
        for (var enemy : c.enemies(origin, CLEAVE_RANGE)) {
            if (enemy == h.target()) continue;
            Vec3 to = enemy.position().subtract(origin).multiply(1, 0, 1);
            if (to.lengthSqr() < 0.01 || to.normalize().dot(facing) >= cos) {
                targets.add(enemy);
            }
        }
        float damage = CLEAVE_DAMAGE.value(c);
        boolean hitHero = false;
        for (var target : targets) {
            float shattered = ChixiaoValor.shatterShield(c.player, target, CLEAVE_SHATTER_RATIO);
            if (shattered > 0.001f) {
                boolean fullBreak = ModShieldSystem.value(target) <= 0.001f;
                Vec3 hitPos = target.position().add(0, 0.9, 0);
                AbilityVisuals.emit(c, AbilityVfxGeometry.BURST,
                        hitPos, hitPos.add(c.forward(1)),
                        fullBreak ? 0.95 : 0.68,
                        fullBreak ? MountainCleaveSkill.SHATTER_BREAK_ANGLE : MountainCleaveSkill.SHATTER_CRACK_ANGLE,
                        fullBreak ? 9 : 7, false);
            }
            c.damage(target, damage, CLEAVE_DAMAGE.kind(), false);
            if (c.hero(target)) hitHero = true;
        }
        ChixiaoValor.addValor(h.player(), CLEAVE_VALOR, hitHero);
        int leftAfter = ChixiaoValor.remainingUbCleaves(h.player());
        if (leftAfter > 0) {
            AbilityVisuals.following(c, AbilityVfxGeometry.SEAL, c.player, 0.62, leftAfter, 7);
        }
        AbilityVisuals.arc(c, origin, CLEAVE_RANGE, CLEAVE_DEGREES);
    }

    @Override
    public void present(Cast c) {
        WarSpiritHandCues.cast(c);
        AbilityVisuals.field(c, c.player.position(), ROAR_RADIUS, 16);
    }
}
