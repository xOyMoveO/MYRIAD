package com.myriad.character.skills.sulan;

import com.myriad.character.ability.AbilityDamageFormula;
import com.myriad.character.ability.AbilityRuntime.Cast;
import com.myriad.character.ability.AbilityRuntime.Phase;
import com.myriad.character.ability.AbilitySkill;
import com.myriad.character.ability.AbilityVisuals;
import com.myriad.character.ability.ActionTime;
import com.myriad.character.skills.hanze.IceBarriers;
import com.myriad.character.skills.rivet.RivetBarricades;
import com.myriad.combat.DashHitbox;
import com.myriad.combat.InputFailure;
import com.myriad.combat.effect.KnockbackBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;

/**
 * R-A: 御风千里 — requires a planned unobstructed friendly Wind Eye route within 18 blocks and not rooted.
 * First eye is the smallest angular deviation within 12 degrees of aim (then nearest), otherwise nearest.
 * After an 8-action-tick interruptible windup, chains through up to 3 locked eyes (nearest remaining each leg),
 * re-verifying every leg before launch, cutting enemies along each leg and detonating each eye in a 3.5-block
 * storm burst (100% / 65% / 50% repeat scaling, same-leg path+burst deduplicated).
 */
public final class ThousandWindDashSkill extends AbilitySkill {
    public static final int WINDUP_TICKS = 8, SLOW_TICKS = 30, MAX_EYES = 3;
    public static final double RANGE = 18, PATH_RADIUS = 1.4, IMPACT_RADIUS = 3.5;
    public static final float SLOW_RATE = .30f;
    public static final double AIM_CONE_DEGREES = 12.0;
    public static final int MIN_LEG_WARNING_ACTION_TICKS = 4;
    public static final double DISTANCE_EPSILON = 1.0E-4;
    public static final double ANGLE_TIE_EPSILON = 1.0E-5;
    public static final double DISTANCE_TIE_EPSILON = 1.0E-5;
    public static final double CONE_EPSILON = 1.0E-6;

    private static final double PLAYER_HALF_WIDTH = 0.3, PLAYER_HEIGHT = 1.8, SWEEP_STEP = 0.4;
    private static final int CHAIN_TIMEOUT_REAL_TICKS = 3600;

    public static float repeatScale(int hitIndex) {
        return hitIndex <= 1 ? 1.0f : hitIndex == 2 ? 0.65f : 0.50f;
    }

    private static final AbilityDamageFormula DAMAGE = AbilityDamageFormula.bonusPhysical(125, 55, .70f);

    @Override public List<AbilityDamageFormula> damageFormulas() {
        return List.of(DAMAGE);
    }

    public ThousandWindDashSkill(Definition definition) {
        super(definition);
    }

    @Override public boolean hasOwnCastSound() { return true; }

    @Override public void windupPose(Cast c, boolean winding) {
        WindCastCues.windup(c, winding);
        if (!winding && c.phase() == Phase.WINDUP) {
            var memory = c.memory("ra_interrupt");
            long token = c.castId() + 1L;
            if (memory.last != token) {
                memory.last = token;
                interrupt(c);
            }
        }
    }

    @Override public void dashPose(Cast c, DashPose phase, Vec3 direction) {
        dashPose(c, phase, direction, 0);
    }

    private static void dashPose(Cast c, DashPose phase, Vec3 direction, int stage) {
        WindWalkingBladeSkill.trackSkillDash(c, phase);
        WindCastCues.dash(c, phase, direction, stage);
    }

    @Override public void present(Cast c) {
        AbilityVisuals.charging(c, WINDUP_TICKS, RANGE, .35);
    }

    @Override public boolean canRelease(Cast c) {
        if (c.data.getBuff("g1_root") > 0) return false;
        return !planRoute(c.player.position(), c.player.getEyePosition(), c.player.getLookAngle(),
                eyeRefs(c.player), c.now(), serverLegCheck(c), serverLegCheck(c)).isEmpty();
    }

