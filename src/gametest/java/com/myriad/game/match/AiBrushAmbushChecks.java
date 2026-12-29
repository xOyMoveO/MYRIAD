package com.myriad.game.match;

import com.myriad.game.Faction;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPool.Role;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.ParticipantType;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiObservation.AllyHeroView;
import com.myriad.game.ai.engine.AiObservation.EnemyHeroView;
import com.myriad.game.ai.engine.AiObservation.ObjectiveView;
import com.myriad.game.ai.engine.AiObservation.Scouting;
import com.myriad.game.ai.engine.AiReactionBuffer;
import com.myriad.game.ai.tactics.AiBrushAmbush;
import com.myriad.game.ai.tactics.AiMacroPlanner.Directive;
import com.myriad.game.ai.tactics.AiTeamCoordinator.PlayCall;
import com.myriad.game.ai.tactics.AiTeamCoordinator.TeamPlan;
import com.myriad.game.arena.MatchTempo;
import com.myriad.game.arena.TacticalSupplySystem.DeviceView;
import com.myriad.game.lane.VisionSystem.BrushInfo;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** Pure seat decisions. The imported-arena checks separately exercise perception and navigation. */
final class AiBrushAmbushChecks {
    private static final UUID SELF = new UUID(1, 1), TARGET = new UUID(2, 1);
    private static final long NOW = 2000;
    private static final Vec3 MID = new Vec3(.5, 81, .5), GRASS = MID.add(0, 0, 20);
    private static final Vec3 ENEMY = GRASS.add(9, 0, 0), WEST = new Vec3(-.24, 0, 0);
    private static final BrushInfo PATCH = new BrushInfo("fork", new BlockPos(-2, 81, 19), new BlockPos(2, 83, 21));
    private static final Scouting PATCHES = new Scouting(List.of(PATCH), List.of(), List.of());
    private static final MatchSeat HARD = seat(AiDifficulty.HARD), NORMAL = seat(AiDifficulty.NORMAL);

    private AiBrushAmbushChecks() {}

    static void verify() {
        var ai = new AiBrushAmbush();
        var entering = view(NOW, GRASS.add(0, 0, 5), ENEMY, WEST, PATCHES);
        var plan = ai.plan(entering, null, HARD, TeamPlan.EMPTY, NOW);
        check(plan != null && plan.directive() == Directive.BRUSH_AMBUSH && plan.goal().equals(GRASS)
                && !ai.holding() && ai.watchPoint() == null, "intercept the observed path at grass feet");
        var inside = view(NOW + 10, GRASS, ENEMY.add(-2, 0, 0), WEST, PATCHES);
        check(ai.interrupt(inside, NOW + 10) && ai.plan(inside, null, HARD, TeamPlan.EMPTY, NOW + 10) != null
                && ai.holding() && ai.watchPoint().equals(ENEMY), "switch to a stationary watch at the original approach");
        var close = view(NOW + 18, GRASS, GRASS.add(5, 0, 0), WEST, PATCHES);
        check(ai.interrupt(close, NOW + 18) && ai.plan(close, null, HARD, TeamPlan.EMPTY, NOW + 18) == null
                && !ai.active() && !ai.holding(), "legal contact immediately returns control to combat");
        check(ai.plan(view(NOW + 20, GRASS, ENEMY, WEST, PATCHES), null, HARD, TeamPlan.EMPTY, NOW + 20) == null,
                "a break cannot re-arm on the next planning tick");
        ai.reset();
        var ready = view(NOW, GRASS, ENEMY, WEST, PATCHES);
        check(ai.plan(ready, null, seat(AiDifficulty.EASY), TeamPlan.EMPTY, NOW) == null
                && ai.plan(view(NOW, GRASS, ENEMY, WEST, Scouting.NONE), null, HARD, TeamPlan.EMPTY, NOW) == null,
                "easy and maps without tactical grass keep ordinary tactics");
        check(ai.plan(ready, null, NORMAL, TeamPlan.EMPTY, NOW) != null && ai.holding(), "normal can set a short ambush");
        var exposed = new Scouting(List.of(PATCH), List.of(), List.of(), true);
        var seen = view(NOW + 1, GRASS, ENEMY, WEST, exposed);
        check(ai.interrupt(seen, NOW + 1) && ai.plan(seen, null, NORMAL, TeamPlan.EMPTY, NOW + 1) == null,
                "an exposed HUD ends the hold");
        ai.reset();
        check(ai.plan(ready, null, HARD, TeamPlan.EMPTY, NOW) != null
                && ai.interrupt(view(NOW + 1, GRASS, ENEMY, WEST.scale(-1), PATCHES), NOW + 1),
                "visible reversal cancels the cut-off");
        ai.reset();
        var wave = new ObjectiveView(new UUID(7, 1), "MELEE", Faction.DESTRUCTION, 1, MID, 20, 100, null, 0, true);
        check(ai.plan(frame(NOW, GRASS, ENEMY, WEST, PATCHES, MID, List.of(wave)), null, HARD, TeamPlan.EMPTY, NOW) == null,
                "do not sit out a collectible wave");
        var bait = GRASS.add(-4, 0, 0);
        var counter = frame(NOW, GRASS, ENEMY, WEST, PATCHES, bait, List.of());
        plan = ai.plan(counter, null, HARD, TeamPlan.EMPTY, NOW);
        check(plan != null && plan.reason().equals("brush_counter"), "interpose on an approach to a teammate");
        ai.reset();
        var flank = frame(NOW, GRASS.add(0, 0, 6), GRASS.add(-8, 0, 0), WEST.scale(-1),
                PATCHES, GRASS.add(-11, 0, 0), List.of());
        plan = ai.plan(flank, null, HARD, TeamPlan.EMPTY, NOW);
        check(plan != null && plan.reason().equals("brush_flank"), "cut off a retreat beside the ally's fight");
        firstSight();
        screenOnReturn();
        memoryAndExpiry();
        support();
    }

