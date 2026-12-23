package com.myriad.client.firstperson.ranged;

import com.myriad.client.firstperson.MeleeStrokeTiming;
import com.myriad.client.firstperson.blade.ShuoRig;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Pure camera-space kinematics for Keheng's rapier (恒刻):
 * low-guard gather -> crisp forward lunge -> blade-tip pause -> wrist-roll recovery.
 * Authored for right main hand (+X right, +Y up, -Z forward) and mirrored sagittally for left hand.
 */
public final class KehengRapierPose {
    public static final float GRIP_Y = (5.7f - 8f) / 16f;
    public static final float SWORD_SCALE = 1.18f;
    public static final float ARM_ROLL = (float) Math.toRadians(22);
    public static final float BLADE_ROLL = (float) Math.toRadians(142);
    public static final float TIP_Y = (30f - 8f) / 16f;

    public static final double READY_END = 0.40;
    public static final double HIT_END = MeleeStrokeTiming.HIT;
    public static final double PAUSE_END = 2.15;
    public static final double HIT_STOP_TICKS = 1.2;
    public static final double CONTACT_OPEN = 0.35;
    public static final double CONTACT_CLOSE = 2.60;
    public static final double CANCEL_RECOVERY = 3.0;

    public record Stroke(float x, float y, float z, float aim, float roll) {
        public Stroke mix(Stroke b, double v) {
            float t = (float) Math.clamp(v, 0, 1);
            t = t * t * (3 - 2 * t);
            return new Stroke(
                    x + (b.x - x) * t,
                    y + (b.y - y) * t,
                    z + (b.z - z) * t,
                    aim + (b.aim - aim) * t,
                    roll + (b.roll - roll) * t);
        }
    }

    public static final Stroke REST = new Stroke(0f, 0f, 0f, 0f, 0f);
    /** Low-guard gather before thrusting upward into the sight line. */
    public static final Stroke READY = new Stroke(0.025f, -0.045f, 0.075f, 0.38f, -0.10f);
    /** Peak forward rapier contact point aligned toward the crosshair. */
    public static final Stroke HIT = new Stroke(-0.095f, 0.022f, -0.270f, 0.96f, 0.04f);
    /** Deliberate blade-tip pause holding the rapier point on target before retracting. */
    public static final Stroke PAUSE = new Stroke(-0.110f, 0.024f, -0.305f, 1.00f, 0.06f);
    /** Wrist-roll drop-and-clear recovery avoiding the center crosshair. */
    public static final Stroke WRIST_TURN = new Stroke(0.055f, -0.095f, -0.075f, 0.18f, -0.52f);

    public static final class Controller {
        private double start = Double.NEGATIVE_INFINITY;
        private double duration = 10.0;
        private Stroke entry = REST;
        private Stroke entryVelocity = REST;
        private double cancelAt = Double.NEGATIVE_INFINITY;
        private Stroke cancelPose = REST;

        private double hitStopStart = Double.NEGATIVE_INFINITY;
        private boolean hitStopConsumed;
        private long latestContactStamp = Long.MIN_VALUE;
        private long pendingContactStamp = Long.MIN_VALUE;

        public void clear() {
            start = cancelAt = hitStopStart = Double.NEGATIVE_INFINITY;
            entry = entryVelocity = cancelPose = REST;
            hitStopConsumed = false;
            pendingContactStamp = Long.MIN_VALUE;
        }

        public void resetAll() {
            clear();
            latestContactStamp = Long.MIN_VALUE;
        }

        public void attack(double now, float attackStrengthDelay) {
            entry = sample(now);
            Stroke prior = sample(now - 0.02);
            entryVelocity = new Stroke(
                    (entry.x - prior.x) * 50f,
                    (entry.y - prior.y) * 50f,
                    (entry.z - prior.z) * 50f,
                    (entry.aim - prior.aim) * 50f,
                    (entry.roll - prior.roll) * 50f);
            start = now;
            cancelAt = Double.NEGATIVE_INFINITY;
            hitStopStart = Double.NEGATIVE_INFINITY;
            hitStopConsumed = false;
            pendingContactStamp = Long.MIN_VALUE;
            duration = MeleeStrokeTiming.recovery(attackStrengthDelay);
        }

        public void interrupt(double now) {
            if (!isStrokeActive(now)) return;
            cancelPose = sample(now);
            cancelAt = now;
            start = Double.NEGATIVE_INFINITY;
            hitStopStart = Double.NEGATIVE_INFINITY;
            hitStopConsumed = false;
            pendingContactStamp = Long.MIN_VALUE;
            if (latestContactStamp < Long.MAX_VALUE / 2) {
                latestContactStamp = Math.max(latestContactStamp, (long) Math.floor(now));
            }
        }

