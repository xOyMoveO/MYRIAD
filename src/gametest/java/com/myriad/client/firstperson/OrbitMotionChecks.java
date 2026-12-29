package com.myriad.client.firstperson;

import com.myriad.client.ClientAssertions;
import com.myriad.client.firstperson.ranged.OrbitRifleKinematics;
import com.myriad.client.firstperson.ranged.OrbitRifleKinematics.ArmorInput;
import com.myriad.client.firstperson.ranged.OrbitRifleKinematics.RifleInput;
import com.myriad.client.render.HeroGarbMotion;
import com.myriad.client.render.HeroGarbRenderer;
import java.util.HashSet;

/**
 * Quantitative numerical gate for Qinuo's first-person rifle & Sky Armor kinematics
 * and third-person dynamic cosmetic quads.
 */
public final class OrbitMotionChecks {
    private static final double[] FPS_STEPS = {20.0 / 30.0, 20.0 / 60.0, 20.0 / 120.0};

    private OrbitMotionChecks() {}

    public static void verify(ClientAssertions a) {
        verifyRifleIdleSprintAndMirror(a);
        verifyReloadRecoilAndInspect(a);
        verifyEarlyReloadAndSprintToAttackContinuity(a);
        verifyInterruptedReloadAndReentry(a);
        verifyArmorFramingAndMoves(a);
        verifyDynamicQuads(a);
    }

    private static void verifyEarlyReloadAndSprintToAttackContinuity(ClientAssertions a) {
        // 1. Active/perfect early reload (MARK_TICK / v.reload -> 0 at ~60%) must smoothly fast-forward
        //    to 1.0 instead of hard-cutting back to 0.0 mid-cant!
        var track = new com.myriad.client.firstperson.ranged.OrbitPoseTracker.Track();
        double pBefore = track.sampleReloadProgress(19.0, 20, 0, 0f);
        a.assertTrue(pBefore > 0.50 && pBefore < 0.72,
                "Authoritative local reload initializes smoothly without CALIBRATE: p=" + pBefore);
        track.beginReloadFinish(19.0, pBefore, 5.5);
        double prevP = pBefore;
        double maxStepJump = 0.0;
        var prevPose = OrbitRifleKinematics.sampleRifle(new RifleInput(0, false, false, 0, 0, 0, 0,
                Double.POSITIVE_INFINITY, 0, 0, Double.POSITIVE_INFINITY,
                pBefore, true, 0.0, Double.POSITIVE_INFINITY, false,
                Double.POSITIVE_INFINITY, 0, 0, 0, 0));
        for (int i = 1; i <= 24; i++) {
            double t = 19.0 + i * 0.25;
            double p = track.sampleReloadProgress(t, 0, 0, 0f);
            if (p > 0.0) {
                a.assertTrue(p >= prevP - 1e-6, "Early reload fast-forward stays monotonic: " + prevP + " -> " + p);
                prevP = p;
            }
            var curPose = OrbitRifleKinematics.sampleRifle(new RifleInput(0, false, false, 0, 0, 0, 0,
                    Double.POSITIVE_INFINITY, 0, 0, Double.POSITIVE_INFINITY,
                    p, p > 0.0, t - 19.0, Double.POSITIVE_INFINITY, false,
                    Double.POSITIVE_INFINITY, 0, 0, 0, 0));
            double jump = Math.abs(curPose.x() - prevPose.x()) + Math.abs(curPose.y() - prevPose.y())
                    + Math.abs(curPose.roll() - prevPose.roll());
            maxStepJump = Math.max(maxStepJump, jump);
            prevPose = curPose;
        }
        a.assertTrue(prevP > 0.92 && track.sampleReloadProgress(26.0, 0, 0, 0f) == 0.0,
                "Early reload finishes smoothly to upright idle without teleporting (peak=" + prevP + ")");
        a.assertTrue(maxStepJump < 0.25, "Early reload transition has no abrupt jump (maxJump=" + maxStepJump + ")");

        // 2. Sprint-to-attack transition: shooting directly out of sprint must not snap sprint pose in 1 frame.
        var spTrack = new com.myriad.client.firstperson.ranged.OrbitPoseTracker.Track();
        double sp0 = spTrack.sampleSprint(10.0, true);
        double sp1 = spTrack.sampleSprint(10.25, false); // first frame entering shot
        var poseSprint = OrbitRifleKinematics.sampleRifle(new RifleInput(0, false, false, sp0, 0, 0, 0,
                Double.POSITIVE_INFINITY, 0, 0, Double.POSITIVE_INFINITY,
                0, false, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, false,
                Double.POSITIVE_INFINITY, 0, 0, 0, 0));
        var poseShot0 = OrbitRifleKinematics.sampleRifle(new RifleInput(0, false, false, sp1, 0, 0, 0,
                0.25, 0, 0, Double.POSITIVE_INFINITY,
                0, false, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, false,
                Double.POSITIVE_INFINITY, 0, 0, 0, 0));
        double sprintJump = Math.abs(poseShot0.yaw() - poseSprint.yaw()) + Math.abs(poseShot0.roll() - poseSprint.roll());
        a.assertTrue(sp1 > 0.70 && sprintJump < 0.25,
                "Qinuo FP sprint -> shot decays smoothly instead of snapping (sp1=" + sp1 + ", jump=" + sprintJump + ")");
    }

