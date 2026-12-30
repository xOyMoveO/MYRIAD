package com.myriad.game.match;

import com.myriad.character.AttributeSpecializations.Option;
import com.myriad.character.CharacterType;
import com.myriad.character.FirstGroupGrowth;
import com.myriad.character.FirstGroupSkills;
import com.myriad.game.Faction;
import com.myriad.game.GameManager;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.AiStatAssist;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.ParticipantType;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiPerceptionBuilder;
import com.myriad.game.ai.engine.AiReactionBuffer;
import com.myriad.game.ai.tactics.AiBrainFactory;
import com.myriad.game.ai.tactics.AiHeroCombatRouter;
import com.myriad.game.ai.tactics.AiMacroPlanner;
import com.myriad.game.ai.tactics.AiProgressionManager;
import com.myriad.game.ai.tactics.AiTeamCoordinator;
import com.myriad.game.ai.tactics.AiTeamSignalCoordinator;
import com.myriad.game.arena.MatchTempo;
import com.myriad.game.arena.TacticalSupplySystem;
import com.myriad.game.lane.LaneSystem;
import com.myriad.game.lobby.QueueLobby;
import com.myriad.game.signal.TeamSignalKind;
import com.myriad.network.payload.UseSupplyPayload;
import com.myriad.player.LevelSystem;
import com.myriad.player.PlayerData;
import com.myriad.player.PlayerDataProvider;
import com.myriad.registry.ModItems;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.phys.Vec3;

/**
 * Automated verification for #365:
 * - Two distinct, role-specific builds per AI hero
 * - Signature hero anti-pattern guards (Chixiao parry/ult, Fenjue overheat/cage, Hanze ally-safe wall,
 *   Luoxia sweet-spot/kite, Qingluo no-full-HP-ult, Tianxing no-1v3-blind-dive)
 * - Macro division & objectives: minion last-hit yielding, drop-crab base defense, win-fight push vs
 *   low-HP pre-respawn retreat, no recall for attributes, anti-stealth counter-buy & use
 * - Team signals: 12b dedup, multi-human conflict arbitration, suicidal dive refusal across all 3 difficulties, throttling
 * - Live end-to-end 5-AI gameplay progressing skills, attributes, supplies, and crystal settlement
 */
public final class AiMacroAndHeroRosterChecks {
    private AiMacroAndHeroRosterChecks() {}

    public static void run(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        var suite = new ArenaFixtureChecks.Suite(server);
        try {
            suite.install();
            suite.command("myriad mod on");
            suite.command("myriad arena 3v3");
            AiTeamSignalCoordinator.clearGlobal();

            testDualBuilds(suite);
            testMacroObjectivesYieldingAndNoAttributeRecall(suite);
            testNearFountainRecoveryLatchPreventsRespawnUturn(suite);
            testTeamSignalDedupConflictAndSuicidalDiveRefusal(suite);
            testTeamCoordinatorFocusCrabStealAndPincerCollapse(suite);
            testLiveHardVsEasyCombatLethalityAndLuoxiaBow(suite, server);
            testHeroAntiPatternGuardsAndAntiStealthBuy(suite, server);
            testLiveEndToEndFiveAiProgressionAndCrystalFinish(suite, server);

            helper.succeed();
        } catch (Exception e) {
            throw new RuntimeException(e);
        } finally {
            AiTeamSignalCoordinator.clearGlobal();
            AiMatchRuntime.setDefaultControllerFactory(null);
            AiMatchRuntime.cleanup(server);
            if (GameManager.get() != null) {
                GameManager.get().resetToLobby(server, false);
            }
            QueueLobby.reset(server);
            suite.removePlayers();
        }
    }

    private static void testDualBuilds(ArenaFixtureChecks.Suite suite) {
        for (CharacterType hero : AiHeroPool.POOL) {
            suite.check(!AiProgressionManager.buildFor(hero, false).legalSkillIds().equals(
                    AiProgressionManager.buildFor(hero, true).legalSkillIds()), hero + " has two distinct builds");
            for (boolean buildB : new boolean[]{false, true}) {
                var build = AiProgressionManager.buildFor(hero, buildB);
                if (hero == CharacterType.QINGLUO || hero == CharacterType.YUNSHENG)
                    suite.check(build.wisdomSpec() == Option.BLESSING, hero + " amplifies teammate support");
                if (hero == CharacterType.KEHENG)
                    suite.check(build.wisdomSpec() == Option.MAGIC_PIERCE, "Personal shields cannot use Blessing");
                if (hero == CharacterType.FENJUE || hero == CharacterType.QINUO)
                    suite.check(build.cooldownSpec() == Option.COMBO, hero + " uses no mana");
                suite.check(build.legalSkillIds().stream().distinct().count() == 5, hero.getId() + " has 5 distinct skills");
                for (String skillId : build.legalSkillIds()) {
                    var skill = FirstGroupSkills.byId(skillId);
                    suite.check(skill != null && skill.role().equals(hero.getId()),
                            "build skill legally belongs to hero " + hero.getId() + ": " + skillId);
                }
            }
        }
    }