    @Override public InputFailure releaseRejection(Cast c) {
        return c.data.getBuff("g1_root") > 0 ? InputFailure.ROOT : InputFailure.TARGET;
    }

    @Override public void release(Cast c) {
        ServerPlayer player = c.player;
        long now = c.now();
        List<WindEyes.EyeRef> plan = planRoute(player.position(), player.getEyePosition(), player.getLookAngle(),
                eyeRefs(player), now, serverLegCheck(c), serverLegCheck(c));
        if (plan.isEmpty()) {
            dashPose(c, DashPose.CANCEL, c.forward(1));
            return;
        }
        WindEyes.lockFirstEye(player, plan.getFirst().id());
        SulanAudio.play(player, "ult_windup", 0.72f, 1.0f, false);
        double rate = ActionTime.multiplier(player.getUUID(), now);
        WindVisuals.ultLegWarning(c, player.position(), plan.getFirst().pos(),
                warningLife(WINDUP_TICKS, rate));
        ChainRun run = new ChainRun(c, plan, KnockbackBuffer.impulseToken(player), DAMAGE.value(c));
        c.windup(WINDUP_TICKS, 0, () -> startChain(run));
        c.whileActive(CHAIN_TIMEOUT_REAL_TICKS, age -> {
            if (c.phase() != Phase.WINDUP) return false;
            if (c.data.getBuff("g1_root") > 0 || !c.player.isAlive()) {
                c.cancelCast();
                return false;
            }
            return true;
        });
    }

    /** Pure route planner shared by server casts and owner client previews. */
    @FunctionalInterface
    public interface LegPassable {
        boolean clear(Vec3 from, Vec3 to);
    }

    /**
     * Plans the locked eye sequence without mutating any world or player state.
     * Start candidates are active eyes within {@link #RANGE} of {@code casterPos} whose first leg is passable.
     * First eye prefers smallest angular deviation within {@link #AIM_CONE_DEGREES} (ties: distance,
     * createdAt, id), otherwise nearest valid eye. Each later leg picks the nearest unused initial candidate
     * within {@link #RANGE} whose leg is passable (ties: createdAt, id), up to {@link #MAX_EYES}.
     */
    public static List<WindEyes.EyeRef> planRoute(
            Vec3 casterPos, Vec3 casterEyePos, Vec3 lookDir,
            List<WindEyes.EyeRef> candidates, long now,
            LegPassable firstLegCheck, LegPassable nextLegCheck) {
        return planRoute(casterPos, casterEyePos, lookDir, candidates, now, 0, firstLegCheck, nextLegCheck);
    }

    /** Shared route planner with an optional locked first eye (used by owner preview during R-A windup). */
    public static List<WindEyes.EyeRef> planRoute(
            Vec3 casterPos, Vec3 casterEyePos, Vec3 lookDir,
            List<WindEyes.EyeRef> candidates, long now, int lockedFirstEyeId,
            LegPassable firstLegCheck, LegPassable nextLegCheck) {
        if (casterPos == null || candidates == null || candidates.isEmpty()) return List.of();
        LegPassable firstCheck = firstLegCheck == null ? (from, to) -> true : firstLegCheck;
        LegPassable nextCheck = nextLegCheck == null ? (from, to) -> true : nextLegCheck;
        double maxDist = RANGE + DISTANCE_EPSILON;
        double maxDistSqr = maxDist * maxDist;
        List<WindEyes.EyeRef> pool = new ArrayList<>();
        WindEyes.EyeRef locked = null;
        for (WindEyes.EyeRef eye : candidates) {
            if (eye == null || eye.pos() == null) continue;
            if (now >= eye.expiresAt()) continue;
            if (!finite(eye.pos()) || !finite(casterPos)) continue;
            if (lockedFirstEyeId > 0 && eye.id() == lockedFirstEyeId) locked = eye;
            if (eye.pos().distanceToSqr(casterPos) > maxDistSqr) continue;
            if (!firstCheck.clear(casterPos, eye.pos())) continue;
            pool.add(eye);
        }
        WindEyes.EyeRef first = locked != null ? locked : (pool.isEmpty() ? null : selectFirstEye(casterPos, casterEyePos, lookDir, pool));
        if (first == null) return List.of();
        List<WindEyes.EyeRef> route = new ArrayList<>(MAX_EYES);
        route.add(first);
        List<WindEyes.EyeRef> remaining = new ArrayList<>(pool.size());
        for (WindEyes.EyeRef eye : pool) {
            if (eye.id() == first.id()) continue;
            remaining.add(eye);
        }
        Vec3 previous = first.pos();
        while (route.size() < MAX_EYES && !remaining.isEmpty()) {
            WindEyes.EyeRef next = selectNextEye(previous, remaining, nextCheck);
            if (next == null) break;
            route.add(next);
            remaining.remove(next);
            previous = next.pos();
        }
        return List.copyOf(route);
    }

