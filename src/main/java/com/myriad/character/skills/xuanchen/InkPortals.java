package com.myriad.character.skills.xuanchen;

import com.myriad.game.duel.DuelClock;
import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityTargeting;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.FirstGroupSkills;
import com.myriad.character.skills.yike.RefractionPrisms;
import com.myriad.combat.HeroProjectileTuning;
import com.myriad.combat.ProjectileBasicAttack;
import com.myriad.combat.SkillTargets;
import com.myriad.game.lane.VisionSystem;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModSounds;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/**
 * 玄阵·墨尘核心墨门引擎：管理 W 双端墨门生命周期、友军下蹲穿行获盾加速、
 * 4 秒单人复用间隔，以及后续穿门折射与镜像子阵查询。
 */
public final class InkPortals {
    public static final int PORTAL_DURATION_TICKS = 160;
    public static final int PORTAL_REUSE_TICKS = 80;
    public static final double PORTAL_TRAVEL_RADIUS = 1.5;
    public static final double REFRACT_ENTRY_RADIUS = 1.4;
    public static final double REFRACT_SNAP_RANGE = 12.0;
    public static final double REFRACT_SNAP_HALF_ANGLE_DEG = 30.0;
    public static final double REFRACT_SPEED_MULTIPLIER = 1.25;
    public static final float REFRACT_DAMAGE_MULTIPLIER = 1.25f;

    public static final String BUFF_PORTAL = "g1_xuanchen_portal";
    public static final String BUFF_REFRACT_READY = "g1_xuanchen_refract_ready";
    public static final String BUFF_PA_CD = "g1_xuanchen_pa_cd";
    public static final String BUFF_PB_CD = "g1_xuanchen_pb_cd";

    private static final class PortalPair {
        ServerPlayer owner;
        final ServerLevel level;
        final Vec3 entry;
        final Vec3 exit;
        final int rank;
        final long startedAt;
        long expiresAt;
        final int visualEntry;
        final int visualExit;
        final Map<UUID, Long> reuseUntil = new HashMap<>();

        PortalPair(ServerPlayer owner, ServerLevel level, Vec3 entry, Vec3 exit, int rank,
                   long startedAt, long expiresAt, int visualEntry, int visualExit) {
            this.owner = owner;
            this.level = level;
            this.entry = entry;
            this.exit = exit;
            this.rank = rank;
            this.startedAt = startedAt;
            this.expiresAt = expiresAt;
            this.visualEntry = visualEntry;
            this.visualExit = visualExit;
        }
    }

    private static final Map<UUID, PortalPair> PORTALS = new HashMap<>();
    private static final ThreadLocal<Boolean> PORTALED_HIT = ThreadLocal.withInitial(() -> false);

    @FunctionalInterface
    public interface ProjectileImpact {
        boolean onEnemyHit(LivingEntity target, Vec3 contact, boolean portaled);
    }

    @FunctionalInterface
    public interface ProjectileWallHit {
        void onWallHit(Vec3 impactPos, Vec3 travelDir, boolean portaled);
    }

    private record RefractResult(Vec3 entryPoint, Vec3 entryPortal, Vec3 exitPortal, Vec3 incomingDir, Vec3 outboundDir) {
        Vec3 exitCenter() { return exitPortal.add(0, 1, 0); }
    }

    private InkPortals() {}

    public static boolean isCurrentHitPortaled() {
        return Boolean.TRUE.equals(PORTALED_HIT.get());
    }

    public static boolean withPortaledHit(boolean portaled, BooleanSupplier action) {
        Boolean previous = PORTALED_HIT.get();
        PORTALED_HIT.set(portaled);
        try {
            return action.getAsBoolean();
        } finally {
            PORTALED_HIT.set(previous);
        }
    }