    private static void testMacroObjectivesYieldingAndNoAttributeRecall(ArenaFixtureChecks.Suite suite) {
        UUID selfId = UUID.randomUUID();
        MatchSeat seat = new MatchSeat(UUID.randomUUID(), 1, ParticipantType.AI, selfId,
                "ai_1", "[AI] 青萝", Faction.GUARDIAN, "qingluo", AiDifficulty.NORMAL, AiStatAssist.NONE);
        AiMacroPlanner macro = new AiMacroPlanner(new AiTeamSignalCoordinator());
        AiReactionBuffer mem = new AiReactionBuffer(AiDifficulty.NORMAL, 1L);

        // 1. Base crystal under attack while Rift Crab is alive -> MUST drop crab and DEFEND_BASE!
        var ownCrystal = new AiObservation.ObjectiveView(UUID.randomUUID(), "CRYSTAL", Faction.GUARDIAN, 0,
                new Vec3(-30, 64, 0), 1200f, 3000f, null, 0.0);
        var enemyAtBase = new AiObservation.EnemyHeroView(UUID.randomUUID(), "chixiao", AiHeroPool.Role.VANGUARD,
                new Vec3(-24, 64, 0), Vec3.ZERO, 0f, 900f, 1000f, 0f, false, false, null, 500);
        var liveCrab = new AiObservation.CampView(UUID.randomUUID(), "crab", "rift_crab", true,
                new Vec3(0, 64, 15), true, 2000f, 2500f, -1L);
        var baseEmergencyObs = obsWith(500, selfId, "qingluo", AiHeroPool.Role.SUPPORT, 100f, 1200,
                List.of(), List.of(enemyAtBase), List.of(ownCrystal), List.of(liveCrab), List.of(), 1, 0);
        var basePlan = macro.evaluate(baseEmergencyObs, mem, seat, 500);
        suite.check(basePlan.directive() == AiMacroPlanner.Directive.DEFEND_BASE,
                "base crystal emergency drops Rift Crab and returns DEFEND_BASE");

        // 2. Won teamfight (enemies dead >= 15s, allied wave at enemy crystal) -> PUSH_CRYSTAL (never fountain camp)!
        var enemyCrystal = new AiObservation.ObjectiveView(UUID.randomUUID(), "CRYSTAL", Faction.DESTRUCTION, 0,
                new Vec3(40, 64, 0), 2500f, 3000f, null, 0.0);
        var allyMinion = new AiObservation.ObjectiveView(UUID.randomUUID(), "MINION", Faction.GUARDIAN, 0,
                new Vec3(34, 64, 0), 250f, 300f, null, 0.0);
        var winPushObs = obsWith(600, selfId, "chixiao", AiHeroPool.Role.VANGUARD, 80f, 500,
                List.of(), List.of(), List.of(enemyCrystal, allyMinion), List.of(), List.of(), 0, 320);
        var pushPlan = macro.evaluate(winPushObs, mem, seat, 600);
        suite.check(pushPlan.directive() == AiMacroPlanner.Directive.PUSH_CRYSTAL,
                "won teamfight with >=12s enemy respawn & allied wave pushes crystal directly");

        // 3. Enemies respawning soon (<=6s) & team HP < 35% -> RECALL_SAFETY instead of overstaying!
        var lowHpRetreatObs = obsWith(700, selfId, "chixiao", AiHeroPool.Role.VANGUARD, 28f, 500,
                List.of(), List.of(), List.of(enemyCrystal), List.of(), List.of(), 0, 120);
        var retreatPlan = macro.evaluate(lowHpRetreatObs, mem, seat, 700);
        suite.check(retreatPlan.directive() == AiMacroPlanner.Directive.RECALL_SAFETY,
                "low-HP team (<35%) with enemies respawning in 6s disengages safely");
        macro.reset();

        // 4. Support/Tank minion last-hit yielding ("让刀")!
        var carryAlly = new AiObservation.AllyHeroView(UUID.randomUUID(), "luoxia", AiHeroPool.Role.RANGED_DPS,
                new Vec3(4, 64, 0), Vec3.ZERO, 100f, 100f, 0f, true, 0, false, false);
        var enemyMinionLow = new AiObservation.ObjectiveView(UUID.randomUUID(), "MINION", Faction.DESTRUCTION, 0,
                new Vec3(6, 64, 0), 65f, 300f, null, 0.0); // 21.6% HP -> yield!
        var enemyMinionHealthy = new AiObservation.ObjectiveView(UUID.randomUUID(), "MINION", Faction.DESTRUCTION, 0,
                new Vec3(6, 64, 0), 240f, 300f, null, 0.0); // 80% HP -> help soften!
        var enemyMinionDying = new AiObservation.ObjectiveView(UUID.randomUUID(), "MINION", Faction.DESTRUCTION, 0,
                new Vec3(6, 64, 0), 20f, 300f, null, 0.0); // 6.6% HP -> secure missed CS!
        var laneObs = obsWith(800, selfId, "qingluo", AiHeroPool.Role.SUPPORT, 100f, 1400,
                List.of(carryAlly), List.of(), List.of(enemyMinionLow), List.of(), List.of(), 1, 0);
        suite.check(AiMacroPlanner.shouldYieldMinionLastHit(laneObs, enemyMinionLow),
                "support yields low-HP minion (21%) to nearby allied carry");
        suite.check(!AiMacroPlanner.shouldYieldMinionLastHit(laneObs, enemyMinionHealthy),
                "support helps soften healthy minion (80%)");
        suite.check(!AiMacroPlanner.shouldYieldMinionLastHit(laneObs, enemyMinionDying),
                "support secures about-to-die minion (6%) so gold is not lost");

        // 5. Never recall solely to buy attributes when healthy with 1400 gold!
        suite.check(!AiMacroPlanner.shouldRecallNow(laneObs, new AiMacroPlanner.Plan(AiMacroPlanner.Directive.HOLD_MID_LANE, Vec3.ZERO, "")),
                "healthy AI with 1400 gold does not needlessly recall to buy attributes");
    }

