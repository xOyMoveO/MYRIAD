package com.myriad.game.ai.tactics;

import static com.myriad.game.ai.macro.JointPlanner.Job.*;
import static com.myriad.game.ai.tactics.AiTeamCoordinator.*;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.FlankTelemetry;
import com.myriad.game.ai.JungleLedger;
import com.myriad.game.ai.AiHeroPool.Role;
import com.myriad.game.ai.engine.AiSchedulerBudget;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiObservation.CampView;
import com.myriad.game.ai.engine.AiObservation.SelfState;
import com.myriad.game.ai.engine.AiTerritorySafety;
import com.myriad.game.ai.macro.JointPlanner;
import com.myriad.game.ai.macro.ObjectiveTiming;
import com.myriad.game.ai.macro.JointPlanner.Bid;
import com.myriad.game.ai.macro.JointPlanner.Job;
import com.myriad.game.arena.CloudforgeEvents;
import com.myriad.game.arena.CloudforgeLayout;
import com.myriad.game.arena.MonsterType;
import com.myriad.game.lane.LaneSystem;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** Converts a common released observation to simultaneous, individually revocable orders. */
final class AiAllocation {
    record Availability(SelfState self, CloudforgeEvents.Outlook banks, long farmAfter, long crabAfter,
                        boolean recovering, long interceptAfter) {}
    record Order(TeamPlan plan, Bid bid, int returnBy, long since, Vec3 support, AiInterception.Route crossing) {}
    private Map<UUID, Order> previous = Map.of();
    private final Map<UUID, Sighting> memory = new java.util.TreeMap<>();
    private record Sighting(Vec3 at, long tick, Vec3 velocity) {}
    private UUID outer;
    private float outerHp;
    private long damageUntil;
    // All arrivals in one solve refer to the same collection point. Reuse
    // distances across seats and multi-stop routes, never across frames.
    private Vec3 meeting;
    private final Map<Vec3, Integer> returns = new HashMap<>();
    private final AiCampPressure jungle = new AiCampPressure();
    private final JointPlanner.Value value;
    AiAllocation(JointPlanner.Value value) { this.value = value; }

    void reset() {
        jungle.reset();
        releaseRoster();
    }

    void releaseRoster() {
        previous = Map.of();
        returns.clear();
        meeting = null;
        memory.clear();
        jungle.clearContacts();
        outer = null;
        damageUntil = 0;
    }

