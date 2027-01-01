package com.myriad.game.ai.tactics;

import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.macro.JointPlanner;
import com.myriad.game.arena.CloudforgeEvents;
import com.myriad.game.arena.CloudforgeLayout;
import com.myriad.game.arena.MatchTempo;
import com.myriad.game.arena.MonsterManager;
import com.myriad.game.arena.MonsterType;
import com.myriad.network.payload.CloudforgePayload;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.Vec3;

/** Drive the production adapter with explicit observation cutoffs, without creating any targets. */
public final class AiAllocationChecks {
    private AiAllocationChecks() {}

    public static void verify(GameTestHelper h, AiObservation base, MatchSeat seat,
                              List<AiObservation.SelfState> partners) {
        AiCampPressureChecks.verify(h);
        for (var person : partners) {
            var rotated = AiAllocation.forMember(base, person);
            var team = AiTeamCoordinator.aliveTeam(rotated, null);
            h.assertTrue(team.size() == 3 && team.stream().map(AiTeamCoordinator.TeamMember::id).distinct().count() == 3
                    && team.stream().anyMatch(m -> m.id().equals(base.self().playerId())), "each teammate once");
            int atOrigin = AiArrival.crabReady(base, base.self().pos(), 10);
            h.assertTrue(atOrigin == 1 && AiArrival.crabReady(rotated, base.self().pos(), 10) == atOrigin,
                    "the first observer alone can reach the site in time");
        }
        var samples = new ArrayList<MacroSamples.Sample>();
        var start = CloudforgeEvents.start(0);
        try {
            AiTeamCoordinator.clearGlobal();
            var response = new AiMacroPlanner(null);
            for (int age : new int[]{0, 20, 40, 80}) {
                var tower = new AiObservation.ObjectiveView(new UUID(1, 90), "TOWER", seat.faction(), 1,
                        base.self().pos().add(35, 0, 0), age == 0 ? 6000 : 5000, 6000, null, 14);
                var danger = new AiObservation(start + age, base.self(), base.allies(), List.of(), List.of(tower),
                        List.of(), List.of(), List.of(), List.of(), base.arena());
                var call = response.evaluate(danger, null, seat, start + age);
                h.assertTrue("relieve_outer".equals(call.reason()) == (age == 20 || age == 40),
                        "outer alarm uses public damage without inventing attackers, expires at 60 ticks " + age);
            }
            for (int age : new int[]{0, 179, 180, 280}) {
                AiTeamCoordinator.clearGlobal();
                var sample = new ArrayList<JointPlanner.Features>();
                AiTeamCoordinator.useValue(f -> { sample.add(f); return JointPlanner.RULES.estimate(f); });
                MacroSamples.listen(samples::add);
                var outlook = new CloudforgeEvents.Outlook(new UUID(0, 2), 1, 1, 0, 0, start,
                        1, -1, 0, false, false, List.of());
                var obs = with(base, start + age, outlook, List.of(), Map.of());
                var planner = new AiMacroPlanner(null);
                var plan = planner.evaluate(obs, null, seat, obs.tick());
                h.assertTrue(!sample.isEmpty() && samples.getLast().schema() == 2, "replaceable scorer and sample");
                h.assertTrue((plan.directive() == AiMacroPlanner.Directive.TAKE_SUPPLY) == (age < 180),
                        "first possible complete interval before box expiry " + age + " " + plan);
                if (age < 180) h.assertTrue(plan.goal().equals(Vec3.atBottomCenterOf(CloudforgeLayout.SUPPLY.getFirst())),
                        "route to the legal box centre");
            }
            var at = base.self().pos().add(-6, 0, 0);
            var type = MonsterType.CHERRY_SCOUT_BOT.getId();
            var empty = new AiObservation.CampView(null, "scout", type, false, at, false, 0, 0, -1);
            for (boolean available : new boolean[]{true, false}) {
                AiTeamCoordinator.clearGlobal();
                MacroSamples.listen(samples::add);
                var obs = with(base, start, null, List.of(empty),
                        Map.of("scout", new MonsterManager.Availability(type, available ? 0 : start + 1200)));
                var f = new AiMacroPlanner(null);
                f.evaluate(obs, null, seat, obs.tick());
                var alternatives = samples.getLast().options().getFirst();
                h.assertTrue(alternatives.stream().anyMatch(b -> b.job() == JointPlanner.Job.CAMP) == available,
                        "stock is for planning only");
                h.assertTrue(!obs.camps().getFirst().alive() && obs.camps().getFirst().entityId() == null
                        && obs.visibleEnemies().isEmpty(), "an occupied camp grants neither aim nor enemy evidence");
            }
            var lamp = new CloudforgeEvents.Outlook(new UUID(0, 3), 1, 1, 0, 2, start, 0, -1,
                    0, false, false, List.of(new CloudforgePayload.Print(1, 0, start + 40)));
            h.assertTrue(lamp.lit(CloudforgeLayout.lamp(0, 0), start)
                    && lamp.lit(CloudforgeLayout.lamp(1, 400), start + 400)
                    && !lamp.lit(CloudforgeLayout.lamp(1, 400), start + 401), "public lantern pulse window");
        } finally {
            AiTeamCoordinator.clearGlobal();
        }
    }

    private static AiObservation with(AiObservation base, long now, CloudforgeEvents.Outlook outlook,
                                      List<AiObservation.CampView> camps, Map<String, MonsterManager.Availability> neutral) {
        var a = base.arena();
        var arena = new AiObservation.ArenaContext(now, MatchTempo.CLOUDFORGE_V1, a.ownFountain(), a.enemyFountain(),
                a.ownCrystal(), a.enemyCrystal(), a.laneWaypoints(), false, false, false, 1, 0, neutral, outlook);
        return new AiObservation(now, base.self(), base.allies(), List.of(), List.of(), camps, List.of(),
                List.of(), List.of(), arena);
    }
}
