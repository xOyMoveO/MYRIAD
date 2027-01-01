package com.myriad.client.firstperson.dagger;

import com.myriad.client.ClientAssertions;
import com.myriad.client.firstperson.dagger.OperaKinematics.FramePose;
import com.myriad.client.firstperson.dagger.OperaKinematics.Pose6;
import com.myriad.client.firstperson.dagger.OperaPoseTracker.Action;
import com.myriad.client.firstperson.dagger.OperaPoseTracker.Snapshot;
import com.myriad.client.firstperson.dagger.OperaPoseTracker.Track;
import com.myriad.network.payload.WeaponPosePayload.Move;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Quantitative ADR 0009 motion checks for Huzuo & Huwei (诡戏双生·胡作、胡为) at 30 / 60 / 120 fps:
 * finiteness, near-plane safety, exact sagittal left-hand mirroring, crosshair clearance across
 * idle/sprint/inspect, single-frame idempotence, stale-receipt hit-stop fencing, micro-motion
 * attenuation, and third-person rig distinctness across both twins and all actions.
 */
public final class OperaMotionChecks {
    private OperaMotionChecks() {}

    public static void verify(ClientAssertions a) {
        verifyMoveMapping(a);
        verifyMultiFpsKinematics(a);
        verifyIdleSprintInspectClearance(a);
        verifyHitStopAndStaleFence(a);
        verifyIdempotenceAndMicroAttenuation(a);
        verifyThirdPersonRig(a);
        verifyControlBeats(a);
    }

    private static void verifyControlBeats(ClientAssertions a) {
        for (boolean wei:new boolean[]{false,true}) {
            for (var act:new Action[]{Action.W_LAND,Action.E1_DASH,Action.E2_MASK,
                    Action.R1_PHASE_1,Action.R1_PHASE_2,Action.R1_FINALE,Action.R2_SCATTER}) {
                if (wei && (act==Action.W_LAND || act==Action.E1_DASH || act==Action.E2_MASK)) continue;
                for (double phase:new double[]{.18,.38,.66,.85}) {
                    Snapshot snap=new Snapshot(wei,false,act,phase,1,-1,0,0,0,0,.19,10);
                    var pose=OperaKinematics.sample(snap,false,false,0f);
                    if (pose.mask().visible()) checkCrosshairClear(a,pose.mask(),act+" mask");
                    checkRigFinite(a,OperaHeldView.sampleRig(snap,false),act+" stage pose");
                }
            }
            for (Action[] pair:new Action[][]{{Action.W_LAND,Action.W_SWAP},
                    {Action.R1_PHASE_1,Action.BASIC_1},{Action.R1_PHASE_2,Action.BASIC_2},
                    {Action.R1_FINALE,Action.BASIC_3},{Action.R2_SCATTER,Action.SOLO_CURTAIN}}) {
                if (wei && pair[0]==Action.W_LAND) continue;
                var first=new Snapshot(wei,false,pair[0],.31,1,-1,0,0,0,0,.19,10);
                var second=new Snapshot(wei,false,pair[1],.31,1,-1,0,0,0,0,.19,10);
                a.assertTrue(!OperaHeldView.sampleRig(first,false).equals(OperaHeldView.sampleRig(second,false)),
                        "Distinct third-person beat "+pair[0]);
                a.assertTrue(!OperaKinematics.sample(first,false,false,0).mainWeapon().equals(
                        OperaKinematics.sample(second,false,false,0).mainWeapon()),"Distinct FP beat "+pair[0]);
            }
        }
    }

