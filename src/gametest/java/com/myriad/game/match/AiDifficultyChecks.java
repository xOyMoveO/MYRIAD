package com.myriad.game.match;

import com.myriad.character.CharacterType;
import com.myriad.character.skills.hanze.AbsoluteZeroSkill;
import com.myriad.game.Faction;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPool.Role;
import com.myriad.game.ai.AiStatAssist;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.ParticipantType;
import com.myriad.game.ai.engine.AiMicroEngine;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiReactionBuffer;
import com.myriad.game.ai.tactics.AiSkillPlacement;
import com.myriad.game.ai.tactics.AiTeamCoordinator;
import com.myriad.game.arena.MatchTempo;
import java.util.List;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** Paired inputs. Future positions are used solely for grading after the shot. */
final class AiDifficultyChecks {
    private static final UUID SELF = new UUID(91, 1), NEAR = new UUID(91, 2), FAR = new UUID(91, 3);
    private static final Vec3 POS = new Vec3(0, 64, 0), EYE = POS.add(0, 1, 0);
    private static final AiObservation.ArenaContext ARENA = new AiObservation.ArenaContext(
            4200, MatchTempo.CHERRY_V4, POS.add(-90, 0, 0), POS.add(90, 0, 0),
            POS.add(-80, 0, 0), POS.add(80, 0, 0), List.of(POS), false, false, false, 3, 0);

    private enum Pattern { STRAFE, DIAGONAL, SIDESTEP, BRAKE, REVERSE }

    static void run(ArenaFixtureChecks.Suite suite) {
        for (var tier : AiDifficulty.values()) {
            clusteredCast(suite, tier);
            crossfire(suite, tier);
            for (var pattern : Pattern.values()) {
                int hits = 0;
                double total = 0;
                for (double range : new double[]{9, 13, 17}) for (double speed : new double[]{1.28, 1.95}) {
                    for (int seed = 0; seed < 24; seed++) {
                        double miss = miss(tier, pattern, range, speed, seed);
                        if (miss < .7) hits++;
                        total += miss;
                    }
                }
                System.out.println("[ai-tier] " + tier + " " + pattern + " within=" + hits + "/144 mean=" + total / 144);
                if (tier == AiDifficulty.HARD) {
                    suite.check(hits >= 108, "hard tracks each motion pattern " + pattern + " hits=" + hits);
                } else if (tier == AiDifficulty.NORMAL && pattern != Pattern.REVERSE) {
                    suite.check(hits >= (pattern == Pattern.DIAGONAL ? 36 : 85),
                            "normal uses stable or repeated movement " + pattern + " hits=" + hits);
                }
            }
            var shot = new AiObservation.HazardView(POS.add(1.55, 1, -13), new Vec3(0, 0, 1), .45, 40, 1);
            var run = new AiReactionBuffer(tier, 42);
            var frame = scene(40, 100, new Vec3(.24, 0, 0), List.of(), List.of(), List.of(shot));
            long now = 40 + run.profile().maxDelayTicks();
            run.ingest(frame, now);
            var dodge = new AiMicroEngine().evaluate(run.latestAvailable(), run, POS.add(15, 0, 0), now);
            var seat = new MatchSeat(new UUID(3, 15), 0, ParticipantType.AI, SELF, "bot", "bot",
                    Faction.GUARDIAN, "hanze", tier, AiStatAssist.NONE);
            var ally = new AiObservation.AllyHeroView(new UUID(91, 4), "fenjue", Role.BRUISER,
                    POS.add(3, 0, 0), Vec3.ZERO, 92, 100, 0, true, 0, false, false);
            int nearby = 0;
            for (int i = 0; i < 10; i++) {
                var enemies = List.of(enemy(NEAR, POS.add(8, 0, 0), Vec3.ZERO, 65, 40),
                        enemy(FAR, POS.add(23 + i, 0, 0), Vec3.ZERO, 20, 40));
                var local = scene(40, 100, Vec3.ZERO, enemies, List.of(ally), List.of());
                AiTeamCoordinator.clearGlobal();
                if (NEAR.equals(AiTeamCoordinator.planFor(local, seat, now).focusEnemyId())) nearby++;
            }
            AiTeamCoordinator.clearGlobal();
            var brain = new AiMicroEngine();
            var memory = new AiReactionBuffer(tier, 42);
            int leave = -1;
            for (int i = 0; i <= 16; i++) {
                long tick = 100 + i;
                var enemy = enemy(NEAR, POS.add(5 - i * .12, 0, 0), Vec3.ZERO, 92, tick);
                var view = scene(tick, 82 - 3 * i, Vec3.ZERO, List.of(enemy), List.of(), List.of());
                memory.ingest(view, tick);
                if (memory.latestAvailable() == null) continue;
                var decision = brain.evaluate(memory.latestAvailable().withSelf(view.self()), memory, POS.add(10, 0, 0), tick);
                if (decision.stance() == AiMicroEngine.Stance.RETREAT) { leave = i; break; }
            }
            int stop = stopChasing(tier);
            System.out.println("[ai-tier] " + tier + " crossing=" + dodge.moveGoal().x + " focus=" + nearby
                    + "/10 exit=" + leave + " stop=" + stop);
            suite.check(tier == AiDifficulty.EASY ? dodge.moveGoal().x > 10 : dodge.moveGoal().x < 0,
                    "a shot crossing the current run is distinct from a stationary miss");
            suite.check(nearby == (tier == AiDifficulty.EASY ? 0 : 10),
                    "focus a reachable pair's opponent over a low distant bait");
            suite.check(switch (tier) {
                case EASY -> leave == -1 && stop == -1;
                case NORMAL -> leave >= 10 && leave <= 14 && stop >= 30 && stop < 40;
                case HARD -> leave >= 5 && leave < 10 && stop >= 15 && stop < 25;
            }, "react to a sustained burst and a widening gap " + tier + " retreat=" + leave + " chase=" + stop);
        }
    }

