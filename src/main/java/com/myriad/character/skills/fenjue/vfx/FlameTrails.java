package com.myriad.character.skills.fenjue.vfx;

import com.myriad.game.duel.DuelClock;
import com.myriad.character.skills.fenjue.FlameSlashAim;
import com.myriad.character.skills.fenjue.FurnaceFeedback;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.Packets;
import com.myriad.network.payload.AbilityVfxPayload;
import com.myriad.character.FirstGroupSkills;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.SkillTargets;
import com.myriad.player.PlayerDataProvider;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Real ground Flame Trails / Magma Trails left by Fenjue's W (炎步).
 * Applies slow and 1s physical burn ticks; can be ignited & consumed once by Q (烈焰斩) or R-A (焚天火海).
 */
public final class FlameTrails {
    public static final int DURATION_TICKS = 60;
    public static final int PULSE_INTERVAL_TICKS = 20;
    public static final int SLOW_REFRESH_TICKS = 4;
    public static final int SLOW_DURATION_TICKS = 8;
    public static final double HALF_WIDTH = 1.5;
    public static final double VERTICAL_TOLERANCE = 2.2;
    public static final float NORMAL_SLOW_RATE = 0.15f;
    public static final float MAGMA_SLOW_RATE = 0.30f;
    public static final float MAGMA_DAMAGE_MULTIPLIER = 1.50f;

    public static final class Trail {
        public final int id;
        public final UUID owner;
        final int actor;
        final Set<UUID> viewers = new HashSet<>();
        public final ServerLevel level;
        public final Vec3 start;
        public final Vec3 end;
        final Vec3 visibleEnd;
        public final boolean magma;
        public final float tickDamage;
        public final long createdAt;
        public final long expiresAt;
        long nextPulseTick;

        Trail(int id, ServerPlayer caster, ServerLevel level, Vec3 start, Vec3 end,
              boolean magma, float tickDamage, long createdAt, long expiresAt) {
            this.id = id;
            this.owner = caster.getUUID();
            this.actor = caster.getId();
            this.level = level;
            this.start = start;
            this.end = end;
            // An immediate wall stop can leave a short fallback damage segment. Never draw through its wall.
            var hit = level.clip(new net.minecraft.world.level.ClipContext(start.add(0, .72, 0), end.add(0, .72, 0),
                    net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE, caster));
            this.visibleEnd = hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS ? end
                    : hit.getLocation().subtract(0, .72, 0).subtract(end.subtract(start).normalize().scale(.02));
            this.magma = magma;
            this.tickDamage = tickDamage;
            this.createdAt = createdAt;
            this.expiresAt = expiresAt;
            this.nextPulseTick = createdAt + PULSE_INTERVAL_TICKS;
        }

        public boolean isMagma() { return magma; }
        public int remainingTicks(long now) { return (int) Math.max(0, expiresAt - now); }
    }

    private static final AtomicInteger NEXT_ID = new AtomicInteger();
    private static final Map<UUID, List<Trail>> TRAILS = new HashMap<>();

    private FlameTrails() {}

    public static int nextVisualId() {
        return NEXT_ID.updateAndGet(n -> n == Integer.MAX_VALUE ? 1 : n + 1);
    }

    public static Trail spawn(Cast cast, Vec3 start, Vec3 end, boolean magma, float baseTickDamage) {
        if (cast == null || start == null || end == null || !AbilityRuntime.valid(cast.player)) return null;
        ServerLevel level = (ServerLevel) cast.player.level();
        long now = DuelClock.now(cast.player);
        float damage = baseTickDamage * (magma ? MAGMA_DAMAGE_MULTIPLIER : 1.0f);
        Trail trail = new Trail(nextVisualId(), cast.player, level,
                start, end, magma, damage, now, now + DURATION_TICKS);
        TRAILS.computeIfAbsent(cast.player.getUUID(), ignored -> new ArrayList<>()).add(trail);
        show(cast.player, trail);
        applySlow(cast, trail);
        return trail;
    }