        /** Confirmed server basic-hit receipt; strictly fenced to the active stroke window. */
        public boolean contact(long serverTick, double now) {
            if (serverTick <= latestContactStamp || !Double.isFinite(start)) return false;
            double rawAge = now - start;
            if (rawAge < 0 || rawAge > CONTACT_CLOSE + HIT_STOP_TICKS) return false;
            if (hitStopConsumed) return false;
            if (rawAge < CONTACT_OPEN) {
                pendingContactStamp = Math.max(pendingContactStamp, serverTick);
                return true;
            }
            latestContactStamp = serverTick;
            hitStopStart = now;
            hitStopConsumed = true;
            pendingContactStamp = Long.MIN_VALUE;
            return true;
        }

        public boolean isStrokeActive(double now) {
            return Double.isFinite(start) && now >= start && effectiveAge(now) < duration;
        }

        public boolean isActive(double now) {
            return isStrokeActive(now) || (Double.isFinite(cancelAt) && now >= cancelAt && now < cancelAt + CANCEL_RECOVERY);
        }

        public boolean isHitStopped(double now) {
            return Double.isFinite(hitStopStart) && now >= hitStopStart && now < hitStopStart + HIT_STOP_TICKS;
        }

        public double effectiveAge(double now) {
            if (!Double.isFinite(start)) return Double.POSITIVE_INFINITY;
            double rawAge = now - start;
            if (rawAge < 0) return rawAge;
            if (!hitStopConsumed && pendingContactStamp > latestContactStamp && rawAge >= CONTACT_OPEN && rawAge <= CONTACT_CLOSE) {
                latestContactStamp = pendingContactStamp;
                hitStopStart = now;
                hitStopConsumed = true;
                pendingContactStamp = Long.MIN_VALUE;
            }
            if (!Double.isFinite(hitStopStart) || now <= hitStopStart) return rawAge;
            double frozen = Math.min(HIT_STOP_TICKS, now - hitStopStart);
            return rawAge - frozen;
        }

        public Stroke sample(double now) {
            if (Double.isFinite(cancelAt) && now >= cancelAt && now < cancelAt + CANCEL_RECOVERY) {
                return cancelPose.mix(REST, (now - cancelAt) / CANCEL_RECOVERY);
            }
            double age = effectiveAge(now);
            if (!Double.isFinite(age) || age < 0 || age >= duration) return REST;
            if (age < READY_END) {
                double t = age / READY_END;
                double carry = READY_END * t * (1 - t) * (1 - t);
                Stroke base = entry.mix(READY, t);
                return new Stroke(
                        (float) (base.x + entryVelocity.x * carry),
                        (float) (base.y + entryVelocity.y * carry),
                        (float) (base.z + entryVelocity.z * carry),
                        (float) (base.aim + entryVelocity.aim * carry),
                        (float) (base.roll + entryVelocity.roll * carry));
            }
            if (age < HIT_END) {
                return READY.mix(HIT, (age - READY_END) / (HIT_END - READY_END));
            }
            if (age < PAUSE_END) {
                return HIT.mix(PAUSE, (age - HIT_END) / (PAUSE_END - HIT_END));
            }
            double recoverySpan = Math.max(0.5, duration - PAUSE_END);
            double t = (age - PAUSE_END) / recoverySpan;
            return t < 0.34
                    ? PAUSE.mix(WRIST_TURN, t / 0.34)
                    : WRIST_TURN.mix(REST, (t - 0.34) / 0.66);
        }
    }

    private KehengRapierPose() {}

    public static Matrix4f wristMatrix(boolean left, Stroke stab, Matrix4f bodyWrist, float thrust, float aimingTurn) {
        int side = left ? -1 : 1;
        return new Matrix4f()
                .translation(
                        side * (0.56f + stab.x - 0.14f * thrust),
                        -0.42f + stab.y + 0.04f * thrust,
                        -1.22f + stab.z - 0.15f * thrust)
                .mul(bodyWrist)
                .rotateY(-aimingTurn)
                .rotateZ(side * stab.roll);
    }

    public static Matrix4f itemMatrix(boolean left, Stroke stab, Matrix4f wrist, float thrust) {
        int side = left ? -1 : 1;
        Vector3f axis = new Vector3f(-side * 0.13f, 0.25f, -0.96f)
                .lerp(new Vector3f(-side * 0.23f, 0.13f, -0.96f), Math.max(thrust, stab.aim));
        Matrix4f blade = ShuoRig.basis(new Vector3f(), axis, new Vector3f(1, 0, 0), false)
                .rotateY(side * BLADE_ROLL)
                .scale(SWORD_SCALE)
                .translate(0, -GRIP_Y, 0);
        return new Matrix4f(wrist).mul(blade);
    }

    public static Vector3f tipPosition(Matrix4f item) {
        return item.transformPosition(new Vector3f(0, TIP_Y, 0));
    }

    public static Vector3f gripPosition(Matrix4f wrist) {
        return wrist.transformPosition(new Vector3f());
    }
}
