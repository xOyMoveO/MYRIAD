package com.myriad.client.firstperson.heavy;

import com.myriad.character.skills.fenjue.FurnaceHeat;
import com.myriad.client.ClientAssertions;
import com.myriad.client.firstperson.heavy.FlameDaoPoseTracker.Action;
import com.myriad.client.firstperson.heavy.FlameDaoPoseTracker.GarbDirective;
import com.myriad.client.firstperson.heavy.FlameDaoPoseTracker.Snapshot;
import com.myriad.client.firstperson.heavy.FlameDaoPoseTracker.Track;
import com.myriad.client.firstperson.heavy.FlameHeldView.RigPose;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Quantitative objective checks for Fenjue (火部·焚诀 / {@code lieyanjian}) first-person sprint/draw
 * kinematics, real-time decaying world camera feedback bounds, exact 12 px Z-Y-X third-person
 * waist welding across all kit actions at 30/60/120 fps, Wide/Slim fist grip alignment, and
 * action-linked furnace-garb smoothness. Does not certify subjective feel or visual aesthetics.
 */
public final class FlameDaoMotionChecks {
    private FlameDaoMotionChecks() {}

    public static void verify(ClientAssertions a) {
        verifyFirstPersonSprintAndDraw(a);
        verifyCameraFeedbackBounds(a);
        verifyThirdPersonRigAndWaistWeld(a);
        verifyThirdPersonGripAndSkins(a);
        verifyInspectAndInterrupt(a);
        verifyGarbLinkageSmoothness(a);
        System.out.println("[MYRIAD-FLAME-DAO-MOTION] PASS: 30/60/120fps FP sprint/draw, camera bounds, 12px waist weld, TP grip & garb");
    }

    private static void verifyFirstPersonSprintAndDraw(ClientAssertions a) {
        // Post-attack idle never sinks; real slot switch eases smoothly to zero.
        a.assertTrue(FlameDaoView.computeDrawEquip(20.0, Double.NEGATIVE_INFINITY, 0f, false) == 0f,
                "Post-attack idle stays at equip=0 without sinking");
        float mid = FlameDaoView.computeDrawEquip(12.0, 10.0, 1.0f, false);
        float end = FlameDaoView.computeDrawEquip(16.0, 10.0, 1.0f, false);
        a.assertTrue(mid > 0.1f && mid < 0.7f && end == 0f,
                "Real draw switch eases smoothly to zero: mid=" + mid + " end=" + end);

        Track track = new Track();
        Snapshot idle = track.sample(0.0, false, false);
        var idlePose = FlameDaoView.applySprintCarry(FlameDaoMotion.IDLE, idle, false, false);
        var idleFrame = new FlameDaoMotion.Frame(idlePose, idlePose, idlePose, -1, -1, 0, 0, 0, 0);
        Matrix4f idleM = FlameDaoRig.wrist(idlePose, 0f, false).mul(FlameDaoRig.blade(idleFrame, false));

        Snapshot sprint = idle;
        for (int i = 1; i <= 25; i++) {
            track.syncExternalState(FurnaceHeat.STATE_RED_BLADE, i * 0.8f, 0.9f);
            sprint = track.sample(i * 0.5, true, false);
        }
        a.assertTrue(sprint.sprintWeight() > 0.90, "Sprint weight converges smoothly: " + sprint.sprintWeight());
        var sprintPose = FlameDaoView.applySprintCarry(FlameDaoMotion.IDLE, sprint, false, false);
        var sprintFrame = new FlameDaoMotion.Frame(sprintPose, sprintPose, sprintPose, -1, -1, 0, 0, 0, 0);
        Matrix4f sprintR = FlameDaoRig.wrist(sprintPose, 0f, false).mul(FlameDaoRig.blade(sprintFrame, false));
        Matrix4f sprintL = FlameDaoRig.wrist(sprintPose, 0f, true).mul(FlameDaoRig.blade(sprintFrame, true));
        a.assertTrue(sprintR.isFinite() && sprintL.isFinite()
                        && sprintR.determinant3x3() > 0.1f && sprintL.determinant3x3() > 0.1f,
                "Sprint blade matrices finite with positive determinant");

        Vector3f idleG = idleM.getTranslation(new Vector3f());
        Vector3f sprintG = sprintR.getTranslation(new Vector3f());
        Vector3f sprintTip = sprintR.transformPosition(new Vector3f(0f, 1.390625f, 0f));
        a.assertTrue(idleG.distance(sprintG) > 0.20f && sprintG.y < idleG.y - 0.18f,
                "Sprint low-carry is clearly distinct from idle: dist=" + idleG.distance(sprintG));
        a.assertTrue(sprintG.z < -0.25f && sprintTip.z < -0.10f && sprintG.x > 0.35f && sprintTip.x > 0.25f,
                "Sprint low-carry clears crosshair and near plane: gripX=" + sprintG.x + " tipX=" + sprintTip.x);

        // Bilateral sagittal mirror on sprint
        Vector3f lg = sprintL.getTranslation(new Vector3f());
        a.assertTrue(Math.abs(sprintG.x + lg.x) < 1e-5f && Math.abs(sprintG.y - lg.y) < 1e-5f
                        && Math.abs(sprintG.z - lg.z) < 1e-5f,
                "Sprint bilateral grip mirror");

        // Sprint -> immediate basic attack carries smooth residual with zero pop at t0
        double t0 = 13.0;
        var before = FlameDaoView.applySprintCarry(FlameDaoMotion.IDLE, track.sample(t0, true, false), false, false);
        track.triggerBasic(t0, 13.0);
        var atStart = FlameDaoView.applySprintCarry(FlameDaoMotion.IDLE, track.sample(t0, false, false), true, false);
        double jump = Math.hypot(before.x() - atStart.x(), before.y() - atStart.y());
        a.assertTrue(jump < 0.05, "Sprint-to-attack transition continuous at t0: jump=" + jump);
        var afterBlend = FlameDaoView.applySprintCarry(FlameDaoMotion.IDLE, track.sample(t0 + 3.2, false, false), true, false);
        a.assertTrue(afterBlend.equals(FlameDaoMotion.IDLE), "Sprint entry residual decays cleanly to zero");
    }

