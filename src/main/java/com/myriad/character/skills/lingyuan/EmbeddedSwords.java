package com.myriad.character.skills.lingyuan;

import com.myriad.game.duel.DuelClock;
import static com.myriad.character.ability.AbilityVfxGeometry.BURST;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.FirstGroupSkills;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.ProjectileBasicAttack;
import com.myriad.combat.SkillTargets;
import com.myriad.player.PlayerData;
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
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Battlefield medium for Lingyuan: real embedded ground swords (max 6 FIFO normally, 8 during U-A domain).
 * 160 real ticks (8s) lifetime, non-destructible by enemies, dynamic 5-action-tick live-tracking W recall,
 * U-A linear convergence, and U-B absorption.
 */
public final class EmbeddedSwords {
    public static final int BASE_MAX_SWORDS = 6;
    public static final int DOMAIN_MAX_SWORDS = 8;
    public static final int LIFETIME_TICKS = 160;
    public static final double RECALL_RANGE = 22.0;
    public static final double CONVERGE_RANGE = 16.0;
    public static final int RECALL_ACTION_TICKS = 5;
    public static final double RECALL_HIT_RADIUS = 0.85;
    public static final float RECALL_REPEAT_MULTIPLIER = 0.55f;
    public static final float CONVERGE_REPEAT_MULTIPLIER = 0.50f;
    public static final int SWORD_LOCK_MIN_HITS = 3;
    public static final int SWORD_LOCK_ROOT_TICKS = 24;
    public static final int PB_TRIGGER_MIN_SWORDS = 3;
    public static final String UA_CAP_KEY = "g2_lingyuan_ua_cap";

    public record Sword(int id, UUID owner, ServerLevel level, Vec3 pos, long createdAt, long expiresAt, int formationId) {
        public int remainingTicks(long now) {
            return (int) Math.max(0, expiresAt - now);
        }
    }

    private static final AtomicInteger NEXT_SWORD_ID = new AtomicInteger();
    private static final AtomicInteger NEXT_FORMATION_ID = new AtomicInteger();
    private static final AtomicInteger NEXT_DOMAIN_TOKEN = new AtomicInteger();

    private static final Map<UUID, List<Sword>> SWORDS = new HashMap<>();
    private static final Map<UUID, Set<Integer>> ACTIVE_DOMAINS = new HashMap<>();

    private record Formation(UUID owner, int id) {}
    private static final Map<Formation, Runnable> FORMATION_CHANGES = new HashMap<>();

    static void watchFormation(UUID owner, int number, Runnable changed) {
        var id = new Formation(owner, number);
        if (changed == null) FORMATION_CHANGES.remove(id);
        else FORMATION_CHANGES.put(id, changed);
    }

    private static void formationChanged(UUID owner, int number) {
        var id = new Formation(owner, number);
        Runnable changed = FORMATION_CHANGES.get(id);
        if (changed != null) changed.run();
    }

    private EmbeddedSwords() {}

    public static int nextFormationId() {
        return NEXT_FORMATION_ID.incrementAndGet();
    }

    private static boolean isLingyuan(ServerPlayer player) {
        return player != null && "lingyuan".equals(PlayerDataProvider.get(player).getCharacterId());
    }

    public static int cap(ServerPlayer player) {
        if (!isLingyuan(player)) return BASE_MAX_SWORDS;
        Set<Integer> domains = ACTIVE_DOMAINS.get(player.getUUID());
        return (domains != null && !domains.isEmpty()) ? DOMAIN_MAX_SWORDS : BASE_MAX_SWORDS;
    }

    public static int beginDomainCap(ServerPlayer player) {
        if (!isLingyuan(player)) return 0;
        int token = NEXT_DOMAIN_TOKEN.incrementAndGet();
        ACTIVE_DOMAINS.computeIfAbsent(player.getUUID(), ignored -> new HashSet<>()).add(token);
        sync(player);
        return token;
    }

    public static void endDomainCap(ServerPlayer player, int token) {
        if (player == null || token <= 0) return;
        Set<Integer> domains = ACTIVE_DOMAINS.get(player.getUUID());
        if (domains != null) {
            domains.remove(token);
            if (domains.isEmpty()) ACTIVE_DOMAINS.remove(player.getUUID());
        }
        enforceCap(player);
        sync(player);
    }

    public static Sword embed(ServerPlayer player, Vec3 desired, Vec3 safeOrigin) {
        return embed(player, desired, safeOrigin, 0);
    }

