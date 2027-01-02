package com.myriad.game.realm;

import com.myriad.Myriad;
import com.myriad.character.skills.qinuo.OrbitDevices;
import com.myriad.combat.DamageCalc;
import com.myriad.combat.NpcCombat;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.arena.CloudforgeEvents;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Strong Sky City (Awakening of the Gods · 诸神苏醒).
 * Coordinates journaled dynamic multi-island shifts, full player/summon/twin evacuation,
 * shuttle stop & cruise synchronization, route verification, and giant celestial statue mechanics
 * without ever duplicating the Warden or Celestial Core.
 */
public final class SkyAwakening {
    public static final int NOTICE = 160;
    public static final int EVACUATE_GRACE = 60;
    public static final int INTERVAL = 900;
    public static final int STATUE_INTERVAL = 440;
    public static final int STATUE_WARN = 60;
    public static final int STATUE_CALM_DURATION = 520;
    public static final double STATUE_STRIKE_RADIUS = 3.6;
    private static final double EVACUATE_HEADROOM = 2.2;
    private static final int ROUTE_VERIFY_RETRY_TICKS = 20;
    private static final int MAX_ROUTE_VERIFY_RETRIES = 5;

    public enum ShiftPhase { STABLE, WARNING, EVACUATING }
    public enum StatueState { AWAKENED, RESONANT, JUDGEMENT_WARN, JUDGEMENT_STRIKE }

    /** Public preview footprint of an awakening island/bridge cluster and shuttle stops, shared by 3D preview & minimap. */
    public record IslandSpec(Vec3 center, double halfX, double halfZ, boolean windPad) {}
    public record LinkSpec(Vec3 start, Vec3 end) {}
    public record FormationPreview(List<IslandSpec> islands, List<LinkSpec> links, List<Vec3> stops, Vec3 conduit) {}

    private final ServerLevel level;
    private final SkyAwakeningLayouts layout;
    private final RealmTerrain terrain;
    private final List<RealmTerrain.Cell> north, south;
    private final Set<BlockPos> northPos = new HashSet<>(), southPos = new HashSet<>();
    private final AABB northBounds, southBounds;
    private final TerrainPatch.Surface<BlockPos, BlockState> surface;
    private final Vec3 center;

    private long next, last = -1;
    private long evacuateUntil = Long.MIN_VALUE;
    private long routeRetryAt = Long.MIN_VALUE;
    private int routeVerifyRetries;
    private long nextStatueAt = Long.MIN_VALUE;
    private long statueImpactAt = Long.MIN_VALUE;
    private long calmUntil = Long.MIN_VALUE;
    private int statuePattern;
    private int shiftCount;
    private int statueStrikes;
    private boolean active, northOpen, shuttleHeld;
    private ShiftPhase shiftPhase = ShiftPhase.STABLE;
    private StatueState statueState = StatueState.AWAKENED;

    public SkyAwakening(ServerLevel level, Path root, UUID session, boolean cherry, boolean northFirst) {
        this.level = level;
        this.layout = SkyAwakeningLayouts.of(cherry);
        this.center = SkyEncounter.layout(cherry).center();
        this.northOpen = northFirst;
        this.north = layout.buildFormation(center, true);
        this.south = layout.buildFormation(center, false);
        var all = new LinkedHashMap<BlockPos, RealmTerrain.Cell>();
        for (var c : north) {
            northPos.add(c.pos());
            if (all.putIfAbsent(c.pos(), c) != null) throw new IllegalArgumentException("Overlap in north awakening " + c);
        }
        for (var c : south) {
            southPos.add(c.pos());
            if (all.putIfAbsent(c.pos(), c) != null) throw new IllegalArgumentException("Overlap in south awakening " + c);
        }
        this.northBounds = footprintBounds(north);
        this.southBounds = footprintBounds(south);
        var allowed = HashSet.<BlockPos>newHashSet(all.size());
        allowed.addAll(all.keySet());
        terrain = new RealmTerrain(root.resolve("sky-awakening.json"), level, session,
                layout.mapHash(), List.copyOf(all.values()), allowed::contains);
        surface = RealmTerrain.retractable(level, session);
    }

    private static AABB footprintBounds(List<RealmTerrain.Cell> cells) {
        var box = new AABB(cells.getFirst().pos());
        for (var c : cells) box = box.minmax(new AABB(c.pos()));
        return box.expandTowards(0, EVACUATE_HEADROOM, 0);
    }

