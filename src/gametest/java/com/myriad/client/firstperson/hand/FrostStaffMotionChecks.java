package com.myriad.client.firstperson.hand;

import com.myriad.client.ClientAssertions;
import com.myriad.client.firstperson.hand.FrostStaffHeldView.RigPose;
import com.myriad.client.firstperson.hand.FrostStaffKinematics.SolvedFrame;
import com.myriad.client.firstperson.hand.FrostStaffPoseTracker.Snapshot;
import com.myriad.client.firstperson.hand.FrostStaffPoseTracker.Track;
import com.myriad.network.payload.WeaponPosePayload.Move;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.world.phys.Vec3;

/**
 * 30/60/120 fps quantitative kinematics, bilateral sagittal mirror, crosshair clearance,
 * stale-receipt hit-stop fence, micro-motion attenuation, and third-person rig verification
 * for Hanze (霜部·寒泽).
 */
public final class FrostStaffMotionChecks {
    private static final Move[] ALL_MOVES = {
            Move.FIRST, Move.SECOND, Move.THIRD,
            Move.NEEDLE, Move.BOUNDARY, Move.CLEAVE,
            Move.LINE_READY, Move.IAI_RISE,
            Move.MOON_READY, Move.IAI_GUARD, Move.FINAL,
            Move.PURSUE,
            Move.FOLLOW_READY, Move.IAI_SWEEP, Move.RECAST_LIFT,
            Move.DOME
    };

    private FrostStaffMotionChecks() {}

    public static void verify(ClientAssertions a) {
        a.assertTrue(FrostStaffPoseTracker.HITSTOP_TICKS <= 3.0,
                "Hanze hit-stop must stay <= 150 ms (3 ticks)");
        a.assertTrue(FrostStaffView.maxCameraRollDeg() <= 0.72f,
                "Hanze camera roll cap must stay <= 0.72 deg");

        verifyIdleSprintAndInspect(a);
        verifyAllMovesAtMultiFps(a);
        verifyHitStopAndStaleFence(a);
        verifyMicroAttenuationAndInterrupts(a);
        verifyThirdPersonRigAndGarb(a);
    }

    private static void verifyIdleSprintAndInspect(ClientAssertions a) {
        Track track = new Track();
        Snapshot idle = track.sample(10.0, false, 0f, 0f, 0f);
        Snapshot idle2 = track.sample(10.0, false, 0f, 0f, 0f);
        a.assertTrue(idle.equals(idle2), "Hanze idle snapshot single-frame idempotence");

        SolvedFrame idleR = FrostStaffKinematics.solve(idle, false, 0f, false);
        SolvedFrame idleL = FrostStaffKinematics.solve(idle, true, 0f, false);
        checkFrame(a, idleR, idleL, "idle", true);

        // Ramp into sprint.
        Snapshot sprint = idle;
        for (int i = 1; i <= 20; i++) {
            sprint = track.sample(10.0 + i * 0.5, true, i * 0.8f, 0.9f, 0f);
        }
        a.assertTrue(sprint.sprintBlend() > 0.90f, "Hanze sprint blend converges smoothly");
        SolvedFrame sprintR = FrostStaffKinematics.solve(sprint, false, 0f, false);
        SolvedFrame sprintL = FrostStaffKinematics.solve(sprint, true, 0f, false);
        checkFrame(a, sprintR, sprintL, "sprint", true);
        a.assertTrue(idleR.crownCameraPos().distanceTo(sprintR.crownCameraPos()) > 0.25,
                "Hanze FP sprint silhouette clearly distinct from idle");

        // 72-tick inspect at 30 / 60 / 120 fps.
        track.reset();
        a.assertTrue(track.startInspect(100.0), "Hanze inspect starts cleanly from idle");
        a.assertTrue(!track.startInspect(105.0), "Duplicate Hanze inspect ignored while active");
        double maxCrownTravel = 0.0;
        for (int fps : new int[]{30, 60, 120}) {
            Track t = new Track();
            t.startInspect(100.0);
            int steps = (int) Math.ceil(FrostStaffPoseTracker.INSPECT_TICKS * fps / 20.0);
            for (int i = 0; i <= steps; i++) {
                double now = 100.0 + FrostStaffPoseTracker.INSPECT_TICKS * i / steps;
                Snapshot s = t.sample(now, false, 0f, 0f, 0f);
                SolvedFrame r = FrostStaffKinematics.solve(s, false, 0f, false);
                SolvedFrame l = FrostStaffKinematics.solve(s, true, 0f, false);
                checkFrame(a, r, l, "inspect@" + fps, true);
                a.assertTrue(r.staffMatrix().equals(FrostStaffKinematics.solve(s, false, 0f, false).staffMatrix(), 1e-6f),
                        "Hanze inspect solve idempotent");
                maxCrownTravel = Math.max(maxCrownTravel, r.crownCameraPos().distanceTo(idleR.crownCameraPos()));
            }
            Snapshot done = t.sample(100.0 + FrostStaffPoseTracker.INSPECT_TICKS + 0.1, false, 0f, 0f, 0f);
            a.assertTrue(done.inspectProgress() < 0.0, "Hanze inspect finishes cleanly at duration");
        }
        a.assertTrue(maxCrownTravel > 0.18, "Hanze inspect moves crown perceptibly");
    }

