package com.myriad.client.firstperson;

import com.myriad.client.ClientAssertions;
import com.myriad.network.payload.WeaponPosePayload.Move;

/**
 * Quantitative 30/60/120 fps motion gate for Yinzhe (殷蛰) and Qianya (千牙):
 * verifies finiteness, near-plane safety, exact positive-scale sagittal left-hand mirroring,
 * crosshair clearance across idle/sprint/inspect, emerging inspect beetle visibility, stale-receipt
 * contact fencing, and third-person skeletal rig coverage across all combat & skill moves.
 */
public final class QianyaMotionChecks {
    private static final Move[] ALL_MOVES = {
            Move.FIRST, Move.SECOND, Move.THIRD, Move.FINAL,
            Move.CLEAVE_READY, Move.CLEAVE, Move.NEEDLE,
            Move.FOLLOW_READY, Move.PURSUE, Move.ECHO,
            Move.STEP, Move.DOME, Move.CLOSE_FIELD,
            Move.LINE_READY, Move.LINE,
            Move.RECAST_LIFT, Move.BOUNDARY
    };

    private QianyaMotionChecks() {}

    public static void verify(ClientAssertions a) {
        a.assertTrue(QianyaPoseTracker.testStaleFence(), "Qianya stale-receipt fence rejects late/duplicate hits");

        // 1. First-person idle, sprint, and 4-beat inspect envelopes + exact sagittal mirror.
        var idleR = QianyaKinematics.sampleMovePose(null, 0.0, false);
        var idleL = QianyaKinematics.sampleMovePose(null, 0.0, true);
        assertMirrored(a, "idle", idleR, idleL);
        a.assertTrue(idleR.grip().x >= 0.42f && idleR.grip().y <= -0.38f && idleR.grip().z <= -0.60f,
                "Qianya idle stays clear of crosshair and near clip");

        var sprintR = QianyaKinematics.sampleSprintPose(1.2, false);
        var sprintL = QianyaKinematics.sampleSprintPose(1.2, true);
        assertMirrored(a, "sprint", sprintR, sprintL);
        a.assertTrue(sprintR.grip().x > idleR.grip().x && sprintR.grip().y < idleR.grip().y,
                "Qianya sprint tucks lower and further right than idle");

        for (int i = 0; i <= 24; i++) {
            double u = i / 24.0;
            var r = QianyaKinematics.sampleInspectPose(u, false);
            var l = QianyaKinematics.sampleInspectPose(u, true);
            assertMirrored(a, "inspect@" + i, r, l);
            a.assertTrue(r.grip().z <= -0.50f, "Qianya inspect near-clip safety");
            a.assertTrue(r.grip().y <= -0.26f || r.grip().x >= 0.22f,
                    "Qianya inspect stays clear of center crosshair");
        }
        var bugMid = QianyaKinematics.sampleInspectBug(0.52, false);
        a.assertTrue(bugMid.visible() && bugMid.scale() >= 0.90f
                        && bugMid.localOffset().y >= 0.62f && bugMid.localOffset().z >= 0.25f,
                "Qianya inspect baby Gu beetle emerges clearly in front of open jaws");
        a.assertTrue(!QianyaKinematics.sampleInspectBug(0.10, false).visible()
                        && !QianyaKinematics.sampleInspectBug(0.92, false).visible(),
                "Qianya inspect beetle hides cleanly before/after open phase");

        // 2. 30 / 60 / 120 fps sampling across every Qianya combat & skill move.
        for (int fps : new int[]{30, 60, 120}) {
            int steps = Math.max(6, fps / 6);
            for (Move move : ALL_MOVES) {
                for (int i = 0; i <= steps; i++) {
                    double t = i / (double) steps;
                    var r = QianyaKinematics.sampleMovePose(move, t, false);
                    var l = QianyaKinematics.sampleMovePose(move, t, true);
                    assertMirrored(a, move + "@" + fps, r, l);
                    a.assertTrue(r.grip().z <= -0.25f && l.grip().z <= -0.25f,
                            "Qianya move near-clip safety: " + move);
                }
            }
        }

        // 3. Third-person skeletal rig finiteness & distinctness across stances and combat moves.
        var tpIdle = QianyaHeldView.sampleRig(null, -1.0, 0.0, 0.0, -1.0, 0f, 0f, 10f, false);
        var tpSprint = QianyaHeldView.sampleRig(null, -1.0, 1.0, 0.0, -1.0, 4f, 1f, 10f, false);
        var tpInspect = QianyaHeldView.sampleRig(null, -1.0, 0.0, 0.0, 0.50, 0f, 0f, 10f, false);
        assertFiniteRig(a, "tp-idle", tpIdle);
        assertFiniteRig(a, "tp-sprint", tpSprint);
        assertFiniteRig(a, "tp-inspect", tpInspect);
        a.assertTrue(tpSprint.bodyPitch() > tpIdle.bodyPitch() + 0.07f && tpSprint.bodyPitch() < 0.19f
                        && tpSprint.mainX() > tpIdle.mainX() + 0.70f,
                "Third-person sprint leans forward and sweeps Qianya back");
        a.assertTrue(tpInspect.mainX() < tpIdle.mainX() - 0.45f && tpInspect.mainY() < tpIdle.mainY() - 0.40f,
                "Third-person inspect raises Qianya inward in front of chest");

        for (Move move : ALL_MOVES) {
            for (double t : new double[]{0.15, 0.35, 0.60, 0.85}) {
                var rig = QianyaHeldView.sampleRig(move, t, 0.0, 0.0, -1.0, 0f, 0f, 10f, false);
                assertFiniteRig(a, "tp-" + move, rig);
            }
        }

        // Verify distinct 4-hit combo silhouettes in third-person.
        var tp1 = QianyaHeldView.sampleRig(Move.FIRST, 0.38, 0.0, 0.0, -1.0, 0f, 0f, 10f, false);
        var tp2 = QianyaHeldView.sampleRig(Move.SECOND, 0.38, 0.0, 0.0, -1.0, 0f, 0f, 10f, false);
        var tp3 = QianyaHeldView.sampleRig(Move.THIRD, 0.34, 0.0, 0.0, -1.0, 0f, 0f, 10f, false);
        var tp4 = QianyaHeldView.sampleRig(Move.FINAL, 0.18, 0.0, 0.0, -1.0, 0f, 0f, 10f, false);
        a.assertTrue(Math.abs(tp1.bodyYaw() - tp2.bodyYaw()) > 0.50f, "TP 1st vs 2nd hit twist opposite directions");
        a.assertTrue(tp3.bodyPitch() > tp1.bodyPitch() + 0.05f, "TP 3rd hit lunges forward");
        a.assertTrue(tp4.mainX() < -1.80f, "TP 4th hit raises jaws high before slam");

        // 4. FP sprint -> attack smooth blend continuity (no 1-frame snap when attacking out of sprint).
        var tr = new QianyaPoseTracker.Track();
        tr.stepWeights(10.0, true, false);
        var beforeAttack = QianyaKinematics.compose(QianyaKinematics.Pose.ZERO, tr.sprintWeight, 0.0,
                0.0, -1.0, 0.0, 0.0, 0.0, 1.0f, false);
        tr.stepWeights(10.25, false, false);
        var onAttack0 = QianyaKinematics.compose(QianyaKinematics.sampleMove(Move.FIRST, 0.02), tr.sprintWeight, 0.0,
                0.0, -1.0, 0.0, 0.0, 0.0, 1.0f, false);
        a.assertTrue(tr.sprintWeight > 0.70, "Qianya sprint weight decays smoothly on attack entry: " + tr.sprintWeight);
        a.assertTrue(beforeAttack.grip().distance(onAttack0.grip()) < 0.08f,
                "Qianya FP sprint -> attack has no frame-0 position snap: dist=" + beforeAttack.grip().distance(onAttack0.grip()));
    }

