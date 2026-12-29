package com.myriad.client.firstperson.dagger;

import com.myriad.client.ClientAssertions;
import com.myriad.client.firstperson.dagger.ShadowDaggerHeldView.RigPose;
import com.myriad.client.firstperson.dagger.ShadowDaggerKinematics.CameraFeedback;
import com.myriad.client.firstperson.dagger.ShadowDaggerKinematics.Pose;
import com.myriad.client.firstperson.dagger.ShadowDaggerPoseTracker.Action;
import com.myriad.client.firstperson.dagger.ShadowDaggerPoseTracker.GarbDirective;
import com.myriad.client.firstperson.dagger.ShadowDaggerPoseTracker.Snapshot;
import com.myriad.client.firstperson.dagger.ShadowDaggerPoseTracker.Track;
import com.myriad.client.render.HeroGarbMotion;
import com.myriad.client.render.HeroGarbRenderer;
import com.myriad.network.payload.NightSkillViewPayload;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Quantitative 30/60/120 fps ADR 0009 contract & third-person skeletal rig checks for Yingxiao
 * (影刹·夜影, {@code yingxiao_shadow_dagger}).
 */
public final class ShadowDaggerMotionChecks {
    private static final Vector3f[] CHECK_POINTS = {
            ShadowDaggerKinematics.POMMEL_LOCAL,
            ShadowDaggerKinematics.GUARD_LOCAL,
            ShadowDaggerKinematics.MID_BLADE_LOCAL,
            ShadowDaggerKinematics.TIP_LOCAL
    };

    private ShadowDaggerMotionChecks() {}

    public static void verify(ClientAssertions a) {
        verifyIdleAndSprintEnvelope(a);
        verifyAllActionsMultiFps(a);
        verifyInspectContract(a);
        verifyHitStopAndStaleFence(a);
        verifyDrawEquipSuppression(a);
        verifySprintToAttackContinuity(a);
        verifySkillCueAndCancelContract(a);
        verifyThirdPersonRigAndFistGrip(a);
        verifyGarbLinkage(a);
    }

    private static void verifyIdleAndSprintEnvelope(ClientAssertions a) {
        var track = new Track();
        track.updateLocomotion(10.0, false, 0f, 0f);
        Snapshot idleSnap = track.sample(10.0);
        Pose idlePose = ShadowDaggerKinematics.samplePose(idleSnap, 10.0, true);

        // 854x480, 70 deg vertical FOV: verify idle dagger clears centre crosshair & hotbar
        double focal = 240.0 / Math.tan(Math.toRadians(35.0));
        for (boolean left : new boolean[]{false, true}) {
            Matrix4f m = ShadowDaggerKinematics.modelMatrix(idlePose, left, 0f);
            a.assertTrue(m.determinant() > 0f, "Idle dagger matrix has positive determinant");
            for (Vector3f local : CHECK_POINTS) {
                Vector3f p = m.transformPosition(new Vector3f(local));
                a.assertTrue(p.isFinite() && p.z < -0.18f, "Idle dagger clears near clip plane");
                double sx = focal * p.x / -p.z;
                double sy = 240.0 - focal * p.y / -p.z;
                a.assertTrue(Math.hypot(sx, sy - 240.0) > 28.0, "Idle dagger never occludes centre crosshair");
            }
        }

        // Advance into sprint and confirm distinct assassin sprint silhouette
        for (int i = 1; i <= 20; i++) {
            track.updateLocomotion(10.0 + i * 0.5, true, i * 0.6f, 0.9f);
        }
        Snapshot sprintSnap = track.sample(20.0);
        a.assertTrue(sprintSnap.sprintWeight() > 0.85, "Sprint weight converges cleanly");
        Pose sprintPose = ShadowDaggerKinematics.samplePose(sprintSnap, 20.0, true);
        a.assertTrue(idlePose.pos().distance(sprintPose.pos()) > 0.12f,
                "Sprint pose visibly shifts grip relative to idle");
        a.assertTrue(idlePose.shaft().dot(sprintPose.shaft()) < 0.72f,
                "Sprint clearly pitches blade axis down into stealth crouch compared to idle");
    }

