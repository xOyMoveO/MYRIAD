package com.myriad.game.ai.tactics;

import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiSchedulerBudget;
import com.myriad.game.ai.tactics.AiTeamCoordinator.TeamPlan;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** Server thread only. Pool released reports, never observations of the ongoing server tick. */
final class AiTeamOrders {
    // Only timers actually seen in released team observations survive loss of sight.
    private final HashMap<String, Long> campTimers = new HashMap<>();
    private final AiInvasion invasion = new AiInvasion();

    record Revision(TeamPlan plan, long sourceTick, long expiresAt, UUID scout, UUID laneAnchor) {
        static final Revision NONE = new Revision(TeamPlan.EMPTY, -1, Long.MAX_VALUE, null, null);

        boolean valid(AiObservation local, long now) {
            if (plan.computedTick() > now || now >= expiresAt || sourceTick > local.tick()) return false;
            if (plan.call() == AiTeamCoordinator.PlayCall.INVADE_CAMP) return AiInvasion.valid(local, plan, now);
            if (plan.focusEnemyId() == null) return true;
            var cue = local.cueFor(plan.focusEnemyId());
            return cue != null && cue.visibleToTeam() && cue.alive();
        }
    }

    /** Retain a short history over the preceding tick, delay spread (2 ticks on NORMAL),
     * and skipped observations when the reaction queue releases two frames at once. */
    private static final class Reports {
        final UUID player;
        final AiObservation[] ring = new AiObservation[6];
        long last = Long.MIN_VALUE;
        long first;
        long firstSource;
        long includedIn = Long.MIN_VALUE;

        Reports(UUID player) { this.player = player; }

        void add(AiObservation obs, long now) {
            if (last != now - 1 && last != now) {
                first = now;
                firstSource = obs.tick();
                includedIn = Long.MIN_VALUE;
            }
            last = now;
            ring[Math.floorMod(now, ring.length)] = obs;
        }

        AiObservation releasedBefore(long now, long horizon) {
            if (last < now - 1 || last > now) return null;
            for (long t = now - 1; t >= first && t > last - ring.length; --t) {
                var obs = ring[Math.floorMod(t, ring.length)];
                if (obs.tick() <= horizon) return obs;
            }
            return null;
        }
    }

    final UUID match;
    private final AiDifficulty difficulty;
    private final TreeMap<Integer, Reports> reports = new TreeMap<>();
    // A departed seat can still be present in another tier's delayed timeline.
    // Keep only identity and publication bounds, never a previous life's observations.
    private record Membership(UUID player, long first, long last) {}
    private final TreeMap<Integer, Membership> departed = new TreeMap<>();
    private UUID independentSeat;
    private Revision latest = Revision.NONE;

    AiTeamOrders(UUID match, AiDifficulty difficulty) {
        this.match = match;
        this.difficulty = difficulty;
    }

    Revision latest() { return latest; }
    String raidReason() { return invasion.reason(); }

    void publish(AiObservation obs, MatchSeat seat, long now) {
        if (obs == null || obs.tick() > now || !obs.self().alive()
                || !seat.playerId().equals(obs.self().playerId()) || seat.faction() != obs.self().faction()) return;
        if (independentSeat != null) {
            independentSeat = null;
            latest = Revision.NONE;
        }
        var current = reports.get(seat.seatIndex());
        if (current == null || !current.player.equals(seat.playerId())) {
            current = new Reports(seat.playerId());
            reports.put(seat.seatIndex(), current);
        }
        current.add(obs, now);
    }

    void leave(MatchSeat seat) {
        var current = reports.get(seat.seatIndex());
        if (current != null && current.player.equals(seat.playerId())) {
            reports.remove(seat.seatIndex());
            departed.put(seat.seatIndex(), new Membership(current.player, current.firstSource, current.last));
        }
        // Do not carry a former life into the next plan's focus or flank hysteresis.
        // Peers retain their own previously accepted revision until the usual local check.
        latest = Revision.NONE;
    }

