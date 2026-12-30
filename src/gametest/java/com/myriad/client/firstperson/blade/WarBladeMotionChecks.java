package com.myriad.client.firstperson.blade;

import com.myriad.client.ClientAssertions;
import com.myriad.client.firstperson.blade.WarBladeHeldView.RigPose;
import com.myriad.client.firstperson.blade.WarBladePoseTracker.Action;
import com.myriad.client.firstperson.blade.WarBladePoseTracker.Snapshot;
import com.myriad.client.firstperson.blade.WarBladePoseTracker.Track;
import com.myriad.client.render.HeroGarbMotion;
import com.myriad.client.render.HeroGarbRenderer;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Quantitative objective checks for Chixiao (破军·赤霄 / {@code chixiao_blade}) first- and third-person
 * kinematics, 30/60/120 fps sampling invariance, sagittal left-hand mirroring, hit-stop stale-receipt
 * fencing, world camera feedback bounds, exact 12 px Z-Y-X waist welding, Wide/Slim fist grip, and
 * garb linkage smoothness. Does not certify subjective feel or visual aesthetics.
 */
public final class WarBladeMotionChecks {
    private WarBladeMotionChecks() {}

    public static void verify(ClientAssertions a) {
        verifyFirstPersonAllActions(a);
        verifySprintAndTransition(a);
        verifyHitStopAndStaleFence(a);
        verifyInspectAndInterrupt(a);
        verifyCameraFeedbackBounds(a);
        verifyThirdPersonRigAndWaistWeld(a);
        verifyThirdPersonGripAndSkins(a);
        verifyGarbLinkageSmoothness(a);
        System.out.println("[MYRIAD-WAR-BLADE-MOTION] PASS: 30/60/120fps kinematics, hit-stop fence, camera bounds, 12px waist weld, TP grip & garb");
    }