    AiTeamOrders.Revision solve(AiObservation obs, AiDifficulty tier, long now, TeamPlan prior,
            Map<UUID, Availability> active, Set<UUID> pins, Map<UUID, AiDifficulty> tiers,
            Map<String, Long> timers, AiInvasion invasion, boolean published) {
        var team = aliveTeam(obs, pins);
        var members = team.stream().filter(m -> active.containsKey(m.id()))
                .sorted(java.util.Comparator.comparing(TeamMember::id)).toList();
        if (members.isEmpty()) return AiTeamOrders.Revision.NONE;
        var side = obs.self().faction();
        var tactic = front(obs, side, tier, now, prior, team);
        var wave = AiMacroPlanner.frontMinion(obs);
        Vec3 line = wave == null ? null : wave.pos();
        var lane = AiLaneEconomy.wave(obs);
        boolean opening = obs.arena().matchElapsedTicks() <= obs.arena().tempo().firstWaveTicks();
        boolean defense = tactic.call() == PlayCall.DEFEND_BASE;
        boolean push = tactic.call() == PlayCall.WIN_SIEGE_TOWER || tactic.call() == PlayCall.WIN_SIEGE_CRYSTAL;
        var alarm = outerAlarm(obs);
        boolean relieve = alarm != null && !defense && !push;
        boolean pressure = isOwnOuterPressured(obs, side) || relieve;
        var structure = nextEnemyStructure(obs, side);
        boolean escorted = structure != null && AiTerritorySafety.hasSiegeEscort(obs, structure);
        boolean economic = published && !obs.scouting().brushes().isEmpty()
                && tier != AiDifficulty.EASY && !obs.arena().neutral().isEmpty();
        boolean convert = economic && !defense && !pressure && structure != null
                && AiCampPressure.convert(obs, team, structure, escorted, tactic.teamPowerAdvantage());
        if (convert && !push) {
            push = true;
            tactic = withSite(tactic, structure.isCrystal() ? PlayCall.WIN_SIEGE_CRYSTAL
                    : PlayCall.WIN_SIEGE_TOWER, structure.pos(), null, null, "escort_advantage");
        }
        boolean peeling = "cover_retreat".equals(tactic.focusReason()) || tactic.call() == PlayCall.REGROUP_STAGING;
        if (defense || push) line = tactic.primaryObjective();
        else if (relieve) line = alarm.pos();
        returns.clear();
        meeting = economic ? meetingPoint(obs, wave, defense || pressure || push ? line : null) : null;
        int contact = pressure || defense ? 0 : waveContact(obs, wave) + (opening && wave == null ? 65 : 0);
        int period = (int) obs.arena().tempo().waveIntervalTicks();
        int missing = obs.arena().aliveEnemyHeroCount();
        boolean survey = published && !obs.scouting().brushes().isEmpty() && !obs.enemyCues().isEmpty();
        Map<UUID, Vec3> headings = survey ? new HashMap<>(4) : Map.of();
        memory.values().removeIf(x -> x.tick > obs.tick() || obs.tick() - x.tick > 240);
        for (var e : obs.enemyCues()) if (e.visibleToTeam() && e.alive()) {
            var last = memory.get(e.id());
            Vec3 velocity = Vec3.ZERO;
            if (survey && last != null && obs.tick() > last.tick && obs.tick() - last.tick <= 20) {
                Vec3 delta = e.pos().subtract(last.at).multiply(1, 0, 1);
                double dt = obs.tick() - last.tick;
                if (delta.length() <= dt * .48 + 1)
                    velocity = last.velocity.scale(.4).add(delta.scale(.6 / dt));
            }
            memory.put(e.id(), new Sighting(e.pos(), obs.tick(), velocity));
            if (survey) headings.put(e.id(), velocity);
            missing--;
        }
        // Only consecutive, released cells are used to anticipate a crossing.
        if (economic) jungle.observe(obs, team, now, headings);
        double humans = 0;
        for (var ally : team) if (!active.containsKey(ally.id()) && ally.hpRatio() >= .48
                && !ally.immobilized() && AiMacroPlanner.distanceToLane(obs, ally.pos()) <= 18
                && !AiWingRotation.onWing(obs, ally.pos())
                && (opening || ally.pos().distanceToSqr(obs.arena().ownFountain()) > 18 * 18)
                && (line == null || ally.pos().distanceToSqr(line) <= 45 * 45)) humans++;
        var tower = defense ? findThreatenedBase(obs, side) : null;
        boolean covered = defense && tower != null && members.stream().anyMatch(m -> coveredProbe(obs, tower, m.id()));
        int near = line == null ? 0 : countNearbyActiveEnemies(obs, line, 22);
        double contactPower = opposition(obs, team, line, economic);
        boolean skirmish = contactPower > 0;
        // A contact alone does not consume every seat. Keep the local defenders needed for
        // this encounter, with extra caution when another enemy can join out of sight.
        double required = covered ? 2 : defense || peeling ? 3 : pressure ? 2 : opening ? 1
                : Math.clamp(obs.arena().aliveEnemyHeroCount() - 1, 1, 2);
        if (skirmish && !opening && !push && !covered)
            required = Math.max(required, Math.min(3, contactPower + .24 * Math.max(0, missing) + .30));
        boolean battle = peeling || tactic.shouldCommitAllIn() && required > 2.5;
        // There is one lane. For a stable front, charge the next defender for
        // the wave or siege they can actually prevent, not for every living foe.
        boolean hardAlarm = defense || pressure && (alarm != null && (alarm.hpRatio() < .48
                || countNearbyActiveEnemies(obs, alarm.pos(), 21) >= 2
                || waveAtTower(obs, alarm) && countNearbyActiveEnemies(obs, alarm.pos(), 22) > 0)
                || alarm == null && near > 1);
        int present = 0;
        if (economic && !opening) for (var friend : team) if (friend.hpRatio() > .46 && !friend.immobilized()
                && (line == null ? AiMacroPlanner.distanceToLane(obs, friend.pos()) < 18
                    : friend.pos().distanceToSqr(line) <= 25 * 25)) present++;
        boolean release = economic && !opening && !hardAlarm && !push && team.size() >= 2
                && !"cover_retreat".equals(tactic.focusReason()) && (present > 0 || !pressure);
        if (release) {
            double load = Math.max(near, contactPower);
            required = Math.clamp(.72 + .49 * load + .08 * Math.max(0, missing), 1, pressure ? 2 : 2.2);
            if (pressure) required = Math.max(required, 1.65);
            if (load < 2.6 || present >= 2) battle = false;
        }
        // Charge only minions the departing seat could actually have caught.
        double share = lane.sharedGold() + lane.sharedXp() * .22;
        if (wave == null) {
            // Spawn clocks are exact, the intersection and independent last hits in fog are not.
            share *= .47;
        } else {
            double visible = 0;
            for (var u : obs.objectives()) if (u.isMinion() && u.faction() != side && u.health() > 0
                    && u.pos().distanceToSqr(wave.pos()) < 32 * 32) visible += 1;
            share *= Math.min(1, visible / 4);
        }
        double consequence = defense ? 1200 : pressure ? 470 : near > 0 ? 320 : 125;
        if (release) consequence = pressure ? 148 : near > 0 ? 111 : 80;
        double siege = push ? tactic.call() == PlayCall.WIN_SIEGE_CRYSTAL ? 4200 :
                escorted ? 810 : convert ? 480 : 135 : 0;
        var rescue = team.stream().filter(x -> x.critical() || x.immobilized() || x.hpRatio() < .55)
                .filter(x -> countNearbyActiveEnemies(obs, x.pos(), 15) > 0)
                .min(java.util.Comparator.comparingDouble(TeamMember::hpRatio)).orElse(null);
        // The wave and the immediate fight are separate obligations. A
        // surviving ally may be able to collect the wave after disengaging.
        var engagement = economic && tier == AiDifficulty.HARD && !opening && !defense && !pressure
                && tactic.call() != PlayCall.WIN_SIEGE_CRYSTAL
                ? AiEngagement.assess(obs, team, members, tiers, active, lane) : null;
        if (engagement != null && rescue != null && engagement.holder().id().equals(rescue.id()))
            rescue = null;
        var attack = economic && structure != null && !push && !defense && !pressure && !peeling && !opening
                ? assault(obs, meeting, structure, lane, tactic.teamPowerAdvantage()) : null;
        var window = new JointPlanner.Window(contact, period, share, lane.lastHitGold(), consequence,
                humans, rescue != null ? 530 : 0, siege, required, tactic.shouldPlaySafeBehind() ? .45 : .25,
                engagement == null ? null : engagement.window(), attack);
        var candidates = new ArrayList<List<Bid>>(members.size());
        Map<UUID, AiInterception.Route> intercepts = survey ? new HashMap<>(4) : Map.of();
        int[] anchors = {-1, -1, -1};
        var sites = new java.util.TreeMap<String, CampView>();
        for (var observed : obs.camps()) {
            if (observed.spawnPointId() == null) continue;
            var c = planningSite(obs, observed, timers, now);
            if (c != null) sites.put(c.spawnPointId(), c);
        }
        // A raid proposal has its own safety and lease checks. No raid may commit without
        // winning the same team comparison as a safe-side clear or a defensive rotation.
        var raiders = (published ? members : team).stream()
                .filter(m -> tiers.getOrDefault(m.id(), tier) != AiDifficulty.EASY)
                .filter(m -> m.role() == Role.SUPPORT || m.level() >= (tiers.getOrDefault(m.id(), tier) == AiDifficulty.HARD ? 4 : 5))
                .toList();
        if (tiers.values().stream().distinct().count() > 1)
            raiders = raiders.stream().filter(m -> AiInvasion.ready(m, tiers.get(m.id())))
                    .min(java.util.Comparator.comparingInt(m -> roamRank(m.role()))).stream().toList();
        var raid = invasion.select(obs, tier, now, tactic, prior, team, raiders, timers);
        int threatLevel = 0;
        for (var enemy : obs.enemyCues()) if (enemy.publicLead() >= 0 && enemy.visibleToTeam() && enemy.alive())
            threatLevel = Math.max(threatLevel, enemy.level());
        for (var m : members) {
            var availability = active.get(m.id());
            var self = availability.self();
            var menu = new ArrayList<Bid>();
            candidates.add(menu);
            var old = previous.get(m.id());
            // Keep the lane fallback available even while the navigation grid is split.
            int toLine = meeting != null && !defense && !pressure && !push ? Math.min(1200, tripBack(obs, m.pos()))
                    : line == null ? 0 : Math.min(1200, AiArrival.ticks(obs, m.pos(), m.role(), line));
            double force = m.immobilized() || m.hpRatio() < .35 ? .1 : 1;
            if (skirmish && force == 1) {
                force = .5 + .5 * m.hpRatio();
                if (self.skillReady(3)) force += .12;
                if (self.manaRatio() < .15) force *= .75;
            }
            if (availability.recovering() && !defense) {
                menu.add(new Bid(RECOVER, "fountain", 0, 0, 100, toLine, 5000, 0, 0, 0, true));
                continue;
            }
            // Price the time still available to help. Do not keep a far-away hero
            // running at a doomed outer tower or force a third defender to join.
            int rescueWindow = relieve ? Math.clamp((int) (alarm.hpRatio() * 320), 30, 240) : 0;
            boolean responds = relieve && toLine < rescueWindow;
            Job main = defense || responds ? DEFEND : push ? PUSH : LINE;
            String target = responds ? "outer" : "front";
            menu.add(new Bid(main, target, toLine, 0, 0, 0, responds ? rescueWindow : 5000,
                    0, 0, force, same(old, main, target)));
            if (engagement != null) engagement.offer(candidates.size() - 1, m, menu, old);
            if (m.critical() || m.immobilized() || self.inOwnFountain() && m.hpRatio() < .85) continue;
            if (rescue != null && !m.id().equals(rescue.id()) && !defense && !push
                    && !AiTerritorySafety.isInEnemyDefenseDanger(obs, rescue.pos())) {
                int arrive = AiArrival.ticks(obs, m.pos(), m.role(), rescue.pos());
                int remaining = rescue.critical() ? 35 : 65;
                if (arrive < remaining) menu.add(new Bid(HELP, "peel", arrive, 0, 0, tripBack(obs, rescue.pos()),
                        remaining, 0, arrive * 2, m.role() == Role.SUPPORT || self.skillReady(1) ? 1.25 : 1,
                        same(old, HELP, "peel")));
            }
            // A distant scout can keep crossing while an attacker already in tower range
            // uses the escort. Do not abandon the last immediate hit to start another trip.
            if (escorted && m.pos().distanceToSqr(structure.pos()) <= 14 * 14) continue;
            if (survey && tiers.get(m.id()) != AiDifficulty.EASY) {
                if (pressure || defense || push || peeling || tactic.shouldPlaySafeBehind())
                    FlankTelemetry.count(m.id(), "priority");
                else if (AiSchedulerBudget.pressureLevel() > 0 && (old == null || old.crossing() == null))
                    FlankTelemetry.count(m.id(), "busy");
                else if (now < availability.interceptAfter() || availability.recovering())
                    FlankTelemetry.count(m.id(), "recovering");
                else {
                    var option = AiInterception.propose(obs, tiers.get(m.id()), m, self, team, headings,
                            old == null ? null : old.crossing(), tactic.focusEnemyId(), missing, now);
                    if (option != null) {
                        intercepts.put(m.id(), option.route());
                        menu.add(option.bid());
                        for (int k = 0; k < members.size(); k++)
                            if (members.get(k).id().equals(option.route().anchor())) anchors[candidates.size() - 1] = k;
                    }
                }
            }
            if (raid != null && m.id().equals(raid.junglerId())) {
                var site = sites.get(raid.junglerCampId());
                if (site != null) {
                    int walk = AiArrival.ticks(obs, m.pos(), m.role(), raid.junglerCampPos());
                    var type = MonsterType.byId(site.typeId());
                    int wait = (int) Math.clamp(site.respawnAtTick() - now, 0, 5000);
                    if (walk < 800 && type != null && wait <= walk + 40) {
                        // Finish the inspection first, then re-price combat at the confirmed approach.
                        int clear = AiInvasion.scouting(raid) ? 20
                                : (int) Math.ceil(AiWingRotation.clearTicks(obs, site, type, m.level()));
                        double earn = AiLaneEconomy.campGold(obs, type)
                                + (m.level() < 20 ? .22 * AiLaneEconomy.campXp(obs, type) : 0);
                        // A visible steal denies an opposing clear. A lookout has to confirm the body first.
                        double denial = site.alive() ? .65 : .25;
                        menu.add(new Bid(RAID, site.spawnPointId(), walk, wait, clear,
                                tripBack(obs, site.marker()), period, earn * (1 + denial), 25 + walk * .08,
                                1, same(old, RAID, site.spawnPointId())));
                    }
                }
            }
            if (raid != null && m.id().equals(raid.flankerId()) && raid.flankWaypoint() != null) {
                int walk = AiArrival.ticks(obs, m.pos(), m.role(), raid.flankWaypoint());
                if (walk < 280) menu.add(new Bid(AMBUSH, "guard", walk, 0, 0,
                        tripBack(obs, raid.flankWaypoint()), 280, 0, 0, 1, same(old, AMBUSH, "guard")));
            }
            if (defense && (tower == null || !coveredProbe(obs, tower, m.id()))) {
                JungleLedger.count(m.id(), "base");
                continue;
            }
            boolean rotate = release && tiers.get(m.id()) != AiDifficulty.EASY
                    && m.role() != Role.SUPPORT && self.manaRatio() > .14;
            if (economic && push && (escorted || convert || m.level() >= 20)) {
                JungleLedger.count(m.id(), "convert");
                continue;
            }
            var personal = forMember(obs, self);
            if (economic && !hardAlarm && !push && jungle.invaded()) {
                for (var c : obs.camps()) {
                    if (c.pos().y >= 90.0 && Math.abs(c.pos().y - m.pos().y) > 4.0) continue;
                    var point = c.spawnPointId();
                    if (jungle.threat(point) == null) continue;
                    var bid = jungle.contest(personal, c, m, team, tiers.get(m.id()), now,
                            same(old, SECURE, point), tripBack(obs, c.marker()));
                    if (bid != null) {
                        menu.add(bid);
                        JungleLedger.count(m.id(), "contest");
                    }
                }
            }
            if (battle && near > 0 || tactic.call() == PlayCall.WIN_SIEGE_CRYSTAL) {
                JungleLedger.count(m.id(), "fight_or_end");
                continue;
            }
            // A just-cleared point may be absent from the current offers until its next spawn.
            var origin = old != null && old.bid().job() == CAMP && AiMacroPlanner.distanceToLane(obs, m.pos()) > 12
                    ? obs.camps().stream().filter(c -> old.bid().site().equals(c.spawnPointId())).findFirst().orElse(null)
                    : null;
            for (var c : sites.values()) {
                if (c.pos().y >= 90.0 && Math.abs(c.pos().y - m.pos().y) > 4.0) continue;
                if (c.riftCrab()) {
                    boolean coveredWave = wave != null && team.stream().anyMatch(ally -> !ally.id().equals(m.id())
                            && !ally.immobilized() && ally.hpRatio() >= .35
                            && ally.pos().distanceToSqr(wave.pos()) <= 14 * 14);
                    if (now >= availability.crabAfter() && (!pressure || coveredWave))
                        addCrab(menu, personal, c, now, tiers.get(m.id()), old, pressure, wave != null);
                    continue;
                }
                if (rotate && !battle && !pressure && tiers.get(m.id()) == AiDifficulty.HARD
                        && now >= availability.farmAfter() && AiCampPressure.eligible(c) && AiInvasion.enemySide(obs, c.marker())
                        && exchangeLeg(old, c, sites, now)) {
                    long started = old != null && old.bid().job() == EXCHANGE ? old.since() : -1;
                    var counter = jungle.exchange(personal, c, m, team, now, started,
                            tripBack(obs, c.marker()), unaccounted(obs, c.marker(), missing));
                    if (counter != null) {
                        JungleLedger.count(m.id(), "exchange");
                        menu.add(counter);
                    }
                }
                if (now < availability.farmAfter() || battle) {
                    JungleLedger.count(m.id(), battle ? "fight" : "return");
                    continue;
                }
                // A nearby continuation competes with going back to the current
                // wave. Avoid a cross-map redirect in the middle of a clear.
                boolean sameRoute = origin != null && (rotate || opening && economic) && now - old.since() < period
                        && m.pos().distanceToSqr(c.marker()) <= 48 * 48;
                if (origin != null && !same(old, CAMP, c.spawnPointId())
                        && (origin.marker().distanceToSqr(c.marker()) > 16 * 16
                        || isHeavyCamp(c.typeId()) || isHeavyCamp(origin.typeId()))
                        && !(sameRoute && !pressure)) continue;
                if (!opening && (team.size() < 2 || m.hpRatio() < .54
                        || skirmish && m.pos().distanceToSqr(c.marker()) > (rotate ? 85 * 85 : 42 * 42)
                        || m.level() < 3 && obs.scouting().brushes().isEmpty())) {
                    JungleLedger.count(m.id(), "health_range_or_alone");
                    continue;
                }
                if (m.role() == Role.SUPPORT && (opening || team.stream().anyMatch(x -> !x.id().equals(m.id())
                        && (x.hpRatio() < .8 || x.role().isDamageCarry())))) continue;
                if (team.stream().anyMatch(x -> !x.id().equals(m.id()) && x.pos().distanceToSqr(c.marker()) < 13 * 13
                        && AiWingRotation.onWing(obs, x.pos())
                        && !(opening && same(old, CAMP, c.spawnPointId()) && active.containsKey(x.id())
                             && previous.containsKey(x.id()) && previous.get(x.id()).bid().onLine()))) continue;
                var b = trip(personal, c, m.pos(), m.level(), now, opening, old, Math.max(0, missing),
                        rotate && !battle, sites, contact, period, economic && tiers.get(m.id()) != AiDifficulty.EASY);
                JungleLedger.count(m.id(), b != null ? "bid" : "risk_or_distance");
                if (b != null) {
                    // Value a safe, short catch-up clear when the front can hold. No
                    // relaxation of the lane window, camp reservation or defense cost.
                    if (tiers.get(m.id()) == AiDifficulty.HARD && threatLevel >= m.level() + 2
                            && !pressure && !defense && !opening && m.level() < 20
                            && !isHeavyCamp(c.typeId()) && b.travel() + b.back() <= 155
                            && !AiInvasion.enemySide(obs, c.marker()) && b.risk() < b.reward()
                            && team.stream().anyMatch(x -> !x.id().equals(m.id()) && !x.immobilized()
                                && x.hpRatio() > .48 && AiMacroPlanner.distanceToLane(obs, x.pos()) < 15))
                        b = new Bid(CAMP, b.site(), b.travel(), b.ready(), b.work(), b.back(), b.cutoff(),
                                b.reward() * 1.25, b.risk(), b.contribution(), b.retained(), b.share(), b.neighbour());
                    menu.add(b);
                    if ((rotate || opening && economic && tiers.get(m.id()) != AiDifficulty.EASY)
                            && !pressure && !push && b.neighbour() == null) {
                        var pair = continuation(personal, c, b, sites, m.level(), now, opening ? contact : period, Math.max(0, missing));
                        if (pair != null) menu.add(pair);
                    }
                }
            }
            if (!defense && !battle) addBoxes(menu, personal, old, now, availability.banks());
            if (m.level() >= 20) {
                double ratio = lane.sharedGold() / Math.max(1, lane.sharedGold() + .22 * lane.sharedXp());
                menu.replaceAll(b -> b.withShare(b.share() * ratio));
            }
        }
        int samples = switch (tier) { case EASY -> 3; case NORMAL -> 8; case HARD -> 12; };
        if (AiSchedulerBudget.pressureLevel() > 0) samples = Math.min(samples, 4);
        var result = JointPlanner.solve(window, candidates, samples, value, anchors);
        var best = result.winner().orders();
        Map<UUID, Order> orders = new HashMap<>();
        TeamPlan shared = tactic;
        UUID scout = null;
        for (int i = 0; i < members.size(); ++i) {
            var b = best.get(i);
            UUID id = members.get(i).id();
            if (b.job() == RAID) shared = raid;
            if (b.job() == CRAB && scout == null) {
                scout = id;
                var site = sites.get(b.site());
                boolean steal = countNearbyActiveEnemies(obs, site.marker(), 19) > 0;
                shared = withSite(tactic, steal ? PlayCall.STEAL_CRAB : PlayCall.TEAM_CRAB,
                        site.pos(), null, null, steal ? "crab_steal" : "team_crab");
            }
            if (b.job() == CAMP && shared == tactic) shared = farmPlan(tactic, sites.get(b.site()), id, opening, defense);
        }
        if (shared != raid) invasion.releaseProposal();
        if (shared == raid && raid != null && published && raid.flankerId() != null
                && best.stream().noneMatch(b -> b.job() == AMBUSH)) {
            shared = new TeamPlan(now, raid.call(), raid.primaryObjective(), null, raid.focusReason(),
                    null, null, raid.junglerId(), raid.junglerCampId(), raid.junglerCampPos(),
                    raid.junglerCampSpawnTick(), raid.teamPowerAdvantage(), false, false);
        }
        AiInterception.Route cross = null;
        UUID cutter = null;
        for (int i = 0; i < members.size(); ++i) {
            var id = members.get(i).id();
            if (!intercepts.containsKey(id)) continue;
            if (best.get(i).job() == INTERCEPT) {
                cutter = id;
                cross = intercepts.get(id);
                if (!best.get(i).retained()) FlankTelemetry.count(id, "selected_" + cross.kind());
            } else FlankTelemetry.count(id, "alternative_won");
        }
        for (int i = 0; i < members.size(); ++i) {
            UUID id = members.get(i).id();
            var b = best.get(i);
            if (b.job() == EXCHANGE) JungleLedger.count(id, "exchange_selected");
            if (b.job() == SECURE) JungleLedger.count(id, "secure_selected");
            if (b.job() == CAMP) JungleLedger.count(id, "allocated");
            else for (var option : candidates.get(i)) if (option.job() == CAMP) {
                JungleLedger.count(id, "lost_to_" + b.job().name());
                break;
            }
            Vec3 support = switch (b.job()) {
                case COVER -> engagement.holder().pos();
                case FALL_BACK -> engagement.exit();
                case HELP -> rescue.pos();
                default -> null;
            };
            TeamPlan accepted = switch (b.job()) {
                case COVER, FALL_BACK -> withSite(tactic, PlayCall.STANDARD_LANE, support, null, null, "local_contact");
                case SECURE -> {
                    var c = obs.camps().stream().filter(v -> b.site().equals(v.spawnPointId())).findFirst().orElseThrow();
                    var foe = jungle.threat(b.site());
                    yield new TeamPlan(now, PlayCall.STANDARD_LANE, c.marker(), foe.id(), "defend_camp",
                            null, null, id, b.site(), c.marker(), -1, tactic.teamPowerAdvantage(), false, false);
                }
                case EXCHANGE -> withSite(tactic, PlayCall.STANDARD_LANE, sites.get(b.site()).marker(),
                        id, sites.get(b.site()), "resource_exchange");
                case CAMP -> farmPlan(tactic, sites.get(b.site()), id, opening, defense);
                case CRAB, RAID, AMBUSH -> shared;
                default -> push ? tactic : shared.call() == PlayCall.INVADE_CAMP
                        ? (id.equals(shared.flankerId()) || tiers.get(id) == tiers.get(shared.junglerId()) ? shared : tactic)
                        : shared.junglerId() != null ? shared : tactic;
            };
            // Both halves share the intended victim. Real attacks still require personal sight.
            if (cross != null && (id.equals(cutter) || id.equals(cross.anchor()))) {
                accepted = new TeamPlan(now, PlayCall.STANDARD_LANE, cross.contact(), cross.target(),
                        "pin_and_cut", cutter, cross.at(), null, null, null, -1,
                        tactic.teamPowerAdvantage(), false, false);
            }
            var old = previous.get(id);
            orders.put(id, new Order(accepted, b, contact - b.back(), b.retained() && old != null ? old.since() : now,
                    support, id.equals(cutter) ? cross : null));
        }
        if (scout != null && (push || wave != null && countNearbyActiveEnemies(obs, shared.primaryObjective(), 19) == 0))
            shared = tactic;
        var holders = members.stream().filter(m -> orders.get(m.id()).bid().onLine()).toList();
        var anchor = laneAnchor(obs, holders, line);
        previous = Map.copyOf(orders);
        MacroSamples.record(obs, window, result, candidates);
        long until = now + (tier == AiDifficulty.HARD ? 24 : 36);
        if (shared.call() == PlayCall.INVADE_CAMP) until = Math.min(until, invasion.deadline());
        return new AiTeamOrders.Revision(shared, obs.tick(), until, scout, anchor, previous);
    }

