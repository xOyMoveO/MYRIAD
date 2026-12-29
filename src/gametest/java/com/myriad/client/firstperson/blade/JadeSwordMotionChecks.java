package com.myriad.client.firstperson.blade;

import com.myriad.client.ClientAssertions;
import com.myriad.client.firstperson.blade.JadeSwordHeldView.RigPose;
import com.myriad.client.firstperson.blade.JadeSwordKinematics.CameraFeedback;
import com.myriad.client.firstperson.blade.JadeSwordKinematics.Pose;
import com.myriad.client.firstperson.blade.JadeSwordPoseTracker.Action;
import com.myriad.client.firstperson.blade.JadeSwordPoseTracker.GarbDirective;
import com.myriad.client.firstperson.blade.JadeSwordPoseTracker.Snapshot;
import com.myriad.client.firstperson.blade.JadeSwordPoseTracker.Track;
import com.myriad.client.render.HeroGarbMotion;
import com.myriad.client.render.HeroGarbRenderer;
import com.myriad.network.payload.WeaponPosePayload.Move;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Quantitative 30/60/120 fps ADR 0009 contract & third-person skeletal rig checks for Lingyuan
 * (御剑宗师·凌渊, {@code lingyuan_sword}).
 */
public final class JadeSwordMotionChecks {
    private static final Vector3f[] CHECK_POINTS = {
            JadeSwordKinematics.POMMEL_LOCAL,
            JadeSwordKinematics.GUARD_JADE_LOCAL,
            JadeSwordKinematics.BLADE_MID_LOCAL,
            JadeSwordKinematics.BLADE_TIP_LOCAL
    };

    private JadeSwordMotionChecks() {}

    public static void verify(ClientAssertions a) {
        verifyMoveMapping(a);
        verifyIdleAndSprintEnvelope(a);
        verifyAllActionsMultiFps(a);
        verifyInspectContract(a);
        verifyHitStopAndStaleFence(a);
        verifySprintToAttackContinuity(a);
        verifyThirdPersonRigAndWristSafety(a);
        verifyGarbLinkage(a);
    }

    private static void verifyMoveMapping(ClientAssertions a) {
        a.assertTrue(JadeSwordPoseTracker.mapMove(Move.FIRST) == Action.BASIC_1, "FIRST -> BASIC_1");
        a.assertTrue(JadeSwordPoseTracker.mapMove(Move.SECOND) == Action.BASIC_2, "SECOND -> BASIC_2");
        a.assertTrue(JadeSwordPoseTracker.mapMove(Move.THIRD) == Action.BASIC_3, "THIRD -> BASIC_3");
        a.assertTrue(JadeSwordPoseTracker.mapMove(Move.IAI_DASH) == Action.Q_DASH, "IAI_DASH -> Q_DASH");
        a.assertTrue(JadeSwordPoseTracker.mapMove(Move.IAI_FINISH) == Action.Q_FINISH, "IAI_FINISH -> Q_FINISH");
        a.assertTrue(JadeSwordPoseTracker.mapMove(Move.FIELD_SHIELD) == Action.W_RECALL, "FIELD_SHIELD -> W_RECALL");
        a.assertTrue(JadeSwordPoseTracker.mapMove(Move.CANNON_SHOT) == Action.EA_VOLLEY_0, "CANNON_SHOT -> EA_VOLLEY_0");
        a.assertTrue(JadeSwordPoseTracker.mapMove(Move.FIXED_SHOT) == Action.EA_VOLLEY_1, "FIXED_SHOT -> EA_VOLLEY_1");
        a.assertTrue(JadeSwordPoseTracker.mapMove(Move.MOBILE_SHOT) == Action.EA_VOLLEY_2, "MOBILE_SHOT -> EA_VOLLEY_2");
        a.assertTrue(JadeSwordPoseTracker.mapMove(Move.LINE_READY) == Action.EB_AIM, "LINE_READY -> EB_AIM");
        a.assertTrue(JadeSwordPoseTracker.mapMove(Move.LINE) == Action.EB_CAST, "LINE -> EB_CAST");
        a.assertTrue(JadeSwordPoseTracker.mapMove(Move.FOLLOW_READY) == Action.RA_AIM, "FOLLOW_READY -> RA_AIM");
        a.assertTrue(JadeSwordPoseTracker.mapMove(Move.FOLLOW) == Action.RA_OPEN, "FOLLOW -> RA_OPEN");
        a.assertTrue(JadeSwordPoseTracker.mapMove(Move.RECAST_LIFT) == Action.RA_CONVERGE, "RECAST_LIFT -> RA_CONVERGE");
        a.assertTrue(JadeSwordPoseTracker.mapMove(Move.CLEAVE_READY) == Action.RB_GATHER, "CLEAVE_READY -> RB_GATHER");
        a.assertTrue(JadeSwordPoseTracker.mapMove(Move.CLEAVE) == Action.RB_CHOP, "CLEAVE -> RB_CHOP");
        a.assertTrue(JadeSwordPoseTracker.mapMove(Move.FINAL) == Action.RB_IMPACT, "FINAL -> RB_IMPACT");
    }

