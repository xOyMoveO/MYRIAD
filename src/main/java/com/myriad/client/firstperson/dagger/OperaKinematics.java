package com.myriad.client.firstperson.dagger;

import com.myriad.client.firstperson.dagger.OperaPoseTracker.Action;
import com.myriad.client.firstperson.dagger.OperaPoseTracker.Snapshot;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Pure, render-free camera-space 6-DOF first-person kinematics for Huzuo & Huwei
 * (诡戏双生·胡作、胡为), authored strictly in right-handed camera space (+X right, +Y up, -Z forward)
 * and mirrored to left-handed mode via exact positive-scale sagittal reflection:
 * {@code x -> -x, q -> (x, -y, -z, w)}.
 *
 * <p>Hu Zuo wields the red-thread crescent rope dart ({@code red_thread}) with fluid flicks,
 * pulls, and puppet gestures. Hu Wei dual-wields an asymmetric long opera sword ({@code opera_long})
 * in the main hand and a reverse-guard short blade ({@code opera_short}) in the off-hand.
 */
public final class OperaKinematics {
    private OperaKinematics() {}

    public static final float ZUO_SCALE = 0.64f;
    public static final float WEI_LONG_SCALE = 0.54f;
    public static final float WEI_SHORT_SCALE = 0.48f;
    public static final float MASK_BASE_SCALE = 0.34f;

    public record Pose6(Vector3f pos, Quaternionf rot, float scale, boolean visible) {
        public Pose6 copy() {
            return new Pose6(new Vector3f(pos), new Quaternionf(rot), scale, visible);
        }

        public Pose6 mirrorSagittal() {
            return new Pose6(
                    new Vector3f(-pos.x, pos.y, pos.z),
                    new Quaternionf(rot.x, -rot.y, -rot.z, rot.w).normalize(),
                    scale,
                    visible);
        }
    }

    public record FramePose(
            Pose6 mainWeapon,
            Pose6 offWeapon,
            Pose6 mask,
            float threadTension,
            float slashIntensity,
            float slashArc,
            float cameraRollDeg,
            float cameraPitchDeg,
            float microWeight) {}

    public static double smooth(double x) {
        double c = Math.clamp(x, 0.0, 1.0);
        return c * c * (3.0 - 2.0 * c);
    }

    public static double smooth5(double x) {
        double c = Math.clamp(x, 0.0, 1.0);
        return c * c * c * (c * (c * 6.0 - 15.0) + 10.0);
    }

    public static double pulse(double p, double riseEnd, double holdEnd) {
        if (p <= 0.0 || p >= 1.0) return 0.0;
        if (p < riseEnd) return smooth(p / riseEnd);
        if (p < holdEnd) return 1.0;
        return 1.0 - smooth((p - holdEnd) / Math.max(1e-4, 1.0 - holdEnd));
    }

    private static Quaternionf eulerYXZ(float yaw, float pitch, float roll) {
        return new Quaternionf().rotationYXZ(yaw, pitch, roll);
    }

