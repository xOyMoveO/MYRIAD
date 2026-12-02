package com.myriad.character.skills.fenjue.rework;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.rework.FirstGroupSkills;
import com.myriad.combat.DamageCalc.Kind;
import com.myriad.player.PlayerDataProvider;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;

/**
 * Passive A: 焚心余烬 — Red Blade or Overheat direct skill hits apply 3s true-damage Ember Burn (bonus-AD scaling).
 * Hitting an already-burning enemy hero with a Red Blade/Overheat skill or actively venting heat (E-B / R-A)
 * heals 6 + 1(r-1)% lost HP (5s / 100t internal cooldown).
 */
public final class EmberBurnSkill extends AbilitySkill {
    public static final int BURN_TICKS = 60, PULSE_TICKS = 20, HEAL_COOLDOWN_TICKS = 100;

    public static float healLostHpRate(int rank) {
        return 0.06f + 0.01f * (Math.max(1, rank) - 1);
    }

    private static final AbilityDamageFormula DAMAGE = new AbilityDamageFormula(
            Kind.TRUE, 10f, 4f, .12f, 0f, AbilityDamageFormula.Scaling.BONUS_PHYSICAL, 1f,
            "skill.myriad.damage.segment.burn", BURN_TICKS / PULSE_TICKS);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    public EmberBurnSkill(Definition definition) {
        super(definition);
    }

    public static void onVent(ServerPlayer player) {
        if (player == null || !AbilityRuntime.valid(player)) return;
        var data = PlayerDataProvider.get(player);
        if (!"fenjue".equals(data.getCharacterId())) return;
        AbilitySkill passive = FirstGroupSkills.node("fenjue", 0);
        if (passive == null || data.skillLevel(passive.getId()) <= 0) return;
        tryHeal(AbilityRuntime.context(player, passive));
    }

    private static void tryHeal(Cast c) {
        var cd = c.memory("heal_cd");
        if (cd.cooldown > c.now()) return;
        float lost = Math.max(0f, c.player.getMaxHealth() - c.player.getHealth());
        if (lost <= 0.01f) return;
        cd.cooldown = c.now() + HEAL_COOLDOWN_TICKS;
        c.heal(c.player, lost * healLostHpRate(c.rank));
        AbilityVisuals.burst(c, c.player.position(), .65);
    }

    @Override public void onHit(AbilityRuntime.Hit h) {
        if (h.basic() || !h.direct()) return;
        boolean hot = FurnaceHeat.isRedBlade(h.player())
                || FurnaceHeat.isOverheated(h.player())
                || FurnaceHeat.isHotCast(h.player(), AbilityRuntime.sourceCast());
        if (!hot) return;

        Cast c = AbilityRuntime.context(h.player(), this);
        var m = c.memory(h.target().getUUID().toString());
        boolean alreadyBurning = m.until > c.now();
        if (alreadyBurning && c.hero(h.target())) {
            tryHeal(c);
        }
        m.until = c.now() + BURN_TICKS;
        if (!alreadyBurning) {
            AbilityVisuals.burst(c, h.target().position(), .45);
            int token = ++m.count;
            m.last = c.now();
            c.whileActive(12000, age -> {
                if (token != m.count || !h.target().isAlive() || m.until < c.now()) return false;
                if (c.now() - m.last >= PULSE_TICKS) {
                    m.last = c.now();
                    AbilityVisuals.burst(c, h.target().position(), .35);
                    c.damage(h.target(), DAMAGE.value(c), DAMAGE.kind(), false);
                }
                return true;
            });
        }
    }

    @Override public void release(Cast cast) {} // Passive: event hooks above own the effect.
}
