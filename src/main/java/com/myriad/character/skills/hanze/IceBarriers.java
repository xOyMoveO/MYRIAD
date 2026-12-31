package com.myriad.character.skills.hanze;

import com.myriad.game.duel.DuelClock;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.FirstGroupSkills;
import com.myriad.combat.DamageCalc.Kind;
import com.myriad.combat.SkillTargets;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModSounds;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Pure server-side geometric ice barriers for Hanze (Issue #155):
 * - W ("Frost Wall"): 5x3x0.9 flat OBB, 90t (4.5s), max 1 per caster FIFO, synced as "g2_hanze_wall".
 * - U-B ("Winter Bastion"): 8-block curved 3-panel OBB 4.5b ahead, 100t (5s), max 1 FIFO, synced as "g2_hanze_bastion".
 * - Blocks hostile movement and ground dashes (allies pass smoothly; leaps/blinks clear overhead).
 * - Shatterable by Hanze heavy strikes for AoE/directional shatter bursts (+2 Frost stacks).
 */
public final class IceBarriers {
    public enum KindType { WALL, BASTION }

    public static final double WALL_WIDTH = 5.0;
    public static final double WALL_HEIGHT = 3.0;
    public static final double WALL_HALF_DEPTH = 0.45;
    public static final int WALL_LIFETIME_TICKS = 90;

    public static final double BASTION_OFFSET = 4.5;
    public static final double BASTION_CENTER_WIDTH = 3.0;
    public static final double BASTION_WING_WIDTH = 2.8;
    public static final double BASTION_WING_ANGLE_DEG = 24.0;
    public static final int BASTION_LIFETIME_TICKS = 100;

    public static final double SHATTER_RADIUS = 5.0;
    public static final double LANCE_SHOTGUN_WIDTH = 6.0;
    public static final double LANCE_SHOTGUN_DEPTH = 7.0;
    public static final double BASTION_BLAST_WIDTH = 8.0;
    public static final double BASTION_BLAST_DEPTH = 6.5;

    public static final String BUFF_WALL = "g2_hanze_wall";
    public static final String BUFF_BASTION = "g2_hanze_bastion";

    private static final DustParticleOptions ICE_CRYSTAL = new DustParticleOptions(0x8BE6FF, 1.2f);
    private static final Map<UUID, List<Barrier>> BARRIERS = new HashMap<>();

    public record Segment(Vec3 center, Vec3 normal, Vec3 right, double halfWidth, double halfDepth,
            double baseY, double height) {

        public boolean contains(Vec3 point, double pad) {
            if (point.y < baseY - 0.1 || point.y >= baseY + height - 0.1) return false;
            Vec3 rel = point.subtract(center);
            return Math.abs(rel.dot(normal)) <= halfDepth + pad
                    && Math.abs(rel.dot(right)) <= halfWidth + pad;
        }

        public Vec3 segmentHit(Vec3 from, Vec3 to, double pad) {
            double hw = halfWidth + pad;
            double hd = halfDepth + pad;
            Vec3 relFrom = from.subtract(center);
            Vec3 relTo = to.subtract(center);
            double d0 = relFrom.dot(normal), d1 = relTo.dot(normal);
            double r0 = relFrom.dot(right), r1 = relTo.dot(right);
            double y0 = from.y - baseY, y1 = to.y - baseY;

            double tMin = 0.0, tMax = 1.0;
            double[] minMax;
            minMax = clipAxis(d0, d1, -hd, hd, tMin, tMax);
            if (minMax == null) return null;
            minMax = clipAxis(r0, r1, -hw, hw, minMax[0], minMax[1]);
            if (minMax == null) return null;
            minMax = clipAxis(y0, y1, -0.1, height - 0.05, minMax[0], minMax[1]);
            if (minMax == null) return null;
            return from.lerp(to, minMax[0]);
        }

        public boolean overlapsSphere(Vec3 sphereCenter, double radius) {
            Vec3 rel = sphereCenter.subtract(center);
            double dn = Math.clamp(rel.dot(normal), -halfDepth, halfDepth);
            double dr = Math.clamp(rel.dot(right), -halfWidth, halfWidth);
            double dy = Math.clamp(sphereCenter.y, baseY, baseY + height);
            Vec3 closest = new Vec3(
                    center.x + normal.x * dn + right.x * dr,
                    dy,
                    center.z + normal.z * dn + right.z * dr);
            return closest.distanceToSqr(sphereCenter) <= radius * radius;
        }
    }

    public static final class Barrier {
        public final int id;
        public final UUID owner;
        public final ServerLevel level;
        public final KindType kind;
        public final Vec3 center;
        public final Vec3 forward;
        public final Vec3 right;
        public final double baseY;
        public final double height;
        public final long createdAt;
        public final long expiresAt;
        public final List<Segment> segments;
        public final AABB broadBox;
        final Map<UUID, Vec3> lastSafePos = new HashMap<>();

        Barrier(int id, UUID owner, ServerLevel level, KindType kind, Vec3 center, Vec3 forward,
                Vec3 right, double baseY, double height, long createdAt, long expiresAt, List<Segment> segments) {
            this.id = id;
            this.owner = owner;
            this.level = level;
            this.kind = kind;
            this.center = center;
            this.forward = forward;
            this.right = right;
            this.baseY = baseY;
            this.height = height;
            this.createdAt = createdAt;
            this.expiresAt = expiresAt;
            this.segments = List.copyOf(segments);
            double maxSpan = kind == KindType.BASTION ? 5.5 : 3.5;
            this.broadBox = new AABB(
                    center.x - maxSpan, baseY - 1.0, center.z - maxSpan,
                    center.x + maxSpan, baseY + height + 1.0, center.z + maxSpan);
        }

        public int remainingTicks(long now) {
            return (int) Math.max(0, expiresAt - now);
        }

        public Vec3 lastSafe(UUID entityId) {
            return lastSafePos.get(entityId);
        }
    }

    private IceBarriers() {}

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

    private static Vec3 horizontal(Vec3 dir) {
        Vec3 flat = new Vec3(dir.x, 0, dir.z);
        return flat.lengthSqr() < 1e-6 ? new Vec3(0, 0, 1) : flat.normalize();
    }

    public static Barrier spawnWall(Cast c, Vec3 center, Vec3 forward) {
        if (c == null || c.player == null || !FrostShatter.isHanze(c.player) || !AbilityRuntime.valid(c.player)) {
            return null;
        }
        Vec3 flat = horizontal(forward);
        Vec3 right = new Vec3(-flat.z, 0, flat.x);
        double baseY = center.y;
        return registerBarrier(c, KindType.WALL, center, flat, right, baseY, WALL_HEIGHT,
                WALL_LIFETIME_TICKS, wallSegments(center, flat, right));
    }

    static List<Segment> wallSegments(Vec3 center, Vec3 forward, Vec3 right) {
        return List.of(new Segment(center, forward, right, WALL_WIDTH * 0.5, WALL_HALF_DEPTH, center.y, WALL_HEIGHT));
    }

    /** Shared 3-panel concave Winter Bastion segment geometry for server collision and client VFX. */
    public static List<Segment> bastionSegments(Vec3 center, Vec3 forward) {
        Vec3 flat = horizontal(forward);
        Vec3 right = new Vec3(-flat.z, 0, flat.x);
        double baseY = center.y;

        double centerHalf = BASTION_CENTER_WIDTH * 0.5;
        double wingHalf = BASTION_WING_WIDTH * 0.5;
        double angle = Math.toRadians(BASTION_WING_ANGLE_DEG);
        double cos = Math.cos(angle), sin = Math.sin(angle);

        Segment mid = new Segment(center, flat, right, centerHalf, WALL_HALF_DEPTH, baseY, WALL_HEIGHT);

        // Curve wings backward toward Hanze slightly to form a protective concave bastion (~8 blocks wide).
        Vec3 rightWingDir = right.scale(cos).add(flat.scale(-sin)).normalize();
        Vec3 rightWingNormal = new Vec3(-rightWingDir.z, 0, rightWingDir.x);
        Vec3 rightWingCenter = center.add(right.scale(centerHalf)).add(rightWingDir.scale(wingHalf));
        Segment rightSeg = new Segment(rightWingCenter, rightWingNormal, rightWingDir,
                wingHalf, WALL_HALF_DEPTH, baseY, WALL_HEIGHT);

        Vec3 leftWingDir = right.scale(-cos).add(flat.scale(-sin)).normalize();
        Vec3 leftWingNormal = new Vec3(leftWingDir.z, 0, -leftWingDir.x);
        Vec3 leftWingCenter = center.add(right.scale(-centerHalf)).add(leftWingDir.scale(wingHalf));
        Segment leftSeg = new Segment(leftWingCenter, leftWingNormal, leftWingDir,
                wingHalf, WALL_HALF_DEPTH, baseY, WALL_HEIGHT);

        return List.of(leftSeg, mid, rightSeg);
    }

    public static Barrier spawnBastion(Cast c, Vec3 origin, Vec3 forward) {
        if (c == null || c.player == null || !FrostShatter.isHanze(c.player) || !AbilityRuntime.valid(c.player)) {
            return null;
        }
        Vec3 flat = horizontal(forward);
        Vec3 right = new Vec3(-flat.z, 0, flat.x);
        Vec3 center = origin.add(flat.scale(BASTION_OFFSET));
        return registerBarrier(c, KindType.BASTION, center, flat, right, origin.y, WALL_HEIGHT,
                BASTION_LIFETIME_TICKS, bastionSegments(center, flat));
    }

    private static Barrier registerBarrier(Cast c, KindType kind, Vec3 center, Vec3 flat, Vec3 right,
            double baseY, double height, int lifetimeTicks, List<Segment> segments) {
        ServerLevel level = c.player.level();
        long now = DuelClock.now(c.player);
        for (var segment:segments) {
            var rightAxis=segment.right();
            var axis=segment.normal();
            if (com.myriad.game.arena.CloudforgeLayout.overPass(level,segment.center(),
                    Math.abs(rightAxis.x)*segment.halfWidth()+Math.abs(axis.x)*segment.halfDepth(),
                    Math.abs(rightAxis.z)*segment.halfWidth()+Math.abs(axis.z)*segment.halfDepth())) return null;
        }
        List<Barrier> list = BARRIERS.computeIfAbsent(c.player.getUUID(), ignored -> new ArrayList<>());
        pruneExpired(c.player, list, level, now);

        // Max 1 FIFO barrier per KindType (WALL or BASTION).
        Iterator<Barrier> it = list.iterator();
        while (it.hasNext()) {
            Barrier old = it.next();
            if (old.kind == kind) {
                it.remove();
                Cast oldCast = barrierCast(c.player, old.kind);
                if (oldCast != null) AbilityVisuals.finishFlight(oldCast, old.id);
                emitDissipate(c.player, old);
            }
        }

        Barrier barrier = new Barrier(c.newVisualInstance(), c.player.getUUID(), level, kind,
                center, flat, right, baseY, height, now, now + lifetimeTicks, segments);
        list.add(barrier);
        syncBarrierBuffs(c.player, list, now, true);

        // Smoothly eject any overlapping hostile units out of the spawned barrier.
        pushEnemiesOut(c.player, barrier, list, false);
        showBarrierVfx(barrierCast(c.player, kind), barrier, now);
        level.playSound(null, center.x, baseY + 1.0, center.z,
                ModSounds.HANZE_FROST_SHIELD_CAST.get(), SoundSource.PLAYERS, 0.85f, 1.1f);
        return barrier;
    }

    private static void syncBarrierBuffs(ServerPlayer owner, List<Barrier> list, long now, boolean pushPacket) {
        int wallTicks = 0;
        int bastionTicks = 0;
        if (list != null) {
            for (Barrier b : list) {
                int rem = b.remainingTicks(now);
                if (b.kind == KindType.WALL) wallTicks = Math.max(wallTicks, rem);
                else if (b.kind == KindType.BASTION) bastionTicks = Math.max(bastionTicks, rem);
            }
        }
        PlayerData data = PlayerDataProvider.get(owner);
        boolean changed = false;
        if ((data.getDirectBuff(BUFF_WALL) > 0) != (wallTicks > 0)
                || Math.abs(data.getDirectBuff(BUFF_WALL) - wallTicks) >= 20) {
            data.setBuff(BUFF_WALL, wallTicks);
            changed = true;
        } else {
            data.setBuff(BUFF_WALL, wallTicks);
        }
        if ((data.getDirectBuff(BUFF_BASTION) > 0) != (bastionTicks > 0)
                || Math.abs(data.getDirectBuff(BUFF_BASTION) - bastionTicks) >= 20) {
            data.setBuff(BUFF_BASTION, bastionTicks);
            changed = true;
        } else {
            data.setBuff(BUFF_BASTION, bastionTicks);
        }
        if ((changed || pushPacket) && owner.connection != null) {
            PlayerDataProvider.syncToClient(owner);
        }
    }

    /** Called by AbilityTargeting.clearSweep so ground dashes stop cleanly against enemy ice barriers. */
    public static Vec3 firstEnemyContact(ServerPlayer mover, Vec3 from, Vec3 to, double pad) {
        Vec3 nearest=null;
        var level=mover.level();
        for (var entry:BARRIERS.entrySet()) {
            var owner=com.myriad.game.ai.AiMatchRuntime.resolveHero(level.getServer(), entry.getKey());
            if (entry.getKey().equals(mover.getUUID()) || isFriendlyBarrier(entry.getKey(), owner, mover)) continue;
            for (var b:entry.getValue()) {
                if (b.level!=level || DuelClock.now(mover)>=b.expiresAt) continue;
                for (var segment:b.segments) {
                    Vec3 hit=segment.segmentHit(from,to,pad);
                    if (hit!=null && (nearest==null || hit.distanceToSqr(from)<nearest.distanceToSqr(from))) nearest=hit;
                }
            }
        }
        return nearest;
    }

    public static boolean blocksDash(ServerPlayer mover, Vec3 from, Vec3 to) {
        if (mover == null || BARRIERS.isEmpty()) return false;
        ServerLevel level = mover.level();
        long now = DuelClock.now(mover);
        double pad = mover.getBbWidth() * 0.5 + 0.05;
        for (var entry : BARRIERS.entrySet()) {
            List<Barrier> list = entry.getValue();
            if (list.isEmpty()) continue;
            ServerPlayer owner = com.myriad.game.ai.AiMatchRuntime.resolveHero(level.getServer(), entry.getKey());
            for (Barrier b : list) {
                if (b.level != level || now >= b.expiresAt) continue;
                if (entry.getKey().equals(mover.getUUID()) || isFriendlyBarrier(entry.getKey(), owner, mover)) continue;
                if (from.y >= b.baseY + b.height - 0.1) continue;
                for (Segment seg : b.segments) {
                    if (seg.contains(to, pad) || seg.segmentHit(from, to, pad) != null) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean isFriendlyBarrier(UUID ownerId, ServerPlayer owner, ServerPlayer mover) {
        if (owner != null) {
            return !SkillTargets.hostile(owner, mover);
        }
        var manager = com.myriad.game.GameManager.get();
        if (manager == null) return false;
        var ownerFaction = manager.queueFaction(ownerId);
        var moverFaction = manager.factionOf(mover);
        return ownerFaction != null && ownerFaction == moverFaction;
    }

    /** Returns the first barrier of `owner` intersected by the segment [from, to], or null. */
    public static Barrier firstFriendlyHit(ServerPlayer owner, Vec3 from, Vec3 to, double pad) {
        BarrierHit contact = firstFriendlyContact(owner, from, to, pad);
        return contact == null ? null : contact.barrier();
    }

    record BarrierHit(Barrier barrier, Vec3 point) {}

    static BarrierHit firstFriendlyContact(ServerPlayer owner, Vec3 from, Vec3 to, double pad) {
        if (owner == null) return null;
        List<Barrier> list = BARRIERS.get(owner.getUUID());
        if (list == null || list.isEmpty()) return null;
        long now = DuelClock.now(owner);
        BarrierHit best = null;
        double bestDist = Double.POSITIVE_INFINITY;
        for (Barrier b : list) {
            if (b.level != owner.level() || now >= b.expiresAt) continue;
            for (Segment seg : b.segments) {
                Vec3 hit = seg.segmentHit(from, to, pad);
                if (hit != null) {
                    double d = from.distanceToSqr(hit);
                    if (d < bestDist) {
                        bestDist = d;
                        best = new BarrierHit(b, hit);
                    }
                }
            }
        }
        return best;
    }

    /** Returns all active barriers of `owner` overlapping the horizontal sphere (center, radius). */
    public static List<Barrier> overlapping(ServerPlayer owner, Vec3 center, double radius) {
        if (owner == null) return List.of();
        List<Barrier> list = BARRIERS.get(owner.getUUID());
        if (list == null || list.isEmpty()) return List.of();
        long now = DuelClock.now(owner);
        List<Barrier> result = new ArrayList<>();
        for (Barrier b : list) {
            if (b.level != owner.level() || now >= b.expiresAt) continue;
            for (Segment seg : b.segments) {
                if (seg.overlapsSphere(center, radius)) {
                    result.add(b);
                    break;
                }
            }
        }
        return result;
    }

    /** Shatters a friendly barrier into AoE or directional shotgun shrapnel + 2 Frost stacks. */
    public static void shatter(Cast c, Barrier barrier, Vec3 blastDir, boolean lanceSuperShotgun,
            float lanceDamage, Map<UUID, Integer> overlapCounts) {
        shatter(c, barrier, blastDir, lanceSuperShotgun, lanceDamage, overlapCounts, true);
    }

    /** Shatters a friendly barrier with optional audio suppression for multi-blast sound merging. */
    public static void shatter(Cast c, Barrier barrier, Vec3 blastDir, boolean lanceSuperShotgun,
            float lanceDamage, Map<UUID, Integer> overlapCounts, boolean playSound) {
        if (c == null || c.player == null || barrier == null) return;
        List<Barrier> list = BARRIERS.get(c.player.getUUID());
        if (list == null || !list.remove(barrier)) return;
        long now = c.now();
        syncBarrierBuffs(c.player, list, now, true);

        // Retire the barrier's own WALL mesh immediately so no stale outline outlives the shatter tick.
        Cast bCast = barrierCast(c.player, barrier.kind);
        if (bCast != null) AbilityVisuals.finishFlight(bCast, barrier.id);

        ServerLevel level = c.player.level();
        Vec3 dir = horizontal(blastDir != null && blastDir.lengthSqr() > 1e-4 ? blastDir : barrier.forward);
        Vec3 right = new Vec3(-dir.z, 0, dir.x);

        List<LivingEntity> candidates = level.getEntitiesOfClass(LivingEntity.class,
                barrier.broadBox.inflate(8.5, 2.5, 8.5),
                t -> FrostShatter.currentTarget(c, t));

        float damageBase = (lanceSuperShotgun ? lanceDamage : FrostShatter.baseShatterDamage(c))
                + FrostShatter.paBonusDamage(c);

        for (LivingEntity t : candidates) {
            boolean inBlast = false;
            if (lanceSuperShotgun) {
                // Wide directional shotgun beyond the pierced wall/bastion: 6x7 (Wall) or 8x7.5 (Bastion).
                double halfW = (barrier.kind == KindType.BASTION ? BASTION_BLAST_WIDTH : LANCE_SHOTGUN_WIDTH) * 0.5;
                double depth = barrier.kind == KindType.BASTION ? 7.5 : LANCE_SHOTGUN_DEPTH;
                Vec3 rel = t.position().subtract(barrier.center);
                double forwardProj = rel.dot(dir);
                double sideProj = Math.abs(rel.dot(right));
                inBlast = forwardProj >= -1.0 && forwardProj <= depth && sideProj <= halfW
                        && Math.abs(t.getY() - barrier.baseY) <= 3.5;
            } else {
                inBlast = inCollapse(barrier.kind, barrier.segments, barrier.center, barrier.forward, barrier.right, t.position());
            }
            if (!inBlast) continue;
            if (!FrostShatter.hasBlockLos(level, c.player,
                    barrier.center.add(0, 1.0, 0), t.getBoundingBox().getCenter())) {
                continue;
            }
            float dmg = FrostShatter.nextOverlapDamage(damageBase, t.getUUID(), overlapCounts);
            AbilityVisuals.beam(c, barrier.center.add(0, 1.0, 0), t.getBoundingBox().getCenter(), 0.14);
            FrostShatter.damageThen(c, t, dmg, Kind.MAGIC, false, () -> FrostShatter.addStacks(c, t, 2));
        }

        if (lanceSuperShotgun && barrier.kind == KindType.WALL) {
            AbilityVisuals.emit(c, AbilityVfxGeometry.BURST, barrier.center.add(0, 0.08, 0),
                    barrier.center.add(dir).add(0, 0.08, 0), LANCE_SHOTGUN_DEPTH,
                    IceBarrierVfxGeometry.ANGLE_WALL_LANCE_RECT, 12, false);
        } else if (lanceSuperShotgun) {
            AbilityVisuals.emit(c, AbilityVfxGeometry.BURST, barrier.center.add(0, 0.08, 0),
                    barrier.center.add(dir).add(0, 0.08, 0), 7.5,
                    IceBarrierVfxGeometry.ANGLE_BASTION_LANCE_RECT, 12, false);
        } else {
            boolean bastion = barrier.kind == KindType.BASTION;
            Vec3 base = barrier.center.add(0, 0.08, 0);
            AbilityVisuals.emit(c, AbilityVfxGeometry.BURST, base, base.add(barrier.forward),
                    collapseBound(barrier.kind), bastion ? IceBarrierVfxGeometry.ANGLE_BASTION_COLLAPSE
                            : IceBarrierVfxGeometry.ANGLE_WALL_COLLAPSE, 12, false);
        }
        for (Segment seg : barrier.segments) {
            AbilityVisuals.pillar(c, seg.center(), 2.6);
            level.sendParticles(ParticleTypes.SNOWFLAKE, seg.center().x, barrier.baseY + 1.1, seg.center().z,
                    20, seg.halfWidth * 0.6, 0.8, seg.halfWidth * 0.6, 0.08);
        }
        if (playSound) {
            level.playSound(null, barrier.center.x, barrier.baseY + 1.0, barrier.center.z,
                    ModSounds.HANZE_ABSOLUTE_ZERO_BURST.get(), SoundSource.PLAYERS, 0.8f, 1.15f);
        }
        FrostShatter.onShatterTriggered(c);
    }

    static double collapseBound(KindType kind) {
        double span = kind == KindType.WALL ? WALL_WIDTH / 2 : BASTION_CENTER_WIDTH / 2 + BASTION_WING_WIDTH;
        return span + WALL_HALF_DEPTH + SHATTER_RADIUS;
    }

    /** Shared by damage resolution and the ground outline. Block sight is checked separately per victim. */
    static boolean inCollapse(KindType kind, List<Segment> segments, Vec3 center, Vec3 forward, Vec3 right, Vec3 pos) {
        if (kind == KindType.BASTION) {
            Vec3 rel = pos.subtract(center);
            double depth = rel.dot(forward);
            if (depth >= -2.5 && depth <= BASTION_BLAST_DEPTH && Math.abs(rel.dot(right)) <= BASTION_BLAST_WIDTH * 0.5)
                return true;
        }
        for (Segment seg : segments) {
            if (seg.overlapsSphere(pos, SHATTER_RADIUS)) return true;
        }
        return false;
    }

    public static List<Barrier> activeBarriers(ServerPlayer owner) {
        if (owner == null) return List.of();
        List<Barrier> list = BARRIERS.get(owner.getUUID());
        if (list == null || list.isEmpty()) return List.of();
        long now = DuelClock.now(owner);
        List<Barrier> out = new ArrayList<>();
        for (Barrier b : list) {
            if (b.level == owner.level() && now < b.expiresAt) out.add(b);
        }
        return List.copyOf(out);
    }

    public static int activeCount(ServerPlayer owner) {
        if (owner == null) return 0;
        List<Barrier> list = BARRIERS.get(owner.getUUID());
        if (list == null) return 0;
        long now = DuelClock.now(owner);
        int count = 0;
        for (Barrier b : list) {
            if (b.level == owner.level() && now < b.expiresAt) count++;
        }
        return count;
    }

    public static boolean hasWall(ServerPlayer owner) {
        return hasKind(owner, KindType.WALL);
    }

    public static boolean hasBastion(ServerPlayer owner) {
        return hasKind(owner, KindType.BASTION);
    }

    private static boolean hasKind(ServerPlayer owner, KindType kind) {
        if (owner == null) return false;
        List<Barrier> list = BARRIERS.get(owner.getUUID());
        if (list == null) return false;
        long now = DuelClock.now(owner);
        for (Barrier b : list) {
            if (b.kind == kind && b.level == owner.level() && now < b.expiresAt) return true;
        }
        return false;
    }

    public static void tick(ServerPlayer owner) {
        if (owner == null) return;
        if (!FrostShatter.isHanze(owner) || !AbilityRuntime.valid(owner)) {
            clear(owner);
            return;
        }
        List<Barrier> list = BARRIERS.get(owner.getUUID());
        if (list == null || list.isEmpty()) {
            PlayerData data = PlayerDataProvider.get(owner);
            if (data.getDirectBuff(BUFF_WALL) > 0 || data.getDirectBuff(BUFF_BASTION) > 0) {
                syncBarrierBuffs(owner, null, DuelClock.now(owner), true);
            }
            return;
        }

        ServerLevel level = owner.level();
        long now = DuelClock.now(owner);
        boolean removed = pruneExpired(owner, list, level, now);
        syncBarrierBuffs(owner, list, now, removed);

        if (list.isEmpty()) {
            BARRIERS.remove(owner.getUUID());
            return;
        }

        boolean refreshVfx = now % 2 == 0;
        for (Barrier b : list) {
            if (refreshVfx) showBarrierVfx(barrierCast(owner, b.kind), b, now);
            pushEnemiesOut(owner, b, list, true);
        }
    }

    private static Cast barrierCast(ServerPlayer owner, KindType kind) {
        var refSkill = FirstGroupSkills.node("hanze", kind == KindType.BASTION ? 7 : 3);
        return refSkill == null ? null : AbilityRuntime.context(owner, refSkill);
    }

    private static boolean pruneExpired(ServerPlayer owner, List<Barrier> list, ServerLevel level, long now) {
        boolean removed = false;
        Iterator<Barrier> it = list.iterator();
        while (it.hasNext()) {
            Barrier b = it.next();
            if (b.level != level || now >= b.expiresAt) {
                it.remove();
                removed = true;
                if (b.level == level) emitDissipate(owner, b);
            }
        }
        return removed;
    }

    private static void pushEnemiesOut(ServerPlayer owner, Barrier b, List<Barrier> allBarriers, boolean trackSafe) {
        List<LivingEntity> nearby = b.level.getEntitiesOfClass(LivingEntity.class,
                b.broadBox.inflate(2.5, 0.5, 2.5),
                e -> SkillTargets.enemy(owner, e));
        for (LivingEntity e : nearby) {
            if (e.getY() >= b.baseY + b.height - 0.1 || e.getY() + e.getBbHeight() <= b.baseY) {
                if (trackSafe) b.lastSafePos.put(e.getUUID(), e.position());
                continue;
            }
            double pad = e.getBbWidth() * 0.5 + 0.05;
            Vec3 cur = e.position();
            Vec3 prev = b.lastSafePos.get(e.getUUID());

            Segment hitSeg = null;
            for (Segment seg : b.segments) {
                if (seg.contains(cur, pad) || (prev != null && seg.segmentHit(prev, cur, pad) != null)) {
                    hitSeg = seg;
                    break;
                }
            }
            if (hitSeg == null) {
                if (trackSafe) b.lastSafePos.put(e.getUUID(), cur);
                continue;
            }

            Vec3 ref = prev != null ? prev : owner.position();
            double refDepth = ref.subtract(hitSeg.center).dot(hitSeg.normal);
            // Push onto entry side; if newly spawned directly overlapping entity, push away from Hanze (or nearest face).
            double sign;
            if (prev != null && Math.abs(refDepth) > 1e-4) {
                sign = refDepth >= 0 ? 1.0 : -1.0;
            } else {
                double casterSide = owner.position().subtract(hitSeg.center).dot(hitSeg.normal);
                double entitySide = cur.subtract(hitSeg.center).dot(hitSeg.normal);
                if (Math.abs(casterSide) > 0.2) {
                    sign = casterSide >= 0 ? -1.0 : 1.0;
                } else {
                    sign = entitySide >= 0 ? 1.0 : -1.0;
                }
            }

            Vec3 pushed = selectSafePushout(e, cur, prev, b, allBarriers, hitSeg, sign, pad);
            if (pushed.distanceToSqr(cur) > 1e-8) {
                e.teleportTo(pushed.x, pushed.y, pushed.z);
                if (e instanceof ServerPlayer sp && sp.connection != null) {
                    sp.connection.resetPosition();
                }
            }
            Vec3 vel = e.getDeltaMovement();
            double intoWall = vel.dot(hitSeg.normal) * (-sign);
            if (intoWall > 0) {
                e.setDeltaMovement(vel.add(hitSeg.normal.scale(intoWall * sign)));
            }
            if (canOccupy(e, pushed) && !overlapsBarrier(b, pushed, pad)) {
                b.lastSafePos.put(e.getUUID(), pushed);
            }
        }
    }

    private static Vec3 selectSafePushout(LivingEntity e, Vec3 cur, Vec3 prev, Barrier b,
            List<Barrier> allBarriers, Segment primary, double sign, double pad) {
        List<Vec3> candidates = new ArrayList<>();
        addSegmentFaceCandidates(candidates, cur, primary, sign, pad);
        if (prev != null) candidates.add(prev);
        for (Segment seg : b.segments) {
            if (seg != primary) addSegmentFaceCandidates(candidates, cur, seg, sign, pad);
        }
        // Try endcap slide-outs beyond the panel tips (helps narrow doorways and concave Bastion wing seams).
        for (Segment seg : b.segments) {
            double lat = seg.halfWidth + pad + 0.08;
            candidates.add(new Vec3(seg.center.x + seg.right.x * lat, cur.y, seg.center.z + seg.right.z * lat));
            candidates.add(new Vec3(seg.center.x - seg.right.x * lat, cur.y, seg.center.z - seg.right.z * lat));
        }
        // Allow small step-up onto adjacent slabs/stairs when horizontal eject hits a curb.
        int baseCount = candidates.size();
        for (double dy : new double[]{0.5, 1.0}) {
            if (cur.y + dy >= b.baseY + b.height - 0.05) continue;
            for (int i = 0; i < Math.min(4, baseCount); i++) {
                candidates.add(candidates.get(i).add(0, dy, 0));
            }
        }

        // Once an entry side is known, never eject through the panel, even via a wing or step.
        if (prev != null) {
            candidates.removeIf(p -> p.subtract(primary.center).dot(primary.normal) * sign < 0);
        }

        // Tier 1: passable block space AND outside all active barriers of this owner.
        for (Vec3 cand : candidates) {
            if (canOccupy(e, cand) && !overlapsAnyBarrier(allBarriers, cand, pad)) return cand;
        }
        // Tier 2: passable block space AND outside this barrier.
        for (Vec3 cand : candidates) {
            if (canOccupy(e, cand) && !overlapsBarrier(b, cand, pad)) return cand;
        }
        // Tier 3: never teleport into a solid block wall; stay at last valid spot if any.
        return prev != null && canOccupy(e, prev) ? prev : cur;
    }

    private static void addSegmentFaceCandidates(List<Vec3> out, Vec3 cur, Segment seg, double sign, double pad) {
        double lateral = Math.clamp(cur.subtract(seg.center).dot(seg.right),
                -seg.halfWidth - pad, seg.halfWidth + pad);
        double exitDepth = seg.halfDepth + pad + 0.08;
        out.add(new Vec3(
                seg.center.x + seg.normal.x * (sign * exitDepth) + seg.right.x * lateral,
                cur.y,
                seg.center.z + seg.normal.z * (sign * exitDepth) + seg.right.z * lateral));
        out.add(new Vec3(
                seg.center.x + seg.normal.x * (-sign * exitDepth) + seg.right.x * lateral,
                cur.y,
                seg.center.z + seg.normal.z * (-sign * exitDepth) + seg.right.z * lateral));
    }

    private static boolean overlapsAnyBarrier(List<Barrier> barriers, Vec3 pos, double pad) {
        for (Barrier b : barriers) {
            if (overlapsBarrier(b, pos, pad)) return true;
        }
        return false;
    }

    private static boolean overlapsBarrier(Barrier b, Vec3 pos, double pad) {
        for (Segment seg : b.segments) {
            if (seg.contains(pos, pad)) return true;
        }
        return false;
    }

    private static boolean canOccupy(LivingEntity entity, Vec3 pos) {
        if (!entity.level().hasChunkAt(BlockPos.containing(pos))) return false;
        return entity.level().noCollision(entity, entity.getBoundingBox().move(pos.subtract(entity.position())));
    }

    private static void showBarrierVfx(Cast c, Barrier b, long now) {
        if (c == null) return;
        int life = Math.min(5, Math.max(1, b.remainingTicks(now)));
        if (b.kind == KindType.BASTION) {
            AbilityVisuals.fieldLayer(c, AbilityVfxGeometry.WALL, b.center, b.center.add(b.forward),
                    4.5, IceBarrierVfxGeometry.ANGLE_BASTION, life, b.id);
        } else {
            AbilityVisuals.fieldLayer(c, AbilityVfxGeometry.WALL, b.center, b.center.add(b.forward),
                    WALL_WIDTH * 0.5, IceBarrierVfxGeometry.ANGLE_WALL, life, b.id);
        }
        for (Segment seg : b.segments) {
            Vec3 a = seg.center().add(seg.right.scale(-seg.halfWidth * 0.85)).add(0, 1.2, 0);
            Vec3 d = seg.center().add(seg.right.scale(seg.halfWidth * 0.85)).add(0, 1.2, 0);
            c.player.level().sendParticles(ICE_CRYSTAL,
                    (a.x + d.x) * 0.5, b.baseY + 1.2, (a.z + d.z) * 0.5,
                    4, seg.halfWidth * 0.4, 0.7, seg.halfWidth * 0.4, 0.01);
        }
    }

    /** Ground-hugging snow melt on natural expiry or FIFO replacement: no core burst, pillar, sound or damage. */
    private static void emitDissipate(ServerPlayer owner, Barrier b) {
        Cast bCast = barrierCast(owner, b.kind);
        double halfSpan = b.kind == KindType.BASTION ? BASTION_BLAST_WIDTH * 0.5 : WALL_WIDTH * 0.5;
        if (bCast != null) {
            Vec3 base = b.center.add(0, 0.08, 0);
            AbilityVisuals.emit(bCast, AbilityVfxGeometry.BURST, base, base.add(b.forward),
                    halfSpan, IceBarrierVfxGeometry.ANGLE_DISSIPATE, 14, false);
        }
        for (Segment seg : b.segments) {
            b.level.sendParticles(ParticleTypes.SNOWFLAKE,
                    seg.center().x, b.baseY + 0.14, seg.center().z,
                    12, seg.halfWidth * 0.75, 0.06, seg.halfWidth * 0.35, 0.025);
        }
    }

    public static void clear(ServerPlayer owner) {
        if (owner == null) return;
        BARRIERS.remove(owner.getUUID());
        PlayerData data = PlayerDataProvider.get(owner);
        if (data.getDirectBuff(BUFF_WALL) > 0 || data.getDirectBuff(BUFF_BASTION) > 0) {
            data.setBuff(BUFF_WALL, 0);
            data.setBuff(BUFF_BASTION, 0);
            if (owner.connection != null) PlayerDataProvider.syncToClient(owner);
        }
    }

    public static void clearAll() {
        BARRIERS.clear();
    }
}
