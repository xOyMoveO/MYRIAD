package com.myriad.character.skills.keheng;

import com.myriad.character.ability.*;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** 常规二 W：错拍步 — 4.5 格冲刺并在起点留下缓时残圈；冲刺路径 1.8 格内擦过被己方缓时的敌方独立弹体触发窃时并重置普攻后摇。 */
public final class OffbeatStepSkill extends KehengSkill {
    public static final int FIELD_TICKS = 30, SHIELD_TICKS = 40, DASH_TICKS = 5;
    public static final double FIELD_RADIUS = 2, FIELD_RATE = .8, DASH_RANGE = 4.5, GRAZE_RADIUS = TimeTheft.GRAZE_RADIUS;
    private static final SupportAmount SHIELD = new SupportAmount(SupportEffect.SHIELD, SupportScaling.TOTAL_SPELL, 35, 12.5f, .15f);

    @Override public List<SupportAmount> supportAmounts() { return List.of(SHIELD); }

    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "dash_range", DASH_RANGE,
                "dash_time", DASH_TICKS / 20.0,
                "shield_time", SHIELD_TICKS / 20.0,
                "field_radius", FIELD_RADIUS,
                "field_time", FIELD_TICKS / 20.0,
                "field_rate", FIELD_RATE,
                "graze_radius", GRAZE_RADIUS,
                "w_refund", TimeTheft.W_COOLDOWN_REFUND_TICKS / 20.0,
                "q_refund", TimeTheft.Q_COOLDOWN_REFUND_TICKS / 20.0);
    }

    public OffbeatStepSkill(Definition d) { super(d); }

    @Override public void dashPose(AbilityRuntime.Cast c, DashPose phase, Vec3 direction) {
        var movement = c.memory("step_origin");
        if (phase == DashPose.START) {
            movement.point = c.player.position();
            WeaponPosePayload.travel(c, Move.STEP, 5, 0, direction);
        } else if (phase == DashPose.MOVING && movement.point != null) {
            float progress = (float) Math.clamp(c.player.position().subtract(movement.point).dot(direction) / 4.5, 0, 1);
            if (progress > 0) WeaponPosePayload.travel(c, Move.STEP, 5, progress, direction);
        } else if (phase == DashPose.CANCEL || phase == DashPose.FINISH) {
            movement.point = null;
            WeaponPosePayload.play(c.player, Move.RELAX, 3);
        }
    }

    @Override public boolean canRelease(AbilityRuntime.Cast c) { return c.data.getBuff("g1_root") == 0; }

    @Override public void release(AbilityRuntime.Cast c) {
        c.offensiveAction();
        KehengTimeFields.ground(c, c.player.position(), FIELD_RADIUS, 0, FIELD_TICKS, FIELD_RATE, 0, 0);
        c.shield(c.player, SHIELD.value(c), SHIELD_TICKS);
        KehengVisuals.watchShield(c, SHIELD_TICKS);
        Set<UUID> collisions = new HashSet<>();
        // The normal movement packet already carries the horizontal input direction; standing falls back to aim.
        var input = c.player.getLastClientMoveIntent().multiply(1, 0, 1);
        var direction = input.lengthSqr() > .001 ? input.normalize() : c.forward(1);
        c.actionDash(direction.scale(DASH_RANGE), DASH_TICKS, 0,
                (t, first) -> {},
                (from, to) -> grazeProjectiles(c, from, to, collisions),
                () -> {}, false, false);
    }

    private static void grazeProjectiles(AbilityRuntime.Cast c, Vec3 from, Vec3 to, Set<UUID> collisions) {
        long now = c.now();
        var slowed = KehengTimeFields.slowedEnemyProjectiles(c.player, now);
        if (slowed.isEmpty()) return;
        double bodyHeight = c.player.getBbHeight();
        double halfWidth = c.player.getBbWidth() / 2;
        double limitSqr = GRAZE_RADIUS * GRAZE_RADIUS;
        var localBody = new AABB(-halfWidth, 0, -halfWidth, halfWidth, bodyHeight, halfWidth);
        for (var proj : slowed) {
            Vec3 r0 = proj.prevPosition().subtract(from);
            Vec3 r1 = proj.position().subtract(to);
            if (localBody.contains(r0) || localBody.contains(r1) || localBody.clip(r0, r1).isPresent()) {
                collisions.add(proj.flightId());
            } else if (!collisions.contains(proj.flightId())
                    && distanceToRelativeBodySegmentSqr(r0, r1, bodyHeight) <= limitSqr) {
                TimeTheft.onProjectileGraze(c.player, proj.flightId(), proj.position(), proj.direction(), now);
            }
        }
    }

    private static double distanceToRelativeBodySegmentSqr(Vec3 r0, Vec3 r1, double height) {
        double dx = r1.x - r0.x;
        double dz = r1.z - r0.z;
        double lenSqr = dx * dx + dz * dz;
        if (lenSqr < 1E-8) return Double.POSITIVE_INFINITY;
        double t = -(r0.x * dx + r0.z * dz) / lenSqr;
        if (t < 0 || t > 1) return Double.POSITIVE_INFINITY;
        double cx = r0.x + dx * t;
        double cz = r0.z + dz * t;
        double ry = r0.y + (r1.y - r0.y) * t;
        double py = ry < 0 ? ry : ry > height ? ry - height : 0;
        return cx * cx + py * py + cz * cz;
    }
}