    /** Ensure every chunk touched by either formation is loaded before install or crash recovery. */
    public void loadChunks() {
        for (var c : north) level.getChunkAt(c.pos());
        for (var c : south) level.getChunkAt(c.pos());
    }

    /** Wind launch stations on both formations (only open blocks have solid ground to stand on). */
    public List<Vec3> pads() { return layout.pads(center); }

    /** Monumental Giant Celestial Statue world anchor for the given bank (north or south). */
    public static Vec3 statueAnchor(boolean cherry, boolean north) {
        return SkyAwakeningLayouts.of(cherry).statueAnchor(SkyEncounter.layout(cherry).center(), north);
    }

    /** Active Resonance Conduit pedestal on the currently open Sanctum Island. */
    public static Vec3 conduitPos(boolean cherry, boolean north) {
        return SkyAwakeningLayouts.of(cherry).conduitPos(SkyEncounter.layout(cherry).center(), north);
    }

    public Vec3 conduitPos() { return layout.conduitPos(center, northOpen); }

    /** Public connection, island & shuttle-stop preview for either formation, shared by 3D renderer and minimap. */
    public static FormationPreview preview(boolean cherry, boolean north) {
        return SkyAwakeningLayouts.of(cherry).preview(SkyEncounter.layout(cherry).center(), north);
    }

    /** Public symmetric Judgement Sweep hazard circles (never locked onto a player, identical server/client). */
    public static List<Vec3> strikeZones(boolean cherry, boolean north, int pattern) {
        return SkyAwakeningLayouts.of(cherry).strikeZones(SkyEncounter.layout(cherry).center(), north, pattern);
    }

    /** Install Awakened Sky City: reserve both clusters, open initial active formation, awaken statue clock. */
    public boolean install(long elapsed) throws IOException {
        if (active || !(Boolean.getBoolean("myriad.combatTests") || com.myriad.game.GameManager.isLiveRealmfall())
                || elapsed < 0
                || !RealmTerrain.supports(level, BlockPos.containing(center).below())) return false;
        loadChunks();
        for (var half : List.of(north, south)) {
            for (var c : half) {
                var p = c.pos();
                if (!level.isLoaded(p) || !level.getBlockState(p).is(Blocks.AIR)) return false;
            }
        }
        if (!terrain.reserveMoving()) return false;
        if (!toggle(northOpen ? north : south, true)) {
            if (!restore()) throw new IOException("Awakening island cluster needs recovery");
            releaseAfterSave();
            return false;
        }
        layout.applyFormationStops(level, northOpen);
        next = elapsed + INTERVAL;
        nextStatueAt = elapsed + STATUE_INTERVAL;
        statueImpactAt = Long.MIN_VALUE;
        calmUntil = Long.MIN_VALUE;
        evacuateUntil = Long.MIN_VALUE;
        routeRetryAt = Long.MIN_VALUE;
        routeVerifyRetries = 0;
        shiftPhase = ShiftPhase.STABLE;
        statueState = StatueState.AWAKENED;
        active = true;
        return true;
    }

    private static boolean blocksTerrainShift(Entity entity) {
        return !(entity instanceof Projectile) && !(entity instanceof Display);
    }

    /** Atomically open or retract one full multi-tile formation with exact rollback on obstruction. */
    private boolean toggle(List<RealmTerrain.Cell> half, boolean open) {
        var air = Blocks.AIR.defaultBlockState();
        double headroom = open ? 2.0 : EVACUATE_HEADROOM;
        for (var c : half) {
            var p = c.pos();
            if (!level.isLoaded(p) || level.getBlockEntity(p) != null) return false;
            var expected = open ? air : c.tile().state;
            if (!surface.read(p).equals(expected)) return false;
            if (!level.getEntitiesOfClass(Entity.class, new AABB(p).expandTowards(0, headroom, 0),
                    SkyAwakening::blocksTerrainShift).isEmpty()) return false;
        }
        var written = new ArrayList<RealmTerrain.Cell>(half.size());
        for (var c : open ? half : half.reversed()) {
            var p = c.pos();
            var target = open ? c.tile().state : air;
            surface.set(p, target);
            if (!surface.read(p).equals(target)) {
                for (var prev : written.reversed()) {
                    surface.set(prev.pos(), open ? air : prev.tile().state);
                }
                return false;
            }
            written.add(c);
        }
        return true;
    }

