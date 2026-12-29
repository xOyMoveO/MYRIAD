package com.myriad.character.skills.cendu;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVisuals;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import static com.myriad.character.ability.AbilityVfxGeometry.BEAM;
import java.util.List;

public final class BreakTide extends CrossingUltimate {
    public static final String ID = "cendu_break_tide";
    public static final double DASH_RANGE = 6.0, THRUST_RANGE = 4.4, SHOCKWAVE_RANGE = 6.0, SHOCKWAVE_RADIUS = 0.85;
    public static final int WINDUP_TICKS = 13, DASH_TICKS = 8;
    public static final float Q_COOLDOWN_REFUND = .50f, TWO_REFUND = .65f, THREE_REFUND = .80f, FLURRY_SPEED = .20f;
    public static final int FLURRY_TICKS = 50;
    private static final AbilityDamageFormula DAMAGE = AbilityDamageFormula.bonusPhysical(175, 55, .75f)
            .segment("damage.myriad.cendu.thrust", 1);
    private static final AbilityDamageFormula WAVE = AbilityDamageFormula.bonusPhysical(65, 25, .35f)
            .segment("damage.myriad.cendu.shockwave", 1);

    BreakTide(Definition definition) { super(definition); }
    @Override public List<AbilityDamageFormula> damageFormulas() { return List.of(DAMAGE, WAVE); }
    @Override public int commitWindupTicks() { return WINDUP_TICKS; }
    @Override public boolean canRelease(Cast c) { return super.canRelease(c) && c.data.getBuff("g1_root") <= 0; }

    @Override void preview(Cast c, Vec3 heading) {
        boolean empowered = CenduTideCrests.empowered(c);
        double total = DASH_RANGE + (empowered ? SHOCKWAVE_RANGE : THRUST_RANGE);
        var from = c.player.position().add(0, .12, 0);
        AbilityVisuals.emit(c, BEAM,
                from, SpearCombat.limit(c, from, from.add(heading.scale(total)), 0, false), empowered ? .28 : .18,
                CenduVfx.LOCKED, 3, false);
    }

    @Override public void release(Cast c) {
        c.offensiveAction();
        AbilityVisuals.cancelSkill(c);
        Vec3 heading = heading(c);
        boolean empowered = CenduTideCrests.consumeFull(c);
        CenduAudio.play(c.player,"rush",.62f,false);
        c.actionGroundDash(heading.scale(DASH_RANGE), DASH_TICKS, false, true, target -> {
            var heroes = new java.util.LinkedHashMap<java.util.UUID,LivingEntity>();
            Vec3 origin = c.player.getEyePosition().add(0, -.12, 0);
            double reach = empowered ? origin.distanceTo(SpearCombat.limit(c, origin,
                    origin.add(heading.scale(SHOCKWAVE_RANGE)), SHOCKWAVE_RADIUS, true)) : 0;
            SpearCombat.thrust(c, heading, THRUST_RANGE, DAMAGE, true, hit -> {
                if (SpearCombat.hit(c, hit, DAMAGE, true) && c.hero(hit.target())) {
                    heroes.put(hit.target().getUUID(), hit.target());
                }
            }, target);
            if (empowered) {
                Vec3 from = c.player.getEyePosition().add(0, -.12, 0);
                Vec3 waveEnd = SpearCombat.pierceLine(c, from, heading, reach, SHOCKWAVE_RADIUS, hit -> {
                    if (c.damage(hit.target(), WAVE.value(c), WAVE.kind(), false)) {
                        CenduTideCrests.applyArmorShred(c.player, hit.target());
                        CenduVfx.impact(c, hit.target(), hit.point(), true);
                        if (c.hero(hit.target())) {
                            heroes.put(hit.target().getUUID(), hit.target());
                        }
                    }
                });
                CenduVfx.crestWave(c, from, waveEnd, SHOCKWAVE_RADIUS);
                if (!heroes.isEmpty()) {
                    float ratio = heroes.size() >= 3 ? THREE_REFUND : heroes.size() == 2 ? TWO_REFUND : Q_COOLDOWN_REFUND;
                    CenduTideCrests.refundQCooldown(c.player, ratio);
                    CenduTideCrests.flurry(c);
                }
            }
            if (!heroes.isEmpty()) CenduTideCrests.onTipHit(c, heroes.values().iterator().next(), !empowered, 1);
        });
    }
}
