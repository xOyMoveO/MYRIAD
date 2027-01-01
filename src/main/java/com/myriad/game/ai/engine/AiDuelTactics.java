package com.myriad.game.ai.engine;

import com.myriad.character.skills.luoxia.LuoxiaBow;
import com.myriad.character.skills.luoxia.LuoxiaRework;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.engine.AiMicroEngine.Decision;
import com.myriad.game.ai.engine.AiMicroEngine.Stance;
import com.myriad.game.duel.DuelArena;
import com.myriad.game.duel.Duels;
import net.minecraft.world.phys.Vec3;

/**
 * One life of arena decisions. Only released observations, the public ring and the
 * player's own body feed this policy. The next life inherits no tracks or enemy positions.
 */
public final class AiDuelTactics {
    private final AiCombatFootwork footwork = new AiCombatFootwork();
    private final AiDifficulty difficulty;
    private final boolean alternate;
    private final boolean holdCenter;
    private final int round;
    private boolean returning;
    private float lastHp = 1;
    private int cornerHits;
    private int farHits;
    private final boolean rangedPressure, needMana;
    private int drySamples;
    private long nextManaSample;
    private long nextHitSample;
    private long lostContactAt = -1;
    private long withdrawUntil;
    private long nextWithdrawal;

    public AiDuelTactics(AiDifficulty difficulty, AiDuelTactics previous) {
        this.difficulty = difficulty;
        round = previous == null ? 1 : previous.round + 1;
        boolean adapt = difficulty == AiDifficulty.HARD && previous != null;
        boolean reacts = difficulty != AiDifficulty.EASY && previous != null;
        rangedPressure = reacts && previous.farHits >= (adapt ? 3 : 5);
        needMana = reacts && previous.drySamples >= (adapt ? 3 : 5);
        holdCenter = adapt && previous.cornerHits >= 2;
        // Repeated pressure should keep the counter-build rather than toggle it every round.
        alternate = reacts && (rangedPressure || holdCenter || adapt && previous.lastHp < .30f
                || previous.alternate && previous.lastHp < .60f);
    }

    public boolean rangedPressure() { return rangedPressure; }
    public boolean needMana() { return needMana; }
    public boolean alternate() { return alternate; }
    public boolean holdCenter() { return holdCenter; }
    public AiDifficulty difficulty() { return difficulty; }
    public int round() { return round; }
    boolean returning() { return returning; }

    public Decision decide(AiObservation obs, AiReactionBuffer memory, long now, int elapsed, double radius) {
        return decide(obs, memory, now, elapsed, radius, obs.self().hpRatio());
    }

    /** Only the owner's two bodies can provide an exact combined timeout score. */
    Decision decide(AiObservation obs, AiReactionBuffer memory, long now, int elapsed, double radius,
                    double ownScore) {
        Decision plan = choose(obs, memory, now, elapsed, radius, ownScore);
        if (returning || plan.protectConcealment()) return plan;
        Vec3 dodge = footwork.evade(obs, difficulty, plan.moveGoal(), now);
        if (dodge == plan.moveGoal()) return plan;
        return new Decision(plan.stance(), plan.focusEnemyId(), null, clipped(dodge, radius - .5),
                plan.aimPoint(), plan.aimVelocity(), false, plan.blindCastOpportunity());
    }

