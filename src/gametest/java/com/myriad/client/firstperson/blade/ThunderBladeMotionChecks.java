package com.myriad.client.firstperson.blade;

import com.myriad.client.ClientAssertions;
import com.myriad.client.firstperson.blade.ThunderBladePoseTracker.Action;
import com.myriad.client.firstperson.blade.ThunderBladePoseTracker.GarbDirective;
import com.myriad.client.firstperson.blade.ThunderBladePoseTracker.Snapshot;
import com.myriad.client.firstperson.blade.ThunderBladePoseTracker.Track;
import com.myriad.client.render.HeroGarbMotion;
import com.myriad.client.render.HeroGarbRenderer;
import com.myriad.network.payload.ThunderSkillViewPayload;
import com.myriad.network.payload.WeaponPosePayload;
import com.myriad.network.payload.WeaponPosePayload.Move;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Quantitative 30 / 60 / 120 fps motion-gate assertions for Tianxing's ADR 0009
 * Thunder Sword first-person kinematics, hit-stop / stale-receipt fence, camera feedback,
 * third-person skeletal rig, vertical-blade grip alignment, and smooth thunder-wheel garb linkage.
 */
public final class ThunderBladeMotionChecks {
    private ThunderBladeMotionChecks() {}

    public static void verify(ClientAssertions a) {
        verifyIdleAndSprint(a);
        verifyMultiFpsActionsAndMirroring(a);
        verifyHitStopAndStaleReceiptFence(a);
        verifyInspectAndInterrupts(a);
        verifyThirdPersonRigAndGrip(a);
        verifyGarbLinkageAndPhaseIntegrator(a);
        System.out.println("[MYRIAD-THUNDER-BLADE-MOTION] PASS: 30/60/120fps kinematics, hit-stop fence, TP rig/grip, smooth wheel phase");
    }

    private static void verifyIdleAndSprint(ClientAssertions a) {
        var track = new Track();
        Snapshot idle = track.sample(10.0, false, 0f, 0f, 0, false, 0, false);
        Matrix4f rightIdle = ThunderBladeKinematics.sampleMatrix(idle, false, 0f, false);
        Matrix4f leftIdle = ThunderBladeKinematics.sampleMatrix(idle, true, 0f, false);
        assertFinitePositiveMirror(a, rightIdle, leftIdle, "idle");

        // Broad face readability: blade normal (local +Z) must not be perpendicular to view vector
        Vector3f normal = rightIdle.transformDirection(new Vector3f(0f, 0f, 1f)).normalize();
        Vector3f toCam = rightIdle.getTranslation(new Vector3f()).negate().normalize();
        a.assertTrue(Math.abs(normal.dot(toCam)) > 0.35f,
                "Idle blade broad face must stay readable (not a thin vertical sliver): dot=" + Math.abs(normal.dot(toCam)));

        // Smooth sprint entry & sprint-to-attack continuity
        for (int i = 0; i < 16; i++) {
            Snapshot s = track.sample(20.0 + i * 0.5, true, i * 0.6f, 0.9f, 0, false, 0, false);
            Matrix4f mr = ThunderBladeKinematics.sampleMatrix(s, false, 0f, false);
            Matrix4f ml = ThunderBladeKinematics.sampleMatrix(s, true, 0f, false);
            assertFinitePositiveMirror(a, mr, ml, "sprint-" + i);
            Vector3f tip = ThunderBladeKinematics.bladeTip(mr);
            a.assertTrue(tip.z < -0.18f && mr.m32() < -0.35f, "Sprint clears near plane");
        }
        Snapshot preAttack = track.sample(28.0, true, 9.6f, 0.9f, 0, false, 0, false);
        Matrix4f beforeMat = ThunderBladeKinematics.sampleMatrix(preAttack, false, 0f, false);
        track.triggerBasic(28.0, 14.0);
        Snapshot atAttack = track.sample(28.0, true, 9.6f, 0.9f, 0, false, 0, false);
        Matrix4f afterMat = ThunderBladeKinematics.sampleMatrix(atAttack, false, 0f, false);
        a.assertTrue(beforeMat.getTranslation(new Vector3f()).distance(afterMat.getTranslation(new Vector3f())) < 0.03f,
                "Sprint-to-attack blends seamlessly without sudden jump");
    }