    private static void verifyMoveMapping(ClientAssertions a) {
        a.assertTrue(OperaPoseTracker.mapMove(Move.FIRST) == Action.BASIC_1, "FIRST maps to BASIC_1");
        a.assertTrue(OperaPoseTracker.mapMove(Move.SECOND) == Action.BASIC_2, "SECOND maps to BASIC_2");
        a.assertTrue(OperaPoseTracker.mapMove(Move.FINAL) == Action.BASIC_3, "FINAL maps to BASIC_3");
        a.assertTrue(OperaPoseTracker.mapMove(Move.NEEDLE) == Action.Q_CAST, "NEEDLE maps to Q_CAST");
        a.assertTrue(OperaPoseTracker.mapMove(Move.CLOSE_FIELD) == Action.Q_RECAST, "CLOSE_FIELD maps to Q_RECAST");
        a.assertTrue(OperaPoseTracker.mapMove(Move.IAI_SPAWN) == Action.W_CAST, "IAI_SPAWN maps to W_CAST");
        a.assertTrue(OperaPoseTracker.mapMove(Move.DROP_FIELD) == Action.W_LAND, "Paper landing has its own motion");
        a.assertTrue(OperaPoseTracker.mapMove(Move.STEP) == Action.W_SWAP, "STEP maps to W_SWAP");
        a.assertTrue(OperaPoseTracker.mapMove(Move.PURSUE) == Action.E1_DASH, "PURSUE maps to E1_DASH");
        a.assertTrue(OperaPoseTracker.mapMove(Move.IAI_WATCH) == Action.E2_MASK, "IAI_WATCH maps to E2_MASK");
        a.assertTrue(OperaPoseTracker.mapMove(Move.LINE_READY) == Action.R1_OPEN, "LINE_READY maps to R1_OPEN");
        a.assertTrue(OperaPoseTracker.mapMove(Move.THIRD) == Action.R1_PHASE_1, "THIRD maps to R1_PHASE_1");
        a.assertTrue(OperaPoseTracker.mapMove(Move.CLEAVE) == Action.R1_PHASE_2, "CLEAVE maps to R1_PHASE_2");
        a.assertTrue(OperaPoseTracker.mapMove(Move.IAI_WIN) == Action.R1_FINALE, "IAI_WIN maps to R1_FINALE");
        a.assertTrue(OperaPoseTracker.mapMove(Move.RECAST_LIFT) == Action.R2_TOSS, "RECAST_LIFT maps to R2_TOSS");
        a.assertTrue(OperaPoseTracker.mapMove(Move.DOME) == Action.R2_SCATTER, "DOME maps to R2_SCATTER");
        a.assertTrue(OperaPoseTracker.mapMove(Move.IAI_DASH) == Action.SOLO_HUNT, "IAI_DASH maps to SOLO_HUNT");
        a.assertTrue(OperaPoseTracker.mapMove(Move.SHEATHE) == Action.SOLO_CURTAIN, "SHEATHE maps to SOLO_CURTAIN");
        a.assertTrue(OperaPoseTracker.mapMove(Move.IAI_PICK) == Action.SWAP_ARRIVE, "IAI_PICK maps to SWAP_ARRIVE");
    }

    private static void verifyMultiFpsKinematics(ClientAssertions a) {
        int[] fpsList = {30, 60, 120};
        for (boolean wei : new boolean[]{false, true}) {
            for (Action act : Action.values()) {
                for (int fps : fpsList) {
                    Track track = new Track();
                    double dt = 20.0 / fps;
                    track.trigger(act, 0.0, act.defaultTicks, 1.0);
                    int steps = (int) Math.ceil(act.defaultTicks / dt) + 2;
                    for (int i = 0; i <= steps; i += Math.max(1, steps / 6)) {
                        double now = i * dt;
                        Snapshot snap = track.sample(now, wei, false, false, false, 0.0, false);
                        FramePose right = OperaKinematics.sample(snap, false, false, 0f);
                        FramePose left = OperaKinematics.sample(snap, true, false, 0f);
                        checkPose6Finite(a, right.mainWeapon(), "R main " + act + " wei=" + wei);
                        checkPose6Finite(a, left.mainWeapon(), "L main " + act + " wei=" + wei);
                        checkSagittalMirror(a, right.mainWeapon(), left.mainWeapon(), "mirror main " + act);
                        if (wei) {
                            a.assertTrue(right.offWeapon().visible(), "Wei off-weapon visible for " + act);
                            checkPose6Finite(a, right.offWeapon(), "R off " + act);
                            checkSagittalMirror(a, right.offWeapon(), left.offWeapon(), "mirror off " + act);
                        } else {
                            a.assertTrue(!right.offWeapon().visible(), "Zuo off-weapon hidden for " + act);
                        }
                        if (right.mask().visible()) {
                            checkPose6Finite(a, right.mask(), "R mask " + act);
                            checkSagittalMirror(a, right.mask(), left.mask(), "mirror mask " + act);
                        }
                        a.assertTrue(Math.abs(right.cameraRollDeg()) <= 0.56f, "camera roll <= 0.56 deg");
                        a.assertTrue(Math.abs(right.cameraPitchDeg()) <= 0.46f, "camera pitch <= 0.46 deg");
                    }
                }
            }
        }
    }