    private static void verifyAllMovesAtMultiFps(ClientAssertions a) {
        double tanHalfFov = Math.tan(Math.toRadians(35.0));
        for (Move m : ALL_MOVES) {
            double dur = FrostStaffPoseTracker.isHoldMove(m) ? 16.0 : FrostStaffPoseTracker.durationFor(m, 12);
            for (int fps : new int[]{30, 60, 120}) {
                Track t = new Track();
                t.receivePose(m, 100L, 100.0, (int) dur, m == Move.IAI_GUARD ? 0.0f : 0f, 1.0f);
                int steps = Math.max(8, (int) Math.ceil(dur * fps / 20.0));
                for (int i = 0; i <= steps; i++) {
                    double now = 100.0 + dur * i / steps;
                    if (m == Move.IAI_GUARD && i % 4 == 0) {
                        t.receivePose(Move.IAI_GUARD, 100L + i, now, 17, (float) i / steps, 1.0f);
                    }
                    Snapshot s = t.sample(now, false, 0f, 0f, 0f);
                    SolvedFrame r = FrostStaffKinematics.solve(s, false, 0f, false);
                    SolvedFrame l = FrostStaffKinematics.solve(s, true, 0f, false);
                    checkFrame(a, r, l, m.name() + "@" + fps, false);
                    double gripNdcY = r.gripCameraPos().y / (-r.gripCameraPos().z * tanHalfFov);
                    a.assertTrue(gripNdcY < -0.20, "Grip remains below screen center for " + m);
                }
            }
        }
    }

    private static void verifyHitStopAndStaleFence(ClientAssertions a) {
        Track t = new Track();
        // 1. Early receipt held until contactOpen triggers hit-stop immediately on frame 0 of window.
        t.receivePose(Move.CLEAVE, 200L, 200.0, 11, 0f, 1f);
        t.receiveImpactReceipt(201L, 200.5); // before contactOpen (0.24 * 11 = 2.64t)
        Snapshot before = t.sample(201.0, false, 0f, 0f, 0f);
        a.assertTrue(before.hitStopPulse() == 0.0, "Early receipt waits until contact window opens");
        Snapshot open = t.sample(202.8, false, 0f, 0f, 0f);
        a.assertTrue(open.hitStopPulse() > 0.15, "Held early receipt fires immediately on contact window open");

        // 2. Stale receipt from old swing cannot trigger hit-stop on a newly started move.
        t.receivePose(Move.PURSUE, 220L, 220.0, 12, 0f, 1f);
        t.receiveImpactReceipt(205L, 223.0); // stale stamp <= fence
        Snapshot afterStale = t.sample(223.5, false, 0f, 0f, 0f);
        a.assertTrue(afterStale.hitStopPulse() == 0.0, "Stale receipt rejected by stamp fence");

        // 3. Receipt arriving after contactClose is ignored and raises fence.
        t.receiveImpactReceipt(225L, 229.5); // progress = 9.5/12 = 0.79 > contactClose(0.60)
        Snapshot late = t.sample(229.5, false, 0f, 0f, 0f);
        a.assertTrue(late.hitStopPulse() == 0.0, "Late receipt after contactClose ignored");
    }

