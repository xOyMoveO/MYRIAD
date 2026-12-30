package com.myriad.client.firstperson.hand;

import com.myriad.client.ClientAssertions;
import com.myriad.client.firstperson.HandedView;
import com.myriad.client.firstperson.hand.InkBannerPoseTracker.Action;
import com.myriad.client.firstperson.hand.InkBannerPoseTracker.Snapshot;
import com.myriad.client.render.HeroGarbRenderer;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import static com.myriad.character.skills.xuanchen.InkCastAnimation.*;

/**
 * Pure-math quantitative gate for Xuanchen (玄阵·墨尘 / {@code zhenqi}) at 30/60/120 fps:
 * FP sprint low-carry &amp; sprint-to-cast residual, true-switch draw-equip suppression,
 * real-time camera bounds, exact 3D Z-Y-X 12 px waist weld, Wide/Slim upright banner grip,
 * F5 third-person inspect spin, and robe/garb clearance.
 */
public final class InkBannerMotionChecks {
    private InkBannerMotionChecks() {}

    public static void verify(ClientAssertions h) {
        verifyFirstPersonSprintAndDraw(h);
        verifyCameraBounds(h);
        verifyThirdPersonRigAndGrip(h);
        verifyGarbLinkage(h);
        System.out.println("[MYRIAD-INK-BANNER-MOTION] PASS: 30/60/120fps FP sprint/draw, camera bounds, 12px waist weld, TP upright grip & garb");
    }

    private static void verifyFirstPersonSprintAndDraw(ClientAssertions h) {
        // 1. True-switch draw-equip envelope: zero when idle/active, monotonic smooth decay on real switch.
        h.assertTrue(InkFlagView.computeDrawEquip(20.0, Double.NEGATIVE_INFINITY, 0f, false) == 0f,
                "Idle without slot switch produces zero equip drop");
        float dStart = InkFlagView.computeDrawEquip(10.0, 10.0, 0.72f, false);
        float dMid = InkFlagView.computeDrawEquip(12.3, 10.0, 0.72f, false);
        float dEnd = InkFlagView.computeDrawEquip(15.0, 10.0, 0.72f, false);
        h.assertTrue(Math.abs(dStart - 0.72f) < 1e-4f && dMid > 0.10f && dMid < 0.62f && dEnd == 0f,
                "Draw equip eases monotonically on real slot switch (start=" + dStart + ", mid=" + dMid + ", end=" + dEnd + ")");
        h.assertTrue(InkFlagView.computeDrawEquip(11.0, 10.0, 0.72f, true) == 0f,
                "Active cast immediately suppresses equip drop");

        // 2. Zero-sprint overlay is bit-exact identity.
        var idleExact = InkHandMotion.applySprintOverlay(InkHandMotion.IDLE, 0.0, 0.0, 0.0, 0.0, false);
        h.assertTrue(idleExact.equals(InkHandMotion.IDLE), "Zero sprint overlay preserves exact IDLE pose");

        // 3. 30/60/120 fps sprint low-carry + sprint-to-cast residual continuity & left-hand mirroring.
        for (int fps : new int[]{30, 60, 120}) {
            double dt = 20.0 / fps;
            var motion = new InkHandMotion();
            motion.cue(0, BASIC, 20.0, 10, 0.0, 20.0);
            Vector3f prevTip = null;
            double sw = 0.0;
            for (double t = 14.0; t <= 28.0; t += dt) {
                boolean active = motion.active(t);
                double targetSw = active ? 0.0 : 1.0;
                double rate = active ? (1.0 / 4.5) : (1.0 / 3.5);
                if (sw < targetSw) sw = Math.min(targetSw, sw + rate * dt);
                else sw = Math.max(targetSw, sw - rate * dt);
                double res = active ? Math.clamp(1.0 - (t - 20.0) / 4.5, 0.0, 1.0) : 0.0;
                var pose = InkHandMotion.applySprintOverlay(motion.pose(t), active ? 0.0 : sw, res, t * 0.45, 0.9, false);
                Matrix4f right = InkHandRig.flag(pose, 0f);
                Matrix4f left = HandedView.weapon(right, true);
                h.assertTrue(right.determinant() > 0.1f && left.determinant() > 0.1f,
                        "Positive determinant on both hands at " + fps + "fps");

                Vector3f rGrip = right.transformPosition(new Vector3f(0f, 0f, 0f));
                Vector3f rTip = right.transformPosition(new Vector3f(0f, 0.92f, 0f));
                Vector3f lTip = left.transformPosition(new Vector3f(0f, 0.92f, 0f));
                h.assertTrue(Float.isFinite(rTip.x) && rGrip.z < -0.35f && rTip.z < -0.35f,
                        "Sprint/cast grip & finial clear near-clip at " + fps + "fps");
                h.assertTrue(Math.abs(lTip.x + rTip.x) < 1e-4f && Math.abs(lTip.y - rTip.y) < 1e-4f,
                        "Left-hand sprint/cast mirror exact at " + fps + "fps");
                if (!active && sw > 0.95) {
                    h.assertTrue(rTip.x > 0.25f,
                            "FP sprint keeps banner finial cleanly on outer-right flank (x=" + rTip.x + ")");
                }
                if (prevTip != null) {
                    float jump = prevTip.distance(rTip);
                    h.assertTrue(jump < 0.35f,
                            "Sprint-to-cast transition remains continuous without snap (jump=" + jump + " at t=" + t + ")");
                }
                prevTip = rTip;
            }
        }
    }

