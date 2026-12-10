package com.myriad.character.skills.cendu;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.ability.AbilityRuntime.Cast;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import java.util.List;

public final class MeasureTide extends CenduSkill {
    public static final String ID = "cendu_measure_tide";
    public static final double RANGE = 4.8, TIP_START = 3.4, WAVE_RADIUS = 0.65;
    public static final int WINDUP_TICKS = 4, FULL_SLOW_TICKS = 24;
    public static final float FULL_SLOW = 0.40f;
    private static final AbilityDamageFormula SHAFT = AbilityDamageFormula.bonusPhysical(75, 15, .30f)
            .segment("damage.myriad.cendu.shaft", 1);
    private static final AbilityDamageFormula TIP = SHAFT.scaled(1.4f).segment("damage.myriad.cendu.tip", 1);
    private static final AbilityDamageFormula CREST_WAVE = SHAFT.scaled(0.45f)
            .segment("damage.myriad.cendu.tide_wave", 1);

    MeasureTide(Definition definition) { super(definition); }

    @Override public List<AbilityDamageFormula> damageFormulas() { return List.of(SHAFT, TIP, CREST_WAVE); }
    @Override public int commitWindupTicks() { return WINDUP_TICKS; }
    @Override public int commitWindupTicks(ServerPlayer player) {
        return CenduTideCrests.hasTipWindow(player) ? 0 : WINDUP_TICKS;
    }
    @Override public void preparing(Cast c) {
        c.memory().point = c.player.getLookAngle();
        c.memory("yield_buffered").count = CenduTideCrests.consumeYieldFollowUp(c.player) ? 1 : 0;
        CenduVfx.charge(c, c.memory().point, .21, 5);
    }
    @Override public boolean bufferDuringMotion(Cast c) {
        if (!canRelease(c) || !c.bufferFromGroundMotion(YieldShore.ID, YieldShore.BUFFER_TICKS)) return false;
        CenduTideCrests.markYieldBuffered(c.player);
        return true;
    }

    @Override public void release(Cast c) {
        AbilityVisuals.cancelSkill(c);
        Vec3 aim = c.memory().point != null ? c.memory().point : c.player.getLookAngle();
        boolean tipWindow = CenduTideCrests.consumeTipWindow(c.player);
        boolean fullCrest = CenduTideCrests.consumeFull(c);
        boolean fullTip = tipWindow || fullCrest;
        boolean yieldBuffered = c.memory("yield_buffered").count > 0;
        c.memory("yield_buffered").count = 0;

        SpearCombat.thrust(c, aim, RANGE, SHAFT, true, hit -> {
            boolean tip = fullTip || hit.distance() >= TIP_START;
            if (!SpearCombat.hit(c, hit, tip ? TIP : SHAFT, tip) || !c.hero(hit.target())) return;
            if (tip) {
                CenduTideCrests.onTipHit(c, hit.target(), !fullCrest, yieldBuffered ? 2 : 1);
            } else {
                CenduTideCrests.onShaftHit(c, hit.target(), !fullCrest);
            }
        }, null);

        if (fullCrest) {
            Vec3 from = c.player.getEyePosition().add(0, -.12, 0);
            Vec3 waveEnd = SpearCombat.pierceLine(c, from, aim, RANGE, WAVE_RADIUS, hit -> {
                if (c.damage(hit.target(), CREST_WAVE.value(c), CREST_WAVE.kind(), false)) {
                    c.slow(hit.target(), FULL_SLOW, FULL_SLOW_TICKS);
                    CenduVfx.impact(c, hit.target(), hit.point(), true);
                }
            });
            CenduVfx.crestWave(c, from, waveEnd, .28);
        }
    }

    @Override public void windupPose(Cast c, boolean winding) {
        if (!winding) AbilityVisuals.cancelSkill(c);
    }
}
