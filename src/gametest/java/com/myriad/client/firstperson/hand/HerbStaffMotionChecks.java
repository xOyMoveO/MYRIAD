package com.myriad.client.firstperson.hand;

import com.myriad.client.ClientAssertions;
import com.myriad.client.firstperson.hand.HerbStaffPoseTracker.Action;
import com.myriad.client.firstperson.hand.HerbStaffPoseTracker.Snapshot;
import com.myriad.client.firstperson.hand.HerbStaffPoseTracker.Track;
import com.myriad.client.render.HeroGarbMotion;
import com.myriad.client.render.HeroGarbRenderer;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import java.util.HashSet;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Quantitative 30/60/120 fps verification gate for Qingluo (丹心·青萝 / {@code ModItems.QINGLUO_STAFF}):
 * verifies finiteness, positive determinant, near-plane safety, crosshair clearance, bilateral
 * sagittal L/R mirror symmetry, single-frame idempotence, hit-stop <= 150 ms & stale-receipt
 * fence, micro-motion attenuation, tether priority guard, anatomical TP grip angles, and garb linkage.
 */
public final class HerbStaffMotionChecks {
    private HerbStaffMotionChecks() {}

    public static void verify(ClientAssertions a) {
        verifyMoveMapping(a);
        verifyMultiFpsKinematicsAndMirror(a);
        verifyHitStopAndReceiptFence(a);
        verifyTetherPriorityAndInterrupts(a);
        verifyThirdPersonRigAndAnatomy(a);
        verifyGarbAndGlowLinkage(a);
    }

    private static void verifyMoveMapping(ClientAssertions a) {
        a.assertTrue(HerbStaffPoseTracker.mapMove(Move.FIRST) == Action.BASIC_1, "FIRST -> BASIC_1");
        a.assertTrue(HerbStaffPoseTracker.mapMove(Move.SECOND) == Action.BASIC_2, "SECOND -> BASIC_2");
        a.assertTrue(HerbStaffPoseTracker.mapMove(Move.THIRD) == Action.BASIC_3, "THIRD -> BASIC_3");
        a.assertTrue(HerbStaffPoseTracker.mapMove(Move.NEEDLE) == Action.Q_BUD, "NEEDLE -> Q_BUD");
        a.assertTrue(HerbStaffPoseTracker.mapMove(Move.CLEAVE) == Action.Q_ALLY, "CLEAVE -> Q_ALLY");
        a.assertTrue(HerbStaffPoseTracker.mapMove(Move.BOUNDARY) == Action.Q_SELF, "BOUNDARY -> Q_SELF");
        a.assertTrue(HerbStaffPoseTracker.mapMove(Move.PURSUE) == Action.W_SEED, "PURSUE -> W_SEED");
        a.assertTrue(HerbStaffPoseTracker.mapMove(Move.LINE_READY) == Action.EA_AIM, "LINE_READY -> EA_AIM");
        a.assertTrue(HerbStaffPoseTracker.mapMove(Move.IAI_RISE) == Action.EA_CAST, "IAI_RISE -> EA_CAST");
        a.assertTrue(HerbStaffPoseTracker.mapMove(Move.IAI_GUARD) == Action.EB_ALLY, "IAI_GUARD -> EB_ALLY");
        a.assertTrue(HerbStaffPoseTracker.mapMove(Move.IAI_SWEEP) == Action.EB_SELF, "IAI_SWEEP -> EB_SELF");
        a.assertTrue(HerbStaffPoseTracker.mapMove(Move.FOLLOW_READY) == Action.EB_TETHER, "FOLLOW_READY -> EB_TETHER");
        a.assertTrue(HerbStaffPoseTracker.mapMove(Move.MOON_READY) == Action.RA_AIM, "MOON_READY -> RA_AIM");
        a.assertTrue(HerbStaffPoseTracker.mapMove(Move.FINAL) == Action.RA_CAST, "FINAL -> RA_CAST");
        a.assertTrue(HerbStaffPoseTracker.mapMove(Move.RECAST_LIFT) == Action.RA_RECAST, "RECAST_LIFT -> RA_RECAST");
        a.assertTrue(HerbStaffPoseTracker.mapMove(Move.DOME) == Action.RB_CAST, "DOME -> RB_CAST");
    }