    private static void verifyCameraBounds(ClientAssertions h) {
        float[] t0 = InkBannerCamera.sampleDecayed(-0.90f, 0.70f, -0.60f, 0.0, false, false);
        float mag0 = (float) Math.sqrt(t0[0] * t0[0] + t0[1] * t0[1] + t0[2] * t0[2]);
        h.assertTrue(mag0 <= InkBannerCamera.MAX_ANGLE_DEG + 1e-4f && InkBannerCamera.MAX_ANGLE_DEG < 0.70f,
                "Camera kick magnitude capped <= 0.65 deg (got " + mag0 + ")");

        float[] tLater = InkBannerCamera.sampleDecayed(-0.90f, 0.70f, -0.60f, 0.15, false, false);
        float magLater = (float) Math.sqrt(tLater[0] * tLater[0] + tLater[1] * tLater[1] + tLater[2] * tLater[2]);
        h.assertTrue(magLater < mag0 * 0.35f && magLater > 0f,
                "Camera feedback decays smoothly in wall-clock seconds");

        float[] left = InkBannerCamera.sampleDecayed(-0.30f, 0.20f, -0.18f, 0.0, true, false);
        float[] right = InkBannerCamera.sampleDecayed(-0.30f, 0.20f, -0.18f, 0.0, false, false);
        h.assertTrue(Math.abs(left[0] - right[0]) < 1e-5f
                        && Math.abs(left[1] + right[1]) < 1e-5f
                        && Math.abs(left[2] + right[2]) < 1e-5f,
                "Camera feedback mirrors yaw/roll cleanly on left main arm");

        float[] reduced = InkBannerCamera.sampleDecayed(-0.30f, 0.20f, -0.18f, 0.0, false, true);
        h.assertTrue(Math.abs(reduced[0]) <= Math.abs(right[0]) * 0.26f,
                "Reduced motion damps camera kick to <= 25%");
    }