    private static void verifyFirstPersonAllActions(ClientAssertions a) {
        Action[] actions = {
                Action.BASIC_1, Action.BASIC_2, Action.BASIC_3,
                Action.Q_WINDUP, Action.Q_CLEAVE,
                Action.W_DASH, Action.W_STOMP,
                Action.EA_BRACE, Action.EA_COUNTER,
                Action.EB_WAVE,
                Action.RA_AIM, Action.RA_LEAP, Action.RA_LAND,
                Action.RB_ROAR
        };
        for (int fps : new int[]{30, 60, 120}) {
            double dt = 20.0 / fps;
            for (Action act : actions) {
                Track track = new Track();
                if (act.sustained) {
                    track.updateSustained(act, 2, 0.0, act.duration + 2.0, 0.5);
                } else {
                    track.beginAction(act, 2, 0.0, act.duration, act.duration);
                }
                Vector3f prevGrip = null;
                for (double t = 0.0; t <= act.duration; t += dt) {
                    if (act == Action.RA_LEAP) {
                        track.updateSustained(act, 6, t, t + 4.0, Math.clamp(t / act.duration, 0.0, 1.0));
                    }
                    Snapshot snap = track.sample(t, false, false);
                    Matrix4f right = WarBladeKinematics.modelMatrix(snap, false, 0f, false);
                    Matrix4f left = WarBladeKinematics.modelMatrix(snap, true, 0f, false);
                    a.assertTrue(right.isFinite() && left.isFinite(), "Finite matrix for " + act + " at " + fps + "fps");
                    a.assertTrue(right.determinant3x3() > 0.2f && left.determinant3x3() > 0.2f,
                            "Positive determinant for " + act + " at " + fps + "fps");
                    // Single-frame idempotence
                    Snapshot snap2 = track.sample(t, false, false);
                    Matrix4f right2 = WarBladeKinematics.modelMatrix(snap2, false, 0f, false);
                    a.assertTrue(right.equals(right2, 1e-6f), "Single-frame idempotence for " + act);

                    Vector3f rg = right.getTranslation(new Vector3f());
                    Vector3f lg = left.getTranslation(new Vector3f());
                    a.assertTrue(Math.abs(rg.x + lg.x) < 1e-5f && Math.abs(rg.y - lg.y) < 1e-5f && Math.abs(rg.z - lg.z) < 1e-5f,
                            "Sagittal grip mirror for " + act);

                    Vector3f rt = WarBladeKinematics.tipPosition(right);
                    Vector3f lt = WarBladeKinematics.tipPosition(left);
                    a.assertTrue(Math.abs(rt.x + lt.x) < 1e-4f && Math.abs(rt.y - lt.y) < 1e-4f && Math.abs(rt.z - lt.z) < 1e-4f,
                            "Sagittal tip mirror for " + act);

                    a.assertTrue(rg.z < -0.25f && rt.z < -0.10f, "Near clipping clearance for " + act + " z=" + rg.z + "/" + rt.z);

                    if (prevGrip != null) {
                        a.assertTrue(rg.distance(prevGrip) < 0.55f, "Continuous grip motion for " + act + " at " + fps + "fps");
                    }
                    prevGrip = rg;
                }
            }
        }

        // Crosshair clearance in idle & sprint
        Track idleTrack = new Track();
        Snapshot idleSnap = idleTrack.sample(10.0, false, false);
        Matrix4f idleM = WarBladeKinematics.modelMatrix(idleSnap, false, 0f, false);
        Vector3f idleGrip = idleM.getTranslation(new Vector3f());
        Vector3f idleTip = WarBladeKinematics.tipPosition(idleM);
        a.assertTrue(idleGrip.x > 0.35f && idleTip.x > 0.20f,
                "Idle blade clears central crosshair: gripX=" + idleGrip.x + " tipX=" + idleTip.x);

        // Draw-equip suppression: never drops after an attack ends, only eases smoothly on real slot switch
        a.assertTrue(WarBladeView.computeDrawEquip(20.0, Double.NEGATIVE_INFINITY, 0f, false) == 0f,
                "Post-attack idle stays at equip=0 without sinking");
        float drawMid = WarBladeView.computeDrawEquip(12.0, 10.0, 1.0f, false);
        float drawEnd = WarBladeView.computeDrawEquip(16.0, 10.0, 1.0f, false);
        a.assertTrue(drawMid > 0.1f && drawMid < 0.7f && drawEnd == 0f,
                "Real draw switch eases smoothly to zero: mid=" + drawMid + " end=" + drawEnd);

        // Third-person F5 / observer swing triggers full basic combo & sustains grounded heavy duration
        Track swingTrack = new Track();
        swingTrack.observeRemoteSwing(true, 10.0);
        Snapshot swingSnap = swingTrack.sample(16.0, false, false);
        a.assertTrue(swingSnap.action() == Action.BASIC_1 && swingSnap.active(),
                "Third-person basic swing stays active past 6t for weighty war-dao cadence");
    }

    private static void verifySprintAndTransition(ClientAssertions a) {
        Track track = new Track();
        Snapshot idle = track.sample(0.0, false, false);
        Matrix4f idleM = WarBladeKinematics.modelMatrix(idle, false, 0f, false);

        Snapshot sprinting = idle;
        for (int i = 1; i <= 25; i++) {
            track.syncExternalState(2, false, i * 0.8f, 0.9f);
            sprinting = track.sample(i * 0.5, true, false);
        }
        a.assertTrue(sprinting.sprintWeight() > 0.90, "Sprint weight converges smoothly: " + sprinting.sprintWeight());
        Matrix4f sprintM = WarBladeKinematics.modelMatrix(sprinting, false, 0f, false);
        Vector3f idleG = idleM.getTranslation(new Vector3f());
        Vector3f sprintG = sprintM.getTranslation(new Vector3f());
        a.assertTrue(idleG.distance(sprintG) > 0.18f && sprintG.y < idleG.y - 0.15f,
                "Sprint low-carry is clearly distinct from idle: dist=" + idleG.distance(sprintG));
        a.assertTrue(sprintG.x > 0.35f && WarBladeKinematics.tipPosition(sprintM).z < -0.10f,
                "Sprint clears crosshair and near clipping plane");

        // Sprint -> immediate basic attack must blend continuously without hard pop
        double attackT = 13.0;
        Matrix4f before = WarBladeKinematics.modelMatrix(track.sample(attackT, true, false), false, 0f, false);
        track.triggerBasic(attackT, 13.0);
        Matrix4f atAttack = WarBladeKinematics.modelMatrix(track.sample(attackT, false, false), false, 0f, false);
        a.assertTrue(before.getTranslation(new Vector3f()).distance(atAttack.getTranslation(new Vector3f())) < 0.08f,
                "Sprint-to-attack transition is continuous at t0");
    }

