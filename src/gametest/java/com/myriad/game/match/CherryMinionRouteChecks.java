package com.myriad.game.match;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.myriad.Myriad;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.arena.MatchArena;
import com.myriad.game.arena.MatchProgress;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.lane.LaneSystem.Lane;
import com.myriad.game.lobby.QueueLobby;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** Isolated lane ticks on the supplied arena or a synthetic corridor. No AI match or economy replay. */
public final class CherryMinionRouteChecks {
    private final ArenaFixtureChecks.Suite suite;
    private final ServerLevel level;
    private final JsonObject wave;

    private CherryMinionRouteChecks(ArenaFixtureChecks.Suite suite) {
        this.suite = suite;
        level = suite.server.overworld();
        wave = LaneSystem.snapshot();
        wave.addProperty("active", false); // no automatic waves or legacy crystal restoration in isolated traces
    }

    static void openMatch(ArenaFixtureChecks.Suite suite, boolean synthetic) throws Exception {
        var level = suite.server.overworld();
        suite.lobby(suite.player(0), "join", "");
        suite.lobby(suite.player(1), "join", "");
        suite.lobby(suite.players.getFirst(), "propose", "");
        suite.clock(level.getGameTime() + 300);
        QueueLobby.tick(suite.server);
        var order = suite.pickOrder();
        suite.lobby(suite.server.getPlayerList().getPlayer(order.getFirst()), "lock", "tianxing");
        suite.lobby(suite.server.getPlayerList().getPlayer(order.getLast()), "lock", "chixiao");
        suite.clock(level.getGameTime() + 200);
        suite.tick();
        suite.check(GameManager.get().getPhase() == GameManager.Phase.PLAYING, "match entered combat");
        for (var player : suite.players) player.setPos(0, 180, 0);
        if (synthetic) {
            // Queue readiness reloads the arena. Override only the in-memory layout after draft.
            var layout = JsonParser.parseString(Files.readString(
                    MatchArena.configPath(suite.server, "myriad_lane_layout.json"))).getAsJsonObject();
            layout.add("manualPaths", JsonParser.parseString("[\"mid\"]"));
            LaneSystem.activateLayout(LaneSystem.decodeLayout(layout, true));
            suite.clock(LaneSystem.snapshot().get("nextWave").getAsLong());
            LaneSystem.tick(level);
        }
    }

    public static void run(GameTestHelper h) {
        var suite = new ArenaFixtureChecks.Suite(h.getLevel().getServer());
        String run = System.getProperty("myriad.aiMapRun");
        try {
            if (run == null) suite.install();
            suite.command("myriad mod on");
            suite.command("myriad arena 3v3");
            if (run != null) AiMapFixture.verify(suite, run, System.getProperty("myriad.aiScenario"));
            openMatch(suite, run == null);
            if (run == null) new CherryMinionRouteChecks(suite).finish(h, null);
            else h.runAfterDelay(GameManager.combatTempo().firstWaveTicks() + 3, () -> trackOpening(h, suite));
        } catch (Exception | AssertionError e) {
            cleanup(suite);
            h.fail(e.toString());
        }
    }

    private static void trackOpening(GameTestHelper h, ArenaFixtureChecks.Suite suite) {
        try {
            var checks = new CherryMinionRouteChecks(suite);
            var tracking = new FirstWaveTracking(checks);
            h.startSequence().thenExecuteFor(400, tracking::sample)
                    .thenExecuteAfter(90, () -> checks.finish(h, tracking));
        } catch (Exception | AssertionError e) {
            cleanup(suite);
            h.fail(e.toString());
        }
    }

    private static void cleanup(ArenaFixtureChecks.Suite suite) {
        GameManager.get().resetToLobby(suite.server, false);
        suite.removePlayers();
    }

    private void finish(GameTestHelper h, FirstWaveTracking tracking) {
        try {
            if (tracking != null) {
                tracking.verify(suite);
                towerRoutes();
            }
            obstructions();
            combat();
            h.succeed();
        } catch (Exception | AssertionError e) {
            h.fail(e.toString());
        } finally {
            cleanup(suite);
        }
    }

    // Read the actual vanilla tracker. Calling sendChanges ourselves would mask
    // missed updates in chunks that are loaded but outside entity simulation.
    private static final class FirstWaveTracking {
        private final Map<?, ?> tracked;
        private final Map<Mob, Vec3> previous = new LinkedHashMap<>();
        private double peak, lag;
        private int samples, missing;