    public static void deploy(Cast c, Vec3 entry, Vec3 exit, int durationTicks) {
        PortalPair old = PORTALS.remove(c.player.getUUID());
        if (old != null) {
            AbilityVisuals.finishInstance(c.player, c.skill, old.visualEntry);
            AbilityVisuals.finishInstance(c.player, c.skill, old.visualExit);
        }
        long now = c.now();
        int vEntry = c.newVisualInstance();
        int vExit = c.newVisualInstance();
        PortalPair pair = new PortalPair(c.player, c.player.level(), entry, exit, c.rank, now, now + durationTicks, vEntry, vExit);
        PORTALS.put(c.player.getUUID(), pair);
        InkVisuals.portalAnchor(c, entry, exit, 6, vEntry);
        InkVisuals.portalAnchor(c, exit, entry, 6, vExit);
        InkVisuals.portalTether(c, entry, exit, 6);
        InkVisuals.soundAt(c, entry.add(0, 0.5, 0), ModSounds.foley("wood"), 0.55f, 1.25f);
        InkVisuals.soundAt(c, exit.add(0, 0.5, 0), SoundEvents.ENDERMAN_TELEPORT, 0.45f, 1.35f);
        c.data.setBuff(BUFF_PORTAL, durationTicks);
        c.data.setBuff(BUFF_REFRACT_READY, 1);
        PlayerDataProvider.syncToClient(c.player);
    }

    public static void reconnect(ServerPlayer previous, ServerPlayer player) {
        var pair = PORTALS.get(player.getUUID());
        if (pair != null && pair.owner == previous) pair.owner = player;
    }

    public static void tick(ServerPlayer owner) {
        if (owner == null) return;
        PlayerData data = PlayerDataProvider.get(owner);
        if (!"xuanchen".equals(data.getCharacterId())) {
            clear(owner);
            return;
        }
        PortalPair pair = PORTALS.get(owner.getUUID());
        long now = DuelClock.now(owner);
        if (pair != null && (pair.owner != owner || pair.level != owner.level() || now >= pair.expiresAt)) {
            PORTALS.remove(owner.getUUID());
            var wNode = FirstGroupSkills.node("xuanchen", 3);
            if (wNode != null) {
                AbilityVisuals.finishInstance(owner, wNode, pair.visualEntry);
                AbilityVisuals.finishInstance(owner, wNode, pair.visualExit);
            }
            pair = null;
        }
        if (pair != null) {
            long age = now - pair.startedAt;
            var wNode = FirstGroupSkills.node("xuanchen", 3);
            if (wNode != null) {
                Cast wCast = AbilityRuntime.context(owner, wNode);
                if (age > 0 && age % 6 == 0 && now < pair.expiresAt) {
                    int life = (int) Math.min(6, pair.expiresAt - now);
                    InkVisuals.portalAnchor(wCast, pair.entry, pair.exit, life, pair.visualEntry);
                    InkVisuals.portalAnchor(wCast, pair.exit, pair.entry, life, pair.visualExit);
                    InkVisuals.portalTether(wCast, pair.entry, pair.exit, life);
                }
                tickAllies(pair, wCast, now);
            }
        }
        syncHud(owner, data, pair, now);
    }

    private static void tickAllies(PortalPair pair, Cast wCast, long now) {
        ServerPlayer owner = pair.owner;
        ServerLevel level = pair.level;
        double radiusSqr = PORTAL_TRAVEL_RADIUS * PORTAL_TRAVEL_RADIUS;
        for (ServerPlayer ally : List.copyOf(level.players())) {
            if (!ally.isAlive() || ally.isSpectator() || !SkillTargets.ally(owner, ally)) continue;
            if (!ally.isShiftKeyDown() || ally.isInvisibleTo(owner)) continue;
            PlayerData allyData = PlayerDataProvider.get(ally);
            if (allyData.getBuff("g1_root") > 0 || allyData.getBuff("g1_stun") > 0) continue;
            if (pair.reuseUntil.getOrDefault(ally.getUUID(), 0L) > now) continue;

            Vec3 from = null;
            Vec3 to = null;
            if (ally.position().distanceToSqr(pair.entry) <= radiusSqr
                    && clearSight(level, pair.entry.add(0, 1.0, 0), ally.getEyePosition())
                    && AbilityTargeting.canStand(ally, pair.exit)) {
                from = pair.entry;
                to = pair.exit;
            } else if (ally.position().distanceToSqr(pair.exit) <= radiusSqr
                    && clearSight(level, pair.exit.add(0, 1.0, 0), ally.getEyePosition())
                    && AbilityTargeting.canStand(ally, pair.entry)) {
                from = pair.exit;
                to = pair.entry;
            }
            if (from == null) continue;

            ally.teleportTo(to.x, to.y, to.z);
            pair.reuseUntil.put(ally.getUUID(), now + PORTAL_REUSE_TICKS);
            wCast.shield(ally, PairedPortalSkill.shieldAmount(wCast), PairedPortalSkill.SHIELD_TICKS,
                    () -> InkVisuals.deliver(wCast, ally, 0.55));
            wCast.slow(ally, -PairedPortalSkill.HASTE, PairedPortalSkill.HASTE_TICKS);
            ArrayGuardianSkill.onPortalTravel(owner, to);
            InkVisuals.portalTravel(wCast, from, to);
            level.playSound(null, from.x, from.y + 0.8, from.z,
                    SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.55f, 1.25f);
            level.playSound(null, to.x, to.y + 0.8, to.z,
                    SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.55f, 1.35f);
        }
    }

