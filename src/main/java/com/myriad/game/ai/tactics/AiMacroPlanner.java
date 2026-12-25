package com.myriad.game.ai.tactics;

import com.myriad.game.Faction;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.ai.MatchSeat;
import com.myriad.game.ai.engine.AiObservation;
import com.myriad.game.ai.engine.AiReactionBuffer;
import com.myriad.game.ai.engine.AiTacticalBrain;
import java.util.Comparator;
import java.util.List;
import net.minecraft.world.phys.Vec3;

/**
 * Cherry Front 3v3 team macro planner implementing elastic 1-2 lane/wing division,
 * objective priority (base emergency > rift crab > outer tower), post-teamfight push vs retreat
 * gates, 10-minute stalemate breaking, and support/tank minion last-hit yielding ("让刀").
 */
public final class AiMacroPlanner implements AiTacticalBrain.MacroAdvisor {
    public enum Directive {
        DEFEND_BASE,
        PUSH_CRYSTAL,
        PUSH_TOWER,
        CONTEST_CRAB,
        CLEAR_WING_CAMP,
        HOLD_MID_LANE,
        SCREEN_ALLY,
        RECALL_SAFETY,
        FOLLOW_SIGNAL
    }

    public record Plan(Directive directive, Vec3 goal, String reason) {}

    /** 10 minutes stalemate threshold (12,000 ticks at 20 TPS). */
    public static final long STALEMATE_TICKS = 10L * 60L * 20L;
    /** Minimum enemy respawn ticks (~12s) to commit to post-fight tower/crystal push. */
    public static final int PUSH_MIN_ENEMY_RESPAWN_TICKS = 12 * 20;
    /** Short enemy respawn window (<= 8s) where low-HP team (<35%) must disengage instead of overstaying. */
    public static final int RETREAT_MAX_ENEMY_RESPAWN_TICKS = 8 * 20;

    /** Distance strictly inside base/crystal area (<=24b) where a battered AI finishes walking onto the heal pad. */
    public static final double NEAR_FOUNTAIN_COMMIT_RADIUS = 24.0;
    /** Safe distance inside LaneSystem.FOUNTAIN_RADIUS (6.0b) where rapid 10%/s fountain healing is guaranteed. */
    public static final double FOUNTAIN_HEAL_PAD_RADIUS = 4.5;
    /** Minimum HP/Mana ratio required before leaving own fountain once base recovery is latched. */
    public static final float RECOVERY_EXIT_HP = 0.88f;
    public static final float RECOVERY_EXIT_MANA = 0.72f;

    private final AiTeamSignalCoordinator signals;
    private Plan lastPlan = new Plan(Directive.HOLD_MID_LANE, Vec3.ZERO, "init");
    private boolean recoveringToFountain;

    public AiMacroPlanner(AiTeamSignalCoordinator signals) {
        this.signals = signals;
    }

    public Plan lastPlan() {
        return lastPlan;
    }

    @Override
    public boolean isRecoveringToFountain() {
        return recoveringToFountain;
    }

    @Override
    public void reset() {
        recoveringToFountain = false;
    }

    public void resetRecovery() {
        recoveringToFountain = false;
    }

    @Override
    public Vec3 planGoal(AiObservation obs, AiReactionBuffer memory, MatchSeat seat, long gameTime) {
        Plan plan = evaluate(obs, memory, seat, gameTime);
        lastPlan = plan;
        return plan.goal();
    }