    private static void crossfire(ArenaFixtureChecks.Suite suite, AiDifficulty tier) {
        double[] sides = new double[2];
        for (int i = 0; i < sides.length; i++) {
            var memory = new AiReactionBuffer(tier, 42);
            var shot = new AiObservation.HazardView(POS.add(-12, 1, 0), new Vec3(1, 0, 0), .45, 40, 1);
            var flank = new AiObservation.HazardView(POS.add(-13, 1, i == 0 ? 2 : -2), new Vec3(1, 0, 0), .45, 40, 1);
            var view = scene(40, 100, Vec3.ZERO, List.of(), List.of(), List.of(shot, flank));
            long now = 40 + memory.profile().maxDelayTicks();
            memory.ingest(view, now);
            var decision = new AiMicroEngine().evaluate(memory.latestAvailable(), memory, POS.add(10, 0, 0), now);
            sides[i] = decision.moveGoal().z;
        }
        if (tier == AiDifficulty.HARD) {
            suite.check(sides[0] < -2 && sides[1] > 2, "choose the open gap between staggered shots");
        } else if (tier == AiDifficulty.NORMAL) {
            suite.check(Math.abs(sides[0]) > 1 && sides[0] == sides[1], "normal handles the first shot");
        } else suite.check(sides[0] == 0 && sides[1] == 0, "easy keeps moving toward its goal");
    }

    private static void clusteredCast(ArenaFixtureChecks.Suite suite, AiDifficulty tier) {
        double radius = AbsoluteZeroSkill.RADIUS;
        var victim = enemy(NEAR, POS.add(9, 0, 0), Vec3.ZERO, 54, 30);
        int pairs = 0;
        for (double spacing : new double[]{4.9, 5.6, 6.4, 7, 8.9}) {
            var other = enemy(FAR, victim.pos().add(0, 0, spacing), Vec3.ZERO, 100, 30);
            var obs = scene(30, 100, Vec3.ZERO, List.of(victim, other), List.of(), List.of());
            var memory = new AiReactionBuffer(tier, 51);
            memory.ingest(obs, 42);
            var center = AiSkillPlacement.coverGroup(CharacterType.HANZE, 104, memory.latestAvailable(), tier,
                    memory.trackedEnemy(NEAR), victim.pos());
            suite.check(center.distanceTo(victim.pos()) < radius, "the original frozen target stays in the field");
            if (center.distanceTo(other.pos()) < radius) pairs++;
            var hidden = new AiObservation.EnemyHeroView(FAR, "hanze", Role.MAGE, other.pos(), Vec3.ZERO,
                    90, 100, 100, 0, false, false, null, 30, false);
            var indirect = scene(30, 100, Vec3.ZERO, List.of(victim, hidden), List.of(), List.of());
            suite.check(AiSkillPlacement.coverGroup(CharacterType.HANZE, 104, indirect, tier,
                    memory.trackedEnemy(NEAR), victim.pos()).equals(victim.pos()), "do not aim a field using team-only sight");
        }
        suite.check(pairs == switch (tier) { case EASY -> 0; case NORMAL -> 2; case HARD -> 4; },
                "cover two targets without abandoning the first " + tier + " pairs=" + pairs);
    }

