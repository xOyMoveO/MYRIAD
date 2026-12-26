package com.myriad.client.firstperson;

import com.myriad.client.firstperson.JieScythePrototype.Action;
import com.myriad.client.firstperson.JieScythePrototype.Frame;
import com.myriad.client.firstperson.JieThirdPersonPose.KeyPose;
import com.myriad.network.payload.WeaponPosePayload.Move;
import net.minecraft.gametest.framework.GameTestHelper;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Quantitative numerical gate for Jie's first-person & third-person crescent scythe kinematics,
 * sagittal mirroring (det=+1), crosshair clearance, near-plane safety, Hermite continuity,
 * stale-fenced contact hit-stop, and two-handed IK grip reach.
 */
public final class JieMotionChecks {
    private static final double[] FPS_STEPS = {20.0 / 30.0, 20.0 / 60.0, 20.0 / 120.0};
    private static final Vector3f[] PROBE_POINTS = {
            new Vector3f(0f, JieScythePrototype.POMMEL_Y, 0f),
            new Vector3f(0f, JieScythePrototype.MAIN_GRIP_Y, 0f),
            new Vector3f(0f, JieScythePrototype.HEAD_Y, 0f),
            JieScythePrototype.BLADE_ROOT,
            JieScythePrototype.BLADE_MID,
            JieScythePrototype.BLADE_TIP
    };

    private JieMotionChecks() {}

    public static void verify(GameTestHelper h) {
        verifyFirstPersonAllActionsAndMirroring(h);
        verifyCrosshairAndNearPlane(h);
        verifyHermiteContinuityAndInspectCancel(h);
        verifyContactWindowAndStaleFence(h);
        verifyMoveMappingCoverage(h);
        verifyThirdPersonKinematicsAndMirroring(h);
    }

    private static void verifyFirstPersonAllActionsAndMirroring(GameTestHelper h) {
        for (double dt : FPS_STEPS) {
            for (Action action : Action.values()) {
                var rigR = new JieScythePrototype();
                var rigL = new JieScythePrototype();
                if (action == Action.INSPECT) {
                    h.assertTrue(rigR.startInspect(10.0), "Right inspect must start cleanly");
                    h.assertTrue(rigL.startInspect(10.0), "Left inspect must start cleanly");
                } else {
                    rigR.trigger(action, 10.0, 14, 1.0);
                    rigL.trigger(action, 10.0, 14, 1.0);
                }
                double span = JieScythePrototype.totalActionTicks(action, 14) + 2.0;
                org.joml.Quaternionf prevQ = null;
                for (double t = 10.0; t <= 10.0 + span; t += dt) {
                    Frame fr = rigR.sample(t, t, false, false, false, 0, 0.0);
                    Frame fl = rigL.sample(t, t, true, false, false, 0, 0.0);
                    assertFiniteAndPositiveDet(h, fr.itemMatrix(), "FP right " + action + " t=" + t);
                    assertFiniteAndPositiveDet(h, fl.itemMatrix(), "FP left " + action + " t=" + t);
                    if (dt <= 0.35) {
                        org.joml.Quaternionf curQ = fr.itemMatrix().getUnnormalizedRotation(new org.joml.Quaternionf()).normalize();
                        if (prevQ != null) {
                            float dot = Math.clamp(Math.abs(prevQ.dot(curQ)), 0f, 1f);
                            double deg = Math.toDegrees(2.0 * Math.acos(dot));
                            h.assertTrue(deg <= 38.0 * (dt / 0.25),
                                    "Sudden FP blade snap in " + action + " dt=" + dt + " t=" + t + ": deg=" + deg);
                        }
                        prevQ = curQ;
                    }

                    // Every key model landmark (pommel, grip, head, blade root/mid/tip) must mirror strictly across X=0.
                    for (Vector3f pt : PROBE_POINTS) {
                        Vector3f pr = JieScythePrototype.transformModelPoint(fr.itemMatrix(), pt);
                        Vector3f pl = JieScythePrototype.transformModelPoint(fl.itemMatrix(), pt);
                        h.assertTrue(Math.abs(pl.x + pr.x) < 1e-3f
                                && Math.abs(pl.y - pr.y) < 1e-3f
                                && Math.abs(pl.z - pr.z) < 1e-3f,
                                "Sagittal mirror mismatch for " + action + " pt=" + pt
                                        + " right=" + pr + " left=" + pl);
                    }
                }
            }
        }
    }

