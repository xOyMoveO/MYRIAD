package com.myriad.game.ai.tactics;

import com.myriad.character.CharacterType;
import com.myriad.game.Faction;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPool.Role;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiObservation.CampView;
import com.myriad.game.ai.engine.AiObservation.EnemyCue;
import com.myriad.game.ai.engine.AiObservation.ObjectiveView;
import com.myriad.game.ai.macro.JointPlanner;
import com.myriad.game.arena.MatchTempo;
import com.myriad.game.arena.MonsterManager.Availability;
import com.myriad.game.arena.MonsterType;
import com.myriad.game.lane.VisionSystem.BrushInfo;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.Vec3;

/** Pairs change one released fact at a time. No steering of the opponent from production code. */
public final class AiCampPressureChecks {
    private static final long NOW = 4200;
    private static final Vec3 HOME = new Vec3(-24, 64, 22), MID = new Vec3(0, 64, 0);
    private static final String TYPE = MonsterType.CHERRY_FROST_HARE.getId();
    private static final CampView HARE = new CampView(null, "home", TYPE, false, HOME, false, 0, 0, -1);
    private static final UUID ID = new UUID(78, 1);
    private AiCampPressureChecks() {}

    static void verify(GameTestHelper h) {
        var camp = new JointPlanner.Bid(JointPlanner.Job.CAMP, "one", 20, 0, 50, 20, 800, 125, 0, 1, false);
        var other = new JointPlanner.Bid(JointPlanner.Job.CAMP, "two", 20, 0, 50, 20, 800, 125, 0, 1, false);
        h.assertTrue(AiTeamOrders.reroute(camp, other) && !AiTeamOrders.reroute(camp, camp.withShare(.5)),
                "a changed reservation triggers a handoff, a score change alone does not");
        var bundle = new JointPlanner.Bid(JointPlanner.Job.EXCHANGE, "one", 10, 0, 60, 25, 150,
                180, 25, 1, true, 1, "home");
        var reserved = new AiAllocation.Order(AiTeamCoordinator.TeamPlan.EMPTY, bundle, 100, NOW - 15, null, null);
        var first = new CampView(null, "one", TYPE, false, HOME, false, 0, 0, -1);
        var third = new CampView(null, "third", TYPE, false, HOME, false, 0, 0, -1);
        h.assertTrue(AiAllocation.exchangeLeg(null, first, Map.of(), NOW)
                && AiAllocation.exchangeLeg(reserved, first, Map.of("one", first), NOW)
                && AiAllocation.exchangeLeg(reserved, HARE, Map.of(), NOW)
                && !AiAllocation.exchangeLeg(reserved, HARE, Map.of("one", first), NOW)
                && !AiAllocation.exchangeLeg(reserved, third, Map.of(), NOW),
                "an active exchange can only continue on the reserved point after the first pickup");
        for (var tempo : List.of(MatchTempo.CHERRY_V3, MatchTempo.CLOUDFORGE_V1)) {
            Vec3 exposed = MID.add(-28, 0, 10);
            var pressured = view(tempo, exposed, 6, 0, false, exposed.add(14, 0, 0), HARE, true);
            var covered = view(tempo, MID, 6, 0, false, MID.add(14, 0, 0), HARE, true);
            h.assertTrue(order(pressured) == JointPlanner.Job.FALL_BACK
                    && order(covered) != JointPlanner.Job.FALL_BACK
                    && order(view(tempo, exposed, 6, 0, false)) != JointPlanner.Job.FALL_BACK,
                    "two visible threats require a timely ally, avoid withdrawing from even fights");
            var normal = view(tempo, HOME.add(6, 0, 1), 6, 0, false);
            var team = AiTeamCoordinator.aliveTeam(normal, Set.of());
            var me = team.getFirst();
            var model = new AiCampPressure();
            model.observe(normal, team, NOW, Map.of());
            var choice = model.contest(normal, HARE, me, team, AiDifficulty.HARD, NOW, false, 12);
            h.assertTrue(choice != null && choice.job() == JointPlanner.Job.SECURE,
                    "healthy defender can reach the visible trespasser");
            h.assertTrue(order(normal) == JointPlanner.Job.SECURE, "joint allocation accepts contest");
            h.assertTrue(order(view(tempo, me.pos(), 6, 0, true)) == JointPlanner.Job.DEFEND,
                    "home crystal before any jungle contest");
            var strong = view(tempo, me.pos(), 10, 0, false);
            model.observe(strong, team, NOW, Map.of());
            h.assertTrue(model.contest(strong, HARE, me, team, AiDifficulty.HARD, NOW, false, 12) == null,
                    "isolated seat declines the same approach against a leader");
            var distant = view(tempo, MID.add(32, 0, -16), 6, 0, false);
            var farTeam = AiTeamCoordinator.aliveTeam(distant, Set.of());
            model.observe(distant, farTeam, NOW, Map.of());
            h.assertTrue(model.contest(distant, HARE, farTeam.getFirst(), farTeam, AiDifficulty.HARD, NOW, false, 12) == null,
                    "a remote contact cannot be reached in time");
            var hidden = view(tempo, distant.self().pos(), 0, 0, false);
            model.reset();
            model.observe(hidden, farTeam, NOW, Map.of());
            h.assertTrue(!model.invaded() && model.threat("home") == null, "stock is not an enemy");
            var depleted = view(tempo, distant.self().pos(), 0, NOW + 600, false);
            model.observe(depleted, farTeam, NOW + 20, Map.of());
            h.assertTrue(model.invaded() && model.exposure("home") > 0 && model.threat("home") == null,
                    "a missing reward changes site risk but never creates a target");
            model.clearContacts();
            model.observe(depleted, farTeam, NOW + 30, Map.of());
            h.assertTrue(model.raceValue("home", 200) > 1 && model.raceValue("home", 950) < 1
                    && model.threat("home") == null, "a new life can price timing, not target an unseen thief");
            model.observe(depleted, farTeam, NOW + 2500, Map.of());
            h.assertTrue(!model.invaded() && model.exposure("home") == 0, "old loss expires");
            model.reset();
            var quiet = view(tempo, me.pos(), 0, 0, false);
            model.observe(quiet, team, NOW, Map.of());
            model.observe(view(tempo, me.pos(), 0, NOW + 600, false), team, NOW + 20, Map.of());
            h.assertTrue(!model.invaded(), "a friendly clear does not identify an intruder");
            var twin = new CampView(null, "twin", TYPE, false, HOME.add(-5, 0, 6), false, 0, 0, -1);
            var pair = List.of(HARE, twin);
            h.assertTrue(AiAllocation.openingPartner(quiet, HARE, pair, NOW, 1, 500, 1100) == twin
                    && AiAllocation.openingPartner(quiet, HARE, pair, NOW, 1, 500, 510) == null
                    && AiAllocation.openingPartner(normal, HARE, pair, NOW, 1, 500, 1100) == null,
                    "reserve the opening pack only for an uncontested clear inside the wave window");
            var heading = view(tempo, me.pos(), 6, 0, false, HOME.add(-26, 0, 0), HARE);
            var unit = heading.enemyCues().getFirst().id();
            model.observe(heading, team, NOW, Map.of(unit, new Vec3(.30, 0, 0)));
            h.assertTrue(model.threat("home") != null && model.raceValue("home", 45) > 1,
                    "a visible approach predicts the next pickup");
            model.observe(heading, team, NOW + 6, Map.of(unit, new Vec3(-.30, 0, 0)));
            h.assertTrue(model.threat("home") == null && model.raceValue("home", 45) == 1,
                    "turning away cancels the forecast");
            model.reset();
            var low = new CampView(new UUID(31, 8), "home", TYPE, false, HOME, true, 12, 100, -1);
            var nearby = view(tempo, HOME.add(2, 0, 0), 6, 0, false, HOME.add(10, 0, 0), low);
            h.assertTrue(lastHit(nearby, true, false) != null && lastHit(nearby, false, false) == null
                    && lastHit(nearby, true, true) == null && lastHit(quiet, true, false) == null,
                    "a threatened last hit requires sight, a visible body and no emergency");
            var opposite = new CampView(null, "far", TYPE, false, MID.add(32, 0, 20), false, 0, 0, -1);
            h.assertTrue(model.exchange(hidden, opposite, farTeam.getFirst(), farTeam, NOW, -1, 10, 0) == null,
                    "no exchange without pressure");
            model.observe(distant, farTeam, NOW, Map.of());
            h.assertTrue(model.exchange(distant, opposite, farTeam.getFirst(), farTeam, NOW, -1, 10, 0) != null
                            && model.exchange(distant, opposite, farTeam.getFirst(), farTeam, NOW, -1, 10, 2) == null
                            && model.exchange(distant, opposite, farTeam.getFirst(), farTeam, NOW,
                                    NOW - AiCampPressure.EXCHANGE_TICKS, 10, 0) == null,
                    "safe trade and missing enemy veto");
        }
    }