    private static void verifyIdleSprintInspectClearance(ClientAssertions a) {
        for (boolean wei : new boolean[]{false, true}) {
            // Idle crosshair clearance (right & left).
            Snapshot idleSnap = new Snapshot(wei, false, null, 0, 0, -1, 0, 0, 0, 0, 1, 42.0);
            for (boolean left : new boolean[]{false, true}) {
                FramePose f = OperaKinematics.sample(idleSnap, left, false, 0f);
                checkCrosshairClear(a, f.mainWeapon(), "idle main wei=" + wei + " left=" + left);
                if (wei) checkCrosshairClear(a, f.offWeapon(), "idle off wei=" + wei + " left=" + left);
            }

            // Sprint distinctly lowers & sweeps back relative to idle, remaining crosshair-clear.
            Snapshot sprintSnap = new Snapshot(wei, false, null, 0, 0, -1, 1.0, 0, 0, 0, 1, 42.0);
            FramePose fIdle = OperaKinematics.sample(idleSnap, false, false, 0f);
            FramePose fSprint = OperaKinematics.sample(sprintSnap, false, false, 0f);
            a.assertTrue(fSprint.mainWeapon().pos().y < fIdle.mainWeapon().pos().y - 0.05f,
                    "sprint lowers main weapon wei=" + wei);
            checkCrosshairClear(a, fSprint.mainWeapon(), "sprint main wei=" + wei);

            // 78-tick Inspect: companion mask emerges cleanly, crosshair stays clear throughout.
            boolean sawMask = false;
            for (int k = 0; k <= 26; k++) {
                double p = k / 26.0;
                Snapshot insp = new Snapshot(wei, false, null, 0, 0, p, 0, 0, 0, 0, 0.19, 100.0 + p * OperaPoseTracker.INSPECT_TICKS);
                FramePose fr = OperaKinematics.sample(insp, false, false, 0f);
                FramePose fl = OperaKinematics.sample(insp, true, false, 0f);
                checkCrosshairClear(a, fr.mainWeapon(), "inspect main wei=" + wei + " p=" + p);
                checkSagittalMirror(a, fr.mainWeapon(), fl.mainWeapon(), "inspect mirror wei=" + wei);
                if (wei) checkCrosshairClear(a, fr.offWeapon(), "inspect off wei=" + wei + " p=" + p);
                if (fr.mask().visible()) {
                    sawMask = true;
                    checkCrosshairClear(a, fr.mask(), "inspect mask wei=" + wei + " p=" + p);
                    checkSagittalMirror(a, fr.mask(), fl.mask(), "inspect mask mirror wei=" + wei);
                }
            }
            a.assertTrue(sawMask, "inspect displays companion twin mask for wei=" + wei);
        }
    }

    private static void verifyHitStopAndStaleFence(ClientAssertions a) {
        a.assertTrue(OperaPoseTracker.HITSTOP_TICKS <= OperaPoseTracker.HITSTOP_MAX_TICKS, "hit-stop <= 150 ms");

        // Early receipt holds until contactOpen, then triggers hit-stop.
        Track t = new Track();
        t.trigger(Action.BASIC_1, 10.0, 10.0, 1.0);
        boolean staged = t.receiveContact(100L, 10.5, false); // p=0.05 < contactOpen=0.14
        a.assertTrue(staged, "early receipt staged");
        Snapshot beforeOpen = t.sample(11.0, true, false, false, false, 0.0, false);
        a.assertTrue(beforeOpen.hitStopPulse() == 0.0, "no hit-stop before contactOpen");
        Snapshot atOpen = t.sample(12.2, true, false, false, false, 0.0, false);
        a.assertTrue(atOpen.hitStopPulse() > 0.0, "held early receipt triggers hit-stop in contact window");

        // Stale stamp <= 100L rejected even inside a brand new swing.
        t.trigger(Action.BASIC_2, 25.0, 10.0, 1.0);
        boolean staleAccepted = t.receiveContact(100L, 27.5, false);
        a.assertTrue(!staleAccepted, "stale receipt stamp rejected on next swing");
        Snapshot noStale = t.sample(28.0, true, false, false, false, 0.0, false);
        a.assertTrue(noStale.hitStopPulse() == 0.0, "stale receipt never triggers hit-stop");

        // Late receipt after contactClose rejected and advances fence.
        boolean lateAccepted = t.receiveContact(120L, 33.0, false); // p=0.80 > contactClose=0.56
        a.assertTrue(!lateAccepted, "late receipt after contactClose discarded");
        t.trigger(Action.BASIC_3, 40.0, 13.0, 1.0);
        a.assertTrue(!t.receiveContact(115L, 43.0, false), "fence blocks older receipt after late discard");
        a.assertTrue(t.receiveContact(130L, 43.5, false), "fresh receipt accepted on BASIC_3");
    }

