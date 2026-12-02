package com.myriad.character.skills.sulan.rework;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.rework.FirstGroupSkills;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Battlefield medium for Sulan: up to 3 FIFO non-destructible Wind Eyes lasting 8 real seconds (160 ticks).
 * Independent of ActionTime; cleared uniformly on death, role switch, logout, dimension change, or reset.
 */
public final class WindEyes {
    public static final int MAX_EYES = 3;
    public static final int LIFETIME_TICKS = 160;
    public static final double TRIGGER_RADIUS = 2.2;
    public static final double MAX_VERTICAL_DIFF = 2.5;
    public static final String COUNTER_KEY = "g1_sulan_wind_eyes";

    public record Eye(int id, UUID owner, ServerLevel level, Vec3 pos, long createdAt, long expiresAt) {
        public int remainingTicks(long now) {
            return (int) Math.max(0, expiresAt - now);
        }
    }

    private static final AtomicInteger NEXT_ID = new AtomicInteger();
    private static final Map<UUID, List<Eye>> EYES = new HashMap<>();

    private WindEyes() {}

    public static Eye spawn(ServerPlayer player, Vec3 desired, Vec3 safeOrigin) {
        if (player == null || desired == null || !AbilityRuntime.valid(player)) return null;
        PlayerData data = PlayerDataProvider.get(player);
        if (!"sulan".equals(data.getCharacterId())) return null;
        ServerLevel level = (ServerLevel) player.level();
        Vec3 fallback = safeOrigin != null ? safeOrigin : player.position();
        Vec3 pos = resolveSafePosition(player, level, desired, fallback);
        if (pos == null) return null;

        long now = level.getGameTime();
        List<Eye> list = EYES.computeIfAbsent(player.getUUID(), ignored -> new ArrayList<>());
        pruneExpired(player, list, level, now, false);

        AbilityRuntime.Cast visualCast = visualCast(player);
        while (list.size() >= MAX_EYES) {
            Eye evicted = list.removeFirst();
            if (visualCast != null) WindVisuals.windEyeExpire(visualCast, evicted.pos());
        }

        Eye eye = new Eye(NEXT_ID.incrementAndGet(), player.getUUID(), level, pos, now, now + LIFETIME_TICKS);
        list.add(eye);
        syncCount(player, data, list.size());
        if (visualCast != null) WindVisuals.windEyeSpawn(visualCast, pos);
        return eye;
    }

    public static Eye spawnAt(ServerPlayer player, Vec3 exactPos) {
        return spawn(player, exactPos, exactPos);
    }

    public static List<Eye> active(ServerPlayer player) {
        if (player == null) return List.of();
        List<Eye> list = EYES.get(player.getUUID());
        if (list == null || list.isEmpty()) return List.of();
        ServerLevel level = (ServerLevel) player.level();
        long now = level.getGameTime();
        boolean changed = pruneExpired(player, list, level, now, true);
        if (changed) {
            if (list.isEmpty()) EYES.remove(player.getUUID());
            syncCount(player, PlayerDataProvider.get(player), list.size());
        }
        return List.copyOf(list);
    }

    public static int count(ServerPlayer player) {
        return active(player).size();
    }

    public static Eye findFirstOnSegment(ServerPlayer player, Vec3 from, Vec3 to, double radius, int excludeId) {
        List<Eye> eyes = active(player);
        if (eyes.isEmpty() || from == null || to == null) return null;
        double dx = to.x - from.x;
        double dz = to.z - from.z;
        double lenSqr = dx * dx + dz * dz;
        double radiusSqr = radius * radius;
        Eye best = null;
        double bestT = Double.MAX_VALUE;
        for (Eye eye : eyes) {
            if (excludeId > 0 && eye.id() == excludeId) continue;
            double t = lenSqr < 1.0E-8
                    ? 0.0
                    : Math.clamp(((eye.pos().x - from.x) * dx + (eye.pos().z - from.z) * dz) / lenSqr, 0.0, 1.0);
            double closestX = from.x + dx * t;
            double closestZ = from.z + dz * t;
            double closestY = from.y + (to.y - from.y) * t;
            double hDistSqr = (eye.pos().x - closestX) * (eye.pos().x - closestX)
                    + (eye.pos().z - closestZ) * (eye.pos().z - closestZ);
            if (hDistSqr <= radiusSqr && Math.abs(eye.pos().y - closestY) <= MAX_VERTICAL_DIFF) {
                if (t < bestT) {
                    bestT = t;
                    best = eye;
                }
            }
        }
        return best;
    }