    /** Own tower health is public. A lost wave marker cannot cancel a recent hit.
     * Forget the alarm on destruction, replacement or a discontinuity in the match clock. */
    private AiObservation.ObjectiveView outerAlarm(AiObservation obs) {
        for (var obj : obs.objectives()) {
            if (obj.faction() != obs.self().faction() || !obj.isTower() || obj.tier() != 1 || obj.health() <= 0) continue;
            if (!obj.id().equals(outer) || damageUntil > obs.tick() + 60 || obj.health() > outerHp) damageUntil = 0;
            else if (obj.health() < outerHp) damageUntil = obs.tick() + 60;
            outer = obj.id();
            outerHp = obj.health();
            return obs.tick() < damageUntil || countNearbyActiveEnemies(obs, obj.pos(), 18) > 0 ? obj : null;
        }
        outer = null;
        return null;
    }

    /** Move the original observer into the roster when pricing another member's journey.
     * Keep every hero exactly once for crab arrival counts and nearby spring healing. */
    static AiObservation forMember(AiObservation shared, SelfState self) {
        var first = shared.self();
        if (first.playerId().equals(self.playerId())) return shared.withSelf(self);
        var allies = new ArrayList<>(shared.allies());
        allies.removeIf(ally -> ally.id().equals(self.playerId()));
        allies.add(new AiObservation.AllyHeroView(first.playerId(), first.characterId(), first.role(),
                first.pos(), first.velocity(), first.health(), first.maxHealth(), first.shield(),
                first.alive(), 0, first.isCrowdControlled(), false, first.level(), first.stunned() || first.rooted()));
        return new AiObservation(shared.tick(), self, List.copyOf(allies), List.of(), shared.objectives(),
                shared.camps(), List.of(), List.of(), List.of(), shared.arena(), shared.enemyCues(),
                AiObservation.OwnerHints.NONE, List.of(), List.of(), List.of(), List.of(), List.of(), shared.scouting());
    }

