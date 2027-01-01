package com.myriad.game.ai.engine;

import net.minecraft.server.level.ServerPlayer;

import com.myriad.character.ability.SkillChargeSystem;
import com.myriad.game.ai.AiMotionController;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Exact 1-block navigator backed by {@link AiArenaNavGrid}'s pre-baked collision graph, O(1)
 * landmark Flow Fields, exact Ice Wall OBB avoidance, and non-blocking throttled replans so AIs
 * never stall on ceilings/alcoves/cliffs and NEVER cause global budget freezes.
 */
public final class AiNavigator {
    private static final int[][] CARDINAL_AND_DIAG = {
            {1, 0}, {-1, 0}, {0, 1}, {0, -1},
            {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
    };
    private static final double[] BODY_RAY_HEIGHTS = {0.25, 0.85, 1.65};
    private static final int LOCAL_DETOUR_NODES = 1024;
    private static final long MACRO_REFRESH_TICKS = 45L;
    private static final double[] STEP_PROBES = {0.55, 0.85};
    // MC 26.3 flat stone, 12 ticks per jump: ground sprint overtakes held jump between .135 and .136.
    private static final double FLAT_SPRINT_CROSSOVER = 0.1357;
    private static final Identifier SPRINT_MODIFIER = Identifier.withDefaultNamespace("sprinting");

    private List<Vec3> macroPath = List.of();
    private int macroCursor = 0;
    private Vec3 lastMacroGoal;
    private Vec3 retainedStep;
    private Integer lastMacroWall;
    private long lastMacroPlanTick = -1_000_000L;

    private List<Vec3> localPath = List.of();
    private int pathCursor = 0;
    private Vec3 lastGoal;
    private int failedFrom = -1;
    private long lastPlanTick = -1_000_000L;

    private Vec3 progressAnchor;
    private long progressAnchorTick = -1_000_000L;
    private double minimumProgress;
    private boolean reversedInAir;
    private Vec3 prevTickPos;
    private Vec3 lastDesiredDir;
    private boolean lastCommandedMove = false;
    private int horizCollisionStreak = 0;
    private int escapeCollisionStreak = 0;
    private int stuckStage = 0;
    private int escapeAttempt = 0;
    private int sidestepDir = 1;
    private long sidestepUntilTick = -1L;
    private Vec3 pocketEscapeTarget;
    private long pocketEscapeUntilTick = -1L;
    private boolean settledAtGoal = false;
    private Vec3 previousDestination;
    private boolean previousAvoidTowers;
    private AiArenaNavGrid routeGrid;

    /** Online D*-Lite style temporary avoidance memory for tiles that physically triggered horizontalCollision. */
    private final Map<Integer, Long> tempBlockedTiles = new LinkedHashMap<>(24, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Integer, Long> eldest) {
            return size() > 16;
        }
    };

    public record NavCommand(AiMotionController.MoveInput move, float desiredYaw, boolean narrowBridgeChoke) {}

    public void reset() {
        clearRoute();
        routeGrid = null;
        sidestepDir = 1;
        tempBlockedTiles.clear();
    }

    /** Drop path cursors and progress sensors together without forgetting real obstacles. */
    private void clearRoute() {
        macroPath = List.of();
        macroCursor = 0;
        lastMacroGoal = null;
        retainedStep = null;
        lastMacroWall = null;
        lastMacroPlanTick = -1_000_000L;
        localPath = List.of();
        pathCursor = 0;
        lastGoal = null;
        failedFrom = -1;
        lastPlanTick = -1_000_000L;
        progressAnchor = null;
        progressAnchorTick = -1_000_000L;
        minimumProgress = 0;
        reversedInAir = false;
        prevTickPos = null;
        lastDesiredDir = null;
        lastCommandedMove = false;
        horizCollisionStreak = 0;
        escapeCollisionStreak = 0;
        stuckStage = 0;
        escapeAttempt = 0;
        sidestepUntilTick = -1L;
        pocketEscapeTarget = null;
        pocketEscapeUntilTick = -1L;
        settledAtGoal = false;
        previousDestination = null;
    }

    public int stuckStage() {
        return stuckStage;
    }

    /** Dynamic lane waypoint helper & fallback when the runtime navgrid is unavailable. */
    public static Vec3 nextStrategicWaypoint(AiObservation obs, Vec3 target) {
        List<Vec3> lane = obs.arena().laneWaypoints();
        if (lane == null || lane.size() < 2) return target;
        Vec3 pos = obs.self().pos();
        double distToTargetSqr = pos.distanceToSqr(target);
        if (distToTargetSqr <= 144.0) return target;
        int selfIdx = nearestWaypointIndex(lane, pos);
        int goalIdx = nearestWaypointIndex(lane, target);
        if (selfIdx == goalIdx) return target;
        int stepIdx = Math.clamp(selfIdx + Integer.compare(goalIdx, selfIdx), 0, lane.size() - 1);
        Vec3 candidate = lane.get(stepIdx);
        return candidate.distanceToSqr(target) >= distToTargetSqr ? target : candidate;
    }

    private static int nearestWaypointIndex(List<Vec3> lane, Vec3 point) {
        int best = 0;
        double bestDist = Double.POSITIVE_INFINITY;
        for (int i = 0; i < lane.size(); i++) {
            double d = lane.get(i).distanceToSqr(point);
            if (d < bestDist) {
                bestDist = d;
                best = i;
            }
        }
        return best;
    }

    public NavCommand step(
            ServerLevel level,
            ServerPlayer self,
            AiObservation obs,
            Vec3 rawGoal,
            boolean avoidEnemyTowers,
            boolean allowReplan,
            long now) {
        return step(level, self, obs, rawGoal, avoidEnemyTowers, allowReplan, now, false);
    }