    private static void syncHud(ServerPlayer owner, PlayerData data, PortalPair pair, long now) {
        int remaining = pair == null ? 0 : (int) Math.max(0, pair.expiresAt - now);
        int refract = remaining > 0 ? 1 : 0;
        boolean changed = false;
        if (remaining == 0 && data.getBuff(BUFF_PORTAL) != 0) {
            data.setBuff(BUFF_PORTAL, 0);
            changed = true;
        } else if (remaining > 0 && Math.abs(data.getBuff(BUFF_PORTAL) - remaining) > 1) {
            data.setBuff(BUFF_PORTAL, remaining);
            changed = true;
        }
        if (data.getBuff(BUFF_REFRACT_READY) != refract) {
            data.setBuff(BUFF_REFRACT_READY, refract);
            changed = true;
        }
        if (changed) {
            PlayerDataProvider.syncToClient(owner);
        }
    }

    private static RefractResult tryRefract(Cast c, Vec3 from, Vec3 to, Vec3 incomingDir, boolean alreadyPortaled) {
        if (alreadyPortaled || !hasActivePortal(c.player)) return null;
        PortalPair pair = PORTALS.get(c.player.getUUID());
        double tEntry = segmentPortalEntryT(from, to, pair.entry);
        if (tEntry <= 1.0 && !clearSight(c.player.level(), from.lerp(to, tEntry), pair.entry.add(0, 1.0, 0))) {
            tEntry = Double.POSITIVE_INFINITY;
        }
        double tExit = segmentPortalEntryT(from, to, pair.exit);
        if (tExit <= 1.0 && !clearSight(c.player.level(), from.lerp(to, tExit), pair.exit.add(0, 1.0, 0))) {
            tExit = Double.POSITIVE_INFINITY;
        }
        Vec3 inPortal;
        Vec3 outPortal;
        double bestT;
        if (tEntry <= tExit && tEntry <= 1.0) {
            bestT = tEntry;
            inPortal = pair.entry;
            outPortal = pair.exit;
        } else if (tExit <= 1.0) {
            bestT = tExit;
            inPortal = pair.exit;
            outPortal = pair.entry;
        } else {
            return null;
        }
        Vec3 entryPoint = from.lerp(to, bestT);
        Vec3 exitCenter = outPortal.add(0, 1.0, 0);
        Vec3 inDir = incomingDir.lengthSqr() < 1E-8 ? c.forward(1) : incomingDir.normalize();
        Vec3 look = c.player.getLookAngle();
        Vec3 coneAxis = look.lengthSqr() > 1E-8 ? look.normalize() : inDir;
        Vec3 outboundDir = snapOutboundDirection(c, exitCenter, coneAxis, inDir);
        return new RefractResult(entryPoint, inPortal, outPortal, inDir, outboundDir);
    }

    private static void showRefraction(Cast c, RefractResult refract) {
        Vec3 inPortal = refract.entryPortal();
        Vec3 outPortal = refract.exitPortal();
        InkVisuals.portalRefract(c, inPortal, outPortal, refract.incomingDir(), refract.outboundDir());
        // Distinct low entry resonance at inPortal, crisp outward whoosh at outPortal.
        InkVisuals.soundAt(c, inPortal.add(0, 0.8, 0), SoundEvents.AMETHYST_BLOCK_RESONATE, 0.60f, 0.56f);
        InkVisuals.soundAt(c, outPortal.add(0, 0.8, 0), SoundEvents.TRIDENT_THROW, 0.68f, 1.45f);
    }