    private static void assertMirrored(ClientAssertions a, String label,
                                       QianyaKinematics.Sample r, QianyaKinematics.Sample l) {
        a.assertTrue(r.grip().isFinite() && r.rotation().isFinite() && r.scale() > 0f, label + " right finite");
        a.assertTrue(l.grip().isFinite() && l.rotation().isFinite() && l.scale() > 0f, label + " left finite");
        a.assertTrue(Math.abs(l.grip().x + r.grip().x) < 1e-4f
                && Math.abs(l.grip().y - r.grip().y) < 1e-4f
                && Math.abs(l.grip().z - r.grip().z) < 1e-4f, label + " sagittal grip mirror");
        a.assertTrue(Math.abs(l.rotation().x - r.rotation().x) < 1e-4f
                && Math.abs(l.rotation().y + r.rotation().y) < 1e-4f
                && Math.abs(l.rotation().z + r.rotation().z) < 1e-4f
                && Math.abs(l.rotation().w - r.rotation().w) < 1e-4f, label + " sagittal quat mirror");
    }

    private static void assertFiniteRig(ClientAssertions a, String label, QianyaHeldView.RigPose r) {
        a.assertTrue(Float.isFinite(r.bodyYaw()) && Float.isFinite(r.bodyPitch()) && Float.isFinite(r.bodyRoll())
                && Float.isFinite(r.mainX()) && Float.isFinite(r.mainY()) && Float.isFinite(r.mainZ())
                && Float.isFinite(r.offX()) && Float.isFinite(r.offY()) && Float.isFinite(r.offZ())
                && Float.isFinite(r.wristPitch()) && Float.isFinite(r.wristYaw()) && Float.isFinite(r.wristRoll()),
                label + " finite rig angles");
    }
}
