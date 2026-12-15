package com.myriad.character.skills.rivet;

import com.myriad.character.FirstGroupSkills;
import com.myriad.character.SkillSystem;
import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.combat.BasicAttackSystem;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.effect.KnockbackBuffer;
import com.myriad.combat.effect.SilenceSystem;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The broad hammer hits several enemies; only the nearest aim-line contact is pushed. */
public final class ImpactHammer extends RivetSkill {
    public static final int WALL_ROOT_TICKS = 10, ANCHOR_ROOT_TICKS = 16, WINDUP_TICKS = 6,
            MAX_CHARGE_TICKS = 16, SHOCKWAVE_SLOW_TICKS = 30;
    public static final double HIT_RANGE = 3, MAX_CHARGE_HIT_RANGE = 3.5, SHOCKWAVE_RADIUS = 3.0;
    public static final double PUSH_DISTANCE = 2, MAX_CHARGE_PUSH_DISTANCE = 3.0,
            ANCHORED_PUSH_DISTANCE = 2.5, INERTIA_PUSH_DISTANCE = 3.5;
    public static final float SHOCKWAVE_SLOW = 0.35f, FULL_CHARGE_DIRECT_BONUS = 0.15f,
            FULL_CHARGE_WALL_BONUS = 0.25f, PERFECT_WALL_BONUS = 0.20f, CHARGE_SLOW_RATIO = 0.25f;
    public static final double LIGHT_PUSH = 2.5, MEDIUM_PUSH = 3, PLUNGE_RADIUS = 2.5;
    public static final float PLUNGE_SLOW = .25f;
    public static final int PLUNGE_TICKS = 20;

    public static double pushDistance(float ratio, int tier, boolean inZone) {
        double base = switch (tier) {
            case 1 -> LIGHT_PUSH;
            case 2 -> MEDIUM_PUSH;
            case 3 -> INERTIA_PUSH_DISTANCE;
            default -> PUSH_DISTANCE + (MAX_CHARGE_PUSH_DISTANCE - PUSH_DISTANCE) * ratio;
        };
        return inZone ? base * HoldProtocol.HAMMER_EXTENSION_FACTOR : base;
    }

    public static final String BUFF_Q_CHARGE = "g1_rivet_q_charge";
    private static final Identifier CHARGE_SLOW_ID = Identifier.fromNamespaceAndPath("myriad", "rivet_q_charge_slow");

    public enum PushLineColor { GRAY, WHITE, ORANGE, CYAN }
    public record PushLineEstimate(PushLineColor color, Vec3 start, Vec3 end) {}

    private record Charge(long startedAt, long maxUntil, long impulseToken) {}
    private record PendingRelease(float ratio, int remainingWindup) {}

    private static final Map<UUID, Charge> CHARGES = new HashMap<>();
    private static final Map<UUID, PendingRelease> PENDING = new HashMap<>();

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

    public static boolean isCharging(ServerPlayer player) {
        return player != null && CHARGES.containsKey(player.getUUID());
    }

    public static boolean startCharge(ServerPlayer player) {
        if (player == null || !AbilityRuntime.valid(player)) return false;
        var data = PlayerDataProvider.get(player);
        if (!"rivet".equals(data.getCharacterId())) return false;
        // Inertia and hold-charge are mutually exclusive: release immediately under Inertia.
        if (RivetInertia.hasInertia(player)) {
            SkillSystem.cast(player, 0);
            return false;
        }
        var skill = FirstGroupSkills.node("rivet", 2);
        if (skill == null) return false;
        int rank = data.skillLevel(skill.getId());
        if (rank <= 0 || data.getCooldown(skill.getId()) > 0 || data.getMana() < skill.manaCost(rank)) return false;
        if (data.getBuff("g1_stun") > 0 || SilenceSystem.isSilenced(player)) return false;
        if (AbilityRuntime.moving(player) || !AbilityRuntime.preparingSkill(player).isEmpty()) return false;
        if (AbilityRuntime.inputRecoveryRemaining(player, skill) > 0) return false;
        if (CHARGES.containsKey(player.getUUID())) return false;

        long now = player.level().getGameTime();
        CHARGES.put(player.getUUID(), new Charge(now, now + MAX_CHARGE_TICKS, KnockbackBuffer.impulseToken(player)));
        applyChargeSlow(player, true);
        data.setBuff(BUFF_Q_CHARGE, 1);
        RivetAudio.play(player, "hammer_lift");
        if (player.connection != null) PlayerDataProvider.syncToClient(player);
        return true;
    }