    /**
     * Evaluates a complete read-only first-person frame for right or left main arm.
     * Safe to invoke multiple times per frame at 30 / 60 / 120 fps.
     */
    public static FramePose sample(Snapshot s, boolean leftHand, boolean reducedMotion, float equipProgress) {
        boolean wei = s.wei();
        float motionScale = reducedMotion ? 0.45f : 1.0f;
        float t = (float) s.age();
        float breath = reducedMotion ? 0f : (float) Math.sin(t * 0.095);
        float sway = reducedMotion ? 0f : (float) Math.cos(t * 0.068);
        float equipDrop = (s.isCombatActive() || s.isInspecting()) ? 0f : equipProgress * 0.16f;

        // 1. Base idle stance (right-handed camera space, strictly crosshair-clear).
        Vector3f mainPos;
        float mainYaw, mainPitch, mainRoll;
        Vector3f offPos;
        float offYaw, offPitch, offRoll;
        boolean showOff = wei;

        if (!wei) {
            // Hu Zuo: graceful oblique rope-dart poise on the lower-right, blade tip angled softly inward-up.
            mainPos = new Vector3f(0.44f + sway * 0.008f, -0.35f - equipDrop + breath * 0.011f, -0.78f);
            mainYaw = 0.28f + sway * 0.025f;
            mainPitch = -0.58f + breath * 0.022f;
            mainRoll = 0.24f - sway * 0.02f;

            offPos = new Vector3f(-0.46f, -0.56f, -0.82f);
            offYaw = 0.0f;
            offPitch = 0.0f;
            offRoll = 0.0f;
        } else {
            // Hu Wei: asymmetric martial-opera dual blades.
            // Main hand (opera_long) held poised forward-right; off-hand (opera_short) tucked lower in reverse guard.
            mainPos = new Vector3f(0.45f + sway * 0.007f, -0.35f - equipDrop + breath * 0.009f, -0.78f);
            mainYaw = 0.24f + sway * 0.02f;
            mainPitch = -0.54f + breath * 0.02f;
            mainRoll = 0.20f;

            offPos = new Vector3f(-0.43f - sway * 0.006f, -0.41f - equipDrop - breath * 0.008f, -0.71f);
            offYaw = -0.56f - sway * 0.02f;
            offPitch = -0.92f + breath * 0.018f;
            offRoll = -0.62f;
        }

        // 2. Solo poise subtlety (heavier, lower focus).
        if (s.solo()) {
            mainPos.add(0.01f, -0.025f, 0.02f);
            mainPitch -= 0.06f;
            if (wei) {
                offPos.add(-0.01f, -0.02f, 0.02f);
                offPitch -= 0.08f;
            }
        }

        // 3. Veil ambush crouch-poise (Hu Wei W stealth tuck).
        float veil = (float) s.veilWeight();
        if (wei && veil > 0.001f) {
            mainPos.add(-0.05f * veil, -0.06f * veil, 0.04f * veil);
            mainYaw += 0.16f * veil;
            mainPitch -= 0.18f * veil;
            mainRoll += 0.20f * veil;

            offPos.add(0.05f * veil, -0.05f * veil, 0.03f * veil);
            offYaw -= 0.14f * veil;
            offPitch -= 0.15f * veil;
            offRoll -= 0.18f * veil;
        }

        // 4. Sprint swept-back carry (smoothly decayed by tracker on combat/inspect entry
        // so sprinting straight into an attack never snaps on frame 0).
        float sp = (float) s.sprintWeight();
        if (sp > 0.001f) {
            float runBob = reducedMotion ? 0f : (float) Math.sin(t * 0.44) * 0.014f * sp;
            if (!wei) {
                // Hu Zuo sweeps rope-dart decisively low and back-right for open velocity sightline.
                mainPos.add(0.14f * sp, -0.17f * sp + runBob, 0.10f * sp);
                mainYaw += 0.46f * sp;
                mainPitch -= 0.88f * sp;
                mainRoll += 0.62f * sp;
            } else {
                // Hu Wei sweeps both blades decisively low & back like twin assassin wings.
                mainPos.add(0.13f * sp, -0.19f * sp + runBob, 0.09f * sp);
                mainYaw += 0.44f * sp;
                mainPitch -= 0.92f * sp;
                mainRoll += 0.58f * sp;

                offPos.add(-0.11f * sp, -0.13f * sp - runBob, 0.08f * sp);
                offYaw -= 0.36f * sp;
                offPitch -= 0.54f * sp;
                offRoll -= 0.44f * sp;
            }
        }

        // 5. Swap transition (F switch): smooth drop & companion mask veil-in on the left edge.
        float swap = (float) s.swapWeight();
        Vector3f maskPos = new Vector3f(-0.56f, -0.34f, -0.92f);
        float maskYaw = 0.36f;
        float maskPitch = 0.04f;
        float maskRoll = 0.12f;
        float maskAlpha = 0.0f;

        if (swap > 0.005f) {
            mainPos.add(0.04f * swap, -0.18f * swap, 0.05f * swap);
            mainPitch -= 0.35f * swap;
            if (wei) {
                offPos.add(-0.04f * swap, -0.18f * swap, 0.05f * swap);
                offPitch -= 0.35f * swap;
            }
            if (!reducedMotion) {
                maskAlpha = Math.max(maskAlpha, swap);
                maskPos.set(-0.46f + 0.11f * swap, -0.22f + 0.16f * swap, -0.84f);
                maskYaw = 0.34f;
                maskPitch = 0.05f * (1f - swap);
                maskRoll = 0.24f * (1f - swap);
            }
        }

        float threadTension = 0f;
        float slashIntensity = 0f;
        float slashArc = 0f;
        float camRoll = 0f;
        float camPitch = 0f;

        // 6. Primary combat / skill actions (every move has distinct windup, strike & follow-through).
        if (s.isCombatActive()) {
            Action act = s.action();
            double p = s.actionProgress();
            float[] acc = new float[12]; // main(dx,dy,dz,dyaw,dpitch,droll), off(dx,dy,dz,dyaw,dpitch,droll)
            float[] fx = new float[5];   // thread, slash, arc, camRoll, camPitch
            float[] mfx = new float[5];  // maskAlpha, mx, my, mz, mYaw

            if (!wei) {
                evalZuoAction(act, p, acc, fx, mfx);
            } else {
                evalWeiAction(act, p, acc, fx, mfx);
            }

            mainPos.add(acc[0] * motionScale, acc[1] * motionScale, acc[2] * motionScale);
            mainYaw += acc[3] * motionScale;
            mainPitch += acc[4] * motionScale;
            mainRoll += acc[5] * motionScale;

            if (wei) {
                offPos.add(acc[6] * motionScale, acc[7] * motionScale, acc[8] * motionScale);
                offYaw += acc[9] * motionScale;
                offPitch += acc[10] * motionScale;
                offRoll += acc[11] * motionScale;
            }

            threadTension = fx[0];
            slashIntensity = fx[1] * motionScale;
            slashArc = fx[2];
            camRoll = fx[3] * motionScale;
            camPitch = fx[4] * motionScale;

            if (mfx[0] > maskAlpha && !reducedMotion) {
                maskAlpha = mfx[0];
                maskPos.set(mfx[1], mfx[2], mfx[3]);
                maskYaw = mfx[4];
                maskPitch = 0.04f;
                maskRoll = 0.08f * (1f - mfx[0]);
            }

            // Crisp micro-vibration on confirmed melee hit-stop.
            if (s.hitStopPulse() > 0.001 && !reducedMotion) {
                float vib = (float) (Math.sin(t * 14.0) * 0.009 * s.hitStopPulse());
                mainPos.add(vib, -vib * 0.6f, 0.012f * (float) s.hitStopPulse());
                if (wei) offPos.add(-vib, vib * 0.6f, 0.01f * (float) s.hitStopPulse());
            }
        } else if (s.isInspecting()) {
            // 7. 4-beat signature opera inspect (crosshair strictly clear!).
            double p = s.inspectProgress();
            if (!wei) {
                // Beat 1 (0..0.24): Present curved red-thread dart face-on on lower-right showing crimson lacquer.
                // Beat 2 (0.24..0.58): Broad face-plane Z-roll flourish (never edge-on!) + Hu Wei mask rises on mid-left.
                // Beat 3 (0.58..0.80): Hold crescent silhouette angled toward player while mask nods & fades.
                // Beat 4 (0.80..1.00): Explicit orientation settle back to idle without crossing center.
                double lift = pulse(p, 0.22, 0.78);
                double spinPhase = smooth5((p - 0.24) / 0.34);
                double spinEnv = pulse(p, 0.26, 0.56);
                double maskEnv = pulse(p, 0.24, 0.72);

                mainPos.set(
                        0.44f - (float) (0.12 * lift),
                        -0.35f + (float) (0.13 * lift) + (float) (0.025 * Math.sin(spinPhase * Math.PI)),
                        -0.78f + (float) (0.04 * lift));
                // Keep blade broadside angled cleanly toward camera (gentle yaw, never edge-on!).
                mainYaw = 0.28f + (float) (0.22 * lift) + (float) (0.14 * Math.sin(spinPhase * Math.PI * 2.0));
                mainPitch = -0.58f + (float) (0.44 * lift) - (float) (0.10 * spinEnv);
                mainRoll = 0.24f + (float) (0.28 * lift)
                        + (reducedMotion ? 0f : (float) (spinPhase * Math.PI * 2.0));
                threadTension = (float) (0.35 * lift + 0.45 * spinEnv);

                if (maskEnv > 0.01) {
                    maskAlpha = (float) maskEnv;
                    float nod = reducedMotion ? 0f : (float) Math.sin(p * Math.PI * 3.0) * 0.07f;
                    maskPos.set(-0.44f + (float) (0.09 * maskEnv), -0.16f + (float) (0.13 * maskEnv), -0.82f);
                    maskYaw = 0.48f;
                    maskPitch = 0.04f + nod;
                    maskRoll = -0.05f * (float) maskEnv;
                }
            } else {
                // Hu Wei inspect ("挽锋·照面·定势"):
                // Blades frame the crosshair cleanly wide-left & wide-right below horizon (never crossing center!);
                // Hu Zuo smiling mask emerges cleanly at mid-left periphery facing player in 3/4 view.
                double lift = pulse(p, 0.22, 0.78);
                double glint = pulse(p, 0.34, 0.58);
                double maskEnv = pulse(p, 0.22, 0.74);
                double shortFlip = smooth5((p - 0.22) / 0.30);

                mainPos.set(
                        0.45f - (float) (0.07 * lift) - (float) (0.04 * glint),
                        -0.35f + (float) (0.09 * lift) - (float) (0.04 * glint),
                        -0.78f + (float) (0.04 * lift));
                mainYaw = 0.24f + (float) (0.36 * lift) + (float) (0.24 * glint);
                mainPitch = -0.54f + (float) (0.34 * lift) - (float) (0.14 * glint);
                mainRoll = 0.20f + (float) (0.22 * lift) + (float) (0.18 * glint);

                offPos.set(
                        -0.43f + (float) (0.06 * lift) + (float) (0.03 * glint),
                        -0.41f + (float) (0.12 * lift) - (float) (0.03 * glint),
                        -0.71f - (float) (0.03 * lift));
                offYaw = -0.56f - (float) (0.16 * lift) - (float) (0.18 * glint);
                offPitch = -0.92f + (float) (0.50 * lift) + (float) (0.12 * glint);
                offRoll = -0.62f - (float) (0.18 * lift)
                        + (reducedMotion ? 0f : (float) (shortFlip * Math.PI * 2.0));

                if (maskEnv > 0.01) {
                    maskAlpha = (float) maskEnv;
                    float tilt = reducedMotion ? 0f : (float) Math.sin(p * Math.PI * 4.0) * 0.08f;
                    maskPos.set(-0.46f + (float) (0.08 * maskEnv), -0.04f + (float) (0.11 * maskEnv), -0.84f);
                    maskYaw = 0.46f;
                    maskPitch = 0.04f;
                    maskRoll = 0.14f + tilt;
                }
            }
        }

        // Near-plane safety clamp (z <= -0.34).
        mainPos.z = Math.min(mainPos.z, -0.36f);
        offPos.z = Math.min(offPos.z, -0.36f);
        maskPos.z = Math.min(maskPos.z, -0.45f);

        Quaternionf mainRot = eulerYXZ(mainYaw, mainPitch, mainRoll);
        Quaternionf offRot = eulerYXZ(offYaw, offPitch, offRoll);
        Quaternionf maskRot = eulerYXZ(maskYaw, maskPitch, maskRoll);

        Pose6 mainPose = new Pose6(mainPos, mainRot, wei ? WEI_LONG_SCALE : ZUO_SCALE, true);
        Pose6 offPose = new Pose6(offPos, offRot, WEI_SHORT_SCALE, showOff);
        Pose6 maskPose = new Pose6(maskPos, maskRot, MASK_BASE_SCALE * (0.50f + 0.65f * maskAlpha), maskAlpha > 0.01f);

        if (leftHand) {
            mainPose = mainPose.mirrorSagittal();
            offPose = offPose.mirrorSagittal();
            maskPose = maskPose.mirrorSagittal();
            camRoll = -camRoll;
            slashArc = -slashArc;
        }

        return new FramePose(
                mainPose,
                offPose,
                maskPose,
                threadTension,
                slashIntensity,
                slashArc,
                Math.clamp(camRoll, -0.55f, 0.55f),
                Math.clamp(camPitch, -0.45f, 0.45f),
                (float) s.microWeight());
    }