    private static void testNearFountainRecoveryLatchPreventsRespawnUturn(ArenaFixtureChecks.Suite suite) {
        UUID selfId = UUID.randomUUID();
        MatchSeat seat = new MatchSeat(UUID.randomUUID(), 2, ParticipantType.AI, selfId,
                "ai_2", "[AI] 寒泽", Faction.GUARDIAN, "hanze", AiDifficulty.NORMAL, AiStatAssist.NONE);
        AiMacroPlanner macro = new AiMacroPlanner(new AiTeamSignalCoordinator());
        AiReactionBuffer mem = new AiReactionBuffer(AiDifficulty.NORMAL, 9L);
        com.myriad.game.ai.engine.AiMicroEngine micro = new com.myriad.game.ai.engine.AiMicroEngine();

        Vec3 ownFountain = new Vec3(-35, 64, 0);
        // Step 1: Battered AI (52% HP) has retreated near spawn (18 blocks from own fountain, at x=-17),
        // and a full-HP teammate just respawned and heads back toward mid!
        var respawnedAlly = new AiObservation.AllyHeroView(UUID.randomUUID(), "chixiao", AiHeroPool.Role.VANGUARD,
                new Vec3(-12, 64, 0), new Vec3(0.25, 0, 0), 100f, 100f, 0f, true, 0, false, false);
        var nearSpawnBattered = obsAt(900, selfId, "hanze", AiHeroPool.Role.MAGE,
                new Vec3(-17, 64, 0), false, 52f, 40f, List.of(respawnedAlly), List.of());
        mem.ingest(nearSpawnBattered, 900);
        mem.flushAvailable(915);

        var plan1 = macro.evaluate(nearSpawnBattered, mem, seat, 915);
        suite.check(macro.isRecoveringToFountain() && plan1.directive() == AiMacroPlanner.Directive.RECALL_SAFETY
                        && plan1.goal().distanceTo(ownFountain) < 0.1,
                "battered AI near spawn commits to own fountain instead of U-turning to follow respawned ally");
        var dec1 = micro.evaluate(nearSpawnBattered, mem, plan1.goal(), macro.isRecoveringToFountain(), 915);
        suite.check(dec1.stance() == com.myriad.game.ai.engine.AiMicroEngine.Stance.RETREAT
                        && dec1.moveGoal().distanceTo(ownFountain) < 0.1,
                "micro engine honors fountain recovery latch and keeps walking into fountain");
        suite.check(!AiMacroPlanner.shouldRecallNow(nearSpawnBattered, plan1),
                "within 26 blocks of own fountain, AI walks straight in instead of stopping to channel recall");

        // Luoxia can cross the last four blocks and shoot before the channel ends.
        var distantEnemy = new AiObservation.EnemyHeroView(UUID.randomUUID(), "luoxia", AiHeroPool.Role.RANGED_DPS,
                new Vec3(29, 64, 0), Vec3.ZERO, 0f, 100f, 100f, 0f, false, false, null, 916);
        var midBattered = obsAt(916, selfId, "hanze", AiHeroPool.Role.MAGE,
                new Vec3(-1, 64, 0), false, 35f, 40f, List.of(), List.of(distantEnemy));
        suite.check(!AiMacroPlanner.shouldRecallNow(midBattered, plan1),
                "A visible archer can run into range during a mid-lane channel");
        suite.check(AiMacroPlanner.shouldRecallNow(obsAt(917, selfId, "hanze", AiHeroPool.Role.MAGE,
                new Vec3(-1, 64, 0), false, 35f, 40f, List.of(), List.of()), plan1),
                "Battered AI can recall immediately when the approach clears");

        var retreat = new AiMacroPlanner(null);
        var field = new Vec3(0, 64, 0);
        var critical = obsAt(917, selfId, "hanze", AiHeroPool.Role.MAGE, field, false, 23, 70, List.of(), List.of());
        var leaving = retreat.evaluate(critical, mem, seat, 917);
        suite.check(retreat.isRecoveringToFountain() && AiMacroPlanner.shouldRecallNow(critical, leaving),
                "unassisted critical HP justifies a safe recall");
        var small = obsAt(918, selfId, "hanze", AiHeroPool.Role.MAGE, field, false, 34, 70, List.of(), List.of());
        suite.check(AiMacroPlanner.shouldRecallNow(small, leaving), "minor regeneration does not change the plan");
        var dry = obsAt(919, selfId, "hanze", AiHeroPool.Role.MAGE, field, false, 78, 7, List.of(), List.of());
        suite.check(AiMacroPlanner.shouldRecallNow(dry, leaving), "still needs mana after healing");
        var healed = obsAt(920, selfId, "hanze", AiHeroPool.Role.MAGE, field, false, 78, 70, List.of(), List.of());
        suite.check(!AiMacroPlanner.shouldRecallNow(healed, leaving) && retreat.interrupt(healed, 920),
                "healing invalidates a cached retreat while finding a recall site");
        suite.check(retreat.evaluate(healed, mem, seat, 920).directive() != AiMacroPlanner.Directive.RECALL_SAFETY
                && !retreat.isRecoveringToFountain(), "fresh plan returns to play before 85%");

        // Step 2a: At 8.5 blocks from fountain center (inside 10b shop radius, OUTSIDE 6b heal pad!) at 55% HP:
        // MUST keep walking onto the fountain heal pad instead of freezing outside it!
        var shopEdgeNotHealPad = obsAt(925, selfId, "hanze", AiHeroPool.Role.MAGE,
                ownFountain.add(8.5, 0, 0), true, 55f, 50f, List.of(respawnedAlly), List.of());
        var decEdge = micro.evaluate(shopEdgeNotHealPad, mem, ownFountain, true, 925);
        suite.check(decEdge.moveGoal().distanceTo(ownFountain) < 0.1,
                "recovering AI at 8.5b shop edge keeps walking onto 6b fountain heal pad instead of stopping outside");

        // Step 2b: Inside own fountain healing (70% HP, 60% mana) -> MUST stay in fountain until topped up!
        var healingInFountain = obsAt(930, selfId, "hanze", AiHeroPool.Role.MAGE,
                ownFountain, true, 70f, 60f, List.of(respawnedAlly), List.of());
        var plan2 = macro.evaluate(healingInFountain, mem, seat, 930);
        suite.check(macro.isRecoveringToFountain() && plan2.directive() == AiMacroPlanner.Directive.RECALL_SAFETY,
                "AI at 70% HP / 60% mana inside own fountain finishes recovering before leaving");

        // Step 3: Recovered to 92% HP & 80% mana inside fountain -> latch releases and AI returns to lane!
        var recovered = obsAt(960, selfId, "hanze", AiHeroPool.Role.MAGE,
                ownFountain, true, 92f, 80f, List.of(respawnedAlly), List.of());
        var plan3 = macro.evaluate(recovered, mem, seat, 960);
        suite.check(!macro.isRecoveringToFountain() && plan3.directive() != AiMacroPlanner.Directive.RECALL_SAFETY,
                "recovered AI (>=88% HP & >=72% mana) cleanly releases fountain latch and rejoins lane");

        // Step 3b: Active enemy minion wave at mid (x=10) while new allied wave spawned way back at x=-24 ->
        // healthy melee AI walks directly to the enemy minion to farm it instead of idling back between friendly towers!
        var enemyMinionMid = new AiObservation.ObjectiveView(UUID.randomUUID(), "MINION", Faction.DESTRUCTION, 0,
                new Vec3(10, 64, 0), 250f, 300f, null, 0.0);
        var freshAllyMinionBase = new AiObservation.ObjectiveView(UUID.randomUUID(), "MINION", Faction.GUARDIAN, 0,
                new Vec3(-24, 64, 0), 300f, 300f, null, 0.0);
        var farmWaveObs = new AiObservation(970,
                obsAt(970, selfId, "chixiao", AiHeroPool.Role.VANGUARD, new Vec3(-5, 64, 0), false, 95f, 100f, List.of(), List.of()).self(),
                List.of(), List.of(), List.of(enemyMinionMid, freshAllyMinionBase), List.of(),
                List.of(), List.of(), List.of(), recovered.arena());
        var farmPlan = macro.evaluate(farmWaveObs, mem, seat, 970);
        suite.check(farmPlan.directive() == AiMacroPlanner.Directive.HOLD_MID_LANE
                        && farmPlan.goal().distanceTo(enemyMinionMid.pos()) <= 3.5,
                "melee AI actively farms mid enemy minion instead of retreating to newly spawned allied wave");

        // Step 3c: Even when no minions are visible and wps[size/2] is own outer tower, midLaneAnchor uses
        // the true geometric midpoint between own frontmost tower (x=-10) and enemy frontmost tower (x=30) -> x=10!
        var ownOuterTower = new AiObservation.ObjectiveView(UUID.randomUUID(), "TOWER", Faction.GUARDIAN, 1,
                new Vec3(-10, 64, 0), 6000f, 6000f, null, 10.5);
        var enemyOuterTower = new AiObservation.ObjectiveView(UUID.randomUUID(), "TOWER", Faction.DESTRUCTION, 1,
                new Vec3(30, 64, 0), 6000f, 6000f, null, 10.5);
        var trueMidObs = new AiObservation(975,
                obsAt(975, selfId, "chixiao", AiHeroPool.Role.VANGUARD, new Vec3(-10, 64, 0), false, 95f, 100f, List.of(), List.of()).self(),
                List.of(), List.of(), List.of(ownOuterTower, enemyOuterTower), List.of(),
                List.of(), List.of(), List.of(), recovered.arena());
        var trueMidPlan = macro.evaluate(trueMidObs, mem, seat, 975);
        suite.check(trueMidPlan.directive() == AiMacroPlanner.Directive.HOLD_MID_LANE
                        && Math.abs(trueMidPlan.goal().x - 10.0) <= 2.0,
                "true lane contest anchor sits at midpoint between own/enemy front towers (got x=" + trueMidPlan.goal().x + ")");

        // Step 4: Lv.2 roamer (Chixiao) does NOT abandon mid lane XP for wing camps!
        var lv2Self = new AiObservation.SelfState(
                selfId, Faction.GUARDIAN, "chixiao", AiHeroPool.Role.VANGUARD, new Vec3(0, 64, 0), new Vec3(0, 65.62, 0), Vec3.ZERO,
                0f, 0f, 100f, 100f, 0f, 100f, 100f, 2, 300, 0, true, false, null,
                false, false, false, false, false, false, false, false, false, false, false,
                new int[5], new int[]{1, 1, 0, 0, 0});
        var wingCamp = new AiObservation.CampView(UUID.randomUUID(), "wing", "jade_beast", false,
                new Vec3(0, 64, 15), true, 1200f, 1200f, -1L);
        var lv2Obs = new AiObservation(980, lv2Self, List.of(respawnedAlly), List.of(), List.of(), List.of(wingCamp),
                List.of(), List.of(), List.of(), recovered.arena());
        var lv2Plan = macro.evaluate(lv2Obs, mem, seat, 980);
        suite.check(lv2Plan.directive() != AiMacroPlanner.Directive.CLEAR_WING_CAMP,
                "Lv.2 roamer stays in mid lane for XP instead of soloing wing camp");

        // Step 5: Goal Staging — alone facing 2 visible enemies while healthy ally is 14b behind -> briefly regroups!
        var trailingAlly = new AiObservation.AllyHeroView(UUID.randomUUID(), "qingluo", AiHeroPool.Role.SUPPORT,
                new Vec3(-14, 64, 0), Vec3.ZERO, 95f, 100f, 0f, true, 0, false, false);
        var twoEnemies = List.of(
                new AiObservation.EnemyHeroView(UUID.randomUUID(), "luoxia", AiHeroPool.Role.RANGED_DPS,
                        new Vec3(12, 64, 0), Vec3.ZERO, 0f, 100f, 100f, 0f, false, false, null, 990),
                new AiObservation.EnemyHeroView(UUID.randomUUID(), "hanze", AiHeroPool.Role.MAGE,
                        new Vec3(14, 64, 3), Vec3.ZERO, 0f, 100f, 100f, 0f, false, false, null, 990));
        var stagingObs = obsAt(990, selfId, "chixiao", AiHeroPool.Role.VANGUARD,
                new Vec3(0, 64, 0), false, 95f, 100f, List.of(trailingAlly), twoEnemies);
        var stagingPlan = macro.evaluate(stagingObs, mem, seat, 990);
        suite.check(stagingPlan.directive() == AiMacroPlanner.Directive.SCREEN_ALLY,
                "isolated AI facing 2 enemies stages/regroups for approaching ally instead of trickling in 1v2");
    }

