package com.myriad.game.ai.tactics;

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
        for (var tempo : List.of(MatchTempo.CHERRY_V3, MatchTempo.CLOUDFORGE_V1)) {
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
            model.observe(depleted, farTeam, NOW + 2500, Map.of());
            h.assertTrue(!model.invaded() && model.exposure("home") == 0, "old loss expires");
            model.reset();
            var quiet = view(tempo, me.pos(), 0, 0, false);
            model.observe(quiet, team, NOW, Map.of());
            model.observe(view(tempo, me.pos(), 0, NOW + 600, false), team, NOW + 20, Map.of());
            h.assertTrue(!model.invaded(), "a friendly clear does not identify an intruder");
            var opposite = new CampView(null, "far", TYPE, false, MID.add(32, 0, 20), false, 0, 0, -1);
            h.assertTrue(model.exchange(hidden, opposite, farTeam.getFirst(), farTeam, NOW, -1, 10, 0) == null,
                    "no exchange without pressure");
            model.observe(distant, farTeam, NOW, Map.of());
            h.assertTrue(model.exchange(distant, opposite, farTeam.getFirst(), farTeam, NOW, -1, 10, 0) != null
                            && model.exchange(distant, opposite, farTeam.getFirst(), farTeam, NOW, -1, 10, 2) == null,
                    "safe trade and missing enemy veto");
        }
    }

    private static JointPlanner.Job order(AiObservation obs) {
        var plan = new AiAllocation(JointPlanner.RULES);
        var active = new AiAllocation.Availability(obs.self(), null, 0, 0, false, 0);
        return plan.solve(obs, AiDifficulty.HARD, NOW, AiTeamCoordinator.TeamPlan.EMPTY,
                Map.of(ID, active), Set.of(), Map.of(ID, AiDifficulty.HARD), Map.of(), new AiInvasion(), true)
                .orders().get(ID).bid().job();
    }

    private static AiObservation view(MatchTempo tempo, Vec3 pos, int foeLevel, long spawn, boolean emergency) {
        var me = new AiObservation.SelfState(ID, Faction.GUARDIAN, "tianxing", Role.ASSASSIN, pos,
                pos.add(0, 1.62, 0), Vec3.ZERO, 0, 0, 100, 100, 0, 100, 100, 6, 100, 0,
                true, false, null, false, false, false, false, false, false, false, false, false, false, false,
                new int[5], new int[]{1, 1, 1, 1, 1});
        var ally = new AiObservation.AllyHeroView(new UUID(78, 2), "hanze", Role.MAGE,
                MID, Vec3.ZERO, 100, 100, 0, true, 0, false, false, 6);
        var arena = new AiObservation.ArenaContext(NOW, tempo, MID.add(-125, 0, 0), MID.add(125, 0, 0),
                MID.add(-100, 0, 0), MID.add(100, 0, 0), List.of(MID.add(-110, 0, 0), MID.add(110, 0, 0)),
                false, false, false, 3, 0, Map.of("home", new Availability(TYPE, spawn)), null);
        var foe = new EnemyCue(new UUID(78, 4), Role.MAGE, HOME, 1, 1, 0, foeLevel,
                true, true, false, false, false, false, false, false, false, 2, 0);
        var crystal = new ObjectiveView(new UUID(78, 7), "CRYSTAL", Faction.GUARDIAN, 4,
                arena.ownCrystal(), 2000, 14000, null, 16);
        var wave = new ObjectiveView(new UUID(78, 9), "MELEE", Faction.DESTRUCTION, 0,
                arena.ownCrystal().add(2, 0, 0), 100, 100, null, 0);
        var brush = new BrushInfo("fork", new BlockPos(7,64,18), new BlockPos(9,66,21));
        return new AiObservation(NOW, me, List.of(ally), List.of(), emergency ? List.of(crystal, wave) : List.of(),
                List.of(HARE), List.of(), List.of(), List.of(), arena, foeLevel == 0 ? List.of() : List.of(foe),
                AiObservation.OwnerHints.NONE, List.of(), List.of(), List.of(), List.of(), List.of(),
                new AiObservation.Scouting(List.of(brush), List.of(), List.of()));
    }
}
