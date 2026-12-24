package com.myriad.client.firstperson;

import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.skills.xuanchen.InkVfxGeometry;
import com.myriad.client.firstperson.HandedView;
import com.myriad.client.firstperson.hand.InkHandEffects;
import com.myriad.client.firstperson.hand.InkHandMotion;
import com.myriad.client.firstperson.hand.InkHandRig;
import com.myriad.client.firstperson.hand.InkHeldPose;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.HashSet;
import java.util.Set;

import static com.myriad.character.ability.AbilityVfxMaterials.*;
import static com.myriad.character.skills.xuanchen.InkCastAnimation.*;

public final class InkHandChecks {
    private InkHandChecks() {}

    public static void verify(GameTestHelper h) {
        checkGrip(h, InkHandMotion.IDLE);
        var motion = new InkHandMotion();
        var casts = new HashSet<InkHandMotion.Pose>();
        for (int skill = 2; skill <= 7; skill++) {
            motion.reset();
            motion.cue(skill, RELEASE, 1, 15, 0, 20);
            var pose = motion.pose(2.5);
            h.assertTrue(casts.add(pose), "Every Ink skill uses its own first-person hand pose");
            h.assertTrue(!materials(h, motion, 2.5).isEmpty(), "Every cast has a local treatment");
            h.assertTrue(motion.pose(13).equals(InkHandMotion.IDLE), "Every first-person cast returns to idle");
            checkGrip(h, pose);
        }
        motion.reset();
        motion.cue(4, SELF, 1, 15, 0, 20);
        h.assertTrue(motion.pose(2.35).palm().z > -1.05, "The self-applied gesture is pressed inward");
        for (int skill : new int[]{3, 5, 7}) {
            motion.reset();
            motion.cue(skill, AIM, 1, REFRESH_LIFE, 0, 20);
            var aimed = motion.pose(4);
            motion.cue(skill, AIM, 4, REFRESH_LIFE, 0, 20);
            h.assertTrue(aimed.equals(motion.pose(4)), "A targeting refresh preserves the current hand pose");
            motion.cue(skill, STOP, 5, 8, 0, 20);
            h.assertTrue(motion.pose(9).equals(InkHandMotion.IDLE), "Cancel returns from each distinct targeting pose");
        }
        for (int phase : new int[]{AIM, WINDUP}) {
            motion.reset();
            int skill = phase == AIM ? 3 : 6;
            motion.cue(skill, phase, 0, REFRESH_LIFE, .8, 20);
            var held = motion.pose(REFRESH_LIFE - .001);
            h.assertTrue(held.equals(motion.pose(REFRESH_LIFE))
                    && materials(h, motion, REFRESH_LIFE).isEmpty()
                    && motion.pose(REFRESH_LIFE + 4).equals(InkHandMotion.IDLE),
                    "Expired targeting and gathering poses relax from the final visible pose without a release");
            var returning = motion.pose(REFRESH_LIFE + 1);
            motion.cue(2, RELEASE, REFRESH_LIFE + 1, 15, 0, 20);
            h.assertTrue(returning.equals(motion.pose(REFRESH_LIFE + 1)), "A new cast starts at the current return pose");
        }

        motion.reset();
        motion.cue(6, WINDUP, 0, REFRESH_LIFE, 0, 20);
        motion.cue(6, WINDUP, 5, REFRESH_LIFE, .35, 20);
        motion.cue(6, WINDUP, 10, REFRESH_LIFE, .7, 20);
        h.assertTrue(motion.progress(12) > .65 && motion.pose(12).palm().x > -.33,
                "The array hands gather with reported progress");
        h.assertTrue(materials(h, motion, 12).containsAll(Set.of(INK_HD_BRUSH, INK_HD_GILT)), "Gathering reveals layered ink");
        var gathered = motion.pose(16);
        motion.cue(6, RELEASE, 16, 15, 0, 20);
        var open = motion.pose(17.4);
        h.assertTrue(open.grip().x - open.palm().x > gathered.grip().x - gathered.palm().x + .65,
                "The server opens the hands on release after the charge");
        motion.reset();
        motion.cue(6, WINDUP, 0, REFRESH_LIFE, 0, 20);
        motion.cue(6, STOP, 5, REFRESH_LIFE, 0, 20);
        h.assertTrue(!motion.active(9) && materials(h, motion, 6).isEmpty(), "Interruption settles and removes the gathering ink");

        motion.reset();
        motion.cue(5, RELEASE, 1, 15, 0, 20);
        h.assertTrue(materials(h, motion, 12.75).isEmpty(), "No activation ink before the field forms");
        motion.cue(5, ACTIVATE, 13, 6, 0, 20);
        h.assertTrue(materials(h, motion, 13.5).contains(INK_HD_GILT), "The later field cue produces the gold edge");
        motion.cue(7, RELEASE, 20, 15, 0, 20);
        motion.cue(7, ACTIVATE, 34, 6, 0, 20);
        h.assertTrue(materials(h, motion, 34.5).containsAll(Set.of(INK_HD_BRUSH, INK_HD_GILT)), "The later prison cue crosses the lock");
        motion.reset();

        motion.prepare(0, 1, 20);
        h.assertTrue(motion.combo() == -1 && materials(h, motion, 2.5).isEmpty(), "An unconfirmed click never emits ink or advances the combo");
        var basic = new HashSet<InkHandMotion.Pose>();
        for (int shot = 0; shot < 3; shot++) {
            int time = 10 + 20 * shot;
            motion.prepare(0, time - 1, 20);
            motion.cue(0, BASIC, time, 10, 0, 20);
            h.assertTrue(motion.combo() == shot && basic.add(motion.pose(time + 1.5)), "Three actual launches advance distinct gestures");
            int material = shot == 1 ? INK_HD_FIBERS : INK_HD_PAPER;
            h.assertTrue(materials(h, motion, time + 1.5).containsAll(Set.of(INK_HD_BRUSH, material)), "Every launch has the right view effect");
        }
        motion.cue(0, BASIC, 160, 10, 0, 20);
        h.assertTrue(motion.combo() == 0 && materials(h, motion, 170).isEmpty(), "Idle resets the next launch and no hand effects linger");

        // Verify lift -> send -> settle basic cadence, 30/60/120fps crosshair clearance & left-hand mirroring.
        motion.reset();
        motion.cue(0, BASIC, 10, 10, 0, 20);
        var liftPose = motion.pose(10.45);
        var sendPose = motion.pose(11.30);
        h.assertTrue(liftPose.grip().y > InkHandMotion.IDLE.grip().y + 0.05,
                "Basic attack lifts brush/flag during opening phase (提笔)");
        h.assertTrue(sendPose.grip().z < liftPose.grip().z - 0.15,
                "Basic attack sends talisman forward along -Z (送符)");
        for (int fps : new int[]{30, 60, 120}) {
            double dt = 20.0 / fps;
            for (int shot = 0; shot < 3; shot++) {
                motion.reset();
                motion.cue(0, BASIC, 10, 10, 0, 20);
                for (int step = 0; step < shot; step++) motion.cue(0, BASIC, 10 + (step + 1) * 8, 10, 0, 20);
                double t0 = 10 + shot * 8;
                for (double t = t0; t <= t0 + 8.0; t += dt) {
                    var pose = motion.pose(t);
                    var rightMat = InkHandRig.flag(pose, 0);
                    var leftMat = HandedView.weapon(rightMat, true);
                    var rGrip = rightMat.transformPosition(new Vector3f(0, 0, 0));
                    var rTip = rightMat.transformPosition(new Vector3f(0, 0.92f, 0));
                    var lGrip = leftMat.transformPosition(new Vector3f(0, 0, 0));
                    h.assertTrue(Float.isFinite(rGrip.x) && Float.isFinite(rTip.z) && rGrip.z < -0.35f && rTip.z < -0.35f,
                            "Flag grip & tip stay finite and past near-clip at " + fps + "fps");
                    h.assertTrue(Math.abs(lGrip.x + rGrip.x) < 1e-4f && Math.abs(lGrip.y - rGrip.y) < 1e-4f,
                            "Left-hand flag mirrors across sagittal plane cleanly");
                    // Keep the central portal-aiming window clear of the flag tip during basic strikes.
                    float ndcX = rTip.x / Math.max(0.1f, -rTip.z);
                    float ndcY = rTip.y / Math.max(0.1f, -rTip.z);
                    h.assertTrue(Math.abs(ndcX) > 0.11f || Math.abs(ndcY) > 0.08f,
                            "First-person basic stroke preserves central portal-aiming window (ndcX=" + ndcX + ", ndcY=" + ndcY + ")");
                }
            }
        }
        verifyInkGeometry(h);
        System.out.println("[MYRIAD-INK-HAND] PASS: six casts, both shield directions, three right-click launch poses, synced holds, crosshair clearance and VFX geometry");
    }