    private static void verifyMultiFpsActionsAndMirroring(ClientAssertions a) {
        int[] skillCues = {
                ThunderSkillViewPayload.GROUND,
                ThunderSkillViewPayload.ARC_READY,
                ThunderSkillViewPayload.ARC_FIRE,
                ThunderSkillViewPayload.GUARD,
                ThunderSkillViewPayload.SLASH_READY,
                ThunderSkillViewPayload.SLASH_FIRE,
                ThunderSkillViewPayload.NINE_FIRE,
                ThunderSkillViewPayload.JUDGMENT_READY,
                ThunderSkillViewPayload.JUDGMENT_FIRE
        };

        for (int fps : new int[]{30, 60, 120}) {
            double step = 20.0 / fps;
            // 3-hit basic combo
            var basicTrack = new Track();
            double t = 100.0;
            for (int hit = 0; hit < 3; hit++) {
                basicTrack.triggerBasic(t, 14.0);
                for (int i = 0; i < (int) Math.ceil(16.0 / step); i++) {
                    double now = t + i * step;
                    Snapshot s = basicTrack.sample(now, false, 0f, 0f, hit, hit == 2, 1, false);
                    Matrix4f mr = ThunderBladeKinematics.sampleMatrix(s, false, 0f, false);
                    Matrix4f ml = ThunderBladeKinematics.sampleMatrix(s, true, 0f, false);
                    assertFinitePositiveMirror(a, mr, ml, "basic-" + hit + "-fps" + fps);
                    a.assertTrue(mr.equals(ThunderBladeKinematics.sampleMatrix(s, false, 0f, false), 1e-6f),
                            "Same-frame repeat query must be idempotent");
                    var fb = ThunderBladeKinematics.cameraFeedback(s, false, 1f, false);
                    a.assertTrue(Math.abs(fb.pitchDeg()) <= ThunderBladeKinematics.MAX_CAMERA_DEGREES + 1e-4f
                                    && Math.abs(fb.yawDeg()) <= ThunderBladeKinematics.MAX_CAMERA_DEGREES + 1e-4f
                                    && Math.abs(fb.rollDeg()) <= ThunderBladeKinematics.MAX_CAMERA_DEGREES + 1e-4f,
                            "Camera feedback stays within ADR 0009 cap");
                    var fbZero = ThunderBladeKinematics.cameraFeedback(s, false, 0f, false);
                    var fbRed = ThunderBladeKinematics.cameraFeedback(s, false, 1f, true);
                    a.assertTrue(fbZero.pitchDeg() == 0f && fbZero.rollDeg() == 0f
                                    && fbRed.pitchDeg() == 0f && fbRed.rollDeg() == 0f,
                            "Camera strength=0 and reducedMotion suppress camera feedback");
                }
                t += 11.0;
            }

            // All skill cues including broad-face readability check on hold/charge skills
            int token = 1;
            for (int cue : skillCues) {
                var skTrack = new Track();
                int ticks = (cue == ThunderSkillViewPayload.JUDGMENT_READY) ? 12 : 10;
                a.assertTrue(skTrack.acceptSkillCue(new ThunderSkillViewPayload(cue, ticks, 500L, token++), 500.0, 0.0),
                        "Skill cue accepted: " + cue);
                for (int i = 0; i <= (int) Math.ceil((ticks + 4.0) / step); i++) {
                    double now = 500.0 + i * step;
                    Snapshot s = skTrack.sample(now, false, 0f, 0f, 2, true, 2, false);
                    Matrix4f mr = ThunderBladeKinematics.sampleMatrix(s, false, 0f, false);
                    Matrix4f ml = ThunderBladeKinematics.sampleMatrix(s, true, 0f, false);
                    assertFinitePositiveMirror(a, mr, ml, "skill-" + cue + "-fps" + fps);
                    if (s.active() && i == (int) Math.ceil((ticks * 0.5) / step)
                            && (cue == ThunderSkillViewPayload.ARC_READY
                            || cue == ThunderSkillViewPayload.GUARD
                            || cue == ThunderSkillViewPayload.JUDGMENT_READY)) {
                        Vector3f n = mr.transformDirection(new Vector3f(0f, 0f, 1f)).normalize();
                        Vector3f toCam = mr.getTranslation(new Vector3f()).negate().normalize();
                        a.assertTrue(Math.abs(n.dot(toCam)) > 0.28f,
                                "Skill " + cue + " keeps broad blade face readable: dot=" + Math.abs(n.dot(toCam)));
                    }
                }
            }
        }
    }

