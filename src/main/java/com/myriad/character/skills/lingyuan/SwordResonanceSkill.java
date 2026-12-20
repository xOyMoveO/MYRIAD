package com.myriad.character.skills.lingyuan;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.FirstGroupSkills;
import com.myriad.combat.SkillTargets;
import com.myriad.player.PlayerDataProvider;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;

import static com.myriad.combat.DamageCalc.Kind.*;

/**
 * Passive B: 藏锋养势 — +3% move speed per active embedded sword (up to 6 = +18%).
 * Recalling/consuming >=3 swords at once via W / U-A / U-B grants 4s (80t) primed basic (6-block magic arc,
 * self shield for 3s, and refunds W remaining cooldown by 2s / 40t).
 */
public final class SwordResonanceSkill extends AbilitySkill {
    public static final double SPEED_PER_SWORD = 0.03, ARC_RANGE = 6.0, ARC_DEGREES = 110.0;
    public static final int MAX_SPEED_SWORDS = 6, READY_TICKS = 80, SHIELD_TICKS = 60, W_CD_REFUND_TICKS = 40;
    public static final String READY_BUFF = "g2_lingyuan_pb_ready", W_SKILL_ID = "g2_lingyuan_n2";

    private static final Identifier SPEED_MODIFIER_ID = Identifier.fromNamespaceAndPath("myriad", "lingyuan_pb_speed");

    private static final SupportAmount SHIELD =
            new SupportAmount(SupportEffect.SHIELD, SupportScaling.TOTAL_SPELL, 55, 22, .30f);

    @Override public List<SupportAmount> supportAmounts() {
        return List.of(SHIELD);
    }

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.spellPower(MAGIC, 42, 16, .40f).segment("skill.myriad.damage.segment.bonus_basic", 1);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of("speed_pct", SPEED_PER_SWORD * 100, "max_speed_pct", SPEED_PER_SWORD * MAX_SPEED_SWORDS * 100,
                "ready_time", READY_TICKS / 20.0, "shield_time", SHIELD_TICKS / 20.0,
                "w_refund", W_CD_REFUND_TICKS / 20.0);
    }

    public SwordResonanceSkill(Definition definition) {
        super(definition);
    }

    public static void refreshMoveSpeed(ServerPlayer player) {
        if (player == null) return;
        var attr = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (attr == null) return;
        var data = PlayerDataProvider.get(player);
        boolean active = "lingyuan".equals(data.getCharacterId()) && data.skillLevel("g2_lingyuan_pb") > 0;
        int swords = active ? Math.min(MAX_SPEED_SWORDS, EmbeddedSwords.count(player)) : 0;
        double bonus = swords * SPEED_PER_SWORD;
        var current = attr.getModifier(SPEED_MODIFIER_ID);
        if (bonus <= 0) {
            if (current != null) attr.removeModifier(SPEED_MODIFIER_ID);
            return;
        }
        if (current != null && Math.abs(current.amount() - bonus) < 1.0E-6) return;
        if (current != null) attr.removeModifier(SPEED_MODIFIER_ID);
        attr.addTransientModifier(new AttributeModifier(SPEED_MODIFIER_ID, bonus,
                AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
    }

    public static void clearMoveSpeed(ServerPlayer player) {
        if (player == null) return;
        var attr = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (attr != null && attr.getModifier(SPEED_MODIFIER_ID) != null) {
            attr.removeModifier(SPEED_MODIFIER_ID);
        }
    }

    /** Called by EmbeddedSwords whenever W / U-A / U-B recalls or consumes >= 3 swords at once. */
    public static void onMassRecall(ServerPlayer player, int count) {
        if (player == null || count < EmbeddedSwords.PB_TRIGGER_MIN_SWORDS || !AbilityRuntime.valid(player)) return;
        var data = PlayerDataProvider.get(player);
        if (!"lingyuan".equals(data.getCharacterId())) return;
        AbilitySkill passive = FirstGroupSkills.node("lingyuan", 1);
        if (passive == null || data.skillLevel(passive.getId()) <= 0) return;
        Cast c = AbilityRuntime.context(player, passive);
        c.memory().until = c.now() + READY_TICKS;
        c.buff(READY_BUFF, READY_TICKS);
        if (player.connection != null) PlayerDataProvider.syncToClient(player);
    }

    @Override public void onHit(AbilityRuntime.Hit h) {
        if (!h.basic()) return;
        Cast c = AbilityRuntime.context(h.player(), this);
        var m = c.memory();
        if (m.until <= c.now()) return;
        m.until = 0;
        SwordVisuals.clearResonance(c);
        SwordVisuals.personal(c, net.minecraft.sounds.SoundEvents.PLAYER_ATTACK_CRIT, .78f);
        c.buff(READY_BUFF, 0);

        float dmg = DAMAGE.value(c);
        Set<UUID> hit = new HashSet<>();
        if (SkillTargets.enemy(c.player, h.target())) {
            hit.add(h.target().getUUID());
            c.damage(h.target(), dmg, DAMAGE.kind(), false);
        }
        Vec3 facing = c.forward(1);
        double cos = Math.cos(Math.toRadians(ARC_DEGREES * 0.5));
        for (LivingEntity target : c.enemies(c.player.position(), ARC_RANGE)) {
            if (hit.contains(target.getUUID())) continue;
            Vec3 to = target.position().subtract(c.player.position()).multiply(1, 0, 1);
            if (to.lengthSqr() < 0.01 || to.normalize().dot(facing) >= cos) {
                hit.add(target.getUUID());
                c.damage(target, dmg, DAMAGE.kind(), false);
            }
        }
        AbilityVisuals.arc(c, c.player.position(), ARC_RANGE, ARC_DEGREES);
        AbilityVisuals.burst(c, h.target().position(), .9);
        c.shield(c.player, SHIELD.value(c), SHIELD_TICKS);

        int wCd = c.data.getCooldown(W_SKILL_ID);
        if (wCd > 0) {
            c.data.setCooldown(W_SKILL_ID, Math.max(0, wCd - W_CD_REFUND_TICKS));
        }
        if (c.player.connection != null) PlayerDataProvider.syncToClient(c.player);
    }

    @Override public void tickPassive(Cast c) {
        refreshMoveSpeed(c.player);
        if (c.memory().until > c.now()) {
            SwordVisuals.resonance(c, 3);
        } else if (c.data.getBuff(READY_BUFF) != 0) {
            c.buff(READY_BUFF, 0);
        }
    }

    @Override public void release(Cast c) {}
}