    private static void verifyCameraFeedbackBounds(ClientAssertions a) {
        String prev = System.getProperty("myriad.fenjueCameraStrength");
        try {
            FlameDaoCamera.reset();
            System.setProperty("myriad.fenjueCameraStrength", "1.0");
            for (int i = 0; i < 6; i++) {
                FlameDaoCamera.kick(0.55f, 0.45f, -0.45f, false, false);
            }
            long t0 = System.nanoTime();
            float[] peak = FlameDaoCamera.sample(t0);
            double mag = Math.sqrt(peak[0] * peak[0] + peak[1] * peak[1] + peak[2] * peak[2]);
            a.assertTrue(mag <= FlameDaoCamera.MAX_DEG + 1e-4, "Camera feedback capped <= 0.70 deg: " + mag);

            float[] decayed = FlameDaoCamera.sample(t0 + 90_000_000L);
            double decayedMag = Math.sqrt(decayed[0] * decayed[0] + decayed[1] * decayed[1] + decayed[2] * decayed[2]);
            a.assertTrue(decayedMag < mag * 0.5, "Camera feedback decays smoothly over real time");

            FlameDaoCamera.reset();
            FlameDaoCamera.kick(0.5f, 0.3f, 0.3f, false, true);
            float[] red = FlameDaoCamera.sample(System.nanoTime());
            a.assertTrue(red[0] == 0f && red[1] == 0f && red[2] == 0f, "reducedMotion disables camera feedback");

            FlameDaoCamera.reset();
            System.setProperty("myriad.fenjueCameraStrength", "0.0");
            FlameDaoCamera.kick(0.5f, 0.3f, 0.3f, false, false);
            float[] muted = FlameDaoCamera.sample(System.nanoTime());
            a.assertTrue(muted[0] == 0f && muted[1] == 0f && muted[2] == 0f,
                    "-Dmyriad.fenjueCameraStrength=0 disables camera feedback");
        } finally {
            if (prev == null) System.clearProperty("myriad.fenjueCameraStrength");
            else System.setProperty("myriad.fenjueCameraStrength", prev);
            FlameDaoCamera.reset();
        }
    }

