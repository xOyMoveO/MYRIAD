package com.myriad.client.firstperson.heavy;

import net.minecraft.util.Mth;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * Pure third-person two-handed impact hammer kinematics (client-class-free so GameTests can verify it).
 *
 * <p>Authored in player model space (+X left, -X right, +Y down, -Y up, -Z forward) for a right-handed
 * wielder (dominant hand on upper handle grip near collar, support hand on lower pommel grip), matching
 * first-person silhouette and 3-beat sweep directions. Left-handed avatars mirror across X=0.
 */
public final class RivetThirdPersonPose {
    public static final float SCALE = .88f;
    public static final float MAIN_GRIP_PX = 13.5f;
    public static final float SUPPORT_GRIP_PX = 8.0f;
    public static final float PALM_TILT = (float) Math.atan2(1.0, 10.0);
    public static final float ARM_LEN = (float) Math.hypot(1.0 / 16.0, 10.0 / 16.0);

    public record KeyPose(Vector3f grip, Vector3f shaft, Vector3f strike,
                          float bodyYaw, float bodyPitch, float bodyRoll, float stride) {
        public KeyPose mirror() {
            return new KeyPose(v(-grip.x, grip.y, grip.z), v(-shaft.x, shaft.y, shaft.z),
                    v(-strike.x, strike.y, strike.z), -bodyYaw, bodyPitch, -bodyRoll, -stride);
        }

        public KeyPose lerp(KeyPose to, float t) {
            float u = Math.clamp(t, 0f, 1f);
            return new KeyPose(
                    new Vector3f(grip).lerp(to.grip, u),
                    lerpDir(shaft, to.shaft, u),
                    lerpDir(strike, to.strike, u),
                    Mth.lerp(u, bodyYaw, to.bodyYaw),
                    Mth.lerp(u, bodyPitch, to.bodyPitch),
                    Mth.lerp(u, bodyRoll, to.bodyRoll),
                    Mth.lerp(u, stride, to.stride));
        }

        public static KeyPose arc(KeyPose a, KeyPose b, KeyPose c, float t) {
            float u = Math.clamp(t, 0f, 1f);
            float w0 = (1f - u) * (1f - u), w1 = 2f * u * (1f - u), w2 = u * u;
            return new KeyPose(
                    new Vector3f(a.grip).mul(w0).fma(w1, b.grip).fma(w2, c.grip),
                    dir(new Vector3f(a.shaft).mul(w0).fma(w1, b.shaft).fma(w2, c.shaft)),
                    dir(new Vector3f(a.strike).mul(w0).fma(w1, b.strike).fma(w2, c.strike)),
                    w0 * a.bodyYaw + w1 * b.bodyYaw + w2 * c.bodyYaw,
                    w0 * a.bodyPitch + w1 * b.bodyPitch + w2 * c.bodyPitch,
                    w0 * a.bodyRoll + w1 * b.bodyRoll + w2 * c.bodyRoll,
                    w0 * a.stride + w1 * b.stride + w2 * c.stride);
        }
    }

    private static Vector3f v(float x, float y, float z) { return new Vector3f(x, y, z); }
    public static Vector3f dir(Vector3f d) { return d.lengthSquared() > 1e-8f ? d.normalize() : v(0, 0, -1); }

    private static Vector3f lerpDir(Vector3f a, Vector3f b, float u) {
        var out = new Vector3f(a).mul(1f - u).fma(u, b);
        if (out.lengthSquared() < 1e-6f) out.set(0, -0.35f, -0.94f);
        return out.normalize();
    }

    private static KeyPose key(float gx, float gy, float gz, float sx, float sy, float sz,
                               float dx, float dy, float dz, float yaw, float pitch, float roll, float stride) {
        return new KeyPose(v(gx, gy, gz), dir(v(sx, sy, sz)), dir(v(dx, dy, dz)), yaw, pitch, roll, stride);
    }