    private static void verifyInkGeometry(GameTestHelper h) {
        Vec3 at = new Vec3(0, 64, 0), fwd = new Vec3(0, 64, 1);
        // P-B ordinary (1 ring) vs empowered (2 rings) in normal & reduced modes.
        var ordinarySeal = new AbilityVfxPayload(1, 2, 3, 1, AbilityVfxGeometry.SEAL, at, fwd, .43f, 1, 6, 10, false, 1);
        var empoweredSeal = new AbilityVfxPayload(1, 2, 3, 1, AbilityVfxGeometry.SEAL, at, fwd, .43f, 2, 6, 10, false, 2);
        for (boolean reduced : new boolean[]{false, true}) {
            var qOrd = InkVfxGeometry.build(ordinarySeal, 1.5f, reduced);
            var qEmp = InkVfxGeometry.build(empoweredSeal, 1.5f, reduced);
            h.assertTrue(!qOrd.isEmpty() && qEmp.size() > qOrd.size(),
                    "P-B empowered double-ring seal renders more geometry than ordinary single-ring (reduced=" + reduced + ")");
        }
        // W portal frame, travel underfoot buckle, and Q/E-A refraction entry/exit pen-stroke.
        var gate = new AbilityVfxPayload(1, -1, 3, 3, AbilityVfxGeometry.SEAL, at, fwd, .9f, 0, 6, 10, false, 3);
        var departBuckle = new AbilityVfxPayload(1, -1, 3, 3, AbilityVfxGeometry.BURST, at, fwd, .95f, 90, 10, 10, false);
        var arriveBuckle = new AbilityVfxPayload(1, -1, 3, 3, AbilityVfxGeometry.BURST, at, fwd, .95f, 180, 10, 10, false);
        var refractIn = new AbilityVfxPayload(1, -1, 3, 2, AbilityVfxGeometry.BURST, at, fwd, .82f, 90, 6, 10, false);
        var refractOut = new AbilityVfxPayload(1, -1, 3, 2, AbilityVfxGeometry.BURST, at, fwd, 1.05f, 180, 7, 10, false);
        for (boolean reduced : new boolean[]{false, true}) {
            h.assertTrue(!InkVfxGeometry.build(gate, 1.0f, reduced).isEmpty(), "Portal gate visible (reduced=" + reduced + ")");
            h.assertTrue(!InkVfxGeometry.build(departBuckle, 2.0f, reduced).isEmpty()
                    && !InkVfxGeometry.build(arriveBuckle, 2.0f, reduced).isEmpty(), "Portal travel underfoot buckles visible");
            h.assertTrue(!InkVfxGeometry.build(refractIn, 1.5f, reduced).isEmpty()
                    && !InkVfxGeometry.build(refractOut, 2.0f, reduced).isEmpty(), "Refraction entry & exit pen-strokes visible");
        }
        h.assertTrue(InkVfxGeometry.stationaryWorld(gate) && InkVfxGeometry.stationaryWorld(refractOut)
                && InkVfxGeometry.persistent(ordinarySeal) && InkVfxGeometry.persistent(gate),
                "Stationary world visibility & persistent instance retirement markers match");
        // E-B main wide border vs mirror narrow border, and R-B warning/residual boundaries.
        var ebMain = new AbilityVfxPayload(1, -1, 3, 5, AbilityVfxGeometry.SEAL, at, fwd, 4f, 360, 80, 10, false);
        var ebMirror = new AbilityVfxPayload(1, -1, 3, 5, AbilityVfxGeometry.SEAL, at, fwd, 2.8f, 358, 80, 10, false);
        var rbWarn = new AbilityVfxPayload(1, -1, 3, 7, AbilityVfxGeometry.SEAL, at, fwd, 4.5f, 359, 13, 10, false);
        var rbMirrorField = new AbilityVfxPayload(1, -1, 3, 7, AbilityVfxGeometry.SEAL, at, fwd, 3.15f, 358, 80, 10, false);
        for (boolean reduced : new boolean[]{false, true}) {
            var qMain = InkVfxGeometry.build(ebMain, 10f, reduced);
            var qMir = InkVfxGeometry.build(ebMirror, 10f, reduced);
            h.assertTrue(!qMir.isEmpty() && qMain.size() > qMir.size(),
                    "E-B main wide field + banners has richer geometry than narrow mirror sub-array (reduced=" + reduced + ")");
            h.assertTrue(!InkVfxGeometry.build(rbWarn, 4f, reduced).isEmpty()
                    && !InkVfxGeometry.build(rbMirrorField, 10f, reduced).isEmpty(),
                    "R-B tightening warning and mirror residual field render cleanly (reduced=" + reduced + ")");
        }
        h.assertTrue(AbilityVfxGeometry.build(ebMain, 80f, false).isEmpty(), "Expired Ink VFX produces zero quads");
        var tpBasicLift = InkHeldPose.evaluate(InkHeldPose.Cue.BASIC, 1.5, 8, 0, false);
        var tpBasicSend = InkHeldPose.evaluate(InkHeldPose.Cue.BASIC, 4.0, 8, 0, false);
        var tpReducedSend = InkHeldPose.evaluate(InkHeldPose.Cue.BASIC, 4.0, 8, 0, true);
        var tpBind = InkHeldPose.evaluate(InkHeldPose.Cue.BIND, 4.0, 11, 0, false);
        h.assertTrue(tpBasicLift.flagPitch() < 0 && tpBasicSend.flagPitch() > 0.4f && tpBind.flagPitch() > tpBasicSend.flagPitch(),
                "Third-person InkHeldPose distinguishes lift, forward talisman send, and bind cast");
        h.assertTrue(Math.abs(tpReducedSend.flagPitch() - InkHeldPose.IDLE.flagPitch())
                        < Math.abs(tpBasicSend.flagPitch() - InkHeldPose.IDLE.flagPitch()),
                "Third-person InkHeldPose damps amplitude under reducedMotion");
    }