    public Plan evaluate(AiObservation obs, AiReactionBuffer memory, MatchSeat seat, long gameTime) {
        var self = obs.self();
        Faction myFaction = self.faction();
        updateRecoveryLatch(obs, myFaction);

        // 0. Latched base-recovery commitment: finish walking into fountain & heal to healthy state
        // before returning to lane (prevents U-turning near base when a teammate respawns!).
        if (recoveringToFountain) {
            return new Plan(Directive.RECALL_SAFETY, obs.arena().ownFountain(), "fountain_recovery_latch");
        }

        // 1. Highest priority: Own crystal or high-ground tower under emergency attack -> DROP CRAB & DEFEND!
        AiObservation.ObjectiveView threatenedBase = findThreatenedHighPriorityBase(obs, myFaction);
        if (threatenedBase != null) {
            return new Plan(Directive.DEFEND_BASE, threatenedBase.pos(), "base_emergency");
        }

        // 2. Active team signal integration (respects difficulty autonomy & suicidal dive rejection).
        if (signals != null) {
            var sigResponse = signals.evaluateIncomingSignals(obs, seat, gameTime);
            if (sigResponse.follow() && sigResponse.targetPos() != null) {
                return new Plan(Directive.FOLLOW_SIGNAL, sigResponse.targetPos(), "ally_signal");
            }
        }

        // 3. Won teamfight / respawn-window evaluation!
        int aliveEnemies = obs.arena().aliveEnemyHeroCount();
        int minEnemyRespawn = obs.arena().minEnemyRespawnTicks();
        float teamAvgHp = averageAliveTeamHp(obs);

        // Enemy respawning soon (<= 8s) while team is battered (<35% HP) -> pull back cleanly!
        if (aliveEnemies == 0 && minEnemyRespawn > 0
                && minEnemyRespawn <= RETREAT_MAX_ENEMY_RESPAWN_TICKS
                && teamAvgHp < 0.35f) {
            return new Plan(Directive.RECALL_SAFETY, obs.arena().ownFountain(), "enemy_respawning_low_hp");
        }

        // Won fight with enemy core down >= 12s -> push towers in tier order or finish crystal directly (NEVER fountain camp!).
        AiObservation.ObjectiveView nextEnemyStruct = nextPushStructure(obs, myFaction);
        boolean alliesHaveWaveNearStruct = nextEnemyStruct != null && hasAlliedMinionNear(obs, nextEnemyStruct.pos(), 16.0);
        if (nextEnemyStruct != null
                && ((aliveEnemies <= 1 && minEnemyRespawn >= PUSH_MIN_ENEMY_RESPAWN_TICKS)
                    || (alliesHaveWaveNearStruct && aliveEnemies == 0))) {
            Directive dir = nextEnemyStruct.isCrystal() ? Directive.PUSH_CRYSTAL : Directive.PUSH_TOWER;
            return new Plan(dir, nextEnemyStruct.pos(), "win_fight_push");
        }

        // 4. Rift Crab contest: alive & (outer tower healthy under <=1 enemy pressure OR stalemate >=10min OR lane wave far & HP >50%).
        AiObservation.CampView liveCrab = findLiveRiftCrab(obs);
        boolean stalemate = obs.arena().matchElapsedTicks() >= STALEMATE_TICKS;
        if (liveCrab != null) {
            boolean shouldLeaveLaneDefender = isDesignatedLaneAnchor(obs, seat) && isOwnOuterTowerPressured(obs, myFaction);
            if (!shouldLeaveLaneDefender && (self.hpRatio() >= 0.45f || stalemate)) {
                return new Plan(Directive.CONTEST_CRAB, liveCrab.pos(), stalemate ? "stalemate_crab" : "contest_crab");
            }
        }

        // 5. Critical HP/mana safety (never recall just to buy attributes!).
        if (self.hpRatio() < 0.34f && !self.inOwnFountain()) {
            recoveringToFountain = true;
            return new Plan(Directive.RECALL_SAFETY, obs.arena().ownFountain(), "critical_hp_retreat");
        }

        // 6. Opportunistic wing camp clear: ONLY at Lv.>=3 when mid has no visible enemy pressure,
        // no ally is fighting injured nearby, and heavy camps (jade_beast/heavy_walker) require Lv.>=5.
        // Prevents Lv.1-2 roamers from abandoning mid lane XP and getting beaten up by heavy monsters!
        if (!isDesignatedLaneAnchor(obs, seat)
                && self.level() >= 3
                && self.hpRatio() >= 0.65f
                && obs.visibleEnemies().isEmpty()
                && !anyAllyInjuredInLane(obs)) {
            AiObservation.CampView wingCamp = findSafeWingCamp(obs);
            if (wingCamp != null && wingCamp.pos().distanceToSqr(self.pos()) <= 900.0) {
                return new Plan(Directive.CLEAR_WING_CAMP, wingCamp.pos(), "elastic_wing_farm");
            }
        }

        // 7. Goal Staging (anti-trickle-in): if walking out alone while >=2 enemies are alive and
        // an ally is 6-22 blocks behind us heading out, briefly sync up near our lane anchor instead of feeding 1v3!
        Vec3 stagingPoint = computeGoalStagingPoint(obs, myFaction);
        if (stagingPoint != null) {
            return new Plan(Directive.SCREEN_ALLY, stagingPoint, "goal_staging_regroup");
        }

        // 8. Default: actively farm active enemy lane wave or push with allied wave toward next structure!
        Vec3 laneFront = laneFrontPosition(obs, nextEnemyStruct);
        return new Plan(Directive.HOLD_MID_LANE, laneFront, nextEnemyStruct != null ? "lane_pressure" : "push_crystal");
    }