    private static void verifyMicroAttenuationAndInterrupts(ClientAssertions a) {
        Track t = new Track();
        t.receivePose(Move.IAI_SWEEP, 300L, 300.0, 14, 0f, 1f);
        Snapshot active = t.sample(300.0, false, 0f, 0f, 0f);
        for (int i = 1; i <= 20; i++) {
            active = t.sample(300.0 + i * 0.5, false, 0f, 0f, 0f);
        }
        a.assertTrue(active.microWeight() < 0.30f, "Micro-motion attenuates toward 0.19 during active casts");

        // Sprint interrupts inspect; active cast interrupts inspect.
        t.reset();
        a.assertTrue(t.startInspect(400.0), "Inspect starts for sprint-cancel check");
        Snapshot afterSprint = t.sample(405.0, true, 1f, 1f, 0f);
        a.assertTrue(afterSprint.inspectProgress() < 0.0, "Sprinting cancels inspect cleanly");

        t.reset();
        a.assertTrue(t.startInspect(500.0), "Inspect starts for cast-interrupt check");
        t.receivePose(Move.FIRST, 510L, 510.0, 8, 0f, 1f);
        Snapshot afterCast = t.sample(510.5, false, 0f, 0f, 0f);
        a.assertTrue(afterCast.inspectProgress() < 0.0 && afterCast.move() == Move.FIRST,
                "Active cast interrupts inspect cleanly");

        t.interrupt(511.0);
        Snapshot afterInterrupt = t.sample(511.0, false, 0f, 0f, 0f);
        a.assertTrue(afterInterrupt.move() == null && afterInterrupt.inspectProgress() < 0.0,
                "Interrupt/stun clears active move and inspect immediately");
    }

    private static void verifyThirdPersonRigAndGarb(ClientAssertions a) {
        Track t = new Track();
        Snapshot idleSnap = t.sample(10.0, false, 0f, 0f, 0f);
        RigPose rIdle = FrostStaffHeldView.sampleRig(idleSnap, false);
        checkRigFinite(a, rIdle, "tp-idle");

        Snapshot sprintSnap = idleSnap;
        for (int i = 1; i <= 20; i++) {
            sprintSnap = t.sample(10.0 + i * 0.5, true, i * 0.7f, 0.9f, 0f);
            RigPose stepRig = FrostStaffHeldView.sampleRig(sprintSnap, false);
            checkRigFinite(a, stepRig, "tp-sprint-step-" + i);
            a.assertTrue(stepRig.wristPitch() >= 0.95f && stepRig.wristPitch() <= 2.55f,
                    "Hanze sprint transition never crosses wristPitch=0 (no forearm/shoulder pierce): "
                            + stepRig.wristPitch());
        }
        RigPose rSprint = FrostStaffHeldView.sampleRig(sprintSnap, false);
        checkRigFinite(a, rSprint, "tp-sprint");
        a.assertTrue(rigDist(rIdle, rSprint) > 1.2f, "TP sprint rig clearly distinct from TP idle");

        // Verify reverse sprint -> idle transition also keeps wristPitch strictly positive.
        Snapshot stopSnap = sprintSnap;
        for (int i = 1; i <= 20; i++) {
            stopSnap = t.sample(20.0 + i * 0.5, false, 0f, 0f, 0f);
            RigPose stepRig = FrostStaffHeldView.sampleRig(stopSnap, false);
            a.assertTrue(stepRig.wristPitch() >= 0.95f && stepRig.wristPitch() <= 2.55f,
                    "Hanze sprint-to-idle transition keeps safe positive wristPitch: " + stepRig.wristPitch());
        }

        Set<String> signatures = new HashSet<>();
        for (Move m : ALL_MOVES) {
            Track mt = new Track();
            double dur = FrostStaffPoseTracker.isHoldMove(m) ? 16.0 : FrostStaffPoseTracker.durationFor(m, 12);
            mt.receivePose(m, 50L, 50.0, (int) dur, m == Move.IAI_GUARD ? 0.85f : 0f, 1f);
            double peakTick = FrostStaffPoseTracker.isHoldMove(m) ? 58.0 : 50.0 + dur * 0.40;
            Snapshot ms = mt.sample(peakTick, false, 0f, 0f, 0f);
            RigPose mr = FrostStaffHeldView.sampleRig(ms, false);
            checkRigFinite(a, mr, "tp-" + m.name());
            a.assertTrue(rigDist(rIdle, mr) > 0.35f, "TP rig for " + m + " differs from idle");
            signatures.add(String.format("%.1f:%.1f:%.1f:%.1f", mr.bodyYaw(), mr.mainX(), mr.offX(), mr.wristPitch()));

            // Verify garb directive responds appropriately to signature skill classes.
            if (m == Move.IAI_GUARD) a.assertTrue(ms.garb().chargeWeight() > 0.6f, "E-A charge drives garb chargeWeight");
            if (m == Move.PURSUE || m == Move.CLEAVE) a.assertTrue(ms.garb().lanceWeight() > 0.5f, m + " drives garb lanceWeight");
            if (m == Move.IAI_RISE || m == Move.DOME) a.assertTrue(ms.garb().barrierWeight() > 0.5f, m + " drives garb barrierWeight");
            if (m == Move.IAI_SWEEP || m == Move.RECAST_LIFT) a.assertTrue(ms.garb().ultWeight() > 0.5f, m + " drives garb ultWeight");
        }
        a.assertTrue(signatures.size() >= 12, "TP combat moves have rich distinct silhouettes: " + signatures.size());

        // Inspect TP rig check.
        Track it = new Track();
        it.startInspect(10.0);
        Snapshot is = it.sample(35.0, false, 0f, 0f, 0f);
        RigPose ri = FrostStaffHeldView.sampleRig(is, false);
        checkRigFinite(a, ri, "tp-inspect");
        a.assertTrue(rigDist(rIdle, ri) > 0.6f && is.garb().inspectWeight() > 0.7f,
                "TP inspect pose and garb linkage distinct from idle");
    }

