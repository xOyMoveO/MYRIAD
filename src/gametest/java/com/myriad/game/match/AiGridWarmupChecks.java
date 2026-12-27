package com.myriad.game.match;

import com.mojang.authlib.GameProfile;
import com.myriad.game.Faction;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMotionController;
import com.myriad.game.ai.AiStatAssist;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.ParticipantType;
import com.myriad.game.ai.engine.AiArenaNavGrid;
import com.myriad.game.ai.engine.AiNavigator;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiPerceptionBuilder;
import com.myriad.game.ai.engine.AiSchedulerBudget;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.arena.MonsterType;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Verify sliced graph publication, the early-movement guard and late terrain availability. */
public final class AiGridWarmupChecks {
    private AiGridWarmupChecks() {}

    public static void run(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var suite = new ArenaFixtureChecks.Suite(server);
        ServerLevel level = server.overworld();
        AiHeroPlayer hero = null;
        boolean awaitingFlow = false;
        try {
            suite.install();
            suite.command("myriad mod on");
            suite.command("myriad arena 3v3");
            AiArenaNavGrid.clear();

            // Put a fixed marker well beyond the already generated fixture. Its presence must
            // expand the graph's bounds without loading the marked chunk.
            BlockPos edge = new BlockPos(344, 64, 232);
            BlockPos lip = edge.west(9); // last column of the neighboring chunk
            level.setBlock(lip, Blocks.STONE_SLAB.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            level.setBlock(lip.west(), Blocks.STONE_SLAB.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            suite.check(MonsterManager.setSpawnPoint("warm_edge", edge, MonsterType.CHERRY_DUSK_FOX, false),
                    "place remote configured camp");
            suite.check(!loaded(level, edge), "remote chunk starts unloaded");
            BlockPos wall = new BlockPos(328, 64, 92);
            for (int y = 0; y < 3; y++) level.setBlockAndUpdate(wall.above(y), Blocks.STONE.defaultBlockState());

            var id = UUID.randomUUID();
            var seat = new MatchSeat(UUID.randomUUID(), 0, ParticipantType.AI, id, "GridProbe", "GridProbe",
                    Faction.GUARDIAN, "chixiao", AiDifficulty.NORMAL, AiStatAssist.NONE);
            hero = new AiHeroPlayer(server, level, new GameProfile(id, seat.profileName()), seat.matchId(), 0, seat.displayName());
            Vec3 start = Vec3.atBottomCenterOf(wall.west());
            Vec3 goal = start.add(5, 0, 0);
            hero.setPos(start);
            hero.setOnGround(true);
            var obs = AiPerceptionBuilder.observe(level, hero, seat, 1L);
            var nav = new AiNavigator();
            for (int i = 0; i < 500; i++) AiArenaNavGrid.prewarm(level, 1L);
            suite.check(AiArenaNavGrid.active() == null, "repeated calls share one slice and publish no partial graph");
            suite.check(nav.step(level, hero, obs, goal, false, true, 1L).move().equals(AiMotionController.MoveInput.NONE),
                    "an incomplete bake never permits unchecked movement through a solid wall");
            suite.check(!nav.step(level, hero, obs, start.add(-4, 0, 0), false, true, 1L).move()
                    .equals(AiMotionController.MoveInput.NONE), "a verified short corridor remains usable");

            AiArenaNavGrid.clear();
            long[] samples = new long[200];
            int ticks = 0;
            while (ticks < samples.length && AiArenaNavGrid.active() == null) {
                long begin = System.nanoTime();
                AiArenaNavGrid.prewarm(level, ticks + 1L);
                samples[ticks++] = System.nanoTime() - begin;
            }
            Arrays.sort(samples, 0, ticks);
            System.out.printf(java.util.Locale.ROOT,
                    "[ai-grid] ticks=%d totalMs=%.3f p95Ms=%.3f maxMs=%.3f%n", ticks,
                    Arrays.stream(samples).sum() / 1e6, samples[(ticks - 1) * 95 / 100] / 1e6, samples[ticks - 1] / 1e6);
            var ready = AiArenaNavGrid.active();
            suite.check(ready != null && ticks > 1, "graph completed within the preparation countdown");
            suite.check(ready == AiArenaNavGrid.ensureReady(level, obs, ticks + 1L),
                    "first live observation reuses the prepared graph");
            suite.check(ready.isPointFineConnected(start, goal) && ready.planFinePath(start, goal, obs, false, 256).size() > 1,
                    "prewarmed graph routes around the wall");
            Vec3 outpost = Vec3.atBottomCenterOf(edge);
            Vec3 step = Vec3.atBottomCenterOf(lip).add(0, .5, 0);
            suite.check(!loaded(level, edge) && ready.contains(outpost) && !ready.isFineTileWalkable(outpost),
                    "unloaded terrain remains unknown and was not force-loaded");
            suite.check(!ready.isFineTileWalkable(step), "border slab waits for its neighboring collision check");
            for (int dz = -2; dz <= 2; dz++) {
                for (int dx = -2; dx <= 2; dx++) {
                    level.setBlockAndUpdate(edge.offset(dx, -1, dz), Blocks.STONE.defaultBlockState());
                }
            }
            // Enqueue a route on the old graph just before refreshing the terrain.
            Vec3 home = obs.arena().ownFountain();
            suite.check(!ready.planMacroPath(start, home, obs, true).isEmpty(),
                    "a coarse route is usable on the first landmark miss");
            AiArenaNavGrid.prewarm(level, 240L);
            suite.check(AiArenaNavGrid.active() == ready, "prior graph stays active during refresh");
            for (int i = 241; i <= 440 && AiArenaNavGrid.active() == ready; i++) AiArenaNavGrid.prewarm(level, i);
            suite.check(AiArenaNavGrid.active().isFineTileWalkable(outpost), "new full chunk enters the replacement graph");
            var extended = AiArenaNavGrid.active();
            suite.check(extended.isFineTileWalkable(step) && extended.isPointFineConnected(step, step.add(-1, 0, 0)),
                    "late terrain restores deferred slab edges in the previously loaded chunk");
            for (int i = 441; i <= 700; ++i) AiArenaNavGrid.prewarm(level, i);
            suite.check(AiArenaNavGrid.active() == extended && extended.isPointFineConnected(start, goal),
                    "stable loaded area needs no further bake and retains the original route");
            checkBusyWall(suite, hero, obs, start);
            checkFlowField(helper, suite, ready, extended, obs, start, home);
            awaitingFlow = true;
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        } finally {
            if (!awaitingFlow) AiArenaNavGrid.clear();
            if (hero != null) {
                hero.discardEphemeralResources();
                hero.discard();
            }
            suite.removePlayers();
        }
    }

    private static void checkBusyWall(ArenaFixtureChecks.Suite suite, AiHeroPlayer hero, AiObservation obs, Vec3 start) {
        AiSchedulerBudget.resetTelemetry();
        try {
            for (long t = 701; t <= 735; t++) AiSchedulerBudget.observeServerTick(t, 60_000_000L, 50_000_000L);
            var nav = new AiNavigator();
            var west = start.add(-4, 0, 0);
            var none = AiMotionController.MoveInput.NONE;
            boolean first = planningAfterOverrun(hero, 736L);
            suite.check(AiSchedulerBudget.pressureLevel() == 2 && first
                            && !nav.step(hero.level(), hero, obs, west, false, first, 736L).move().equals(none),
                    "a reserved slot starts a clear route despite the overrun");
            var ice = new AiObservation.BarrierView(2, false, start.add(-1.5, 0, 0), new Vec3(1, 0, 0), 2, .35, 8);
            var blocked = new AiObservation(obs.tick(), obs.self(), obs.allies(), obs.visibleEnemies(),
                    obs.objectives(), obs.camps(), List.of(ice), obs.visibleHazards(), obs.teamSignals(), obs.arena());
            boolean deferred = planningAfterOverrun(hero, 737L);
            suite.check(!deferred && nav.step(hero.level(), hero, blocked, west, false, deferred, 737L).move().equals(none),
                    "new ice blocks a remembered edge even without a planning slot");
            boolean next = planningAfterOverrun(hero, 744L);
            suite.check(next && AiSchedulerBudget.loadTelemetry().fairGrants() == 2
                            && !nav.step(hero.level(), hero, obs, west, false, next, 744L).move().equals(none),
                    "the next reserved slot resumes movement after the ice disappears");
        } finally {
            AiSchedulerBudget.resetTelemetry();
        }
    }

    private static boolean planningAfterOverrun(AiHeroPlayer hero, long now) {
        AiSchedulerBudget.observeServerTick(now, 60_000_000L, 50_000_000L);
        AiSchedulerBudget.recordSpend(now, AiSchedulerBudget.effectiveTickBudgetNanos());
        return AiSchedulerBudget.tryConsumePlanningBudget(hero.seatIndex(), now);
    }

    private static void checkFlowField(GameTestHelper helper, ArenaFixtureChecks.Suite suite,
            AiArenaNavGrid old, AiArenaNavGrid grid, AiObservation obs, Vec3 start, Vec3 home) {
        // This diagonal has a nonintegral Euclidean fallback and an integer weighted cost.
        double direct = start.distanceTo(home);
        suite.check(direct > 26 && direct != Math.rint(direct)
                        && old.estimateWalkDistance(start, home, obs) == direct
                        && grid.estimateWalkDistance(start, home, obs) == direct,
                "replacement discards old completed and pending fields");
        var cold = grid.planMacroPath(start, home, obs, true);
        suite.check(!cold.isEmpty() && cold.getLast().distanceTo(home) < 1
                        && grid.estimateWalkDistance(start, home, obs) == direct,
                "a cold route reaches home without synchronously publishing a field");
        helper.startSequence().thenWaitUntil(() -> {
            grid.planMacroPath(start, home, obs, true);
            helper.assertTrue(helper.getTick() >= 300 || grid.estimateWalkDistance(start, home, obs) != direct,
                    "waiting for the async landmark field");
        }).thenExecute(() -> {
            try {
                double cost = grid.estimateWalkDistance(start, home, obs);
                suite.check(cost > direct && cost == Math.rint(cost)
                                && old.estimateWalkDistance(start, home, obs) == direct,
                        "only the active graph accepts the completed field");
                var ice = new AiObservation.BarrierView(1, false, start.add(-7, 0, -3),
                        new Vec3(1, 0, 0), 5, .65, 80);
                var blocked = new AiObservation(obs.tick(), obs.self(), obs.allies(), obs.visibleEnemies(),
                        obs.objectives(), obs.camps(), List.of(ice), obs.visibleHazards(), obs.teamSignals(), obs.arena());
                var detour = grid.planMacroPath(start, home, blocked, true);
                Vec3 from = start;
                for (Vec3 point : detour) {
                    suite.check(!AiArenaNavGrid.segmentHitsHostileBarrier(from, point, blocked, .45),
                            "a new visible wall is rechecked on the cached route");
                    from = point;
                }
                suite.check(from.x < ice.center().x - 1, "local repair makes progress past the new wall");
                AiArenaNavGrid.clear();
                suite.check(grid.estimateWalkDistance(start, home, obs) == direct,
                        "match cleanup releases completed fields");
                helper.succeed();
            } finally {
                AiArenaNavGrid.clear();
            }
        });
    }

    private static boolean loaded(ServerLevel level, BlockPos pos) {
        return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) != null;
    }
}
