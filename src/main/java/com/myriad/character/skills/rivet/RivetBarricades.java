package com.myriad.character.skills.rivet;

import com.myriad.game.duel.DuelClock;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.combat.BasicAttackSystem;
import com.myriad.combat.DeviceDurability;
import com.myriad.combat.CombatImpactProfile;
import com.myriad.combat.SkillTargets;
import com.myriad.combat.VanillaMeleeAttack;
import com.myriad.combat.effect.WindWallSystem;
import com.myriad.game.ModEntityTracker;
import com.myriad.network.Packets;
import com.myriad.network.payload.UiFeedbackPayload;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModItems;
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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 铆钉临时【钢钉路障】：宽 3 格 × 高 2.5 格，持续 6 秒（120 刻），正面自动挂载战术锚点；
 * 敌方普攻或技能命中 3 次击碎，阻挡敌方移动/地面突进并作为撞墙/锚击/牵引索有效墙面。
 */
public final class RivetBarricades {
    public static final double WIDTH = 3.0;
    public static final double HALF_WIDTH = WIDTH * 0.5;
    public static final double HEIGHT = 2.5;
    public static final double HALF_DEPTH = 0.35;
    public static final int LIFETIME_TICKS = 120;
    public static final int MAX_HITS = 3;

    public enum RemovalReason { EXPIRED, REPLACED, ENEMY_BROKEN, BREACH_SHATTERED, RECLAIMED, CLEARED }

    public static final String BUFF_BARRICADE = "g1_rivet_barricade";
    public static final String COUNTER_HITS = "g1_rivet_barricade_hits";

    private static final AtomicInteger NEXT_ID = new AtomicInteger();
    private static final Map<UUID, Barricade> BARRICADES = new HashMap<>();
    private static final Map<UUID, RemovalReason> LAST_REMOVAL = new HashMap<>();

    public static RemovalReason lastRemovalReason(UUID ownerId) {
        return LAST_REMOVAL.get(ownerId);
    }

    public static final class Barricade {
        public final int id;
        public final UUID ownerId;
        public final ServerLevel level;
        public final Vec3 center;
        public final Vec3 normal;
        public final Vec3 right;
        public final double baseY;
        public final long createdAt;
        public final long expiresAt;
        public final AABB broadBox;
        private final DeviceDurability durability = new DeviceDurability();
        private final List<Interaction> hitboxes = new ArrayList<>(3);
        private final Map<UUID, Vec3> lastSafePos = new HashMap<>();

        Barricade(int id, UUID ownerId, ServerLevel level, Vec3 center, Vec3 normal, Vec3 right,
                double baseY, long createdAt, long expiresAt) {
            this.id = id;
            this.ownerId = ownerId;
            this.level = level;
            this.center = center;
            this.normal = normal;
            this.right = right;
            this.baseY = baseY;
            this.createdAt = createdAt;
            this.expiresAt = expiresAt;
            this.broadBox = new AABB(
                    center.x - 2.4, baseY - 0.5, center.z - 2.4,
                    center.x + 2.4, baseY + HEIGHT + 0.5, center.z + 2.4);
        }

        public int hitsTaken() { return durability.hits(); }
        public int remainingHits() { return Math.max(0, MAX_HITS - hitsTaken()); }
        public Vec3 visualCenter() { return center.add(0, HEIGHT * 0.5, 0); }
        public Vec3 anchorPoint() { return center.add(0, 1.15, 0).add(normal.scale(HALF_DEPTH + 0.035)); }

        public boolean contains(Vec3 point, double pad) {
            if (point.y < baseY - 0.1 || point.y >= baseY + HEIGHT - 0.1) return false;
            Vec3 rel = point.subtract(center);
            return Math.abs(rel.dot(normal)) <= HALF_DEPTH + pad
                    && Math.abs(rel.dot(right)) <= HALF_WIDTH + pad;
        }

