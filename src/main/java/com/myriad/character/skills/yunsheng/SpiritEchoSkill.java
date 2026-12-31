package com.myriad.character.skills.yunsheng;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;

/** P-A 同心回响：朝 18 格内契约队友移动 +10% 移速；双铃共振或 6s 内 2 次有效受援触发双方同心护盾与 12% 加速。 */
public final class SpiritEchoSkill extends AbilitySkill {
    public static final int REQUIRED_SUPPORTS = 2;
    public static final int MIN_INTERVAL = 4;
    public static final int SUPPORT_WINDOW = 120;
    public static final int INTERNAL_COOLDOWN = 120;
    public static final int SHIELD_TICKS = 70;
    public static final float HASTE = 0.12f;
    public static final int HASTE_TICKS = 40;
    public static final float CHASE_HASTE = 0.10f;
    public static final float SELF_SHIELD_RATIO = .65f;

    private static final Identifier CHASE_MODIFIER_ID = Identifier.fromNamespaceAndPath("myriad", "yunsheng_covenant_chase");

    private static final SupportAmount SHIELD =
            new SupportAmount(SupportEffect.SHIELD, SupportScaling.TOTAL_SPELL, 35f, 12f, 0.17f);

    public SpiritEchoSkill(Definition definition) {
        super(definition);
    }

    @Override
    public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "chaseHastePercent", Math.round(100 * CHASE_HASTE),
                "linkRange", CovenantLink.LINK_RANGE,
                "supportCount", REQUIRED_SUPPORTS,
                "minimumInterval", MIN_INTERVAL / 20.0,
                "windowSeconds", SUPPORT_WINDOW / 20.0,
                "procSeconds", INTERNAL_COOLDOWN / 20.0,
                "shieldSeconds", SHIELD_TICKS / 20.0,
                "hastePercent", Math.round(100 * HASTE),
                "hasteSeconds", HASTE_TICKS / 20.0,
                "selfShieldPercent", Math.round(100 * SELF_SHIELD_RATIO));
    }

    @Override
    public List<SupportAmount> supportAmounts() {
        return List.of(SHIELD);
    }

    @Override
    public void tickPassive(Cast c) {
        var m = c.memory("chase");
        Vec3 currentPos = c.player.position();
        Vec3 step = m.lastPosition != null ? currentPos.subtract(m.lastPosition).multiply(1, 0, 1) : Vec3.ZERO;
        m.lastPosition = currentPos;

        ServerPlayer ally = CovenantLink.activeAlly(c.player);
        boolean chasing = false;
        if (ally != null) {
            Vec3 toAlly = ally.position().subtract(currentPos).multiply(1, 0, 1);
            if (toAlly.lengthSqr() > 2.25) {
                Vec3 dir = toAlly.normalize();
                Vec3 vel = c.player.getDeltaMovement().multiply(1, 0, 1);
                if (vel.lengthSqr() > 0.0004 && vel.normalize().dot(dir) > 0.25) {
                    chasing = true;
                } else if (step.lengthSqr() > 0.0004 && step.normalize().dot(dir) > 0.25) {
                    chasing = true;
                }
            }
        }
        var speed = c.player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed == null) return;
        if (chasing) {
            if (!speed.hasModifier(CHASE_MODIFIER_ID)) {
                speed.addTransientModifier(new AttributeModifier(CHASE_MODIFIER_ID, CHASE_HASTE,
                        AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
            }
        } else if (speed.hasModifier(CHASE_MODIFIER_ID)) {
            speed.removeModifier(CHASE_MODIFIER_ID);
        }
    }

    public static void clearChaseModifier(ServerPlayer player) {
        var speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) speed.removeModifier(CHASE_MODIFIER_ID);
    }

    @Override
    public void onSupport(Cast c, LivingEntity target) {
        var m = c.memory(target.getUUID().toString());
        if (m.cooldown > c.now() || c.now() - m.last < MIN_INTERVAL) return;
        if (m.until <= c.now()) m.count = 0;
        m.last = c.now();
        m.until = c.now() + SUPPORT_WINDOW;
        if (++m.count < REQUIRED_SUPPORTS) return;
        m.count = 0;
        m.cooldown = c.now() + INTERNAL_COOLDOWN;
        grantPairedShield(c, target);
    }

    /** 双铃共振触发同心双盾（受云笙自身 6s 独立冷却约束）。 */
    public void onDualResonance(Cast c, LivingEntity enemy) {
        var m = c.memory("resonance");
        if (m.cooldown > c.now()) return;
        m.cooldown = c.now() + INTERNAL_COOLDOWN;
        ServerPlayer ally = CovenantLink.activeAlly(c.player);
        grantPairedShield(c, ally != null ? ally : c.player);
    }

    private void grantPairedShield(Cast c, LivingEntity primary) {
        float amount = SHIELD.value(c);
        c.shield(primary, amount * (primary == c.player ? SELF_SHIELD_RATIO : 1f), SHIELD_TICKS);
        c.slow(primary, -HASTE, HASTE_TICKS);
        AbilityVisuals.following(c, AbilityVfxGeometry.SEAL, primary, .74, 2, 9);

        ServerPlayer ally = CovenantLink.activeAlly(c.player);
        LivingEntity partner = (ally != null && ally != primary) ? ally : (primary != c.player ? c.player : null);
        if (partner != null) {
            c.shield(partner, amount * (partner == c.player ? SELF_SHIELD_RATIO : 1f), SHIELD_TICKS);
            c.slow(partner, -HASTE, HASTE_TICKS);
            AbilityVisuals.following(c, AbilityVfxGeometry.SEAL, partner, .74, 2, 9);
        }
    }

    @Override
    public void release(Cast c) {}
}