        FirstWaveTracking(CherryMinionRouteChecks checks) throws Exception {
            var map = checks.level.getChunkSource().chunkMap;
            tracked = (Map<?, ?>) ArenaFixtureChecks.field(map, "entityMap");
            for (var kind : List.of("MELEE", "RANGED")) for (var mob : checks.suite.units(kind, null)) {
                previous.put(mob, null);
            }
            checks.suite.check(previous.size() == 8, "both complete first waves are tracked");
        }

        void sample() {
            samples++;
            for (var entry : previous.entrySet()) {
                var mob = entry.getKey();
                // The tracked wrapper can change as chunks are activated.
                var current = tracked.get(mob.getId());
                if (current == null) {
                    missing++;
                    continue;
                }
                Vec3 at;
                try {
                    at = ((ServerEntity) ArenaFixtureChecks.field(current, "serverEntity")).getPositionBase();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                Vec3 last = entry.setValue(at);
                if (last != null) {
                    if (MatchArena.cloudforge() && Math.abs(last.y-at.y) > .501) throw new AssertionError("vertical tracking step " + at);
                    peak = Math.max(peak, MatchArena.cloudforge() ? last.subtract(at).horizontalDistance() : last.distanceTo(at));
                }
                lag = Math.max(lag, at.distanceTo(mob.position()));
            }
        }

        void verify(ArenaFixtureChecks.Suite suite) {
            Myriad.LOGGER.info("[minion-tracking] units={} samples={} missing={} peak={} lag={}",
                    previous.size(), samples, missing, peak, lag);
            suite.check(samples == 400 && missing == 0 && peak > .27 && peak <= .400001 && lag <= .400001,
                    "tracking keeps pace within one autonomous step plus formation spacing");
            if (MatchArena.cloudforge()) for (Mob mob : previous.keySet())
                Myriad.LOGGER.info("[cloudforge-wave] {} {}", mob.position(), LaneSystem.health(mob));
            for (var side : Faction.values()) {
                suite.check(previous.keySet().stream().anyMatch(mob ->
                                LaneSystem.factionOf(mob) == side && LaneSystem.health(mob) < LaneSystem.maxHealth(mob)),
                        "opening waves meet and fight on both sides");
            }
        }
    }

    // Reuse the real first wave; restore only the individuals under test, without attacking buildings.
    private JsonObject unit(Faction side, String kind, Vec3 start, int waypoint) {
        var row = wave.getAsJsonArray("units").asList().stream().map(e -> e.getAsJsonObject())
                .filter(e -> e.get("kind").getAsString().equals("MELEE")
                        && e.get("faction").getAsString().equals(side.getName())).findFirst().orElseThrow().deepCopy();
        row.addProperty("kind", kind);
        row.addProperty("waypointIndex", waypoint);
        row.add("position", MatchProgress.JSON.toJsonTree(start));
        return row;
    }

    private void restore(JsonObject... units) {
        JsonObject snapshot = wave.deepCopy();
        var rows = new JsonArray();
        for (var unit : units) rows.add(unit);
        snapshot.add("units", rows);
        LaneSystem.restore(level, snapshot);
        suite.check(LaneSystem.activeUnitSnapshots().size() == units.length, "isolated lane actors");
    }

    private void tick(Mob... mobs) {
        suite.clock(level.getGameTime() + 1);
        for (var mob : mobs) mob.tick();
        LaneSystem.tick(level);
    }

    private void towerRoutes() throws Exception {
        for (var side : Faction.values()) {
            var path = LaneSystem.orderedPath(Lane.MID, side);
            int sign = side == Faction.GUARDIAN ? 1 : -1;
            for (var kind : List.of("MELEE", "SIEGE")) {
                trace(side, kind, 1, Vec3.atBottomCenterOf(path.getFirst()), false, 1100);
                for (var owner : Faction.values()) for (int tier : List.of(1, 3)) {
                    var tower = LaneSystem.towerPoint(owner, Lane.MID, tier);
                    var start = new Vec3(tower.getX() + .5 - 7 * sign, MatchArena.cloudforge() ? tower.getY() : path.getFirst().getY(), tower.getZ() + .5);
                    int index = owner == side ? 2 : path.size()-2;
                    if (MatchArena.cloudforge()) index = (tier == 1 ? 4 : 1);
                    if (MatchArena.cloudforge() && owner != side) index = tier == 1 ? 8 : 10;
                    trace(side, kind, index, start, tier == 3 && owner != side, 380);
                }
            }
        }
    }

