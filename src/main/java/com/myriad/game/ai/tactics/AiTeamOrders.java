package com.myriad.game.ai.tactics;

import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.macro.JointPlanner.Bid;
import com.myriad.game.ai.engine.AiSchedulerBudget;
import com.myriad.game.ai.tactics.AiTeamCoordinator.TeamPlan;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** Server thread only. Pool released reports, never observations of the ongoing server tick. */
final class AiTeamOrders {
    // Historic sightings for the strict player-view mode. Neutral scheduling never updates this map.
    private final HashMap<String, Long> campTimers = new HashMap<>();
    private final AiInvasion invasion = new AiInvasion();
    private final AiAllocation allocation;

    record Revision(TeamPlan plan, long sourceTick, long expiresAt, UUID scout, UUID laneAnchor,
                    Map<UUID, AiAllocation.Order> orders) {
        Revision(TeamPlan plan, long sourceTick, long expiresAt, UUID scout, UUID laneAnchor) {
            this(plan, sourceTick, expiresAt, scout, laneAnchor, Map.of());
        }

        Revision forSeat(UUID id) {
            var order = orders.get(id);
            if (order == null) return this;
            return new Revision(order.plan(), sourceTick, expiresAt, scout, laneAnchor, orders);
        }

        static final Revision NONE = new Revision(TeamPlan.EMPTY, -1, Long.MAX_VALUE, null, null);

        boolean valid(AiObservation local, long now) {
            if (plan.computedTick() > now || now >= expiresAt || sourceTick > local.tick()) return false;
            if (plan.call() == AiTeamCoordinator.PlayCall.INVADE_CAMP) return AiInvasion.valid(local, plan, now);
            if (plan.focusEnemyId() == null) return true;
            var cue = local.cueFor(plan.focusEnemyId());
            return cue != null && cue.visibleToTeam() && cue.alive();
        }
    }

    /** Retain a short history over the preceding tick, mixed delay spread (3–12 ticks),
     * and skipped observations when the reaction queue releases two frames at once. */
    private static final class Reports {
        final UUID player;
        final AiDifficulty tier;
        final AiObservation[] ring = new AiObservation[16];
        final AiAllocation.Availability[] status = new AiAllocation.Availability[16];
        AiAllocation.Availability released;
        long last = Long.MIN_VALUE;
        long first;
        long includedIn = Long.MIN_VALUE;

        Reports(MatchSeat seat) { player = seat.playerId(); tier = seat.difficulty(); }

        void add(AiObservation obs, long now, AiAllocation.Availability state) {
            if (last != now - 1 && last != now) {
                first = now;
                includedIn = Long.MIN_VALUE;
            }
            last = now;
            int index = Math.floorMod(now, ring.length);
            ring[index] = obs;
            status[index] = state;
        }

        AiObservation releasedBefore(long now, long horizon) {
            if (last < now - 1 || last > now) return null;
            for (long t = now - 1; t >= first && t > last - ring.length; --t) {
                var obs = ring[Math.floorMod(t, ring.length)];
                if (obs.tick() <= horizon) {
                    released = status[Math.floorMod(t, ring.length)];
                    return obs;
                }
            }
            return null;
        }
    }

    final UUID match;
    private final TreeMap<Integer, Reports> reports = new TreeMap<>();
    private UUID independentSeat;
    private AiDifficulty independentTier;
    private Revision latest = Revision.NONE;

    AiTeamOrders(UUID match, com.myriad.game.ai.macro.JointPlanner.Value value) {
        allocation = new AiAllocation(value);
        this.match = match;
    }

    Revision latest() { return latest; }
    String raidReason() { return invasion.reason(); }

    void publish(AiObservation obs, MatchSeat seat, long now, AiAllocation.Availability state) {
        if (obs == null || obs.tick() > now || !obs.self().alive()
                || !seat.playerId().equals(obs.self().playerId()) || seat.faction() != obs.self().faction()) return;
        if (independentSeat != null) {
            independentSeat = null;
            latest = Revision.NONE;
        }
        var current = reports.get(seat.seatIndex());
        if (current == null || !current.player.equals(seat.playerId())) {
            current = new Reports(seat);
            reports.put(seat.seatIndex(), current);
        }
        current.add(obs, now, state);
    }

    void leave(MatchSeat seat) {
        var current = reports.get(seat.seatIndex());
        if (current != null && current.player.equals(seat.playerId())) {
            reports.remove(seat.seatIndex());
            allocation.releaseRoster();
        }
        // Do not carry a former life into the next plan's focus or flank hysteresis.
        // Peers retain their own previously accepted revision until the usual local check.
        latest = Revision.NONE;
    }

    /** A lookout on a separate planning phase may have less time than the clear.
     * Request one early evaluation, subject to the same report horizon as offer(). */
    boolean pendingCover(MatchSeat seat, AiObservation local, long now) {
        var plan = latest.plan();
        if (plan.call() != AiTeamCoordinator.PlayCall.INVADE_CAMP || !seat.playerId().equals(plan.flankerId())
                || plan.computedTick() >= now || now - plan.computedTick() > 8) return false;
        var personal = reports.get(seat.seatIndex());
        return personal != null && personal.player.equals(seat.playerId()) && personal.first < plan.computedTick()
                && personal.includedIn == plan.computedTick() && latest.valid(local, now);
    }