    private static AiFarmTarget lastHit(AiObservation obs, boolean clear, boolean urgent) {
        return AiFarmTarget.choose(obs, CharacterType.TIANXING, AiDifficulty.HARD,
                AiMacroPlanner.Directive.CLEAR_WING_CAMP, 8, 1, urgent, 3, 3, at -> clear, "home", true);
    }

    private static JointPlanner.Job order(AiObservation obs) {
        var plan = new AiAllocation(JointPlanner.RULES);
        var active = new AiAllocation.Availability(obs.self(), null, 0, 0, false, 0);
        return plan.solve(obs, AiDifficulty.HARD, NOW, AiTeamCoordinator.TeamPlan.EMPTY,
                Map.of(ID, active), Set.of(), Map.of(ID, AiDifficulty.HARD), Map.of(), new AiInvasion(), true)
                .orders().get(ID).bid().job();
    }

    private static AiObservation view(MatchTempo tempo, Vec3 pos, int foeLevel, long spawn, boolean emergency) {
        return view(tempo, pos, foeLevel, spawn, emergency, HOME, HARE);
    }

    private static AiObservation view(MatchTempo tempo, Vec3 pos, int foeLevel, long spawn, boolean emergency,
                                      Vec3 enemy, CampView site) {
        return view(tempo, pos, foeLevel, spawn, emergency, enemy, site, false);
    }