    private static void verifyHitStopAndStaleReceiptFence(ClientAssertions a) {
        var track = new Track();
        track.triggerBasic(100.0, 14.0);
        // Inside contact window: accept once, reject duplicate in same stroke
        a.assertTrue(track.acceptBasicContact(100L, 103.5), "Authoritative contact inside window activates hit-stop");
        Snapshot frozen = track.sample(104.0, false, 0f, 0f, 1, false, 0, false);
        a.assertTrue(frozen.hitStopWeight() > 0.1, "Hit-stop weight rises during contact freeze");
        a.assertTrue(!track.acceptBasicContact(101L, 104.1), "Second contact on same stroke is ignored");
        a.assertTrue(!track.acceptBasicContact(99L, 104.2), "Monotonic fence rejects older server tick");

        // Late receipt arriving past contactClose must be discarded and raise fence so next stroke isn't polluted
        var lateTrack = new Track();
        lateTrack.triggerBasic(200.0, 14.0);
        a.assertTrue(!lateTrack.acceptBasicContact(210L, 211.0), "Late receipt past contactClose is rejected");
        lateTrack.triggerBasic(212.0, 14.0);
        a.assertTrue(!lateTrack.acceptBasicContact(210L, 215.0), "Raised fence rejects stale receipt on next stroke");
        a.assertTrue(lateTrack.acceptBasicContact(215L, 215.0), "Fresh receipt on next stroke succeeds");

        // Early receipt deferred until contactOpen
        var earlyTrack = new Track();
        earlyTrack.triggerBasic(300.0, 14.0);
        a.assertTrue(earlyTrack.acceptBasicContact(300L, 300.3), "Early receipt buffered cleanly");
        Snapshot beforeOpen = earlyTrack.sample(300.5, false, 0f, 0f, 0, false, 0, false);
        a.assertTrue(beforeOpen.hitStopWeight() == 0.0, "Hit-stop waits until contactOpen");
        Snapshot afterOpen = earlyTrack.sample(303.0, false, 0f, 0f, 0, false, 0, false);
        a.assertTrue(afterOpen.hitStopWeight() > 0.0, "Deferred early receipt activates once contactOpen arrives");
    }

    private static void verifyInspectAndInterrupts(ClientAssertions a) {
        var track = new Track();
        a.assertTrue(track.startInspect(10.0), "Inspect starts from idle");
        a.assertTrue(!track.startInspect(15.0), "Duplicate inspect ignored while active");
        for (int i = 0; i <= 40; i++) {
            double t = 10.0 + ThunderBladePoseTracker.INSPECT_TICKS * i / 40.0;
            Snapshot s = track.sample(t, false, 0f, 0f, 2, true, 2, false);
            Matrix4f mr = ThunderBladeKinematics.sampleMatrix(s, false, 0f, false);
            Matrix4f ml = ThunderBladeKinematics.sampleMatrix(s, true, 0f, false);
            assertFinitePositiveMirror(a, mr, ml, "inspect-" + i);
            double mw = ThunderBladeKinematics.microWeight(s);
            a.assertTrue(Double.isFinite(mw) && mw >= 0.19 && mw <= 1.0, "Inspect microWeight stays bounded");
        }
        // Attack interrupts inspect immediately without eating input
        a.assertTrue(track.startInspect(100.0), "Inspect restarts after completion");
        track.triggerBasic(120.0, 14.0);
        Snapshot cut = track.sample(120.5, false, 0f, 0f, 0, false, 0, false);
        a.assertTrue(cut.action() == Action.BASIC_1 && cut.inspectProgress() < 0.0,
                "Attack interrupts inspect immediately");
    }

    private static void verifyThirdPersonRigAndGrip(ClientAssertions a) {
        Move[] observerMoves = {
                Move.FIRST, Move.SECOND, Move.THIRD,
                Move.IAI_DASH, Move.NEEDLE_READY, Move.NEEDLE,
                Move.DOME, Move.CLEAVE_READY, Move.CLEAVE,
                Move.RECAST_LIFT, Move.LINE_READY, Move.LINE
        };
        for (Move m : observerMoves) {
            var track = new Track();
            track.acceptWeaponPose(new WeaponPosePayload(42, m, 100L, 12, 0f, 1f, 0f), 100.0, 0.0);
            for (int step = 0; step <= 12; step++) {
                Snapshot s = track.sample(100.0 + step, false, 0f, 0f, 1, true, 1, false);
                var rig = ThunderBladeHeldView.sampleRig(s, false);
                a.assertTrue(Float.isFinite(rig.bodyYaw()) && Float.isFinite(rig.mainX())
                                && rig.wristPitch() >= 1.05f && rig.wristPitch() <= 2.50f,
                        "TP rig finite & safe wristPitch for " + m + ": " + rig.wristPitch());
                for (boolean left : new boolean[]{false, true}) {
                    for (boolean slim : new boolean[]{false, true}) {
                        Matrix4f mat = ThunderBladeHeldView.swordArmLocalMatrix(rig, left, slim);
                        a.assertTrue(mat.isFinite() && mat.determinant() > 0f,
                                "TP sword matrix finite & positive-handed for " + m);
                    }
                }
            }
        }
        // Idle vertical-blade alignment check: model thin Z-axis must align with lateral arm X-axis
        var idleTrack = new Track();
        var idleRig = ThunderBladeHeldView.sampleRig(
                idleTrack.sample(10.0, false, 0f, 0f, 0, false, 0, false), false);
        Matrix4f idleMat = ThunderBladeHeldView.swordArmLocalMatrix(idleRig, false, false);
        Vector3f thinAxis = idleMat.transformDirection(new Vector3f(0f, 0f, 1f)).normalize();
        a.assertTrue(Math.abs(thinAxis.x) > 0.85f,
                "TP sword stands vertically across the fist (thin Z-axis aligned laterally): |x|=" + Math.abs(thinAxis.x));

        // Charge-to-fire hand continuity: EB_READY end -> EB_FIRE start must not dip to idle
        var ebTrack = new Track();
        ebTrack.acceptSkillCue(new ThunderSkillViewPayload(ThunderSkillViewPayload.SLASH_READY, 10, 400L, 1), 400.0, 0.0);
        var ebReadyEnd = ThunderBladeHeldView.sampleRig(
                ebTrack.sample(409.5, false, 0f, 0f, 0, false, 0, false), false);
        ebTrack.acceptSkillCue(new ThunderSkillViewPayload(ThunderSkillViewPayload.SLASH_FIRE, 10, 410L, 1), 410.0, 0.0);
        var ebFireStart = ThunderBladeHeldView.sampleRig(
                ebTrack.sample(410.0, false, 0f, 0f, 0, false, 0, false), false);
        a.assertTrue(Math.abs(ebReadyEnd.mainX() - ebFireStart.mainX()) < 0.08f,
                "TP EB_READY -> EB_FIRE stays raised without 1-frame idle dip: ready="
                        + ebReadyEnd.mainX() + " fire=" + ebFireStart.mainX());
    }

