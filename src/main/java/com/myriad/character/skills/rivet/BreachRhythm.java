package com.myriad.character.skills.rivet;

import com.myriad.character.CharacterType;
import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.FirstGroupSkills;
import com.myriad.combat.DamageCalc;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.server.level.ServerPlayer;
import java.util.List;

/** Its reward is consumed only by a real basic-attack damage event, after the ordinary critical. */
public final class BreachRhythm extends RivetSkill {
    public static final int WINDOW_TICKS = 80, RECOVERY_TICKS = 100, MAJOR_REFUND_TICKS = 40, ANCHOR_REFUND_TICKS = 30;
    private static final AbilityDamageFormula BONUS = AbilityDamageFormula.physicalFromSpell(22.5f, 9.6f, .25f, .25f);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(BONUS);
    }

    public BreachRhythm(Definition definition) { super(definition); }
    @Override public void release(AbilityRuntime.Cast c) { }
    public static void wallHit(ServerPlayer player) {
        var skill = FirstGroupSkills.node("rivet", 1);
        var data = PlayerDataProvider.get(player);
        if (skill == null || data.skillLevel(skill.getId()) <= 0) return;
        var c = AbilityRuntime.context(player, skill);
        if (c.now() < c.memory().cooldown) return;
        c.memory().cooldown = c.now() + RECOVERY_TICKS;
        c.memory().until = c.now() + WINDOW_TICKS;
        c.buff("g1_rivet_rhythm", WINDOW_TICKS);
        PlayerDataProvider.syncToClient(player);
    }
    @Override public void onHit(AbilityRuntime.Hit hit) {
        if (!hit.basic() || !hit.direct() || hit.amount() <= 0) return;
        var c = AbilityRuntime.context(hit.player(), this);
        if (c.memory().until <= c.now()) return;
        c.memory().until = 0;
        c.buff("g1_rivet_rhythm", 0);
        // direct=false selects the uncritical skill path and cannot dispatch this passive again.
        c.damage(hit.target(), BONUS.value(c), DamageCalc.Kind.PHYSICAL, false);
        RivetVfx.rhythmHit(c, hit.target());
        var major = FirstGroupSkills.resolve(CharacterType.byId(c.data.getCharacterId()), 2, c.data.getSkillLevels());
        if (major != null) c.data.setCooldown(major.getId(), Math.max(0, c.data.getCooldown(major.getId()) - MAJOR_REFUND_TICKS));
        var anchor = FirstGroupSkills.node("rivet", 3);
        if (anchor != null) c.data.setCooldown(anchor.getId(), Math.max(0, c.data.getCooldown(anchor.getId()) - ANCHOR_REFUND_TICKS));
        PlayerDataProvider.syncToClient(c.player);
    }
}