    public static Sword embedAt(ServerPlayer player, Vec3 exactPos) {
        return embed(player, exactPos, exactPos, 0);
    }

    public static Sword embed(ServerPlayer player, Vec3 desired, Vec3 safeOrigin, int formationId) {
        if (!isLingyuan(player) || desired == null || !AbilityRuntime.valid(player)) return null;
        ServerLevel level = (ServerLevel) player.level();
        Vec3 fallback = safeOrigin != null ? safeOrigin : player.position();
        Vec3 pos = resolveSafePosition(player, level, desired, fallback);
        if (pos == null) return null;

        long now = DuelClock.now(player);
        List<Sword> list = SWORDS.computeIfAbsent(player.getUUID(), ignored -> new ArrayList<>());
        pruneExpired(player, list, level, now, false);

        int limit = cap(player);
        Cast visualCast = visualCast(player);
        while (list.size() >= limit) {
            Sword evicted = list.removeFirst();
            formationChanged(evicted.owner(), evicted.formationId());
            if (visualCast != null) {
                SwordVisuals.retire(visualCast, evicted);
                SwordVisuals.embeddedExpire(visualCast, evicted.pos());
            }
        }

        Sword sword = new Sword(NEXT_SWORD_ID.incrementAndGet(), player.getUUID(), level, pos,
                now, now + LIFETIME_TICKS, formationId);
        list.add(sword);
        sync(player);
        if (visualCast != null) SwordVisuals.embeddedSpawn(visualCast, sword);
        return sword;
    }

    public static List<Sword> active(ServerPlayer player) {
        if (player == null) return List.of();
        List<Sword> list = SWORDS.get(player.getUUID());
        if (list == null || list.isEmpty()) return List.of();
        ServerLevel level = (ServerLevel) player.level();
        long now = DuelClock.now(player);
        boolean changed = pruneExpired(player, list, level, now, true);
        if (changed) {
            if (list.isEmpty()) SWORDS.remove(player.getUUID());
            sync(player);
        }
        return List.copyOf(list);
    }

    public static int count(ServerPlayer player) {
        return active(player).size();
    }

    public static int countFormation(ServerPlayer player, int formationId) {
        if (formationId <= 0) return 0;
        int n = 0;
        for (Sword s : active(player)) {
            if (s.formationId() == formationId) n++;
        }
        return n;
    }

    public static boolean hasWithinRange(ServerPlayer player, Vec3 center, double range) {
        if (player == null || center == null) return false;
        double maxSqr = range * range + 1.0E-4;
        for (Sword s : active(player)) {
            if (s.pos().distanceToSqr(center) <= maxSqr) return true;
        }
        return false;
    }

    public static List<Sword> withinRange(ServerPlayer player, Vec3 center, double range) {
        if (player == null || center == null) return List.of();
        double maxSqr = range * range + 1.0E-4;
        List<Sword> matched = new ArrayList<>();
        for (Sword s : active(player)) {
            if (s.pos().distanceToSqr(center) <= maxSqr) matched.add(s);
        }
        return matched;
    }

    /**
     * Removes and absorbs all embedded swords within range (used by U-B Heaven Sword).
     * Notifies P-B when >= 3 swords are absorbed at once.
     */
    public static List<Sword> absorbWithinRange(ServerPlayer player, Vec3 center, double range) {
        List<Sword> removed = removeWithinRange(player, center, range);
        if (removed.size() >= PB_TRIGGER_MIN_SWORDS) {
            SwordResonanceSkill.onMassRecall(player, removed.size());
        }
        return removed;
    }

