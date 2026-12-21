package com.myriad.game;

import com.myriad.character.ability.AbilityRuntime;
import com.myriad.character.ability.ActionTime;
import com.myriad.combat.BasicAttackSystem;
import com.myriad.combat.MagicBullet;
import com.myriad.combat.VanillaMeleeAttack;
import com.myriad.combat.effect.FrozenControlSystem;
import com.myriad.combat.effect.KnockbackBuffer;
import com.myriad.combat.effect.SilenceSystem;
import com.myriad.combat.effect.WindWallSystem;
import com.myriad.game.lane.CombatChunks;
import com.myriad.game.training.TrainingMode;
import com.myriad.player.ModShieldSystem;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Shared arena manager for long-running GameTests:
 * - Uniform environment init & teardown (ModState, TrainingMode, blocks, actors, per-hero runtime state).
 * - Multi-chunk preparation and periodic CombatChunks ticket renewal (covers cross-chunk targets and >60t skills).
 * - Cross-arena bounding-box isolation checks to prevent horizontal/vertical overlap interference.
 * - Per-pulse timing assertions with rich diagnostics (expected/actual tick, positions, chunk state,
 *   live target query, damage event tape) and strict first-failure preservation.
 */
public final class GameTestArena {
    /** CombatChunks ticket TTL is 60 ticks; renew every 20 ticks for safe margin. */
    public static final int RENEW_INTERVAL_TICKS = 20;

    private static final AtomicBoolean DAMAGE_HOOK_INSTALLED = new AtomicBoolean(false);
    private static final Map<UUID, DamageTracker> ACTIVE_TRACKERS = new ConcurrentHashMap<>();

    public record ArenaSlot(String name, BlockPos base, AABB bounds) {}

    public record DamageHit(int relTick, long gameTime, String skill, int cast, boolean direct,
                            float amount, float hpBefore, Vec3 targetPos) {
        @Override public String toString() {
            return "{t=" + relTick + " gt=" + gameTime + " skill=" + skill + " cast=" + cast
                    + " direct=" + direct + " dmg=" + amount + " hpBefore=" + hpBefore
                    + " pos=" + fmtVec(targetPos) + "}";
        }
    }

    public static final class DamageTracker {
        private final String label;
        private final ServerPlayer target;
        private final GameTestArena arena;
        private final float initialHp;
        private final List<DamageHit> hits = new ArrayList<>();

        private DamageTracker(String label, ServerPlayer target, GameTestArena arena) {
            this.label = label;
            this.target = target;
            this.arena = arena;
            this.initialHp = target.getHealth();
        }

        public String label() { return label; }
        public ServerPlayer target() { return target; }
        public float initialHp() { return initialHp; }
        public List<DamageHit> hits() { return Collections.unmodifiableList(hits); }

        public List<DamageHit> hitsForSkill(String skillId) {
            return hits.stream().filter(hit -> hit.skill().equals(skillId)).toList();
        }

        public long count(String skillId) {
            return hits.stream().filter(hit -> hit.skill().equals(skillId)).count();
        }

        private void record(float amount) {
            long now = target.level().getGameTime();
            int rel = (int) (now - arena.startGameTime);
            hits.add(new DamageHit(rel, now, AbilityRuntime.sourceSkill(), AbilityRuntime.sourceCast(),
                    AbilityRuntime.sourceDirect(), amount, target.getHealth(), target.position()));
        }
    }

    private final GameTestHelper helper;
    private final String suiteName;
    private final long startGameTime;
    private final boolean prevMod;
    private final boolean prevTraining;
    private final boolean prevNoMana;
    private final boolean prevNoCooldown;

    private final Set<ChunkPos> managedChunks = new LinkedHashSet<>();
    private final Map<BlockPos, BlockState> savedBlocks = new LinkedHashMap<>();
    private final List<ServerPlayer> actors = new ArrayList<>();
    private final Set<UUID> levelPlayers = new LinkedHashSet<>();
    private final List<ArenaSlot> slots = new ArrayList<>();
    private final List<UUID> trackedDamageIds = new ArrayList<>();
    private final List<Runnable> extraCleanups = new ArrayList<>();

