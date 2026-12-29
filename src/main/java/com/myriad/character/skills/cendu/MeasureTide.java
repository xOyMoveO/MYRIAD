package com.myriad.character.skills.cendu;

import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import java.util.List;

public final class MeasureTide extends CenduSkill {
    public static final String ID = "cendu_measure_tide";
    public static final double RANGE = 7.0, MAX_RANGE = 11.0, TIP_START = 4.0, WAVE_RADIUS = 0.65;
    public static final double PERFECT_START = 4.0, PERFECT_END = 6.0, WAVE_RANGE = 8.0;
    public static final int HOLD_TICKS = 30;
    public static final float WALK = .85f, MAX_CHARGE_DAMAGE_SCALE = 1.60f;
    public static final int WINDUP_TICKS = 4, FULL_SLOW_TICKS = 24;
    public static final float FULL_SLOW = 0.40f;
    private static final AbilityDamageFormula SHAFT = AbilityDamageFormula.bonusPhysical(75, 20, .35f)
            .segment("damage.myriad.cendu.shaft", 1);
    private static final AbilityDamageFormula TIP = SHAFT.scaled(1.4f).segment("damage.myriad.cendu.tip", 1);
    private static final AbilityDamageFormula CREST_WAVE = SHAFT.scaled(0.45f)
            .segment("damage.myriad.cendu.tide_wave", 1);

    MeasureTide(Definition definition) { super(definition); }

    @Override public List<AbilityDamageFormula> damageFormulas() { return List.of(SHAFT, TIP, CREST_WAVE); }
    @Override public int commitWindupTicks() { return WINDUP_TICKS; }
    @Override public int commitWindupTicks(ServerPlayer player) {
        if (CenduTideCrests.hasTipWindow(player)) return 0;
        return PlayerDataProvider.get(player).getBuff("g1_cendu_pursuit") > 0
                ? CloseCrossing.PURSUIT_WINDUP : WINDUP_TICKS;
    }
    private static final java.util.Map<ServerPlayer,Integer> pressing=new java.util.WeakHashMap<>();

    public static void input(ServerPlayer p,com.myriad.network.payload.TideInputPayload input) {
        if (!CenduRework.holdsSpear(p)) return;
        var data = PlayerDataProvider.get(p);
        if (!(FirstGroupSkills.resolve(CharacterType.CENDU, CharacterType.SLOT_E, data.getSkillLevels()) instanceof MeasureTide)) return;
        var c=com.myriad.character.ability.AbilityRuntime.context(p,FirstGroupSkills.node(CenduRework.ID,5));
        switch(input.edge()) {
            case PRESS -> {
                var serial = c.memory("last_press");
                if (serial.until != 0 && input.gesture() - serial.count <= 0) return;
                serial.until = 1;
                serial.count = input.gesture();
                pressing.put(p,input.gesture());
                try { com.myriad.character.SkillSystem.cast(p,CharacterType.SLOT_E); }
                finally { pressing.remove(p); }
            }
            case RELEASE, CANCEL -> {
                if (input.edge()==com.myriad.network.payload.TideInputPayload.Edge.CANCEL
                        && c.memory("last_press").count == input.gesture()) c.discardFollowUp();
                if (!ID.equals(com.myriad.character.ability.AbilityRuntime.preparingSkill(p))
                        || c.memory("input").count!=input.gesture() || c.memory("input").until==0) return;
                c.memory("input").until=0;
                if (input.edge()==com.myriad.network.payload.TideInputPayload.Edge.CANCEL)
                    com.myriad.character.ability.AbilityRuntime.cancel(p);
                else c.memory().point=p.getLookAngle();
            }
        }
    }

    public static int duration(Cast c,int minimum) {
        if (c.memory("yield_buffered").count>0) minimum=Math.min(minimum,YieldShore.FOLLOW_TICKS);
        c.memory("input").distance=minimum;
        return c.memory("input").until!=0 ? HOLD_TICKS : minimum;
    }
    public static void recordCharge(Cast c, double elapsed) {
        c.memory("charge").distance = elapsed;
    }
    public static boolean released(Cast c,double elapsed) {
        recordCharge(c, elapsed);
        return c.memory("input").until==0 && elapsed>=c.memory("input").distance;
    }
    public static double chargeRatio(Cast c) {
        if (c.memory("input").last == 0) return 0.0;
        double min = Math.max(0.0, c.memory("input").distance);
        double elapsed = c.memory("charge").distance;
        return Math.clamp((elapsed - min) / Math.max(1.0, HOLD_TICKS - min), 0.0, 1.0);
    }
    public static double currentRange(Cast c) {
        return currentRange(chargeRatio(c));
    }
    public static double currentRange(double ratio) {
        return RANGE + (MAX_RANGE - RANGE) * Math.clamp(ratio, 0.0, 1.0);
    }
    public static float chargeDamageScale(double ratio) {
        return 1.0f + (MAX_CHARGE_DAMAGE_SCALE - 1.0f) * (float) Math.clamp(ratio, 0.0, 1.0);
    }

