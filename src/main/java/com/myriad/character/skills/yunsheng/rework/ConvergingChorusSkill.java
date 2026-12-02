package com.myriad.character.skills.yunsheng.rework;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.myriad.combat.DamageCalc.Kind.MAGIC;

/** R-A 众生归宗：0.8s 摇铃引导，展开双中心 5.5 格回响域（子域跟随契约队友）；重叠区 +50% 效果且敌方英雄首次踏入触发双铃共振群体沉默。 */
public final class ConvergingChorusSkill extends AbilitySkill {
    public static final double RANGE = 14.0;
    public static final double RADIUS = 5.5;
    public static final int WINDUP_TICKS = 16;
    public static final int FIELD_TICKS = 80;
    public static final int PULSE_TICKS = 20;
    public static final int OVERLAP_POLL_TICKS = 4;
    public static final float OVERLAP_BONUS = 0.50f;

    private static final SupportAmount HEAL =
            new SupportAmount(SupportEffect.HEAL, SupportScaling.TOTAL_SPELL, 48, 20, 0.25f);

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.spellPower(MAGIC, 48, 22, 0.25f)
                    .segment("skill.myriad.damage.segment.pulse", FIELD_TICKS / PULSE_TICKS);

    public ConvergingChorusSkill(Definition definition) {
        super(definition);
    }

    @Override
    public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "pointRange", RANGE,
                "radius", RADIUS,
                "windupSeconds", WINDUP_TICKS / 20.0,
                "fieldSeconds", FIELD_TICKS / 20.0,
                "pulseCount", FIELD_TICKS / PULSE_TICKS,
                "overlapBonusPercent", Math.round(100 * OVERLAP_BONUS),
                "silenceSeconds", CovenantLink.SILENCE_TICKS / 20.0);
    }

    @Override
    public List<SupportAmount> supportAmounts() {
        return List.of(HEAL);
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
    public double pointRange(Cast c) {
        return RANGE;
    }

    @Override
    public double previewRadius(Cast c) {
        return RADIUS;
    }

    @Override
    public void release(Cast c) {
        Vec3 mainCenter = c.point;
        c.windup(WINDUP_TICKS, 0, () -> {
            WarSpiritHandCues.cast(c);
            AbilityVisuals.field(c, mainCenter, RADIUS, FIELD_TICKS);
            Set<UUID> overlapSilenced = new HashSet<>();
            checkOverlapSilence(c, mainCenter, resolveMirrorCenter(c), overlapSilenced);

            c.whileActive(FIELD_TICKS, age -> {
                Vec3 mirrorCenter = resolveMirrorCenter(c);
                if (age % OVERLAP_POLL_TICKS == 0) {
                    checkOverlapSilence(c, mainCenter, mirrorCenter, overlapSilenced);
                }
                if (age % 10 == 0 && age < FIELD_TICKS) {
                    AbilityVisuals.seal(c, mirrorCenter, RADIUS, false);
                }
                if (age > 0 && age % PULSE_TICKS == 0) {
                    pulseDualFields(c, mainCenter, mirrorCenter, overlapSilenced);
                }
                return age < FIELD_TICKS;
            });
        });
    }

    private static Vec3 resolveMirrorCenter(Cast c) {
        ServerPlayer ally = CovenantLink.activeAlly(c.player);
        if (ally != null) return ally.position();
        Vec3 beacon = CovenantLink.activeBeacon(c.player);
        if (beacon != null) return beacon;
        return c.player.position();
    }

    private static void checkOverlapSilence(Cast c, Vec3 mainCenter, Vec3 mirrorCenter, Set<UUID> silenced) {
        double r2 = RADIUS * RADIUS;
        for (LivingEntity enemy : c.enemies(mainCenter, RADIUS)) {
            if (c.hero(enemy) && enemy.position().distanceToSqr(mirrorCenter) <= r2 && silenced.add(enemy.getUUID())) {
                CovenantLink.triggerDualResonance(c, enemy);
            }
        }
    }

    private void pulseDualFields(Cast c, Vec3 mainCenter, Vec3 mirrorCenter, Set<UUID> silenced) {
        double r2 = RADIUS * RADIUS;
        float baseHeal = HEAL.value(c);
        float baseDamage = DAMAGE.value(c);

        Set<ServerPlayer> allies = new HashSet<>(c.allies(mainCenter, RADIUS));
        allies.addAll(c.allies(mirrorCenter, RADIUS));
        for (ServerPlayer ally : allies) {
            boolean overlap = ally.position().distanceToSqr(mainCenter) <= r2
                    && ally.position().distanceToSqr(mirrorCenter) <= r2;
            c.heal(ally, overlap ? baseHeal * (1.0f + OVERLAP_BONUS) : baseHeal);
        }

        Set<LivingEntity> enemies = new HashSet<>(c.enemies(mainCenter, RADIUS));
        enemies.addAll(c.enemies(mirrorCenter, RADIUS));
        for (LivingEntity enemy : enemies) {
            boolean overlap = enemy.position().distanceToSqr(mainCenter) <= r2
                    && enemy.position().distanceToSqr(mirrorCenter) <= r2;
            c.damage(enemy, overlap ? baseDamage * (1.0f + OVERLAP_BONUS) : baseDamage, DAMAGE.kind(), false);
            if (overlap && c.hero(enemy) && silenced.add(enemy.getUUID())) {
                CovenantLink.triggerDualResonance(c, enemy);
            }
        }

        AbilityVisuals.seal(c, mainCenter, RADIUS, false);
        AbilityVisuals.seal(c, mirrorCenter, RADIUS, false);
    }

    @Override
    public void present(Cast c) {
        AbilityVisuals.warning(c, c.point, RADIUS, WINDUP_TICKS);
    }

    @Override
    public void selectionPose(Cast c, boolean selecting) {
        WarSpiritHandCues.aim(c, selecting);
    }

    @Override
    public void windupPose(Cast c, boolean winding) {
        WarSpiritHandCues.chorus(c, winding);
    }
}
