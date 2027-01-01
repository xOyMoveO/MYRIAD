package com.myriad.game.match;

import com.myriad.game.Faction;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.ai.AiStatAssist;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.ParticipantType;
import com.myriad.game.ai.engine.AiDefense;
import com.myriad.game.ai.engine.AiMicroEngine;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiReactionBuffer;
import com.myriad.game.ai.engine.AiTerritorySafety;
import com.myriad.game.ai.tactics.AiLaneEconomyChecks;
import com.myriad.game.ai.tactics.AiMacroPlanner;
import com.myriad.game.ai.tactics.AiMapOrders;
import com.myriad.game.signal.TeamSignals.MapOrder;
import com.myriad.network.payload.SignalAckRequest.Reply;
import com.myriad.game.ai.tactics.AiMacroPlanner.Directive;
import com.myriad.game.ai.tactics.AiIntent;
import com.myriad.game.ai.tactics.AiTeamCoordinator;
import com.myriad.game.ai.tactics.AiTeamCoordinator.PlayCall;
import com.myriad.game.ai.tactics.AiTeamSignalCoordinator;
import com.myriad.game.arena.MatchTempo;
import com.myriad.game.lane.VisionSystem.BrushInfo;
import com.myriad.game.signal.TeamSignalKind;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.Vec3;

/** Deterministic decision sequences using only delayed, entity-free battlefield observations. */
public final class AiStrategyChecks {
    private static final UUID SELF = new UUID(1, 1);
    private static final UUID ALLY = new UUID(1, 2);
    private static final Vec3 MID = new Vec3(0, 64, 0);
    private static final Vec3 ISLAND = MID.add(0, 0, 52);
    private static final long NOW = 4200;
    private static final List<Vec3> BENT_LANE = List.of(
            MID.add(-114, 0, 38), MID.add(-104, 0, 41), MID.add(-42, 0, 41), MID.add(-33, 0, 31),
            MID.add(-16, 0, 14), MID, MID.add(16, 0, -14), MID.add(33, 0, -31), MID.add(42, 0, -41),
            MID.add(104, 0, -41), MID.add(114, 0, -38));
    private static final List<AiObservation.AllyHeroView> ALLIES = List.of(
            ally(ALLY, "hanze", MID.add(-4, 0, 0)), ally(new UUID(1, 3), "fenjue", MID.add(-2, 0, 2)));

    private AiStrategyChecks() {}

    /** Also runs without importing a world. Delayed contact, pressure and fallback distances. */
    static void frontline(GameTestHelper h) {
        try {
            for (var difficulty : AiDifficulty.values()) {
                for (boolean pinned : new boolean[] {false, true}) {
                    var ally = new AiObservation.AllyHeroView(ALLY, "hanze", AiHeroPool.Role.MAGE,
                            MID.add(4, 0, 0), Vec3.ZERO, 100, 100, 0, true, 0, true, false, 6, pinned);
                    var frame = threatened(List.of(ally), List.of());
                    var memory = new AiReactionBuffer(difficulty, 71);
                    memory.ingest(frame, NOW);
                    memory.flushAvailable(NOW + 15);
                    var engine = new AiMicroEngine();
                    var released = memory.latestAvailable();
                    var home = frame.arena().ownFountain();
                    var act = engine.evaluate(released, memory, home, false, false, false, true, null, NOW + 15);
                    boolean cover = difficulty != AiDifficulty.EASY && pinned;
                    h.assertTrue(act.stance() == (cover ? AiMicroEngine.Stance.PEEL_ALLY : AiMicroEngine.Stance.RETREAT),
                            difficulty + " immobility can interrupt withdrawal, silence alone cannot");
                    var end = engine.evaluate(released, memory, home, false, false, false, true, null, NOW + 51);
                    h.assertTrue(end.stance() == AiMicroEngine.Stance.RETREAT, "a repeated contact cannot prolong cover");
                }
            }
            var ahead = new AiObservation.AllyHeroView(ALLY, "hanze", AiHeroPool.Role.MAGE,
                    MID.add(-44, 0, 0), Vec3.ZERO, 100, 100, 0, true, 0, false, false, 8);
            var wave = List.of(objective(1, Faction.GUARDIAN, "TOWER", 1, MID.add(-12, 0, 0)),
                    objective(2, Faction.DESTRUCTION, "MELEE", 0, MID),
                    objective(3, Faction.DESTRUCTION, "RANGED", 0, MID.add(2, 0, 0)));
            var safe = scene(MID, List.of(ahead), wave, List.of(), List.of());
            var hard = seat(AiDifficulty.HARD);
            double farm = new AiMacroPlanner(null).evaluate(safe, null, hard, NOW).goal().distanceTo(MID);
            double soak = new AiMacroPlanner(null).evaluate(threatened(List.of(ahead), wave), null, hard, NOW + 40)
                    .goal().distanceTo(MID);
            h.assertTrue(farm <= 3 && soak > farm + 3, "a trailing melee seat shares a contested wave from farther back");
            com.myriad.Myriad.LOGGER.info("[frontline-spacing] clear={} contested={}", farm, soak);
        } finally {
            AiTeamCoordinator.clearGlobal();
        }
    }

    private static AiObservation threatened(List<AiObservation.AllyHeroView> allies,
            List<AiObservation.ObjectiveView> units) {
        var obs = scene(MID, allies, units, List.of(), List.of());
        var shooter = new AiObservation.EnemyHeroView(new UUID(2, 1), "luoxia", AiHeroPool.Role.RANGED_DPS,
                MID.add(7, 0, 0), Vec3.ZERO, 0, 100, 100, 0, false, false, null, NOW);
        return new AiObservation(NOW, obs.self(), allies, List.of(shooter), units, List.of(),
                List.of(), List.of(), List.of(), obs.arena());
    }

    private static void adaptation(GameTestHelper h) {
        for (var tier : com.myriad.game.ai.AiDifficulty.values()) {
            var state = new com.myriad.game.ai.tactics.BuildAdaptation();
            state.damage(false, 300, 0);
            state.damage(false, 200, 10);
            state.evaluate(tier, 20, 0, .3f, .7f, false, false, false);
            h.assertTrue(state.armor() == 0 && state.current().name().equals("STANDARD"), "Ignore isolated hits");
            for (int n = 1; n <= 6; n++) {
                for (int tick = 0; tick < 3; tick++) state.damage(true, 200, n * 100 + tick * 12);
                state.evaluate(tier, n * 100 + 30, 3, .32f, .8f, false, false, false);
            }
            h.assertTrue(state.current().name().equals("GUARD"), "Sustained level gap");
            h.assertTrue(state.armor() == (tier == com.myriad.game.ai.AiDifficulty.EASY ? 0 : 2), "Magic pressure");
            state.evaluate(tier, 740, -3, 1, 1, false, false, true);
            h.assertTrue(state.current().name().equals("GUARD"), "Do not oscillate on one reversal");
            for (int n = 8; n < 16; n++) {
                for (int tick = 0; tick < 3; tick++) state.damage(false, 240, n * 100 + tick * 12);
                state.evaluate(tier, n * 100 + 30, -3, .95f, 1f, false, false, false);
            }
            h.assertTrue(state.current().name().equals("PRESSURE"), "Sustained lead");
            h.assertTrue(state.armor() == (tier == com.myriad.game.ai.AiDifficulty.EASY ? 0 : 1), "Physical pressure");
            for (int n = 16; n < 25; n++) state.evaluate(tier, n * 100 + 30, 0, .8f, .1f, true, true, false);
            h.assertTrue(state.current().name().equals(tier == com.myriad.game.ai.AiDifficulty.EASY
                    ? "STANDARD" : "PROTECT"), "Ally rescue priority");
        }
    }

    public static void run(GameTestHelper h) {
        adaptation(h);
        AiTeamCoordinator.clearGlobal();
        try {
            warnings(h);
            attackSignals(h);
            proposals(h);
            mapOrders(h);
            jointOrders(h);
            markedObjectives(h);
            fogAndFocus(h);
            coverRetreat(h);
            rotations(h);
            crabPace(h);
            bridgeRotation(h);
            openingCamp(h);
            openingSupport(h);
            coveredRotation(h);
            normalWingTrips(h);
            com.myriad.game.ai.engine.AiCampFootworkChecks.verify(h,
                    scene(MID, List.of(), List.of(), List.of(), List.of(), "shuo"),
                    scene(MID, List.of(), List.of(), List.of(), List.of(), "luoxia"));
            mixedWingCover(h);
            invasion(h);
            edgeRaid(h);
            laneAndCampTravel(h);
            siege(h);
            defending(h);
            pursuitAndCover(h);
            AiTeamDecisionChecks.run(h::assertTrue);
            com.myriad.game.ai.tactics.AiAllocationChecks.verify(h, scene(
                    Vec3.atBottomCenterOf(com.myriad.game.arena.CloudforgeLayout.SUPPLY.getFirst()),
                    ALLIES, List.of(), List.of(), List.of()), seat(AiDifficulty.NORMAL),
                    ALLIES.stream().map(ally -> reportingSelf(ally, Faction.GUARDIAN)).toList());
            h.succeed();
        } finally {
            AiTeamCoordinator.clearGlobal();
        }
    }

    private static void proposals(GameTestHelper h) {
        var issuer = scene(MID, ALLIES, List.of(), List.of(), List.of(), "tianxing");
        var observer = scene(MID, List.of(ally(SELF, "tianxing", MID)), List.of(), List.of(), List.of())
                .withSelf(reportingSelf(ALLIES.getFirst(), Faction.GUARDIAN));
        var peer = observer.allies().getFirst();
        var retreat = new AiMicroEngine.Decision(AiMicroEngine.Stance.RETREAT, new UUID(2, 1),
                null, MID, null, Vec3.ZERO, false, false);
        AiIntent.propose(issuer, retreat, seat(AiDifficulty.HARD), NOW + 1, false);
        h.assertTrue(AiIntent.read(observer, peer, NOW + 4) == null, "no proposal ahead of local sight");
        AiTeamCoordinator.clearGlobal();
        AiIntent.propose(issuer, retreat, seat(AiDifficulty.HARD), NOW, false);
        h.assertTrue(AiIntent.read(observer, peer, NOW + 6) != null
                && AiIntent.read(observer, peer, NOW + 16) == null, "retreat arrives then expires");
        AiIntent.propose(issuer, retreat, seat(AiDifficulty.HARD), NOW + 7, true);
        h.assertTrue(AiIntent.read(observer, peer, NOW + 8) == null, "new camp order cancels follow-up");
    }

    private static void mapOrders(GameTestHelper h) {
        var frame = scene(MID.add(-12, 0, 0), ALLIES, List.of(), List.of(), List.of());
        var gather = new MapOrder(1, 21, ALLY, 2, 1, 1, NOW+100);
        var help = new MapOrder(1, 22, ALLY, 3, 3, 1, NOW+100);
        var warning = new MapOrder(1, 23, ALLY, 5, 1, 1, NOW+100);
        var observed = new AiObservation(NOW, frame.self(), frame.allies(), List.of(), frame.objectives(),
                frame.camps(), List.of(), List.of(), List.of(), frame.arena(), List.of(), frame.ownerHints(),
                List.of(), List.of(), List.of(gather, help));
        h.assertTrue(AiMapOrders.select(observed.withSelf(frame.self()), NOW) == help
                && AiMapOrders.select(observed, NOW+100) == null, "E6 correction supersedes earlier request and expires");
        var accepted = AiMapOrders.evaluate(frame, help, NOW, false, false);
        h.assertTrue(accepted.reply() == Reply.COMING && accepted.goal().equals(MID),
                "E6 use public route anchor instead of arbitrary map coordinates");
        h.assertTrue(AiMapOrders.evaluate(frame, help, NOW, true, false).reply() == Reply.UNAVAILABLE
                && AiMapOrders.evaluate(frame, help, NOW, false, true).goal() == null,
                "E6 recovery, defense and near calls win");
        var remote = new MapOrder(1, 24, ALLY, 0, 3100, 14, NOW+100);
        h.assertTrue(AiMapOrders.evaluate(frame, remote, NOW, false, false).goal() == null
                && AiMapOrders.evaluate(frame, warning, NOW, false, false).reply() == Reply.SEEN,
                "E6 unknown location and danger cannot pull AI into combat");
        var tower = objective(5, Faction.DESTRUCTION, "TOWER", 1, MID);
        var dive = scene(MID.add(-22, 0, 0), ALLIES, List.of(tower), List.of(), List.of());
        h.assertTrue(AiMapOrders.evaluate(dive, gather, NOW, false, false).reply() == Reply.UNAVAILABLE,
                "E6 tower without escort rejected");
        var camp = new AiObservation.CampView(null, "crab", "rift", true, MID, false, 0, 0, NOW+200);
        var early = scene(MID, ALLIES, List.of(), List.of(camp), List.of());
        h.assertTrue(AiMapOrders.evaluate(early, gather, NOW, false, false).goal() == null,
                "E6 unspawned objective creates no combat target");
        var planner = new AiMacroPlanner(new AiTeamSignalCoordinator());
        var seat = seat(AiDifficulty.NORMAL);
        var inner = new AiObservation.ObjectiveView(new UUID(4, 2), "TOWER", Faction.GUARDIAN, 2,
                MID.add(-32,0,0), 8000, 8000, null, 16);
        var high = new AiObservation.ObjectiveView(new UUID(4, 3), "TOWER", Faction.GUARDIAN, 3,
                MID.add(-48,0,0), 10000, 10000, null, 16);
        var buildings = scene(MID, ALLIES, List.of(high, inner), List.of(), List.of());
        h.assertTrue(planner.evaluate(buildings, null, seat, NOW).directive() != Directive.DEFEND_BASE
                && planner.evaluate(buildings, null, seat, NOW+1).directive() != Directive.DEFEND_BASE,
                "E6 two healthy structures with different maxima cannot trigger a false alarm");
        var hit = new AiObservation.ObjectiveView(inner.id(), "TOWER", Faction.GUARDIAN, 2, inner.pos(), 7999, 8000, null, 16);
        h.assertTrue(planner.evaluate(scene(MID, ALLIES, List.of(hit, high), List.of(), List.of()), null, seat, NOW+2)
                .directive() == Directive.DEFEND_BASE, "E6 genuine damage still interrupts");
        planner.reset();
        planner.observe(observed, seat, NOW);
        h.assertTrue(planner.evaluate(observed, null, seat, NOW).directive() == Directive.FOLLOW_SIGNAL,
                "E6 elected seat accepts the delayed map call");
        planner.observe(frame, seat, NOW+1);
        h.assertTrue(planner.interrupt(frame, NOW+1), "E6 removed call interrupts the cached goal");
        planner.reset();
        AiTeamSignalCoordinator.clearGlobal();
        AiTeamCoordinator.clearGlobal();
    }