    /**
     * W (归剑化甲): removes all embedded swords within 22 blocks and flies them toward Lingyuan's LIVE position
     * over 5 action ticks (redirectable via W->Q). Individual swords stop on solid wall or enemy Wind Wall.
     */
    public static int recallToCaster(Cast wCast, float swordDamage) {
        ServerPlayer player = wCast.player;
        List<Sword> recalled = removeWithinRange(player, player.position(), RECALL_RANGE);
        if (recalled.isEmpty()) return 0;
        if (recalled.size() >= PB_TRIGGER_MIN_SWORDS) {
            SwordResonanceSkill.onMassRecall(player, recalled.size());
        }

        final class FlyingSword {
            Vec3 pos;
            boolean alive = true;
            final Set<UUID> hit = new HashSet<>();
            final int visualId;

            FlyingSword(Vec3 start, int visualId) {
                this.pos = start;
                this.visualId = visualId;
            }
        }

        List<FlyingSword> flights = new ArrayList<>(recalled.size());
        for (Sword s : recalled) {
            flights.add(new FlyingSword(s.pos().add(0, 0.85, 0), wCast.newVisualInstance()));
        }

        Map<UUID, Integer> targetHits = new HashMap<>();
        Set<UUID> lockedTargets = new HashSet<>();
        double[] prevProgress = {0.0};

        wCast.actionWhile(RECALL_ACTION_TICKS, progress -> {
            double deltaWork = progress - prevProgress[0];
            if (deltaWork <= 1.0E-9) return true;
            double remainingWork = Math.max(1.0E-6, RECALL_ACTION_TICKS - prevProgress[0]);
            double frac = Math.clamp(deltaWork / remainingWork, 0.0, 1.0);
            prevProgress[0] = progress;

            Vec3 liveGoal = player.position().add(0, 0.85, 0);
            boolean anyAlive = false;
            int arrived = 0;
            for (FlyingSword f : flights) {
                if (!f.alive) continue;
                Vec3 desired = f.pos.lerp(liveGoal, frac);
                var segment = ProjectileBasicAttack.clip(player, f.pos, desired);
                Vec3 end = segment.end();

                sweepSwordSegment(wCast, f.pos, end, segment, f.visualId, f.hit, targetHits, lockedTargets,
                        swordDamage, RECALL_REPEAT_MULTIPLIER, true);
                SwordVisuals.recallStep(wCast, f.pos, end, f.visualId);
                f.pos = end;

                if (segment.windBlocked() || segment.blocked()) {
                    if (segment.windBlocked()) segment.showWindIntercept();
                    f.alive = false;
                    AbilityVisuals.dissipate(wCast, end);
                } else if (progress + 1.0E-9 >= RECALL_ACTION_TICKS) {
                    f.alive = false;
                    arrived++;
                } else {
                    anyAlive = true;
                }
            }
            if (arrived > 0) {
                player.level().playSound(null, liveGoal.x, liveGoal.y, liveGoal.z,
                        SoundEvents.TRIDENT_RETURN, SoundSource.PLAYERS, .85f, 1.35f);
            }
            return anyAlive && progress + 1.0E-9 < RECALL_ACTION_TICKS;
        });

        player.level().playSound(null, player.getX(), player.getY() + 0.8, player.getZ(),
                SoundEvents.TRIDENT_THROW, SoundSource.PLAYERS, .55f, 1.15f);
        return recalled.size();
    }

    /**
     * U-A (三千归宗): converges all embedded swords within 16 blocks linearly to domain center,
     * dealing 50% repeat scaling and triggering 1.2s Sword Lock root on >=3 hits + P-B on >=3 converged.
     */
    public static int convergeToPoint(Cast uaCast, Vec3 center, double range, float swordDamage) {
        ServerPlayer player = uaCast.player;
        List<Sword> converged = removeWithinRange(player, center, range);
        if (converged.isEmpty()) return 0;
        if (converged.size() >= PB_TRIGGER_MIN_SWORDS) {
            SwordResonanceSkill.onMassRecall(player, converged.size());
        }

        Map<UUID, Integer> targetHits = new HashMap<>();
        Set<UUID> lockedTargets = new HashSet<>();
        Vec3 goal = center.add(0, 0.85, 0);

        for (Sword s : converged) {
            Vec3 from = s.pos().add(0, 0.85, 0);
            var segment = ProjectileBasicAttack.clip(player, from, goal);
            Vec3 end = segment.end();
            Set<UUID> hitThisSword = new HashSet<>();
            int visualId = uaCast.newVisualInstance();
            sweepSwordSegment(uaCast, from, end, segment, visualId, hitThisSword, targetHits, lockedTargets,
                    swordDamage, CONVERGE_REPEAT_MULTIPLIER, false);
            SwordVisuals.convergeFlight(uaCast, from, end, visualId);
            if (segment.windBlocked() || segment.blocked()) {
                if (segment.windBlocked()) segment.showWindIntercept();
                AbilityVisuals.dissipate(uaCast, end);
            }
        }
        player.level().playSound(null, center.x, center.y + 0.8, center.z,
                SoundEvents.TRIDENT_THUNDER.value(), SoundSource.PLAYERS, 0.7f, 1.45f);
        return converged.size();
    }

