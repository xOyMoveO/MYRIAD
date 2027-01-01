package com.myriad.game.match;

import com.myriad.game.Faction;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.ai.engine.AiMicroEngine;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiReactionBuffer;
import com.myriad.game.ai.engine.AiTerritorySafety;
import com.myriad.game.ai.tactics.AiTeamCoordinator;
import com.myriad.game.arena.MatchTempo;
import java.util.List;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** Deterministic combat decisions. All enemy data enters through the delayed observation queue. */
public final class AiSkirmishChecks {
    private static final UUID SELF = new UUID(1, 1);
    private static final UUID FIRST = new UUID(1, 2);
    private static final UUID SECOND = new UUID(1, 3);
    private static final Vec3 POS = new Vec3(0, 64, 0);
    private static final Vec3 LANE = POS.add(8, 0, 0);

    private AiSkirmishChecks() {}

    public static void run(ArenaFixtureChecks.Suite suite) {
        targetCommitment(suite);
        interruptedPursuit(suite);
        siegeAndPeel(suite);
        approachWindow(suite);
        meleeScreen(suite);
        keepDefenseLine(suite);
        projectileTiming(suite);
        AiDifficultyChecks.run(suite);
    }

    private static void keepDefenseLine(ArenaFixtureChecks.Suite suite) {
        var duel = new Duel(AiDifficulty.HARD);
        duel.defending = true;
        var archer = duel.sample(0, List.of(enemy(FIRST, 20, 100, 0)), List.of(), List.of(),
                List.of(), POS, false);
        suite.check(FIRST.equals(archer.focusEnemyId()) && archer.aimPoint() != null
                        && archer.moveGoal().distanceToSqr(POS) <= 1,
                "a defender can shoot from the wave intercept point without being drawn into pursuit");
    }

    private static void meleeScreen(ArenaFixtureChecks.Suite suite) {
        var trial = new Duel(AiDifficulty.NORMAL);
        var minion = new AiObservation.ObjectiveView(new UUID(4, 1), "MINION", Faction.GUARDIAN,
                0, POS.add(1.45, 0, 0), 140, 200, null, 0);
        var blocked = trial.sample(0, List.of(enemy(FIRST, 2.8, 85, 0)), List.of(),
                List.of(minion), List.of(), LANE, false);
        var obs = trial.memory.latestAvailable();
        suite.check(AiTerritorySafety.meleeScreened(obs, POS.add(2.8, 1.25, 0))
                        && Math.abs(blocked.moveGoal().z) > 1,
                "a friendly minion between two melee opponents calls for a different attack angle");
        suite.check(!AiTerritorySafety.meleeScreened(obs, POS.add(2.8, 2.55, 0))
                        && !AiTerritorySafety.meleeScreened(obs, POS.add(0, 1.25, 2.8)),
                "a clear tower shot above a minion and a side strike remain available");
        var clear = trial.sample(6, List.of(enemy(FIRST, 2.8, 85, 0)));
        suite.check(Math.abs(clear.moveGoal().z) < .1, "once a minion moves away the melee hero closes directly");
    }

