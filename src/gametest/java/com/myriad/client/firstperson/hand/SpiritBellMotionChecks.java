package com.myriad.client.firstperson.hand;

import com.myriad.character.skills.yunsheng.CovenantLink;
import com.myriad.client.ClientAssertions;
import com.myriad.client.firstperson.hand.SpiritBellKinematics.CameraFeedback;
import com.myriad.client.firstperson.hand.SpiritBellKinematics.Pose;
import com.myriad.client.firstperson.hand.SpiritBellPoseTracker.Action;
import com.myriad.client.firstperson.hand.SpiritBellPoseTracker.GarbDirective;
import com.myriad.client.firstperson.hand.SpiritBellPoseTracker.Snapshot;
import com.myriad.client.firstperson.hand.SpiritBellPoseTracker.Track;
import com.myriad.client.render.HeroGarbMotion;
import com.myriad.client.render.HeroGarbRenderer;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Quantitative 30/60/120 fps motion gate for Yunsheng's {@code yunsheng_bell}
 * first-person kinematics, sagittal mirroring, hit-stop stale-receipt fence,
 * third-person full-body rig, and garb linkage.
 */
public final class SpiritBellMotionChecks {
    private static final int[] FPS_RATES = {30, 60, 120};
    private static final Vector3f RING_LOCAL = new Vector3f(
            SpiritBellKinematics.RING_PIVOT_X, SpiritBellKinematics.RING_PIVOT_Y, 0.0f);

    private SpiritBellMotionChecks() {}

    public static void verify(ClientAssertions a) {
        verifyAllActionsMultiFps(a);
        verifyIdleAndSprintClearance(a);
        verifyInspectLifecycle(a);
        verifyHitStopAndStaleReceiptFence(a);
        verifyStunAndInterruptCleanup(a);
        verifyThirdPersonRigAndSeparation(a);
        verifyGarbAndChimeVfx(a);
    }

    private static void verifyAllActionsMultiFps(ClientAssertions a) {
        for (Action action : Action.values()) {
            if (action == Action.NONE) continue;
            for (int fps : FPS_RATES) {
                int steps = Math.max(8, (int) Math.ceil(action.duration * fps / 20.0));
                Track tr = new Track();
                double start = 100.0;
                tr.beginAction(action, start, action.duration, start + action.duration + 4.0, 0.0);
                for (int i = 0; i <= steps; i++) {
                    double t = start + (action.duration * i / steps);
                    if (action.sustained) {
                        tr.updateSustained(action, t, t + 6.0, (double) i / steps);
                    }
                    Snapshot s1 = tr.sample(t, false, false);
                    Snapshot s2 = tr.sample(t, false, false);
                    a.assertTrue(Math.abs(s1.actionProgress() - s2.actionProgress()) < 1e-9,
                            "Same-frame idempotence for " + action + " @ " + fps + "fps");

                    Pose pose = SpiritBellKinematics.samplePose(s1, t, false);
                    Matrix4f right = SpiritBellKinematics.modelMatrix(pose, false, 0.0f, s1.active());
                    Matrix4f left = SpiritBellKinematics.modelMatrix(pose, true, 0.0f, s1.active());

                    verifyMatrixAndMirror(a, right, left, action + " @" + fps + "fps i=" + i);

                    CameraFeedback cf = SpiritBellKinematics.cameraFeedback(s1, false, false);
                    a.assertTrue(Math.abs(cf.pitchDeg()) <= 0.45f
                                    && Math.abs(cf.yawDeg()) <= 0.45f
                                    && Math.abs(cf.rollDeg()) <= 0.45f,
                            "Camera feedback capped <= 0.45 deg for " + action);
                }
            }
        }
    }