    private static void evalZuoAction(Action act, double p, float[] a, float[] fx, float[] m) {
        switch (act) {
            case BASIC_1 -> {
                // Crisp right-to-lower-left rope dart flick.
                double wind = pulse(p, 0.18, 0.22);
                double snap = pulse(p, 0.22, 0.48);
                double ext = smooth(Math.clamp((p - 0.16) / 0.24, 0, 1)) * (1.0 - smooth((p - 0.50) / 0.50));
                a[0] = (float) (0.09 * wind - 0.28 * ext);
                a[1] = (float) (0.08 * wind - 0.06 * ext);
                a[2] = (float) (0.06 * wind - 0.30 * ext);
                a[3] = (float) (-0.28 * wind + 0.72 * ext);
                a[4] = (float) (0.28 * wind - 0.76 * ext);
                a[5] = (float) (-0.24 * wind + 0.86 * ext);
                fx[0] = (float) ext;
                fx[1] = (float) snap * 0.78f;
                fx[2] = -0.35f;
                fx[3] = (float) (-0.20 * ext);
            }
            case BASIC_2 -> {
                // Reverse horizontal whip backhand sweep.
                double wind = pulse(p, 0.18, 0.22);
                double ext = smooth(Math.clamp((p - 0.16) / 0.24, 0, 1)) * (1.0 - smooth((p - 0.52) / 0.48));
                a[0] = (float) (-0.18 * wind + 0.16 * ext);
                a[1] = (float) (-0.04 * wind + 0.09 * ext);
                a[2] = (float) (0.04 * wind - 0.28 * ext);
                a[3] = (float) (0.62 * wind - 0.48 * ext);
                a[4] = (float) (-0.22 * wind - 0.52 * ext);
                a[5] = (float) (0.78 * wind - 0.64 * ext);
                fx[0] = (float) ext;
                fx[1] = (float) ext * 0.82f;
                fx[2] = 0.42f;
                fx[3] = (float) (0.22 * ext);
            }
            case BASIC_3 -> {
                // 3rd hit piercing throw + return yank!
                double coil = pulse(p, 0.16, 0.22);
                double thrust = pulse(p, 0.24, 0.54);
                double yank = pulse(p, 0.62, 0.74);
                a[0] = (float) (0.12 * coil - 0.22 * thrust + 0.10 * yank);
                a[1] = (float) (0.12 * coil + 0.02 * thrust - 0.08 * yank);
                a[2] = (float) (0.09 * coil - 0.36 * thrust + 0.14 * yank);
                a[3] = (float) (-0.35 * coil + 0.58 * thrust - 0.20 * yank);
                a[4] = (float) (0.42 * coil - 0.96 * thrust + 0.38 * yank);
                a[5] = (float) (-0.30 * coil + 0.95 * thrust - 0.45 * yank);
                fx[0] = (float) Math.max(thrust, yank);
                fx[1] = (float) thrust * 1.0f;
                fx[2] = -0.15f;
                fx[3] = (float) (-0.30 * thrust + 0.20 * yank);
                fx[4] = (float) (-0.22 * thrust + 0.18 * yank);
            }
            case Q_CAST -> {
                // Precision straight rope-dart launch & taut line hold.
                double wind = pulse(p, 0.18, 0.22);
                double cast = pulse(p, 0.16, 0.57);
                double feed = pulse(p, 0.54, 0.68);
                a[0] = (float) (0.10 * wind - 0.18 * cast + 0.13 * feed);
                a[1] = (float) (0.10 * wind - 0.02 * cast);
                a[2] = (float) (0.08 * wind - 0.34 * cast + 0.11 * feed);
                a[3] = (float) (-0.25 * wind + 0.32 * cast);
                a[4] = (float) (0.30 * wind - 0.92 * cast);
                a[5] = (float) (-0.18 * wind + 0.42 * cast);
                fx[0] = (float) cast;
                fx[1] = (float) cast * 0.9f;
                fx[4] = (float) (-0.20 * cast);
            }
            case Q_RECAST -> {
                // Sharp backward rope yank pulling enemy inward!
                double yank = pulse(p, 0.18, 0.52);
                a[0] = (float) (0.14 * yank);
                a[1] = (float) (-0.09 * yank);
                a[2] = (float) (0.18 * yank);
                a[3] = (float) (-0.42 * yank);
                a[4] = (float) (0.68 * yank);
                a[5] = (float) (-0.54 * yank);
                fx[0] = (float) yank;
                fx[1] = (float) yank * 0.72f;
                fx[3] = (float) (0.34 * yank);
                fx[4] = (float) (0.28 * yank);
            }
            case W_CAST -> {
                // Flourish flick sending paper stand-in forward.
                double wave = pulse(p, 0.26, 0.56);
                a[0] = (float) (-0.14 * wave);
                a[1] = (float) (0.14 * wave);
                a[2] = (float) (-0.18 * wave);
                a[3] = (float) (0.58 * wave);
                a[4] = (float) (0.32 * wave);
                a[5] = (float) (0.62 * wave);
                fx[0] = (float) wave * 0.6f;
                fx[1] = (float) wave * 0.55f;
            }
            case W_LAND -> {
                // Drop the weight immediately, then flick the dart clear of the paper fan.
                double plant=pulse(p/.62,.24,.35);
                double rebound=pulse((p-.23)/.77,.35,.50);
                a[0]=(float)(.12*plant-.09*rebound);
                a[1]=(float)(-.21*plant+.08*rebound);
                a[2]=(float)(-.09*plant-.15*rebound);
                a[3]=(float)(-.36*plant+.46*rebound);
                a[4]=(float)(-.78*plant+.26*rebound);
                a[5]=(float)(.63*plant-.30*rebound);
                fx[0]=(float)rebound;
                fx[4]=(float)(-.38*plant+.13*rebound);
            }
            case W_SWAP -> {
                // Quick blink tuck & flourish re-appearance.
                double blink = pulse(p, 0.20, 0.50);
                a[0] = (float) (0.08 * blink);
                a[1] = (float) (-0.14 * blink);
                a[2] = (float) (0.10 * blink);
                a[3] = (float) (-0.36 * blink);
                a[4] = (float) (0.45 * blink);
                a[5] = (float) (-0.48 * blink);
                fx[3] = (float) (-0.28 * blink);
            }
            case E1_DASH -> {
                // Tightrope hook-and-glide leaning right-forward.
                double glide = pulse(p, 0.16, 0.58);
                double brace = pulse((p-.52)/.48,.28,.46);
                a[0] = (float) (-0.14 * glide + .14 * brace);
                a[1] = (float) (0.10 * glide - .12 * brace);
                a[2] = (float) (-0.30 * glide);
                a[3] = (float) (0.24 * glide);
                a[4] = (float) (-0.78 * glide + .48 * brace);
                a[5] = (float) (0.35 * glide);
                fx[0] = (float) Math.max(glide,brace);
                fx[3] = (float) (-0.35 * glide);
                fx[4] = (float) (-0.18 * glide);
            }
            case E2_MASK -> {
                // Disguise mask sweep across left periphery (clear of crosshair).
                double veil = pulse(p, 0.14, 0.48);
                double close = pulse((p-.08)/.92, 0.22, 0.36);
                a[0] = (float) (0.07 * veil - .21 * close);
                a[1] = (float) (0.11 * veil - .14 * close);
                a[2] = (float) (-.14 * close);
                a[3] = (float) (-.52 * close);
                a[4] = (float) (.31 * veil - .48 * close);
                a[5] = (float) (-.65 * close);
                m[0] = (float) veil;
                m[1] = -0.51f + (float) (0.15 * close);
                m[2] = -0.14f + (float) (0.16 * veil);
                m[3] = -0.82f;
                m[4] = .82f - (float)(.68 * close);
                fx[3] = (float) (0.18 * veil);
            }
            case R1_OPEN -> {
                // Opening gong stance: high poetic presentation.
                double pose = pulse(p, 0.26, 0.68);
                a[0] = (float) (0.06 * pose);
                a[1] = (float) (0.18 * pose);
                a[2] = (float) (-0.12 * pose);
                a[3] = (float) (0.48 * pose);
                a[4] = (float) (0.52 * pose);
                a[5] = (float) (0.42 * pose);
                fx[0] = (float) pose * 0.85f;
                fx[4] = (float) (0.20 * pose);
            }
            case R1_PHASE_1, R1_PHASE_2 -> {
                double sgn = act == Action.R1_PHASE_1 ? 1.0 : -1.0;
                double cut = pulse(p, 0.12, 0.32);
                double recoil = pulse((p-.21)/.79,.27,.38);
                a[0] = (float) (-0.22 * cut * sgn);
                a[1] = (float) (0.04 * cut);
                a[2] = (float) (-0.34 * cut + .13 * recoil);
                a[3] = (float) (0.72 * cut * sgn);
                a[4] = (float) (-0.68 * cut);
                a[5] = (float) (0.88 * cut * sgn);
                fx[0] = (float) cut;
                fx[1] = (float) cut * 0.95f;
                fx[2] = (float) (-0.4 * sgn);
                fx[3] = (float) (-0.32 * cut * sgn);
                fx[4] = (float) (-.30 * cut + .12 * recoil);
            }
            case R1_FINALE -> {
                // Grand finale whip & pull-in salute.
                double strike = pulse(p, 0.16, 0.50);
                double bow = pulse(p, 0.52, 0.78);
                a[0] = (float) (-0.24 * strike + 0.08 * bow);
                a[1] = (float) (0.12 * strike - 0.06 * bow);
                a[2] = (float) (-0.34 * strike + 0.08 * bow);
                a[3] = (float) (0.85 * strike - 0.30 * bow);
                a[4] = (float) (-0.88 * strike + 0.42 * bow);
                a[5] = (float) (1.02 * strike - 0.35 * bow);
                fx[0] = (float) Math.max(strike, bow);
                fx[1] = (float) strike;
                fx[3] = (float) (-0.36 * strike);
                fx[4] = (float) (-0.24 * strike);
            }
            case R2_TOSS -> {
                // High mask toss cue before paper troupe scatters.
                double toss = pulse(p, 0.25, 0.70);
                a[0] = (float) (0.06 * toss);
                a[1] = (float) (0.15 * toss);
                a[2] = (float) (-0.10 * toss);
                a[4] = (float) (0.48 * toss);
                m[0] = (float) toss;
                m[1] = -0.38f;
                m[2] = -0.10f + (float) (0.28 * toss);
                m[3] = -0.84f;
                m[4] = 0.36f;
            }
            case R2_SCATTER -> {
                double flare=pulse(p,.14,.40);
                double gather=pulse((p-.30)/.70,.45,.54);
                a[0]=(float)(.14*flare-.17*gather);
                a[1]=(float)(.12*flare-.12*gather);
                a[2]=(float)(-.24*flare+.06*gather);
                a[3]=(float)(.80*flare-.40*gather);
                a[4]=(float)(.29*flare-.54*gather);
                a[5]=(float)(.74*flare-.65*gather);
                fx[0]=(float)gather;
                fx[1]=(float)(flare*.75);
            }
            case SOLO_CURTAIN -> {
                // Sweeping curtain flourish outward.
                double sweep = pulse(p, 0.18, 0.58);
                a[0] = (float) (-0.20 * sweep);
                a[1] = (float) (0.08 * sweep);
                a[2] = (float) (-0.24 * sweep);
                a[3] = (float) (0.76 * sweep);
                a[4] = (float) (-0.42 * sweep);
                a[5] = (float) (0.82 * sweep);
                fx[1] = (float) sweep * 0.85f;
                fx[3] = (float) (0.26 * sweep);
            }
            case SOLO_HUNT -> {
                double lunge = pulse(p, 0.18, 0.55);
                a[2] = (float) (-0.30 * lunge);
                a[4] = (float) (-0.75 * lunge);
                fx[1] = (float) lunge * 0.8f;
            }
            case SWAP_ARRIVE -> {
                // Crisp opera stage-entry flourish when taking over as Hu Zuo.
                double pop = 1.0 - smooth(p);
                a[0] = (float) (0.12 * pop);
                a[1] = (float) (-0.18 * pop);
                a[2] = (float) (0.10 * pop);
                a[3] = (float) (-0.45 * pop);
                a[4] = (float) (0.48 * pop);
                a[5] = (float) (-0.52 * pop);
            }
        }
    }