    private static void verifyCrosshairAndNearPlane(GameTestHelper h) {
        var rig = new JieScythePrototype();
        // Idle, primed idle, and sprint: all upper blade landmarks stay well outside near plane and clear of crosshair center.
        for (int mode = 0; mode < 3; mode++) {
            boolean sprint = mode == 1;
            boolean primed = mode == 2;
            Frame f = rig.sample(20.0 + mode * 10.0, 20.0 + mode * 10.0, false, sprint, primed, 0, 0.0);
            for (Vector3f pt : PROBE_POINTS) {
                Vector3f p = JieScythePrototype.transformModelPoint(f.itemMatrix(), pt);
                h.assertTrue(p.z <= -0.25f, "Near-plane violation in mode=" + mode + " pt=" + pt + " z=" + p.z);
            }
            // Crosshair clearance box: |x/(-z)| < 0.16 && |y/(-z)| < 0.16 must be free of head/blade/tip at rest.
            for (Vector3f pt : new Vector3f[]{
                    new Vector3f(0f, JieScythePrototype.HEAD_Y, 0f),
                    JieScythePrototype.BLADE_MID,
                    JieScythePrototype.BLADE_TIP}) {
                Vector3f p = JieScythePrototype.transformModelPoint(f.itemMatrix(), pt);
                float sx = Math.abs(p.x / -p.z);
                float sy = Math.abs(p.y / -p.z);
                h.assertTrue(sx > 0.10f || sy > 0.16f,
                        "Idle/rest scythe landmark encroaches on crosshair center: pt=" + pt + " sx=" + sx + " sy=" + sy);
            }
        }

        // Inspect must stay in front of near plane throughout the entire 68-tick sequence and preserve full weapon scale.
        rig.reset();
        rig.startInspect(100.0);
        for (double t = 100.0; t <= 168.0; t += 0.5) {
            Frame f = rig.sample(t, t, false, false, true, 3, 0.0);
            for (Vector3f pt : new Vector3f[]{
                    new Vector3f(0f, JieScythePrototype.MAIN_GRIP_Y, 0f),
                    new Vector3f(0f, JieScythePrototype.HEAD_Y, 0f),
                    JieScythePrototype.BLADE_MID,
                    JieScythePrototype.BLADE_TIP}) {
                Vector3f p = JieScythePrototype.transformModelPoint(f.itemMatrix(), pt);
                h.assertTrue(p.z <= -0.25f, "Inspect near-plane violation at t=" + t + " pt=" + pt + " z=" + p.z);
            }
            // Weapon must never shrink away during inspect (fixes baseline absorb-vanish bug).
            Vector3f scale = f.itemMatrix().getScale(new Vector3f());
            h.assertTrue(Math.abs(scale.x - JieScythePrototype.SCALE) < 1e-3f,
                    "Inspect must preserve full scythe scale, got " + scale);
        }
    }

    private static void verifyHermiteContinuityAndInspectCancel(GameTestHelper h) {
        var rig = new JieScythePrototype();
        rig.trigger(Action.BASIC_1, 10.0, 12, 1.0);
        // Mid-combo chain BASIC_1 -> BASIC_2 -> BASIC_3 must have bounded grip delta across transition tick.
        Vector3f before = rig.sample(17.9, 17.9, false, false, false, 0, 0.0)
                .itemMatrix().getTranslation(new Vector3f());
        rig.trigger(Action.BASIC_2, 18.0, 12, 1.0);
        Vector3f after = rig.sample(18.0, 18.0, false, false, false, 0, 0.0)
                .itemMatrix().getTranslation(new Vector3f());
        h.assertTrue(before.distance(after) < 0.08f,
                "Combo transition BASIC_1->BASIC_2 snapped: dist=" + before.distance(after));

        // Inspect interrupted mid-way by BASIC_1 must immediately drop inspecting state without snapping.
        rig.reset();
        rig.startInspect(50.0);
        h.assertTrue(rig.inspecting(72.0), "Should be inspecting at t=72");
        Vector3f inspBefore = rig.sample(72.0, 72.0, false, false, false, 0, 0.0)
                .itemMatrix().getTranslation(new Vector3f());
        rig.trigger(Action.BASIC_1, 72.0, 12, 1.0);
        h.assertTrue(!rig.inspecting(72.0) && rig.active(72.0),
                "Attack during inspect must immediately yield to combat");
        Vector3f inspAfter = rig.sample(72.0, 72.0, false, false, false, 0, 0.0)
                .itemMatrix().getTranslation(new Vector3f());
        h.assertTrue(inspBefore.distance(inspAfter) < 0.05f,
                "Inspect interrupt snapped: dist=" + inspBefore.distance(inspAfter));
    }