    private Decision choose(AiObservation obs, AiReactionBuffer memory, long now, int elapsed, double radius,
                            double ownScore) {
        var self = obs.self();
        Vec3 here = self.pos();
        Vec3 center = DuelArena.center();
        double offset = horizontal(here, center);
        var enemy = obs.visibleEnemies().stream().filter(AiObservation.EnemyHeroView::lineOfSight)
                .findFirst().orElse(null);
        double distance = enemy == null ? Double.POSITIVE_INFINITY : horizontal(here, enemy.pos());
        // Debounce damage packets from the same exchange. Count a ranged hit only with a visible source.
        if (self.hpRatio() < lastHp && now >= nextHitSample) {
            if (offset > 17 || self.isCrowdControlled() && offset > 9) cornerHits++;
            if (enemy != null && distance > 7) farHits++;
            nextHitSample = now + 12;
        }
        if (now >= nextManaSample && self.maxMana() > 0 && self.manaRatio() < .15f) {
            drySamples++;
            nextManaSample = now + 40;
        }
        lastHp = self.hpRatio();

        // Reserve travel time for a detour around a pillar. Re-enter deeply enough that
        // the next strafe cannot take us straight back through the edge.
        double lead = switch (difficulty) {
            case EASY -> 1.0;
            case NORMAL -> 2.4;
            case HARD -> 3.4;
        };
        double safe = Math.max(4, radius - (elapsed >= 1000 ? lead : 1));
        returning = offset > radius - .5 || elapsed >= 1000 && offset > safe + (returning ? -1.5 : 0);
        if (returning) {
            return new Decision(Stance.RETREAT, enemy == null ? null : enemy.id(), null,
                    center, null, Vec3.ZERO, false, false);
        }
        if (holdCenter && elapsed < 1000) safe = Math.min(safe, 9);
        if (enemy == null) return search(obs, memory, now, elapsed, safe);

        lostContactAt = -1;
        boolean urgent = elapsed >= 1580 && ownScore <= enemy.hpRatio();
        boolean protectLead = elapsed >= 1560 && ownScore > enemy.hpRatio();
        boolean waiting = !self.skillReady(0) && !self.skillReady(2) && !self.skillReady(3)
                || self.manaRatio() < .14 || self.silenced();
        boolean pressured = self.hpRatio() + .12 < enemy.hpRatio() && waiting
                || self.hpRatio() < .42 && self.hasHealingPill()
                || self.hpRatio() < .6 && enemy.stealthCapable() && !self.escapeReady();
        if (!urgent && !protectLead && pressured && now >= nextWithdrawal && elapsed < 1480) {
            withdrawUntil = now + (self.hasHealingPill() ? 128 : 45);
            nextWithdrawal = withdrawUntil + 90;
        }
        Vec3 away = here.subtract(enemy.pos()).multiply(1, 0, 1).normalize();
        if (away.lengthSqr() < .01) away = new Vec3(1, 0, 0);
        int weave = difficulty == AiDifficulty.HARD ? 17 : 32;
        Vec3 side = new Vec3(-away.z, 0, away.x).scale((elapsed / weave + round) % 2 == 0 ? 1 : -1);
        if (!urgent && (protectLead || now < withdrawUntil)) {
            Vec3 escape = here.add(away.scale(6)).add(side.scale(4));
            if (elapsed < 1000 && difficulty != AiDifficulty.EASY) {
                Vec3 cover = brushAwayFrom(obs, enemy.pos());
                if (cover != null) escape = cover;
            }
            return against(enemy, Stance.RETREAT, clipped(escape, safe));
        }
        boolean ranged = self.role().isRanged();
        double spacing = switch (self.characterId()) {
            case "luoxia" -> obs.ownerHints().fullDraw() ? LuoxiaRework.STEADY_RANGE - 4
                    : LuoxiaBow.NORMAL_RANGE - 1.5;
            case "huzuo" -> AiCombatFootwork.twinSpacing(obs);
            case "qinuo" -> 10;
            case "yike" -> 8.7;
            case "jie" -> 4;
            default -> ranged ? 8 : 1.65;
        };
        if (urgent) spacing = ranged ? 3.8 : 1.4;
        else if (waiting && ranged && !"luoxia".equals(self.characterId())) spacing += 2;
        boolean commit = urgent || !ranged || enemy.crowdControlled() || enemy.hpRatio() < .24;
        Vec3 goal = enemy.pos().add(away.scale(spacing));
        if (difficulty != AiDifficulty.EASY && !urgent && distance <= spacing + 4) {
            goal = goal.add(side.scale(ranged ? 2.6 : 1.05));
        }
        return against(enemy, commit ? Stance.ENGAGE : Stance.POKE, clipped(goal, safe));
    }