    private static void jointOrders(GameTestHelper h) {
        for (boolean signal : new boolean[]{true, false}) {
            AiTeamCoordinator.clearGlobal();
            AiTeamSignalCoordinator.clearGlobal();
            var hard = seat(AiDifficulty.HARD);
            var planner = new AiMacroPlanner(new AiTeamSignalCoordinator());
            var pos = ISLAND.add(-9, 0, 0);
            var crab = new AiObservation.CampView(new UUID(9, 2), "rift", "cherry_rift_crab", true,
                    ISLAND, true, 2000, 3000, -1);
            var approach = scene(pos, ALLIES, List.of(), List.of(crab), List.of());
            h.assertTrue(planner.evaluate(approach, null, hard, NOW).directive() == Directive.CONTEST_CRAB,
                    "Scout begins a crab contest");
            var rally = new AiObservation.SignalView(52, ALLY, TeamSignalKind.GATHER, ISLAND, 90, NOW);
            var order = new MapOrder(1, 53, ALLY, 3, 0, 52, NOW + 100);
            var frame = new AiObservation(NOW + 1, approach.self(), List.of(ally(ALLY, "shuo", ISLAND)),
                    List.of(), List.of(), List.of(crab), List.of(), List.of(), signal ? List.of(rally) : List.of(),
                    approach.arena(), List.of(), approach.ownerHints(), List.of(), List.of(), List.of(order));
            planner.observe(frame, hard, NOW + 1);
            var plan = planner.evaluate(frame, null, hard, NOW + 1);
            h.assertTrue(signal ? plan.origin() == AiMacroPlanner.Origin.NEAR_SIGNAL
                            && plan.directive() == Directive.CONTEST_CRAB && plan.reason().equals("joint_crab")
                            : plan.origin() == AiMacroPlanner.Origin.MAP_ORDER && plan.directive() == Directive.FOLLOW_SIGNAL,
                    "Only a local rally protects a joint contest from a reachable pin: " + plan);
        }
        AiTeamCoordinator.clearGlobal();
        AiTeamSignalCoordinator.clearGlobal();
    }

    private static void markedObjectives(GameTestHelper h) {
        AiTeamCoordinator.clearGlobal();
        var hard = seat(AiDifficulty.HARD);
        Vec3 point = MID.add(-8, 0, 0);
        var ping = new AiObservation.SignalView(21, ALLY, TeamSignalKind.OBJECTIVE, point, 90, NOW);
        var visible = new AiObservation.CampView(new UUID(3, 1), "camp", "cherry_dusk_fox", false,
                point, true, 400, 400, -1);
        var hidden = new AiObservation.CampView(null, "camp", "cherry_dusk_fox", false, point, false, 0, 0, -1);
        var planner = new AiMacroPlanner(new AiTeamSignalCoordinator());
        var obs = scene(MID, ALLIES, List.of(), List.of(hidden), List.of(ping));
        h.assertTrue(planner.evaluate(obs, null, hard, NOW).directive() == Directive.FOLLOW_SIGNAL,
                "a location ping in fog never authorizes attacking a camp");
        obs = scene(MID, ALLIES, List.of(), List.of(visible), List.of(ping));
        h.assertTrue(planner.evaluate(obs, null, hard, NOW + 12).directive() == Directive.CLEAR_WING_CAMP,
                "seeing the marked camp turns a location call into a clear");

        var tower = objective(11, Faction.DESTRUCTION, "TOWER", 1, MID.add(26, 2, 0));
        var escort = objective(12, Faction.GUARDIAN, "MINION", 0, MID.add(20, 0, 0));
        var siege = new AiObservation.SignalView(22, ALLY, TeamSignalKind.OBJECTIVE, tower.pos(), 90, NOW);
        var signals = new AiTeamSignalCoordinator();
        obs = scene(MID, ALLIES, List.of(tower), List.of(), List.of(siege));
        h.assertTrue(signals.evaluateIncomingSignals(obs, hard, NOW).rejectedSuicidal(),
                "objective call cannot override an unescorted defense ring");
        obs = scene(MID, ALLIES, List.of(tower, escort), List.of(), List.of(siege));
        var plan = new AiMacroPlanner(signals).evaluate(obs, null, hard, NOW + 24);
        h.assertTrue(plan.directive() == Directive.PUSH_TOWER && plan.goal().distanceTo(tower.pos()) > 2,
                "the same call with cover leads to a siege position, outside the tower body");
    }

    private static void bridgeRotation(GameTestHelper h) {
        AiTeamCoordinator.clearGlobal();
        var hard = seat(AiDifficulty.HARD);
        Vec3 island = MID.add(0, 0, 79);
        var marker = new AiObservation.CampView(null, "boss", "cherry_rift_crab", true, island, false, 0, 0, -1);
        var live = new AiObservation.CampView(new UUID(3, 2), "boss", "cherry_rift_crab", true,
                island, true, 2500, 2500, -1);
        var planner = new AiMacroPlanner(null);
        var approach = scene(MID, ALLIES, List.of(), List.of(marker), List.of());
        var early = onLane(approach, MatchTempo.CHERRY_V3, 180 * 20, 1);
        h.assertTrue(planner.evaluate(early, null, hard, NOW).directive() != Directive.CONTEST_CRAB,
                "a V3 island marker alone cannot cause a V4 three-minute contest");
        var due = onLane(approach, MatchTempo.CHERRY_V3, 235 * 20, 1);
        h.assertTrue(planner.evaluate(due, null, hard, NOW + 1100).directive() == Directive.CONTEST_CRAB,
                "hard roamer anticipates the public four-minute spawn");

        var tower = objective(13, Faction.DESTRUCTION, "TOWER", 1, MID.add(46, 2, -35));
        var escort = objective(14, Faction.GUARDIAN, "MINION", 0, MID.add(38, 0, -36));
        var team = List.of(ally(ALLY, "hanze", MID.add(31, 0, -36)), ally(new UUID(1, 3), "fenjue", MID.add(34, 0, -35)));
        var crossing = scene(MID.add(36, 0, 55), team, List.of(tower, escort), List.of(marker), List.of());
        var decision = planner.evaluate(onLane(crossing, MatchTempo.CHERRY_V3, 250 * 20, 1), null, hard, NOW + 1400);
        h.assertTrue(AiTeamCoordinator.latestFor(Faction.GUARDIAN).call() == PlayCall.WIN_SIEGE_TOWER
                && decision.directive() == Directive.CONTEST_CRAB, "local siege does not turn around a distant bridge scout");

        var wave = objective(15, Faction.DESTRUCTION, "MINION", 0, MID);
        Vec3 near = MID.add(31, 0, 66);
        var sight = scene(near, ALLIES, List.of(wave), List.of(live), List.of());
        var rally = planner.evaluate(onLane(sight, MatchTempo.CHERRY_V3, 255 * 20, 1), null, hard, NOW + 1500);
        h.assertTrue(rally.directive() == Directive.CONTEST_CRAB
                        && AiTeamCoordinator.latestFor(Faction.GUARDIAN).call() != PlayCall.TEAM_CRAB,
                "scout crosses the gap from first sight to the closer team rally radius");
        var hidden = scene(near, ALLIES, List.of(wave), List.of(marker), List.of());
        var recheck = planner.evaluate(onLane(hidden, MatchTempo.CHERRY_V3, 256 * 20, 1), null, hard, NOW + 1520);
        h.assertTrue(recheck.directive() == Directive.CONTEST_CRAB && recheck.goal().equals(rally.goal()),
                "briefly losing sight on a bridge preserves the last approach");
        var timer = new AiObservation.CampView(null, "boss", "cherry_rift_crab", true,
                island, false, 0, 0, NOW + 6300);
        var empty = scene(near, ALLIES, List.of(wave), List.of(timer), List.of());
        h.assertTrue(planner.evaluate(onLane(empty, MatchTempo.CHERRY_V3, 257 * 20, 1), null, hard,
                NOW + 1540).directive() != Directive.CONTEST_CRAB, "a witnessed kill cancels stale island memory");
    }

    private static void laneAndCampTravel(GameTestHelper h) {
        AiTeamCoordinator.clearGlobal();
        for (int sign : new int[]{1, -1}) {
            var outer = objective(16, Faction.GUARDIAN, "TOWER", 1, MID.add(-46 * sign, 2, 35 * sign));
            var high = objective(17, Faction.DESTRUCTION, "TOWER", 3, MID.add(91 * sign, 3, -35 * sign));
            var planner = new AiMacroPlanner(null);
            var obs = onLane(scene(MID, List.of(), List.of(outer, high), List.of(), List.of()),
                    MatchTempo.CHERRY_V3, NOW, sign);
            Vec3 anchor = planner.evaluate(obs, null, seat(AiDifficulty.EASY), NOW).goal();
            h.assertTrue(anchor.x * sign > 10 && anchor.z * sign < -10 && anchor.y == MID.y,
                    "after the outer tower falls the new meeting point follows the lane bend in either direction");
            var returning = scene(obs.arena().ownFountain(), List.of(), List.of(outer, high), List.of(), List.of());
            Vec3 bend = planner.evaluate(onLane(returning, MatchTempo.CHERRY_V3, NOW, sign),
                    null, seat(AiDifficulty.EASY), NOW + 10).goal();
            h.assertTrue(bend.x * sign < -40 && bend.z * sign > 38,
                    "the first leg back from fountain follows the open side of the raised structures");
        }
        var walker = new AiObservation.CampView(null, "industry", "cherry_heavy_walker", false,
                MID.add(-100, 0, 72), false, 0, 0, -1);
        var near = scene(MID.add(-70, 0, 41), ALLIES, List.of(), List.of(walker), List.of());
        var rich = onLane(near, MatchTempo.CHERRY_V3, NOW, 1);
        var fast = onLane(near, MatchTempo.CHERRY_V4, NOW, 1);
        h.assertTrue(pickCamp(rich, 4) == walker && pickCamp(rich, 3) == null && pickCamp(fast, 4) == null,
                "mature roamer can scout a medium camp between slower waves with higher jungle income");
        var garden = new AiObservation.CampView(null, "garden", "cherry_jade_beast", false,
                MID.add(-100, 0, -58), false, 0, 0, -1);
        var far = scene(MID.add(-100, 0, -15), ALLIES, List.of(), List.of(garden), List.of());
        h.assertTrue(pickCamp(onLane(far, MatchTempo.CHERRY_V3, NOW, 1), 6) == null,
                "the same outbound distance is too costly if the return to lane is much longer");
    }