    private static void screenOnReturn() {
        var ai = new AiBrushAmbush();
        Vec3 fight = MID.add(3, 0, 2);
        var returning = view(NOW, GRASS.add(0, 0, 8), fight, Vec3.ZERO, PATCHES);
        var plan = ai.plan(returning, null, HARD, TeamPlan.EMPTY, NOW);
        check(plan != null && "brush_screen".equals(plan.reason()) && GRASS.equals(plan.goal()),
                "a returning roamer approaches the ally's visible skirmish through nearby cover");
        check(ai.plan(view(NOW + 30, GRASS, fight, Vec3.ZERO, PATCHES), null, HARD, TeamPlan.EMPTY, NOW + 30) != null
                && ai.holding() && ai.interrupt(view(NOW + 38, GRASS, fight, Vec3.ZERO, PATCHES), NOW + 38),
                "a screened approach only pauses to check the exit");
        ai.reset();
        check(ai.plan(view(NOW, MID.add(0, 0, 13), fight, Vec3.ZERO, PATCHES), null, HARD,
                TeamPlan.EMPTY, NOW) == null, "do not backtrack away from a teammate for cover");
    }

    private static void firstSight() {
        var ai = new AiBrushAmbush();
        var facing = GRASS.add(0, 0, -9);
        var still = view(NOW, GRASS, facing, Vec3.ZERO, PATCHES);
        check(ai.plan(still, null, NORMAL, TeamPlan.EMPTY, NOW) == null
                && ai.plan(still, null, HARD, TeamPlan.EMPTY, NOW) != null,
                "only hard provisionally waits on a personally observed approach facing the entrance");
        check(ai.interrupt(view(NOW + 9, GRASS, facing, Vec3.ZERO, PATCHES), NOW + 9),
                "no motion confirming the initial heading releases the hold");
        ai.reset();
        var outside = GRASS.add(3, 0, -1);
        check(ai.plan(view(NOW, outside, GRASS.add(-12, 0, -1), Vec3.ZERO, PATCHES), null,
                HARD, TeamPlan.EMPTY, NOW) == null, "a stationary enemy facing across the path is not an approach");
        var tower = new ObjectiveView(new UUID(7, 2), "TOWER", Faction.DESTRUCTION, 1,
                GRASS.add(15, 0, 0), 500, 500, null, 16);
        check(ai.plan(frame(NOW, GRASS, ENEMY, WEST, PATCHES, MID, List.of(tower)), null, HARD,
                TeamPlan.EMPTY, NOW) == null, "never wait inside hostile tower range");
    }

    private static void memoryAndExpiry() {
        var memory = new AiReactionBuffer(AiDifficulty.HARD, 45);
        memory.ingest(view(NOW, GRASS, ENEMY, WEST, PATCHES), NOW);
        memory.ingest(view(NOW + 1, GRASS, null, Vec3.ZERO, PATCHES), NOW + 1);
        memory.flushAvailable(NOW + 6);
        var lost = memory.latestAvailable();
        var ai = new AiBrushAmbush();
        check(lost.visibleEnemies().isEmpty() && ai.plan(lost, memory, HARD, TeamPlan.EMPTY, NOW + 6) != null
                && ENEMY.equals(ai.watchPoint()), "a released, frozen last sight suggests the same entrance");
        check(ai.interrupt(lost, NOW + 23) && ai.plan(lost, memory, HARD, TeamPlan.EMPTY, NOW + 23) == null,
                "lost-sight time is charged from the observation, not the decision");
        ai.reset();
        memory.markPortalVanish(TARGET, NOW + 6);
        check(ai.plan(lost, memory, HARD, TeamPlan.EMPTY, NOW + 6) == null, "portal loss supplies no walking route");
        for (var seat : List.of(NORMAL, HARD)) {
            ai.reset();
            for (int i = 0; i <= 40; i += 4) {
                var plan = ai.plan(view(NOW + i, GRASS, ENEMY, WEST, PATCHES), null, seat, TeamPlan.EMPTY, NOW + i);
                check((plan != null) == (i < (seat == HARD ? 38 : 24)), "continuous reports cannot refresh hold time");
            }
        }
    }