    NavCommand step(ServerLevel level, ServerPlayer self, AiObservation obs, Vec3 rawGoal,
            boolean avoidEnemyTowers, boolean allowReplan, long now, boolean navigatingRetreat) {
        if (rawGoal == null || !obs.self().alive()) {
            clearRoute();
            return new NavCommand(AiMotionController.MoveInput.NONE, self.getYRot(), false);
        }
        Vec3 pos = self.position();
        double rawDistSqr = horizDistSqr(pos, rawGoal);
        double rawVertGap = Math.abs(pos.y - rawGoal.y);
        if (rawDistSqr <= (settledAtGoal ? 1.44 : 0.64) && rawVertGap <= 1.25) {
            // A goal on this tile can be a temporary hold while unloaded chunks split the
            // graph. Keep its normal budgeted refresh alive even if every seat has stopped.
            if (allowReplan) AiArenaNavGrid.advanceWhileHolding(level, obs, now);
            if (!settledAtGoal) clearRoute();
            settledAtGoal = true;
            return new NavCommand(AiMotionController.MoveInput.NONE, self.getYRot(), false);
        }
        settledAtGoal = false;

        // Silence doesn't immobilize a player. A mobile windup retains movement at the
        // server-adjusted speed; the motion controller suppresses sprint and jump.
        var charge = obs.self().casting() ? SkillChargeSystem.view(self) : null;
        boolean stationaryCast = obs.self().casting() && (charge == null || charge.walkFactor() <= 0);
        if (obs.self().stunned() || obs.self().rooted() || stationaryCast || obs.self().dashing()) {
            clearRoute();
            return new NavCommand(AiMotionController.MoveInput.NONE, self.getYRot(), false);
        }

        boolean escapingTower = avoidEnemyTowers && insideEnemyTowerRing(pos, obs);
        boolean effectiveAvoidTowers = avoidEnemyTowers && !escapingTower;
        AiArenaNavGrid grid = AiArenaNavGrid.forNavigation(level, obs, now, allowReplan);
        if (routeGrid != grid) {
            // Tile indices are local to a particular grid origin and width.
            clearRoute();
            tempBlockedTiles.clear();
            routeGrid = grid;
        } else if (previousDestination != null) {
            // Disengage immediately even on a tick without budget for a new A* search.
            double alignment = (previousDestination.x - pos.x) * (rawGoal.x - pos.x)
                    + (previousDestination.z - pos.z) * (rawGoal.z - pos.z);
            if (previousAvoidTowers != effectiveAvoidTowers || alignment <= 0
                    || (prevTickPos != null && horizDistSqr(prevTickPos, pos) > 9.0)) {
                clearRoute();
                reversedInAir = alignment < 0 && !self.onGround();
            }
        }
        // Momentum continues along the old route during a mid-jump reversal. Crossing
        // that same tile on the way back is progress, not a blocked tile. Keep collision checks.
        if (reversedInAir && self.onGround()) {
            progressAnchor = null;
            reversedInAir = false;
        }
        previousDestination = rawGoal;
        previousAvoidTowers = effectiveAvoidTowers;

        // During an incomplete bake only move over a short, independently checked corridor.
        // Never walk toward an unchecked raw goal or an unloaded chunk.
        if (grid == null) {
            Vec3 ahead = nextStrategicWaypoint(obs, rawGoal).subtract(pos).multiply(1, 0, 1);
            double length = ahead.length();
            Vec3 probe = pos.add(ahead.scale(Math.min(1.0, 2.5 / Math.max(0.01, length))));
            if (length < 0.1 || !hasDirectClearWalk(level, self, null, pos, probe, obs,
                    effectiveAvoidTowers, tempBlockedTiles, now)) {
                return new NavCommand(AiMotionController.MoveInput.NONE, self.getYRot(), false);
            }
            float yaw = (float) Math.toDegrees(Mth.atan2(ahead.z, ahead.x)) - 90.0f;
            float rel = (float) Math.toRadians(Mth.wrapDegrees(yaw - self.getYRot()));
            return new NavCommand(new AiMotionController.MoveInput(
                    Mth.cos(rel), -Mth.sin(rel), false, false, false), yaw, false);
        }

        // Lazy prune expired dynamic blocked-tile entries.
        if (!tempBlockedTiles.isEmpty()) {
            tempBlockedTiles.values().removeIf(until -> until <= now);
        }

        // Closed-loop physics sensor: tracks real horizontalCollision + actual displacement every tick
        // so wall/pillar/lantern snags trigger immediate online learning & physics-verified escape (~0.25s)!
        double tickMove2 = prevTickPos != null ? horizDistSqr(pos, prevTickPos) : 1.0;
        if (lastCommandedMove && prevTickPos != null) {
            // Slow windups, item use and crowd slows are real motion constraints. Accumulate
            // a conservative expectation over the window, including the ticks before release.
            double speed = Math.min(0.10, self.getAttributeValue(Attributes.MOVEMENT_SPEED));
            minimumProgress += 0.55 * speed * AiMotionController.itemUseSpeedMultiplier(self);
            if (self.horizontalCollision && tickMove2 < 0.015) {
                horizCollisionStreak++;
            } else {
                horizCollisionStreak = Math.max(0, horizCollisionStreak - 1);
            }
        }

        boolean collisionStall = rawDistSqr > 2.56
                && horizCollisionStreak >= 5
                && (self.onGround() || horizCollisionStreak >= 9);
        boolean progressStall = rawDistSqr > 2.56
                && lastCommandedMove && progressAnchor != null
                && now - progressAnchorTick >= 10L
                && horizDistSqr(pos, progressAnchor) < minimumProgress * minimumProgress;

        if (rawDistSqr <= 2.56) {
            stuckStage = 0;
            escapeAttempt = 0;
            horizCollisionStreak = 0;
            pocketEscapeTarget = null;
            progressAnchor = pos;
            progressAnchorTick = now;
        } else if (progressAnchor == null) {
            progressAnchor = pos;
            progressAnchorTick = now;
        } else if (collisionStall || progressStall) {
            stuckStage = Math.min(3, stuckStage + 1);
            escapeAttempt++;
            horizCollisionStreak = 0;
            escapeCollisionStreak = 0;
            sidestepDir = -sidestepDir;

            // Learn the exact frontier tile that physically blocked us so Fine A* immediately routes around it!
            if (grid != null) {
                int selfIdx = grid.fineIndexAt(pos);
                if (lastDesiredDir != null) {
                    int hitIdx = grid.fineIndexAt(pos.add(lastDesiredDir.scale(0.65)));
                    if (hitIdx >= 0 && hitIdx != selfIdx) {
                        tempBlockedTiles.put(hitIdx, now + 80L);
                    }
                }
                if (!localPath.isEmpty() && pathCursor < localPath.size()) {
                    Vec3 failedWp = localPath.get(pathCursor);
                    if (horizDistSqr(pos, failedWp) <= 3.24) {
                        int wpIdx = grid.fineIndexAt(failedWp);
                        if (wpIdx >= 0 && wpIdx != selfIdx) {
                            tempBlockedTiles.put(wpIdx, now + 80L);
                        }
                    }
                }
                Vec3 escape = grid.findVerifiedAdjacentEscape(
                        level, pos, lastDesiredDir, obs, effectiveAvoidTowers, tempBlockedTiles, now, escapeAttempt);
                if (escape != null) {
                    pocketEscapeTarget = escape;
                    pocketEscapeUntilTick = now + 9L;
                } else {
                    pocketEscapeTarget = null;
                    sidestepUntilTick = now + 8L;
                }
            } else {
                sidestepUntilTick = now + 8L;
            }
            // Invalidate stale paths cleanly so the very next replan honors tempBlockedTiles!
            localPath = List.of();
            pathCursor = 0;
            lastPlanTick = -1_000_000L;
            if (stuckStage >= 2) {
                macroPath = List.of();
                macroCursor = 0;
                lastMacroPlanTick = -1_000_000L;
            }
            progressAnchor = pos;
            progressAnchorTick = now;
        } else if (now - progressAnchorTick >= 10L) {
            stuckStage = 0;
            escapeAttempt = 0;
            pocketEscapeTarget = null;
            progressAnchor = pos;
            progressAnchorTick = now;
        }
        if (progressAnchorTick == now) minimumProgress = 0;

        // Active physics-verified 1-step escape pulls cleanly out of corners/alcoves without crossing walls.
        if (pocketEscapeTarget != null && now <= pocketEscapeUntilTick) {
            if (horizDistSqr(pos, pocketEscapeTarget) <= 0.30) {
                pocketEscapeTarget = null;
                pocketEscapeUntilTick = -1L;
                escapeCollisionStreak = 0;
            } else if (self.horizontalCollision && tickMove2 < 0.01 && ++escapeCollisionStreak >= 3) {
                pocketEscapeTarget = null;
                pocketEscapeUntilTick = -1L;
                escapeCollisionStreak = 0;
            } else {
                Vec3 escDir = pocketEscapeTarget.subtract(pos).multiply(1, 0, 1);
                if (escDir.lengthSqr() > 1.0E-5) {
                    escDir = escDir.normalize();
                    float yaw = (float) (Mth.atan2(escDir.z, escDir.x) * (180.0 / Math.PI)) - 90.0f;
                    float rel = (float) Math.toRadians(Mth.wrapDegrees(yaw - self.getYRot()));
                    boolean needJump = shouldJumpStepUp(level, self, pos, escDir, pocketEscapeTarget);
                    prevTickPos = pos;
                    lastDesiredDir = escDir;
                    lastCommandedMove = true;
                    return new NavCommand(
                            new AiMotionController.MoveInput(Mth.cos(rel), -Mth.sin(rel), needJump, false, false),
                            yaw, false);
                }
            }
        }

        // Detect dynamic hostile Ice Wall blocking our active step so we detour IMMEDIATELY!
        Vec3 activeStep = (!localPath.isEmpty() && pathCursor < localPath.size())
                ? localPath.get(pathCursor)
                : (!macroPath.isEmpty() && macroCursor < macroPath.size() ? macroPath.get(macroCursor) : rawGoal);
        var wall = AiArenaNavGrid.blockingBarrier(pos, activeStep, obs, 0.50);
        boolean iceWallBlocking = wall != null;

        int pressure = AiSchedulerBudget.pressureLevel();
        if (pressure > 0 && iceWallBlocking) {
            // Even a seat waiting for its turn must stop following the blocked edge.
            // Without a new route the short swept probe below remains mandatory.
            localPath = List.of();
            pathCursor = 0;
            failedFrom = -1;
        }
        // Only repeated long trips on quiet ground are optional. A turn, grid change,
        // tower escape, new threat, collision or active recovery bypasses this delay.
        boolean reserved = pressure > 0 && allowReplan && AiSchedulerBudget.isOverBudget(now);
        boolean quiet = pressure > 0 && allowReplan && effectiveAvoidTowers
                && !self.horizontalCollision && horizCollisionStreak == 0 && stuckStage == 0
                && tempBlockedTiles.isEmpty() && obs.visibleBarriers().isEmpty()
                && !obs.self().inOwnFountain() && isClearTransit(obs, pos, null);
        int delay = quiet && rawDistSqr > 26 * 26 && rawGoal.equals(lastMacroGoal) ? pressure : 0;
        Vec3 goal = resolveMacroStepGoal(grid, pos, rawGoal, obs, effectiveAvoidTowers,
                allowReplan, wall, now, delay);
        double horizDistSqr = horizDistSqr(pos, goal);

        // 2. Local 1-block exact pathing: direct walk ONLY when swept C-space corridor is completely clear
        // on flat/auto-step terrain; otherwise pre-baked Fine A* with online blocked-tile awareness (~0.04ms)!
        // Re-use the exact same route for small aim changes, but follow a moving kite
        // point before reaching its previous position. A consumed partial route must
        // also be extended even when the ultimate destination hasn't changed.
        boolean goalMoved = lastGoal == null || horizDistSqr(lastGoal, goal) > (horizDistSqr <= 36.0 ? 0.16 : 1.0)
                || Math.abs(lastGoal.y - goal.y) > 0.65;
        boolean pathExhausted = localPath.isEmpty() || pathCursor >= localPath.size()
                || (pathCursor == localPath.size() - 1 && horizDistSqr(pos, localPath.getLast()) <= 0.36
                        && (goalMoved || now - lastPlanTick >= 5L));
        // A reserved slot may skip one identical failed search. Run the full search
        // again by the second slot: a clipped search could miss a safe cliff detour.
        boolean recentMiss = quiet && failedFrom >= 0 && failedFrom == grid.fineIndexAt(pos)
                && localPath.isEmpty() && goal.equals(lastGoal) && lastMacroPlanTick != now
                && (reserved && now - lastPlanTick < 16L
                    || delay > 0 && macroPath.isEmpty() && now - lastPlanTick <= delay);
        if (allowReplan && !recentMiss && (goalMoved || pathExhausted || iceWallBlocking)) {
            failedFrom = -1;
            if (!iceWallBlocking && stuckStage == 0 && tempBlockedTiles.isEmpty()
                    && hasDirectClearWalk(level, self, grid, pos, goal, obs, effectiveAvoidTowers, tempBlockedTiles, now)) {
                localPath = List.of(goal);
                pathCursor = 0;
                lastGoal = goal;
                lastPlanTick = now;
            } else if (now - lastPlanTick >= 5L || pathExhausted || iceWallBlocking) {
                // A nearby goal may require a long detour if the closest opening is
                // guarded. Let this search finish within one bounded planning slot.
                int nodes = iceWallBlocking ? 700 : 450;
                if (effectiveAvoidTowers && horizDistSqr <= 26 * 26) nodes = LOCAL_DETOUR_NODES;
                // If the long-range route was empty, keep moving locally without
                // duplicating the exhausted portal search during its retry interval.
                boolean allowEscalation = rawDistSqr <= 100.0 || !macroPath.isEmpty();
                List<Vec3> fine = grid.planFinePath(
                        pos, goal, obs, effectiveAvoidTowers, tempBlockedTiles, now, nodes, allowEscalation);
                if (!fine.isEmpty()) {
                    localPath = fine;
                    pathCursor = 0;
                } else if (pathExhausted) {
                    if (obs.visibleBarriers().isEmpty()) failedFrom = grid.fineIndexAt(pos);
                    localPath = List.of();
                    pathCursor = 0;
                }
                lastGoal = goal;
                lastPlanTick = now;
            }
        }

        // 3. Collision-safe waypoint following (Detour corridor / Pure Pursuit):
        // NEVER blindly skip 1-block corner waypoints with a wide 1.2b radius! Advance ONLY when tightly
        // reached (<= 0.55b & matching Y) OR when the swept ±0.32b body corridor to a downstream waypoint is clear!
        while (pathCursor < localPath.size() - 1
                && horizDistSqr(pos, localPath.get(pathCursor)) <= 0.30
                && Math.abs(pos.y - localPath.get(pathCursor).y) <= 0.65) {
            pathCursor++;
        }
        if (grid != null && pathCursor < localPath.size() - 1) {
            int maxProbe = Math.min(localPath.size() - 1, pathCursor + 4);
            for (int probe = maxProbe; probe > pathCursor; probe--) {
                Vec3 cand = localPath.get(probe);
                if (horizDistSqr(pos, cand) <= 49.0
                        && Math.abs(cand.y - pos.y) <= 0.60
                        && grid.hasSweptClearLine(pos, cand, obs, effectiveAvoidTowers, tempBlockedTiles, now, 0.32)) {
                    pathCursor = probe;
                    break;
                }
            }
        }
        boolean followingRoute = pathCursor < localPath.size();
        Vec3 stepTarget = followingRoute ? localPath.get(pathCursor) : goal;
        if (!followingRoute) {
            // Budget deferral or a disconnected goal leaves no verified edge.
            // Permit an immediate retreat on clear ground, never a blind step
            // into a ravine while waiting for the next planning slot.
            Vec3 delta = stepTarget.subtract(pos).multiply(1, 0, 1);
            Vec3 probe = delta.lengthSqr() > 2.25 ? pos.add(delta.normalize().scale(1.5)) : stepTarget;
            if (!grid.hasSweptClearLine(pos, probe, obs, effectiveAvoidTowers, tempBlockedTiles, now)) {
                lastCommandedMove = false;
                return new NavCommand(AiMotionController.MoveInput.NONE, self.getYRot(), false);
            }
        }

        // Soft personal-space separation ONLY in open corridors (NEVER deflect into walls/pillars/corners!)
        // plus shell repulsion from the giant 5.87b-wide Rift Crab & pedestals!
        Vec3 sep = Vec3.ZERO;
        boolean onOwnHealPad = obs.arena().ownFountain() != null
                && horizDistSqr(pos, obs.arena().ownFountain()) <= 25.0;
        boolean openForSeparation = stuckStage == 0 && horizCollisionStreak == 0
                && (grid == null || grid.tileClearanceAt(pos) >= 6);
        if (rawDistSqr > 2.25 && !onOwnHealPad) {
            if (openForSeparation) {
                for (var ally : obs.allies()) {
                    if (!ally.alive()) continue;
                    Vec3 diff = pos.subtract(ally.pos()).multiply(1, 0, 1);
                    double d2 = diff.lengthSqr();
                    if (d2 > 1.0E-4 && d2 < 4.84) {
                        double d = Math.sqrt(d2);
                        Vec3 push = diff.scale(1.0 / d);
                        if (grid == null || grid.hasSweptClearLine(
                                pos, pos.add(push.scale(0.95)), obs, effectiveAvoidTowers, tempBlockedTiles, now, 0.31)) {
                            double strength = d < 1.1 ? (2.2 - d) * 0.55 : (2.2 - d) * 0.25;
                            sep = sep.add(push.scale(strength));
                        }
                    }
                }
            }
            for (var obj : obs.objectives()) {
                if (!obj.isTower() && !obj.isCrystal()) continue;
                if (obj.faction() != obs.self().faction() && rawGoal.distanceToSqr(obj.pos()) <= 25.0) continue;
                Vec3 diff = pos.subtract(obj.pos()).multiply(1, 0, 1);
                double d2 = diff.lengthSqr();
                if (d2 > 1.0E-4 && d2 < 6.25) {
                    Vec3 push = diff.normalize();
                    if (grid == null || grid.hasSweptClearLine(
                            pos, pos.add(push.scale(0.95)), obs, effectiveAvoidTowers, tempBlockedTiles, now, 0.31)) {
                        sep = sep.add(push.scale((2.5 - Math.sqrt(d2)) * 0.55));
                    }
                }
            }
        }
        // Always repel cleanly out of the giant Rift Crab's 5.87b-wide shell so ranged/melee NEVER wedge inside it!
        for (var camp : obs.camps()) {
            if (!camp.riftCrab() || !camp.alive()) continue;
            Vec3 diff = pos.subtract(camp.pos()).multiply(1, 0, 1);
            double d2 = diff.lengthSqr();
            double shellClearance = obs.self().role().isRanged() ? 4.4 : 3.4;
            if (d2 > 1.0E-4 && d2 < shellClearance * shellClearance) {
                double d = Math.sqrt(d2);
                Vec3 push = diff.scale(1.0 / d);
                if (grid == null || grid.isFineTileWalkable(pos.add(push.scale(1.0)))) {
                    sep = sep.add(push.scale((shellClearance - d) * 0.85));
                }
            }
        }
        Vec3 baseDir = stepTarget.subtract(pos).multiply(1, 0, 1);
        Vec3 desiredDir = baseDir.add(sep);
        // Never let separation cancel or push the trajectory into an adjacent wall!
        if (sep.lengthSqr() > 1.0E-4 && baseDir.lengthSqr() > 1.0E-4 && grid != null && desiredDir.lengthSqr() > 1.0E-5) {
            Vec3 testDir = desiredDir.normalize();
            if (!grid.hasSweptClearLine(pos, pos.add(testDir.scale(0.95)), obs, effectiveAvoidTowers, tempBlockedTiles, now, 0.305)) {
                desiredDir = baseDir;
            }
        }
        if (desiredDir.lengthSqr() < 1.0E-5) {
            prevTickPos = pos;
            lastCommandedMove = false;
            return new NavCommand(AiMotionController.MoveInput.NONE, self.getYRot(), false);
        }
        desiredDir = desiredDir.normalize();
        // A remembered route is useful for planning but cannot authorize entry into an unloaded chunk.
        double nextX = pos.x + desiredDir.x * 1.2, nextZ = pos.z + desiredDir.z * 1.2;
        if (!AiArenaNavGrid.loaded(level, Mth.floor(nextX - .32), Mth.floor(nextZ - .32),
                Mth.floor(nextX + .32), Mth.floor(nextZ + .32))) {
            lastCommandedMove = false;
            return new NavCommand(AiMotionController.MoveInput.NONE, self.getYRot(), false);
        }

        float moveYaw = (float) (Mth.atan2(desiredDir.z, desiredDir.x) * (180.0 / Math.PI)) - 90.0f;
        float relRad = (float) Math.toRadians(Mth.wrapDegrees(moveYaw - self.getYRot()));
        float forward = Mth.cos(relRad);
        float strafe = -Mth.sin(relRad);
        if (now <= sidestepUntilTick) {
            strafe = Mth.clamp(strafe + sidestepDir * 0.85f, -1f, 1f);
        }

        boolean needJump = shouldJumpStepUp(level, self, pos, desiredDir, stepTarget);
        boolean sprint = forward > (needJump ? 0.94f : 0.52f) && !obs.self().casting() && horizDistSqr > 3.2;
        // Travel jumps commit the next several blocks of movement. Keep the ability to
        // strafe near fights and corners; check the full overhead corridor, not two samples.
        if (!needJump && sprint && forward > 0.94f
                && !self.isUsingItem()
                && self.onGround()
                && travelJumpFaster(walkingSpeed(self))
                && horizDistSqr(pos, stepTarget) > 25.0
                && rawDistSqr > 42.25
                && stuckStage == 0
                && horizCollisionStreak == 0
                && now > sidestepUntilTick
                && Math.abs(stepTarget.y - pos.y) <= 0.35
                && grid != null
                && grid.tileClearanceAt(pos) >= 7
                && isClearTransit(obs, pos, navigatingRetreat ? desiredDir : null)
                && grid.hasSweptClearLine(pos, pos.add(desiredDir.scale(4.5)), obs, effectiveAvoidTowers, tempBlockedTiles, now, 0.38)
                && jumpClear(level, pos, desiredDir.scale(4.5))) {
            needJump = true;
        }
        prevTickPos = pos;
        lastDesiredDir = desiredDir;
        lastCommandedMove = true;
        return new NavCommand(new AiMotionController.MoveInput(forward, strafe, needJump, sprint, false), moveYaw, false);
    }

