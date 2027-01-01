package com.myriad.game.ai.engine;

import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.ai.tactics.AiHardTrade;
import com.myriad.game.ai.tactics.AiTeamCoordinator;
import java.util.Collection;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/**
 * Per-seat decisions from delayed observations and the current team call. Commit to a target while
 * the exchange is productive, but break off for a tower lock, an unfavorable trade or a rescue.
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
            boolean blindCastOpportunity,
            boolean protectConcealment) {
        public Decision(Stance stance, UUID focusEnemyId, UUID protectAllyId, Vec3 moveGoal,
                Vec3 aimPoint, Vec3 aimVelocity, boolean allowTowerDive, boolean blindCastOpportunity) {
            this(stance, focusEnemyId, protectAllyId, moveGoal, aimPoint, aimVelocity, allowTowerDive,
                    blindCastOpportunity, false);
        }
    }

    /** Hold an intent briefly unless the exchange changes substantially. */
    public static final int STANCE_HYSTERESIS_TICKS = 18;

    private Stance currentStance = Stance.POKE;
    private long stanceLockedUntilTick = -1L;
    private final AiCombatFootwork footwork = new AiCombatFootwork();
    private final AiRetreatStep escape = new AiRetreatStep();
    private UUID currentTargetId;
    // Lost contact ends aim commitment. It does not buy a fresh chase against the same kiter.
    private UUID pursuitTargetId;
    private UUID protectedAllyId;
    private long coverStarted = Long.MIN_VALUE;
    private long targetSince;
    private long lastProgress;
    private double bestDistance;
    private UUID abandonedTarget;
    private long reconsiderAt;

    // Keep individual health drops for one second. A burst must not disappear at a timer boundary.
    private final float[] damage = new float[20];
    private long lastHealthTick = -1L;
    private float lastHp;
    private float recentHpLoss;
    float recentHpLoss() { return recentHpLoss; }

    public void reset() {
        currentStance = Stance.POKE;
        stanceLockedUntilTick = -1L;
        currentTargetId = pursuitTargetId = null;
        protectedAllyId = null;
        coverStarted = Long.MIN_VALUE;
        abandonedTarget = null;
        footwork.reset();
        escape.reset();
        lastHealthTick = -1L;
        recentHpLoss = 0;
        java.util.Arrays.fill(damage, 0);
    }

    /**
     * Evaluates teammate protection priority strictly by role value and danger urgency.
     * Zero distinction between human and AI identity.
     */
    public static double allyProtectionPriority(
            AiObservation.AllyHeroView ally, Collection<AiReactionBuffer.TrackedEnemy> enemies) {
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
        // Missing health by itself calls for healing. Do not fan out to intercept a nonexistent attacker.
        if (nearbyThreats == 0 && (closestThreat > 14.0 || effectiveHp > 0.55)) return 0.0;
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

    public Decision evaluate(AiObservation obs, AiReactionBuffer memory, Vec3 macroGoal, long now) {
        return evaluate(obs, memory, macroGoal, false, AiTeamCoordinator.TeamPlan.EMPTY, now);
    }

    public Decision evaluate(
            AiObservation obs,
            AiReactionBuffer memory,
            Vec3 macroGoal,
            boolean recoveringToFountain,
            long now) {
        return evaluate(obs, memory, macroGoal, recoveringToFountain, AiTeamCoordinator.TeamPlan.EMPTY, now);
    }

    public Decision evaluate(
            AiObservation obs,
            AiReactionBuffer memory,
            Vec3 macroGoal,
            boolean recoveringToFountain,
            AiTeamCoordinator.TeamPlan teamPlan,
            long now) {
        return evaluate(obs, memory, macroGoal, recoveringToFountain, false, teamPlan, now);
    }

    public Decision evaluate(
            AiObservation obs,
            AiReactionBuffer memory,
            Vec3 macroGoal,
            boolean recoveringToFountain,
            boolean dedicatedPveTask,
            AiTeamCoordinator.TeamPlan teamPlan,
            long now) {
        return evaluate(obs, memory, macroGoal, recoveringToFountain, dedicatedPveTask, false, teamPlan, now);
    }

    public Decision evaluate(
            AiObservation obs,
            AiReactionBuffer memory,
            Vec3 macroGoal,
            boolean recoveringToFountain,
            boolean dedicatedPveTask,
            boolean defendingBase,
            AiTeamCoordinator.TeamPlan teamPlan,
            long now) {
        return evaluate(obs, memory, macroGoal, recoveringToFountain, dedicatedPveTask, defendingBase,
                false, teamPlan, now);
    }

    public Decision evaluate(
            AiObservation obs,
            AiReactionBuffer memory,
            Vec3 macroGoal,
            boolean recoveringToFountain,
            boolean dedicatedPveTask,
            boolean defendingBase,
            boolean disengage,
            AiTeamCoordinator.TeamPlan teamPlan,
            long now) {
        if (obs == null || !obs.self().alive()) {
            return new Decision(Stance.RETREAT, null, null, macroGoal, null, Vec3.ZERO, false, false);
        }
        var self = obs.self();
        AiDifficulty diff = memory.difficulty();
        updateRecentBurstWindow(self.hpRatio(), now);
        var enemies = memory.trackedEnemies();
        AiTeamCoordinator.TeamPlan plan = teamPlan == null ? AiTeamCoordinator.TeamPlan.EMPTY : teamPlan;

        // A withdrawal is still the destination. Buy time for a pinned teammate,
        // then resume the same order as soon as the control or the opportunity ends.
        if ((disengage || recoveringToFountain) && !(recoveringToFountain && "huzuo".equals(self.characterId()))
                && !defendingBase && plan.call() != AiTeamCoordinator.PlayCall.DEFEND_BASE && diff != AiDifficulty.EASY) {
            Decision cover = coverWithdrawal(obs, enemies, plan, diff, now);
            if (cover != null) return cover;
        }

        // Hard recovery latch: walk ALL THE WAY onto the 6-block fountain healing pad (dist <= 3.5b).
        if (recoveringToFountain) {
            currentTargetId = pursuitTargetId = null;
            currentStance = Stance.RETREAT;
            stanceLockedUntilTick = now + STANCE_HYSTERESIS_TICKS;
            AiReactionBuffer.TrackedEnemy nearestPursuer = findNearestVisibleEnemy(self.pos(), enemies, 18.0);
            Vec3 fountainCenter = obs.arena().ownFountain();
            Vec3 goal = self.pos().distanceToSqr(fountainCenter) <= 12.25 ? self.pos() : fountainCenter;
            goal = escape.choose(obs, goal, diff, now, !defendingBase
                    && plan.call() != AiTeamCoordinator.PlayCall.DEFEND_BASE, true);
            if (!obs.visibleHazards().isEmpty()) goal = footwork.evade(obs, diff, goal, now);
            if (escape.quiet()) return quietRetreat(goal);
            return new Decision(Stance.RETREAT, nearestPursuer == null ? null : nearestPursuer.id,
                    null, goal,
                    nearestPursuer == null ? null : nearestPursuer.lastKnownPos.add(0, 1.0, 0),
                    nearestPursuer == null ? Vec3.ZERO : nearestPursuer.lastKnownVel,
                    false, false);
        }

        // Hard base-emergency override: when own Crystal/base is under attack and we are far away (> 36b),
        // NEVER get distracted chasing enemies in the enemy jungle! Sprint straight home / open recall window!
        // A defended high-ground wave can spare exactly one farmer. Do not
        // silently turn its movement back toward the very tower it just left.
        boolean released = dedicatedPveTask && self.playerId().equals(plan.junglerId())
                && "covered_defense".equals(plan.focusReason());
        boolean baseEmergency = defendingBase || !released && plan.call() == AiTeamCoordinator.PlayCall.DEFEND_BASE;
        Vec3 ownCrystal = obs.arena().ownCrystal() != null ? obs.arena().ownCrystal() : obs.arena().ownFountain();
        if (baseEmergency && !defendingBase && plan.primaryObjective() != null) {
            // The team call may arrive before this seat's next macro update.
            macroGoal = plan.primaryObjective();
        }
        if (baseEmergency && ownCrystal != null && self.pos().distanceToSqr(ownCrystal) > 36.0 * 36.0) {
            escape.reset();
            currentTargetId = pursuitTargetId = null;
            currentStance = Stance.RETREAT;
            stanceLockedUntilTick = now + STANCE_HYSTERESIS_TICKS;
            AiReactionBuffer.TrackedEnemy closeBlocker = findNearestVisibleEnemy(self.pos(), enemies, 8.5);
            // A fresh defense plan identifies the attacked crystal or high-ground tower.
            // A team call alone must never reuse this seat's previous camp or attack goal.
            Vec3 homeGoal = defendingBase ? macroGoal : plan.primaryObjective();
            if (!obs.visibleHazards().isEmpty()) homeGoal = footwork.evade(obs, diff, homeGoal, now);
            return new Decision(Stance.RETREAT, closeBlocker == null ? null : closeBlocker.id,
                    null, homeGoal != null ? homeGoal : ownCrystal,
                    closeBlocker == null ? null : closeBlocker.lastKnownPos.add(0, 1.0, 0),
                    closeBlocker == null ? Vec3.ZERO : closeBlocker.lastKnownVel,
                    false, false);
        }

        // 1. Check critical ally needing peel (equal human/AI priority).
        AiObservation.AllyHeroView urgentAlly = null;
        double bestAllyScore = 1.75;
        for (var ally : obs.allies()) {
            if (!ally.alive() || ally.pos().distanceToSqr(self.pos()) > 256.0) continue;
            // A healthy frontline making contact is an opening, not a backline rescue.
            if (!ally.crowdControlled() && ally.role().isFrontline() && ally.hpRatio() > 0.55f
                    && self.role() != AiHeroPool.Role.SUPPORT) continue;
            double score = allyProtectionPriority(ally, enemies);
            if (score > 0 && ally.id().equals(protectedAllyId)) score += 0.65;
            if (score > bestAllyScore) {
                bestAllyScore = score;
                urgentAlly = ally;
            }
        }
        protectedAllyId = urgentAlly == null ? null : urgentAlly.id();

        // 2. Detect active unescorted enemy lane wave nearby so AIs NEVER abandon dying wave gold/XP
        // to chase a healthy enemy hero 25-44 blocks off to the side!
        AiObservation.ObjectiveView activeWaveMinion = findActiveWaveMinion(obs);

        boolean siege = !dedicatedPveTask && !baseEmergency
                && AiTerritorySafety.isEscortedSiegeGoal(obs, macroGoal);
        boolean stayWithTeam = plan.call() == AiTeamCoordinator.PlayCall.REGROUP_STAGING;
        // The macro directive can restrict pursuit, but never hides nearby threats from retreat logic.
        AiReactionBuffer.TrackedEnemy bestVisible = null;
        double bestTargetScore = Double.NEGATIVE_INFINITY;
        AiReactionBuffer.TrackedEnemy bestLost = null;
        int nearbyVisibleEnemies = 0;
        double enemyHpSum = 0.0;
        AiReactionBuffer.TrackedEnemy nearestEnemy = null;
        double nearestEnemyDist = Double.POSITIVE_INFINITY;
        double engageScanRange = dedicatedPveTask ? 13.0 : (diff == AiDifficulty.HARD ? 38.0 : 34.0);
        double waveEngagementCap = self.role().isRanged() ? AiDefense.tradeRange(self) : 9.5;

        for (var e : enemies) {
            if (e.isCurrentlyVisible()) {
                double dist = e.lastKnownPos.distanceTo(self.pos());
                if (dist <= 22.0 && (e.hasLineOfSight || dist <= 7.0)) {
                    if (dist < nearestEnemyDist) {
                        nearestEnemy = e;
                        nearestEnemyDist = dist;
                    }
                    nearbyVisibleEnemies++;
                    enemyHpSum += effectiveRatio(e);
                }
                if (dist > engageScanRange) continue;
                boolean urgentPeel = urgentAlly != null && e.lastKnownPos.distanceToSqr(urgentAlly.pos()) <= 100.0;
                boolean immediateTrade = e.hasLineOfSight && dist <= (self.role().isRanged() ? AiDefense.tradeRange(self) : 6.5);
                boolean defensiveShot = baseEmergency && e.hasLineOfSight && self.role().isRanged()
                        && dist <= Math.max(self.counterReach(), AiDefense.tradeRange(self));
                if (baseEmergency && !defensiveShot && dist > 9.0 && ownCrystal != null && macroGoal != null
                        && e.lastKnownPos.distanceToSqr(macroGoal) > 18.0 * 18.0
                        && e.lastKnownPos.distanceToSqr(ownCrystal) > 18.0 * 18.0) continue;
                if (stayWithTeam && !urgentPeel && !immediateTrade) continue;
                if (siege && !urgentPeel && (!immediateTrade
                        || (dist > 6.5 && effectiveRatio(e) > 0.30f))) continue;
                double bow = diff == AiDifficulty.HARD ? AiHardTrade.bowRange(obs, e) : 0;
                boolean shot = bow > 0 && dist <= bow && !siege && !dedicatedPveTask && !baseEmergency && !stayWithTeam;
                if (!urgentPeel && !defensiveShot && !shot && shouldBreakPursuit(self, e, dist, diff, now)) continue;
                // HARD TERRITORY GUARD: NEVER chase enemies into enemy fountain / behind enemy crystal!
                if (AiTerritorySafety.isInEnemyFountainZone(obs, e.lastKnownPos, 0.5)) {
                    continue;
                }
                // HARD FRONT-TOWER LINE GUARD: NEVER cross behind an alive enemy front tower to chase enemies!
                // Ranged heroes may poke a visible enemy just behind the tower ONLY if already within shoot range!
                if (AiTerritorySafety.isBehindFrontEnemyTower(obs, e.lastKnownPos, AiTerritorySafety.BEHIND_FRONT_TOWER_MARGIN)) {
                    if (!self.role().isRanged() || !e.hasLineOfSight || dist > AiDefense.tradeRange(self)) {
                        continue;
                    }
                }
                // When committed to clearing a wing camp, ignore distant / wall-occluded mid-lane skirmishers
                // while still reacting instantly to genuine close-range invaders (<= 13b with LOS or <= 8.5b)!
                if (dedicatedPveTask && !e.hasLineOfSight && dist > 8.5) {
                    continue;
                }
                // Wave-first laning discipline: if an active enemy minion wave is dying right near us,
                // DO NOT abandon the wave to chase a healthy enemy off-lane OR behind a wall/hill!
                if (activeWaveMinion != null) {
                    float eHpRatio = effectiveRatio(e);
                    double distFromWave = e.lastKnownPos.distanceTo(activeWaveMinion.pos());
                    boolean killOrCc = (eHpRatio <= 0.30f || e.crowdControlled) && dist <= (e.hasLineOfSight ? 18.0 : 11.0);
                    double slack = e.id.equals(currentTargetId) ? 1.8 : 0;
                    boolean closeThreat = shot || dist <= waveEngagementCap + slack && (e.hasLineOfSight || dist <= 7.5);
                    boolean nearWaveFight = distFromWave <= 11.5 + slack && dist <= 18.0 + slack && e.hasLineOfSight;
                    if (!urgentPeel && !defensiveShot && !killOrCc && !closeThreat && !nearWaveFight) {
                        continue;
                    }
                }
                double score = scoreEnemyTarget(obs, self, e, urgentAlly, plan, diff, dist, now);
                if (diff != AiDifficulty.EASY && !dedicatedPveTask && !baseEmergency && !siege
                        && urgentAlly == null && e.hasLineOfSight && !stayWithTeam) {
                    score += com.myriad.game.ai.tactics.AiIntent.preference(obs, e.id, e.lastKnownPos, now);
                }
                if (score > bestTargetScore) {
                    bestTargetScore = score;
                    bestVisible = e;
                }
            } else if (!dedicatedPveTask && !siege && !baseEmergency && !stayWithTeam
                    && obs.arena().aliveEnemyHeroCount() > obs.visibleEnemies().size()
                    && (activeWaveMinion == null || effectiveRatio(e) <= 0.25f)
                    && (!e.id.equals(abandonedTarget) || now >= reconsiderAt)
                    && !memory.shouldStopLossPursuit(obs, e)
                    && e.lastKnownPos.distanceToSqr(self.pos()) <= 324.0
                    && (e.ticksSinceLost(now) <= (diff == AiDifficulty.EASY ? 36L : 24L)
                        || diff == AiDifficulty.HARD && e.ticksSinceLost(now) <= 46L && effectiveRatio(e) <= .40f
                            && hasBackup(obs) && AiBrushRoutes.intercept(obs, diff, e, now) != null)) {
                if (bestLost == null || e.lastObservedTick > bestLost.lastObservedTick) {
                    bestLost = e;
                }
            }
        }
        double enemyNearbyAvgHp = nearbyVisibleEnemies == 0 ? 1.0 : enemyHpSum / nearbyVisibleEnemies;

        // 3. Determine desired stance: hard territory safety -> lethal kill-confirm -> team-advantage commit!
        boolean inEnemyFountainZone = AiTerritorySafety.isInEnemyFountainZone(obs, self.pos(), 0.0);
        boolean behindEnemyFrontTower = AiTerritorySafety.isBehindFrontEnemyTower(
                obs, self.pos(), AiTerritorySafety.BEHIND_FRONT_TOWER_MARGIN + 0.5);
        boolean underEnemyTowerWithoutMinions = isInEnemyTowerDanger(obs, self.pos());
        boolean territoryDanger = inEnemyFountainZone || behindEnemyFrontTower || underEnemyTowerWithoutMinions;
        boolean targetUnderTower = bestVisible != null && isPointInsideEnemyTower(obs, bestVisible.lastKnownPos);
        boolean allowDive = targetUnderTower && bestVisible.hasLineOfSight
                && canSafelyDiveTower(obs, bestVisible, nearbyVisibleEnemies);
        // When the wave tanks the tower, attacking a defender transfers the lock to us.
        // Keep hitting the building instead of repeatedly drawing aggro and running away.
        if (targetUnderTower && !allowDive && (siege || isPointInsideEnemyTower(obs, self.pos()))) {
            bestVisible = null;
        }
        boolean killConfirmWindow = bestVisible != null && bestVisible.hasLineOfSight
                && !territoryDanger && (!targetUnderTower || allowDive)
                && !AiTerritorySafety.isInForbiddenEnemyTerritory(obs, bestVisible.lastKnownPos)
                && effectiveRatio(bestVisible) <= 0.24f
                && bestVisible.lastKnownPos.distanceTo(self.pos()) <= (self.role().isRanged() ? AiDefense.tradeRange(self) : 5.5)
                && self.hpRatio() >= (nearbyVisibleEnemies >= 2 ? 0.46f : 0.22f)
                && (nearbyVisibleEnemies <= 1 || hasBackup(obs));
        // A vulnerable target may interrupt a stance lock, but cannot override danger.
        boolean selfCritical = disengage || territoryDanger || shouldRetreat(
                obs, nearbyVisibleEnemies, enemyNearbyAvgHp, recentHpLoss,
                currentStance == Stance.RETREAT, nearestEnemy, nearestEnemyDist, plan, diff);
        if (!selfCritical && !killConfirmWindow && !baseEmergency && diff == AiDifficulty.HARD)
            selfCritical = AiHardTrade.breakOff(obs, nearestEnemy, nearestEnemyDist, recentHpLoss,
                    currentStance == Stance.RETREAT, now);
        boolean rescue = urgentAlly != null && bestVisible != null && (urgentAlly.hpRatio() < .50f || urgentAlly.immobilized())
                && urgentAlly.pos().distanceToSqr(bestVisible.lastKnownPos) <= 6 * 6;
        if (!selfCritical && !rescue && !killConfirmWindow && !siege && !dedicatedPveTask) {
            for (var tower : obs.objectives()) {
                Vec3 cover = AiDefense.towerCover(obs, tower);
                if (cover == null) continue;
                currentStance = Stance.POKE;
                currentTargetId = pursuitTargetId = null;
                stanceLockedUntilTick = now;
                return new Decision(Stance.POKE, null, null, footwork.evade(obs, diff, cover, now),
                        null, Vec3.ZERO, false, false, true);
            }
        }
        Vec3 staging = null;
        if (bestVisible != null && !allowDive && !selfCritical && !dedicatedPveTask && !siege) {
            if (baseEmergency) {
                // Keep the wave-intercept position. A distant poke target must not pull
                // a defender out of cover or make them abandon a minion hitting the crystal.
                if (!rescue && !killConfirmWindow && macroGoal != null
                        && bestVisible.lastKnownPos.distanceToSqr(self.pos()) > (self.role().isRanged() ? 64 : 25)
                        && bestVisible.lastKnownPos.distanceToSqr(macroGoal) > 16) staging = macroGoal;
            } else {
                if (diff == AiDifficulty.HARD && !rescue && !killConfirmWindow)
                    staging = AiHardTrade.hold(obs, bestVisible, now);
                if (staging == null)
                    staging = footwork.waitForOpening(obs, diff, bestVisible, activeWaveMinion, rescue, recentHpLoss, now);
            }
        }

        boolean urgentInterrupt = selfCritical || killConfirmWindow || rescue && urgentAlly.immobilized()
                || staging != null && currentStance != Stance.RETREAT
                || (currentStance != Stance.RETREAT && urgentAlly != null && urgentAlly.hpRatio() < 0.35f)
                || (currentStance == Stance.PURSUE_LAST_KNOWN && bestVisible != null)
                || (bestVisible == null && bestLost != null && currentStance != Stance.RETREAT);

        Stance desired;
        if (selfCritical) {
            desired = Stance.RETREAT;
        } else if (staging != null) {
            desired = Stance.POKE;
        } else if (urgentAlly != null && bestVisible != null) {
            desired = Stance.PEEL_ALLY;
        } else if (bestVisible != null) {
            if (targetUnderTower && !allowDive) {
                desired = Stance.POKE;
            } else {
                desired = self.role().isRanged() ? Stance.POKE : Stance.ENGAGE;
            }
        } else if (bestLost != null) {
            desired = Stance.PURSUE_LAST_KNOWN;
        } else {
            desired = Stance.POKE;
        }

        int hystTicks = diff == AiDifficulty.HARD ? 12 : STANCE_HYSTERESIS_TICKS;
        boolean opening = desired == Stance.ENGAGE && currentStance == Stance.POKE
                && bestVisible != null && bestVisible.lastKnownPos.distanceToSqr(self.pos()) <= 11 * 11
                && (bestVisible.crowdControlled || self.escapeReady() && (hasBackup(obs)
                        || bestVisible.recentOpening(now) && recentHpLoss < .1f));
        if (desired != currentStance && (now >= stanceLockedUntilTick || urgentInterrupt || opening)) {
            currentStance = desired;
            stanceLockedUntilTick = now + hystTicks;
        }
        // Maintain a short disengagement after a sustained burst stops. The previous timer
        // expired during the retreat itself, causing a U-turn on the first safe frame.
        if (selfCritical && !disengage && nearbyVisibleEnemies > 0 && recentHpLoss >= .12f) {
            stanceLockedUntilTick = Math.max(stanceLockedUntilTick, now + 10);
        }

        // 4. Compute role-specific move goal & aim point.
        if (currentStance == Stance.RETREAT) {
            currentTargetId = pursuitTargetId = null;
            var pursuer = findNearestVisibleEnemy(self.pos(), enemies, 18.0);
            Vec3 retreatGoal = disengage && !territoryDanger && macroGoal != null
                    ? AiTerritorySafety.clampGoalToSafeTerritory(obs, macroGoal, false)
                    : computeSmartRetreatGoal(obs, self, pursuer, underEnemyTowerWithoutMinions,
                            inEnemyFountainZone || behindEnemyFrontTower);
            if (territoryDanger) escape.reset();
            else retreatGoal = escape.choose(obs, retreatGoal, diff, now, !baseEmergency, !disengage);
            if (!territoryDanger) retreatGoal = footwork.evade(obs, diff, retreatGoal, now);
            if (escape.quiet()) return quietRetreat(retreatGoal);
            return new Decision(Stance.RETREAT, pursuer == null ? null : pursuer.id,
                    null, retreatGoal, pursuer == null ? null : pursuer.lastKnownPos.add(0, 1.0, 0),
                    pursuer == null ? Vec3.ZERO : pursuer.lastKnownVel, false, false);
        }

        escape.reset();
        if (bestVisible != null) {
            if (!bestVisible.id.equals(currentTargetId)) {
                currentTargetId = bestVisible.id;
                targetSince = now;
            }
            if (!bestVisible.id.equals(pursuitTargetId)) {
                pursuitTargetId = bestVisible.id;
                lastProgress = now;
                bestDistance = self.pos().distanceTo(bestVisible.lastKnownPos);
            }
            if (staging != null) lastProgress = now;
            Vec3 moveGoal = staging != null ? staging
                    : footwork.position(obs, diff, bestVisible, urgentAlly, plan, now);
            // Wave-leash check: if an active enemy minion wave is right here and the enemy hero is
            // healthy (>32% HP) and not in close brawl range (>6.5b), stay positioned on the wave!
            if (activeWaveMinion != null && urgentAlly == null && staging == null) {
                float eHp = effectiveRatio(bestVisible);
                double eDistSelf = bestVisible.lastKnownPos.distanceTo(self.pos());
                double goalDistFromWave = moveGoal.distanceTo(activeWaveMinion.pos());
                if (eHp > 0.32f && !bestVisible.crowdControlled && eDistSelf > 6.5 && goalDistFromWave > 11.5
                        && macroGoal != null && !isPointInsideEnemyTower(obs, macroGoal)) {
                    moveGoal = macroGoal;
                }
            }
            if (!allowDive && isPointInsideEnemyTower(obs, moveGoal)) {
                // Hold outside the attack circle. Cover from minions ends when we hit a defender.
                moveGoal = (macroGoal != null && !isPointInsideEnemyTower(obs, macroGoal)
                        && !AiTerritorySafety.isInForbiddenEnemyTerritory(obs, macroGoal))
                        ? macroGoal
                        : AiTerritorySafety.standOutsideDefense(obs, moveGoal);
            }
            moveGoal = footwork.evade(obs, diff, moveGoal, now);
            moveGoal = AiTerritorySafety.clampGoalToSafeTerritory(obs, moveGoal, allowDive);
            return new Decision(currentStance, bestVisible.id,
                    urgentAlly == null ? null : urgentAlly.id(),
                    moveGoal, bestVisible.hasLineOfSight ? bestVisible.lastKnownPos.add(0, 1.0, 0) : null,
                    bestVisible.hasLineOfSight ? bestVisible.lastKnownVel : Vec3.ZERO, allowDive, false);
        }

        if (currentStance == Stance.PURSUE_LAST_KNOWN && bestLost != null) {
            currentTargetId = null;
            if (!bestLost.id.equals(pursuitTargetId)) pursuitTargetId = null;
            long lostFor = bestLost.ticksSinceLost(now);
            boolean blindWindow = bestLost.hasLineOfSight && !bestLost.blindCastUsed
                    && lostFor <= memory.profile().brushBlindCastWindowTicks()
                    && (bestLost.vanishReason == AiReactionBuffer.VanishReason.BRUSH_OR_CORNER
                        || (bestLost.vanishReason == AiReactionBuffer.VanishReason.STEALTH && lostFor <= 20L));
            Vec3 predicted = bestLost.extrapolatedPos(now, 15);
            Vec3 moveGoal = self.role().isRanged()
                    ? AiCombatFootwork.keepDistance(self.pos(), bestLost.lastKnownPos, 6.5)
                    : bestLost.lastKnownPos;
            var cutoff = AiBrushRoutes.intercept(obs, diff, bestLost, now);
            if (cutoff != null) moveGoal = cutoff;
            moveGoal = AiTerritorySafety.clampGoalToSafeTerritory(obs,
                    footwork.evade(obs, diff, moveGoal, now), false);
            return new Decision(Stance.PURSUE_LAST_KNOWN, bestLost.id, null,
                    moveGoal, bestLost.hasLineOfSight ? predicted.add(0, 1.0, 0) : null,
                    Vec3.ZERO, false, blindWindow);
        }

        currentTargetId = pursuitTargetId = null;
        if (currentStance != Stance.POKE) {
            currentStance = Stance.POKE;
            stanceLockedUntilTick = now + 10;
        }
        Vec3 destination = macroGoal != null ? macroGoal : obs.arena().enemyCrystal();
        if (!siege && !dedicatedPveTask && activeWaveMinion != null) {
            destination = AiCombatFootwork.openMeleeAngle(obs, activeWaveMinion.pos().add(0, 1.15, 0), destination);
        }
        Vec3 safeMacro = AiTerritorySafety.clampGoalToSafeTerritory(
                obs, footwork.evade(obs, diff, destination, now), false);
        return new Decision(Stance.POKE, null, urgentAlly == null ? null : urgentAlly.id(),
                safeMacro, null, Vec3.ZERO, siege && AiTerritorySafety.isEscortedSiegeGoal(obs, safeMacro), false);
    }

    private static Decision quietRetreat(Vec3 goal) {
        return new Decision(Stance.RETREAT, null, null, goal, null, Vec3.ZERO, false, false, true);
    }

    private Decision coverWithdrawal(AiObservation obs, Collection<AiReactionBuffer.TrackedEnemy> enemies,
            AiTeamCoordinator.TeamPlan plan, AiDifficulty diff, long now) {
        var self = obs.self();
        boolean hard = diff == AiDifficulty.HARD;
        if (self.stunned() || self.rooted() || self.inOwnFountain() || self.hpRatio() < (hard ? .60 : .68)
                || self.manaRatio() < .20 || recentHpLoss >= .12f || obs.nearDanger(self.pos(), .75)
                || AiTerritorySafety.isInForbiddenEnemyTerritory(obs, self.pos())
                || AiTerritorySafety.isInsideEnemyDefenseRange(obs, self.pos(), 0)) return null;
        // Never extend a turn indefinitely by refreshing the same control each frame.
        if (coverStarted != Long.MIN_VALUE && now - coverStarted < 70
                && (now - coverStarted >= (hard ? 34 : 26) || currentStance != Stance.PEEL_ALLY)) return null;
        for (var ally : obs.allies()) {
            if (!ally.alive() || !ally.immobilized() || ally.underEnemyTower()
                    || self.pos().distanceToSqr(ally.pos()) > (hard ? 12 * 12 : 9 * 9)) continue;
            var threat = findNearestVisibleEnemy(ally.pos(), enemies, hard ? 7 : 5);
            if (threat == null || !threat.hasLineOfSight || threat.crowdControlled
                    || AiTerritorySafety.isInsideEnemyDefenseRange(obs, threat.lastKnownPos, 1)
                    || AiTerritorySafety.isInForbiddenEnemyTerritory(obs, threat.lastKnownPos)) continue;
            double reach = self.role().isRanged() ? 16 : hard ? 10 : 8;
            if (self.pos().distanceToSqr(threat.lastKnownPos) > reach * reach) continue;
            int pressure = 0;
            for (var enemy : enemies) {
                if (enemy.isCurrentlyVisible() && (enemy.lastKnownPos.distanceToSqr(ally.pos()) <= 16 * 16
                        || enemy.lastKnownPos.distanceToSqr(self.pos()) <= 12 * 12)) pressure++;
            }
            if (pressure > 1) continue;
            Vec3 goal = self.role().isRanged()
                    ? footwork.position(obs, diff, threat, ally, plan, now)
                    : AiCombatFootwork.keepDistance(ally.pos(), threat.lastKnownPos, 1.7);
            if (obs.nearDanger(goal, .75) || AiTerritorySafety.isInsideEnemyDefenseRange(obs, goal, 1)
                    || AiTerritorySafety.isInForbiddenEnemyTerritory(obs, goal)) continue;
            if (coverStarted == Long.MIN_VALUE || now - coverStarted >= 70) coverStarted = now;
            protectedAllyId = ally.id();
            currentStance = Stance.PEEL_ALLY;
            pursuitTargetId = currentTargetId = null;
            escape.reset();
            return new Decision(Stance.PEEL_ALLY, threat.id, ally.id(), goal, threat.lastKnownPos.add(0, 1, 0),
                    threat.lastKnownVel, false, false);
        }
        return null;
    }

    private static float effectiveRatio(AiReactionBuffer.TrackedEnemy e) {
        return (e.lastKnownHp + e.lastKnownShield) / Math.max(1f, e.lastKnownMaxHp);
    }

    private static boolean hasBackup(AiObservation obs) {
        for (var a : obs.allies()) {
            if (a.alive() && a.hpRatio() >= 0.35f && a.pos().distanceToSqr(obs.self().pos()) <= 196.0) {
                return true;
            }
        }
        return false;
    }

    /** Stop chasing a kiter on a dead-end route until they return to reach or expose themselves. */
    private boolean shouldBreakPursuit(AiObservation.SelfState self, AiReactionBuffer.TrackedEnemy e,
            double dist, AiDifficulty diff, long now) {
        boolean reachable = e.hasLineOfSight && (dist <= (self.role().isRanged() ? AiDefense.tradeRange(self) : 3.6)
                || (!self.role().isRanged() && self.escapeReady() && dist <= 8.0));
        if (reachable || e.crowdControlled && dist <= 12.0) {
            if (e.id.equals(abandonedTarget)) abandonedTarget = null;
            if (e.id.equals(pursuitTargetId)) {
                bestDistance = dist;
                lastProgress = now;
            }
            return false;
        }
        if (e.id.equals(abandonedTarget) && now < reconsiderAt) return true;
        if (!e.id.equals(pursuitTargetId)) return false;
        if (dist + 1.0 < bestDistance) {
            bestDistance = dist;
            lastProgress = now;
            return false;
        }
        int patience = switch (diff) {
            case EASY -> 96;
            case NORMAL -> 66;
            case HARD -> 48;
        };
        if (diff != AiDifficulty.EASY && e.hasLineOfSight && !e.crowdControlled && effectiveRatio(e) > .35f
                && dist > bestDistance + 2 && e.lastKnownVel.dot(e.lastKnownPos.subtract(self.pos())) > .12 * dist) {
            // The gap is opening despite the chase. A weaving target or a brief
            // obstruction alone does not end the pursuit.
            patience = diff == AiDifficulty.HARD ? 18 : 32;
        }
        if (now - lastProgress < patience + (effectiveRatio(e) < 0.30f ? 20 : 0)) return false;
        abandonedTarget = e.id;
        reconsiderAt = now + 48;
        return true;
    }

    private double scoreEnemyTarget(
            AiObservation obs,
            AiObservation.SelfState self,
            AiReactionBuffer.TrackedEnemy e,
            AiObservation.AllyHeroView urgentAlly,
            AiTeamCoordinator.TeamPlan teamPlan,
            AiDifficulty diff,
            double dist,
            long now) {
        boolean easy = diff == AiDifficulty.EASY;
        boolean hard = diff == AiDifficulty.HARD;
        double hpRatio = effectiveRatio(e);
        double reach = self.role().isRanged() ? AiDefense.tradeRange(self) : self.escapeReady() ? 9.0 : 4.0;
        if (hard) reach = Math.max(reach, AiHardTrade.bowRange(obs, e));
        boolean actionable = e.hasLineOfSight && dist <= reach;
        double score = 10.0 - dist * (easy ? 0.65 : 0.36);
        if (e.id.equals(currentTargetId)) {
            int commitTicks = easy ? 32 : hard ? 10 : 18;
            score += now - targetSince < commitTicks ? (easy ? 5.0 : 3.2) : 1.4;
        }
        if (actionable) score += 2.0;
        if (hpRatio <= 0.32) score += (actionable ? 9.0 : 3.5) * (1.0 - hpRatio);
        if (urgentAlly != null && e.lastKnownPos.distanceToSqr(urgentAlly.pos()) <= 64.0) {
            score += urgentAlly.hpRatio() < 0.35f || urgentAlly.crowdControlled() ? 7.0 : 3.0;
        }
        if (!e.hasLineOfSight) score -= 7.5;
        if (!easy) {
            if (hard && urgentAlly == null) score += AiHardTrade.preference(obs, e, now, actionable);
            if (e.id.equals(teamPlan.focusEnemyId())) {
                score += (hard ? 6.5 : 4.5) * (actionable ? 1.0 : 0.5);
                if (e.hasLineOfSight && actionable && urgentAlly == null
                        && "intercept_contact".equals(teamPlan.focusReason())) score += 3;
            }
            if (e.crowdControlled && e.hasLineOfSight && dist <= 18.0) score += hard ? 5.0 : 3.5;
            var intel = obs.cueFor(e.id);
            if (intel != null && e.hasLineOfSight && intel.visibleToTeam()) {
                if (intel.recalling()) score += 3.0;
                if (intel.drawingBow() || intel.casting()) score += 1.5;
            }
            // A reachable backliner matters more than a full-health tank. A protected healer
            // far beyond the front is not an invitation for a lone assassin to run past everyone.
            var role = e.role;
            if (role == AiHeroPool.Role.RANGED_DPS || role == AiHeroPool.Role.MAGE) {
                score += self.role() == AiHeroPool.Role.ASSASSIN ? 4.0 : 2.0;
            } else if (role == AiHeroPool.Role.SUPPORT && e.hasLineOfSight
                    && (actionable || dist <= 13.0 && hasBackup(obs))) {
                score += self.role() == AiHeroPool.Role.ASSASSIN ? 5.5 : hard ? 4.0 : 2.5;
            }
            if (isPointInsideEnemyTower(obs, e.lastKnownPos) && hpRatio > 0.30) score -= 5.0;
        }
        if (self.role().isRanged() && dist < 5.5 && e.hasLineOfSight) score += 5.0;
        return score;
    }

    private void updateRecentBurstWindow(float hpRatio, long now) {
        if (lastHealthTick >= 0) {
            long elapsed = now - lastHealthTick;
            if (elapsed >= damage.length || elapsed < 0) {
                java.util.Arrays.fill(damage, 0f);
                recentHpLoss = 0;
            } else {
                for (long tick = lastHealthTick + 1; tick <= now; tick++) {
                    int slot = Math.floorMod(tick, damage.length);
                    recentHpLoss = Math.max(0f, recentHpLoss - damage[slot]);
                    damage[slot] = 0;
                }
                float loss = Math.max(0, lastHp - hpRatio);
                damage[Math.floorMod(now, damage.length)] += loss;
                recentHpLoss += loss;
            }
        }
        lastHealthTick = now;
        lastHp = hpRatio;
    }

    private static AiReactionBuffer.TrackedEnemy findNearestVisibleEnemy(
            Vec3 selfPos, Collection<AiReactionBuffer.TrackedEnemy> enemies, double maxRange) {
        AiReactionBuffer.TrackedEnemy best = null;
        double bestDist2 = maxRange * maxRange;
        for (var e : enemies) {
            if (!e.isCurrentlyVisible() || !e.hasLineOfSight) continue;
            double d2 = e.lastKnownPos.distanceToSqr(selfPos);
            if (d2 < bestDist2) {
                bestDist2 = d2;
                best = e;
            }
        }
        return best;
    }

    private static boolean shouldRetreat(
            AiObservation obs,
            int nearbyEnemies,
            double enemyNearbyAvgHp,
            float recentHpLoss,
            boolean alreadyRetreating,
            AiReactionBuffer.TrackedEnemy nearestEnemy,
            double nearestEnemyDist,
            AiTeamCoordinator.TeamPlan teamPlan,
            AiDifficulty diff) {
        var self = obs.self();
        float hp = self.hpRatio();
        float effectiveHpRatio = (self.health() + self.shield()) / Math.max(1.0f, self.maxHealth());
        // A shield can expire during the escape. Count a portion of it for the initial decision.
        float protectedHp = hp + Math.min(0.2f, (effectiveHpRatio - hp) * 0.7f);

        int nearbyCombatAllies = 0;
        boolean hasCover = false;
        double allyHpSum = hp;
        for (var ally : obs.allies()) {
            if (ally.alive() && ally.pos().distanceToSqr(self.pos()) <= (ally.role().isRanged() ? 361.0 : 256.0)
                    && ally.hpRatio() >= 0.28f) {
                nearbyCombatAllies++;
                allyHpSum += ally.hpRatio();
                if (nearestEnemy != null && !ally.crowdControlled()
                        && ally.pos().distanceToSqr(nearestEnemy.lastKnownPos) <= 100.0) {
                    hasCover = true;
                }
            }
        }
        int ourTotal = nearbyCombatAllies + 1;
        double teamNearbyAvgHp = allyHpSum / ourTotal;

        boolean multiEnemy = nearbyEnemies >= 2;
        boolean clearNumberAdvantage = nearbyEnemies >= 1 && ourTotal >= nearbyEnemies + 1;
        boolean teamAdvantage = clearNumberAdvantage
                || (ourTotal >= nearbyEnemies && (teamPlan.shouldCommitAllIn() || teamPlan.teamPowerAdvantage() >= 1.20f));

        // Disciplined retreat thresholds:
        // - Commit decisively when we have numbers/power advantage (don't flee a winning 3v1 vs Luoxia!).
        // - Still pull back quickly when multi-enemy focus-fired at disadvantage!
        float baseCut = self.role().isFrontline()
                ? (multiEnemy ? (teamAdvantage ? 0.25f : 0.36f) : (clearNumberAdvantage ? 0.18f : 0.24f))
                : (multiEnemy ? (teamAdvantage ? 0.30f : 0.44f) : (clearNumberAdvantage ? 0.22f : 0.28f));

        // Easier seats overstay a poor trade. Experienced seats retreat earlier when isolated,
        // but still defend from cover or commit with backup.
        if (diff == AiDifficulty.EASY) baseCut -= 0.05f;
        if (diff == AiDifficulty.HARD && nearbyEnemies > ourTotal) baseCut += 0.06f;
        if (multiEnemy && recentHpLoss >= 0.20f && !clearNumberAdvantage) {
            baseCut += 0.11f;
        }
        if (!self.role().isRanged() && nearbyEnemies > 0 && recentHpLoss >= .12f) {
            for (var e : obs.enemyCues()) {
                if (e.visibleToTeam() && e.alive() && e.level() >= self.level() + 2
                        && e.pos().distanceToSqr(self.pos()) <= 17 * 17) {
                    baseCut = Math.max(baseCut, (self.escapeReady() ? .44f : .54f)
                            - (diff == AiDifficulty.EASY ? .06f : 0));
                    break;
                }
            }
        }
        if (alreadyRetreating && nearestEnemyDist < 14.0) {
            baseCut += 0.10f;
        }
        if (protectedHp < baseCut) return true;

        // Sustained lethal focus burst check (ONLY when not clearly outnumbering a dying lone enemy!).
        if (nearbyEnemies >= 1 && recentHpLoss >= 0.26f && hp < 0.55f && !clearNumberAdvantage) {
            float ttkSec = effectiveHpRatio / recentHpLoss;
            float escapeMarginSec = multiEnemy ? 1.6f : 1.15f;
            if (ttkSec < escapeMarginSec && !(nearbyEnemies == 1 && enemyNearbyAvgHp < 0.40)) {
                return true;
            }
        }

        // Under own protective tower with safe HP (>=34%) and no diver hugging us -> hold tower & clear wave
        // instead of freezing behind tower in eternal RETREAT stance!
        boolean safeUnderOwnTower = false;
        for (var obj : obs.objectives()) {
            if (obj.faction() == self.faction() && (obj.isTower() || obj.isCrystal())
                    && self.pos().distanceToSqr(obj.pos()) <= 100.0) {
                safeUnderOwnTower = true;
                break;
            }
        }
        if (safeUnderOwnTower && hp >= 0.34f && nearestEnemyDist > 6.5) {
            return false;
        }

        // Turn toward reachable cover before an observed pursuer catches a wounded hero.
        // No threat inference from a missing enemy, an ally-only marker, or an unseen device.
        if (diff != AiDifficulty.EASY && !hasCover && !teamAdvantage && nearestEnemy != null
                && nearestEnemy.hasLineOfSight && !nearestEnemy.crowdControlled && nearestEnemyDist <= 11
                && protectedHp < (diff == AiDifficulty.HARD ? .46 : .38)
                && effectiveRatio(nearestEnemy) > protectedHp + .18 && !obs.scouting().brushes().isEmpty()
                && nearestEnemy.lastKnownVel.dot(self.pos().subtract(nearestEnemy.lastKnownPos)) > .09 * nearestEnemyDist
                && (obs.scouting().brushAt(self.pos()) != null
                    || AiBrushRoutes.escape(obs, diff, obs.arena().ownFountain(), obs.tick()) != null)) return true;

        // A lone backliner needs time to turn and open a gap. Use the damage we
        // actually took and the opponent's observed approach, not their cooldowns.
        if (diff != AiDifficulty.EASY && !hasCover && nearestEnemy != null && self.role().isRanged()
                && !nearestEnemy.crowdControlled && !clearNumberAdvantage && nearestEnemyDist < 10
                && effectiveRatio(nearestEnemy) > protectedHp && recentHpLoss >= .12f) {
            double approach = nearestEnemy.lastKnownVel.dot(self.pos().subtract(nearestEnemy.lastKnownPos))
                    / Math.max(1, nearestEnemyDist);
            double separation = nearestEnemyDist - Math.max(0, approach) * (diff == AiDifficulty.HARD ? 9 : 5);
            double reserve = self.escapeReady() && !self.silenced() ? .08 : 0;
            if (separation < 5.5 && protectedHp + reserve - recentHpLoss * (diff == AiDifficulty.HARD ? 1.5 : 1)
                    < (diff == AiDifficulty.HARD ? .42 : .35)) return true;
        }

        // Turn and run before critical HP. Give the marksman room to disengage before
        // turning back, unless tower cover or an ally has arrived.
        if (self.role() == AiHeroPool.Role.RANGED_DPS && !hasCover && nearestEnemy != null
                && nearestEnemyDist <= (alreadyRetreating ? 21.0 : 16.0)) {
            float enemyHp = effectiveRatio(nearestEnemy);
            var cue = obs.cueFor(nearestEnemy.id);
            boolean outleveled = cue != null && cue.visibleToTeam() && cue.level() >= self.level() + 2;
            boolean losingTrade = protectedHp <= (alreadyRetreating ? 0.70f : 0.65f)
                    && enemyHp >= protectedHp + (alreadyRetreating ? 0.15f : 0.25f);
            boolean cornered = nearestEnemyDist <= 7.5 && !nearestEnemy.crowdControlled
                    && enemyHp >= protectedHp - 0.10f && (!self.escapeReady() || self.silenced());
            boolean pressured = outleveled && enemyHp >= protectedHp && nearestEnemyDist <= 10.5;
            boolean burst = recentHpLoss >= 0.20f && protectedHp < 0.70f;
            if (losingTrade || (enemyHp >= 0.55f && (cornered || pressured || burst))) return true;
        }

        // Outnumbered (1v2 or 1v3 or 2v3) -> disengage early to own tower/allies instead of feeding!
        // Squishies (ADC/Mage/Support) caught outnumbered outside own tower peel back proactively!
        if (nearbyEnemies > ourTotal) {
            if (nearbyEnemies >= ourTotal + 2 && nearestEnemyDist <= 16.0
                    && (diff != AiDifficulty.EASY || hp < 0.70f)) return true;
            if (!self.role().isFrontline() && nearestEnemyDist <= 14.0
                    && (hp < 0.78f || nearestEnemyDist <= 11.0)) {
                return true;
            }
            if (hp < 0.56f || teamNearbyAvgHp + 0.12 < enemyNearbyAvgHp) return true;
        }

        // Clearly losing multi-enemy clash (2v2 / 3v3) -> tactical disengage!
        if (multiEnemy && teamNearbyAvgHp < 0.40 && enemyNearbyAvgHp > teamNearbyAvgHp + 0.24) {
            return true;
        }
        return false;
    }

    /**
     * Smart tactical retreat:
     * - If deep behind alive enemy towers or in enemy fountain zone, immediately pull straight back
     *   toward own front tower / own fountain (NEVER pushing deeper into enemy base!).
     * - If locked by an unescorted enemy tower/crystal, sprint OUT of the defense ring strictly on our side!
     * - If mid-HP (>=30%) during a clash, peel back ~12-16b toward own front tower / healthy allies
     *   (and dodge incoming projectiles!) instead of abandoning the lane for 45s to fountain!
     * - If critically low (<30%), head cleanly toward own fountain!
     */
    private static Vec3 computeSmartRetreatGoal(
            AiObservation obs,
            AiObservation.SelfState self,
            AiReactionBuffer.TrackedEnemy pursuer,
            boolean towerDanger,
            boolean deepTerritoryDanger) {
        if (deepTerritoryDanger) {
            AiObservation.ObjectiveView ownTower = obs.objectives().stream()
                    .filter(o -> o.faction() == self.faction() && o.isTower())
                    .min(java.util.Comparator.comparingInt(AiObservation.ObjectiveView::tier))
                    .orElse(null);
            Vec3 homeTarget = (ownTower != null && self.hpRatio() >= 0.32f)
                    ? ownTower.pos()
                    : obs.arena().ownFountain();
            return homeTarget;
        }
        if (towerDanger) {
            AiObservation.ObjectiveView dangerTower = findDangerEnemyTower(obs, self.pos());
            if (dangerTower != null) {
                Vec3 outFromTower = self.pos().subtract(dangerTower.pos()).multiply(1, 0, 1);
                Vec3 towardHome = obs.arena().ownFountain().subtract(dangerTower.pos()).multiply(1, 0, 1);
                Vec3 homeDir = towardHome.lengthSqr() > 1.0E-4 ? towardHome.normalize() : Vec3.ZERO;
                Vec3 radialDir = outFromTower.lengthSqr() > 1.0E-4 ? outFromTower.normalize() : homeDir;
                // NEVER retreat toward enemy base/fountain even if standing slightly on the far side of the tower!
                Vec3 escapeDir;
                if (homeDir.lengthSqr() > 1.0E-4 && radialDir.dot(homeDir) < 0.0) {
                    Vec3 lateral = radialDir.subtract(homeDir.scale(radialDir.dot(homeDir)));
                    Vec3 latDir = lateral.lengthSqr() > 1.0E-4 ? lateral.normalize() : Vec3.ZERO;
                    escapeDir = homeDir.scale(0.65).add(latDir.scale(0.35));
                } else {
                    escapeDir = radialDir.scale(0.55).add(homeDir.scale(0.45));
                }
                if (escapeDir.lengthSqr() > 1.0E-4) {
                    double r = AiTerritorySafety.effectiveDefenseRange(dangerTower) + 4.5;
                    return dangerTower.pos().add(escapeDir.normalize().scale(r));
                }
            }
        }
        // Stay on our side of the fight. Choosing the outermost surviving tower can otherwise
        // send a wounded defender back through the attacker after crossing the tower center.
        Vec3 home = obs.arena().ownFountain();
        if (self.hpRatio() < 0.30f) return home;
        Vec3 homeward = home.subtract(self.pos()).multiply(1, 0, 1).normalize();
        Vec3 anchor = home;
        double best = self.pos().distanceToSqr(home);
        for (var obj : obs.objectives()) {
            if (obj.faction() != self.faction() || obj.isMinion()) continue;
            double d2 = self.pos().distanceToSqr(obj.pos());
            if (d2 < best && obj.pos().subtract(self.pos()).dot(homeward) > 0) {
                anchor = obj.pos().add(homeward.scale(3.5));
                best = d2;
            }
        }
        Vec3 route = anchor.subtract(self.pos()).multiply(1, 0, 1);
        if (pursuer == null || route.lengthSqr() < 36.0) return anchor;
        Vec3 away = self.pos().subtract(pursuer.lastKnownPos).multiply(1, 0, 1).normalize();
        Vec3 direction = route.normalize();
        // If the pursuer blocks the direct way home, step around them before falling back.
        if (direction.dot(away) < -0.65) {
            double sign = (self.playerId().hashCode() & 1) == 0 ? 1 : -1;
            away = new Vec3(-direction.z * sign, 0, direction.x * sign);
        }
        Vec3 fallback = direction.scale(0.6).add(away.scale(0.4)).normalize();
        return self.pos().add(fallback.scale(Math.min(14.0, route.length())));
    }

    public static boolean isInEnemyTowerDanger(AiObservation obs, Vec3 pos) {
        return AiTerritorySafety.isInEnemyDefenseDanger(obs, pos);
    }

    private static AiObservation.ObjectiveView findDangerEnemyTower(AiObservation obs, Vec3 pos) {
        return AiTerritorySafety.findDangerEnemyDefense(obs, pos);
    }

    private static boolean isPointInsideEnemyTower(AiObservation obs, Vec3 point) {
        return AiTerritorySafety.isInsideEnemyDefenseRange(obs, point, 0.0);
    }

    /**
     * Disciplined tower-dive gate honoring MYRIAD's tower hero-aggro transfer ({@code LaneSystem.onHeroAttacked}):
     * - NEVER dive enemies in enemy fountain or behind alive front towers.
     * - NEVER dive unescorted crystals or high-ground towers.
     * - With allied minions tanking: only dive for a genuine kill-confirm (<=30% HP or CC'd) or clear man-advantage
     *   while healthy (>=60% HP) — NEVER brawl healthy enemies under tower at 45% HP!
     * - Without allied minions: strictly forbid dives except an immediate <=4.5b melee finish on <=14% HP under T1
     *   while >=72% HP and alone.
     */
    private static boolean canSafelyDiveTower(
            AiObservation obs, AiReactionBuffer.TrackedEnemy target, int nearbyEnemies) {
        if (target == null) return false;
        if (AiTerritorySafety.isInEnemyFountainZone(obs, target.lastKnownPos, 0.5)
                || AiTerritorySafety.isBehindFrontEnemyTower(obs, target.lastKnownPos, 2.5)) {
            return false;
        }
        var self = obs.self();
        float targetHp = effectiveRatio(target);
        int nearbyAllies = 1;
        for (var a : obs.allies()) {
            if (a.alive() && a.hpRatio() >= 0.45f && a.pos().distanceToSqr(target.lastKnownPos) <= 225.0) {
                nearbyAllies++;
            }
        }
        double distToTarget = self.pos().distanceTo(target.lastKnownPos);
        if (distToTarget > (self.role().isRanged() ? 16.0 : 11.0) || nearbyEnemies > nearbyAllies) return false;
        boolean covered = false;
        for (var obj : obs.objectives()) {
            if (!AiTerritorySafety.isHostileDefense(obs, obj)) continue;
            double r = AiTerritorySafety.effectiveDefenseRange(obj);
            if (target.lastKnownPos.subtract(obj.pos()).horizontalDistanceSqr() > r * r) continue;
            covered = true;
            // Never dive if this tower/crystal is already locked onto us!
            if (self.playerId().equals(obj.towerLockTarget())) return false;
            boolean hasMinions = hasAlliedMinionUnderTower(obs, obj);
            if (hasMinions) {
                boolean lethalOrCc = targetHp <= 0.30f || (target.crowdControlled && targetHp <= 0.45f);
                boolean manAdv = nearbyAllies >= Math.max(2, nearbyEnemies + 1);
                if (self.hpRatio() < 0.60f || (!lethalOrCc && !(manAdv && targetHp <= 0.50f && !obj.isCrystal()))) {
                    return false;
                }
                continue;
            }
            // No minions tanking: strictly forbid high-ground/crystal dives & distant chases!
            boolean immediateT1Finish = obj.isTower() && obj.tier() <= 1
                    && targetHp <= 0.14f
                    && distToTarget <= 4.5
                    && self.hpRatio() >= 0.72f
                    && nearbyEnemies <= 1;
            if (!immediateT1Finish) return false;
        }
        return covered;
    }

    private static boolean hasAlliedMinionUnderTower(AiObservation obs, AiObservation.ObjectiveView tower) {
        return AiTerritorySafety.hasAlliedMinionUnderDefense(obs, tower);
    }

    /**
     * Finds the nearest farmable enemy lane minion within 30 blocks (not behind alive enemy towers,
     * not under an unescorted enemy tower/crystal, and prioritizing low-HP minions about to die for XP/gold).
     */
    private static AiObservation.ObjectiveView findActiveWaveMinion(AiObservation obs) {
        Vec3 selfPos = obs.self().pos();
        AiObservation.ObjectiveView best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (var obj : obs.objectives()) {
            if (!obj.isMinion() || obj.faction() == obs.self().faction()) continue;
            double d2 = obj.pos().distanceToSqr(selfPos);
            if (d2 > 900.0) continue; // within 30 blocks
            if (AiTerritorySafety.isInForbiddenEnemyTerritory(obs, obj.pos())) continue;
            if (AiTerritorySafety.isUnderUnescortedEnemyDefense(obs, obj.pos(), 0.0)) continue;
            double score = (1.0 - obj.hpRatio()) * 20.0 - Math.sqrt(d2) * 0.4;
            if (score > bestScore) {
                bestScore = score;
                best = obj;
            }
        }
        return best;
    }
}
