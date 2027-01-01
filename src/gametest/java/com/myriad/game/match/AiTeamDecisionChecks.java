package com.myriad.game.match;

import com.myriad.game.Faction;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPool.Role;
import com.myriad.game.ai.AiStatAssist;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.ParticipantType;
import com.myriad.game.ai.engine.AiMicroEngine;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiObservation.AllyHeroView;
import com.myriad.game.ai.engine.AiObservation.EnemyCue;
import com.myriad.game.ai.engine.AiObservation.EnemyHeroView;
import com.myriad.game.ai.engine.AiObservation.ObjectiveView;
import com.myriad.game.ai.engine.AiReactionBuffer;
import com.myriad.game.ai.engine.AiSchedulerBudget;
import com.myriad.game.ai.tactics.AiHardTrade;
import com.myriad.game.ai.tactics.AiMacroPlanner;
import com.myriad.game.ai.tactics.AiTeamCoordinator;
import com.myriad.game.ai.tactics.AiTeamCoordinator.TeamPlan;
import com.myriad.game.arena.MatchTempo;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import net.minecraft.world.phys.Vec3;

/** Sequential checks of released team information, interruption and movement after macro planning. */
final class AiTeamDecisionChecks {
    private static final long NOW = 8100;
    private static final UUID MATCH = new UUID(16, 1);
    private static final String[] HEROES = {"tianxing", "fenjue", "hanze"};
    private static final Role[] ROLES = {Role.ASSASSIN, Role.BRUISER, Role.MAGE};
    private static final Vec3 MID = point(0), BASE = point(-103);
    private static final Vec3 ISLAND = MID.add(0, 0, 26), WAVE = point(-6);
    private static final ObjectiveView TOWER = unit(5, "TOWER", Faction.DESTRUCTION, point(46));

    private AiTeamDecisionChecks() {}

    static void run(BiConsumer<Boolean, String> check) {
        long budget = AiSchedulerBudget.tickBudgetNanos();
        try {
            var shared = contactPlan(100, false, false);
            check.accept(shared.focusEnemyId() != null, "public contact still supports team focus");
            check.accept(shared.equals(contactPlan(100, false, true)),
                    "publication order cannot change the shared call");
            check.accept(shared.equals(contactPlan(14, false, false)),
                    "private enemy health cannot affect a teammate without sight");
            check.accept(!"cover_retreat".equals(pinPlan(false).focusReason())
                            && "cover_retreat".equals(pinPlan(true).focusReason()),
                    "a control icon must reach both contributors before changing shared focus");
            check.accept(contactPlan(14, true, false).equals(TeamPlan.EMPTY),
                    "a returning seat cannot accept a plan from before its first released frame");
            independentAdoption(check);
            laneAndScoutCoverage(check);
            mixedScoutHandoff(check);
            check.accept(fightGoal(-3).x > fightGoal(-71).x + 3,
                    "ready backup permits pressure while a distant teammate cannot authorize the same trade");
            check.accept(siegeGoal(-45, 105).distanceTo(TOWER.pos()) > TOWER.towerRange()
                    && siegeGoal(26, 105).distanceTo(TOWER.pos()) < TOWER.towerRange()
                    && siegeGoal(-45, 446).distanceTo(TOWER.pos()) < TOWER.towerRange(),
                    "short respawn window holds the distant seat outside tower range, long window releases it");
            interruptIslandTrip(check);
            hardExchange(check);
            bowRange(check);
        } finally {
            AiSchedulerBudget.setTickBudgetNanos(budget);
            AiTeamCoordinator.clearGlobal();
        }
    }

    private enum Situation { WAVE, QUIET, SCOUT }
    private enum Change { NONE, MAGE_FAR, MAGE_HURT, SCOUT_FAR, SCOUT_HURT, SCOUT_HUMAN }