    private static void approachWindow(ArenaFixtureChecks.Suite suite) {
        var duel = new Duel(AiDifficulty.NORMAL);
        var shooters = List.of(enemy(FIRST, 12, 100, 0), enemy(SECOND, 14, 100, 0));
        var screen = new AiObservation.ObjectiveView(new UUID(3, 1), "MINION", Faction.GUARDIAN,
                0, POS.add(6, 0, 0), 180, 200, null, 0);
        var tower = new AiObservation.ObjectiveView(new UUID(3, 2), "TOWER", Faction.GUARDIAN,
                1, POS.add(-5, 0, 0), 4000, 6000, null, 16);
        var behindWave = duel.sample(0, shooters, List.of(), List.of(screen), List.of(), LANE, false);
        suite.check(behindWave.moveGoal().x > 1 && behindWave.moveGoal().x < 6,
                "outnumbered melee approaches through the friendly minion screen");
        var guard = duel.sample(8, shooters, List.of(), List.of(screen, tower), List.of(), LANE, false);
        suite.check(guard.moveGoal().distanceTo(tower.pos()) <= 5,
                "outnumbered defender does not step out of tower cover for a distant target");
        var backup = new AiObservation.AllyHeroView(new UUID(3, 3), "fenjue", AiHeroPool.Role.BRUISER,
                POS.add(9, 0, 0), Vec3.ZERO, 85, 100, 0, true, 0, false, false);
        var follow = duel.sample(16, shooters, List.of(backup), List.of(screen, tower), List.of(), LANE, false);
        suite.check(follow.moveGoal().x > 8 && follow.protectAllyId() == null,
                "a healthy teammate reaching the backline opens the approach");
        var late = new AiObservation.AllyHeroView(new UUID(3, 4), "fenjue", AiHeroPool.Role.BRUISER,
                POS.add(-2, 0, 0), Vec3.ZERO, 100, 100, 0, true, 0, false, false);
        var farm = new AiObservation.ObjectiveView(new UUID(3, 5), "MINION", Faction.DESTRUCTION,
                0, POS.add(4.5, 0, 0), 60, 300, null, 0);
        var behind = new Duel(AiDifficulty.HARD);
        behind.enemyLevel = 8;
        var wait = behind.sample(0, shooters, List.of(late), List.of(farm), List.of(), LANE, false);
        suite.check(wait.stance() == AiMicroEngine.Stance.POKE && wait.aimPoint() != null
                        && wait.moveGoal().x < farm.pos().x && wait.moveGoal().distanceTo(farm.pos()) < 12,
                "behind in levels, reserve mobility and stay in lane XP reach until the trade is supported");
        var commit = behind.sample(8, shooters, List.of(backup), List.of(farm), List.of(), LANE, false);
        suite.check(commit.stance() == AiMicroEngine.Stance.ENGAGE && commit.moveGoal().x > 8,
                "once a teammate can actually reach the enemy, follow up even when behind");
        behind.health = 42;
        var bailout = behind.sample(12, List.of(shooters.getFirst()));
        behind.health = 86;
        var regroup = behind.sample(16, List.of(shooters.getFirst()));
        suite.check(bailout.stance() == AiMicroEngine.Stance.RETREAT
                        && regroup.stance() == AiMicroEngine.Stance.RETREAT,
                "a short heal after concentrated damage does not trigger an immediate reversal");
    }