    public static List<Eye> withinRange(ServerPlayer player, Vec3 center, double radius, boolean requireUnobstructed) {
        List<Eye> eyes = active(player);
        if (eyes.isEmpty() || center == null) return List.of();
        double maxDistSqr = radius * radius + 1.0E-4;
        List<Eye> matched = new ArrayList<>();
        for (Eye eye : eyes) {
            if (eye.pos().distanceToSqr(center) > maxDistSqr) continue;
            if (requireUnobstructed && !hasUnobstructedLine(player, eye.pos())) continue;
            matched.add(eye);
        }
        matched.sort(Comparator.comparingDouble(eye -> eye.pos().distanceToSqr(center)));
        return matched;
    }

    public static boolean hasUnobstructedLine(ServerPlayer player, Vec3 eyePos) {
        if (player == null || eyePos == null) return false;
        ServerLevel level = (ServerLevel) player.level();
        Vec3 lowFrom = player.position().add(0, 0.5, 0);
        Vec3 lowTo = eyePos.add(0, 0.5, 0);
        if (level.clip(new ClipContext(lowFrom, lowTo, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player))
                .getType() != HitResult.Type.MISS) {
            return false;
        }
        Vec3 highFrom = player.position().add(0, 1.2, 0);
        Vec3 highTo = eyePos.add(0, 1.2, 0);
        return level.clip(new ClipContext(highFrom, highTo, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player))
                .getType() == HitResult.Type.MISS;
    }

    /** Detonates an active Wind Eye by ID, syncing the counter and triggering Passive B. */
    public static boolean detonate(ServerPlayer player, int eyeId) {
        if (player == null || eyeId <= 0) return false;
        List<Eye> list = EYES.get(player.getUUID());
        if (list == null || list.isEmpty()) return false;
        ServerLevel level = (ServerLevel) player.level();
        long now = level.getGameTime();
        pruneExpired(player, list, level, now, true);
        boolean removed = list.removeIf(eye -> eye.id() == eyeId);
        if (list.isEmpty()) EYES.remove(player.getUUID());
        syncCount(player, PlayerDataProvider.get(player), list.size());
        if (removed) {
            WindComboBladeSkill.onEyeDetonated(player);
        }
        return removed;
    }

    public static List<Eye> detonateAll(ServerPlayer player, Collection<Integer> eyeIds) {
        if (player == null || eyeIds == null || eyeIds.isEmpty()) return List.of();
        List<Eye> activeNow = active(player);
        Map<Integer, Eye> byId = new HashMap<>();
        for (Eye eye : activeNow) byId.put(eye.id(), eye);
        List<Eye> detonated = new ArrayList<>();
        for (int id : eyeIds) {
            Eye target = byId.get(id);
            if (target != null && detonate(player, id)) {
                detonated.add(target);
            }
        }
        return detonated;
    }

    public static void tick(ServerPlayer player) {
        if (player == null) return;
        PlayerData data = PlayerDataProvider.get(player);
        if (!AbilityRuntime.valid(player) || !"sulan".equals(data.getCharacterId())) {
            clear(player);
            return;
        }
        List<Eye> list = EYES.get(player.getUUID());
        if (list == null || list.isEmpty()) {
            if (data.getBuff(COUNTER_KEY) != 0) syncCount(player, data, 0);
            return;
        }
        ServerLevel level = (ServerLevel) player.level();
        long now = level.getGameTime();
        boolean changed = pruneExpired(player, list, level, now, true);
        if (list.isEmpty()) {
            EYES.remove(player.getUUID());
        }
        if (changed || data.getBuff(COUNTER_KEY) != list.size()) {
            syncCount(player, data, list.size());
        }
        if (!list.isEmpty() && now % 4 == 0) {
            AbilityRuntime.Cast visualCast = visualCast(player);
            if (visualCast != null) {
                for (Eye eye : list) {
                    double ratio = eye.remainingTicks(now) / (double) LIFETIME_TICKS;
                    WindVisuals.windEyeIdle(visualCast, eye.pos(), ratio);
                }
            }
        }
    }

