package com.myriad.client.firstperson.ranged;

import com.myriad.character.skills.yike.YikeWeaponAnimation;
import com.myriad.client.ClientAssertions;
import com.myriad.client.firstperson.ranged.YikeCannonHeldView.RigPose;
import com.myriad.client.firstperson.ranged.YikeCannonPoseTracker.Entry;
import com.myriad.client.firstperson.ranged.YikeCannonPoseTracker.Snapshot;
import com.myriad.client.render.HeroGarbMotion;
import com.myriad.client.render.HeroGarbRenderer;
import com.myriad.network.payload.WeaponPosePayload.Move;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Pure-math quantitative verification for Yike (虹轨·伊珂 / 虹烈 {@code hong_lie}) across
 * 30/60/120 fps: first-person sprint low-carry & sagittal mirroring, smooth monotonic pose
 * tracking & post-shot settle, real-time decaying world camera bounds, exact 3D Z-Y-X 12 px
 * waist weld, third-person forward-cant cannon clearance (no 180-deg forearm clipping),
 * and phase-locked photonic garb quads.
 */
public final class YikeCannonMotionChecks {
    private YikeCannonMotionChecks() {}

    public static void verify(ClientAssertions h) {
        verifyFirstPersonSprintAndMirror(h);
        verifyPoseTrackerSmoothness(h);
        verifyCameraFeedbackBounds(h);
        verifyThirdPersonRigAndClearance(h);
        verifyWaistWeld(h);
        verifyPhaseLockedGarb(h);
        System.out.println("[MYRIAD-YIKE-CANNON-MOTION] PASS");
    }

    private static void verifyFirstPersonSprintAndMirror(ClientAssertions h) {
        var idleR = YikeWeaponView.sprintMatrix(0f, 0f, false, false);
        var sprintR = YikeWeaponView.sprintMatrix(1f, 3.0f, false, false);
        Vector3f idlePalm = idleR.transformPosition(new Vector3f());
        Vector3f sprintPalm = sprintR.transformPosition(new Vector3f());
        h.assertTrue(sprintPalm.y < idlePalm.y - 0.08f,
                "First-person sprint lowers Hong Lie into a low-carry pose");

        for (int fps : new int[]{30, 60, 120}) {
            int steps = Math.max(8, fps / 4);
            for (int i = 0; i <= steps; i++) {
                float u = (float) i / steps;
                float walkPos = u * 12f;
                Matrix4f right = YikeWeaponView.sprintMatrix(u, walkPos, false, false);
                Matrix4f left = YikeWeaponView.sprintMatrix(u, walkPos, true, false);

                h.assertTrue(isFinite(right) && isFinite(left),
                        "Sprint matrices stay finite at fps=" + fps);
                h.assertTrue(right.determinant() > 0.5f && left.determinant() > 0.5f,
                        "Sprint matrices preserve positive determinant (no inside-out culling)");
                h.assertTrue(right.equals(YikeWeaponView.sprintMatrix(u, walkPos, false, false), 1e-6f),
                        "Sprint matrix is single-frame idempotent");

                Vector3f rg = right.transformPosition(new Vector3f());
                Vector3f lg = left.transformPosition(new Vector3f());
                h.assertTrue(Math.abs(rg.x + lg.x) < 1e-4f && Math.abs(rg.y - lg.y) < 1e-4f
                        && Math.abs(rg.z - lg.z) < 1e-4f,
                        "Sprint palm mirrors sagittally across L/R hands at fps=" + fps);

                Vector3f rm = right.transformPosition(new Vector3f(0f, (float) YikeWeaponAnimation.MUZZLE_LOCAL_Y, 0f));
                Vector3f lm = left.transformPosition(new Vector3f(0f, (float) YikeWeaponAnimation.MUZZLE_LOCAL_Y, 0f));
                h.assertTrue(Math.abs(rm.x + lm.x) < 1e-4f && Math.abs(rm.y - lm.y) < 1e-4f
                        && Math.abs(rm.z - lm.z) < 1e-4f,
                        "Sprint muzzle mirrors sagittally across L/R hands at fps=" + fps);

                h.assertTrue(rg.z < -0.50f && rm.z < -1.0f,
                        "Sprint cannon stays clear of near clip plane at fps=" + fps + " rg.z=" + rg.z + " rm.z=" + rm.z);
                float sx = rm.x / (-rm.z);
                float sy = rm.y / (-rm.z);
                h.assertTrue(sx >= 0.08f && sy <= -0.05f,
                        "Sprint muzzle stays clear of crosshair (sx=" + sx + ", sy=" + sy + ")");
            }
        }
    }