    private Decision search(AiObservation obs, AiReactionBuffer memory, long now, int elapsed, double safe) {
        var self = obs.self();
        if (lostContactAt < 0) lostContactAt = now;
        var last = memory.trackedEnemies().stream().findFirst().orElse(null);
        if (last != null && last.vanishReason != AiReactionBuffer.VanishReason.PORTAL) {
            Vec3 spot = clipped(last.extrapolatedPos(now, 4), safe);
            boolean blind = !last.blindCastUsed && difficulty != AiDifficulty.EASY && last.hasLineOfSight
                    && last.ticksSinceLost(now) <= memory.profile().brushBlindCastWindowTicks()
                    && horizontal(self.pos(), spot) <= 11 && self.hpRatio() >= .45;
            if (horizontal(self.pos(), spot) > 1.1 || blind) {
                return new Decision(Stance.PURSUE_LAST_KNOWN, last.id, null, spot,
                        spot.add(0, 1, 0), Vec3.ZERO, false, blind);
            }
        }
        // A bounded grass hold supports regeneration, but a missed ambush still leads to a search.
        var center = DuelArena.center();
        long missing = now - lostContactAt;
        boolean concealed = self.currentBrushId() != null && !self.currentBrushId().isBlank()
                && !obs.scouting().exposed() && elapsed < 1000 && difficulty != AiDifficulty.EASY;
        boolean recover = self.hpRatio() < .75 && (self.hasHealingPill() || self.outOfCombatBloodTicks() > 0);
        if (concealed && missing < (recover ? 155 : 38)) {
            return new Decision(Stance.POKE, null, null, self.pos(), null, Vec3.ZERO, false, false, true);
        }
        // Walk to a flank of the opening wall. Then alternate open center, both brush
        // patches and the opposite gate so a hidden stationary opponent can be discovered.
        double side = self.faction() == com.myriad.game.Faction.GUARDIAN ? -1 : 1;
        Vec3 goal = center;
        if (elapsed < 100 && Math.abs(self.pos().x - center.x) > 10) {
            goal = center.add(side * 9, 0, side * (round % 2 == 0 ? 5.5 : -5.5));
        } else if (elapsed < 1000 && !holdCenter && missing >= 78) {
            int step = (int) ((missing - 78) / 118 % 4);
            if (step % 2 == 0 && obs.scouting().brushes().size() == 2) {
                goal = AiObservation.Scouting.ground(obs.scouting().brushes().get((step / 2 + round) % 2));
            } else if (step == 1) {
                goal = center.add(-side * 17, 0, 0);
            }
        }
        return new Decision(Stance.POKE, null, null, clipped(goal, safe), null, Vec3.ZERO, false, false);
    }

    private static Vec3 brushAwayFrom(AiObservation obs, Vec3 opponent) {
        Vec3 best = null;
        double shortest = 17;
        for (var patch : obs.scouting().brushes()) {
            var goal = AiObservation.Scouting.ground(patch);
            double travel = horizontal(obs.self().pos(), goal);
            if (travel < shortest && horizontal(opponent, goal) > travel + 1) {
                shortest = travel;
                best = goal;
            }
        }
        return best;
    }

    private static Decision against(AiObservation.EnemyHeroView enemy, Stance stance, Vec3 goal) {
        return new Decision(stance, enemy.id(), null, goal, enemy.pos().add(0, 1, 0),
                enemy.velocity(), false, false);
    }

    /** A skill or detour can still take a partial step inward when already outside. */
    public static boolean permitsTravel(AiObservation obs, Vec3 to) {
        return !Duels.active() || !Duels.participant(obs.self().playerId())
                || improvesSafety(obs.self().pos(), to, Duels.radius());
    }

    public static boolean improvesSafety(Vec3 from, Vec3 to, double radius) {
        var center = DuelArena.center();
        double end = horizontal(to, center);
        return end <= radius - .3 || end < horizontal(from, center) && end <= DuelArena.RADIUS;
    }

    private static double horizontal(Vec3 a, Vec3 b) {
        return Math.hypot(a.x - b.x, a.z - b.z);
    }

    private static Vec3 clipped(Vec3 goal, double radius) {
        var center = DuelArena.center();
        var flat = goal.subtract(center).multiply(1, 0, 1);
        return center.add(flat.lengthSqr() <= radius * radius ? flat : flat.normalize().scale(radius));
    }
}
