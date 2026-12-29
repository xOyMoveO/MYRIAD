package com.myriad.character.skills.hanze;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.ability.StaffHandCues;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModSounds;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import static com.myriad.character.ability.AbilityVfxGeometry.PILLAR;
import static com.myriad.combat.DamageCalc.Kind.*;

/** U-A: 千里冰封 — 5s (100t) 7b blizzard adding +1 Frost per 20t pulse; recast after 1.5s (30t) or on expiry to shatter all Brittle enemies & walls inside with 45% overlap decay. */
public final class FrozenExpanseSkill extends AbilitySkill {
    public static final int DURATION_TICKS = 100, PULSE_TICKS = 20, RECAST_DELAY_TICKS = 30, SLOW_TICKS = 20;
    public static final double POINT_RANGE = 14, RADIUS = 7;
    public static final float SLOW = .35f;
    public static final String RECAST_BUFF = "g2_hanze_ua_recast";

    private static final AbilityDamageFormula DAMAGE =
            AbilityDamageFormula.spellPower(MAGIC, 48, 26, .24f)
                    .segment("skill.myriad.damage.segment.pulse", DURATION_TICKS / PULSE_TICKS);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    @Override public Map<String, Number> descriptionFields(int rank) {
        return Map.of(
                "point_range", POINT_RANGE,
                "radius", RADIUS,
                "duration", DURATION_TICKS / 20.0,
                "recast_delay", RECAST_DELAY_TICKS / 20.0,
                "slow_pct", SLOW * 100,
                "overlap_pct", FrostShatter.UA_OVERLAP_SCALE * 100);
    }

    public FrozenExpanseSkill(Definition definition) {
        super(definition);
    }

    @Override public boolean needsPoint() { return true; }

    @Override public double pointRange(Cast c) { return POINT_RANGE; }

    @Override public double previewRadius(Cast c) { return RADIUS; }

    @Override public boolean recastWhileMoving() { return true; }

    @Override public boolean recastWhileRooted() { return true; }

    @Override public boolean recastAvailable(Cast c) {
        var m = c.memory();
        return m.until > c.now() && c.now() >= m.last;
    }

    @Override public void recast(Cast c) {
        c.offensiveAction();
        WeaponPosePayload.play(c.player, Move.RECAST_LIFT, 12);
        FrostShatter.resolveBlast(() -> shatterExpanse(c, c.memory().count));
    }

    @Override public void selectionPose(Cast c, boolean active) {
        StaffHandCues.select(c, active);
        WeaponPosePayload.play(c.player, active ? Move.FOLLOW_READY : Move.RELAX, 12);
    }

    @Override public void release(Cast c) {
        c.offensiveAction();
        StaffHandCues.release(c);
        WeaponPosePayload.play(c.player, Move.IAI_SWEEP, 14);
        Vec3 at = c.point;
        var m = c.memory();
        int token = ++m.count;
        m.point = at;
        m.last = c.now() + RECAST_DELAY_TICKS;
        m.until = c.now() + DURATION_TICKS;
        c.buff(RECAST_BUFF, 0);

        float pulseDmg = DAMAGE.value(c);
        c.whileActive(DURATION_TICKS, age -> {
            if (m.count != token || m.until <= 0) return false;
            if (age == RECAST_DELAY_TICKS) {
                c.buff(RECAST_BUFF, DURATION_TICKS - RECAST_DELAY_TICKS);
                if (c.player.connection != null) PlayerDataProvider.syncToClient(c.player);
            }
            boolean pulse = age > 0 && age % PULSE_TICKS == 0;
            if (!pulse && age < DURATION_TICKS) return true;
            // Keep the last pulse and terminal shatter in one hit, without carrying resets to the next pulse.
            FrostShatter.resolveBlast(() -> {
                if (pulse) {
                    c.pulse(at, RADIUS, pulseDmg, DAMAGE.kind());
                    for (var t : c.enemies(at, RADIUS)) {
                        if (!FrostShatter.currentTarget(c, t)) continue;
                        c.slow(t, SLOW, SLOW_TICKS);
                        FrostShatter.addStacks(c, t, 1);
                    }
                    spawnPulsePillar(c, at, age / PULSE_TICKS);
                }
                if (age >= DURATION_TICKS) shatterExpanse(c, token);
            });
            return age < DURATION_TICKS;
        }, () -> {
            if (m.count == token && m.until > 0) {
                m.until = 0;
                m.point = null;
                c.buff(RECAST_BUFF, 0);
                AbilityVisuals.cancelSkill(c);
            }
        });
    }

    private static void shatterExpanse(Cast c, int expectedToken) {
        var m = c.memory();
        if (m.count != expectedToken || m.until <= 0 || m.point == null) return;
        Vec3 at = m.point;
        m.until = 0;
        m.point = null;
        m.count++;
        c.buff(RECAST_BUFF, 0);
        if (c.player.connection != null) PlayerDataProvider.syncToClient(c.player);

        // Retire the remaining blizzard perimeter before emitting the final detonation bursts.
        AbilityVisuals.cancelSkill(c);

        Map<UUID, Integer> overlapCounts = new HashMap<>();
        List<IceBarriers.Barrier> barriers = IceBarriers.overlapping(c.player, at, RADIUS);
        boolean detonated = !barriers.isEmpty();
        for (var b : barriers) {
            IceBarriers.shatter(c, b, b.center.subtract(at), false, 0f, overlapCounts, false);
        }
        detonated |= FrostShatter.shatterArea(c, c.enemies(at, RADIUS), overlapCounts);
        AbilityVisuals.burst(c, at, RADIUS);
        AbilityVisuals.seal(c, at, RADIUS, false);
        if (detonated) {
            WeaponPosePayload.play(c.player, Move.MARK_TICK, 3);
            c.player.level().playSound(null, at.x, at.y + 0.8, at.z,
                    ModSounds.HANZE_ABSOLUTE_ZERO_BURST.get(), SoundSource.PLAYERS, 0.9f, 0.88f);
        }
    }

    private static void spawnPulsePillar(Cast c, Vec3 at, int i) {
        Vec3 outward = new Vec3(Math.cos(i * 2), 0, Math.sin(i * 2));
        Vec3 position = at.add(outward.scale(3));
        var level = c.player.level();
        if (!level.hasChunkAt(BlockPos.containing(position))) return;
        var floor = level.clip(new ClipContext(position.add(0, 1.25, 0), position.add(0, -2.5, 0),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, c.player));
        if (floor.getType() != HitResult.Type.BLOCK || floor.getDirection() != Direction.UP) return;
        Vec3 foot = floor.getLocation().add(0, .055, 0);
        AbilityVisuals.emit(c, PILLAR, foot, foot.add(outward).add(0, 2.7, 0), .75, 0, 14, false);
    }

    @Override public void present(Cast c) {
        AbilityVisuals.field(c, c.point, RADIUS, DURATION_TICKS);
    }
}