    private static void verifyIdleAndSprintEnvelope(ClientAssertions a) {
        Track tr = new Track();
        Snapshot idle = tr.snapshot(20.0, 0f, 0f);
        Pose idlePose = JadeSwordKinematics.samplePose(idle, 20.0, true);
        Matrix4f idleR = JadeSwordKinematics.modelMatrix(idlePose, false, 0f, false);
        Matrix4f idleL = JadeSwordKinematics.modelMatrix(idlePose, true, 0f, false);
        assertMirroredAndSafe(a, idleR, idleL, "idle");

        Vector3f guard = idleR.transformPosition(new Vector3f(JadeSwordKinematics.GUARD_JADE_LOCAL));
        Vector3f tip = idleR.transformPosition(new Vector3f(JadeSwordKinematics.BLADE_TIP_LOCAL));
        a.assertTrue(guard.x > 0.30f && guard.y < -0.15f, "Idle guard frames cleanly in lower-right quadrant");
        a.assertTrue(tip.x > 0.25f || tip.y < -0.15f, "Idle tip keeps crosshair center unobstructed");

        for (int i = 0; i < 25; i++) {
            tr.advanceMotion(20.0 + i * 0.5, true, false);
        }
        Snapshot sprint = tr.snapshot(32.5, 4.0f, 0.9f);
        a.assertTrue(sprint.sprintWeight() > 0.85, "Sprint weight converges smoothly while sprinting");
        Pose spPose = JadeSwordKinematics.samplePose(sprint, 32.5, true);
        Matrix4f spR = JadeSwordKinematics.modelMatrix(spPose, false, 0f, false);
        Matrix4f spL = JadeSwordKinematics.modelMatrix(spPose, true, 0f, false);
        assertMirroredAndSafe(a, spR, spL, "sprint");
    }

    private static void verifyAllActionsMultiFps(ClientAssertions a) {
        for (Action act : Action.values()) {
            if (act == Action.NONE) continue;
            for (int fps : new int[]{30, 60, 120}) {
                Track tr = new Track();
                double t0 = 50.0;
                tr.startAction(act, t0, act.duration, 0.0, 1.0);
                int steps = Math.max(8, (int) Math.ceil(act.duration * fps / 20.0));
                for (int i = 0; i <= steps; i++) {
                    double t = t0 + act.duration * i / steps;
                    Snapshot s1 = tr.snapshot(t, 0f, 0f);
                    Snapshot s2 = tr.snapshot(t, 0f, 0f);
                    a.assertTrue(s1.equals(s2), "Single-frame snapshot idempotence for " + act + " @ " + fps);
                    Pose p = JadeSwordKinematics.samplePose(s1, t, false);
                    Matrix4f r = JadeSwordKinematics.modelMatrix(p, false, 0f, s1.active());
                    Matrix4f l = JadeSwordKinematics.modelMatrix(p, true, 0f, s1.active());
                    assertMirroredAndSafe(a, r, l, act + "@" + fps);

                    CameraFeedback cf = JadeSwordKinematics.cameraFeedback(s1, false, false);
                    a.assertTrue(Math.abs(cf.pitchDeg()) <= 0.72f
                            && Math.abs(cf.yawDeg()) <= 0.72f
                            && Math.abs(cf.rollDeg()) <= 0.72f,
                            "Camera feedback bounded <= 0.72 deg for " + act);
                }
            }
        }
    }