        public Vec3 segmentHit(Vec3 from, Vec3 to, double pad) {
            double hw = HALF_WIDTH + pad;
            double hd = HALF_DEPTH + pad;
            Vec3 relFrom = from.subtract(center);
            Vec3 relTo = to.subtract(center);
            double d0 = relFrom.dot(normal), d1 = relTo.dot(normal);
            double r0 = relFrom.dot(right), r1 = relTo.dot(right);
            double y0 = from.y - baseY, y1 = to.y - baseY;

            double[] minMax = clipAxis(d0, d1, -hd, hd, 0.0, 1.0);
            if (minMax == null) return null;
            minMax = clipAxis(r0, r1, -hw, hw, minMax[0], minMax[1]);
            if (minMax == null) return null;
            minMax = clipAxis(y0, y1, -0.1, HEIGHT - 0.05, minMax[0], minMax[1]);
            if (minMax == null) return null;
            return from.lerp(to, minMax[0]);
        }

        public double distanceToSurfaceSqr(Vec3 point) {
            Vec3 rel = point.subtract(center);
            double dn = Math.clamp(rel.dot(normal), -HALF_DEPTH, HALF_DEPTH);
            double dr = Math.clamp(rel.dot(right), -HALF_WIDTH, HALF_WIDTH);
            double dy = Math.clamp(point.y, baseY, baseY + HEIGHT);
            Vec3 closest = new Vec3(
                    center.x + normal.x * dn + right.x * dr,
                    dy,
                    center.z + normal.z * dn + right.z * dr);
            return closest.distanceToSqr(point);
        }
    }

    public record SweepHit(Barricade barricade, Vec3 clippedVelocity) {}

    private RivetBarricades() {}

    private static double[] clipAxis(double p0, double p1, double min, double max, double tMin, double tMax) {
        double dp = p1 - p0;
        if (Math.abs(dp) < 1e-9) {
            return (p0 >= min && p0 <= max) ? new double[]{tMin, tMax} : null;
        }
        double a = (min - p0) / dp;
        double b = (max - p0) / dp;
        double lo = Math.min(a, b);
        double hi = Math.max(a, b);
        double nextMin = Math.max(tMin, lo);
        double nextMax = Math.min(tMax, hi);
        return nextMin <= nextMax ? new double[]{nextMin, nextMax} : null;
    }

    /** Validate loaded chunks, world border, and unobstructed 3x2.5x0.7 rotated footprint volume. */
    public static boolean isFootprintValid(ServerLevel level, Vec3 groundCenter, Vec3 facingNormal) {
        return isFootprintClear(level, groundCenter, facingNormal);
    }

    /** Shared client/server footprint check using only {@link net.minecraft.world.level.Level} APIs. */
    public static boolean isFootprintClear(net.minecraft.world.level.Level level,
            net.minecraft.world.phys.Vec3 groundCenter, net.minecraft.world.phys.Vec3 facingNormal) {
        if (level == null || groundCenter == null || facingNormal == null) return false;
        Vec3 flat = new Vec3(facingNormal.x, 0, facingNormal.z);
        if (flat.lengthSqr() < 1e-6) return false;
        flat = flat.normalize();
        Vec3 right = new Vec3(-flat.z, 0, flat.x);
        double halfExtentX = Math.abs(right.x) * HALF_WIDTH + Math.abs(flat.x) * HALF_DEPTH;
        double halfExtentZ = Math.abs(right.z) * HALF_WIDTH + Math.abs(flat.z) * HALF_DEPTH;
        if (level instanceof ServerLevel arena && com.myriad.game.arena.CloudforgeLayout.overPass(
                arena, groundCenter, halfExtentX, halfExtentZ)) return false;
        int minX = (int) Math.floor(groundCenter.x - halfExtentX);
        int maxX = (int) Math.floor(groundCenter.x + halfExtentX);
        int minZ = (int) Math.floor(groundCenter.z - halfExtentZ);
        int maxZ = (int) Math.floor(groundCenter.z + halfExtentZ);
        int minY = (int) Math.floor(groundCenter.y + 0.05);
        int maxY = (int) Math.floor(groundCenter.y + HEIGHT - 0.05);
        if (minY < level.getMinY() || maxY >= level.getMinY() + level.getHeight()) return false;

        var blocks = TacticalAnchor.loadedBlocks(level);
        var border = level.getWorldBorder();
        for (int bx = minX; bx <= maxX; bx++) {
            for (int bz = minZ; bz <= maxZ; bz++) {
                if (level.getChunkSource().getChunkNow(bx >> 4, bz >> 4) == null) return false;
                BlockPos colPos = new BlockPos(bx, minY, bz);
                if (!border.isWithinBounds(colPos)) return false;
            }
        }
        // Check unobstructed 3.0 x 2.5 x 0.7 rotated OBB against actual block collision AABBs
        double obbMinY = groundCenter.y + 0.05;
        double obbMaxY = groundCenter.y + HEIGHT - 0.05;
        for (int bx = minX; bx <= maxX; bx++) {
            for (int bz = minZ; bz <= maxZ; bz++) {
                var chunk = level.getChunkSource().getChunkNow(bx >> 4, bz >> 4);
                if (chunk == null) return false;
                for (int by = minY; by <= maxY; by++) {
                    BlockPos pos = new BlockPos(bx, by, bz);
                    var shape = chunk.getBlockState(pos).getCollisionShape(blocks, pos);
                    if (shape.isEmpty()) continue;
                    for (AABB aabb : shape.toAabbs()) {
                        AABB worldBox = aabb.move(bx, by, bz);
                        if (worldBox.maxY <= obbMinY || worldBox.minY >= obbMaxY) continue;
                        if (aabbIntersectsFootprintXZ(worldBox, groundCenter, flat, right)) {
                            return false;
                        }
                    }
                }
            }
        }
        return true;
    }