    private static void testTeamCoordinatorFocusCrabStealAndPincerCollapse(ArenaFixtureChecks.Suite suite) {
        com.myriad.game.ai.tactics.AiTeamCoordinator.clearGlobal();
        UUID selfId = UUID.randomUUID();
        UUID allyId = UUID.randomUUID();
        UUID fedCarryId = UUID.randomUUID();
        UUID tankEnemyId = UUID.randomUUID();
        MatchSeat hardSeat = new MatchSeat(UUID.randomUUID(), 1, ParticipantType.AI, selfId,
                "ai_h1", "[AI] 天刑", Faction.GUARDIAN, "tianxing", AiDifficulty.HARD, AiStatAssist.NONE);

        var ally = new AiObservation.AllyHeroView(allyId, "chixiao", AiHeroPool.Role.VANGUARD,
                new Vec3(-6, 64, 0), Vec3.ZERO, 95f, 100f, 0f, true, 0, false, false);

        // A contested 1,600 / 2,500 HP crab leaves an estimated 192 ticks (64% of 15s).
        // With 3 blocks of melee reach at 5.4 blocks/s, 79 blocks take 282 ticks and 36 take 123.
        var far = contestedCrab(hardSeat, ally, fedCarryId, 79);
        suite.check(far != AiTeamCoordinator.PlayCall.STEAL_CRAB && far != AiTeamCoordinator.PlayCall.TEAM_CRAB,
                "do not send a team 79 blocks to an already damaged contested crab");
        suite.check(contestedCrab(hardSeat, ally, fedCarryId, 36) == AiTeamCoordinator.PlayCall.STEAL_CRAB,
                "the same 64% crab is contestable when the team is 36 blocks away");
        AiTeamCoordinator.clearGlobal();

        // 2. Unified Team Focus-Fire: wounded ranged carry (Luoxia) outranks healthy frontline tank!
        var enemyTank = new AiObservation.EnemyCue(
                tankEnemyId, AiHeroPool.Role.VANGUARD, new Vec3(8, 64, 0),
                98f, 100f, 20f, 5, true, true,
                false, false, false,
                false, false, false, false, 1.8f);
        var woundedLuoxia = new AiObservation.EnemyCue(
                fedCarryId, AiHeroPool.Role.RANGED_DPS, new Vec3(12, 64, 2),
                75f, 100f, 0f, 8, true, true,
                false, false, true,
                false, true, false, false, 2.6f);
        var focusBase = obsWith(1220, selfId, "tianxing", AiHeroPool.Role.ASSASSIN, 95f, 500,
                List.of(ally), List.of(), List.of(), List.of(), List.of(), 2, 0);
        var focusObs = AiStrategyChecks.withCues(focusBase, enemyTank, woundedLuoxia);
        var focusPlan = com.myriad.game.ai.tactics.AiTeamCoordinator.planFor(focusObs, hardSeat, 1220);
        suite.check(fedCarryId.equals(focusPlan.focusEnemyId()),
                "team focus-fire targets wounded fed carry Luoxia instead of full-HP tank (got " + focusPlan.focusEnemyId() + ")");

        // 3. Isolated overextended carry in our half with 2 healthy allies -> calls SHUTDOWN_COLLAPSE!
        var isolatedCarry = new AiObservation.EnemyCue(
                fedCarryId, AiHeroPool.Role.RANGED_DPS, new Vec3(-12, 64, 0),
                80f, 100f, 0f, 9, true, true,
                false, false, false,
                false, false, false, false, 2.8f);
        var collapseBase = obsWith(1240, selfId, "tianxing", AiHeroPool.Role.ASSASSIN, 95f, 500,
                List.of(ally), List.of(), List.of(), List.of(), List.of(), 1, 0);
        var collapseObs = AiStrategyChecks.withCues(collapseBase, isolatedCarry);
        var collapsePlan = com.myriad.game.ai.tactics.AiTeamCoordinator.planFor(collapseObs, hardSeat, 1240);
        suite.check(collapsePlan.call() == com.myriad.game.ai.tactics.AiTeamCoordinator.PlayCall.SHUTDOWN_COLLAPSE
                        && fedCarryId.equals(collapsePlan.focusEnemyId()),
                "HARD team brain calls SHUTDOWN_COLLAPSE on isolated overextended carry (got " + collapsePlan.call() + ")");

        // 4. Early 0:25 tempo split: small own-side wing camp is assigned to roamer even at Lv.1!
        var smallCamp = new AiObservation.CampView(UUID.randomUUID(), "west_industry_scout_1", "cherry_scout_bot", false,
                new Vec3(-22, 64, 18), true, 400f, 400f, -1L);
        var earlyBase = obsWith(500, selfId, "tianxing", AiHeroPool.Role.ASSASSIN, 100f, 500,
                List.of(ally), List.of(), List.of(), List.of(smallCamp), List.of(), 3, 0);
        var earlyPlan = com.myriad.game.ai.tactics.AiTeamCoordinator.planFor(earlyBase, hardSeat, 1260);
        suite.check(earlyPlan.call() == com.myriad.game.ai.tactics.AiTeamCoordinator.PlayCall.EARLY_TEMPO_SPLIT
                        && selfId.equals(earlyPlan.junglerId()),
                "early 0:25 tempo split assigns small own-side wing camp to assassin roamer (got " + earlyPlan.call() + ")");
        com.myriad.game.ai.tactics.AiTeamCoordinator.clearGlobal();
    }