    private static WindEyes.EyeRef selectFirstEye(Vec3 casterPos, Vec3 casterEyePos, Vec3 lookDir,
                                                  List<WindEyes.EyeRef> pool) {
        Vec3 eyeOrigin = casterEyePos == null ? casterPos : casterEyePos;
        Vec3 look = lookDir == null || lookDir.lengthSqr() < 1.0E-12 ? null : lookDir.normalize();
        double coneLimit = Math.toRadians(AIM_CONE_DEGREES) + CONE_EPSILON;
        WindEyes.EyeRef bestAimed = null;
        double bestAngle = Double.POSITIVE_INFINITY;
        double bestAimedDist = Double.POSITIVE_INFINITY;
        for (WindEyes.EyeRef eye : pool) {
            double angle = angularDeviation(eyeOrigin, look, eye.pos());
            if (angle > coneLimit) continue;
            double distance = eye.pos().distanceTo(casterPos);
            if (bestAimed == null || betterAimed(angle, distance, eye, bestAngle, bestAimedDist, bestAimed)) {
                bestAimed = eye;
                bestAngle = angle;
                bestAimedDist = distance;
            }
        }
        if (bestAimed != null) return bestAimed;
        WindEyes.EyeRef best = null;
        double bestDist = Double.POSITIVE_INFINITY;
        for (WindEyes.EyeRef eye : pool) {
            double distance = eye.pos().distanceTo(casterPos);
            if (best == null || betterNearest(distance, eye, bestDist, best)) {
                best = eye;
                bestDist = distance;
            }
        }
        return best;
    }

    private static WindEyes.EyeRef selectNextEye(Vec3 previous, List<WindEyes.EyeRef> remaining,
                                                 LegPassable check) {
        WindEyes.EyeRef best = null;
        double bestDist = Double.POSITIVE_INFINITY;
        double maxDist = RANGE + DISTANCE_EPSILON;
        for (WindEyes.EyeRef eye : remaining) {
            double distance = eye.pos().distanceTo(previous);
            if (distance > maxDist) continue;
            if (!check.clear(previous, eye.pos())) continue;
            if (best == null || betterNearest(distance, eye, bestDist, best)) {
                best = eye;
                bestDist = distance;
            }
        }
        return best;
    }

    private static double angularDeviation(Vec3 casterEyePos, Vec3 normalizedLook, Vec3 eyePos) {
        if (normalizedLook == null) return Math.PI;
        Vec3 toEye = eyePos.add(0, 0.5, 0).subtract(casterEyePos);
        if (toEye.lengthSqr() < 1.0E-12) return 0.0;
        double dot = normalizedLook.dot(toEye.normalize());
        return Math.acos(Math.clamp(dot, -1.0, 1.0));
    }

    private static boolean betterAimed(double angle, double distance, WindEyes.EyeRef eye,
                                       double bestAngle, double bestDistance, WindEyes.EyeRef best) {
        if (angle < bestAngle - ANGLE_TIE_EPSILON) return true;
        if (Math.abs(angle - bestAngle) > ANGLE_TIE_EPSILON) return false;
        if (distance < bestDistance - DISTANCE_TIE_EPSILON) return true;
        if (Math.abs(distance - bestDistance) > DISTANCE_TIE_EPSILON) return false;
        return earlier(eye, best);
    }