    private static boolean aabbIntersectsFootprintXZ(AABB box, Vec3 center, Vec3 normal, Vec3 right) {
        double cx = (box.minX + box.maxX) * 0.5;
        double cz = (box.minZ + box.maxZ) * 0.5;
        double ex = (box.maxX - box.minX) * 0.5 - 0.01;
        double ez = (box.maxZ - box.minZ) * 0.5 - 0.01;
        if (ex <= 0 || ez <= 0) return false;
        double dx = cx - center.x;
        double dz = cz - center.z;
        // SAT axis 1: world X
        double obbEx = Math.abs(right.x) * HALF_WIDTH + Math.abs(normal.x) * HALF_DEPTH;
        if (Math.abs(dx) >= ex + obbEx) return false;
        // SAT axis 2: world Z
        double obbEz = Math.abs(right.z) * HALF_WIDTH + Math.abs(normal.z) * HALF_DEPTH;
        if (Math.abs(dz) >= ez + obbEz) return false;
        // SAT axis 3: barricade normal
        double projN = Math.abs(dx * normal.x + dz * normal.z);
        double boxN = ex * Math.abs(normal.x) + ez * Math.abs(normal.z);
        if (projN >= boxN + HALF_DEPTH) return false;
        // SAT axis 4: barricade right
        double projR = Math.abs(dx * right.x + dz * right.z);
        double boxR = ex * Math.abs(right.x) + ez * Math.abs(right.z);
        return projR < boxR + HALF_WIDTH;
    }

    public static Barricade spawn(ServerPlayer owner, Vec3 groundCenter, Vec3 facingNormal, long expiresAt) {
        if (owner == null || groundCenter == null) return null;
        remove(owner, RemovalReason.REPLACED);
        ServerLevel level = owner.level();
        Vec3 flat = new Vec3(facingNormal.x, 0, facingNormal.z);
        if (flat.lengthSqr() < 1e-6) {
            flat = Vec3.directionFromRotation(0, owner.getYRot()).scale(-1);
        } else {
            flat = flat.normalize();
        }
        Vec3 right = new Vec3(-flat.z, 0, flat.x);
        long now = DuelClock.now(owner);
        Barricade b = new Barricade(NEXT_ID.incrementAndGet(), owner.getUUID(), level,
                groundCenter, flat, right, groundCenter.y, now, expiresAt);
        spawnHitboxes(b);
        BARRICADES.put(owner.getUUID(), b);
        pushEnemiesOut(owner, b, false);
        syncBuffs(owner, b);
        Cast cast = vfxCast(owner);
        if (cast != null) {
            RivetAudio.playAt(owner, b.center, "barricade_deploy");
            RivetVfx.barricade(cast, b.center, b.normal, b.hitsTaken());
        }
        return b;
    }

