package com.myriad.game.ai.tactics;

import net.minecraft.server.level.ServerPlayer;

import com.myriad.game.Faction;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiTerritorySafety;
import com.myriad.game.signal.TeamSignalKind;
import com.myriad.game.signal.TeamSignalRules;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import net.minecraft.world.phys.Vec3;

/**
 * Team-signal collaboration & autonomy gradient using ONLY the 7 existing {@link TeamSignalKind}s
 * (zero chat text). Enforces 12-15s per-seat throttle, team-wide staggering, 12-block same-kind
 * deduplication, multi-human conflict arbitration (never host-biased), and suicidal-dive rejection
 * across all three difficulties.
 */
public final class AiTeamSignalCoordinator {
    /** Per-AI signal emission cooldown: 12-15 seconds (240-300 ticks). */
    public static final int SEAT_SIGNAL_COOLDOWN_TICKS = 13 * 20;
    /** Team-wide stagger between different AI seats pinging (3 seconds). */
    public static final int TEAM_STAGGER_TICKS = 3 * 20;
    /** Merge radius for repeated signals of the same kind in one area. */
    public static final double MERGE_RADIUS_SQR = 12.0 * 12.0;

    private static final Map<Faction, Long> LAST_TEAM_PING_TICK = new EnumMap<>(Faction.class);

    // One coordinator per seat, shared by its macro planner and combat router.
    private long lastSeatPingTick = -1_000_000L;
    private long nextAttemptTick;
    private long withdrawalSerial = -1L;
    private Vec3 withdrawalTarget;

    public record SignalResponse(boolean follow, boolean rejectedSuicidal, Vec3 targetPos,
            TeamSignalKind replyKind, boolean disengage, TeamSignalKind followedKind) {
        public boolean objective() { return followedKind == TeamSignalKind.OBJECTIVE; }
        public static final SignalResponse NONE = new SignalResponse(false, false, null, null, false, null);
    }

    public static void clearGlobal() {
        LAST_TEAM_PING_TICK.clear();
        AiMapOrders.clear();
    }

    /**
     * Merges repeated same-kind signals within 12 blocks (keeping the latest position) and arbitrates
     * conflicting teammate signals objectively by distance, urgency, role, and safety (never host bias).
     */
    public static List<AiObservation.SignalView> deduplicateSignals(List<AiObservation.SignalView> raw) {
        if (raw == null || raw.isEmpty()) return List.of();
        List<AiObservation.SignalView> merged = new ArrayList<>();
        for (var sig : raw) {
            int matchIdx = -1;
            for (int i = 0; i < merged.size(); i++) {
                var ex = merged.get(i);
                if (ex.kind() == sig.kind() && ex.position().distanceToSqr(sig.position()) <= MERGE_RADIUS_SQR) {
                    matchIdx = i;
                    break;
                }
            }
            if (matchIdx >= 0) {
                // Keep the newer signal's updated position.
                if (sig.serial() >= merged.get(matchIdx).serial()) {
                    merged.set(matchIdx, sig);
                }
            } else {
                merged.add(sig);
            }
        }
        return List.copyOf(merged);
    }