    private static void checkFrame(ClientAssertions a, SolvedFrame r, SolvedFrame l, String label, boolean checkCrosshair) {
        a.assertTrue(r.staffMatrix().isFinite() && l.staffMatrix().isFinite(), label + " finite matrices");
        a.assertTrue(r.staffMatrix().determinant() > 0f && l.staffMatrix().determinant() > 0f,
                label + " positive-handed determinant");
        a.assertTrue(r.gripCameraPos().z <= -0.25 && r.crownCameraPos().z < -0.14,
                label + " clears near plane");
        assertMirror(a, r.gripCameraPos(), l.gripCameraPos(), label + " grip mirror");
        assertMirror(a, r.crownCameraPos(), l.crownCameraPos(), label + " crown mirror");
        assertMirror(a, r.tipCameraPos(), l.tipCameraPos(), label + " tip mirror");

        if (checkCrosshair) {
            double tanHalf = Math.tan(Math.toRadians(35.0));
            for (Vec3 pt : new Vec3[]{r.gripCameraPos(), r.crownCameraPos()}) {
                double ndcX = pt.x / (-pt.z * tanHalf * (16.0 / 9.0));
                double ndcY = pt.y / (-pt.z * tanHalf);
                boolean insideCrosshairBox = Math.abs(ndcX) < 0.08 && Math.abs(ndcY) < 0.11;
                a.assertTrue(!insideCrosshairBox,
                        label + " must keep crosshair clear; pt=" + pt + " ndc=(" + ndcX + "," + ndcY + ")");
            }
        }
    }

    private static void assertMirror(ClientAssertions a, Vec3 r, Vec3 l, String label) {
        a.assertTrue(Math.abs(r.x + l.x) < 1e-4 && Math.abs(r.y - l.y) < 1e-4 && Math.abs(r.z - l.z) < 1e-4,
                label + " mismatch: R=" + r + " L=" + l);
    }

    private static void checkRigFinite(ClientAssertions a, RigPose r, String label) {
        a.assertTrue(Float.isFinite(r.bodyYaw()) && Float.isFinite(r.bodyPitch()) && Float.isFinite(r.bodyRoll())
                        && Float.isFinite(r.mainX()) && Float.isFinite(r.mainY()) && Float.isFinite(r.mainZ())
                        && Float.isFinite(r.offX()) && Float.isFinite(r.offY()) && Float.isFinite(r.offZ())
                        && Float.isFinite(r.stride())
                        && Float.isFinite(r.wristPitch()) && Float.isFinite(r.wristYaw()) && Float.isFinite(r.wristRoll()),
                label + " TP rig finite");
    }

    private static float rigDist(RigPose a, RigPose b) {
        return Math.abs(a.bodyYaw() - b.bodyYaw())
                + Math.abs(a.bodyPitch() - b.bodyPitch())
                + Math.abs(a.mainX() - b.mainX())
                + Math.abs(a.mainY() - b.mainY())
                + Math.abs(a.offX() - b.offX())
                + Math.abs(a.wristPitch() - b.wristPitch());
    }
}