    private static void verifyContactWindowAndStaleFence(GameTestHelper h) {
        var contact = new JieContact();
        // Swing 1 window: [13.0, 18.0]
        contact.start(10.0, 13.0, 18.0);
        // Early receipt at t=11.0 queues until window opens at 13.0
        h.assertTrue(contact.receive(11L, 11.0, 85), "Early receipt inside swing must schedule");
        h.assertTrue(!contact.triggered(), "Should not trigger before contact window opens");
        double t12 = contact.animationTime(12.0);
        h.assertTrue(Math.abs(t12 - 12.0) < 1e-6, "Before window open, animation time must be unwarped");
        double t14 = contact.animationTime(14.0);
        h.assertTrue(contact.triggered() && t14 < 14.0 && t14 > 13.0,
                "During contact hold, visual time must slow without rewinding: t14=" + t14);
        h.assertTrue(Math.abs(contact.vibration(13.5)) > 0.0, "Contact hold must produce micro-vibration");
        // Monotonicity check across full hold and release
        double prev = t12;
        for (double t = 12.1; t <= 20.0; t += 0.1) {
            double cur = contact.animationTime(t);
            h.assertTrue(cur >= prev - 1e-9, "Visual time must never flow backward: prev=" + prev + " cur=" + cur);
            prev = cur;
        }
        // Hold cap <= 150 ms (<= 3.0 ticks)
        contact.reset();
        contact.start(30.0, 32.0, 38.0);
        h.assertTrue(contact.receive(33L, 33.0, 500), "Oversized server ms must be clamped");
        h.assertTrue(contact.activeHoldTicks() <= 3.0, "Hit-stop must be <= 150 ms (3.0 ticks)");

        // Stale fence: cancel swing 1, start swing 2 -> old stamp from swing 1 MUST be rejected!
        contact.start(40.0, 42.0, 48.0);
        contact.cancel();
        contact.start(45.0, 47.0, 52.0);
        h.assertTrue(!contact.receive(44L, 46.0, 75), "Stale receipt from previous swing must be fenced off");
        h.assertTrue(!contact.receive(48L, 53.0, 75), "Receipt arriving after window close must be rejected");
        h.assertTrue(contact.receive(50L, 49.0, 75), "Fresh valid receipt inside window must succeed");
    }

    private static void verifyMoveMappingCoverage(GameTestHelper h) {
        // Ensure every Move emitted by Jie's server combat & skills maps to a distinct semantic Action.
        Move[] emitted = {
                Move.FIRST, Move.SECOND, Move.THIRD, Move.FINAL,
                Move.NEEDLE, Move.IAI_RISE,
                Move.STEP, Move.ECHO,
                Move.IAI_LOW, Move.IAI_DASH, Move.IAI_FINISH,
                Move.CLEAVE, Move.BOUNDARY, Move.IAI_SWEEP, Move.IAI_BACK, Move.RECAST_LIFT,
                Move.DOME, Move.FIELD_SHIELD,
                Move.LINE_READY, Move.LINE
        };
        var seen = new java.util.HashSet<Action>();
        for (Move m : emitted) {
            Action a = JieScythePrototype.mapMove(m);
            h.assertTrue(a != null, "Missing Action mapping for Jie Move " + m);
            h.assertTrue(seen.add(a), "Duplicate Action mapping for Jie Move " + m + " -> " + a);
        }
    }