    private static void laneAndScoutCoverage(BiConsumer<Boolean, String> check) {
        var ready = destinations(Situation.WAVE, Change.NONE);
        check.accept(ready[2].distanceTo(WAVE) < 12 && ready[0].distanceTo(ISLAND) < 10,
                "a nearby healthy mage catches the wave while a teammate goes to the crab");
        for (var change : List.of(Change.MAGE_FAR, Change.MAGE_HURT)) {
            var goals = destinations(Situation.WAVE, change);
            boolean firstStays = goals[0].distanceTo(WAVE) < 12 && goals[1].distanceTo(ISLAND) < 10;
            boolean secondStays = goals[1].distanceTo(WAVE) < 12 && goals[0].distanceTo(ISLAND) < 10;
            check.accept(firstStays || secondStays, "one ready hero takes over the wave: " + change);
        }
        var quiet = destinations(Situation.QUIET, Change.NONE);
        check.accept(quiet[2].distanceTo(ISLAND) > 10 && quiet[0].distanceTo(ISLAND) < 10,
                "do not send all three seats to an uncontested crab");
        var scout = destinations(Situation.SCOUT, Change.NONE);
        check.accept(scout[0].distanceTo(ISLAND) < 10 && scout[1].distanceTo(ISLAND) > 10,
                "a healthy nearby assassin scouts the unobserved island");
        for (var change : List.of(Change.SCOUT_FAR, Change.SCOUT_HURT, Change.SCOUT_HUMAN)) {
            var goals = destinations(Situation.SCOUT, change);
            check.accept(goals[1].distanceTo(ISLAND) < 10 && goals[2].distanceTo(ISLAND) > 10
                    && (goals[0] == null || goals[0].distanceTo(ISLAND) > 10),
                    "the bruiser replaces an unavailable scout without a duplicate trip: " + change);
        }
    }

    private static void mixedScoutHandoff(BiConsumer<Boolean, String> check) {
        var island = new AiObservation.CampView(null, "crab", "cherry_rift_crab", true, ISLAND, false, 0, 0, -1);
        var positions = List.of(point(-3), MID, point(3));
        for (var tier : AiDifficulty.values()) {
            AiTeamCoordinator.clearGlobal();
            var scout = seat(0, tier);
            var other = seat(1, tier == AiDifficulty.NORMAL ? AiDifficulty.HARD : AiDifficulty.NORMAL);
            var first = new AiMacroPlanner(null);
            var second = new AiMacroPlanner(null);
            for (int t = 0; t <= 104; ++t) {
                long now = NOW + t;
                if (t == 40) first.reset();
                // The absent ally remains a healthy marker to isolate participation from vision.
                boolean present = t >= 12 && t < 40 || t >= 80;
                if (present) {
                    var view = frame(0, now - (tier == AiDifficulty.HARD ? 4 : 6),
                            positions, List.of(), List.of(TOWER), List.of(island), 0);
                    first.observe(view, scout, now);
                    if (t % 8 == 0) first.evaluate(view, null, scout, now);
                }
                var view = frame(1, now - (other.difficulty() == AiDifficulty.HARD ? 4 : 6),
                        positions, List.of(), List.of(TOWER), List.of(island), 0);
                second.observe(view, other, now);
                if (t % 8 == 0) second.evaluate(view, null, other, now);
                if (t == 32 || t == 64 || t == 104) {
                    boolean preferred = present && tier != AiDifficulty.EASY;
                    check.accept((first.lastPlan().goal().distanceTo(ISLAND) < 10) == preferred
                                    && (second.lastPlan().goal().distanceTo(ISLAND) < 10) != preferred,
                            "only the eligible scout travels after joining, leaving or returning " + tier + " t=" + t);
                }
            }
        }
    }

