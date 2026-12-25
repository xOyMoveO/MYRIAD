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
    private long stanceLockedUntilTick = -1L;
    private UUID currentTargetId;

    // Rolling 1-second (20 ticks) HP & incoming DPS tracker for TTK vs escape-time survival checks.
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
        return evaluate(obs, memory, macroGoal, false, now);
    }

    /**
     * Evaluates encounter micro with optional latched base-recovery commitment ({@code recoveringToFountain}).
     * When recovering to fountain, the AI will NEVER U-turn to follow respawned allies or re-engage
     * until healthy again.
     */
    public Decision evaluate(
            AiObservation obs,
            AiReactionBuffer memory,
            Vec3 macroGoal,
            boolean recoveringToFountain,
            long now) {
        if (obs == null || !obs.self().alive()) {
            return new Decision(Stance.RETREAT, null, null, macroGoal, null, Vec3.ZERO, false, false);
        }
        var self = obs.self();
        updateRecentBurstWindow(self.hpRatio(), now);
        var enemies = memory.trackedEnemies();

        // Hard recovery latch: walk ALL THE WAY onto the actual 6-block fountain healing pad (dist <= 3.5b),
        // NOT stopping at the 10-block shop radius edge where fountain healing doesn't tick!
        if (recoveringToFountain) {
            currentStance = Stance.RETREAT;
            stanceLockedUntilTick = now + STANCE_HYSTERESIS_TICKS;
            AiReactionBuffer.TrackedEnemy nearestPursuer = findNearestVisibleEnemy(self.pos(), enemies, 16.0);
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
        double enemyHpSum = 0.0;
        double nearestEnemyDist = Double.POSITIVE_INFINITY;

        for (var e : enemies) {
            if (e.isCurrentlyVisible()) {
                double dist = e.lastKnownPos.distanceTo(self.pos());
                if (dist < nearestEnemyDist) nearestEnemyDist = dist;
                if (dist <= 22.0) {
                    nearbyVisibleEnemies++;
                    enemyHpSum += e.lastKnownHp / Math.max(1f, e.lastKnownMaxHp);
                }
                // Match VisionSystem.PLAYER_VISION_RADIUS (40b) so AIs under their tower actively contest/collapse
                // on a lone enemy pushing mid instead of passively ignoring enemies at 29..38 blocks!
                if (dist > 38.0) continue;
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
        double enemyNearbyAvgHp = nearbyVisibleEnemies == 0 ? 1.0 : enemyHpSum / nearbyVisibleEnemies;

        // 3. Determine desired stance with early teamfight survival (TTK vs escape time) & 1.0-1.5s hysteresis.
        boolean underEnemyTowerWithoutMinions = isInEnemyTowerDanger(obs, self.pos());
        float recentHpLoss = Math.max(0f, recentHpBaseline - self.hpRatio());
        boolean selfCritical = shouldRetreat(
                obs, nearbyVisibleEnemies, enemyNearbyAvgHp, recentHpLoss, smoothedDpsRatioPerSec,
                underEnemyTowerWithoutMinions, currentStance == Stance.RETREAT, nearestEnemyDist);
        boolean urgentInterrupt = selfCritical
                || underEnemyTowerWithoutMinions
                || (currentStance != Stance.RETREAT && urgentAlly != null && urgentAlly.hpRatio() < 0.35f)
                || (currentStance != Stance.RETREAT && bestVisible != null
                    && bestVisible.lastKnownHp / Math.max(1f, bestVisible.lastKnownMaxHp) < 0.22f);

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
            if (underEnemyTowerWithoutMinions) {
                // Locked by or inside an unescorted enemy tower: sprint radially OUT of the tower toward own fountain!
                AiObservation.ObjectiveView dangerTower = findDangerEnemyTower(obs, self.pos());
                if (dangerTower != null) {
                    Vec3 outFromTower = self.pos().subtract(dangerTower.pos()).multiply(1, 0, 1);
                    Vec3 towardHome = obs.arena().ownFountain().subtract(self.pos()).multiply(1, 0, 1);
                    Vec3 escapeDir = outFromTower.lengthSqr() > 1.0E-4 ? outFromTower.normalize() : Vec3.ZERO;
                    if (towardHome.lengthSqr() > 1.0E-4) {
                        escapeDir = escapeDir.scale(0.60).add(towardHome.normalize().scale(0.40));
                    }
                    if (escapeDir.lengthSqr() > 1.0E-4) {
                        double r = (dangerTower.towerRange() > 0 ? dangerTower.towerRange() : 10.5) + 4.0;
                        retreatGoal = dangerTower.pos().add(escapeDir.normalize().scale(r));
                    }
                }
            } else if (bestVisible != null && self.pos().distanceToSqr(obs.arena().ownFountain()) > 400.0) {
                // Blend away from pursuer with direct line toward own fountain so escape never stalls.
                Vec3 away = self.pos().subtract(bestVisible.lastKnownPos).multiply(1, 0, 1);
                if (away.lengthSqr() > 1.0E-4) {
                    retreatGoal = self.pos().add(away.normalize().scale(8.0)).lerp(obs.arena().ownFountain(), 0.65);
                }
            }
            return new Decision(Stance.RETREAT, bestVisible == null ? null : bestVisible.id,
                    null, retreatGoal, bestVisible == null ? null : bestVisible.lastKnownPos.add(0, 1.0, 0),
                    bestVisible == null ? Vec3.ZERO : bestVisible.lastKnownVel, false, false);
        }

        if (bestVisible != null) {
            currentTargetId = bestVisible.id;
            boolean allowDive = canSafelyDiveTower(obs, bestVisible);
            Vec3 moveGoal = computeCombatPosition(obs, memory, self, bestVisible, urgentAlly, macroGoal, now);
            if (!allowDive && isPointInsideEnemyTower(obs, moveGoal)) {
                // Enemy is hiding under an unescorted enemy tower: farm the wave / hold right outside tower range
                // instead of repeatedly face-checking the tower ring and bouncing back!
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
        // Priority bonus against exposed carries (marksman/mage) so AIs pressure high-DPS ranged threats!
        if ("luoxia".equals(e.characterId) || "hanze".equals(e.characterId) || "yike".equals(e.characterId)) {
            score += 2.0;
        }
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
            double nearestEnemyDist) {
        var self = obs.self();
        if (towerDanger) return true;
        float hp = self.hpRatio();
        float effectiveHpRatio = (self.health() + self.shield()) / Math.max(1.0f, self.maxHealth());
        boolean hasMeaningfulShield = self.shield() >= self.maxHealth() * 0.14f;

        // Count nearby combat-capable allies (within 15 blocks AND >= 30% HP — don't count dying/fountain allies!).
        int nearbyCombatAllies = 0;
        double allyHpSum = hp;
        for (var ally : obs.allies()) {
            if (ally.alive() && ally.pos().distanceToSqr(self.pos()) <= 225.0 && ally.hpRatio() >= 0.30f) {
                nearbyCombatAllies++;
                allyHpSum += ally.hpRatio();
            }
        }
        int ourTotal = nearbyCombatAllies + 1;
        double teamNearbyAvgHp = allyHpSum / ourTotal;

        // Multi-enemy teamfight awareness: pull back BEFORE dying instead of fighting to 0% HP while 3v3!
        // Conversely, when we clearly outnumber the enemy (e.g. 3v1 or 2v1), stay aggressive instead of timidly fleeing!
        boolean multiEnemy = nearbyEnemies >= 2;
        boolean clearNumberAdvantage = nearbyEnemies >= 1 && ourTotal >= nearbyEnemies + 1;
        float baseCut = self.role().isFrontline()
                ? (multiEnemy ? 0.38f : (clearNumberAdvantage ? 0.22f : 0.26f))
                : (multiEnemy ? 0.46f : (clearNumberAdvantage ? 0.28f : 0.32f));

        // Compensate for fair reaction latency when taking heavy focus burst (>=20% HP lost in 1s).
        if (multiEnemy && recentHpLoss >= 0.20f) {
            baseCut += 0.10f;
        }
        // If already retreating, require higher HP (hysteresis) OR clear distance before re-engaging!
        if (alreadyRetreating && nearestEnemyDist < 14.0) {
            baseCut += 0.12f;
        }
        if (hp < baseCut && !hasMeaningfulShield) return true;

        // TTK vs Escape Time check: under sustained heavy DPS (>=24% max HP/sec), disengage before TTK drops below escape margin!
        if (nearbyEnemies >= 1 && dpsRatioPerSec >= 0.24f && hp < 0.62f) {
            float ttkSec = effectiveHpRatio / Math.max(0.05f, dpsRatioPerSec);
            double distToFountain = self.pos().distanceTo(obs.arena().ownFountain());
            float escapeMarginSec = (float) Math.min(2.4, Math.max(1.1, distToFountain / 18.0));
            if (ttkSec < escapeMarginSec && !(nearbyEnemies == 1 && ourTotal >= 2 && enemyNearbyAvgHp < 0.35)) {
                return true;
            }
        }

        // Outnumbered (even 1v2 or 2v3) -> disengage early instead of waiting for a teammate to die!
        if (nearbyEnemies > ourTotal) {
            if (hp < 0.62f || teamNearbyAvgHp + 0.12 < enemyNearbyAvgHp) return true;
        }

        // Equal-numbers multi-enemy clash (2v2 / 3v3) that we are clearly losing on HP -> disengage as a team!
        if (multiEnemy && teamNearbyAvgHp < 0.42 && enemyNearbyAvgHp > teamNearbyAvgHp + 0.22) {
            return true;
        }
        return false;
    }

    private static Vec3 computeCombatPosition(
            AiObservation obs,
            AiReactionBuffer memory,
            AiObservation.SelfState self,
            AiReactionBuffer.TrackedEnemy target,
            AiObservation.AllyHeroView urgentAlly,
            Vec3 fallback,
            long now) {
        Vec3 ePos = target.lastKnownPos;
        var diff = memory == null ? com.myriad.game.ai.AiDifficulty.NORMAL : memory.difficulty();

        // Context-steering hazard sidestep (strictly reads causally delayed visibleHazards; active on NORMAL/HARD).
        Vec3 dodgeOffset = computeProjectileDodgeOffset(obs, self.pos(), diff);
        boolean activelyDodging = dodgeOffset.lengthSqr() > 1.0E-4;

        if (urgentAlly != null && (self.role() == AiHeroPool.Role.SUPPORT || self.role().isFrontline())) {
            // Stand between endangered ally and threat to peel/body-block.
            return urgentAlly.pos().lerp(ePos, self.role().isFrontline() ? 0.55 : 0.25).add(dodgeOffset);
        }

        double dist = self.pos().distanceTo(ePos);
        // Periodic lateral strafe sign alternating every ~1.2s (suppressed while actively dodging a projectile so they never cancel!).
        int strafeSign = (((now / 24L) + Math.abs(self.playerId().hashCode())) & 1L) == 0L ? 1 : -1;
        Vec3 toEnemy = ePos.subtract(self.pos()).multiply(1, 0, 1);
        Vec3 lateral = (!activelyDodging && toEnemy.lengthSqr() > 1.0E-4)
                ? new Vec3(-toEnemy.z, 0, toEnemy.x).normalize().scale(strafeSign)
                : Vec3.ZERO;

        Vec3 baseGoal = switch (self.role()) {
            case RANGED_DPS -> {
                // Comfortable range band [9.5..14.0]: hold steady or smooth strafe instead of 0.2b micro-twitching!
                if (dist >= 9.5 && dist <= 14.0) {
                    yield (diff == com.myriad.game.ai.AiDifficulty.HARD && !activelyDodging)
                            ? self.pos().add(lateral.scale(3.0))
                            : self.pos();
                }
                yield keepDistance(self.pos(), ePos, 11.5);
            }
            case MAGE -> {
                if (dist >= 7.8 && dist <= 12.2) {
                    yield (diff == com.myriad.game.ai.AiDifficulty.HARD && !activelyDodging)
                            ? self.pos().add(lateral.scale(2.8))
                            : self.pos();
                }
                yield keepDistance(self.pos(), ePos, 9.5);
            }
            case SUPPORT -> {
                // Anchor at a fixed 4.0 blocks behind the nearest combat ally (NEVER lerp 0.22 toward fountain,
                // which pulled supports 13+ blocks back between friendly towers!).
                Vec3 anchor = obs.allies().stream()
                        .filter(AiObservation.AllyHeroView::alive)
                        .filter(a -> a.pos().distanceToSqr(self.pos()) <= 400.0)
                        .min(java.util.Comparator.comparingDouble(a -> a.pos().distanceToSqr(ePos)))
                        .map(AiObservation.AllyHeroView::pos)
                        .orElse(null);
                Vec3 pos;
                if (anchor != null) {
                    Vec3 behindDir = obs.arena().ownFountain().subtract(anchor).multiply(1, 0, 1);
                    pos = behindDir.lengthSqr() > 1.0E-4
                            ? anchor.add(behindDir.normalize().scale(4.0))
                            : anchor;
                } else {
                    pos = keepDistance(self.pos(), ePos, 9.5);
                }
                if (dist < 6.5) {
                    pos = keepDistance(self.pos(), ePos, 8.5);
                }
                yield pos;
            }
            case ASSASSIN -> {
                // Close decisively into melee strike range (1.8b) instead of hovering helplessly at 5.5b!
                // On HARD/NORMAL, weave slightly laterally while closing 5..14b so ranged arrows whiff!
                Vec3 chase = keepDistance(self.pos(), ePos, 1.8);
                if (diff != com.myriad.game.ai.AiDifficulty.EASY && dist >= 5.0 && dist <= 14.0) {
                    chase = chase.add(lateral.scale(diff == com.myriad.game.ai.AiDifficulty.HARD ? 2.4 : 1.2));
                }
                yield chase;
            }
            case VANGUARD, BRUISER -> {
                // Close cleanly into melee reach (1.9b) with light lateral weave when approaching ranged foes!
                Vec3 chase = keepDistance(self.pos(), ePos, 1.9);
                if (diff == com.myriad.game.ai.AiDifficulty.HARD && dist >= 5.5 && dist <= 14.0) {
                    chase = chase.add(lateral.scale(2.0));
                }
                yield chase;
            }
        };
        return baseGoal.add(dodgeOffset);
    }

    /** Computes a fair-vision lateral dodge offset away from incoming visible enemy projectiles. */
    private static Vec3 computeProjectileDodgeOffset(
            AiObservation obs, Vec3 selfPos, com.myriad.game.ai.AiDifficulty diff) {
        if (diff == com.myriad.game.ai.AiDifficulty.EASY || obs.visibleHazards().isEmpty()) {
            return Vec3.ZERO;
        }
        double scale = diff == com.myriad.game.ai.AiDifficulty.HARD ? 3.2 : 1.8;
        for (var h : obs.visibleHazards()) {
            Vec3 dir = h.approxDirection().multiply(1, 0, 1);
            if (dir.lengthSqr() < 1.0E-4) continue;
            dir = dir.normalize();
            Vec3 toSelf = selfPos.subtract(h.center()).multiply(1, 0, 1);
            double along = toSelf.dot(dir);
            if (along < 0.5 || along > 14.0) continue; // Moving away or too far
            Vec3 closest = dir.scale(along);
            Vec3 perp = toSelf.subtract(closest);
            double missDist = perp.length();
            if (missDist > h.radius() + 1.1) continue; // Already clear of projectile line
            // Sidestep perpendicular away from the projectile trajectory.
            Vec3 side = missDist > 0.15 ? perp.normalize() : new Vec3(-dir.z, 0, dir.x);
            return side.scale(scale);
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
            // Locked directly onto us -> highest priority immediate danger!
            if (obs.self().playerId().equals(obj.towerLockTarget())) return obj;
            // Inside tower range without allied minions tanking -> danger!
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