    private static void verifyThirdPersonKinematicsAndMirroring(GameTestHelper h) {
        // Verify floor clearance on REST and SPRINT (player feet at model Y = +1.50).
        for (KeyPose base : new KeyPose[]{JieThirdPersonPose.REST, JieThirdPersonPose.PRIMED_REST, JieThirdPersonPose.SPRINT}) {
            Matrix4f m = JieThirdPersonPose.scytheMatrix(base.grip(), base);
            assertFiniteAndPositiveDet(h, m, "TP static pose");
            Vector3f pommel = m.transformPosition(new Vector3f(0f, JieScythePrototype.POMMEL_Y, 0f));
            h.assertTrue(pommel.y < 1.54f, "TP scythe pommel clips deeply into floor: y=" + pommel.y);
            // Verify IK arm angles are finite for both right and left arms.
            Vector3f rShoulder = JieThirdPersonPose.shoulderWorld(-5f, 2f, 0f, true, false);
            Vector3f rAngles = JieThirdPersonPose.aimArmAngles(rShoulder, base.grip(), true, base.bodyYaw());
            h.assertTrue(rAngles.isFinite(), "Right arm IK angles must be finite");
            Vector3f lShoulder = JieThirdPersonPose.shoulderWorld(5f, 2f, 0f, false, false);
            Vector3f suppTarget = new Vector3f(base.grip()).fma(JieThirdPersonPose.SUPPORT_OFFSET, base.shaft());
            Vector3f lAngles = JieThirdPersonPose.aimArmAngles(lShoulder, suppTarget, false, base.bodyYaw());
            h.assertTrue(lAngles.isFinite(), "Left support arm IK angles must be finite");
        }

        // Verify all 21 actions across full timelines for right & left hand mirroring, positive det, and smooth angular continuity (no sudden blade flip).
        for (Action action : Action.values()) {
            var track = new JieThirdPersonPose.Track();
            if (action == Action.INSPECT) {
                track.startInspect(10.0);
            } else {
                track.trigger(action, 10.0, 14, 1.0);
            }
            double total = JieThirdPersonPose.totalTicks(action, 14) + 2.0;
            org.joml.Quaternionf prevQ = null;
            for (double t = 10.0; t <= 10.0 + total; t += 0.25) {
                KeyPose raw = track.sampleAt(t, false, 0f, 0f, false);
                KeyPose mir = raw.mirror();
                Matrix4f mr = JieThirdPersonPose.scytheMatrix(raw.grip(), raw);
                Matrix4f ml = JieThirdPersonPose.scytheMatrix(mir.grip(), mir);
                assertFiniteAndPositiveDet(h, mr, "TP right " + action + " t=" + t);
                assertFiniteAndPositiveDet(h, ml, "TP left " + action + " t=" + t);
                org.joml.Quaternionf curQ = JieThirdPersonPose.basisRotation(raw.shaft(), raw.blade());
                if (prevQ != null) {
                    float dot = Math.clamp(Math.abs(prevQ.dot(curQ)), 0f, 1f);
                    double deg = Math.toDegrees(2.0 * Math.acos(dot));
                    h.assertTrue(deg <= 32.0,
                            "Sudden TP blade flip detected in " + action + " at t=" + t + ": deltaDeg=" + deg);
                }
                prevQ = curQ;
                for (Vector3f pt : PROBE_POINTS) {
                    Vector3f pr = mr.transformPosition(new Vector3f(pt));
                    Vector3f pl = ml.transformPosition(new Vector3f(pt));
                    h.assertTrue(Math.abs(pl.x + pr.x) < 1e-3f
                            && Math.abs(pl.y - pr.y) < 1e-3f
                            && Math.abs(pl.z - pr.z) < 1e-3f,
                            "TP mirror mismatch for " + action + " pt=" + pt + " r=" + pr + " l=" + pl);
                }
            }
        }
    }

    private static void assertFiniteAndPositiveDet(GameTestHelper h, Matrix4f m, String label) {
        for (int c = 0; c < 4; c++) {
            for (int r = 0; r < 4; r++) {
                h.assertTrue(Float.isFinite(m.get(c, r)), "Non-finite matrix entry in " + label);
            }
        }
        float det = m.determinant();
        h.assertTrue(Float.isFinite(det) && det > 0f, "Matrix determinant must be positive in " + label + ", got " + det);
    }
}