    private static Vec3[] destinations(Situation situation, Change change) {
        AiTeamCoordinator.clearGlobal();
        boolean wave = situation == Situation.WAVE;
        boolean seen = situation != Situation.SCOUT;
        var camp = new AiObservation.CampView(seen ? new UUID(3, 9) : null, "crab", "cherry_rift_crab", true,
                ISLAND, seen, seen ? 71 : 0, seen ? 100 : 0, -1);
        var units = wave ? List.of(TOWER, unit(6, "MINION", Faction.DESTRUCTION, WAVE)) : List.of(TOWER);
        var positions = wave ? List.of(point(-5), point(-5).add(0, 0, 3),
                change == Change.MAGE_FAR ? point(-110) : point(-5).add(0, 0, 6))
                : List.of(change == Change.SCOUT_FAR ? point(-110) : point(-3), MID, point(3));
        int hurt = change == Change.MAGE_HURT ? 2 : change == Change.SCOUT_HURT ? 0 : -1;
        var planners = new AiMacroPlanner[3];
        var views = new AiObservation[3];
        // A human is still visible to allies, but publishes no AI order and receives no assignment.
        int first = change == Change.SCOUT_HUMAN ? 1 : 0;
        for (int i = first; i < 3; ++i) {
            planners[i] = new AiMacroPlanner(null);
            views[i] = frame(i, NOW - 4, positions, List.of(), units, List.of(camp), 0, hurt);
            planners[i].observe(views[i], seat(i), NOW - 1);
        }
        var goals = new Vec3[3];
        for (int i = first; i < 3; ++i) {
            planners[i].observe(views[i], seat(i), NOW);
            goals[i] = move(planners[i], views[i], seat(i));
        }
        return goals;
    }

    private static TeamPlan pinPlan(boolean both) {
        AiTeamCoordinator.clearGlobal();
        for (int i = 0; i < 2; i++) {
            var report = frame(i, NOW - 3, List.of(MID, point(-2), point(3)),
                    List.of(enemy(3, 7, 100, true, NOW - 3)), List.of(TOWER), List.of(), 0);
            if (i == 0 || both) {
                var allies = new ArrayList<>(report.allies());
                var pinned = allies.getLast();
                allies.set(allies.size() - 1, new AllyHeroView(pinned.id(), pinned.characterId(), pinned.role(),
                        pinned.pos(), Vec3.ZERO, 100, 100, 0, true, 0, true, false, pinned.level(), true));
                report = new AiObservation(report.tick(), report.self(), allies, report.visibleEnemies(),
                        report.objectives(), List.of(), List.of(), List.of(), List.of(), report.arena(), report.enemyCues());
            }
            new AiMacroPlanner(null).observe(report, seat(i), NOW);
        }
        return AiTeamCoordinator.planFor(contact(1, NOW - 2, 100), seat(1), NOW + 1);
    }

    private static TeamPlan contactPlan(int privateHp, boolean skew, boolean reverse) {
        AiTeamCoordinator.clearGlobal();
        var scout = new AiMacroPlanner(null);
        var receiver = new AiMacroPlanner(null);
        var direct = contact(0, NOW - (skew ? 4 : 3), privateHp);
        var marker = contact(1, NOW - 3, 100);
        if (reverse) receiver.observe(marker, seat(1), NOW);
        scout.observe(direct, seat(0), NOW);
        if (!reverse) receiver.observe(marker, seat(1), NOW);
        var next = contact(1, NOW - 2, 100);
        receiver.observe(next, seat(1), NOW + 1);
        receiver.evaluate(next, null, seat(1), NOW + 1);
        return receiver.teamPlan();
    }