    private static void verifyThirdPersonRigAndGrip(ClientAssertions h) {
        // 1. Exact 3D Z-Y-X 12 px waist pivot weld across full kit + sprint + F5 inspect.
        for (Action act : Action.values()) {
            for (double p : new double[]{0.0, 0.25, 0.50, 0.75, 0.99}) {
                var snap = new Snapshot(100.0, act, act == Action.NONE ? -1.0 : p,
                        Action.NONE, 0.0, 1.0, p, act == Action.NONE ? 1.0 : 0.0,
                        12.0f, 0.85f, -1.0, 0.0, 1.0, 0.0);
                var rig = InkHeldView.sampleRig(snap, false);
                verifyWaistWeld(h, rig, "action=" + act + " p=" + p);
                h.assertTrue(rig.wristPitch() > 0.65f,
                        "Banner wristPitch stays strictly positive (never pierces forearm/shoulder) for " + act + " p=" + p);
            }
        }

        // 2. Idle stance: banner stands upright/slightly forward (never horizontal rifle carry, never inverted into shoulder).
        var idleSnap = new Snapshot(20.0, Action.NONE, -1.0, Action.NONE, 0.0, 1.0, 0.0,
                0.0, 0f, 0f, -1.0, 0.0, 1.0, 0.0);
        var idleRig = InkHeldView.sampleRig(idleSnap, false);
        for (boolean left : new boolean[]{false, true}) {
            for (boolean slim : new boolean[]{false, true}) {
                Matrix4f local = InkHeldView.bannerArmLocalMatrix(idleRig, left, slim);
                h.assertTrue(local.determinant() > 0.1f,
                        "TP banner matrix strictly positive determinant (left=" + left + ", slim=" + slim + ")");
                Vector3f grip = local.transformPosition(new Vector3f(0f, 0f, 0f));
                float expectedX = (left ? 1f : -1f) * (slim ? 0.5f : 1.0f) / 16f;
                h.assertTrue(Math.abs(grip.x - expectedX) < 1e-4f,
                        "TP banner grip centred in fist for left=" + left + " slim=" + slim);

                // Compose arm X rotation + banner local transform to verify world-space upright banner axis.
                Matrix4f worldApprox = new Matrix4f().rotateX(idleRig.mainX()).mul(local);
                Vector3f staffDir = worldApprox.transformDirection(new Vector3f(0f, 1f, 0f)).normalize();
                Vector3f faceDir = worldApprox.transformDirection(new Vector3f(0f, 0f, 1f)).normalize();
                // In PlayerModel space: -Y is world UP, -Z is player FORWARD.
                h.assertTrue(staffDir.y < -0.88f && staffDir.z < 0.05f,
                        "Idle TP banner stands upright & slightly forward (staffDir=" + staffDir + ")");
                h.assertTrue(faceDir.z < -0.85f,
                        "Idle TP calligraphy paper front faces forward (faceDir=" + faceDir + ")");
            }
        }

        // 3. Sprint stance: torso leans forward smoothly, arm abducts clear of hip, finial stays elevated above ground.
        var sprintSnap = new Snapshot(40.0, Action.NONE, -1.0, Action.NONE, 0.0, 1.0, 0.0,
                1.0, 18.0f, 1.0f, -1.0, 0.0, 1.0, 0.0);
        var sprintRig = InkHeldView.sampleRig(sprintSnap, false);
        h.assertTrue(sprintRig.bodyPitch() > 0.08f && sprintRig.bodyPitch() < 0.14f && sprintRig.mainY() > 0.25f,
                "TP sprint leans torso forward and abducts main arm clear of body");
        Matrix4f sprintWorld = new Matrix4f().rotateX(sprintRig.mainX())
                .mul(InkHeldView.bannerArmLocalMatrix(sprintRig, false, false));
        Vector3f sprintStaff = sprintWorld.transformDirection(new Vector3f(0f, 1f, 0f)).normalize();
        h.assertTrue(sprintStaff.y < -0.25f && sprintStaff.z < -0.40f,
                "TP sprint carries banner angled forward-upward well clear of floor (staff=" + sprintStaff + ")");

        // 4. F5 third-person inspect performs full 360 axial banner twirl and returns smoothly to base.
        var inspStart = InkHeldView.sampleRig(new Snapshot(10.0, Action.NONE, -1.0, Action.NONE, 0.0, 1.0, 0.0,
                0.0, 0f, 0f, 0.01, 0.0, 1.0, 0.0), false);
        var inspMid = InkHeldView.sampleRig(new Snapshot(40.0, Action.NONE, -1.0, Action.NONE, 0.0, 1.0, 0.0,
                0.0, 0f, 0f, 0.58, 0.0, 1.0, 0.0), false);
        var inspEnd = InkHeldView.sampleRig(new Snapshot(78.0, Action.NONE, -1.0, Action.NONE, 0.0, 1.0, 0.0,
                0.0, 0f, 0f, 0.99, 0.0, 1.0, 0.0), false);
        verifyWaistWeld(h, inspMid, "inspect mid");
        h.assertTrue(inspMid.bannerSpin() > 2.2f && inspEnd.bannerSpin() > 6.1f && inspStart.bannerSpin() < 0.2f,
                "F5 TP inspect executes full 360-degree axial banner twirl");
    }

    private static void verifyWaistWeld(ClientAssertions h, InkHeldView.RigPose rig, String label) {
        Vector3f offset = InkHeldView.waistOriginOffset(rig.bodyYaw(), rig.bodyPitch(), rig.bodyRoll(), 1.0f);
        Quaternionf rot = new Quaternionf().rotateZ(rig.bodyRoll()).rotateY(rig.bodyYaw()).rotateX(rig.bodyPitch());
        Vector3f bottom = rot.transform(new Vector3f(0f, 12.0f, 0f)).add(offset);
        h.assertTrue(bottom.distance(new Vector3f(0f, 12.0f, 0f)) < 1e-4f,
                "Exact 12px waist bottom weld holds for " + label + " (got " + bottom + ")");
    }

    private static void verifyGarbLinkage(ClientAssertions h) {
        for (boolean reduced : new boolean[]{false, true}) {
            for (float sprint : new float[]{0f, 0.5f, 1f}) {
                for (float t = 0f; t < 40f; t += 4f) {
                    float pitch = HeroGarbRenderer.computeXuanchenRobePitch(sprint, 0f, 0f, 0f, 0.5f, t, reduced);
                    h.assertTrue(pitch >= 0.08f && pitch <= 0.95f,
                            "Xuanchen rear robe hem stays strictly rearward >= 0.08 rad (got " + pitch + ")");
                }
            }
        }
        var raSnap = new Snapshot(50.0, Action.RA_WINDUP, 0.65, Action.NONE, 0.0, 1.0, 0.80,
                0.0, 0f, 0f, -1.0, 0.0, 1.0, 0.0);
        var dir = InkBannerPoseTracker.garbDirective(raSnap);
        h.assertTrue(dir.ultIntensity() > 0.70f && dir.arrayIntensity() > 0.70f,
                "R-A channel elevates garb ult/array linkage intensity");
    }
}