    // Authored right-handed landmarks (model space: -X right, +X left, -Y up, +Y down, -Z forward).
    public static final KeyPose SHOULDER = key(-.25f,.21f,-.47f,-.98f,-.12f,-.10f,.12f,.14f,-.98f,.38f,.34f,-.08f,.26f);
    public static final KeyPose DRAG = key(-.43f,.48f,-.14f,-.46f,.18f,.87f,.72f,.23f,-.43f,.54f,.20f,-.10f,.22f);
    public static final KeyPose CHARGE_HAMMER = key(-.56f,.22f,-.18f,-.84f,-.44f,.32f,.32f,.12f,-.94f,.68f,.12f,-.10f,-.58f);
    public static final KeyPose SWEEP_MID     = key(-.08f,.32f,-.62f,-.08f,-.06f,-.99f,.96f,.18f,-.20f,.00f,.15f, .03f, .25f);
    public static final KeyPose HAMMER_SWING  = key( .18f,.34f,-.54f, .88f,-.14f,-.45f,.42f,.20f, .88f,-.64f,.16f, .10f, .70f);
    public static final KeyPose RHYTHM_STRIKE = key(-.06f,.42f,-.60f,-.04f, .24f,-.97f,.06f,.92f, .38f,-.12f,.24f, .02f, .52f);
    public static final KeyPose ANCHOR_SET    = key(-.30f,.38f,-.58f,-.62f,-.26f,-.74f,.20f,.28f,-.94f,.22f,.18f,-.04f, .34f);
    public static final KeyPose BRACE_STRUT   = key(-.18f,.30f,-.52f,-.94f,-.10f,-.32f,.18f,.16f,-.97f,.08f,.14f,-.06f, .20f);
    public static final KeyPose PROTOCOL_SLAM = key(-.10f,.56f,-.56f,-.04f, .52f,-.85f,.00f,.85f, .52f,-.06f,.40f, .00f, .78f);
    public static final KeyPose REST        = key(-.24f,  .44f, -.48f, -.82f, -.44f, -.36f,  .15f,  .25f, -.95f,  .14f,  .04f,  .00f,  .00f);
    public static final KeyPose SPRINT      = key(-.26f,  .51f, -.44f, -.86f, -.24f, -.45f,  .15f,  .35f, -.92f,  .20f,  .14f, -.03f,  .00f);
    // Cut 0: Right -> Left horizontal sweep
    private static final KeyPose C0_READY   = key(-.58f,  .26f, -.22f, -.88f, -.34f,  .34f,  .35f,  .15f, -.92f,  .64f,  .08f, -.08f, -.55f);
    private static final KeyPose C0_MID     = key(-.08f,  .32f, -.62f, -.08f, -.06f, -.99f,  .96f,  .18f, -.20f,  .00f,  .15f,  .03f,  .25f);
    private static final KeyPose C0_END     = key( .16f,  .36f, -.52f,  .86f, -.18f, -.48f,  .48f,  .22f,  .85f, -.60f,  .12f,  .09f,  .65f);
    public static final KeyPose LEFT_GUARD  = key( .12f,  .42f, -.50f,  .84f, -.34f, -.42f,  .38f,  .25f, -.89f, -.42f,  .06f,  .04f,  .35f);
    private static final KeyPose LOW_RETURN = key(-.06f,  .54f, -.52f, -.05f,  .18f, -.98f,  .15f,  .45f, -.88f, -.08f,  .06f,  .00f,  .05f);
    // Cut 1: Left -> Right backhand sweep
    private static final KeyPose C1_READY   = key( .16f,  .36f, -.48f,  .88f, -.26f, -.39f, -.30f,  .15f, -.94f, -.58f,  .08f,  .08f,  .55f);
    private static final KeyPose C1_MID     = key(-.04f,  .28f, -.62f,  .06f, -.14f, -.99f, -.96f,  .20f, -.18f,  .02f,  .15f, -.03f, -.20f);
    private static final KeyPose C1_END     = key(-.56f,  .28f, -.32f, -.86f, -.24f, -.45f, -.45f,  .22f,  .86f,  .58f,  .10f, -.08f, -.60f);
    public static final KeyPose RIGHT_GUARD = key(-.46f,  .36f, -.40f, -.82f, -.38f, -.42f, -.35f,  .20f, -.91f,  .42f,  .06f, -.04f, -.35f);
    // Cut 2: Overhead heavy vertical slam
    private static final KeyPose C2_READY   = key(-.22f, -.44f, -.26f, -.18f, -.90f,  .38f,  .00f, -.40f, -.91f,  .16f, -.24f, -.03f, -.45f);
    private static final KeyPose C2_MID     = key(-.10f, -.02f, -.62f, -.04f, -.35f, -.94f,  .00f,  .94f, -.35f, -.04f,  .12f,  .00f,  .20f);
    private static final KeyPose C2_SLAM    = key(-.10f,  .54f, -.56f, -.04f,  .46f, -.89f,  .00f,  .89f,  .46f, -.08f,  .36f,  .00f,  .75f);
    private static final KeyPose C2_HOLD    = key(-.12f,  .50f, -.54f, -.08f,  .36f, -.93f,  .00f,  .93f,  .36f, -.06f,  .30f,  .00f,  .55f);
    // Presentation poses (interrupted immediately by combat)
    public static final KeyPose PICK        = key(-.34f,  .28f, -.50f, -.66f, -.70f, -.28f,  .15f,  .15f, -.98f,  .26f, -.04f, -.03f,  .20f);
    public static final KeyPose SALUTE      = key(-.22f, -.34f, -.40f, -.36f, -.92f, -.18f,  .10f,  .10f, -.99f,  .18f, -.12f, -.04f,  .25f);
    public static final KeyPose VICTORY     = key(-.10f, -.46f, -.32f, -.14f, -.98f, -.12f,  .00f,  .08f, -1.0f,  .08f, -.16f,  .00f,  .30f);