    /**
     * Support & Tank minion last-hit yielding ("让刀"):
     * returns true when a support/vanguard should pause hitting a low-HP minion so a nearby allied
     * carry gets the last-hit gold, while still securing the kill if the minion is about to be lost.
     */
    public static boolean shouldYieldMinionLastHit(AiObservation obs, AiObservation.ObjectiveView enemyMinion) {
        if (obs == null || enemyMinion == null || !enemyMinion.isMinion()) return false;
        AiHeroPool.Role myRole = obs.self().role();
        if (myRole != AiHeroPool.Role.SUPPORT && myRole != AiHeroPool.Role.VANGUARD) return false;
        float hpRatio = enemyMinion.hpRatio();
        // Help soften healthy minions (>35% HP); secure imminent missed CS (<12% HP).
        if (hpRatio > 0.35f || hpRatio < 0.12f) return false;
        // Yield if an allied carry (marksman/mage/assassin/bruiser) is alive within 9 blocks of the minion.
        for (var ally : obs.allies()) {
            if (!ally.alive()) continue;
            if (ally.role().isDamageCarry() && ally.pos().distanceToSqr(enemyMinion.pos()) <= 81.0) {
                return true;
            }
        }
        return false;
    }

    /**
     * Updates latched fountain recovery state:
     * - Latches ON when critically low, or when already near/inside own fountain in poor condition.
     * - Releases ONLY once topped up (>=88% HP and >=72% mana), or if own crystal is about to fall and HP >= 45%.
     */
    private void updateRecoveryLatch(AiObservation obs, Faction myFaction) {
        var self = obs.self();
        if (!self.alive()) {
            recoveringToFountain = false;
            return;
        }
        double distToFountain = self.pos().distanceTo(obs.arena().ownFountain());
        boolean crystalCriticalEmergency = isOwnCrystalImminentlyFalling(obs, myFaction);
        if (crystalCriticalEmergency && self.hpRatio() >= 0.45f) {
            recoveringToFountain = false;
            return;
        }

        if (recoveringToFountain) {
            boolean manaHealthy = self.maxMana() <= 1f || self.manaRatio() >= RECOVERY_EXIT_MANA;
            if (self.hpRatio() >= RECOVERY_EXIT_HP && manaHealthy) {
                recoveringToFountain = false;
            }
            return;
        }

        // Latch ON: inside the fountain healing pad and not yet recovered -> stay on the pad to top up fast!
        boolean onHealPad = distToFountain <= FOUNTAIN_HEAL_PAD_RADIUS;
        if ((onHealPad || self.inOwnFountain())
                && (self.hpRatio() < RECOVERY_EXIT_HP || (self.maxMana() > 1f && self.manaRatio() < 0.65f))) {
            recoveringToFountain = true;
            return;
        }
        // Latch ON: inside base area (<= 24b from fountain) and not battle-ready (<65% HP or <25% mana)
        // -> finish walking onto the fountain healing pad instead of U-turning out at low HP!
        // Kept at <= 24b so AIs defending outer tower at ~60% HP do NOT abandon the lane!
        if (distToFountain <= NEAR_FOUNTAIN_COMMIT_RADIUS
                && (self.hpRatio() < 0.65f || (self.maxMana() > 1f && self.manaRatio() < 0.25f))) {
            recoveringToFountain = true;
            return;
        }
        // Latch ON: critically low anywhere on map (when not in crystal-falling emergency).
        float criticalCut = self.role().isFrontline() ? 0.32f : 0.38f;
        if (self.hpRatio() < criticalCut && !crystalCriticalEmergency) {
            recoveringToFountain = true;
        }
    }

    private static boolean isOwnCrystalImminentlyFalling(AiObservation obs, Faction myFaction) {
        for (var obj : obs.objectives()) {
            if (obj.faction() == myFaction && obj.isCrystal() && obj.hpRatio() < 0.45f) {
                for (var e : obs.visibleEnemies()) {
                    if (e.pos().distanceToSqr(obj.pos()) <= 256.0) return true;
                }
            }
        }
        return false;
    }

