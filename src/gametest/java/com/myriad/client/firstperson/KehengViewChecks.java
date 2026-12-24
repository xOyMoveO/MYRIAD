package com.myriad.client.firstperson;

import com.myriad.client.firstperson.ranged.KehengRapierPose;
import com.myriad.client.firstperson.ranged.KehengRapierPose.Controller;
import com.myriad.client.firstperson.ranged.KehengRapierPose.Stroke;
import net.minecraft.gametest.framework.GameTestHelper;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Numerical ADR 0009 verification gate for Keheng's first-person rapier kinematics:
 * 30/60/120 fps sampling, low-guard lunge -> tip pause -> wrist-roll recovery,
 * near-clip & reticle clearance, sagittal left-hand symmetry, hit-stop receipt fence & reset.
 */
public final class KehengViewChecks {
    private KehengViewChecks() {}

    public static void run(GameTestHelper h) {
        verifyStrokePhasesAndFrameRates(h);
        verifySagittalLeftHandMirroring(h);
        verifyContactHitStopAndStaleFence(h);
        verifyInterruptAndResetCleanup(h);
        System.out.println("[MYRIAD-KEHENG-FP] PASS: 30/60/120fps rapier phases, tip pause, wrist-roll clearance, sagittal mirroring, hit-stop fence and cleanup");
    }

    private static void verifyStrokePhasesAndFrameRates(GameTestHelper h) {
        Matrix4f identity = new Matrix4f();
        for (int fps : new int[]{30, 60, 120}) {
            double dt = 20.0 / fps;
            Controller c = new Controller();
            c.attack(100.0, 12.0f);
            double prevMaxForward = 0;
            for (double t = 100.0; t <= 114.0; t += dt) {
                Stroke s = c.sample(t);
                // Single-frame idempotency: querying the same timestamp twice produces exact equality.
                h.assertTrue(s.equals(c.sample(t)), "Single-frame idempotent sampling at fps=" + fps);
                Matrix4f wrist = KehengRapierPose.wristMatrix(false, s, identity, 0f, 0f);
                Matrix4f item = KehengRapierPose.itemMatrix(false, s, wrist, 0f);
                Vector3f grip = KehengRapierPose.gripPosition(wrist);
                Vector3f tip = KehengRapierPose.tipPosition(item);
                assertFinite(h, grip, "grip fps=" + fps);
                assertFinite(h, tip, "tip fps=" + fps);
                h.assertTrue(grip.z < -0.55f && tip.z < -0.40f,
                        "Grip and tip stay safely in front of near clip plane; grip.z=" + grip.z + " tip.z=" + tip.z);
                prevMaxForward = Math.min(prevMaxForward, s.z());
            }
            h.assertTrue(prevMaxForward <= -0.29f, "Rapier reaches forward lunge peak at fps=" + fps);
        }

        Controller c = new Controller();
        c.attack(200.0, 12.0f);
        Stroke ready = c.sample(200.0 + KehengRapierPose.READY_END);
        h.assertTrue(ready.y() < -0.02f && ready.z() > 0.04f,
                "Ready phase gathers in low guard before thrusting; ready=" + ready);

        Stroke hit = c.sample(200.0 + KehengRapierPose.HIT_END);
        h.assertTrue(hit.z() < -0.25f && hit.aim() >= 0.94f,
                "Thrust reaches peak forward alignment at HIT_END; hit=" + hit);

        Stroke pauseMid = c.sample(200.0 + (KehengRapierPose.HIT_END + KehengRapierPose.PAUSE_END) * 0.5);
        Stroke pauseEnd = c.sample(200.0 + KehengRapierPose.PAUSE_END - 0.01);
        h.assertTrue(Math.abs(pauseEnd.z() - hit.z()) < 0.05f && pauseMid.aim() >= 0.96f,
                "Blade tip holds steady pause at peak extension before retracting; hit=" + hit + " pauseEnd=" + pauseEnd);

        // Wrist-roll recovery dips low and rolls clearly outside center reticle.
        double dur = com.myriad.client.firstperson.MeleeStrokeTiming.recovery(12.0f);
        double recoveryMidAge = KehengRapierPose.PAUSE_END + (dur - KehengRapierPose.PAUSE_END) * 0.34;
        Stroke wristTurn = c.sample(200.0 + recoveryMidAge);
        h.assertTrue(wristTurn.roll() < -0.45f && wristTurn.y() < -0.08f && wristTurn.x() > 0.03f,
                "Recovery performs clear low-outward wrist-roll back to guard; wristTurn=" + wristTurn);
        Vector3f turnGrip = KehengRapierPose.gripPosition(KehengRapierPose.wristMatrix(false, wristTurn, identity, 0f, 0f));
        Vector3f restGrip = KehengRapierPose.gripPosition(KehengRapierPose.wristMatrix(false, KehengRapierPose.REST, identity, 0f, 0f));
        h.assertTrue(Math.abs(turnGrip.x) > 0.45f && Math.abs(restGrip.x) > 0.50f,
                "Rest and recovery stay clear of center crosshair; turnGrip.x=" + turnGrip.x + " restGrip.x=" + restGrip.x);

        // Post-recovery returns cleanly to REST.
        h.assertTrue(c.sample(220.0).equals(KehengRapierPose.REST), "Completed stroke settles at REST");
    }