    private void trace(Faction side, String kind, int index, Vec3 start, boolean grounded, int limit) throws Exception {
        restore(unit(side, kind, start, index));
        var mob = suite.units(kind, side).getFirst();
        suite.check(mob.position().equals(start) && mob.getPosition(0).equals(start), "restore at final coordinates");
        mob.setOnGround(grounded);
        var path = LaneSystem.orderedPath(Lane.MID, side);
        var end = Vec3.atBottomCenterOf(path.get(index == 1 && (!MatchArena.cloudforge() || start.equals(Vec3.atBottomCenterOf(path.getFirst()))) ? path.size() - 1 : index));
        double peak = 0;
        int stall = 0, longest = 0, ticks = 0;
        while (mob.distanceToSqr(end) > 1.25 * 1.25 && ticks < limit) {
            Vec3 before = mob.position();
            tick(mob);
            ticks++;
            double step = mob.position().distanceTo(before);
            if (MatchArena.cloudforge()) {
                suite.check(Math.abs(mob.getY()-before.y) <= .501 && mob.getY() >= 81 && mob.getY() <= 83, "half step " + mob.position());
                step = mob.position().subtract(before).horizontalDistance();
            }
            peak = Math.max(peak, step);
            stall = step < .01 ? stall + 1 : 0;
            longest = Math.max(longest, stall);
            if (!mob.isAlive() || !MatchArena.cloudforge() && Math.abs(mob.getY() - start.y) > .001 || !level.noCollision(mob, mob.getBoundingBox()))
                throw new AssertionError("left the walkable lane at " + mob.position());
        }
        Myriad.LOGGER.info("[minion-route] {} {} start={} end={} ticks={} peak={} stall={}",
                side, kind, start, mob.position(), ticks, peak, longest);
        suite.check(mob.distanceToSqr(end) <= 1.25 * 1.25 && peak <= .280001 && longest <= 2,
                "continuous route from " + start + " to " + end);
    }

    private void obstructions() throws Exception {
        var path = LaneSystem.orderedPath(Lane.MID, Faction.GUARDIAN);
        var origin = MatchArena.cloudforge() ? path.get(4) : path.get(1).offset(9, 0, 0);
        var start = Vec3.atBottomCenterOf(origin);
        for (boolean sealed : new boolean[]{true, false}) {
            var blocks = new LinkedHashMap<BlockPos, BlockState>();
            try {
                int radius = sealed ? 14 : 1;
                for (int z = -radius; z <= radius; z++) for (int y = 0; y <= 1; y++) {
                    var pos = origin.offset(3, y, z);
                    blocks.put(pos, level.getBlockState(pos));
                    level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
                }
                restore(unit(Faction.GUARDIAN, "SIEGE", start, MatchArena.cloudforge() ? 5 : 2));
                var mob = suite.units("SIEGE", Faction.GUARDIAN).getFirst();
                for (int i = 0; i < 70; i++) {
                    var before = mob.position();
                    tick(mob);
                    if (mob.position().distanceTo(before) > .280001 || !level.noCollision(mob, mob.getBoundingBox())
                            || mob.getY() != start.y) throw new AssertionError("crossed barrier at " + mob.position());
                }
                Myriad.LOGGER.info("[minion-wall] sealed={} start={} pos={}", sealed, start, mob.position());
                if (sealed) {
                    suite.check(mob.getX() < origin.getX() + 3, "does not bypass a closed lane");
                    blocks.forEach(level::setBlockAndUpdate);
                    var before = mob.position();
                    tick(mob);
                    suite.check(mob.getX() > before.x && mob.position().distanceTo(before) <= .280001,
                            "resumes immediately at ordinary speed");
                } else suite.check(mob.getX() >= start.x + 12, "walks around a short barrier");
            } finally {
                blocks.forEach(level::setBlockAndUpdate);
            }
        }
    }

    private void combat() throws Exception {
        var path = LaneSystem.orderedPath(Lane.MID, Faction.GUARDIAN);
        var start = Vec3.atBottomCenterOf(path.get(MatchArena.cloudforge() ? 4 : 1)).add(6, 0, 0);
        restore(unit(Faction.GUARDIAN, "MELEE", start, MatchArena.cloudforge() ? 5 : 2),
                unit(Faction.DESTRUCTION, "MELEE", start.add(10, 0, 1), MatchArena.cloudforge() ? 6 : path.size() - 2));
        var blue = suite.units("MELEE", Faction.GUARDIAN).getFirst();
        var red = suite.units("MELEE", Faction.DESTRUCTION).getFirst();
        for (int i = 0; i < 30; i++) tick(blue, red);
        suite.check(blue.distanceTo(red) < 2 && LaneSystem.health(blue) < LaneSystem.maxHealth(blue)
                        && LaneSystem.health(red) < LaneSystem.maxHealth(red),
                "opposing units close and exchange real hits");
        red.discard();
        double x = blue.getX();
        for (int i = 0; i < 24; i++) tick(blue);
        suite.check(blue.getX() > x + 4, "after target loss the minion continues forward");
    }
}