    private static void independentAdoption(BiConsumer<Boolean, String> check) {
        AiTeamCoordinator.clearGlobal();
        var scout = new AiMacroPlanner(null);
        var follower = new AiMacroPlanner(null);
        for (long t = NOW; t <= NOW + 10; ++t) {
            var a = contact(0, t - 3, 100);
            var b = contact(1, t - 4, 100);
            scout.observe(a, seat(0), t);
            follower.observe(b, seat(1), t);
            if (t == NOW + 3 || t == NOW + 10) scout.evaluate(a, null, seat(0), t);
            if (t == NOW + 3) follower.evaluate(b, null, seat(1), t);
        }
        check.accept(scout.teamPlan().computedTick() > follower.teamPlan().computedTick()
                        && follower.teamPlan().focusEnemyId() != null,
                "one seat's new call cannot replace a teammate's still active plan");
        follower.reset();
        var rejoin = contact(1, NOW + 7, 100);
        follower.observe(rejoin, seat(1), NOW + 11);
        follower.evaluate(rejoin, null, seat(1), NOW + 11);
        check.accept(follower.teamPlan().equals(TeamPlan.EMPTY), "no prior-life team call on re-entry");
    }

    private static Vec3 fightGoal(double allyX) {
        var obs = frame(0, NOW - 4, List.of(MID, point(allyX), point(-72)),
                List.of(enemy(3, 9, 100, true, NOW - 4), enemy(4, 10, 100, true, NOW - 4)),
                List.of(TOWER), List.of(), 0);
        return destination(new AiMacroPlanner(null), obs);
    }

    private static Vec3 siegeGoal(double x, int respawn) {
        var escort = unit(6, "MINION", Faction.GUARDIAN, TOWER.pos().add(-5, 0, 0));
        var obs = frame(0, NOW - 4, List.of(point(x), point(-5), point(25)),
                List.of(), List.of(TOWER, escort), List.of(), respawn);
        return destination(new AiMacroPlanner(null), obs);
    }

    private static void interruptIslandTrip(BiConsumer<Boolean, String> check) {
        var planner = new AiMacroPlanner(null);
        var island = MID.add(0, 0, 100);
        var marker = new AiObservation.CampView(null, "island", "cherry_rift_crab", true, island, false, 0, 0, -1);
        var crystal = unit(7, "CRYSTAL", Faction.GUARDIAN, BASE);
        var peers = List.of(MID, point(-3), point(3));
        var trip = frame(0, NOW - 4, peers, List.of(), List.of(crystal), List.of(marker), 0);
        check.accept(destination(planner, trip).distanceTo(island) < 10,
                "a reachable 100-block V3 island still gets a scout after the public spawn time");
        var siege = unit(8, "SIEGE", Faction.DESTRUCTION, BASE.add(6, 0, 0));
        var alarm = frame(0, NOW - 3, peers, List.of(), List.of(crystal, siege), List.of(marker), 0);
        AiSchedulerBudget.setTickBudgetNanos(0);
        planner.observe(alarm, seat(0), NOW + 1);
        check.accept(planner.interrupt(alarm, NOW + 1), "local alarm interrupts even with no planning budget");
        check.accept(move(planner, alarm, seat(0)).distanceTo(BASE) < 10 && planner.isDefendingBase()
                        && planner.teamPlan().equals(TeamPlan.EMPTY),
                "a released crystal alarm retires the island goal before the next macro refresh");
    }

    private static Vec3 destination(AiMacroPlanner planner, AiObservation obs) {
        AiTeamCoordinator.clearGlobal();
        planner.observe(obs, seat(0), NOW - 1);
        planner.observe(obs, seat(0), NOW);
        return move(planner, obs, seat(0));
    }

    private static Vec3 move(AiMacroPlanner planner, AiObservation obs, MatchSeat seat) {
        long now = obs.tick() + 4;
        var memory = new AiReactionBuffer(AiDifficulty.HARD, 371);
        memory.ingest(obs, obs.tick());
        memory.flushAvailable(now);
        var plan = planner.evaluate(memory.latestAvailable(), memory, seat, now);
        return new AiMicroEngine().evaluate(obs, memory, plan.goal(), planner.isRecoveringToFountain(),
                planner.isDedicatedPveTask(), planner.isDefendingBase(), planner.isDisengaging(),
                planner.teamPlan(), now).moveGoal();
    }