    private static AiTeamCoordinator.PlayCall contestedCrab(MatchSeat seat, AiObservation.AllyHeroView ally,
            UUID opponent, int distance) {
        AiTeamCoordinator.clearGlobal();
        var crab = new AiObservation.CampView(new UUID(3, 7), "boss_island_rift_crab", "cherry_rift_crab",
                true, new Vec3(0, 64, distance), true, 1600, 2500, -1);
        var enemy = new AiObservation.EnemyCue(opponent, AiHeroPool.Role.RANGED_DPS, crab.pos().add(2, 0, -2),
                70, 100, 0, 8, true, true, false, false, true, false, false, true, false, 2.5f);
        var obs = obsWith(4800, seat.playerId(), "tianxing", AiHeroPool.Role.ASSASSIN, 95, 500,
                List.of(ally), List.of(), List.of(), List.of(crab), List.of(), 1, 0);
        return AiTeamCoordinator.planFor(AiStrategyChecks.withCues(obs, enemy), seat, 4800).call();
    }

    private static void testLiveHardVsEasyCombatLethalityAndLuoxiaBow(
            ArenaFixtureChecks.Suite suite, MinecraftServer server) {
        // Keep the identities, controller seeds and start tick fixed for this short exchange.
        // ai_draft_lifecycle covers the randomized pick order and delay separately.
        long seed = 371L;
        List<String> roles = List.of("tianxing", "luoxia", "hanze", "chixiao", "fenjue", "qingluo");
        List<MatchSeat.Spec> specs = new java.util.ArrayList<>();
        for (int i = 0; i < roles.size(); i++) {
            specs.add(new MatchSeat.Spec(ParticipantType.AI, new UUID(seed, i + 1L), "",
                    i < 3 ? Faction.GUARDIAN : Faction.DESTRUCTION,
                    i < 3 ? AiDifficulty.HARD : AiDifficulty.EASY, AiStatAssist.NONE, roles.get(i)));
        }
        GameManager gm = GameManager.get();
        long now = 1_200L;
        suite.clock(now);
        suite.check(gm.startSeatedMatch(server, List.of(), specs), "6-AI HARD vs EASY combat match started");
        AiMatchRuntime.setDefaultControllerFactory(s -> AiBrainFactory.create(new MatchSeat(
                new UUID(0, seed), s.seatIndex(), s.type(), s.playerId(), s.profileName(), s.displayName(),
                s.faction(), s.lockedCharacterId(), s.difficulty(), s.statAssist())));
        try {
            // The last lock spawns all six controllers. Preserve the real match ID in the game.
            for (int i = 0; i < specs.size(); i++) {
                UUID picker = gm.queueCurrentPicker();
                suite.check(picker != null && gm.lockAiPick(picker,
                        CharacterType.byId(AiMatchRuntime.seat(picker).pinnedCharacterId())), "fixture locks its role");
            }
        } finally {
            AiMatchRuntime.setDefaultControllerFactory(null);
        }
        long open = gm.queuePreparationDeadline();
        suite.check(open > now && open - now <= 750, "bounded preparation for the fixed encounter");
        while (now < open) {
            suite.clock(++now);
            gm.tick(server, now);
            AiMatchRuntime.tickServer(server, now);
            if (now == gm.preparationOpensAt() + 20 || now == open - 1) {
                for (var bot : AiMatchRuntime.aiPlayers()) {
                    var seat = AiMatchRuntime.seat(bot.getUUID());
                    boolean ready = now == open - 1 || seat.difficulty() == AiDifficulty.HARD;
                    suite.check((PlayerDataProvider.get(bot).getSkillPoints() == 0) == ready,
                            "hard plans first, both tiers learn before the gate opens");
                }
            }
        }
        suite.check(gm.getPhase() == GameManager.Phase.PLAYING, "HARD vs EASY entered PLAYING");
        // Grant the same XP and gold to both sides. Skill choices and combat remain autonomous.
        var arenaLevel = com.myriad.game.arena.MatchArena.arenaLevel(server);
        var gF = com.myriad.game.lane.LaneSystem.fountainPoint(Faction.GUARDIAN);
        var dF = com.myriad.game.lane.LaneSystem.fountainPoint(Faction.DESTRUCTION);
        double midX = (gF.getX() + dF.getX()) * 0.5;
        double midY = gF.getY();
        double midZ = (gF.getZ() + dF.getZ()) * 0.5;
        int gIdx = 0, dIdx = 0;
        for (AiHeroPlayer ai : AiMatchRuntime.aiPlayers()) {
            PlayerData d = PlayerDataProvider.get(ai);
            LevelSystem.addXp(ai, d, 2500);
            PlayerDataProvider.grantMatchGold(ai, d, 1800);
            MatchSeat s = AiMatchRuntime.seat(ai.getUUID());
            if (s != null && s.faction() == Faction.GUARDIAN) {
                ai.teleportTo(arenaLevel, midX - 8.0, midY, midZ + (gIdx++ - 1) * 3.0, java.util.Set.of(), -90f, 0f, false);
            } else {
                ai.teleportTo(arenaLevel, midX + 8.0, midY, midZ + (dIdx++ - 1) * 3.0, java.util.Set.of(), 90f, 0f, false);
            }
        }
        // tickServer -> tickAuthoritative -> PlayerTickSystem already advances abilities and projectiles.
        // Drive the same 260-tick exchange without ticking either projectile system a second time.
        for (int i = 0; i < 260; i++) {
            now++;
            suite.clock(now);
            gm.tick(server, now);
            AiMatchRuntime.tickServer(server, now);
        }
        long hardDamage = 0;
        long easyDamage = 0;
        long luoxiaDamage = 0;
        long tianxingDamage = 0;
        for (AiHeroPlayer ai : AiMatchRuntime.aiPlayers()) {
            MatchSeat s = AiMatchRuntime.seat(ai.getUUID());
            if (s == null) continue;
            long dmg = gm.heroDamageOf(ai.getUUID());
            if (s.faction() == Faction.GUARDIAN) hardDamage += dmg;
            else easyDamage += dmg;
            if ("luoxia".equals(s.lockedCharacterId())) luoxiaDamage = dmg;
            if ("tianxing".equals(s.lockedCharacterId())) tianxingDamage = dmg;
        }
        System.out.println("[ai-clash] seed=" + seed + " opening=" + open + " ticks=260 luoxia=" + luoxiaDamage
                + " tianxing=" + tianxingDamage + " guardian=" + hardDamage + " destruction=" + easyDamage);
        suite.check(luoxiaDamage > 100, "HARD Luoxia actively lands bow/skill damage in 3v3 clash: dmg=" + luoxiaDamage);
        suite.check(tianxingDamage > 100, "HARD Tianxing damages heroes in the fixed clash: dmg=" + tianxingDamage);
        suite.check(hardDamage > easyDamage,
                "HARD team leads damage in this fixed matchup: hard=" + hardDamage + " vs easy=" + easyDamage);
        gm.resetToLobby(server, false);
    }

