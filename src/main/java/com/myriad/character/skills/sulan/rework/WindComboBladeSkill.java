package com.myriad.character.skills.sulan.rework;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.rework.FirstGroupSkills;
import com.myriad.player.PlayerDataProvider;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;

/** Passive B: 掠风连刃 — detonating any Wind Eye grants haste and primes the next basic attack (+W CD refund). */
public final class WindComboBladeSkill extends AbilitySkill {
    public static final int READY_TICKS = 60, HASTE_TICKS = 40, SLOW_TICKS = 20, W_COOLDOWN_REDUCTION_TICKS = 30;
    public static final float HASTE_RATE = .15f, SLOW_RATE = .15f;
    public static final String W_SKILL_ID = "g1_sulan_n2";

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
        Cast c = AbilityRuntime.context(player, passive);
        var m = c.memory();
        m.until = c.now() + READY_TICKS;
        c.haste(HASTE_RATE, HASTE_TICKS);
        c.buff(passive.getId(), READY_TICKS);
        c.buff("sulan_passive_ready", 1);
        if (player.connection != null) PlayerDataProvider.syncToClient(player);
    }

    @Override public void onHit(AbilityRuntime.Hit h) {
        if (!h.basic()) return;
        Cast c = AbilityRuntime.context(h.player(), this);
        var m = c.memory();
        if (m.until <= c.now()) return;
        m.until = 0;
        WindVisuals.cut(c, h.target(), .8, 120);
        c.buff(getId(), 0);
        c.buff("sulan_passive_ready", 0);
        c.damage(h.target(), DAMAGE.value(c), DAMAGE.kind(), false);
        c.slow(h.target(), SLOW_RATE, SLOW_TICKS);
        int wCd = c.data.getCooldown(W_SKILL_ID);
        if (wCd > 0) {
            c.data.setCooldown(W_SKILL_ID, Math.max(0, wCd - W_COOLDOWN_REDUCTION_TICKS));
            if (c.player.connection != null) PlayerDataProvider.syncToClient(c.player);
        }
    }

    @Override public void tickPassive(Cast c) {
        if (c.memory().until <= c.now()) {
            if (c.data.getBuff("sulan_passive_ready") != 0) c.buff("sulan_passive_ready", 0);
        } else {
            com.myriad.character.ability.AbilityVisuals.ready(c);
        }
    }

    @Override public void release(Cast cast) {} // Passive: event hooks above own the effect.
}
