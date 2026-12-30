package com.myriad.client.firstperson.ranged;

import com.myriad.client.ClientAssertions;
import com.myriad.network.payload.LuoxiaBowPosePayload;
import com.myriad.network.payload.LuoxiaBowPosePayload.Phase;
import java.util.UUID;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Quantitative physical-client checks for Luoxia (落霞) first-person bow kinematics,
 * sprint & sprint-to-draw blending, volley hold, directional Slant Step, real-time camera
 * feedback bounds, and third-person 12 px archer skeletal rig & fist-centred carry matrix.
 */
public final class LuoxiaBowMotionChecks {
    private static final UUID ARCHER = new UUID(0x10A1L, 0xCA5EL);

    private LuoxiaBowMotionChecks() {}

    public static void verify(ClientAssertions a) {
        verifySprintAndSprintToDraw(a);
        verifyVolleyHoldAndInstantQ(a);
        verifyDirectionalSlantStep(a);
        verifyCameraBounds(a);
        verifyThirdPersonTrackerAndRig(a);
        System.out.println("[MYRIAD-LUOXIA-BOW-MOTION] PASS: 30/60/120fps sprint/draw/volley/step, camera bounds, TP rig/grip");
    }

    private static void verifySprintAndSprintToDraw(ClientAssertions a) {
        for (int fps : new int[]{30, 60, 120}) {
            double dt = 20.0 / fps;
            var proto = new LuoxiaBowPrototype();
            var idleRight = proto.sample(0.0, false, 0, 0, false, 0f, false, 0, 0, 0, 0);
            float prevY = idleRight.bow().m31();

            // Ramp into sustained sprint for 10 ticks
            double t = 0.0;
            for (int i = 0; i < (int) Math.ceil(10.0 / dt); i++) {
                t += dt;
                var r = proto.sample(t, false, 0, 0, false, 0f, true, t * 0.4, 1.0, 0, 0);
                var l = proto.sample(t, true, 0, 0, false, 0f, true, t * 0.4, 1.0, 0, 0);
                a.assertTrue(r.bow().determinant() > 0f && l.bow().determinant() > 0f,
                        "Sprint bow winding stays positive at fps=" + fps);
                a.assertTrue(r.bow().m32() < -0.50f && l.bow().m32() < -0.50f,
                        "Sprint bow stays clear of near-clip at fps=" + fps);
                // Frame idempotence on same timestamp
                var r2 = proto.sample(t, false, 0, 0, false, 0f, true, t * 0.4, 1.0, 0, 0);
                a.assertTrue(r.bow().equals(r2.bow(), 1e-6f),
                        "Sprint sample must be strictly frame-idempotent at fps=" + fps);
                prevY = r.bow().m31();
            }
            var sprintR = proto.sample(t, false, 0, 0, false, 0f, true, 0, 0, 0, 0);
            var sprintL = proto.sample(t, true, 0, 0, false, 0f, true, 0, 0, 0, 0);
            a.assertTrue(proto.sprintWeight() > 0.90f, "Sustained sprint ramps near 1.0: " + proto.sprintWeight());
            a.assertTrue(sprintR.bow().m31() < idleRight.bow().m31() - 0.06f,
                    "Sprint lowers first-person bow carry visibly relative to idle");
            a.assertTrue(sprintL.bow().getTranslation(new Vector3f())
                            .distance(-sprintR.bow().m30(), sprintR.bow().m31(), sprintR.bow().m32()) < 1e-4f,
                    "Sprint carry mirrors symmetrically across sagittal plane");

            // Smooth sprint-to-draw transition: verify no violent 1-frame teleport jump
            proto.accept(new LuoxiaBowPosePayload(ARCHER, 10, 1, Phase.DRAW, 1f, 11f, 20f, 0, 0, (long) t), t);
            Vector3f lastGrip = sprintR.bow().getTranslation(new Vector3f());
            float maxStepJump = 0f;
            for (int i = 1; i <= (int) Math.ceil(6.0 / dt); i++) {
                t += dt;
                float work = Math.min(20f, 1f + (float) (i * dt * 2.5));
                proto.accept(new LuoxiaBowPosePayload(ARCHER, 10, 1, Phase.DRAW, work, 11f, 20f, 0, 0, (long) t), t);
                var f = proto.sample(t, false, 0, 0, false, 0f, false, 0, 0, 0, 0);
                Vector3f g = f.bow().getTranslation(new Vector3f());
                float jump = g.distance(lastGrip);
                maxStepJump = Math.max(maxStepJump, jump);
                lastGrip = g;
                a.assertTrue(f.bow().determinant() > 0f && g.z < -0.50f,
                        "Sprint-to-draw frame finite & near-clip safe");
            }
            a.assertTrue(maxStepJump < (float) (0.28 * Math.max(1.0, dt * 1.5)),
                    "Sprint-to-draw transition stays smooth without snapping (maxJump=" + maxStepJump + " at fps=" + fps + ")");
            a.assertTrue(Float.isFinite(prevY), "Sprint Y finite");
        }
    }

