package com.myriad.game.match;

import com.myriad.character.AttributeSpecializations.Option;
import com.myriad.character.CharacterType;
import com.myriad.game.Faction;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.ai.engine.AiDuelTactics;
import com.myriad.game.ai.engine.AiMicroEngine.Stance;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiReactionBuffer;
import com.myriad.game.ai.tactics.AiProgressionManager;
import com.myriad.game.arena.MatchTempo;
import com.myriad.game.duel.DuelArena;
import com.myriad.game.duel.DuelBots;
import com.myriad.game.duel.DuelBuild;
import java.util.List;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** Server-only checks. No map installation or lane objectives are involved. */
final class DuelBotChecks {
    private DuelBotChecks() {}

    static void run(ArenaFixtureChecks.Suite suite) {
        var core = DuelArena.center();
        suite.check(AiDuelTactics.improvesSafety(core.add(12, 4, 0), core.add(9, 0, 0), 6)
                        && !AiDuelTactics.improvesSafety(core.add(12, 4, 0), core.add(13, 0, 0), 6)
                        && !AiDuelTactics.improvesSafety(core, core.add(7, 20, 0), 6)
                        && AiDuelTactics.improvesSafety(core, core.add(4, 20, 0), 6),
                "dash and dodge gates permit partial re-entry and use horizontal distance");
        for (AiDifficulty tier : AiDifficulty.values()) {
            brushDecisions(suite, tier);
            var first = new AiDuelTactics(tier, null);
            if (tier != AiDifficulty.EASY) {
                var front = DuelBots.loadout(CharacterType.HUZUO, CharacterType.CHIXIAO, first);
                var trick = DuelBots.loadout(CharacterType.HUZUO, CharacterType.YINGXIAO, first);
                var chase = DuelBots.loadout(CharacterType.HUZUO, CharacterType.LUOXIA, first);
                suite.check(trick.branches() == 7 && (chase.branches() & 2) == 0,
                        tier + " brings decoys against stealth and a bridge against range");
                if (tier == AiDifficulty.NORMAL) {
                    suite.check(front.rank(0) == 5 && (front.branches() & 1) == 0,
                            "Normal uses the original Q route against frontliners");
                } else {
                    var relay = DuelBots.loadout(CharacterType.HUZUO, CharacterType.QINGLUO, first);
                    var melee = DuelBots.loadout(CharacterType.HUZUO, CharacterType.SHUO, first);
                    suite.check(melee.branches() == 1 && melee.attribute(3) >= 4
                                    && melee.specialization(3) == Option.STEELBONE.choice
                                    && melee.specialization(4) == Option.COMBO.choice
                                    && melee.rank(3) == 3 && melee.pointsLeft() == 0 && melee.spent() <= DuelBuild.BUDGET,
                            "Hard twins retain bridge, opening and physical protection against a melee duel");
                    suite.check(chase.branches() == 0 && chase.rank(0) == 5 && chase.attribute(2) == 4
                                    && chase.specialization(2) == Option.LIGHTFOOT.choice
                                    && chase.pointsLeft() == 0 && chase.spent() <= DuelBuild.BUDGET,
                            "Hard twins chase a ranged carry with the full relay and attack speed");
                    suite.check(front.branches() == 7 && front.attribute(3) == 4
                                    && front.specialization(3) == Option.STEELBONE.choice && front.rank(0) < relay.rank(0)
                                    && front.pointsLeft() == 0 && front.spent() <= DuelBuild.BUDGET,
                            "Hard avoids exposing both bodies during Opening against a vanguard");
                    suite.check(relay.branches() == 0 && relay.rank(0) == 5
                                    && relay.rank(1) == 5 && relay.rank(2) == 2 && relay.rank(3) == 3
                                    && relay.attribute(0) == 6 && relay.attribute(2) == 3
                                    && relay.attribute(3) == 1 && relay.attribute(4) == 2
                                    && relay.specialization(0) == Option.ARMOR_PIERCE.choice
                                    && chase.attribute(3) >= 4 && trick.attribute(3) >= 4,
                            "budgeted hard relay against supports, keep armor against carries and divers");
                }
                var jie = DuelBots.loadout(CharacterType.JIE, CharacterType.CHIXIAO, first);
                suite.check(jie.branches() == 7 && jie.attribute(2) >= 4
                                && jie.specialization(0) == Option.ARMOR_PIERCE.choice,
                        tier + " builds attack speed and armor pierce for Rift Barrier against a frontliner");
                var spell = DuelBots.loadout(CharacterType.HANZE, CharacterType.TIANXING, first);
                var physical = DuelBots.loadout(CharacterType.HANZE, CharacterType.RIVET, first);
                suite.check(spell.specialization(3) == 2 && physical.specialization(3) == 1
                                && spell.attribute(3) > physical.attribute(3),
                        tier + " adapts spending and armor to the revealed opposing hero");
            }
            var memory = new AiReactionBuffer(tier, 701);
            var center = DuelArena.center();
            var enemy = new AiObservation.EnemyHeroView(new UUID(0, 2), "yingxiao", AiHeroPool.Role.ASSASSIN,
                    center.add(4, 0, 0), Vec3.ZERO, 0, 50, 100, 100, false, true, null, 10);
            var opening = frame(10, center, 100, List.of(enemy));
            memory.ingest(opening, 10);
            suite.check(memory.latestAvailable() == null, tier + " does not read an unreleased enemy");
            memory.flushAvailable(23);
            var seen = memory.latestAvailable();
            var trade = first.decide(seen, memory, 23, 23, 24);
            suite.check(trade.moveGoal().distanceTo(enemy.pos()) < com.myriad.character.skills.luoxia.LuoxiaBow.NORMAL_RANGE,
                    tier + " keeps normal arrows in range while weaving");
            suite.check(trade.focusEnemyId().equals(enemy.id()),
                    tier + " acquires a visible enemy with no lane, crystal, team or fountain");
            var hidden = frame(24, center, 100, List.of());
            memory.ingest(hidden, 24);
            memory.flushAvailable(37);
            var pursuit = first.decide(memory.latestAvailable(), memory, 37, 37, 24);
            suite.check(pursuit.stance() == Stance.PURSUE_LAST_KNOWN && pursuit.moveGoal().equals(enemy.pos()),
                    tier + " searches only the last released location");
            var outer = frame(50, center.add(20, 0, 0), 72, List.of(enemy));
            suite.check(first.decide(outer, memory, 50, 1300, 18).moveGoal().equals(center),
                    tier + " returns inside the shrinking ring even with a target");
            first.decide(frame(70, center.add(20, 0, 0), 34, List.of(enemy)), memory, 70, 1310, 18);
            var next = new AiDuelTactics(tier, first);
            suite.check(next.holdCenter() == (tier == AiDifficulty.HARD)
                            && next.alternate() == (tier == AiDifficulty.HARD),
                    tier + " only hard adapts after repeated damage at the edge");
            var finish = frame(1750, center, 35, List.of(enemy));
            suite.check(next.decide(finish, memory, 1750, 1750, 6).stance() == Stance.ENGAGE,
                    tier + " behind in the final circle commits even against shields");
            suite.check(next.decide(opening, memory, 1751, 1751, 6).stance() == Stance.RETREAT,
                    tier + " ahead in actual HP protects the lead");
            for (var hero : CharacterType.playableValues()) {
                var firstBuild = DuelBots.loadout(hero, CharacterType.YINGXIAO, first);
                var secondBuild = DuelBots.loadout(hero, CharacterType.YINGXIAO, next);
                for (var build : List.of(firstBuild, secondBuild)) {
                    var round = build == firstBuild ? first : next;
                    var policy = new AiProgressionManager(hero, round.alternate(),
                            com.myriad.game.ai.tactics.AiBranches.duel(hero, CharacterType.YINGXIAO, round)).build();
                    suite.check(build.specialization(1) != Option.BLESSING.choice,
                            tier + " no teammate-only specialization in duels " + hero);
                    suite.check(build.pointsLeft() == 0 && build.spent() <= DuelBuild.BUDGET
                                    && DuelBuild.decode(build.encode()) != null
                                    && build.node(-1).getId().equals(policy.passiveId())
                                    && build.node(2).getId().equals(policy.majorId())
                                    && build.node(3).getId().equals(policy.ultimateId()),
                            tier + " legal 15-point policy " + hero);
                    suite.check(build.supply(0) + build.supply(1) == 2 && build.supply(2) == 1
                                    && build.supply(3) + build.supply(4) == 1
                                    && build.supply(4) == (tier == AiDifficulty.EASY ? 0 : 1),
                            tier + " counter-buy and inventory limits " + hero);
                }
                if (tier == AiDifficulty.EASY) {
                    suite.check(firstBuild.encode().equals(DuelBots.loadout(hero, hero, next).encode()),
                            "Easy keeps its initial plan against any opponent " + hero);
                }
            }
        }
    }