    /** Shared by seated runners and the independently moving twin. A jump also needs safe floor. */
    public static boolean jumpClear(ServerLevel level, Vec3 pos, Vec3 travel) {
        var corridor = AiArenaNavGrid.playerBoxAt(pos.x, pos.y + 1.25, pos.z, .32, 1.80).expandTowards(travel);
        return AiArenaNavGrid.loaded(level, Mth.floor(corridor.minX), Mth.floor(corridor.minZ),
                Mth.floor(corridor.maxX), Mth.floor(corridor.maxZ))
                && level.noBlockCollision(null, corridor, true);
    }

    public static boolean travelJumpFaster(double walkingSpeed) {
        return walkingSpeed < FLAT_SPRINT_CROSSOVER;
    }

    public static double walkingSpeed(LivingEntity self) {
        var speed = self.getAttribute(Attributes.MOVEMENT_SPEED);
        // Remove only last tick's vanilla sprint multiplier. Keep purchases, haste and slows.
        var sprint = speed.getModifier(SPRINT_MODIFIER);
        double multiplier = sprint == null ? 1.0 : 1.0 + sprint.amount();
        return speed.getValue() / multiplier;
    }

    /** Only a retreat jump supplies a direction. A pursuit never qualifies for deferred planning. */
    private static boolean isClearTransit(AiObservation obs, Vec3 pos, Vec3 escapeDir) {
        if (obs.nearDanger(pos, 5.5)) return false;
        for (var enemy : obs.visibleEnemies()) {
            double dx = enemy.pos().x - pos.x, dz = enemy.pos().z - pos.z;
            if (dx * dx + dz * dz >= 14.0 * 14.0) continue;
            // Compare each contact with the steered segment, including bends along the way home.
            if (escapeDir == null || dx * escapeDir.x + dz * escapeDir.z >= 0) return false;
        }
        for (var hazard : obs.visibleHazards()) {
            if (horizDistSqr(hazard.center(), pos) < 12.0 * 12.0) return false;
        }
        return true;
    }

