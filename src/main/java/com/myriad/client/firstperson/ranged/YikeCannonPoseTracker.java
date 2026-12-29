package com.myriad.client.firstperson.ranged;

import com.myriad.character.skills.yike.YikeWeaponAnimation;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.firstperson.WeaponBodyPose;
import com.myriad.client.state.YikeClientState;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.network.payload.YikeStatePayload;
import com.myriad.registry.ModItems;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/**
 * Per-entity read-only monotonic pose tracker for Yike (虹轨·伊珂 / 虹烈 {@code hong_lie}).
 *
 * <p>Provides frame-idempotent smooth weights across 30/60/120 fps for first-person sprint/skill
 * blends, third-person full-body skeletal poses, and {@code HeroGarbRenderer} photonic fin/prism
 * linkage—preventing abrupt stance snaps, post-shot teleporting back to idle, or phase jumps.
 */
public final class YikeCannonPoseTracker {
    public record Snapshot(
            double clockTicks,
            int mode,
            int windup,
            float windupProgress,
            boolean steady,
            float sprintWeight,
            float aimWeight,
            float fixedWeight,
            float mobileWeight,
            float beamWeight,
            float beamChargeWeight,
            float heavyChargeWeight,
            float qChargeWeight,
            float basicWeight,
            double basicAge,
            float recoilWeight,
            float recoilPower,
            float denialWeight,
            float denialProgress,
            float barrierWeight,
            float inspectProgress,
            float walkPos,
            float walkSpeed,
            YikeWeaponAnimation.Pose weaponPose,
            Vec3 aimDir) {

        public boolean aiming() {
            return aimWeight > 0.01f;
        }
    }

    /** Smooth presentation weights consumed by {@code HeroGarbRenderer.renderYike}. */
    public record GarbDirective(
            float fixedWeight,
            float mobileWeight,
            float beamWeight,
            float beamChargeWeight,
            float heavyChargeWeight,
            float recoilKick,
            float denialWeight,
            float sprintWeight,
            float inspectProgress,
            boolean steady) {

        public static final GarbDirective IDLE =
                new GarbDirective(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, false);
    }

    /** Pure-state monotonic smoothing entry also directly exercised by unit GameTests. */
    public static final class Entry {
        private double lastClock = Double.NEGATIVE_INFINITY;
        private float sprintWeight;
        private float aimWeight;
        private float fixedWeight;
        private float mobileWeight;
        private float beamWeight;
        private float beamChargeWeight;
        private float heavyChargeWeight;
        private float qChargeWeight;
        private float basicWeight;
        private float recoilWeight;
        private float recoilPower;
        private float denialWeight;
        private float barrierWeight;

        private int lastMode;
        private long lastMoveStarted = Long.MIN_VALUE;
        private Move lastMove;
        private double lastMoveDuration = 5.0;
        private double denialStart = Double.NEGATIVE_INFINITY;
        private double barrierStart = Double.NEGATIVE_INFINITY;
        private double shotHoldUntil = Double.NEGATIVE_INFINITY;
        private double lastSampledClock = Double.NEGATIVE_INFINITY;
        private Snapshot cached;

