package com.myriad.character.skills.qingluo;

import com.myriad.character.ability.*;
import com.myriad.character.ability.AbilityRuntime.Cast;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * 主要 A E-A：护心丹阵（温室双苞护盾阵）
 * 开阵给全额护盾，后续每秒按比例刷新，保留更强的同源余盾。
 * 阵内灵苞成长速度翻倍且免疫敌方踩踏。
 */
public final class HeartPillArraySkill extends AbilitySkill {
    private static final SupportAmount SHIELD = new SupportAmount(SupportEffect.SHIELD, SupportScaling.TOTAL_SPELL, 46f, 9f, 0.13f);
    public static final double RANGE = 14.0;
    public static final double RADIUS = 4.5;
    public static final int DURATION_TICKS = 80;
    public static final int SHIELD_TICKS = 25;
    public static final int REFRESH_INTERVAL = 20;
    public static final float REFRESH_RATIO = .22f;
    public static final double BUD_EDGE_OFFSET = 3.5;
    private static final double BUD_CLEARANCE = .35;
    private static final double PLACEMENT_STEP = .25;

    @Override public java.util.List<SupportAmount> supportAmounts() { return java.util.List.of(SHIELD); }
    @Override public java.util.Map<String, Number> descriptionFields(int rank) {
        return java.util.Map.of("refresh_pct", Math.round(100 * REFRESH_RATIO), "radius", RADIUS);
    }

    public HeartPillArraySkill(Definition definition) { super(definition); }

    @Override public boolean needsPoint() { return true; }
    @Override public double pointRange(Cast c) { return RANGE; }
    @Override public double previewRadius(Cast c) { return RADIUS; }
    @Override public void selectionPose(Cast c, boolean active) {
        StaffHandCues.select(c, active);
        com.myriad.network.payload.WeaponPosePayload.play(c.player,
                active ? com.myriad.network.payload.WeaponPosePayload.Move.LINE_READY
                        : com.myriad.network.payload.WeaponPosePayload.Move.RELAX,
                active ? 8 : 3);
    }

    @Override
    public void release(Cast c) {
        var array = c.memory("array");
        if (array.count != 0 && c.now() < array.until) AbilityVisuals.finishFlight(c, array.count);
        int instance = c.newVisualInstance();
        array.count = instance;
        array.until = c.now() + DURATION_TICKS;
        StaffHandCues.release(c);
        com.myriad.network.payload.WeaponPosePayload.play(c.player,
                com.myriad.network.payload.WeaponPosePayload.Move.IAI_RISE, 13);
        com.myriad.network.payload.WeaponPosePayload.play(c.player,
                com.myriad.network.payload.WeaponPosePayload.Move.MARK_TICK, 4);
        Vec3 at = c.point;
        SpiritBuds.registerArray(c.player, at, RADIUS, DURATION_TICKS);
        Vec3 fwd = c.forward(1);
        Vec3 side = new Vec3(-fwd.z, 0, fwd.x);
        if (side.lengthSqr() < 1e-4) side = new Vec3(1, 0, 0);
        else side = side.normalize();
        Vec3 origin = plantingOrigin(c);
        Vec3 left = budPosition(c, origin, side);
        Vec3 right = budPosition(c, origin, side.scale(-1));
        if (left.equals(right)) {
            // In a tight corner both sides can close immediately. Use the open axis instead.
            left = budPosition(c, origin, fwd);
            right = budPosition(c, origin, fwd.scale(-1));
        }
        SpiritBuds.spawn(c.player, left, 0f);
        SpiritBuds.spawn(c.player, right, 0f);

        float opening = SHIELD.value(c);
        pulse(c, at, opening);
        // Replacing a field retires its pulses. Existing shields keep their own expiry.
        c.whileActive(DURATION_TICKS, age -> {
            if (array.count != instance) return false;
            if (age > 0 && age % REFRESH_INTERVAL == 0) pulse(c, at, opening * REFRESH_RATIO);
            return age < DURATION_TICKS;
        });
    }

    // A legal ground target can be closer to a wall than the bud's full width.
    private static Vec3 plantingOrigin(Cast c) {
        double[] offsets = {0, BUD_CLEARANCE, -BUD_CLEARANCE};
        for (double dx : offsets) for (double dz : offsets) {
            Vec3 near = c.point.add(dx, 0, dz);
            if (canPlant(c, near)) return near;
        }
        return c.point;
    }

    private static Vec3 budPosition(Cast c, Vec3 origin, Vec3 side) {
        // Walk outwards so a clear endpoint beyond a thin wall cannot bypass it.
        Vec3 offset = side.scale(BUD_EDGE_OFFSET);
        Vec3 target = c.point.add(offset);
        if (!origin.equals(c.point) && !canPlant(c, target)) target = origin.add(offset);
        Vec3 last = origin;
        int steps = (int) Math.ceil(origin.distanceTo(target) / PLACEMENT_STEP);
        for (int i = 1; i <= steps; i++) {
            Vec3 next = origin.lerp(target, (double) i / steps);
            if (!canPlant(c, next)) break;
            last = next;
        }
        return last;
    }

    private static boolean canPlant(Cast c, Vec3 pos) {
        if (!AbilityTargeting.supported(c.player, pos)) return false;
        AABB bud = new AABB(pos, pos.add(0, 1, 0)).inflate(BUD_CLEARANCE, 0, BUD_CLEARANCE);
        return c.player.level().noBlockCollision(null, bud, true);
    }

    @Override public void present(Cast c) {
        AbilityVisuals.fieldLayer(c, AbilityVfxGeometry.SEAL, c.point.add(0, .06, 0), c.point.add(c.forward(1)),
                RADIUS, 360, DURATION_TICKS, c.memory("array").count);
    }

    private static void pulse(Cast c, Vec3 at, float amount) {
        boolean shieldedSelf = false;
        for (var ally : c.allies(at, RADIUS)) {
            c.shield(ally, amount, SHIELD_TICKS);
            if (ally == c.player) shieldedSelf = true;
        }
        if (!shieldedSelf && c.player.isAlive() && c.player.position().distanceToSqr(at) <= RADIUS * RADIUS) {
            c.shield(c.player, amount, SHIELD_TICKS);
        }
        AbilityVisuals.burst(c, at, RADIUS);
    }
}
