package com.myriad.game.ai.tactics;

import com.myriad.game.HeroRespawnSystem;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiTerritorySafety;
import com.myriad.game.ai.macro.JointPlanner.Bid;
import com.myriad.game.ai.macro.JointPlanner.Engagement;
import com.myriad.game.ai.macro.JointPlanner.Job;
import com.myriad.game.ai.tactics.AiTeamCoordinator.TeamMember;
import com.myriad.game.arena.MatchBalance;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** The most exposed local engagement on the current team clock. Measure
 * arrivals once before evaluating the whole set of alternative assignments. */
record AiEngagement(Engagement window, TeamMember holder, Vec3 exit, List<Integer> arrivals) {
    static AiEngagement assess(AiObservation obs, List<TeamMember> team, List<TeamMember> members,
                               Map<UUID, AiDifficulty> tiers, Map<UUID, AiAllocation.Availability> active,
                               AiLaneEconomy.Wave wave) {
        if (obs.enemyCues().size() < 2) return null;
        AiEngagement priority = null;
        for (int i = 0; i < members.size(); i++) {
            var holder = members.get(i);
            if (tiers.get(holder.id()) != AiDifficulty.HARD || active.get(holder.id()).recovering()
                    || holder.immobilized() || holder.critical() || protectedByTower(obs, holder.pos())) continue;

            int attackers = 0;
            double nearest = Double.POSITIVE_INFINITY;
            for (var foe : obs.enemyCues()) {
                if (!foe.visibleToTeam() || !foe.alive() || foe.crowdControlled() || foe.hpRatio() < .35) continue;
                double distance = foe.pos().distanceToSqr(holder.pos());
                if (distance > 24 * 24) continue;
                nearest = Math.min(nearest, distance);
                attackers++;
            }
            if (attackers < 2 || nearest > 19 * 19) continue;

            int needed = attackers - 1;
            for (var mate : team) if (!active.containsKey(mate.id()) && !mate.immobilized()
                    && mate.hpRatio() >= .5 && mate.pos().distanceToSqr(holder.pos()) <= 12 * 12) needed--;
            if (needed <= 0) continue;
            // Contact allows less time when the holder is already injured.
            int deadline = (int) (20 + 34 * holder.hpRatio() + Math.max(0, Math.sqrt(nearest) - 10) / .38);
            boolean canReinforce = !AiTerritorySafety.isInEnemyDefenseDanger(obs, holder.pos());
            var onFront = new ArrayList<Integer>(members.size());
            var arrivals = new ArrayList<Integer>(members.size());
            for (var mate : members) {
                double distance = mate.pos().distanceToSqr(holder.pos());
                boolean mobile = tiers.get(mate.id()) != AiDifficulty.EASY
                        && !mate.id().equals(holder.id()) && !mate.immobilized()
                        && mate.hpRatio() >= .48 && !active.get(mate.id()).recovering();
                int eta = mobile && distance < 38 * 38
                        ? AiArrival.ticks(obs, mate.pos(), mate.role(), holder.pos()) : Integer.MAX_VALUE;
                arrivals.add(canReinforce ? eta : Integer.MAX_VALUE);
                // This contact may be nowhere near the next wave. A nearby
                // ally already on the front need not travel to the wave first.
                boolean here = distance <= 20 * 20;
                onFront.add(here ? eta : Integer.MAX_VALUE);
            }
            var arena = obs.arena();
            long elapsed = arena.matchElapsedTicks();
            int respawn = HeroRespawnSystem.waitTicks(holder.level(), elapsed, arena.tempo(), false);
            double lost = (wave.sharedGold() + (holder.level() < 20 ? wave.sharedXp() * .22 : 0))
                    * respawn / arena.tempo().waveIntervalTicks();
            // Use public neutral bounty assumptions. Never read streaks, rune
            // choices or actual future payouts from the match.
            double bounty = MatchBalance.killReward(false, elapsed, 0, 0, 0) + MatchBalance.ASSIST_GOLD_POOL
                    + .22 * (MatchBalance.killReward(true, elapsed, 0, 0, 0) + MatchBalance.ASSIST_XP_POOL);
            // Charge the expected loss of an unanswered fight. Even full
            // local exposure is not the same thing as certain death.
            double exposure = 1 - .65 * holder.hpRatio() / needed;
            var window = new Engagement(i, deadline, needed, (lost + bounty) * exposure, onFront);
            if (priority == null || window.loss() / deadline > priority.window.loss() / priority.window.deadline())
                priority = new AiEngagement(window, holder, retreat(obs, holder, team), arrivals);
        }
        return priority;
    }

    private static boolean protectedByTower(AiObservation obs, Vec3 position) {
        for (var obj : obs.objectives()) {
            if (obj.faction() == obs.self().faction() && (obj.isTower() || obj.isCrystal())
                    && obj.health() > 0 && position.distanceToSqr(obj.pos()) <= 13 * 13) return true;
        }
        return false;
    }

    private static Vec3 retreat(AiObservation obs, TeamMember holder, List<TeamMember> team) {
        Vec3 home = obs.arena().ownFountain(), from = holder.pos(), destination = home;
        double best = from.distanceToSqr(home);
        for (var ally : team) {
            if (ally.id().equals(holder.id()) || ally.immobilized() || ally.hpRatio() < .48) continue;
            double gap = from.distanceToSqr(ally.pos());
            if (gap < 9 * 9 || gap >= best || ally.pos().distanceToSqr(home) >= from.distanceToSqr(home)
                    || AiTeamCoordinator.countNearbyActiveEnemies(obs, ally.pos(), 15) > 0
                    || AiRouteEstimate.disconnected(from, ally.pos())) continue;
            destination = ally.pos();
            best = gap;
        }
        Vec3 exit = from.lerp(destination, Math.min(1, 15 / Math.max(1, Math.sqrt(best))));
        if (AiRouteEstimate.disconnected(from, exit) || AiTeamCoordinator.countNearbyActiveEnemies(obs, exit, 11) > 0)
            exit = home;
        return AiTerritorySafety.clampGoalToSafeTerritory(obs, exit, false);
    }

    void offer(int index, TeamMember member, List<Bid> menu, AiAllocation.Order old) {
        if (index == window.seat()) {
            int travel = (int) Math.ceil(Math.min(15, exit.distanceTo(holder.pos())) / .27);
            menu.add(new Bid(Job.FALL_BACK, "relief", travel, 15, 15, travel, 2000, 0, 0, .5,
                    old != null && old.bid().job() == Job.FALL_BACK));
        } else if (arrivals.get(index) < window.deadline() && window.onFront().get(index) >= window.deadline()) {
            int eta = arrivals.get(index);
            menu.add(new Bid(Job.COVER, "relief", eta, 0, 0, eta, window.deadline(), 0,
                    8 + (1 - member.hpRatio()) * 60, 1, old != null && old.bid().job() == Job.COVER));
        }
    }
}
