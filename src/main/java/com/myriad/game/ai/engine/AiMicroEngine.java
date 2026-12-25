package com.myriad.game.ai.engine;

import com.myriad.game.ai.AiHeroPool;
import java.util.Collection;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/**
 * Universal encounter micro engine: role-appropriate spacing, target selection with inertia,
 * equal-weight human/AI ally protection, 1.0-1.5s stance hysteresis, and tower-dive safety gates.
 */
public final class AiMicroEngine {
    public enum Stance {
        ENGAGE,
        POKE,
        PEEL_ALLY,
        RETREAT,
        PURSUE_LAST_KNOWN
    }

    public record Decision(
            Stance stance,
            UUID focusEnemyId,
            UUID protectAllyId,
            Vec3 moveGoal,
            Vec3 aimPoint,
            Vec3 aimVelocity,
            boolean allowTowerDive,
            boolean blindCastOpportunity) {}

    /** Stance hysteresis: hold chosen attack/retreat intent for 20-30 ticks (1.0-1.5s). */
    public static final int STANCE_HYSTERESIS_TICKS = 24;

    private Stance currentStance = Stance.POKE;
    private long stanceLockedUntilTick = Long.MIN_VALUE;
    private UUID currentTargetId;

    public void reset() {
        currentStance = Stance.POKE;
        stanceLockedUntilTick = Long.MIN_VALUE;
        currentTargetId = null;
    }

    /**
     * Evaluates teammate protection priority strictly by role value and danger urgency.
     * Deliberately has ZERO knowledge of whether the ally is human or AI, guaranteeing identical
     * protection behavior when swapping human/AI identity.
     */
    public static double allyProtectionPriority(AiObservation.AllyHeroView ally, Collection<AiReactionBuffer.TrackedEnemy> enemies) {
        if (ally == null || !ally.alive()) return 0.0;
        double missingHp = 1.0 - ally.hpRatio();
        double effectiveHp = (ally.health() + ally.shield()) / Math.max(1.0, ally.maxHealth());
        double closestThreat = Double.POSITIVE_INFINITY;
        int nearbyThreats = 0;
        for (var e : enemies) {
            if (!e.isCurrentlyVisible()) continue;
            double d = e.lastKnownPos.distanceTo(ally.pos());
            if (d < closestThreat) closestThreat = d;
            if (d <= 9.0) nearbyThreats++;
        }
        if (nearbyThreats == 0 && effectiveHp > 0.55) return 0.0;
        double roleValue = switch (ally.role()) {
            case RANGED_DPS, MAGE -> 1.35;
            case SUPPORT -> 1.15;
            case ASSASSIN -> 1.10;
            case BRUISER, VANGUARD -> 0.95;
        };
        double urgency = (missingHp * 2.4)
                + (effectiveHp < 0.35 ? 1.8 : 0.0)
                + (ally.crowdControlled() ? 1.1 : 0.0)
                + (nearbyThreats * 0.75)
                + (closestThreat < 5.0 ? 1.0 : 0.0);
        return roleValue * urgency;
    }

