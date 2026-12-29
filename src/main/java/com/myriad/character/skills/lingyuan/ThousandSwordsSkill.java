package com.myriad.character.skills.lingyuan;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.player.PlayerDataProvider;
import java.util.List;
import java.util.Map;
import net.minecraft.world.phys.Vec3;

import static com.myriad.combat.DamageCalc.Kind.*;

/**
 * U-A: 三千归宗 — 14-block point cast opening a 7.5-block domain for 4s (80t, 4 rain rounds).
 * Immediately embeds 4 outer swords and raises embedded sword cap to 8 (g2_lingyuan_ua_cap=8).
 * Recastable after 15t (or auto-triggers on 80t expiry) to linearly converge all embedded swords
 * within 16 blocks of center (50% repeat scaling, >=3 hits -> 1.2s Sword Lock root, notifies P-B if >=3).
 */
public final class ThousandSwordsSkill extends AbilitySkill {
    public static final int DURATION_TICKS = 80, PULSE_TICKS = 20, RECAST_DELAY_TICKS = 15,
            OUTER_SWORDS = 4, TEMP_CAP = EmbeddedSwords.DOMAIN_MAX_SWORDS,
            LOCK_SWORDS = EmbeddedSwords.SWORD_LOCK_MIN_HITS,
            LOCK_ROOT_TICKS = EmbeddedSwords.SWORD_LOCK_ROOT_TICKS;
    public static final double POINT_RANGE = 14, RADIUS = 7.5, OUTER_RING_RADIUS = 6.75,
            CONVERGE_RANGE = EmbeddedSwords.CONVERGE_RANGE;
    public static final float REPEAT_SCALE = EmbeddedSwords.CONVERGE_REPEAT_MULTIPLIER;
    public static final String RECAST_BUFF = "g2_lingyuan_ua_recast";

    private static final AbilityDamageFormula RAIN_DAMAGE =
            AbilityDamageFormula.spellPower(MAGIC, 55, 30, .24f)
                    .segment("skill.myriad.damage.segment.pulse", DURATION_TICKS / PULSE_TICKS);
    private static final AbilityDamageFormula CONVERGE_DAMAGE =
            AbilityDamageFormula.spellPower(MAGIC, 45, 22, .28f)
                    .segment("skill.myriad.damage.segment.sword", 1);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(RAIN_DAMAGE, CONVERGE_DAMAGE);
    }

    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of("point_range", POINT_RANGE, "radius", RADIUS, "duration", DURATION_TICKS / 20.0,
                "outer_swords", OUTER_SWORDS, "temp_cap", TEMP_CAP,
                "converge_range", CONVERGE_RANGE, "recast_delay", RECAST_DELAY_TICKS / 20.0);
    }

    public ThousandSwordsSkill(Definition definition) {
        super(definition);
    }

    @Override public boolean needsPoint() { return true; }

    @Override public double pointRange(Cast c) { return POINT_RANGE; }

    @Override public double previewRadius(Cast c) { return RADIUS; }

    @Override public boolean recastWhileMoving() { return true; }

    @Override public boolean recastWhileRooted() { return true; }

    @Override public boolean recastAvailable(Cast c) {
        var m = c.memory();
        return m.until > c.now() && c.now() >= m.last;
    }

    @Override public void recast(Cast c) {
        c.offensiveAction();
        converge(c, c.memory().count);
    }

    @Override public void selectionPose(Cast c, boolean active) {
        LingyuanHandCues.aim(c, active);
    }

    @Override public void release(Cast c) {
        c.offensiveAction();
        LingyuanHandCues.release(c);
        Vec3 at = c.point;
        var m = c.memory();
        var capMem = c.memory("cap_token");
        if (capMem.count > 0) {
            EmbeddedSwords.endDomainCap(c.player, capMem.count);
            capMem.count = 0;
        }
        int capToken = EmbeddedSwords.beginDomainCap(c.player);
        capMem.count = capToken;

        Vec3 forward = c.forward(1);
        double baseYaw = Math.atan2(forward.z, forward.x) + Math.PI * 0.25;
        for (int i = 0; i < OUTER_SWORDS; i++) {
            double angle = baseYaw + i * Math.PI * 0.5;
            Vec3 offset = new Vec3(Math.cos(angle) * OUTER_RING_RADIUS, 0, Math.sin(angle) * OUTER_RING_RADIUS);
            EmbeddedSwords.embed(c.player, at.add(offset), at);
        }

        if (m.until > 0) AbilityVisuals.finishFlight(c, m.count);
        int token = c.newVisualInstance();
        m.count = token;
        m.point = at;
        m.last = c.now() + RECAST_DELAY_TICKS;
        m.until = c.now() + DURATION_TICKS;
        c.buff(RECAST_BUFF, 0);

        float rainDmg = RAIN_DAMAGE.value(c);
        c.whileActive(DURATION_TICKS, age -> {
            if (m.count != token || m.until <= 0) return false;
            if (age == RECAST_DELAY_TICKS) {
                c.buff(RECAST_BUFF, DURATION_TICKS - RECAST_DELAY_TICKS);
                if (c.player.connection != null) PlayerDataProvider.syncToClient(c.player);
            }
            if (age > 0 && age % PULSE_TICKS == 0) {
                c.pulse(at, RADIUS, rainDmg, RAIN_DAMAGE.kind());
                SwordVisuals.rainPulse(c, at, age / PULSE_TICKS);
                for (var t : c.enemies(at, RADIUS).stream().limit(8).toList()) {
                    AbilityVisuals.beam(c, t.position().add(0, 3.8, 0), t.position().add(0, .4, 0), .15);
                }
            }
            if (age >= DURATION_TICKS) {
                converge(c, token);
                return false;
            }
            return true;
        }, () -> {
            if (m.count == token && m.until > 0) {
                AbilityVisuals.finishFlight(c, token);
                m.until = 0;
                c.buff(RECAST_BUFF, 0);
                if (capMem.count == capToken) {
                    EmbeddedSwords.endDomainCap(c.player, capToken);
                    capMem.count = 0;
                }
            }
        });
    }

    private void converge(Cast c, int token) {
        var m = c.memory();
        if (m.count != token || m.until <= 0) return;
        m.until = 0;
        c.buff(RECAST_BUFF, 0);
        LingyuanHandCues.converge(c);
        AbilityVisuals.finishFlight(c, token);
        Vec3 center = m.point != null ? m.point : c.player.position();
        EmbeddedSwords.convergeToPoint(c, center, CONVERGE_RANGE, CONVERGE_DAMAGE.value(c));
        var capMem = c.memory("cap_token");
        if (capMem.count > 0) {
            EmbeddedSwords.endDomainCap(c.player, capMem.count);
            capMem.count = 0;
        }
        AbilityVisuals.burst(c, center, RADIUS * 0.75);
        if (c.player.connection != null) PlayerDataProvider.syncToClient(c.player);
    }

    @Override public void present(Cast c) {
        SwordVisuals.rain(c);
    }
}