    // Plans are shared, movement clocks are staggered. Recheck only a changed
    // reservation or cover order, after the regular report barrier.
    boolean changedRoute(MatchSeat seat, AiObservation local, long now, long accepted, AiAllocation.Order old) {
        var at = latest.plan().computedTick();
        if (at <= accepted || at >= now || now >= latest.expiresAt()) return false;
        var next = latest.orders().get(seat.playerId());
        if (next == null) return false;
        if (old == null ? !next.bid().job().timeSensitive() : !reroute(old.bid(), next.bid())) return false;
        var member = reports.get(seat.seatIndex());
        return member != null && member.player.equals(seat.playerId()) && member.first < at
                && member.includedIn == at && latest.forSeat(seat.playerId()).valid(local, now);
    }

    static boolean reroute(Bid old, Bid next) {
        if (old.job() == next.job() && old.site().equals(next.site())) return false;
        return old.job().timeSensitive() || next.job().timeSensitive();
    }

    Revision offer(MatchSeat seat, AiObservation local, long now) {
        if (!seat.playerId().equals(local.self().playerId()) || seat.faction() != local.self().faction()) {
            return Revision.NONE;
        }
        // A direct, standalone advisor has no release channel. Its results stay private.
        if (reports.isEmpty() && (!seat.playerId().equals(independentSeat) || independentTier != seat.difficulty())) {
            independentTier = seat.difficulty();
            allocation.reset();
            independentSeat = seat.playerId();
            latest = Revision.NONE;
        }
        var personal = reports.get(seat.seatIndex());
        if (!reports.isEmpty() && (personal == null || !personal.player.equals(seat.playerId()))) {
            return Revision.NONE;
        }
        long computed = latest.plan().computedTick();
        AiDifficulty difficulty = seat.difficulty();
        for (var r : reports.values()) if (r.tier.ordinal() > difficulty.ordinal()) difficulty = r.tier;
        long cadence = switch (difficulty) { case HARD -> 6; case NORMAL -> 10; case EASY -> 16; };
        boolean due = latest == Revision.NONE || now < computed || now - computed >= cadence;
        if (due && (personal == null || !AiSchedulerBudget.isOverBudget(seat.seatIndex(), now))) {
            var active = new LinkedHashMap<UUID, AiAllocation.Availability>();
            var tiers = new HashMap<UUID, AiDifficulty>();
            var pinned = new HashSet<UUID>(3);
            AiObservation frame;
            if (personal == null) {
                frame = local;
                active.put(seat.playerId(), new AiAllocation.Availability(local.self(), local.arena().banks(), 0, 0, false, 0));
                tiers.put(seat.playerId(), seat.difficulty());
                collectPins(local, pinned);
            } else {
                frame = sharedFrame(now, active, pinned, tiers);
            }
            if (frame != null) {
                TeamPlan prior = now >= computed && now < latest.expiresAt() ? latest.plan() : TeamPlan.EMPTY;
                for (var camp : frame.camps()) {
                    if (camp.riftCrab() || camp.spawnPointId() == null) continue;
                    if (camp.respawnAtTick() > now) campTimers.put(camp.spawnPointId(), camp.respawnAtTick());
                    else if (camp.alive()) campTimers.remove(camp.spawnPointId());
                }
                latest = allocation.solve(frame, difficulty, now, prior, active, pinned, tiers, campTimers, invasion, personal != null);
                com.myriad.game.ai.AiMatchTelemetry.raidDecision(seat, invasion.reason());
            }
        }
        // Identity is by the current life's report buffer. A newly joined seat with no frame
        // at or before the horizon must not see a revision computed from other eyes only.
        if (personal != null && (latest.plan().computedTick() <= personal.first
                || personal.includedIn != latest.plan().computedTick())) return Revision.NONE;
        var release = latest.forSeat(seat.playerId());
        if (release.valid(local, now)) {
            // Easy seats share the resource reservations, not combat focus or flank instructions.
            if (seat.difficulty() != AiDifficulty.EASY || release.plan() == TeamPlan.EMPTY) return release;
            var p = release.plan();
            var personalPlan = new TeamPlan(p.computedTick(), p.call(), p.primaryObjective(), null, "", null,
                    null, p.junglerId(), p.junglerCampId(), p.junglerCampPos(), p.junglerCampSpawnTick(),
                    p.teamPowerAdvantage(), false, p.shouldPlaySafeBehind());
            return new Revision(personalPlan, release.sourceTick(), release.expiresAt(), null,
                    release.laneAnchor(), release.orders());
        }
        if (now < latest.expiresAt() && latest.sourceTick() <= local.tick()) {
            var check = invasion.recheck(local, latest.plan(), now);
            if (check != null) return new Revision(check, latest.sourceTick(), latest.expiresAt(), null, latest.laneAnchor());
        }
        return Revision.NONE;
    }