    private static void support() {
        var obs = view(NOW, GRASS, null, Vec3.ZERO, PATCHES);
        var camp = GRASS.add(0, 0, 29);
        Vec3 at = AiBrushAmbush.supportBrush(obs, MID, camp);
        check(GRASS.equals(at) && AiBrushAmbush.supportBrush(obs, MID, camp.add(0, 0, 12)) == null,
                "a nearby assigned route can cover the camp, a distant patch cannot");
        var team = new TeamPlan(NOW, PlayCall.INVADE_CAMP, MID, null, "", SELF, at, new UUID(1, 3),
                "pair", camp, 0, 1.2f, false, false);
        var ai = new AiBrushAmbush();
        check(ai.plan(obs, null, NORMAL, team, NOW) == null && ai.plan(obs, null, HARD, team, NOW) != null
                && camp.equals(ai.watchPoint()), "only the assigned hard lookout covers an invasion");
        check(!ai.interrupt(obs, NOW + 90) && ai.interrupt(obs, NOW + 280),
                "the guard can cover the assigned raid but cannot wait beyond the team limit");
        ai.reset();
        var trap = new Scouting(List.of(PATCH), List.of(), List.of(new DeviceView(GRASS.add(0, 0, -9), true)));
        check(ai.plan(view(NOW, MID, null, Vec3.ZERO, trap), null, HARD, team, NOW) == null,
                "do not cross a discovered trap to reach a safe-looking post");
        check(ai.plan(obs, null, HARD, team, NOW) != null, "a fresh safe assignment can be accepted");
        var ward = new Scouting(List.of(PATCH), List.of(), List.of(new DeviceView(GRASS, false)));
        var detected = view(NOW + 1, GRASS, null, Vec3.ZERO, ward);
        check(GRASS.equals(AiBrushAmbush.supportBrush(detected, MID, camp))
                && ai.interrupt(detected, NOW + 1) && ai.plan(detected, null, HARD, team, NOW + 1) == null,
                "a discovered ward is personal evidence and can veto the public assignment");
    }

    private static AiObservation view(long tick, Vec3 feet, Vec3 enemy, Vec3 velocity, Scouting scouting) {
        return frame(tick, feet, enemy, velocity, scouting, MID, List.of());
    }

    private static AiObservation frame(long tick, Vec3 feet, Vec3 enemy, Vec3 velocity, Scouting scouting,
                                       Vec3 friend, List<ObjectiveView> objectives) {
        var self = new AiObservation.SelfState(SELF, Faction.GUARDIAN, "yingxiao", Role.ASSASSIN,
                feet, feet.add(0, 1.6, 0), Vec3.ZERO, 0, 0, 100, 100, 0, 100, 100, 6, 0, 0,
                true, false, scouting.brushAt(feet), false, false, false, false, false,
                false, false, false, false, false, false, new int[5], new int[]{1, 1, 1, 1, 1});
        var allies = List.of(ally(2, MID.add(-4, 0, 0)), ally(3, friend));
        var enemies = enemy == null ? List.<EnemyHeroView>of()
                : List.of(new EnemyHeroView(TARGET, "luoxia", Role.RANGED_DPS, enemy, velocity, 0,
                        75, 100, 0, false, false, null, tick));
        var arena = new AiObservation.ArenaContext(tick, MatchTempo.CHERRY_V3,
                MID.add(-116, 0, 0), MID.add(116, 0, 0), MID.add(-95, 0, 0), MID.add(95, 0, 0),
                List.of(MID.add(-95, 0, 0), MID.add(95, 0, 0)), false, false, false, 3, 0);
        return new AiObservation(tick, self, allies, enemies, objectives, List.of(), List.of(), List.of(),
                List.of(), arena, List.of(), AiObservation.OwnerHints.NONE, List.of(), List.of(), List.of(),
                List.of(), List.of(), scouting);
    }

    private static AllyHeroView ally(int id, Vec3 pos) {
        return new AllyHeroView(new UUID(1, id), "hanze", Role.MAGE, pos, Vec3.ZERO, 100, 100, 0, true, 0, false, false);
    }

    private static MatchSeat seat(AiDifficulty tier) {
        return new MatchSeat(new UUID(3, 0), 0, ParticipantType.AI, SELF, "scout", "scout",
                Faction.GUARDIAN, "yingxiao", tier, null);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