    private static void verifyThirdPersonRigAndWaistWeld(ClientAssertions a) {
        Action[] actions = {
                Action.NONE, Action.BASIC_1, Action.BASIC_2, Action.BASIC_3,
                Action.Q_SLASH, Action.W_DASH, Action.W_SLASH,
                Action.EA_AIM, Action.EA_CAST, Action.EB_CHARGE, Action.EB_ERUPT,
                Action.RA_AIM, Action.RA_LEAP, Action.RA_LAND, Action.RB_ARMOR
        };
        for (int fps : new int[]{30, 60, 120}) {
            double dt = 20.0 / fps;
            for (Action act : actions) {
                Track track = new Track();
                track.syncExternalState(FurnaceHeat.STATE_OVERHEAT, 4.0f, 0.85f);
                if (act == Action.NONE) {
                    // Test idle + sprint
                } else if (act.sustained) {
                    track.updateSustained(act, 0.0, act.duration + 2.0);
                } else {
                    track.beginAction(act, 0.0, act.duration, act.duration);
                }
                double maxT = act == Action.NONE ? 6.0 : act.duration;
                for (double t = 0.0; t <= maxT; t += dt) {
                    if (act == Action.RA_LEAP && t > maxT * 0.45) {
                        track.updateVerticalVelocity(t, -0.35);
                    }
                    Snapshot snap = track.sample(t, act == Action.NONE && t > 2.0, false);
                    RigPose rig = FlameHeldView.sampleRig(snap, false);
                    a.assertTrue(Float.isFinite(rig.bodyYaw()) && Float.isFinite(rig.bodyPitch())
                                    && Float.isFinite(rig.mainX()) && Float.isFinite(rig.wristPitch()),
                            "Finite TP rig for " + act + " at " + fps + "fps");
                    a.assertTrue(rig.wristPitch() >= 1.10f && rig.wristPitch() <= 2.35f,
                            "Safe TP wristPitch avoiding forearm clip for " + act + ": " + rig.wristPitch());

                    // Exact 12 px Z-Y-X waist pivot weld invariant
                    Vector3f waist = FlameHeldView.waistOriginOffset(rig.bodyYaw(), rig.bodyPitch(), rig.bodyRoll(), 1.0f);
                    Quaternionf rot = new Quaternionf()
                            .rotateZ(rig.bodyRoll()).rotateY(rig.bodyYaw()).rotateX(rig.bodyPitch());
                    Vector3f bottom = rot.transform(new Vector3f(0f, 12.0f, 0f)).add(waist);
                    a.assertTrue(bottom.distance(new Vector3f(0f, 12.0f, 0f)) < 1e-4f,
                            "Exact 12 px waist weld for " + act + ": err=" + bottom.distance(new Vector3f(0f, 12.0f, 0f)));
                }
            }
        }
        // Verify idle right arm abducts outward (+yRot > 0) so blade clears chest/belly
        Track idleTrack = new Track();
        RigPose idleRig = FlameHeldView.sampleRig(idleTrack.sample(0.0, false, false), false);
        a.assertTrue(idleRig.mainY() > 0.15f, "Idle right arm abducts outward clear of chest: " + idleRig.mainY());
        // Verify sprint right arm stays abducted outward (+yRot > 0.25) so blade clears hip/legs
        for (int i = 1; i <= 20; i++) idleTrack.sample(i * 0.5, true, false);
        RigPose sprintRig = FlameHeldView.sampleRig(idleTrack.sample(10.5, true, false), false);
        a.assertTrue(sprintRig.mainY() > 0.25f && sprintRig.bodyPitch() > 0.11f && sprintRig.bodyPitch() < 0.17f,
                "Sprint rig leans forward with right arm abducted clear of hip: mainY=" + sprintRig.mainY());
    }