    /** Hold or release arena shuttles during island rearrangement transitions. */
    private void setShuttleHold(boolean hold) {
        if (shuttleHeld == hold) return;
        shuttleHeld = hold;
        for (var ferry : layout.shuttles(level)) ferry.setShiftHold(hold);
    }

    private static boolean occupiesCells(AABB entityBox, Set<BlockPos> cells) {
        int minX = (int) Math.floor(entityBox.minX);
        int maxX = (int) Math.floor(entityBox.maxX);
        int minY = (int) Math.floor(entityBox.minY - EVACUATE_HEADROOM);
        int maxY = (int) Math.floor(entityBox.maxY);
        int minZ = (int) Math.floor(entityBox.minZ);
        int maxZ = (int) Math.floor(entityBox.maxZ);
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    if (cells.contains(new BlockPos(x, y, z))) return true;
                }
            }
        }
        return false;
    }

    /** Evacuate players (grounded or airborne), summons, twin bodies, and drops from both shifting sides. */
    private void evacuateAll(boolean departingNorth, List<ServerPlayer> seats) {
        var departing = departingNorth ? northPos : southPos;
        var arriving = departingNorth ? southPos : northPos;
        var depBounds = departingNorth ? northBounds : southBounds;
        var arrBounds = departingNorth ? southBounds : northBounds;

        // 1. Relocate all live players occupying or hovering over either departing or arriving footprints.
        for (var p : seats) {
            if (!CloudforgeEvents.live(p) || p.level() != level) continue;
            var box = p.getBoundingBox();
            if (occupiesCells(box, departing) || occupiesCells(box, arriving)) {
                evacuatePlayer(p);
            }
        }
        // 2. Recall deployed Qinuo emplacements resting on the disappearing island cluster.
        OrbitDevices.recallOver(level, departing::contains);

        // 3. Relocate remaining live entities (twin bodies, summons, minions) and dropped items/XP orbs.
        var handled = new HashSet<UUID>();
        for (var bounds : List.of(depBounds, arrBounds)) {
            var cells = bounds == depBounds ? departing : arriving;
            for (var entity : level.getEntitiesOfClass(Entity.class, bounds, SkyAwakening::blocksTerrainShift)) {
                if (!handled.add(entity.getUUID())) continue;
                if (entity instanceof SkyCombat) continue;
                if (entity instanceof ServerPlayer p) {
                    if (CloudforgeEvents.live(p) && occupiesCells(p.getBoundingBox(), cells)) evacuatePlayer(p);
                    continue;
                }
                if (!occupiesCells(entity.getBoundingBox(), cells)) continue;
                if (entity instanceof LivingEntity || entity instanceof ItemEntity || entity instanceof ExperienceOrb) {
                    relocateEntity(entity);
                }
            }
        }
    }

    private void evacuatePlayer(ServerPlayer p) {
        Vec3 safe = layout.evacuationSafePoint(p.position());
        if (!SkyFortress.land(p, safe)) SkyFortress.land(p, layout.fallbackPoint());
        if (!(p instanceof AiHeroPlayer))
            p.sendSystemMessage(Component.translatable("realmfall.sky.evacuated"), true);
    }

    private void relocateEntity(Entity entity) {
        Vec3 target = findSafeLanding(entity, layout.evacuationSafePoint(entity.position()));
        if (target == null) target = findSafeLanding(entity, layout.fallbackPoint());
        if (target == null) target = layout.fallbackPoint();
        entity.teleportTo(target.x, target.y, target.z);
        entity.setDeltaMovement(Vec3.ZERO);
        entity.resetFallDistance();
    }

    private Vec3 findSafeLanding(Entity entity, Vec3 center) {
        for (int radius = 0; radius <= 2; radius++) {
            for (int x = -radius; x <= radius; x++) {
                for (int z = -radius; z <= radius; z++) {
                    if (Math.max(Math.abs(x), Math.abs(z)) != radius) continue;
                    var at = center.add(x, 0, z);
                    var pos = BlockPos.containing(at);
                    var box = entity.getBoundingBox().move(at.subtract(entity.position()));
                    if (!level.isLoaded(pos) || !level.getWorldBorder().isWithinBounds(pos)) continue;
                    if (center.y > 85 && !RealmTerrain.supports(level, pos.below())) continue;
                    if (!level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)) continue;
                    if (!level.noCollision(entity, box)) continue;
                    return at;
                }
            }
        }
        return null;
    }

    /** Verify ground & sightline passages before updating shuttle stops and releasing shuttle hold. */
    private boolean verifyRoutesAndResume() {
        if (!layout.verifyRoutes(level, center, northOpen)) return false;
        com.myriad.game.ai.engine.AiArenaNavGrid.skyTerrainChanged(level);
        layout.applyFormationStops(level, northOpen);
        setShuttleHold(false);
        return true;
    }

    /** True if the player can attune the Awakened Giant Statue's Resonance Conduit right now. */
    public boolean canAttune(ServerPlayer player, long now) {
        if (!active || shiftPhase != ShiftPhase.STABLE || now < calmUntil || player.level() != level
                || !CloudforgeEvents.canAct(player)) return false;
        return player.position().distanceToSqr(conduitPos()) <= 9.0;
    }

    /** Attune the active Giant Statue Conduit: calms Judgement sweeps & grants brief Celestial Tailwind.
     * Explicitly NEVER creates or alters Warden Core or SkyEncounter objective state. */
    public boolean attune(ServerPlayer actor, List<ServerPlayer> seats, long now) {
        if (!canAttune(actor, now)) return false;
        calmUntil = now + STATUE_CALM_DURATION;
        statueImpactAt = Long.MIN_VALUE;
        nextStatueAt = calmUntil + 120;
        statueState = StatueState.RESONANT;
        var at = conduitPos();
        level.sendParticles(ParticleTypes.END_ROD, at.x, at.y + 1.0, at.z, 24, 0.9, 0.8, 0.9, 0.08);
        level.sendParticles(ParticleTypes.ELECTRIC_SPARK, at.x, at.y + 1.2, at.z, 18, 1.1, 0.6, 1.1, 0.09);
        level.playSound(null, at.x, at.y, at.z, SoundEvents.BEACON_ACTIVATE, SoundSource.AMBIENT, 1.3f, 1.35f);
        var gm = com.myriad.game.GameManager.get();
        var team = gm != null ? gm.factionOf(actor) : null;
        for (var p : seats) {
            if (!CloudforgeEvents.live(p) || p.level() != level) continue;
            if (p == actor || (team != null && gm.factionOf(p) == team && p.position().distanceToSqr(at) <= 100.0)) {
                p.addEffect(new MobEffectInstance(MobEffects.SPEED, 160, 0, false, true, true));
            }
        }
        return true;
    }

    public void tick(long now, List<ServerPlayer> seats) {
        if (!active || now <= last) return;
        last = now;

        // 0. Retry deferred post-shift route verification if shuttles remained held after a shift.
        if (routeRetryAt != Long.MIN_VALUE && shiftPhase == ShiftPhase.STABLE && now >= routeRetryAt) {
            if (verifyRoutesAndResume()) {
                routeRetryAt = Long.MIN_VALUE;
                routeVerifyRetries = 0;
            } else if (++routeVerifyRetries >= MAX_ROUTE_VERIFY_RETRIES) {
                Myriad.LOGGER.error("[realmfall-awakening] post-shift route verification still failing after {} retries; resuming shuttles", routeVerifyRetries);
                routeRetryAt = Long.MIN_VALUE;
                routeVerifyRetries = 0;
                layout.applyFormationStops(level, northOpen);
                setShuttleHold(false);
            } else {
                routeRetryAt = now + ROUTE_VERIFY_RETRY_TICKS;
            }
        }

        // 1. Dynamic Island Cluster Rearrangement State Machine
        if (shiftPhase == ShiftPhase.STABLE && now >= next - NOTICE) {
            next = now + NOTICE;
            shiftPhase = ShiftPhase.WARNING;
            statueImpactAt = Long.MIN_VALUE;
            statueState = now < calmUntil ? StatueState.RESONANT : StatueState.AWAKENED;
            for (var p : seats) if (p.level() == level && !(p instanceof AiHeroPlayer))
                p.sendSystemMessage(Component.translatable(northOpen
                        ? "realmfall.sky.south_dock" : "realmfall.sky.north_dock"), true);
        }

        if (shiftPhase == ShiftPhase.WARNING && now >= next - 40) {
            setShuttleHold(true);
        }

        if (shiftPhase == ShiftPhase.WARNING && now >= next) {
            var before = northOpen ? north : south;
            var after = northOpen ? south : north;
            if (tryCommitShift(before, after)) {
                finishShift(now);
            } else {
                shiftPhase = ShiftPhase.EVACUATING;
                evacuateUntil = now + EVACUATE_GRACE;
                setShuttleHold(true);
                for (var p : seats) if (p.level() == level && !(p instanceof AiHeroPlayer))
                    p.sendSystemMessage(Component.translatable("realmfall.sky.evacuate"), true);
            }
        } else if (shiftPhase == ShiftPhase.EVACUATING) {
            var before = northOpen ? north : south;
            var after = northOpen ? south : north;
            if (tryCommitShift(before, after)) {
                finishShift(now);
            } else if (now >= evacuateUntil) {
                evacuateAll(northOpen, seats);
                if (tryCommitShift(before, after)) {
                    finishShift(now);
                } else {
                    shiftPhase = ShiftPhase.STABLE;
                    evacuateUntil = Long.MIN_VALUE;
                    setShuttleHold(false);
                    next = now + NOTICE + 20;
                }
            }
        }

        // 2. Awakened Giant Statue Judgement Sweep & Resonance State Machine (only while STABLE)
        if (shiftPhase == ShiftPhase.STABLE) {
            if (now < calmUntil) {
                statueState = StatueState.RESONANT;
                statueImpactAt = Long.MIN_VALUE;
            } else if (statueImpactAt != Long.MIN_VALUE) {
                if (now >= statueImpactAt) {
                    resolveStatueJudgement(seats);
                    statueState = StatueState.JUDGEMENT_STRIKE;
                    statueImpactAt = Long.MIN_VALUE;
                    statuePattern = (statuePattern + 1) & 3;
                    nextStatueAt = now + STATUE_INTERVAL;
                } else {
                    statueState = StatueState.JUDGEMENT_WARN;
                }
            } else {
                statueState = StatueState.AWAKENED;
                if (now >= nextStatueAt && next - now > NOTICE + STATUE_WARN + 20) {
                    statueImpactAt = now + STATUE_WARN;
                    statueState = StatueState.JUDGEMENT_WARN;
                    var anchor = layout.statueAnchor(center, northOpen);
                    level.playSound(null, anchor.x, anchor.y, anchor.z,
                            SoundEvents.BELL_RESONATE, SoundSource.AMBIENT, 1.4f, 0.72f);
                }
            }
        }
    }

    private boolean tryCommitShift(List<RealmTerrain.Cell> before, List<RealmTerrain.Cell> after) {
        if (!toggle(after, true)) return false;
        if (toggle(before, false)) {
            northOpen = !northOpen;
            return true;
        }
        if (!toggle(after, false)) throw new IllegalStateException("Failed to retract unused awakening cluster");
        return false;
    }

    private void finishShift(long now) {
        shiftPhase = ShiftPhase.STABLE;
        evacuateUntil = Long.MIN_VALUE;
        next = now + INTERVAL;
        nextStatueAt = Math.max(now + 140, calmUntil + 80);
        shiftCount++;
        if (verifyRoutesAndResume()) {
            routeRetryAt = Long.MIN_VALUE;
            routeVerifyRetries = 0;
        } else {
            Myriad.LOGGER.warn("[realmfall-awakening] post-shift route check obstructed; holding shuttles for retry");
            routeRetryAt = now + ROUTE_VERIFY_RETRY_TICKS;
            routeVerifyRetries = 0;
        }
        var anchor = layout.statueAnchor(center, northOpen);
        level.playSound(null, anchor.x, anchor.y, anchor.z,
                SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.AMBIENT, 1.4f, 0.9f);
    }

    private void resolveStatueJudgement(List<ServerPlayer> seats) {
        statueStrikes++;
        var zones = layout.strikeZones(center, northOpen, statuePattern);
        for (var zone : zones) {
            level.sendParticles(ParticleTypes.END_ROD, zone.x, zone.y + 1.0, zone.z, 22, 1.4, 1.6, 1.4, 0.08);
            level.sendParticles(ParticleTypes.ELECTRIC_SPARK, zone.x, zone.y + 0.6, zone.z, 18, 1.6, 0.4, 1.6, 0.09);
            level.playSound(null, zone.x, zone.y, zone.z, SoundEvents.LIGHTNING_BOLT_THUNDER, SoundSource.AMBIENT, 0.85f, 1.4f);
        }
        double r2 = STATUE_STRIKE_RADIUS * STATUE_STRIKE_RADIUS;
        for (var p : seats) {
            if (!CloudforgeEvents.live(p) || p.level() != level) continue;
            for (var zone : zones) {
                var d = p.position().subtract(zone);
                if (Math.abs(d.y) <= 2.2 && d.horizontalDistanceSqr() <= r2) {
                    float hp = p.getHealth();
                    NpcCombat.environmentHit(p, p.getMaxHealth() * 0.10f, DamageCalc.Kind.MAGIC);
                    if (p.isAlive() && p.getHealth() < hp && !SkyCamps.resistKnockback(p)) {
                        var away = d.horizontalDistanceSqr() > 1e-4
                                ? d.multiply(1, 0, 1).normalize() : new Vec3(0, 0, northOpen ? 1 : -1);
                        p.setDeltaMovement(away.scale(0.28).add(0, 0.14, 0));
                        p.syncVelocity = true;
                    }
                    break;
                }
            }
        }
    }

    public SkyAwakeningState state(long now) {
        if (!active) return SkyAwakeningState.INACTIVE;
        int shiftCd = switch (shiftPhase) {
            case WARNING -> (int) Math.clamp(next - now, 0, 255);
            case EVACUATING -> (int) Math.clamp(evacuateUntil - now, 0, 255);
            case STABLE -> 0;
        };
        int statueCd = statueState == StatueState.JUDGEMENT_WARN && statueImpactAt != Long.MIN_VALUE
                ? (int) Math.clamp(statueImpactAt - now, 0, 127)
                : statueState == StatueState.RESONANT ? (int) Math.clamp((calmUntil - now) / 5, 0, 127) : 0;
        return new SkyAwakeningState(true, northOpen, shiftPhase, shiftCd,
                statueState, statueCd, statuePattern, shuttleHeld, now < calmUntil);
    }

    /** Compact 25-bit wire summary synced inside SkyBattlePayload (0 when Awakening is inactive). */
    public int packState(long now) { return state(now).pack(); }

    public static boolean unpackEnabled(int packed) { return SkyAwakeningState.unpack(packed).enabled(); }
    public static boolean unpackNorth(int packed) { return SkyAwakeningState.unpack(packed).northOpen(); }
    public static ShiftPhase unpackShiftPhase(int packed) { return SkyAwakeningState.unpack(packed).shiftPhase(); }
    public static int unpackShiftCountdown(int packed) { return SkyAwakeningState.unpack(packed).shiftCountdown(); }
    public static StatueState unpackStatueState(int packed) { return SkyAwakeningState.unpack(packed).statueState(); }
    public static int unpackStatueTicks(int packed) { return SkyAwakeningState.unpack(packed).statueTicks(); }
    public static int unpackStatuePattern(int packed) { return SkyAwakeningState.unpack(packed).statuePattern(); }
    public static boolean unpackShuttleHeld(int packed) { return SkyAwakeningState.unpack(packed).shuttleHeld(); }
    public static boolean unpackCalmed(int packed) { return SkyAwakeningState.unpack(packed).calmed(); }

    public boolean active() { return active; }
    public boolean northOpen() { return northOpen; }
    public ShiftPhase shiftPhase() { return shiftPhase; }
    public StatueState statueState() { return statueState; }
    public int statuePattern() { return statuePattern; }
    public boolean shuttleHeld() { return shuttleHeld; }
    public int shiftCount() { return shiftCount; }
    public int statueStrikes() { return statueStrikes; }
    public List<RealmTerrain.Cell> activeCells() { return northOpen ? north : south; }
    public List<RealmTerrain.Cell> inactiveCells() { return northOpen ? south : north; }

    public boolean restore() throws IOException {
        setShuttleHold(false);
        for (var ferry : layout.shuttles(level)) ferry.setMidStopEnabled(false);
        active = false;
        shiftPhase = ShiftPhase.STABLE;
        statueState = StatueState.AWAKENED;
        statueImpactAt = Long.MIN_VALUE;
        evacuateUntil = Long.MIN_VALUE;
        routeRetryAt = Long.MIN_VALUE;
        routeVerifyRetries = 0;
        return terrain.restore() == TerrainPatch.Result.CLEAN;
    }

    public void releaseAfterSave() throws IOException { terrain.releaseAfterSave(); }
}
