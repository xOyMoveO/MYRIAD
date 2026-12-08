package com.myriad.character.skills.fenjue.vfx;

import com.myriad.character.skills.fenjue.FlameSlashAim;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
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
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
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

    private static final DustParticleOptions TRAIL_EMBER = new DustParticleOptions(0xFF7B2E, 1.15f);
    private static final DustParticleOptions MAGMA_EMBER = new DustParticleOptions(0xFF3314, 1.40f);

    public static final class Trail {
        public final int id;
        public final UUID owner;
        public final ServerLevel level;
        public final Vec3 start;
        public final Vec3 end;
        public final boolean magma;
        public final float tickDamage;
        public final long createdAt;
        public final long expiresAt;
        long nextPulseTick;

        Trail(int id, UUID owner, ServerLevel level, Vec3 start, Vec3 end,
              boolean magma, float tickDamage, long createdAt, long expiresAt) {
            this.id = id;
            this.owner = owner;
            this.level = level;
            this.start = start;
            this.end = end;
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

    public static Trail spawn(Cast cast, Vec3 start, Vec3 end, boolean magma, float baseTickDamage) {
        if (cast == null || start == null || end == null || !AbilityRuntime.valid(cast.player)) return null;
        ServerLevel level = (ServerLevel) cast.player.level();
        long now = level.getGameTime();
        float damage = baseTickDamage * (magma ? MAGMA_DAMAGE_MULTIPLIER : 1.0f);
        Trail trail = new Trail(NEXT_ID.incrementAndGet(), cast.player.getUUID(), level,
                start, end, magma, damage, now, now + DURATION_TICKS);
        TRAILS.computeIfAbsent(cast.player.getUUID(), ignored -> new ArrayList<>()).add(trail);
        renderTrail(level, trail);
        applySlow(cast, trail);
        return trail;
    }

    public static List<Trail> active(ServerPlayer player) {
        if (player == null) return List.of();
        List<Trail> list = TRAILS.get(player.getUUID());
        if (list == null || list.isEmpty()) return List.of();
        ServerLevel level = (ServerLevel) player.level();
        long now = level.getGameTime();
        list.removeIf(t -> t.level != level || now >= t.expiresAt);
        if (list.isEmpty()) {
            TRAILS.remove(player.getUUID());
            return List.of();
        }
        return List.copyOf(list);
    }

    public static int count(ServerPlayer player) {
        return active(player).size();
    }

    /** Detonates and consumes every friendly trail intersecting Q's blade sweep volume. */
    public static int detonateIntersectingSweep(Cast cast, FlameSlashAim.Sweep sweep, float detonateDamage) {
        List<Trail> list = TRAILS.get(cast.player.getUUID());
        if (list == null || list.isEmpty()) return 0;
        ServerLevel level = (ServerLevel) cast.player.level();
        long now = level.getGameTime();
        AABB expanded = sweep.bounds().inflate(HALF_WIDTH, 1.5, HALF_WIDTH);
        List<Trail> matched = new ArrayList<>();
        Iterator<Trail> it = list.iterator();
        while (it.hasNext()) {
            Trail trail = it.next();
            if (trail.level != level || now >= trail.expiresAt) {
                it.remove();
                continue;
            }
            if (segmentIntersectsBox(trail.start, trail.end, expanded)) {
                it.remove();
                matched.add(trail);
            }
        }
        if (list.isEmpty()) TRAILS.remove(cast.player.getUUID());
        return igniteTrails(cast, matched, detonateDamage);
    }

    /** Detonates and consumes every friendly trail intersecting a corridor (e.g. Red Blade Q's 10-block Fissure Wave). */
    public static int detonateIntersectingLine(Cast cast, Vec3 from, Vec3 to, double halfWidth, float detonateDamage) {
        List<Trail> list = TRAILS.get(cast.player.getUUID());
        if (list == null || list.isEmpty()) return 0;
        ServerLevel level = (ServerLevel) cast.player.level();
        long now = level.getGameTime();
        double maxDist = halfWidth + HALF_WIDTH;
        List<Trail> matched = new ArrayList<>();
        Iterator<Trail> it = list.iterator();
        while (it.hasNext()) {
            Trail trail = it.next();
            if (trail.level != level || now >= trail.expiresAt) {
                it.remove();
                continue;
            }
            if (segmentsWithinHorizontal(trail.start, trail.end, from, to, maxDist)) {
                it.remove();
                matched.add(trail);
            }
        }
        if (list.isEmpty()) TRAILS.remove(cast.player.getUUID());
        return igniteTrails(cast, matched, detonateDamage);
    }

    /** Detonates and consumes every friendly trail touching a circular landing area (R-A). */
    public static int detonateInRadius(Cast cast, Vec3 center, double radius, float detonateDamage) {
        List<Trail> list = TRAILS.get(cast.player.getUUID());
        if (list == null || list.isEmpty()) return 0;
        ServerLevel level = (ServerLevel) cast.player.level();
        long now = level.getGameTime();
        double limit = radius + HALF_WIDTH;
        List<Trail> matched = new ArrayList<>();
        Iterator<Trail> it = list.iterator();
        while (it.hasNext()) {
            Trail trail = it.next();
            if (trail.level != level || now >= trail.expiresAt) {
                it.remove();
                continue;
            }
            if (distanceToSegmentHorizontal(center, trail.start, trail.end) <= limit) {
                it.remove();
                matched.add(trail);
            }
        }
        if (list.isEmpty()) TRAILS.remove(cast.player.getUUID());
        return igniteTrails(cast, matched, detonateDamage);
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
        long now = level.getGameTime();
        AbilitySkill wSkill = FirstGroupSkills.node("fenjue", 3);
        Cast wCast = wSkill == null ? null : AbilityRuntime.context(player, wSkill);

        Iterator<Trail> it = list.iterator();
        while (it.hasNext()) {
            Trail trail = it.next();
            if (trail.level != level) {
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
                it.remove();
                continue;
            }
            if ((now - trail.createdAt) % SLOW_REFRESH_TICKS == 0) {
                renderTrail(level, trail);
                if (wCast != null) applySlow(wCast, trail);
            }
        }
        if (list.isEmpty()) TRAILS.remove(player.getUUID());
    }

    public static void clear(ServerPlayer player) {
        if (player == null) return;
        TRAILS.remove(player.getUUID());
    }

    public static void clearAll() {
        TRAILS.clear();
    }

    private static int igniteTrails(Cast cast, List<Trail> matched, float detonateDamage) {
        if (matched.isEmpty()) return 0;
        ServerLevel level = (ServerLevel) cast.player.level();
        Set<UUID> damaged = new HashSet<>();
        for (Trail trail : matched) {
            for (LivingEntity enemy : enemiesOnTrail(cast, trail, HALF_WIDTH + 0.45)) {
                if (damaged.add(enemy.getUUID())) {
                    cast.damageRapid(enemy, detonateDamage, DamageCalc.Kind.PHYSICAL);
                }
            }
            double len = trail.start.distanceTo(trail.end);
            int bursts = Math.max(2, (int) Math.ceil(len / 2.2));
            for (int i = 0; i <= bursts; i++) {
                Vec3 pt = trail.start.lerp(trail.end, i / (double) bursts);
                AbilityVisuals.burst(cast, pt, 1.8);
                level.sendParticles(ParticleTypes.LAVA, pt.x, pt.y + 0.35, pt.z, 5, 0.5, 0.25, 0.5, 0.05);
                level.sendParticles(ParticleTypes.FLAME, pt.x, pt.y + 0.25, pt.z, 8, 0.6, 0.2, 0.6, 0.05);
            }
            Vec3 mid = trail.start.lerp(trail.end, 0.5);
            level.playSound(null, mid.x, mid.y + 0.5, mid.z,
                    SoundEvents.GENERIC_EXPLODE.value(), SoundSource.PLAYERS, 0.75f, 1.2f);
        }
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

    private static void renderTrail(ServerLevel level, Trail trail) {
        double len = trail.start.distanceTo(trail.end);
        int samples = Math.max(3, (int) Math.ceil(len / 0.9));
        DustParticleOptions dust = trail.magma ? MAGMA_EMBER : TRAIL_EMBER;
        for (int i = 0; i <= samples; i++) {
            Vec3 pt = trail.start.lerp(trail.end, i / (double) samples);
            level.sendParticles(dust, pt.x, pt.y + 0.14, pt.z, trail.magma ? 3 : 2, 0.45, 0.08, 0.45, 0.01);
            if (trail.magma && i % 2 == 0) {
                level.sendParticles(ParticleTypes.LAVA, pt.x, pt.y + 0.18, pt.z, 1, 0.35, 0.08, 0.35, 0.01);
            } else if (i % 2 == 0) {
                level.sendParticles(ParticleTypes.FLAME, pt.x, pt.y + 0.15, pt.z, 1, 0.35, 0.06, 0.35, 0.01);
            }
        }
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