    private static AiObservation.CampView pickCamp(AiObservation obs, int level) {
        return obs.camps().stream().filter(c -> AiTeamCoordinator.canScoutCamp(obs, c, obs.self().pos(), level))
                .findFirst().orElse(null);
    }

    private static AiObservation onLane(AiObservation frame, MatchTempo tempo, long age, int sign) {
        var arena = new AiObservation.ArenaContext(age, tempo,
                MID.add(-138 * sign, 0, 35 * sign), MID.add(138 * sign, 0, -35 * sign),
                MID.add(-123 * sign, 4, 35 * sign), MID.add(123 * sign, 4, -35 * sign),
                BENT_LANE.stream().map(p -> p.multiply(sign, 1, sign)).toList(), false, false, false, 3, 0);
        return new AiObservation(frame.tick(), frame.self(), frame.allies(), frame.visibleEnemies(), frame.objectives(),
                frame.camps(), frame.visibleBarriers(), frame.visibleHazards(), frame.teamSignals(), arena);
    }

    private static void attackSignals(GameTestHelper h) {
        var near = new AiObservation.SignalView(31, ALLY, TeamSignalKind.ATTACK, MID.add(14, 0, 0), 70, NOW);
        var later = new AiObservation.SignalView(32, ALLY, TeamSignalKind.ATTACK, MID.add(24, 0, 0), 70, NOW);
        var far = new AiObservation.SignalView(33, ALLY, TeamSignalKind.ATTACK, MID.add(76, 0, 0), 100, NOW);
        var distant = scene(MID, ALLIES, List.of(), List.of(), List.of(far));
        var overlap = scene(MID, ALLIES, List.of(), List.of(), List.of(near, later));
        var ranged = scene(MID, ALLIES, List.of(), List.of(), List.of(later), "hanze");
        var inRange = scene(MID.add(16, 0, 0), ALLIES, List.of(), List.of(), List.of(later), "hanze");
        for (AiDifficulty d : AiDifficulty.values()) {
            var seat = seat(d);
            var signals = new AiTeamSignalCoordinator();
            var planner = new AiMacroPlanner(signals);
            var ignored = signals.evaluateIncomingSignals(distant, seat, NOW);
            h.assertTrue(!ignored.follow() && ignored.replyKind() == null
                            && planner.evaluate(distant, null, seat, NOW).directive() != Directive.FOLLOW_SIGNAL,
                    d + " ignores an attack too distant to join without warning the caller");
            var plan = planner.evaluate(overlap, null, seat, NOW + 10);
            h.assertTrue(plan.directive() == Directive.FOLLOW_SIGNAL && near.position().equals(plan.goal()),
                    d + " a newer unreachable attack within the merge radius preserves the nearby call");
            h.assertTrue(signals.evaluateIncomingSignals(ranged, seat, NOW + 10).follow()
                            && !signals.evaluateIncomingSignals(ranged, seat, NOW + 30).follow(),
                    d + " ranged contribution fits the early window but not the shortened delayed window");
            h.assertTrue(signals.evaluateIncomingSignals(inRange, seat, NOW + 69).follow()
                            && !signals.evaluateIncomingSignals(inRange, seat, NOW + 70).follow(),
                    d + " already in range can answer until the attack expires");
        }
    }

    private static void warnings(GameTestHelper h) {
        var signals = new AiTeamSignalCoordinator();
        var planner = new AiMacroPlanner(signals);
        var seat = seat(AiDifficulty.NORMAL);
        Vec3 warning = MID.add(6, 0, 0);
        for (var kind : List.of(TeamSignalKind.DANGER, TeamSignalKind.RETREAT, TeamSignalKind.MISSING)) {
            var ping = new AiObservation.SignalView(kind.ordinal(), ALLY, kind, warning, 90, NOW);
            var obs = scene(MID, List.of(), List.of(), List.of(), List.of(ping));
            var plan = planner.evaluate(obs, null, seat, NOW);
            h.assertTrue(planner.isDisengaging() && plan.directive() == Directive.FOLLOW_SIGNAL
                    && plan.goal().distanceToSqr(warning) > MID.distanceToSqr(warning), kind + " increases separation");
            var moving = scene(MID.add(-2, 0, 0), List.of(), List.of(), List.of(), List.of(ping));
            h.assertTrue(planner.evaluate(moving, null, seat, NOW + 8).goal().equals(plan.goal()),
                    "one warning does not move the retreat goal every poll");
            planner.evaluate(obs, null, seat, NOW + 91);
            h.assertTrue(!planner.isDisengaging(), "expired warning releases disengage");
        }
        var old = new AiObservation.SignalView(17, ALLY, TeamSignalKind.HELP, MID, 90, NOW);
        var fresh = new AiObservation.SignalView(18, ALLY, TeamSignalKind.HELP, warning, 90, NOW);
        var obs = scene(MID, ALLIES, List.of(), List.of(), List.of(old, fresh));
        h.assertTrue(signals.evaluateIncomingSignals(obs, seat, NOW).targetPos().equals(warning),
                "newer help ping replaces nearer outdated one");
    }

    private static void fogAndFocus(GameTestHelper h) {
        var hard = seat(AiDifficulty.HARD);
        var obs = scene(MID, ALLIES, List.of(), List.of(), List.of());
        var plan = AiTeamCoordinator.planFor(obs, hard, NOW);
        h.assertTrue(!plan.shouldCommitAllIn() && Math.abs(plan.teamPowerAdvantage() - 1.0) < 0.01,
                "three missing opponents are not a free all-in");
        var hidden = cue(1, MID.add(-8, 0, 0), false, 10);
        var unseen = AiStrategyChecks.withCues(obs, hidden);
        plan = AiTeamCoordinator.planFor(unseen, hard, NOW + 10);
        h.assertTrue(plan.focusEnemyId() == null && plan.call() == PlayCall.STANDARD_LANE,
                "hidden opponent cannot create a collapse or focus call");

        var left = cue(1, MID.add(9, 0, 0), true, 90);
        var right = cue(2, MID.add(10, 0, 0), true, 90);
        var visible = AiStrategyChecks.withCues(obs, left, right);
        plan = AiTeamCoordinator.planFor(visible, hard, NOW + 20);
        h.assertTrue(left.id().equals(plan.focusEnemyId()), "nearer enemy selected");
        right = cue(2, MID.add(8, 0, 0), true, 90);
        visible = AiStrategyChecks.withCues(obs, left, right);
        plan = AiTeamCoordinator.planFor(visible, hard, NOW + 30);
        h.assertTrue(left.id().equals(plan.focusEnemyId()), "one-block crossover does not drop team focus");
        right = cue(2, MID.add(8, 0, 0), true, 18);
        visible = AiStrategyChecks.withCues(obs, left, right);
        plan = AiTeamCoordinator.planFor(visible, hard, NOW + 40);
        h.assertTrue(right.id().equals(plan.focusEnemyId()), "kill opportunity interrupts previous focus");
        h.assertTrue(AiTeamCoordinator.planFor(visible, seat(AiDifficulty.EASY), NOW + 40).focusEnemyId() == null,
                "easy seats do not share a focus call");
    }

    private static void coverRetreat(GameTestHelper h) {
        var bait = cue(1, MID.add(-6, 0, 0), true, 95);
        var close = new AiObservation.EnemyCue(new UUID(2, 2), AiHeroPool.Role.BRUISER, MID.add(4.5, 0, 0),
                100, 100, 0, 6, true, true, false, false, false, false, false, false, false, 2.1f);
        var behind = cue(3, MID.add(9, 0, 0), true, 98);
        var homeward = new Vec3(-.2, 0, 0);
        var runner = new AiObservation.AllyHeroView(ALLY, "fenjue", AiHeroPool.Role.BRUISER,
                MID.add(1, 0, 0), homeward, 23, 100, 0, true, 0, false, false, 6);
        var low = scene(MID, List.of(runner, ALLIES.getLast()), List.of(), List.of(), List.of());
        AiTeamCoordinator.clearGlobal();
        var contact = withCues(low, bait, close);
        var early = withCues(low, bait, behind);
        h.assertTrue(AiTeamCoordinator.planFor(contact, seat(AiDifficulty.EASY), NOW).focusEnemyId() == null,
                "easy still relies on individual peel rather than a team call");
        var plan = AiTeamCoordinator.planFor(contact, seat(AiDifficulty.NORMAL), NOW);
        h.assertTrue(close.id().equals(plan.focusEnemyId()) && !plan.shouldCommitAllIn() && plan.flankerId() == null,
                "cover a pressured bruiser instead of splitting to chase the exposed mage");
        plan = AiTeamCoordinator.planFor(early, seat(AiDifficulty.NORMAL), NOW + 40);
        h.assertTrue(bait.id().equals(plan.focusEnemyId()), "normal waits for close pressure");
        plan = AiTeamCoordinator.planFor(early, seat(AiDifficulty.HARD), NOW + 40);
        h.assertTrue(behind.id().equals(plan.focusEnemyId()) && !plan.shouldCommitAllIn(),
                "hard recognises a pursuer behind a teammate running home");

        var braced = new AiObservation.AllyHeroView(ALLY, "cendu", AiHeroPool.Role.VANGUARD,
                runner.pos(), homeward, 23, 100, 55, true, 0, false, false, 6);
        var stable = withCues(scene(MID, List.of(braced), List.of(), List.of(), List.of()), bait, close);
        plan = AiTeamCoordinator.planFor(stable, seat(AiDifficulty.HARD), NOW + 80);
        h.assertTrue(bait.id().equals(plan.focusEnemyId()), "a large shield removes emergency cover priority");
        var distant = withCues(scene(MID.add(-25, 0, 0), List.of(runner), List.of(), List.of(), List.of()), bait, close);
        plan = AiTeamCoordinator.planFor(distant, seat(AiDifficulty.HARD), NOW + 120);
        h.assertTrue(bait.id().equals(plan.focusEnemyId()), "do not call for an interception nobody can reach");
        AiTeamCoordinator.clearGlobal();
    }

    private static void crabPace(GameTestHelper h) {
        for (var tier : AiDifficulty.values()) {
            for (int distance : new int[]{9, 29}) for (boolean burning : new boolean[]{true, false}) {
                AiTeamCoordinator.clearGlobal();
                var planner = new AiMacroPlanner(null);
                var seat = seat(tier);
                var location = ISLAND.add(-distance, 0, 0);
                for (int i = 0; i <= 3; i++) {
                    long tick = NOW + 12L * i;
                    float hp = 1200 + (3 - i) * (burning ? 540 : 12);
                    var crab = new AiObservation.CampView(new UUID(9, 2), "rift", "cherry_rift_crab", true,
                            ISLAND, true, hp, 3000, -1);
                    var local = scene(location, ALLIES, List.of(), List.of(crab), List.of());
                    var frame = new AiObservation(tick, local.self(), local.allies(), List.of(), List.of(),
                            local.camps(), List.of(), List.of(), List.of(), local.arena());
                    var plan = planner.evaluate(frame, null, seat, tick + 4);
                    boolean tooLate = burning && distance == 29 && tier != AiDifficulty.EASY && i >= 2;
                    h.assertTrue((plan.directive() == Directive.CONTEST_CRAB) != tooLate,
                            "crab arrival " + tier + " fast=" + burning + " distance=" + distance + " sample=" + i + " plan=" + plan);
                }
            }
        }
        AiTeamCoordinator.clearGlobal();
    }