    public static List<Trail> active(ServerPlayer player) {
        if (player == null) return List.of();
        List<Trail> list = TRAILS.get(player.getUUID());
        if (list == null || list.isEmpty()) return List.of();
        ServerLevel level = (ServerLevel) player.level();
        long now = DuelClock.now(player);
        list.removeIf(t -> {
            if (t.level == level && now < t.expiresAt) return false;
            end(t, t.level == level ? FlameRouteVfx.COOL : 0);
            return true;
        });
        if (list.isEmpty()) {
            TRAILS.remove(player.getUUID());
            return List.of();
        }
        return List.copyOf(list);
    }

    public static int count(ServerPlayer player) {
        return active(player).size();
    }

    /** Only the caster's paths can be consumed, including a path crossed by both cuts. */
    public static int detonateIntersectingSweep(Cast cast, FlameSlashAim.Sweep sweep, float detonateDamage) {
        return detonateIntersectingSweep(cast, sweep, detonateDamage, Set.of());
    }

    public static int detonateIntersectingSweep(Cast cast, FlameSlashAim.Sweep sweep, float detonateDamage, Set<UUID> struck) {
        List<Trail> list = TRAILS.get(cast.player.getUUID());
        if (list == null || list.isEmpty()) return 0;
        ServerLevel level = (ServerLevel) cast.player.level();
        long now = DuelClock.now(cast.player);
        AABB expanded = sweep.bounds().inflate(HALF_WIDTH, 1.5, HALF_WIDTH);
        List<Trail> matched = new ArrayList<>();
        Iterator<Trail> it = list.iterator();
        while (it.hasNext()) {
            Trail trail = it.next();
            if (trail.level != level || now >= trail.expiresAt) {
                end(trail, trail.level == level ? FlameRouteVfx.COOL : 0);
                it.remove();
                continue;
            }
            if (segmentIntersectsBox(trail.start, trail.end, expanded)) {
                it.remove();
                matched.add(trail);
            }
        }
        if (list.isEmpty()) TRAILS.remove(cast.player.getUUID());
        return igniteTrails(cast, matched, detonateDamage, struck);
    }

    /** The red-blade wave uses the clipped corridor rather than the two sweep bounds. */
    public static int detonateIntersectingLine(Cast cast, Vec3 from, Vec3 to, double halfWidth, float detonateDamage) {
        return detonateIntersectingLine(cast, from, to, halfWidth, detonateDamage, Set.of());
    }

    public static int detonateIntersectingLine(Cast cast, Vec3 from, Vec3 to, double halfWidth, float detonateDamage, Set<UUID> struck) {
        List<Trail> list = TRAILS.get(cast.player.getUUID());
        if (list == null || list.isEmpty()) return 0;
        ServerLevel level = (ServerLevel) cast.player.level();
        long now = DuelClock.now(cast.player);
        double maxDist = halfWidth + HALF_WIDTH;
        List<Trail> matched = new ArrayList<>();
        Iterator<Trail> it = list.iterator();
        while (it.hasNext()) {
            Trail trail = it.next();
            if (trail.level != level || now >= trail.expiresAt) {
                end(trail, trail.level == level ? FlameRouteVfx.COOL : 0);
                it.remove();
                continue;
            }
            if (segmentsWithinHorizontal(trail.start, trail.end, from, to, maxDist)) {
                it.remove();
                matched.add(trail);
            }
        }
        if (list.isEmpty()) TRAILS.remove(cast.player.getUUID());
        return igniteTrails(cast, matched, detonateDamage, struck);
    }

    /** Detonates and consumes every friendly trail touching a circular landing area (R-A). */
    public static int detonateInRadius(Cast cast, Vec3 center, double radius, float detonateDamage) {
        return detonateInRadius(cast, center, radius, detonateDamage, Set.of());
    }

    public static int detonateInRadius(Cast cast, Vec3 center, double radius, float detonateDamage, Set<UUID> struck) {
        List<Trail> list = TRAILS.get(cast.player.getUUID());
        if (list == null || list.isEmpty()) return 0;
        ServerLevel level = (ServerLevel) cast.player.level();
        long now = DuelClock.now(cast.player);
        double limit = radius + HALF_WIDTH;
        List<Trail> matched = new ArrayList<>();
        Iterator<Trail> it = list.iterator();
        while (it.hasNext()) {
            Trail trail = it.next();
            if (trail.level != level || now >= trail.expiresAt) {
                end(trail, trail.level == level ? FlameRouteVfx.COOL : 0);
                it.remove();
                continue;
            }
            if (distanceToSegmentHorizontal(center, trail.start, trail.end) <= limit) {
                it.remove();
                matched.add(trail);
            }
        }
        if (list.isEmpty()) TRAILS.remove(cast.player.getUUID());
        return igniteTrails(cast, matched, detonateDamage, struck);
    }