    private static void sweepSwordSegment(Cast cast, Vec3 from, Vec3 end, ProjectileBasicAttack.Segment segment,
            int visualId, Set<UUID> hitBySword, Map<UUID, Integer> targetHits, Set<UUID> lockedTargets,
            float baseDamage, float repeatMultiplier, boolean refundQOnLock) {
        ServerPlayer player = cast.player;
        AABB search = new AABB(from, end).inflate(RECALL_HIT_RADIUS + 0.4, 1.5, RECALL_HIT_RADIUS + 0.4);
        for (LivingEntity target : player.level().getEntitiesOfClass(LivingEntity.class, search,
                e -> SkillTargets.enemy(player, e) && !hitBySword.contains(e.getUUID()))) {
            if (segment.contact(target.getBoundingBox(), RECALL_HIT_RADIUS, Double.POSITIVE_INFINITY).isEmpty()) {
                continue;
            }
            hitBySword.add(target.getUUID());
            player.level().playSound(null, target.getX(), target.getY()+.6, target.getZ(),
                    SoundEvents.TRIDENT_HIT, SoundSource.PLAYERS, .3f, 1.6f);
            int hitNum = targetHits.merge(target.getUUID(), 1, Integer::sum);
            float dmg = baseDamage * (hitNum == 1 ? 1.0f : repeatMultiplier);
            cast.damageRapid(target, dmg, DamageCalc.Kind.MAGIC);
            Vec3 contact = target.position().add(0, .66, 0);
            AbilityVisuals.fieldLayer(cast, BURST,
                    contact, contact.add(cast.forward(1)), .55, 360, 9, visualId);
            if (hitNum == SWORD_LOCK_MIN_HITS && lockedTargets.add(target.getUUID())) {
                cast.root(target, SWORD_LOCK_ROOT_TICKS, false);
                AbilityVisuals.following(cast, BURST,
                        target, 1.25, SWORD_LOCK_MIN_HITS, 8);
                if (refundQOnLock) {
                    CloudBreakSkill.onSwordLock(player);
                }
            }
        }
    }

    private static List<Sword> removeWithinRange(ServerPlayer player, Vec3 center, double range) {
        if (!isLingyuan(player) || center == null) return List.of();
        List<Sword> list = SWORDS.get(player.getUUID());
        if (list == null || list.isEmpty()) return List.of();
        ServerLevel level = (ServerLevel) player.level();
        long now = DuelClock.now(player);
        pruneExpired(player, list, level, now, true);

        double maxSqr = range * range + 1.0E-4;
        List<Sword> removed = new ArrayList<>();
        Iterator<Sword> it = list.iterator();
        while (it.hasNext()) {
            Sword s = it.next();
            if (s.pos().distanceToSqr(center) <= maxSqr) {
                it.remove();
                removed.add(s);
            }
        }
        if (list.isEmpty()) SWORDS.remove(player.getUUID());
        if (!removed.isEmpty()) {
            removed.stream().map(Sword::formationId).distinct().forEach(id -> formationChanged(player.getUUID(), id));
            Cast visual = visualCast(player);
            if (visual != null) removed.forEach(sword -> SwordVisuals.retire(visual, sword));
        }
        sync(player);
        return removed;
    }

    private static void enforceCap(ServerPlayer player) {
        List<Sword> list = SWORDS.get(player.getUUID());
        if (list == null || list.isEmpty()) return;
        int limit = cap(player);
        Cast visualCast = null;
        while (list.size() > limit) {
            Sword evicted = list.removeFirst();
            formationChanged(evicted.owner(), evicted.formationId());
            if (visualCast == null) visualCast = visualCast(player);
            if (visualCast != null) {
                SwordVisuals.retire(visualCast, evicted);
                SwordVisuals.embeddedExpire(visualCast, evicted.pos());
            }
        }
        if (list.isEmpty()) SWORDS.remove(player.getUUID());
    }

    public static void tick(ServerPlayer player) {
        if (player == null) return;
        if (!AbilityRuntime.valid(player) || !isLingyuan(player)) {
            if (SWORDS.containsKey(player.getUUID()) || ACTIVE_DOMAINS.containsKey(player.getUUID())) {
                clear(player);
            }
            return;
        }
        List<Sword> list = SWORDS.get(player.getUUID());
        ServerLevel level = (ServerLevel) player.level();
        long now = DuelClock.now(player);
        if (list != null && !list.isEmpty()) {
            pruneExpired(player, list, level, now, true);
            if (list.isEmpty()) SWORDS.remove(player.getUUID());
        }
        sync(player);
        if (list != null && !list.isEmpty() && now % 4 == 0) {
            Cast visualCast = visualCast(player);
            if (visualCast != null) {
                for (Sword s : list) {
                    SwordVisuals.embeddedIdle(visualCast, s);
                }
            }
        }
    }