    private static void verifyHitStopAndStaleFence(ClientAssertions a) {
        a.assertTrue(WarBladePoseTracker.HIT_STOP_TICKS * 50.0 <= 150.0, "Hit-stop <= 150 ms ceiling");
        Track track = new Track();
        track.triggerBasic(10.0, 13.0);
        // Empty swing produces zero hit-stop
        a.assertTrue(track.sample(12.0, false, false).hitStopWeight() == 0.0, "Empty swing triggers no hit-stop");
        // Valid receipt inside [CONTACT_OPEN, CONTACT_CLOSE] triggers hit-stop once
        a.assertTrue(track.receiveBasicContact(12.0, 100L), "Valid in-window contact triggers hit-stop");
        a.assertTrue(track.sample(12.4, false, false).hitStopWeight() > 0.2, "Hit-stop active right after contact");
        a.assertTrue(!track.receiveBasicContact(12.6, 101L), "Second receipt in same stroke ignored");
        // Next stroke rejects stale stamp <= 101L
        track.triggerBasic(22.0, 13.0);
        a.assertTrue(!track.receiveBasicContact(24.0, 100L), "Stale contact receipt rejected on next stroke");
        a.assertTrue(track.sample(24.2, false, false).hitStopWeight() == 0.0, "Stale receipt does not freeze next stroke");
        // Stun immediately aborts active action & clears hit-stop
        a.assertTrue(track.receiveBasicContact(24.2, 200L), "Fresh receipt accepted on next stroke");
        Snapshot stunned = track.sample(24.5, false, true);
        a.assertTrue(!stunned.active() && stunned.hitStopWeight() == 0.0, "Stun clears active action and hit-stop");
    }

    private static void verifyInspectAndInterrupt(ClientAssertions a) {
        Track track = new Track();
        Snapshot idle = track.sample(0.0, false, false);
        Matrix4f idleM = WarBladeKinematics.modelMatrix(idle, false, 0f, false);

        a.assertTrue(track.startInspect(10.0), "Inspect starts from idle");
        a.assertTrue(!track.startInspect(15.0), "Duplicate inspect ignored while active");
        for (int fps : new int[]{30, 60, 120}) {
            int steps = (int) Math.ceil(WarBladePoseTracker.INSPECT_DURATION * fps / 20.0);
            for (int i = 0; i <= steps; i++) {
                double t = 10.0 + WarBladePoseTracker.INSPECT_DURATION * i / steps;
                Snapshot s = track.sample(t, false, false);
                Matrix4f rm = WarBladeKinematics.modelMatrix(s, false, 0f, false);
                Matrix4f lm = WarBladeKinematics.modelMatrix(s, true, 0f, false);
                a.assertTrue(rm.isFinite() && lm.isFinite() && rm.determinant3x3() > 0.2f && lm.determinant3x3() > 0.2f,
                        "Inspect matrices finite & positive at fps=" + fps);
                Vector3f rg = rm.getTranslation(new Vector3f());
                Vector3f lg = lm.getTranslation(new Vector3f());
                a.assertTrue(Math.abs(rg.x + lg.x) < 1e-5f && Math.abs(rg.y - lg.y) < 1e-5f && Math.abs(rg.z - lg.z) < 1e-5f,
                        "Inspect bilateral grip mirror");
                a.assertTrue(rg.z < -0.25f && WarBladeKinematics.tipPosition(rm).z < -0.10f, "Inspect clears near plane");
            }
        }
        Snapshot ended = track.sample(10.0 + WarBladePoseTracker.INSPECT_DURATION + 0.1, false, false);
        a.assertTrue(ended.inspectProgress() < 0.0, "Inspect finishes cleanly");

        // Attack interrupts inspect smoothly without swallowing input
        Track interruptTrack = new Track();
        interruptTrack.startInspect(100.0);
        Matrix4f before = WarBladeKinematics.modelMatrix(interruptTrack.sample(120.0, false, false), false, 0f, false);
        interruptTrack.triggerBasic(120.0, 13.0);
        Snapshot afterSnap = interruptTrack.sample(120.0, false, false);
        a.assertTrue(afterSnap.inspectProgress() < 0.0 && afterSnap.action() == Action.BASIC_1,
                "Attack immediately cancels inspect into BASIC_1");
        a.assertTrue(before.getTranslation(new Vector3f())
                .distance(WarBladeKinematics.modelMatrix(afterSnap, false, 0f, false).getTranslation(new Vector3f())) < 0.45f,
                "Inspect-to-attack handoff remains bounded");
    }