    private static void verifyIdempotenceAndMicroAttenuation(ClientAssertions a) {
        Track t = new Track();
        t.trigger(Action.Q_CAST, 10.0, 12.0, 1.0);
        Snapshot first = t.sample(13.5, false, false, true, false, 0.0, false);
        Snapshot repeat = t.sample(13.5, false, false, true, false, 0.0, false);
        a.assertTrue(Math.abs(first.actionProgress() - repeat.actionProgress()) < 1e-9, "same-frame progress idempotent");
        a.assertTrue(Math.abs(first.sprintWeight() - repeat.sprintWeight()) < 1e-9, "same-frame sprint idempotent");
        a.assertTrue(Math.abs(first.microWeight() - repeat.microWeight()) < 1e-9, "same-frame microWeight idempotent");

        // Step across active swing and verify microWeight attenuates toward 0.19.
        Snapshot endActive = first;
        for (int i = 1; i <= 8; i++) {
            endActive = t.sample(13.5 + i * 0.6, false, false, false, false, 0.0, false);
        }
        a.assertTrue(endActive.microWeight() < 0.35, "microWeight attenuates during active action");

        // FP sprint -> attack transition continuity: attacking directly from sprint decays sprintWeight smoothly.
        Track spTrack = new Track();
        Snapshot spSnap = spTrack.sample(20.0, false, false, true, false, 0.0, false);
        FramePose spPose = OperaKinematics.sample(spSnap, false, false, 0f);
        spTrack.trigger(Action.BASIC_1, 20.0, 10.0, 1.0);
        Snapshot atkSnap = spTrack.sample(20.25, false, false, true, false, 0.0, false);
        FramePose atkPose = OperaKinematics.sample(atkSnap, false, false, 0f);
        a.assertTrue(atkSnap.sprintWeight() > 0.70, "Huzuo sprintWeight decays smoothly on attack entry: " + atkSnap.sprintWeight());
        a.assertTrue(spPose.mainWeapon().pos().distance(atkPose.mainWeapon().pos()) < 0.08f,
                "Huzuo FP sprint -> attack has no frame-0 snap: dist=" + spPose.mainWeapon().pos().distance(atkPose.mainWeapon().pos()));
    }