    /** Each visible opponent is counted once even if several allies can see it. */
    private static double opposition(AiObservation obs, List<TeamMember> team, Vec3 line, boolean economic) {
        double total = 0, average = 0;
        for (var member : team) average += member.level();
        average /= team.size();
        for (var enemy : obs.enemyCues()) {
            if (!enemy.visibleToTeam() || !enemy.alive()) continue;
            double distance = line == null ? Double.POSITIVE_INFINITY : line.distanceTo(enemy.pos());
            for (var ally : team) {
                if (!economic || AiMacroPlanner.distanceToLane(obs, ally.pos()) < 18)
                    distance = Math.min(distance, ally.pos().distanceTo(enemy.pos()));
            }
            if (distance > 24) continue;
            double level = Math.clamp(1 + .085 * (enemy.level() - average), .6, 1.5);
            double health = .5 + .5 * Math.clamp(enemy.effectiveHp() / Math.max(1, enemy.maxHealth()), 0, 1);
            double readiness = enemy.crowdControlled() ? .7 : enemy.dangerousFor(average) ? 1.24 : 1;
            total += level * health * readiness * (distance <= 16 ? 1 : .8);
        }
        return total;
    }

    private static TeamPlan farmPlan(TeamPlan p, CampView c, UUID member, boolean opening, boolean defense) {
        return withSite(p, defense ? PlayCall.DEFEND_BASE : opening ? PlayCall.EARLY_TEMPO_SPLIT
                : PlayCall.STANDARD_LANE, p.primaryObjective(), member, c,
                defense ? "covered_defense" : p.focusReason());
    }