    private static void verifySagittalLeftHandMirroring(GameTestHelper h) {
        Matrix4f identity = new Matrix4f();
        Stroke[] phases = {
                KehengRapierPose.REST,
                KehengRapierPose.READY,
                KehengRapierPose.HIT,
                KehengRapierPose.PAUSE,
                KehengRapierPose.WRIST_TURN
        };
        for (Stroke s : phases) {
            Matrix4f rWrist = KehengRapierPose.wristMatrix(false, s, identity, 0f, 0f);
            Matrix4f lWrist = KehengRapierPose.wristMatrix(true, s, identity, 0f, 0f);
            Vector3f rGrip = KehengRapierPose.gripPosition(rWrist);
            Vector3f lGrip = KehengRapierPose.gripPosition(lWrist);
            h.assertTrue(Math.abs(lGrip.x + rGrip.x) < 1e-5f
                            && Math.abs(lGrip.y - rGrip.y) < 1e-5f
                            && Math.abs(lGrip.z - rGrip.z) < 1e-5f,
                    "Left-hand grip mirrors sagittally; R=" + rGrip + " L=" + lGrip);

            Vector3f rTip = KehengRapierPose.tipPosition(KehengRapierPose.itemMatrix(false, s, rWrist, 0f));
            Vector3f lTip = KehengRapierPose.tipPosition(KehengRapierPose.itemMatrix(true, s, lWrist, 0f));
            h.assertTrue(Math.abs(lTip.x + rTip.x) < 1e-4f
                            && Math.abs(lTip.y - rTip.y) < 1e-4f
                            && Math.abs(lTip.z - rTip.z) < 1e-4f,
                    "Left-hand blade tip mirrors sagittally; R=" + rTip + " L=" + lTip);
        }
    }

    private static void verifyContactHitStopAndStaleFence(GameTestHelper h) {
        // Whiff has zero hit-stop.
        Controller whiff = new Controller();
        whiff.attack(300.0, 12.0f);
        h.assertTrue(!whiff.isHitStopped(301.2), "Whiff swing must not trigger hit-stop");
        h.assertTrue(Math.abs(whiff.effectiveAge(301.5) - 1.5) < 1e-6, "Whiff advances unmodified");

        // Confirmed hit inside contact window triggers bounded hit-stop (1.2 ticks = 60ms <= 150ms).
        Controller hit = new Controller();
        hit.attack(400.0, 12.0f);
        h.assertTrue(hit.contact(401L, 401.1), "Valid basic contact inside window accepted");
        h.assertTrue(hit.isHitStopped(401.6), "Hit-stop is active during contact freeze");
        double frozenStart = hit.effectiveAge(401.1);
        double frozenMid = hit.effectiveAge(401.8);
        h.assertTrue(Math.abs(frozenMid - frozenStart) < 1e-6,
                "Weapon visual age freezes cleanly during local hit-stop");
        h.assertTrue(!hit.isHitStopped(402.5), "Hit-stop releases after HIT_STOP_TICKS (<= 150ms)");
        double afterRelease = hit.effectiveAge(403.0);
        h.assertTrue(Math.abs(afterRelease - (3.0 - KehengRapierPose.HIT_STOP_TICKS)) < 1e-6,
                "Post-hit-stop resumes continuously without jump");

        // Duplicate or stale receipt on next stroke is rejected by fence.
        h.assertTrue(!hit.contact(401L, 401.5), "Duplicate contact stamp rejected");
        hit.attack(415.0, 12.0f);
        h.assertTrue(!hit.contact(401L, 416.0), "Stale contact stamp from prior swing rejected on next swing");
        h.assertTrue(!hit.isHitStopped(416.2), "Next swing is unpolluted by stale receipt");

        // Early receipt before CONTACT_OPEN is queued until CONTACT_OPEN.
        Controller early = new Controller();
        early.attack(500.0, 12.0f);
        h.assertTrue(early.contact(500L, 500.1), "Early contact queued");
        h.assertTrue(!early.isHitStopped(500.2), "Early contact waits until CONTACT_OPEN");
        early.effectiveAge(500.4);
        h.assertTrue(early.isHitStopped(500.6), "Queued early contact triggers once CONTACT_OPEN opens");
    }

    private static void verifyInterruptAndResetCleanup(GameTestHelper h) {
        Controller c = new Controller();
        c.attack(600.0, 12.0f);
        c.contact(601L, 601.0);
        Stroke atInterrupt = c.sample(601.2);
        c.interrupt(601.2);
        h.assertTrue(!c.isHitStopped(601.3), "Interrupt immediately clears hit-stop");
        h.assertTrue(c.sample(601.2).equals(atInterrupt), "Interrupt blends continuously from current pose");
        h.assertTrue(c.sample(604.5).equals(KehengRapierPose.REST), "Interrupted pose relaxes cleanly to REST");
        h.assertTrue(!c.contact(601L, 602.0), "Post-interrupt stale contact fence rejects old receipt");

        c.attack(700.0, 12.0f);
        c.resetAll();
        h.assertTrue(!c.isActive(700.5) && c.sample(700.5).equals(KehengRapierPose.REST),
                "resetAll immediately clears active stroke and hit-stop state");
    }

    private static void assertFinite(GameTestHelper h, Vector3f v, String label) {
        h.assertTrue(Float.isFinite(v.x) && Float.isFinite(v.y) && Float.isFinite(v.z), "Finite vector: " + label);
    }
}