    public static boolean releaseCharge(ServerPlayer player) {
        if (player == null) return false;
        Charge ch = CHARGES.remove(player.getUUID());
        if (ch == null) return false;
        applyChargeSlow(player, false);
        var data = PlayerDataProvider.get(player);
        data.setBuff(BUFF_Q_CHARGE, 0);
        long held = Math.clamp(player.level().getGameTime() - ch.startedAt(), 0, MAX_CHARGE_TICKS);
        float ratio = held <= WINDUP_TICKS ? 0f
                : Math.clamp((held - WINDUP_TICKS) / (float) (MAX_CHARGE_TICKS - WINDUP_TICKS), 0f, 1f);
        int remainingWindup = held < WINDUP_TICKS ? (int) (WINDUP_TICKS - held) : 0;
        PENDING.put(player.getUUID(), new PendingRelease(ratio, remainingWindup));
        try {
            SkillSystem.cast(player, 0);
        } finally {
            PENDING.remove(player.getUUID());
            if (player.connection != null) PlayerDataProvider.syncToClient(player);
        }
        return true;
    }

    private static void cancelCharge(ServerPlayer player) {
        if (player == null) return;
        if (CHARGES.remove(player.getUUID()) != null) {
            applyChargeSlow(player, false);
            PlayerDataProvider.get(player).setBuff(BUFF_Q_CHARGE, 0);
            if (player.connection != null) PlayerDataProvider.syncToClient(player);
        }
    }

    public static void tick(ServerPlayer player) {
        if (player == null) return;
        Charge ch = CHARGES.get(player.getUUID());
        if (ch == null) return;
        var data = PlayerDataProvider.get(player);
        boolean interrupted = !AbilityRuntime.valid(player)
                || data.getBuff("g1_stun") > 0
                || SilenceSystem.isSilenced(player)
                || KnockbackBuffer.impulseToken(player) != ch.impulseToken();
        if (interrupted) {
            cancelCharge(player);
            return;
        }
        long now = player.level().getGameTime();
        long elapsed = Math.max(0, now - ch.startedAt());
        int pct = (int) Math.clamp(Math.round(elapsed * 100.0 / MAX_CHARGE_TICKS), 1, 100);
        data.setBuff(BUFF_Q_CHARGE, pct);
        if (elapsed % 2 == 0) {
            var skill = FirstGroupSkills.node("rivet", 2);
            if (skill != null) {
                RivetVfx.hammerCharge(AbilityRuntime.context(player, skill),
                        Math.clamp(elapsed / (float) MAX_CHARGE_TICKS, 0f, 1f));
            }
        }
        if (now >= ch.maxUntil()) {
            releaseCharge(player);
        }
    }

    public static void clear(ServerPlayer player) {
        if (player == null) return;
        CHARGES.remove(player.getUUID());
        PENDING.remove(player.getUUID());
        applyChargeSlow(player, false);
        PlayerDataProvider.get(player).setBuff(BUFF_Q_CHARGE, 0);
    }