        public void acceptMove(Move move, long started, int duration, double now, boolean localPlayer, boolean left) {
            if (started < lastMoveStarted) return;
            boolean isNew = started > lastMoveStarted || move != lastMove;
            lastMoveStarted = started;
            lastMove = move;
            lastMoveDuration = Math.max(3.0, duration);
            if (!isNew) return;

            if (localPlayer) {
                YikeCannonCamera.onMove(move, left);
            }
            switch (move) {
                case CANNON_BASIC -> {
                    recoilWeight = Math.max(recoilWeight, 0.55f);
                    recoilPower = Math.max(recoilPower, 0.45f);
                    shotHoldUntil = Math.max(shotHoldUntil, now + 5.5);
                }
                case CANNON_SHOT -> {
                    recoilWeight = 1.0f;
                    recoilPower = Math.max(recoilPower, 0.72f);
                    shotHoldUntil = Math.max(shotHoldUntil, now + 7.5);
                }
                case FIXED_SHOT -> {
                    recoilWeight = 1.0f;
                    recoilPower = Math.max(recoilPower, 0.90f);
                    shotHoldUntil = Math.max(shotHoldUntil, now + 8.5);
                }
                case MOBILE_SHOT -> {
                    recoilWeight = Math.max(recoilWeight, 0.78f);
                    recoilPower = Math.max(recoilPower, 0.60f);
                    shotHoldUntil = Math.max(shotHoldUntil, now + 5.5);
                }
                case HEAVY_FIRE -> {
                    recoilWeight = 1.0f;
                    recoilPower = 1.0f;
                    shotHoldUntil = Math.max(shotHoldUntil, now + 11.5);
                }
                case DENIAL -> {
                    denialStart = now;
                    denialWeight = 1.0f;
                    shotHoldUntil = Math.max(shotHoldUntil, now + 8.0);
                }
                case BARRIER, CALIBRATE, MARK_TICK -> {
                    barrierStart = now;
                    barrierWeight = 1.0f;
                }
                default -> {}
            }
            cached = null;
        }