    public static final class Track {
        public float prevSwing;
        public double lastAge = Double.NEGATIVE_INFINITY;
        private int cut = -1;
        private double start, lift, sweep, guardEnd, settleDur, chainEnd;
        private KeyPose entry = REST;
        private float sprintBlend;
        private float equipWeight = 1f;
        public double salutingUntil = Double.NEGATIVE_INFINITY;
        public double equipAt;
        public boolean victory;
        public KeyPose lastEvaluated = REST;

        public Track(double initialAge) { this.equipAt = initialAge; }

        public int cut() { return cut; }
        public double sweepStart() { return start + lift; }
        public double sweepEnd() { return start + lift + sweep; }
        public double guardEnd() { return guardEnd; }
        public double settledAt() { return guardEnd + settleDur; }
        public boolean active(double now) { return cut >= 0 && now >= start && now < settledAt(); }

        public void triggerAttack(double now, double cadence, double rate) {
            entry = sampleCombatOrRest(now, 0, 0, sprintBlend);
            salutingUntil = Double.NEGATIVE_INFINITY;
            equipAt = -100;
            cut = (cut >= 0 && now >= start && now <= chainEnd) ? (cut + 1) % 3 : 0;
            double speed = Math.clamp(rate, 0.1, 1.0);
            double interval = Double.isFinite(cadence) ? Math.clamp(cadence, 1.0, 72.0) : 20.0;
            double scale = Math.min(1.0, interval / 7.0) / speed;
            double scaledInterval = interval / speed;
            start = now;
            if (cut == 0) {
                lift = 3.2 * scale;
                sweep = 5.4 * scale;
                guardEnd = Math.max(start + lift + sweep + 11.0 * scale, start + scaledInterval + 5.0);
                settleDur = 14.0;
            } else if (cut == 1) {
                lift = 2.8 * scale;
                sweep = 5.6 * scale;
                guardEnd = Math.max(start + lift + sweep + 11.0 * scale, start + scaledInterval + 5.0);
                settleDur = 13.0;
            } else {
                lift = 4.2 * scale;
                sweep = 5.8 * scale;
                guardEnd = start + lift + sweep + 11.0 * scale;
                settleDur = 15.0;
            }
            chainEnd = start + Math.max(22.0, scaledInterval + 14.0);
        }

