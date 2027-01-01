package com.myriad.game.ai.engine;

import com.myriad.character.skills.huzuo.TwinControls;
import com.myriad.character.skills.huzuo.TwinRules;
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
    private boolean madeContact, sampled;
    private String exposedPatch, searching, checked;
    private long avoidUntil, checkUntil, revisitAt, leaveUntil;
    private Vec3 exit;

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
        return decide(obs, memory, now, elapsed, radius, obs.self().hpRatio(), null);
    }

    /** Only the owner's two bodies can provide an exact combined timeout score. */
    Decision decide(AiObservation obs, AiReactionBuffer memory, long now, int elapsed, double radius,
                    double ownScore, TwinControls twins) {
        Decision plan = choose(obs, memory, now, elapsed, radius, ownScore, twins);
        if (returning || plan.protectConcealment()) return plan;
        Vec3 dodge = footwork.evade(obs, difficulty, plan.moveGoal(), now);
        if (dodge == plan.moveGoal()) return plan;
        return new Decision(plan.stance(), plan.focusEnemyId(), null, clipped(dodge, radius - .5),
                plan.aimPoint(), plan.aimVelocity(), false, plan.blindCastOpportunity());
    }

    private Decision choose(AiObservation obs, AiReactionBuffer memory, long now, int elapsed, double radius,
                            double ownScore, TwinControls twins) {
        var self = obs.self();
        Vec3 here = self.pos();
        Vec3 center = DuelArena.center();
        double offset = horizontal(here, center);
        var enemy = obs.visibleEnemies().stream().filter(AiObservation.EnemyHeroView::lineOfSight)
                .findFirst().orElse(null);
        double distance = enemy == null ? Double.POSITIVE_INFINITY : horizontal(here, enemy.pos());
        // Debounce damage packets from the same exchange. Count a ranged hit only with a visible source.
        // A swap changes the active bar without losing health. Count damage to either body once.
        boolean hardTwins = twins != null && difficulty == AiDifficulty.HARD;
        float health = hardTwins ? (float) ownScore : self.hpRatio();
        boolean hurt = sampled && health < lastHp;
        sampled = true;
        if (health < lastHp && now >= nextHitSample) {
            if (offset > 17 || self.isCrowdControlled() && offset > 9) cornerHits++;
            if (enemy != null && distance > 7) farHits++;
            nextHitSample = now + 12;
        }
        if (now >= nextManaSample && self.maxMana() > 0 && self.manaRatio() < .15f) {
            drySamples++;
            nextManaSample = now + 40;
        }
        lastHp = health;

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
        if (enemy != null) {
            madeContact = true;
            lostContactAt = -1;
            searching = checked = null;
        }
        // A visible opponent in our patch or a personal reveal is enough to abandon cover.
        // No opponent position is inferred from a ward, an impact or an exposure warning.
        String patch = self.currentBrushId();
        boolean exposed = patch != null && (obs.scouting().exposed() || hurt || obs.nearDanger(here, .5)
                || enemy != null && patch.equals(enemy.brushId()));
        if (exposed) {
            exposedPatch = patch;
            avoidUntil = now + 90;
        }
        if (now >= avoidUntil) exposedPatch = null;
        if (elapsed < 1480 && patch != null && patch.equals(exposedPatch)
                && (self.hpRatio() < .5 || now < withdrawUntil || self.outOfCombatBloodTicks() > 0)) {
            if (exit == null || now >= leaveUntil || obs.nearDanger(exit, 1)) {
                exit = leaveBrush(obs, enemy, safe);
                leaveUntil = now + 24;
            }
        }
        if (exit != null && elapsed < 1480 && now < leaveUntil && horizontal(here, exit) > 1.2) {
            return new Decision(Stance.RETREAT, null, null, clipped(exit, safe), null, Vec3.ZERO, false, false);
        }
        exit = null;
        if (enemy == null) return search(obs, memory, now, elapsed, safe);
        if (holdCenter && elapsed < 1000) safe = Math.min(safe, 9);

        boolean urgent = elapsed >= 1580 && ownScore <= enemy.hpRatio();
        boolean protectLead = elapsed >= 1560 && ownScore > enemy.hpRatio();
        boolean waiting = !self.skillReady(0) && !self.skillReady(2) && !self.skillReady(3)
                || self.manaRatio() < .14 || self.silenced();
        boolean pressured = self.hpRatio() + .12 < enemy.hpRatio() && waiting
                || self.hpRatio() < .42 && self.hasHealingPill()
                || self.hpRatio() < .6 && enemy.stealthCapable() && !self.escapeReady();
        if (hardTwins && canContinueRelay(obs, twins, enemy, distance, now)) {
            // Do not sit out an entire mark or leave the reserve alone for a healing pill.
            pressured = false;
            withdrawUntil = 0;
        }
        if (!urgent && !protectLead && pressured && now >= nextWithdrawal && elapsed < 1480) {
            // In Solo a full potion retreat gives up much of the rescue deadline. Against
            // a melee rival, briefly break contact so the survivor can turn and counter.
            boolean counter = hardTwins && twins.solo() && !enemy.role().isRanged();
            withdrawUntil = now + (counter ? 22 : self.hasHealingPill() ? 128 : 45);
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
            case "huzuo" -> AiCombatFootwork.twinSpacing(obs, difficulty == AiDifficulty.HARD);
            case "qinuo" -> 10;
            case "yike" -> 8.7;
            case "jie" -> self.counterReach() > 10 ? 7.5 : 2.85;
            default -> ranged ? 8 : 1.65;
        };
        if (hardTwins && enemy.role().isRanged()) {
            // Close through the dart's outer edge before the target's next strafe.
            spacing = twins.wei() ? 1.6 : 2.8;
        } else if (hardTwins && enemy.role().isFrontline() && enemy.shield() > 0) {
            spacing = twins.wei() ? TwinRules.BLADE_RANGE : TwinRules.DART_RANGE;
        }
        if (urgent) spacing = ranged ? 3.8 : 1.4;
        else if (waiting && ranged && !"luoxia".equals(self.characterId())) spacing += 2;
        boolean commit = urgent || !ranged || enemy.crowdControlled() || enemy.hpRatio() < .24;
        Vec3 goal = enemy.pos().add(away.scale(spacing));
        if (hardTwins && enemy.role().isRanged() && !enemy.crowdControlled() && distance > spacing + 1) {
            var track = memory.trackedEnemy(enemy.id());
            if (track != null && track.isCurrentlyVisible()) goal = goal.add(track.lead(6, 2, difficulty));
        } else if (difficulty != AiDifficulty.EASY && !urgent && distance <= spacing + 4) {
            goal = goal.add(side.scale(ranged ? 2.6 : 1.05));
        }
        return against(enemy, commit ? Stance.ENGAGE : Stance.POKE, clipped(goal, safe));
    }

    private static boolean canContinueRelay(AiObservation obs, TwinControls twins,
                                            AiObservation.EnemyHeroView enemy, double distance, long now) {
        var self = obs.self();
        if (self.isCrowdControlled() || obs.nearDanger(self.pos(), .5)) return false;
        var partner = twins.partner();
        if (partner == null) {
            if (!twins.solo()) return false;
            // Solo has a deadline. Stay for a reachable finish, not a chase across the court.
            return distance <= (twins.wei() ? TwinRules.BLADE_RANGE : TwinRules.DART_RANGE)
                    && (enemy.hpRatio() < .30 || self.hpRatio() > .35);
        }
        var prompts = obs.ownerHints().twins();
        boolean marked = prompts != null && prompts.markTicks() > now - obs.tick();
        boolean ready = twins.reserve() > .30 && twins.canSwap() && !obs.nearDanger(partner, .35)
                && permitsTravel(obs, partner)
                && partner.distanceTo(enemy.pos()) <= (twins.wei() ? TwinRules.DART_RANGE : TwinRules.WEI_Q_DASH_RANGE);
        if (enemy.role().isFrontline() && enemy.shield() > 0 && !ready) return false;
        if (ready && (marked || twins.reserve() > self.hpRatio() + .16)) return true;
        if (self.hpRatio() < .22 || self.hpRatio() + twins.reserve() < .6) return false;
        return distance <= TwinRules.DART_RANGE || ready || marked && distance <= TwinRules.WEI_Q_DASH_RANGE + 1
                || enemy.role().isRanged() && distance <= 12 && self.manaRatio() > .14;
    }

    private Decision search(AiObservation obs, AiReactionBuffer memory, long now, int elapsed, double safe) {
        var self = obs.self();
        if (lostContactAt < 0) lostContactAt = now;
        var last = memory.trackedEnemies().stream().findFirst().orElse(null);
        if (last != null && last.vanishReason != AiReactionBuffer.VanishReason.PORTAL
                && (exposedPatch == null || !exposedPatch.equals(obs.scouting().brushAt(last.lastKnownPos)))) {
            Vec3 spot = clipped(last.extrapolatedPos(now, 4), safe);
            // Give an aimed shot a short head start, then let a healthy ward carrier
            // probe from the edge before walking through the suspected hiding spot.
            boolean scout = self.hasWardItem() && self.hpRatio() >= .7 && elapsed < 1000
                    && last.ticksSinceLost(now) >= 6 && last.vanishReason == AiReactionBuffer.VanishReason.BRUSH_OR_CORNER;
            boolean blind = !last.blindCastUsed && !scout && difficulty != AiDifficulty.EASY && last.hasLineOfSight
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
                && !self.currentBrushId().equals(exposedPatch) && !obs.scouting().exposed()
                && elapsed < 1000 && difficulty != AiDifficulty.EASY;
        boolean recover = self.hpRatio() < .75 && (self.hasHealingPill() || self.outOfCombatBloodTicks() > 0);
        boolean fit = self.hpRatio() >= .7 && !recover && !self.isCrowdControlled() && !obs.nearDanger(self.pos(), 1);
        if (concealed && !fit && missing < (recover ? 155 : 38)) {
            return new Decision(Stance.POKE, null, null, self.pos(), null, Vec3.ZERO, false, false, true);
        }
        // Clear the opening wall once. With no useful track left, sweep uncovered
        // brush immediately, even if we preferred holding center last round.
        double side = self.faction() == com.myriad.game.Faction.GUARDIAN ? -1 : 1;
        Vec3 goal = center;
        if (!madeContact && elapsed < 100 && Math.abs(self.pos().x - center.x) > 10) {
            goal = center.add(side * 9, 0, side * (round % 2 == 0 ? 5.5 : -5.5));
        } else if (elapsed < 1000 && fit) {
            var next = probe(obs, now, safe);
            if (next != null) goal = next;
            else if (!obs.scouting().brushes().isEmpty() || missing >= 78) goal = center.add(-side * 17, 0, 0);
        }
        return new Decision(Stance.POKE, null, null, clipped(goal, safe), null, Vec3.ZERO, false, false);
    }

    private Vec3 probe(AiObservation obs, long now, double safe) {
        var scout = obs.scouting();
        var here = obs.self().pos();
        if (searching != null && (searching.equals(obs.self().currentBrushId()) || now >= checkUntil)) {
            checked = searching;
            revisitAt = now + 80;
            searching = null;
        }
        Vec3 next = null;
        String id = null;
        double best = Double.POSITIVE_INFINITY;
        for (var brush : scout.brushes()) {
            String key = brush.id();
            if (key.equals(exposedPatch) || key.equals(obs.self().currentBrushId())
                    || key.equals(checked) && now < revisitAt
                    || scout.wards().stream().anyMatch(at -> key.equals(scout.brushAt(at)))) continue;
            var point = AiObservation.Scouting.ground(brush);
            if (horizontal(point, DuelArena.center()) > safe || obs.nearDanger(point, 1)) continue;
            if (key.equals(searching)) return point;
            double score = horizontal(here, point);
            if (score >= best) continue;
            id = key;
            next = point;
            best = score;
        }
        searching = id;
        checkUntil = now + 145;
        return next;
    }

    private static Vec3 leaveBrush(AiObservation obs, AiObservation.EnemyHeroView enemy, double safe) {
        var center = DuelArena.center();
        var here = obs.self().pos();
        // Both real patches have a pillar between their middle and the center. Pick a
        // flank outside the grass, favoring separation only from an actually seen opponent.
        Vec3 inward = center.subtract(here).multiply(1, 0, 1).normalize();
        Vec3 side = new Vec3(-inward.z, 0, inward.x);
        Vec3 goal = center;
        double best = Double.NEGATIVE_INFINITY;
        for (int sign : new int[]{1, -1}) {
            var point = clipped(here.add(inward.scale(5)).add(side.scale(7 * sign)), safe);
            if (obs.scouting().brushAt(point) != null || obs.nearDanger(point, 1)) continue;
            double score = enemy == null ? -horizontal(point, center) : horizontal(point, enemy.pos());
            if (score > best) { best = score; goal = point; }
        }
        return goal;
    }

    private Vec3 brushAwayFrom(AiObservation obs, Vec3 opponent) {
        Vec3 best = null;
        double shortest = 17;
        for (var patch : obs.scouting().brushes()) {
            if (patch.id().equals(exposedPatch)) continue;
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
