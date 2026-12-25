package com.myriad.game.ai.engine;

import com.myriad.game.ai.AiDifficulty;
import com.myriad.game.ai.AiHeroPool;
import com.myriad.game.ai.tactics.AiTeamCoordinator;
import java.util.Collection;
import java.util.UUID;
import net.minecraft.world.phys.Vec3;

/**
 * High-IQ encounter micro engine:
 * <ul>
 *   <li>Unified team focus-fire integration (CC-chain, kill-confirm, escape-down carry punish)</li>
 *   <li>Real custom projectile dodging ({@link AiObservation.HazardView}) + privileged bow-draw /
 *       cast-windup perpendicular juking on HARD</li>
 *   <li>Tactical kite-back retreat (pulls back behind frontline / own tower instead of vanishing
 *       120 blocks to fountain at 45% HP), while honoring hard fountain recovery latch when critical</li>
 *   <li>Intercept pursuit for melees vs ranged kiters & active backline orb-walk spacing</li>
 *   <li>Equal-weight human/AI ally protection & tower-dive safety gates</li>
 * </ul>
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

    /** Stance hysteresis: hold chosen attack/retreat intent for ~0.8-1.2s unless interrupted urgently. */
    public static final int STANCE_HYSTERESIS_TICKS = 18;

    private Stance currentStance = Stance.POKE;
    private long stanceLockedUntilTick = -1L;
    private UUID currentTargetId;

    // Rolling 1-second (20 ticks) HP & incoming DPS tracker for burst survival checks.
    private float recentHpBaseline = 1.0f;
    private long recentHpBaselineTick = -1L;
    private float smoothedDpsRatioPerSec = 0.0f;

    public void reset() {
        currentStance = Stance.POKE;
        stanceLockedUntilTick = -1L;
        currentTargetId = null;
        recentHpBaseline = 1.0f;
        recentHpBaselineTick = -1L;
        smoothedDpsRatioPerSec = 0.0f;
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

    /**
     * Evaluates encounter micro combining delayed/live perception, team focus-fire directives,
     * privileged enemy cooldown/windup reads (when available), objective focus gating, and real
     * projectile dodging.
     */
    public Decision evaluate(
            AiObservation obs,
            AiReactionBuffer memory,
            Vec3 macroGoal,
            boolean recoveringToFountain,
            boolean dedicatedPveTask,
            AiTeamCoordinator.TeamPlan teamPlan,
            long now) {
        if (obs == null || !obs.self().alive()) {
            return new Decision(Stance.RETREAT, null, null, macroGoal, null, Vec3.ZERO, false, false);
        }
        var self = obs.self();
        AiDifficulty diff = memory == null ? AiDifficulty.NORMAL : memory.difficulty();
        updateRecentBurstWindow(self.hpRatio(), now);
        var enemies = memory.trackedEnemies();
        AiTeamCoordinator.TeamPlan plan = teamPlan == null ? AiTeamCoordinator.TeamPlan.EMPTY : teamPlan;

        // Hard recovery latch: walk ALL THE WAY onto the 6-block fountain healing pad (dist <= 3.5b).
        if (recoveringToFountain) {
            currentStance = Stance.RETREAT;
            stanceLockedUntilTick = now + STANCE_HYSTERESIS_TICKS;
            AiReactionBuffer.TrackedEnemy nearestPursuer = findNearestVisibleEnemy(self.pos(), enemies, 18.0);
            Vec3 fountainCenter = obs.arena().ownFountain();
            Vec3 goal = self.pos().distanceToSqr(fountainCenter) <= 12.25 ? self.pos() : fountainCenter;
            return new Decision(Stance.RETREAT, nearestPursuer == null ? null : nearestPursuer.id,
                    null, goal,
                    nearestPursuer == null ? null : nearestPursuer.lastKnownPos.add(0, 1.0, 0),
                    nearestPursuer == null ? Vec3.ZERO : nearestPursuer.lastKnownVel,
                    false, false);
        }

        // 1. Check critical ally needing peel (equal human/AI priority).
        AiObservation.AllyHeroView urgentAlly = null;
        double bestAllyScore = 1.75;
        for (var ally : obs.allies()) {
            if (!ally.alive() || ally.pos().distanceToSqr(self.pos()) > 256.0) continue;
            double score = allyProtectionPriority(ally, enemies);
            if (score > bestAllyScore) {
                bestAllyScore = score;
                urgentAlly = ally;
            }
        }

        // 2. Detect active unescorted enemy lane wave nearby so AIs NEVER abandon dying wave gold/XP
        // to chase a healthy enemy hero 25-44 blocks off to the side!
        AiObservation.ObjectiveView activeWaveMinion = findActiveWaveMinion(obs);

        // Select best enemy target with wave-priority leash, team focus-fire & privileged cooldown weighting!
        AiReactionBuffer.TrackedEnemy bestVisible = null;
        double bestTargetScore = Double.NEGATIVE_INFINITY;
        AiReactionBuffer.TrackedEnemy bestLost = null;
        int nearbyVisibleEnemies = 0;
        double enemyHpSum = 0.0;
        double nearestEnemyDist = Double.POSITIVE_INFINITY;
        double engageScanRange = dedicatedPveTask ? 13.0 : (diff == AiDifficulty.HARD ? 38.0 : 34.0);
        double waveEngagementCap = self.role().isRanged() ? 14.5 : 9.5;

        for (var e : enemies) {
            if (e.isCurrentlyVisible()) {
                double dist = e.lastKnownPos.distanceTo(self.pos());
                if (dist < nearestEnemyDist) nearestEnemyDist = dist;
                if (dist <= 22.0) {
                    nearbyVisibleEnemies++;
                    enemyHpSum += e.lastKnownHp / Math.max(1f, e.lastKnownMaxHp);
                }
                if (dist > engageScanRange) continue;
                // When committed to clearing a wing camp, ignore distant / wall-occluded mid-lane skirmishers
                // while still reacting instantly to genuine close-range invaders (<= 13b with LOS or <= 8.5b)!
                if (dedicatedPveTask && !e.hasLineOfSight && dist > 8.5) {
                    continue;
                }
                // Wave-first laning discipline: if an active enemy minion wave is dying right near us,
                // DO NOT abandon the wave to chase a healthy enemy off-lane OR behind a wall/hill!
                if (activeWaveMinion != null) {
                    float eHpRatio = e.lastKnownHp / Math.max(1f, e.lastKnownMaxHp);
                    double distFromWave = e.lastKnownPos.distanceTo(activeWaveMinion.pos());
                    boolean urgentPeel = urgentAlly != null && e.lastKnownPos.distanceToSqr(urgentAlly.pos()) <= 100.0;
                    boolean killOrCc = (eHpRatio <= 0.30f || e.crowdControlled) && dist <= (e.hasLineOfSight ? 18.0 : 11.0);
                    boolean closeThreat = dist <= waveEngagementCap && (e.hasLineOfSight || dist <= 7.5);
                    boolean nearWaveFight = distFromWave <= 11.5 && dist <= 18.0 && e.hasLineOfSight;
                    if (!urgentPeel && !killOrCc && !closeThreat && !nearWaveFight) {
                        continue;
                    }
                }
                double score = scoreEnemyTarget(obs, self, e, urgentAlly, plan, diff, dist);
                if (score > bestTargetScore) {
                    bestTargetScore = score;
                    bestVisible = e;
                }
            } else if (!dedicatedPveTask
                    && !memory.shouldStopLossPursuit(obs, e)
                    && e.ticksSinceLost(now) <= 36L
                    && e.lastKnownPos.distanceToSqr(self.pos()) <= 324.0) {
                if (bestLost == null || e.lastObservedTick > bestLost.lastObservedTick) {
                    bestLost = e;
                }
            }
        }
        double enemyNearbyAvgHp = nearbyVisibleEnemies == 0 ? 1.0 : enemyHpSum / nearbyVisibleEnemies;

        // 3. Determine desired stance: lethal kill-confirm, team-advantage commit, smart short disengage!
        boolean underEnemyTowerWithoutMinions = isInEnemyTowerDanger(obs, self.pos());
        float recentHpLoss = Math.max(0f, recentHpBaseline - self.hpRatio());
        boolean killConfirmWindow = bestVisible != null
                && !underEnemyTowerWithoutMinions
                && bestVisible.lastKnownHp / Math.max(1f, bestVisible.lastKnownMaxHp) <= 0.24f
                && bestVisible.lastKnownPos.distanceTo(self.pos()) <= (self.role().isRanged() ? 17.0 : 10.0)
                && self.hpRatio() >= 0.18f;
        boolean selfCritical = !killConfirmWindow && shouldRetreat(
                obs, nearbyVisibleEnemies, enemyNearbyAvgHp, recentHpLoss, smoothedDpsRatioPerSec,
                underEnemyTowerWithoutMinions, currentStance == Stance.RETREAT, nearestEnemyDist, plan, diff);

        boolean urgentInterrupt = selfCritical
                || underEnemyTowerWithoutMinions
                || killConfirmWindow
                || (currentStance != Stance.RETREAT && urgentAlly != null && urgentAlly.hpRatio() < 0.35f)
                || (currentStance != Stance.RETREAT && bestVisible != null
                    && (bestVisible.crowdControlled
                        || bestVisible.lastKnownHp / Math.max(1f, bestVisible.lastKnownMaxHp) < 0.24f));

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

        int hystTicks = diff == AiDifficulty.HARD ? 12 : STANCE_HYSTERESIS_TICKS;
        if (desired != currentStance && (now >= stanceLockedUntilTick || urgentInterrupt)) {
            currentStance = desired;
            stanceLockedUntilTick = now + hystTicks;
        }

        // 4. Compute role-specific move goal & aim point.
        if (currentStance == Stance.RETREAT) {
            Vec3 retreatGoal = computeSmartRetreatGoal(obs, self, bestVisible, underEnemyTowerWithoutMinions, diff);
            return new Decision(Stance.RETREAT, bestVisible == null ? null : bestVisible.id,
                    null, retreatGoal, bestVisible == null ? null : bestVisible.lastKnownPos.add(0, 1.0, 0),
                    bestVisible == null ? Vec3.ZERO : bestVisible.lastKnownVel, false, false);
        }

        if (bestVisible != null) {
            currentTargetId = bestVisible.id;
            boolean allowDive = canSafelyDiveTower(obs, bestVisible);
            Vec3 moveGoal = computeCombatPosition(obs, memory, self, bestVisible, urgentAlly, macroGoal, plan, now);
            // Wave-leash check: if an active enemy minion wave is right here and the enemy hero is
            // healthy (>32% HP) and not in close brawl range (>6.5b), stay positioned on the wave!
            if (activeWaveMinion != null && urgentAlly == null) {
                float eHp = bestVisible.lastKnownHp / Math.max(1f, bestVisible.lastKnownMaxHp);
                double eDistSelf = bestVisible.lastKnownPos.distanceTo(self.pos());
                double goalDistFromWave = moveGoal.distanceTo(activeWaveMinion.pos());
                if (eHp > 0.32f && !bestVisible.crowdControlled && eDistSelf > 6.5 && goalDistFromWave > 11.5
                        && macroGoal != null && !isPointInsideEnemyTower(obs, macroGoal)) {
                    moveGoal = macroGoal;
                }
            }
            if (!allowDive && isPointInsideEnemyTower(obs, moveGoal)) {
                // Enemy is under unescorted tower: hold cleanly outside the tower ring / farm wave!
                moveGoal = (macroGoal != null && !isPointInsideEnemyTower(obs, macroGoal))
                        ? macroGoal
                        : keepDistance(self.pos(), bestVisible.lastKnownPos, 13.0);
            }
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
            AiObservation obs,
            AiObservation.SelfState self,
            AiReactionBuffer.TrackedEnemy e,
            AiObservation.AllyHeroView urgentAlly,
            AiTeamCoordinator.TeamPlan teamPlan,
            AiDifficulty diff,
            double dist) {
        double hpRatio = e.lastKnownHp / Math.max(1f, e.lastKnownMaxHp);
        double score = 10.0 - dist * 0.36;

        // Shared Team Focus-Fire bonus: makes all 3 AIs melt the SAME target together!
        if (teamPlan != null && e.id.equals(teamPlan.focusEnemyId())) {
            score += diff == AiDifficulty.HARD ? 9.0 : 5.5;
        }
        // Target inertia (lighter on HARD so instant executes / CC chains swap cleanly).
        if (e.id.equals(currentTargetId)) {
            score += diff == AiDifficulty.HARD ? 1.5 : 2.2;
        }
        // Lethal execute bonus!
        if (hpRatio <= 0.30) score += 7.5 * (1.0 - hpRatio);
        // High-DPS ranged carry pressure!
        if ("luoxia".equals(e.characterId) || "hanze".equals(e.characterId)
                || "yike".equals(e.characterId) || "keheng".equals(e.characterId)) {
            score += 3.2;
        }
        // CC-chain follow-up!
        if (e.crowdControlled && dist <= 18.0) score += 5.5;
        // Privileged cooldown/windup punish (HARD & visible NORMAL)!
        AiObservation.EnemyIntelView intel = obs.intelFor(e.id);
        if (intel != null) {
            if (!intel.escapeSkillReady() && intel.role().isDamageCarry()) score += 5.0;
            if (intel.recalling()) score += 4.5;
            if (intel.drawingBow() || intel.casting()) score += 2.5;
        }
        // Peel enemy diving an endangered ally.
        if (urgentAlly != null && e.lastKnownPos.distanceToSqr(urgentAlly.pos()) <= 64.0) {
            score += 6.0;
        }
        // Prefer targets we actually have clear 3D line-of-sight on (avoid chasing behind hills/pillars!).
        if (!e.hasLineOfSight) {
            score -= 6.5;
        }
        // Ranged heroes must still threaten whoever jumped directly onto them.
        if (self.role().isRanged() && dist < 5.5) score += 3.0;
        return score;
    }

    private void updateRecentBurstWindow(float hpRatio, long now) {
        if (recentHpBaselineTick < 0L || hpRatio > recentHpBaseline) {
            recentHpBaseline = hpRatio;
            recentHpBaselineTick = now;
            smoothedDpsRatioPerSec *= 0.6f;
            return;
        }
        long dt = Math.max(1L, now - recentHpBaselineTick);
        float drop = Math.max(0f, recentHpBaseline - hpRatio);
        float instantDps = drop * (20.0f / dt);
        smoothedDpsRatioPerSec = smoothedDpsRatioPerSec * 0.55f + instantDps * 0.45f;
        if (dt >= 20L) {
            recentHpBaseline = hpRatio;
            recentHpBaselineTick = now;
        }
    }

    private static AiReactionBuffer.TrackedEnemy findNearestVisibleEnemy(
            Vec3 selfPos, Collection<AiReactionBuffer.TrackedEnemy> enemies, double maxRange) {
        AiReactionBuffer.TrackedEnemy best = null;
        double bestDist2 = maxRange * maxRange;
        for (var e : enemies) {
            if (!e.isCurrentlyVisible()) continue;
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
            float dpsRatioPerSec,
            boolean towerDanger,
            boolean alreadyRetreating,
            double nearestEnemyDist,
            AiTeamCoordinator.TeamPlan teamPlan,
            AiDifficulty diff) {
        var self = obs.self();
        if (towerDanger) return true;
        float hp = self.hpRatio();
        float effectiveHpRatio = (self.health() + self.shield()) / Math.max(1.0f, self.maxHealth());
        boolean hasMeaningfulShield = self.shield() >= self.maxHealth() * 0.14f;

        int nearbyCombatAllies = 0;
        double allyHpSum = hp;
        for (var ally : obs.allies()) {
            if (ally.alive() && ally.pos().distanceToSqr(self.pos()) <= 256.0 && ally.hpRatio() >= 0.28f) {
                nearbyCombatAllies++;
                allyHpSum += ally.hpRatio();
            }
        }
        int ourTotal = nearbyCombatAllies + 1;
        double teamNearbyAvgHp = allyHpSum / ourTotal;

        boolean multiEnemy = nearbyEnemies >= 2;
        boolean clearNumberAdvantage = nearbyEnemies >= 1 && ourTotal >= nearbyEnemies + 1;
        boolean teamAdvantage = clearNumberAdvantage
                || (teamPlan != null && (teamPlan.shouldCommitAllIn() || teamPlan.teamPowerAdvantage() >= 1.20f));

        // Disciplined retreat thresholds:
        // - Commit decisively when we have numbers/power advantage (don't flee a winning 3v1 vs Luoxia!).
        // - Still pull back quickly when multi-enemy focus-fired at disadvantage!
        float baseCut = self.role().isFrontline()
                ? (multiEnemy ? (teamAdvantage ? 0.25f : 0.36f) : (clearNumberAdvantage ? 0.18f : 0.24f))
                : (multiEnemy ? (teamAdvantage ? 0.30f : 0.44f) : (clearNumberAdvantage ? 0.22f : 0.28f));

        if (multiEnemy && recentHpLoss >= 0.20f && !clearNumberAdvantage) {
            baseCut += 0.11f;
        }
        if (alreadyRetreating && nearestEnemyDist < 14.0) {
            baseCut += 0.10f;
        }
        if (hp < baseCut && !hasMeaningfulShield) return true;

        // Sustained lethal focus burst check (ONLY when not clearly outnumbering a dying lone enemy!).
        if (nearbyEnemies >= 1 && dpsRatioPerSec >= 0.26f && hp < 0.55f && !clearNumberAdvantage) {
            float ttkSec = effectiveHpRatio / Math.max(0.05f, dpsRatioPerSec);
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

        // Outnumbered (1v2 or 1v3 or 2v3) -> disengage to own tower/allies instead of feeding!
        if (nearbyEnemies > ourTotal) {
            if (hp < 0.52f || teamNearbyAvgHp + 0.14 < enemyNearbyAvgHp) return true;
        }

        // Clearly losing multi-enemy clash (2v2 / 3v3) -> tactical disengage!
        if (multiEnemy && teamNearbyAvgHp < 0.40 && enemyNearbyAvgHp > teamNearbyAvgHp + 0.24) {
            return true;
        }
        return false;
    }

    /**
     * Smart tactical retreat:
     * - If locked by an unescorted enemy tower, sprint radially OUT of the tower ring first!
     * - If mid-HP (>=30%) during a clash, peel back ~12-16b toward own front tower / healthy allies
     *   (and dodge incoming projectiles!) instead of abandoning the lane for 45s to fountain!
     * - If critically low (<30%), head cleanly toward own fountain!
     */
    private static Vec3 computeSmartRetreatGoal(
            AiObservation obs,
            AiObservation.SelfState self,
            AiReactionBuffer.TrackedEnemy pursuer,
            boolean towerDanger,
            AiDifficulty diff) {
        Vec3 dodgeOffset = computeProjectileDodgeOffset(obs, self.pos(), diff);
        if (towerDanger) {
            AiObservation.ObjectiveView dangerTower = findDangerEnemyTower(obs, self.pos());
            if (dangerTower != null) {
                Vec3 outFromTower = self.pos().subtract(dangerTower.pos()).multiply(1, 0, 1);
                Vec3 towardHome = obs.arena().ownFountain().subtract(self.pos()).multiply(1, 0, 1);
                Vec3 escapeDir = outFromTower.lengthSqr() > 1.0E-4 ? outFromTower.normalize() : Vec3.ZERO;
                if (towardHome.lengthSqr() > 1.0E-4) {
                    escapeDir = escapeDir.scale(0.60).add(towardHome.normalize().scale(0.40));
                }
                if (escapeDir.lengthSqr() > 1.0E-4) {
                    double r = (dangerTower.towerRange() > 0 ? dangerTower.towerRange() : 10.5) + 4.5;
                    return dangerTower.pos().add(escapeDir.normalize().scale(r));
                }
            }
        }
        // Tactical short peel when not critically low: step back toward own frontmost tower (keeps XP & lets us re-engage!).
        Vec3 safetyAnchor = obs.arena().ownFountain();
        if (self.hpRatio() >= 0.30f) {
            AiObservation.ObjectiveView ownTower = obs.objectives().stream()
                    .filter(o -> o.faction() == self.faction() && o.isTower())
                    .min(java.util.Comparator.comparingInt(AiObservation.ObjectiveView::tier))
                    .orElse(null);
            if (ownTower != null && self.pos().distanceToSqr(ownTower.pos()) > 49.0) {
                safetyAnchor = ownTower.pos();
            }
        }
        if (pursuer != null && self.pos().distanceToSqr(safetyAnchor) > 100.0) {
            Vec3 away = self.pos().subtract(pursuer.lastKnownPos).multiply(1, 0, 1);
            if (away.lengthSqr() > 1.0E-4) {
                return self.pos().add(away.normalize().scale(9.0)).lerp(safetyAnchor, 0.62).add(dodgeOffset.scale(0.7));
            }
        }
        return safetyAnchor.add(dodgeOffset.scale(0.5));
    }

    private static Vec3 computeCombatPosition(
            AiObservation obs,
            AiReactionBuffer memory,
            AiObservation.SelfState self,
            AiReactionBuffer.TrackedEnemy target,
            AiObservation.AllyHeroView urgentAlly,
            Vec3 fallback,
            AiTeamCoordinator.TeamPlan teamPlan,
            long now) {
        Vec3 ePos = target.lastKnownPos;
        Vec3 eVel = target.lastKnownVel == null ? Vec3.ZERO : target.lastKnownVel;
        AiDifficulty diff = memory == null ? AiDifficulty.NORMAL : memory.difficulty();

        // 1. Live custom projectile sidestep + privileged enemy bow-draw/cast-windup juke!
        Vec3 dodgeOffset = computeProjectileDodgeOffset(obs, self.pos(), diff);
        if (dodgeOffset.lengthSqr() < 1.0E-4 && diff == AiDifficulty.HARD) {
            dodgeOffset = computeWindupJukeOffset(obs, self.pos(), now, self.playerId().hashCode());
        }
        boolean activelyDodging = dodgeOffset.lengthSqr() > 1.0E-4;

        if (urgentAlly != null && (self.role() == AiHeroPool.Role.SUPPORT || self.role().isFrontline())) {
            return urgentAlly.pos().lerp(ePos, self.role().isFrontline() ? 0.55 : 0.25).add(dodgeOffset);
        }

        double dist = self.pos().distanceTo(ePos);
        // Purposeful lateral weave during active mid-range exchanges (agile on HARD, calm on NORMAL).
        long strafePeriod = diff == AiDifficulty.HARD ? 16L : 28L;
        int strafeSign = (((now / strafePeriod) + Math.abs(self.playerId().hashCode())) & 1L) == 0L ? 1 : -1;
        Vec3 toEnemy = ePos.subtract(self.pos()).multiply(1, 0, 1);
        Vec3 lateral = (!activelyDodging && dist <= 16.5 && toEnemy.lengthSqr() > 1.0E-4)
                ? new Vec3(-toEnemy.z, 0, toEnemy.x).normalize().scale(strafeSign)
                : Vec3.ZERO;

        // If a solid wall/pillar/hill blocks 3D projectile line-of-sight to our focus target,
        // NEVER stand still strafing behind rock firing into walls — advance along walkable path
        // toward the enemy until a clean shooting angle opens up!
        if (!target.hasLineOfSight) {
            return ePos.add(dodgeOffset);
        }

        // If we are the assigned flanker and still far (>14b) from focus target, route via the side flank waypoint!
        if (diff == AiDifficulty.HARD && teamPlan != null
                && self.playerId().equals(teamPlan.flankerId())
                && teamPlan.flankWaypoint() != null
                && dist > 15.0
                && self.pos().distanceToSqr(teamPlan.flankWaypoint()) > 36.0) {
            return teamPlan.flankWaypoint().add(dodgeOffset);
        }

        // Intercept lead position for melees chasing a kiting target!
        Vec3 interceptTarget = (diff != AiDifficulty.EASY && eVel.horizontalDistanceSqr() > 0.002)
                ? ePos.add(eVel.x * 4.0, 0, eVel.z * 4.0)
                : ePos;

        Vec3 baseGoal = switch (self.role()) {
            case RANGED_DPS -> {
                // Luoxia optimal sweet-spot kiting band [11.5 .. 16.5]: kite away aggressively if melee closes < 10.5b!
                if (dist < 10.5) {
                    yield keepDistance(self.pos(), ePos, 13.5);
                }
                if (dist <= 16.0) {
                    yield (diff != AiDifficulty.EASY && !activelyDodging)
                            ? self.pos().add(lateral.scale(diff == AiDifficulty.HARD ? 3.2 : 2.0))
                            : self.pos();
                }
                yield keepDistance(self.pos(), ePos, 13.5);
            }
            case MAGE -> {
                // Hanze optimal frost-poke band [9.0 .. 13.5]: kite back from melee divers, strafe cleanly!
                if (dist < 8.5) {
                    yield keepDistance(self.pos(), ePos, 11.5);
                }
                if (dist <= 13.5) {
                    yield (diff != AiDifficulty.EASY && !activelyDodging)
                            ? self.pos().add(lateral.scale(diff == AiDifficulty.HARD ? 3.0 : 1.8))
                            : self.pos();
                }
                yield keepDistance(self.pos(), ePos, 10.8);
            }
            case SUPPORT -> {
                Vec3 anchor = obs.allies().stream()
                        .filter(AiObservation.AllyHeroView::alive)
                        .filter(a -> a.pos().distanceToSqr(self.pos()) <= 484.0)
                        .min(java.util.Comparator.comparingDouble(a -> a.pos().distanceToSqr(ePos)))
                        .map(AiObservation.AllyHeroView::pos)
                        .orElse(null);
                Vec3 pos;
                if (anchor != null) {
                    Vec3 behindDir = obs.arena().ownFountain().subtract(anchor).multiply(1, 0, 1);
                    pos = behindDir.lengthSqr() > 1.0E-4
                            ? anchor.add(behindDir.normalize().scale(4.5))
                            : anchor;
                } else {
                    pos = keepDistance(self.pos(), ePos, 10.5);
                }
                if (dist < 7.0) {
                    pos = keepDistance(self.pos(), ePos, 9.5);
                }
                yield pos;
            }
            case ASSASSIN -> {
                // Close decisively onto intercept point with aggressive weave while crossing ranged kill-zone!
                Vec3 chase = keepDistance(self.pos(), interceptTarget, 1.7);
                if (diff != AiDifficulty.EASY && dist >= 4.5 && dist <= 17.0) {
                    chase = chase.add(lateral.scale(diff == AiDifficulty.HARD ? 2.8 : 1.5));
                }
                yield chase;
            }
            case VANGUARD, BRUISER -> {
                Vec3 chase = keepDistance(self.pos(), interceptTarget, 1.8);
                if (diff != AiDifficulty.EASY && dist >= 5.0 && dist <= 16.0) {
                    chase = chase.add(lateral.scale(diff == AiDifficulty.HARD ? 2.4 : 1.2));
                }
                yield chase;
            }
        };
        Vec3 finalGoal = baseGoal.add(dodgeOffset);
        // Never project strafe/kite/dodge moveGoals into a wall, planter, or railing pocket!
        AiArenaNavGrid grid = AiArenaNavGrid.active();
        if (grid != null && !grid.isFineTileWalkable(finalGoal)) {
            if (grid.isFineTileWalkable(baseGoal)) {
                finalGoal = baseGoal;
            } else {
                finalGoal = grid.snapToWalkable(finalGoal);
            }
        }
        return finalGoal;
    }

    /** Computes a lateral dodge offset away from the most imminent incoming enemy projectile trajectory. */
    private static Vec3 computeProjectileDodgeOffset(
            AiObservation obs, Vec3 selfPos, AiDifficulty diff) {
        if (diff == AiDifficulty.EASY || obs.visibleHazards().isEmpty()) {
            return Vec3.ZERO;
        }
        double scale = diff == AiDifficulty.HARD ? 3.8 : 2.3;
        Vec3 bestOffset = Vec3.ZERO;
        double bestUrgency = Double.POSITIVE_INFINITY;

        for (var h : obs.visibleHazards()) {
            Vec3 dir = h.approxDirection().multiply(1, 0, 1);
            if (dir.lengthSqr() < 1.0E-4) continue;
            dir = dir.normalize();
            Vec3 toSelf = selfPos.subtract(h.center()).multiply(1, 0, 1);
            double along = toSelf.dot(dir);
            if (along < 0.3 || along > 18.0) continue;
            Vec3 closest = dir.scale(along);
            Vec3 perp = toSelf.subtract(closest);
            double missDist = perp.length();
            if (missDist > h.radius() + 1.35) continue;
            if (along < bestUrgency) {
                bestUrgency = along;
                Vec3 side = missDist > 0.12 ? perp.normalize() : new Vec3(-dir.z, 0, dir.x);
                bestOffset = side.scale(scale);
            }
        }
        return bestOffset;
    }

    /** Privileged HARD juke: sidesteps perpendicular to an enemy holding bow draw or cast windup aimed at us! */
    private static Vec3 computeWindupJukeOffset(AiObservation obs, Vec3 selfPos, long now, int salt) {
        for (var intel : obs.privilegedEnemyIntel()) {
            if (!intel.alive() || !intel.facingSelf()) continue;
            if (!intel.drawingBow() && !intel.casting()) continue;
            double d2 = intel.pos().distanceToSqr(selfPos);
            if (d2 < 9.0 || d2 > 484.0) continue;
            Vec3 toSelf = selfPos.subtract(intel.pos()).multiply(1, 0, 1);
            if (toSelf.lengthSqr() < 1.0E-4) continue;
            Vec3 fwd = toSelf.normalize();
            int sign = (((now / 9L) + Math.abs(salt)) & 1L) == 0L ? 1 : -1;
            return new Vec3(-fwd.z * sign, 0, fwd.x * sign).scale(3.1);
        }
        return Vec3.ZERO;
    }

    private static Vec3 keepDistance(Vec3 selfPos, Vec3 targetPos, double idealRange) {
        Vec3 delta = selfPos.subtract(targetPos).multiply(1, 0, 1);
        double dist = delta.length();
        if (dist < 1.0E-4) return selfPos;
        return targetPos.add(delta.scale(idealRange / dist));
    }

    public static boolean isInEnemyTowerDanger(AiObservation obs, Vec3 pos) {
        return findDangerEnemyTower(obs, pos) != null;
    }

    private static AiObservation.ObjectiveView findDangerEnemyTower(AiObservation obs, Vec3 pos) {
        AiObservation.ObjectiveView fallback = null;
        for (var obj : obs.objectives()) {
            if (!obj.isTower() || obj.faction() == obs.self().faction()) continue;
            double r = obj.towerRange() > 0 ? obj.towerRange() : 10.5;
            if (pos.distanceToSqr(obj.pos()) > r * r) continue;
            if (obs.self().playerId().equals(obj.towerLockTarget())) return obj;
            if (!hasAlliedMinionUnderTower(obs, obj)) fallback = obj;
        }
        return fallback;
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
            boolean lethal = target.lastKnownHp / Math.max(1f, target.lastKnownMaxHp) < 0.22f;
            return (hasMinions && obs.self().hpRatio() > 0.45f) || (lethal && obs.self().hpRatio() > 0.58f);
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

    /**
     * Finds the nearest farmable enemy lane minion within 30 blocks (not under an unescorted enemy tower,
     * and prioritizing low-HP minions about to die for XP/gold). Returns null when no active wave is near.
     */
    private static AiObservation.ObjectiveView findActiveWaveMinion(AiObservation obs) {
        Vec3 selfPos = obs.self().pos();
        AiObservation.ObjectiveView best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (var obj : obs.objectives()) {
            if (!obj.isMinion() || obj.faction() == obs.self().faction()) continue;
            double d2 = obj.pos().distanceToSqr(selfPos);
            if (d2 > 900.0) continue; // within 30 blocks
            if (isPointInsideEnemyTower(obs, obj.pos())) {
                boolean escorted = false;
                for (var t : obs.objectives()) {
                    if (t.isTower() && t.faction() != obs.self().faction()
                            && obj.pos().distanceToSqr(t.pos()) <= (t.towerRange() > 0 ? t.towerRange() : 10.5) * (t.towerRange() > 0 ? t.towerRange() : 10.5)
                            && hasAlliedMinionUnderTower(obs, t)) {
                        escorted = true;
                        break;
                    }
                }
                if (!escorted) continue;
            }
            double score = (1.0 - obj.hpRatio()) * 20.0 - Math.sqrt(d2) * 0.4;
            if (score > bestScore) {
                bestScore = score;
                best = obj;
            }
        }
        return best;
    }
}