    private static TeamPlan withSite(TeamPlan p, PlayCall call, Vec3 target, UUID member, CampView site, String reason) {
        return new TeamPlan(p.computedTick(), call, target, null, reason, null, null,
                member, site == null ? null : site.spawnPointId(), site == null ? null : site.pos(),
                site == null ? -1 : site.respawnAtTick(), p.teamPowerAdvantage(), false, p.shouldPlaySafeBehind());
    }

    private static boolean same(Order old, Job job, String site) {
        return old != null && old.bid.job() == job && old.bid.site().equals(site);
    }

    /** The meet is downstream of spawn. A visible wave has a much shorter collection window. */
    static int waveContact(AiObservation obs, AiObservation.ObjectiveView wave) {
        if (wave != null) {
            double gap = 100;
            for (var unit : obs.objectives()) if (unit.isMinion() && unit.faction() == obs.self().faction())
                gap = Math.min(gap, unit.pos().distanceTo(wave.pos()));
            return (int) Math.clamp((gap - 10) / .56 + wave.hpRatio() * 32, 0, 200);
        }
        var ctx = obs.arena();
        var path = ctx.laneWaypoints();
        double length = 0;
        for (int i = 1; i < path.size(); i++) length += path.get(i - 1).distanceTo(path.get(i));
        if (length < 1) length = ctx.ownFountain().distanceTo(ctx.enemyFountain());
        long first = ctx.tempo().firstWaveTicks() + Math.round(Math.max(0, length * .5 - 10) / .28);
        long left = first - ctx.matchElapsedTicks();
        return (int) (left >= 0 ? left : Math.floorMod(left, ctx.tempo().waveIntervalTicks()));
    }