    private static void verifyAllActionsMultiFps(ClientAssertions a) {
        Action[] actions = {
                Action.BASIC_1, Action.BASIC_2, Action.BASIC_3,
                Action.Q_THROW, Action.W_VANISH,
                Action.EA_DASH, Action.EB_DASH, Action.EB_RECAST,
                Action.RA_READY, Action.RA_STRIKE, Action.RB_SPIN
        };
        for (Action act : actions) {
            for (int fps : new int[]{30, 60, 120}) {
                int samples = Math.max(12, fps / 2);
                for (int i = 0; i <= samples; i++) {
                    double prog = (double) i / samples;
                    double t = 100.0 + prog * 12.0;
                    Snapshot snap = new Snapshot(act, prog, Action.IDLE, 0.0, 1.0,
                            0.0, 0.0, 0.0, 0.0, t, 0f, 0f, 2, true, false, false, true);
                    Pose p1 = ShadowDaggerKinematics.samplePose(snap, t, false);
                    Pose p2 = ShadowDaggerKinematics.samplePose(snap, t, false);
                    a.assertTrue(p1.pos().distance(p2.pos()) < 1e-6f
                                    && p1.shaft().distance(p2.shaft()) < 1e-6f,
                            "Single-frame sampling is idempotent for " + act + " @ " + fps + "fps");

                    Matrix4f mRight = ShadowDaggerKinematics.modelMatrix(p1, false, 0f);
                    Matrix4f mLeft = ShadowDaggerKinematics.modelMatrix(p1, true, 0f);
                    a.assertTrue(mRight.determinant() > 0f && mLeft.determinant() > 0f,
                            "Positive determinant for both hands on " + act);

                    // Exact sagittal mirror of grip & blade shaft axis
                    Vector3f rGrip = mRight.transformPosition(new Vector3f());
                    Vector3f lGrip = mLeft.transformPosition(new Vector3f());
                    a.assertTrue(Math.abs(rGrip.x + lGrip.x) < 1e-5f
                                    && Math.abs(rGrip.y - lGrip.y) < 1e-5f
                                    && Math.abs(rGrip.z - lGrip.z) < 1e-5f,
                            "Sagittal grip mirror for " + act);

                    Vector3f rAxis = mRight.transformPosition(new Vector3f(0f, 0.55f, 0f));
                    Vector3f lAxis = mLeft.transformPosition(new Vector3f(0f, 0.55f, 0f));
                    a.assertTrue(Math.abs(rAxis.x + lAxis.x) < 1e-5f
                                    && Math.abs(rAxis.y - lAxis.y) < 1e-5f
                                    && Math.abs(rAxis.z - lAxis.z) < 1e-5f,
                            "Sagittal shaft mirror for " + act);

                    // Near-clip safety across all blade keypoints
                    for (Vector3f local : CHECK_POINTS) {
                        Vector3f pt = mRight.transformPosition(new Vector3f(local));
                        a.assertTrue(pt.isFinite() && pt.z < -0.18f,
                                "Near-clip safety for " + act + " at p=" + prog + " z=" + pt.z);
                    }

                    // Camera feedback strictly capped <= 0.68 deg and zeroed in reducedMotion
                    CameraFeedback fb = ShadowDaggerKinematics.cameraFeedback(snap, false, false);
                    a.assertTrue(Math.abs(fb.pitchDeg()) <= 0.681f
                                    && Math.abs(fb.yawDeg()) <= 0.681f
                                    && Math.abs(fb.rollDeg()) <= 0.681f,
                            "Camera feedback bounded <= 0.68 deg for " + act);
                    CameraFeedback fbRed = ShadowDaggerKinematics.cameraFeedback(snap, false, true);
                    a.assertTrue(fbRed.pitchDeg() == 0f && fbRed.yawDeg() == 0f && fbRed.rollDeg() == 0f,
                            "Reduced motion zeroes camera feedback");
                }
            }
        }
    }