    private static AiObservation view(MatchTempo tempo, Vec3 pos, int foeLevel, long spawn, boolean emergency,
                                      Vec3 enemy, CampView site, boolean two) {
        var me = new AiObservation.SelfState(ID, Faction.GUARDIAN, "tianxing", Role.ASSASSIN, pos,
                pos.add(0, 1.62, 0), Vec3.ZERO, 0, 0, 100, 100, 0, 100, 100, 6, 100, 0,
                true, false, null, false, false, false, false, false, false, false, false, false, false, false,
                new int[5], new int[]{1, 1, 1, 1, 1});
        var ally = new AiObservation.AllyHeroView(new UUID(78, 2), "hanze", Role.MAGE,
                MID, Vec3.ZERO, 100, 100, 0, true, 0, false, false, 6);
        var arena = new AiObservation.ArenaContext(NOW, tempo, MID.add(-125, 0, 0), MID.add(125, 0, 0),
                MID.add(-100, 0, 0), MID.add(100, 0, 0), List.of(MID.add(-110, 0, 0), MID.add(110, 0, 0)),
                false, false, false, 3, 0, Map.of("home", new Availability(TYPE, spawn)), null);
        var foe = new EnemyCue(new UUID(78, 4), Role.MAGE, enemy, 1, 1, 0, foeLevel,
                true, true, false, false, false, false, false, false, false, 2, 0);
        var second = new EnemyCue(new UUID(78, 5), Role.MAGE, enemy.add(0, 0, 5), 1, 1, 0, foeLevel,
                true, true, false, false, false, false, false, false, false, 2, 0);
        var crystal = new ObjectiveView(new UUID(78, 7), "CRYSTAL", Faction.GUARDIAN, 4,
                arena.ownCrystal(), 2000, 14000, null, 16);
        var wave = new ObjectiveView(new UUID(78, 9), "MELEE", Faction.DESTRUCTION, 0,
                arena.ownCrystal().add(2, 0, 0), 100, 100, null, 0);
        var brush = new BrushInfo("fork", new BlockPos(7,64,18), new BlockPos(9,66,21));
        return new AiObservation(NOW, me, List.of(ally), List.of(), emergency ? List.of(crystal, wave) : List.of(),
                List.of(site), List.of(), List.of(), List.of(), arena, foeLevel == 0 ? List.of() : two ? List.of(foe, second) : List.of(foe),
                AiObservation.OwnerHints.NONE, List.of(), List.of(), List.of(), List.of(), List.of(),
                new AiObservation.Scouting(List.of(brush), List.of(), List.of()));
    }
}