    /**
     * Evaluates incoming teammate signals with difficulty-graded autonomy and universal suicidal-dive refusal.
     */
    public SignalResponse evaluateIncomingSignals(AiObservation obs, MatchSeat seat, long now) {
        if (obs == null || obs.teamSignals().isEmpty()) return SignalResponse.NONE;
        AiObservation.SignalView chosen = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        boolean chosenSuicidal = false;

        // Validate the sender before arbitration. Our own (or another bot's) echo must not
        // suppress a human's ping on the same point. Break equal scores by recency.
        List<AiObservation.SignalView> incoming = new ArrayList<>(obs.teamSignals().size());
        for (var sig : obs.teamSignals()) {
            long remaining = sig.remainingTicks() - Math.max(0L, now - obs.tick());
            if (sig.senderId().equals(obs.self().playerId()) || remaining <= 0) continue;
            MatchSeat sender = AiMatchRuntime.seat(sig.senderId());
            if (sender != null && sender.isAi()) continue;
            // An attack marks a short trade. Filter before merging so a newer call outside
            // our arrival window neither displaces a reachable one nor draws a danger reply.
            if (sig.kind() == TeamSignalKind.ATTACK
                    && AiArrival.ticks(obs, obs.self().pos(), obs.self().role(), sig.position()) > remaining) continue;
            incoming.add(sig);
        }
        for (var sig : incoming.size() > 1 ? deduplicateSignals(incoming) : incoming) {
            if (isWarning(sig.kind()) && !relevantWarning(obs, sig)) continue;
            boolean suicidal = isSuicidalTowerDiveSignal(obs, sig);
            double score = scoreSignal(obs, seat.difficulty(), sig, suicidal);
            if (score > bestScore || (score == bestScore && chosen != null && sig.serial() > chosen.serial())) {
                bestScore = score;
                chosen = sig;
                chosenSuicidal = suicidal;
            }
        }
        if (chosen == null) return SignalResponse.NONE;

        // Universal rule: ALL 3 difficulties refuse suicidal low-HP / no-minion tower dives!
        if (chosenSuicidal) {
            TeamSignalKind reply = seat.difficulty() == AiDifficulty.EASY ? null : TeamSignalKind.RETREAT;
            return new SignalResponse(false, true, null, reply, false, null);
        }

        // Difficulty autonomy threshold: EASY follows most calls, NORMAL weighs risk/lane, HARD independent.
        double threshold = switch (seat.difficulty()) {
            case EASY -> 0.5;
            case NORMAL -> 2.0;
            case HARD -> 3.4;
        };
        if (bestScore >= threshold) {
            if (isWarning(chosen.kind())) {
                // A warning marks the danger, not a rendezvous. Keep a single destination
                // for its lifetime, otherwise a short retreat becomes a five-second rout.
                if (withdrawalTarget == null || withdrawalSerial != chosen.serial()) {
                    withdrawalSerial = chosen.serial();
                    withdrawalTarget = fallBackFrom(obs, chosen);
                }
                return new SignalResponse(true, false, withdrawalTarget, null, true, chosen.kind());
            }
            // Reserve a human request for the first useful responder. Each extra seat needs a reason
            // (a nearby enemy or an exposed objective), never just the presence of the same ping.
            if (!needed(obs, chosen, now)) return SignalResponse.NONE;
            return new SignalResponse(true, false,
                    AiTerritorySafety.clampGoalToSafeTerritory(obs, chosen.position(), false), null,
                    false, chosen.kind());
        }
        // Normal/Hard refusing a bad trade may ping DANGER/RETREAT once without spamming.
        TeamSignalKind refuseReply = seat.difficulty() != AiDifficulty.EASY
                && (chosen.kind() == TeamSignalKind.ATTACK || chosen.kind() == TeamSignalKind.GATHER)
                ? TeamSignalKind.DANGER
                : null;
        return new SignalResponse(false, false, null, refuseReply, false, null);
    }

    private static boolean needed(AiObservation obs, AiObservation.SignalView signal, long now) {
        var self = obs.self();
        if (AiMatchRuntime.seat(signal.senderId()) == null) return true;
        int arrival = AiArrival.ticks(obs, self.pos(), self.role(), signal.position());
        if (arrival > signal.remainingTicks() - Math.max(0, now - obs.tick()) || self.hpRatio() < .35) return false;
        int earlier = 0;
        for (var ally : obs.allies()) {
            var seat = AiMatchRuntime.seat(ally.id());
            if (seat == null || !seat.isAi() || !ally.alive() || ally.immobilized() || ally.hpRatio() < .35) continue;
            int eta = AiArrival.ticks(obs, ally.pos(), ally.role(), signal.position());
            if (eta < arrival || eta == arrival && ally.id().compareTo(self.playerId()) < 0) earlier++;
        }
        int opponents = AiTeamCoordinator.countNearbyActiveEnemies(obs, signal.position(), 18);
        return earlier < Math.max(1, opponents);
    }

    private static boolean isWarning(TeamSignalKind kind) {
        return kind == TeamSignalKind.RETREAT || kind == TeamSignalKind.DANGER || kind == TeamSignalKind.MISSING;
    }

    private static boolean relevantWarning(AiObservation obs, AiObservation.SignalView sig) {
        var self = obs.self();
        double distanceSq = self.pos().distanceToSqr(sig.position());
        if (sig.kind() == TeamSignalKind.MISSING) {
            // A missing opponent matters to an isolated laner, not to a distant teammate.
            if (distanceSq > 18 * 18) return false;
            for (var ally : obs.allies()) {
                if (ally.alive() && ally.pos().distanceToSqr(self.pos()) < 12 * 12) return false;
            }
        }
        return distanceSq <= 26 * 26 && !self.inOwnFountain();
    }

    private static Vec3 fallBackFrom(AiObservation obs, AiObservation.SignalView sig) {
        Vec3 pos = obs.self().pos();
        Vec3 home = obs.arena().ownFountain().subtract(pos).multiply(1, 0, 1);
        Vec3 axis = AiMacroPlanner.laneHeading(obs, pos);
        Vec3 back = axis == null || home.dot(axis) >= 0 ? home.normalize() : axis.scale(-1);
        Vec3 away = pos.subtract(sig.position()).multiply(1, 0, 1).normalize();
        // A ping on the route home requires a lateral exit rather than running through it.
        if (away.dot(back) < -0.7) {
            Vec3 side = new Vec3(-back.z, 0, back.x);
            back = side.scale(away.dot(side) < 0 ? -1 : 1);
        } else {
            back = back.add(away).normalize();
        }
        double distance = sig.kind() == TeamSignalKind.MISSING ? 4 : 9;
        return AiTerritorySafety.clampGoalToSafeTerritory(obs, pos.add(back.scale(Math.min(home.length(), distance))), false);
    }