    private static boolean betterNearest(double distance, WindEyes.EyeRef eye,
                                         double bestDistance, WindEyes.EyeRef best) {
        if (distance < bestDistance - DISTANCE_TIE_EPSILON) return true;
        if (Math.abs(distance - bestDistance) > DISTANCE_TIE_EPSILON) return false;
        return earlier(eye, best);
    }

    private static boolean earlier(WindEyes.EyeRef eye, WindEyes.EyeRef best) {
        if (eye.createdAt() != best.createdAt()) return eye.createdAt() < best.createdAt();
        return eye.id() < best.id();
    }

    /**
     * Level-only passability test usable on both ServerLevel and ClientLevel, matching the server leg check
     * for static world geometry: low/mid collider rays plus a player-width volumetric sweep along the leg.
     */
    public static boolean hasClearLeg(Level level, Vec3 from, Vec3 to) {
        if (level == null || from == null || to == null || !finite(from) || !finite(to)) return false;
        Vec3 horizontal = new Vec3(to.x - from.x, 0, to.z - from.z);
        double dy = to.y - from.y;
        double length = horizontal.length();
        int steps = Math.max(1, (int) Math.ceil(Math.max(length, Math.abs(dy)) / SWEEP_STEP));
        for (int i = 0; i <= steps; i++) {
            double t = i / (double) steps;
            Vec3 at = from.add(horizontal.scale(t)).add(0, dy * t, 0);
            if (!level.hasChunkAt(BlockPos.containing(at))) return false;
            AABB box = playerBox(at);
            if (!level.getWorldBorder().isWithinBounds(box)) return false;
            if (boxBlocked(level, box)) return false;
        }
        CollisionContext context = CollisionContext.empty();
        if (level.clip(new ClipContext(from.add(0, 0.5, 0), to.add(0, 0.5, 0),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, context)).getType() != HitResult.Type.MISS) return false;
        return level.clip(new ClipContext(from.add(0, 1.2, 0), to.add(0, 1.2, 0),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, context)).getType() == HitResult.Type.MISS;
    }

    /**
     * Server-side leg passability: static world geometry plus the real entity-width sweep and enemy
     * IceBarrier/RivetBarricade interception.
     */
    public static boolean hasClearLeg(Level level, Entity entity, Vec3 from, Vec3 to) {
        if (!hasClearLeg(level, from, to)) return false;
        if (entity == null) return true;
        Vec3 delta = to.subtract(from);
        Vec3 horizontal = new Vec3(delta.x, 0, delta.z);
        int steps = Math.max(1, (int) Math.ceil(Math.max(horizontal.length(), Math.abs(delta.y)) / SWEEP_STEP));
        AABB body = entity.getBoundingBox().move(from.subtract(entity.position()));
        Vec3 step = delta.scale(1.0 / steps);
        for (int i = 0; i < steps; i++) {
            AABB swept = body.move(delta.scale(i / (double) steps)).expandTowards(step);
            if (!level.noBlockCollision(entity, swept, false)) return false;
        }
        if (entity instanceof ServerPlayer serverPlayer) {
            if (IceBarriers.blocksDash(serverPlayer, from, to)
                    || RivetBarricades.blocksDash(serverPlayer, from, to)) return false;
        }
        return true;
    }

    private static AABB playerBox(Vec3 at) {
        return new AABB(at.x - PLAYER_HALF_WIDTH, at.y, at.z - PLAYER_HALF_WIDTH,
                at.x + PLAYER_HALF_WIDTH, at.y + PLAYER_HEIGHT, at.z + PLAYER_HALF_WIDTH);
    }