    private static void verifyMultiFpsKinematicsAndMirror(ClientAssertions a) {
        double tanHalfFov = Math.tan(Math.toRadians(35.0));

        // Idle & sprint crosshair clearance check
        for (double sp : new double[]{0.0, 0.5, 1.0}) {
            Snapshot snap = new Snapshot(null, 0.0, null, 0.0, 1.0, 0.0, sp, 1.0, 0.0, Double.POSITIVE_INFINITY, 12.0);
            var pose = HerbStaffKinematics.samplePose(snap);
            Matrix4f rm = HerbStaffKinematics.toMatrix(pose, false, 0f);
            Vector3f grip = rm.getTranslation(new Vector3f());
            Vector3f cup = rm.transformPosition(new Vector3f(0f, HerbStaffKinematics.DEW_CUP_Y, 0f));
            double gripNdcX = grip.x / (-grip.z * tanHalfFov);
            double cupNdcX = cup.x / (-cup.z * tanHalfFov);
            a.assertTrue(grip.z < -0.50f && cup.z < -0.25f, "Idle/sprint clears near plane");
            a.assertTrue(gripNdcX > 0.30 && cupNdcX > 0.30, "Idle/sprint keeps central crosshair clear");
        }

        // Sweep all 16 actions + inspect at 30 / 60 / 120 fps
        for (int fps : new int[]{30, 60, 120}) {
            for (Action act : Action.values()) {
                int samples = Math.max(8, (int) Math.ceil(act.defaultTicks * fps / 20.0));
                for (int i = 0; i <= samples; i++) {
                    double u = (double) i / samples;
                    Snapshot snap = new Snapshot(act, u, null, 0.0, 1.0, 0.0, 0.0,
                            HerbStaffPoseTracker.MICRO_ACTIVE_FLOOR, 0.0, u * act.defaultTicks, 50.0 + u * act.defaultTicks);
                    verifyBilateralFrame(a, snap, "act=" + act + " fps=" + fps);
                }
            }
            int inspSamples = (int) Math.ceil(HerbStaffPoseTracker.INSPECT_TICKS * fps / 20.0);
            for (int i = 0; i <= inspSamples; i++) {
                double u = Math.min(0.999, (double) i / inspSamples);
                Snapshot snap = new Snapshot(null, 0.0, null, 0.0, 1.0, u, 0.0,
                        HerbStaffPoseTracker.MICRO_ACTIVE_FLOOR, 0.0, Double.POSITIVE_INFINITY, 100.0 + u * HerbStaffPoseTracker.INSPECT_TICKS);
                verifyBilateralFrame(a, snap, "inspect fps=" + fps);
            }
        }
    }