    private static void verifyPoseTrackerSmoothness(ClientAssertions h) {
        Entry entry = new Entry();
        Vec3 fwd = new Vec3(0, 0, 1);

        // Ramp into sprint smoothly.
        Snapshot s0 = entry.sample(0.0, 0, -1, 0f, false, false,
                Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, 0f, 0f, 0f,
                YikeWeaponAnimation.CLOSED, fwd, false, false);
        h.assertTrue(s0.sprintWeight() == 0f, "Idle starts with zero sprintWeight");

        Snapshot sMid = s0;
        for (int i = 1; i <= 10; i++) {
            sMid = entry.sample(i * 0.5, 0, -1, 0f, false, true,
                    Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, 0f, i * 0.4f, 0.8f,
                    YikeWeaponAnimation.CLOSED, fwd, false, false);
        }
        h.assertTrue(sMid.sprintWeight() > 0.70f, "Continuous sprint smoothly ramps sprintWeight");

        // Same-timestamp query must be strictly idempotent.
        Snapshot sSame = entry.sample(5.0, 0, -1, 0f, false, true,
                Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, 0f, 4.0f, 0.8f,
                YikeWeaponAnimation.CLOSED, fwd, false, false);
        h.assertTrue(sSame.sprintWeight() == sMid.sprintWeight(),
                "PoseTracker sample is single-frame idempotent");

        // Trigger heavy fire while sprinting -> sprint drops smoothly, aim & recoil engage cleanly.
        entry.acceptMove(Move.HEAVY_FIRE, 6L, 9, 6.0, false, false);
        Snapshot shot = entry.sample(6.5, 0, -1, 0f, false, false,
                Double.POSITIVE_INFINITY, 0.5, 0f, 4.0f, 0.2f,
                YikeWeaponAnimation.CLOSED, fwd, false, false);
        h.assertTrue(shot.recoilWeight() > 0.5f && shot.recoilPower() > 0.9f && shot.aimWeight() > 0.25f,
                "HEAVY_FIRE triggers strong recoil and combat aim hold");

        // Step incrementally forward -> aim & recoil settle smoothly back to idle without abrupt snap.
        Snapshot settled = shot;
        for (int i = 1; i <= 50; i++) {
            settled = entry.sample(6.5 + i * 0.5, 0, -1, 0f, false, false,
                    Double.POSITIVE_INFINITY, 0.5 + i * 0.5, 0f, 4.0f, 0f,
                    YikeWeaponAnimation.CLOSED, fwd, false, false);
        }
        h.assertTrue(settled.aimWeight() < 0.05f && settled.recoilWeight() < 0.02f,
                "Post-shot aimWeight and recoilWeight settle smoothly back to idle");
    }

    private static void verifyCameraFeedbackBounds(ClientAssertions h) {
        YikeCannonCamera.reset();
        for (int i = 0; i < 6; i++) {
            YikeCannonCamera.onMove(Move.HEAVY_FIRE, false);
        }
        h.assertTrue(Math.abs(YikeCannonCamera.currentPitchDeg()) <= YikeCannonCamera.MAX_DEGREES + 1e-5f
                && Math.abs(YikeCannonCamera.currentRollDeg()) <= YikeCannonCamera.MAX_DEGREES + 1e-5f,
                "Repeated heavy impulses remain bounded within <= 0.70 deg");
        YikeCannonCamera.reset();
        h.assertTrue(YikeCannonCamera.currentPitchDeg() == 0f && YikeCannonCamera.currentRollDeg() == 0f,
                "Camera reset immediately clears residual pitch/roll");
    }

