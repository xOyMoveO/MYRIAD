package com.myriad.character.skills.hanze;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.ability.StaffHandCues;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import java.util.List;
import java.util.Map;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import static com.myriad.character.ability.AbilityVfxGeometry.PILLAR;
import static com.myriad.combat.DamageCalc.Kind.*;

/** E-A: 绝对零度 — 17t windup point nuke that directly Brittle-freezes enemies & expands from 4.5 to 6.0b when shattering own IceBarrier. */
public final class AbsoluteZeroSkill extends AbilitySkill {
    public static final int WINDUP_TICKS = 17, ROOT_TICKS = FrostShatter.FREEZE_ROOT_TICKS;
    public static final double POINT_RANGE = 14, RADIUS = 4.5, EXPANDED_RADIUS = 6.0;

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.spellPower(MAGIC, 115, 30, .68f);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "charge", WINDUP_TICKS / 20.0,
                "point_range", POINT_RANGE,
                "radius", RADIUS,
                "expanded_radius", EXPANDED_RADIUS,
                "root", ROOT_TICKS / 20.0);
    }

    public AbsoluteZeroSkill(Definition definition) {
        super(definition);
    }

    @Override public boolean needsPoint() { return true; }

    @Override public double pointRange(Cast c) { return POINT_RANGE; }

    @Override public double previewRadius(Cast c) { return RADIUS; }

    @Override public void selectionPose(Cast c, boolean active) {
        StaffHandCues.select(c, active);
        WeaponPosePayload.play(c.player, active ? Move.MOON_READY : Move.RELAX, 12);
    }

    /** Returns the active windup blast radius (4.5 base, 6.0 when overlapping own barrier), or 0 if not winding up. */
    public static double activeWarningRadius(ServerPlayer owner) {
        Cast winding = AbilityRuntime.winding(owner);
        if (winding == null || !"g2_hanze_ma".equals(winding.skill.getId()) || winding.point == null) {
            return 0.0;
        }
        return blastRadius(IceBarriers.overlapping(owner, winding.point, RADIUS));
    }

    private static double blastRadius(List<IceBarriers.Barrier> barriers) {
        return barriers.isEmpty() ? RADIUS : EXPANDED_RADIUS;
    }

    @Override public void windupPose(Cast c, boolean active) {
        StaffHandCues.charge(c, active);
        WeaponPosePayload.windup(c, Move.IAI_GUARD, WINDUP_TICKS, active);
        if (!active) {
            endWarning(c);
            return;
        }
        // The runtime calls this on every windup tick, including during local slow time.
        var warning = c.memory("zeroWarning");
        double radius = blastRadius(IceBarriers.overlapping(c.player, c.point, RADIUS));
        if (warning.count != 0 && warning.distance != radius) endWarning(c);
        if (warning.count == 0) {
            warning.count = c.newVisualInstance();
            warning.distance = radius;
        } else if (c.now() - warning.last < 2) {
            return;
        }
        warning.last = c.now();
        double fill = Math.clamp(c.windupProgress(), 0.03, 1.0);
        AbilityVisuals.groundSeal(c, c.point, RADIUS, 359, 4, warning.count);
        AbilityVisuals.groundSeal(c, c.point.add(0, 0.015, 0), RADIUS * fill, 359, 4, warning.count);
        if (radius == EXPANDED_RADIUS) {
            AbilityVisuals.groundSeal(c, c.point.add(0, 0.01, 0), radius,
                    IceBarrierVfxGeometry.ANGLE_EXPANDED_WARNING, 4, warning.count);
        }
    }

    private static void endWarning(Cast c) {
        var warning = c.memory("zeroWarning");
        if (warning.count != 0) AbilityVisuals.finishFlight(c, warning.count);
        warning.count = 0;
    }

    @Override public void release(Cast c) {
        Vec3 at = c.point;
        if (at == null) return;
        c.windup(WINDUP_TICKS, 0, () -> FrostShatter.resolveBlast(() -> {
            c.offensiveAction();
            endWarning(c);
            StaffHandCues.release(c);
            WeaponPosePayload.play(c.player, Move.FINAL, 13);
            List<IceBarriers.Barrier> barriers = IceBarriers.overlapping(c.player, at, RADIUS);
            double blastRadius = blastRadius(barriers);
            for (var b : barriers) {
                IceBarriers.shatter(c, b, b.center.subtract(at), false, 0f, null);
            }
            float dmg = DAMAGE.value(c);
            List<LivingEntity> targets = c.enemies(at, blastRadius);
            // Resolve all shatters before the direct freeze. Neither a splash that adds
            // the third Frost stack nor this cast's own freeze may spawn another blast.
            FrostShatter.shatterAbsoluteZero(c, targets);
            for (var t : targets) {
                if (!FrostShatter.currentTarget(c, t)) continue;
                c.damage(t, dmg, DAMAGE.kind());
                FrostShatter.directBrittleFreeze(c, t);
            }
            if (!targets.isEmpty() || !barriers.isEmpty()) {
                WeaponPosePayload.play(c.player, Move.MARK_TICK, 3);
            }
            AbilityVisuals.burst(c, at, blastRadius);
            AbilityVisuals.seal(c, at, blastRadius, false);
            Vec3 heading = c.forward(1).multiply(1, 0, 1).normalize();
            AbilityVisuals.emit(c, PILLAR, at, at.add(heading).add(0, 3, 0), .75, 0, 13, false);
        }));
    }
}