    private static void verifyCameraFeedbackBounds(ClientAssertions a) {
        a.assertTrue(WarBladeCamera.MAX_DEG <= 0.72f, "Camera cap <= 0.72 deg");
        float[] d0 = WarBladeCamera.sampleDecayed(0.64f, -0.30f, 0.50f, 0.05);
        float[] d1 = WarBladeCamera.sampleDecayed(d0[0], d0[1], d0[2], 0.20);
        a.assertTrue(Math.abs(d0[0]) < 0.64f && Math.abs(d1[0]) < Math.abs(d0[0]),
                "Camera feedback decays monotonically in real time");
        a.assertTrue(Math.abs(d0[0]) <= WarBladeCamera.MAX_DEG && Math.abs(d0[2]) <= WarBladeCamera.MAX_DEG,
                "Camera feedback stays within MAX_DEG");
    }

    private static void verifyThirdPersonRigAndWaistWeld(ClientAssertions a) {
        // Exact 3D Z-Y-X 12 px waist-pivot weld across extreme martial torso rotations
        float[][] angles = {
                {0.30f, 0.28f, -0.02f}, // sprint
                {-0.58f, 0.26f, -0.08f}, // Q cleave
                {0.34f, 0.14f, 0.03f}, // E-A brace
                {-0.28f, 0.38f, -0.04f}, // R-A slam
                {-0.22f, -0.14f, -0.04f} // R-B roar
        };
        for (float[] ang : angles) {
            Vector3f offset = WarBladeHeldView.waistOriginOffset(ang[0], ang[1], ang[2], 1.0f);
            Quaternionf q = new Quaternionf().rotateZ(ang[2]).rotateY(ang[0]).rotateX(ang[1]);
            Vector3f weldedHip = q.transform(new Vector3f(0f, 12.0f, 0f)).add(offset);
            a.assertTrue(weldedHip.distance(0f, 12.0f, 0f) < 1e-4f,
                    "12 px waist weld exact for angles (" + ang[0] + "," + ang[1] + "," + ang[2] + "): " + weldedHip);
        }

        // Distinct third-person stances across Idle, Sprint, Q, W, E-A, E-B, R-A, R-B, Inspect
        RigPose idleRig = WarBladeHeldView.sampleRig(new Track().sample(0.0, false, false), false);
        Track sprintT = new Track();
        Snapshot sprintS = sprintT.sample(0.0, true, false);
        for (int i = 1; i <= 20; i++) sprintS = sprintT.sample(i * 0.5, true, false);
        RigPose sprintRig = WarBladeHeldView.sampleRig(sprintS, false);
        a.assertTrue(sprintRig.bodyPitch() > idleRig.bodyPitch() + 0.08f && sprintRig.bodyPitch() < 0.18f, "TP sprint has clear forward lean");
        a.assertTrue(sprintRig.mainX() > idleRig.mainX() + 0.70f, "TP sprint sweeps sword arm cleanly backward");

        Track eaT = new Track();
        eaT.updateSustained(Action.EA_BRACE, 4, 0.0, 20.0, 0.0);
        RigPose eaRig = WarBladeHeldView.sampleRig(eaT.sample(6.0, false, false), false);
        a.assertTrue(eaRig.offY() > 0.50f && eaRig.mainY() < -0.25f,
                "TP E-A brace brings both arms into cross-chest horizontal parry guard");
        a.assertTrue(idleRig.mainY() > 0.20f && sprintRig.mainY() > 0.25f,
                "TP idle & sprint abduct sword arm cleanly outward-right away from torso");

        Track raT = new Track();
        raT.updateSustained(Action.RA_LEAP, 6, 0.0, 20.0, 0.15);
        RigPose raRig = WarBladeHeldView.sampleRig(raT.sample(4.0, false, false), false);
        a.assertTrue(raRig.mainX() < -2.1f && raRig.offX() < -1.8f,
                "TP R-A leap raises both arms high overhead");

        // Wrist pitch remains strictly positive across every stance so blade never clips backward into forearm
        for (Action act : Action.values()) {
            Track t = new Track();
            if (act != Action.NONE) {
                if (act.sustained) t.updateSustained(act, 2, 0.0, act.duration + 2.0, 0.5);
                else t.beginAction(act, 2, 0.0, act.duration, act.duration);
            }
            for (int k = 0; k <= 10; k++) {
                double now = act == Action.NONE ? k : act.duration * k / 10.0;
                RigPose r = WarBladeHeldView.sampleRig(t.sample(now, false, false), false);
                a.assertTrue(r.wristPitch() >= 0.95f && r.wristPitch() <= 2.55f,
                        "TP wristPitch safe for " + act + ": " + r.wristPitch());
            }
        }
    }

