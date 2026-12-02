package com.myriad.character.skills.hanze.rework;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.rework.FirstGroupSkills;
import com.myriad.combat.SkillTargets;
import com.myriad.game.JiarenManager;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import java.util.List;
import java.util.Map;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

/** P-B: 凝霜甲 — freeze hero or shatter grants 3.5s shield (6s ICD); taking hero hits while shielded slows 25% & +1 Frost (2.5s ICD). */
public final class RimeSkinSkill extends AbilitySkill {
    public static final int COOLDOWN_TICKS = 120;
    public static final int SHIELD_TICKS = 70;
    public static final int RETALIATE_ICD_TICKS = 50;
    public static final int SLOW_TICKS = 30;
    public static final float SLOW = .25f;
    public static final String CD_BUFF = "g2_hanze_pb_cd";

    private static final SupportAmount SHIELD =
            new SupportAmount(SupportEffect.SHIELD, SupportScaling.TOTAL_SPELL, 75, 26, .40f);

    @Override public List<SupportAmount> supportAmounts() {
        return List.of(SHIELD);
    }

    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "shield_time", SHIELD_TICKS / 20.0,
                "cooldown", COOLDOWN_TICKS / 20.0,
                "slow_pct", SLOW * 100,
                "slow_time", SLOW_TICKS / 20.0,
                "retaliate_icd", RETALIATE_ICD_TICKS / 20.0);
    }

    public RimeSkinSkill(Definition definition) {
        super(definition);
    }

    public static void tryGrantShield(ServerPlayer player) {
        if (!FrostShatter.hasLearned(player, "g2_hanze_pb")) return;
        AbilitySkill pb = FirstGroupSkills.byId("g2_hanze_pb");
        if (pb == null) return;
        Cast c = AbilityRuntime.context(player, pb);
        var m = c.memory();
        long now = c.now();
        if (now < m.cooldown) return;
        m.cooldown = now + COOLDOWN_TICKS;
        c.shield(player, SHIELD.value(c), SHIELD_TICKS);
        c.buff(CD_BUFF, COOLDOWN_TICKS);
        if (player.connection != null) PlayerDataProvider.syncToClient(player);
    }

    public static void onDamageTaken(ServerPlayer victim, Entity attacker, float amount, boolean fromShield) {
        if (victim == null || amount <= 0 || !FrostShatter.hasLearned(victim, "g2_hanze_pb")
                || !AbilityRuntime.valid(victim)) {
            return;
        }
        if (!(attacker instanceof LivingEntity atk) || atk == victim || !SkillTargets.enemy(victim, atk)) {
            return;
        }
        if (!(atk instanceof ServerPlayer || JiarenManager.isJiaren(atk.getUUID()))) {
            return;
        }
        if (!fromShield && ModShieldSystem.value(victim) <= 0.0f) {
            return;
        }
        AbilitySkill pb = FirstGroupSkills.byId("g2_hanze_pb");
        if (pb == null) return;
        Cast c = AbilityRuntime.context(victim, pb);
        var mem = c.memory("retaliate/" + atk.getUUID());
        long now = c.now();
        if (now < mem.cooldown) return;
        mem.cooldown = now + RETALIATE_ICD_TICKS;
        c.slow(atk, SLOW, SLOW_TICKS);
        FrostShatter.addStacks(c, atk, 1);
    }

    @Override public void tickPassive(Cast c) {
        if (c.now() >= c.memory().cooldown) {
            if (c.data.getDirectBuff(CD_BUFF) > 0) c.buff(CD_BUFF, 0);
            AbilityVisuals.ready(c);
        }
    }

    @Override public void release(Cast c) {}
}