    private static void verifyThirdPersonRig(ClientAssertions a) {
        Snapshot zuoIdle = new Snapshot(false, false, null, 0, 0, -1, 0, 0, 0, 0, 1, 10.0);
        Snapshot weiIdle = new Snapshot(true, false, null, 0, 0, -1, 0, 0, 0, 0, 1, 10.0);
        Snapshot zuoSprint = new Snapshot(false, false, null, 0, 0, -1, 1, 0, 0, 0, 1, 10.0);
        Snapshot weiSprint = new Snapshot(true, false, null, 0, 0, -1, 1, 0, 0, 0, 1, 10.0);

        var rZuoIdle = OperaHeldView.sampleRig(zuoIdle, false);
        var rWeiIdle = OperaHeldView.sampleRig(weiIdle, false);
        var rZuoSprint = OperaHeldView.sampleRig(zuoSprint, false);
        var rWeiSprint = OperaHeldView.sampleRig(weiSprint, false);

        checkRigFinite(a, rZuoIdle, "TP zuo idle");
        checkRigFinite(a, rWeiIdle, "TP wei idle");
        checkRigFinite(a, rZuoSprint, "TP zuo sprint");
        checkRigFinite(a, rWeiSprint, "TP wei sprint");

        // Sprint must sweep main arm backward (mainX > 0.3) and pitch body forward.
        a.assertTrue(rZuoSprint.mainX() > 0.35f && rZuoSprint.bodyPitch() > rZuoIdle.bodyPitch() + 0.06f
                        && rZuoSprint.bodyPitch() < 0.16f && rWeiSprint.bodyPitch() > rZuoSprint.bodyPitch()
                        && rWeiSprint.bodyPitch() < 0.20f,
                "TP zuo sprint sweeps arm back & leans forward");
        a.assertTrue(rWeiSprint.mainX() > 0.35f && rWeiSprint.offX() > 0.35f,
                "TP wei sprint sweeps both blades back");
        // Wei idle reverse-guard off-hand wrist pitch differs cleanly from main hand.
        a.assertTrue(Math.abs(rWeiIdle.oWPitch() - rWeiIdle.mWPitch()) > 0.6f,
                "TP wei idle has distinct reverse-guard off-hand wrist angle");

        // All actions finite and visibly distinct from idle on both twins.
        for (boolean wei : new boolean[]{false, true}) {
            var base = wei ? rWeiIdle : rZuoIdle;
            for (Action act : Action.values()) {
                Snapshot mid = new Snapshot(wei, false, act, 0.38, 0.92, -1, 0, 0, 0, 0, 0.19, 20.0);
                var r = OperaHeldView.sampleRig(mid, false);
                checkRigFinite(a, r, "TP " + act + " wei=" + wei);
                float delta = Math.abs(r.mainX() - base.mainX())
                        + Math.abs(r.mainY() - base.mainY())
                        + Math.abs(r.offX() - base.offX())
                        + Math.abs(r.bodyYaw() - base.bodyYaw())
                        + Math.abs(r.bodyPitch() - base.bodyPitch());
                a.assertTrue(delta > 0.30f, "TP " + act + " wei=" + wei + " visibly distinct from idle (delta=" + delta + ")");
            }
        }
    }

    private static void checkPose6Finite(ClientAssertions a, Pose6 p, String label) {
        Vector3f v = p.pos();
        Quaternionf q = p.rot();
        a.assertTrue(Float.isFinite(v.x) && Float.isFinite(v.y) && Float.isFinite(v.z), label + " pos finite");
        a.assertTrue(Float.isFinite(q.x) && Float.isFinite(q.y) && Float.isFinite(q.z) && Float.isFinite(q.w), label + " rot finite");
        a.assertTrue(Math.abs(Math.sqrt(q.lengthSquared()) - 1.0) < 1e-3, label + " unit quat");
        a.assertTrue(v.z <= -0.35f, label + " near-plane safe z=" + v.z);
        a.assertTrue(p.scale() > 0f && p.scale() < 2.0f, label + " positive scale");
    }

    private static void checkSagittalMirror(ClientAssertions a, Pose6 right, Pose6 left, String label) {
        a.assertTrue(Math.abs(left.pos().x + right.pos().x) < 1e-4f, label + " x mirrored");
        a.assertTrue(Math.abs(left.pos().y - right.pos().y) < 1e-4f, label + " y preserved");
        a.assertTrue(Math.abs(left.pos().z - right.pos().z) < 1e-4f, label + " z preserved");
        Quaternionf qr = right.rot();
        Quaternionf ql = left.rot();
        // Account for q == -q sign equivalence.
        float dot = Math.abs(ql.x * qr.x + ql.y * (-qr.y) + ql.z * (-qr.z) + ql.w * qr.w);
        a.assertTrue(dot > 0.9999f, label + " quat sagittal mirrored dot=" + dot);
    }

    private static void checkCrosshairClear(ClientAssertions a, Pose6 p, String label) {
        float distFromCenter = (float) Math.hypot(p.pos().x, p.pos().y);
        a.assertTrue(distFromCenter > 0.16f, label + " clears crosshair center (r=" + distFromCenter + ")");
    }

    private static void checkRigFinite(ClientAssertions a, OperaHeldView.RigPose r, String label) {
        a.assertTrue(Float.isFinite(r.bodyYaw()) && Float.isFinite(r.bodyPitch()) && Float.isFinite(r.bodyRoll())
                && Float.isFinite(r.mainX()) && Float.isFinite(r.mainY()) && Float.isFinite(r.mainZ())
                && Float.isFinite(r.offX()) && Float.isFinite(r.offY()) && Float.isFinite(r.offZ())
                && Float.isFinite(r.mWPitch()) && Float.isFinite(r.oWPitch()), label + " finite");
    }
}