    private static void verifyInterruptedReloadAndReentry(ClientAssertions a) {
        for (double dt : FPS_STEPS) {
            var track = new com.myriad.client.firstperson.ranged.OrbitPoseTracker.Track();
            double start = 50_000.0;
            double initial = track.sampleReloadProgress(start, 20, 0, 0f);
            track.beginReloadFinish(start, initial, 5.5);
            double next = track.sampleReloadProgress(start + dt, 0, 0, 0f);
            a.assertTrue(next > initial && next == track.sampleReloadProgress(start + dt, 0, 0, 0f),
                    "FP and TP share one early reload sample");
            track.sampleSprint(start + dt, true);
            track.reset(); // Interrupt during fast-forward. No progress or sprint weight may leak to another life.
            double now = start + 2 * dt;
            a.assertTrue(track.sampleReloadProgress(now, 0, 0, 0f) == 0 && track.sampleSprint(now, false) == 0,
                    "Clearing the interrupted track leaves idle inputs neutral");
            double fresh = track.sampleReloadProgress(now + dt, 2, 0, 0f);
            a.assertTrue(fresh > 0 && fresh < initial && track.sampleReloadProgress(now + 2 * dt, 2, 0, 0f) > fresh,
                    "New reload starts at its own elapsed time and advances after reset");
        }
    }

    private static void verifyRifleIdleSprintAndMirror(ClientAssertions a) {
        double[] idleZ = new double[4];
        for (int gun = 0; gun < 4; gun++) {
            var rIn = new RifleInput(gun, false, false, 0, 0, 0, 0,
                    Double.POSITIVE_INFINITY, gun, 0, Double.POSITIVE_INFINITY,
                    0, false, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, false,
                    Double.POSITIVE_INFINITY, 0, 0, 0, 0);
            var lIn = new RifleInput(gun, true, false, 0, 0, 0, 0,
                    Double.POSITIVE_INFINITY, gun, 0, Double.POSITIVE_INFINITY,
                    0, false, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, false,
                    Double.POSITIVE_INFINITY, 0, 0, 0, 0);
            var r = OrbitRifleKinematics.sampleRifle(rIn);
            var l = OrbitRifleKinematics.sampleRifle(lIn);
            assertFinite(a, r);
            assertMirrored(a, r, l, "idle gun=" + gun);
            a.assertTrue(r.z() <= -0.45 && r.y() <= -0.34 && r.x() >= 0.36,
                    "Idle rifle must clear crosshair and near plane for gun=" + gun);
            idleZ[gun] = r.z();

            // Sprint must visibly lower and tuck the rifle inward.
            var sp = OrbitRifleKinematics.sampleRifle(new RifleInput(gun, false, false, 1.0, 1.2, 1.0, 0,
                    Double.POSITIVE_INFINITY, gun, 0, Double.POSITIVE_INFINITY,
                    0, false, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, false,
                    Double.POSITIVE_INFINITY, 0, 0, 0, 0));
            assertFinite(a, sp);
            a.assertTrue(sp.y() < r.y() - 0.06 && sp.x() < r.x() - 0.06 && sp.yaw() > r.yaw() + 0.30,
                    "Sprint pose must lower and tuck rifle for gun=" + gun);
        }
        a.assertTrue(idleZ[3] < idleZ[0] - 0.03, "Rail variant must sit deeper than Rapid variant");
    }