    private static void verifyInspectContract(ClientAssertions a) {
        var track = new Track();
        track.setMechanismState(2, true, false, false, true);
        a.assertTrue(track.triggerInspect(200.0), "Inspect starts cleanly from idle");
        a.assertTrue(!track.triggerInspect(205.0), "Duplicate inspect ignored while active");

        Pose startPose = ShadowDaggerKinematics.samplePose(track.sample(200.0), 200.0, true);
        Pose midPose = ShadowDaggerKinematics.samplePose(track.sample(200.0 + ShadowDaggerPoseTracker.INSPECT_TICKS * 0.50),
                200.0 + ShadowDaggerPoseTracker.INSPECT_TICKS * 0.50, true);
        a.assertTrue(startPose.shaft().dot(midPose.shaft()) < -0.25f,
                "Inspect flips curved dagger cleanly from reverse grip into forward display");
        a.assertTrue(midPose.sheen() > startPose.sheen() + 0.30f,
                "Inspect boosts mechanism-linked shadow sheen during showcase");

        // Attack interrupts inspect smoothly without jump
        Pose beforeAttack = ShadowDaggerKinematics.samplePose(track.sample(220.0), 220.0, true);
        track.triggerBasic(220.0, 220L);
        Pose atAttack = ShadowDaggerKinematics.samplePose(track.sample(220.0), 220.0, true);
        a.assertTrue(track.activeAction(220.0) == Action.BASIC_1, "Attack interrupts inspect into BASIC_1");
        a.assertTrue(beforeAttack.pos().distance(atAttack.pos()) < 1e-4f,
                "Attack interrupts inspect continuously from current pose");

        // Sprint cancel blends smoothly back to idle
        track.reset();
        a.assertTrue(track.triggerInspect(300.0), "Inspect restarts after reset");
        Pose beforeCancel = ShadowDaggerKinematics.samplePose(track.sample(324.0), 324.0, true);
        track.cancelInspect(324.0);
        Pose atCancel = ShadowDaggerKinematics.samplePose(track.sample(324.0), 324.0, true);
        a.assertTrue(beforeCancel.pos().distance(atCancel.pos()) < 1e-4f,
                "Cancelled inspect holds pose continuously on cancel tick");
        a.assertTrue(!track.sample(330.0).active(), "Cancelled inspect settles cleanly to idle");
    }

    private static void verifyHitStopAndStaleFence(ClientAssertions a) {
        var track = new Track();
        a.assertTrue(ShadowDaggerPoseTracker.HIT_STOP_TICKS * 50.0 <= 150.0,
                "Hit-stop strictly within 150 ms budget");

        track.triggerBasic(50.0, 50L);
        // Authoritative hit arrives inside BASIC_1 contact window
        a.assertTrue(track.receiveBasicContact(52.0, 52L), "In-window contact receipt accepted");
        Snapshot duringStop = track.sample(52.4);
        a.assertTrue(duringStop.hitStopRemaining() > 0.3, "Hit-stop active immediately after receipt");
        a.assertTrue(duringStop.contactShock() > 0.1, "Real-time contact shock active after receipt");

        // Duplicate/older stamp rejected
        a.assertTrue(!track.receiveBasicContact(52.5, 52L), "Duplicate stamp rejected by fence");
        a.assertTrue(!track.receiveBasicContact(52.6, 51L), "Older stamp rejected by fence");

        // Advance into next combo stroke; late receipt from prior stroke cannot stall new stroke
        track.triggerBasic(60.0, 60L);
        a.assertTrue(track.activeAction(60.5) == Action.BASIC_2, "Second stroke advances to BASIC_2");
        a.assertTrue(!track.receiveBasicContact(61.5, 52L), "Stale receipt from previous swing rejected");
        a.assertTrue(track.sample(61.6).hitStopRemaining() == 0.0, "New swing unaffected by stale receipt");

        // Early receipt before contact window opens is stashed and engages once window opens
        a.assertTrue(track.receiveBasicContact(60.2, 61L), "Early receipt stashed for current stroke");
        a.assertTrue(track.sample(60.3).hitStopRemaining() == 0.0, "Early stashed receipt waits for contact window");
        double openTick = 60.0 + 0.20 * ShadowDaggerPoseTracker.BASIC_2_TICKS;
        a.assertTrue(track.sample(openTick + 0.2).hitStopRemaining() > 0.3,
                "Stashed receipt fires cleanly once contact window opens");
    }

