package com.myriad.character.skills.yingxiao;

import com.myriad.game.duel.DuelClock;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityTargeting;
import com.myriad.character.FirstGroupSkills;
import com.myriad.combat.SkillTargets;
import com.myriad.game.lane.VisionSystem;
import com.myriad.network.Packets;
import com.myriad.network.payload.ShadowClonesPayload;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

/**
 * 影刹·夜影「影分身」核心引擎：
 * - 常规影分身（上限 1，存活 4.5s / 90 真实刻，FIFO 覆盖；回影离开点残影 1.5s / 30 真实刻）
 * - 大招影分身（R-A 起手留影 5s / 100 真实刻，期间临时上限 2）
 * - 18 格同步联动、独立 120° 背后角背刺判定、换影与二段回影支持、死亡/换角/断线清理与 HUD 同步。
 */
public final class ShadowClones {
    public static final int REGULAR_MAX = 1;
    public static final int ULTIMATE_MAX = 1;
    public static final int REGULAR_TICKS = 90;
    public static final int REMNANT_TICKS = 30;
    public static final int ULTIMATE_TICKS = 100;
    public static final double LINK_RANGE = 18.0;
    public static final double LINK_RANGE_SQR = LINK_RANGE * LINK_RANGE;

    public static final String BUFF_COUNT = "g1_yingxiao_clones";
    public static final String BUFF_CAP = "g1_yingxiao_clone_cap";
    public static final String BUFF_TTL = "g1_yingxiao_clone_ttl";

    public static final String RETURN_E = "g1_yingxiao_clone_return_e";
    public static final String RETURN_R = "g1_yingxiao_clone_return_r";
    public static final int TOO_FAR = 1, UNSAFE = 2, ROOTED = 3, STUNNED = 4;

    public enum Kind { REGULAR, ULTIMATE }

    public record Clone(int id, UUID owner, Kind kind, ServerLevel level, Vec3 pos, Vec3 facing,
                        long createdAt, long expiresAt) {
        public int remainingTicks(long now) {
            return (int) Math.max(0L, expiresAt - now);
        }

        public boolean isUltimate() {
            return kind == Kind.ULTIMATE;
        }
    }

    private static final class OwnerState {
        Clone regular;
        Clone ultimate;
        boolean vanishStealthActive;
        int syncedCount = -1;
        int syncedCap = -1;
        int syncedTtl = -1;
    }

    private record AttackOrigin(Vec3 pos, boolean fromClone) {}

    private static final AtomicInteger NEXT_ID = new AtomicInteger();
    private static final AtomicLong NEXT_SEQ = new AtomicLong();
    private static final Map<UUID, OwnerState> STATES = new HashMap<>();
    private static final ThreadLocal<Deque<AttackOrigin>> ATTACK_ORIGINS = ThreadLocal.withInitial(ArrayDeque::new);

    private ShadowClones() {}

    public static Clone spawnRegular(ServerPlayer player, Vec3 desiredPos) {
        return spawn(player, Kind.REGULAR, desiredPos, horizontalFacing(player), REGULAR_TICKS);
    }

    public static Clone spawnRemnant(ServerPlayer player, Vec3 desiredPos) {
        return spawn(player, Kind.REGULAR, desiredPos, horizontalFacing(player), REMNANT_TICKS);
    }

    public static Clone spawnUltimate(ServerPlayer player, Vec3 desiredPos, Vec3 facing) {
        return spawn(player, Kind.ULTIMATE, desiredPos, facing, ULTIMATE_TICKS);
    }

