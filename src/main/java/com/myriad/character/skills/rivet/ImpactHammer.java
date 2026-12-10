package com.myriad.character.skills.rivet;

import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.combat.BasicAttackSystem;
import com.myriad.combat.DamageCalc;
import com.myriad.player.ModShieldSystem;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import java.util.Comparator;
import java.util.List;

/** The broad hammer hits several enemies; only the nearest aim-line contact is pushed. */
public final class ImpactHammer extends RivetSkill {
    public static final int WALL_ROOT_TICKS = 10, ANCHOR_ROOT_TICKS = 16, WINDUP_TICKS = 6, SHOCKWAVE_SLOW_TICKS = 30;
    public static final double HIT_RANGE = 3, SHOCKWAVE_RADIUS = 3.0;
    public static final double PUSH_DISTANCE = 2, ANCHORED_PUSH_DISTANCE = 2.5, INERTIA_PUSH_DISTANCE = 3.5;
    public static final float SHOCKWAVE_SLOW = 0.35f;
    private static final AbilityDamageFormula DIRECT = AbilityDamageFormula.physicalFromSpell(75, 25, .50f, 5f / 14)
            .segment("skill.myriad.damage.direct_hit", 1);
    private static final AbilityDamageFormula WALL = AbilityDamageFormula.physicalFromSpell(29, 10, .20f, 1f / 7)
            .segment("skill.myriad.damage.wall_collision", 1);
    public static final AbilityDamageFormula SHOCKWAVE = AbilityDamageFormula.physicalFromSpell(45, 15, .30f, .25f)
            .segment("skill.myriad.damage.anchor_shockwave", 1);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DIRECT, WALL, SHOCKWAVE);
    }

    public ImpactHammer(Definition definition) { super(definition); }
    @Override public int commitWindupTicks() { return WINDUP_TICKS; }
    @Override public int commitWindupTicks(ServerPlayer player) { return RivetInertia.hasInertia(player) ? 0 : WINDUP_TICKS; }
    @Override public boolean canCastDuringMotion(AbilityRuntime.Cast c) { return RivetInertia.isTowing(c.player); }
    @Override public void preparing(AbilityRuntime.Cast c) { RivetVfx.hammerWindup(c); }
    @Override public void release(AbilityRuntime.Cast c) {
        boolean inertia = RivetInertia.hasInertia(c.player);
        boolean shieldCrush = RivetInertia.consumeShieldCrush(c.player);
        float extraWallDamage = shieldCrush ? ModShieldSystem.value(c.player) * RivetInertia.SHIELD_CRUSH_RATIO : 0f;
        var direction = c.forward(1);
        var targets = c.enemies(c.player.position(), 3.8).stream()
                .filter(t -> BasicAttackSystem.inMeleeArc(c.player.position(), direction, t.getBoundingBox(), HIT_RANGE,
                        Math.toRadians(55))).toList();
        var eye = c.player.getEyePosition();
        var rayEnd = eye.add(c.player.getLookAngle().scale(3.5));
        LivingEntity primary = targets.stream()
                .filter(t -> t.getBoundingBox().inflate(.35).clip(eye, rayEnd).isPresent())
                .min(Comparator.comparingDouble(t -> t.getBoundingBox().inflate(.35).clip(eye, rayEnd)
                        .orElse(rayEnd).distanceToSqr(eye))).orElse(null);
        boolean primaryHit = false;
        for (var target : targets) {
            boolean effective = c.damage(target, DIRECT.value(c), DamageCalc.Kind.PHYSICAL);
            if (target == primary) primaryHit = effective;
        }
        RivetVfx.hammer(c);
        if (primaryHit && primary != null && primary.isAlive()) {
            double baseDistance = inertia ? INERTIA_PUSH_DISTANCE : PUSH_DISTANCE;
            double distance = HoldProtocol.extendsHammer(c.player, primary)
                    ? baseDistance * HoldProtocol.HAMMER_EXTENSION_FACTOR : baseDistance;
            RivetPush.start(c, primary, direction, distance, WALL.value(c) + extraWallDamage,
                    WALL_ROOT_TICKS, ANCHOR_ROOT_TICKS, true, inertia);
        }
    }

    static void triggerShockwave(AbilityRuntime.Cast c, Vec3 center, float multiplier) {
        if (c == null || c.player == null || multiplier <= 0f) return;
        var hammer = FirstGroupSkills.node("rivet", 2);
        AbilityRuntime.Cast waveCast = hammer != null ? AbilityRuntime.context(c.player, hammer) : c;
        float damage = SHOCKWAVE.value(waveCast) * multiplier;
        for (var enemy : c.enemies(center, SHOCKWAVE_RADIUS)) {
            if (c.damage(enemy, damage, DamageCalc.Kind.PHYSICAL, false)) {
                c.slow(enemy, SHOCKWAVE_SLOW, SHOCKWAVE_SLOW_TICKS);
            }
        }
        RivetVfx.shockwave(c, center, SHOCKWAVE_RADIUS, multiplier > 1.5f);
    }
}