    private static void spawnHitboxes(Barricade b) {
        for (double offset : new double[]{-1.0, 0.0, 1.0}) {
            Interaction box = EntityTypes.INTERACTION.create(b.level, EntitySpawnReason.MOB_SUMMONED);
            if (box == null) continue;
            box.setWidth(1.05f);
            box.setHeight((float) HEIGHT);
            box.setResponse(true);
            Vec3 at = b.center.add(b.right.scale(offset));
            box.setPos(at.x, b.baseY, at.z);
            ModEntityTracker.markGenerated(box, b.ownerId);
            b.level.addFreshEntity(box);
            b.hitboxes.add(box);
        }
    }

    public static Barricade active(ServerPlayer owner) {
        if (owner == null) return null;
        Barricade b = BARRICADES.get(owner.getUUID());
        if (b == null) return null;
        if (b.level != owner.level() || DuelClock.now(owner) >= b.expiresAt) {
            remove(owner, RemovalReason.EXPIRED);
            return null;
        }
        return b;
    }

    public static void refreshDurability(ServerPlayer owner) {
        Barricade b = active(owner);
        if (b == null || !b.durability.damaged()) return;
        b.durability.repair();
        syncBuffs(owner, b);
        Cast cast = vfxCast(owner);
        if (cast != null) {
            RivetVfx.barricade(cast, b.center, b.normal, 0);
            RivetVfx.mechanism(cast, b.center.add(b.normal.scale(.3)), b.normal, RivetVfx.WELD);
        }
    }

    public static void shatter(Cast c, Barricade b) {
        if (b == null) return;
        ServerPlayer owner = com.myriad.game.ai.AiMatchRuntime.resolveHero(b.level.getServer(), b.ownerId);
        if (owner != null) {
            remove(owner, RemovalReason.BREACH_SHATTERED);
            TacticalAnchor.onBarricadeLost(owner);
        } else {
            BARRICADES.remove(b.ownerId, b);
            LAST_REMOVAL.put(b.ownerId, RemovalReason.BREACH_SHATTERED);
            discardHitboxes(b);
        }
        if (c != null) {
            RivetVfx.barricadeShatter(c, b.visualCenter(), b.normal);
        }
    }

    public static void remove(ServerPlayer owner, boolean shatterFx) {
        remove(owner, shatterFx ? RemovalReason.ENEMY_BROKEN : RemovalReason.CLEARED);
    }

    public static void remove(ServerPlayer owner, RemovalReason reason) {
        if (owner == null) return;
        Barricade old = BARRICADES.remove(owner.getUUID());
        if (old != null) {
            LAST_REMOVAL.put(owner.getUUID(), reason);
            discardHitboxes(old);
            Cast cast = vfxCast(owner);
            if (cast != null) {
                RivetVfx.barricadeClear(cast);
                if (reason != RemovalReason.CLEARED && reason != RemovalReason.BREACH_SHATTERED) {
                    RivetVfx.barricadeRemoved(cast, old.visualCenter(), old.normal, reason);
                }
            }
        }
        syncBuffs(owner, null);
    }

    private static void discardHitboxes(Barricade b) {
        for (Interaction box : b.hitboxes) {
            if (box != null && box.isAlive()) box.discard();
        }
        b.hitboxes.clear();
    }

    public static void tick(ServerPlayer owner) {
        if (owner == null) return;
        Barricade b = active(owner);
        if (b == null) {
            syncBuffs(owner, null);
            return;
        }
        for (int i = 0; i < b.hitboxes.size(); i++) {
            Interaction box = b.hitboxes.get(i);
            if (box != null && !box.isRemoved() && b.level.hasChunkAt(box.blockPosition())) {
                Vec3 at = b.center.add(b.right.scale(i - 1.0));
                box.setPos(at.x, b.baseY, at.z);
            }
        }
        pushEnemiesOut(owner, b, true);
        if (b.level.getGameTime() % 4 == 0) {
            Cast cast = vfxCast(owner);
            if (cast != null) RivetVfx.barricade(cast, b.center, b.normal, b.hitsTaken());
        }
        syncBuffs(owner, b);
    }

