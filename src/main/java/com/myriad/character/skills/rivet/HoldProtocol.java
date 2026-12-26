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
    public static final double ANCHOR_RANGE = 10, ZONE_RADIUS = 4, INCOMING_DAMAGE_FACTOR = .80, HAMMER_EXTENSION_FACTOR = 1.25;
    public static final float ALLY_RATIO = .5f;
    public static final int ZONE_TICKS = 120;
    private static final SupportAmount SHIELD = new SupportAmount(SupportEffect.SHIELD, SupportScaling.TOTAL_SPELL, 142, 62.5f, .6f);

    @Override public java.util.List<SupportAmount> supportAmounts() { return java.util.List.of(SHIELD); }

    private static final class Zone {
        final AbilityRuntime.Cast cast;
        final Vec3 center;
        final long until;
        final Map<UUID, ServerPlayer> entered = new HashMap<>();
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
        if (anchor == null || !canRelease(c)) return;
        clear(c.player);
        var zone = new Zone(c, anchor.point());
        ZONES.put(c.player.getUUID(), zone);
        RivetVfx.field(c, zone.center, ZONE_TICKS);
        tick(c.player);
    }
    static Vec3 center(ServerPlayer owner) {
        Zone zone = ZONES.get(owner.getUUID());
        return zone != null && owner.level().getGameTime() < zone.until ? zone.center : null;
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
        if (!contains(zone, target) || !SkillTargets.enemy(owner, target)) {
            return null;
        }
        Vec3 flatDesired = desired.multiply(1, 0, 1);
        double a = flatDesired.lengthSqr();
        if (a < 1e-10) return null;
        Vec3 relFrom = target.position().subtract(zone.center).multiply(1, 0, 1);
        Vec3 relTo = relFrom.add(flatDesired);
        double dy = target.getY() - zone.center.y;
        double boundary = Math.max(0, Math.sqrt(Math.max(0, ZONE_RADIUS * ZONE_RADIUS - dy * dy))
                - target.getBbWidth() * .5 - .05);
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
        var data = com.myriad.player.PlayerDataProvider.get(player);
        if (zone == null) {
            data.setBuff("g1_rivet_hold_ticks", 0);
            data.setBuff("g1_rivet_hold_in_zone", 0);
            return;
        }
        long now = player.level().getGameTime();
        if (now >= zone.until) { clear(player); return; }
        data.setBuff("g1_rivet_hold_ticks", (int) Math.max(0, zone.until - now));
        data.setBuff("g1_rivet_hold_in_zone", contains(zone, player) ? 1 : 0);
        var heroes = new ArrayList<>(player.level().getEntitiesOfClass(ServerPlayer.class,
                net.minecraft.world.phys.AABB.ofSize(zone.center, 8.01, 8.01, 8.01)));
        if (!heroes.contains(player)) heroes.add(player);
        for (ServerPlayer hero : heroes) {
            if (!contains(zone, hero) || !SkillTargets.alive(hero) || hero.isSpectator()
                    || !SkillTargets.ally(player, hero) || zone.entered.putIfAbsent(hero.getUUID(), hero) != null) continue;
            ModShieldSystem.grantMaxGroup(hero, "rivet_hold_protocol/" + player.getUUID(), "rivet_hold_protocol",
                    SHIELD.value(zone.cast) * (hero == player ? 1f : ALLY_RATIO),
                    (int) (zone.until - player.level().getGameTime()), player.getUUID());
            RivetVfx.shield(zone.cast, hero, .9);
        }
    }
    public static void clear(ServerPlayer player) {
        Zone zone = ZONES.remove(player.getUUID());
        var data = com.myriad.player.PlayerDataProvider.get(player);
        data.setBuff("g1_rivet_hold_ticks", 0);
        data.setBuff("g1_rivet_hold_in_zone", 0);
        if (zone != null) for (var hero : zone.entered.values()) ModShieldSystem.removeSource(hero, "rivet_hold_protocol/" + player.getUUID());
    }
}
