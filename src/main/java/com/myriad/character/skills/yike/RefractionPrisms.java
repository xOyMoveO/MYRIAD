package com.myriad.character.skills.yike;

import com.myriad.game.duel.DuelClock;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.FirstGroupSkills;
import com.myriad.combat.BasicAttackSystem;
import com.myriad.combat.DeviceDurability;
import com.myriad.combat.CombatImpactProfile;
import com.myriad.combat.SkillTargets;
import com.myriad.combat.VanillaMeleeAttack;
import com.myriad.combat.effect.WindWallSystem;
import com.myriad.network.Packets;
import com.myriad.network.payload.UiFeedbackPayload;
import com.myriad.game.ModEntityTracker;
import com.myriad.game.lane.VisionSystem;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModItems;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Interaction;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * 虹轨·伊珂核心战场媒介：折光棱镜（Refraction Prisms）。
 * 场上至多共存 2 面（FIFO），存活 200 真实刻（10 秒），敌方英雄有效命中 2 次击碎。
 */
public final class RefractionPrisms {
    public static final int MAX_PRISMS = 2;
    public static final int LIFETIME_TICKS = 200;
    public static final int MAX_HITS = 2;
    public static final double PRISM_HIT_RADIUS = 1.3;
    public static final double PRISM_HEIGHT = 2.1;
    public static final double CONE_HALF_ANGLE_DEGREES = 45.0;
    public static final double CONE_MIN_DOT = Math.cos(Math.toRadians(CONE_HALF_ANGLE_DEGREES));
    public static final String COUNTER_KEY = "g1_yike_prisms";

    private static final AtomicInteger NEXT_ID = new AtomicInteger();
    private static final Map<UUID, List<Prism>> PRISMS = new HashMap<>();

    public static final class Prism {
        private final int id;
        private final UUID ownerId;
        private final ServerLevel level;
        private final Vec3 pos;
        private final Vec3 forward;
        private final long createdAt;
        private final long expiresAt;
        private final DeviceDurability durability = new DeviceDurability();
        private Interaction hitbox;
        private long lastVfxTick = Long.MIN_VALUE;

        Prism(int id, UUID ownerId, ServerLevel level, Vec3 pos, Vec3 forward,
                long createdAt, long expiresAt, Interaction hitbox) {
            this.id = id;
            this.ownerId = ownerId;
            this.level = level;
            this.pos = pos;
            this.forward = forward;
            this.createdAt = createdAt;
            this.expiresAt = expiresAt;
            this.hitbox = hitbox;
        }

        public int id() { return id; }
        public UUID ownerId() { return ownerId; }
        public ServerLevel level() { return level; }
        public Vec3 pos() { return pos; }
        public Vec3 center() { return pos.add(0, PRISM_HEIGHT * 0.5, 0); }
        public Vec3 outboundOrigin(double contactY) {
            double y = Math.clamp(contactY, pos.y + 0.8, pos.y + 1.6);
            return new Vec3(pos.x, y, pos.z);
        }
        public Vec3 forward() { return forward; }
        public long createdAt() { return createdAt; }
        public long expiresAt() { return expiresAt; }
        public int hitsTaken() { return durability.hits(); }
        public Interaction hitbox() { return hitbox; }

        public AABB bodyBox(double radius) {
            return new AABB(pos.x - radius, pos.y, pos.z - radius,
                    pos.x + radius, pos.y + PRISM_HEIGHT, pos.z + radius);
        }
    }

    private RefractionPrisms() {}

    public static Vec3 horizontalDirection(ServerPlayer player, Vec3 look) {
        Vec3 flat = look == null ? Vec3.ZERO : new Vec3(look.x, 0, look.z);
        if (flat.lengthSqr() < 1.0E-6 && player != null) {
            flat = Vec3.directionFromRotation(0, player.getYRot());
        }
        return flat.lengthSqr() < 1.0E-6 ? new Vec3(0, 0, 1) : flat.normalize();
    }