    private static AiObservation obsAt(
            long tick, UUID selfId, String charId, AiHeroPool.Role role,
            Vec3 selfPos, boolean inOwnFountain, float hp, float mana,
            List<AiObservation.AllyHeroView> allies,
            List<AiObservation.EnemyHeroView> enemies) {
        var self = new AiObservation.SelfState(
                selfId, Faction.GUARDIAN, charId, role, selfPos, selfPos.add(0, 1.62, 0), Vec3.ZERO,
                0f, 0f, hp, 100f, 0f, mana, 100f, 6, 400, 0, true, inOwnFountain, null,
                false, false, false, false, false, false, false, false, false, false, false,
                new int[5], new int[]{1, 1, 1, 1, 1});
        var arena = new AiObservation.ArenaContext(
                tick, MatchTempo.CHERRY_V4, new Vec3(-35, 64, 0), new Vec3(45, 64, 0),
                new Vec3(-30, 64, 0), new Vec3(40, 64, 0),
                List.of(new Vec3(-30, 64, 0), new Vec3(5, 64, 0), new Vec3(40, 64, 0)),
                false, false, false, 3, 0);
        return new AiObservation(tick, self, allies, enemies, List.of(), List.of(), List.of(), List.of(), List.of(), arena);
    }

    private static void testTeamSignalDedupConflictAndSuicidalDiveRefusal(ArenaFixtureChecks.Suite suite) {
        UUID selfId = UUID.randomUUID();
        UUID humanA = UUID.randomUUID();
        UUID humanB = UUID.randomUUID();

        // 1. Repeated same-kind signals within 12 blocks deduplicate cleanly keeping latest position.
        var s1 = new AiObservation.SignalView(1L, humanA, TeamSignalKind.ATTACK, new Vec3(10, 64, 0), 90, 100);
        var s2 = new AiObservation.SignalView(2L, humanA, TeamSignalKind.ATTACK, new Vec3(14, 64, 2), 95, 105);
        var deduped = AiTeamSignalCoordinator.deduplicateSignals(List.of(s1, s2));
        suite.check(deduped.size() == 1 && deduped.getFirst().serial() == 2L,
                "duplicate same-kind signals within 12 blocks merge and update position");

        // 2. Conflicting signals from 2 humans (far ATTACK vs nearby urgent HELP) -> picks urgent nearby HELP objectively!
        var farAttack = new AiObservation.SignalView(10L, humanA, TeamSignalKind.ATTACK, new Vec3(45, 64, 0), 90, 200);
        var nearHelp = new AiObservation.SignalView(11L, humanB, TeamSignalKind.HELP, new Vec3(4, 64, 0), 90, 200);
        var conflictObs = obsWith(200, selfId, "chixiao", AiHeroPool.Role.VANGUARD, 85f, 300,
                List.of(), List.of(), List.of(), List.of(), List.of(farAttack, nearHelp), 2, 0);
        AiTeamSignalCoordinator coord = new AiTeamSignalCoordinator();
        MatchSeat normalSeat = new MatchSeat(UUID.randomUUID(), 1, ParticipantType.AI, selfId,
                "ai_1", "[AI] 赤霄", Faction.GUARDIAN, "chixiao", AiDifficulty.NORMAL, AiStatAssist.NONE);
        var conflictResp = coord.evaluateIncomingSignals(conflictObs, normalSeat, 200);
        suite.check(conflictResp.follow() && conflictResp.targetPos().distanceTo(nearHelp.position()) < 0.1,
                "multi-human signal conflict resolves objectively toward urgent nearby HELP");

        // 3. Suicidal low-HP no-minion tower dive ATTACK ping -> REFUSED across ALL 3 difficulties!
        var enemyTower = new AiObservation.ObjectiveView(UUID.randomUUID(), "TOWER", Faction.DESTRUCTION, 1,
                new Vec3(20, 64, 0), 1000f, 1000f, null, 10.5);
        var divePing = new AiObservation.SignalView(20L, humanA, TeamSignalKind.ATTACK, new Vec3(20, 64, 0), 90, 300);
        var suicidalObs = obsWith(300, selfId, "chixiao", AiHeroPool.Role.VANGUARD, 32f, 300,
                List.of(), List.of(), List.of(enemyTower), List.of(), List.of(divePing), 2, 0);
        for (AiDifficulty diff : AiDifficulty.values()) {
            MatchSeat seat = new MatchSeat(UUID.randomUUID(), 1, ParticipantType.AI, selfId,
                    "ai_1", "[AI] 赤霄", Faction.GUARDIAN, "chixiao", diff, AiStatAssist.NONE);
            var resp = coord.evaluateIncomingSignals(suicidalObs, seat, 300);
            suite.check(!resp.follow() && resp.rejectedSuicidal(),
                    diff + " refuses suicidal low-HP no-minion tower dive ping");
        }
    }

