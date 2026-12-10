package com.myriad.character.skills.rivet;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.combat.SkillTargets;
import com.myriad.player.ModShieldSystem;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import java.util.*;

/** The fixed region survives anchor replacement and terrain destruction, but belongs to its caster's lifecycle. */
public final class HoldProtocol extends RivetSkill {
    public static final double ANCHOR_RANGE = 10, ZONE_RADIUS = 4, INCOMING_DAMAGE_FACTOR = .85, HAMMER_EXTENSION_FACTOR = 1.25;
    public static final int ZONE_TICKS = 120;
    private static final SupportAmount SHIELD = new SupportAmount(SupportEffect.SHIELD, SupportScaling.TOTAL_SPELL, 142, 62.5f, .6f);

    @Override public java.util.List<SupportAmount> supportAmounts() { return java.util.List.of(SHIELD); }

    private static final class Zone {
        final AbilityRuntime.Cast cast;
        final Vec3 center;
        final long until;
        boolean shieldGranted;
        Zone(AbilityRuntime.Cast c, Vec3 point) { cast = c; center = point; until = c.now() + ZONE_TICKS; }
    }
    private static final Map<UUID, Zone> ZONES = new HashMap<>();
    public HoldProtocol(Definition definition) { super(definition); }
    @Override public boolean canRelease(AbilityRuntime.Cast c) {
        var anchor = TacticalAnchor.anchor(c.player);
        return anchor != null && c.player.position().distanceToSqr(anchor.point()) <= ANCHOR_RANGE * ANCHOR_RANGE + .0001;
    }
    @Override public void release(AbilityRuntime.Cast c) {
        var anchor = TacticalAnchor.anchor(c.player);
        if (anchor == null) return;
        clear(c.player);
        var zone = new Zone(c, anchor.point());
        ZONES.put(c.player.getUUID(), zone);
        RivetVfx.field(c, zone.center, ZONE_TICKS);
        tick(c.player);
    }
    private static boolean contains(Zone zone, LivingEntity target) {
        return target.level() == zone.cast.player.level() && target.position().distanceToSqr(zone.center) <= ZONE_RADIUS * ZONE_RADIUS + .0001;
    }
    public static double incoming(LivingEntity target) {
        long now = target.level().getGameTime();
        for (var zone : ZONES.values()) if (now < zone.until && contains(zone, target)
                && SkillTargets.ally(zone.cast.player, target)) return INCOMING_DAMAGE_FACTOR;
        return 1;
    }
    public static boolean extendsHammer(ServerPlayer owner, LivingEntity enemy) {
        var zone = ZONES.get(owner.getUUID());
        return zone != null && owner.level().getGameTime() < zone.until && contains(zone, enemy);
    }
    public static boolean contains(ServerPlayer owner, Vec3 point) {
        var zone = ZONES.get(owner.getUUID());
        return zone != null && owner.level().getGameTime() < zone.until
                && point.distanceToSqr(zone.center) <= ZONE_RADIUS * ZONE_RADIUS + .0001;
    }
    /** Reinforced perimeter guardrail: blocks pushed enemies exiting from inside an active Hold Protocol zone. */
    public static Vec3 guardrailSweep(ServerPlayer owner, LivingEntity target, Vec3 desired) {
        var zone = ZONES.get(owner.getUUID());
        if (zone == null || owner.level().getGameTime() >= zone.until || target.level() != zone.cast.player.level()) {
            return null;
        }
        if (target.getY() >= zone.center.y + 3.0 || target.getY() + target.getBbHeight() <= zone.center.y - 1.5) {
            return null;
        }
        Vec3 flatDesired = desired.multiply(1, 0, 1);
        double a = flatDesired.lengthSqr();
        if (a < 1e-10) return null;
        Vec3 relFrom = target.position().subtract(zone.center).multiply(1, 0, 1);
        Vec3 relTo = relFrom.add(flatDesired);
        double boundary = Math.max(0.5, ZONE_RADIUS - target.getBbWidth() * 0.5 - 0.05);
        if (relFrom.length() > ZONE_RADIUS + 0.15) return null;
        if (relTo.lengthSqr() <= relFrom.lengthSqr() || relTo.length() < boundary) return null;
        double cVal = relFrom.lengthSqr() - boundary * boundary;
        if (cVal >= 0) return Vec3.ZERO;
        double b = 2.0 * relFrom.dot(flatDesired);
        double disc = b * b - 4.0 * a * cVal;
        if (disc < 0) return null;
        double t = Math.clamp((-b + Math.sqrt(disc)) / (2.0 * a), 0.0, 1.0);
        return desired.scale(t);
    }
    public static void tick(ServerPlayer player) {
        var zone = ZONES.get(player.getUUID());
        if (zone == null) return;
        if (player.level().getGameTime() >= zone.until) { clear(player); return; }
        if (!zone.shieldGranted && contains(zone, player)) {
            zone.shieldGranted = true;
            ModShieldSystem.grantMaxSource(player, "rivet_hold_protocol/" + player.getUUID(),
                    SHIELD.value(zone.cast), (int) (zone.until - player.level().getGameTime()));
            RivetVfx.shield(zone.cast, player, .9);
        }
    }
    public static void clear(ServerPlayer player) {
        ZONES.remove(player.getUUID());
        ModShieldSystem.removeSource(player, "rivet_hold_protocol/" + player.getUUID());
    }
}