    private static void targetCommitment(ArenaFixtureChecks.Suite suite) {
        var hard = new Duel(AiDifficulty.HARD);
        var easy = new Duel(AiDifficulty.EASY);
        var one = enemy(FIRST, 2.6, 80, 0);
        var two = enemy(SECOND, 3.1, 80, 0);
        for (var trial : List.of(easy, hard)) {
            var first = trial.sample(0, List.of(one, two));
            suite.check(FIRST.equals(first.focusEnemyId()) && !first.allowTowerDive(),
                    "open-field contact chooses the nearer enemy without granting tower entry");
            var same = trial.sample(4, List.of(enemy(FIRST, 3.1, 80, 0), enemy(SECOND, 2.6, 80, 0)));
            suite.check(FIRST.equals(same.focusEnemyId()), "a half-block lead does not cause target thrashing");
            var bait = trial.sample(8, List.of(one, enemy(SECOND, 2.8, 10, 70)));
            suite.check(FIRST.equals(bait.focusEnemyId()), "shields invalidate an apparent kill");
            var rescue = trial.sample(12, List.of(one, enemy(SECOND, 2.8, 10, 0)));
            suite.check(SECOND.equals(rescue.focusEnemyId()), "real nearby execute overrides prior commitment");
        }

        for (var tier : AiDifficulty.values()) {
            var duel = new Duel(tier);
            int releaseTick = -1;
            for (int t = 0; t <= 120; t += 4) {
                if (duel.sample(t, List.of(enemy(FIRST, 18, 100, 0))).focusEnemyId() == null) {
                    releaseTick = t;
                    break;
                }
            }
            boolean expected = switch (tier) {
                case EASY -> releaseTick >= 80 && releaseTick <= 120;
                case NORMAL -> releaseTick >= 60 && releaseTick < 80;
                case HARD -> releaseTick >= 40 && releaseTick < 60;
            };
            suite.check(expected, tier + " abandons a stalled pursuit after " + releaseTick + " ticks");
            suite.check(FIRST.equals(duel.sample(releaseTick + 4, List.of(one)).focusEnemyId()),
                    tier + " reacts when abandoned target returns to melee reach");
        }

        var retreat = hard.sample(24, List.of(enemy(FIRST, 3, 5, 0)), List.of(),
                List.of(), List.of(), POS.add(-12, 0, 0), true);
        suite.check(retreat.stance() == AiMicroEngine.Stance.RETREAT && retreat.moveGoal().x <= -10,
                "accepted retreat breaks a tempting kill pursuit");
        var sharedSight = new Duel(AiDifficulty.NORMAL);
        var behindWall = new AiObservation.EnemyHeroView(FIRST, "hanze", AiHeroPool.Role.MAGE,
                POS.add(12, 0, 0), Vec3.ZERO, 90, 90, 100, 0, false, false, null, 0, false);
        var rotate = sharedSight.sample(0, List.of(behindWall));
        var lost = sharedSight.sample(8, List.of());
        suite.check(rotate.moveGoal().x >= 10 && rotate.aimPoint() == null
                        && lost.aimPoint() == null && !lost.blindCastOpportunity(),
                "allied sight permits rotation, not aiming or blind casts through a wall");
    }

    private enum Interruption { DISENGAGE, SWITCH_TARGET, NEW_LIFE }

    private static void interruptedPursuit(ArenaFixtureChecks.Suite suite) {
        int previous = Integer.MAX_VALUE;
        for (var tier : AiDifficulty.values()) {
            int stalled = chaseUntilBreak(tier, 85, false);
            int wounded = chaseUntilBreak(tier, 20, false);
            suite.check(stalled >= 40 && stalled < previous && wounded > stalled && wounded <= 132,
                    tier + " breaks a stalled brush chase, giving a wounded target a longer window");
            previous = stalled;
            suite.check(chaseUntilBreak(tier, 85, true) < 0,
                    tier + " keeps chasing through brief gaps while the distance actually shrinks");
            var shortGap = new Duel(tier);
            var first = enemy(FIRST, 6.5, 85, 0);
            shortGap.sample(0, List.of(first));
            shortGap.sample(4, List.of());
            var reentry = shortGap.sample(8, List.of(first, enemy(SECOND, 3.4, 85, 0)));
            suite.check(SECOND.equals(reentry.focusEnemyId()),
                    tier + " a prior chase cannot preserve visible target priority after losing sight");
        }

        var runner = List.of(enemy(FIRST, 12, 85, 0));
        for (var action : Interruption.values()) {
            var duel = new Duel(AiDifficulty.HARD);
            duel.sample(0, runner);
            duel.sample(36, runner);
            duel.sample(40, List.of());
            switch (action) {
                case DISENGAGE -> duel.sample(44, List.of(), List.of(), List.of(), List.of(), LANE, true);
                case SWITCH_TARGET -> duel.sample(44, List.of(enemy(SECOND, 3, 85, 0)));
                case NEW_LIFE -> {
                    duel.engine.reset();
                    duel.memory.resetForNewLife();
                }
            }
            suite.check(FIRST.equals(duel.sample(68, runner).focusEnemyId()),
                    "the old pursuit ends after " + action);
        }
    }