    private static void syncBuffs(ServerPlayer owner, Barricade b) {
        PlayerData data = PlayerDataProvider.get(owner);
        int activeFlag = b == null ? 0 : 1;
        int hits = b == null ? 0 : b.hitsTaken();
        boolean changed = data.getDirectBuff(BUFF_BARRICADE) != activeFlag
                || data.getDirectBuff(COUNTER_HITS) != hits;
        data.setBuff(BUFF_BARRICADE, activeFlag);
        data.setBuff(COUNTER_HITS, hits);
        if (changed && owner.connection != null) {
            PlayerDataProvider.syncToClient(owner);
        }
    }

    public static boolean blocksDash(ServerPlayer mover, Vec3 from, Vec3 to) {
        if (mover == null || BARRICADES.isEmpty()) return false;
        ServerLevel level = mover.level();
        long now = DuelClock.now(mover);
        double pad = mover.getBbWidth() * 0.5 + 0.05;
        for (Barricade b : BARRICADES.values()) {
            if (b.level != level || now >= b.expiresAt) continue;
            ServerPlayer owner = com.myriad.game.ai.AiMatchRuntime.resolveHero(level.getServer(), b.ownerId);
            if (owner != null && !SkillTargets.hostile(owner, mover)) continue;
            if (from.y >= b.baseY + HEIGHT - 0.1) continue;
            if (b.contains(to, pad) || b.segmentHit(from, to, pad) != null) return true;
        }
        return false;
    }

    public static SweepHit sweepWall(LivingEntity target, Vec3 desired) {
        if (target == null || BARRICADES.isEmpty() || desired.horizontalDistanceSqr() < 1e-10) return null;
        ServerLevel level = target.level() instanceof ServerLevel sl ? sl : null;
        if (level == null) return null;
        long now = DuelClock.now(target);
        double pad = target.getBbWidth() * 0.5 + 0.02;
        Vec3 from = target.position();
        Vec3 to = from.add(desired);
        for (Barricade b : BARRICADES.values()) {
            if (b.level != level || now >= b.expiresAt) continue;
            if (from.y >= b.baseY + HEIGHT - 0.1 || from.y + target.getBbHeight() <= b.baseY) continue;
            ServerPlayer owner = com.myriad.game.ai.AiMatchRuntime.resolveHero(level.getServer(), b.ownerId);
            if (owner != null && !SkillTargets.enemy(owner, target)) continue;
            if (b.contains(from, pad)) {
                return new SweepHit(b, Vec3.ZERO);
            }
            Vec3 hit = b.segmentHit(from, to, pad);
            if (hit != null || b.contains(to, pad)) {
                Vec3 clipped = hit != null ? hit.subtract(from) : Vec3.ZERO;
                return new SweepHit(b, clipped);
            }
        }
        return null;
    }

    private static void pushEnemiesOut(ServerPlayer owner, Barricade b, boolean trackSafe) {
        List<LivingEntity> nearby = b.level.getEntitiesOfClass(LivingEntity.class,
                b.broadBox.inflate(2.0, 0.5, 2.0),
                e -> SkillTargets.enemy(owner, e));
        for (LivingEntity e : nearby) {
            if (trackSafe && RivetPush.autonomousMovementBlocked(e)) continue;
            if (e.getY() >= b.baseY + HEIGHT - 0.1 || e.getY() + e.getBbHeight() <= b.baseY) {
                if (trackSafe) b.lastSafePos.put(e.getUUID(), e.position());
                continue;
            }
            double pad = e.getBbWidth() * 0.5 + 0.05;
            Vec3 cur = e.position();
            Vec3 prev = b.lastSafePos.get(e.getUUID());
            if (!b.contains(cur, pad) && (prev == null || b.segmentHit(prev, cur, pad) == null)) {
                if (trackSafe) b.lastSafePos.put(e.getUUID(), cur);
                continue;
            }
            Vec3 ref = prev != null ? prev : owner.position();
            double refDepth = ref.subtract(b.center).dot(b.normal);
            double sign;
            if (prev != null && Math.abs(refDepth) > 1e-4) {
                sign = refDepth >= 0 ? 1.0 : -1.0;
            } else {
                double casterSide = owner.position().subtract(b.center).dot(b.normal);
                double entitySide = cur.subtract(b.center).dot(b.normal);
                sign = Math.abs(casterSide) > 0.2 ? (casterSide >= 0 ? -1.0 : 1.0) : (entitySide >= 0 ? 1.0 : -1.0);
            }
            double lateral = Math.clamp(cur.subtract(b.center).dot(b.right), -HALF_WIDTH - pad, HALF_WIDTH + pad);
            double exitDepth = sign * (HALF_DEPTH + pad + 0.08);
            Vec3 pushed = new Vec3(
                    b.center.x + b.normal.x * exitDepth + b.right.x * lateral,
                    cur.y,
                    b.center.z + b.normal.z * exitDepth + b.right.z * lateral);
            if (!canOccupy(e, pushed) && prev != null && canOccupy(e, prev) && !b.contains(prev, pad)) {
                pushed = prev;
            }
            e.teleportTo(pushed.x, pushed.y, pushed.z);
            if (e instanceof ServerPlayer sp && sp.connection != null) {
                sp.connection.resetPosition();
            }
            Vec3 vel = e.getDeltaMovement();
            double intoWall = vel.dot(b.normal) * (-sign);
            if (intoWall > 0) {
                e.setDeltaMovement(vel.add(b.normal.scale(intoWall * sign)));
            }
            b.lastSafePos.put(e.getUUID(), pushed);
        }
    }