    private static int stopChasing(AiDifficulty tier) {
        var brain = new AiMicroEngine();
        var memory = new AiReactionBuffer(tier, 41);
        for (int i = 0; i < 42; i++) {
            var runner = enemy(NEAR, POS.add(15 + i * .21, 0, 0), Vec3.ZERO, 90, i);
            var view = scene(i, 100, Vec3.ZERO, List.of(runner), List.of(), List.of());
            long now = i + memory.profile().maxDelayTicks();
            memory.ingest(view, now);
            if (brain.evaluate(memory.latestAvailable(), memory, POS.add(8, 0, 0), now).focusEnemyId() == null) return i;
        }
        return -1;
    }

    private static Vec3 position(Pattern pattern, int seed, double t, double distance) {
        double pace = (seed % 2 == 0 ? 1 : -1) * (.18 + .055 * (seed % 3));
        double shift = switch (pattern) {
            case STRAFE, DIAGONAL -> t;
            case SIDESTEP -> 3 * Math.sin((t + seed) * .32);
            case BRAKE -> Math.min(t, -7);
            case REVERSE -> -Math.abs(t + 5);
        };
        return POS.add(distance + (pattern == Pattern.DIAGONAL ? .19 * t : 0), 0, pace * shift);
    }

    private static double miss(AiDifficulty tier, Pattern pattern, double distance, double speed, int seed) {
        var memory = new AiReactionBuffer(tier, seed);
        AiReactionBuffer.AimAngles aim = null;
        for (int t = -26; t <= 0; t++) {
            Vec3 pos = position(pattern, seed, t, distance);
            Vec3 reported = pattern == Pattern.BRAKE ? new Vec3(0, 0, seed % 2 == 0 ? .12 : -.12) : Vec3.ZERO;
            long now = 100 + t;
            var frame = scene(now, 100, Vec3.ZERO, List.of(enemy(NEAR, pos, reported, 80, now)), List.of(), List.of());
            memory.ingest(frame, now);
            var track = memory.trackedEnemy(NEAR);
            if (track != null) aim = memory.computeAim(NEAR, EYE, track.lastKnownPos.add(0, 1, 0), track.lastKnownVel, speed);
        }
        var ray = Vec3.directionFromRotation(aim.pitch(), aim.yaw());
        double closest = Double.POSITIVE_INFINITY;
        for (double t = 0; t <= 20; t += .125) {
            var point = position(pattern, seed, t + 1, distance).add(0, 1, 0);
            closest = Math.min(closest, EYE.add(ray.scale(t * speed)).distanceTo(point));
        }
        return closest;
    }

    private static AiObservation.EnemyHeroView enemy(UUID id, Vec3 pos, Vec3 vel, float hp, long tick) {
        return new AiObservation.EnemyHeroView(id, "hanze", Role.MAGE, pos, vel, 90,
                hp, 100, 0, false, false, null, tick);
    }

    private static AiObservation scene(long tick, float hp, Vec3 velocity,
            List<AiObservation.EnemyHeroView> enemies, List<AiObservation.AllyHeroView> allies,
            List<AiObservation.HazardView> hazards) {
        var self = new AiObservation.SelfState(SELF, Faction.GUARDIAN, "hanze", Role.MAGE,
                POS, EYE, velocity, -90, 0, hp, 100, 0, 100, 100, 6, 0, 0,
                true, false, null, false, false, false, false, false, false, false, false, false, false, false,
                new int[4], new int[]{1, 1, 1, 1});
        var cues = enemies.stream().map(e -> new AiObservation.EnemyCue(e.id(), e.role(), e.pos(),
                e.health(), e.maxHealth(), e.shield(), 6, true, true, false, false, false, false, false,
                false, false, 1)).toList();
        return new AiObservation(tick, self, allies, enemies, List.of(), List.of(), List.of(), hazards, List.of(), ARENA, cues);
    }
}
