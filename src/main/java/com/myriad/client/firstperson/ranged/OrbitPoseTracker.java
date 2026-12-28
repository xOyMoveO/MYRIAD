package com.myriad.client.firstperson.ranged;

import com.myriad.client.ClientDataHolder;
import com.myriad.client.state.QinuoClient;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import com.myriad.registry.ModItems;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;

/**
 * Shared client pose tracker for Qinuo (first-person and third-person, local and remote players).
 * Converts discrete WeaponPosePayload cues and local QinuoClient snapshots into continuous,
 * frame-idempotent animation phases.
 */
public final class OrbitPoseTracker {
    private static final WeakHashMap<LivingEntity, Track> TRACKS = new WeakHashMap<>();

    private OrbitPoseTracker() {}

    public static final class Track {
        long lastShotStart = Long.MIN_VALUE;
        int shotParity;
        int shotGun;
        double shotStartTime = Double.NEGATIVE_INFINITY;
        double leftArmorShotTime = Double.NEGATIVE_INFINITY;
        double rightArmorShotTime = Double.NEGATIVE_INFINITY;

        double reloadStartTime = Double.NEGATIVE_INFINITY;
        double reloadDuration = 32.0;
        double perfectPulseTime = Double.NEGATIVE_INFINITY;

        double commandStartTime = Double.NEGATIVE_INFINITY;
        boolean commandFormation;

        double dashStartTime = Double.NEGATIVE_INFINITY;
        float dashYaw;

        double qChargeStart = Double.NEGATIVE_INFINITY;
        double qChargeDuration = 8.0;
        double qFireStart = Double.NEGATIVE_INFINITY;

        double wFirstStart = Double.NEGATIVE_INFINITY;
        double wFirstDuration = 7.0;
        double wSecondStart = Double.NEGATIVE_INFINITY;
        double wSecondDuration = 10.0;

        double rChargeStart = Double.NEGATIVE_INFINITY;
        double rChargeDuration = 10.0;
        double rFireStart = Double.NEGATIVE_INFINITY;

        double fortCastStart = Double.NEGATIVE_INFINITY;
        double fortCastDuration = 12.0;

        double disengageStart = Double.NEGATIVE_INFINITY;
        double inspectStart = Double.NEGATIVE_INFINITY;

        // Smooth local tracking fields (updated monotonically on tick/frame without double-stepping)
        int lastGun = -1;
        double swapStartTime = Double.NEGATIVE_INFINITY;
        int lastMode = 0;
        double sprintBlend;
        double lastSprintSample = Double.NaN;
        double armorLockCarry;
        double armorExitTime = Double.NEGATIVE_INFINITY;

        public void reset() {
            lastShotStart = Long.MIN_VALUE;
            shotParity = 0;
            shotStartTime = leftArmorShotTime = rightArmorShotTime = Double.NEGATIVE_INFINITY;
            reloadStartTime = perfectPulseTime = commandStartTime = dashStartTime = Double.NEGATIVE_INFINITY;
            qChargeStart = qFireStart = wFirstStart = wSecondStart = Double.NEGATIVE_INFINITY;
            rChargeStart = rFireStart = fortCastStart = disengageStart = inspectStart = Double.NEGATIVE_INFINITY;
            swapStartTime = armorExitTime = Double.NEGATIVE_INFINITY;
            lastGun = -1;
            lastMode = 0;
            sprintBlend = 0.0;
            lastSprintSample = Double.NaN;
            armorLockCarry = 0.0;
        }

        public double sampleSprint(double now, boolean sprinting) {
            double target = sprinting ? 1.0 : 0.0;
            if (!Double.isFinite(lastSprintSample) || now < lastSprintSample) {
                sprintBlend = target;
            } else if (now > lastSprintSample) {
                double dt = Math.min(4.0, now - lastSprintSample);
                sprintBlend += (target - sprintBlend) * (1.0 - Math.exp(-0.42 * dt));
            }
            lastSprintSample = now;
            return sprintBlend;
        }