    private static void brushDecisions(ArenaFixtureChecks.Suite suite, AiDifficulty tier) {
        var center = DuelArena.center();
        var memory = new AiReactionBuffer(tier, 491);
        var tactics = new AiDuelTactics(tier, null);
        var bushes = DuelArena.brushes().stream().map(b -> new com.myriad.game.lane.VisionSystem.BrushInfo(
                b.min().toString(), b.min(), b.max())).toList();
        var clear = new AiObservation.Scouting(bushes, List.of(), List.of());
        var exposed = new AiObservation.Scouting(bushes, List.of(), List.of(), true);
        var start = frame(400, center, 100, List.of(), clear);
        var search = tactics.decide(start, memory, 400, 400, 24);
        String first = clear.brushAt(search.moveGoal());
        suite.check(first != null && search.focusEnemyId() == null && !search.blindCastOpportunity(),
                tier + " sweeps brush immediately without inventing a target");
        var checked = frame(445, search.moveGoal(), 100, List.of(), clear);
        var other = tactics.decide(checked, memory, 445, 445, 24);
        suite.check(clear.brushAt(other.moveGoal()) != null && !first.equals(clear.brushAt(other.moveGoal())),
                tier + " changes patches after clearing one");
        var covered = new AiObservation.Scouting(bushes, List.of(search.moveGoal()), List.of());
        var warded = new AiDuelTactics(tier, null).decide(frame(450, center, 100, List.of(), covered), memory, 450, 450, 24);
        suite.check(other.moveGoal().equals(warded.moveGoal()), "Skip the patch already covered by our ward");
        var wound = new AiDuelTactics(tier, null);
        var wait = wound.decide(frame(460, search.moveGoal(), 25, List.of(), clear), memory, 460, 460, 24);
        if (tier != AiDifficulty.EASY) suite.check(wait.protectConcealment(), "Hold only while actually concealed");
        var leave = wound.decide(frame(461, search.moveGoal(), 25, List.of(), exposed), memory, 461, 461, 24);
        suite.check(leave.stance() == Stance.RETREAT && !leave.protectConcealment() && leave.focusEnemyId() == null
                        && clear.brushAt(leave.moveGoal()) == null && leave.moveGoal().distanceTo(search.moveGoal()) > 5,
                tier + " abandons exposed cover without learning who found it");
        var ring = tactics.decide(frame(1300, center, 100, List.of(), clear), memory, 1300, 1300, 9);
        suite.check(ring.moveGoal().distanceTo(center) < 9, "Search never leaves the ring");
    }

