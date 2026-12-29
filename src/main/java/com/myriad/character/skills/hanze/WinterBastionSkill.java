package com.myriad.character.skills.hanze;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.ability.StaffHandCues;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import java.util.List;
import java.util.Map;

import static com.myriad.combat.DamageCalc.Kind.*;

/** U-B: 玄冬壁垒 — 6b ally AoE shield + 5b direct Brittle Freeze + 8-block curved geometric Winter Bastion 4.5b ahead. */
public final class WinterBastionSkill extends AbilitySkill {
    public static final int SHIELD_TICKS = IceBarriers.BASTION_LIFETIME_TICKS,
            ROOT_TICKS = FrostShatter.FREEZE_ROOT_TICKS,
            BASTION_TICKS = IceBarriers.BASTION_LIFETIME_TICKS;
    public static final double ALLY_RADIUS = 6, ENEMY_RADIUS = 5,
            BASTION_OFFSET = IceBarriers.BASTION_OFFSET, BASTION_WIDTH = 8.0;

    private static final SupportAmount SHIELD =
            new SupportAmount(SupportEffect.SHIELD, SupportScaling.TOTAL_SPELL, 220, 85, .68f);

    @Override public List<SupportAmount> supportAmounts() {
        return List.of(SHIELD);
    }

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.spellPower(MAGIC, 95, 36, .45f);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "ally_radius", ALLY_RADIUS,
                "enemy_radius", ENEMY_RADIUS,
                "shield_time", SHIELD_TICKS / 20.0,
                "root", ROOT_TICKS / 20.0,
                "bastion_width", BASTION_WIDTH,
                "bastion_time", BASTION_TICKS / 20.0);
    }

    public WinterBastionSkill(Definition definition) {
        super(definition);
    }

    @Override public void release(Cast c) {
        c.offensiveAction();
        StaffHandCues.release(c);
        WeaponPosePayload.play(c.player, Move.DOME, 15);
        float shield = SHIELD.value(c);
        c.shield(c.player, shield, SHIELD_TICKS);
        for (var ally : c.allies(c.player.position(), ALLY_RADIUS)) {
            if (ally != c.player) c.shield(ally, shield, SHIELD_TICKS);
        }
        float dmg = DAMAGE.value(c);
        var enemies = c.enemies(c.player.position(), ENEMY_RADIUS);
        for (var t : enemies) {
            FrostShatter.damageThen(c, t, dmg, DAMAGE.kind(), true, () -> FrostShatter.directBrittleFreeze(c, t));
        }
        if (!enemies.isEmpty()) {
            WeaponPosePayload.play(c.player, Move.MARK_TICK, 3);
        }
        IceBarriers.spawnBastion(c, c.player.position(), c.forward(1));
        AbilityVisuals.burst(c, c.player.position(), ENEMY_RADIUS);
        AbilityVisuals.seal(c, c.player.position(), ENEMY_RADIUS, false);
    }

    @Override public void present(Cast c) {
        AbilityVisuals.field(c, c.player.position(), ENEMY_RADIUS, 24);
    }
}