        public Snapshot sample(
                double clock,
                int mode,
                int windup,
                float windupProgress,
                boolean steady,
                boolean sprinting,
                double basicAge,
                double shotAge,
                float inspectProgress,
                float walkPos,
                float walkSpeed,
                YikeWeaponAnimation.Pose weaponPose,
                Vec3 aimDir,
                boolean localPlayer,
                boolean left) {
            if (cached != null && Math.abs(clock - lastSampledClock) < 1e-6) {
                return cached;
            }
            double dt = Double.isFinite(lastClock) ? Math.clamp(clock - lastClock, 0.0, 2.5) : 0.0;
            lastClock = clock;
            lastSampledClock = clock;

            if (mode != lastMode) {
                if (localPlayer && mode > 0) {
                    YikeCannonCamera.onStanceTransition(mode, left);
                }
                lastMode = mode;
            }

            boolean basicActive = Double.isFinite(basicAge) && basicAge >= 0.0
                    && basicAge < YikeWeaponAnimation.BASIC_CYCLE_TICKS;
            boolean shotRecent = Double.isFinite(shotAge) && shotAge >= 0.0 && shotAge < 6.5;
            boolean holdingPostShot = Double.isFinite(shotHoldUntil) && clock < shotHoldUntil;
            boolean combatActive = mode > 0 || windup >= 0 || basicActive || shotRecent || holdingPostShot;

            float targetSprint = (sprinting && !combatActive && inspectProgress <= 0f) ? 1.0f : 0.0f;
            float targetFixed = (mode == 1) ? 1.0f : (windup == 4 ? Math.clamp(windupProgress, 0f, 1f) : 0.0f);
            float targetMobile = (mode == 2) ? 1.0f : (windup == 5 ? Math.clamp(windupProgress, 0f, 1f) : 0.0f);
            float targetBeam = (mode == 3) ? 1.0f : 0.0f;
            float targetBeamCharge = (mode == 0 && windup == 7) ? Math.clamp(windupProgress, 0.12f, 1.0f) : 0.0f;
            float targetHeavyCharge = (windup == 6) ? Math.clamp(windupProgress, 0.12f, 1.0f) : 0.0f;
            float targetQCharge = (windup == 2) ? Math.clamp(windupProgress, 0.15f, 1.0f) : 0.0f;
            float targetBasic = basicActive ? 1.0f : 0.0f;

            float targetAim = 0f;
            if (mode > 0) {
                targetAim = 1.0f;
            } else if (windup == 2 || windup == 4 || windup == 5 || windup == 6 || windup == 7) {
                targetAim = Math.clamp(0.45f + 0.55f * windupProgress, 0f, 1f);
            } else if (basicActive || shotRecent || holdingPostShot) {
                targetAim = 1.0f;
            } else if (weaponPose.aimBlend() > 0.01) {
                targetAim = (float) Math.clamp(weaponPose.aimBlend(), 0.0, 1.0);
            }

            float denialAge = Double.isFinite(denialStart) ? (float) (clock - denialStart) : Float.POSITIVE_INFINITY;
            float denialProg = (denialAge >= 0f && denialAge <= 8.5f) ? Math.clamp(denialAge / 8.5f, 0f, 1f) : 0f;
            float targetDenial = (denialAge >= 0f && denialAge <= 8.5f)
                    ? (float) (smooth(denialProg / 0.22) * (1.0 - smooth((denialProg - 0.52) / 0.48)))
                    : 0f;

            float barrierAge = Double.isFinite(barrierStart) ? (float) (clock - barrierStart) : Float.POSITIVE_INFINITY;
            float targetBarrier = (barrierAge >= 0f && barrierAge <= 6.5f)
                    ? (float) (smooth((barrierAge / 6.5) / 0.25) * (1.0 - smooth(((barrierAge / 6.5) - 0.45) / 0.55)))
                    : 0f;

            if (dt > 0.0) {
                sprintWeight = approach(sprintWeight, targetSprint, targetSprint > sprintWeight ? 0.36 : 0.58, dt);
                aimWeight = approach(aimWeight, targetAim, targetAim > aimWeight ? 0.62 : 0.34, dt);
                fixedWeight = approach(fixedWeight, targetFixed, targetFixed > fixedWeight ? 0.48 : 0.36, dt);
                mobileWeight = approach(mobileWeight, targetMobile, targetMobile > mobileWeight ? 0.52 : 0.38, dt);
                beamWeight = approach(beamWeight, targetBeam, targetBeam > beamWeight ? 0.68 : 0.34, dt);
                beamChargeWeight = approach(beamChargeWeight, targetBeamCharge,
                        targetBeamCharge > beamChargeWeight ? 0.56 : 0.48, dt);
                heavyChargeWeight = approach(heavyChargeWeight, targetHeavyCharge,
                        targetHeavyCharge > heavyChargeWeight ? 0.54 : 0.44, dt);
                qChargeWeight = approach(qChargeWeight, targetQCharge,
                        targetQCharge > qChargeWeight ? 0.68 : 0.46, dt);
                basicWeight = approach(basicWeight, targetBasic, targetBasic > basicWeight ? 0.85 : 0.38, dt);

                float decayRate = recoilPower >= 0.85f ? 0.28f : 0.42f;
                recoilWeight = approach(recoilWeight, 0f, decayRate, dt);
                if (recoilWeight < 0.01f) {
                    recoilWeight = 0f;
                    recoilPower = 0f;
                }
                denialWeight = approach(denialWeight, targetDenial, 0.72, dt);
                barrierWeight = approach(barrierWeight, targetBarrier, 0.62, dt);
            } else if (Double.isFinite(clock) && cached == null) {
                // First sample initializes immediately to steady-state stance/windup weights.
                sprintWeight = targetSprint;
                aimWeight = targetAim;
                fixedWeight = targetFixed;
                mobileWeight = targetMobile;
                beamWeight = targetBeam;
                beamChargeWeight = targetBeamCharge;
                heavyChargeWeight = targetHeavyCharge;
                qChargeWeight = targetQCharge;
                basicWeight = targetBasic;
                denialWeight = targetDenial;
                barrierWeight = targetBarrier;
            }

            cached = new Snapshot(
                    clock,
                    mode,
                    windup,
                    Math.clamp(windupProgress, 0f, 1f),
                    steady,
                    sprintWeight,
                    aimWeight,
                    fixedWeight,
                    mobileWeight,
                    beamWeight,
                    beamChargeWeight,
                    heavyChargeWeight,
                    qChargeWeight,
                    basicWeight,
                    basicAge,
                    recoilWeight,
                    recoilPower,
                    denialWeight,
                    denialProg,
                    barrierWeight,
                    Math.clamp(inspectProgress, 0f, 1f),
                    walkPos,
                    walkSpeed,
                    weaponPose,
                    aimDir);
            return cached;
        }

        public GarbDirective toGarbDirective(boolean steady) {
            return new GarbDirective(
                    fixedWeight,
                    mobileWeight,
                    beamWeight,
                    beamChargeWeight,
                    heavyChargeWeight,
                    recoilWeight * recoilPower,
                    denialWeight,
                    sprintWeight,
                    cached == null ? 0f : cached.inspectProgress(),
                    steady);
        }
    }