    private int lastRenewTick = Integer.MIN_VALUE;
    private int renewCount;
    private Throwable firstFailure;
    private boolean closed;

    private GameTestArena(GameTestHelper helper, String suiteName, boolean noMana, boolean noCooldown) {
        ensureDamageHook();
        this.helper = helper;
        this.suiteName = suiteName;
        this.startGameTime = helper.getLevel().getGameTime();
        this.prevMod = ModState.isEnabled();
        this.prevTraining = TrainingMode.isEnabled();
        this.prevNoMana = TrainingMode.isNoMana();
        this.prevNoCooldown = TrainingMode.isNoCooldown();

        ModState.setEnabled(true);
        TrainingMode.setEnabled(true);
        TrainingMode.setNoMana(noMana);
        TrainingMode.setNoCooldown(noCooldown);
    }

    public static GameTestArena open(GameTestHelper helper, String suiteName) {
        return new GameTestArena(helper, suiteName, false, false);
    }

    public static GameTestArena open(GameTestHelper helper, String suiteName, boolean noMana, boolean noCooldown) {
        return new GameTestArena(helper, suiteName, noMana, noCooldown);
    }

    private static void ensureDamageHook() {
        if (DAMAGE_HOOK_INSTALLED.compareAndSet(false, true)) {
            ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, raw) -> {
                if (entity instanceof ServerPlayer player) {
                    DamageTracker tracker = ACTIVE_TRACKERS.get(player.getUUID());
                    if (tracker != null) {
                        tracker.record(raw);
                    }
                }
                return true;
            });
        }
    }

    public long startGameTime() { return startGameTime; }
    public boolean isClosed() { return closed; }
    public int renewCount() { return renewCount; }
    public int lastRenewTick() { return lastRenewTick; }
    public Set<ChunkPos> managedChunks() { return Collections.unmodifiableSet(managedChunks); }
    public List<ArenaSlot> slots() { return Collections.unmodifiableList(slots); }
    public Throwable firstFailure() { return firstFailure; }

    public void onCleanup(Runnable action) {
        if (action != null) extraCleanups.add(action);
    }

    /** Allocates an isolated stone-floored arena, verifies non-overlap with prior arenas, and prepares all chunks. */
    public Vec3 allocateFloor(String name, BlockPos relBase, int minX, int maxX, int minZ, int maxZ, int clearHeight) {
        BlockPos base = helper.absolutePos(relBase);
        AABB bounds = new AABB(
                base.getX() + minX, base.getY() - 1, base.getZ() + minZ,
                base.getX() + maxX + 1, base.getY() + clearHeight + 1, base.getZ() + maxZ + 1);
        for (ArenaSlot existing : slots) {
            helper.assertTrue(!existing.bounds().intersects(bounds),
                    "[" + suiteName + "] Arena overlap detected between '" + existing.name() + "' "
                            + existing.bounds() + " and '" + name + "' " + bounds);
        }
        slots.add(new ArenaSlot(name, base, bounds));

        prepareRegion(base.offset(minX, 0, minZ), base.offset(maxX, 0, maxZ));
        ServerLevel level = helper.getLevel();
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                setBlock(base.offset(x, -1, z), Blocks.STONE.defaultBlockState());
                for (int y = 0; y <= clearHeight; y++) {
                    BlockPos airPos = base.offset(x, y, z);
                    if (!level.getBlockState(airPos).isAir()) {
                        setBlock(airPos, Blocks.AIR.defaultBlockState());
                    }
                }
            }
        }
        return Vec3.atBottomCenterOf(base);
    }

    /** Prepares every chunk intersecting [min, max] plus a 1-chunk margin so entity queries stay active across borders. */
    public void prepareRegion(BlockPos min, BlockPos max) {
        int minCx = (Math.min(min.getX(), max.getX()) >> 4) - 1;
        int maxCx = (Math.max(min.getX(), max.getX()) >> 4) + 1;
        int minCz = (Math.min(min.getZ(), max.getZ()) >> 4) - 1;
        int maxCz = (Math.max(min.getZ(), max.getZ()) >> 4) + 1;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                prepareChunk(new ChunkPos(cx, cz));
            }
        }
    }

    /** Prepares chunks covering a point and radius in blocks (for cross-chunk remote targets). */
    public void preparePoint(Vec3 point, int blockRadius) {
        BlockPos c = BlockPos.containing(point);
        prepareRegion(c.offset(-blockRadius, 0, -blockRadius), c.offset(blockRadius, 0, blockRadius));
    }

    public void prepareChunk(ChunkPos chunk) {
        managedChunks.add(chunk);
        CombatChunks.prepare(helper.getLevel(), chunk.getMiddleBlockPosition(64));
    }

    public static ChunkPos chunkOf(BlockPos pos) {
        return new ChunkPos(pos.getX() >> 4, pos.getZ() >> 4);
    }

    public static ChunkPos chunkOf(Vec3 pos) {
        return chunkOf(BlockPos.containing(pos));
    }

    /** Renews CombatChunks simulation tickets for all managed chunks and tracked actors before the 60t TTL expires. */
    public void renewTickets(int relTick) {
        if (lastRenewTick != Integer.MIN_VALUE && relTick - lastRenewTick < RENEW_INTERVAL_TICKS) {
            return;
        }
        ServerLevel level = helper.getLevel();
        for (ServerPlayer actor : actors) {
            if (!actor.isRemoved()) {
                managedChunks.add(chunkOf(actor.blockPosition()));
            }
        }
        for (ChunkPos chunk : managedChunks) {
            CombatChunks.hold(level, chunk.getMiddleBlockPosition(64));
        }
        lastRenewTick = relTick;
        renewCount++;
    }

    public void setBlock(BlockPos pos, BlockState state) {
        savedBlocks.putIfAbsent(pos, helper.getLevel().getBlockState(pos));
        helper.getLevel().setBlockAndUpdate(pos, state);
    }

    public ServerPlayer trackActor(ServerPlayer actor, boolean addedToLevel) {
        actors.add(actor);
        if (addedToLevel) {
            levelPlayers.add(actor.getUUID());
        }
        preparePoint(actor.position(), 8);
        return actor;
    }

    public DamageTracker watchDamage(String label, ServerPlayer target) {
        DamageTracker tracker = new DamageTracker(label, target, this);
        ACTIVE_TRACKERS.put(target.getUUID(), tracker);
        trackedDamageIds.add(target.getUUID());
        return tracker;
    }

    /** Schedules a managed tick callback that automatically renews tickets and preserves the first failure. */
    public void scheduleTick(int relTick, Runnable action) {
        helper.runAfterDelay(relTick, () -> {
            if (closed || firstFailure != null) return;
            try {
                renewTickets(relTick);
                action.run();
            } catch (Throwable failure) {
                failFirst(failure);
                throw failure;
            }
        });
    }

    /** Records the first failure with explicit marker, cleans up once, and never lets later errors mask root cause. */
    public void failFirst(Throwable failure) {
        if (firstFailure == null) {
            firstFailure = failure;
            System.err.println("[MYRIAD-ARENA-FIRST-FAILURE] suite=" + suiteName
                    + " relTick=" + (helper.getLevel().getGameTime() - startGameTime)
                    + " renewCount=" + renewCount
                    + " lastRenewTick=" + lastRenewTick
                    + " managedChunks=" + managedChunks.size()
                    + " error=" + failure);
        }
        cleanup();
    }

    /** Asserts that every managed chunk of the provided points is loaded and entity-ticking. */
    public void assertChunksReady(String context, Vec3... points) {
        for (Vec3 p : points) {
            BlockPos bp = BlockPos.containing(p);
            ChunkPos cp = chunkOf(bp);
            ServerLevel level = helper.getLevel();
            boolean loaded = level.getChunkSource().hasChunk(cp.x(), cp.z());
            boolean entitiesLoaded = level.areEntitiesLoaded(cp.pack());
            boolean ticking = level.isPositionEntityTicking(bp);
            helper.assertTrue(loaded && entitiesLoaded && ticking,
                    context + " [chunk not ready] " + chunkDiag(p));
        }
    }

    /**
     * Per-pulse timing assertion for sensitive periodic/delayed skills.
     * Filters matching pulse hits by skill + expected pulse damage (so same-tick secondary procs like
     * Paralysis or end-of-field Shatter do not confuse pulse counting), while still verifying exact
     * pulse tick and exact cumulative pulse count. On mismatch, dumps expectedTick, actualTick,
     * positions, chunk state, live entity query, and full damage event tape.
     */
    public void assertPulseHit(DamageTracker tracker, ServerPlayer caster, Vec3 queryCenter, double queryRadius,
                               String expectedSkill, int expectedRelTick, int expectedCount,
                               double expectedPulseDamage, double tolerance, String context) {
        List<DamageHit> skillHits = tracker.hitsForSkill(expectedSkill);
        List<DamageHit> pulseHits = skillHits.stream()
                .filter(hit -> Math.abs(hit.amount() - expectedPulseDamage) <= tolerance)
                .toList();
        int actualCount = pulseHits.size();
        DamageHit latest = actualCount > 0 ? pulseHits.getLast() : (skillHits.isEmpty() ? null : skillHits.getLast());
        int actualTick = latest == null ? -1 : latest.relTick();
        double actualDamage = latest == null ? 0.0 : latest.amount();

        boolean countOk = actualCount == expectedCount;
        boolean tickOk = pulseHits.stream().anyMatch(hit -> hit.relTick() == expectedRelTick);
        boolean dmgOk = latest != null && Math.abs(actualDamage - expectedPulseDamage) <= tolerance;

        if (!countOk || !tickOk || !dmgOk) {
            String diag = buildTimingDiag(tracker, caster, queryCenter, queryRadius,
                    expectedSkill, expectedRelTick, actualTick, expectedCount, actualCount,
                    expectedPulseDamage, actualDamage);
            helper.assertTrue(false, context + " " + diag);
        }
    }

    public String chunkDiag(Vec3 pos) {
        ServerLevel level = helper.getLevel();
        BlockPos bp = BlockPos.containing(pos);
        ChunkPos cp = chunkOf(bp);
        boolean hasChunk = level.getChunkSource().hasChunk(cp.x(), cp.z());
        LevelChunk chunk = level.getChunkSource().getChunkNow(cp.x(), cp.z());
        FullChunkStatus fullStatus = chunk == null ? null : chunk.getFullStatus();
        boolean entitiesLoaded = level.areEntitiesLoaded(cp.pack());
        boolean entityTicking = level.isPositionEntityTicking(bp);
        return "chunk=(" + cp.x() + "," + cp.z() + ")"
                + " hasChunk=" + hasChunk
                + " fullStatus=" + fullStatus
                + " entitiesLoaded=" + entitiesLoaded
                + " entityTicking=" + entityTicking
                + " managed=" + managedChunks.contains(cp)
                + " renewCount=" + renewCount
                + " lastRenewTick=" + lastRenewTick;
    }

    private String buildTimingDiag(DamageTracker tracker, ServerPlayer caster, Vec3 queryCenter, double queryRadius,
                                   String expectedSkill, int expectedRelTick, int actualTick,
                                   int expectedCount, int actualCount,
                                   double expectedPulseDamage, double actualDamage) {
        ServerLevel level = helper.getLevel();
        ServerPlayer target = tracker.target();
        long now = level.getGameTime();
        int currentRel = (int) (now - startGameTime);

        AABB queryBox = new AABB(queryCenter, queryCenter).inflate(queryRadius);
        List<LivingEntity> queried = level.getEntitiesOfClass(LivingEntity.class, queryBox,
                e -> e != caster && e.isAlive() && !e.isSpectator()
                        && e.position().distanceToSqr(queryCenter) <= queryRadius * queryRadius + 1.0);
        boolean targetQueried = queried.stream().anyMatch(e -> e.getUUID().equals(target.getUUID()));
        List<String> queriedLabels = queried.stream()
                .map(e -> e.getScoreboardName() + "@" + fmtVec(e.position()))
                .toList();

        return "[pulse timing mismatch]"
                + " skill=" + expectedSkill
                + " expectedTick=" + expectedRelTick
                + " actualTick=" + (actualTick < 0 ? "none" : actualTick)
                + " currentRelTick=" + currentRel
                + " expectedCount=" + expectedCount
                + " actualCount=" + actualCount
                + " expectedDmg=" + expectedPulseDamage
                + " actualDmg=" + actualDamage
                + " casterPos=" + fmtVec(caster.position())
                + " targetPos=" + fmtVec(target.position())
                + " queryCenter=" + fmtVec(queryCenter)
                + " distToCenter=" + String.format("%.2f", target.position().distanceTo(queryCenter))
                + " casterChunk={" + chunkDiag(caster.position()) + "}"
                + " targetChunk={" + chunkDiag(target.position()) + "}"
                + " targetQuery={radius=" + queryRadius + " targetFound=" + targetQueried
                + " count=" + queried.size() + " entities=" + queriedLabels + "}"
                + " targetState={alive=" + target.isAlive() + " removed=" + target.isRemoved()
                + " hp=" + target.getHealth() + "/" + tracker.initialHp() + "}"
                + " damageEvents=" + tracker.hits();
    }

    /** Verifies no tracked actors remain in other arenas and performs complete idempotent teardown. */
    public void cleanup() {
        if (closed) return;
        closed = true;

        for (UUID id : trackedDamageIds) {
            ACTIVE_TRACKERS.remove(id);
        }
        trackedDamageIds.clear();

        for (Runnable extra : extraCleanups) {
            try {
                extra.run();
            } catch (Throwable ignored) {
                // Never mask firstFailure during secondary cleanup hooks.
            }
        }
        extraCleanups.clear();

        ServerLevel level = helper.getLevel();
        for (ServerPlayer p : actors) {
            UUID id = p.getUUID();
            AbilityRuntime.clear(p);
            ModShieldSystem.clearFor(p);
            WindWallSystem.clearFor(id);
            MagicBullet.clearFor(id);
            BasicAttackSystem.clearFor(id);
            FrozenControlSystem.clearFor(id);
            SilenceSystem.clearFor(id);
            ActionTime.clearTarget(id);
            ActionTime.clearOwner(id);
            VanillaMeleeAttack.clear(id);
            KnockbackBuffer.clear(id);
            level.getServer().getPlayerList().getPlayersByUUID().remove(id);
            if (levelPlayers.contains(id) && level.getPlayerByUUID(id) != null) {
                level.removePlayerImmediately(p, Entity.RemovalReason.DISCARDED);
            } else if (!p.isRemoved()) {
                p.discard();
            }
        }
        actors.clear();
        levelPlayers.clear();

        savedBlocks.forEach(level::setBlockAndUpdate);
        savedBlocks.clear();
        managedChunks.clear();
        slots.clear();

        TrainingMode.setNoCooldown(prevNoCooldown);
        TrainingMode.setNoMana(prevNoMana);
        TrainingMode.setEnabled(prevTraining);
        ModState.setEnabled(prevMod);
    }

    public void succeed(String passBanner) {
        cleanup();
        if (passBanner != null && !passBanner.isBlank()) {
            System.out.println(passBanner);
        }
        helper.succeed();
    }

    private static String fmtVec(Vec3 v) {
        return String.format("(%.2f,%.2f,%.2f)", v.x, v.y, v.z);
    }
}
