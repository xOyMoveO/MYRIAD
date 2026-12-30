package com.myriad.game.ai.tactics;

import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiMicroEngine.Decision;
import com.myriad.game.ai.engine.AiMicroEngine.Stance;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiTerritorySafety;
import com.myriad.game.signal.TeamSignalKind;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/** Short-lived proposals, never orders. A proposal carries no enemy coordinates or private state. */
public record AiIntent(Kind kind, UUID target, UUID beneficiary, long started, long expires) {
    public enum Kind { OPEN, FOLLOW, FOCUS, COVER, LEAVE, YIELD }
    public record Ping(TeamSignalKind kind, Vec3 point) {}
    private static final Map<UUID, AiIntent> plans = new HashMap<>();

    static void clear() { plans.clear(); }
    static void withdraw(UUID id) { plans.remove(id); }

    public static void propose(AiObservation obs, Decision action, MatchSeat seat, long now, boolean busy) {
        var self = obs.self();
        UUID id = self.playerId();
        if (busy || seat.difficulty() == AiDifficulty.EASY || !self.alive() || self.stunned()
                || self.inOwnFountain() || action.protectConcealment()) {
            withdraw(id);
            return;
        }
        UUID target = action.focusEnemyId();
        UUID beneficiary = action.protectAllyId();
        Kind kind = null;
        if (action.stance() == Stance.RETREAT) kind = Kind.LEAVE;
        else if (beneficiary != null) kind = Kind.COVER;
        else if (target != null && action.aimPoint() != null && !action.allowTowerDive()) {
            var cue = obs.cueFor(target);
            if (cue != null && cue.alive() && cue.visibleToTeam()) {
                if (cue.crowdControlled()) kind = Kind.FOLLOW;
                else if (action.stance() == Stance.ENGAGE && !self.role().isRanged()) kind = Kind.OPEN;
                else kind = Kind.FOCUS;
            }
        }
        if (kind == null) {
            withdraw(id);
            return;
        }
        publish(id, kind, target, beneficiary, now);
    }

    private static void publish(UUID id, Kind kind, UUID target, UUID beneficiary, long now) {
        var old = plans.get(id);
        long start = old != null && now < old.expires && old.kind == kind
                && java.util.Objects.equals(target, old.target)
                && java.util.Objects.equals(beneficiary, old.beneficiary) ? old.started : now;
        plans.put(id, new AiIntent(kind, target, beneficiary, start, now + 16));
    }

    public static void yieldPickup(AiObservation obs, UUID ally, long now) {
        publish(obs.self().playerId(), Kind.YIELD, null, ally, now);
    }

    /** The receiver must have seen the proposer *after* its announcement. */
    public static AiIntent read(AiObservation obs, AiObservation.AllyHeroView ally, long now) {
        var intent = plans.get(ally.id());
        return intent == null || intent.started > obs.tick() || intent.expires <= now
                || !ally.alive() || ally.immobilized() || ally.pos().distanceToSqr(obs.self().pos()) > 22 * 22
                ? null : intent;
    }

    /** Apply only after ordinary visibility, lane leash and pursuit rejection. */
    public static double preference(AiObservation obs, UUID enemy, Vec3 point, long now) {
        var self = obs.self();
        if (self.hpRatio() < .42 || self.rooted() || obs.nearDanger(point, .5)
                || AiTerritorySafety.isInEnemyDefenseDanger(obs, point)) return 0;
        double score = 0;
        for (var ally : obs.allies()) {
            var call = read(obs, ally, now);
            if (call == null || !enemy.equals(call.target)) continue;
            if (call.kind == Kind.LEAVE) return -4;
            if (call.kind == Kind.OPEN && now - call.started > AiArrival.TRADE) continue;
            if (AiArrival.ticks(obs, self.pos(), self.role(), point) > AiArrival.TRADE
                    || AiArrival.ticks(obs, ally.pos(), ally.role(), point) > AiArrival.TRADE) continue;
            score = Math.max(score, call.kind == Kind.FOCUS ? 1.5 : 3.5);
        }
        return score;
    }

    public static Ping prompt(AiObservation obs, Decision action, AiMacroPlanner.Plan plan) {
        if (action == null || plan == null || plan.origin() != AiMacroPlanner.Origin.AUTONOMOUS || !obs.mapOrders().isEmpty()
                || !obs.teamSignals().isEmpty()) return null;
        var self = obs.self();
        if (plan.directive() == AiMacroPlanner.Directive.DEFEND_BASE)
            return new Ping(TeamSignalKind.HELP, plan.goal());
        if (action.stance() == Stance.RETREAT && action.focusEnemyId() != null && self.hpRatio() < .55)
            return new Ping(TeamSignalKind.RETREAT, self.pos());
        if (plan.directive() == AiMacroPlanner.Directive.CONTEST_CRAB
                || plan.directive() == AiMacroPlanner.Directive.PUSH_CRYSTAL)
            return new Ping(TeamSignalKind.OBJECTIVE, plan.goal());
        if (plan.directive() == AiMacroPlanner.Directive.PUSH_TOWER && action.focusEnemyId() == null)
            return new Ping(TeamSignalKind.GATHER, plan.goal());
        if (action.stance() == Stance.ENGAGE && !action.allowTowerDive() && action.aimPoint() != null
                && self.hpRatio() > .58 && !AiTerritorySafety.isInEnemyDefenseDanger(obs, action.aimPoint())) {
            for (var enemy : obs.visibleEnemies()) {
                if (enemy.id().equals(action.focusEnemyId()) && enemy.lineOfSight()
                        && (enemy.hpRatio() < .55 || enemy.crowdControlled())) return new Ping(TeamSignalKind.ATTACK, enemy.pos());
            }
        }
        return null;
    }
}