    /**
     * Evaluates encounter micro using ONLY delayed/legally available observation & tracked enemy memory.
     */
    public Decision evaluate(AiObservation obs, AiReactionBuffer memory, Vec3 macroGoal, long now) {
        if (obs == null || !obs.self().alive()) {
            return new Decision(Stance.RETREAT, null, null, macroGoal, null, Vec3.ZERO, false, false);
        }
        var self = obs.self();
        var enemies = memory.trackedEnemies();

        // 1. Check critical ally needing peel (equal human/AI priority).
        AiObservation.AllyHeroView urgentAlly = null;
        double bestAllyScore = 1.75; // threshold for actively turning to peel
        for (var ally : obs.allies()) {
            if (!ally.alive() || ally.pos().distanceToSqr(self.pos()) > 256.0) continue;
            double score = allyProtectionPriority(ally, enemies);
            if (score > bestAllyScore) {
                bestAllyScore = score;
                urgentAlly = ally;
            }
        }

        // 2. Select best enemy target with inertia (only switch for execute, peel, exposed carry, or loss).
        AiReactionBuffer.TrackedEnemy bestVisible = null;
        double bestTargetScore = Double.NEGATIVE_INFINITY;
        AiReactionBuffer.TrackedEnemy bestLost = null;
        int nearbyVisibleEnemies = 0;

        for (var e : enemies) {
            if (e.isCurrentlyVisible()) {
                double dist = e.lastKnownPos.distanceTo(self.pos());
                if (dist <= 22.0) nearbyVisibleEnemies++;
                if (dist > 28.0) continue;
                double score = scoreEnemyTarget(self, e, urgentAlly, dist);
                if (score > bestTargetScore) {
                    bestTargetScore = score;
                    bestVisible = e;
                }
            } else if (!memory.shouldStopLossPursuit(obs, e)) {
                if (bestLost == null || e.lastObservedTick > bestLost.lastObservedTick) {
                    bestLost = e;
                }
            }
        }

        // 3. Determine desired stance with 1.0-1.5s hysteresis (interruptible by lethal threat or execute).
        boolean underEnemyTowerWithoutMinions = isInEnemyTowerDanger(obs, self.pos());
        boolean selfCritical = shouldRetreat(obs, nearbyVisibleEnemies, underEnemyTowerWithoutMinions);
        boolean urgentInterrupt = selfCritical
                || underEnemyTowerWithoutMinions
                || (urgentAlly != null && urgentAlly.hpRatio() < 0.35f)
                || (bestVisible != null && bestVisible.lastKnownHp / Math.max(1f, bestVisible.lastKnownMaxHp) < 0.22f);

        Stance desired;
        if (selfCritical) {
            desired = Stance.RETREAT;
        } else if (urgentAlly != null && bestVisible != null) {
            desired = Stance.PEEL_ALLY;
        } else if (bestVisible != null) {
            boolean safeDive = canSafelyDiveTower(obs, bestVisible);
            if (isPointInsideEnemyTower(obs, bestVisible.lastKnownPos) && !safeDive) {
                desired = Stance.POKE;
            } else {
                desired = self.role().isRanged() ? Stance.POKE : Stance.ENGAGE;
            }
        } else if (bestLost != null) {
            desired = Stance.PURSUE_LAST_KNOWN;
        } else {
            desired = Stance.POKE;
        }

        if (desired != currentStance && (now >= stanceLockedUntilTick || urgentInterrupt)) {
            currentStance = desired;
            stanceLockedUntilTick = now + STANCE_HYSTERESIS_TICKS;
        }

        // 4. Compute role-specific move goal and aim point.
        if (currentStance == Stance.RETREAT) {
            Vec3 retreatGoal = obs.arena().ownFountain();
            if (bestVisible != null) {
                // Retreat away from threat toward own base while optionally aiming back to slow/peel.
                Vec3 away = self.pos().subtract(bestVisible.lastKnownPos).multiply(1, 0, 1);
                if (away.lengthSqr() > 1.0E-4) {
                    retreatGoal = self.pos().add(away.normalize().scale(7.0)).lerp(obs.arena().ownFountain(), 0.55);
                }
            }
            return new Decision(Stance.RETREAT, bestVisible == null ? null : bestVisible.id,
                    null, retreatGoal, bestVisible == null ? null : bestVisible.lastKnownPos.add(0, 1.0, 0),
                    bestVisible == null ? Vec3.ZERO : bestVisible.lastKnownVel, false, false);
        }

        if (bestVisible != null) {
            currentTargetId = bestVisible.id;
            boolean allowDive = canSafelyDiveTower(obs, bestVisible);
            Vec3 moveGoal = computeCombatPosition(obs, self, bestVisible, urgentAlly, macroGoal);
            return new Decision(currentStance, bestVisible.id,
                    urgentAlly == null ? null : urgentAlly.id(),
                    moveGoal, bestVisible.lastKnownPos.add(0, 1.0, 0),
                    bestVisible.lastKnownVel, allowDive, false);
        }

        if (currentStance == Stance.PURSUE_LAST_KNOWN && bestLost != null) {
            currentTargetId = bestLost.id;
            long lostFor = bestLost.ticksSinceLost(now);
            boolean blindWindow = !bestLost.blindCastUsed
                    && lostFor <= memory.profile().brushBlindCastWindowTicks()
                    && (bestLost.vanishReason == AiReactionBuffer.VanishReason.BRUSH_OR_CORNER
                        || (bestLost.vanishReason == AiReactionBuffer.VanishReason.STEALTH && lostFor <= 20L));
            Vec3 predicted = bestLost.extrapolatedPos(now, 15);
            // Ranged heroes avoid face-checking brushes directly; hold safe distance (~6b).
            Vec3 moveGoal = self.role().isRanged()
                    ? keepDistance(self.pos(), bestLost.lastKnownPos, 6.5)
                    : bestLost.lastKnownPos;
            return new Decision(Stance.PURSUE_LAST_KNOWN, bestLost.id, null,
                    moveGoal, predicted.add(0, 1.0, 0), Vec3.ZERO, false, blindWindow);
        }

        currentTargetId = null;
        return new Decision(Stance.POKE, null, urgentAlly == null ? null : urgentAlly.id(),
                macroGoal != null ? macroGoal : obs.arena().enemyCrystal(), null, Vec3.ZERO, false, false);
    }

