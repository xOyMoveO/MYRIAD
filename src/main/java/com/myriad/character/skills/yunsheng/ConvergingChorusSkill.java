package com.myriad.character.skills.yunsheng;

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
    public static final float OVERLAP_BONUS = 0.40f;
    public static final float ARTIFICIAL_OVERLAP_BONUS = 0.15f;
    public static final float SELF_HEAL_RATIO = .75f;

    private static final SupportAmount HEAL =
            new SupportAmount(SupportEffect.HEAL, SupportScaling.TOTAL_SPELL, 32f, 12f, 0.16f);

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.spellPower(MAGIC, 42, 18, 0.22f)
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
                "artificialOverlapBonusPercent", Math.round(100 * ARTIFICIAL_OVERLAP_BONUS),
                "artificialSilenceSeconds", CovenantLink.ARTIFICIAL_SILENCE_TICKS / 20.0,
                "selfHealPercent", Math.round(100 * SELF_HEAL_RATIO),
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
            c.offensiveAction();
            WarSpiritHandCues.cast(c);
            com.myriad.network.payload.WeaponPosePayload.play(c.player, com.myriad.network.payload.WeaponPosePayload.Move.FINAL, 12);
            AbilityVisuals.field(c, mainCenter, RADIUS, FIELD_TICKS);
            Set<UUID> overlapSilenced = new HashSet<>();
            MirrorField mirror = resolveMirrorCenter(c);
            checkOverlapSilence(c, mainCenter, mirror, overlapSilenced);
            subfield(c, mirror);

            c.whileActive(FIELD_TICKS, age -> {
                MirrorField mirrorField = resolveMirrorCenter(c);
                if (age % OVERLAP_POLL_TICKS == 0) {
                    checkOverlapSilence(c, mainCenter, mirrorField, overlapSilenced);
                }
                if (age > 0 && age % OVERLAP_POLL_TICKS == 0 && age < FIELD_TICKS) {
                    subfield(c, mirrorField);
                }
                if (age > 0 && age % PULSE_TICKS == 0) {
                    pulseDualFields(c, mainCenter, mirrorField, overlapSilenced);
                }
                return age < FIELD_TICKS;
            });
        });
    }

    private static void subfield(Cast c, MirrorField mirror) {
        Vec3 center = mirror.center();
        ServerPlayer ally = mirror.ally();
        if (ally != null) {
            AbilityVisuals.following(c, AbilityVfxGeometry.SEAL, ally, RADIUS, SpiritCues.SUBFIELD, OVERLAP_POLL_TICKS);
        } else {
            AbilityVisuals.emit(c, AbilityVfxGeometry.SEAL, center, center.add(c.forward(1)),
                    RADIUS, SpiritCues.SUBFIELD, OVERLAP_POLL_TICKS, false);
        }
    }

    private record MirrorField(Vec3 center, ServerPlayer ally) {
        boolean artificial() { return ally == null; }
    }

    private static MirrorField resolveMirrorCenter(Cast c) {
        ServerPlayer ally = CovenantLink.activeAlly(c.player);
        if (ally != null) return new MirrorField(ally.position(), ally);
        Vec3 beacon = CovenantLink.activeBeacon(c.player);
        return new MirrorField(beacon != null ? beacon : c.player.position(), null);
    }

    private static void checkOverlapSilence(Cast c, Vec3 mainCenter, MirrorField mirror, Set<UUID> silenced) {
        Vec3 mirrorCenter = mirror.center();
        double r2 = RADIUS * RADIUS;
        for (LivingEntity enemy : c.enemies(mainCenter, RADIUS)) {
            if (c.hero(enemy) && enemy.position().distanceToSqr(mirrorCenter) <= r2 && silenced.add(enemy.getUUID())) {
                CovenantLink.triggerDualResonance(c, enemy, mirror.artificial());
            }
        }
    }

    private void pulseDualFields(Cast c, Vec3 mainCenter, MirrorField mirror, Set<UUID> silenced) {
        Vec3 mirrorCenter = mirror.center();
        double r2 = RADIUS * RADIUS;
        float baseHeal = HEAL.value(c);
        float baseDamage = DAMAGE.value(c);

        Set<ServerPlayer> allies = new HashSet<>(c.allies(mainCenter, RADIUS));
        allies.addAll(c.allies(mirrorCenter, RADIUS));
        for (ServerPlayer ally : allies) {
            boolean overlap = ally.position().distanceToSqr(mainCenter) <= r2
                    && ally.position().distanceToSqr(mirrorCenter) <= r2;
            float before = ally.getHealth();
            float bonus = mirror.artificial() && ally == c.player ? ARTIFICIAL_OVERLAP_BONUS : OVERLAP_BONUS;
            float heal = overlap ? baseHeal * (1.0f + bonus) : baseHeal;
            c.heal(ally, heal * (ally == c.player ? SELF_HEAL_RATIO : 1f));
            if (overlap && ally.getHealth() > before) {
                AbilityVisuals.following(c, AbilityVfxGeometry.SEAL, ally, .78, SpiritCues.OVERLAP, 9);
            }
        }

        Set<LivingEntity> enemies = new HashSet<>(c.enemies(mainCenter, RADIUS));
        enemies.addAll(c.enemies(mirrorCenter, RADIUS));
        for (LivingEntity enemy : enemies) {
            boolean overlap = enemy.position().distanceToSqr(mainCenter) <= r2
                    && enemy.position().distanceToSqr(mirrorCenter) <= r2;
            float bonus = mirror.artificial() ? ARTIFICIAL_OVERLAP_BONUS : OVERLAP_BONUS;
            c.damage(enemy, overlap ? baseDamage * (1.0f + bonus) : baseDamage, DAMAGE.kind(), false);
            if (overlap && c.hero(enemy) && silenced.add(enemy.getUUID())) {
                CovenantLink.triggerDualResonance(c, enemy, mirror.artificial());
            }
        }

        // Pulse only at settlement. The next subfield tick owns its new center.
        AbilityVisuals.burst(c, mainCenter, RADIUS);
    }

    @Override
    public void present(Cast c) {
        AbilityVisuals.warning(c, c.point, RADIUS, WINDUP_TICKS);
    }

    @Override
    public void selectionPose(Cast c, boolean selecting) {
        WarSpiritHandCues.aim(c, selecting);
        com.myriad.network.payload.WeaponPosePayload.play(c.player,
                selecting ? com.myriad.network.payload.WeaponPosePayload.Move.MOON_READY
                        : com.myriad.network.payload.WeaponPosePayload.Move.RELAX,
                selecting ? 12 : 3);
    }

    @Override
    public void windupPose(Cast c, boolean winding) {
        WarSpiritHandCues.chorus(c, winding);
        if (!winding) {
            com.myriad.network.payload.WeaponPosePayload.play(c.player,
                    com.myriad.network.payload.WeaponPosePayload.Move.RELAX, 3);
        } else if (c.windupProgress() == 0 || c.now() % 2 == 0) {
            com.myriad.network.payload.WeaponPosePayload.windup(c,
                    com.myriad.network.payload.WeaponPosePayload.Move.IAI_READY, WINDUP_TICKS, true);
        }
    }
}
