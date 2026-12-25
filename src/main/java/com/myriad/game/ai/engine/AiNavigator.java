package com.myriad.game.ai.engine;

import com.myriad.game.ai.AiHeroPlayer;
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
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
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

    private List<Vec3> macroPath = List.of();
    private int macroCursor = 0;
    private Vec3 lastMacroGoal;
    private long lastMacroPlanTick = -1_000_000L;

    private List<Vec3> localPath = List.of();
    private int pathCursor = 0;
    private Vec3 lastGoal;
    private long lastPlanTick = -1_000_000L;

    private Vec3 progressAnchor;
    private long progressAnchorTick = -1_000_000L;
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

    /** Online D*-Lite style temporary avoidance memory for tiles that physically triggered horizontalCollision. */
    private final Map<Integer, Long> tempBlockedTiles = new LinkedHashMap<>(24, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Integer, Long> eldest) {
            return size() > 16;
        }
    };

    public record NavCommand(AiMotionController.MoveInput move, float desiredYaw, boolean narrowBridgeChoke) {}

    public void reset() {
        macroPath = List.of();
        macroCursor = 0;
        lastMacroGoal = null;
        lastMacroPlanTick = -1_000_000L;
        localPath = List.of();
        pathCursor = 0;
        lastGoal = null;
        lastPlanTick = -1_000_000L;
        progressAnchor = null;
        progressAnchorTick = -1_000_000L;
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
        tempBlockedTiles.clear();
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
            AiHeroPlayer self,
            AiObservation obs,
            Vec3 rawGoal,
            boolean avoidEnemyTowers,
            boolean allowReplan,
            long now) {
        if (rawGoal == null || !obs.self().alive()) {
            lastCommandedMove = false;
            return new NavCommand(AiMotionController.MoveInput.NONE, self.getYRot(), false);
        }
        Vec3 pos = self.position();
        double rawDistSqr = horizDistSqr(pos, rawGoal);
        double rawVertGap = Math.abs(pos.y - rawGoal.y);
        if ((rawDistSqr <= 0.81 && rawVertGap <= 1.25)
                || (settledAtGoal && rawDistSqr <= 2.25 && rawVertGap <= 1.25)) {
            settledAtGoal = true;
            stuckStage = 0;
            escapeAttempt = 0;
            horizCollisionStreak = 0;
            lastCommandedMove = false;
            prevTickPos = pos;
            return new NavCommand(AiMotionController.MoveInput.NONE, self.getYRot(), false);
        }
        settledAtGoal = false;

        if (obs.self().isCrowdControlled() || obs.self().casting() || obs.self().dashing()) {
            progressAnchor = pos;
            progressAnchorTick = now;
            prevTickPos = pos;
            horizCollisionStreak = 0;
            lastCommandedMove = false;
            return new NavCommand(AiMotionController.MoveInput.NONE, self.getYRot(), false);
        }

        boolean escapingTower = avoidEnemyTowers && insideEnemyTowerRing(pos, obs);
        boolean effectiveAvoidTowers = avoidEnemyTowers && !escapingTower;
        AiArenaNavGrid grid = allowReplan ? AiArenaNavGrid.ensureReady(level, obs, now) : AiArenaNavGrid.active();

        // Lazy prune expired dynamic blocked-tile entries.
        if (!tempBlockedTiles.isEmpty()) {
            tempBlockedTiles.values().removeIf(until -> until <= now);
        }

        // Closed-loop physics sensor: tracks real horizontalCollision + actual displacement every tick
        // so wall/pillar/lantern snags trigger immediate online learning & physics-verified escape (~0.25s)!
        double tickMove2 = prevTickPos != null ? horizDistSqr(pos, prevTickPos) : 1.0;
        if (lastCommandedMove && prevTickPos != null) {
            if (self.horizontalCollision && tickMove2 < 0.015) {
                horizCollisionStreak++;
            } else if (tickMove2 >= 0.04) {
                horizCollisionStreak = Math.max(0, horizCollisionStreak - 1);
            }
        }

        boolean collisionStall = rawDistSqr > 2.56
                && horizCollisionStreak >= 5
                && (self.onGround() || horizCollisionStreak >= 9);
        boolean progressStall = rawDistSqr > 2.56
                && progressAnchor != null
                && now - progressAnchorTick >= 10L
                && horizDistSqr(pos, progressAnchor) < 0.30;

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
        boolean iceWallBlocking = !obs.visibleBarriers().isEmpty()
                && (AiArenaNavGrid.segmentHitsHostileBarrier(pos, activeStep, obs, 0.50)
                    || AiArenaNavGrid.isBlockedByHostileBarrier(activeStep, obs, 0.50));

        // 1. Macro routing via O(1) Flow Fields + D*-Lite local repair / Unbounded 4x4 Coarse / Fine A*.
        Vec3 goal = resolveMacroStepGoal(level, self, grid, pos, rawGoal, obs, effectiveAvoidTowers,
                allowReplan, iceWallBlocking, now);
        double horizDistSqr = horizDistSqr(pos, goal);

        // 2. Local 1-block exact pathing: direct walk ONLY when swept C-space corridor is completely clear
        // on flat/auto-step terrain; otherwise pre-baked Fine A* with online blocked-tile awareness (~0.04ms)!
        boolean goalMoved = lastGoal == null || horizDistSqr(lastGoal, goal) > (now - lastPlanTick < 8L ? 4.0 : 2.25);
        boolean pathExhausted = localPath.isEmpty() || pathCursor >= localPath.size();
        if (allowReplan && (goalMoved || pathExhausted || iceWallBlocking)) {
            if (!iceWallBlocking && stuckStage == 0 && tempBlockedTiles.isEmpty()
                    && hasDirectClearWalk(level, self, grid, pos, goal, obs, effectiveAvoidTowers, tempBlockedTiles, now)) {
                localPath = List.of(goal);
                pathCursor = 0;
                lastGoal = goal;
                lastPlanTick = now;
            } else if (now - lastPlanTick >= 5L || pathExhausted || iceWallBlocking) {
                if (grid != null) {
                    // Fast zero-BlockState 1-block Fine A* with exact Ice Wall OBB + online blocked-tile repair!
                    List<Vec3> fine = grid.planFinePath(
                            pos, goal, obs, effectiveAvoidTowers, tempBlockedTiles, now, iceWallBlocking ? 700 : 450);
                    if (!fine.isEmpty()) {
                        localPath = fine;
                        pathCursor = 0;
                    } else if (pathExhausted) {
                        localPath = List.of(grid.snapToWalkableInComp(goal, pos));
                        pathCursor = 0;
                    }
                    lastGoal = goal;
                    lastPlanTick = now;
                } else if (AiSchedulerBudget.tryConsumeAStarSlot(now)) {
                    List<Vec3> planned = planLocalAStar(level, pos, goal, obs, effectiveAvoidTowers, 96);
                    if (!planned.isEmpty()) {
                        localPath = planned;
                        pathCursor = 0;
                    } else if (pathExhausted) {
                        localPath = List.of(goal);
                        pathCursor = 0;
                    }
                    lastGoal = goal;
                    lastPlanTick = now;
                }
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
        Vec3 stepTarget = (!localPath.isEmpty() && pathCursor < localPath.size())
                ? localPath.get(pathCursor)
                : goal;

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

        float moveYaw = (float) (Mth.atan2(desiredDir.z, desiredDir.x) * (180.0 / Math.PI)) - 90.0f;
        float relRad = (float) Math.toRadians(Mth.wrapDegrees(moveYaw - self.getYRot()));
        float forward = Mth.cos(relRad);
        float strafe = -Mth.sin(relRad);
        if (now <= sidestepUntilTick) {
            strafe = Mth.clamp(strafe + sidestepDir * 0.85f, -1f, 1f);
        }

        boolean needJump = shouldJumpStepUp(level, self, pos, desiredDir, stepTarget);
        boolean sprint = forward > 0.52f && !obs.self().casting() && horizDistSqr > 3.2;
        // Flat open-ground sprint-jumping (+27% faster travel speed ~7.12 m/s, matching real players!)
        // ONLY when sprinting cleanly forward across wide-open flat terrain with >=3.05b headroom ahead!
        if (!needJump && sprint && forward > 0.72f
                && !self.isUsingItem()
                && self.onGround()
                && horizDistSqr > 16.0
                && rawDistSqr > 16.0
                && stuckStage == 0
                && horizCollisionStreak == 0
                && now > sidestepUntilTick
                && Math.abs(stepTarget.y - pos.y) <= 0.35
                && grid != null
                && grid.tileClearanceAt(pos) >= 7
                && grid.hasSweptClearLine(pos, pos.add(desiredDir.scale(2.2)), obs, effectiveAvoidTowers, tempBlockedTiles, now, 0.36)
                && level.noBlockCollision(null, AiArenaNavGrid.playerBoxAt(pos.x, pos.y + 1.25, pos.z, 0.30, 1.80), true)
                && level.noBlockCollision(null, AiArenaNavGrid.playerBoxAt(
                        pos.x + desiredDir.x * 1.4, pos.y + 1.25, pos.z + desiredDir.z * 1.4, 0.30, 1.80), true)) {
            needJump = true;
        }
        prevTickPos = pos;
        lastDesiredDir = desiredDir;
        lastCommandedMove = true;
        return new NavCommand(new AiMotionController.MoveInput(forward, strafe, needJump, sprint, false), moveYaw, false);
    }

    private Vec3 resolveMacroStepGoal(
            ServerLevel level,
            AiHeroPlayer self,
            AiArenaNavGrid grid,
            Vec3 pos,
            Vec3 rawGoal,
            AiObservation obs,
            boolean avoidEnemyTowers,
            boolean allowReplan,
            boolean iceWallBlocking,
            long now) {
        double dist2 = horizDistSqr(pos, rawGoal);
        if (grid == null) {
            return dist2 > 100.0 ? nextStrategicWaypoint(obs, rawGoal) : rawGoal;
        }
        boolean blockedShort = !iceWallBlocking && dist2 > 6.25 && dist2 <= 100.0
                && !hasDirectClearWalk(level, self, grid, pos, rawGoal, obs, avoidEnemyTowers, tempBlockedTiles, now);
        boolean needsMacro = dist2 > 100.0 || blockedShort || iceWallBlocking
                || Math.abs(rawGoal.y - pos.y) > 0.65 || stuckStage >= 1 || !tempBlockedTiles.isEmpty();
        if (!needsMacro) {
            macroPath = List.of();
            return rawGoal;
        }

        boolean macroGoalMoved = lastMacroGoal == null || horizDistSqr(lastMacroGoal, rawGoal) > 49.0;
        boolean macroExpired = macroPath.isEmpty() || macroCursor >= macroPath.size()
                || (now - lastMacroPlanTick >= 45L && dist2 > 196.0);
        // Strictly throttle macro replans to at most once every 10 ticks per seat (eliminates CPU spikes!).
        boolean cooldownReady = now - lastMacroPlanTick >= 10L;
        if (allowReplan && (macroGoalMoved || macroExpired || iceWallBlocking) && (cooldownReady || macroPath.isEmpty())) {
            List<Vec3> planned = grid.planMacroPath(pos, rawGoal, obs, avoidEnemyTowers, tempBlockedTiles, now);
            if (!planned.isEmpty()) {
                macroPath = planned;
                macroCursor = 0;
            } else if (macroGoalMoved) {
                // CRITICAL: NEVER keep walking along a stale path toward a completely different old goal!
                macroPath = List.of();
                macroCursor = 0;
            }
            lastMacroGoal = rawGoal;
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
            if (horizDistSqr(pos, nextMwp) <= 144.0
                    && Math.abs(nextMwp.y - pos.y) <= 0.60
                    && grid.hasSweptClearLine(pos, nextMwp, obs, avoidEnemyTowers, tempBlockedTiles, now, 0.32)) {
                macroCursor++;
            }
        }
        return macroPath.get(Math.min(macroCursor, macroPath.size() - 1));
    }

    private static boolean hasDirectClearWalk(
            ServerLevel level,
            AiHeroPlayer self,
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
        if (!level.hasChunkAt(BlockPos.containing(to))) return false;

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
        for (double yOff : new double[]{0.25, 0.85, 1.65}) {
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
        if (!level.hasChunkAt(mpos.set(x, baseY, z))) return Double.NaN;
        for (int dy : new int[]{0, 1, -1, -2}) {
            short surf16 = AiArenaNavGrid.standableSurface16(level, mpos, x, baseY + dy, z);
            if (surf16 != Short.MIN_VALUE) {
                return surf16 / 16.0;
            }
        }
        return Double.NaN;
    }

    private static boolean shouldJumpStepUp(
            ServerLevel level, AiHeroPlayer self, Vec3 pos, Vec3 dir, Vec3 stepTarget) {
        // First verify authoritative block headroom right above the player so we NEVER bang head on overhangs!
        if (!level.noBlockCollision(null, AiArenaNavGrid.playerBoxAt(pos.x, pos.y + 1.0, pos.z, 0.30, 1.80), true)) {
            return false;
        }

        // 1. Direct waypoint elevation trigger (handles angled approaches onto stairs/pedestals cleanly!).
        if (stepTarget != null && horizDistSqr(pos, stepTarget) <= 2.25) {
            double dy = stepTarget.y - pos.y;
            if (dy > 0.52 && dy <= 1.15
                    && level.noBlockCollision(null,
                        AiArenaNavGrid.playerBoxAt(stepTarget.x, stepTarget.y, stepTarget.z, 0.30, 1.80), true)) {
                return true;
            }
        }

        // 2. Speed-aware forward step-block probe with authoritative landing-box verification!
        // Uses 0.55b close probe always, and 0.85b sprint lead ONLY when moving fast so stationary starts
        // never jump early and land short before the ledge.
        double horizSpeed2 = self.getDeltaMovement().horizontalDistanceSqr();
        double[] probes = horizSpeed2 >= 0.025 ? new double[]{0.55, 0.85} : new double[]{0.55};
        for (double probe : probes) {
            BlockPos ahead = BlockPos.containing(pos.x + dir.x * probe, Math.floor(pos.y + 0.1), pos.z + dir.z * probe);
            if (!level.hasChunkAt(ahead)) continue;
            BlockState aheadState = level.getBlockState(ahead);
            if (AiArenaNavGrid.isTallBarrierBlock(aheadState)) continue;
            var aheadShape = aheadState.getCollisionShape(level, ahead);
            if (aheadShape.isEmpty()) continue;
            double stepTop = ahead.getY() + aheadShape.max(Direction.Axis.Y);
            double stepHeight = stepTop - pos.y;
            if (stepHeight <= 0.52 || stepHeight > 1.15) continue;
            // Authoritative landing-box check immediately rejects 1.56b lantern pillars, bamboo, walls & low ceilings!
            if (level.noBlockCollision(null,
                    AiArenaNavGrid.playerBoxAt(ahead.getX() + 0.5, stepTop, ahead.getZ() + 0.5, 0.30, 1.80), true)) {
                return true;
            }
        }
        return false;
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