    private static void verifyInspectContract(ClientAssertions a) {
        Track tr = new Track();
        double t0 = 100.0;
        a.assertTrue(tr.startInspect(t0), "Inspect starts when idle");
        a.assertTrue(!tr.startInspect(t0 + 4.0), "Duplicate inspect ignored while active");

        for (int fps : new int[]{30, 60, 120}) {
            int steps = (int) Math.ceil(JadeSwordPoseTracker.INSPECT_TICKS * fps / 20.0);
            for (int i = 0; i <= steps; i++) {
                double t = t0 + JadeSwordPoseTracker.INSPECT_TICKS * i / steps;
                Snapshot s = tr.snapshot(t, 0f, 0f);
                Pose p = JadeSwordKinematics.samplePose(s, t, false);
                Matrix4f r = JadeSwordKinematics.modelMatrix(p, false, 0f, s.active());
                Matrix4f l = JadeSwordKinematics.modelMatrix(p, true, 0f, s.active());
                assertMirroredAndSafe(a, r, l, "inspect@" + fps);
            }
        }
        Snapshot done = tr.snapshot(t0 + JadeSwordPoseTracker.INSPECT_TICKS + 0.1, 0f, 0f);
        a.assertTrue(done.inspectProgress() < 0.0 && !done.active(), "Inspect finishes cleanly to idle");

        // Attack mid-inspect immediately hands off without snapping.
        tr.startInspect(200.0);
        a.assertTrue(tr.inspectProgress(220.0) > 0.2, "Inspect active mid-cycle");
        tr.triggerLocalBasic(220.0, 10.0);
        Snapshot afterAtk = tr.snapshot(220.0, 0f, 0f);
        a.assertTrue(afterAtk.inspectProgress() < 0.0 && afterAtk.action() == Action.BASIC_1,
                "Attack cleanly interrupts inspect");
    }

    private static void verifyHitStopAndStaleFence(ClientAssertions a) {
        a.assertTrue(JadeSwordPoseTracker.HITSTOP_TICKS > 0.0
                && JadeSwordPoseTracker.HITSTOP_TICKS <= 3.0,
                "Hit-stop duration bounded <= 150 ms (3 ticks)");

        Track tr = new Track();
        tr.triggerLocalBasic(10.0, 10.0);
        // Early receipt before contactOpen is buffered and fires once contactOpen is reached.
        a.assertTrue(tr.acceptContact(100L, 10.3), "Early contact receipt queued");
        tr.evaluatePendingContact(10.4);
        a.assertTrue(tr.snapshot(10.4, 0f, 0f).hitStopWeight() == 0.0, "Hit-stop waits for contact window");
        tr.evaluatePendingContact(12.2);
        a.assertTrue(tr.snapshot(12.6, 0f, 0f).hitStopWeight() > 0.1, "Hit-stop activates inside contact window");

        // Stale stamp from previous strike must be rejected on next strike.
        tr.triggerLocalBasic(22.0, 10.0);
        a.assertTrue(!tr.acceptContact(100L, 24.0), "Stale receipt fence rejects previous strike stamp");
        a.assertTrue(!tr.acceptContact(99L, 24.0), "Older stamp rejected by fence");

        // Receipt after contactClose must be rejected.
        tr.triggerLocalBasic(40.0, 10.0);
        a.assertTrue(!tr.acceptContact(200L, 47.5), "Late receipt after contactClose rejected");
    }