    private double scoreEnemyTarget(
            AiObservation.SelfState self,
            AiReactionBuffer.TrackedEnemy e,
            AiObservation.AllyHeroView urgentAlly,
            double dist) {
        double hpRatio = e.lastKnownHp / Math.max(1f, e.lastKnownMaxHp);
        double score = 10.0 - dist * 0.45;
        // Inertia bonus for current target (avoids erratic switching).
        if (e.id.equals(currentTargetId)) score += 2.2;
        // Execute opportunity bonus.
        if (hpRatio <= 0.28) score += 5.0 * (1.0 - hpRatio);
        // Follow up on crowd-controlled enemy!
        if (e.crowdControlled && dist <= 16.0) score += 3.8;
        // Peel enemy threatening endangered ally.
        if (urgentAlly != null && e.lastKnownPos.distanceToSqr(urgentAlly.pos()) <= 64.0) {
            score += 5.5;
        }
        // Ranged heroes prioritize nearest threat and avoid walking past frontline.
        if (self.role().isRanged() && dist < 6.0) score += 2.5;
        return score;
    }

    private static boolean shouldRetreat(AiObservation obs, int nearbyEnemies, boolean towerDanger) {
        var self = obs.self();
        if (towerDanger) return true;
        float hp = self.hpRatio();
        float cut = self.role().isFrontline() ? 0.27f : 0.33f;
        if (hp < cut && self.shield() < self.maxHealth() * 0.12f) return true;
        int nearbyAllies = 0;
        for (var ally : obs.allies()) {
            if (ally.alive() && ally.pos().distanceToSqr(self.pos()) <= 225.0) nearbyAllies++;
        }
        if (nearbyEnemies >= nearbyAllies + 2 && hp < 0.55f) return true;
        return false;
    }