    /**
     * Never recall solely for attribute shopping; channel recall when recovering from mid/far lane
     * (> 26 blocks from own fountain) and no visible enemy is dangerously close (<= 18 blocks)!
     */
    public static boolean shouldRecallNow(AiObservation obs, Plan plan) {
        if (obs == null || plan == null || obs.self().inOwnFountain()) return false;
        if (plan.directive() == Directive.DEFEND_BASE) return false;
        // Within 26 blocks of own fountain, walking straight onto the heal pad is faster than 6s recall.
        if (obs.self().pos().distanceTo(obs.arena().ownFountain()) <= 26.0) return false;
        // Allow safe recall as long as no visible enemy hero is within 18 blocks (don't block recall just because an enemy is 35b away!).
        for (var e : obs.visibleEnemies()) {
            if (e.pos().distanceToSqr(obs.self().pos()) <= 324.0) return false;
        }
        // If macro already latched RECALL_SAFETY (battered/OOM returning to base), recall immediately!
        if (plan.directive() == Directive.RECALL_SAFETY) return true;
        float hpCut = obs.self().role().isFrontline() ? 0.36f : 0.44f;
        if (obs.self().hpRatio() < hpCut) return true;
        boolean manaHero = "hanze".equals(obs.self().characterId())
                || "qingluo".equals(obs.self().characterId())
                || "tianxing".equals(obs.self().characterId());
        return manaHero && !obs.self().hasManaPill() && obs.self().manaRatio() < 0.14f && obs.self().hpRatio() < 0.80f;
    }

    private static AiObservation.ObjectiveView findThreatenedHighPriorityBase(AiObservation obs, Faction myFaction) {
        for (var obj : obs.objectives()) {
            if (obj.faction() != myFaction) continue;
            boolean highPriority = obj.isCrystal() || (obj.isTower() && obj.tier() >= 2);
            if (!highPriority) continue;
            // Threatened if damaged below 85% or any visible enemy hero/minion is within 14 blocks!
            if (obj.hpRatio() < 0.85f) {
                for (var e : obs.visibleEnemies()) {
                    if (e.pos().distanceToSqr(obj.pos()) <= 256.0) return obj;
                }
            }
            for (var e : obs.visibleEnemies()) {
                if (e.pos().distanceToSqr(obj.pos()) <= 196.0) return obj;
            }
            int enemyMinionsNear = 0;
            for (var m : obs.objectives()) {
                if (m.isMinion() && m.faction() != myFaction && m.pos().distanceToSqr(obj.pos()) <= 144.0) {
                    enemyMinionsNear++;
                }
            }
            if (enemyMinionsNear >= 2) return obj;
        }
        return null;
    }

    private static boolean isOwnOuterTowerPressured(AiObservation obs, Faction myFaction) {
        for (var obj : obs.objectives()) {
            if (obj.faction() == myFaction && obj.isTower() && obj.tier() == 1) {
                for (var e : obs.visibleEnemies()) {
                    if (e.pos().distanceToSqr(obj.pos()) <= 196.0) return true;
                }
            }
        }
        return false;
    }

    private static AiObservation.ObjectiveView nextPushStructure(AiObservation obs, Faction myFaction) {
        // Strict tower tier order: tier 1 -> tier 2 -> tier 3 -> crystal!
        return obs.objectives().stream()
                .filter(o -> o.faction() != myFaction && (o.isTower() || o.isCrystal()))
                .min(Comparator.comparingInt(o -> o.isCrystal() ? 99 : o.tier()))
                .orElse(null);
    }

    private static AiObservation.CampView findLiveRiftCrab(AiObservation obs) {
        for (var c : obs.camps()) {
            if (c.riftCrab() && c.alive()) return c;
        }
        return null;
    }

    private static AiObservation.CampView findSafeWingCamp(AiObservation obs) {
        int level = obs.self().level();
        AiObservation.CampView best = null;
        double bestDist = Double.POSITIVE_INFINITY;
        for (var c : obs.camps()) {
            if (!c.alive() || c.riftCrab()) continue;
            boolean heavy = "jade_beast".equals(c.typeId()) || "heavy_walker".equals(c.typeId());
            if (heavy && level < 5) continue;
            double d = c.pos().distanceToSqr(obs.self().pos());
            if (d < bestDist) {
                bestDist = d;
                best = c;
            }
        }
        return best;
    }