    /** Sends at most one throttled, team-staggered signal within legal 18-block range via AiActionGateway. */
    public boolean tryEmitSignal(
            ServerPlayer player,
            MatchSeat seat,
            AiObservation obs,
            TeamSignalKind kind,
            Vec3 desiredPoint,
            long now,
            AiActionGateway actions) {
        if (player == null || kind == null || desiredPoint == null || !obs.self().alive()) return false;
        if (now < nextAttemptTick || now - lastSeatPingTick < SEAT_SIGNAL_COOLDOWN_TICKS) return false;
        long lastTeam = LAST_TEAM_PING_TICK.getOrDefault(seat.faction(), -1_000_000L);
        if (now - lastTeam < TEAM_STAGGER_TICKS) return false;

        // Do not mark a random point halfway to a distant objective. Avoid spamming the
        // gateway when the requested location is occluded or already marked by an ally.
        if (!TeamSignalRules.inRange(player.getEyePosition(), desiredPoint)) return false;
        for (var ping : obs.teamSignals()) {
            if (kind == ping.kind() && ping.position().distanceToSqr(desiredPoint) <= MERGE_RADIUS_SQR) return false;
        }
        nextAttemptTick = now + 12;
        var res = actions.sendTeamSignal(player, new com.myriad.network.payload.TeamSignalRequest(kind.ordinal(), desiredPoint));
        if (res.accepted()) {
            lastSeatPingTick = now;
            LAST_TEAM_PING_TICK.put(seat.faction(), now);
            return true;
        }
        return false;
    }

    /** Seat cooldown exceeds the five-second signal TTL, so the same ping cannot elicit two replies. */
    public void maybeReplyToSignal(
            ServerPlayer player,
            MatchSeat seat,
            AiObservation obs,
            SignalResponse response,
            long now,
            AiActionGateway actions) {
        if (response == null || response.replyKind() == null || obs.teamSignals().isEmpty()) return;
        tryEmitSignal(player, seat, obs, response.replyKind(), obs.self().pos(), now, actions);
    }

    /** An attack, gather or objective call cannot authorize a dive. */
    public static boolean isSuicidalTowerDiveSignal(AiObservation obs, AiObservation.SignalView sig) {
        if (sig.kind() != TeamSignalKind.ATTACK && sig.kind() != TeamSignalKind.GATHER
                && sig.kind() != TeamSignalKind.OBJECTIVE) return false;
        if (AiTerritorySafety.isInEnemyFountainZone(obs, sig.position(), 1.0)
                || AiTerritorySafety.isBehindFrontEnemyTower(obs, sig.position(), AiTerritorySafety.BEHIND_FRONT_TOWER_MARGIN)) {
            return true;
        }
        boolean targetInsideEnemyDefense = AiTerritorySafety.isInsideEnemyDefenseRange(obs, sig.position(), 0.0);
        if (!targetInsideEnemyDefense) return false;
        return AiTerritorySafety.isInEnemyDefenseDanger(obs, sig.position());
    }

    private static double scoreSignal(
            AiObservation obs, AiDifficulty difficulty, AiObservation.SignalView sig, boolean suicidal) {
        if (suicidal) return -10.0;
        double dist = obs.self().pos().distanceTo(sig.position());
        double distBonus = Math.max(0.0, 3.0 - dist * 0.06);
        double urgency = switch (sig.kind()) {
            case HELP -> 4.0;
            case RETREAT, DANGER -> obs.self().hpRatio() < 0.65f ? 5.2 : 3.8;
            case OBJECTIVE -> 3.5;
            case GATHER -> 3.0;
            case ATTACK -> obs.self().hpRatio() > 0.45f ? 2.8 : 0.8;
            case MISSING -> difficulty == AiDifficulty.HARD ? 2.3 : 1.5;
        };
        // Role & state adjustment (objectively weighs battlefield facts, never sender identity!).
        double hpFactor = obs.self().hpRatio() < 0.35f && sig.kind() == TeamSignalKind.ATTACK ? -2.5 : 0.0;
        double travelCost = Math.max(0, dist - 30.0) * (difficulty == AiDifficulty.EASY ? 0.02 : 0.05);
        return urgency + distBonus + hpFactor - travelCost;
    }
}