    public static Prism spawn(Cast c, Vec3 groundPos, Vec3 look) {
        if (c == null || c.player == null || groundPos == null || !AbilityRuntime.valid(c.player)) {
            return null;
        }
        ServerPlayer owner = c.player;
        PlayerData data = PlayerDataProvider.get(owner);
        if (!"yike".equals(data.getCharacterId())) return null;
        ServerLevel level = owner.level();
        if (!level.hasChunkAt(BlockPos.containing(groundPos))) return null;

        long now = DuelClock.now(c.player);
        List<Prism> list = PRISMS.computeIfAbsent(owner.getUUID(), ignored -> new ArrayList<>());
        pruneExpired(owner, list, level, now, false);

        while (list.size() >= MAX_PRISMS) {
            Prism evicted = list.removeFirst();
            discardPrism(owner, evicted);
        }

        Vec3 forward = horizontalDirection(owner, look);
        Interaction hitbox = spawnHitbox(level, groundPos, owner.getUUID());
        Prism prism = new Prism(NEXT_ID.incrementAndGet(), owner.getUUID(), level, groundPos, forward,
                now, now + LIFETIME_TICKS, hitbox);
        list.add(prism);
        syncCounter(owner, data, list.size());
        emitPrismVfx(c, prism, now);
        return prism;
    }

    private static Interaction spawnHitbox(ServerLevel level, Vec3 pos, UUID owner) {
        Interaction entity = EntityTypes.INTERACTION.create(level, EntitySpawnReason.MOB_SUMMONED);
        if (entity == null) return null;
        entity.setWidth(1.2f);
        entity.setHeight((float) PRISM_HEIGHT);
        entity.setResponse(true);
        entity.setPos(pos.x, pos.y, pos.z);
        ModEntityTracker.markGenerated(entity, owner);
        level.addFreshEntity(entity);
        return entity;
    }

    public static List<Prism> active(ServerPlayer owner) {
        if (owner == null) return List.of();
        List<Prism> list = PRISMS.get(owner.getUUID());
        if (list == null || list.isEmpty()) return List.of();
        ServerLevel level = owner.level();
        long now = DuelClock.now(owner);
        boolean changed = pruneExpired(owner, list, level, now, true);
        if (changed) {
            if (list.isEmpty()) PRISMS.remove(owner.getUUID());
            syncCounter(owner, PlayerDataProvider.get(owner), list.size());
        }
        return List.copyOf(list);
    }

    public static int count(ServerPlayer owner) {
        return active(owner).size();
    }

    public static void tick(ServerPlayer owner) {
        if (owner == null) return;
        List<Prism> list = PRISMS.get(owner.getUUID());
        if (list == null || list.isEmpty()) {
            syncCounter(owner, PlayerDataProvider.get(owner), 0);
            return;
        }
        ServerLevel level = owner.level();
        if (level.players().isEmpty()) return;
        long now = DuelClock.now(owner);
        boolean changed = pruneExpired(owner, list, level, now, true);
        if (list.isEmpty()) {
            PRISMS.remove(owner.getUUID());
            syncCounter(owner, PlayerDataProvider.get(owner), 0);
            return;
        }
        if (changed) {
            syncCounter(owner, PlayerDataProvider.get(owner), list.size());
        }
        Cast visualCast = visualCast(owner);
        for (Prism prism : list) {
            if (prism.hitbox != null && !prism.hitbox.isRemoved() && level.hasChunkAt(prism.hitbox.blockPosition())) {
                prism.hitbox.setPos(prism.pos.x, prism.pos.y, prism.pos.z);
            }
            if (now - prism.lastVfxTick >= 4) {
                emitPrismVfx(visualCast, prism, now);
            }
        }
    }

    public static void clear(ServerPlayer owner) {
        if (owner == null) return;
        List<Prism> removed = PRISMS.remove(owner.getUUID());
        if (removed != null) {
            for (Prism prism : removed) {
                discardPrism(owner, prism);
            }
        }
        syncCounter(owner, PlayerDataProvider.get(owner), 0);
    }

    public static void clearAll() {
        for (var entry : new ArrayList<>(PRISMS.entrySet())) {
            for (Prism prism : entry.getValue()) {
                if (prism.hitbox != null && prism.hitbox.isAlive()) {
                    prism.hitbox.discard();
                }
            }
        }
        PRISMS.clear();
    }

    public static void removePrism(ServerPlayer owner, Prism target, boolean shatterFeedback) {
        if (owner == null || target == null) return;
        List<Prism> list = PRISMS.get(owner.getUUID());
        if (list == null) return;
        if (list.removeIf(p -> p.id == target.id)) {
            if (shatterFeedback) {
                YikeVfx.event(visualCast(owner), "prism_shatter", target.center(),
                        target.center().add(target.forward()), 0.95f, 8);
                YikeAudio.play(owner, "impact", target.center(), 0.55f, 1.35f);
            }
            discardPrism(owner, target);
            if (list.isEmpty()) PRISMS.remove(owner.getUUID());
            syncCounter(owner, PlayerDataProvider.get(owner), list.size());
        }
    }

