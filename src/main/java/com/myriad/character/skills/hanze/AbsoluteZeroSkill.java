package com.myriad.character.skills.hanze;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.ability.StaffHandCues;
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
    }

    /** Returns the active windup blast radius (4.5 base, 6.0 when overlapping own barrier), or 0 if not winding up. */
    public static double activeWarningRadius(ServerPlayer owner) {
        Cast winding = AbilityRuntime.winding(owner);
        if (winding == null || !"g2_hanze_ma".equals(winding.skill.getId()) || winding.point == null) {
            return 0.0;
        }
        return IceBarriers.overlapping(owner, winding.point, RADIUS).isEmpty() ? RADIUS : EXPANDED_RADIUS;
    }

    @Override public void windupPose(Cast c, boolean active) {
        StaffHandCues.charge(c, active);
        if (!active) {
            AbilityVisuals.cancelSkill(c);
        }
    }

    @Override public void release(Cast c) {
        Vec3 at = c.point;
        if (at == null) return;
        c.windup(WINDUP_TICKS, 0, () -> {
            StaffHandCues.release(c);
            List<IceBarriers.Barrier> barriers = IceBarriers.overlapping(c.player, at, RADIUS);
            double blastRadius = barriers.isEmpty() ? RADIUS : EXPANDED_RADIUS;
            for (var b : barriers) {
                IceBarriers.shatter(c, b, b.center.subtract(at), false, 0f, null);
            }
            float dmg = DAMAGE.value(c);
            List<LivingEntity> targets = c.enemies(at, blastRadius);
            for (var t : targets) {
                FrostShatter.shatterBrittle(c, t);
                c.damage(t, dmg, DAMAGE.kind());
                FrostShatter.directBrittleFreeze(c, t);
            }
            AbilityVisuals.burst(c, at, blastRadius);
            AbilityVisuals.seal(c, at, blastRadius, false);
            Vec3 heading = c.forward(1).multiply(1, 0, 1).normalize();
            AbilityVisuals.emit(c, PILLAR, at, at.add(heading).add(0, 3, 0), .75, 0, 13, false);
        });
    }

    @Override public void present(Cast c) {
        Vec3 at = c.point;
        if (at == null) return;
        int warningInstance = c.newVisualInstance();
        boolean[] wasExpanded = {emitWarningFrame(c, at, 0f, warningInstance, false)};
        c.whileActive(WINDUP_TICKS + 40, age -> {
            if (!AbilityRuntime.valid(c.player) || !AbilityRuntime.channeling(c.player)) return false;
            Cast winding = AbilityRuntime.winding(c.player);
            if (winding == null || !"g2_hanze_ma".equals(winding.skill.getId())) return false;
            boolean expanded = !IceBarriers.overlapping(c.player, at, RADIUS).isEmpty();
            if (age % 2 == 0 || expanded != wasExpanded[0]) {
                wasExpanded[0] = emitWarningFrame(c, at, winding.windupProgress(), warningInstance, wasExpanded[0]);
            }
            return true;
        }, () -> {
            Cast winding = AbilityRuntime.winding(c.player);
            if (winding != null && "g2_hanze_ma".equals(winding.skill.getId())) {
                AbilityVisuals.cancelSkill(c);
            }
        });
    }

    private static boolean emitWarningFrame(Cast c, Vec3 at, float progress, int instance, boolean wasExpanded) {
        boolean expanded = !IceBarriers.overlapping(c.player, at, RADIUS).isEmpty();
        if (wasExpanded && !expanded) {
            // Synchronously revoke the stale 6.0b rim as soon as the covered barrier disappears.
            AbilityVisuals.cancelSkill(c);
        }
        double fill = Math.clamp(progress, 0.03, 1.0);
        AbilityVisuals.groundSeal(c, at, RADIUS, 359, 4, instance);
        AbilityVisuals.groundSeal(c, at.add(0, 0.015, 0), RADIUS * fill, 359, 4, instance);
        if (expanded) {
            AbilityVisuals.groundSeal(c, at.add(0, 0.01, 0), EXPANDED_RADIUS,
                    IceBarrierVfxGeometry.ANGLE_EXPANDED_WARNING, 4, instance);
        }
        return expanded;
    }
}