    private static void applyChargeSlow(ServerPlayer player, boolean active) {
        var speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed == null) return;
        speed.removeModifier(CHARGE_SLOW_ID);
        if (active) {
            speed.addTransientModifier(new AttributeModifier(
                    CHARGE_SLOW_ID, -CHARGE_SLOW_RATIO, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        }
    }

    /** Client-only push-line color & endpoint estimate from current positions; never authoritative. */
    public static PushLineEstimate estimatePushLine(Vec3 enemyPos, Vec3 flatDir, double pushDistance,
            Vec3 wallHit, boolean anchorReady, Vec3 anchorPoint, boolean hitsOwnBarricade, boolean hitsGuardrail) {
        if (enemyPos == null || flatDir == null || flatDir.horizontalDistanceSqr() < 1e-6) {
            return new PushLineEstimate(PushLineColor.GRAY, Vec3.ZERO, Vec3.ZERO);
        }
        Vec3 dir = new Vec3(flatDir.x, 0, flatDir.z).normalize();
        if (wallHit == null) {
            return new PushLineEstimate(PushLineColor.WHITE, enemyPos, enemyPos.add(dir.scale(pushDistance)));
        }
        boolean canAnchor = anchorReady && (hitsOwnBarricade || hitsGuardrail
                || (anchorPoint != null
                        && anchorPoint.distanceToSqr(wallHit) <= TacticalAnchor.STRIKE_RADIUS * TacticalAnchor.STRIKE_RADIUS + 1e-6));
        return new PushLineEstimate(canAnchor ? PushLineColor.CYAN : PushLineColor.ORANGE, enemyPos, wallHit);
    }

    @Override public int commitWindupTicks() { return WINDUP_TICKS; }
    @Override public int commitWindupTicks(ServerPlayer player) {
        if (RivetInertia.hasInertia(player)) return 0;
        PendingRelease pending = PENDING.get(player.getUUID());
        if (pending != null) return pending.remainingWindup();
        return WINDUP_TICKS;
    }
    @Override public boolean canCastDuringMotion(AbilityRuntime.Cast c) { return TowCable.canChain(c); }
    @Override public void preparing(AbilityRuntime.Cast c) { RivetVfx.hammerWindup(c); }
    @Override public void release(AbilityRuntime.Cast c) {
        int tier = RivetInertia.tier(c.player);
        boolean inertia = tier > 0;
        boolean plunge = inertia && !c.player.onGround() && c.player.getXRot() >= 35;
        TowCable.cut(c, true);
        if (plunge) awaitLanding(c);
        PendingRelease pending = PENDING.get(c.player.getUUID());
        float chargeRatio = (!inertia && pending != null) ? pending.ratio() : 0f;

        double hitRange = HIT_RANGE + (MAX_CHARGE_HIT_RANGE - HIT_RANGE) * chargeRatio;
        float directDamage = DIRECT.value(c) * (1f + FULL_CHARGE_DIRECT_BONUS * chargeRatio);
        float baseWallDamage = WALL.value(c);
        float chargeWallBonus = FULL_CHARGE_WALL_BONUS * chargeRatio;

        var direction = c.forward(1);
        var targets = c.enemies(c.player.position(), hitRange + 0.8).stream()
                .filter(t -> BasicAttackSystem.inMeleeArc(c.player.position(), direction, t.getBoundingBox(), hitRange,
                        Math.toRadians(55))).toList();
        var eye = c.player.getEyePosition();
        var rayEnd = eye.add(c.player.getLookAngle().scale(hitRange + 0.5));
        LivingEntity primary = null;
        double closest = Double.POSITIVE_INFINITY;
        for (var target : targets) {
            var box = target.getBoundingBox().inflate(.35);
            // After cutting the cable the eye may already be inside the expanded hitbox.
            Vec3 contact = box.contains(eye) ? eye : box.clip(eye, rayEnd).orElse(null);
            if (contact != null && contact.distanceToSqr(eye) < closest) {
                primary = target;
                closest = contact.distanceToSqr(eye);
            }
        }
        boolean primaryHit = false;
        for (var target : targets) {
            boolean effective = c.damage(target, directDamage, DamageCalc.Kind.PHYSICAL);
            if (target == primary) primaryHit = effective;
        }
        RivetBarricades.onSkillCone(c, c.player.position(), direction, hitRange, 110);
        RivetVfx.hammer(c, inertia);
        if (primaryHit && primary != null && primary.isAlive()) {
            double distance = pushDistance(chargeRatio, tier, HoldProtocol.extendsHammer(c.player, primary));
            RivetPush.start(c, primary, direction, distance, baseWallDamage, chargeWallBonus,
                    WALL_ROOT_TICKS, ANCHOR_ROOT_TICKS, true, inertia);
        }
    }

    private static void awaitLanding(AbilityRuntime.Cast c) {
        // Both effects use this cast's slow slot. Never replace the stronger wall wave on landing.
        var id = Identifier.fromNamespaceAndPath("myriad", "ability_slow_" + c.skill.getId() + "_" + c.player.getUUID());
        c.whileActive(80, age -> {
            if (!c.player.onGround()) return true;
            Vec3 center = c.player.position();
            for (var enemy : c.enemies(center, PLUNGE_RADIUS)) {
                var speed = enemy.getAttribute(Attributes.MOVEMENT_SPEED);
                if (speed != null && speed.getModifier(id) == null) c.slow(enemy, PLUNGE_SLOW, PLUNGE_TICKS);
            }
            RivetVfx.plunge(c, center);
            return false;
        });
    }

    static float triggerShockwave(AbilityRuntime.Cast c, Vec3 center, float multiplier) {
        if (c == null || c.player == null || multiplier <= 0f) return 0f;
        var hammer = FirstGroupSkills.node("rivet", 2);
        AbilityRuntime.Cast waveCast = hammer != null ? AbilityRuntime.context(c.player, hammer) : c;
        float damage = SHOCKWAVE.value(waveCast) * multiplier;
        for (var enemy : c.enemies(center, SHOCKWAVE_RADIUS)) {
            if (c.damage(enemy, damage, DamageCalc.Kind.PHYSICAL, false)) {
                c.slow(enemy, SHOCKWAVE_SLOW, SHOCKWAVE_SLOW_TICKS);
            }
        }
        RivetVfx.shockwave(c, center, SHOCKWAVE_RADIUS, multiplier > 1.5f);
        return damage;
    }
}