    private static void rotations(GameTestHelper h) {
        AiTeamCoordinator.clearGlobal();
        var hard = seat(AiDifficulty.HARD);
        var normal = seat(AiDifficulty.NORMAL);
        var timed = new AiObservation.CampView(null, "rift", "cherry_rift_crab", true, ISLAND,
                false, 0, 0, NOW + 120);
        var obs = scene(MID, ALLIES, List.of(), List.of(timed), List.of());
        var planner = new AiMacroPlanner(null);
        h.assertTrue(planner.evaluate(obs, null, hard, NOW).directive() == Directive.CONTEST_CRAB,
                "hard roamer uses the public timer to arrive before spawn");
        h.assertTrue(new AiMacroPlanner(null).evaluate(obs, null, normal, NOW).directive() != Directive.CONTEST_CRAB,
                "normal roamer waits until spawn");
        var unknown = new AiObservation.CampView(null, "rift", "cherry_rift_crab", true, ISLAND,
                false, 0, 0, -1);
        obs = scene(MID, ALLIES, List.of(), List.of(unknown), List.of());
        h.assertTrue(planner.evaluate(obs, null, hard, NOW + 130).directive() == Directive.CONTEST_CRAB,
                "timer expiry in fog does not invalidate scout rotation");
        var crab = new AiObservation.CampView(new UUID(3, 1), "rift", "cherry_rift_crab", true,
                ISLAND, true, 1800, 3000, -1);
        obs = scene(ISLAND.add(-4, 0, -6), ALLIES, List.of(), List.of(crab), List.of());
        var closing = planner.evaluate(obs, null, hard, NOW + 160);
        h.assertTrue(AiTeamCoordinator.latestFor(Faction.GUARDIAN).call() == PlayCall.TEAM_CRAB,
                "our own crab damage is not mistaken for an enemy steal");
        obs = scene(closing.goal(), ALLIES, List.of(), List.of(crab), List.of());
        h.assertTrue(planner.evaluate(obs, null, hard, NOW + 170).goal().equals(closing.goal()),
                "reaching the shell does not trigger endless circling");
        h.assertTrue(planner.evaluate(obs, null, hard, NOW + 490).directive() != Directive.CONTEST_CRAB
                && planner.evaluate(obs, null, hard, NOW + 500).directive() != Directive.CONTEST_CRAB,
                "stalled island trip has a cooldown before retry");

        planner.reset();
        var camp = new AiObservation.CampView(new UUID(3, 2), "wing", "cherry_dusk_fox", false,
                MID.add(-8, 0, 20), true, 1000, 1000, -1);
        obs = scene(MID, ALLIES, List.of(), List.of(camp), List.of());
        h.assertTrue(planner.evaluate(obs, null, hard, NOW + 520).directive() == Directive.CLEAR_WING_CAMP,
                "healthy roamer can take a short safe trip");
        h.assertTrue(planner.evaluate(obs, null, hard, NOW + 1500).directive() != Directive.CLEAR_WING_CAMP
                && planner.evaluate(obs, null, hard, NOW + 1510).directive() != Directive.CLEAR_WING_CAMP,
                "timed-out camp is not reissued in the same or following decision");
    }

    private static void coveredRotation(GameTestHelper h) {
        var from = MID.add(-60, 0, 41);
        var front = MID.add(-43, 0, 41);
        var site = MID.add(-71, 0, 76);
        var team = List.of(ally(ALLY, "hanze", front), ally(new UUID(1, 3), "qingluo", front.add(-4, 0, 0)));
        var wave = List.of(objective(12, Faction.GUARDIAN, "TOWER", 1, MID.add(-46, 2, 35)),
                objective(13, Faction.DESTRUCTION, "MELEE", 0, front),
                objective(14, Faction.DESTRUCTION, "RANGED", 0, front.add(3, 0, 0)));
        var scout = new AiObservation.CampView(new UUID(4, 15), "near", "cherry_scout_bot", false,
                site, true, 450, 450, -1);
        var pair = new AiObservation.CampView(new UUID(4, 16), "pair", "cherry_scout_bot", false,
                site.add(-7, 0, 3), true, 450, 450, -1);
        var camps = List.of(scout, pair);
        var quiet = onLane(scene(from, team, wave, camps, List.of()), MatchTempo.CHERRY_V3, NOW, 1);
        var back = List.of(ally(ALLY, "hanze", MID.add(-115, 0, 38)),
                ally(new UUID(1, 3), "qingluo", MID.add(-110, 0, 40)));
        var empty = onLane(scene(from, back, wave, camps, List.of()), MatchTempo.CHERRY_V3, NOW, 1);
        for (AiDifficulty tier : List.of(AiDifficulty.NORMAL, AiDifficulty.HARD)) {
            AiTeamCoordinator.clearGlobal();
            var planner = new AiMacroPlanner(null);
            var seat = seat(tier);
            h.assertTrue(planner.evaluate(quiet, null, seat, NOW).directive() == Directive.CLEAR_WING_CAMP,
                    tier + " can rotate for paired scouts when teammates cover a light wave");
            var fight = withCues(quiet, cue(3, front, true, 100), cue(4, front.add(2, 0, 2), true, 100));
            h.assertTrue(planner.evaluate(fight, null, seat, NOW + 20).directive() != Directive.CLEAR_WING_CAMP,
                    tier + " cancels the trip when both defenders come under pressure");
            AiTeamCoordinator.clearGlobal();
            var solo = new AiMacroPlanner(null);
            solo.observe(empty, seat, NOW); // Other two seats are human and out of reach.
            h.assertTrue(solo.evaluate(empty, null, seat, NOW + 1).directive() == Directive.HOLD_MID_LANE
                    && solo.teamPlan().junglerId() == null, tier + " lone defender stays when no teammate covers the tower");
            AiTeamCoordinator.clearGlobal();
            var travelling = List.of(team.getFirst(), ally(new UUID(1, 3), "qingluo", MID.add(-57, 0, 60)));
            var reserved = onLane(scene(from, travelling, wave, camps, List.of()), MatchTempo.CHERRY_V3, NOW, 1);
            var second = new AiMacroPlanner(null);
            second.observe(reserved, seat, NOW);
            h.assertTrue(second.evaluate(reserved, null, seat, NOW + 1).directive() != Directive.CLEAR_WING_CAMP,
                    tier + " do not send a second player after an ally approaching the same side camps");
            AiTeamCoordinator.clearGlobal();
            var danger = withCues(quiet, cue(3, site, true, 100));
            h.assertTrue(AiTeamCoordinator.planFor(danger, seat, NOW + 20).junglerId() == null,
                    tier + " visible contest at the camp is not free income");
            var waiting = new AiObservation.CampView(null, "near", "cherry_scout_bot", false, site, false, 0, 0, NOW + 900);
            var hidden = new AiObservation.CampView(null, "near", "cherry_scout_bot", false, site, false, 0, 0, -1);
            var timer = onLane(scene(from, team, wave, List.of(waiting), List.of()), MatchTempo.CHERRY_V3, NOW, 1);
            var fog = onLane(scene(from, team, wave, List.of(hidden), List.of()), MatchTempo.CHERRY_V3, NOW, 1);
            h.assertTrue(AiTeamCoordinator.planFor(timer, seat, NOW + 40).junglerId() == null
                    && AiTeamCoordinator.planFor(fog, seat, NOW + 80).junglerId() == null,
                    tier + " remember the observed respawn even after the countdown goes out of sight");
        }
        AiTeamCoordinator.clearGlobal();
    }

    private static AiObservation wingScene(Vec3 from, List<AiObservation.AllyHeroView> team,
            List<AiObservation.ObjectiveView> wave, AiObservation.CampView camp, AiObservation.EnemyCue... enemies) {
        var frame = onLane(scene(from, team, wave, List.of(camp), List.of()), MatchTempo.CHERRY_V3, NOW, 1);
        var brush = new BrushInfo("fork", new BlockPos(-54, 64, 5), new BlockPos(-50, 66, 7));
        return new AiObservation(NOW, frame.self(), team, List.of(), wave, frame.camps(), List.of(), List.of(),
                List.of(), frame.arena(), List.of(enemies), AiObservation.OwnerHints.NONE, List.of(), List.of(),
                List.of(), List.of(), List.of(), new AiObservation.Scouting(List.of(brush), List.of(), List.of()));
    }

    private static void normalWingTrips(GameTestHelper h) {
        var seat = seat(AiDifficulty.NORMAL);
        var from = MID.add(-100, 0, 41);
        var site = MID.add(-100, 0, -58);
        var garden = new AiObservation.CampView(null, "garden", "cherry_jade_beast", false, site, false, 0, 0, -1);
        var covered = wingScene(from, ALLIES, List.of(), garden);
        var special = wingScene(from, ALLIES, List.of(
                objective(81, Faction.DESTRUCTION, "SIEGE", 0, MID),
                objective(82, Faction.DESTRUCTION, "MAGIC", 0, MID)), garden);
        AiLaneEconomyChecks.verify(h, onLane(covered, MatchTempo.CHERRY_V3, 35 * 20, 1),
                onLane(covered, MatchTempo.CHERRY_V3, 600 * 20, 1),
                onLane(special, MatchTempo.CHERRY_V3, 600 * 20, 1));
        var planner = new AiMacroPlanner(null);
        AiTeamCoordinator.clearGlobal();
        planner.observe(covered, seat, NOW);
        var scout = planner.evaluate(covered, null, seat, NOW + 1);
        h.assertTrue(scout.directive() == Directive.CLEAR_WING_CAMP && site.equals(scout.goal()),
                "a normal AI with two human lane holders may inspect the distant medium grove marker");
        AiTeamCoordinator.clearGlobal();
        var contest = wingScene(from, ALLIES, List.of(), garden, cue(5, MID.add(3, 0, 1), true, 100));
        h.assertTrue(AiTeamCoordinator.planFor(contest, seat, NOW).junglerId() == null,
                "a fight on the lane rules out a long trip");

        AiTeamCoordinator.clearGlobal();
        var trailing = List.of(ALLIES.getFirst(), ally(new UUID(1, 3), "qingluo", MID.add(-33, 0, 31)));
        var hare = new AiObservation.CampView(null, "hare", "cherry_frost_hare", false,
                MID.add(-46, 0, -23), false, 0, 0, -1);
        var shortCamp = new AiObservation.CampView(new UUID(4, 17), "relief", "cherry_frost_hare", false,
                MID.add(-46, 0, -23), true, 180, 450, -1);
        var holder = List.of(ALLIES.getFirst());
        var reliefStart = MID.add(-22, 0, 13);
        var unopposed = raidFrame(reliefStart, holder, List.of(), shortCamp, List.of(), 400, 0);
        var replacement = new AiMacroPlanner(null);
        replacement.observe(unopposed, seat, NOW);
        h.assertTrue(replacement.evaluate(unopposed, null, seat, NOW + 1).directive() == Directive.CLEAR_WING_CAMP,
                "a lane holder frees a replacement after a death in an uncontested window");
        AiTeamCoordinator.clearGlobal();
        var unsafeRelief = raidFrame(reliefStart, holder, List.of(), shortCamp, List.of(cue(2, MID, true, 100)), 0, 3);
        h.assertTrue(AiTeamCoordinator.planFor(unsafeRelief, seat, NOW).junglerId() == null,
                "a lone holder under pressure cannot release the replacement");
        AiTeamCoordinator.clearGlobal();
        var ordered = AiTeamCoordinator.planFor(covered, seat, NOW);
        h.assertTrue(SELF.equals(ordered.junglerId()), "the closest seat leaves for the distant grove");
        // Seventeen blocks from lane, still over 32 from either camp. A new,
        // closer target for another ally must not open a second solo rotation.
        var halfway = wingScene(MID.add(-100, 0, 24), ALLIES, List.of(), hare);
        var handoff = AiTeamCoordinator.planFor(halfway, seat, NOW + 12);
        h.assertTrue(handoff.junglerId() == null || SELF.equals(handoff.junglerId()),
                "the first departure still occupies the spare seat on an exposed crossing");
        AiTeamCoordinator.clearGlobal();
        var wave = List.of(objective(71, Faction.DESTRUCTION, "MELEE", 0, MID.add(-4, 0, 4)));
        var quiet = wingScene(MID.add(-48, 0, 41), trailing, wave, hare);
        var normal = new AiMacroPlanner(null);
        normal.observe(quiet, seat, NOW);
        h.assertTrue(normal.evaluate(quiet, null, seat, NOW + 1).directive() == Directive.CLEAR_WING_CAMP,
                "a safe pair can cover a quiet wave from two depths while the normal seat scouts the garden");
        var pressed = wingScene(quiet.self().pos(), trailing, wave, hare, cue(8, MID, true, 100));
        AiTeamCoordinator.clearGlobal();
        var threatened = new AiMacroPlanner(null);
        threatened.observe(pressed, seat, NOW);
        h.assertTrue(threatened.evaluate(pressed, null, seat, NOW + 1).directive() != Directive.CLEAR_WING_CAMP,
                "one distant teammate does not count as backup in an active lane fight");

        var scouts = MID.add(-67, 0, 75);
        UUID id = new UUID(6, 21);
        var near = new AiObservation.CampView(id, "scouts", "cherry_scout_bot", false, scouts, true, 1000, 1000, -1);
        var wounded = new AiObservation.CampView(id, "scouts", "cherry_scout_bot", false, scouts, true, 380, 1000, -1);
        var hurt = new AiObservation.AllyHeroView(ALLY, "hanze", AiHeroPool.roleOfId("hanze"), MID, Vec3.ZERO,
                46, 100, 0, true, 0, false, false, 6);
        var holders = List.of(hurt, ALLIES.getLast());
        var weak = wingScene(scouts, holders, List.of(), wounded);
        var start = wingScene(MID.add(-66, 0, 41), ALLIES, List.of(), near);
        for (boolean invaded : List.of(false, true)) {
            AiTeamCoordinator.clearGlobal();
            var trip = new AiMacroPlanner(null);
            h.assertTrue(trip.evaluate(start, null, seat, NOW).directive() == Directive.CLEAR_WING_CAMP,
                    "start a covered normal rotation");
            h.assertTrue("finish_visible_camp".equals(trip.evaluate(weak, null, seat, NOW + 130).reason()),
                    "a distant ally's temporary low health allows a short finish only at an injured visible monster");
            if (invaded) {
                var danger = wingScene(scouts, holders, List.of(), wounded, cue(7, scouts.add(5, 0, 0), true, 100));
                h.assertTrue(trip.evaluate(danger, null, seat, NOW + 140).directive() != Directive.CLEAR_WING_CAMP,
                        "a nearby opponent cancels even a low-health camp finish");
            } else {
                h.assertTrue(trip.evaluate(weak, null, seat, NOW + 251).directive() != Directive.CLEAR_WING_CAMP,
                        "repeated decisions do not extend the six-second finish");
            }
        }
        AiTeamCoordinator.clearGlobal();
        h.assertTrue(AiTeamCoordinator.planFor(weak, seat, NOW).junglerId() == null,
                "limited finishing permission does not allow a new trip");
    }