    private static Vec3 snapOutboundDirection(Cast c, Vec3 exitCenter, Vec3 coneAxis, Vec3 fallbackDir) {
        ServerLevel level = c.player.level();
        double cosLimit = Math.cos(Math.toRadians(REFRACT_SNAP_HALF_ANGLE_DEG));
        double rangeSqr = REFRACT_SNAP_RANGE * REFRACT_SNAP_RANGE;
        LivingEntity best = null;
        double bestDistSqr = Double.POSITIVE_INFINITY;
        for (LivingEntity target : level.getEntitiesOfClass(LivingEntity.class,
                new AABB(exitCenter, exitCenter).inflate(REFRACT_SNAP_RANGE),
                t -> SkillTargets.enemy(c.player, t) && c.hero(t)
                        && (VisionSystem.tactical(c.player) ? VisionSystem.canLock(c.player, t)
                            : VisionSystem.canSee(c.player, t) && !t.isInvisibleTo(c.player)))) {
            Vec3 center = target.getBoundingBox().getCenter();
            Vec3 delta = center.subtract(exitCenter);
            double distSqr = delta.lengthSqr();
            if (distSqr < 1E-6 || distSqr > rangeSqr) continue;
            Vec3 dir = delta.normalize();
            if (dir.dot(coneAxis) < cosLimit) continue;
            if (!clearSight(level, exitCenter, center)) continue;
            if (distSqr < bestDistSqr) {
                bestDistSqr = distSqr;
                best = target;
            }
        }
        if (best != null) {
            return best.getBoundingBox().getCenter().subtract(exitCenter).normalize();
        }
        return fallbackDir;
    }

    private static double segmentPortalEntryT(Vec3 from, Vec3 to, Vec3 portalFeet) {
        Vec3 delta = to.subtract(from);
        double fx = from.x - portalFeet.x;
        double fz = from.z - portalFeet.z;
        double r = REFRACT_ENTRY_RADIUS;
        double a = delta.x * delta.x + delta.z * delta.z;
        double tMin;
        double tMax;
        if (a < 1E-10) {
            if (fx * fx + fz * fz > r * r) return Double.POSITIVE_INFINITY;
            tMin = 0.0;
            tMax = 1.0;
        } else {
            double b = 2.0 * (fx * delta.x + fz * delta.z);
            double c0 = fx * fx + fz * fz - r * r;
            double disc = b * b - 4.0 * a * c0;
            if (disc < 0.0) return Double.POSITIVE_INFINITY;
            double sqrt = Math.sqrt(disc);
            tMin = (-b - sqrt) / (2.0 * a);
            tMax = (-b + sqrt) / (2.0 * a);
            if (tMax < 0.0 || tMin > 1.0) return Double.POSITIVE_INFINITY;
            tMin = Math.max(0.0, tMin);
            tMax = Math.min(1.0, tMax);
        }
        double minY = portalFeet.y - 0.4;
        double maxY = portalFeet.y + 2.4;
        if (Math.abs(delta.y) < 1E-10) {
            if (from.y < minY || from.y > maxY) return Double.POSITIVE_INFINITY;
        } else {
            double ty0 = (minY - from.y) / delta.y;
            double ty1 = (maxY - from.y) / delta.y;
            if (ty0 > ty1) {
                double swap = ty0;
                ty0 = ty1;
                ty1 = swap;
            }
            tMin = Math.max(tMin, ty0);
            tMax = Math.min(tMax, ty1);
            if (tMin > tMax) return Double.POSITIVE_INFINITY;
        }
        return tMin;
    }