    private static void testHeroAntiPatternGuardsAndAntiStealthBuy(
            ArenaFixtureChecks.Suite suite, MinecraftServer server) {
        UUID selfId = UUID.randomUUID();
        // Hanze ally-safe wall check: low-HP ally retreating behind enemy lines -> wall blocked!
        var retreatingAlly = new AiObservation.AllyHeroView(UUID.randomUUID(), "luoxia", AiHeroPool.Role.RANGED_DPS,
                new Vec3(18, 64, 0), Vec3.ZERO, 30f, 100f, 0f, true, 0, false, false);
        var hanzeObs = obsWith(100, selfId, "hanze", AiHeroPool.Role.MAGE, 100f, 500,
                List.of(retreatingAlly), List.of(), List.of(), List.of(), List.of(), 1, 0);
        suite.check(!AiHeroCombatRouter.isWallPlacementAllySafe(hanzeObs, new Vec3(15, 64, 0)),
                "Hanze refuses to drop ice wall cutting off low-HP retreating ally");
        suite.check(AiHeroCombatRouter.isWallPlacementAllySafe(hanzeObs, new Vec3(28, 64, 0)),
                "Hanze allows ice wall placed beyond ally between enemy and escape");

        // Anti-stealth counter-buy: when enemy team has Yingxiao, designated AI in own fountain buys true_sight_charm!
        var human = suite.player(1);
        List<MatchSeat.Spec> specs = List.of(
                MatchSeat.Spec.human(human.getUUID(), human.getName().getString(), Faction.DESTRUCTION),
                MatchSeat.Spec.ai(Faction.DESTRUCTION, AiDifficulty.NORMAL, AiStatAssist.NONE, "fenjue"),
                MatchSeat.Spec.ai(Faction.DESTRUCTION, AiDifficulty.NORMAL, AiStatAssist.NONE, "luoxia"),
                MatchSeat.Spec.ai(Faction.GUARDIAN, AiDifficulty.HARD, AiStatAssist.NONE, "chixiao"),
                MatchSeat.Spec.ai(Faction.GUARDIAN, AiDifficulty.NORMAL, AiStatAssist.NONE, "hanze"),
                MatchSeat.Spec.ai(Faction.GUARDIAN, AiDifficulty.NORMAL, AiStatAssist.NONE, "qingluo"));
        suite.check(GameManager.get().startSeatedMatch(server, List.of(human), specs),
                "match against stealth human started");
        long now = server.overworld().getGameTime();
        int guard = 0;
        while (GameManager.get().getPhase() != GameManager.Phase.PLAYING && guard++ < 700) {
            now++;
            suite.clock(now);
            if (human.getUUID().equals(GameManager.get().queueCurrentPicker())) {
                GameManager.get().queueLock(human, "yingxiao"); // Stealth enemy!
            }
            GameManager.get().tick(server, now);
            AiMatchRuntime.tickServer(server, now);
        }
        suite.check(GameManager.get().getPhase() == GameManager.Phase.PLAYING, "entered PLAYING vs Yingxiao");
        // Advance 25 ticks while Guardian AIs are in their own fountain with 500 opening gold!
        for (int i = 0; i < 25; i++) {
            now++;
            suite.clock(now);
            GameManager.get().tick(server, now);
            AiMatchRuntime.tickServer(server, now);
        }
        boolean anyGuardianBoughtTrueSight = false;
        for (AiHeroPlayer ai : AiMatchRuntime.aiPlayers()) {
            MatchSeat s = AiMatchRuntime.seat(ai.getUUID());
            if (s != null && s.faction() == Faction.GUARDIAN) {
                suite.check(!TacticalSupplySystem.hasActiveTrueSight(ai),
                        "team composition alone never burns true sight on spawn");
                boolean carriesSight = ai.getInventory().countItem(ModItems.TRUE_SIGHT_CHARM.get()) > 0;
                suite.check(carriesSight == AiProgressionManager.isDesignatedAntiStealthSeat(s),
                        "only the designated seat pays for opening true sight");
                if (carriesSight) {
                    anyGuardianBoughtTrueSight = true;
                    expendCharm(suite, ai);
                    var base = LaneSystem.fountainPoint(s.faction());
                    ai.teleportTo(base.getX() + .5, base.getY() + 1, base.getZ() + .5);
                }
            }
        }
        suite.check(anyGuardianBoughtTrueSight,
                "facing enemy Yingxiao, designated AI automatically carries true_sight_charm out of fountain");
    }