    private static void verifyDrawEquipSuppression(ClientAssertions a) {
        // Active move locks draw lift to 0 (immune to VanillaMeleeAttack equipProgress reset)
        a.assertTrue(ShadowDaggerView.computeDrawEquip(101.0, 100.0, true) == 0f,
                "Active swing suppresses draw lift completely");
        // Genuine slot switch decays monotonically over DRAW_LIFT_TICKS
        float early = ShadowDaggerView.computeDrawEquip(100.5, 100.0, false);
        float mid = ShadowDaggerView.computeDrawEquip(102.0, 100.0, false);
        float done = ShadowDaggerView.computeDrawEquip(105.0, 100.0, false);
        a.assertTrue(early > mid && mid > 0f && done == 0f,
                "One-shot draw lift decays smoothly over DRAW_LIFT_TICKS");
    }

    private static void verifySprintToAttackContinuity(ClientAssertions a) {
        var track = new Track();
        for (int i = 0; i < 16; i++) {
            track.updateLocomotion(10.0 + i * 0.5, true, i * 0.5f, 0.9f);
        }
        Pose before = ShadowDaggerKinematics.samplePose(track.sample(18.0), 18.0, true);
        track.triggerBasic(18.0, 18L);
        Pose atStart = ShadowDaggerKinematics.samplePose(track.sample(18.0), 18.0, true);
        Pose step1 = ShadowDaggerKinematics.samplePose(track.sample(18.2), 18.2, true);
        a.assertTrue(before.pos().distance(atStart.pos()) < 0.03f,
                "Sprint-to-attack transition starts smoothly from sprint pose");
        a.assertTrue(atStart.pos().distance(step1.pos()) < 0.14f,
                "Sprint-to-attack first step is free of sudden teleport jump");
    }

    private static void verifySkillCueAndCancelContract(ClientAssertions a) {
        var track = new Track();
        // R-A READY -> CANCEL -> stale STRIKE rejected
        track.receiveSkillCue(new NightSkillViewPayload(NightSkillViewPayload.READY, 16, 100L, 7), 100.0, 0.0);
        a.assertTrue(track.activeAction(104.0) == Action.RA_READY, "R-A READY accepted");
        track.receiveSkillCue(new NightSkillViewPayload(NightSkillViewPayload.CANCEL, 0, 105L, 7), 105.0, 0.0);
        a.assertTrue(track.activeAction(105.0) == Action.IDLE, "CANCEL clears R-A READY immediately");
        track.receiveSkillCue(new NightSkillViewPayload(NightSkillViewPayload.STRIKE, 10, 106L, 7), 106.0, 0.0);
        a.assertTrue(track.activeAction(106.0) == Action.IDLE, "Canceled token cannot revive stale STRIKE");

        // Recast WeaponPosePayload distinguishes EB_RECAST cleanly even for local owner
        track.receivePose(new WeaponPosePayload(1, Move.RECAST_LIFT, 120L, 8, 0f, 1f, 0f), 120.0, true);
        a.assertTrue(track.activeAction(122.0) == Action.EB_RECAST, "RECAST_LIFT activates EB_RECAST");
    }

