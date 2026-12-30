package com.myriad.client.firstperson.blade;

import com.myriad.client.ClientAssertions;
import com.myriad.client.firstperson.blade.ShuoBladePoseTracker.Action;
import com.myriad.client.firstperson.blade.ShuoBladePoseTracker.Snapshot;
import com.myriad.client.render.HeroGarbRenderer;
import com.myriad.network.payload.ShuoViewPayload;
import net.minecraft.world.entity.HumanoidArm;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Quantitative 30 / 60 / 120 fps gate for Shuo (居合·朔) first-person kinematics,
 * draw-equip convergence, dual-stance inspect, real-time decaying camera bounds,
 * 12 px exact waist-pivoted third-person rig, body-welded scabbard, Wide/Slim fist grip,
 * and garb clearance.
 */
public final class ShuoBladeMotionChecks {
    private ShuoBladeMotionChecks() {}

    public static void verify(ClientAssertions h) {
        // 1. Draw-equip convergence across 30 / 60 / 120 fps sampling
        for (int fps : new int[]{30, 60, 120}) {
            double dt = 20.0 / fps;
            float prev = 1.01f;
            for (double t = 0.0; t <= ShuoView.DRAW_EQUIP_TICKS + 1.0; t += dt) {
                float v = ShuoView.computeDrawEquip(t);
                h.assertTrue(Float.isFinite(v) && v >= 0f && v <= 1f, "Draw-equip bounded at " + fps + "fps");
                h.assertTrue(v <= prev + 1e-5f, "Draw-equip monotonically decays at " + fps + "fps");
                prev = v;
            }
            h.assertTrue(ShuoView.computeDrawEquip(ShuoView.DRAW_EQUIP_TICKS) == 0f, "Draw-equip reaches zero");
        }

        // 2. First-person dual-stance inspect: finite, positive determinant, clear of near plane, symmetric L/R
        for (boolean drawn : new boolean[]{false, true}) {
            ShuoRig.Frame base = ShuoRig.frame(ShuoViewPayload.CANCEL, 1.0, drawn);
            float maxDelta = 0f;
            for (int fps : new int[]{30, 60, 120}) {
                int steps = Math.max(24, fps);
                for (int i = 0; i <= steps; i++) {
                    double u = (double) i / steps;
                    ShuoRig.Frame f = ShuoView.sampleInspectFrame(base, u, drawn);
                    maxDelta = Math.max(maxDelta, f.palm().distance(base.palm()));
                    for (boolean mirror : new boolean[]{false, true}) {
                        Matrix4f blade = ShuoRig.blade(f, mirror);
                        Matrix4f sheath = ShuoRig.sheath(f, mirror);
                        h.assertTrue(blade.isFinite() && blade.determinant() > 0f,
                                "FP inspect blade finite & positive det");
                        h.assertTrue(sheath.isFinite() && sheath.determinant() > 0f,
                                "FP inspect sheath finite & positive det");
                        Vector3f tip = blade.transformPosition(new Vector3f(0f, ShuoRig.MODEL_GRIP_TO_TIP, 0f));
                        h.assertTrue(tip.z < -0.055f, "FP inspect blade clears near clip plane");
                    }
                    // Verify sagittal L/R symmetry at palm position
                    Vector3f pR = ShuoRig.blade(f, false).getTranslation(new Vector3f());
                    Vector3f pL = ShuoRig.blade(f, true).getTranslation(new Vector3f());
                    h.assertTrue(Math.abs(pR.x + pL.x) < 1e-4f && Math.abs(pR.y - pL.y) < 1e-4f
                            && Math.abs(pR.z - pL.z) < 1e-4f, "FP inspect L/R sagittal symmetry");
                }
            }
            h.assertTrue(maxDelta > 0.08f, "FP inspect produces clear non-trivial motion (drawn=" + drawn + ")");
        }

        // 3. Camera bounds, monotonic real-time decay, reducedMotion scaling, and L/R sagittal mirror
        float[] rightStart = ShuoBladeCamera.sampleDecayed(0.45f, -0.45f, 0.60f, 0.0, false, false);
        float[] leftStart = ShuoBladeCamera.sampleDecayed(0.45f, -0.45f, 0.60f, 0.0, true, false);
        float mag0 = (float) Math.sqrt(rightStart[0] * rightStart[0]
                + rightStart[1] * rightStart[1] + rightStart[2] * rightStart[2]);
        h.assertTrue(mag0 <= ShuoBladeCamera.MAX_ANGLE_DEG + 1e-4f, "Camera magnitude capped <= 0.65 deg");
        h.assertTrue(Math.abs(rightStart[0] - leftStart[0]) < 1e-5f
                && Math.abs(rightStart[1] + leftStart[1]) < 1e-5f
                && Math.abs(rightStart[2] + leftStart[2]) < 1e-5f, "Camera yaw/roll L/R mirrored");
        float prevMag = mag0 + 1e-3f;
        for (double sec : new double[]{0.0, 0.05, 0.15, 0.35, 0.80}) {
            float[] s = ShuoBladeCamera.sampleDecayed(0.45f, -0.45f, 0.60f, sec, false, false);
            float m = (float) Math.sqrt(s[0] * s[0] + s[1] * s[1] + s[2] * s[2]);
            h.assertTrue(m <= prevMag + 1e-5f, "Camera decays monotonically");
            prevMag = m;
        }
        h.assertTrue(prevMag < 0.01f, "Camera decays cleanly to zero");
        float[] reducedStart = ShuoBladeCamera.sampleDecayed(0.30f, -0.20f, 0.30f, 0.0, false, true);
        float magReduced = (float) Math.sqrt(reducedStart[0] * reducedStart[0]
                + reducedStart[1] * reducedStart[1] + reducedStart[2] * reducedStart[2]);
        h.assertTrue(magReduced < mag0 * 0.40f, "reducedMotion attenuates camera kick");

        // 4. Exact 3D Z-Y-X 12 px waist pivot anchoring across angles
        for (float yaw : new float[]{-0.45f, 0f, 0.45f}) {
            for (float pitch : new float[]{-0.10f, 0f, 0.25f, 0.36f}) {
                for (float roll : new float[]{-0.08f, 0f, 0.08f}) {
                    Vector3f off = ShuoHeldView.waistOriginOffset(yaw, pitch, roll, 1.0f);
                    Quaternionf q = new Quaternionf().rotateZ(roll).rotateY(yaw).rotateX(pitch);
                    Vector3f bottom = q.transform(new Vector3f(0f, 12.0f, 0f)).add(off);
                    h.assertTrue(bottom.distance(new Vector3f(0f, 12.0f, 0f)) < 1e-4f,
                            "12px waist pivot welds torso bottom exactly onto pelvis");
                }
            }
        }

        // 5. Third-person full-kit rig, body-welded scabbard, Wide/Slim fist grip & F5 inspect continuity
        for (Action act : Action.values()) {
            for (boolean drawn : new boolean[]{false, true}) {
                float prevSpin = Float.NEGATIVE_INFINITY;
                for (int i = 0; i <= 20; i++) {
                    double p = i / 20.0;
                    float unsheathed = ShuoBladePoseTracker.computeUnsheathed(act, p, drawn, drawn, drawn);
                    h.assertTrue(Float.isFinite(unsheathed) && unsheathed >= 0f && unsheathed <= 1f,
                            "Unsheathed bounded for " + act);
                    Snapshot snap = new Snapshot(act, p, Action.NONE, 1.0, 1.0f,
                            drawn, drawn ? 1f : 0f, act == Action.NONE ? 0.5f : 0f,
                            (float) (p * 6.0), 0.7f, true, p * 48.0,
                            unsheathed, 0.6f, false, false, drawn);
                    ShuoHeldView.RigPose rig = ShuoHeldView.sampleRig(snap, false);
                    h.assertTrue(Float.isFinite(rig.bodyYaw()) && Float.isFinite(rig.bodyPitch())
                            && Float.isFinite(rig.mainX()) && Float.isFinite(rig.wristPitch()),
                            "TP rig angles finite for " + act);
                    if (act == Action.INSPECT && drawn) {
                        h.assertTrue(rig.bladeSpin() >= prevSpin - 1e-4f,
                                "F5 drawn inspect wrist spin monotonic (zero rewind)");
                        prevSpin = rig.bladeSpin();
                    }
                    for (boolean left : new boolean[]{false, true}) {
                        HumanoidArm arm = left ? HumanoidArm.LEFT : HumanoidArm.RIGHT;
                        Matrix4f scab = ShuoHeldView.bodyLocalScabbardMatrix(arm, snap, rig, false);
                        h.assertTrue(scab.isFinite() && scab.determinant() > 0f,
                                "Body-local scabbard finite & positive det");
                        for (boolean slim : new boolean[]{false, true}) {
                            Matrix4f blade = ShuoHeldView.drawnBladeArmLocalMatrix(rig, left, slim);
                            h.assertTrue(blade.isFinite() && blade.determinant() > 0f,
                                    "Drawn blade arm-local matrix finite & positive det");
                        }
                    }
                    var garb = ShuoBladePoseTracker.sampleGarbDirective(act, p, snap.sprintWeight());
                    float haoriPitch = HeroGarbRenderer.computeShuoHaoriPitch(
                            snap.sprintWeight(), act == Action.DASH ? 0.8f : 0f, 0f, garb.haoriBoost(), -1f);
                    h.assertTrue(Float.isFinite(haoriPitch) && haoriPitch >= 0.08f,
                            "Haori rear pitch stays >= 0.08 rad (clear of legs)");
                }
            }
        }

        // Verify F5 sheathed inspect koi-guchi-kiri visibly exposes ~38% blade and returns cleanly to 0
        float midSheathedInspect = ShuoBladePoseTracker.computeUnsheathed(Action.INSPECT, 0.45, false, false, false);
        float endSheathedInspect = ShuoBladePoseTracker.computeUnsheathed(Action.INSPECT, 0.99, false, false, false);
        h.assertTrue(midSheathedInspect > 0.32f && midSheathedInspect < 0.45f,
                "F5 sheathed inspect exposes koi-guchi-kiri edge");
        h.assertTrue(endSheathedInspect < 0.01f, "F5 sheathed inspect clicks cleanly shut");

        // Verify SPAWN never unsheathes a sheathed blade and entity-local transition stays bounded & positive-det
        h.assertTrue(ShuoBladePoseTracker.computeUnsheathed(Action.SPAWN, 0.5, false, false, false) == 0f,
                "Sheathed SPAWN never floats or unsheathes blade");
        Matrix4f hipSample = ShuoHeldView.bodyLocalScabbardMatrix(HumanoidArm.RIGHT,
                new Snapshot(Action.NONE, 0.0, Action.NONE, 1.0, 1.0f, false, 0f, 0f, 0f, 0f, true, 0.0, 0f, 0f, false, false, false),
                ShuoHeldView.sampleRig(new Snapshot(Action.NONE, 0.0, Action.NONE, 1.0, 1.0f, false, 0f, 0f, 0f, 0f, true, 0.0, 0f, 0f, false, false, false), false),
                false);
        Matrix4f handSample = ShuoHeldView.drawnBladeArmLocalMatrix(
                ShuoHeldView.sampleRig(new Snapshot(Action.NONE, 0.0, Action.NONE, 1.0, 1.0f, true, 1f, 0f, 0f, 0f, true, 0.0, 1f, 0f, false, false, true), false),
                false, false);
        for (int i = 0; i <= 20; i++) {
            float pull = i / 20f;
            Matrix4f interp = ShuoHeldView.interpolateEntityLocalBlade(hipSample, handSample, pull);
            h.assertTrue(interp.isFinite() && interp.determinant() > 0f,
                    "Entity-local blade transition finite & positive det at pull=" + pull);
            Vector3f p = interp.getTranslation(new Vector3f());
            h.assertTrue(p.length() < 2.2f, "Entity-local blade never floats away from avatar");
        }

        System.out.println("[MYRIAD-SHUO-BLADE-MOTION] PASS: 30/60/120fps FP draw/inspect, camera bounds, 12px waist weld, body scabbard, TP grip & garb");
    }
}
