package com.myriad.character.skills.tianxing;

import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.FirstGroupSkills;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModAttributes;
import java.util.Comparator;
import java.util.List;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import static com.myriad.combat.DamageCalc.Kind.*;

/**
 * Passive B: 雷刃共鸣 — when an active skill triggers circuit conduction (>=2 nodes) or Thunder Paralysis,
 * primes a 4s (80t) ranged 5.5-block thunder blade basic attack (80t ICD) that deals bonus magic damage + 1 Charged,
 * splashes 50% to up to 2 charged enemies/wedges within 6 blocks, restores 35 mana, and refunds W CD by 30t (1.5s).
 */
public final class ThunderResonanceSkill extends ThunderSkill {
    public static final int READY_WINDOW = 80, INTERNAL_COOLDOWN = 80, SPLASH_LIMIT = 2, W_CD_REFUND_TICKS = 30;
    public static final double ARC_RANGE = 5.5, SPLASH_RADIUS = 6.0;
    public static final float MANA_RESTORE = 35f;
    public static final String W_SKILL_ID = "g1_tianxing_n2";

    private static final Identifier REACH_ID = Identifier.parse("myriad:tianxing_resonance_reach");

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.spellPower(MAGIC, 35, 14.4f, .30f).segment("skill.myriad.damage.segment.primary", 1);
    private static final AbilityDamageFormula SPLASH =
            DAMAGE.scaled(.5f).segment("skill.myriad.damage.segment.splash", 1);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE, SPLASH);
    }

    public ThunderResonanceSkill(Definition definition) {
        super(definition);
    }

    public static void onCircuitOrParalysis(ServerPlayer player) {
        if (player == null || !AbilityRuntime.valid(player)) return;
        var data = PlayerDataProvider.get(player);
        if (!"tianxing".equals(data.getCharacterId())) return;
        AbilitySkill passive = FirstGroupSkills.node("tianxing", 1);
        if (passive == null || data.skillLevel(passive.getId()) <= 0) return;
        Cast c = AbilityRuntime.context(player, passive);
        var m = c.memory();
        if (m.cooldown > c.now()) return;
        m.until = c.now() + READY_WINDOW;
        m.cooldown = c.now() + INTERNAL_COOLDOWN;
        c.buff(passive.getId(), READY_WINDOW);
        // Vanilla shares this attribute between client picking and server melee validation.
        var reach = player.getAttribute(Attributes.ENTITY_INTERACTION_RANGE);
        reach.removeModifier(REACH_ID);
        reach.addTransientModifier(new AttributeModifier(REACH_ID, ARC_RANGE - player.entityInteractionRange(),
                AttributeModifier.Operation.ADD_VALUE));
        c.later(READY_WINDOW, false, () -> {
            if (m.until > c.now()) return;
            clearReach(player);
            c.buff(passive.getId(), 0);
        });
        ThunderAudio.personal(c, ThunderAudio.Cue.CHARGE, 1.25f);
        if (player.connection != null) PlayerDataProvider.syncToClient(player);
    }

    static void clearReach(ServerPlayer player) {
        player.getAttribute(Attributes.ENTITY_INTERACTION_RANGE).removeModifier(REACH_ID);
    }

    @Override public void tickPassive(Cast c) {
        if (c.data.getBuff(getId()) > 0 && c.player.tickCount % 6 == 0) {
            AbilityVisuals.following(c, AbilityVfxGeometry.SHIELD, c.player, .32, 7);
        }
    }

    @Override public void onHit(AbilityRuntime.Hit h) {
        if (!h.basic()) return;
        Cast c = AbilityRuntime.context(h.player(), this);
        var m = c.memory();
        if (m.until <= c.now()) return;
        clearReach(c.player);
        m.until = 0;
        c.buff(getId(), 0);

        // Snapshot the actual hit before damage or knockback. Only the animation travels.
        Vec3 origin = c.player.getBoundingBox().getCenter();
        Vec3 from = h.target().getBoundingBox().getCenter();
        int travel = ThunderVfxGeometry.resonanceTravel(origin, from);
        AbilityVisuals.emit(c, AbilityVfxGeometry.ARC, origin, from, .36, 0, travel + 5, false);
        c.damage(h.target(), DAMAGE.value(c), DAMAGE.kind(), false);
        ThunderCircuit.addCharged(c, h.target(), 1);

        int splashed = 0;
        var chargedEnemies = c.enemies(h.target().position(), SPLASH_RADIUS).stream()
                .filter(t -> t != h.target() && c.canAcquire(t) && ThunderCircuit.charged(c.player, t) > 0)
                .sorted(Comparator.comparingDouble(t -> t.distanceToSqr(h.target())))
                .limit(SPLASH_LIMIT)
                .toList();
        float splashDmg = SPLASH.value(c);
        for (LivingEntity other : chargedEnemies) {
            splashArc(c, from, other.getBoundingBox().getCenter(), travel);
            c.damage(other, splashDmg, SPLASH.kind(), false);
            splashed++;
        }
        if (splashed < SPLASH_LIMIT) {
            for (var wedge : ThunderCircuit.wedgesInRange(c.player, h.target().position(), SPLASH_RADIUS, true)) {
                if (splashed >= SPLASH_LIMIT) break;
                splashArc(c, from, wedge.pos().add(0, .9, 0), travel);
                splashed++;
            }
        }

        float maxMana = (float) c.player.getAttributeValue(ModAttributes.MAX_MANA);
        float before = c.data.getMana();
        c.data.setMana(Math.min(maxMana, before + MANA_RESTORE));
        if (c.data.getMana() > before) ThunderAudio.personal(c, ThunderAudio.Cue.PULSE, 1.5f);
        int wCd = c.data.getCooldown(W_SKILL_ID);
        if (wCd > 0) {
            c.data.setCooldown(W_SKILL_ID, Math.max(0, wCd - W_CD_REFUND_TICKS));
            c.later(4, false, () -> ThunderAudio.personal(c, ThunderAudio.Cue.CAST, .75f));
        }
        if (c.player.connection != null) PlayerDataProvider.syncToClient(c.player);
    }

    private static void splashArc(Cast c, Vec3 from, Vec3 to, int delay) {
        // Use the same start tick as the blade. No delayed combat or second target search.
        AbilityVisuals.emit(c, AbilityVfxGeometry.BEAM, from, to, .08, delay, delay + 6, false);
    }

    @Override public void release(Cast cast) {}
}