    private static void verifyIdleAndSprintClearance(ClientAssertions a) {
        Track tr = new Track();
        Snapshot idle = tr.sample(20.0, false, false);
        Pose idlePose = SpiritBellKinematics.samplePose(idle, 20.0, true);
        Matrix4f idleR = SpiritBellKinematics.modelMatrix(idlePose, false, 0.0f, false);
        Matrix4f idleL = SpiritBellKinematics.modelMatrix(idlePose, true, 0.0f, false);
        verifyMatrixAndMirror(a, idleR, idleL, "idle");

        Vector3f shell = idleR.transformPosition(new Vector3f(SpiritBellKinematics.SHELL_MID_LOCAL));
        a.assertTrue(shell.x > 0.28f && Math.hypot(shell.x, shell.y) > 0.34f,
                "Idle bell stays clear of center crosshair: " + shell);

        // Sprint transition converges smoothly and differentiates from idle.
        for (int i = 1; i <= 24; i++) {
            tr.sample(20.0 + i * 0.5, true, false);
        }
        Snapshot sprint = tr.sample(32.5, true, false);
        a.assertTrue(sprint.sprintWeight() > 0.85, "Sprint weight converges > 0.85: " + sprint.sprintWeight());
        Pose sprintPose = SpiritBellKinematics.samplePose(sprint, 32.5, true);
        a.assertTrue(idlePose.grip().distanceTo(sprintPose.grip()) > 0.10,
                "Sprint pose visibly distinct from idle");
        a.assertTrue(Math.acos(Math.clamp(idlePose.axis().dot(sprintPose.axis()), -1.0, 1.0)) > 0.25,
                "Sprint bell trails back relative to idle");
    }

    private static void verifyInspectLifecycle(ClientAssertions a) {
        Track tr = new Track();
        double t0 = 50.0;
        a.assertTrue(tr.startInspect(t0), "Inspect starts cleanly from idle");

        double prevU = -1.0;
        for (int fps : FPS_RATES) {
            Track sampleTrack = new Track();
            sampleTrack.startInspect(t0);
            int steps = (int) Math.ceil(SpiritBellPoseTracker.INSPECT_TICKS * fps / 20.0);
            prevU = -1.0;
            for (int i = 0; i < steps; i++) {
                double t = t0 + SpiritBellPoseTracker.INSPECT_TICKS * i / steps;
                Snapshot snap = sampleTrack.sample(t, false, false);
                a.assertTrue(snap.inspectProgress() >= prevU - 1e-9, "Monotonic inspect progress @" + fps + "fps");
                prevU = snap.inspectProgress();
                Pose p = SpiritBellKinematics.samplePose(snap, t, false);
                verifyMatrixAndMirror(a,
                        SpiritBellKinematics.modelMatrix(p, false, 0.0f, true),
                        SpiritBellKinematics.modelMatrix(p, true, 0.0f, true),
                        "inspect @" + fps + "fps");
            }
            Snapshot done = sampleTrack.sample(t0 + SpiritBellPoseTracker.INSPECT_TICKS + 0.05, false, false);
            a.assertTrue(done.inspectProgress() < 0.0, "Inspect terminates cleanly at 72t");
        }

        // Attack immediately cancels inspect without swallowing input.
        tr.triggerBasic(t0 + 14.0, 10.0);
        Snapshot afterAttack = tr.sample(t0 + 14.5, false, false);
        a.assertTrue(afterAttack.inspectProgress() < 0.0 && afterAttack.action() == Action.BASIC_1,
                "Basic attack immediately interrupts inspect");

        // Sprint immediately cancels inspect.
        Track sprintCancel = new Track();
        sprintCancel.startInspect(100.0);
        Snapshot afterSprint = sprintCancel.sample(110.0, true, false);
        a.assertTrue(afterSprint.inspectProgress() < 0.0, "Sprint immediately cancels inspect");
    }

    private static void verifyHitStopAndStaleReceiptFence(ClientAssertions a) {
        a.assertTrue(SpiritBellPoseTracker.HITSTOP_TICKS <= 3.0, "Hit-stop <= 150 ms (3 ticks)");
        Track tr = new Track();
        tr.triggerBasic(10.0, 10.0);

        // Early receipt before contactOpen is staged and fires once inside contact window.
        a.assertTrue(tr.onContactReceipt(100L, 10.2, false), "Early contact receipt staged");
        Snapshot beforeOpen = tr.sample(10.4, false, false);
        a.assertTrue(beforeOpen.hitStopWeight() == 0.0, "Hit-stop waits until contact window opens");

        Snapshot inWindow = tr.sample(12.2, false, false);
        a.assertTrue(inWindow.hitStopWeight() > 0.0, "Staged hit-stop activates inside contact window");

        // Duplicate / stale stamp rejected by fence.
        a.assertTrue(!tr.onContactReceipt(100L, 12.4, false), "Duplicate stamp rejected");
        a.assertTrue(!tr.onContactReceipt(99L, 12.5, false), "Older stale stamp rejected");

        // Late receipt after contactClose is dropped and advances fence.
        a.assertTrue(!tr.onContactReceipt(120L, 16.5, false), "Late receipt past contactClose rejected");
        tr.triggerBasic(22.0, 10.0);
        a.assertTrue(!tr.onContactReceipt(120L, 24.0, false), "Fence prevents prior swing stamp hitting next swing");
        a.assertTrue(tr.onContactReceipt(125L, 24.0, true), "Fresh stamp accepted on next swing");
    }

