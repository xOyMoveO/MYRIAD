package com.myriad.character.skills.sulan;

import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.player.PlayerDataProvider;
import java.util.List;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.Attributes;

/** Passive B: 掠风连刃 — detonating any Wind Eye grants haste and refreshes the next basic attack (+W CD refund). */
public final class WindComboBladeSkill extends AbilitySkill {
    public static final int READY_TICKS = 60, HASTE_TICKS = 40, SLOW_TICKS = 20, W_COOLDOWN_REDUCTION_TICKS = 30;
    public static final int MAX_STORED_HITS = 1;
    public static final float HASTE_RATE = .15f, SLOW_RATE = .15f;
    public static final String W_SKILL_ID = "g1_sulan_n2", PASSIVE_ID = "g1_sulan_pb",
            READY_BUFF = "g1_sulan_pb_ready", LEGACY_BUFF = "g1_sulan_pb", READY_FLAG_BUFF = "sulan_passive_ready";

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.bonusPhysical(35, 12, .40f).segment("skill.myriad.damage.segment.bonus_basic", 1);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    public WindComboBladeSkill(Definition definition) {
        super(definition);
    }

    /** Called by WindEyes whenever Sulan detonates a Wind Eye via Q, R-A, or R-B. */
    public static void onEyeDetonated(ServerPlayer player) {
        if (player == null || !AbilityRuntime.valid(player)) return;
        var data = PlayerDataProvider.get(player);
        if (!"sulan".equals(data.getCharacterId())) return;
        AbilitySkill passive = FirstGroupSkills.node("sulan", 1);
        if (passive == null || data.skillLevel(passive.getId()) <= 0) return;
        WindWalkingBladeSkill.clearInactiveState(player);
        Cast c = AbilityRuntime.context(player, passive);
        var m = c.memory();
        m.until = c.now() + READY_TICKS;
        c.haste(HASTE_RATE, HASTE_TICKS);
        c.buff(READY_BUFF, READY_TICKS);
        c.buff(LEGACY_BUFF, READY_TICKS);
        c.buff(READY_FLAG_BUFF, 1);
        if (player.connection != null) PlayerDataProvider.syncToClient(player);
    }

    /** Clears this passive's window, flags and residual haste while the opposite passive branch owns the player. */
    static void clearInactiveState(ServerPlayer player) {
        if (player == null) return;
        var data = PlayerDataProvider.get(player);
        if (data.getBuff(READY_BUFF) != 0) data.setBuff(READY_BUFF, 0);
        if (data.getBuff(LEGACY_BUFF) != 0) data.setBuff(LEGACY_BUFF, 0);
        var speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) {
            Identifier hasteId = Identifier.fromNamespaceAndPath("myriad", "ability_slow_" + PASSIVE_ID + "_" + player.getUUID());
            if (speed.getModifier(hasteId) != null) speed.removeModifier(hasteId);
        }
        AbilitySkill passive = FirstGroupSkills.node("sulan", 1);
        if (passive == null) return;
        var m = AbilityRuntime.context(player, passive).memory();
        if (m.until != 0 || m.last != 0) {
            m.until = 0;
            m.last = 0;
        }
    }

    @Override public void onHit(AbilityRuntime.Hit h) {
        if (!h.basic()) return;
        Cast c = AbilityRuntime.context(h.player(), this);
        var m = c.memory();
        if (m.until <= c.now()) return;
        m.until = 0;
        WindVisuals.cut(c, h.target(), .8, 120);
        c.buff(READY_BUFF, 0);
        c.buff(LEGACY_BUFF, 0);
        c.buff(READY_FLAG_BUFF, 0);
        c.damage(h.target(), DAMAGE.value(c), DAMAGE.kind(), false);
        c.slow(h.target(), SLOW_RATE, SLOW_TICKS);
        int wCd = c.data.getCooldown(W_SKILL_ID);
        if (wCd > 0) {
            c.data.setCooldown(W_SKILL_ID, Math.max(0, wCd - W_COOLDOWN_REDUCTION_TICKS));
        }
        SulanAudio.play(c.player, "passive_return", 0.52f, 1.0f, true);
        if (c.player.connection != null) PlayerDataProvider.syncToClient(c.player);
    }

    @Override public void tickPassive(Cast c) {
        WindWalkingBladeSkill.clearInactiveState(c.player);
        var m = c.memory();
        long now = c.now();
        if (m.until <= now) {
            m.until = 0;
            if (c.data.getBuff(READY_FLAG_BUFF) != 0) c.data.setBuff(READY_FLAG_BUFF, 0);
            if (c.data.getBuff(READY_BUFF) != 0) c.data.setBuff(READY_BUFF, 0);
            if (c.data.getBuff(LEGACY_BUFF) != 0) c.data.setBuff(LEGACY_BUFF, 0);
        } else {
            int remaining = (int) Math.clamp(m.until - now, 1L, (long) READY_TICKS);
            if (c.data.getBuff(READY_BUFF) != remaining) c.data.setBuff(READY_BUFF, remaining);
            if (c.data.getBuff(LEGACY_BUFF) != remaining) c.data.setBuff(LEGACY_BUFF, remaining);
            if (c.data.getBuff(READY_FLAG_BUFF) != 1) c.data.setBuff(READY_FLAG_BUFF, 1);
            AbilityVisuals.ready(c);
        }
    }

    @Override public void release(Cast cast) {} // Passive: event hooks above own the effect.
}