    private static int chaseUntilBreak(AiDifficulty tier, float hp, boolean closing) {
        var duel = new Duel(tier);
        for (int t = 0; t <= 140; t += 4) {
            double distance = closing ? Math.max(3, 16 - .1 * t) : 16;
            var target = new AiObservation.EnemyHeroView(FIRST, "hanze", AiHeroPool.Role.MAGE,
                    POS.add(distance, 0, 0), Vec3.ZERO, 90, hp, 100, 0, false, false, null, t);
            var result = duel.sample(t, t % 16 == 12 ? List.of() : List.of(target));
            if (result.focusEnemyId() == null) return t;
        }
        return -1;
    }

    /** The movement fixture supplies a real, already baked patch with four free blocks to either side. */
    static void recoverySteps(ArenaFixtureChecks.Suite suite, Vec3 start) {
        var front = blocker(FIRST, start.add(-3, 0, 0), true);
        var side = blocker(SECOND, start.add(-1, 0, 3.1), true);
        var tower = new AiObservation.ObjectiveView(new UUID(4, 2), "TOWER", Faction.GUARDIAN,
                1, start.add(-6, 0, 17), 1000, 1000, null, 16);
        Vec3 sideStep = recover(start, List.of(front, side), List.of(), false);
        Vec3 route = sideStep.subtract(start).normalize();
        suite.check(sideStep.z < start.z && route.dot(start.subtract(front.pos())) >= 0
                        && route.dot(start.subtract(side.pos())) >= 0,
                "the first recovery step never closes the gap to either pursuer");
        Vec3 shelter = recover(start, List.of(front), List.of(tower), false);
        suite.check(shelter.z > start.z && shelter.distanceTo(tower.pos()) <= tower.towerRange(),
                "equal escape openings favor allied tower cover");
        Vec3 home = start.add(-110, 0, 0);
        var marker = blocker(FIRST, front.pos(), false);
        var behind = blocker(FIRST, start.add(3, 0, 0), true);
        suite.check(recover(start, List.of(), List.of(), false).equals(home)
                        && recover(start, List.of(marker), List.of(), false).equals(home)
                        && recover(start, List.of(behind), List.of(), false).equals(home),
                "empty routes, minimap markers and enemies behind us preserve the fountain route");
        suite.check(recover(start, List.of(front), List.of(), true).equals(start.add(-15, 0, 0)),
                "a retreat signal keeps its agreed destination");
    }

    private static AiObservation.EnemyHeroView blocker(UUID id, Vec3 pos, boolean sight) {
        return new AiObservation.EnemyHeroView(id, "fenjue", AiHeroPool.Role.BRUISER, pos,
                Vec3.ZERO, 0, 100, 100, 0, false, false, null, 100, sight);
    }

    private static Vec3 recover(Vec3 pos, List<AiObservation.EnemyHeroView> foes,
            List<AiObservation.ObjectiveView> units, boolean signal) {
        var self = new AiObservation.SelfState(SELF, Faction.GUARDIAN, "qingluo", AiHeroPool.Role.SUPPORT,
                pos, pos.add(0, 1.62, 0), Vec3.ZERO, 0, 0, signal ? 22 : 15, 100, 0, 100, 100, 6, 0, 0,
                true, false, null, false, false, false, false, false, false, false, false, false, false, false,
                new int[4], new int[4]);
        Vec3 home = pos.add(-110, 0, 0), away = pos.add(110, 0, 0);
        var arena = new AiObservation.ArenaContext(6200, MatchTempo.CHERRY_V3, home, away,
                home.lerp(away, .05), away.lerp(home, .05), List.of(home, pos, away), false, true, false, 3, 0);
        var obs = new AiObservation(100, self, List.of(), foes, units, List.of(), List.of(), List.of(), List.of(), arena);
        var memory = new AiReactionBuffer(AiDifficulty.NORMAL, 42);
        memory.ingest(obs, 100);
        long now = 100 + memory.profile().maxDelayTicks();
        memory.flushAvailable(now);
        return new AiMicroEngine().evaluate(memory.latestAvailable(), memory, signal ? pos.add(-15, 0, 0) : home,
                !signal, false, false, signal, AiTeamCoordinator.TeamPlan.EMPTY, now).moveGoal();
    }