    private static boolean boxBlocked(Level level, AABB box) {
        BlockPos min = BlockPos.containing(box.minX, box.minY, box.minZ);
        BlockPos max = BlockPos.containing(box.maxX, box.maxY, box.maxZ);
        var query = Shapes.create(box);
        for (BlockPos pos : BlockPos.betweenClosed(min.getX(), min.getY(), min.getZ(),
                max.getX(), max.getY(), max.getZ())) {
            BlockState state = level.getBlockState(pos);
            if (state.isAir()) continue;
            var shape = state.getCollisionShape(level, pos);
            if (shape.isEmpty()) continue;
            if (Shapes.joinIsNotEmpty(shape.move(pos.getX(), pos.getY(), pos.getZ()), query, BooleanOp.AND)) {
                return true;
            }
        }
        return false;
    }

    private static boolean finite(Vec3 value) {
        return Double.isFinite(value.x) && Double.isFinite(value.y) && Double.isFinite(value.z);
    }

    private static List<WindEyes.EyeRef> eyeRefs(ServerPlayer player) {
        List<WindEyes.Eye> eyes = WindEyes.active(player);
        if (eyes.isEmpty()) return List.of();
        List<WindEyes.EyeRef> refs = new ArrayList<>(eyes.size());
        for (WindEyes.Eye eye : eyes) refs.add(eye.ref());
        return refs;
    }

    private static LegPassable serverLegCheck(Cast c) {
        return (from, to) -> hasClearLeg(c.player.level(), c.player, from, to);
    }

    private static int warningLife(double actionTicks, double rate) {
        double safeRate = Math.max(1.0E-6, rate);
        int ticks = (int) Math.ceil(Math.max(1.0, actionTicks) / safeRate);
        return Math.clamp(ticks, 1, 120);
    }

    private static void interrupt(Cast c) {
        SulanAudio.play(c.player, "ult_interrupt", 0.65f, 1.0f, false);
        WindEyes.clearLockedFirstEye(c.player);
        AbilityVisuals.cancelSkill(c);
    }

    private static final class ChainRun {
        final Cast c;
        final List<WindEyes.EyeRef> plan;
        final int plannedFinalEyeId;
        final long impulseToken;
        final float baseDamage;
        final Map<UUID, Integer> hitCounts = new HashMap<>();
        final Set<UUID> legDamaged = new HashSet<>();
        Cast.GuidedMotion motion;
        int legIndex;
        int legTicks;
        double legWork, legLength, moved;
        Vec3 legDir = Vec3.ZERO, target = Vec3.ZERO;
        double warningActionTicks;
        long lastTick = Long.MIN_VALUE;
        boolean startedPose, moving, paused, legSoundPlayed, detonatedPlannedFinalEye, ended;

        ChainRun(Cast c, List<WindEyes.EyeRef> plan, long impulseToken, float baseDamage) {
            this.c = c;
            this.plan = plan;
            this.plannedFinalEyeId = plan.getLast().id();
            this.impulseToken = impulseToken;
            this.baseDamage = baseDamage;
        }
    }

    private void startChain(ChainRun run) {
        Cast c = run.c;
        ServerPlayer player = c.player;
        run.motion = c.guide();
        if (!verifyLeg(run, 0)) {
            abortChain(run, DashPose.CANCEL, true);
            return;
        }
        run.lastTick = c.now();
        c.offensiveAction();
        beginLeg(run, 0, ActionTime.multiplier(player.getUUID(), c.now()));
        if (!run.ended) {
            c.whileActive(CHAIN_TIMEOUT_REAL_TICKS, age -> tickChain(run), () -> onChainCancelled(run));
        }
    }

    private boolean baseValid(ChainRun run) {
        Cast c = run.c;
        ServerPlayer player = c.player;
        return player.isAlive() && run.motion != null && run.motion.valid()
                && c.data.getBuff("g1_stun") <= 0 && c.data.getBuff("g1_root") <= 0
                && KnockbackBuffer.impulseToken(player) == run.impulseToken;
    }