    @Override public float windupWalkFactor(Cast c) { return WALK; }
    @Override public void preparing(Cast c) {
        CenduTideCrests.lock(c);
        var input=c.memory("input");
        input.count=pressing.getOrDefault(c.player,0);
        input.until=pressing.containsKey(c.player) ? 1 : 0;
        input.last=input.until;
        c.memory("charge").distance = 0;
        c.memory().point = c.player.getLookAngle();
        c.memory("yield_buffered").count = c.chainedFrom(YieldShore.ID) ? 1 : 0;
        CenduVfx.charge(c, c.memory().point, .21, 5);
    }
    @Override public boolean bufferDuringMotion(Cast c) {
        return canRelease(c) && (c.bufferFromGroundMotion(YieldShore.ID, YieldShore.BUFFER_TICKS)
                || c.bufferFromGroundMotion(SidestepThrust.ID, YieldShore.BUFFER_TICKS));
    }

    private static int zonePriority(TideRange.Zone zone) {
        if (zone == null) return 0;
        return switch (zone) {
            case PERFECT -> 4;
            case TIP -> 3;
            case SHAFT -> 2;
            case NORMAL -> 1;
            case MISS -> 0;
        };
    }

    @Override public void release(Cast c) {
        c.offensiveAction();
        AbilityVisuals.cancelSkill(c);
        Vec3 aim = c.memory("input").until!=0 ? c.player.getLookAngle() : c.memory().point;
        double ratio = chargeRatio(c);
        double range = currentRange(ratio);
        float chargeScale = chargeDamageScale(ratio);
        c.memory("input").until=0;
        c.memory("input").last=0;
        c.memory("charge").distance=0;
        c.buff("g1_cendu_pursuit", 0);
        boolean tipWindow = CenduTideCrests.consumeTipWindow(c.player);
        boolean fullCrest = CenduTideCrests.consumeFull(c);
        boolean fullTip = tipWindow || fullCrest;
        boolean yieldBuffered = c.memory("yield_buffered").count > 0;
        c.memory("yield_buffered").count = 0;

        var origin=c.player.getEyePosition().add(0,-.12,0);
        double desiredWave = Math.max(WAVE_RANGE, range + 1.0);
        double waveReach=fullCrest ? origin.distanceTo(SpearCombat.limit(c,origin,
                origin.add(aim.scale(desiredWave)),WAVE_RADIUS,true)) : 0;

        LivingEntity[] bestHero = {null};
        TideRange.Zone[] bestZone = {null};
        SpearCombat.pierceSpear(c, aim, range, hit -> {
            var zone=TideRange.thrust(hit.distance(),range,fullTip);
            if (zone == TideRange.Zone.MISS) return;
            boolean tip=zone==TideRange.Zone.TIP || zone==TideRange.Zone.PERFECT;
            var formula = tip ? TIP : SHAFT;
            float damage = formula.value(c) * chargeScale;
            if (!SpearCombat.hit(c, hit, damage, formula.kind(), zone) || !c.hero(hit.target())) return;
            if (zonePriority(zone) > zonePriority(bestZone[0])) {
                bestZone[0] = zone;
                bestHero[0] = hit.target();
            }
        });
        if (bestHero[0] != null) {
            if (bestZone[0] == TideRange.Zone.PERFECT || bestZone[0] == TideRange.Zone.TIP) {
                CenduTideCrests.onTipHit(c, bestHero[0], !fullCrest,
                        yieldBuffered ? YieldShore.FOLLOW_GAIN : 1, bestZone[0] == TideRange.Zone.PERFECT);
            } else if (bestZone[0] == TideRange.Zone.SHAFT) {
                CenduTideCrests.onShaftHit(c, bestHero[0], !fullCrest);
            }
        }

        if (fullCrest) {
            Vec3 from = c.player.getEyePosition().add(0, -.12, 0);
            Vec3 waveEnd = SpearCombat.pierceLine(c, from, aim, waveReach, WAVE_RADIUS, hit -> {
                if (c.damage(hit.target(), CREST_WAVE.value(c) * chargeScale, CREST_WAVE.kind(), false)) {
                    c.slow(hit.target(), FULL_SLOW, FULL_SLOW_TICKS);
                    CenduVfx.impact(c, hit.target(), hit.point(), true);
                }
            });
            CenduVfx.crestWave(c, from, waveEnd, .28);
        }
    }

    @Override public void windupPose(Cast c, boolean winding) {
        if (!winding) { AbilityVisuals.cancelSkill(c); return; }
        if (c.memory("input").until!=0) c.memory().point=c.player.getLookAngle();
        if (c.memory("input").last!=0) c.memory("charge").distance = c.windupProgress() * HOLD_TICKS;
        double range = currentRange(c);
        var from=c.player.getEyePosition().add(0,-.12,0);
        var end=SpearCombat.limit(c,from,from.add(c.memory().point.scale(range)),.4,false);
        AbilityVisuals.emit(c,com.myriad.character.ability.AbilityVfxGeometry.BEAM,from,end,.04,CenduVfx.PREVIEW,2,true);
    }
}
