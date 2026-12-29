package com.myriad.character.skills.sulan;

import com.myriad.game.duel.DuelClock;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.FirstGroupSkills;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.Packets;
import com.myriad.network.payload.SulanEyesPayload;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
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
 * Server resolution and client previews share {@link #selectFirstOnSegment(List, Vec3, Vec3, double, long, int)}.
 */
public final class WindEyes {
    public static final int MAX_EYES = 3;
    public static final int LIFETIME_TICKS = 160;
    public static final double TRIGGER_RADIUS = 2.2;
    public static final double MAX_VERTICAL_DIFF = 2.5;
    public static final double BOUNDARY_EPSILON = 1.0E-6;
    public static final double SEGMENT_TIE_EPSILON = 1.0E-5;
    public static final String COUNTER_KEY = "g1_sulan_wind_eyes";

    /** Distinguishes normal consumption, eviction, expiry and full reset for both clients and observers. */
    public enum RemovalReason {
        NONE(0), DETONATED(1), EVICTED(2), EXPIRED(3), RESET(4);

        public final int code;

        RemovalReason(int code) {
            this.code = code;
        }

        public static RemovalReason fromCode(int code) {
            for (RemovalReason reason : values()) {
                if (reason.code == code) return reason;
            }
            return NONE;
        }
    }

    public record Eye(int id, UUID owner, ServerLevel level, Vec3 pos, long createdAt, long expiresAt) {
        public int remainingTicks(long now) {
            return (int) Math.max(0, Math.min(LIFETIME_TICKS, expiresAt - now));
        }

        public boolean activeAt(long now) {
            return now < expiresAt;
        }

        public EyeRef ref() {
            return new EyeRef(id, pos, createdAt, expiresAt);
        }
    }

    /** Pure query identity shared by the server and client local previews. */
    public record EyeRef(int id, Vec3 pos, long createdAt, long expiresAt) {}

    private static final class OwnerState {
        int lastRemovalReason = RemovalReason.NONE.code;
        int lastRemovedId;
        int qWindowTicks;
        int qStage;
        int lockedFirstEyeId;
    }

    private static final AtomicInteger NEXT_ID = new AtomicInteger();
    private static final AtomicLong NEXT_SEQ = new AtomicLong();
    private static final Map<UUID, List<Eye>> EYES = new HashMap<>();
    private static final Map<UUID, OwnerState> OWNER_STATES = new HashMap<>();

    private WindEyes() {}

    public static Eye spawn(ServerPlayer player, Vec3 desired, Vec3 safeOrigin) {
        if (player == null || desired == null || !AbilityRuntime.valid(player)) return null;
        PlayerData data = PlayerDataProvider.get(player);
        if (!"sulan".equals(data.getCharacterId())) return null;
        ServerLevel level = (ServerLevel) player.level();
        Vec3 fallback = safeOrigin != null ? safeOrigin : player.position();
        Vec3 pos = resolveSafePosition(player, level, desired, fallback);
        if (pos == null) return null;

        long now = DuelClock.now(player);
        List<Eye> list = EYES.computeIfAbsent(player.getUUID(), ignored -> new ArrayList<>());
        Set<ServerLevel> oldLevels = new HashSet<>();
        pruneEyes(player, list, level, now, true, oldLevels);

        AbilityRuntime.Cast visualCast = null;
        while (list.size() >= MAX_EYES) {
            Eye evicted = list.removeFirst();
            if (visualCast == null) visualCast = visualCast(player);
            evict(player, evicted, visualCast);
        }

        Eye eye = new Eye(NEXT_ID.incrementAndGet(), player.getUUID(), level, pos, now, now + LIFETIME_TICKS);
        list.add(eye);
        syncCount(player, data, list.size());
        if (visualCast == null) visualCast = visualCast(player);
        if (visualCast != null) WindVisuals.windEyeSpawn(visualCast, pos);
        syncSnapshots(player);
        syncOldLevels(player, oldLevels);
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
        long now = DuelClock.now(player);
        Set<ServerLevel> oldLevels = new HashSet<>();
        boolean changed = pruneEyes(player, list, level, now, true, oldLevels);
        if (changed) {
            if (list.isEmpty()) EYES.remove(player.getUUID());
            syncCount(player, PlayerDataProvider.get(player), list.size());
            syncSnapshots(player);
            syncOldLevels(player, oldLevels);
        }
        return List.copyOf(list);
    }

    public static int count(ServerPlayer player) {
        return active(player).size();
    }

    /**
     * Pure, stable first-eye selection along a segment.
     * Expired eyes are skipped before any geometric test; boundaries are inclusive with a 1e-6 tolerance.
     * Projection ties within 1e-5 resolve by earlier createdAt, then ascending id.
     */
    public static EyeRef selectFirstOnSegment(List<EyeRef> eyes, Vec3 from, Vec3 to, double radius,
                                              long now, int excludeId) {
        if (eyes == null || from == null || to == null) return null;
        double dx = to.x - from.x;
        double dz = to.z - from.z;
        double dy = to.y - from.y;
        double lenSqr = dx * dx + dz * dz;
        EyeRef best = null;
        double bestT = 0.0;
        for (EyeRef eye : eyes) {
            if (eye == null || eye.pos() == null) continue;
            if (excludeId > 0 && eye.id() == excludeId) continue;
            if (now >= eye.expiresAt()) continue;
            double t = lenSqr < 1.0E-8
                    ? 0.0
                    : Math.clamp(((eye.pos().x - from.x) * dx + (eye.pos().z - from.z) * dz) / lenSqr, 0.0, 1.0);
            double closestX = from.x + dx * t;
            double closestY = from.y + dy * t;
            double closestZ = from.z + dz * t;
            double hx = eye.pos().x - closestX;
            double hz = eye.pos().z - closestZ;
            double horizontal = Math.sqrt(hx * hx + hz * hz);
            if (horizontal > radius + BOUNDARY_EPSILON) continue;
            if (Math.abs(eye.pos().y - closestY) > MAX_VERTICAL_DIFF + BOUNDARY_EPSILON) continue;
            if (best == null || betterSegmentCandidate(t, eye, bestT, best)) {
                best = eye;
                bestT = t;
            }
        }
        return best;
    }

    private static boolean betterSegmentCandidate(double t, EyeRef eye, double bestT, EyeRef best) {
        if (t < bestT - SEGMENT_TIE_EPSILON) return true;
        if (Math.abs(t - bestT) <= SEGMENT_TIE_EPSILON) {
            if (eye.createdAt() != best.createdAt()) return eye.createdAt() < best.createdAt();
            return eye.id() < best.id();
        }
        return false;
    }

    public static Eye findFirstOnSegment(ServerPlayer player, Vec3 from, Vec3 to, double radius, int excludeId) {
        List<Eye> eyes = active(player);
        if (eyes.isEmpty() || from == null || to == null) return null;
        long now = DuelClock.now(player);
        List<EyeRef> refs = new ArrayList<>(eyes.size());
        for (Eye eye : eyes) refs.add(eye.ref());
        EyeRef selected = selectFirstOnSegment(refs, from, to, radius, now, excludeId);
        if (selected == null) return null;
        for (Eye eye : eyes) {
            if (eye.id() == selected.id()) return eye;
        }
        return null;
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
        matched.sort(Comparator.comparingDouble((Eye eye) -> eye.pos().distanceToSqr(center))
                .thenComparingLong(Eye::createdAt)
                .thenComparingInt(Eye::id));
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
        long now = DuelClock.now(player);
        Set<ServerLevel> oldLevels = new HashSet<>();
        boolean pruned = pruneEyes(player, list, level, now, true, oldLevels);
        Eye target = null;
        for (Eye eye : list) {
            if (eye.id() == eyeId) {
                target = eye;
                break;
            }
        }
        boolean removed = target != null && list.remove(target);
        if (removed) noteRemoval(player, eyeId, RemovalReason.DETONATED);
        if (list.isEmpty()) EYES.remove(player.getUUID());
        syncCount(player, PlayerDataProvider.get(player), list.size());
        if (pruned || removed) {
            syncSnapshots(player);
            syncOldLevels(player, oldLevels);
        }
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
            if (data.getBuff(COUNTER_KEY) != 0) {
                data.setBuff(COUNTER_KEY, 0);
                if (player.connection != null) PlayerDataProvider.syncToClient(player);
                syncSnapshots(player);
            }
            return;
        }
        ServerLevel level = (ServerLevel) player.level();
        long now = DuelClock.now(player);
        Set<ServerLevel> oldLevels = new HashSet<>();
        boolean changed = pruneEyes(player, list, level, now, true, oldLevels);
        if (list.isEmpty()) {
            EYES.remove(player.getUUID());
        }
        if (changed || data.getBuff(COUNTER_KEY) != list.size()) {
            syncCount(player, data, list.size());
        }
        boolean refresh = !list.isEmpty() && now % 4 == 0;
        if (refresh) {
            AbilityRuntime.Cast visualCast = visualCast(player);
            if (visualCast != null) {
                for (Eye eye : list) {
                    double ratio = eye.remainingTicks(now) / (double) LIFETIME_TICKS;
                    WindVisuals.windEyeIdle(visualCast, eye.pos(), ratio);
                }
            }
        }
        if (changed || refresh) {
            syncSnapshots(player);
            syncOldLevels(player, oldLevels);
        }
    }

    public static void clear(ServerPlayer player) {
        if (player == null) return;
        List<Eye> removed = EYES.remove(player.getUUID());
        Set<ServerLevel> oldLevels = new HashSet<>();
        if (removed != null) {
            for (Eye eye : removed) {
                if (eye.level() != player.level()) oldLevels.add(eye.level());
            }
        }
        OwnerState existing = OWNER_STATES.get(player.getUUID());
        boolean hadEyes = removed != null && !removed.isEmpty();
        boolean hadReserved = existing != null
                && (existing.qWindowTicks != 0 || existing.qStage != 0 || existing.lockedFirstEyeId != 0);
        PlayerData data = PlayerDataProvider.get(player);
        boolean hadCounter = data.getBuff(COUNTER_KEY) != 0;
        if (!hadEyes && !hadReserved && !hadCounter) return;
        OwnerState st = state(player.getUUID());
        st.lastRemovalReason = RemovalReason.RESET.code;
        st.lastRemovedId = hadEyes ? removed.getLast().id() : 0;
        st.qWindowTicks = 0;
        st.qStage = 0;
        st.lockedFirstEyeId = 0;
        if (hadCounter) {
            data.setBuff(COUNTER_KEY, 0);
            if (player.connection != null) PlayerDataProvider.syncToClient(player);
        }
        syncSnapshots(player);
        syncOldLevels(player, oldLevels);
    }

    public static void clearAll() {
        EYES.clear();
        OWNER_STATES.clear();
    }

    public static RemovalReason lastRemovalReason(ServerPlayer player) {
        return player == null ? RemovalReason.NONE : lastRemovalReason(player.getUUID());
    }

    public static RemovalReason lastRemovalReason(UUID owner) {
        OwnerState st = owner == null ? null : OWNER_STATES.get(owner);
        return st == null ? RemovalReason.NONE : RemovalReason.fromCode(st.lastRemovalReason);
    }

    public static int lastRemovedId(ServerPlayer player) {
        return player == null ? 0 : lastRemovedId(player.getUUID());
    }

    public static int lastRemovedId(UUID owner) {
        OwnerState st = owner == null ? null : OWNER_STATES.get(owner);
        return st == null ? 0 : st.lastRemovedId;
    }

    /** Reserved per-owner Q tracking state for snapshots; player-private and never serialized for observers. */
    public static void setReservedState(ServerPlayer player, int qWindowTicks, int qStage, int lockedFirstEyeId) {
        if (player == null) return;
        int window = Math.clamp(qWindowTicks, 0, SulanEyesPayload.Q_WINDOW_MAX);
        int stage = Math.clamp(qStage, 0, SulanEyesPayload.Q_STAGE_MAX);
        int lock = 0;
        if (lockedFirstEyeId > 0) {
            long now = DuelClock.now(player);
            List<Eye> live = liveEyes(player.getUUID(), (ServerLevel) player.level(), now);
            for (Eye eye : live) {
                if (eye.id() == lockedFirstEyeId) {
                    lock = lockedFirstEyeId;
                    break;
                }
            }
        }
        OwnerState st = state(player.getUUID());
        boolean changed = st.qWindowTicks != window || st.qStage != stage || st.lockedFirstEyeId != lock;
        st.qWindowTicks = window;
        st.qStage = stage;
        st.lockedFirstEyeId = lock;
        if (changed) syncSnapshots(player);
    }

    public static boolean lockFirstEye(ServerPlayer player, int eyeId) {
        if (player == null || eyeId <= 0) return false;
        long now = DuelClock.now(player);
        boolean live = false;
        for (Eye eye : liveEyes(player.getUUID(), (ServerLevel) player.level(), now)) {
            if (eye.id() == eyeId) {
                live = true;
                break;
            }
        }
        OwnerState st = state(player.getUUID());
        int next = live ? eyeId : 0;
        boolean changed = st.lockedFirstEyeId != next;
        st.lockedFirstEyeId = next;
        if (changed) syncSnapshots(player);
        return live;
    }

    public static void clearLockedFirstEye(ServerPlayer player) {
        if (player == null) return;
        OwnerState st = OWNER_STATES.get(player.getUUID());
        if (st == null || st.lockedFirstEyeId == 0) return;
        st.lockedFirstEyeId = 0;
        syncSnapshots(player);
    }

    public static void setQState(ServerPlayer player, int qWindowTicks, int qStage) {
        if (player == null) return;
        int window = Math.clamp(qWindowTicks, 0, SulanEyesPayload.Q_WINDOW_MAX);
        int stage = Math.clamp(qStage, 0, SulanEyesPayload.Q_STAGE_MAX);
        OwnerState st = state(player.getUUID());
        boolean changed = st.qWindowTicks != window || st.qStage != stage;
        st.qWindowTicks = window;
        st.qStage = stage;
        if (changed) syncSnapshots(player);
    }

    public static int lockedFirstEyeId(ServerPlayer player) {
        if (player == null) return 0;
        OwnerState st = OWNER_STATES.get(player.getUUID());
        if (st == null || st.lockedFirstEyeId <= 0) return 0;
        long now = DuelClock.now(player);
        for (Eye eye : liveEyes(player.getUUID(), (ServerLevel) player.level(), now)) {
            if (eye.id() == st.lockedFirstEyeId) return st.lockedFirstEyeId;
        }
        return 0;
    }

    public static int qWindowTicks(ServerPlayer player) {
        OwnerState st = player == null ? null : OWNER_STATES.get(player.getUUID());
        return st == null ? 0 : st.qWindowTicks;
    }

    public static int qStage(ServerPlayer player) {
        OwnerState st = player == null ? null : OWNER_STATES.get(player.getUUID());
        return st == null ? 0 : st.qStage;
    }

    /**
     * Builds a per-viewer snapshot. Owner views get exact timings and reserved state; observers get only
     * eyes passing VisionSystem.canSeePosition with coarse remaining ticks and zeroed private fields.
     */
    public static SulanEyesPayload snapshotFor(ServerPlayer owner, ServerPlayer viewer, long seq) {
        if (owner == null) return new SulanEyesPayload(0, seq, false, List.of(), 0, 0, 0, 0, 0);
        ServerLevel level = (ServerLevel) owner.level();
        long now = DuelClock.now(owner);
        boolean ownerView = viewer != null && viewer.getUUID().equals(owner.getUUID());
        List<Eye> live = liveEyes(owner.getUUID(), level, now);
        OwnerState st = OWNER_STATES.get(owner.getUUID());
        int lastReason = st == null ? RemovalReason.NONE.code : st.lastRemovalReason;
        int lastRemoved = st == null ? 0 : st.lastRemovedId;
        List<SulanEyesPayload.EyeEntry> entries = new ArrayList<>(live.size());
        for (Eye eye : live) {
            if (ownerView) {
                entries.add(new SulanEyesPayload.EyeEntry(eye.id(), eye.pos().x, eye.pos().y, eye.pos().z,
                        eye.remainingTicks(now)));
            } else {
                if (viewer == null || viewer.level() != owner.level()
                        || !VisionSystem.canSeePosition(viewer, eye.pos().add(0, 0.5, 0))
                        || level.clip(new ClipContext(viewer.getEyePosition(), eye.pos().add(0, 0.5, 0),
                                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, viewer)).getType() != HitResult.Type.MISS) {
                    continue;
                }
                int remaining = eye.remainingTicks(now);
                int coarse = remaining <= SulanEyesPayload.COARSE_NEAR_TICKS
                        ? SulanEyesPayload.COARSE_NEAR_TICKS : SulanEyesPayload.COARSE_FAR_TICKS;
                entries.add(new SulanEyesPayload.EyeEntry(eye.id(), eye.pos().x, eye.pos().y, eye.pos().z, coarse));
            }
        }
        int locked = 0;
        if (ownerView && st != null && st.lockedFirstEyeId > 0) {
            for (Eye eye : live) {
                if (eye.id() == st.lockedFirstEyeId) {
                    locked = st.lockedFirstEyeId;
                    break;
                }
            }
        }
        return new SulanEyesPayload(owner.getId(), seq, ownerView, entries, lastReason, lastRemoved,
                ownerView && st != null ? st.qWindowTicks : 0,
                ownerView && st != null ? st.qStage : 0,
                locked);
    }

    private static void syncSnapshots(ServerPlayer owner) {
        if (owner == null || !(owner.level() instanceof ServerLevel level)) return;
        if (owner.connection != null) {
            Packets.sendToPlayer(owner, snapshotFor(owner, owner, NEXT_SEQ.incrementAndGet()));
        }
        syncObservers(owner, level);
    }

    private static void syncObservers(ServerPlayer owner, ServerLevel level) {
        if (owner == null || level == null) return;
        for (ServerPlayer viewer : level.players()) {
            if (viewer == null || viewer.getUUID().equals(owner.getUUID()) || viewer.connection == null) continue;
            Packets.sendToPlayer(viewer, snapshotFor(owner, viewer, NEXT_SEQ.incrementAndGet()));
        }
    }

    /** Clears observers that last saw this owner's eyes before a dimension change or cross-world prune. */
    private static void syncOldLevels(ServerPlayer owner, Set<ServerLevel> oldLevels) {
        if (owner == null || oldLevels == null || oldLevels.isEmpty()) return;
        for (ServerLevel oldLevel : oldLevels) {
            if (oldLevel == null || oldLevel == owner.level()) continue;
            syncObservers(owner, oldLevel);
        }
    }

    private static void evict(ServerPlayer player, Eye eye, AbilityRuntime.Cast visualCast) {
        noteRemoval(player, eye.id(), RemovalReason.EVICTED);
        if (visualCast != null) WindVisuals.windEyeExpire(visualCast, eye.pos(), RemovalReason.EVICTED);
    }

    private static OwnerState state(UUID owner) {
        return OWNER_STATES.computeIfAbsent(owner, ignored -> new OwnerState());
    }

    private static void noteRemoval(ServerPlayer player, int eyeId, RemovalReason reason) {
        OwnerState st = state(player.getUUID());
        st.lastRemovalReason = reason.code;
        st.lastRemovedId = eyeId;
        if (st.lockedFirstEyeId == eyeId) st.lockedFirstEyeId = 0;
        if (reason == RemovalReason.RESET) {
            st.qWindowTicks = 0;
            st.qStage = 0;
            st.lockedFirstEyeId = 0;
        }
    }

    private static List<Eye> liveEyes(UUID owner, ServerLevel level, long now) {
        List<Eye> all = EYES.get(owner);
        if (all == null || all.isEmpty()) return List.of();
        List<Eye> live = new ArrayList<>(all.size());
        for (Eye eye : all) {
            if (eye.level() == level && now < eye.expiresAt()) live.add(eye);
        }
        return live;
    }

    private static boolean pruneEyes(ServerPlayer player, List<Eye> list, ServerLevel level, long now,
                                     boolean emitVisual, Set<ServerLevel> oldLevels) {
        boolean changed = false;
        AbilityRuntime.Cast visualCast = null;
        Iterator<Eye> it = list.iterator();
        while (it.hasNext()) {
            Eye eye = it.next();
            RemovalReason reason;
            if (eye.level() != level) {
                reason = RemovalReason.RESET;
                if (oldLevels != null) oldLevels.add(eye.level());
            } else if (now >= eye.expiresAt()) {
                reason = RemovalReason.EXPIRED;
            } else {
                continue;
            }
            it.remove();
            changed = true;
            noteRemoval(player, eye.id(), reason);
            if (emitVisual && reason == RemovalReason.EXPIRED) {
                if (visualCast == null) visualCast = visualCast(player);
                if (visualCast != null) WindVisuals.windEyeExpire(visualCast, eye.pos(), reason);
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