    private static void verifyReloadRecoilAndInspect(ClientAssertions a) {
        // Reload sweep across 30/60/120 fps: crosshair clear, magazine drops then seats.
        double minMagY = 0.0;
        for (double dt : FPS_STEPS) {
            for (double t = 0.0; t < 32.0; t += dt) {
                double prog = t / 32.0;
                var r = OrbitRifleKinematics.sampleRifle(new RifleInput(0, false, false, 0, 0, 0, 0,
                        Double.POSITIVE_INFINITY, 0, 0, Double.POSITIVE_INFINITY,
                        prog, true, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, false,
                        Double.POSITIVE_INFINITY, 0, 0, 0, 0));
                var l = OrbitRifleKinematics.sampleRifle(new RifleInput(0, true, false, 0, 0, 0, 0,
                        Double.POSITIVE_INFINITY, 0, 0, Double.POSITIVE_INFINITY,
                        prog, true, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, false,
                        Double.POSITIVE_INFINITY, 0, 0, 0, 0));
                assertFinite(a, r);
                assertMirrored(a, r, l, "reload prog=" + prog);
                a.assertTrue(r.z() <= -0.45 && r.x() >= 0.25, "Reload must stay in lower-right safety corridor");
                minMagY = Math.min(minMagY, r.magY());
            }
        }
        a.assertTrue(minMagY < -0.55, "Reload magazine must drop visibly clear of magwell");

        // Recoil weights: Rail kicks harder than Rapid.
        var rapidKick = OrbitRifleKinematics.sampleRifle(new RifleInput(0, false, false, 0, 0, 0, 0,
                0.5, 0, 0, Double.POSITIVE_INFINITY, 0, false, Double.POSITIVE_INFINITY,
                Double.POSITIVE_INFINITY, false, Double.POSITIVE_INFINITY, 0, 0, 0, 0));
        var railKick = OrbitRifleKinematics.sampleRifle(new RifleInput(3, false, false, 0, 0, 0, 0,
                0.5, 3, 0, Double.POSITIVE_INFINITY, 0, false, Double.POSITIVE_INFINITY,
                Double.POSITIVE_INFINITY, false, Double.POSITIVE_INFINITY, 0, 0, 0, 0));
        var railIdle = OrbitRifleKinematics.sampleRifle(new RifleInput(3, false, false, 0, 0, 0, 0,
                Double.POSITIVE_INFINITY, 3, 0, Double.POSITIVE_INFINITY, 0, false, Double.POSITIVE_INFINITY,
                Double.POSITIVE_INFINITY, false, Double.POSITIVE_INFINITY, 0, 0, 0, 0));
        a.assertTrue((railKick.z() - railIdle.z()) > (rapidKick.z() - (-0.812)) * 1.4,
                "Rail recoil must significantly exceed Rapid recoil");

        // Inspection: stays below center crosshair, visits all 4 forms calmly in order, drones appear & mirror.
        var formsSeen = new HashSet<Integer>();
        double maxDroneAlpha = 0.0;
        for (int i = 1; i < 80; i++) {
            double prog = i / 80.0;
            var r = OrbitRifleKinematics.sampleRifle(new RifleInput(0, false, false, 0, 0, 0, 0,
                    Double.POSITIVE_INFINITY, 0, 0, Double.POSITIVE_INFINITY, 0, false, Double.POSITIVE_INFINITY,
                    Double.POSITIVE_INFINITY, false, Double.POSITIVE_INFINITY, 0, prog, 0, 0));
            var l = OrbitRifleKinematics.sampleRifle(new RifleInput(0, true, false, 0, 0, 0, 0,
                    Double.POSITIVE_INFINITY, 0, 0, Double.POSITIVE_INFINITY, 0, false, Double.POSITIVE_INFINITY,
                    Double.POSITIVE_INFINITY, false, Double.POSITIVE_INFINITY, 0, prog, 0, 0));
            assertFinite(a, r);
            assertMirrored(a, r, l, "inspect prog=" + prog);
            a.assertTrue(r.y() <= -0.20, "Inspection rifle must remain below center crosshair");
            formsSeen.add(r.displayForm());
            maxDroneAlpha = Math.max(maxDroneAlpha, r.droneAlpha());
        }
        a.assertTrue(formsSeen.size() == 4, "Inspection must calmly cycle all 4 rifle variants");
        a.assertTrue(maxDroneAlpha > 0.9, "Inspection must summon escort drones cleanly");
    }