    private static void verifyThirdPersonGripAndSkins(ClientAssertions a) {
        RigPose idleRig = WarBladeHeldView.sampleRig(new Track().sample(0.0, false, false), false);
        for (boolean left : new boolean[]{false, true}) {
            for (boolean slim : new boolean[]{false, true}) {
                Matrix4f m = WarBladeHeldView.bladeArmLocalMatrix(idleRig, left, slim);
                a.assertTrue(m.isFinite() && m.determinant3x3() > 0.2f,
                        "TP blade matrix finite & positive (left=" + left + ", slim=" + slim + ")");
                Vector3f grip = m.transformPosition(new Vector3f(0f, 0f, 0f));
                float expectedX = (left ? 1f : -1f) * (slim ? 0.5f : 1.0f) / 16f;
                a.assertTrue(Math.abs(grip.x - expectedX) < 1e-5f && Math.abs(grip.y - 9.0f / 16f) < 1e-5f,
                        "TP grip centred in fist for Wide/Slim skins");
                // Silver edge (+X) must point forward/downward clear of forearm (+Y is down, -Z is forward)
                Vector3f tip = m.transformPosition(new Vector3f(0f, WarBladeKinematics.BLADE_TIP_Y, 0f));
                a.assertTrue(tip.z < -0.5f, "TP blade tip projects cleanly forward from fist: tipZ=" + tip.z);
            }
        }
    }

    private static void verifyGarbLinkageSmoothness(ClientAssertions a) {
        Track t = new Track();
        t.beginAction(Action.Q_CLEAVE, 2, 0.0, Action.Q_CLEAVE.duration, Action.Q_CLEAVE.duration);
        var prevDir = WarBladePoseTracker.garbDirective(t.sample(0.0, false, false));
        for (int i = 1; i <= 20; i++) {
            var cur = WarBladePoseTracker.garbDirective(t.sample(i * 0.5, false, false));
            a.assertTrue(Math.abs(cur.bannerPitchBoost() - prevDir.bannerPitchBoost()) < 0.12f,
                    "Banner pitch boost stays smooth across Q cleave");
            a.assertTrue(Math.abs(cur.bannerRollKick() - prevDir.bannerRollKick()) < 0.12f,
                    "Banner roll kick stays smooth across Q cleave");
            prevDir = cur;
        }
        var fA = HeroGarbMotion.Frame.sample(120.0f, 0.6f, 0f, 0f, 0f, 0f, 0f, 0f, 0f);
        var fB = HeroGarbMotion.Frame.sample(120.5f, 0.6f, 0f, 0f, 0f, 0f, 0f, 0f, 0f);
        var qA = HeroGarbRenderer.chixiaoDynamicQuads(fA, 4, true, 4, true, true, 0.12f, 0.05f, false);
        var qB = HeroGarbRenderer.chixiaoDynamicQuads(fB, 4, true, 4, true, true, 0.14f, 0.06f, false);
        a.assertTrue(!qA.isEmpty() && qA.size() == qB.size(), "Chixiao dynamic garb quads stable");
    }
}
