package com.myriad.character.skills.yingxiao;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.registry.ModSounds.Night;
import net.minecraft.world.phys.Vec3;

import java.util.Map;

/** P-A「暗影猎手」：夜影本体与影分身从目标背后 120° 造成的直接伤害提高 10+8(r-1)%（最高 42%）；首次背刺获 1.5s +15% 移速（每目标 4s ICD）。 */
public final class NightBackstabSkill extends AbilitySkill {
    public static final int BASE_BONUS_PERCENT = 10;
    public static final int RANK_BONUS_PERCENT = 8;
    public static final int REAR_DEGREES = 120;
    public static final float HASTE_RATE = 0.15f;
    public static final int HASTE_TICKS = 30;
    public static final int ICD_TICKS = 80;

    public NightBackstabSkill(Definition definition) {
        super(definition);
    }

    @Override
    public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "bonusPercent", BASE_BONUS_PERCENT + RANK_BONUS_PERCENT * (Math.max(1, rank) - 1),
                "rankBonusPercent", RANK_BONUS_PERCENT,
                "maxBonusPercent", BASE_BONUS_PERCENT + RANK_BONUS_PERCENT * (maxRank() - 1),
                "rearDegrees", REAR_DEGREES,
                "hastePercent", Math.round(100 * HASTE_RATE),
                "hasteSeconds", HASTE_TICKS / 20.0,
                "icdSeconds", ICD_TICKS / 20.0);
    }

    @Override
    public double modifyDamage(AbilityRuntime.Hit h) {
        Cast c = AbilityRuntime.context(h.player(), this);
        Vec3 origin = ShadowClones.currentAttackOrigin(h.player());
        return ShadowClones.isBehind(origin, h.target())
                ? 1.0 + (BASE_BONUS_PERCENT + RANK_BONUS_PERCENT * (c.rank - 1)) / 100.0
                : 1.0;
    }

    @Override
    public void onHit(AbilityRuntime.Hit h) {
        Cast c = AbilityRuntime.context(h.player(), this);
        Vec3 origin = ShadowClones.currentAttackOrigin(h.player());
        if (!ShadowClones.isBehind(origin, h.target())) return;
        NightVisuals.confirmed(c, h.target(), NightVisuals.BACKSTAB);
        var accents = c.memory("backstab_audio");
        if (accents.last != c.now()) {
            accents.last = c.now();
            accents.targets.clear();
        }
        if (accents.targets.getOrDefault(h.target().getUUID(), -1L) != c.now()) {
            accents.targets.put(h.target().getUUID(), c.now());
            NightAudio.impact(c, h.target(), Night.STAB);
        }
        var m = c.memory();
        if (m.targets.getOrDefault(h.target().getUUID(), 0L) <= c.now()) {
            m.targets.put(h.target().getUUID(), c.now() + ICD_TICKS);
            c.haste(HASTE_RATE, HASTE_TICKS);
        }
    }

    @Override
    public void release(Cast cast) {} // Passive: event hooks above own the effect.
}