    private Vec3 resolveMacroStepGoal(
            AiArenaNavGrid grid,
            Vec3 pos,
            Vec3 rawGoal,
            AiObservation obs,
            boolean avoidEnemyTowers,
            boolean allowReplan,
            AiObservation.BarrierView wall,
            long now,
            int delay) {
        boolean iceWallBlocking = wall != null;
        double dist2 = horizDistSqr(pos, rawGoal);
        if (grid == null) {
            return dist2 > 100.0 ? nextStrategicWaypoint(obs, rawGoal) : rawGoal;
        }
        // For nearby goals the local planner already performs an exact sweep and
        // escalates to coarse routing on cliffs. Avoid tracing the same ray twice.
        // A verified detour can take us away from a nearby goal at first. Crossing
        // the distance threshold alone must not send us back to the same corner.
        boolean onDetour = !iceWallBlocking && pathCursor < localPath.size() - 1
                && horizDistSqr(localPath.getLast(), rawGoal) < 0.64
                && Math.abs(localPath.getLast().y - rawGoal.y) <= 0.65;
        if (dist2 <= 100.0 || onDetour) {
            macroPath = List.of();
            macroCursor = 0;
            return rawGoal;
        }

        boolean macroGoalMoved = lastMacroGoal == null
                || Math.abs(lastMacroGoal.y - rawGoal.y) > 0.85
                || horizDistSqr(lastMacroGoal, rawGoal) > (dist2 <= 625.0 ? 6.25 : 49.0);
        boolean consumed = macroPath.isEmpty() || macroCursor >= macroPath.size()
                || (macroCursor == macroPath.size() - 1 && horizDistSqr(pos, macroPath.getLast()) <= 1.21);
        long age = now - lastMacroPlanTick;
        boolean macroExpired = consumed || (age >= MACRO_REFRESH_TICKS && dist2 > 196.0);
        if (macroExpired && !consumed && age < MACRO_REFRESH_TICKS + 10L * delay
                && lastCommandedMove && pathCursor < localPath.size()) {
            // Sweep once per retained waypoint. Repeating a long sweep every tick can
            // cost more than the refresh. Live barrier and collision checks still run.
            Vec3 step = localPath.get(pathCursor);
            if (step == retainedStep || grid.hasSweptClearLine(pos, step, obs, avoidEnemyTowers, tempBlockedTiles, now)) {
                retainedStep = step;
                macroExpired = false;
            }
        }
        // A failed portal search also consumes a planning slot. A new destination or
        // blocking wall can interrupt, but each tick of the same wall cannot.
        boolean newWall = iceWallBlocking && (lastMacroWall == null || lastMacroWall != wall.id());
        boolean cooldownReady = now - lastMacroPlanTick >= 10L;
        if (allowReplan && (macroGoalMoved || newWall || (cooldownReady && (macroExpired || iceWallBlocking)))) {
            if ((macroGoalMoved && lastMacroGoal != null) || newWall) {
                localPath = List.of();
                pathCursor = 0;
            }
            List<Vec3> planned = grid.planMacroPath(pos, rawGoal, obs, avoidEnemyTowers, tempBlockedTiles, now);
            if (!planned.isEmpty()) {
                macroPath = planned;
                macroCursor = 0;
            } else if (macroGoalMoved || consumed || iceWallBlocking) {
                // A pending flow may reuse only a still useful route. Otherwise let the
                // bounded local planner take over until the next planning slot.
                macroPath = List.of();
                macroCursor = 0;
            }
            lastMacroGoal = rawGoal;
            retainedStep = null;
            lastMacroWall = wall == null ? null : wall.id();
            lastMacroPlanTick = now;
        }
        if (macroPath.isEmpty()) {
            return grid.snapToWalkableInComp(rawGoal, pos);
        }
        while (macroCursor < macroPath.size() - 1
                && horizDistSqr(pos, macroPath.get(macroCursor)) <= 1.21
                && Math.abs(pos.y - macroPath.get(macroCursor).y) <= 0.85) {
            macroCursor++;
        }
        if (macroCursor < macroPath.size() - 1) {
            Vec3 nextMwp = macroPath.get(macroCursor + 1);
            // A smoothed 10-cell diagonal spans 14.14 blocks. Look beyond the next join
            // within the five-block takeoff margin, still requiring a clear swept path.
            double lookahead = horizDistSqr(pos, macroPath.get(macroCursor)) <= 25.0 ? 20.0 : 12.0;
            if (horizDistSqr(pos, nextMwp) <= lookahead * lookahead
                    && Math.abs(nextMwp.y - pos.y) <= 0.60
                    && grid.hasSweptClearLine(pos, nextMwp, obs, avoidEnemyTowers, tempBlockedTiles, now, 0.32)) {
                macroCursor++;
            }
        }
        return macroPath.get(Math.min(macroCursor, macroPath.size() - 1));
    }