    /** Mirror the two normal AI seats of a solo lobby. Only the bots publish reports;
     * the human is a visible ally, never a candidate for a movement order. */
    private static void mixedWingCover(GameTestHelper h) {
        var origin = new Vec3(.5, 81, .5);
        for (int sign : new int[]{1, -1}) {
            var faction = sign == 1 ? Faction.GUARDIAN : Faction.DESTRUCTION;
            var enemy = sign == 1 ? Faction.DESTRUCTION : Faction.GUARDIAN;
            var match = new UUID(12, sign);
            var human = new MatchSeat(match, 0, ParticipantType.HUMAN, new UUID(1, 0), "human", "human",
                    faction, "yingxiao", null, AiStatAssist.NONE);
            var seats = List.of(
                    new MatchSeat(match, 1, ParticipantType.AI, ALLY, "mage", "mage", faction,
                            "hanze", AiDifficulty.NORMAL, AiStatAssist.NONE),
                    new MatchSeat(match, 2, ParticipantType.AI, SELF, "fighter", "fighter", faction,
                            "fenjue", AiDifficulty.NORMAL, AiStatAssist.NONE));
            var bots = List.of(ally(ALLY, "hanze", origin.add(-48 * sign, 0, 41 * sign)),
                    ally(SELF, "fenjue", origin.add(-67 * sign, 0, 41 * sign)));
            var lane = BENT_LANE.stream().map(p -> origin.add(p.x * sign, 0, p.z * sign)).toList();
            var wave = List.of(objective(85, enemy, "MELEE", 0, origin.add(-57 * sign, 0, 41 * sign)));
            var scout = origin.add(-67 * sign, 0, 75 * sign);
            var crab = origin.add(29, 0, 46);
            var camps = List.of(new AiObservation.CampView(null, "scout", "cherry_scout_bot", false, scout,
                            false, 0, 0, -1),
                    new AiObservation.CampView(null, "crab", "cherry_rift_crab", true, crab, false, 0, 0, -1));
            var fork = BlockPos.containing(origin.add(-68 * sign, 0, 62 * sign));
            var brush = new BrushInfo("fork", fork.offset(-2, 0, -1), fork.offset(2, 2, 1));
            var scouting = new AiObservation.Scouting(List.of(brush), List.of(), List.of());
            for (var occupied : List.of(origin.add(-56 * sign, 0, 61 * sign), crab)) {
                AiTeamCoordinator.clearGlobal();
                var planners = List.of(new AiMacroPlanner(null), new AiMacroPlanner(null));
                var memories = List.of(new AiReactionBuffer(AiDifficulty.NORMAL, 71),
                        new AiReactionBuffer(AiDifficulty.NORMAL, 97));
                for (int tick = 0; tick <= 48; tick++) {
                    // The island is still unscouted after the public spawn time.
                    long now = 300 * 20L + tick;
                    // Both mirrored shoulder tiles are clear on the released map.
                    // 12 and 15 off lane are still over 18 from the camp. The next
                    // position is either within 18 of it or on the actual island.
                    Vec3 at = tick <= 16 ? origin.add(-52 * sign, 0, 53 * sign)
                            : tick <= 32 ? origin.add(-52 * sign, 0, 56 * sign) : occupied;
                    var holder = ally(human.playerId(), human.lockedCharacterId(), at);
                    var arena = new AiObservation.ArenaContext(now, MatchTempo.CHERRY_V3,
                            origin.add(-138 * sign, 0, 35 * sign), origin.add(138 * sign, 0, -35 * sign),
                            origin.add(-123 * sign, 4, 35 * sign), origin.add(123 * sign, 4, -35 * sign),
                            lane, false, false, false, 3, 0);
                    for (int i = 0; i < seats.size(); i++) {
                        var raw = new AiObservation(now, reportingSelf(bots.get(i), faction),
                                List.of(bots.get(1 - i), holder), List.of(), wave, camps, List.of(), List.of(), List.of(),
                                arena, List.of(), AiObservation.OwnerHints.NONE, List.of(), List.of(), List.of(),
                                List.of(), List.of(), scouting);
                        var memory = memories.get(i);
                        memory.ingest(raw, now);
                        var delayed = memory.latestAvailable();
                        if (delayed != null) planners.get(i).observe(delayed, seats.get(i), now);
                    }
                    if (tick != 16 && tick != 32 && tick != 35 && tick != 48) continue;
                    boolean spare = tick < 48;
                    int departures = 0;
                    for (int i = 0; i < seats.size(); i++) {
                        var memory = memories.get(i);
                        var delayed = memory.latestAvailable();
                        h.assertTrue(delayed != null && delayed.tick() < now
                                        && delayed.allies().getLast().pos().equals(occupied) == !spare,
                                "the new human position must cross the reaction buffer first");
                        var planner = planners.get(i);
                        var plan = planner.evaluate(delayed, memory, seats.get(i), now);
                        var order = planner.teamPlan();
                        h.assertTrue(order.computedTick() >= NOW && (spare ? SELF.equals(order.junglerId())
                                        : order.junglerId() == null),
                                faction + " both bots receive the same solo-lobby assignment at " + tick);
                        if (spare) h.assertTrue(plan.directive() != Directive.CONTEST_CRAB,
                                "an unknown distant crab does not open a second departure");
                        if (plan.directive() == Directive.CLEAR_WING_CAMP) {
                            departures++;
                            h.assertTrue(i == 1 && scout.equals(order.junglerCampPos()),
                                    "only Fenjue visits the scout camp");
                            if (tick == 16) h.assertTrue(scout.equals(plan.goal()), "start toward the assigned camp");
                            else h.assertTrue(Vec3.atBottomCenterOf(fork).equals(plan.goal())
                                            && "check_brush_entrance".equals(plan.reason()),
                                    "the same trip checks the blind junction on approach");
                        }
                    }
                    h.assertTrue(departures == (spare ? 1 : 0),
                            faction + " lane cover permits one departure and an occupied wing cancels it");
                }
            }
        }
        AiTeamCoordinator.clearGlobal();
    }

    /** Decision coverage without importing a map or reading any live unit. */
    static void invasion(GameTestHelper h) {
        Vec3 start = MID.add(21, 0, 9);
        Vec3 camp = MID.add(46, 0, 23);
        Vec3 lane = MID.add(11, 0, -10);
        var team = List.of(ally(ALLY, "hanze", lane), ally(new UUID(1, 3), "qingluo", lane.add(-2, 0, -1)));
        var tower = objective(22, Faction.DESTRUCTION, "TOWER", 1, MID.add(46, 0, -35));
        var wave = List.of(tower, objective(23, Faction.GUARDIAN, "MELEE", 0, lane),
                objective(24, Faction.GUARDIAN, "RANGED", 0, lane.add(2, 0, 0)));
        var seen = new AiObservation.CampView(new UUID(4, 25), "garden", "cherry_frost_hare", false,
                camp, true, 950, 950, -1);
        var marker = new AiObservation.CampView(null, "garden", "cherry_frost_hare", false, camp, false, 0, 0, -1);
        var underTower = new AiObservation.CampView(seen.entityId(), "garden", seen.typeId(), false,
                tower.pos().add(-10, 0, 0), true, 950, 950, -1);
        var defenders = List.of(cue(8, MID.add(30, 0, -24), true, 100), cue(9, MID.add(32, 0, -26), true, 100));
        var clear = raidFrame(start, team, wave, seen, defenders, 460);
        var lost = raidFrame(start, team, wave, marker, defenders, 460);
        var barrier = new AiObservation.BarrierView(4, false, camp.lerp(lane, .5), new Vec3(1, 0, 1), 6, 1, 40);
        var blocked = new AiObservation(NOW, clear.self(), team, List.of(), wave, clear.camps(), List.of(barrier),
                List.of(), List.of(), clear.arena(), defenders, clear.ownerHints(), List.of(), List.of(),
                List.of(), List.of(), List.of(), clear.scouting());
        var interrupted = raidFrame(start, team, wave, seen,
                List.of(defenders.getFirst(), cue(9, camp.add(7, 0, 0), true, 100)), 460);
        try {
            for (var tier : AiDifficulty.values()) {
                var seat = seat(tier);
                AiTeamCoordinator.clearGlobal();
                var planner = new AiMacroPlanner(null);
                var order = planner.evaluate(clear, null, seat, NOW);
                if (tier == AiDifficulty.EASY) {
                    h.assertTrue(order.directive() != Directive.CLEAR_WING_CAMP,
                            "easy seats keep their basic rotations");
                    continue;
                }
                var plan = planner.teamPlan();
                h.assertTrue(plan.call() == PlayCall.INVADE_CAMP && SELF.equals(plan.junglerId())
                        && "garden".equals(plan.junglerCampId()) && order.directive() == Directive.CLEAR_WING_CAMP
                        && camp.equals(order.goal()), tier + " takes an observed enemy camp behind a pushed wave");
                h.assertTrue(tier == AiDifficulty.HARD
                        ? team.getLast().id().equals(plan.flankerId()) && clear.scouting().brushAt(plan.flankWaypoint()) != null
                        : plan.flankerId() == null, tier + " keeps distinct raider, lookout and lane duties");
                h.assertTrue(planner.interrupt(lost, NOW + 1) && planner.interrupt(interrupted, NOW + 1)
                        && planner.interrupt(blocked, NOW + 1),
                        tier + " lost sight, a contest or a barrier across the exit revokes even a fresh order");
                var pushed = List.of(tower, objective(23, Faction.GUARDIAN, "MELEE", 0, MID.add(31, 0, -27)),
                        objective(24, Faction.GUARDIAN, "RANGED", 0, MID.add(30, 0, -26)));
                var arriving = raidFrame(camp.add(-3, 0, 0), team, pushed, seen, defenders, 440);
                h.assertTrue(planner.evaluate(arriving, null, seat, NOW + 20).directive() == Directive.CLEAR_WING_CAMP,
                        tier + " the retreat leads to stable defenders even when the wave runs into enemies");
                h.assertTrue(planner.evaluate(interrupted, null, seat, NOW + 40).directive() != Directive.CLEAR_WING_CAMP
                        && planner.evaluate(clear, null, seat, NOW + 60).directive() != Directive.CLEAR_WING_CAMP,
                        tier + " a contested trip ends without immediately reissuing it");
                AiTeamCoordinator.clearGlobal();
                var unknown = raidFrame(MID.add(16, 0, -14), team, wave, marker, defenders, 460);
                var scout = new AiMacroPlanner(null);
                var inspect = scout.evaluate(unknown, null, seat, NOW);
                var probe = scout.teamPlan();
                h.assertTrue(probe.call() == PlayCall.INVADE_CAMP && "scout_invade".equals(inspect.reason())
                        && inspect.directive() == Directive.HOLD_MID_LANE && !scout.isDedicatedPveTask()
                        && inspect.goal().distanceTo(camp) >= 29 && probe.flankerId() == null,
                        tier + " only approaches an unscouted marker to observe it");
                var glimpse = raidFrame(unknown.self().pos(), team, wave, seen, defenders, 444);
                h.assertTrue(scout.evaluate(glimpse, null, seat, NOW + 16).goal().equals(inspect.goal())
                        && !scout.isDedicatedPveTask(), tier + " keep the observation angle through an early glimpse");
                var arrived = raidFrame(inspect.goal(), team, wave, seen, defenders, 428);
                var confirmed = scout.evaluate(arrived, null, seat, NOW + 32);
                h.assertTrue(confirmed.directive() == Directive.CLEAR_WING_CAMP && scout.isDedicatedPveTask()
                        && camp.equals(confirmed.goal()), tier + " only live evidence converts a scout into a clear");
                AiTeamCoordinator.clearGlobal();
                for (int elapsed = 0; elapsed <= 140; elapsed += 20) {
                    var offer = AiTeamCoordinator.planFor(unknown, seat, NOW + elapsed);
                    h.assertTrue((offer.call() == PlayCall.INVADE_CAMP) == (elapsed < 120),
                            tier + " renewed reports do not reset the six-second scouting limit");
                }
                AiTeamCoordinator.clearGlobal();
                var interval = raidFrame(MID.add(12, 0, -10), team, List.of(tower), marker, List.of(), 380, 0);
                var window = new AiMacroPlanner(null);
                window.evaluate(interval, null, seat, NOW);
                h.assertTrue(window.scoutingCamp() && window.teamPlan().flankerId() == null,
                        tier + " two lane holders can spare one scout while waiting for an escort after a wipe");
                var escort = raidFrame(interval.self().pos(), team, pushed, marker, List.of(), 355, 0);
                h.assertTrue(window.interrupt(escort, NOW + 24), tier + " approaching escort takes priority over scouting");
                AiTeamCoordinator.clearGlobal();
                var far = List.of(weak(8, 31), weak(9, 33), weak(10, 35));
                var allAlive = raidFrame(start, team, wave, seen, far, 0, 3);
                var solo = AiTeamCoordinator.planFor(allAlive, seat, NOW);
                h.assertTrue(solo.call() == PlayCall.INVADE_CAMP && solo.flankerId() == null,
                        tier + " fully observed distant opponents permit a short trip with two defenders");
                h.assertTrue(AiTeamCoordinator.planFor(raidFrame(start, team, wave, seen, far.subList(0, 2), 0, 3),
                        seat, NOW + 1).call() != PlayCall.INVADE_CAMP,
                        tier + " losing one living opponent revokes a full-strength incursion");
                AiTeamCoordinator.clearGlobal();
                var fromLane = raidFrame(MID.add(12, 0, -10), team, wave, marker, far, 0, 3);
                var advance = new AiMacroPlanner(null);
                advance.evaluate(fromLane, null, seat, NOW);
                h.assertTrue(advance.scoutingCamp() && advance.teamPlan().flankerId() == null
                        && !advance.isDedicatedPveTask(), tier + " a covered lane may send a lone observer before a full-team raid");
                h.assertTrue(advance.interrupt(raidFrame(fromLane.self().pos(), team, wave, marker,
                                far.subList(0, 2), 0, 3), NOW + 1), tier + " scout also turns back on lost contact");
                for (var unsafe : List.of(lost, interrupted, blocked, raidFrame(start, team, wave, underTower, defenders, 460),
                        raidFrame(start, team, List.of(tower), seen, defenders, 460),
                        raidFrame(start, team, wave, seen, defenders, 0),
                        raidFrame(start, team, wave, seen, defenders.subList(0, 1), 460),
                        raidFrame(start, team.subList(0, 1), wave, seen, defenders, 460),
                        raidFrame(start, team, wave, seen, defenders, 35))) {
                    AiTeamCoordinator.clearGlobal();
                    h.assertTrue(AiTeamCoordinator.planFor(unsafe, seat, NOW).call() != PlayCall.INVADE_CAMP,
                            tier + " needs sight, an exit, mid cover and a real respawn window");
                }
            }
            AiTeamCoordinator.clearGlobal();
            var hard = seat(AiDifficulty.HARD);
            var alone = new AiMacroPlanner(null);
            alone.observe(clear, hard, NOW);
            alone.evaluate(clear, null, hard, NOW + 1);
            h.assertTrue(alone.teamPlan().call() == PlayCall.INVADE_CAMP && alone.teamPlan().flankerId() == null,
                    "humans can cover mid but receive no movement order");
            mixedInvasion(h, clear);
        } finally {
            AiTeamCoordinator.clearGlobal();
        }
    }

