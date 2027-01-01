package com.myriad.game.ai.tactics;

import static com.myriad.game.ai.tactics.AiTeamCoordinator.countNearbyActiveEnemies;

import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiObservation.CampView;
import com.myriad.game.arena.MonsterType;
import net.minecraft.world.phys.Vec3;

/** Camp duration and local interrupt checks for an accepted journey. */
final class AiWingRotation {
    private AiWingRotation() {}

    // Both wardens and the young crab use walker defences, without the adult's siege priority.
    private static boolean substantial(MonsterType type) {
        return type.isMediumMonster() || type.guardian() || type == MonsterType.CLOUDFORGE_YOUNG_CRAB;
    }

    static double clearTicks(AiObservation obs, CampView camp, MonsterType type, int level) {
        // Unseen camps use the public base value, never the live generation or aggro table.
        double hp = camp.alive() ? camp.health() : type.healthFor(obs.arena().tempo());
        double rate = Math.min(9, 1.6 + .55 * level);
        double mitigation = substantial(type) ? 1.55 : 1.1;
        return 10 + hp * mitigation / rate;
    }

    /** Compare both sides of a trade using the same build, level and skill readiness. */
    static int harvestTicks(AiObservation obs, CampView camp, MonsterType type, int level, boolean rotate) {
        int clear = (int) Math.ceil(clearTicks(obs, camp, type, level)
                * (obs.self().skillReady(0) && obs.self().manaRatio() >= .35 ? .88 : 1));
        if (rotate && level >= 6 && obs.self().skillReady(0))
            clear = Math.max(20, (int) Math.ceil(clear * (type.isSmallMonster() ? .62 : .82)));
        return clear;
    }

    static boolean onWing(AiObservation obs, Vec3 pos) {
        double lateral = AiMacroPlanner.distanceToLane(obs, pos);
        if (lateral < 12) return false;
        // A player taking a flank on the edge of the 15-block lane band
        // is still cover. A public marker alone doesn't claim the jungle slot.
        // Keep the normal approach radius for the island and for deep trips.
        for (var camp : obs.camps()) {
            int radius = lateral <= 15 && !camp.riftCrab() ? 18 : 32;
            if (pos.distanceToSqr(camp.pos()) < radius * radius) return true;
        }
        return false;
    }

    static boolean mustReturn(AiObservation obs, Vec3 target) {
        if (obs.nearDanger(target, .6) || countNearbyActiveEnemies(obs, target, 16) > 0) return true;
        var outer = pressuredTower(obs);
        if (outer != null && (outer.hpRatio() < .5 || countNearbyActiveEnemies(obs, outer.pos(), 21) >= 2))
            return true;
        for (var ally : obs.allies()) {
            if (!ally.alive()) continue;
            if (ally.pos().distanceToSqr(obs.self().pos()) <= 52 * 52
                    && needsHelp(obs, ally.pos(), ally.hpRatio(), ally.immobilized())
                    && (obs.arena().neutral().isEmpty()
                        || AiArrival.ticks(obs, obs.self().pos(), obs.self().role(), ally.pos()) <= 42)) return true;
        }
        return false;
    }

    /** Finish an injured monster, or its visible neighbour as the first wave leaves
     * base. Never leave lane on this exception. A reachable rescue takes priority. */
    static boolean canFinish(AiObservation obs, CampView camp, boolean partner) {
        var self = obs.self();
        long sinceWave = obs.arena().matchElapsedTicks() - obs.arena().tempo().firstWaveTicks();
        boolean openingPair = partner && sinceWave <= 10 * 20 && self.hpRatio() >= .53
                && camp != null && !AiInvasion.enemySide(obs, camp.marker())
                && !AiTeamCoordinator.isHeavyCamp(camp.typeId());
        if (camp == null || !camp.alive() || camp.entityId() == null || camp.riftCrab()
                || camp.health() <= 0 || !openingPair && camp.health() > camp.maxHealth() * .65
                || self.hpRatio() < .45 || self.pos().distanceToSqr(camp.pos()) > 12 * 12
                || obs.nearDanger(self.pos(), 1) || obs.nearDanger(camp.pos(), 1)
                || countNearbyActiveEnemies(obs, camp.pos(), 16) != 0
                || countNearbyActiveEnemies(obs, self.pos(), 15) != 0
                || AiTeamCoordinator.isOwnOuterPressured(obs, self.faction())) return false;
        int holders = 0;
        for (var ally : obs.allies()) {
            // A distant reset before first contact with the wave is not
            // reason to leave a live partner while a healthy laner is present.
            if (openingPair && (!ally.alive() || self.pos().distanceToSqr(ally.pos()) > 52 * 52
                    && onWing(obs, ally.pos()))) continue;
            if (!ally.alive() || onWing(obs, ally.pos())) return false;
            if (ally.pos().distanceToSqr(self.pos()) <= 52 * 52
                    && needsHelp(obs, ally.pos(), ally.hpRatio(), ally.immobilized())) return false;
            if (!ally.immobilized() && ally.hpRatio() >= .48
                    && AiMacroPlanner.distanceToLane(obs, ally.pos()) <= 15) holders++;
        }
        return obs.allies().size() == 2 && (holders > 0
                || openingPair && obs.allies().stream().anyMatch(a -> a.alive() && !a.immobilized()
                    && a.hpRatio() >= .48 && AiMacroPlanner.distanceToLane(obs, a.pos()) <= 18));
    }

    private static boolean needsHelp(AiObservation obs, Vec3 point, float hp, boolean pinned) {
        int near = countNearbyActiveEnemies(obs, point, 17);
        return near > 0 && (pinned || hp < .55 || near >= 3
                || near == 2 && (hp < .72 || countNearbyActiveEnemies(obs, point, 12) > 0));
    }

    private static AiObservation.ObjectiveView pressuredTower(AiObservation obs) {
        if (!AiTeamCoordinator.isOwnOuterPressured(obs, obs.self().faction())) return null;
        for (var o : obs.objectives()) {
            if (o.faction() == obs.self().faction() && o.isTower() && o.tier() == 1) return o;
        }
        return null;
    }
}