    private static void siegeAndPeel(ArenaFixtureChecks.Suite suite) {
        var wave = new AiObservation.ObjectiveView(new UUID(2, 2), "MINION", Faction.GUARDIAN,
                0, POS.add(11, 0, 0), 220, 260, null, 0);
        var tower = new AiObservation.ObjectiveView(new UUID(2, 1), "TOWER", Faction.DESTRUCTION,
                1, POS.add(16, 0, 0), 2000, 6000, wave.id(), 10.5);
        var siege = new Duel(AiDifficulty.NORMAL);
        var covered = siege.sample(0, List.of(enemy(FIRST, 15, 90, 0)), List.of(),
                List.of(tower, wave), List.of(), POS.add(13, 0, 0), false);
        suite.check(covered.allowTowerDive() && covered.focusEnemyId() == null && covered.moveGoal().x > 10,
                "wave opens the siege route, focus stays on the building rather than a distant defender");
        var exposed = siege.sample(12, List.of(), List.of(), List.of(tower), List.of(), POS.add(13, 0, 0), false);
        suite.check(!exposed.allowTowerDive() && exposed.moveGoal().distanceTo(tower.pos()) > tower.towerRange(),
                "loss of minion cover closes the siege route");
        var highWave = new AiObservation.ObjectiveView(wave.id(), "MINION", Faction.GUARDIAN,
                0, wave.pos().add(0, 12, 0), 220, 260, null, 0);
        var bridge = siege.sample(18, List.of(), List.of(), List.of(tower, highWave), List.of(),
                POS.add(13, 0, 0), false);
        suite.check(!bridge.allowTowerDive(), "a minion outside 3D tower range cannot cover an approach");
        var ally = new AiObservation.AllyHeroView(new UUID(1, 4), "luoxia", AiHeroPool.Role.RANGED_DPS,
                POS.add(-2, 0, 0), Vec3.ZERO, 20, 100, 0, true, 0, true, false);
        var guard = new Duel(AiDifficulty.NORMAL);
        var peel = guard.sample(0, List.of(enemy(FIRST, 6, 90, 0)),
                List.of(ally), List.of(), List.of(), LANE, false);
        suite.check(peel.stance() == AiMicroEngine.Stance.PEEL_ALLY && ally.id().equals(peel.protectAllyId())
                        && peel.moveGoal().x > 3 && peel.moveGoal().x < 6,
                "frontliner intercepts within melee reach on the protected ally's side");
        var atHome = new AiObservation.AllyHeroView(ally.id(), ally.characterId(), ally.role(),
                POS.add(-72, 0, 0), Vec3.ZERO, 20, 100, 0, true, 0, false, false);
        var release = guard.sample(24, List.of(enemy(FIRST, 6, 90, 0)),
                List.of(atHome), List.of(), List.of(), LANE, false);
        suite.check(release.protectAllyId() == null && release.stance() != AiMicroEngine.Stance.PEEL_ALLY
                        && release.moveGoal().x > 0, "the guard releases a recalled ally and stays on the front");
    }