    private static void checkGrip(GameTestHelper h, InkHandMotion.Pose pose) {
        for (boolean slim : new boolean[]{false, true}) {
            checkPalm(h, pose, slim, 0);
            checkPalm(h, pose, slim, .8f);
        }
    }

    private static void checkPalm(GameTestHelper h, InkHandMotion.Pose pose, boolean slim, float equip) {
        var palm = InkHandRig.arm(pose, false, slim, equip)
                .transformPosition(new Vector3f(slim ? -.5f / 16 : -1f / 16, 8f / 16, 0));
        var handle = InkHandRig.flag(pose, equip).getTranslation(new Vector3f());
        h.assertTrue(palm.distance(handle) < 1e-5, "The wrapped grip remains at the palm on both skin meshes");
    }

    private static Set<Integer> materials(GameTestHelper h, InkHandMotion motion, double at) {
        var quads = InkHandEffects.geometry(motion, at, 0);
        h.assertTrue(quads.size() < 16, "Ink hand mesh stays within a low draw budget");
        var materials = new HashSet<Integer>();
        for (var q : quads) {
            h.assertTrue(q.a().z < -.2 && q.d().z < -.2 && q.alpha() > 0 && q.alpha() <= 1,
                    "Visible lower-screen layers are finite and bounded");
            materials.add(q.material());
        }
        return materials;
    }
}
