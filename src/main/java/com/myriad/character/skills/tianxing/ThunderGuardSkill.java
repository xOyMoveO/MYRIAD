package com.myriad.character.skills.tianxing;

import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.FirstGroupSkills;
import com.myriad.network.payload.ThunderSkillViewPayload;
import com.myriad.player.PlayerDataProvider;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import static com.myriad.combat.DamageCalc.Kind.*;

/**
 * E-A: 天雷护体 — 4s g1_guard15 (15% non-true DR) + 4 pulses around 4.5 blocks (+1 Charged each pulse).
 * Each pulse arcs to all friendly wedges within 9 blocks, making them erupt a 3.5-block 50% pulse (+1 Charged).
 * Any Thunder Paralysis during guard grants +20% move speed for 1.5s (30t).
 */
public final class ThunderGuardSkill extends ThunderSkill {
    public static final int GUARD_TICKS = 80, PULSE_INTERVAL = 20, PARALYSIS_HASTE_TICKS = 30;
    public static final double PULSE_RADIUS = 4.5, WEDGE_LINK_RANGE = 9.0, WEDGE_BURST_RADIUS = 3.5;
    public static final float WEDGE_BURST_RATIO = 0.50f, PARALYSIS_HASTE_RATE = 0.20f;

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.spellPower(MAGIC, 22, 10, .18f).segment("skill.myriad.damage.segment.pulse", 4);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    public ThunderGuardSkill(Definition definition) {
        super(definition);
    }

    public static void onParalysis(ServerPlayer player) {
        if (player == null || !AbilityRuntime.valid(player)) return;
        var data = PlayerDataProvider.get(player);
        if (!"tianxing".equals(data.getCharacterId()) || data.getBuff("g1_tianxing_ma") <= 0) return;
        AbilitySkill skill = FirstGroupSkills.node("tianxing", 4);
        if (skill == null) return;
        Cast c = AbilityRuntime.context(player, skill);
        c.haste(PARALYSIS_HASTE_RATE, PARALYSIS_HASTE_TICKS);
    }

    @Override public boolean hasOwnCastSound() { return true; }

    @Override public void present(Cast c) {
        c.whileActive(GUARD_TICKS, age -> {
            if (c.data.getBuff(getId()) <= 0) return false;
            if (age % 6 == 0) AbilityVisuals.following(c, AbilityVfxGeometry.SHIELD, c.player, .65, 8);
            return true;
        });
    }

    @Override public void release(Cast c) {
        c.offensiveAction();
        ThunderSkillPresentation.play(c, ThunderSkillViewPayload.GUARD, 14);
        c.buff("g1_guard15", GUARD_TICKS);
        c.buff(getId(), GUARD_TICKS);
        ThunderAudio.play(c, ThunderAudio.Cue.GUARD);
        float pulseDmg = DAMAGE.value(c);

        c.repeat(GUARD_TICKS, PULSE_INTERVAL, i -> {
            ThunderAudio.play(c, ThunderAudio.Cue.PULSE);
            Vec3 center = c.player.position();
            var hitSelf = c.enemies(center, PULSE_RADIUS);
            c.pulse(center, PULSE_RADIUS, pulseDmg, DAMAGE.kind());
            for (var enemy : hitSelf) {
                ThunderCircuit.addCharged(c, enemy, 1);
            }

            var wedges = ThunderCircuit.wedgesInRange(c.player, center, WEDGE_LINK_RANGE, true);
            if (!wedges.isEmpty()) {
                float wedgeDmg = pulseDmg * WEDGE_BURST_RATIO;
                Vec3 from = center.add(0, 0.9, 0);
                for (var wedge : wedges) {
                    Vec3 wPos = wedge.pos();
                    AbilityVisuals.beam(c, from, wPos.add(0, 0.9, 0), 0.14);
                    AbilityVisuals.seal(c, wPos, WEDGE_BURST_RADIUS, false);
                    var wedgeTargets = c.enemies(wPos, WEDGE_BURST_RADIUS);
                    for (var enemy : wedgeTargets) {
                        c.damage(enemy, wedgeDmg, DAMAGE.kind(), false);
                        ThunderCircuit.addCharged(c, enemy, 1);
                    }
                }
                ThunderResonanceSkill.onCircuitOrParalysis(c.player);
            }
        });
    }
}