    private static boolean canOccupy(LivingEntity entity, Vec3 pos) {
        if (!entity.level().hasChunkAt(BlockPos.containing(pos))) return false;
        return entity.level().noCollision(entity, entity.getBoundingBox().move(pos.subtract(entity.position())));
    }

    // ---- 敌方 3 次普攻/技能击碎反制 ----

    private static boolean isEnemyHero(ServerPlayer attacker, Barricade b) {
        if (attacker == null || b == null || attacker.level() != b.level) return false;
        if (!AbilityRuntime.valid(attacker) || attacker.getUUID().equals(b.ownerId)) return false;
        ServerPlayer owner = com.myriad.game.ai.AiMatchRuntime.resolveHero(b.level.getServer(), b.ownerId);
        return owner == null || SkillTargets.hostile(attacker, owner);
    }

    private static boolean registerHit(Barricade b, ServerPlayer attacker, String hitKey) {
        return registerHit(b, attacker, hitKey, 1);
    }

    private static boolean registerHit(Barricade b, ServerPlayer attacker, String hitKey, double weight) {
        if (b == null || attacker == null || !isEnemyHero(attacker, b)) return false;
        int before = b.hitsTaken();
        if (!b.durability.hit(hitKey, weight)) return false;
        if (b.hitsTaken() == before) return true;
        ServerPlayer owner = com.myriad.game.ai.AiMatchRuntime.resolveHero(b.level.getServer(), b.ownerId);
        if (b.hitsTaken() >= MAX_HITS) {
            if (owner != null) {
                remove(owner, RemovalReason.ENEMY_BROKEN);
                TacticalAnchor.onBarricadeLost(owner);
            } else {
                BARRICADES.remove(b.ownerId, b);
                LAST_REMOVAL.put(b.ownerId, RemovalReason.ENEMY_BROKEN);
                discardHitboxes(b);
            }
        } else if (owner != null) {
            syncBuffs(owner, b);
            Cast cast = vfxCast(owner);
            if (cast != null) RivetVfx.barricade(cast, b.center, b.normal, b.hitsTaken());
        }
        Packets.sendToPlayer(attacker, new UiFeedbackPayload(CombatImpactProfile.STRUCTURE.payload(false)));
        RivetAudio.playAt(attacker, b.visualCenter(), "wall_barricade");
        return true;
    }

    public static boolean onInteractionAttack(ServerPlayer attacker, Interaction interaction) {
        if (attacker == null || interaction == null || BARRICADES.isEmpty()) return false;
        Barricade matched = findByHitbox(interaction);
        if (matched == null) return false;
        if (!isEnemyHero(attacker, matched)) return true;
        if (!holdsRoleWeapon(attacker) || !VanillaMeleeAttack.canStrike(attacker)) return true;
        if (!attacker.isWithinEntityInteractionRange(interaction, 0.5) || !attacker.hasLineOfSight(interaction)) {
            return true;
        }
        com.myriad.combat.BasicAttackSystem.released(attacker);
        attacker.resetAttackStrengthTicker();
        attacker.swing(InteractionHand.MAIN_HAND, attacker.getMainHandItem().getAttackAnimation(), false);
        registerHit(matched, attacker, "melee:" + attacker.getUUID() + ":" + attacker.level().getGameTime());
        return true;
    }

