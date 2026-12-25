package com.myriad.game.ai.tactics;

import com.myriad.game.Faction;
import com.myriad.game.ai.AiActionGateway;
import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPlayer;
import com.myriad.game.ai.AiMatchRuntime;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.ParticipantType;
import com.myriad.game.ai.engine.AiMicroEngine;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.signal.TeamSignalKind;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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

    private final Map<UUID, Long> lastSeatPingTick = new HashMap<>();
    private final Map<Long, Boolean> repliedSerials = new HashMap<>();

    public record SignalResponse(boolean follow, boolean rejectedSuicidal, Vec3 targetPos, TeamSignalKind replyKind) {
        public static final SignalResponse NONE = new SignalResponse(false, false, null, null);
    }

    public static void clearGlobal() {
        LAST_TEAM_PING_TICK.clear();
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
        List<AiObservation.SignalView> deduped = deduplicateSignals(obs.teamSignals());

        AiObservation.SignalView chosen = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        boolean chosenSuicidal = false;

        for (var sig : deduped) {
            if (sig.senderId().equals(obs.self().playerId())) continue;
            // Prevent AI-to-AI FOLLOW_SIGNAL hijack loops on NORMAL/HARD (where AiTeamCoordinator already
            // synchronizes the whole faction!), while ALWAYS responding to human teammate signals!
            if (seat.difficulty() != AiDifficulty.EASY) {
                MatchSeat senderSeat = AiMatchRuntime.seat(sig.senderId());
                if (senderSeat != null && senderSeat.type() == ParticipantType.AI) continue;
            }
            boolean suicidal = isSuicidalTowerDiveSignal(obs, sig);
            double score = scoreSignal(obs, seat.difficulty(), sig, suicidal);
            if (score > bestScore) {
                bestScore = score;
                chosen = sig;
                chosenSuicidal = suicidal;
            }
        }
        if (chosen == null) return SignalResponse.NONE;

        // Universal rule: ALL 3 difficulties refuse suicidal low-HP / no-minion tower dives!
        if (chosenSuicidal) {
            TeamSignalKind reply = seat.difficulty() == AiDifficulty.EASY ? null : TeamSignalKind.RETREAT;
            return new SignalResponse(false, true, null, reply);
        }

        // Difficulty autonomy threshold: EASY follows most calls, NORMAL weighs risk/lane, HARD independent.
        double threshold = switch (seat.difficulty()) {
            case EASY -> 0.5;
            case NORMAL -> 2.0;
            case HARD -> 3.4;
        };
        if (bestScore >= threshold) {
            return new SignalResponse(true, false, chosen.position(), null);
        }
        // Normal/Hard refusing a bad trade may ping DANGER/RETREAT once without spamming.
        TeamSignalKind refuseReply = seat.difficulty() != AiDifficulty.EASY
                && (chosen.kind() == TeamSignalKind.ATTACK || chosen.kind() == TeamSignalKind.GATHER)
                ? TeamSignalKind.DANGER
                : null;
        return new SignalResponse(false, false, null, refuseReply);
    }

    /** Sends at most one throttled, team-staggered signal within legal 18-block range via AiActionGateway. */
    public boolean tryEmitSignal(
            AiHeroPlayer player,
            MatchSeat seat,
            AiObservation obs,
            TeamSignalKind kind,
            Vec3 desiredPoint,
            long now,
            AiActionGateway actions) {
        if (player == null || kind == null || desiredPoint == null || !obs.self().alive()) return false;
        long lastSelf = lastSeatPingTick.getOrDefault(seat.playerId(), -1_000_000L);
        if (now - lastSelf < SEAT_SIGNAL_COOLDOWN_TICKS) return false;
        long lastTeam = LAST_TEAM_PING_TICK.getOrDefault(seat.faction(), -1_000_000L);
        if (now - lastTeam < TEAM_STAGGER_TICKS) return false;

        // Clamp point into legal 18-block signal range along eye->target vector.
        Vec3 eye = player.getEyePosition();
        Vec3 delta = desiredPoint.subtract(eye);
        double dist = delta.length();
        Vec3 clamped = dist > 16.5 ? eye.add(delta.scale(16.5 / dist)) : desiredPoint;

        var res = actions.sendTeamSignal(player, new com.myriad.network.payload.TeamSignalRequest(kind.ordinal(), clamped));
        if (res.accepted()) {
            lastSeatPingTick.put(seat.playerId(), now);
            LAST_TEAM_PING_TICK.put(seat.faction(), now);
            return true;
        }
        return false;
    }

    /** Replies at most once per signal serial if refusing a risky/suicidal call. */
    public void maybeReplyToSignal(
            AiHeroPlayer player,
            MatchSeat seat,
            AiObservation obs,
            SignalResponse response,
            long now,
            AiActionGateway actions) {
        if (response == null || response.replyKind() == null || obs.teamSignals().isEmpty()) return;
        long latestSerial = obs.teamSignals().getLast().serial();
        if (Boolean.TRUE.equals(repliedSerials.get(latestSerial))) return;
        if (tryEmitSignal(player, seat, obs, response.replyKind(), obs.self().pos(), now, actions)) {
            repliedSerials.put(latestSerial, true);
        }
    }

    /** True if the signal asks to attack/gather inside an enemy tower without allied minions while low HP. */
    public static boolean isSuicidalTowerDiveSignal(AiObservation obs, AiObservation.SignalView sig) {
        if (sig.kind() != TeamSignalKind.ATTACK && sig.kind() != TeamSignalKind.GATHER) return false;
        boolean targetInsideEnemyTower = false;
        boolean hasAlliedMinion = false;
        for (var obj : obs.objectives()) {
            if (!obj.isTower() || obj.faction() == obs.self().faction()) continue;
            double r = obj.towerRange() > 0 ? obj.towerRange() : 10.5;
            if (sig.position().distanceToSqr(obj.pos()) <= r * r) {
                targetInsideEnemyTower = true;
                for (var m : obs.objectives()) {
                    if (m.isMinion() && m.faction() == obs.self().faction()
                            && m.pos().distanceToSqr(obj.pos()) <= r * r) {
                        hasAlliedMinion = true;
                        break;
                    }
                }
            }
        }
        if (!targetInsideEnemyTower) return false;
        return !hasAlliedMinion && (obs.self().hpRatio() < 0.65f || AiMicroEngine.isInEnemyTowerDanger(obs, sig.position()));
    }

    private static double scoreSignal(
            AiObservation obs, AiDifficulty difficulty, AiObservation.SignalView sig, boolean suicidal) {
        if (suicidal) return -10.0;
        double dist = obs.self().pos().distanceTo(sig.position());
        double distBonus = Math.max(0.0, 3.0 - dist * 0.06);
        double urgency = switch (sig.kind()) {
            case HELP -> 4.0;
            case RETREAT, DANGER -> obs.self().hpRatio() < 0.65f ? 4.2 : 2.2;
            case OBJECTIVE -> 3.5;
            case GATHER -> 3.0;
            case ATTACK -> obs.self().hpRatio() > 0.45f ? 2.8 : 0.8;
            case MISSING -> 1.5;
        };
        // Role & state adjustment (objectively weighs battlefield facts, never sender identity!).
        double hpFactor = obs.self().hpRatio() < 0.35f && sig.kind() == TeamSignalKind.ATTACK ? -2.5 : 0.0;
        return urgency + distBonus + hpFactor;
    }
}
