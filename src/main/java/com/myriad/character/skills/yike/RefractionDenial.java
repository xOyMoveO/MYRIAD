package com.myriad.character.skills.yike;

import com.myriad.character.ability.*;
import com.myriad.combat.DamageCalc;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import java.util.List;
import java.util.Map;
import net.minecraft.world.phys.Vec3;

/** 折光棱镜（W）：14 格内选点无缝布镜，支持炮台与蓄势 Q 无卡顿协同。 */
public final class RefractionDenial extends AbilitySkill {
    public static final double RANGE = 14;
    public static final float BLAST_RADIUS = 2.2f;
    public static final float MOVEMENT_SLOW = 0.25f;
    public static final int SLOW_TICKS = 24;

    private static final AbilityDamageFormula DAMAGE = AbilityDamageFormula.spellPower(DamageCalc.Kind.MAGIC, 50, 16, .25f);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    public RefractionDenial(Definition d) { super(d); }

    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of("range_blocks", RANGE,
                "blast_radius_blocks", BLAST_RADIUS,
                "slow_percent", MOVEMENT_SLOW * 100,
                "slow_seconds", SLOW_TICKS / 20.0,
                "max_prisms", RefractionPrisms.MAX_PRISMS,
                "prism_lifetime_seconds", RefractionPrisms.LIFETIME_TICKS / 20.0,
                "prism_break_hits", RefractionPrisms.MAX_HITS);
    }

    @Override public int inputRecoveryTicks() { return 0; }
    @Override public boolean skipsInputRecovery() { return true; }
    @Override public boolean needsPoint() { return true; }
    @Override public double pointRange(AbilityRuntime.Cast c) { return RANGE; }
    @Override public double previewRadius(AbilityRuntime.Cast c) { return BLAST_RADIUS; }
    @Override public boolean castsDuringWindup(AbilityRuntime.Cast c) {
        return AbilityRuntime.preparingSkill(c.player).equals("yike_rainbow_shell");
    }
    @Override public boolean canRelease(AbilityRuntime.Cast c) { return !PrismaticBeam.active(c.player); }
    @Override public boolean hasOwnCastSound() { return true; }

    @Override public void release(AbilityRuntime.Cast c) {
        c.offensiveAction();
        Vec3 at = c.point.add(0, 0.06, 0);
        RefractionPrisms.spawn(c, c.point, c.player.getLookAngle());
        WeaponPosePayload.play(c.player, Move.DENIAL, 7);
        for (var target : YikeGeometry.sphere(c, at, BLAST_RADIUS)) {
            c.damage(target, DAMAGE.value(c), DamageCalc.Kind.MAGIC);
            c.slow(target, MOVEMENT_SLOW, SLOW_TICKS);
        }
        RefractionPrisms.onSkillArea(c, at, BLAST_RADIUS);
        com.myriad.character.skills.rivet.RivetBarricades.onSkillArea(c, at, at, BLAST_RADIUS);
        YikeVfx.event(c, "denial_burst", at, at, BLAST_RADIUS, 9);
        YikeAudio.play(c.player, "impact", at, 0.65f, 1.15f);
    }
}
