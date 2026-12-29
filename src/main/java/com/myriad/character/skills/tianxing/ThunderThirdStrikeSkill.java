package com.myriad.character.skills.tianxing;

import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.FirstGroupSkills;
import com.myriad.player.PlayerDataProvider;
import java.util.Comparator;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import static com.myriad.combat.DamageCalc.Kind.*;

/**
 * Passive A: 雷灵三叠 — every 3rd valid basic within 4s (any target) applies +1 Charged and splashes magic damage
 * to up to 2 other charged enemies or friendly wedges within 6 blocks (splash does not add Charged).
 * Every Thunder Paralysis deals bonus [22+7(r-1)]%S true damage and grants +20% attack speed for 3s (60t).
 */
public final class ThunderThirdStrikeSkill extends ThunderSkill {
    public static final int REQUIRED_HITS = 3, HIT_WINDOW = 80, SPLASH_LIMIT = 2, AS_TICKS = 60;
    public static final double SPLASH_RADIUS = 6.0, AS_BONUS = 0.20;

    private static final AbilityDamageFormula STRIKE =
            AbilityDamageFormula.spellPower(TRUE, 0, 0, .22f).withScaleGrowth(.07f)
                    .segment("skill.myriad.damage.segment.primary", 1);
    private static final AbilityDamageFormula SPLASH =
            AbilityDamageFormula.spellPower(MAGIC, 20, 9.6f, .20f)
                    .segment("skill.myriad.damage.segment.splash", 1);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(STRIKE, SPLASH);
    }

    @Override public java.util.Map<String, Number> descriptionFields(int rank) {
        int clamped = Math.clamp(Math.max(1, rank), 1, maxRank());
        return java.util.Map.of(
                "strikeScalePercent", 22 + 7 * (clamped - 1),
                "maxStrikeScalePercent", 22 + 7 * (maxRank() - 1),
                "strikeScaleStep", 7);
    }

    public ThunderThirdStrikeSkill(Definition definition) {
        super(definition);
    }

    public static void onParalysis(ServerPlayer player, LivingEntity target) {
        if (player == null || target == null || !AbilityRuntime.valid(player)) return;
        var data = PlayerDataProvider.get(player);
        if (!"tianxing".equals(data.getCharacterId())) return;
        AbilitySkill passive = FirstGroupSkills.node("tianxing", 0);
        if (passive == null || data.skillLevel(passive.getId()) <= 0) return;
        Cast c = AbilityRuntime.context(player, passive);
        c.damage(target, STRIKE.value(c), STRIKE.kind(), false);
        ThunderCircuit.grantPaAttackSpeed(player, AS_TICKS);
    }

    @Override public void onHit(AbilityRuntime.Hit h) {
        if (!h.basic()) return;
        Cast c = AbilityRuntime.context(h.player(), this);
        var m = c.memory();
        if (m.count > 0 && c.now() - m.last > HIT_WINDOW) {
            m.count = 0;
        }
        m.last = c.now();
        if (++m.count < REQUIRED_HITS) {
            c.data.setBuff(ThunderCircuit.PA_STACKS_KEY, m.count);
            if (c.player.connection != null) PlayerDataProvider.syncToClient(c.player);
            return;
        }
        m.count = 0;
        c.data.setBuff(ThunderCircuit.PA_STACKS_KEY, 0);
        if (c.player.connection != null) PlayerDataProvider.syncToClient(c.player);

        AbilityVisuals.burst(c, h.target().position().add(0, .75, 0), .42);
        ThunderCircuit.addCharged(c, h.target(), 1);

        Vec3 from = h.target().position().add(0, .7, 0);
        int splashed = 0;
        var chargedEnemies = c.enemies(h.target().position(), SPLASH_RADIUS).stream()
                .filter(t -> t != h.target() && c.canAcquire(t) && ThunderCircuit.charged(c.player, t) > 0)
                .sorted(Comparator.comparingDouble(t -> t.distanceToSqr(h.target())))
                .limit(SPLASH_LIMIT)
                .toList();
        float splashDmg = SPLASH.value(c);
        for (LivingEntity other : chargedEnemies) {
            AbilityVisuals.beam(c, from, other.position().add(0, .7, 0), .09);
            c.damage(other, splashDmg, SPLASH.kind(), false);
            splashed++;
        }
        if (splashed < SPLASH_LIMIT) {
            for (var wedge : ThunderCircuit.wedgesInRange(c.player, h.target().position(), SPLASH_RADIUS, true)) {
                if (splashed >= SPLASH_LIMIT) break;
                AbilityVisuals.beam(c, from, wedge.pos().add(0, .9, 0), .09);
                splashed++;
            }
        }
    }

    @Override public void tickPassive(Cast c) {
        var m = c.memory();
        if (m.count > 0 && c.now() - m.last > HIT_WINDOW) {
            m.count = 0;
            if (c.data.getBuff(ThunderCircuit.PA_STACKS_KEY) != 0) {
                c.data.setBuff(ThunderCircuit.PA_STACKS_KEY, 0);
                if (c.player.connection != null) PlayerDataProvider.syncToClient(c.player);
            }
        }
    }

    @Override public void release(Cast cast) {}
}
