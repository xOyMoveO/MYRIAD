package com.myriad.game.ai.tactics;

import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.JungleLedger;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiObservation.CampView;
import com.myriad.game.ai.engine.AiTerritorySafety;
import com.myriad.game.ai.macro.JointPlanner.Bid;
import com.myriad.game.ai.macro.JointPlanner.Job;
import com.myriad.game.ai.tactics.AiTeamCoordinator.TeamMember;
import com.myriad.game.arena.MonsterType;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** Short-term economic memory, owned by one team. A disappearance with nobody
 * nearby suggests a lost resource. It never identifies or locates a thief. */
final class AiCampPressure {
    private static final class History {
        boolean stocked;
        long lastFriendly = -1000, lastLoss = -10000;
        Vec3 marker;
    }
    private final Map<String, History> history = new HashMap<>();
    private final Map<String, AiObservation.EnemyCue> threats = new HashMap<>();
    private final Map<String, Double> exposure = new HashMap<>();
    private boolean invaded;
    private long counterUntil;

    void reset() {
        history.clear();
        counterUntil = 0;
        threats.clear();
        exposure.clear();
        invaded = false;
    }

    static boolean eligible(CampView c) {
        var type = MonsterType.byId(c.typeId());
        return type != null && (type.isSmallMonster() || type.isMediumMonster());
    }

    void observe(AiObservation obs, List<TeamMember> team, long now, Map<UUID, Vec3> velocity) {
        threats.clear();
        exposure.clear();
        invaded = false;
        for (var c : obs.camps()) {
            String id = c.spawnPointId();
            if (id == null || !eligible(c) || AiInvasion.enemySide(obs, c.marker())) continue;
            History h = history.computeIfAbsent(id, k -> new History());
            h.marker = c.marker();
            for (var friend : team) if (friend.pos().distanceToSqr(h.marker) < 23 * 23) h.lastFriendly = now;
            var state = obs.arena().neutral().get(id);
            if (state != null) {
                if (h.stocked && state.ready() > now && now - h.lastFriendly > 50) h.lastLoss = now;
                h.stocked = state.ready() == 0;
            }
            double closest = 31 * 31;
            for (var e : obs.enemyCues()) {
                if (!e.visibleToTeam() || !e.alive()) continue;
                double distance = e.pos().distanceToSqr(h.marker);
                if (distance >= closest || AiMacroPlanner.distanceToLane(obs, e.pos()) < 10 && distance > 9 * 9)
                    continue;
                if (distance > 19 * 19) {
                    var drift = velocity.getOrDefault(e.id(), Vec3.ZERO);
                    if (!h.stocked || drift.horizontalDistanceSqr() < .01
                            || drift.dot(h.marker.subtract(e.pos())) < .14 * Math.sqrt(distance)
                            || e.pos().add(drift.scale(55)).distanceToSqr(h.marker) > 16 * 16) continue;
                }
                closest = distance;
                threats.put(id, e);
                invaded = true;
            }
            if (now - h.lastLoss < 440) invaded = true;
        }
        if (!threats.isEmpty()) counterUntil = now + 160;
        for (var entry : history.entrySet()) {
            var site = entry.getValue();
            double danger = 0;
            for (var other : history.entrySet()) {
                var clue = other.getValue();
                long age = now - clue.lastLoss;
                if (age > 2400 && !threats.containsKey(other.getKey())) continue;
                double gap = clue.marker.distanceTo(site.marker);
                // Repeated losses matter on the next respawn. Nearby, still-live
                // neighbours are plausible next stops for a short period only.
                if (site == clue && age >= 0 && age < 2400)
                    danger = Math.max(danger, .8 * (1 - age / 3000.0));
                if (gap <= 42 && (age >= 0 && age < 350 || threats.containsKey(other.getKey())))
                    danger = Math.max(danger, 1 - gap / 58);
            }
            exposure.put(entry.getKey(), danger);
        }
    }

    double exposure(String id) { return exposure.getOrDefault(id, 0.0); }
    boolean invaded() { return invaded; }
    boolean exchangeWindow(long now, boolean continuing) { return invaded || now < counterUntil || continuing; }
    AiObservation.EnemyCue threat(String id) { return threats.get(id); }

    /** Convert an approaching friendly wave before it enters the tower circle.
     * Merely being level-capped is not enough to authorize a siege or a dive. */
    static boolean convert(AiObservation obs, List<TeamMember> team,
                           AiObservation.ObjectiveView tower, boolean escorted) {
        int healthy = 0, capped = 0;
        for (var mate : team) {
            if (mate.immobilized() || mate.hpRatio() < .54) continue;
            healthy++;
            if (mate.level() >= 20) capped++;
        }
        if (healthy < 2) return false;
        boolean advantage = obs.arena().hasRiftSiegeBuff() || obs.arena().aliveEnemyHeroCount() < healthy;
        for (var foe : obs.enemyCues()) if (foe.alive() && foe.visibleToTeam()
                && foe.pos().distanceToSqr(tower.pos()) > 74 * 74
                && AiMacroPlanner.distanceToLane(obs, foe.pos()) > 18) advantage = true;
        if (!advantage && capped < 2) return false;
        int defenders = AiTeamCoordinator.countNearbyActiveEnemies(obs, tower.pos(), 22);
        if (defenders >= healthy && !obs.arena().hasRiftSiegeBuff()) return false;
        if (escorted) return true;
        int wave = 0;
        for (var unit : obs.objectives()) {
            if (unit.faction() == obs.self().faction() && unit.isMinion() && unit.health() > 0
                    && unit.pos().distanceToSqr(tower.pos()) < 48 * 48) wave++;
        }
        return wave >= 2;
    }