    private static void projectileTiming(ArenaFixtureChecks.Suite suite) {
        Vec3 direction = new Vec3(-1, 0, 0);
        var incoming = new AiObservation.HazardView(POS.add(12, 1, 0), direction, 0.6, 0, 1.0);
        var overhead = new AiObservation.HazardView(POS.add(12, 6, 0), direction, 0.6, 0, 1.0);
        var passed = new AiObservation.HazardView(POS.add(6, 1, 0), direction, 0.6, 0, 2.0);
        var diving = new AiObservation.HazardView(POS.add(4, 5, 0), new Vec3(-1, -1, 0), .4, 0, 1);
        var grazing = new AiObservation.HazardView(POS.add(6, 2.5, 0), direction, .4, 0, 1);
        suite.check(Double.isInfinite(overhead.threatEta(POS, 1.8, .45, 4))
                        && Double.isInfinite(passed.threatEta(POS, 1.8, .45, 4))
                        && diving.threatEta(POS, 1.8, .45, 4) < 2.0
                        && grazing.threatEta(POS, 1.8, .45, 4) == 2.0
                        && Double.isInfinite(grazing.threatEta(POS, .9, .45, 4)),
                "defensive timing uses observed age, unit height and the shot's vertical motion and radius");
        for (var shot : List.of(overhead, passed, incoming)) {
            var result = new Duel(AiDifficulty.HARD).sample(0, List.of(), List.of(),
                    List.of(), List.of(shot), LANE, false);
            suite.check(shot == incoming ? Math.abs(result.moveGoal().z) > 2.0 : result.moveGoal().equals(LANE),
                    "dodge intersects the body in the future even without a visible shooter: " + shot);
        }
        var easy = new Duel(AiDifficulty.EASY).sample(0, List.of(), List.of(),
                List.of(), List.of(incoming), LANE, false);
        suite.check(easy.moveGoal().equals(LANE), "late easy observation does not produce a reflex dodge");
    }

    private static AiObservation.EnemyHeroView enemy(UUID id, double x, float hp, float shield) {
        return new AiObservation.EnemyHeroView(id, "hanze", AiHeroPool.Role.MAGE, POS.add(x, 0, 0),
                Vec3.ZERO, 90, hp, 100, shield, false, false, null, 0);
    }

    private static final class Duel {
        private final AiMicroEngine engine = new AiMicroEngine();
        private final AiReactionBuffer memory;
        private int enemyLevel = 5;
        private float health = 100;
        private boolean defending;

        Duel(AiDifficulty tier) {
            memory = new AiReactionBuffer(tier, 192L);
        }

        AiMicroEngine.Decision sample(long tick, List<AiObservation.EnemyHeroView> enemies) {
            return sample(tick, enemies, List.of(), List.of(), List.of(), LANE, false);
        }

        AiMicroEngine.Decision sample(long tick, List<AiObservation.EnemyHeroView> enemies,
                List<AiObservation.AllyHeroView> allies, List<AiObservation.ObjectiveView> objectives,
                List<AiObservation.HazardView> hazards, Vec3 goal, boolean disengage) {
            var self = new AiObservation.SelfState(SELF, Faction.GUARDIAN, defending ? "luoxia" : "chixiao",
                    defending ? AiHeroPool.Role.RANGED_DPS : AiHeroPool.Role.VANGUARD,
                    POS, POS.add(0, 1.6, 0), Vec3.ZERO, -90, 0, health, 100, 0, 100, 100, 5, 100, 0, true, false,
                    null, false, false, false, false, false, false, false, false, false, false, false,
                    new int[4], new int[]{1, 1, 1, 1}, true, 0,
                    defending ? com.myriad.character.skills.luoxia.LuoxiaRework.STEADY_RANGE : 3.3);
            var arena = new AiObservation.ArenaContext(tick, MatchTempo.CHERRY_V4,
                    POS.add(-72, 0, 0), POS.add(72, 0, 0), POS.add(defending ? -8 : -60, 0, 0), POS.add(60, 0, 0),
                    List.of(POS), false, false, false, 3, 0);
            var cues = enemies.stream().map(e -> new AiObservation.EnemyCue(e.id(), e.role(), e.pos(),
                    e.health(), e.maxHealth(), e.shield(), enemyLevel, true, true, e.crowdControlled(),
                    false, false, false, false, false, false, 1)).toList();
            var obs = new AiObservation(tick, self, allies, enemies, objectives,
                    List.of(), List.of(), hazards, List.of(), arena, cues);
            long now = tick + memory.profile().maxDelayTicks();
            memory.ingest(obs, now);
            return engine.evaluate(memory.latestAvailable(), memory, goal, false, false, defending,
                    disengage, AiTeamCoordinator.TeamPlan.EMPTY, now);
        }
    }
}