    boolean canEvade(ServerPlayer player, AiObservation obs, Vec3 from, Vec3 to, long now) {
        if (!AiDuelTactics.permitsTravel(obs, to)) return false;
        var level = player.level();
        var grid = AiArenaNavGrid.active();
        boolean avoidTowers = !insideEnemyTowerRing(from, obs);
        // The regular route can be stationary here. Its last grid may already be obsolete.
        if (grid == null) {
            return hasDirectClearWalk(level, player, null, from, to, obs, avoidTowers, tempBlockedTiles, now);
        }
        return AiArenaNavGrid.loaded(level, Mth.floor(Math.min(from.x, to.x) - .33),
                Mth.floor(Math.min(from.z, to.z) - .33), Mth.floor(Math.max(from.x, to.x) + .33),
                Mth.floor(Math.max(from.z, to.z) + .33))
                && grid.hasSweptClearLine(from, to, obs, avoidTowers, tempBlockedTiles, now)
                && AiArenaNavGrid.isPhysicsSweepClear(level, from, to);
    }

    private static boolean hasDirectClearWalk(
            ServerLevel level,
            ServerPlayer self,
            AiArenaNavGrid grid,
            Vec3 from,
            Vec3 to,
            AiObservation obs,
            boolean avoidTowers,
            Map<Integer, Long> tempBlocked,
            long now) {
        if (horizDistSqr(from, to) > 256.0) return false;
        // Require Fine A* for any >0.60b jump-up so climbs always align cleanly on cardinal steps!
        if (to.y - from.y > 0.60 || from.y - to.y > 2.5) return false;
        if (grid != null && !grid.hasSweptClearLine(from, to, obs, avoidTowers, tempBlocked, now, 0.33)) {
            return false;
        }
        if (AiArenaNavGrid.segmentHitsHostileBarrier(from, to, obs, 0.55)
                || AiArenaNavGrid.isBlockedByHostileBarrier(to, obs, 0.55)) {
            return false;
        }
        if (AiTerritorySafety.isInEnemyFountainZone(obs, to, 0.0)
                || AiTerritorySafety.isInEnemyFountainZone(obs, from.lerp(to, 0.5), 0.0)) {
            return false;
        }
        if (!AiTerritorySafety.isBehindFrontEnemyTower(obs, from, 2.5)
                && (AiTerritorySafety.isBehindFrontEnemyTower(obs, to, 2.5)
                    || AiTerritorySafety.isBehindFrontEnemyTower(obs, from.lerp(to, 0.5), 2.5))) {
            return false;
        }
        if (avoidTowers && segmentEntersEnemyTower(from, to, obs)) return false;
        if (!AiArenaNavGrid.loaded(level, Mth.floor(Math.min(from.x, to.x) - .33),
                Mth.floor(Math.min(from.z, to.z) - .33), Mth.floor(Math.max(from.x, to.x) + .33),
                Mth.floor(Math.max(from.z, to.z) + .33))) return false;

        Vec3 horiz = to.subtract(from).multiply(1, 0, 1);
        double len = horiz.length();
        if (grid == null) {
            int steps = Math.max(2, (int) Math.ceil(len / 0.75));
            double prevSurfY = from.y;
            BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();
            for (int s = 1; s <= steps; s++) {
                double frac = (double) s / steps;
                Vec3 sample = from.lerp(to, frac);
                double nextSurfY = findStandableSurfaceY(level, mpos, Mth.floor(sample.x), Mth.floor(prevSurfY), Mth.floor(sample.z));
                if (Double.isNaN(nextSurfY) || nextSurfY - prevSurfY > 0.60 || prevSurfY - nextSurfY > 2.5) {
                    return false;
                }
                if (prevSurfY - nextSurfY > 0.1) {
                    short next16 = (short) Math.round(nextSurfY * 16.0);
                    int nextHead16 = AiArenaNavGrid.computeHeadroom16(level, mpos, Mth.floor(sample.x), next16, Mth.floor(sample.z));
                    int drop16 = (int) Math.round((prevSurfY - nextSurfY) * 16.0);
                    if (nextHead16 < drop16 + AiArenaNavGrid.PLAYER_HEADROOM_16) return false;
                }
                prevSurfY = nextSurfY;
            }
        }

        // Feet (0.25), torso (0.85), and head-top (1.65) swept shoulder raycasts catch lanterns, bamboo, walls & low logs!
        Vec3 perp = len > 1.0E-4 ? new Vec3(-horiz.z / len, 0, horiz.x / len).scale(0.32) : Vec3.ZERO;
        for (double yOff : BODY_RAY_HEIGHTS) {
            if (level.clip(new ClipContext(from.add(0, yOff, 0), to.add(0, yOff, 0),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, self)).getType() != HitResult.Type.MISS) {
                return false;
            }
            if (perp.lengthSqr() > 1.0E-5) {
                if (level.clip(new ClipContext(from.add(perp.x, yOff, perp.z), to.add(perp.x, yOff, perp.z),
                        ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, self)).getType() != HitResult.Type.MISS) return false;
                if (level.clip(new ClipContext(from.add(-perp.x, yOff, -perp.z), to.add(-perp.x, yOff, -perp.z),
                        ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, self)).getType() != HitResult.Type.MISS) return false;
            }
        }
        return true;
    }