        public KeyPose sampleAt(double now, boolean sprinting, float walkPos, float walkSpeed, boolean pickActive) {
            if (Double.isFinite(lastAge) && now > lastAge) {
                float dt = (float) Math.min(2.0, now - lastAge);
                float targetSprint = (sprinting && walkSpeed > 0.12f && !active(now)) ? 1f : 0f;
                sprintBlend += (targetSprint - sprintBlend) * (float) -Math.expm1(-0.32 * dt);
                // Once the hammer has lowered into the run, stopping must not replay the equip flourish.
                equipWeight = Math.min(equipWeight, 1f - smooth(sprintBlend * 1.25f));
            }
            if (active(now)) {
                lastEvaluated = sampleCombatOrRest(now, walkPos, walkSpeed, sprintBlend);
                return lastEvaluated;
            }
            KeyPose base = restWithLocomotion(now, walkPos, walkSpeed, sprintBlend);
            if (pickActive) {
                float sway = (float) Math.sin(now * 0.10);
                base = base.lerp(PICK, 1f);
                base = new KeyPose(
                        new Vector3f(base.grip).add(0, 0.015f * sway, 0),
                        dir(new Vector3f(base.shaft).add(0, 0.03f * sway, 0)),
                        base.strike,
                        base.bodyYaw + 0.04f * sway, base.bodyPitch, base.bodyRoll, base.stride);
            } else {
                double saluteDur = victory ? 60.0 : 24.0;
                double saluteRem = Math.clamp((salutingUntil - now) / saluteDur, 0.0, 1.0);
                if (saluteRem > 0.0) {
                    float w = (float) Math.sin(Math.PI * saluteRem);
                    KeyPose target = victory ? VICTORY : SALUTE;
                    if (victory) {
                        float cheer = (float) Math.sin(now * 0.22);
                        target = new KeyPose(
                                new Vector3f(target.grip).add(0.03f * cheer, 0.02f * Math.abs(cheer), 0),
                                dir(new Vector3f(target.shaft).add(0.08f * cheer, 0, 0)),
                                target.strike,
                                target.bodyYaw + 0.08f * cheer, target.bodyPitch, 0.04f * cheer, target.stride);
                    }
                    base = base.lerp(target, smooth(w));
                } else {
                    double equip = (now - equipAt) / 28.0;
                    if (equip > 0.0 && equip < 1.0) {
                        float w = (float) Math.sin(Math.PI * equip);
                        base = base.lerp(PICK, 0.72f * smooth(w) * equipWeight);
                    }
                }
            }
            lastEvaluated = base;
            return base;
        }

        private KeyPose sampleCombatOrRest(double now, float walkPos, float walkSpeed, float sprint) {
            if (!active(now)) return restWithLocomotion(now, walkPos, walkSpeed, sprint);
            KeyPose ready = cut == 0 ? C0_READY : cut == 1 ? C1_READY : C2_READY;
            KeyPose mid   = cut == 0 ? C0_MID   : cut == 1 ? C1_MID   : C2_MID;
            KeyPose end   = cut == 0 ? C0_END   : cut == 1 ? C1_END   : C2_SLAM;
            KeyPose guard = cut == 0 ? LEFT_GUARD : cut == 1 ? RIGHT_GUARD : C2_HOLD;
            double swStart = sweepStart();
            double swEnd = sweepEnd();
            if (now < swStart) {
                float t = smooth((now - start) / Math.max(0.001, lift));
                return entry.lerp(ready, t);
            }
            if (now <= swEnd) {
                double u = Math.clamp((now - swStart) / Math.max(0.001, sweep), 0.0, 1.0);
                double shaped;
                if (cut == 2) {
                    shaped = u < 0.70 ? Math.pow(u / 0.70, 2.0) * 0.70 : 1.0 - Math.pow((1.0 - u) / 0.30, 1.8) * 0.30;
                } else {
                    shaped = u < 0.56 ? (u * u) / 0.56 : 1.0 - ((1.0 - u) * (1.0 - u)) / 0.44;
                }
                return KeyPose.arc(ready, mid, end, (float) shaped);
            }
            if (now < guardEnd) {
                double age = now - swEnd;
                float settle = smooth(age / (cut == 2 ? 7.0 : 9.0));
                KeyPose pose = end.lerp(guard, settle);
                if (cut == 2) {
                    float bounce = (float) (0.055 * Math.exp(-0.45 * age) * Math.sin(1.15 * age));
                    pose = new KeyPose(
                            new Vector3f(pose.grip).add(0, bounce, 0),
                            dir(new Vector3f(pose.shaft).add(0, bounce * 1.4f, 0)),
                            pose.strike,
                            pose.bodyYaw, pose.bodyPitch + bounce * 0.9f, pose.bodyRoll, pose.stride);
                } else {
                    float over = (float) (0.045 * Math.exp(-0.45 * age) * Math.sin(0.95 * age));
                    float dirSign = cut == 0 ? 1f : -1f;
                    pose = new KeyPose(
                            new Vector3f(pose.grip).add(dirSign * over, 0, 0),
                            pose.shaft, pose.strike,
                            pose.bodyYaw - dirSign * over * 1.2f, pose.bodyPitch, pose.bodyRoll, pose.stride);
                }
                return pose;
            }
            float back = smooth((now - guardEnd) / Math.max(0.001, settleDur));
            KeyPose rest = restWithLocomotion(now, walkPos, walkSpeed, sprint);
            if (cut == 0) {
                return KeyPose.arc(LEFT_GUARD, LOW_RETURN, rest, back);
            }
            return guard.lerp(rest, back);
        }