    public static UUID launchRefractable(Cast c, Vec3 aim, double range, double speed, double radius,
                                         ProjectileImpact onEnemyHit, ProjectileWallHit onWallHit) {
        Vec3 initial = aim.lengthSqr() < 1E-8 ? c.forward(1) : aim.normalize();
        double baseVelocity = speed * HeroProjectileTuning.SPEED;
        double padding = radius * HeroProjectileTuning.ENTITY_PADDING;
        UUID flightId = UUID.randomUUID();
        int safetyTicks = Math.max(40, 8 * Math.max(1, (int) Math.ceil(range / baseVelocity)));

        final Vec3 launchEye = c.player.getEyePosition();
        final Vec3[] pos = {launchEye.add(initial.scale(0.4))};
        final Vec3[] dir = {initial};
        final double[] traveled = {0.0};
        final boolean[] portaled = {false};
        final int[] visual = {c.newVisualInstance()};
        final Set<UUID> hit = new HashSet<>();
        final long[] lastTick = {c.now()};
        final double[] flightAge = {0.0};
        final boolean[] ended = {false};

        Runnable finish = () -> {
            if (!ended[0]) {
                ended[0] = true;
                com.myriad.character.ability.ActionTime.clearTarget(flightId);
                AbilityVisuals.finishFlight(c, visual[0]);
            }
        };

        c.whileActive(safetyTicks, age -> {
            long now = c.now();
            if (now <= lastTick[0]) return true;
            lastTick[0] = now;
            double rate = AbilityRuntime.projectileRate(c.player, flightId, pos[0], now);
            flightAge[0] += rate;
            if (age > safetyTicks || flightAge[0] > 240.0) {
                finish.run();
                AbilityVisuals.dissipate(c, pos[0]);
                return false;
            }
            if (age == 1) {
                var muzzle = ProjectileBasicAttack.clip(c.player, launchEye, pos[0]);
                RefractResult muzzleRefract = tryRefract(c, launchEye, muzzle.end(), dir[0], false);
                Vec3 muzzleEnd = muzzleRefract != null ? muzzleRefract.entryPoint() : muzzle.end();
                Vec3 prismContact = RefractionPrisms.onSkillSegment(c, launchEye, muzzleEnd, padding);
                if (prismContact != null) {
                    AbilityVisuals.flight(c, launchEye, prismContact, age, false, visual[0]);
                    burstAtPrism(onWallHit, prismContact, dir[0], false);
                    finish.run();
                    return false;
                }
                Vec3 barricadeContact = com.myriad.character.skills.rivet.RivetBarricades.onSkillSegment(
                        c, launchEye, muzzleEnd, padding);
                if (barricadeContact != null) {
                    AbilityVisuals.flight(c, launchEye, barricadeContact, age, false, visual[0]);
                    burstAtPrism(onWallHit, barricadeContact, dir[0], false);
                    finish.run();
                    return false;
                }
                if (muzzle.blocked()) {
                    if (muzzle.windBlocked()) {
                        muzzle.showWindIntercept();
                        c.skill.projectileBlockedByWind(c, muzzle.end());
                    } else if (onWallHit != null) {
                        withPortaledHit(false, () -> {
                            onWallHit.onWallHit(muzzle.end(), dir[0], false);
                            return true;
                        });
                    }
                    AbilityVisuals.flight(c, launchEye, muzzle.end(), age, false, visual[0]);
                    pos[0] = muzzle.end();
                    finish.run();
                    AbilityVisuals.dissipate(c, pos[0]);
                    return false;
                }
                if (muzzleRefract != null) {
                    showRefraction(c, muzzleRefract);
                    AbilityVisuals.flight(c, launchEye, muzzleRefract.entryPoint(), age, false, visual[0]);
                    AbilityVisuals.finishFlight(c, visual[0]);
                    visual[0] = c.newVisualInstance();
                    pos[0] = muzzleRefract.exitCenter();
                    dir[0] = muzzleRefract.outboundDir();
                    traveled[0] = 0.0;
                    portaled[0] = true;
                    hit.clear();
                    return true;
                }
            }
            double velocity = baseVelocity * (portaled[0] ? REFRACT_SPEED_MULTIPLIER : 1.0);
            double step = Math.min(velocity * rate, Math.max(0.0, range - traveled[0]));
            Vec3 desired = pos[0].add(dir[0].scale(step));
            var segment = ProjectileBasicAttack.clip(c.player, pos[0], desired);
            Vec3 end = segment.end();

            RefractResult refract = tryRefract(c, pos[0], end, dir[0], portaled[0]);
            double portalDistSqr = refract == null ? Double.POSITIVE_INFINITY : pos[0].distanceToSqr(refract.entryPoint());

            record Contact(LivingEntity target, Vec3 point) {}
            var targets = new ArrayList<Contact>();
            for (var target : c.player.level().getEntitiesOfClass(LivingEntity.class,
                    new AABB(pos[0], end).inflate(padding),
                    t -> SkillTargets.enemy(c.player, t) && !hit.contains(t.getUUID()))) {
                segment.contact(target.getBoundingBox(), padding, range - traveled[0])
                        .ifPresent(at -> targets.add(new Contact(target, at)));
            }
            targets.sort(Comparator.comparingDouble(t -> t.point().distanceToSqr(pos[0])));
            Vec3 segmentStart = pos[0];
            for (var collision : targets) {
                if (pos[0].distanceToSqr(collision.point()) > portalDistSqr) break;
                LivingEntity target = collision.target();
                Vec3 contact = collision.point();
                Vec3 prismContact = RefractionPrisms.onSkillSegment(c, segmentStart, contact, padding);
                if (prismContact != null) {
                    InkVisuals.flight(c, pos[0], prismContact, visual[0], portaled[0]);
                    burstAtPrism(onWallHit, prismContact, dir[0], portaled[0]);
                    finish.run();
                    return false;
                }
                Vec3 barricadeContact = com.myriad.character.skills.rivet.RivetBarricades.onSkillSegment(
                        c, segmentStart, contact, padding);
                if (barricadeContact != null) {
                    InkVisuals.flight(c, pos[0], barricadeContact, visual[0], portaled[0]);
                    burstAtPrism(onWallHit, barricadeContact, dir[0], portaled[0]);
                    finish.run();
                    return false;
                }
                segmentStart = contact;
                hit.add(target.getUUID());
                boolean stop = withPortaledHit(portaled[0], () -> onEnemyHit.onEnemyHit(target, contact, portaled[0]));
                if (stop) {
                    InkVisuals.flight(c, pos[0], contact, visual[0], portaled[0]);
                    AbilityVisuals.burst(c, target.position().add(0, 0.5, 0), 0.55);
                    finish.run();
                    return false;
                }
            }
            Vec3 prismContact = RefractionPrisms.onSkillSegment(c, segmentStart,
                    refract != null ? refract.entryPoint() : end, padding);
            if (prismContact != null) {
                InkVisuals.flight(c, pos[0], prismContact, visual[0], portaled[0]);
                burstAtPrism(onWallHit, prismContact, dir[0], portaled[0]);
                finish.run();
                return false;
            }
            Vec3 barricadeContact = com.myriad.character.skills.rivet.RivetBarricades.onSkillSegment(
                    c, segmentStart, refract != null ? refract.entryPoint() : end, padding);
            if (barricadeContact != null) {
                InkVisuals.flight(c, pos[0], barricadeContact, visual[0], portaled[0]);
                burstAtPrism(onWallHit, barricadeContact, dir[0], portaled[0]);
                finish.run();
                return false;
            }
            if (refract != null) {
                showRefraction(c, refract);
                InkVisuals.flight(c, pos[0], refract.entryPoint(), visual[0], portaled[0]);
                AbilityVisuals.finishFlight(c, visual[0]);
                visual[0] = c.newVisualInstance();
                pos[0] = refract.exitCenter();
                dir[0] = refract.outboundDir();
                traveled[0] = 0.0;
                portaled[0] = true;
                hit.clear();
                return true;
            }
            InkVisuals.flight(c, pos[0], end, visual[0], portaled[0]);
            traveled[0] += pos[0].distanceTo(end);
            pos[0] = end;
            if (segment.windBlocked()) {
                segment.showWindIntercept();
                c.skill.projectileBlockedByWind(c, end);
                finish.run();
                AbilityVisuals.dissipate(c, end);
                return false;
            }
            if (segment.blocked()) {
                if (onWallHit != null) {
                    withPortaledHit(portaled[0], () -> {
                        onWallHit.onWallHit(end, dir[0], portaled[0]);
                        return true;
                    });
                }
                finish.run();
                AbilityVisuals.dissipate(c, end);
                return false;
            }
            if (traveled[0] + 1E-7 >= range) {
                finish.run();
                AbilityVisuals.dissipate(c, end);
                return false;
            }
            return true;
        }, finish);
        return flightId;
    }