    /** Extra information may only change scheduling. Never synthesize a visible or attackable body. */
    private static CampView planningSite(AiObservation obs, CampView c, Map<String, Long> timers, long now) {
        if (c.alive()) return c;
        var info = obs.arena().neutral().get(c.spawnPointId());
        if (info == null) return c.unscouted() && timers.getOrDefault(c.spawnPointId(), 0L) > now ? null : c;
        long at = info.ready();
        if (at > now + obs.arena().tempo().waveIntervalTicks()) return null;
        return new CampView(null, c.spawnPointId(), info.type(), info.type().equals(MonsterType.CHERRY_RIFT_CRAB.getId()),
                c.marker(), false, 0, 0, at == 0 ? -1 : at);
    }

    // Keep one deadline for the whole trip, even when the first pickup
    // disappears. Never switch to its partner while the first is available.
    static boolean exchangeLeg(Order old, CampView c, Map<String, CampView> sites, long now) {
        if (old == null || old.bid().job() != EXCHANGE || old.bid().site().equals(c.spawnPointId())) return true;
        // A rejected handoff must not re-enter as a new trip just because
        // the original invasion is still visible.
        var previous = sites.get(old.bid().site());
        return c.spawnPointId().equals(old.bid().neighbour()) && (previous == null || previous.respawnAtTick() > now);
    }

    private int unaccounted(AiObservation obs, Vec3 site, int missing) {
        if (missing <= 1 || obs.arena().aliveEnemyHeroCount() != 3) return Math.max(0, missing);
        // Bound a missing opponent's reach from their last team sighting.
        // Do not carry this discount through a death or grant a target.
        for (var entry : memory.entrySet()) {
            if (obs.cueFor(entry.getKey()) != null) continue;
            var last = entry.getValue();
            long age = obs.tick() - last.tick();
            if (age >= 0 && age <= 80 && last.at().distanceTo(site) > 15 + .48 * (age + 130)) missing--;
        }
        return Math.max(1, missing);
    }

    /** The outer approach has its own deadline, often earlier than a shot
     * at the tower. Only an actual friendly wave can earn this opportunity. */
    private static JointPlanner.Assault assault(AiObservation obs, Vec3 meeting,
                                                AiObservation.ObjectiveView tower,
                                                AiLaneEconomy.Wave wave, double power) {
        int escorts = 0;
        double nearest = Double.POSITIVE_INFINITY;
        for (var unit : obs.objectives()) {
            if (!unit.isMinion() || unit.faction() != obs.self().faction() || unit.health() <= 0) continue;
            double gap = unit.pos().distanceTo(meeting);
            if (gap > 36 || unit.pos().distanceToSqr(tower.pos()) > 92 * 92) continue;
            nearest = Math.min(nearest, gap);
            escorts++;
        }
        if (escorts < 2) return null;
        int deadline = 80 + (int) (Math.max(0, nearest - 10) / .28);
        // Unknown opponents count as present. Subtract only the fraction
        // of a visible opponent's strength which cannot reach the engagement.
        double defense = obs.arena().aliveEnemyHeroCount();
        for (var foe : obs.enemyCues()) {
            if (!foe.visibleToTeam() || !foe.alive()) continue;
            double gap = foe.pos().distanceTo(meeting);
            double ready = Math.clamp((deadline - (gap - 14) / .38) / 30, 0, 1);
            defense -= 1 - ready * (.3 + .7 * foe.hpRatio());
        }
        // Team strength matters but a tiny lead cannot justify an even dive.
        double opposition = Math.max(0, defense) / Math.clamp(power, .8, 1.2);
        if (opposition >= 3) return null;
        // Value in units of waves: a kill window and the opportunity to hit a building.
        double stake = wave.lastHitGold() + wave.sharedGold() + .22 * wave.sharedXp();
        return new JointPlanner.Assault(deadline, opposition, stake * (1 + Math.min(1, escorts / 4.)));
    }

    static Vec3 meetingPoint(AiObservation obs, AiObservation.ObjectiveView wave, Vec3 objective) {
        if (objective != null) return objective;
        Vec3 middle = obs.arena().ownFountain().lerp(obs.arena().enemyFountain(), .5);
        if (wave == null) return middle;
        Vec3 nearest = null;
        double gap = Double.POSITIVE_INFINITY;
        for (var unit : obs.objectives()) {
            if (!unit.isMinion() || unit.health() <= 0 || unit.faction() != obs.self().faction()) continue;
            double distance = unit.pos().distanceTo(wave.pos());
            if (distance < gap) {
                gap = distance;
                nearest = unit.pos();
            }
        }
        // Minions march toward one another until in range. An unopposed
        // enemy wave is already a collection opportunity at its last sighting.
        return nearest == null || gap <= 10 ? wave.pos()
                : wave.pos().lerp(nearest, Math.min(.5 - 5 / gap, 48 / gap));
    }

    private int tripBack(AiObservation obs, Vec3 site) {
        return returns.computeIfAbsent(site, point -> {
            double reach = LaneSystem.MINION_REWARD_RADIUS - 6;
            double route = meeting == null ? AiRouteEstimate.returnToLane(obs, point)
                    : AiRouteEstimate.distance(obs, point, meeting, reach);
            return (int) Math.min(5000, Math.ceil(Math.max(0, route - reach) / .27));
        });
    }

    static CampView openingPartner(AiObservation obs, CampView site, Iterable<CampView> sites,
                                   long now, int level, int journey, int contact) {
        if (AiInvasion.enemySide(obs, site.marker()) || countNearbyActiveEnemies(obs, site.marker(), 19) > 0)
            return null;
        for (var next : sites) {
            if (site.spawnPointId().equals(next.spawnPointId()) || next.spawnPointId() == null
                    || site.marker().distanceToSqr(next.marker()) > 13 * 13
                    || AiInvasion.enemySide(obs, next.marker())) continue;
            var type = MonsterType.byId(next.typeId());
            if (type == null || !type.isSmallMonster() || next.respawnAtTick() > now + journey
                    || countNearbyActiveEnemies(obs, next.marker(), 19) > 0) continue;
            double walk = AiRouteEstimate.distance(obs, site.marker(), next.marker(), 2);
            if (journey + walk / .27 + AiWingRotation.clearTicks(obs, next, type, level) <= contact)
                return next;
        }
        return null;
    }