    private static AiObservation exchange(long tick, int lead, boolean windup, boolean sight, double mate) {
        var e = enemy(3, 9, 95, sight, tick);
        var obs = frame(0, tick, List.of(MID, point(mate)), List.of(e), List.of(TOWER), List.of(), 0);
        var contact = new EnemyCue(e.id(), e.role(), e.pos(), 95, 100, 0, 7, true, true,
                false, false, windup, false, false, false, false, 2.25f, lead);
        return new AiObservation(tick, obs.self(), obs.allies(), obs.visibleEnemies(), obs.objectives(),
                List.of(), List.of(), List.of(), List.of(), obs.arena(), List.of(contact));
    }

    private static void hardExchange(BiConsumer<Boolean, String> check) {
        AiTeamCoordinator.clearGlobal();
        for (var tier : AiDifficulty.values()) {
            var buffer = new AiReactionBuffer(tier, 148);
            int delay = buffer.profile().maxDelayTicks();
            var first = exchange(NOW, 5, true, true, -8);
            buffer.ingest(first, NOW + delay);
            var target = buffer.trackedEnemy(first.enemyCues().getFirst().id());
            check.accept(!target.recentOpening(NOW + delay), "an active draw is not a release");
            if (tier == AiDifficulty.HARD) {
                check.accept(AiHardTrade.unsupported(first, target, NOW + delay)
                                && !AiHardTrade.unsupported(exchange(NOW, 0, true, true, -8), target, NOW + delay)
                                && !AiHardTrade.unsupported(exchange(NOW, 5, true, true, 5), target, NOW + delay),
                        "a public lead matters when the ally by our side is too far from the fight");
                check.accept(!AiHardTrade.breakOff(first, target, 9, .38f, false, NOW + delay),
                        "one burst does not force a full-health seat home");
            }
            buffer.ingest(exchange(NOW + 1, 5, false, true, -8), NOW + delay + 1);
            check.accept(target.recentOpening(NOW + delay + 1) == (tier == AiDifficulty.HARD),
                    "only hard reacts to an observed release");
            check.accept(!target.recentOpening(NOW + 20), "short opening expires without private cooldown data");
            buffer.ingest(exchange(NOW + 2, 5, true, false, -8), NOW + delay + 2);
            buffer.ingest(exchange(NOW + 3, 5, false, true, -8), NOW + delay + 3);
            check.accept(!target.recentOpening(NOW + delay + 3), "no recovery inferred across an occlusion");
            buffer.resetForNewLife();
            check.accept(buffer.trackedEnemy(target.id) == null, "no carry over across lives");
        }
    }

    private static void bowRange(BiConsumer<Boolean, String> check) {
        var self = new AiObservation.SelfState(seat(0).playerId(), Faction.GUARDIAN, "luoxia",
                Role.RANGED_DPS, MID, MID.add(0, 1.62, 0), Vec3.ZERO, 0, 0, 100, 100, 0, 100, 100, 7, 100, 0,
                true, false, null, false, false, false, false, false, false, false, false, false, false, false,
                new int[5], new int[]{1, 1, 1, 1, 1});
        for (int i = 0; i < 5; i++) {
            boolean direct = i != 2, full = i != 1;
            var tier = i == 3 ? AiDifficulty.NORMAL : AiDifficulty.HARD;
            var enemy = enemy(3, i == 4 ? 23 : 21, 88, direct, NOW);
            var cue = new EnemyCue(enemy.id(), enemy.role(), enemy.pos(), 88, 100, 0, 7, true, true,
                    false, false, false, false, false, false, false, 2.1f, i == 3 ? -1 : 0);
            var wave = unit(81, "MINION", Faction.DESTRUCTION, point(-2));
            var frame = new AiObservation(NOW, self, List.of(), List.of(enemy), List.of(TOWER, wave),
                    List.of(), List.of(), List.of(), List.of(), contact(0, NOW, 88).arena(), List.of(cue),
                    new AiObservation.OwnerHints(0, 0, false, AiObservation.TwinQ.NONE, false, full),
                    List.of(), List.of());
            var memory = new AiReactionBuffer(tier, 820);
            memory.ingest(frame, NOW + 9);
            var shot = new AiMicroEngine().evaluate(frame, memory, MID, NOW + 9);
            check.accept((i == 0) == enemy.id().equals(shot.focusEnemyId()),
                    "only the hard full-draw bow can keep this direct shot across the wave: " + i);
        }
    }

