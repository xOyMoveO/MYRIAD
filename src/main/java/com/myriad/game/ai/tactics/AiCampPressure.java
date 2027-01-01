package com.myriad.game.ai.tactics;

import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.JungleLedger;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiObservation.CampView;
import com.myriad.game.ai.engine.AiTerritorySafety;
import com.myriad.game.ai.macro.ObjectiveTiming;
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
        long lastFriendly = -1000, lastLoss = -10000, stockedAt;
        double previousWait, confidence, deadline, uncertainty;
        Vec3 marker;

        // Keep the strongest supported prediction, never sum correlated
        // clues from two markers of the same pack.
        void offer(double weight, double due, double spread) {
            if (weight < confidence || weight == confidence && due >= deadline) return;
            confidence = weight;
            deadline = due;
            uncertainty = spread;
        }
    }
    private final Map<String, History> history = new HashMap<>();
    private final Map<String, AiObservation.EnemyCue> threats = new HashMap<>();
    private long previousObservation = -1;
    static final int EXCHANGE_TICKS = 360;
    private boolean invaded;
    private long counterUntil;

    void reset() {
        history.clear();
        previousObservation = -1;
        clearContacts();
    }

    // Losing a teammate cancels all live instructions and targets. Keep
    // anonymous site history for the team, even across that respawn.
    void clearContacts() {
        counterUntil = 0;
        threats.clear();
        invaded = false;
    }

    static boolean eligible(CampView c) {
        var type = MonsterType.byId(c.typeId());
        return type != null && (type.isSmallMonster() || type.isMediumMonster());
    }

    void observe(AiObservation obs, List<TeamMember> team, long now, Map<UUID, Vec3> velocity) {
        if (now < previousObservation) reset();
        boolean continuous = previousObservation >= 0 && now - previousObservation <= 40;
        previousObservation = now;
        threats.clear();
        invaded = false;
        for (var c : obs.camps()) {
            String id = c.spawnPointId();
            if (id == null || !eligible(c) || AiInvasion.enemySide(obs, c.marker())) continue;
            History h = history.computeIfAbsent(id, k -> new History());
            h.marker = c.marker();
            h.confidence = 0;
            for (var friend : team) if (friend.pos().distanceToSqr(h.marker) < 23 * 23) h.lastFriendly = now;
            var state = obs.arena().neutral().get(id);
            if (state != null) {
                if (continuous && h.stocked && state.ready() > now && now - h.lastFriendly > 50) {
                    h.lastLoss = now;
                    h.previousWait = Math.clamp(now - h.stockedAt, 60, 440);
                }
                if (!h.stocked && state.ready() == 0) h.stockedAt = now;
                h.stocked = state.ready() == 0;
                // Repeat visits often occur soon after the same pack is back.
                long age = now - h.lastLoss;
                if (age < 2400) {
                    long ready = h.stocked ? h.stockedAt : state.ready();
                    double persistence = Math.clamp((2400 - age) / 600., 0, 1);
                    double eta = ready - now + h.previousWait;
                    if (eta >= -160) h.offer(.93 * persistence, Math.max(100, eta + 35), 145);
                }
            } else h.stocked = false;
            double closest = 31 * 31;
            for (var e : obs.enemyCues()) {
                if (!e.visibleToTeam() || !e.alive()) continue;
                double distance = e.pos().distanceToSqr(h.marker);
                if (distance > 62 * 62) continue;
                var drift = velocity.getOrDefault(e.id(), Vec3.ZERO);
                // A visible approach from lane can alter the race before a
                // trespass. Only a close confirmed contact may authorize SECURE.
                boolean approaching = false;
                if (h.stocked && drift.horizontalDistanceSqr() >= .018) {
                    var delta = h.marker.subtract(e.pos());
                    double eta = delta.dot(drift) / drift.horizontalDistanceSqr();
                    approaching = eta > 0 && eta <= 135
                            && delta.subtract(drift.scale(eta)).horizontalDistanceSqr() < 14 * 14;
                    if (approaching) h.offer(.9, eta + 35, 70);
                }
                if (distance >= closest || !approaching && (distance > 19 * 19
                        || AiMacroPlanner.distanceToLane(obs, e.pos()) < 10 && distance > 9 * 9)) continue;
                closest = distance;
                threats.put(id, e);
                invaded = true;
            }
            if (now - h.lastLoss < 440) invaded = true;
        }
        // A roamer on our side of the map is temporarily absent from theirs.
        // A lane fight by itself is not an invitation to leave the wave.
        for (var unit : obs.enemyCues()) {
            if (unit.visibleToTeam() && unit.alive() && !AiInvasion.enemySide(obs, unit.pos())
                    && AiMacroPlanner.distanceToLane(obs, unit.pos()) >= 14) {
                counterUntil = now + 160;
                break;
            }
        }
        for (var entry : history.entrySet()) {
            var site = entry.getValue();
            for (var other : history.entrySet()) {
                if (other.getValue() == site) continue;
                var clue = other.getValue();
                long age = now - clue.lastLoss;
                boolean contact = threats.containsKey(other.getKey());
                if (!contact && age >= 320) continue;
                double gap = clue.marker.distanceTo(site.marker);
                if (gap > 55) continue;
                // After a pickup, estimate the next opportunity from the gap
                // between public markers. This is never a position report.
                double eta = gap / .34 + 48 - (contact ? 0 : age);
                if (eta >= -50) site.offer(.95 - gap / 180, Math.max(40, eta), 80);
            }
        }
    }

    double exposure(String id) {
        var h = history.get(id);
        return h == null ? 0 : h.confidence;
    }

    double raceValue(String id, int finish) {
        var h = history.get(id);
        return h == null ? 1 : ObjectiveTiming.pickupMultiplier(h.confidence, finish, h.deadline, h.uncertainty);
    }

    boolean invaded() { return invaded; }
    boolean exchangeWindow(long now, boolean continuing) { return invaded || now < counterUntil || continuing; }
    AiObservation.EnemyCue threat(String id) { return threats.get(id); }

    /** Convert an approaching friendly wave before it enters the tower circle.
     * Merely being level-capped is not enough to authorize a siege or a dive. */
    static boolean convert(AiObservation obs, List<TeamMember> team,
                           AiObservation.ObjectiveView tower, boolean escorted, double force) {
        int healthy = 0, capped = 0;
        for (var mate : team) {
            if (mate.immobilized() || mate.hpRatio() < .54) continue;
            healthy++;
            if (mate.level() >= 20) capped++;
        }
        if (healthy < 2) return false;
        var arena = obs.arena();
        int defenders = AiTeamCoordinator.countNearbyActiveEnemies(obs, tower.pos(), 22);
        if (defenders >= healthy && !arena.hasRiftSiegeBuff()) return false;
        int wave = 0;
        double distance = Double.POSITIVE_INFINITY;
        for (var unit : obs.objectives()) {
            if (unit.faction() != obs.self().faction() || !unit.isMinion() || unit.health() <= 0) continue;
            double gap = unit.pos().distanceTo(tower.pos());
            if (gap < 64) {
                wave++;
                distance = Math.min(distance, gap);
            }
        }
        if (!escorted && wave < 2) return false;
        // Use the leading minion and a short window to land a first attack.
        // Missing enemies stay in the defense estimate. Count a visible roamer
        // out only if even a fast return cannot join the projected first hit.
        int window = escorted ? 60 : 60 + (int) (Math.max(0, distance - 14) / .28);
        double reach = 15 + .38 * window;
        int outside = 0;
        for (var foe : obs.enemyCues()) if (foe.alive() && foe.visibleToTeam()
                && foe.pos().distanceToSqr(tower.pos()) > reach * reach) outside++;
        boolean advantage = arena.hasRiftSiegeBuff() || arena.aliveEnemyHeroCount() < healthy || capped >= 2;
        if (advantage && (escorted || distance < 48)) return true;
        if (outside == 0 && force < 1.17) return false;
        int arrivals = 0;
        for (var m : team) if (!m.immobilized() && m.hpRatio() >= .54
                && AiArrival.ticks(obs, m.pos(), m.role(), tower.pos()) <= window) arrivals++;
        return ObjectiveTiming.canPress(arrivals, defenders, outside, arena.aliveEnemyHeroCount(), force);
    }

    /** A seat far from the fight may cash in a safe opposing small camp.
     * Another teammate must be able to cover the lane. Check both the approach
     * and an escape route using the same safety rules as a raid. */
    Bid exchange(AiObservation obs, CampView camp, TeamMember me, List<TeamMember> team,
                 long now, long since, int back, int missing) {
        if (!exchangeWindow(now, since >= 0)) return null;
        var type = MonsterType.byId(camp.typeId());
        Vec3 site = camp.marker();
        boolean keep = since >= 0;
        if (type == null || !type.isSmallMonster() || !AiInvasion.enemySide(obs, site)
                || me.level() < 3 || me.hpRatio() < .67 || me.immobilized() || obs.self().manaRatio() < .23
                || !obs.self().escapeReady() && me.hpRatio() < .80 || missing > (keep ? 2 : 1)) return null;
        int left = EXCHANGE_TICKS - (keep ? (int) (now - since) : 0);
        if (left <= 0 || me.pos().distanceToSqr(site) > 68 * 68 || !AiInvasion.open(obs, site, 21)
                || !AiInvasion.passage(obs, me.pos(), site)) return null;
        int walk = AiArrival.ticks(obs, me.pos(), me.role(), site);
        if (walk > 225) return null;
        int clear = AiWingRotation.harvestTicks(obs, camp, type, me.level(), true);
        int ready = (int) Math.clamp(camp.respawnAtTick() - now, 0, 5000);
        int finish = Math.max(walk, ready) + clear;
        if (ready > walk + 30 || finish >= left || finish + back > obs.arena().tempo().waveIntervalTicks()) return null;
        // Covering the lane and having a way out are distinct. A teammate
        // can hold the wave without being a safe retreat destination.
        boolean holder = false, exit = false;
        for (var m : team) {
            if (m.id().equals(me.id()) || m.hpRatio() < .52 || m.immobilized()
                    || AiMacroPlanner.distanceToLane(obs, m.pos()) > 17) continue;
            holder = true;
            if (m.pos().distanceToSqr(site) < 65 * 65 && AiInvasion.passage(obs, site, m.pos())) {
                exit = true;
                break;
            }
        }
        if (!holder) return null;
        if (!exit) for (var point : obs.arena().laneWaypoints()) {
            if (site.distanceToSqr(point) < 49 * 49 && !AiInvasion.enemySide(obs, point)
                    && AiInvasion.open(obs, point, 16) && AiInvasion.passage(obs, site, point)
                    && AiRouteEstimate.distance(obs, site, point, 2) < 54) {
                exit = true;
                break;
            }
        }
        if (!exit) return null;
        // Who could get back before the last hit? Include an imminent respawn
        // and retain a safety cost for each unaccounted opponent.
        int returning = 0;
        double response = 15 + .34 * finish;
        for (var unit : obs.enemyCues()) if (unit.alive() && unit.visibleToTeam()
                && unit.pos().distanceToSqr(site) < response * response) returning++;
        var arena = obs.arena();
        if (arena.aliveEnemyHeroCount() < 3 && arena.minEnemyRespawnTicks() > 0
                && arena.minEnemyRespawnTicks() + (site.distanceTo(arena.enemyFountain()) - 15) / .34
                    <= finish + back + now - obs.tick()) returning++;
        if (returning >= 2 || returning + missing > 2) return null;
        double gain = AiLaneEconomy.campGold(obs, type) + (me.level() < 20 ? .22 * AiLaneEconomy.campXp(obs, type) : 0);
        double risk = 14 + missing * 27 + walk * .10 + returning * 33;
        // Apply the same opportunity cost of delaying the next generation
        // as for our own camp. A potential defender discounts the denial.
        double turn = ObjectiveTiming.turnover(finish, back, arena.tempo().waveIntervalTicks());
        double value = gain * (turn + (returning == 0 ? 1 : .5));
        String neighbour = null;
        // Price an adjacent second pickup only if it fits the very same
        // exit and time budget. Revalidate after the first, never auto-attack.
        if (returning == 0) for (var next : obs.camps()) {
            String id = next.spawnPointId();
            if (id == null || id.equals(camp.spawnPointId()) || next.marker().distanceToSqr(site) > 13 * 13) continue;
            var supply = arena.neutral().get(id);
            var kind = MonsterType.byId(next.typeId());
            if (supply == null || supply.ready() > now + finish || kind == null || !kind.isSmallMonster()
                    || !AiInvasion.enemySide(obs, next.marker()) || !AiInvasion.open(obs, next.marker(), 21)
                    || !AiInvasion.passage(obs, site, next.marker())) continue;
            int leg = AiArrival.ticks(obs, site, me.role(), next.marker());
            if (leg > 60) continue;
            int work = leg + AiWingRotation.harvestTicks(obs, next, kind, me.level(), true);
            if (finish + work >= left || finish + work + back > arena.tempo().waveIntervalTicks()) continue;
            double reward = AiLaneEconomy.campGold(obs, kind)
                    + (me.level() < 20 ? .22 * AiLaneEconomy.campXp(obs, kind) : 0);
            value += reward / (1 + work / 135.);
            neighbour = id;
            clear += work;
            break;
        }
        if (keep) value += Math.min(90, value * .48);
        return new Bid(Job.EXCHANGE, camp.spawnPointId(), walk, ready, clear, back, left,
                value, risk, 1, keep, 1, neighbour);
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
        else {
            // The head start matters more than the map distance. Once the
            // opponent can finish first, only the interception remains valuable.
            double approach = Math.max(0, foe.pos().distanceTo(point) - 9) / .34;
            prize *= Math.clamp((approach + 62 - eta) / 42, 0, 1);
        }
        double value = prize * 2
                + 150 + (allies > 0 ? 75 : 0) + (foe.hpRatio() < .5 ? 70 : 0);
        double risk = eta * 1.15 + 70 * (1 - me.hpRatio()) + (stronger ? 45 : 0);
        return new Bid(Job.SECURE, c.spawnPointId(), eta, 0, 18, back, horizon + 20,
                value, risk, 1, keep);
    }
}