    private static boolean pruneExpired(ServerPlayer owner, List<Prism> list, ServerLevel level,
            long now, boolean allowRemove) {
        boolean changed = false;
        var it = list.iterator();
        while (it.hasNext()) {
            Prism prism = it.next();
            if (prism.level != level || now >= prism.expiresAt) {
                if (allowRemove) it.remove();
                discardPrism(owner, prism);
                changed = true;
            }
        }
        return changed;
    }

    private static void discardPrism(ServerPlayer owner, Prism prism) {
        if (prism.hitbox != null && prism.hitbox.isAlive()) {
            prism.hitbox.discard();
        }
        if (owner != null && owner.level() == prism.level) {
            YikeVfx.finish(visualCast(owner), prismVfxInstance(prism.id));
        }
    }

    private static void syncCounter(ServerPlayer owner, PlayerData data, int count) {
        if (owner == null || data == null) return;
        int clamped = Math.clamp(count, 0, MAX_PRISMS);
        if (data.getDirectBuff(COUNTER_KEY) != clamped) {
            data.setBuff(COUNTER_KEY, clamped);
            PlayerDataProvider.syncToClient(owner);
        }
    }

    private static int prismVfxInstance(int prismId) {
        return 100000 + prismId;
    }

    private static void emitPrismVfx(Cast c, Prism prism, long now) {
        prism.lastVfxTick = now;
        YikeVfx.prism(c, prismVfxInstance(prism.id), prism.pos, prism.forward, prism.hitsTaken());
    }

    private static Cast visualCast(ServerPlayer owner) {
        var skill = FirstGroupSkills.node("yike", 3);
        return AbilityRuntime.context(owner, skill);
    }

    /** 查找弹道线段上最先命中的己方折光棱镜（排除已折射过的棱镜集合）。 */
    public static PrismHit findFirstFriendlyOnSegment(ServerPlayer owner, Vec3 from, Vec3 to,
            Set<Integer> excludedIds) {
        List<Prism> list = active(owner);
        if (list.isEmpty() || from == null || to == null) return null;
        PrismHit best = null;
        for (Prism prism : list) {
            if (excludedIds != null && excludedIds.contains(prism.id)) continue;
            AABB box = prism.bodyBox(PRISM_HIT_RADIUS);
            Vec3 hit = box.contains(from) ? from : box.clip(from, to).orElse(null);
            if (hit == null) continue;
            double distSqr = from.distanceToSqr(hit);
            if (best == null || distSqr < best.distSqr()) {
                best = new PrismHit(prism, hit, distSqr);
            }
        }
        return best;
    }

    public record PrismHit(Prism prism, Vec3 contact, double distSqr) {}

    /** 计算折射后的出射方向：优先向棱镜前方 ±45° 锥角、折后射程内最近可见敌方目标做轻度折光吸附，否则沿主出射向直飞。 */
    public static Vec3 computeRefractedDirection(Cast c, Prism prism, Vec3 origin, double refractedRange) {
        Vec3 forward = prism.forward;
        if (c == null || c.player == null) return forward;
        ServerLevel level = c.player.level();
        double rangeSqr = refractedRange * refractedRange;
        LivingEntity bestTarget = level.getEntitiesOfClass(LivingEntity.class,
                new AABB(origin, origin).inflate(refractedRange),
                t -> SkillTargets.enemy(c.player, t)
                        && (VisionSystem.tactical(c.player) ? VisionSystem.canLock(c.player, t)
                            : VisionSystem.canSee(c.player, t) && !t.isInvisibleTo(c.player)))
                .stream()
                .filter(t -> {
                    Vec3 center = t.getBoundingBox().getCenter();
                    Vec3 delta = center.subtract(origin);
                    double distSqr = delta.lengthSqr();
                    if (distSqr < 1.0E-6 || distSqr > rangeSqr) return false;
                    Vec3 flatDir = new Vec3(delta.x, 0, delta.z);
                    if (flatDir.lengthSqr() < 1.0E-6) return false;
                    if (flatDir.normalize().dot(forward) < CONE_MIN_DOT - 1.0E-6) return false;
                    return YikeGeometry.visible(c, origin, center);
                })
                .min(Comparator.comparingDouble(t -> origin.distanceToSqr(t.getBoundingBox().getCenter())))
                .orElse(null);
        if (bestTarget == null) return forward;
        Vec3 delta = bestTarget.getBoundingBox().getCenter().subtract(origin);
        return delta.lengthSqr() < 1.0E-6 ? forward : delta.normalize();
    }

    // ---- 敌方英雄 2 次有效命中击碎反制 ----