    private static void verifySprintToAttackContinuity(ClientAssertions a) {
        Track tr = new Track();
        for (int i = 0; i < 30; i++) {
            tr.advanceMotion(10.0 + i * 0.5, true, false);
        }
        Snapshot before = tr.snapshot(25.0, 3.0f, 1.0f);
        Pose pBefore = JadeSwordKinematics.samplePose(before, 25.0, true);
        tr.triggerLocalBasic(25.0, 10.0);
        Snapshot atZero = tr.snapshot(25.0, 3.0f, 1.0f);
        Pose pAtZero = JadeSwordKinematics.samplePose(atZero, 25.0, true);
        a.assertTrue(pBefore.grip().distanceTo(pAtZero.grip()) < 0.02,
                "FP sprint-to-attack starts continuously from sprint pose without jump");
    }

    private static void verifyThirdPersonRigAndWristSafety(ClientAssertions a) {
        // Sweep sprintBlend [0, 1] and verify wristPitch stays strictly in safe positive envelope.
        Track tr = new Track();
        for (int i = 0; i <= 20; i++) {
            double sw = i / 20.0;
            Snapshot snap = new Snapshot(Action.NONE, 0, 0, Double.NaN, Action.NONE, 0, 1,
                    sw, 1.0, -1, Double.NaN, 0, 0, -1, 10.0 + i * 0.3, i * 0.35f, (float) sw,
                    0, 0, false, false, false);
            RigPose rig = JadeSwordHeldView.sampleRig(snap, false);
            a.assertTrue(rig.wristPitch() >= 1.10f && rig.wristPitch() <= 2.45f,
                    "TP sprint sweep keeps safe same-sign wristPitch=" + rig.wristPitch());
            a.assertTrue(Float.isFinite(rig.bodyPitch()) && Float.isFinite(rig.mainX()),
                    "TP sprint rig finite");
        }

        // Verify all combat moves and inspect keep safe same-sign wristPitch and distinct silhouettes.
        RigPose idleRig = JadeSwordHeldView.sampleRig(tr.snapshot(10.0, 0f, 0f), true);
        for (Action act : Action.values()) {
            if (act == Action.NONE) continue;
            Track mt = new Track();
            mt.startAction(act, 30.0, act.duration, act.sustained ? 0.65 : 0.0, 1.0);
            for (int k = 0; k <= 10; k++) {
                double t = 30.0 + act.duration * k / 10.0;
                RigPose r = JadeSwordHeldView.sampleRig(mt.snapshot(t, 0f, 0f), false);
                a.assertTrue(r.wristPitch() >= 1.10f && r.wristPitch() <= 2.45f,
                        "TP combat wristPitch safe for " + act + ": " + r.wristPitch());
            }
        }
        Track rb = new Track();
        rb.startAction(Action.RB_GATHER, 40.0, 26.0, 0.9, 1.0);
        RigPose gatherRig = JadeSwordHeldView.sampleRig(rb.snapshot(42.5, 0f, 0f), true);
        a.assertTrue(gatherRig.mainX() < idleRig.mainX() - 1.5f && gatherRig.bodyPitch() < 0f,
                "TP R-B gather visibly raises blade skyward with heroic back arch");

        // Regression: single initial progress=0 sync for RB_GATHER/RB_CHOP must advance continuously to >= 0.85.
        Track chopTrack = new Track();
        chopTrack.startAction(Action.RB_CHOP, 60.0, 8.0, 0.0, 1.0);
        a.assertTrue(chopTrack.snapshot(65.4, 0f, 0f).actionProgress() >= 0.85,
                "RB_CHOP extrapolates smoothly past 0.85 without stalling");

        // Regression: one-shot weapon-draw lift settles cleanly to 0 and never drops on post-attack idle.
        a.assertTrue(JadeSwordView.computeDrawEquip(10.0, Double.NEGATIVE_INFINITY, 0f, false) == 0f,
                "Post-attack idle never lowers sword from vanilla attack cooldown");
        float d0 = JadeSwordView.computeDrawEquip(20.0, 20.0, 0.85f, false);
        float dMid = JadeSwordView.computeDrawEquip(22.25, 20.0, 0.85f, false);
        float dEnd = JadeSwordView.computeDrawEquip(24.6, 20.0, 0.85f, false);
        a.assertTrue(Math.abs(d0 - 0.85f) < 1e-4f && dMid > 0.35f && dMid < 0.50f && dEnd == 0f,
                "Genuine slot-switch draw lift decays smoothly over DRAW_LIFT_TICKS");
        a.assertTrue(JadeSwordView.computeDrawEquip(21.0, 20.0, 0.85f, true) == 0f,
                "Active attack locks out draw lowering immediately");
    }