    private static void verifyGarbLinkageAndPhaseIntegrator(ClientAssertions a) {
        var idleTrack = new Track();
        GarbDirective idleDir = ThunderBladePoseTracker.garbDirective(
                idleTrack.sample(10.0, false, 0f, 0f, 0, false, 0, false));
        var ultTrack = new Track();
        ultTrack.acceptSkillCue(new ThunderSkillViewPayload(ThunderSkillViewPayload.JUDGMENT_FIRE, 12, 100L, 1), 100.0, 0.0);
        GarbDirective ultDir = ThunderBladePoseTracker.garbDirective(
                ultTrack.sample(105.0, false, 0f, 0f, 2, true, 2, false));
        a.assertTrue(ultDir.wheelSpinBoost() > idleDir.wheelSpinBoost() + 0.1f
                        && ultDir.arcIntensity() > idleDir.arcIntensity() + 0.4f,
                "GarbDirective amplifies thunder wheel spin and arcs during R-B Judgment");

        // Monotonic phase integrator never jumps backwards when spinRate surges at large tick counts
        var phase = new HeroGarbMotion.PhaseIntegrator();
        float p0 = phase.advance(50000.0, 0.05f);
        float p1 = phase.advance(50000.5, 0.35f);
        float p2 = phase.advance(50001.0, 0.05f);
        a.assertTrue(p1 >= p0 && p2 >= p1 && (p1 - p0) < 0.25f && (p2 - p1) < 0.10f,
                "Monotonic PhaseIntegrator prevents thunder-wheel twitching on rate change: " + p0 + " -> " + p1 + " -> " + p2);

        // Both legacy 8-arg and new 9-arg tianxingDynamicQuads overloads stay valid
        var frame = HeroGarbMotion.Frame.sample(120f, 0.6f, 0.1f, 0.5f, 0.8f, 0.5f, 0.4f, 0.6f, 0.3f);
        var q8 = HeroGarbRenderer.tianxingDynamicQuads(frame, 2, 2, true, 1.2f, 0.2f, 1.0f, false);
        var q9 = HeroGarbRenderer.tianxingDynamicQuads(frame, 2, 2, true, 1.2f, 0.2f, 1.0f, false, 0.6f);
        a.assertTrue(!q8.isEmpty() && !q9.isEmpty(), "Both tianxingDynamicQuads overloads produce live arc quads");
    }

    private static void assertFinitePositiveMirror(ClientAssertions a, Matrix4f right, Matrix4f left, String tag) {
        a.assertTrue(right.isFinite() && left.isFinite() && right.determinant() > 0f && left.determinant() > 0f,
                tag + ": finite & positive-determinant transforms");
        Vector3f rp = right.getTranslation(new Vector3f());
        Vector3f lp = left.getTranslation(new Vector3f());
        a.assertTrue(rp.z < -0.30f && lp.distance(-rp.x, rp.y, rp.z) < 1e-4f,
                tag + ": mirrored grip clears near plane: r=" + rp + " l=" + lp);
        Vector3f rt = ThunderBladeKinematics.bladeTip(right);
        Vector3f lt = ThunderBladeKinematics.bladeTip(left);
        a.assertTrue(rt.z < -0.12f && lt.distance(-rt.x, rt.y, rt.z) < 1e-4f,
                tag + ": mirrored tip clears near plane: r=" + rt + " l=" + lt);
    }
}