    private static boolean anyAllyInjuredInLane(AiObservation obs) {
        for (var ally : obs.allies()) {
            if (ally.alive() && ally.hpRatio() < 0.72f && ally.pos().distanceToSqr(obs.self().pos()) <= 1600.0) {
                return true;
            }
        }
        return false;
    }

    /**
     * Goal Staging (from Heroes of the Storm / Killzone 3 practice): when walking out from base
     * alone against >=2 visible enemies while an alive teammate is 7-22 blocks behind us heading out,
     * briefly hold/sync instead of trickling in 1v3!
     */
    private static Vec3 computeGoalStagingPoint(AiObservation obs, Faction myFaction) {
        if (obs.visibleEnemies().size() < 2) return null;
        var self = obs.self();
        Vec3 ownBase = obs.arena().ownFountain();
        double selfFromBase = self.pos().distanceTo(ownBase);
        // If any combat-ready ally is already beside or ahead of us (within 10b or farther from base), fight together!
        for (var ally : obs.allies()) {
            if (!ally.alive() || ally.hpRatio() < 0.35f) continue;
            if (ally.pos().distanceToSqr(self.pos()) <= 100.0 || ally.pos().distanceTo(ownBase) >= selfFromBase - 1.0) {
                return null;
            }
        }
        // Check if an alive, healthy ally is approaching from behind (closer to own base by 4..26 blocks).
        AiObservation.AllyHeroView trailingAlly = null;
        double bestDist = Double.POSITIVE_INFINITY;
        for (var ally : obs.allies()) {
            if (!ally.alive() || ally.hpRatio() < 0.55f) continue;
            double allyFromBase = ally.pos().distanceTo(ownBase);
            double d = ally.pos().distanceTo(self.pos());
            if (allyFromBase < selfFromBase - 4.0 && d >= 10.0 && d <= 26.0 && d < bestDist) {
                bestDist = d;
                trailingAlly = ally;
            }
        }
        if (trailingAlly == null) return null;
        return self.pos().lerp(trailingAlly.pos(), 0.40);
    }

    private static boolean isDesignatedLaneAnchor(AiObservation obs, MatchSeat seat) {
        // Marksman/Mage/Support anchor mid lane; Assassins/Bruisers take mobile wing/roam duty unless solo alive.
        var role = obs.self().role();
        if (role == AiHeroPool.Role.RANGED_DPS || role == AiHeroPool.Role.MAGE || role == AiHeroPool.Role.SUPPORT) {
            return true;
        }
        long aliveAllies = obs.allies().stream().filter(AiObservation.AllyHeroView::alive).count();
        return aliveAllies == 0;
    }

    private static boolean hasAlliedMinionNear(AiObservation obs, Vec3 point, double radius) {
        double r2 = radius * radius;
        for (var obj : obs.objectives()) {
            if (obj.isMinion() && obj.faction() == obs.self().faction() && obj.pos().distanceToSqr(point) <= r2) {
                return true;
            }
        }
        return false;
    }