    private static Vec3 computeCombatPosition(
            AiObservation obs,
            AiObservation.SelfState self,
            AiReactionBuffer.TrackedEnemy target,
            AiObservation.AllyHeroView urgentAlly,
            Vec3 fallback) {
        Vec3 ePos = target.lastKnownPos;
        if (urgentAlly != null && (self.role() == AiHeroPool.Role.SUPPORT || self.role().isFrontline())) {
            // Stand between endangered ally and threat to peel/body-block.
            return urgentAlly.pos().lerp(ePos, self.role().isFrontline() ? 0.55 : 0.25);
        }
        return switch (self.role()) {
            case RANGED_DPS -> keepDistance(self.pos(), ePos, 11.5);
            case MAGE -> keepDistance(self.pos(), ePos, 10.0);
            case SUPPORT -> {
                // Anchor near healthiest nearby carry, keeping safe spacing from threat.
                Vec3 anchor = obs.allies().stream()
                        .filter(AiObservation.AllyHeroView::alive)
                        .filter(a -> a.pos().distanceToSqr(self.pos()) <= 256.0)
                        .findFirst()
                        .map(AiObservation.AllyHeroView::pos)
                        .orElse(self.pos());
                yield anchor.lerp(obs.arena().ownFountain(), 0.2);
            }
            case ASSASSIN -> {
                // Approach aggressively when enemy is CC'd or low; otherwise hold skirmish edge.
                double desiredRange = (target.crowdControlled || target.lastKnownHp / Math.max(1f, target.lastKnownMaxHp) < 0.55f)
                        ? 2.2 : 5.5;
                yield keepDistance(self.pos(), ePos, desiredRange);
            }
            case VANGUARD, BRUISER -> keepDistance(self.pos(), ePos, 2.5);
        };
    }

    private static Vec3 keepDistance(Vec3 selfPos, Vec3 targetPos, double idealRange) {
        Vec3 delta = selfPos.subtract(targetPos).multiply(1, 0, 1);
        double dist = delta.length();
        if (dist < 1.0E-4) return selfPos;
        return targetPos.add(delta.scale(idealRange / dist));
    }

    public static boolean isInEnemyTowerDanger(AiObservation obs, Vec3 pos) {
        for (var obj : obs.objectives()) {
            if (!obj.isTower() || obj.faction() == obs.self().faction()) continue;
            double r = obj.towerRange() > 0 ? obj.towerRange() : 10.5;
            if (pos.distanceToSqr(obj.pos()) > r * r) continue;
            // Locked directly onto us -> immediate danger!
            if (obs.self().playerId().equals(obj.towerLockTarget())) return true;
            // Inside tower range without allied minions tanking -> danger!
            if (!hasAlliedMinionUnderTower(obs, obj)) return true;
        }
        return false;
    }

    private static boolean isPointInsideEnemyTower(AiObservation obs, Vec3 point) {
        for (var obj : obs.objectives()) {
            if (!obj.isTower() || obj.faction() == obs.self().faction()) continue;
            double r = obj.towerRange() > 0 ? obj.towerRange() : 10.5;
            if (point.distanceToSqr(obj.pos()) <= r * r) return true;
        }
        return false;
    }

    private static boolean canSafelyDiveTower(AiObservation obs, AiReactionBuffer.TrackedEnemy target) {
        if (!isPointInsideEnemyTower(obs, target.lastKnownPos)) return true;
        for (var obj : obs.objectives()) {
            if (!obj.isTower() || obj.faction() == obs.self().faction()) continue;
            double r = obj.towerRange() > 0 ? obj.towerRange() : 10.5;
            if (target.lastKnownPos.distanceToSqr(obj.pos()) > r * r) continue;
            boolean hasMinions = hasAlliedMinionUnderTower(obs, obj);
            boolean lethal = target.lastKnownHp / Math.max(1f, target.lastKnownMaxHp) < 0.20f;
            return (hasMinions && obs.self().hpRatio() > 0.55f) || (lethal && obs.self().hpRatio() > 0.65f);
        }
        return true;
    }

    private static boolean hasAlliedMinionUnderTower(AiObservation obs, AiObservation.ObjectiveView tower) {
        double r = tower.towerRange() > 0 ? tower.towerRange() : 10.5;
        for (var m : obs.objectives()) {
            if (m.isMinion() && m.faction() == obs.self().faction()
                    && m.pos().distanceToSqr(tower.pos()) <= r * r) {
                return true;
            }
        }
        return false;
    }
}