    public static void clear(ServerPlayer player) {
        if (player == null) return;
        UUID owner = player.getUUID();
        var removed = SWORDS.remove(owner);
        boolean had = ACTIVE_DOMAINS.remove(owner) != null || removed != null;
        // Detach before invoking callbacks: refresh reads the live sword list and may unregister itself.
        var formations = FORMATION_CHANGES.keySet().stream().filter(key -> key.owner().equals(owner)).toList();
        for (var formation : formations) FORMATION_CHANGES.remove(formation).run();
        if (removed != null) removed.forEach(sword -> SwordVisuals.retire(player, sword));
        SwordResonanceSkill.clearMoveSpeed(player);
        PlayerData data = PlayerDataProvider.get(player);
        boolean changed = data.getFlyingSwords() != 0 || data.getSwordQi() != 0
                || data.getBuff(UA_CAP_KEY) != 0
                || data.getBuff(SwordResonanceSkill.READY_BUFF) != 0
                || data.getBuff(ThousandSwordsSkill.RECAST_BUFF) != 0;
        if (changed) {
            data.setFlyingSwords(0);
            data.setSwordQi(0);
            data.setBuff(UA_CAP_KEY, 0);
            data.setBuff(SwordResonanceSkill.READY_BUFF, 0);
            data.setBuff(ThousandSwordsSkill.RECAST_BUFF, 0);
        }
        if ((had || changed) && player.connection != null) {
            PlayerDataProvider.syncToClient(player);
        }
    }

    public static void clearAll() {
        FORMATION_CHANGES.clear();
        SWORDS.clear();
        ACTIVE_DOMAINS.clear();
    }

    private static boolean pruneExpired(ServerPlayer player, List<Sword> list, ServerLevel level, long now, boolean emitExpire) {
        boolean changed = false;
        Set<Integer> affected = null;
        Cast visualCast = null;
        Iterator<Sword> it = list.iterator();
        while (it.hasNext()) {
            Sword s = it.next();
            if (s.level() != level || now >= s.expiresAt()) {
                it.remove();
                changed = true;
                SwordVisuals.retire(player, s);
                if (s.formationId() > 0) {
                    if (affected == null) affected = new HashSet<>();
                    affected.add(s.formationId());
                }
                if (emitExpire && s.level() == level) {
                    if (visualCast == null) visualCast = visualCast(player);
                    if (visualCast != null) SwordVisuals.embeddedExpire(visualCast, s.pos());
                }
            }
        }
        if (affected != null) affected.forEach(id -> formationChanged(player.getUUID(), id));
        return changed;
    }

    private static void sync(ServerPlayer player) {
        PlayerData data = PlayerDataProvider.get(player);
        List<Sword> list = SWORDS.get(player.getUUID());
        int count = list == null ? 0 : list.size();
        int uaCap = cap(player) == DOMAIN_MAX_SWORDS ? DOMAIN_MAX_SWORDS : 0;
        boolean changed = data.getFlyingSwords() != count || data.getBuff(UA_CAP_KEY) != uaCap;
        if (changed) {
            data.setFlyingSwords(count);
            data.setBuff(UA_CAP_KEY, uaCap);
            if (player.connection != null) PlayerDataProvider.syncToClient(player);
        }
        SwordResonanceSkill.refreshMoveSpeed(player);
    }

    private static Cast visualCast(ServerPlayer player) {
        AbilitySkill node = FirstGroupSkills.node("lingyuan", 3);
        return node == null ? null : AbilityRuntime.context(player, node);
    }

    /** Clips against solid walls from safeOrigin toward desired and settles onto solid floor when present. */
    static Vec3 resolveSafePosition(ServerPlayer player, ServerLevel level, Vec3 desired, Vec3 safeOrigin) {
        if (!Double.isFinite(desired.x) || !Double.isFinite(desired.y) || !Double.isFinite(desired.z)) return null;
        Vec3 clipped = desired;
        Vec3 from = safeOrigin.add(0, 0.9, 0);
        Vec3 to = desired.add(0, 0.9, 0);
        Vec3 delta = to.subtract(from);
        if (delta.lengthSqr() > 1.0E-6) {
            var hit = level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
            if (hit.getType() != HitResult.Type.MISS) {
                Vec3 dir = delta.normalize();
                double dist = Math.max(0.0, from.distanceTo(hit.getLocation()) - 0.40);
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