    private boolean verifyLeg(ChainRun run, int index) {
        Cast c = run.c;
        ServerPlayer player = c.player;
        if (index < 0 || index >= run.plan.size() || !baseValid(run)) return false;
        WindEyes.EyeRef eye = run.plan.get(index);
        if (!eyeStillActive(player, eye.id())) return false;
        Vec3 from = player.position();
        if (eye.pos().distanceTo(from) > RANGE + DISTANCE_EPSILON) return false;
        return hasClearLeg(player.level(), player, from, eye.pos());
    }

    private static boolean eyeStillActive(ServerPlayer player, int eyeId) {
        for (WindEyes.Eye eye : WindEyes.active(player)) {
            if (eye.id() == eyeId) return true;
        }
        return false;
    }

    private boolean tickChain(ChainRun run) {
        if (run.ended) return false;
        Cast c = run.c;
        long now = c.now();
        if (now == run.lastTick) return true;
        run.lastTick = now;
        ServerPlayer player = c.player;
        double rate = ActionTime.multiplier(player.getUUID(), now);
        if (run.paused) {
            if (!baseValid(run)) {
                abortChain(run, DashPose.CANCEL, true);
                return false;
            }
            run.warningActionTicks += rate;
            if (run.warningActionTicks + 1.0E-9 < MIN_LEG_WARNING_ACTION_TICKS) return true;
            if (!verifyLeg(run, run.legIndex)) {
                abortChain(run, DashPose.CANCEL, true);
                return false;
            }
            beginLeg(run, run.legIndex, rate);
            return !run.ended;
        }
        if (!run.moving) return !run.ended;
        if (!baseValid(run)) {
            abortChain(run, DashPose.CANCEL, true);
            return false;
        }
        run.warningActionTicks += rate;
        advanceLeg(run, rate);
        return !run.ended;
    }

    private void beginLeg(ChainRun run, int index, double rate) {
        Cast c = run.c;
        ServerPlayer player = c.player;
        run.legIndex = index;
        run.paused = false;
        run.moving = true;
        run.legSoundPlayed = false;
        run.legDamaged.clear();
        WindEyes.EyeRef eye = run.plan.get(index);
        Vec3 start = player.position();
        run.target = eye.pos();
        Vec3 delta = run.target.subtract(start);
        run.legLength = delta.length();
        run.legDir = run.legLength > 1.0E-8 ? delta.scale(1.0 / run.legLength) : c.forward(1);
        run.legTicks = Math.clamp((int) Math.ceil(run.legLength / 3.0), 3, 6);
        run.legWork = 0;
        run.moved = 0;
        run.warningActionTicks = 0;
        if (index + 1 < run.plan.size()) {
            double leadActionTicks = Math.max(run.legTicks, MIN_LEG_WARNING_ACTION_TICKS);
            WindVisuals.ultLegWarning(c, run.target, run.plan.get(index + 1).pos(),
                    warningLife(leadActionTicks, rate));
        }
        if (index > 0) SulanAudio.playAt(player, start, "ult_turn", 0.62f, 1.0f, false);
        advanceLeg(run, rate);
    }

    private void advanceLeg(ChainRun run, double rate) {
        Cast c = run.c;
        ServerPlayer player = c.player;
        if (!run.moving || run.ended) return;
        double remainingWork = run.legTicks - run.legWork;
        if (remainingWork <= 1.0E-9) {
            completeLeg(run);
            return;
        }
        double action = Math.min(rate, remainingWork);
        double remainingDist = Math.max(0.0, run.legLength - run.moved);
        if (remainingDist <= 1.0E-6) {
            run.legWork += action;
            completeLeg(run);
            return;
        }
        double stepLen = remainingDist * (action / remainingWork);
        Vec3 before = player.position();
        boolean clear = run.motion.step(run.legDir.scale(stepLen));
        if (!clear) {
            abortChain(run, baseValid(run) ? DashPose.FINISH : DashPose.CANCEL, true);
            return;
        }
        Vec3 after = player.position();
        for (LivingEntity victim : DashHitbox.targets(player, before, after, PATH_RADIUS, Set.of())) {
            applyChainHit(c, victim, run.baseDamage, run.hitCounts, run.legDamaged);
        }
        WindVisuals.ultLegActive(c, before, after);
        if (!run.startedPose) {
            run.startedPose = true;
            dashPose(c, DashPose.START, run.legDir);
        } else {
            dashPose(c, DashPose.MOVING, run.legDir);
        }
        if (!run.legSoundPlayed) {
            run.legSoundPlayed = true;
            SulanAudio.playAt(player, after, "dash" + (run.legIndex + 1), 0.72f,
                    1.0f + run.legIndex * 0.06f, false);
        }
        run.moved += Math.max(0.0, after.subtract(before).dot(run.legDir));
        run.legWork += action;
        if (run.moved >= run.legLength - 1.0E-4 || run.legWork + 1.0E-9 >= run.legTicks
                || after.distanceToSqr(run.target) <= 1.0E-4) {
            completeLeg(run);
        }
    }

