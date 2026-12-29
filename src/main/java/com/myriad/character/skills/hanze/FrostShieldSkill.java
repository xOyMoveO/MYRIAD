package com.myriad.character.skills.hanze;

import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.ability.StaffHandCues;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import java.util.List;
import java.util.Map;
import net.minecraft.world.phys.Vec3;

/** W: 玄霜冰墙 — point-cast 5x3 geometric ice wall within 12b + self shield; enemies around wall slowed & +1 Frost. */
public final class FrostShieldSkill extends AbilitySkill {
    public static final int SHIELD_TICKS = 80, SLOW_TICKS = 30, WALL_TICKS = IceBarriers.WALL_LIFETIME_TICKS;
    public static final double POINT_RANGE = 12, RADIUS = 3, WALL_WIDTH = IceBarriers.WALL_WIDTH,
            WALL_HEIGHT = IceBarriers.WALL_HEIGHT;
    public static final float SLOW = .25f;

    private static final SupportAmount SHIELD =
            new SupportAmount(SupportEffect.SHIELD, SupportScaling.TOTAL_SPELL, 145, 48, .60f);

    @Override public List<SupportAmount> supportAmounts() {
        return List.of(SHIELD);
    }

    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "point_range", POINT_RANGE,
                "wall_width", WALL_WIDTH,
                "wall_height", WALL_HEIGHT,
                "wall_time", WALL_TICKS / 20.0,
                "shield_time", SHIELD_TICKS / 20.0,
                "radius", RADIUS,
                "slow_pct", SLOW * 100,
                "slow_time", SLOW_TICKS / 20.0);
    }

    public FrostShieldSkill(Definition definition) {
        super(definition);
    }

    @Override public boolean needsPoint() { return true; }

    @Override public double pointRange(Cast c) { return POINT_RANGE; }

    @Override public double previewRadius(Cast c) { return 2.5; }

    @Override public void selectionPose(Cast c, boolean active) {
        StaffHandCues.select(c, active);
        WeaponPosePayload.play(c.player, active ? Move.LINE_READY : Move.RELAX, 12);
    }

    @Override public void release(Cast c) {
        c.offensiveAction();
        StaffHandCues.release(c);
        WeaponPosePayload.play(c.player, Move.IAI_RISE, 12);
        Vec3 at = c.point != null ? c.point : c.player.position().add(c.forward(3.5));
        IceBarriers.spawnWall(c, at, c.forward(1));
        c.shield(c.player, SHIELD.value(c), SHIELD_TICKS);
        for (var t : c.enemies(at, RADIUS)) {
            c.slow(t, SLOW, SLOW_TICKS);
            FrostShatter.addStacks(c, t, 1);
        }
    }

    @Override public void present(Cast c) {
        Vec3 at = c.point != null ? c.point : c.player.position().add(c.forward(3.5));
        AbilityVisuals.seal(c, at, RADIUS, false);
    }
}