    private static Clone spawn(ServerPlayer player, Kind kind, Vec3 desiredPos, Vec3 facing, int durationTicks) {
        if (player == null || desiredPos == null || durationTicks <= 0 || !AbilityRuntime.valid(player)) return null;
        PlayerData data = PlayerDataProvider.get(player);
        if (!"yingxiao".equals(data.getCharacterId())) return null;
        ServerLevel level = player.level();
        Vec3 safePos = resolveGroundPosition(player, level, desiredPos, player.position());
        if (safePos == null) return null;

        long now = DuelClock.now(player);
        OwnerState state = STATES.computeIfAbsent(player.getUUID(), ignored -> new OwnerState());
        pruneExpired(player, state, level, now, false);

        Vec3 dir = facing == null ? horizontalFacing(player) : facing.multiply(1, 0, 1);
        if (dir.lengthSqr() < 1.0E-6) dir = horizontalFacing(player);
        dir = dir.normalize();

        Cast visualCast = visualCast(player);
        if (kind == Kind.REGULAR && state.regular != null) {
            if (visualCast != null) NightVisuals.cloneExpire(visualCast, state.regular.pos());
            state.regular = null;
        }
        if (kind == Kind.ULTIMATE && state.ultimate != null) {
            if (visualCast != null) NightVisuals.cloneExpire(visualCast, state.ultimate.pos());
            state.ultimate = null;
        }

        Clone created = new Clone(NEXT_ID.incrementAndGet(), player.getUUID(), kind, level, safePos, dir,
                now, now + durationTicks);
        if (kind == Kind.REGULAR) state.regular = created;
        else state.ultimate = created;

        if (visualCast != null) NightVisuals.cloneSpawn(visualCast, created);
        syncHud(player, data, state, now);
        syncSnapshots(player);
        return created;
    }

    public static List<Clone> active(ServerPlayer player) {
        if (player == null) return List.of();
        OwnerState state = STATES.get(player.getUUID());
        if (state == null) return List.of();
        ServerLevel level = player.level();
        long now = DuelClock.now(player);
        boolean changed = pruneExpired(player, state, level, now, true);
        if (changed) {
            syncHud(player, PlayerDataProvider.get(player), state, now);
            syncSnapshots(player);
        }
        List<Clone> result = new ArrayList<>(2);
        if (state.regular != null) result.add(state.regular);
        if (state.ultimate != null) result.add(state.ultimate);
        return List.copyOf(result);
    }

    public static List<Clone> linkedClones(ServerPlayer player) {
        if (player == null || !player.isAlive() || player.isRemoved()) return List.of();
        ServerLevel level = player.level();
        Vec3 pos = player.position();
        List<Clone> linked = new ArrayList<>(2);
        for (Clone clone : active(player)) {
            if (clone.level() == level && clone.pos().distanceToSqr(pos) <= LINK_RANGE_SQR + 1.0E-4) {
                linked.add(clone);
            }
        }
        return List.copyOf(linked);
    }

    public static int count(ServerPlayer player) {
        return active(player).size();
    }

    public static int cap(ServerPlayer player) {
        return active(player).stream().anyMatch(Clone::isUltimate) ? REGULAR_MAX + ULTIMATE_MAX : REGULAR_MAX;
    }

    public static Clone get(ServerPlayer player, int cloneId) {
        if (cloneId <= 0) return null;
        for (Clone clone : active(player)) {
            if (clone.id() == cloneId) return clone;
        }
        return null;
    }

    public static boolean isAlive(ServerPlayer player, int cloneId) {
        return get(player, cloneId) != null;
    }

    public static Clone consume(ServerPlayer player, int cloneId) {
        if (player == null || cloneId <= 0) return null;
        OwnerState state = STATES.get(player.getUUID());
        if (state == null) return null;
        ServerLevel level = player.level();
        long now = DuelClock.now(player);
        pruneExpired(player, state, level, now, true);
        Clone removed = null;
        if (state.regular != null && state.regular.id() == cloneId) {
            removed = state.regular;
            state.regular = null;
        } else if (state.ultimate != null && state.ultimate.id() == cloneId) {
            removed = state.ultimate;
            state.ultimate = null;
        }
        if (removed != null) {
            Cast visualCast = visualCast(player);
            if (visualCast != null) NightVisuals.cloneExpire(visualCast, removed.pos());
            syncHud(player, PlayerDataProvider.get(player), state, now);
            syncSnapshots(player);
        }
        return removed;
    }

