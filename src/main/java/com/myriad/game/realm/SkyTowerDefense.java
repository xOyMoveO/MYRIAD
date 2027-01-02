package com.myriad.game.realm;

import com.myriad.combat.DamageCalc;
import com.myriad.combat.NpcCombat;
import com.myriad.game.Faction;
import com.myriad.game.arena.CloudforgeEvents;
import com.myriad.game.lane.LaneSystem;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** Q77: Deep-stage tower anti-air celestial rings and nearby jammers.
 * Uses real living DefenseTowerEntity bodies and line of sight. Jamming disables only the
 * extra anti-air ring while normal tower fire continues uninterrupted.
 */
public final class SkyTowerDefense {
    public static final long ACTIVE_TICK = RealmClock.Stage.DEEP.tick;
    public static final double RANGE = 16.0;
    public static final double MIN_ALTITUDE = 4.5;
    public static final int LOCK_TICKS = 30;
    public static final int POST_HIT_COOLDOWN = 40;
    public static final double JAM_RADIUS = 6.0;
    public static final int JAM_DURATION = 160;
    public static final int JAM_COOLDOWN = 400;

    public record Lock(UUID towerId, Vec3 towerPos, int ticks) {}

    private final Map<UUID, Long> jammedUntil = new HashMap<>();
    private final Map<UUID, Long> jamCooldownUntil = new HashMap<>();
    private final Map<UUID, Lock> locks = new HashMap<>();
    private final Map<UUID, Long> immuneUntil = new HashMap<>();

    public boolean isJammed(UUID towerId, long battleTick) {
        return battleTick < jammedUntil.getOrDefault(towerId, Long.MIN_VALUE);
    }

    public Lock lockOf(UUID playerId) { return locks.get(playerId); }

    public int lockTicks(UUID playerId) {
        var lock = locks.get(playerId);
        return lock == null ? 0 : lock.ticks;
    }

    private LaneSystem.ActiveTower jamTarget(ServerLevel level, ServerPlayer player, Faction playerTeam, long battleTick) {
        if (battleTick < ACTIVE_TICK || playerTeam == null || !CloudforgeEvents.canAct(player)) return null;
        LaneSystem.ActiveTower best = null;
        double bestDist = JAM_RADIUS * JAM_RADIUS;
        var feet = player.position();
        for (var tower : LaneSystem.activeTowers(level)) {
            if (tower.faction() == playerTeam) continue;
            UUID id = tower.entity().getUUID();
            if (battleTick < jamCooldownUntil.getOrDefault(id, Long.MIN_VALUE)) continue;
            double dy = Math.abs(feet.y - tower.position().y);
            if (dy > 3.5) continue;
            double dx = feet.x - tower.position().x, dz = feet.z - tower.position().z;
            double d2 = dx * dx + dz * dz;
            if (d2 <= bestDist) {
                bestDist = d2;
                best = tower;
            }
        }
        return best;
    }

    public boolean canJam(ServerLevel level, ServerPlayer player, Faction playerTeam, long battleTick) {
        return jamTarget(level, player, playerTeam, battleTick) != null;
    }

    /** Disable a living hostile tower's anti-air ring for 8s without affecting its regular cannon fire. */
    public boolean jam(ServerLevel level, ServerPlayer player, Faction playerTeam, long battleTick) {
        var target = jamTarget(level, player, playerTeam, battleTick);
        if (target == null) return false;
        UUID id = target.entity().getUUID();
        jammedUntil.put(id, battleTick + JAM_DURATION);
        jamCooldownUntil.put(id, battleTick + JAM_COOLDOWN);
        locks.values().removeIf(lock -> lock.towerId.equals(id));
        var top = target.position().add(0, target.entity().getBbHeight() + 0.6, 0);
        level.sendParticles(ParticleTypes.SMOKE, top.x, top.y, top.z, 12, 0.8, 0.25, 0.8, 0.02);
        return true;
    }

    /** Track anti-air lock for one live participant. Returns true when a completed lock fires and interrupts glide. */
    public boolean tickPlayer(ServerLevel level, ServerPlayer player, Faction playerTeam,
                              long battleTick, boolean gliding) {
        UUID id = player.getUUID();
        if (battleTick < ACTIVE_TICK || playerTeam == null || !CloudforgeEvents.live(player)) {
            locks.remove(id);
            return false;
        }
        if (battleTick < immuneUntil.getOrDefault(id, Long.MIN_VALUE)) {
            locks.remove(id);
            return false;
        }
        var feet = player.position();
        LaneSystem.ActiveTower best = null;
        double bestDist = RANGE * RANGE;
        for (var tower : LaneSystem.activeTowers(level)) {
            if (tower.faction() == playerTeam) continue;
            if (isJammed(tower.entity().getUUID(), battleTick)) continue;
            boolean airborneThreat = gliding || (!player.onGround() && feet.y >= tower.position().y + MIN_ALTITUDE);
            if (!airborneThreat) continue;
            double dx = feet.x - tower.position().x, dz = feet.z - tower.position().z;
            double d2 = dx * dx + dz * dz;
            if (d2 > bestDist || !tower.entity().hasLineOfSight(player)) continue;
            bestDist = d2;
            best = tower;
        }
        if (best == null) {
            locks.remove(id);
            return false;
        }
        UUID towerId = best.entity().getUUID();
        var previous = locks.get(id);
        int nextTicks = previous != null && previous.towerId.equals(towerId) ? previous.ticks + 1 : 1;
        if (nextTicks >= LOCK_TICKS) {
            locks.remove(id);
            immuneUntil.put(id, battleTick + POST_HIT_COOLDOWN);
            NpcCombat.environmentHit(player, player.getMaxHealth() * 0.14f, DamageCalc.Kind.MAGIC);
            var top = best.position().add(0, best.entity().getBbHeight() + 0.5, 0);
            var targetPoint = player.getBoundingBox().getCenter();
            for (int step = 1; step <= 6; step++) {
                var p = top.lerp(targetPoint, step / 6.0);
                level.sendParticles(ParticleTypes.END_ROD, p.x, p.y, p.z, 2, 0.08, 0.08, 0.08, 0.01);
            }
            return true;
        }
        locks.put(id, new Lock(towerId, best.position(), nextTicks));
        return false;
    }

    public void clearPlayer(UUID id) {
        locks.remove(id);
        immuneUntil.remove(id);
    }

    public void clearAll() {
        jammedUntil.clear();
        jamCooldownUntil.clear();
        locks.clear();
        immuneUntil.clear();
    }
}