    private static void burstAtPrism(ProjectileWallHit impact, Vec3 contact, Vec3 direction, boolean portaled) {
        if (impact == null) return;
        withPortaledHit(portaled, () -> {
            impact.onWallHit(contact, direction, portaled);
            return true;
        });
    }

    public static boolean clearSight(ServerLevel level, Vec3 from, Vec3 to) {
        return level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, CollisionContext.empty())).getType() == HitResult.Type.MISS;
    }

    public static boolean hasActivePortal(ServerPlayer owner) {
        if (owner == null) return false;
        PortalPair pair = PORTALS.get(owner.getUUID());
        return pair != null && pair.level == owner.level() && DuelClock.now(owner) < pair.expiresAt;
    }

    public static List<Vec3> activeEndpoints(ServerPlayer owner) {
        if (!hasActivePortal(owner)) return List.of();
        PortalPair pair = PORTALS.get(owner.getUUID());
        return List.of(pair.entry, pair.exit);
    }

    static Vec3 activeExit(ServerPlayer owner) {
        return hasActivePortal(owner) ? PORTALS.get(owner.getUUID()).exit : null;
    }

    public static Vec3 fartherPortal(ServerPlayer owner, Vec3 from) {
        if (!hasActivePortal(owner) || from == null) return null;
        PortalPair pair = PORTALS.get(owner.getUUID());
        return pair.entry.distanceToSqr(from) >= pair.exit.distanceToSqr(from) ? pair.entry : pair.exit;
    }

    public static void extendTo(ServerPlayer owner, long newExpiresAt) {
        if (!hasActivePortal(owner)) return;
        PortalPair pair = PORTALS.get(owner.getUUID());
        if (newExpiresAt > pair.expiresAt) {
            pair.expiresAt = newExpiresAt;
            int remaining = (int) Math.max(0, newExpiresAt - DuelClock.now(owner));
            PlayerDataProvider.get(owner).setBuff(BUFF_PORTAL, remaining);
            PlayerDataProvider.syncToClient(owner);
        }
    }

    public static void clear(ServerPlayer player) {
        if (player == null) return;
        PortalPair old = PORTALS.remove(player.getUUID());
        if (old != null) {
            var wNode = FirstGroupSkills.node("xuanchen", 3);
            if (wNode != null) {
                AbilityVisuals.finishInstance(player, wNode, old.visualEntry);
                AbilityVisuals.finishInstance(player, wNode, old.visualExit);
            }
        }
        PlayerData data = PlayerDataProvider.get(player);
        data.setBuff(BUFF_PORTAL, 0);
        data.setBuff(BUFF_REFRACT_READY, 0);
        data.setBuff(BUFF_PA_CD, 0);
        data.setBuff(BUFF_PB_CD, 0);
    }

    public static void clearAll() {
        PORTALS.clear();
    }

    public static List<LivingEntity> enemiesVisibleFrom(Cast c, Vec3 center, double radius) {
        ServerLevel level = c.player.level();
        Vec3 sightOrigin = center.add(0, 1.0, 0);
        return level.getEntitiesOfClass(LivingEntity.class,
                new net.minecraft.world.phys.AABB(center, center).inflate(radius, 2.5, radius),
                t -> SkillTargets.enemy(c.player, t)
                        && t.position().distanceToSqr(center) <= radius * radius
                        && clearSight(level, sightOrigin, t.getBoundingBox().getCenter()));
    }

    public static List<ServerPlayer> alliesVisibleFrom(Cast c, Vec3 center, double radius) {
        ServerLevel level = c.player.level();
        Vec3 sightOrigin = center.add(0, 1.0, 0);
        return level.players().stream()
                .filter(t -> t.isAlive() && !t.isSpectator()
                        && SkillTargets.ally(c.player, t)
                        && t.position().distanceToSqr(center) <= radius * radius
                        && clearSight(level, sightOrigin, t.getEyePosition()))
                .toList();
    }
}