    private static void verifyArmorFramingAndMoves(ClientAssertions a) {
        var idle = OrbitRifleKinematics.sampleArmor(new ArmorInput(false, 1.0, 10.0, 0.0,
                Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, 0, Double.POSITIVE_INFINITY,
                0, 0, Double.POSITIVE_INFINITY, 0, Double.POSITIVE_INFINITY, 0));
        a.assertTrue(Math.abs(idle.left().x()) >= 0.70 && idle.left().y() <= -0.50 && idle.left().z() <= -0.85,
                "Sky Armor arms must sit wide and low for unobstructed center vision");
        a.assertTrue(Math.abs(idle.left().x() + idle.right().x()) < 1e-6, "Sky Armor idle must be symmetric");

        // Alternating left cannon recoil must move left barrel more than right barrel.
        var leftFire = OrbitRifleKinematics.sampleArmor(new ArmorInput(false, 1.0, 10.0, 0.0,
                0.5, Double.POSITIVE_INFINITY, 0, Double.POSITIVE_INFINITY,
                0, 0, Double.POSITIVE_INFINITY, 0, Double.POSITIVE_INFINITY, 0));
        a.assertTrue(leftFire.left().barrelZ() > leftFire.right().barrelZ() + 0.04,
                "Sky Armor alternating shot must recoil active barrel independently");

        // Q charge converges arms inward; W stage-2 deploys twin blades and sweeps inward.
        var qCharge = OrbitRifleKinematics.sampleArmor(new ArmorInput(false, 1.0, 12.0, 0.0,
                Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, 0.85, Double.POSITIVE_INFINITY,
                0, 0, Double.POSITIVE_INFINITY, 0, Double.POSITIVE_INFINITY, 0));
        a.assertTrue(Math.abs(qCharge.right().x()) < Math.abs(idle.right().x()) - 0.08,
                "Sky Armor Q charge must converge arms inward");

        var w2 = OrbitRifleKinematics.sampleArmor(new ArmorInput(false, 1.0, 14.0, 0.0,
                Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, 0, Double.POSITIVE_INFINITY,
                0, 0.45, Double.POSITIVE_INFINITY, 0, Double.POSITIVE_INFINITY, 0));
        a.assertTrue(w2.left().bladeVisible() && w2.right().bladeVisible() && w2.right().bladeScale() > 0.8,
                "Sky Armor W stage 2 must deploy twin blades cleanly");
    }

    private static void verifyDynamicQuads(ClientAssertions a) {
        var sprintFrame = HeroGarbMotion.Frame.sample(20f, 1.0f, 0.2f, 0f, 0f, 0f, 0f, 0f, 0f);
        var rifleQuads = HeroGarbRenderer.qinuoDynamicQuads(sprintFrame, 0f, 0.6f, 0f, false);
        var armorQuads = HeroGarbRenderer.qinuoDynamicQuads(sprintFrame, 1f, 0f, 0.8f, false);
        var reducedQuads = HeroGarbRenderer.qinuoDynamicQuads(sprintFrame, 1f, 0f, 0.8f, true);
        a.assertTrue(!rifleQuads.isEmpty(), "Qinuo sprint/dash should emit exo-wing contrail quads");
        a.assertTrue(armorQuads.size() >= 8, "Sky Armor should emit twin dorsal thruster plume quads");
        a.assertTrue(!reducedQuads.isEmpty(), "Reduced motion Sky Armor should keep minimal finite plumes");
    }

    private static void assertFinite(ClientAssertions a, OrbitRifleKinematics.RiflePose p) {
        a.assertTrue(Double.isFinite(p.x()) && Double.isFinite(p.y()) && Double.isFinite(p.z())
                && Double.isFinite(p.pitch()) && Double.isFinite(p.yaw()) && Double.isFinite(p.roll())
                && Double.isFinite(p.magX()) && Double.isFinite(p.magY()) && Double.isFinite(p.magZ()),
                "All rifle pose values must be finite");
    }

    private static void assertMirrored(ClientAssertions a, OrbitRifleKinematics.RiflePose r,
                                       OrbitRifleKinematics.RiflePose l, String label) {
        a.assertTrue(Math.abs(r.x() + l.x()) < 1e-6 && Math.abs(r.y() - l.y()) < 1e-6 && Math.abs(r.z() - l.z()) < 1e-6
                && Math.abs(r.pitch() - l.pitch()) < 1e-6 && Math.abs(r.yaw() + l.yaw()) < 1e-6
                && Math.abs(r.roll() + l.roll()) < 1e-6
                && Math.abs(r.magX() + l.magX()) < 1e-6 && Math.abs(r.magY() - l.magY()) < 1e-6,
                "Sagittal mirror mismatch for " + label);
    }
}