    private static AiObservation contact(int viewer, long tick, int hp) {
        return frame(viewer, tick, List.of(MID, point(-2), point(-4)),
                List.of(enemy(3, 9, hp, viewer == 0, tick)), List.of(TOWER), List.of(), 0);
    }

    private static EnemyHeroView enemy(int index, double x, int hp, boolean direct, long tick) {
        return new EnemyHeroView(new UUID(1, index), index == 3 ? "luoxia" : "chixiao",
                index == 3 ? Role.RANGED_DPS : Role.VANGUARD, point(x), Vec3.ZERO, 0, hp, 100, 0,
                false, false, null, tick, direct);
    }

    private static AiObservation frame(int viewer, long tick, List<Vec3> positions,
            List<EnemyHeroView> enemies, List<ObjectiveView> objectives,
            List<AiObservation.CampView> camps, int respawn) {
        return frame(viewer, tick, positions, enemies, objectives, camps, respawn, -1);
    }

    private static AiObservation frame(int viewer, long tick, List<Vec3> positions,
            List<EnemyHeroView> enemies, List<ObjectiveView> objectives,
            List<AiObservation.CampView> camps, int respawn, int hurt) {
        var p = positions.get(viewer);
        var self = new AiObservation.SelfState(seat(viewer).playerId(), Faction.GUARDIAN, HEROES[viewer],
                ROLES[viewer], p, p.add(0, 1.62, 0), Vec3.ZERO, 0, 0, viewer == hurt ? 39 : 100, 100, 0, 100, 100, 7, 100, 0,
                true, false, null, false, false, false, false, false, false, false, false, false, false, false,
                new int[5], new int[]{1, 1, 1, 1, 1});
        var allies = new ArrayList<AllyHeroView>(2);
        for (int i = 0; i < positions.size(); ++i) {
            if (i != viewer) allies.add(new AllyHeroView(seat(i).playerId(), HEROES[i], ROLES[i], positions.get(i),
                    Vec3.ZERO, i == hurt ? 39 : 100, 100, 0, true, 0, false, false, 7));
        }
        var cues = enemies.stream().map(e -> new EnemyCue(e.id(), e.role(), e.pos(), e.health(), 100, 0,
                7, true, true, false, false, false, false, false, false, false, 2.32f * (.45f + .55f * e.hpRatio()))).toList();
        var arena = new AiObservation.ArenaContext(tick, MatchTempo.CHERRY_V3,
                point(-124), point(124), BASE, point(103), List.of(BASE, MID, point(103)),
                false, true, false, respawn == 0 ? 3 : 0, respawn);
        return new AiObservation(tick, self, allies, enemies, objectives, camps, List.of(), List.of(), List.of(), arena, cues);
    }

    private static MatchSeat seat(int i) { return seat(i, AiDifficulty.HARD); }

    private static MatchSeat seat(int i, AiDifficulty difficulty) {
        return new MatchSeat(MATCH, i, ParticipantType.AI, new UUID(2, i), HEROES[i], HEROES[i],
                Faction.GUARDIAN, HEROES[i], difficulty, AiStatAssist.NONE);
    }

    private static Vec3 point(double x) {
        return new Vec3(x + .5, 64, .5);
    }

    private static ObjectiveView unit(int id, String kind, Faction faction, Vec3 pos) {
        return new ObjectiveView(new UUID(3, id), kind, faction, "TOWER".equals(kind) ? 1 : 0,
                pos, 100, 100, null, 16);
    }
}