    private static void mixedInvasion(GameTestHelper h, AiObservation clear) {
        var normal = seat(AiDifficulty.NORMAL);
        var hard = new MatchSeat(normal.matchId(), 2, ParticipantType.AI, ALLY, "mage", "mage",
                Faction.GUARDIAN, "hanze", AiDifficulty.HARD, AiStatAssist.NONE);
        for (int level : List.of(4, 5)) {
            AiTeamCoordinator.clearGlobal();
            var assassin = new AiObservation.AllyHeroView(SELF, "tianxing", AiHeroPool.Role.ASSASSIN,
                    MID.add(15, 0, -2), Vec3.ZERO, 100, 100, 0, true, 0, false, false, level);
            var mage = clear.allies().getFirst();
            var normalFrame = raidReporter(clear, assassin, mage);
            var hardFrame = raidReporter(clear, mage, assassin);
            new AiMacroPlanner(null).observe(normalFrame, normal, NOW);
            new AiMacroPlanner(null).observe(hardFrame, hard, NOW);
            var slower = AiTeamCoordinator.planFor(normalFrame, normal, NOW + 1);
            var faster = AiTeamCoordinator.planFor(hardFrame, hard, NOW + 1);
            var chosen = level == 4 ? faster : slower;
            var other = level == 4 ? slower : faster;
            h.assertTrue(chosen.call() == PlayCall.INVADE_CAMP && chosen.flankerId() == null
                            && (level == 4 ? ALLY : SELF).equals(chosen.junglerId())
                            && other.call() != PlayCall.INVADE_CAMP,
                    "only the qualifying seat's own tier can order the mixed raid at level " + level);
        }
    }

    private static AiObservation.SelfState reportingSelf(AiObservation.AllyHeroView actor, Faction faction) {
        return new AiObservation.SelfState(actor.id(), faction, actor.characterId(), actor.role(),
                actor.pos(), actor.pos().add(0, 1.62, 0), Vec3.ZERO, 0, 0, 100, 100, 0, 100, 100, actor.level(), 100, 0,
                true, false, null, false, false, false, false, false, false, false, false, false, false, false,
                new int[5], new int[]{1, 1, 1, 1, 1});
    }

    private static void edgeRaid(GameTestHelper h) {
        var point = MID.add(25, 0, 16);
        var start = MID.add(21, 0, 3);
        var gate = new AiObservation.CampView(new UUID(2, 31), "entrance", "cherry_dusk_fox", false,
                point, true, 400, 400, -1);
        var fog = new AiObservation.CampView(null, "entrance", gate.typeId(), false, point, false, 0, 0, -1);
        var holders = List.of(ally(ALLY, "hanze", MID.add(7, 0, -6)),
                ally(new UUID(1, 3), "qingluo", MID.add(5, 0, -4)));
        var live = raidFrame(start, holders, List.of(), gate, List.of(), 0, 3);
        var blind = raidFrame(start, holders, List.of(), fog, List.of(), 0, 3);
        var danger = raidFrame(start, holders, List.of(), gate, List.of(cue(3, point, true, 100)), 0, 3);
        for (var tier : AiDifficulty.values()) {
            AiTeamCoordinator.clearGlobal();
            var planner = new AiMacroPlanner(null);
            var order = planner.evaluate(live, null, seat(tier), NOW);
            if (tier == AiDifficulty.EASY) {
                h.assertTrue(!planner.invading(), "simple seat cannot lead an edge raid");
                continue;
            }
            h.assertTrue(planner.invading() && "edge_invade".equals(order.reason())
                    && point.equals(order.goal()), tier + " spare seat targets a visible crossing: " + order);
            h.assertTrue(planner.interrupt(blind, NOW + 2) && planner.interrupt(danger, NOW + 2),
                    "visibility loss and approaching defender each revoke permission");
            AiTeamCoordinator.clearGlobal();
            var probe = new AiMacroPlanner(null);
            var look = probe.evaluate(blind, null, seat(tier), NOW);
            h.assertTrue(probe.scoutingCamp() && !probe.isDedicatedPveTask() && point.equals(look.goal()),
                    "the hidden crossing authorizes observation only: " + look);
            for (var unsafe : List.of(danger, raidFrame(start, holders.subList(0, 1),
                    List.of(), gate, List.of(), 0, 3))) {
                AiTeamCoordinator.clearGlobal();
                h.assertTrue(AiTeamCoordinator.planFor(unsafe, seat(tier), NOW).call() != PlayCall.INVADE_CAMP,
                        "no contested crossing and no missing holder");
            }
        }
        AiTeamCoordinator.clearGlobal();
    }

    private static AiObservation raidReporter(AiObservation map, AiObservation.AllyHeroView actor,
                                              AiObservation.AllyHeroView peer) {
        var self = reportingSelf(actor, Faction.GUARDIAN);
        return new AiObservation(NOW, self, List.of(peer, map.allies().getLast()), List.of(), map.objectives(),
                map.camps(), List.of(), List.of(), List.of(), map.arena(), map.enemyCues(), map.ownerHints(),
                List.of(), List.of(), List.of(), List.of(), List.of(), map.scouting());
    }

    private static AiObservation.EnemyCue weak(int id, int x) {
        return new AiObservation.EnemyCue(new UUID(2, id), AiHeroPool.Role.MAGE, MID.add(x, 0, -26),
                50, 100, 0, 5, true, true, false, false, false, false, false, false, false, 1.35f);
    }

    private static AiObservation raidFrame(Vec3 pos, List<AiObservation.AllyHeroView> team,
            List<AiObservation.ObjectiveView> units, AiObservation.CampView site,
            List<AiObservation.EnemyCue> defenders, int remaining) {
        return raidFrame(pos, team, units, site, defenders, remaining, 2);
    }

    private static AiObservation raidFrame(Vec3 pos, List<AiObservation.AllyHeroView> team,
            List<AiObservation.ObjectiveView> units, AiObservation.CampView site,
            List<AiObservation.EnemyCue> defenders, int remaining, int living) {
        var frame = onLane(scene(pos, team, units, List.of(site), List.of()), MatchTempo.CHERRY_V4, NOW, 1);
        var map = frame.arena();
        var arena = new AiObservation.ArenaContext(NOW, map.tempo(), map.ownFountain(), map.enemyFountain(),
                map.ownCrystal(), map.enemyCrystal(), BENT_LANE, false, false, false, living, remaining);
        var brush = new BrushInfo("approach", new BlockPos(50, 64, -8), new BlockPos(54, 66, -4));
        return new AiObservation(NOW, frame.self(), team, List.of(), units, frame.camps(), List.of(),
                List.of(), List.of(), arena, defenders, AiObservation.OwnerHints.NONE, List.of(), List.of(),
                List.of(), List.of(), List.of(), new AiObservation.Scouting(List.of(brush), List.of(), List.of()));
    }

