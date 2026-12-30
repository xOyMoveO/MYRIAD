package com.myriad.game.ai.tactics;

import com.myriad.game.ai.AiMatchTelemetry;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.tactics.AiTeamCoordinator.TeamMember;
import com.myriad.game.arena.FieldTrial;
import com.myriad.game.arena.MonsterType;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

import static com.myriad.game.ai.tactics.AiTeamCoordinator.countNearbyActiveEnemies;

/** Team intent only. No live positions, camp population or future enemy state. */
final class AiRotationWindow {
    private record Notice(long issued, long cooldown, String target, boolean returning) {}
    private static final Map<UUID, Notice[]> HISTORY = new HashMap<>();

    private AiRotationWindow() {}
    static void clear() { HISTORY.clear(); }
    static void leave(UUID id) { HISTORY.remove(id); }

    static void publish(UUID id, long now, long cooldown, String target, boolean returning) {
        if (!FieldTrial.ROTATIONS) return;
        var entries = HISTORY.computeIfAbsent(id, key -> new Notice[32]);
        entries[Math.floorMod(now, entries.length)] = new Notice(now, cooldown, target, returning);
    }

    private static Notice released(UUID id, long tick) {
        var ring = HISTORY.get(id);
        if (ring == null) return null;
        for (int i = 1; i < ring.length; i++) {
            Notice n = ring[Math.floorMod(tick-i, ring.length)];
            if (n != null && n.issued == tick-i) return n;
        }
        return null;
    }

    static boolean ready(AiObservation obs, UUID id) {
        var n = released(id, obs.tick());
        return n == null || (!n.returning && obs.tick() >= n.cooldown);
    }

    static boolean working(AiObservation obs, UUID id) {
        var n = released(id, obs.tick());
        return n != null && n.target != null;
    }

    static boolean holding(AiObservation obs, Vec3 at, float hp, boolean pinned) {
        if (hp < .62 || pinned || obs.nearDanger(at, .5) || AiMacroPlanner.distanceToLane(obs, at) > 16
                || at.distanceToSqr(obs.arena().ownFountain()) < 21*21) return false;
        var wave = AiMacroPlanner.frontMinion(obs);
        return wave == null || at.distanceToSqr(wave.pos()) <= 24*24;
    }

    static boolean lightPressure(AiObservation obs) {
        if (!FieldTrial.ROTATIONS || obs.scouting().brushes().isEmpty()
                || AiTeamCoordinator.isOwnOuterPressured(obs, obs.self().faction())) return false;
        var wave = AiMacroPlanner.frontMinion(obs);
        for (var e : obs.enemyCues()) {
            if (!e.alive() || !e.visibleToTeam()) continue;
            if (!AiInvasion.enemySide(obs, e.pos()) || wave != null && e.pos().distanceToSqr(wave.pos()) < 23*23)
                return false;
        }
        return true;
    }

    static boolean coveredQuietWave(AiObservation obs) {
        if (!lightPressure(obs)) return false;
        for (var a : obs.allies()) {
            if (!a.alive() || !holding(obs, a.pos(), a.hpRatio(), a.immobilized())
                    || working(obs,a.id()) || countNearbyActiveEnemies(obs,a.pos(),23)>0) continue;
            return true;
        }
        return false;
    }

    /** Compare the real return to the nearest receiving point, rather than any
     * projection onto an empty stretch of lane. No benefit from an unknown enemy. */
    static double missed(AiObservation obs, TeamMember farmer, List<TeamMember> team,
                         Vec3 camp, double ticks, double back, double prior) {
        if (!FieldTrial.ROTATIONS) return prior;
        var wave = AiMacroPlanner.frontMinion(obs);
        int holders = 0;
        for (var a : team) {
            if (a != farmer && holding(obs,a.pos(),a.hpRatio(),a.immobilized()) && !working(obs,a.id())) holders++;
        }
        double waveTicks = obs.arena().tempo().waveIntervalTicks();
        double adjusted = ticks;
        if (wave != null && !AiInvasion.enemySide(obs,wave.pos())) {
            double returning = AiRouteEstimate.distance(obs,camp,wave.pos(),16);
            adjusted += Math.max(0,returning - 20 - back) * 20 / 5.4;
        }
        if (!Double.isFinite(adjusted)) return Double.POSITIVE_INFINITY;
        long elapsed = obs.arena().matchElapsedTicks();
        double phase = Math.max(0,elapsed - obs.arena().tempo().firstWaveTicks()) % waveTicks;
        double until = wave == null ? waveTicks - phase : 0;
        double missed = Math.max(.2,(adjusted-until)/waveTicks);
        if (wave != null && holders > 0 && countNearbyActiveEnemies(obs,wave.pos(),20)==0)
            missed = Math.max(.2,missed-.35);
        if (holders>=2 && FieldTrial.ECONOMY) missed *= .5;
        return missed;
    }

    /** The buff is a window, not an order to wait at the tower. Release a spare
     * only if a profitable trip ends before the fastest escort can get there. */
    static AiWingRotation.Trip beforeEscort(AiObservation obs, AiObservation.ObjectiveView target,
            List<TeamMember> team, List<TeamMember> roamers, UUID prior, Map<String,Long> timers,long now) {
        if (!FieldTrial.ROTATIONS || team.size()!=3 || target.isCrystal()
                || !obs.arena().hasRiftSiegeBuff() || obs.arena().aliveEnemyHeroCount()<2
                || AiTeamCoordinator.isOwnOuterPressured(obs,obs.self().faction())) return null;
        var arena=obs.arena();
        double deadline = arena.tempo().waveIntervalTicks()
                - Math.max(0,arena.matchElapsedTicks()-arena.tempo().firstWaveTicks())%arena.tempo().waveIntervalTicks();
        deadline += Math.max(0,arena.ownFountain().distanceTo(target.pos())-45)/.28;
        for (var unit:obs.objectives()) if (unit.isMinion() && unit.faction()==obs.self().faction() && unit.health()>0)
            deadline = Math.min(deadline, Math.max(0,unit.pos().distanceTo(target.pos())-12)/.28);
        if (deadline < 100) return null;
        var trip=AiWingRotation.choose(obs,team,roamers,prior,timers,now);
        if (trip==null) return null;
        var m=trip.member();
        var c=trip.camp();
        var type=MonsterType.byId(c.typeId());
        if (type==null || !c.alive() && c.respawnAtTick()>now) return null;
        double arrive=AiArrival.ticks(obs,m.pos(),m.role(),c.pos());
        double clear=AiWingRotation.clearTicks(obs,c,type,m.level());
        double back=AiArrival.ticks(obs,c.pos(),m.role(),target.pos());
        if (arrive+clear+back+20>deadline) return null;
        AiMatchTelemetry.trialDecision("before_escort");
        return trip;
    }
}