    private static void verifyVolleyHoldAndInstantQ(ClientAssertions a) {
        // Q Dusk Mark instant release raises cleanly and holds silhouette briefly before settling
        var proto = new LuoxiaBowPrototype();
        var idle = proto.sample(0.0, false, 0, 0, false);
        proto.accept(new LuoxiaBowPosePayload(ARCHER, 20, 2, Phase.RELEASE, 1f, 1f, 1f, 0, 0, 10), 10.0);
        var qEarly = proto.sample(10.6, false, 0, 0, false);
        var qHold = proto.sample(12.0, false, 0, 0, false);
        var qSettled = proto.sample(19.0, false, 0, 0, false);
        a.assertTrue(qEarly.bow().m31() > idle.bow().m31() + 0.16f && qHold.bow().m31() > idle.bow().m31() + 0.16f,
                "Instant Q Dusk Mark lifts clearly and holds crisp flat-shot silhouette on release");
        a.assertTrue(Math.abs(qSettled.bow().m31() - idle.bow().m31()) < 0.04f,
                "Instant Q Dusk Mark settles smoothly back to idle");

        // Sub-tick render partial slightly earlier than packet arrival must never flash back to idle
        proto.reset();
        proto.accept(new LuoxiaBowPosePayload(ARCHER, 25, 1, Phase.DRAW, 10f, 11f, 20f, 0, 0, 50), 50.95);
        var slightEarlier = proto.sample(50.50, false, 0, 0, false);
        a.assertTrue(slightEarlier.loaded() && slightEarlier.arrows() == 1,
                "Sampling within sub-tick partial offset of packet arrival never flashes back to idle");

        // E-A Feather Burst (skill=4) & R-A Thousand Feathers (skill=6) hold volley stance between rounds
        for (int skill : new int[]{4, 6}) {
            proto.reset();
            proto.accept(new LuoxiaBowPosePayload(ARCHER, 30 + skill, skill, Phase.RELEASE, 1f, 1f, 1f, 0, 0, 20), 20.0);
            var betweenShots = proto.sample(24.0, false, 0, 0, false);
            a.assertTrue(betweenShots.bow().m31() > idle.bow().m31() + 0.16f,
                    "Volley skill " + skill + " keeps bow raised between shot 1 and shot 2");
            proto.accept(new LuoxiaBowPosePayload(ARCHER, 30 + skill, skill, Phase.RELEASE, 3f, 1f, 1f, 0, 0, 30), 30.0);
            var afterFinal = proto.sample(39.0, false, 0, 0, false);
            a.assertTrue(Math.abs(afterFinal.bow().m31() - idle.bow().m31()) < 0.04f,
                    "Volley skill " + skill + " lowers smoothly after final 3rd shot");
        }
    }