        private static KeyPose restWithLocomotion(double now, float walkPos, float walkSpeed, float sprint) {
            KeyPose p = REST.lerp(SPRINT, smooth(sprint));
            float breath = (float) Math.sin(now * 0.11);
            float move = Math.clamp(walkSpeed, 0f, 1f);
            float step = (float) Math.sin(walkPos * 0.6662f);
            float bob = (float) Math.abs(Math.cos(walkPos * 0.6662f));
            float dy = 0.012f * breath + (0.028f + 0.025f * sprint) * move * (bob - 0.5f);
            float dx = (0.025f + 0.025f * sprint) * move * step;
            float dyaw = (0.045f + 0.055f * sprint) * move * step;
            float dpitch = 0.012f * breath + 0.03f * move * (bob - 0.5f);
            return new KeyPose(
                    new Vector3f(p.grip).add(dx, dy, 0),
                    dir(new Vector3f(p.shaft).add(0.04f * move * step, 0.03f * breath + 0.05f * move * (bob - 0.5f), 0)),
                    p.strike,
                    p.bodyYaw + dyaw, p.bodyPitch + dpitch, p.bodyRoll + 0.025f * move * step, p.stride);
        }
    }

    private RivetThirdPersonPose() {}

    public static float smooth(double v) {
        float t = (float) Math.clamp(v, 0.0, 1.0);
        return t * t * (3f - 2f * t);
    }

    public static Vector3f shoulderWorld(float armPxX, float armPxY, float armPxZ, boolean isRight, boolean slim) {
        float slimShift = slim ? (isRight ? 0.5f : -0.5f) : 0f;
        return new Vector3f((armPxX + slimShift) / 16f, armPxY / 16f, armPxZ / 16f);
    }

    /** Returns ZYX Euler angles (xRot, yRot, zRot) aiming a Minecraft arm's local palm (±1/16, +10/16, 0) at target. */
    public static Vector3f aimArmAngles(Vector3f shoulder, Vector3f target, boolean isRight, float bodyYaw) {
        Vector3f u = dir(new Vector3f(target).sub(shoulder));
        Vector3f hintX = new Vector3f(Mth.cos(bodyYaw), 0f, -Mth.sin(bodyYaw));
        if (Math.abs(hintX.dot(u)) > 0.90f) {
            hintX.set(0f, 0f, isRight ? 1f : -1f);
        }
        Vector3f colZ = new Vector3f(hintX).cross(u);
        if (colZ.lengthSquared() < 1e-6f) colZ.set(0f, 1f, 0f).cross(u);
        colZ.normalize();
        Vector3f colX = new Vector3f(u).cross(colZ).normalize();
        Matrix3f rot = new Matrix3f()
                .setColumn(0, colX)
                .setColumn(1, u)
                .setColumn(2, colZ)
                .rotateZ(isRight ? -PALM_TILT : PALM_TILT);
        return rot.getEulerAnglesZYX(new Vector3f());
    }

    public static Vector3f palmFromAngles(Vector3f shoulder, Vector3f angles, boolean isRight) {
        var q = new Quaternionf().rotationZYX(angles.z, angles.y, angles.x);
        return q.transform(new Vector3f(isRight ? -.0625f : .0625f, .625f, 0f)).add(shoulder);
    }

    /** Builds the hammer transform matrix in player model space, welded to mainPalm with positive determinant. */
    public static Matrix4f hammerMatrix(Vector3f mainPalm, KeyPose pose) {
        Vector3f y = dir(new Vector3f(pose.shaft));
        Vector3f x = new Vector3f(pose.strike).negate();
        x.fma(-x.dot(y), y);
        if (x.lengthSquared() < 1e-6f) x.set(0, 0, 1).cross(y);
        x.normalize();
        Vector3f z = new Vector3f(x).cross(y).normalize();
        return new Matrix4f()
                .setColumn(0, new Vector4f(x, 0))
                .setColumn(1, new Vector4f(y, 0))
                .setColumn(2, new Vector4f(z, 0))
                .setTranslation(mainPalm)
                .scale(SCALE)
                .translate(0.5f, 0.5f - MAIN_GRIP_PX / 16f, 0.5f);
    }
}