    private static void evalWeiAction(Action act, double p, float[] a, float[] fx, float[] m) {
        switch (act) {
            case BASIC_1 -> {
                // Main-hand opera_long diagonal slash upper-right -> lower-left; off-hand short blade counters back.
                double wind = pulse(p, 0.16, 0.20);
                double cut = smooth(Math.clamp((p - 0.15) / 0.22, 0, 1)) * (1.0 - smooth((p - 0.48) / 0.52));
                a[0] = (float) (0.12 * wind - 0.34 * cut);
                a[1] = (float) (0.14 * wind - 0.10 * cut);
                a[2] = (float) (0.06 * wind - 0.26 * cut);
                a[3] = (float) (-0.34 * wind + 0.96 * cut);
                a[4] = (float) (0.42 * wind - 0.88 * cut);
                a[5] = (float) (-0.28 * wind + 1.05 * cut);
                // Off-hand pulls slightly back-left in balance.
                a[6] = (float) (-0.06 * cut);
                a[7] = (float) (-0.04 * cut);
                a[8] = (float) (0.06 * cut);
                a[9] = (float) (-0.24 * cut);
                fx[1] = (float) cut * 0.92f;
                fx[2] = -0.45f;
                fx[3] = (float) (-0.26 * cut);
            }
            case BASIC_2 -> {
                // Off-hand opera_short rapid reverse uppercut slash lower-left -> mid-right; main blade opens wide.
                double wind = pulse(p, 0.16, 0.20);
                double cut = smooth(Math.clamp((p - 0.15) / 0.22, 0, 1)) * (1.0 - smooth((p - 0.48) / 0.52));
                // Main hand opens outward-right.
                a[0] = (float) (0.08 * cut);
                a[1] = (float) (-0.04 * cut);
                a[2] = (float) (0.06 * cut);
                a[3] = (float) (-0.28 * cut);
                // Off hand rips across upward-right.
                a[6] = (float) (-0.08 * wind + 0.34 * cut);
                a[7] = (float) (-0.08 * wind + 0.18 * cut);
                a[8] = (float) (0.05 * wind - 0.28 * cut);
                a[9] = (float) (0.30 * wind - 0.92 * cut);
                a[10] = (float) (-0.22 * wind + 0.84 * cut);
                a[11] = (float) (0.28 * wind - 0.95 * cut);
                fx[1] = (float) cut * 0.88f;
                fx[2] = 0.45f;
                fx[3] = (float) (0.24 * cut);
            }
            case BASIC_3 -> {
                // Signature dual-blade SCISSOR CROSS SLASH below crosshair!
                // Fast tight windup (0..0.14) -> explosive scissor cross (0.14..0.52) -> flourish recovery.
                double wind = pulse(p, 0.11, 0.14);
                double cross = smooth(Math.clamp((p - 0.12) / 0.18, 0, 1)) * (1.0 - smooth((p - 0.54) / 0.46));
                // Main blade: snaps across lower-center-left with decisive roll.
                a[0] = (float) (0.14 * wind - 0.38 * cross);
                a[1] = (float) (0.08 * wind - 0.11 * cross);
                a[2] = (float) (0.07 * wind - 0.34 * cross);
                a[3] = (float) (-0.36 * wind + 1.06 * cross);
                a[4] = (float) (0.32 * wind - 0.80 * cross);
                a[5] = (float) (-0.34 * wind + 1.24 * cross);
                // Off blade: snaps across lower-center-right forming a crisp low X!
                a[6] = (float) (-0.14 * wind + 0.38 * cross);
                a[7] = (float) (0.06 * wind - 0.05 * cross);
                a[8] = (float) (0.07 * wind - 0.32 * cross);
                a[9] = (float) (0.36 * wind - 1.02 * cross);
                a[10] = (float) (0.30 * wind + 0.54 * cross);
                a[11] = (float) (0.34 * wind - 1.12 * cross);
                fx[1] = (float) cross * 1.0f;
                fx[2] = 0.0f;
                fx[3] = (float) (-0.36 * cross);
                fx[4] = (float) (-0.30 * cross);
            }
            case Q_CAST -> {
                // Low-stance straight lunge thrust with opera_long; short blade trails low-back.
                double wind = pulse(p, 0.16, 0.20);
                double thrust = pulse(p, 0.22, 0.62);
                a[0] = (float) (0.06 * wind - 0.16 * thrust);
                a[1] = (float) (-0.04 * wind + 0.04 * thrust);
                a[2] = (float) (0.12 * wind - 0.38 * thrust);
                a[3] = (float) (-0.18 * wind + 0.22 * thrust);
                a[4] = (float) (0.16 * wind - 0.92 * thrust);
                a[5] = (float) (0.14 * thrust);
                // Off hand sweeps back for velocity silhouette.
                a[6] = (float) (-0.10 * thrust);
                a[7] = (float) (-0.08 * thrust);
                a[8] = (float) (0.10 * thrust);
                a[10] = (float) (-0.38 * thrust);
                fx[1] = (float) thrust * 0.96f;
                fx[4] = (float) (-0.24 * thrust);
            }
            case Q_RECAST -> {
                // Spinning double-blade piercing pass-through!
                double pierce = pulse(p, 0.18, 0.56);
                a[0] = (float) (-0.22 * pierce);
                a[1] = (float) (0.02 * pierce);
                a[2] = (float) (-0.36 * pierce);
                a[3] = (float) (0.54 * pierce);
                a[4] = (float) (-0.86 * pierce);
                a[5] = (float) (0.72 * pierce);

                a[6] = (float) (0.20 * pierce);
                a[7] = (float) (0.08 * pierce);
                a[8] = (float) (-0.34 * pierce);
                a[9] = (float) (-0.52 * pierce);
                a[10] = (float) (0.34 * pierce);
                a[11] = (float) (-0.68 * pierce);
                fx[1] = (float) pierce;
                fx[3] = (float) (0.34 * pierce);
            }
            case W_CAST -> {
                // Dual blades cross briefly low to pull shadow veil over self.
                double veil = pulse(p, 0.22, 0.62);
                a[0] = (float) (-0.14 * veil);
                a[1] = (float) (-0.08 * veil);
                a[2] = (float) (0.04 * veil);
                a[3] = (float) (0.48 * veil);
                a[4] = (float) (-0.22 * veil);
                a[5] = (float) (0.44 * veil);

                a[6] = (float) (0.14 * veil);
                a[7] = (float) (-0.04 * veil);
                a[8] = (float) (0.04 * veil);
                a[9] = (float) (-0.42 * veil);
                a[10] = (float) (0.18 * veil);
                a[11] = (float) (-0.44 * veil);
                fx[4] = (float) (0.16 * veil);
            }
            case E1_DASH, SOLO_HUNT -> {
                // Acrobatic twin-wing leap forward!
                double leap = pulse(p, 0.16, 0.64);
                a[0] = (float) (0.12 * leap);
                a[1] = (float) (-0.12 * leap);
                a[2] = (float) (-0.20 * leap);
                a[3] = (float) (0.45 * leap);
                a[4] = (float) (-0.68 * leap);
                a[5] = (float) (0.58 * leap);

                a[6] = (float) (-0.12 * leap);
                a[7] = (float) (-0.10 * leap);
                a[8] = (float) (-0.16 * leap);
                a[9] = (float) (-0.45 * leap);
                a[10] = (float) (-0.52 * leap);
                a[11] = (float) (-0.54 * leap);
                fx[1] = (float) leap * 0.85f;
                fx[3] = (float) (-0.36 * leap);
                fx[4] = (float) (-0.24 * leap);
            }
            case E2_MASK -> {
                // Shadow sidestep: off-hand parries forward while main hand draws back ready.
                double step = pulse(p, 0.18, 0.58);
                a[0] = (float) (0.12 * step);
                a[1] = (float) (-0.06 * step);
                a[2] = (float) (0.08 * step);
                a[3] = (float) (-0.35 * step);
                a[4] = (float) (0.28 * step);

                a[6] = (float) (0.18 * step);
                a[7] = (float) (0.06 * step);
                a[8] = (float) (-0.20 * step);
                a[9] = (float) (-0.44 * step);
                a[10] = (float) (0.48 * step);
                a[11] = (float) (-0.52 * step);
                fx[3] = (float) (0.30 * step);
            }
            case R1_OPEN -> {
                // Grand martial opening: both blades flare wide and high into stage salute.
                double open = pulse(p, 0.24, 0.68);
                a[0] = (float) (0.10 * open);
                a[1] = (float) (0.14 * open);
                a[2] = (float) (-0.10 * open);
                a[3] = (float) (-0.34 * open);
                a[4] = (float) (0.42 * open);
                a[5] = (float) (-0.34 * open);

                a[6] = (float) (-0.10 * open);
                a[7] = (float) (0.14 * open);
                a[8] = (float) (-0.08 * open);
                a[9] = (float) (0.34 * open);
                a[10] = (float) (0.58 * open);
                a[11] = (float) (0.36 * open);
                fx[4] = (float) (0.22 * open);
            }
            case R1_PHASE_1, R1_PHASE_2, R1_FINALE -> {
                boolean finish=act==Action.R1_FINALE;
                boolean off=act==Action.R1_PHASE_2;
                double strike=pulse(p,.14,.32), lift=pulse((p-.22)/.78,.28,.4);
                for (int i=0;i<2;i++) {
                    int k=i*6;
                    double sign=i==0?1:-1;
                    double reach=finish || off==(i==1) ? 1 : .38;
                    a[k]=(float)(sign*reach*(-.22*strike+.16*lift));
                    a[k+1]=(float)(.055*strike-.12*reach*lift);
                    a[k+2]=(float)(-.32*reach*strike+.065*lift);
                    a[k+3]=(float)(-.71*sign*reach*strike);
                    a[k+4]=(float)(-.86*reach*strike+.40*lift);
                    a[k+5]=(float)(sign*(.82*reach*strike-.34*lift));
                }
                fx[1]=(float)strike;
                fx[2]=off?.51f:-.51f;
                fx[4]=(float)(-.31*strike+.12*lift);
            }
            case R2_TOSS -> {
                double toss = pulse(p, 0.24, 0.68);
                a[0] = (float) (0.08 * toss);
                a[1] = (float) (-0.06 * toss);
                a[6] = (float) (-0.08 * toss);
                a[7] = (float) (0.12 * toss);
                m[0] = (float) toss;
                m[1] = -0.40f;
                m[2] = -0.06f + (float) (0.26 * toss);
                m[3] = -0.86f;
                m[4] = 0.36f;
            }
            case R2_SCATTER -> {
                double flare=pulse(p,.17,.36), close=pulse((p-.30)/.7,.42,.52);
                a[0]=(float)(.16*flare-.17*close);
                a[1]=(float)(.14*flare-.08*close);
                a[2]=(float)(-.17*flare-.06*close);
                a[3]=(float)(-.53*flare+.64*close);
                a[5]=(float)(-.68*flare+.72*close);
                a[6]=-a[0]; a[7]=a[1]; a[8]=a[2]; a[9]=-a[3]; a[11]=-a[5];
                fx[1]=(float)(flare*.8);
            }
            case W_LAND, W_SWAP, SOLO_CURTAIN -> {
                double sweep = pulse(p, 0.18, 0.56);
                a[0] = (float) (0.14 * sweep);
                a[1] = (float) (0.04 * sweep);
                a[2] = (float) (-0.16 * sweep);
                a[3] = (float) (-0.42 * sweep);
                a[5] = (float) (-0.46 * sweep);

                a[6] = (float) (-0.14 * sweep);
                a[7] = (float) (0.06 * sweep);
                a[8] = (float) (-0.16 * sweep);
                a[9] = (float) (0.42 * sweep);
                a[11] = (float) (0.46 * sweep);
                fx[1] = (float) sweep * 0.85f;
            }
            case SWAP_ARRIVE -> {
                // Twin-blade stage draw flourish when switching into Hu Wei.
                double pop = 1.0 - smooth(p);
                a[0] = (float) (0.14 * pop);
                a[1] = (float) (-0.20 * pop);
                a[2] = (float) (0.10 * pop);
                a[4] = (float) (0.50 * pop);
                a[5] = (float) (-0.42 * pop);

                a[6] = (float) (-0.14 * pop);
                a[7] = (float) (-0.20 * pop);
                a[8] = (float) (0.10 * pop);
                a[10] = (float) (0.44 * pop);
                a[11] = (float) (0.42 * pop);
            }
        }
    }
}