    private static AiObservation frame(long tick, Vec3 pos, float hp, List<AiObservation.EnemyHeroView> enemies) {
        return frame(tick, pos, hp, enemies, AiObservation.Scouting.NONE);
    }

    private static AiObservation frame(long tick, Vec3 pos, float hp, List<AiObservation.EnemyHeroView> enemies,
                                       AiObservation.Scouting scouting) {
        var self = new AiObservation.SelfState(new UUID(0, 1), Faction.DESTRUCTION, "luoxia",
                AiHeroPool.Role.RANGED_DPS, pos, pos.add(0, 1.6, 0), Vec3.ZERO, 0, 0,
                hp, 100, 0, 100, 100, 15, 0, 0, true, false, scouting.brushAt(pos),
                false, false, false, false, false, false, false, false, false, false, false,
                new int[4], new int[]{5, 3, 4, 3});
        var arena = new AiObservation.ArenaContext(tick, MatchTempo.STANDARD,
                null, null, null, null, List.of(), true, false, false, 1, 0);
        return new AiObservation(tick, self, List.of(), enemies, List.of(), List.of(), List.of(), List.of(),
                List.of(), arena, List.of(), AiObservation.OwnerHints.NONE, List.of(), List.of(), List.of(),
                List.of(), List.of(), scouting);
    }
}