    /** Bounded local A* on loaded chunks with exact headroom, step-up <= 1.125b, and Ice Wall OBB checks. */
    public static List<Vec3> planLocalAStar(
            ServerLevel level,
            Vec3 start,
            Vec3 goal,
            AiObservation obs,
            boolean avoidTowers,
            int maxNodes) {
        BlockPos startCell = BlockPos.containing(start.x, Math.floor(start.y), start.z);
        BlockPos goalCell = BlockPos.containing(goal.x, Math.floor(goal.y), goal.z);
        BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();

        record Node(BlockPos pos, double surfY, int head16, double g, double f) {}
        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::f));
        Map<BlockPos, BlockPos> cameFrom = new HashMap<>();
        Map<BlockPos, Double> gScore = new HashMap<>();
        Set<BlockPos> closed = new HashSet<>();

        double startSurfY = findStandableSurfaceY(level, mpos, startCell.getX(), startCell.getY(), startCell.getZ());
        if (Double.isNaN(startSurfY)) startSurfY = start.y;
        int startHead = AiArenaNavGrid.computeHeadroom16(level, mpos,
                startCell.getX(), (short) Math.round(startSurfY * 16.0), startCell.getZ());

        open.add(new Node(startCell, startSurfY, startHead, 0.0, heuristic(startCell, goalCell)));
        gScore.put(startCell, 0.0);

        BlockPos bestVisited = startCell;
        double bestH = heuristic(startCell, goalCell);
        int expanded = 0;

        while (!open.isEmpty() && expanded < maxNodes) {
            Node cur = open.poll();
            if (!closed.add(cur.pos)) continue;
            expanded++;
            double hCur = heuristic(cur.pos, goalCell);
            if (hCur < bestH) {
                bestH = hCur;
                bestVisited = cur.pos;
            }
            if (hCur <= 1.5) {
                bestVisited = cur.pos;
                break;
            }
            Vec3 curCenter = new Vec3(cur.pos.getX() + 0.5, cur.surfY, cur.pos.getZ() + 0.5);

            for (int[] d : CARDINAL_AND_DIAG) {
                if (d[0] != 0 && d[1] != 0) {
                    double syA = findStandableSurfaceY(level, mpos, cur.pos.getX() + d[0], Mth.floor(cur.surfY), cur.pos.getZ());
                    double syB = findStandableSurfaceY(level, mpos, cur.pos.getX(), Mth.floor(cur.surfY), cur.pos.getZ() + d[1]);
                    if (Double.isNaN(syA) || Double.isNaN(syB)
                            || syA - cur.surfY > 1.125 || cur.surfY - syA > 1.5
                            || syB - cur.surfY > 1.125 || cur.surfY - syB > 1.5) {
                        continue;
                    }
                }
                int nx = cur.pos.getX() + d[0];
                int nz = cur.pos.getZ() + d[1];
                double nextSurfY = findStandableSurfaceY(level, mpos, nx, Mth.floor(cur.surfY), nz);
                if (Double.isNaN(nextSurfY)) continue;
                double rise = nextSurfY - cur.surfY;
                if (rise > 1.125 || -rise > 2.5) continue;
                // Bidirectional ceiling headroom check (both step-up origin ceiling AND step-down destination ceiling!).
                int nextHead = AiArenaNavGrid.computeHeadroom16(level, mpos, nx, (short) Math.round(nextSurfY * 16.0), nz);
                if (nextHead < AiArenaNavGrid.PLAYER_HEADROOM_16) continue;
                if (rise > 0.05 && cur.head16 < (int) Math.round(rise * 16.0) + AiArenaNavGrid.PLAYER_HEADROOM_16) {
                    continue;
                }
                if (rise < -0.05 && nextHead < (int) Math.round(-rise * 16.0) + AiArenaNavGrid.PLAYER_HEADROOM_16) {
                    continue;
                }

                BlockPos next = new BlockPos(nx, Mth.floor(nextSurfY), nz);
                if (closed.contains(next)) continue;
                Vec3 nextCenter = new Vec3(nx + 0.5, nextSurfY, nz + 0.5);
                if (AiArenaNavGrid.isBlockedByHostileBarrier(nextCenter, obs, 0.55)
                        || AiArenaNavGrid.segmentHitsHostileBarrier(curCenter, nextCenter, obs, 0.50)) {
                    continue;
                }

                double stepCost = ((d[0] != 0 && d[1] != 0) ? 1.414 : 1.0) + (rise > 0.5 ? 0.25 : (rise > 0.05 ? 0.05 : 0.0));
                stepCost += AiTerritorySafety.navigationPenalty(obs, nextCenter.x, nextCenter.z, avoidTowers, false);
                double tentativeG = cur.g + stepCost;
                if (tentativeG < gScore.getOrDefault(next, Double.POSITIVE_INFINITY)) {
                    cameFrom.put(next, cur.pos);
                    gScore.put(next, tentativeG);
                    open.add(new Node(next, nextSurfY, nextHead, tentativeG, tentativeG + heuristic(next, goalCell)));
                }
            }
        }

        List<Vec3> path = new ArrayList<>();
        BlockPos p = bestVisited;
        while (p != null && !p.equals(startCell)) {
            path.add(0, Vec3.atBottomCenterOf(p));
            p = cameFrom.get(p);
        }
        return path;
    }

    private static double findStandableSurfaceY(ServerLevel level, BlockPos.MutableBlockPos mpos, int x, int baseY, int z) {
        if (level.getChunkSource().getChunkNow(x >> 4, z >> 4) == null) return Double.NaN;
        for (int dy : new int[]{0, 1, -1, -2}) {
            short surf16 = AiArenaNavGrid.standableSurface16(level, mpos, x, baseY + dy, z);
            if (surf16 != Short.MIN_VALUE) {
                return surf16 / 16.0;
            }
        }
        return Double.NaN;
    }

    private static boolean shouldJumpStepUp(
            ServerLevel level, ServerPlayer self, Vec3 pos, Vec3 dir, Vec3 stepTarget) {
        if (!self.onGround() && !self.isInWater()) return false;
        // Only query the two collision boxes when there is a real step to climb.
        if (stepTarget != null && horizDistSqr(pos, stepTarget) <= 2.25) {
            double dy = stepTarget.y - pos.y;
            if (dy > 0.52 && dy <= 1.15 && canJumpTo(level, pos, stepTarget.x, stepTarget.y, stepTarget.z)) {
                return true;
            }
        }

        // Only probe the second, farther landing while already moving at speed.
        int count = self.getDeltaMovement().horizontalDistanceSqr() >= 0.025 ? 2 : 1;
        for (int i = 0; i < count; i++) {
            double probe = STEP_PROBES[i];
            BlockPos ahead = BlockPos.containing(pos.x + dir.x * probe, Math.floor(pos.y + 0.1), pos.z + dir.z * probe);
            if (level.getChunkSource().getChunkNow(ahead.getX() >> 4, ahead.getZ() >> 4) == null) continue;
            BlockState aheadState = level.getBlockState(ahead);
            if (AiArenaNavGrid.isTallBarrierBlock(aheadState)) continue;
            var aheadShape = aheadState.getCollisionShape(level, ahead);
            if (aheadShape.isEmpty()) continue;
            double stepTop = ahead.getY() + aheadShape.max(Direction.Axis.Y);
            double stepHeight = stepTop - pos.y;
            if (stepHeight <= 0.52 || stepHeight > 1.15) continue;
            if (canJumpTo(level, pos, ahead.getX() + 0.5, stepTop, ahead.getZ() + 0.5)) {
                return true;
            }
        }
        return false;
    }

    private static boolean canJumpTo(ServerLevel level, Vec3 from, double x, double y, double z) {
        return level.noBlockCollision(null, AiArenaNavGrid.playerBoxAt(from.x, from.y + 1.0, from.z, 0.30, 1.80), true)
                && level.noBlockCollision(null, AiArenaNavGrid.playerBoxAt(x, y, z, 0.30, 1.80), true);
    }

    private static boolean insideEnemyTowerRing(Vec3 point, AiObservation obs) {
        return AiTerritorySafety.isInsideEnemyDefenseRange(obs, point, 0.8)
                || AiTerritorySafety.isInEnemyFountainZone(obs, point, 0.0);
    }

    private static boolean segmentEntersEnemyTower(Vec3 a, Vec3 b, AiObservation obs) {
        Vec3 mid = a.lerp(b, 0.5);
        return insideEnemyTowerRing(b, obs) || insideEnemyTowerRing(mid, obs);
    }

    private static double heuristic(BlockPos a, BlockPos b) {
        return Math.hypot(a.getX() - b.getX(), a.getZ() - b.getZ());
    }

    private static double horizDistSqr(Vec3 a, Vec3 b) {
        double dx = a.x - b.x;
        double dz = a.z - b.z;
        return dx * dx + dz * dz;
    }
}