    /** R-B 换影优先选择 18 格内合法安全落点的常规影，其次大招影。 */
    public static Clone findForSwap(ServerPlayer player) {
        if (player == null) return null;
        OwnerState state = STATES.get(player.getUUID());
        if (state == null) return null;
        ServerLevel level = player.level();
        long now = DuelClock.now(player);
        if (pruneExpired(player, state, level, now, true)) {
            syncHud(player, PlayerDataProvider.get(player), state, now);
            syncSnapshots(player);
        }
        if (canSwapTo(player, state.regular)) return state.regular;
        if (canSwapTo(player, state.ultimate)) return state.ultimate;
        return null;
    }

    private static boolean canSwapTo(ServerPlayer player, Clone clone) {
        return clone != null && clone.level() == player.level()
                && clone.pos().distanceToSqr(player.position()) <= LINK_RANGE_SQR + 1.0E-4
                && AbilityTargeting.canStand(player, clone.pos());
    }

    /** 将指定影分身移动到新坐标（用于 R-B 换影后影分身留在夜影旧位置）。 */
    public static Clone relocate(ServerPlayer player, Clone clone, Vec3 desiredNewPos) {
        if (player == null || clone == null || desiredNewPos == null) return null;
        OwnerState state = STATES.get(player.getUUID());
        if (state == null) return null;
        ServerLevel level = player.level();
        Vec3 safePos = resolveGroundPosition(player, level, desiredNewPos, clone.pos());
        if (safePos == null) safePos = desiredNewPos;
        Clone moved = new Clone(clone.id(), clone.owner(), clone.kind(), level, safePos, clone.facing(),
                clone.createdAt(), clone.expiresAt());
        if (state.regular != null && state.regular.id() == clone.id()) state.regular = moved;
        else if (state.ultimate != null && state.ultimate.id() == clone.id()) state.ultimate = moved;
        else return null;
        Cast visualCast = visualCast(player);
        if (visualCast != null) NightVisuals.cloneSpawn(visualCast, moved);
        syncSnapshots(player);
        return moved;
    }

    /** 120° 背后角判定：以水平朝向反面 ±60°（dot < -0.5）判定。 */
    public static boolean isBehind(Vec3 sourcePos, LivingEntity target) {
        if (sourcePos == null || target == null) return false;
        Vec3 toSource = sourcePos.subtract(target.position()).multiply(1, 0, 1);
        if (toSource.lengthSqr() < 1.0E-8) return false;
        Vec3 look = target.getLookAngle().multiply(1, 0, 1);
        if (look.lengthSqr() < 1.0E-8) look = Vec3.directionFromRotation(0, target.getYRot());
        return toSource.normalize().dot(look.normalize()) < -0.5;
    }

    public static void withCloneOrigin(Vec3 origin, Runnable action) {
        Deque<AttackOrigin> stack = ATTACK_ORIGINS.get();
        stack.push(new AttackOrigin(origin, true));
        try {
            action.run();
        } finally {
            stack.pop();
            if (stack.isEmpty()) ATTACK_ORIGINS.remove();
        }
    }

    public static boolean withCloneOrigin(Vec3 origin, BooleanSupplier action) {
        Deque<AttackOrigin> stack = ATTACK_ORIGINS.get();
        stack.push(new AttackOrigin(origin, true));
        try {
            return action.getAsBoolean();
        } finally {
            stack.pop();
            if (stack.isEmpty()) ATTACK_ORIGINS.remove();
        }
    }

    public static boolean isCloneAttack() {
        AttackOrigin top = ATTACK_ORIGINS.get().peek();
        return top != null && top.fromClone();
    }

    public static Vec3 currentAttackOrigin(ServerPlayer player) {
        AttackOrigin top = ATTACK_ORIGINS.get().peek();
        return top != null ? top.pos() : player.position();
    }