    private static void verifyDirectionalSlantStep(ClientAssertions a) {
        var proto = new LuoxiaBowPrototype();
        proto.accept(new LuoxiaBowPosePayload(ARCHER, 40, 1, Phase.DRAW, 10f, 11f, 20f, 0, 0, 1), 1.0);
        proto.accept(new LuoxiaBowPosePayload(ARCHER, 41, 3, Phase.STEP, 0f, 1f, 1f, 90f, 0, 4), 4.0);
        var leftSlide = proto.sample(6.5, false, 0, 0, true, 90f, false, 0, 0, 0, 0);
        var rightSlide = proto.sample(6.5, false, 0, 0, true, -90f, false, 0, 0, 0, 0);
        a.assertTrue(leftSlide.loaded() && rightSlide.loaded(),
                "Directional Slant Step preserves loaded arrow");
        a.assertTrue(leftSlide.bow().m30() > rightSlide.bow().m30() + 0.04f,
                "Opposite lateral Slant Step directions bank bow laterally in opposite directions");
        a.assertTrue(leftSlide.roll() > rightSlide.roll() + 8.0f,
                "Opposite lateral Slant Step directions cant bow in opposite directions");
    }

    private static void verifyCameraBounds(ClientAssertions a) {
        LuoxiaBowCamera.reset();
        for (int skill : new int[]{-1, 0, 1, 2, 4, 5, 6, 7}) {
            LuoxiaBowCamera.onRelease(skill, true, false);
            a.assertTrue(Math.abs(LuoxiaBowCamera.currentPitchDeg()) <= LuoxiaBowCamera.MAX_DEGREES + 1e-4f
                            && Math.abs(LuoxiaBowCamera.currentRollDeg()) <= LuoxiaBowCamera.MAX_DEGREES + 1e-4f,
                    "Camera feedback strictly bounded within MAX_DEGREES for skill=" + skill);
        }
        LuoxiaBowCamera.onStep(90f);
        a.assertTrue(Math.abs(LuoxiaBowCamera.currentRollDeg()) <= LuoxiaBowCamera.MAX_DEGREES + 1e-4f,
                "Slant Step camera banking bounded within MAX_DEGREES");
        LuoxiaBowCamera.reset();
        a.assertTrue(LuoxiaBowCamera.currentPitchDeg() == 0f && LuoxiaBowCamera.currentRollDeg() == 0f,
                "Camera reset zeroes pitch and roll");
    }