    private static final Map<Integer, Entry> ENTRIES = new HashMap<>();
    private static Object world;

    private YikeCannonPoseTracker() {}

    public static void reset() {
        ENTRIES.clear();
        world = null;
    }

    public static void clear(int entityId) {
        ENTRIES.remove(entityId);
    }

    public static void prune(Minecraft mc) {
        if (mc.level == null || !ClientDataHolder.modEnabled()) {
            reset();
            return;
        }
        if (world != mc.level) {
            reset();
            world = mc.level;
            return;
        }
        ENTRIES.entrySet().removeIf(e -> {
            var ent = mc.level.getEntity(e.getKey());
            return !(ent instanceof LivingEntity l) || !l.isAlive() || l.isRemoved()
                    || !l.getMainHandItem().is(ModItems.HONG_LIE.get());
        });
    }

    public static void receive(WeaponPosePayload payload, LivingEntity actor) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || actor == null || !actor.getMainHandItem().is(ModItems.HONG_LIE.get())) return;
        if (world != mc.level) {
            reset();
            world = mc.level;
        }
        boolean local = actor == mc.player;
        boolean left = actor.getMainArm() == HumanoidArm.LEFT;
        double now = mc.level.getGameTime();
        ENTRIES.computeIfAbsent(actor.getId(), k -> new Entry())
                .acceptMove(payload.move(), payload.started(), payload.duration(), now, local, left);
    }

    public static Snapshot sample(LivingEntity actor, float partial) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || actor == null) {
            return new Entry().sample(0, 0, -1, 0f, false, false,
                    Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, 0f, 0f, 0f,
                    YikeWeaponAnimation.CLOSED, new Vec3(0, 0, 1), false, false);
        }
        if (world != mc.level) {
            reset();
            world = mc.level;
        }
        float pt = Math.clamp(partial, 0f, 1f);
        double clock = mc.level.getGameTime() + pt;
        YikeStatePayload state = YikeClientState.get(actor.getId());
        YikeWeaponAnimation.Pose pose = YikeClientState.weaponPose(actor.getId(), pt);
        double basicAge = WeaponBodyPose.cannonBasicAge(actor, pt);
        double shotAge = WeaponBodyPose.cannonShotAge(actor, pt);
        boolean local = actor == mc.player;
        float inspectProg = local ? (float) YikeWeaponView.inspectProgress(actor.tickCount + pt) : 0f;
        Vec3 aim = state != null && (state.mode() > 0 || state.windup() == 2 || state.windup() == 6 || state.windup() == 7)
                ? YikeClientState.weaponAim(actor.getId(), pt)
                : actor.getLookAngle();
        if (aim.lengthSqr() < 1e-8) aim = actor.getLookAngle();
        float walkPos = actor.walkAnimation.position(pt);
        float walkSpeed = Math.clamp(actor.walkAnimation.speed(pt), 0f, 1f);

        return ENTRIES.computeIfAbsent(actor.getId(), k -> new Entry()).sample(
                clock,
                state == null ? 0 : state.mode(),
                state == null ? -1 : state.windup(),
                state == null ? 0f : state.progress(),
                state != null && state.steady(),
                actor.isSprinting(),
                basicAge,
                shotAge,
                inspectProg,
                walkPos,
                walkSpeed,
                pose,
                aim,
                local,
                actor.getMainArm() == HumanoidArm.LEFT);
    }

    public static GarbDirective garbDirective(LivingEntity actor, float partial) {
        if (actor == null) return GarbDirective.IDLE;
        Snapshot snap = sample(actor, partial);
        Entry entry = ENTRIES.get(actor.getId());
        return entry == null ? GarbDirective.IDLE : entry.toGarbDirective(snap.steady());
    }

    private static float approach(float current, float target, double ratePerTick, double dt) {
        if (dt <= 0.0) return current;
        float alpha = (float) (1.0 - Math.exp(-ratePerTick * dt));
        float next = current + (target - current) * alpha;
        return Math.abs(next - target) < 1e-4f ? target : next;
    }

    private static double smooth(double u) {
        double t = Math.clamp(u, 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }
}