    public static void tick(ServerPlayer player) {
        if (player == null) return;
        if (!AbilityRuntime.valid(player) || !"fenjue".equals(PlayerDataProvider.get(player).getCharacterId())) {
            clear(player);
            return;
        }
        List<Trail> list = TRAILS.get(player.getUUID());
        if (list == null || list.isEmpty()) return;
        ServerLevel level = (ServerLevel) player.level();
        long now = DuelClock.now(player);
        AbilitySkill wSkill = FirstGroupSkills.node("fenjue", 3);
        Cast wCast = wSkill == null ? null : AbilityRuntime.context(player, wSkill);

        Iterator<Trail> it = list.iterator();
        while (it.hasNext()) {
            Trail trail = it.next();
            if (trail.level != level) {
                end(trail, 0);
                it.remove();
                continue;
            }
            if (now >= trail.nextPulseTick && now <= trail.expiresAt) {
                trail.nextPulseTick += PULSE_INTERVAL_TICKS;
                if (wCast != null) {
                    for (LivingEntity enemy : enemiesOnTrail(wCast, trail, HALF_WIDTH)) {
                        wCast.damage(enemy, trail.tickDamage, DamageCalc.Kind.PHYSICAL, false);
                    }
                }
            }
            if (now >= trail.expiresAt) {
                end(trail, FlameRouteVfx.COOL);
                it.remove();
                continue;
            }
            if ((now - trail.createdAt) % SLOW_REFRESH_TICKS == 0) {
                show(player, trail);
                if (wCast != null) applySlow(wCast, trail);
            }
        }
        if (list.isEmpty()) TRAILS.remove(player.getUUID());
    }

    public static void clear(ServerPlayer player) {
        if (player == null) return;
        var list = TRAILS.remove(player.getUUID());
        if (list != null) list.forEach(t -> end(t, 0));
    }

    public static void clearAll() {
        TRAILS.values().forEach(list -> list.forEach(t -> end(t, 0)));
        TRAILS.clear();
    }

    private static int igniteTrails(Cast cast, List<Trail> matched, float detonateDamage, Set<UUID> struck) {
        if (matched.isEmpty()) return 0;
        ServerLevel level = (ServerLevel) cast.player.level();
        Set<UUID> damaged = new HashSet<>();
        for (Trail trail : matched) {
            for (LivingEntity enemy : enemiesOnTrail(cast, trail, HALF_WIDTH + 0.45)) {
                if (damaged.add(enemy.getUUID())) {
                    if (struck.contains(enemy.getUUID())) {
                        FurnaceFeedback.secondary(cast, enemy,
                                () -> cast.damageRapid(enemy, detonateDamage, DamageCalc.Kind.PHYSICAL));
                    } else cast.damageRapid(enemy, detonateDamage, DamageCalc.Kind.PHYSICAL);
                }
            }
            end(trail, FlameRouteVfx.IGNITE);
        }
        // One sound per sweep, even when several paths or targets overlap.
        Trail first = matched.getFirst();
        Vec3 mid = first.start.lerp(first.end, .5);
        level.playSound(null, mid.x, mid.y + .25, mid.z,
                SoundEvents.GENERIC_EXPLODE.value(), SoundSource.PLAYERS, .53f, 1.51f);
        return matched.size();
    }

    private static void applySlow(Cast cast, Trail trail) {
        float rate = trail.magma ? MAGMA_SLOW_RATE : NORMAL_SLOW_RATE;
        for (LivingEntity enemy : enemiesOnTrail(cast, trail, HALF_WIDTH)) {
            cast.slow(enemy, rate, SLOW_DURATION_TICKS);
        }
    }