    public static boolean tryMeleeHit(ServerPlayer attacker) {
        if (attacker == null || BARRICADES.isEmpty() || !holdsRoleWeapon(attacker)) return false;
        double reach = attacker.entityInteractionRange();
        if (reach <= 0) return false;
        Vec3 eye = attacker.getEyePosition();
        Vec3 facing = attacker.getLookAngle().multiply(1, 0, 1);
        if (facing.lengthSqr() < 1e-6) facing = Vec3.directionFromRotation(0, attacker.getYRot());
        facing = facing.normalize();

        Barricade best = null;
        double bestDist = Double.MAX_VALUE;
        for (Barricade b : BARRICADES.values()) {
            if (!isEnemyHero(attacker, b)) continue;
            AABB box = b.broadBox;
            if (!BasicAttackSystem.inMeleeArc(attacker.position(), facing, box, reach, BasicAttackSystem.MELEE_HALF_ANGLE)) {
                continue;
            }
            if (b.segmentHit(eye, eye.add(attacker.getLookAngle().scale(reach + 0.6)), 0.35) == null
                    && b.distanceToSurfaceSqr(eye) > (reach + 0.5) * (reach + 0.5)) {
                continue;
            }
            if (attacker.level().clip(new ClipContext(eye, b.visualCenter(),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, attacker)).getType() != HitResult.Type.MISS) {
                continue;
            }
            double d2 = eye.distanceToSqr(b.visualCenter());
            if (d2 < bestDist) {
                bestDist = d2;
                best = b;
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

    public static Vec3 onBasicSegment(ServerPlayer attacker, Vec3 from, Vec3 to, double radius, UUID flightId) {
        return onBasicSegment(attacker, from, to, radius, flightId, 1);
    }

    public static Vec3 onBasicSegment(ServerPlayer attacker, Vec3 from, Vec3 to, double radius, UUID flightId, double weight) {
        Vec3 device = com.myriad.character.skills.qinuo.OrbitDevices.segment(attacker,from,to,radius,weight,flightId,true);
        if (device != null) return device;
        return onEnemySegment(attacker, from, to, radius, "basic:" + flightId, weight);
    }

    public static Vec3 onSkillSegment(Cast c, Vec3 from, Vec3 to, double radius) {
        if (c == null || c.player == null || !c.committed()) return null;
        Vec3 device = com.myriad.character.skills.qinuo.OrbitDevices.segment(c.player,from,to,radius,1,c,true);
        if (device != null) return device;
        return onEnemySegment(c.player, from, to, radius, "skill:" + c.player.getUUID() + ":" + c.castId(), 1);
    }

    public static Vec3 firstEnemyContact(ServerPlayer player, Vec3 from, Vec3 to, double radius) {
        Vec3 nearest=null;
        for (var b:BARRICADES.values()) {
            if (!isEnemyHero(player,b)) continue;
            var hit=b.segmentHit(from,to,radius);
            if (hit!=null && (nearest==null || hit.distanceToSqr(from)<nearest.distanceToSqr(from))) nearest=hit;
        }
        return nearest;
    }

    public static Vec3 onSkillLine(Cast c, Vec3 from, Vec3 to, double radius) {
        if (c == null || c.player == null) return null;
        return onEnemySegment(c.player, from, to, radius, "skill:" + c.player.getUUID() + ":" + c.castId(), 1);
    }

    /** Read-only query: closest enemy barricade hit on [from, to], without consuming durability. */
    public static Vec3 firstEnemyHit(ServerPlayer attacker, Vec3 from, Vec3 to) {
        if (attacker == null || BARRICADES.isEmpty() || from == null || to == null) return null;
        Vec3 bestHit = null;
        double bestDist = Double.POSITIVE_INFINITY;
        for (Barricade b : BARRICADES.values()) {
            if (!isEnemyHero(attacker, b)) continue;
            Vec3 hit = b.segmentHit(from, to, 0.05);
            if (hit == null) continue;
            if (attacker.level().clip(new ClipContext(from, hit,
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, attacker)).getType() != HitResult.Type.MISS) {
                continue;
            }
            if (WindWallSystem.firstEnemyHit(attacker, from, hit) != null) continue;
            double d2 = from.distanceToSqr(hit);
            if (d2 < bestDist) {
                bestDist = d2;
                bestHit = hit;
            }
        }
        return bestHit;
    }

    private static Vec3 onEnemySegment(ServerPlayer attacker, Vec3 from, Vec3 to, double radius, String key, double weight) {
        if (attacker == null || BARRICADES.isEmpty() || from == null || to == null) return null;
        Barricade best = null;
        Vec3 bestHit = null;
        double bestDist = Double.POSITIVE_INFINITY;
        for (Barricade b : new ArrayList<>(BARRICADES.values())) {
            if (!isEnemyHero(attacker, b)) continue;
            Vec3 hit = b.segmentHit(from, to, radius);
            if (hit == null) continue;
            if (attacker.level().clip(new ClipContext(from, hit,
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, attacker)).getType() != HitResult.Type.MISS) {
                continue;
            }
            if (WindWallSystem.firstEnemyHit(attacker, from, hit) != null) continue;
            double d2 = from.distanceToSqr(hit);
            if (d2 < bestDist) {
                bestDist = d2;
                best = b;
                bestHit = hit;
            }
        }
        if (best == null) return null;
        registerHit(best, attacker, key, weight);
        return bestHit;
    }

    public static void onSkillArea(Cast c, Vec3 center, Vec3 sightOrigin, double radius) {
        if (c != null) com.myriad.character.skills.qinuo.OrbitDevices.area(c,center,sightOrigin,radius);
        if (c == null || c.player == null || BARRICADES.isEmpty() || center == null) return;
        String key = "skill:" + c.player.getUUID() + ":" + c.castId();
        for (Barricade b : new ArrayList<>(BARRICADES.values())) {
            if (!isEnemyHero(c.player, b)) continue;
            if (b.distanceToSurfaceSqr(center) > radius * radius) continue;
            if (c.player.level().clip(new ClipContext(sightOrigin, b.visualCenter(),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, c.player)).getType() != HitResult.Type.MISS) {
                continue;
            }
            registerHit(b, c.player, key);
        }
    }

    public static void onSkillCone(Cast c, Vec3 origin, Vec3 forward, double range, double degrees) {
        if (c == null || c.player == null || BARRICADES.isEmpty() || origin == null || forward == null) return;
        Vec3 flat = new Vec3(forward.x, 0, forward.z);
        if (flat.lengthSqr() < 1e-6) return;
        flat = flat.normalize();
        double halfRad = Math.toRadians(degrees * 0.5);
        String key = "skill:" + c.player.getUUID() + ":" + c.castId();
        for (Barricade b : new ArrayList<>(BARRICADES.values())) {
            if (!isEnemyHero(c.player, b)) continue;
            if (b.distanceToSurfaceSqr(origin) > range * range + 0.01) continue;
            if (!BasicAttackSystem.inMeleeArc(origin, flat, b.broadBox, range + 0.5, halfRad)) continue;
            if (c.player.level().clip(new ClipContext(origin.add(0, 1.0, 0), b.visualCenter(),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, c.player)).getType() != HitResult.Type.MISS) {
                continue;
            }
            registerHit(b, c.player, key);
        }
    }

    private static Barricade findByHitbox(Interaction interaction) {
        for (Barricade b : BARRICADES.values()) {
            if (b.hitboxes.contains(interaction)) return b;
        }
        return null;
    }

    private static Cast vfxCast(ServerPlayer owner) {
        var skill = FirstGroupSkills.node("rivet", 3);
        return skill == null ? null : AbilityRuntime.context(owner, skill);
    }

    public static void clear(ServerPlayer owner) {
        remove(owner, RemovalReason.CLEARED);
        if (owner != null) LAST_REMOVAL.remove(owner.getUUID());
    }

    public static void clearAll() {
        for (Barricade b : BARRICADES.values()) {
            discardHitboxes(b);
        }
        BARRICADES.clear();
        LAST_REMOVAL.clear();
    }
}