    /** 查询指定影分身位置半径内、视线未被实体墙阻挡的合法敌方单位。 */
    public static List<LivingEntity> enemiesVisibleFrom(Cast c, Vec3 center, double radius) {
        if (c == null || center == null) return List.of();
        ServerLevel level = c.player.level();
        Vec3 eye = center.add(0, Math.min(1.1, c.player.getEyeHeight() * 0.68), 0);
        double r2 = radius * radius;
        return level.getEntitiesOfClass(LivingEntity.class, new AABB(center, center).inflate(radius, 2.0, radius),
                target -> SkillTargets.enemy(c.player, target)
                        && target.position().distanceToSqr(center) <= r2
                        && level.clip(new ClipContext(eye, target.getBoundingBox().getCenter(),
                                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, c.player)).getType() == HitResult.Type.MISS);
    }

    public static void markVanishStealth(ServerPlayer player, boolean active) {
        if (player == null) return;
        OwnerState state = STATES.computeIfAbsent(player.getUUID(), ignored -> new OwnerState());
        state.vanishStealthActive = active;
    }

    public static boolean hasVanishStealth(ServerPlayer player) {
        if (player == null) return false;
        OwnerState state = STATES.get(player.getUUID());
        return state != null && state.vanishStealthActive && player.hasEffect(MobEffects.INVISIBILITY);
    }

    /** 主动破隐瞬间：W「化影」隐身被普攻或施放其他主动技能打断时，在破隐点留下 4.5s 常规影分身。 */
    public static void onActiveStealthBreak(ServerPlayer player, String breakingSkillId) {
        if (player == null) return;
        OwnerState state = STATES.get(player.getUUID());
        if (state == null || !state.vanishStealthActive) return;
        state.vanishStealthActive = false;
        PlayerDataProvider.get(player).setBuff("g1_yingxiao_n2", 0);
        var vanish = FirstGroupSkills.node("yingxiao", 3);
        if (vanish != null) AbilityRuntime.context(player, vanish).memory("vanish_audio").point = player.position();
        // R-B 自行处理无影分身留影或换影；其余破隐动作在当前破隐点留下 4.5s 常规影分身
        if (!"g1_yingxiao_ub".equals(breakingSkillId)) {
            spawnRegular(player, player.position());
        }
    }

    public static void tick(ServerPlayer player) {
        if (player == null) return;
        OwnerState state = STATES.get(player.getUUID());
        if (state == null) return;
        PlayerData data = PlayerDataProvider.get(player);
        if (!"yingxiao".equals(data.getCharacterId()) || !AbilityRuntime.valid(player)) {
            clear(player);
            return;
        }
        if (state.vanishStealthActive && !player.hasEffect(MobEffects.INVISIBILITY)) {
            // 自然到期或外部移除：仅清标记，不触发“主动破隐留影”
            state.vanishStealthActive = false;
        }
        ServerLevel level = player.level();
        long now = DuelClock.now(player);
        boolean pruned = pruneExpired(player, state, level, now, true);
        int e = syncRecastWindow(player, "g1_yingxiao_mb", true);
        int r = syncRecastWindow(player, "g1_yingxiao_ua", false);
        boolean changed = data.getDirectBuff(RETURN_E) != e || data.getDirectBuff(RETURN_R) != r;
        if (changed) {
            data.setBuff(RETURN_E, e);
            data.setBuff(RETURN_R, r);
        }
        if (changed) state.syncedTtl = -1;
        syncHud(player, data, state, now);

        if (state.regular == null && state.ultimate == null) {
            if (pruned) syncSnapshots(player);
            if (!state.vanishStealthActive) STATES.remove(player.getUUID());
            return;
        }
        if (pruned || now % 4 == 0) {
            syncSnapshots(player);
        }
        if (now % 6 == 0) {
            Cast visualCast = visualCast(player);
            if (visualCast != null) {
                if (state.regular != null) NightVisuals.cloneStanding(visualCast, state.regular);
                if (state.ultimate != null) NightVisuals.cloneStanding(visualCast, state.ultimate);
            }
        }
    }

