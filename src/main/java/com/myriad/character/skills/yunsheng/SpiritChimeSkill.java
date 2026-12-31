package com.myriad.character.skills.yunsheng;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** P-B 灵铃共鸣：直接命中敌方英雄（6s ICD）或触发双铃共振时双源奏铃群奶加速，双铃共振额外返还 Q/W 按来源返还 CD。 */
public final class SpiritChimeSkill extends AbilitySkill {
    public static final int INTERNAL_COOLDOWN = 120;
    public static final double ALLY_RANGE = 6.0;
    public static final float HASTE = 0.15f;
    public static final int HASTE_TICKS = 40;
    public static final int CD_REFUND_TICKS = 24;
    public static final int ARTIFICIAL_REFUND_TICKS = 15;
    public static final float SELF_HEAL_RATIO = .65f;

    private static final SupportAmount HEAL =
            new SupportAmount(SupportEffect.HEAL, SupportScaling.TOTAL_SPELL, 14f, 5.5f, 0.11f);

    public SpiritChimeSkill(Definition definition) {
        super(definition);
    }

    @Override
    public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "procSeconds", INTERNAL_COOLDOWN / 20.0,
                "allyRange", ALLY_RANGE,
                "hastePercent", Math.round(100 * HASTE),
                "hasteSeconds", HASTE_TICKS / 20.0,
                "refundSeconds", CD_REFUND_TICKS / 20.0,
                "artificialRefundSeconds", ARTIFICIAL_REFUND_TICKS / 20.0,
                "selfHealPercent", Math.round(100 * SELF_HEAL_RATIO));
    }

    @Override
    public List<SupportAmount> supportAmounts() {
        return List.of(HEAL);
    }

    @Override
    public void onHit(AbilityRuntime.Hit h) {
        Cast c = AbilityRuntime.context(h.player(), this);
        var m = c.memory();
        if (!c.hero(h.target()) || m.cooldown > c.now()) return;
        m.cooldown = c.now() + INTERNAL_COOLDOWN;
        m.last = c.now();
        emitChimeWaves(c);
    }

    /** 双铃共振触发双源奏铃（避免与同击直击同刻重复奏波），并立刻返还 Q 与 W 当前冷却各 24 刻（人工源 15 刻）。 */
    public void onDualResonance(Cast c, LivingEntity enemy, boolean artificialMirror) {
        var m = c.memory();
        if (c.now() - m.last >= 20) {
            m.last = c.now();
            emitChimeWaves(c);
        }
        int refund = artificialMirror ? ARTIFICIAL_REFUND_TICKS : CD_REFUND_TICKS;
        refundCooldown(c, "g2_yunsheng_n1", refund);
        refundCooldown(c, "g2_yunsheng_n2", refund);
        PlayerDataProvider.syncToClient(c.player);
    }

    private static void refundCooldown(Cast c, String skillId, int refund) {
        int current = c.data.getCooldown(skillId);
        if (current > 0) {
            c.data.setCooldown(skillId, Math.max(0, current - refund));
        }
    }

    private void emitChimeWaves(Cast c) {
        Set<UUID> healed = new HashSet<>();
        pulseAt(c, c.player.position(), healed);

        CovenantLink.SecondarySource secondary = CovenantLink.secondarySource(c.player);
        if (secondary != null) {
            pulseAt(c, secondary.position(), healed);
        }
    }

    private void pulseAt(Cast c, Vec3 center, Set<UUID> healed) {
        AbilityVisuals.seal(c, center, ALLY_RANGE, false);
        float amount = HEAL.value(c);
        for (ServerPlayer ally : c.allies(center, ALLY_RANGE)) {
            if (healed.add(ally.getUUID())) {
                c.heal(ally, amount * (ally == c.player ? SELF_HEAL_RATIO : 1f));
                c.slow(ally, -HASTE, HASTE_TICKS);
                AbilityVisuals.following(c, AbilityVfxGeometry.SEAL, ally, 0.66, 2, 8);
            }
        }
    }

    @Override
    public void release(Cast c) {}
}