    private static Vec3 laneFrontPosition(AiObservation obs, AiObservation.ObjectiveView targetStruct) {
        var self = obs.self();
        Vec3 ownFountain = obs.arena().ownFountain();
        boolean ranged = self.role().isRanged();

        // 1. Actively farm the frontmost visible ENEMY minion that is NOT inside an unescorted enemy tower!
        // Prevents AIs from ignoring active enemy waves or retreating between friendly towers with newly spawned minions.
        AiObservation.ObjectiveView bestEnemyMinion = null;
        double closestToHome = Double.POSITIVE_INFINITY;
        for (var obj : obs.objectives()) {
            if (!obj.isMinion() || obj.faction() == self.faction()) continue;
            if (isInsideUnescortedEnemyTower(obs, obj.pos())) continue;
            double dHome = obj.pos().distanceToSqr(ownFountain);
            if (dHome < closestToHome) {
                closestToHome = dHome;
                bestEnemyMinion = obj;
            }
        }
        if (bestEnemyMinion != null) {
            double standOff = ranged ? 8.0 : 2.0;
            Vec3 towardHome = ownFountain.subtract(bestEnemyMinion.pos()).multiply(1, 0, 1);
            if (towardHome.lengthSqr() > 1.0E-4) {
                return bestEnemyMinion.pos().add(towardHome.normalize().scale(standOff));
            }
            return bestEnemyMinion.pos();
        }

        // 2. If allied minions are tanking the next enemy tower/crystal, move cleanly into attack range to push it!
        if (targetStruct != null && hasAlliedMinionNear(obs, targetStruct.pos(), 11.5)) {
            double standOff = ranged ? 9.0 : 2.8;
            Vec3 towardHome = ownFountain.subtract(targetStruct.pos()).multiply(1, 0, 1);
            if (towardHome.lengthSqr() > 1.0E-4) {
                return targetStruct.pos().add(towardHome.normalize().scale(standOff));
            }
            return targetStruct.pos();
        }

        // 3. Otherwise escort the frontmost allied minion (closely: 1.8b melee / 4.5b ranged),
        // NEVER retreating behind the mid-lane contest point just because a fresh wave spawned at base!
        Vec3 midAnchor = midLaneAnchor(obs, targetStruct);
        AiObservation.ObjectiveView frontAllyMinion = null;
        double bestDistToTarget = Double.POSITIVE_INFINITY;
        for (var obj : obs.objectives()) {
            if (obj.isMinion() && obj.faction() == self.faction()) {
                double d = targetStruct == null
                        ? obj.pos().distanceToSqr(obs.arena().enemyCrystal())
                        : obj.pos().distanceToSqr(targetStruct.pos());
                if (d < bestDistToTarget) {
                    bestDistToTarget = d;
                    frontAllyMinion = obj;
                }
            }
        }
        if (frontAllyMinion != null) {
            // Only escort this allied wave if it has at least passed our own outer tower / mid anchor!
            if (frontAllyMinion.pos().distanceToSqr(ownFountain) >= midAnchor.distanceToSqr(ownFountain) * 0.72) {
                double behind = ranged ? 4.5 : 1.8;
                Vec3 towardHome = ownFountain.subtract(frontAllyMinion.pos()).multiply(1, 0, 1);
                if (towardHome.lengthSqr() > 1.0E-4) {
                    Vec3 escort = frontAllyMinion.pos().add(towardHome.normalize().scale(behind));
                    if (!isInsideUnescortedEnemyTower(obs, escort)) {
                        return escort;
                    }
                }
            }
        }
        return midAnchor;
    }

    private static Vec3 midLaneAnchor(AiObservation obs, AiObservation.ObjectiveView targetStruct) {
        // Compute the TRUE geometric lane contest point: midpoint between our frontmost living tower/crystal
        // and the enemy's frontmost living tower/crystal! Never blindly pick wps[size/2] (which can be ownTower1!).
        Faction myFaction = obs.self().faction();
        AiObservation.ObjectiveView ownFront = obs.objectives().stream()
                .filter(o -> o.faction() == myFaction && (o.isTower() || o.isCrystal()))
                .min(Comparator.comparingInt(o -> o.isCrystal() ? 99 : o.tier()))
                .orElse(null);
        Vec3 ownAnchor = ownFront != null ? ownFront.pos() : obs.arena().ownCrystal();
        Vec3 enemyAnchor = targetStruct != null ? targetStruct.pos() : obs.arena().enemyCrystal();
        Vec3 mid = ownAnchor.lerp(enemyAnchor, 0.50);
        // If mid happens to fall inside an unescorted enemy tower ring (e.g. very short lane), step safely outside it.
        if (isInsideUnescortedEnemyTower(obs, mid)) {
            Vec3 towardHome = obs.arena().ownFountain().subtract(mid).multiply(1, 0, 1);
            if (towardHome.lengthSqr() > 1.0E-4) {
                mid = mid.add(towardHome.normalize().scale(6.0));
            }
        }
        return mid;
    }

    private static boolean isInsideUnescortedEnemyTower(AiObservation obs, Vec3 point) {
        for (var obj : obs.objectives()) {
            if (!obj.isTower() || obj.faction() == obs.self().faction()) continue;
            double r = (obj.towerRange() > 0 ? obj.towerRange() : 10.5) + 0.5;
            if (point.distanceToSqr(obj.pos()) <= r * r && !hasAlliedMinionNear(obs, obj.pos(), r)) {
                return true;
            }
        }
        return false;
    }

    private static float averageAliveTeamHp(AiObservation obs) {
        float sum = obs.self().alive() ? obs.self().hpRatio() : 0f;
        int count = obs.self().alive() ? 1 : 0;
        for (var a : obs.allies()) {
            if (a.alive()) {
                sum += a.hpRatio();
                count++;
            }
        }
        return count == 0 ? 0f : sum / count;
    }
}