    private static void verifyGarbLinkage(ClientAssertions a) {
        Track tr = new Track();
        tr.startAction(Action.W_RECALL, 50.0, 10.5, 0.0, 1.0);
        GarbDirective wDir = JadeSwordPoseTracker.directiveFrom(tr.snapshot(55.0, 0f, 0f));
        a.assertTrue(wDir.guardOrbit() > 0.5f, "W recall drives 360-degree sword-mantle orbit");

        tr.startAction(Action.RB_GATHER, 60.0, 26.0, 0.85, 1.0);
        GarbDirective gDir = JadeSwordPoseTracker.directiveFrom(tr.snapshot(61.0, 0f, 0f));
        a.assertTrue(gDir.gatherLift() > 0.7f, "R-B gather drives overhead blade lift");

        tr.startAction(Action.RA_CONVERGE, 70.0, 11.0, 0.0, 1.0);
        GarbDirective cDir = JadeSwordPoseTracker.directiveFrom(tr.snapshot(75.0, 0f, 0f));
        a.assertTrue(cDir.convergePull() > 0.6f, "R-A recast drives sword-wheel inward converge");

        HeroGarbMotion.Frame f = HeroGarbMotion.Frame.sample(120f, 0.5f, 0.1f, 0.4f, 0f, 0.8f, 0f, 0.4f, 0f);
        var legacyQuads = HeroGarbRenderer.lingyuanDynamicQuads(f, 4, true, false, false, 0.1f, false);
        var linkedQuads = HeroGarbRenderer.lingyuanDynamicQuads(f, 4, true, false, false, 0.1f, false, cDir);
        a.assertTrue(!legacyQuads.isEmpty() && linkedQuads.size() == legacyQuads.size(),
                "Lingyuan dynamic garb quad overloads both emit finite ribbons and resonance ring");
    }

    private static void assertMirroredAndSafe(ClientAssertions a, Matrix4f right, Matrix4f left, String label) {
        a.assertTrue(right.isFinite() && left.isFinite(), "Finite matrices for " + label);
        a.assertTrue(right.determinant() > 0.1f && left.determinant() > 0.1f,
                "Positive determinant (no winding flip) for " + label);
        for (Vector3f local : CHECK_POINTS) {
            Vector3f rp = right.transformPosition(new Vector3f(local));
            Vector3f lp = left.transformPosition(new Vector3f(local));
            a.assertTrue(Math.abs(rp.x + lp.x) < 1e-4f
                    && Math.abs(rp.y - lp.y) < 1e-4f
                    && Math.abs(rp.z - lp.z) < 1e-4f,
                    "Exact sagittal mirror for " + label);
            a.assertTrue(rp.z <= -0.14f && lp.z <= -0.14f,
                    "Clears near clip plane for " + label + " (z=" + rp.z + ")");
        }
    }
}