    private static int syncRecastWindow(ServerPlayer player, String skillId, boolean limitedRange) {
        AbilitySkill skill = FirstGroupSkills.byId(skillId);
        if (skill == null) return 0;
        Cast c = AbilityRuntime.context(player, skill);
        var m = c.memory();
        if (m.until <= 0 && m.count <= 0) return 0;
        Clone clone = get(player, m.count);
        if (clone == null || m.until <= c.now()) {
            m.until = 0;
            m.point = null;
            m.count = 0;
            c.buff(skillId + "_recast", 0);
            return 0;
        }
        m.point = clone.pos();
        if (c.data.getBuff("g1_stun") > 0) return STUNNED;
        if (c.data.getBuff("g1_root") > 0) return ROOTED;
        if (limitedRange && m.point.distanceToSqr(player.position()) > LINK_RANGE_SQR + 1.0E-4) return TOO_FAR;
        return c.safe(m.point) ? 0 : UNSAFE;
    }

    public static void clear(ServerPlayer player) {
        if (player == null) return;
        OwnerState state = STATES.remove(player.getUUID());
        PlayerData data = PlayerDataProvider.get(player);
        if (data != null) {
            data.setBuff(BUFF_COUNT, 0);
            data.setBuff(RETURN_E, 0);
            data.setBuff(RETURN_R, 0);
            data.setBuff(BUFF_CAP, 0);
            data.setBuff(BUFF_TTL, 0);
            data.setBuff("g1_yingxiao_mb_recast", 0);
            data.setBuff("g1_yingxiao_ua_recast", 0);
        }
        if (state != null) {
            state.vanishStealthActive = false;
            syncSnapshots(player);
        }
    }

    /** Builds a fog-of-war-safe snapshot of visible clones for a viewer. */
    public static ShadowClonesPayload snapshotFor(ServerPlayer owner, ServerPlayer viewer, long seq) {
        if (owner == null) return new ShadowClonesPayload(0, new UUID(0L, 0L), seq, List.of());
        OwnerState state = STATES.get(owner.getUUID());
        List<ShadowClonesPayload.CloneEntry> entries = new ArrayList<>(2);
        if (state != null && owner.level() instanceof ServerLevel level) {
            long now = DuelClock.now(owner);
            boolean ownerView = viewer == owner || (viewer != null && viewer.getUUID().equals(owner.getUUID()));
            for (Clone clone : new Clone[]{state.regular, state.ultimate}) {
                if (clone == null || clone.level() != level || now >= clone.expiresAt()) continue;
                if (!ownerView && viewer != null) {
                    if (viewer.level() != level) continue;
                    if (viewer.position().distanceToSqr(clone.pos()) > 72.0 * 72.0) continue;
                    if (!VisionSystem.canSeePosition(viewer, clone.pos().add(0, 0.9, 0))) continue;
                }
                int kindCode = clone.isUltimate()
                        ? ShadowClonesPayload.KIND_ULTIMATE
                        : (clone.expiresAt() - clone.createdAt() == REMNANT_TICKS
                                ? ShadowClonesPayload.KIND_REMNANT
                                : ShadowClonesPayload.KIND_REGULAR);
                float yawDeg = (float) Math.toDegrees(Math.atan2(-clone.facing().x, clone.facing().z));
                int rem = Math.clamp(clone.remainingTicks(now), 0, ShadowClonesPayload.MAX_LIFETIME_TICKS);
                entries.add(new ShadowClonesPayload.CloneEntry(
                        clone.id(), clone.pos().x, clone.pos().y, clone.pos().z, yawDeg, kindCode, rem));
            }
        }
        return new ShadowClonesPayload(owner.getId(), owner.getUUID(), seq, entries);
    }