    private static void verifyStunAndInterruptCleanup(ClientAssertions a) {
        Track tr = new Track();
        tr.sample(10.0, false, false);
        tr.beginAction(Action.RA_CHORUS, 10.0, 16.0, 28.0, 0.5);
        for (int i = 1; i <= 8; i++) {
            tr.sample(10.0 + i * 0.5, false, false);
        }
        Snapshot active = tr.sample(14.5, false, false);
        a.assertTrue(active.action() == Action.RA_CHORUS && active.microWeight() < 0.85,
                "Active chorus lowers microWeight toward floor: " + active.microWeight());

        Snapshot stunned = tr.sample(15.0, false, true);
        a.assertTrue(stunned.action() == Action.NONE && stunned.inspectProgress() < 0.0,
                "g1_stun immediately clears active skill and inspect");

        // FP sprint -> attack smooth blend continuity: attacking directly out of sprint blends from sprint base.
        Track sp = new Track();
        for (int i = 0; i <= 16; i++) sp.sample(30.0 + i * 0.5, true, false);
        Snapshot spSnap = sp.sample(38.0, true, false);
        Pose spPose = SpiritBellKinematics.samplePose(spSnap, 38.0, true);
        sp.beginAction(Action.BASIC_1, 38.0, 8.2, 46.2, 0.0);
        Snapshot atkSnap = sp.sample(38.1, true, false);
        Pose atkPose = SpiritBellKinematics.samplePose(atkSnap, 38.1, true);
        a.assertTrue(atkSnap.blendAlpha() < 0.25 && spPose.grip().distanceTo(atkPose.grip()) < 0.05,
                "Yunsheng FP sprint -> attack smoothly blends from sprint pose: dist=" + spPose.grip().distanceTo(atkPose.grip()));
    }

    private static void verifyThirdPersonRigAndSeparation(ClientAssertions a) {
        Track idleTr = new Track();
        Snapshot idleSnap = idleTr.sample(10.0, false, false);
        SpiritBellHeldView.RigPose idleRig = SpiritBellHeldView.sampleRig(idleSnap, 0f, 0f, 10f, true);
        a.assertTrue(idleRig.mainX() <= -0.85f,
                "TP idle lifts bell forearm cleanly so bell clears ground: mainX=" + idleRig.mainX());

        // Check every action produces finite values.
        for (Action action : Action.values()) {
            if (action == Action.NONE) continue;
            Track tr = new Track();
            tr.beginAction(action, 0.0, action.duration, action.duration + 4.0, 0.5);
            for (int i = 0; i <= 8; i++) {
                double t = action.duration * i / 8.0;
                Snapshot s = tr.sample(t, false, false);
                SpiritBellHeldView.RigPose r = SpiritBellHeldView.sampleRig(s, 0f, 0f, (float) t, false);
                a.assertTrue(Float.isFinite(r.bodyYaw()) && Float.isFinite(r.mainX())
                                && Float.isFinite(r.bellSwingPitch()) && Float.isFinite(r.bellSwingRoll()),
                        "TP rig finite for " + action);
            }
        }

        // Q Enemy vs Q Ally visibly distinct in TP.
        Track qEnemy = new Track();
        qEnemy.beginAction(Action.Q_ENEMY, 0.0, Action.Q_ENEMY.duration, 10.0, 0.0);
        Track qAlly = new Track();
        qAlly.beginAction(Action.Q_ALLY, 0.0, Action.Q_ALLY.duration, 10.0, 0.0);
        var rE = SpiritBellHeldView.sampleRig(qEnemy.sample(4.0, false, false), 0f, 0f, 4f, true);
        var rA = SpiritBellHeldView.sampleRig(qAlly.sample(4.2, false, false), 0f, 0f, 4.2f, true);
        a.assertTrue(Math.abs(rE.bodyYaw() - rA.bodyYaw()) > 0.25f || Math.abs(rE.mainX() - rA.mainX()) > 0.20f,
                "TP Q_ENEMY and Q_ALLY have distinct silhouettes");

        // R-A Chorus & R-B Shelter abduct arms wide outside head/torso silhouette.
        Track ra = new Track();
        ra.beginAction(Action.RA_CHORUS, 0.0, 16.0, 20.0, 0.75);
        var rRa = SpiritBellHeldView.sampleRig(ra.sample(12.0, false, false), 0f, 0f, 12f, true);
        a.assertTrue(rRa.mainZ() >= 0.60f && rRa.offZ() <= -0.55f,
                "TP R-A chorus abducts both arms cleanly outside silhouette: mainZ=" + rRa.mainZ() + " offZ=" + rRa.offZ());

        Track rb = new Track();
        rb.beginAction(Action.RB_CAST, 0.0, Action.RB_CAST.duration, 14.0, 0.0);
        var rRb = SpiritBellHeldView.sampleRig(rb.sample(5.4, false, false), 0f, 0f, 5.4f, true);
        a.assertTrue(rRb.mainZ() >= 0.58f && rRb.offZ() <= -0.55f,
                "TP R-B shelter abducts both arms cleanly outside silhouette: mainZ=" + rRb.mainZ() + " offZ=" + rRb.offZ());
    }