    /** A seat far from the fight may cash in a safe opposing small camp.
     * Another teammate must be able to cover the lane. Check both the approach
     * and the route toward that teammate using the same safety rules as a raid. */
    Bid exchange(AiObservation obs, CampView camp, TeamMember me, List<TeamMember> team,
                 long now, long since, int back, int missing) {
        if (!exchangeWindow(now, since >= 0)) return null;
        if (!AiInvasion.enemySide(obs, camp.marker()) || !eligible(camp) || !MonsterType.byId(camp.typeId()).isSmallMonster()
                || me.level() < 3 || me.hpRatio() < .67 || me.immobilized() || obs.self().manaRatio() < .23
                || !obs.self().escapeReady() && me.hpRatio() < .80 || missing > 1 || since >= 0 && now - since > 280)
            return null;
        Vec3 site = camp.marker();
        if (me.pos().distanceToSqr(site) > 57 * 57 || !AiInvasion.open(obs, site, 24)
                || !AiInvasion.passage(obs, me.pos(), site) || AiRouteEstimate.disconnected(me.pos(), site)) return null;
        boolean exit = false;
        for (var m : team) {
            if (m.id().equals(me.id()) || m.hpRatio() < .48 || m.immobilized()
                    || AiMacroPlanner.distanceToLane(obs, m.pos()) > 17
                    || m.pos().distanceToSqr(site) > 65 * 65) continue;
            if (AiInvasion.passage(obs, site, m.pos())) { exit = true; break; }
        }
        if (!exit) return null;
        var type = MonsterType.byId(camp.typeId());
        int walk = AiArrival.ticks(obs, me.pos(), me.role(), site);
        int clear = (int) AiWingRotation.clearTicks(obs, camp, type, me.level());
        int ready = (int) Math.clamp(camp.respawnAtTick() - now, 0, 5000);
        if (walk > 170 || ready > walk + 18 || walk + clear + back > 440) return null;
        double gain = AiLaneEconomy.campGold(obs, type) + (me.level() < 20 ? .22 * AiLaneEconomy.campXp(obs, type) : 0);
        int left = since < 0 ? 280 : (int) (since + 280 - now);
        var bid = new Bid(Job.EXCHANGE, camp.spawnPointId(), walk, ready, clear, back, left,
                gain * 1.9, 24 + missing * 27 + walk * .13, 1, since >= 0);
        return bid.feasible() ? bid : null;
    }

    /** A local contest must still be reachable before the camp or the escape
     * corridor is lost. No lock is obtained from neutral-resource availability. */
    Bid contest(AiObservation obs, CampView c, TeamMember me, List<TeamMember> team,
                AiDifficulty tier, long now, boolean keep, int back) {
        var foe = threats.get(c.spawnPointId());
        if (foe == null || tier == AiDifficulty.EASY) return null;
        var self = obs.self();
        Vec3 point = c.marker();
        if (self.hpRatio() < .57 || self.manaRatio() < .15 || me.immobilized()
                || AiTerritorySafety.isInForbiddenEnemyTerritory(obs, point)
                || AiTerritorySafety.isInEnemyDefenseDanger(obs, foe.pos())) return null;
        int eta = AiArrival.ticks(obs, me.pos(), me.role(), point);
        int horizon = (tier == AiDifficulty.HARD ? 138 : 80) + (keep ? 22 : 0);
        var supply = obs.arena().neutral().get(c.spawnPointId());
        boolean empty = supply == null || supply.ready() > now + eta + 35;
        // The thief can still be intercepted on the way out, but an empty site
        // does not pay a second time. Only a current visual contact can authorize this.
        if (eta > horizon || empty && (eta > 48 || foe.pos().distanceToSqr(point) > 13 * 13)) {
            JungleLedger.count(me.id(), "late_contest");
            return null;
        }
        int allies = 0;
        for (var mate : team) {
            if (!mate.id().equals(me.id()) && !mate.immobilized() && mate.hpRatio() > .53
                    && mate.pos().distanceToSqr(point) < 22 * 22
                    && AiArrival.ticks(obs, mate.pos(), mate.role(), point) <= Math.min(36, eta + 14)) ++allies;
        }
        int opponents = AiTeamCoordinator.countNearbyActiveEnemies(obs, point, 21);
        boolean stronger = foe.dangerousFor(me.level()) || foe.level() >= me.level() + 2;
        if (opponents > 1 + allies || allies == 0 && (stronger && foe.hpRatio() > .38
                || me.hpRatio() < .68 || me.role() == com.myriad.game.ai.AiHeroPool.Role.SUPPORT)) {
            JungleLedger.count(me.id(), "unsafe_contest");
            return null;
        }
        var kind = MonsterType.byId(c.typeId());
        double prize = AiLaneEconomy.campGold(obs, kind)
                + (me.level() >= 20 ? 0 : .22 * AiLaneEconomy.campXp(obs, kind));
        if (empty) prize = 0;
        double value = prize * (1 + Math.max(.15, 1 - eta / 75.0))
                + 150 + (allies > 0 ? 75 : 0) + (foe.hpRatio() < .5 ? 70 : 0);
        double risk = eta * 1.15 + 70 * (1 - me.hpRatio()) + (stronger ? 45 : 0);
        return new Bid(Job.SECURE, c.spawnPointId(), eta, 0, 18, back, horizon + 20,
                value, risk, 1, keep);
    }
}