        public double progress(double start, double duration, double now) {
            if (!Double.isFinite(start) || duration <= 0.0 || now < start) return 0.0;
            double p = (now - start) / duration;
            return p >= 1.0 ? 0.0 : p;
        }

        public double age(double start, double now) {
            if (!Double.isFinite(start) || now < start) return Double.POSITIVE_INFINITY;
            return now - start;
        }

        public double dashAge(double now) { return age(dashStartTime, now); }
        public double qChargeProgress(double now) { return progress(qChargeStart, qChargeDuration, now); }
        public double rChargeProgress(double now) { return progress(rChargeStart, rChargeDuration, now); }
        public double wFirstProgress(double now) { return progress(wFirstStart, wFirstDuration, now); }
        public double wSecondProgress(double now) { return progress(wSecondStart, wSecondDuration, now); }
        public double leftArmorShotAge(double now) { return age(leftArmorShotTime, now); }
        public double rightArmorShotAge(double now) { return age(rightArmorShotTime, now); }

        public double dashSideRelative(LivingEntity actor) {
            float rel = Mth.wrapDegrees(dashYaw - actor.getYRot());
            return Math.clamp(Math.sin(Math.toRadians(rel)), -1.0, 1.0);
        }

        public double dashForwardRelative(LivingEntity actor) {
            float rel = Mth.wrapDegrees(dashYaw - actor.getYRot());
            return Math.cos(Math.toRadians(rel));
        }

        public double inspectProgress(double now) {
            return progress(inspectStart, OrbitRifleKinematics.INSPECT_TICKS, now);
        }

        public void startInspect(double now) {
            inspectStart = now;
        }

        public void cancelInspect() {
            inspectStart = Double.NEGATIVE_INFINITY;
        }

        public double armorDisengageLock(double now, double liveLock) {
            if (liveLock > 0.01) {
                armorLockCarry = liveLock;
                armorExitTime = Double.NEGATIVE_INFINITY;
                return liveLock;
            }
            if (armorLockCarry > 0.35 && !Double.isFinite(armorExitTime)) {
                armorExitTime = now;
            }
            if (Double.isFinite(armorExitTime)) {
                double p = (now - armorExitTime) / OrbitRifleKinematics.DISENGAGE_TICKS;
                if (p >= 0.0 && p < 1.0) {
                    return armorLockCarry * (1.0 - OrbitRifleKinematics.smoother(p));
                }
                armorLockCarry = 0.0;
                armorExitTime = Double.NEGATIVE_INFINITY;
            }
            return 0.0;
        }
    }

    public static Track get(LivingEntity actor) {
        return TRACKS.computeIfAbsent(actor, ignored -> new Track());
    }

    public static Track peek(LivingEntity actor) {
        return TRACKS.get(actor);
    }

    public static void clear(LivingEntity actor) {
        if (actor != null) TRACKS.remove(actor);
    }

    public static void resetAll() {
        TRACKS.clear();
    }

    public static void prune(Minecraft mc) {
        if (mc.level == null) {
            TRACKS.clear();
            return;
        }
        TRACKS.keySet().removeIf(e -> e.level() != mc.level || e.isRemoved() || !e.isAlive()
                || !e.getMainHandItem().is(ModItems.ORBIT.get()));
    }