    /** Cross-tier role election shares only seat identities that existed on the recipient's clock. */
    boolean addMembers(Set<UUID> active, long source, long now) {
        int before = active.size();
        for (var member : reports.values()) {
            if (member.first < now && member.firstSource <= source && source <= member.last) {
                active.add(member.player);
            }
        }
        for (var former : departed.values()) {
            if (former.first <= source && source <= former.last) active.add(former.player);
        }
        return active.size() != before;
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

    Revision offer(MatchSeat seat, AiObservation local, long now) {
        if (!seat.playerId().equals(local.self().playerId()) || seat.faction() != local.self().faction()) {
            return Revision.NONE;
        }
        // A direct, standalone advisor has no release channel. Its results stay private.
        if (reports.isEmpty() && !seat.playerId().equals(independentSeat)) {
            independentSeat = seat.playerId();
            latest = Revision.NONE;
        }
        var personal = reports.get(seat.seatIndex());
        if (!reports.isEmpty() && (personal == null || !personal.player.equals(seat.playerId()))) {
            return Revision.NONE;
        }
        long computed = latest.plan().computedTick();
        long cadence = difficulty == AiDifficulty.HARD ? 6 : 10;
        boolean due = latest == Revision.NONE || now < computed || now - computed >= cadence;
        if (due && (personal == null || !AiSchedulerBudget.isOverBudget(seat.seatIndex(), now))) {
            Set<UUID> active = personal == null ? null : new HashSet<>(3);
            var pinned = new HashSet<UUID>(3);
            AiObservation frame;
            if (personal == null) {
                frame = local;
                collectPins(local, pinned);
            } else {
                frame = sharedFrame(now, active, pinned);
            }
            if (frame != null) {
                TeamPlan prior = now >= computed && now < latest.expiresAt() ? latest.plan() : TeamPlan.EMPTY;
                for (var camp : frame.camps()) {
                    if (camp.riftCrab() || camp.spawnPointId() == null) continue;
                    if (camp.respawnAtTick() > now) campTimers.put(camp.spawnPointId(), camp.respawnAtTick());
                    else if (camp.alive()) campTimers.remove(camp.spawnPointId());
                }
                latest = AiTeamCoordinator.coordinate(frame, seat, now, prior, active, pinned, campTimers, invasion);
                com.myriad.game.ai.AiMatchTelemetry.raidDecision(seat, invasion.reason());
            }
        }
        // Identity is by the current life's report buffer. A newly joined seat with no frame
        // at or before the horizon must not see a revision computed from other eyes only.
        if (personal != null && (latest.plan().computedTick() <= personal.first
                || personal.includedIn != latest.plan().computedTick())) return Revision.NONE;
        if (latest.valid(local, now)) return latest;
        if (now < latest.expiresAt() && latest.sourceTick() <= local.tick()) {
            var check = invasion.recheck(local, latest.plan(), now);
            if (check != null) return new Revision(check, latest.sourceTick(), latest.expiresAt(), null, latest.laneAnchor());
        }
        return Revision.NONE;
    }

    private AiObservation sharedFrame(long now, Set<UUID> active, Set<UUID> pinned) {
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
                active.add(obs.self().playerId());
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
            for (var frame : frames) {
                var seen = frame.cueFor(e.id());
                if (seen == null || !seen.alive() || !seen.visibleToTeam()) continue contact;
                boolean direct = hasSight(frame, e.id());
                hp = Math.max(hp, direct ? healthBand(seen) : 1);
                controlled &= direct && seen.crowdControlled();
            }
            var pos = e.pos();
            var cell = new Vec3(Math.floor(pos.x) + .5, Math.floor(pos.y), Math.floor(pos.z) + .5);
            contacts.add(new AiObservation.EnemyCue(e.id(), e.role(), cell, hp, 1f, 0f, e.level(),
                    true, true, controlled, false, false, false, false, false, false,
                    (1f + (e.level() - 1) * .22f) * (.45f + .55f * hp)));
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