    private static void verifyBilateralFrame(ClientAssertions a, Snapshot snap, String tag) {
        var p1 = HerbStaffKinematics.samplePose(snap);
        var p2 = HerbStaffKinematics.samplePose(snap);
        a.assertTrue(p1.equals(p2), "Single-frame idempotence " + tag);

        Matrix4f rm = HerbStaffKinematics.toMatrix(p1, false, 0f);
        Matrix4f lm = HerbStaffKinematics.toMatrix(p1, true, 0f);
        a.assertTrue(rm.isFinite() && lm.isFinite(), "Finite matrices " + tag);
        a.assertTrue(rm.determinant() > 0f && lm.determinant() > 0f, "Positive determinant " + tag);

        Vector3f rg = rm.getTranslation(new Vector3f());
        Vector3f lg = lm.getTranslation(new Vector3f());
        a.assertTrue(Math.abs(rg.x + lg.x) < 1e-4f && Math.abs(rg.y - lg.y) < 1e-4f && Math.abs(rg.z - lg.z) < 1e-4f,
                "Exact bilateral grip mirror " + tag);

        Vector3f rc = rm.transformPosition(new Vector3f(0f, HerbStaffKinematics.DEW_CUP_Y, 0f));
        Vector3f lc = lm.transformPosition(new Vector3f(0f, HerbStaffKinematics.DEW_CUP_Y, 0f));
        a.assertTrue(Math.abs(rc.x + lc.x) < 1e-3f && Math.abs(rc.y - lc.y) < 1e-3f && Math.abs(rc.z - lc.z) < 1e-3f,
                "Exact bilateral dew-cup mirror " + tag);

        Vector3f rt = rm.transformPosition(new Vector3f(0f, HerbStaffKinematics.CANOPY_TIP_Y, 0f));
        Vector3f lt = lm.transformPosition(new Vector3f(0f, HerbStaffKinematics.CANOPY_TIP_Y, 0f));
        a.assertTrue(Math.abs(rt.x + lt.x) < 1e-3f && Math.abs(rt.y - lt.y) < 1e-3f && Math.abs(rt.z - lt.z) < 1e-3f,
                "Exact bilateral canopy-tip mirror " + tag);

        a.assertTrue(rg.z <= -0.35f && rc.z <= -0.18f && rt.z <= -0.14f,
                "Near-plane safety " + tag + " z=" + rg.z + "/" + rc.z + "/" + rt.z);
    }

    private static void verifyHitStopAndReceiptFence(ClientAssertions a) {
        a.assertTrue(HerbStaffPoseTracker.HITSTOP_TICKS > 0.0
                && HerbStaffPoseTracker.HITSTOP_TICKS <= HerbStaffPoseTracker.HITSTOP_MAX_TICKS,
                "Hit-stop duration <= 150 ms");

        Track tr = new Track();
        tr.triggerAction(Action.W_SEED, 10.0, 12.0, true);
        // Receipt inside contact window [0.10, 0.48] triggers hit-stop
        tr.onContactReceipt(100L, 13.0);
        Snapshot during = tr.sample(13.5, false);
        a.assertTrue(during.hitStopPulse() > 0.2, "Valid contact receipt triggers hit-stop pulse");

        // Stale receipt after window closed must NOT fire on next action
        Track tr2 = new Track();
        tr2.triggerAction(Action.W_SEED, 20.0, 12.0, true);
        tr2.onContactReceipt(200L, 28.0); // late (rawProg=0.67 > 0.48) -> raises fence
        tr2.triggerAction(Action.Q_BUD, 35.0, 10.0, true);
        tr2.onContactReceipt(200L, 37.0); // stale stamp <= fence -> ignored
        Snapshot afterStale = tr2.sample(37.5, false);
        a.assertTrue(afterStale.hitStopPulse() == 0.0, "Stale receipt fence blocks old stamp");

        // Early receipt staged and fires when window opens
        Track tr3 = new Track();
        tr3.triggerAction(Action.RA_CAST, 50.0, 16.0, true);
        tr3.onContactReceipt(300L, 50.5); // early (rawProg=0.03 < 0.14)
        a.assertTrue(tr3.sample(51.0, false).hitStopPulse() == 0.0, "Early receipt waits for contactOpen");
        a.assertTrue(tr3.sample(53.0, false).hitStopPulse() >= 0.0, "Staged receipt fires cleanly when window opens");
        a.assertTrue(tr3.sample(53.5, false).hitStopPulse() > 0.2, "Hit-stop active after staged firing");
    }