    private static void verifyThirdPersonRigAndClearance(ClientAssertions h) {
        Entry entry = new Entry();
        Vec3 fwd = new Vec3(0, 0, 1);

        Snapshot idle = entry.sample(10.0, 0, -1, 0f, false, false,
                Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, 0f, 0f, 0f,
                YikeWeaponAnimation.CLOSED, fwd, false, false);
        RigPose idleRig = YikeCannonHeldView.sampleRig(idle, 0f, 0f, false);

        // Verify barrel extends forward (-Z in arm space) and clears forearm on both Wide & Slim skins.
        for (boolean left : new boolean[]{false, true}) {
            for (boolean slim : new boolean[]{false, true}) {
                Matrix4f local = YikeCannonHeldView.cannonArmLocalMatrix(idleRig, left, slim);
                Vector3f grip = local.transformPosition(new Vector3f(0f, 0f, 0f));
                Vector3f muzzle = local.transformPosition(new Vector3f(0f, (float) YikeWeaponAnimation.MUZZLE_LOCAL_Y, 0f));
                Vector3f breech = local.transformPosition(new Vector3f(0f, -6.10f / 16f, 0f));

                h.assertTrue(muzzle.z < grip.z - 0.55f,
                        "Idle barrel projects cleanly forward clear of forearm (left=" + left + ", slim=" + slim
                                + ", muzzle.z=" + muzzle.z + ", grip.z=" + grip.z + ")");
                h.assertTrue(muzzle.y > 0.45f && breech.y < grip.y + 0.15f,
                        "Barrel does not flip 180 deg up through the upper arm/shoulder");

                // Aiming centres the grip inside the fist palm (gripZ near 0) instead of riding on top of the wrist.
                Matrix4f aimLocal = YikeCannonHeldView.cannonArmLocalMatrix(idleRig, 1.0f, left, slim);
                Vector3f aimGrip = aimLocal.transformPosition(new Vector3f(0f, 0f, 0f));
                h.assertTrue(Math.abs(aimGrip.z) <= 0.02f,
                        "Aiming centres Hong Lie grip inside the fist palm (aimGrip.z=" + aimGrip.z + ")");
            }
        }

        // Fixed Artillery vs. R-A Heavy Charge vs. R-B Beam differentiation
        Entry eFixed = new Entry();
        Snapshot fixedSnap = eFixed.sample(20.0, 1, -1, 0f, true, false,
                Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, 0f, 0f, 0f,
                YikeWeaponAnimation.target(new YikeWeaponAnimation.Snapshot(1, -1, 0, 20)), fwd, false, false);
        RigPose fixedRig = YikeCannonHeldView.sampleRig(fixedSnap, 0f, 0f, false);
        h.assertTrue(fixedRig.offY() > 0.50f && fixedRig.offX() < -1.10f && fixedRig.stride() > 0.45f,
                "E-A Fixed Artillery adopts two-handed forward brace and wide planted stance");

        Entry eHeavy = new Entry();
        Snapshot heavySnap = eHeavy.sample(20.0, 0, 6, 0.9f, false, false,
                Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, 0f, 0f, 0f,
                YikeWeaponAnimation.CLOSED, fwd, false, false);
        RigPose heavyRig = YikeCannonHeldView.sampleRig(heavySnap, 0f, 0f, false);
        h.assertTrue(heavyRig.mainX() < fixedRig.mainX() - 0.20f,
                "R-A Distant Bombardment elevates cannon barrel significantly higher than horizontal aim");

        // Third-person inspect lifts and showcases the cannon cleanly
        Entry eInspect = new Entry();
        Snapshot inspectSnap = eInspect.sample(20.0, 0, -1, 0f, false, false,
                Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, 0.48f, 0f, 0f,
                YikeWeaponAnimation.CLOSED, fwd, false, false);
        RigPose inspectRig = YikeCannonHeldView.sampleRig(inspectSnap, 0f, 0f, false);
        h.assertTrue(inspectRig.mainX() < idleRig.mainX() - 0.50f && inspectRig.offX() < idleRig.offX() - 0.50f,
                "Third-person inspect raises cannon and offhand into inspection showcase");
    }

    private static void verifyWaistWeld(ClientAssertions h) {
        float[][] angles = {
                {-0.36f, 0.16f, 0.04f},
                {0.34f, -0.14f, -0.05f},
                {-0.24f, 0.26f, -0.03f},
                {0.0f, 0.0f, 0.0f}
        };
        for (float[] a : angles) {
            float yaw = a[0], pitch = a[1], roll = a[2];
            Vector3f origin = YikeCannonHeldView.waistOriginOffset(yaw, pitch, roll, 1.0f);
            Quaternionf rot = new Quaternionf().rotateZ(roll).rotateY(yaw).rotateX(pitch);
            Vector3f weldedHip = new Vector3f(0f, 12f, 0f).rotate(rot).add(origin);
            h.assertTrue(weldedHip.distance(0f, 12f, 0f) < 1e-4f,
                    "3D Z-Y-X waist compensation welds torso base exactly to hip centre (0,12,0)");
        }
    }

    private static void verifyPhaseLockedGarb(ClientAssertions h) {
        var frame = HeroGarbMotion.Frame.sample(42.5f, 0.2f, 0f, 0f, 0f, 0f, 0f, 0f, 0f);
        var q1 = HeroGarbRenderer.yikeDynamicQuads(frame, 3, 2, 2, false, true, 0.36f, 1.25f, false);
        var q2 = HeroGarbRenderer.yikeDynamicQuads(frame, 3, 2, 2, false, true, 0.36f, 2.75f, false);
        h.assertTrue(!q1.isEmpty() && q1.size() == q2.size(),
                "Phase-locked yikeDynamicQuads overload produces consistent geometry");
        h.assertTrue(!q1.get(6).a().equals(q2.get(6).a()),
                "Phase-locked prism triangle follows monotonic prismOrbitPhase");
    }

    private static boolean isFinite(Matrix4f m) {
        float[] vals = new float[16];
        m.get(vals);
        for (float v : vals) {
            if (!Float.isFinite(v)) return false;
        }
        return true;
    }
}