    private static void verifyThirdPersonTrackerAndRig(ClientAssertions a) {
        // 1. Verify smooth release-to-idle decay (no 1-frame snap when LuoxiaPoseClient.pose returns null)
        Object state = LuoxiaBowPoseTracker.newPureState();
        var drawCue = new LuoxiaBowPosePayload(ARCHER, 50, 1, Phase.DRAW, 20f, 11f, 20f, 0, 0, 10,
                LuoxiaBowPosePayload.FLAG_SWEET_SPOT);
        LuoxiaBowPoseTracker.Snapshot prev = null;
        for (int i = 0; i <= 12; i++) {
            prev = LuoxiaBowPoseTracker.samplePure(state, 10.0 + i * 0.5, 0f, 0f, false,
                    drawCue, false, 0f, 0f, true, 0f);
        }
        a.assertTrue(prev.aimWeight() > 0.90f && prev.drawLevel() > 0.90f && prev.sweetWeight() > 0.80f,
                "Full draw ramps aim, drawLevel, and sweetWeight cleanly");

        // Fire release then drop cue to null after 4 ticks -> aimWeight must decay smoothly, never jump to 0
        var relCue = new LuoxiaBowPosePayload(ARCHER, 50, 1, Phase.RELEASE, 1f, 1f, 1f, 0, 0, 17);
        LuoxiaBowPoseTracker.samplePure(state, 17.0, 0f, 0f, false, relCue, false, 0f, 1f, false, 0f);
        var atDrop = LuoxiaBowPoseTracker.samplePure(state, 21.5, 0f, 0f, false, null, false, 0f, 0f, false, 0f);
        LuoxiaBowPoseTracker.Snapshot midDecay = atDrop;
        for (int i = 1; i <= 9; i++) {
            midDecay = LuoxiaBowPoseTracker.samplePure(state, 21.5 + i * 0.5, 0f, 0f, false, null, false, 0f, 0f, false, 0f);
        }
        LuoxiaBowPoseTracker.Snapshot settled = midDecay;
        for (int i = 1; i <= 40; i++) {
            settled = LuoxiaBowPoseTracker.samplePure(state, 26.0 + i * 0.5, 0f, 0f, false, null, false, 0f, 0f, false, 0f);
        }
        a.assertTrue(atDrop.aimWeight() > 0.80f && midDecay.aimWeight() > 0.15f && midDecay.aimWeight() < atDrop.aimWeight(),
                "Third-person aimWeight decays smoothly after release without snapping to vanilla idle");
        a.assertTrue(settled.aimWeight() < 0.05f, "Third-person aimWeight settles back to idle");

        // 2. Verify third-person skeletal rig across idle, sprint, draw, step, inspect
        var idleRig = LuoxiaBowHeldView.sampleRig(settled, 0f, 0f, false);
        var sprintSnap = LuoxiaBowPoseTracker.samplePure(LuoxiaBowPoseTracker.newPureState(), 100.0,
                5f, 1f, true, null, false, 0f, 0f, false, 0f);
        Object sprState = LuoxiaBowPoseTracker.newPureState();
        for (int i = 0; i <= 20; i++) {
            sprintSnap = LuoxiaBowPoseTracker.samplePure(sprState, 100.0 + i * 0.5, i * 0.5f, 1f, true,
                    null, false, 0f, 0f, false, 0f);
        }
        var sprintRig = LuoxiaBowHeldView.sampleRig(sprintSnap, 0f, 0f, false);
        var aimRig = LuoxiaBowHeldView.sampleRig(prev, 0f, 0f, false);
        a.assertTrue(sprintRig.bodyPitch() > idleRig.bodyPitch() + 0.05f && sprintRig.bodyPitch() < 0.15f,
                "Third-person sprint leans forward cleanly");
        a.assertTrue(aimRig.bodyYaw() < -0.32f && aimRig.bodyYaw() > -0.56f && aimRig.mainX() < -1.35f,
                "Third-person full draw enters balanced side-stance without over-twisting waist");

        // Exact 3D Z-Y-X waist welding: torso bottom (0, 12, 0) stays locked to hip center (0, 12, 0)
        for (var rig : new LuoxiaBowHeldView.RigPose[]{idleRig, sprintRig, aimRig}) {
            Vector3f origin = LuoxiaBowHeldView.waistOriginOffset(rig.bodyYaw(), rig.bodyPitch(), rig.bodyRoll(), 1.0f);
            org.joml.Quaternionf rot = new org.joml.Quaternionf()
                    .rotateZ(rig.bodyRoll()).rotateY(rig.bodyYaw()).rotateX(rig.bodyPitch());
            Vector3f weldedHip = new Vector3f(0f, 12.0f, 0f).rotate(rot).add(origin);
            a.assertTrue(weldedHip.distance(0f, 12.0f, 0f) < 1e-4f,
                    "Torso bottom remains welded to hip center under combined yaw/pitch/roll: " + weldedHip);
        }

        // 3. Verify fist-centred bow carry matrix: positive determinant, upper limb stays forward of arm (z < -0.15)
        //    so it never clips back into the elbow/upper arm in idle or sprint, on both Wide & Slim skins and L/R hands.
        for (boolean left : new boolean[]{false, true}) {
            for (boolean slim : new boolean[]{false, true}) {
                for (var rig : new LuoxiaBowHeldView.RigPose[]{idleRig, sprintRig}) {
                    Matrix4f m = LuoxiaBowHeldView.bowArmLocalMatrix(rig, left, slim);
                    a.assertTrue(m.determinant() > 0f, "TP carry matrix keeps positive winding");
                    Vector3f upperLimb = m.transformPosition(new Vector3f(0.4238f, 0.8538f, 0f));
                    Vector3f lowerLimb = m.transformPosition(new Vector3f(0.4238f, -0.8538f, 0f));
                    a.assertTrue(Float.isFinite(upperLimb.x) && Float.isFinite(lowerLimb.z),
                            "TP bow limb tips finite");
                    // Upper limb must project clearly forward (-Z) of the arm centerline (z = 0) to clear the wrist/elbow!
                    a.assertTrue(upperLimb.z < -0.25f,
                            "TP carry upper bow limb clears arm forward cleanly (z=" + upperLimb.z + ", left=" + left + ", slim=" + slim + ")");
                }
            }
        }
    }
}