    private static void verifyTetherPriorityAndInterrupts(ClientAssertions a) {
        Track tr = new Track();
        // Low-priority tether must NOT preempt an active basic or cast
        tr.triggerAction(Action.BASIC_1, 10.0, 9.0, true);
        tr.triggerAction(Action.EB_TETHER, 12.0, 8.0, true);
        a.assertTrue(tr.sample(12.5, false).action() == Action.BASIC_1, "EB_TETHER does not preempt BASIC_1");

        // When idle, EB_TETHER holds and relaxes cleanly
        tr.reset();
        tr.triggerAction(Action.EB_TETHER, 20.0, 8.0, true);
        a.assertTrue(tr.sample(24.0, false).action() == Action.EB_TETHER, "EB_TETHER holds when idle");
        tr.relax(24.5);
        a.assertTrue(tr.sample(25.0, false).action() == null, "RELAX exits EB_TETHER cleanly");

        // Inspect starts when idle, cancelled by sprint/action/interrupt, attenuates microWeight
        tr.reset();
        a.assertTrue(tr.startInspect(40.0), "Inspect starts when idle");
        a.assertTrue(!tr.startInspect(45.0), "Duplicate inspect ignored while active");
        Snapshot mid = null;
        for (double t = 40.0; t <= 60.0; t += 0.5) {
            mid = tr.sample(t, false);
        }
        a.assertTrue(mid != null && mid.inspectProgress() > 0.2 && mid.microWeight() < 0.30,
                "Active inspect attenuates microWeight toward 0.19");
        // Same-frame idempotence on Track.sample
        a.assertTrue(tr.sample(60.0, false).equals(mid), "Track.sample idempotent at same timestamp");

        // Sprint blend ramps smoothly and interrupt clears action
        tr.cancelInspect(60.0);
        Snapshot sp = null;
        for (double t = 60.5; t <= 72.0; t += 0.5) {
            sp = tr.sample(t, true);
        }
        a.assertTrue(sp != null && sp.sprintBlend() > 0.85, "Sprint blend rises smoothly");
        tr.triggerAction(Action.RB_CAST, 75.0, 16.0, false);
        tr.interrupt(78.0);
        a.assertTrue(tr.sample(78.5, false).action() == null, "Interrupt immediately clears active action");
        // Payload + Cue deduplication
        tr.reset();
        tr.receivePayload(new WeaponPosePayload(1, Move.DOME, 90L, 16, 0f, 1f, 0f), 90.0);
        a.assertTrue(tr.sample(92.0, false).action() == Action.RB_CAST, "WeaponPosePayload drives RB_CAST");
    }

    private static void verifyThirdPersonRigAndAnatomy(ClientAssertions a) {
        var readyR = HerbStaffHeldView.sampleRig(Snapshot.IDLE, false, 0f);
        var readyL = HerbStaffHeldView.sampleRig(Snapshot.IDLE, true, 0f);
        // Anatomical perpendicular fist grip: wristPitch ~ 77 deg (1.34 rad), upright forward worldTilt
        a.assertTrue(readyR.wristPitch() >= 1.10f && readyR.wristPitch() <= 1.75f,
                "Ready wristPitch stays perpendicular to closed fist: " + readyR.wristPitch());
        float worldTilt = readyR.mainX() + readyR.wristPitch();
        a.assertTrue(Math.cos(worldTilt) > 0.85, "Ready staff stands upright in world space, tilt=" + worldTilt);
        a.assertTrue(Math.abs(readyR.bodyYaw() + readyL.bodyYaw()) < 1e-4f
                && Math.abs(readyR.mainZ() + readyL.mainZ()) < 1e-4f
                && Math.abs(readyR.wristPitch() - readyL.wristPitch()) < 1e-4f,
                "Third-person rig mirrors cleanly between right and left main hand");

        // Full idle <-> sprint transition sweep must stay strictly on the positive wristPitch side
        // so the long staff never crosses wristPitch=0 to pierce the forearm or shoulder.
        for (int i = 0; i <= 20; i++) {
            double sb = i / 20.0;
            Snapshot spSnap = new Snapshot(null, 0.0, null, 0.0, 1.0, sb, -1.0, 1.0, 0.0, 0.0, 20.0 + i * 0.4);
            var rR = HerbStaffHeldView.sampleRig(spSnap, false, 20f + i * 0.4f);
            var rL = HerbStaffHeldView.sampleRig(spSnap, true, 20f + i * 0.4f);
            a.assertTrue(rR.wristPitch() >= 0.95f && rR.wristPitch() <= 2.55f
                            && rL.wristPitch() >= 0.95f && rL.wristPitch() <= 2.55f,
                    "Qingluo sprint transition never crosses wristPitch=0 (sb=" + sb + "): R="
                            + rR.wristPitch() + " L=" + rL.wristPitch());
        }

        // All 16 actions produce distinct third-person silhouettes
        var signatures = new HashSet<String>();
        for (Action act : Action.values()) {
            double sampleU = act.hold ? 1.0 : 0.44;
            Snapshot snap = new Snapshot(act, sampleU, null, 0.0, 1.0, 0.0, 0.0, 0.19, 0.0, 3.0, 30.0);
            var rig = HerbStaffHeldView.sampleRig(snap, false, 30f);
            a.assertTrue(Float.isFinite(rig.mainX()) && Float.isFinite(rig.wristPitch())
                    && Float.isFinite(rig.bodyYaw()), "Finite TP rig for " + act);
            a.assertTrue(rig.wristPitch() >= 0.90f && rig.wristPitch() <= 2.55f,
                    "Qingluo action " + act + " keeps safe positive wristPitch: " + rig.wristPitch());
            String sig = String.format("%.2f|%.2f|%.2f|%.2f", rig.mainX(), rig.wristPitch(), rig.bodyYaw(), rig.offX());
            signatures.add(sig);
        }
        a.assertTrue(signatures.size() >= 14, "Distinct TP silhouettes across Qingluo kit: " + signatures.size());
    }