    private static void verifyThirdPersonGripAndSkins(ClientAssertions a) {
        Track track = new Track();
        RigPose idleRig = FlameHeldView.sampleRig(track.sample(0.0, false, false), false);
        for (boolean left : new boolean[]{false, true}) {
            for (boolean slim : new boolean[]{false, true}) {
                Matrix4f m = FlameHeldView.bladeArmLocalMatrix(idleRig, left, slim);
                a.assertTrue(m.isFinite() && m.determinant3x3() > 0.5f,
                        "Positive-determinant TP blade matrix left=" + left + " slim=" + slim);
                Vector3f grip = m.getTranslation(new Vector3f());
                float expectedX = (left ? 1f : -1f) * (slim ? 0.5f : 1.0f) / 16f;
                a.assertTrue(Math.abs(grip.x - expectedX) < 1e-5f,
                        "Fist-centred grip X matches skin width left=" + left + " slim=" + slim);
                // Model +Y (blade shaft) projects forward (-Z) clear of forearm, and +X (sharp edge) faces downward/forward (+Y)
                Vector3f tipDir = m.transformDirection(new Vector3f(0f, 1f, 0f)).normalize();
                Vector3f edge = m.transformDirection(new Vector3f(1f, 0f, 0f)).normalize();
                a.assertTrue(tipDir.z < -0.6f, "Blade shaft projects forward (-Z) clear of forearm: z=" + tipDir.z);
                a.assertTrue(edge.y > 0.5f, "Sharp +X flame edge faces downward-forward cutting plane (+Y): y=" + edge.y);
            }
        }
    }

    private static void verifyInspectAndInterrupt(ClientAssertions a) {
        Track track = new Track();
        a.assertTrue(track.startInspect(10.0), "TP/FP inspect starts from idle");
        a.assertTrue(!track.startInspect(14.0), "Duplicate inspect ignored");
        Snapshot mid = track.sample(44.0, false, false);
        a.assertTrue(mid.inspectProgress() > 0.50 && mid.inspectProgress() < 0.60,
                "Inspect advances smoothly: " + mid.inspectProgress());
        RigPose midRig = FlameHeldView.sampleRig(mid, false);
        RigPose idleRig = FlameHeldView.sampleRig(new Track().sample(0.0, false, false), false);
        a.assertTrue(Math.abs(midRig.wristRoll() - idleRig.wristRoll()) > 0.4f,
                "F5 TP inspect visibly rotates blade for edge examination: roll=" + midRig.wristRoll());

        // Attack interrupts inspect immediately
        track.triggerBasic(45.0, 13.0);
        Snapshot afterAttack = track.sample(45.2, false, false);
        a.assertTrue(afterAttack.active() && afterAttack.inspectProgress() < 0.0,
                "Basic attack cleanly interrupts inspect");

        // Sprint cancels inspect smoothly
        Track cancelTrack = new Track();
        cancelTrack.startInspect(100.0);
        cancelTrack.cancelInspect(120.0);
        Snapshot cancelling = cancelTrack.sample(121.5, true, false);
        a.assertTrue(cancelling.inspectCancelAlpha() > 0.0 && cancelling.inspectCancelAlpha() < 1.0,
                "Sprint inspect cancel blends smoothly");
    }

    private static void verifyGarbLinkageSmoothness(ClientAssertions a) {
        Track track = new Track();
        track.beginAction(Action.EB_ERUPT, 0.0, Action.EB_ERUPT.duration, Action.EB_ERUPT.duration);
        float prevPitch = -1f;
        for (int i = 0; i <= 40; i++) {
            double t = i * 0.25;
            Snapshot snap = track.sample(t, false, false);
            GarbDirective dir = FlameDaoPoseTracker.garbDirective(snap);
            float pitch = FlameHeldView.computeCloakPitch(0.8f, (float) t, dir, false);
            a.assertTrue(Float.isFinite(pitch) && pitch >= 0.08f && pitch <= 0.92f,
                    "Cloak pitch stays rearward (>=0.08 rad) never clipping legs: " + pitch);
            if (prevPitch >= 0f) {
                a.assertTrue(Math.abs(pitch - prevPitch) < 0.18f,
                        "Cloak pitch moves smoothly without jitter: delta=" + Math.abs(pitch - prevPitch));
            }
            prevPitch = pitch;
        }
    }
}