    private static void openingSupport(GameTestHelper h) {
        var base = MID.add(-138, 0, 35);
        var camp = MID.add(-90, 0, 4);
        var mid = MID.add(-70, 0, 41);
        for (var hero : List.of("qingluo", "yunsheng")) {
            for (var tier : List.of(AiDifficulty.NORMAL, AiDifficulty.HARD, AiDifficulty.EASY)) {
                AiTeamCoordinator.clearGlobal();
                var seat = new MatchSeat(new UUID(0, 1), 1, ParticipantType.AI, SELF, hero, hero,
                        Faction.GUARDIAN, hero, tier, AiStatAssist.NONE);
                var planner = new AiMacroPlanner(null);
                // Only this AI publishes. Neither human can be elected to clear the opening camp.
                var spawn = supportFrame(hero, base, base, base, camp, 0);
                planner.observe(spawn, seat, NOW);
                var first = planner.evaluate(spawn, null, seat, NOW + 1);
                var issued = planner.teamPlan().junglerId();
                var joined = supportFrame(hero, camp, camp.add(2, 0, 0), mid, camp, 410);
                planner.observe(joined, seat, NOW + 410);
                var leave = planner.evaluate(joined, null, seat, NOW + 411);
                String tag = hero + " " + tier + " opening=" + first + " teammate arrives=" + leave;
                com.myriad.Myriad.LOGGER.info("[support-opening] {}", tag);
                h.assertTrue(issued == null && first.directive() == Directive.HOLD_MID_LANE
                        && AiMacroPlanner.distanceToLane(BENT_LANE, first.goal()) < 12
                        && !planner.isDedicatedPveTask() && leave.goal().distanceTo(mid) < 10, tag);

                AiTeamCoordinator.clearGlobal();
                var escort = new AiMacroPlanner(null);
                var alone = supportFrame(hero, mid, camp, base, camp, 225);
                var plan = escort.evaluate(alone, null, seat, NOW + 225);
                h.assertTrue(plan.directive() == Directive.HOLD_MID_LANE
                                && AiMacroPlanner.distanceToLane(BENT_LANE, plan.goal()) < 12,
                        "Don't shadow a lone healthy jungler even with no other anchor: " + plan);
                var enemy = new AiObservation.EnemyHeroView(new UUID(2, 6), "fenjue", AiHeroPool.Role.BRUISER,
                        camp.add(2, 0, 0), Vec3.ZERO, 0, 100, 100, 0, false, false, null, NOW + 240);
                var fight = new AiObservation(NOW + 240, alone.self(), alone.allies(), List.of(enemy),
                        List.of(), alone.camps(), List.of(), List.of(), List.of(), alone.arena());
                var aid = escort.evaluate(fight, null, seat, NOW + 240);
                h.assertTrue(aid.directive() == Directive.SCREEN_ALLY && aid.goal().distanceTo(camp) < 10,
                        "An actual skirmish can still pull support off mid: " + aid);

                AiTeamCoordinator.clearGlobal();
                for (int age : List.of(1500, 1501, 4200, 12000)) {
                    var support = ally(SELF, hero, mid);
                    var spot = mid.add(0, 0, 25);
                    var marker = new AiObservation.CampView(new UUID(3, 71), "single", "cherry_scout_bot",
                            false, spot, true, 180, 395, -1);
                    var defenders = List.of(ally(ALLY, "chixiao", mid.add(2, 0, 0)),
                            ally(new UUID(1, 3), "luoxia", mid.add(-3, 0, 0)));
                    var frame = wingScene(mid, defenders, List.of(), marker);
                    var local = new AiObservation(NOW + age, reportingSelf(support, Faction.GUARDIAN), defenders, List.of(),
                            List.of(), frame.camps(), List.of(), List.of(), List.of(),
                            onLane(frame, MatchTempo.CHERRY_V3, age, 1).arena(), List.of(), frame.ownerHints(),
                            List.of(), List.of(), List.of(), List.of(), List.of(), frame.scouting());
                    AiTeamCoordinator.clearGlobal();
                    var lone = new AiMacroPlanner(null);
                    lone.observe(local, seat, NOW + age);
                    var action = lone.evaluate(local, null, seat, NOW + age + 1);
                    h.assertTrue(action.directive() != Directive.CLEAR_WING_CAMP && !lone.scoutingCamp()
                            && !SELF.equals(lone.teamPlan().junglerId()), "support stays on duty at " + age + " " + tag);
                }
                AiTeamCoordinator.clearGlobal();
                var marked = new AiMacroPlanner(new AiTeamSignalCoordinator());
                var ping = new AiObservation.SignalView(91, ALLY, TeamSignalKind.OBJECTIVE, camp, 10, joined.tick());
                var order = new AiObservation(joined.tick(), joined.self(), joined.allies(), List.of(), List.of(),
                        joined.camps(), List.of(), List.of(), List.of(ping), joined.arena());
                var help = marked.evaluate(order, null, seat, joined.tick());
                var back = marked.evaluate(order, null, seat, joined.tick() + 12);
                h.assertTrue(help.directive() == Directive.CLEAR_WING_CAMP && help.origin() == AiMacroPlanner.Origin.NEAR_SIGNAL
                                && !marked.isDedicatedPveTask() && back.goal().distanceTo(mid) < 10,
                        "A player's explicit call lasts only for that call: " + help + " then " + back);
            }
        }
        AiTeamCoordinator.clearGlobal();
    }

    private static AiObservation.AllyHeroView starter(UUID id, String hero, Vec3 pos) {
        return new AiObservation.AllyHeroView(id, hero, AiHeroPool.roleOfId(hero), pos,
                Vec3.ZERO, 100, 100, 0, true, 0, false, false, 1);
    }

    private static AiObservation supportFrame(String hero, Vec3 pos, Vec3 near, Vec3 laner, Vec3 camp, int age) {
        var actor = starter(SELF, hero, pos);
        var allies = List.of(starter(ALLY, "chixiao", near), starter(new UUID(1, 3), "luoxia", laner));
        var site = age < 400 ? new AiObservation.CampView(null, "wing", "cherry_dusk_fox", false,
                camp, false, 0, 0, NOW + 400) : new AiObservation.CampView(new UUID(3, 1), "wing",
                "cherry_dusk_fox", false, camp, true, 400, 400, -1);
        var map = onLane(scene(pos, allies, List.of(), List.of(site), List.of(), hero), MatchTempo.CHERRY_V4, age, 1);
        return new AiObservation(NOW + age, reportingSelf(actor, Faction.GUARDIAN), allies, List.of(), List.of(),
                map.camps(), List.of(), List.of(), List.of(), map.arena());
    }

    private static void openingCamp(GameTestHelper h) {
        var seat = seat(AiDifficulty.HARD);
        Vec3 camp = MID.add(-24, 0, 20);
        for (boolean invaded : List.of(false, true)) {
            AiTeamCoordinator.clearGlobal();
            var planner = new AiMacroPlanner(null);
            var opening = planner.evaluate(openingScene(MID.add(-80, 0, 0), camp, 0, false), null, seat, NOW);
            h.assertTrue(opening.directive() == Directive.CLEAR_WING_CAMP && opening.goal().equals(camp),
                    "opening assignment still takes the direct route to the scheduled camp");
            var scout = planner.evaluate(openingScene(camp, camp, 160, false), null, seat, NOW + 160);
            h.assertTrue(scout.directive() == Directive.CLEAR_WING_CAMP && scout.goal().x > camp.x + 5
                    && scout.goal().distanceTo(camp) <= 10.1 && scout.goal().x < 0,
                    "with twelve seconds to spare, watch one own-side entrance");
            var arrival = planner.evaluate(openingScene(scout.goal(), camp, 200, invaded), null, seat, NOW + 200);
            h.assertTrue(arrival.goal().equals(invaded ? camp : scout.goal()),
                    "a visible invader immediately aborts scouting, otherwise keep the same observation point");
            var back = planner.evaluate(openingScene(camp, camp, 220, false), null, seat, NOW + 220);
            h.assertTrue(back.goal().equals(invaded ? camp : scout.goal()), "no second trip after danger clears");
            var ready = planner.evaluate(openingScene(scout.goal(), camp, 330, false), null, seat, NOW + 330);
            h.assertTrue(ready.directive() == Directive.CLEAR_WING_CAMP && ready.goal().equals(camp),
                    "return to the committed camp with time to spare");
            var marker = new AiObservation.CampView(null, "wing", "cherry_dusk_fox", false,
                    camp, false, 0, 0, -1);
            var due = planner.evaluate(openingScene(camp, 400, invaded, marker), null, seat, NOW + 406);
            h.assertTrue((due.directive() == Directive.CLEAR_WING_CAMP) != invaded,
                    "a one-tick gap at spawn preserves the clear unless a hostile arrives");
            if (!invaded) {
                var live = new AiObservation.CampView(new UUID(3, 4), "wing", "cherry_dusk_fox", false,
                        camp.add(1, 0, 0), true, 400, 400, -1);
                var acquired = planner.evaluate(openingScene(camp, 408, false, live), null, seat, NOW + 414);
                h.assertTrue(acquired.directive() == Directive.CLEAR_WING_CAMP && acquired.goal().equals(live.pos()),
                        "the next visible observation immediately takes over from the empty marker");
                var gone = planner.evaluate(openingScene(camp, 416, false, marker), null, seat, NOW + 422);
                h.assertTrue(gone.directive() != Directive.CLEAR_WING_CAMP, "a stale timer never keeps an empty camp active");
            }
        }
    }

    private static AiObservation openingScene(Vec3 pos, Vec3 camp, long age, boolean invaded) {
        return openingScene(pos, age, invaded, new AiObservation.CampView(null, "wing", "cherry_dusk_fox", false,
                camp, false, 0, 0, NOW + 400));
    }

    private static AiObservation openingScene(Vec3 pos, long age, boolean invaded, AiObservation.CampView site) {
        var frame = scene(pos, ALLIES, List.of(), List.of(), List.of());
        var map = frame.arena();
        var arena = new AiObservation.ArenaContext(age, MatchTempo.CHERRY_V4, map.ownFountain(), map.enemyFountain(),
                map.ownCrystal(), map.enemyCrystal(), map.laneWaypoints(), false, false, false, 3, 0);
        var self = new AiObservation.SelfState(SELF, Faction.GUARDIAN, "tianxing", AiHeroPool.Role.ASSASSIN,
                pos, pos.add(0, 1.62, 0), Vec3.ZERO, 0, 0, 100, 100, 0, 100, 100, 1, 100, 0,
                true, false, null, false, false, false, false, false, false, false, false, false, false, false,
                new int[5], new int[]{1, 0, 0, 0, 0});
        var opponent = new AiObservation.EnemyHeroView(new UUID(2, 6), "fenjue", AiHeroPool.Role.BRUISER,
                pos.add(4, 0, 0), Vec3.ZERO, 0, 100, 100, 0, false, false, null, NOW + age);
        return new AiObservation(NOW + age, self, ALLIES, invaded ? List.of(opponent) : List.of(),
                List.of(), List.of(site), List.of(), List.of(), List.of(), arena);
    }

    private static void siege(GameTestHelper h) {
        AiTeamCoordinator.clearGlobal();
        var hard = seat(AiDifficulty.HARD);
        var tower = objective(1, Faction.DESTRUCTION, "TOWER", 1, MID.add(26, 0, 0));
        var early = objective(79, Faction.GUARDIAN, "MELEE", 0, MID.add(12, 0, 0));
        var edge = scene(MID, ALLIES, List.of(tower, early), List.of(), List.of());
        var stage = new AiMacroPlanner(null).evaluate(edge, null, hard, NOW);
        h.assertTrue(AiTerritorySafety.hasAlliedMinionUnderDefense(edge, tower)
                        && !AiTerritorySafety.hasSiegeEscort(edge, tower)
                        && stage.directive() != Directive.PUSH_TOWER && stage.goal().distanceTo(tower.pos()) > 16,
                "drawing tower fire at fourteen blocks does not remove backdoor protection");
        AiTeamCoordinator.clearGlobal();
        var escort = objective(2, Faction.GUARDIAN, "MINION", 0, MID.add(20, 0, 0));
        var obs = scene(MID, ALLIES, List.of(tower, escort), List.of(), List.of());
        var planner = new AiMacroPlanner(null);
        var plan = planner.evaluate(obs, null, hard, NOW);
        h.assertTrue(plan.directive() == Directive.PUSH_TOWER && plan.goal().distanceTo(tower.pos()) < 4,
                "with a safe escort, convert local advantage without waiting for a team wipe");
        obs = scene(MID, ALLIES, List.of(tower), List.of(), List.of());
        plan = planner.evaluate(obs, null, hard, NOW + 12);
        h.assertTrue(!AiTerritorySafety.isInEnemyDefenseDanger(obs, plan.goal()),
                "losing escort immediately withdraws tower permission");
        var own = objective(3, Faction.GUARDIAN, "TOWER", 1, MID.add(-28, 0, 0));
        var hostile = objective(4, Faction.DESTRUCTION, "MINION", 0, MID.add(-24, 0, 0));
        var second = objective(5, Faction.DESTRUCTION, "MINION", 0, MID.add(-22, 0, 0));
        obs = scene(MID, ALLIES, List.of(own, hostile, second), List.of(), List.of());
        plan = planner.evaluate(obs, null, hard, NOW + 24);
        h.assertTrue(plan.directive() == Directive.HOLD_MID_LANE && plan.goal().distanceTo(hostile.pos()) <= 4,
                "unattended outer tower catches a crashing wave even with no enemy hero visible");
        var outside = objective(6, Faction.DESTRUCTION, "MINION", 0, MID.add(-14, 0, 0));
        var cannon = objective(7, Faction.DESTRUCTION, "SIEGE", 0, MID.add(-17, 0, 0));
        var defend = scene(MID.add(-12, 0, 0), ALLIES, List.of(own, outside, cannon), List.of(), List.of(), "hanze");
        var target = com.myriad.game.ai.tactics.AiFarmTarget.choose(defend, com.myriad.character.CharacterType.HANZE,
                AiDifficulty.NORMAL, Directive.HOLD_MID_LANE, 50, 1, false, 12, 12, p -> true);
        h.assertTrue(target != null && cannon.id().equals(target.targetId()),
                "prioritize the cannon inside the protection ring over a closer minion outside it");
        coveredDefense(h);
    }