    private static void verifyThirdPersonRigAndFistGrip(ClientAssertions a) {
        Action[] actions = Action.values();
        for (Action act : actions) {
            for (double prog : new double[]{0.0, 0.25, 0.50, 0.75, 0.95}) {
                Snapshot snap = new Snapshot(act, prog, Action.IDLE, 0.0, 1.0,
                        act == Action.IDLE ? 0.0 : 0.3, 0.0, 0.0, 0.0, 40.0 + prog * 10.0,
                        1.2f, 0.6f, 2, true, false, false, true);
                RigPose rig = ShadowDaggerHeldView.sampleRig(snap, false);
                a.assertTrue(Float.isFinite(rig.bodyPitch()) && Float.isFinite(rig.mainX())
                        && Float.isFinite(rig.wristPitch()), "RigPose finite for " + act);

                for (boolean left : new boolean[]{false, true}) {
                    for (boolean slim : new boolean[]{false, true}) {
                        Matrix4f mat = ShadowDaggerHeldView.daggerArmLocalMatrix(rig, left, slim);
                        a.assertTrue(mat.determinant() > 0f, "TP dagger matrix positive determinant");
                        Vector3f grip = mat.transformPosition(new Vector3f());
                        float expectedX = (left ? 1f : -1f) * (slim ? 0.5f : 1.0f) / 16f;
                        a.assertTrue(Math.abs(grip.x - expectedX) < 1e-5f
                                        && Math.abs(grip.y - 8.8f / 16f) < 1e-5f
                                        && Math.abs(grip.z + 0.35f / 16f) < 1e-5f,
                                "TP dagger grip centred inside fist for left=" + left + " slim=" + slim);
                        Vector3f tip = mat.transformPosition(new Vector3f(ShadowDaggerKinematics.TIP_LOCAL));
                        a.assertTrue(tip.isFinite() && tip.distance(grip) > 0.55f,
                                "TP dagger tip extends cleanly from fist");
                    }
                }
            }
        }
        // Check idle reverse-grip blade stands vertically (thickness along X, blade plane mostly YZ)
        RigPose idleRig = ShadowDaggerHeldView.sampleRig(new Snapshot(Action.IDLE, 0, Action.IDLE, 0, 1,
                0, 0, 0, 0, 0, 0, 0, 0, false, false, false, false), true);
        Matrix4f mIdle = ShadowDaggerHeldView.daggerArmLocalMatrix(idleRig, false, false);
        Vector3f bladeThicknessAxis = mIdle.transformDirection(new Vector3f(0, 0, 1)).normalize();
        a.assertTrue(Math.abs(bladeThicknessAxis.x) > 0.85f,
                "TP idle dagger stands vertically across fist (never flat like a paddle), |thickness.x|=" + Math.abs(bladeThicknessAxis.x));
    }

    private static void verifyGarbLinkage(ClientAssertions a) {
        Snapshot inspectSnap = new Snapshot(Action.INSPECT, 0.50, Action.IDLE, 0.0, 1.0,
                0.0, 0.0, 0.0, 0.0, 100.0, 0f, 0f, 2, true, false, false, true);
        GarbDirective dir = ShadowDaggerPoseTracker.garbFromSnapshot(inspectSnap);
        a.assertTrue(dir.crestLift() > 0.25f && dir.shadowPulse() > 0.45f,
                "Inspect mechanism state drives dynamic garb crest lift & shadow pulse");

        HeroGarbMotion.Frame frame = HeroGarbMotion.Frame.sample(100f, 0.5f, 0f, 0f, 0f, 0f, 0f, 0f, 0f);
        var legacyQuads = HeroGarbRenderer.yingxiaoDynamicQuads(frame, 2, true, true, false, false, -0.5f, 0.8f, 0.1f, false);
        var linkedQuads = HeroGarbRenderer.yingxiaoDynamicQuads(frame, 2, true, true, false, false, -0.5f, 0.8f, 0.1f, false, dir);
        a.assertTrue(!legacyQuads.isEmpty() && !linkedQuads.isEmpty(),
                "Both legacy 10-arg and linked 11-arg yingxiaoDynamicQuads emit valid quads");
    }
}