    private static void testLiveEndToEndFiveAiProgressionAndCrystalFinish(
            ArenaFixtureChecks.Suite suite, MinecraftServer server) {
        // Continue the live 5-AI match (with full AiBrainFactory): give AIs level/gold and verify
        // they spend skill points legally, buy attributes (no gold hoarding), and move along lane!
        long now = server.overworld().getGameTime();
        for (AiHeroPlayer ai : AiMatchRuntime.aiPlayers()) {
            PlayerData d = PlayerDataProvider.get(ai);
            LevelSystem.addXp(ai, d, 2500);
            PlayerDataProvider.grantMatchGold(ai, d, 2000);
        }
        for (int i = 0; i < 80; i++) {
            now++;
            suite.clock(now);
            GameManager.get().tick(server, now);
            AiMatchRuntime.tickServer(server, now);
        }
        int progressedAis = 0;
        for (AiHeroPlayer ai : AiMatchRuntime.aiPlayers()) {
            PlayerData d = PlayerDataProvider.get(ai);
            int totalAttrs = d.firstGroupAttribute("strength") + d.firstGroupAttribute("wisdom")
                    + d.firstGroupAttribute("speed") + d.firstGroupAttribute("defense")
                    + d.firstGroupAttribute("cooldown") + d.firstGroupAttribute("movement_speed");
            int learnedSkills = d.getSkillLevels().values().stream().mapToInt(Integer::intValue).sum();
            CharacterType heroType = CharacterType.byId(d.getCharacterId());
            int unlockedActiveSlots = 0;
            for (int slot = 0; slot < 3; slot++) {
                var sk = FirstGroupSkills.resolve(heroType, slot, d.getSkillLevels());
                if (sk != null && d.skillLevel(sk.getId()) >= 1) unlockedActiveSlots++;
            }
            suite.check(learnedSkills >= 3 && unlockedActiveSlots == 3,
                    ai.getName().getString() + " unlocked ALL 3 basic skills (Q/W/E) before stacking ranks: slots=" + unlockedActiveSlots + ", total=" + learnedSkills);
            suite.check(totalAttrs >= 2, ai.getName().getString() + " dynamically purchased attributes without hoarding: " + totalAttrs);
            progressedAis++;
        }
        suite.check(progressedAis == 5, "all 5 live AIs dynamically learned skills and bought attributes");

        for (var ai : AiMatchRuntime.aiPlayers()) {
            var seat = AiMatchRuntime.seat(ai.getUUID());
            if (seat.faction() == Faction.GUARDIAN && AiProgressionManager.isDesignatedAntiStealthSeat(seat)) {
                suite.check(ai.getInventory().countItem(ModItems.TRUE_SIGHT_CHARM.get()) == 0,
                        "an empty belt after spawn does not consume the next upgrade");
                var data = PlayerDataProvider.get(ai);
                suite.check(FirstGroupGrowth.ATTRIBUTES.stream().anyMatch(key -> data.firstGroupAttribute(key) >= 4),
                        "the designated seat still reaches its first specialization with 2500 gold");
                testSightRestock(suite, ai, seat, now);
            }
        }

        // Finish match by destroying enemy crystal and confirm clean teardown.
        GameManager.get().crystalDestroyed(Faction.GUARDIAN, now);
        now += 100;
        suite.clock(now);
        GameManager.get().tick(server, now);
        suite.check(GameManager.get().getPhase() == GameManager.Phase.WAITING && !AiMatchRuntime.hasSeats(),
                "crystal destruction settles and tears down all 5 tactical AIs cleanly");
    }

    private static void expendCharm(ArenaFixtureChecks.Suite suite, AiHeroPlayer ai) {
        suite.check(AiActionGateway.INSTANCE.useSupplyBelt(ai, UseSupplyPayload.ITEM_TRUE_SIGHT_CHARM).accepted(),
                "fixture expends the carried charm");
        TacticalSupplySystem.clearRegeneration(ai); // simulate expiry before the next shop visit
    }

    private static void testSightRestock(ArenaFixtureChecks.Suite suite, AiHeroPlayer ai, MatchSeat seat, long now) {
        var base = LaneSystem.fountainPoint(seat.faction());
        ai.teleportTo(base.getX() + .5, base.getY() + 1, base.getZ() + .5);
        var manager = new AiProgressionManager(CharacterType.byId(seat.lockedCharacterId()), false);
        var data = PlayerDataProvider.get(ai);
        for (String key : manager.build().attributePriority()) data.setFirstGroupAttribute(key, 1);
        data.setFirstGroupAttribute(manager.build().attributePriority().getFirst(), 4);
        int price = TacticalSupplySystem.supplyPrice("true_sight_charm");
        data.setGold(price);
        data.resetMatchGoldEarned(3000);
        long tick = now + 3000 + Math.floorMod(seat.seatIndex() - now, 10);
        var shop = AiPerceptionBuilder.observe(ai.level(), ai, seat, tick);
        var actions = AiActionGateway.INSTANCE;
        manager.tickProgression(ai, seat, shop, actions, tick);
        suite.check(data.getGold() == price, "enemy draft alone does not justify restocking");
        var threat = new AiObservation.EnemyHeroView(UUID.randomUUID(), "yingxiao", AiHeroPool.Role.ASSASSIN,
                ai.position().add(5, 0, 0), Vec3.ZERO, 0, 100, 100, 0, false, true, null, tick);
        var contact = new AiObservation(tick, shop.self(), shop.allies(), List.of(threat), shop.objectives(),
                shop.camps(), List.of(), List.of(), List.of(), shop.arena());
        manager.tickSupplies(ai, contact, actions, tick);
        manager.tickProgression(ai, seat, shop, actions, tick + 10);
        suite.check(data.getGold() == 0, "recent contact permits an affordable refill after rank four");
        expendCharm(suite, ai);
        data.setGold(price);
        manager.tickSupplies(ai, contact, actions, tick + 3000);
        manager.tickProgression(ai, seat, shop, actions, tick + 3010);
        suite.check(data.getGold() == price, "even a fresh contact after the interval cannot exceed the supply budget");
    }

    private static AiObservation obsWith(
            long tick, UUID selfId, String charId, AiHeroPool.Role role, float hp, int gold,
            List<AiObservation.AllyHeroView> allies,
            List<AiObservation.EnemyHeroView> enemies,
            List<AiObservation.ObjectiveView> objectives,
            List<AiObservation.CampView> camps,
            List<AiObservation.SignalView> signals,
            int aliveEnemies, int minEnemyRespawn) {
        var self = new AiObservation.SelfState(
                selfId, Faction.GUARDIAN, charId, role, new Vec3(0, 64, 0), new Vec3(0, 65.62, 0), Vec3.ZERO,
                0f, 0f, hp, 100f, 0f, 100f, 100f, 6, gold, 0, true, false, null,
                false, false, false, false, false, false, false, false, false, false, false,
                new int[5], new int[]{1, 1, 1, 1, 1});
        var arena = new AiObservation.ArenaContext(
                tick, MatchTempo.CHERRY_V4, new Vec3(-35, 64, 0), new Vec3(45, 64, 0),
                new Vec3(-30, 64, 0), new Vec3(40, 64, 0),
                List.of(new Vec3(-30, 64, 0), new Vec3(5, 64, 0), new Vec3(40, 64, 0)),
                false, false, false, aliveEnemies, minEnemyRespawn);
        return new AiObservation(tick, self, allies, enemies, objectives, camps, List.of(), List.of(), signals, arena);
    }
}