    private static void coveredDefense(GameTestHelper h) {
        var high = MID.add(-93, 0, 41);
        var tower = objective(30, Faction.GUARDIAN, "TOWER", 3, high);
        var one = objective(31, Faction.DESTRUCTION, "MELEE", 0, high.add(9, 0, 0));
        var cannon = objective(32, Faction.DESTRUCTION, "SIEGE", 0, high.add(13, 0, 0));
        var holders = List.of(ally(ALLY, "hanze", high), ally(new UUID(1, 3), "qingluo", high.add(2, 0, 1)));
        var site = new AiObservation.CampView(new UUID(5, 1), "walker", "cherry_heavy_walker", false,
                high.add(-15, 0, 28), true, 550, 550, -1);
        for (var tier : List.of(AiDifficulty.NORMAL, AiDifficulty.HARD)) {
            AiTeamCoordinator.clearGlobal();
            var planner = new AiMacroPlanner(null);
            var local = wingScene(high.add(-4, 0, 1), holders, List.of(tower, one), site);
            var farm = planner.evaluate(local, null, seat(tier), NOW);
            h.assertTrue(farm.directive() == Directive.CLEAR_WING_CAMP && site.pos().equals(farm.goal()),
                    "two defenders handle one isolated foot soldier while the spare seat farms: " + farm);
            var memory = new AiReactionBuffer(tier, 71);
            memory.ingest(local, NOW);
            memory.flushAvailable(NOW + 20);
            var step = new AiMicroEngine().evaluate(local, memory, farm.goal(), false, true, false,
                    planner.teamPlan(), NOW + 20);
            h.assertTrue(farm.goal().equals(step.moveGoal()), "the released defender actually moves to the camp");
            var damaged = new AiObservation.ObjectiveView(tower.id(), "TOWER", Faction.GUARDIAN, 3, high, 91, 100, null, 16);
            for (var danger : List.of(wingScene(site.pos(), holders, List.of(tower, one, cannon), site),
                    wingScene(site.pos(), holders.subList(0, 1), List.of(tower, one), site),
                    wingScene(site.pos(), holders, List.of(tower, one), site, cue(8, high.add(18, 0, 0), true, 100)),
                    wingScene(site.pos(), holders, List.of(damaged, one), site))) {
                h.assertTrue(planner.evaluate(danger, null, seat(tier), NOW + 2).directive() == Directive.DEFEND_BASE,
                        "local escalation revokes even an unexpired covered clear");
            }
        }
        AiTeamCoordinator.clearGlobal();
        var base = MID.add(-138, 0, 35);
        var opening = supportFrame("tianxing", base, base, base, MID.add(-67, 0, 75), 0);
        var start = new AiObservation(NOW, opening.self(), opening.allies(), List.of(), List.of(),
                opening.camps(), List.of(), List.of(), List.of(), opening.arena(), List.of(), opening.ownerHints(),
                List.of(), List.of(), List.of(), List.of(), List.of(), wingScene(high, holders, List.of(), site).scouting());
        var first = new AiMacroPlanner(null).evaluate(start, null, seat(AiDifficulty.EASY), NOW);
        h.assertTrue(first.directive() == Directive.CLEAR_WING_CAMP, "easy seat can start a safe first clear at level one: " + first);
    }

    private static AiObservation sight(AiObservation frame, String id, double distance, double closing, boolean los) {
        var actor = frame.self();
        var enemy = new AiObservation.EnemyHeroView(new UUID(2, 42), id, AiHeroPool.roleOfId(id),
                actor.pos().add(distance, 0, 0), new Vec3(-closing, 0, 0), 90, 100, 100, 0, false,
                false, null, NOW, los);
        return new AiObservation(NOW, actor, frame.allies(), List.of(enemy), frame.objectives(),
                List.of(), List.of(), List.of(), List.of(), frame.arena());
    }

    private static void pursuitAndCover(GameTestHelper h) {
        var alone = scene(MID, List.of(), List.of(), List.of(), List.of(), "shuo", 23);
        var home = new AiMacroPlanner.Plan(Directive.RECALL_SAFETY, alone.arena().ownFountain(), "low_health");
        var chase = sight(alone, "hanze", 25, .30, true);
        h.assertTrue(!AiMacroPlanner.shouldRecallNow(chase, home)
                && AiDefense.unsafeRecall(chase, 60) && !AiDefense.unsafeRecall(chase, 20),
                "Outside current range, but a 13-block pursuit fits only the longer channel");
        // A 12-block bolt needs five ticks of flight. 45 ticks of sprint close 17.1 blocks.
        h.assertTrue(AiDefense.unsafeRecall(sight(alone, "hanze", 28, .38, true), 50)
                && !AiDefense.unsafeRecall(sight(alone, "hanze", 28, -.28, true), 50)
                && !AiDefense.unsafeRecall(sight(alone, "hanze", 30, .38, true), 50),
                "Observed sprint and turn away change the intercept deadline");
        h.assertTrue(AiMacroPlanner.shouldRecallNow(sight(alone, "hanze", 72, .28, true), home)
                && AiMacroPlanner.shouldRecallNow(alone, home)
                && !AiDefense.unsafeRecall(sight(alone, "hanze", 24, .25, false), 18),
                "Far, lost and obstructed threats do not permanently pin a retreating seat");
        h.assertTrue(AiDefense.unsafeRecall(sight(alone, "luoxia", 23, 0, true), 24)
                && !AiDefense.unsafeRecall(sight(alone, "shuo", 23, 0, true), 24),
                "Public weapon and skill reach matters");
        var tower = objective(55, Faction.GUARDIAN, "TOWER", 2, MID);
        var front = MID.add(3, 0, 0);
        var guard = scene(front, List.of(), List.of(tower), List.of(), List.of(), "shuo");
        var danger = sight(guard, "hanze", 11, 0, true);
        var cover = AiDefense.towerCover(danger, tower);
        h.assertTrue(cover != null && cover.x < MID.x, "Unsupported melee guards behind the tower");
        var memory = new AiReactionBuffer(AiDifficulty.NORMAL, 77);
        memory.ingest(danger, NOW);
        memory.flushAvailable(NOW + 20);
        var move = new AiMicroEngine().evaluate(danger, memory, MID.add(6, 0, 0), false, false, false,
                AiTeamCoordinator.TeamPlan.EMPTY, NOW + 20);
        h.assertTrue(move.moveGoal().x < MID.x, "Micro movement cannot overwrite the tower cover goal");
        var paired = scene(front, List.of(ally(ALLY, "chixiao", front.add(9,0,0))), List.of(tower), List.of(), List.of(), "shuo");
        h.assertTrue(AiDefense.towerCover(sight(paired, "hanze", 11, 0, true), tower) == null
                && AiDefense.towerCover(sight(guard, "hanze", 3, 0, true), tower) == null,
                "A teammate in contact or a diving enemy reopens the counterattack");
    }

    private static void defending(GameTestHelper h) {
        AiTeamCoordinator.clearGlobal();
        var seat = seat(AiDifficulty.NORMAL);
        var planner = new AiMacroPlanner(null);
        Vec3 base = MID.add(-64, 0, 0);
        var crystal = objective(7, Faction.GUARDIAN, "CRYSTAL", 4, base);
        var team = List.of(ally(ALLY, "chixiao", base.add(2, 0, 0)));
        var obs = scene(base, team, List.of(crystal), List.of(), List.of());
        var threat = cue(4, base.add(19, 0, 4), true, 100);
        var counter = planner.evaluate(withCues(obs, threat), null, seat, NOW);
        h.assertTrue(counter.directive() == Directive.DEFEND_BASE && counter.goal().x > base.x + 12
                && counter.goal().distanceTo(base) < 16, "supported defenders meet a lone threat inside cover");
        var second = cue(5, base.add(18, 0, -2), true, 100);
        var alone = scene(base, List.of(), List.of(crystal), List.of(), List.of());
        var cover = planner.evaluate(withCues(alone, threat, second), null, seat, NOW + 14);
        h.assertTrue(cover.goal().distanceTo(base) <= 8 && cover.goal().x > base.x,
                "outnumbered defender stays near the crystal on the attacker's side");
        var minion = objective(8, Faction.DESTRUCTION, "SIEGE", 0, base.add(8, 0, 1));
        var wave = scene(base, team, List.of(crystal, minion), List.of(), List.of());
        var clear = planner.evaluate(wave, null, seat, NOW + 28);
        h.assertTrue(clear.directive() == Directive.DEFEND_BASE && clear.goal().distanceTo(minion.pos()) < 3,
                "even one escorted siege unit inside the crystal ring triggers melee clearing");
        var distant = planner.evaluate(withCues(obs, cue(6, base.add(30, 0, 0), true, 100)), null, seat, NOW + 42);
        h.assertTrue(distant.directive() != Directive.DEFEND_BASE, "release the defense after the assault backs away");

        var tower = objective(14, Faction.GUARDIAN, "TOWER", 3, base);
        var alert = scene(MID, team, List.of(tower, minion), List.of(), List.of());
        var fog = scene(MID, team, List.of(tower), List.of(), List.of());
        planner.evaluate(alert, null, seat, NOW + 50);
        var response = planner.evaluate(fog, null, seat, NOW + 70);
        h.assertTrue(response.directive() == Directive.DEFEND_BASE && response.goal().equals(tower.pos()),
                "during a brief interruption of sight return to the tower, not the last seen minion");
        h.assertTrue(planner.evaluate(fog, null, seat, NOW + 80).directive() != Directive.DEFEND_BASE,
                "a tower alarm expires without fresh sightings or damage");
        planner.evaluate(alert, null, seat, NOW + 90);
        h.assertTrue(planner.evaluate(scene(base, team, List.of(tower), List.of(), List.of()), null, seat, NOW + 94)
                .directive() != Directive.DEFEND_BASE, "no stale alarm after the defender reaches an empty tower");
    }

    private static MatchSeat seat(AiDifficulty difficulty) {
        return new MatchSeat(new UUID(0, 1), 1, ParticipantType.AI, SELF, "roamer", "roamer",
                Faction.GUARDIAN, "tianxing", difficulty, AiStatAssist.NONE);
    }

    private static AiObservation.AllyHeroView ally(UUID id, String hero, Vec3 pos) {
        return new AiObservation.AllyHeroView(id, hero, AiHeroPool.roleOfId(hero), pos, Vec3.ZERO,
                100, 100, 0, true, 0, false, false, 6);
    }

    static AiObservation withCues(AiObservation frame, AiObservation.EnemyCue... cues) {
        return new AiObservation(frame.tick(), frame.self(), frame.allies(), frame.visibleEnemies(),
                frame.objectives(), frame.camps(), frame.visibleBarriers(), frame.visibleHazards(),
                frame.teamSignals(), frame.arena(), List.of(cues));
    }

    private static AiObservation.EnemyCue cue(int id, Vec3 pos, boolean visible, int hp) {
        return new AiObservation.EnemyCue(
                new UUID(2, id), AiHeroPool.Role.MAGE, pos,
                hp, 100, 0, 6, true, visible,
                false, false, false,
                false, false, false, false, 2.1f);
    }

    private static AiObservation.ObjectiveView objective(int id, Faction faction, String kind, int tier, Vec3 pos) {
        return new AiObservation.ObjectiveView(new UUID(4, id), kind, faction, tier, pos, 100, 100, null, 16);
    }

    private static AiObservation scene(Vec3 pos, List<AiObservation.AllyHeroView> allies,
            List<AiObservation.ObjectiveView> objectives, List<AiObservation.CampView> camps,
            List<AiObservation.SignalView> signals) {
        return scene(pos, allies, objectives, camps, signals, "tianxing");
    }

    private static AiObservation scene(Vec3 pos, List<AiObservation.AllyHeroView> allies,
            List<AiObservation.ObjectiveView> objectives, List<AiObservation.CampView> camps,
            List<AiObservation.SignalView> signals, String hero) {
        return scene(pos, allies, objectives, camps, signals, hero, 100);
    }

    private static AiObservation scene(Vec3 pos, List<AiObservation.AllyHeroView> allies,
            List<AiObservation.ObjectiveView> objectives, List<AiObservation.CampView> camps,
            List<AiObservation.SignalView> signals, String hero, float hp) {
        var self = new AiObservation.SelfState(SELF, Faction.GUARDIAN, hero, AiHeroPool.roleOfId(hero),
                pos, pos.add(0, 1.62, 0), Vec3.ZERO, 0, 0, hp, 100, 0, 100, 100, 6, 100, 0,
                true, false, null, false, false, false, false, false, false, false, false, false, false, false,
                new int[5], new int[]{1, 1, 1, 1, 1});
        var arena = new AiObservation.ArenaContext(NOW, MatchTempo.CHERRY_V4, MID.add(-80, 0, 0), MID.add(80, 0, 0),
                MID.add(-64, 0, 0), MID.add(64, 0, 0), List.of(MID), false, false, false, 3, 0);
        return new AiObservation(NOW, self, allies, List.of(), objectives, camps, List.of(), List.of(), signals, arena);
    }
}