    private static void verifyGarbAndChimeVfx(ClientAssertions a) {
        var frame = HeroGarbMotion.Frame.sample(24f, 0.4f, 0.1f, 0.5f, 0.2f, 0.8f, 0.0f, 0.5f, 0.0f);
        var legacy = HeroGarbRenderer.yunshengDynamicQuads(frame, true, true, false, true, true, false);
        var linked = HeroGarbRenderer.yunshengDynamicQuads(frame, false, false, false, false, false, false,
                new GarbDirective(0.85f, 0.90f, 0.80f, 0.90f, 0.0f));
        a.assertTrue(!legacy.isEmpty() && !linked.isEmpty(),
                "HeroGarbRenderer yunshengDynamicQuads preserves legacy & linked overloads");

        Matrix4f m = SpiritBellKinematics.modelMatrix(SpiritBellKinematics.IDLE, false, 0.0f, false);
        var ring = SpiritBellView.rimChimeRing(m, 0.8f, 0x8CEFD9, 12.0, false);
        var harmonic = SpiritBellView.covenantInspectHarmonic(m, 0.50, 12.0, false);
        a.assertTrue(!ring.isEmpty() && !harmonic.isEmpty(), "Bell rim chime ring & covenant harmonic generate quads");

        Track tr = new Track();
        tr.beginAction(Action.RA_BURST, 0.0, Action.RA_BURST.duration, 12.0, 0.0);
        var g = Track.garb(tr.sample(4.0, false, false));
        a.assertTrue(g.chimeEnergy() > 0.7f && g.craneSpread() > 0.7f && g.haloScale() > 0.7f,
                "Ultimate burst drives strong GarbDirective linkage");
        a.assertTrue(CovenantLink.STATE_LINKED == 1, "CovenantLink constants intact");
    }

    private static void verifyMatrixAndMirror(ClientAssertions a, Matrix4f right, Matrix4f left, String label) {
        float[] rBuf = new float[16];
        float[] lBuf = new float[16];
        right.get(rBuf);
        left.get(lBuf);
        for (int i = 0; i < 16; i++) {
            a.assertTrue(Float.isFinite(rBuf[i]) && Float.isFinite(lBuf[i]), "Finite matrix entries for " + label);
        }
        a.assertTrue(right.determinant() > 0.01f && left.determinant() > 0.01f,
                "Positive determinant (no inverted winding) for " + label);

        Vector3f[] anchors = {
                RING_LOCAL,
                SpiritBellKinematics.RIM_LOCAL,
                SpiritBellKinematics.SHELL_MID_LOCAL,
                SpiritBellKinematics.FOOT_LOCAL
        };
        for (Vector3f anchor : anchors) {
            Vector3f pr = right.transformPosition(new Vector3f(anchor));
            Vector3f pl = left.transformPosition(new Vector3f(anchor));
            a.assertTrue(pr.z <= -0.18f && pl.z <= -0.18f,
                    "Near-clip safety (z <= -0.18) for " + label + ": rz=" + pr.z + " lz=" + pl.z);
            a.assertTrue(Math.abs(pr.x + pl.x) < 1e-3f
                            && Math.abs(pr.y - pl.y) < 1e-3f
                            && Math.abs(pr.z - pl.z) < 1e-3f,
                    "Exact sagittal mirror for " + label + " r=" + pr + " l=" + pl);
        }
    }
}