    private Bid trip(AiObservation obs, CampView c, Vec3 from, int level, long now, boolean opening, Order old,
                     int missing, boolean rotate, Map<String, CampView> sites, int contact, int waveTicks, boolean schedule) {
        var role = obs.self().role();
        var type = MonsterType.byId(c.typeId());
        if (type == null || c.riftCrab() || c.spawnPointId() == null) return null;
        boolean major = type.guardian() || type == MonsterType.CLOUDFORGE_YOUNG_CRAB;
        boolean heavy = !type.isSmallMonster();
        boolean keep = same(old, CAMP, c.spawnPointId());
        Vec3 at = c.marker();
        if (obs.scouting().brushes().isEmpty() && !opening && c.unscouted()
                && !AiTeamCoordinator.canScoutCamp(obs, c, from, level)) return null;
        boolean local = rotate && AiCampPressure.eligible(c) && !AiInvasion.enemySide(obs, at);
        if (heavy && (level < (major || local ? 3 : 4) || obs.self().hpRatio() < (local ? .61 : .7)))
            return null;
        if (!major && AiInvasion.enemySide(obs, at) || AiTerritorySafety.isInForbiddenEnemyTerritory(obs, at)
                || AiTerritorySafety.isInsideEnemyDefenseRange(obs, at, 2) || obs.nearDanger(at, 1)
                || (!(opening && keep && c.respawnAtTick() > now)
                    && (countNearbyActiveEnemies(obs, at, local ? 16 : 17) > 0
                        || countNearbyActiveEnemies(obs, from, local ? 8 : 15) > 0)))
            return null;
        double distance = AiRouteEstimate.distance(obs, from, at, 2);
        if (!Double.isFinite(distance) || c.unscouted() && distance < 8 && !keep
                && !obs.arena().neutral().containsKey(c.spawnPointId())) return null;
        int walk = (int) Math.ceil(Math.max(0, distance - (c.alive() ? role.isRanged() ? 8 : 2 : 0)) / .27);
        int wait = (int) Math.clamp(c.respawnAtTick() - now, 0, 5000);
        // Get to repeatedly lost resources before the next likely sweep.
        int lead = local ? (keep ? 115 : 76) + (int) (70 * jungle.exposure(c.spawnPointId())) : 40;
        if (!opening && wait > walk + lead) return null;
        int back = tripBack(obs, at);
        int clear = AiWingRotation.harvestTicks(obs, c, type, level, local);
        int journey = Math.max(walk, wait) + clear + back;
        if (journey > waveTicks * 1.45 && !opening || opening && journey > waveContact(obs, null) + 180) return null;
        double reward = AiLaneEconomy.campGold(obs, type)
                + (level >= 20 ? 0 : .22 * AiLaneEconomy.campXp(obs, type));
        int cutoff = 2000;
        var arena = obs.arena();
        if (type == MonsterType.CLOUDFORGE_YOUNG_CRAB) cutoff = (int) (4800 - arena.matchElapsedTicks() - (now - obs.tick()));
        if (type == MonsterType.CLOUDFORGE_SPRING) {
            reward += 190 * Math.clamp(1 - obs.self().hpRatio(), 0, .15);
            for (var ally : obs.allies()) if (!ally.id().equals(obs.self().playerId()) && ally.alive()
                    && ally.pos().subtract(at).horizontalDistanceSqr() <= 18 * 18)
                reward += 190 * Math.clamp(1 - ally.hpRatio(), 0, .15);
        }
        if (type == MonsterType.CLOUDFORGE_FORGE && arena.banks() != null && !arena.banks().forgePending()) {
            long until = Math.floorMod(arena.tempo().firstWaveTicks() - arena.matchElapsedTicks() - Math.max(walk, wait) - clear - 1, waveTicks) + 1;
            reward += 95 * (1 - until / (double) waveTicks);
        }
        boolean known = c.alive() || c.respawnAtTick() > 0 || arena.neutral().containsKey(c.spawnPointId());
        if (!known) reward *= .78;
        double danger = risk(obs, at, walk) + missing * Math.min(12, walk / 55.0);
        double wear = clear * .022 + (1 - obs.self().hpRatio()) * 48;
        double fit = roamRank(role) * 5 + (role == Role.SUPPORT ? 20 : 0);
        // Keep an escape in reserve when crossing an exposed entrance, especially out of mana.
        if (!obs.self().escapeReady() && walk > 120) danger += 8;
        if (obs.self().manaRatio() < .25 && heavy) danger += 18;
        String neighbour = null;
        // If one trip can collect a pack before first contact, reserve both
        // markers before leaving spawn. A pressured race can still split them.
        if (opening && type.isSmallMonster() && !obs.scouting().brushes().isEmpty()) {
            var twin = openingPartner(obs, c, sites.values(), now, level, journey, contact);
            if (twin != null) {
                neighbour = twin.spawnPointId();
                var second = MonsterType.byId(twin.typeId());
                reward += .8 * (AiLaneEconomy.campGold(obs, second) + .22 * AiLaneEconomy.campXp(obs, second));
                if (schedule) {
                    int leg = AiArrival.ticks(obs, at, role, twin.marker());
                    clear += Math.min(leg, 80) + AiWingRotation.harvestTicks(obs, twin, second, level, true);
                    back = tripBack(obs, twin.marker());
                }
            }
            if (keep) reward += Math.min(45, .35 * reward);
        }
        if (opening && schedule && AiCampPressure.eligible(c)) {
            var crossing = arena.ownFountain().lerp(arena.enemyFountain(), .5);
            double approach = at.distanceTo(crossing) / .34;
            reward *= ObjectiveTiming.firstStop(Math.max(walk, wait) + clear, waveTicks, approach);
        }
        if (local) {
            double pressure = jungle.exposure(c.spawnPointId());
            double race = jungle.raceValue(c.spawnPointId(), Math.max(walk, wait) + clear);
            // Faster harvest starts the next spawn earlier. Limit the credit when
            // walking or clearing consumes most of a wave.
            double turnover = ObjectiveTiming.turnover(Math.max(walk, wait) + clear, back, waveTicks);
            // A camp open to both teams is costlier to postpone. Use a
            // geometry prior only when a rival is unaccounted for and there
            // is no better local clock. Do not create an enemy observation.
            double prior = 0;
            if (missing > 0 && pressure == 0) {
                var crossing = arena.ownFountain().lerp(arena.enemyFountain(), .5);
                prior = ObjectiveTiming.deferral(at.distanceTo(crossing) / .34, Math.max(walk, wait) + clear, waveTicks);
            }
            reward *= turnover * (race + prior);
            if (keep) reward += Math.min(90, reward * .48);
            if (!keep && old != null && old.bid().job() == CAMP && c.spawnPointId().equals(old.bid().neighbour())) {
                var previousSite = sites.get(old.bid().site());
                if (previousSite == null || previousSite.respawnAtTick() > now)
                    reward += Math.min(62, reward * .40);
            }
            danger *= .48 + .32 * pressure;
            // Once experience is worthless, a surplus of unspent gold or an
            // advancing wave sharply reduces the value of another lap.
            if (level >= 20) {
                double surplus = Math.clamp(obs.self().gold() / 1350., 0, 1);
                reward *= .78 - .35 * surplus;
            }
        }
        return new Bid(CAMP, c.spawnPointId(), walk, wait, clear, back, cutoff,
                reward, danger + wear + fit + (walk + back) * .033, 1, keep, 1, neighbour);
    }