    public static void clear(ServerPlayer player) {
        if (player == null) return;
        List<Eye> removed = EYES.remove(player.getUUID());
        PlayerData data = PlayerDataProvider.get(player);
        boolean hadCounter = data.getBuff(COUNTER_KEY) != 0;
        if (hadCounter) {
            data.setBuff(COUNTER_KEY, 0);
        }
        if (removed != null && !removed.isEmpty() || hadCounter) {
            if (player.connection != null) PlayerDataProvider.syncToClient(player);
        }
    }

    public static void clearAll() {
        EYES.clear();
    }

    private static boolean pruneExpired(ServerPlayer player, List<Eye> list, ServerLevel level, long now, boolean emitExpire) {
        boolean changed = false;
        AbilityRuntime.Cast visualCast = null;
        Iterator<Eye> it = list.iterator();
        while (it.hasNext()) {
            Eye eye = it.next();
            if (eye.level() != level || now >= eye.expiresAt()) {
                it.remove();
                changed = true;
                if (emitExpire && eye.level() == level) {
                    if (visualCast == null) visualCast = visualCast(player);
                    if (visualCast != null) WindVisuals.windEyeExpire(visualCast, eye.pos());
                }
            }
        }
        return changed;
    }

    private static void syncCount(ServerPlayer player, PlayerData data, int count) {
        int clamped = Math.clamp(count, 0, MAX_EYES);
        if (data.getBuff(COUNTER_KEY) != clamped) {
            data.setBuff(COUNTER_KEY, clamped);
            if (player.connection != null) PlayerDataProvider.syncToClient(player);
        }
    }

    private static AbilityRuntime.Cast visualCast(ServerPlayer player) {
        AbilitySkill node = FirstGroupSkills.node("sulan", 4);
        return node == null ? null : AbilityRuntime.context(player, node);
    }

    /** Clips against solid walls from safeOrigin toward desired and settles Y onto ground when floor exists. */
    private static Vec3 resolveSafePosition(ServerPlayer player, ServerLevel level, Vec3 desired, Vec3 safeOrigin) {
        if (!Double.isFinite(desired.x) || !Double.isFinite(desired.y) || !Double.isFinite(desired.z)) return null;
        Vec3 clipped = desired;
        Vec3 from = safeOrigin.add(0, 0.9, 0);
        Vec3 to = desired.add(0, 0.9, 0);
        Vec3 delta = to.subtract(from);
        if (delta.lengthSqr() > 1.0E-6) {
            var hit = level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
            if (hit.getType() != HitResult.Type.MISS) {
                Vec3 dir = delta.normalize();
                double dist = Math.max(0.0, from.distanceTo(hit.getLocation()) - 0.45);
                Vec3 pre = from.add(dir.scale(dist));
                clipped = new Vec3(pre.x, desired.y, pre.z);
            }
        }
        BlockPos checkBlock = BlockPos.containing(clipped);
        if (!level.hasChunkAt(checkBlock) || !level.getWorldBorder().isWithinBounds(checkBlock)) {
            clipped = safeOrigin;
            checkBlock = BlockPos.containing(clipped);
            if (!level.hasChunkAt(checkBlock) || !level.getWorldBorder().isWithinBounds(checkBlock)) return null;
        }
        var floor = level.clip(new ClipContext(
                new Vec3(clipped.x, clipped.y + 1.5, clipped.z),
                new Vec3(clipped.x, clipped.y - 3.0, clipped.z),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        Vec3 settled = clipped;
        if (floor.getType() == HitResult.Type.BLOCK && floor.getDirection() == Direction.UP) {
            Vec3 candidate = new Vec3(clipped.x, floor.getLocation().y + 0.05, clipped.z);
            BlockPos inside = BlockPos.containing(candidate.add(0, 0.25, 0));
            if (level.getBlockState(inside).getCollisionShape(level, inside).isEmpty()) {
                settled = candidate;
            }
        } else {
            BlockPos inside = BlockPos.containing(settled.add(0, 0.25, 0));
            if (!level.getBlockState(inside).getCollisionShape(level, inside).isEmpty()) {
                settled = safeOrigin;
            }
        }
        return settled;
    }
}