    private void completeLeg(ChainRun run) {
        Cast c = run.c;
        ServerPlayer player = c.player;
        WindEyes.EyeRef eye = run.plan.get(run.legIndex);
        boolean finalEye = run.legIndex == run.plan.size() - 1 && eye.id() == run.plannedFinalEyeId;
        if (WindEyes.detonate(player, eye.id())) {
            if (finalEye) run.detonatedPlannedFinalEye = true;
            for (LivingEntity target : c.enemies(eye.pos(), IMPACT_RADIUS)) {
                applyChainHit(c, target, run.baseDamage, run.hitCounts, run.legDamaged);
            }
            WindVisuals.chainBurst(c, eye.pos(), IMPACT_RADIUS, finalEye);
        }
        run.legDamaged.clear();
        run.moving = false;
        if (run.legIndex >= run.plan.size() - 1) {
            finishSuccess(run);
        } else {
            run.paused = true;
            run.legIndex++;
        }
    }

    private void finishSuccess(ChainRun run) {
        if (run.ended) return;
        run.ended = true;
        Cast c = run.c;
        WindEyes.clearLockedFirstEye(c.player);
        if (run.motion != null) run.motion.finish(Vec3.ZERO);
        Vec3 dir = run.legDir.lengthSqr() > 1.0E-8 ? run.legDir : c.forward(1);
        dashPose(c, DashPose.FINISH, dir, run.detonatedPlannedFinalEye ? 1 : 0);
    }

    private void abortChain(ChainRun run, DashPose pose, boolean interruptSound) {
        if (run.ended) return;
        run.ended = true;
        Cast c = run.c;
        AbilityVisuals.cancelSkill(c);
        WindEyes.clearLockedFirstEye(c.player);
        if (run.motion != null) run.motion.finish(Vec3.ZERO);
        Vec3 dir = run.legDir.lengthSqr() > 1.0E-8 ? run.legDir : c.forward(1);
        dashPose(c, pose, dir, 0);
        if (interruptSound) SulanAudio.play(c.player, "ult_interrupt", 0.65f, 1.0f, false);
    }

    private void onChainCancelled(ChainRun run) {
        if (run.ended) return;
        run.ended = true;
        Cast c = run.c;
        WindEyes.clearLockedFirstEye(c.player);
        if (run.motion != null && run.motion.valid()) run.motion.finish(Vec3.ZERO);
        AbilityVisuals.cancelSkill(c);
    }

    private void applyChainHit(Cast c, LivingEntity target, float baseDamage,
            Map<UUID, Integer> hitCounts, Set<UUID> legDamaged) {
        if (!legDamaged.add(target.getUUID())) return;
        int hitIndex = hitCounts.merge(target.getUUID(), 1, Integer::sum);
        float scaled = baseDamage * repeatScale(hitIndex);
        if (c.damageRapid(target, scaled, DAMAGE.kind())) {
            WindVisuals.cut(c, target, .75, 110);
        }
        c.slow(target, SLOW_RATE, SLOW_TICKS);
    }
}
