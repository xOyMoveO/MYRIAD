package com.myriad.character.skills.rivet;

import com.myriad.game.duel.DuelClock;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.AttributeSpecializations;
import com.myriad.character.FirstGroupSkills;
import com.myriad.combat.SkillTargets;
import com.myriad.player.ModShieldSystem;
import com.myriad.player.PlayerDataProvider;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import java.util.*;

/** Each owner retains a removable source; the shared strut family contributes only its highest shield. */
public final class EmergencyStrut extends RivetSkill {
    public static final double RESONANCE_RADIUS = 2.5, ALLY_FACTOR = .8;
    public static final float RESONANCE_RATIO = .6f;
    public static final double ALLY_RADIUS = 4, ANCHOR_RADIUS = 4, KNOCKBACK_FACTOR = .5;
    public static final int SHIELD_TICKS = 50, ANCHOR_REFUND_TICKS = 40;
    private static final SupportAmount SHIELD = new SupportAmount(SupportEffect.SHIELD, SupportScaling.TOTAL_SPELL, 95, 27.5f, .5f);

    @Override public java.util.List<SupportAmount> supportAmounts() { return java.util.List.of(SHIELD); }

    private static final Map<UUID, Long> BRACING = new HashMap<>();
    private static final Map<UUID, Map<LivingEntity, Long>> TARGETS = new HashMap<>();
    public EmergencyStrut(Definition definition) { super(definition); }
    @Override public void release(AbilityRuntime.Cast c) {
        BRACING.put(c.player.getUUID(), c.now() + SHIELD_TICKS);
        var targets = TARGETS.computeIfAbsent(c.player.getUUID(), ignored -> new HashMap<>());
        var recipients = new HashSet<>(c.player.level().getEntitiesOfClass(LivingEntity.class, c.player.getBoundingBox().inflate(ALLY_RADIUS),
                target -> SkillTargets.alive(target) && !target.isSpectator() && SkillTargets.ally(c.player, target)
                        && target.position().distanceToSqr(c.player.position()) <= ALLY_RADIUS * ALLY_RADIUS + .0001));
        recipients.add(c.player);
        var anchor = TacticalAnchor.anchor(c.player);
        var core = HoldProtocol.center(c.player);
        boolean near = TacticalAnchor.nearAnchor(c.player, ANCHOR_RADIUS)
                || HoldProtocol.contains(c.player, c.player.position());
        var direct = Set.copyOf(recipients);
        if (near) {
            if (anchor != null) resonate(c, anchor.point(), recipients);
            if (core != null) resonate(c, core, recipients);
        }
        for (var target : recipients) {
            ModShieldSystem.grantMaxGroup(target, "rivet_emergency_strut/" + c.player.getUUID(),
                    "rivet_emergency_strut", AttributeSpecializations.allySupport(c.data, c.player, target, SHIELD.value(c) * (direct.contains(target) ? 1f : RESONANCE_RATIO)),
                    SHIELD_TICKS, c.player.getUUID());
            targets.put(target, c.now() + SHIELD_TICKS);
            RivetVfx.shield(c, target, target == c.player ? .75 : .38);
        }
        if (near) {
            var w = FirstGroupSkills.node("rivet", 3);
            if (w != null) c.data.setCooldown(w.getId(), Math.max(0, c.data.getCooldown(w.getId()) - ANCHOR_REFUND_TICKS));
            RivetBarricades.refreshDurability(c.player);
            RivetInertia.grantShieldCrush(c.player);
        }
        PlayerDataProvider.syncToClient(c.player);
    }
    private static void resonate(AbilityRuntime.Cast c, net.minecraft.world.phys.Vec3 point, Set<LivingEntity> recipients) {
        double size = 2 * RESONANCE_RADIUS + .01;
        recipients.addAll(c.player.level().getEntitiesOfClass(LivingEntity.class,
                net.minecraft.world.phys.AABB.ofSize(point, size, size, size),
                t -> SkillTargets.alive(t) && !t.isSpectator() && SkillTargets.ally(c.player, t)
                        && t.position().distanceToSqr(point) <= RESONANCE_RADIUS * RESONANCE_RADIUS + .0001));
    }
    static void tick(ServerPlayer owner) {
        var targets = TARGETS.get(owner.getUUID());
        if (targets != null) targets.values().removeIf(end -> end <= DuelClock.now(owner));
    }
    public static double knockbackMultiplier(LivingEntity target) {
        long now = DuelClock.now(target);
        double station = StationArmor.fortified(target) ? StationArmor.DEFENSE_FACTOR : 1;
        if (now < BRACING.getOrDefault(target.getUUID(), 0L)) return station * KNOCKBACK_FACTOR;
        for (var targets : TARGETS.values()) if (now < targets.getOrDefault(target, 0L)) return station * ALLY_FACTOR;
        return station;
    }
    public static void clear(ServerPlayer player) {
        BRACING.remove(player.getUUID());
        var targets = TARGETS.remove(player.getUUID());
        if (targets != null) for (var target : targets.keySet()) ModShieldSystem.removeSource(target, "rivet_emergency_strut/" + player.getUUID());
    }
}