    private static List<LivingEntity> enemiesOnTrail(Cast cast, Trail trail, double halfWidth) {
        AABB box = new AABB(trail.start, trail.end).inflate(halfWidth + 0.5, VERTICAL_TOLERANCE, halfWidth + 0.5);
        List<LivingEntity> result = new ArrayList<>();
        for (LivingEntity enemy : trail.level.getEntitiesOfClass(LivingEntity.class, box,
                e -> SkillTargets.enemy(cast.player, e))) {
            Vec3 p = enemy.position();
            double hDist = distanceToSegmentHorizontal(p, trail.start, trail.end);
            double minY = Math.min(trail.start.y, trail.end.y) - VERTICAL_TOLERANCE;
            double maxY = Math.max(trail.start.y, trail.end.y) + VERTICAL_TOLERANCE;
            if (hDist <= halfWidth + enemy.getBbWidth() * 0.35 && p.y >= minY && p.y <= maxY) {
                result.add(enemy);
            }
        }
        return result;
    }

    private static void show(ServerPlayer owner, Trail t) {
        for (var viewer : t.level.players()) {
            if (t.viewers.contains(viewer.getUUID()) || viewer.position().distanceToSqr(t.start) > 64 * 64
                    || viewer != owner && !VisionSystem.canSee(viewer, owner)) continue;
            t.viewers.add(viewer.getUUID());
            Packets.sendToPlayer(viewer, new AbilityVfxPayload(t.actor, -1, 2, 3, AbilityVfxGeometry.BURST,
                    t.start, t.visibleEnd, (float)HALF_WIDTH, t.magma ? FlameRouteVfx.MAGMA : FlameRouteVfx.FLOW,
                    DURATION_TICKS, t.level.getGameTime() - (DuelClock.now(owner) - t.createdAt), false, t.id));
        }
    }

    private static void end(Trail t, int effect) {
        long now = t.level.getGameTime();
        var cancel = new AbilityVfxPayload(t.actor, -1, 2, 3, AbilityVfxGeometry.CANCEL,
                Vec3.ZERO, Vec3.ZERO, 0, 2, 1, now, false, t.id);
        var owner = t.level.getEntity(t.owner);
        if (effect == FlameRouteVfx.COOL && owner instanceof ServerPlayer caster)
            FurnaceFeedback.cool(caster);
        for (var viewer : t.level.players()) {
            if (!t.viewers.contains(viewer.getUUID())) continue;
            Packets.sendToPlayer(viewer, cancel);
            if (effect == 0 || owner == null || !VisionSystem.canSee(viewer, owner)) continue;
            Packets.sendToPlayer(viewer, new AbilityVfxPayload(t.actor, -1, 2, 3, AbilityVfxGeometry.BURST,
                    t.start, t.visibleEnd, (float)HALF_WIDTH, effect, effect == FlameRouteVfx.COOL ? 5 : 8, now, false, t.id));
        }
        t.viewers.clear();
    }

    private static double distanceToSegmentHorizontal(Vec3 point, Vec3 a, Vec3 b) {
        double dx = b.x - a.x;
        double dz = b.z - a.z;
        double lenSqr = dx * dx + dz * dz;
        double t = lenSqr < 1.0E-8 ? 0.0 : Math.clamp(((point.x - a.x) * dx + (point.z - a.z) * dz) / lenSqr, 0.0, 1.0);
        double cx = a.x + dx * t;
        double cz = a.z + dz * t;
        return Math.hypot(point.x - cx, point.z - cz);
    }

    private static boolean segmentIntersectsBox(Vec3 a, Vec3 b, AABB box) {
        if (box.contains(a) || box.contains(b) || box.clip(a, b).isPresent()) return true;
        int steps = Math.max(4, (int) Math.ceil(a.distanceTo(b) / 0.5));
        for (int i = 1; i < steps; i++) {
            Vec3 p = a.lerp(b, i / (double) steps);
            if (box.contains(p) || box.contains(p.add(0, 0.8, 0))) return true;
        }
        return false;
    }

    private static boolean segmentsWithinHorizontal(Vec3 a1, Vec3 a2, Vec3 b1, Vec3 b2, double maxDist) {
        int steps = Math.max(4, (int) Math.ceil(a1.distanceTo(a2) / 0.6));
        for (int i = 0; i <= steps; i++) {
            Vec3 pt = a1.lerp(a2, i / (double) steps);
            if (distanceToSegmentHorizontal(pt, b1, b2) <= maxDist) return true;
        }
        return false;
    }
}