    /**
     * Price both returning after the first receipt and continuing through a
     * second camp. A longer itinerary consumes the actual outbound, wait,
     * harvest and return times. It reserves the second marker only if selected.
     */
    private Bid continuation(AiObservation obs, CampView first, Bid single, Map<String, CampView> sites,
                             int level, long now, int period, int missing) {
        var self = obs.self();
        if (period <= 0 || level >= 20 || self.hpRatio() < .6 || first.riftCrab() || !AiCampPressure.eligible(first)
                || AiInvasion.enemySide(obs, first.marker())) return null;
        int start = Math.max(single.travel(), single.ready()) + single.work();
        double best = 0;
        Bid result = null;
        for (var next : sites.values()) {
            var point = next.marker();
            if (next == first || first.marker().distanceToSqr(point) > 42 * 42 || !AiCampPressure.eligible(next)
                    || AiInvasion.enemySide(obs, point) || next.respawnAtTick() > now + start + 180
                    || countNearbyActiveEnemies(obs, point, 21) > 0 || obs.nearDanger(point, 1)
                    || AiTerritorySafety.isInsideEnemyDefenseRange(obs, point, 2)) continue;
            var type = MonsterType.byId(next.typeId());
            if (!type.isSmallMonster() && (level < 3 || self.hpRatio() < .72)) continue;
            int leg = AiArrival.ticks(obs, first.marker(), self.role(), point);
            if (leg > 155) continue;
            int arrive = start + leg;
            int begin = Math.max(arrive, (int) Math.clamp(next.respawnAtTick() - now, 0, 5000));
            if (begin - arrive > 40) continue;
            int finish = begin + AiWingRotation.harvestTicks(obs, next, type, level, true);
            int back = tripBack(obs, point);
            if (finish + back > period || finish >= single.cutoff()) continue;
            double reward = AiLaneEconomy.campGold(obs, type) + .22 * AiLaneEconomy.campXp(obs, type);
            double opportunity = jungle.raceValue(next.spawnPointId(), finish);
            double gain = reward * opportunity * (period - finish) / period;
            double risk = risk(obs, point, arrive) * .5 + missing * 4 + .08 * (finish - start);
            if (gain - risk <= best) continue;
            best = gain - risk;
            result = new Bid(CAMP, single.site(), single.travel(), single.ready(),
                    single.work() + finish - start, back, single.cutoff(), single.reward() + gain,
                    single.risk() + risk, single.contribution(), single.retained(), single.share(), next.spawnPointId());
        }
        return result;
    }

    private double risk(AiObservation obs, Vec3 site, int walk) {
        double risk = 0;
        for (var seen : memory.values()) {
            long age = obs.tick() - seen.tick;
            if (seen.at.distanceTo(site) < 12 + (age + walk) * .31)
                risk += 42 * Math.pow(.5, age / 100.0);
        }
        var view = obs.arena().banks();
        if (view != null) {
            long elapsed = obs.arena().matchElapsedTicks();
            if (view.lit(site, elapsed + walk)) risk += 22;
            for (var print : view.prints()) if (print.until() > elapsed
                    && Math.hypot(site.x - print.x(), site.z - print.z()) < 22) risk += 45;
        }
        return risk;
    }

    private void addCrab(List<Bid> menu, AiObservation obs, CampView c, long now, AiDifficulty tier, Order old,
                         boolean pressure, boolean wave) {
        var self = obs.self();
        var arena = obs.arena();
        int enemies = countNearbyActiveEnemies(obs, c.pos(), 19);
        int walk = AiArrival.crabTicks(obs, self.pos(), self.role(), c.pos());
        int limit = AiArrival.crabWindow(c, now, enemies);
        boolean keep = same(old, CRAB, c.spawnPointId());
        if (self.hpRatio() < .52 || arena.hasRiftSiegeBuff() || walk > limit
                || tier == AiDifficulty.EASY && (!c.alive() || walk > 125)
                || enemies > 0 && AiArrival.crabReady(obs, c.pos(), limit) < enemies
                || pressure && walk > 60 || !keep && countNearbyActiveEnemies(obs, self.pos(), 15) > 0 && walk > 65) return;
        long wait = c.unscouted() ? arena.tempo().firstSpawnTicks(MonsterType.CHERRY_RIFT_CRAB)
                - arena.matchElapsedTicks() : c.respawnAtTick() - now;
        if (!c.alive() && (wait > (tier == AiDifficulty.HARD ? Math.min(400, walk + 40) : 0)
                || self.level() < 3 || c.unscouted() && self.pos().distanceTo(c.pos()) < 9)) return;
        double fraction = c.alive() ? c.health() / Math.max(1, c.maxHealth()) : 1;
        int work = c.alive() ? (int) (fraction * 390) : 25;
        int back = tripBack(obs, c.marker());
        long duration = arena.banks() == null ? com.myriad.game.arena.MonsterManager.BOSS_BUFF_TICKS
                : CloudforgeEvents.SIEGE_TICKS;
        long next = waveContact(obs, AiMacroPlanner.frontMinion(obs));
        int period = (int) arena.tempo().waveIntervalTicks();
        // A buff is useful only during the escorted portions of the remaining waves.
        long finish = Math.max(walk, wait) + work;
        while (next < finish + back) next += period;
        double conversion = Math.max(0, finish + duration - next);
        double prize = c.alive() ? 245 + Math.min(220, conversion * .16)
                : arena.neutral().containsKey(c.spawnPointId()) ? 310 : 225;
        if (!c.alive() && !arena.neutral().containsKey(c.spawnPointId()) && !obs.scouting().brushes().isEmpty()
                && wave && !keep) prize *= .35;
        double risk = walk * .11 + roamRank(self.role()) * 17 + (wave ? 20 : 0)
                + risk(obs, c.marker(), walk) + (keep ? 0 : 9);
        menu.add(new Bid(CRAB, c.spawnPointId(), walk, (int) Math.max(0, wait), work, back, 1800,
                prize, risk, c.alive() ? 1.32 : 3.2, keep));
    }

    private void addBoxes(List<Bid> menu, AiObservation obs, Order old, long now, CloudforgeEvents.Outlook view) {
        if (view == null || view.boxes() == 0) return;
        long elapsed = obs.arena().matchElapsedTicks() + Math.max(0, now - obs.tick());
        for (int i = 0; i < 4; i++) {
            if (!view.offers(i)) continue;
            Vec3 at = Vec3.atBottomCenterOf(CloudforgeLayout.SUPPLY.get(i));
            int walk = (int) Math.ceil(AiRouteEstimate.distance(obs, obs.self().pos(), at, 1) / .27);
            int ready = (int) (view.start() - elapsed);
            int left = CloudforgeEvents.CHANNEL - (view.channel() == i ? view.progress() : 0);
            if (walk > 600 || obs.nearDanger(at, 1)) continue;
            var name = "box" + i;
            menu.add(new Bid(SUPPLY, name, walk, Math.max(0, ready), left, tripBack(obs, at),
                    ready + CloudforgeEvents.WINDOW, 42 + (obs.self().level() < 20 ? .22 * 84 : 0),
                    risk(obs, at, walk) + walk * .08, 1, same(old, SUPPLY, name)));
        }
    }
}