    private static boolean isEnemyHero(ServerPlayer attacker, Prism prism) {
        if (attacker == null || prism == null || attacker.level() != prism.level) return false;
        if (!AbilityRuntime.valid(attacker)) return false;
        if (attacker.getUUID().equals(prism.ownerId)) return false;
        ServerPlayer owner = com.myriad.game.ai.AiMatchRuntime.resolveHero(prism.level.getServer(), prism.ownerId);
        if (owner == null) return false;
        return SkillTargets.hostile(attacker, owner);
    }

    private static boolean registerHit(Prism prism, ServerPlayer attacker, String hitKey) {
        return registerHit(prism, attacker, hitKey, 1);
    }

    private static boolean registerHit(Prism prism, ServerPlayer attacker, String hitKey, double weight) {
        if (prism == null || attacker == null || !isEnemyHero(attacker, prism)) return false;
        int before = prism.hitsTaken();
        if (!prism.durability.hit(hitKey, weight)) return false;
        if (prism.hitsTaken() == before) return true;
        ServerPlayer owner = com.myriad.game.ai.AiMatchRuntime.resolveHero(prism.level.getServer(), prism.ownerId);
        if (owner != null) {
            if (prism.hitsTaken() >= MAX_HITS) {
                removePrism(owner, prism, true);
            } else {
                emitPrismVfx(visualCast(owner), prism, DuelClock.now(owner));
            }
        }
        Packets.sendToPlayer(attacker, new UiFeedbackPayload(CombatImpactProfile.ARCANE.payload(false)));
        YikeAudio.play(attacker, "impact", prism.center(), 0.4f, 1.45f);
        return true;
    }

    /** 敌方英雄左键点击棱镜 Interaction 碰撞箱。 */
    public static boolean onInteractionAttack(ServerPlayer attacker, Interaction interaction) {
        if (attacker == null || interaction == null || PRISMS.isEmpty()) return false;
        Prism matched = findByHitbox(interaction);
        if (matched == null) return false;
        if (!isEnemyHero(attacker, matched)) return true; // 友军不破坏但阻止原版交互
        if (!holdsRoleWeapon(attacker) || !VanillaMeleeAttack.canStrike(attacker)) return true;
        if (!attacker.isWithinEntityInteractionRange(interaction, 0.5)
                || !attacker.hasLineOfSight(interaction)) {
            return true;
        }
        com.myriad.combat.BasicAttackSystem.released(attacker);
        attacker.resetAttackStrengthTicker();
        attacker.swing(InteractionHand.MAIN_HAND, attacker.getMainHandItem().getAttackAnimation(), false);
        registerHit(matched, attacker, "melee:" + attacker.getUUID() + ":" + attacker.level().getGameTime());
        return true;
    }

    /** 敌方近战英雄普攻辅助/空挥命中棱镜。 */
    public static boolean tryMeleeHit(ServerPlayer attacker) {
        if (attacker == null || PRISMS.isEmpty() || !holdsRoleWeapon(attacker)) return false;
        double reach = attacker.entityInteractionRange();
        if (reach <= 0) return false;
        Vec3 eye = attacker.getEyePosition();
        Vec3 facing = attacker.getLookAngle().multiply(1, 0, 1);
        if (facing.lengthSqr() < 1.0E-6) facing = Vec3.directionFromRotation(0, attacker.getYRot());
        facing = facing.normalize();

        Prism best = null;
        double bestDist = Double.MAX_VALUE;
        for (var list : PRISMS.values()) {
            for (Prism prism : list) {
                if (!isEnemyHero(attacker, prism)) continue;
                AABB box = prism.bodyBox(0.65);
                if (!BasicAttackSystem.inMeleeArc(attacker.position(), facing, box, reach,
                        BasicAttackSystem.MELEE_HALF_ANGLE)) continue;
                if (attacker.level().clip(new ClipContext(eye, prism.center(),
                        ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, attacker)).getType() != HitResult.Type.MISS) {
                    continue;
                }
                double d2 = eye.distanceToSqr(prism.center());
                if (d2 < bestDist) {
                    bestDist = d2;
                    best = prism;
                }
            }
        }
        if (best == null) return false;
        com.myriad.combat.BasicAttackSystem.released(attacker);
        attacker.resetAttackStrengthTicker();
        attacker.swing(InteractionHand.MAIN_HAND, attacker.getMainHandItem().getAttackAnimation(), false);
        registerHit(best, attacker, "melee:" + attacker.getUUID() + ":" + attacker.level().getGameTime());
        return true;
    }