    private AiObservation sharedFrame(long now, Map<UUID, AiAllocation.Availability> active,
                                      Set<UUID> pinned, Map<UUID, AiDifficulty> tiers) {
        // Use last tick's reports so processing order cannot change the shared inputs. Each
        // publishing seat must already have released the common time through its reaction queue.
        long horizon = now - 1;
        for (var member : reports.values()) {
            var obs = member.releasedBefore(now, now - 1);
            if (obs != null) horizon = Math.min(horizon, obs.tick());
        }
        var frames = new ArrayList<AiObservation>(3);
        for (var member : reports.values()) {
            var obs = member.releasedBefore(now, horizon);
            member.includedIn = Long.MIN_VALUE;
            if (obs != null) {
                if (frames.isEmpty()) collectPins(obs, pinned);
                else if (!pinned.isEmpty()) pinned.removeIf(id -> !sawPin(obs, id));
                frames.add(obs);
                active.put(member.player, member.released);
                tiers.put(member.player, member.tier);
                member.includedIn = now;
            }
        }
        return frames.isEmpty() ? null : commonFrame(frames, horizon);
    }

    // Control icons require personal sight. A single seat can turn to help, but
    // only a control known to all contributors can redirect the shared focus.
    private static void collectPins(AiObservation frame, Set<UUID> pinned) {
        if (frame.self().stunned() || frame.self().rooted()) pinned.add(frame.self().playerId());
        for (var ally : frame.allies()) if (ally.immobilized()) pinned.add(ally.id());
    }

    private static boolean sawPin(AiObservation frame, UUID id) {
        if (id.equals(frame.self().playerId())) return frame.self().stunned() || frame.self().rooted();
        for (var ally : frame.allies()) if (ally.id().equals(id)) return ally.immobilized();
        return false;
    }

    /** Stable seat order supplies the public map and roster. Each contributing seat must
     * see a contact independently. Aim, precise health, tower locks and hazards stay local. */
    private static AiObservation commonFrame(List<AiObservation> frames, long horizon) {
        var base = frames.getFirst();
        var contacts = new ArrayList<AiObservation.EnemyCue>(3);
        contact: for (var e : base.enemyCues()) {
            if (!e.alive() || !e.visibleToTeam()) continue;
            float hp = 0;
            boolean controlled = true;
            // The published cell still requires unanimous sight. A hard team may
            // call out a health band or a control icon seen by one direct observer.
            boolean hardReport = true, reportedControl = false;
            float reportedHp = 0;
            for (var frame : frames) {
                var seen = frame.cueFor(e.id());
                if (seen == null || !seen.alive() || !seen.visibleToTeam()) continue contact;
                boolean direct = hasSight(frame, e.id());
                hp = Math.max(hp, direct ? healthBand(seen) : 1);
                controlled &= direct && seen.crowdControlled();
                hardReport &= seen.publicLead() >= 0;
                if (direct) {
                    reportedHp = Math.max(reportedHp, healthBand(seen));
                    reportedControl |= seen.crowdControlled();
                }
            }
            if (hardReport && reportedHp > 0) {
                hp = reportedHp;
                controlled = reportedControl;
            }
            var pos = e.pos();
            var cell = new Vec3(Math.floor(pos.x) + .5, Math.floor(pos.y), Math.floor(pos.z) + .5);
            contacts.add(new AiObservation.EnemyCue(e.id(), e.role(), cell, hp, 1f, 0f, e.level(),
                    true, true, controlled, false, false, false, false, false, false,
                    (1f + (e.level() - 1) * .22f) * (.45f + .55f * hp), hardReport ? e.publicLead() : -1));
        }
        var objectives = new ArrayList<AiObservation.ObjectiveView>(base.objectives().size());
        for (var obj : base.objectives()) {
            boolean publicHealth = !obj.isMinion() && obj.faction() == base.self().faction();
            float health = publicHealth ? obj.health() : obj.maxHealth();
            objectives.add(health == obj.health() && obj.towerLockTarget() == null && !obj.lastHit() ? obj
                    : new AiObservation.ObjectiveView(obj.id(), obj.kind(), obj.faction(), obj.tier(), obj.pos(),
                            health, obj.maxHealth(), null, obj.towerRange()));
        }
        var map = base.scouting().brushes().isEmpty() ? AiObservation.Scouting.NONE
                : new AiObservation.Scouting(base.scouting().brushes(), List.of(), List.of());
        return new AiObservation(horizon, base.self(), base.allies(), List.of(), objectives, base.camps(),
                List.of(), List.of(), List.of(), base.arena(), contacts, AiObservation.OwnerHints.NONE,
                List.of(), List.of(), List.of(), List.of(), List.of(), map);
    }

    private static boolean hasSight(AiObservation frame, UUID id) {
        for (var body : frame.visibleEnemies()) {
            if (id.equals(body.id()) && body.lineOfSight()) return true;
        }
        return false;
    }

    private static float healthBand(AiObservation.EnemyCue seen) {
        float fraction = seen.effectiveHp() / Math.max(1f, seen.maxHealth());
        return fraction <= .25f ? .25f : fraction <= .5f ? .5f : 1;
    }
}