    public static void receive(WeaponPosePayload p, LivingEntity actor) {
        if (actor == null || !actor.getMainHandItem().is(ModItems.ORBIT.get())) return;
        var level = Minecraft.getInstance().level;
        if (level == null) return;
        Track t = get(actor);
        // Convert world gameTime start into actor.tickCount timebase so partialTick stays smooth.
        long ageTicks = Math.max(0L, level.getGameTime() - p.started());
        double start = actor.tickCount - ageTicks;
        double dur = Math.max(1.0, p.duration() / Math.max(0.1, p.rate()));

        if (p.move() != Move.RELAX) t.cancelInspect();

        switch (p.move()) {
            case CANNON_BASIC, CANNON_SHOT -> {
                if (p.started() != t.lastShotStart || start > t.shotStartTime + 0.5) {
                    t.lastShotStart = p.started();
                    t.shotParity++;
                }
                t.shotStartTime = start;
                t.shotGun = p.move() == Move.CANNON_SHOT ? 3 : 0;
                t.reloadStartTime = Double.NEGATIVE_INFINITY;
            }
            case MOBILE_SHOT -> {
                if (p.started() != t.lastShotStart || start > t.shotStartTime + 0.5) {
                    t.lastShotStart = p.started();
                    t.shotParity++;
                }
                t.shotStartTime = start;
                if ((t.shotParity & 1) == 0) t.leftArmorShotTime = start;
                else t.rightArmorShotTime = start;
            }
            case CALIBRATE -> {
                t.reloadStartTime = start;
                t.reloadDuration = Math.max(12.0, dur);
            }
            case MARK_TICK -> {
                if (t.progress(t.reloadStartTime, t.reloadDuration, actor.tickCount) > 0.0) {
                    t.perfectPulseTime = start;
                    t.reloadStartTime = Double.NEGATIVE_INFINITY;
                } else {
                    t.commandStartTime = start;
                    t.commandFormation = false;
                }
            }
            case ECHO -> {
                t.commandStartTime = start;
                t.commandFormation = true;
            }
            case STEP -> {
                t.dashStartTime = start;
                t.dashYaw = p.yaw();
            }
            case LINE_READY -> {
                t.qChargeStart = start;
                t.qChargeDuration = dur;
                t.qFireStart = Double.NEGATIVE_INFINITY;
            }
            case LINE -> {
                t.qChargeStart = Double.NEGATIVE_INFINITY;
                t.qFireStart = start;
            }
            case FIRST -> {
                t.wFirstStart = start;
                t.wFirstDuration = dur;
                t.wSecondStart = Double.NEGATIVE_INFINITY;
            }
            case SECOND -> {
                t.wSecondStart = start;
                t.wSecondDuration = dur;
            }
            case DOME -> {
                t.rChargeStart = start;
                t.rChargeDuration = dur;
                t.rFireStart = Double.NEGATIVE_INFINITY;
            }
            case HEAVY_FIRE -> {
                t.rChargeStart = Double.NEGATIVE_INFINITY;
                t.rFireStart = start;
                t.disengageStart = start;
            }
            case FOLLOW_READY -> {
                // Used for both R1 assembly (when armor lock > 0) and R2 Fortress deployment
                t.fortCastStart = start;
                t.fortCastDuration = dur;
            }
            case RELAX -> {
                t.qChargeStart = t.rChargeStart = t.fortCastStart = Double.NEGATIVE_INFINITY;
                t.disengageStart = start;
            }
            default -> {}
        }
    }

    /** Syncs local-only snapshot transitions (gun form swaps, armor exits, stun resets). */
    public static void syncLocal(AbstractClientPlayer player, double now) {
        Track t = get(player);
        var v = QinuoClient.view();
        if (v == null || ClientDataHolder.buffTicks("g1_stun") > 0 || !player.isAlive() || player.isSpectator()) {
            t.cancelInspect();
            return;
        }
        if (player.isSprinting() || v.mode() != 0 || v.assembly() > 0 || v.reload() > 0) {
            t.cancelInspect();
        }
        if (t.lastGun >= 0 && t.lastGun != v.gun() && v.mode() == 0 && v.assembly() == 0) {
            t.swapStartTime = now;
        }
        t.lastGun = v.gun();
        if (t.lastMode == 3 && v.mode() == 0 && !Double.isFinite(t.disengageStart)) {
            t.disengageStart = now;
        }
        t.lastMode = v.mode();
        // Keep local reload continuous when reload ends naturally
        if (v.reload() == 0 && Double.isFinite(t.reloadStartTime) && now > t.reloadStartTime + 3.0) {
            t.reloadStartTime = Double.NEGATIVE_INFINITY;
        }
        if (t.shotGun != v.gun() && Double.isFinite(t.shotStartTime) && now - t.shotStartTime < 1.5 && v.mode() == 0) {
            t.shotGun = v.gun();
        }
    }
}