    private static boolean holdsRoleWeapon(ServerPlayer attacker) {
        String role = PlayerDataProvider.get(attacker).getCharacterId();
        return attacker.getMainHandItem().is(ModItems.initialWeaponItem(role));
    }

    /** 敌方远程普攻弹道线段命中棱镜。 */
    public static Vec3 onBasicSegment(ServerPlayer attacker, Vec3 from, Vec3 to, double radius, UUID flightId) {
        return onBasicSegment(attacker, from, to, radius, flightId, 1);
    }

    public static Vec3 onBasicSegment(ServerPlayer attacker, Vec3 from, Vec3 to, double radius, UUID flightId, double weight) {
        return onEnemySegment(attacker, from, to, radius, "basic:" + flightId, weight);
    }

    /** 敌方技能弹道线段命中棱镜。 */
    public static Vec3 onSkillSegment(Cast c, Vec3 from, Vec3 to, double radius) {
        if (c == null || c.player == null || !c.committed()) return null;
        return onEnemySegment(c.player, from, to, radius, "skill:" + c.player.getUUID() + ":" + c.castId(), 1);
    }

    private static Vec3 onEnemySegment(ServerPlayer attacker, Vec3 from, Vec3 to, double radius, String key, double weight) {
        if (attacker == null || PRISMS.isEmpty() || from == null || to == null) return null;
        PrismHit best = null;
        for (var list : PRISMS.values()) {
            for (Prism prism : list) {
                if (!isEnemyHero(attacker, prism) || prism.durability.seen(key)) continue;
                AABB expanded = prism.bodyBox(0.6 + radius);
                Vec3 hit = expanded.contains(from) ? from : expanded.clip(from, to).orElse(null);
                if (hit == null) continue;
                if (attacker.level().clip(new ClipContext(from, prism.center(),
                        ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, attacker)).getType() != HitResult.Type.MISS) {
                    continue;
                }
                if (WindWallSystem.firstEnemyHit(attacker, from, hit) != null) continue;
                double d2 = from.distanceToSqr(hit);
                if (best == null || d2 < best.distSqr()) {
                    best = new PrismHit(prism, hit, d2);
                }
            }
        }
        return best != null && registerHit(best.prism(), attacker, key, weight) ? best.contact() : null;
    }

    /** 敌方范围技能命中棱镜。 */
    public static void onSkillArea(Cast c, Vec3 center, double radius) {
        onSkillArea(c, center, center, radius);
    }

    public static void onSkillArea(Cast c, Vec3 center, Vec3 sightOrigin, double radius) {
        if (c == null || c.player == null || PRISMS.isEmpty() || center == null) return;
        String key = "skill:" + c.player.getUUID() + ":" + c.castId();
        for (var list : new ArrayList<>(PRISMS.values())) {
            for (Prism prism : new ArrayList<>(list)) {
                if (!isEnemyHero(c.player, prism)) continue;
                AABB box = prism.bodyBox(0.6);
                if (box.distanceToSqr(center) > radius * radius) continue;
                if (!YikeGeometry.visible(c, sightOrigin, prism.center())) continue;
                registerHit(prism, c.player, key);
            }
        }
    }

    /** 敌方扇形技能命中棱镜。 */
    public static void onSkillCone(Cast c, Vec3 origin, Vec3 forward, double range, double degrees) {
        if (c == null || c.player == null || PRISMS.isEmpty() || origin == null || forward == null) return;
        Vec3 flat = new Vec3(forward.x, 0, forward.z);
        if (flat.lengthSqr() < 1.0E-6) return;
        flat = flat.normalize();
        double cos = Math.cos(Math.toRadians(degrees * 0.5));
        String key = "skill:" + c.player.getUUID() + ":" + c.castId();
        for (var list : new ArrayList<>(PRISMS.values())) {
            for (Prism prism : new ArrayList<>(list)) {
                if (!isEnemyHero(c.player, prism)) continue;
                Vec3 delta = prism.pos.subtract(origin).multiply(1, 0, 1);
                if (delta.lengthSqr() > range * range) continue;
                if (delta.lengthSqr() >= 0.01 && delta.normalize().dot(flat) < cos) continue;
                if (!YikeGeometry.visible(c, origin.add(0, 1.0, 0), prism.center())) continue;
                registerHit(prism, c.player, key);
            }
        }
    }

    private static Prism findByHitbox(Interaction interaction) {
        for (var list : PRISMS.values()) {
            for (Prism prism : list) {
                if (prism.hitbox == interaction) return prism;
            }
        }
        return null;
    }
}