    private static void syncSnapshots(ServerPlayer owner) {
        if (owner == null || !(owner.level() instanceof ServerLevel level)) return;
        if (owner.connection != null) {
            Packets.sendToPlayer(owner, snapshotFor(owner, owner, NEXT_SEQ.incrementAndGet()));
        }
        for (ServerPlayer viewer : level.players()) {
            if (viewer == null || viewer.getUUID().equals(owner.getUUID()) || viewer.connection == null) continue;
            Packets.sendToPlayer(viewer, snapshotFor(owner, viewer, NEXT_SEQ.incrementAndGet()));
        }
    }

    public static void clearAll() {
        STATES.clear();
    }

    private static boolean pruneExpired(ServerPlayer player, OwnerState state, ServerLevel level, long now, boolean emitExpire) {
        boolean changed = false;
        Cast visualCast = emitExpire ? visualCast(player) : null;
        if (state.regular != null && (state.regular.level() != level || now >= state.regular.expiresAt())) {
            if (visualCast != null && state.regular.level() == level) {
                NightVisuals.cloneExpire(visualCast, state.regular.pos());
            }
            state.regular = null;
            changed = true;
        }
        if (state.ultimate != null && (state.ultimate.level() != level || now >= state.ultimate.expiresAt())) {
            if (visualCast != null && state.ultimate.level() == level) {
                NightVisuals.cloneExpire(visualCast, state.ultimate.pos());
            }
            state.ultimate = null;
            changed = true;
        }
        return changed;
    }

    private static void syncHud(ServerPlayer player, PlayerData data, OwnerState state, long now) {
        int count = (state.regular != null ? 1 : 0) + (state.ultimate != null ? 1 : 0);
        int cap = state.ultimate != null ? REGULAR_MAX + ULTIMATE_MAX : REGULAR_MAX;
        int ttl = 0;
        if (state.regular != null) ttl = Math.max(ttl, state.regular.remainingTicks(now));
        if (state.ultimate != null) ttl = Math.max(ttl, state.ultimate.remainingTicks(now));

        boolean changed = false;
        if (state.syncedCount != count) {
            state.syncedCount = count;
            data.setBuff(BUFF_COUNT, count);
            changed = true;
        }
        if (state.syncedCap != cap) {
            state.syncedCap = cap;
            data.setBuff(BUFF_CAP, count > 0 || cap > 1 ? cap : 0);
            changed = true;
        }
        if (state.syncedTtl != ttl) {
            state.syncedTtl = ttl;
            data.setBuff(BUFF_TTL, ttl);
            changed = true;
        }
        if (changed) PlayerDataProvider.syncToClient(player);
    }

    private static Vec3 horizontalFacing(ServerPlayer player) {
        Vec3 flat = player.getLookAngle().multiply(1, 0, 1);
        if (flat.lengthSqr() < 1.0E-6) flat = Vec3.directionFromRotation(0, player.getYRot());
        return flat.normalize();
    }

    private static Vec3 resolveGroundPosition(ServerPlayer player, ServerLevel level, Vec3 desired, Vec3 fallback) {
        if (AbilityTargeting.canStand(player, desired)) return desired;
        Vec3 probeStart = new Vec3(desired.x, desired.y + 1.5, desired.z);
        Vec3 probeEnd = new Vec3(desired.x, desired.y - 2.5, desired.z);
        var hit = level.clip(new ClipContext(probeStart, probeEnd, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        if (hit.getType() == HitResult.Type.BLOCK && hit.getDirection() == Direction.UP) {
            Vec3 grounded = hit.getLocation().add(0, 0.025, 0);
            if (AbilityTargeting.canStand(player, grounded)) return grounded;
        }
        if (AbilityTargeting.supported(player, desired)) return desired;
        if (fallback != null && AbilityTargeting.canStand(player, fallback)) return fallback;
        return fallback != null && AbilityTargeting.finite(fallback) ? fallback : null;
    }

    private static Cast visualCast(ServerPlayer player) {
        AbilitySkill skill = FirstGroupSkills.node("yingxiao", 5);
        return skill == null ? null : AbilityRuntime.context(player, skill);
    }
}