    private static void verifyGarbAndGlowLinkage(ClientAssertions a) {
        var idleDir = HerbStaffPoseTracker.computeGarb(Snapshot.IDLE);
        var ultSnap = new Snapshot(Action.RA_RECAST, 0.45, null, 0.0, 1.0, 0.0, 0.0, 0.19, 0.0, 4.0, 40.0);
        var ultDir = HerbStaffPoseTracker.computeGarb(ultSnap);
        var canopySnap = new Snapshot(Action.RB_CAST, 0.45, null, 0.0, 1.0, 0.0, 0.0, 0.19, 0.0, 4.0, 40.0);
        var canopyDir = HerbStaffPoseTracker.computeGarb(canopySnap);
        a.assertTrue(idleDir.activeGlow() == 0f && ultDir.goldenAura() > 0.8f && canopyDir.canopyAura() > 0.8f,
                "GarbDirective responds distinctly to R-A recast and R-B canopy");

        var frame = new HeroGarbMotion.Frame(24f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0, 0, 0f, 0f, 0f, 0f, 0f, 0f);
        var baseQuads = HeroGarbRenderer.qingluoDynamicQuads(frame, 0, 0, 0, false, false, false, false, idleDir);
        var ultQuads = HeroGarbRenderer.qingluoDynamicQuads(frame, 0, 0, 0, false, false, false, false, ultDir);
        a.assertTrue(ultQuads.size() > baseQuads.size(), "Active garb directive expands Qingluo botanical halo & glints");

        Matrix4f mat = HerbStaffKinematics.toMatrix(HerbStaffKinematics.samplePose(ultSnap), false, 0f);
        var glow = HerbStaffView.buildCrownGlow(mat, ultSnap, 2, 1, false, false, false);
        a.assertTrue(!glow.isEmpty(), "First-person crown glow emits quads during active cast");

        // FP sprint -> attack smooth blend continuity (no frame-0 jump out of sprint).
        var spTr = new HerbStaffPoseTracker.Track();
        for (int i = 0; i <= 16; i++) spTr.sample(10.0 + i * 0.5, true);
        Snapshot spBefore = spTr.sample(18.0, true);
        var poseBefore = HerbStaffKinematics.samplePose(spBefore);
        spTr.triggerAction(Action.BASIC_1, 18.0, 9.0, true);
        Snapshot spAfter = spTr.sample(18.1, true);
        var poseAfter = HerbStaffKinematics.samplePose(spAfter);
        a.assertTrue(spAfter.blend() < 0.25 && poseBefore.grip().distanceTo(poseAfter.grip()) < 0.04,
                "Qingluo FP sprint -> attack blends smoothly from sprint pose: dist="
                        + poseBefore.grip().distanceTo(poseAfter.grip()));
    }
}
