package com.myriad.client.firstperson;

import com.myriad.character.ability.AbilityVfxGeometry;
import com.myriad.character.skills.sulan.ThousandWindDashSkill;
import com.myriad.character.skills.sulan.WindEyes;
import com.myriad.character.skills.sulan.WindVfxGeometry;
import com.myriad.client.firstperson.hand.SulanBladeContact;
import com.myriad.client.firstperson.hand.SulanBladeDetails;
import com.myriad.client.firstperson.hand.SulanMotion;
import com.myriad.client.firstperson.hand.WindHandMotion;
import com.myriad.client.firstperson.hand.WindHandRig;
import com.myriad.client.firstperson.hand.WindHandVfx;
import com.myriad.network.payload.AbilityVfxPayload;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static com.myriad.character.ability.AbilityVfxGeometry.BEAM;
import static com.myriad.character.ability.AbilityVfxGeometry.BURST;
import static com.myriad.character.ability.AbilityVfxGeometry.CHARGE;
import static com.myriad.character.ability.AbilityVfxGeometry.SEAL;
import static com.myriad.character.ability.AbilityVfxMaterials.*;
import static com.myriad.character.skills.sulan.WindCastAnimation.*;

public final class WindHandChecks {
    private WindHandChecks() {}

    public static void verify(GameTestHelper test) {
        var motion = new WindHandMotion();
        test.assertTrue(WindHandVfx.geometry(motion, 0, 0).isEmpty(), "Sulan's idle view has no attack trail");
        for (int combo = 0; combo < 3; combo++) {
            double tick = combo * 12;
            var entry = motion.poseAt(tick);
            motion.attack(tick, 12);
            test.assertTrue(motion.combo() == combo, "Recovered clicks advance the three-cut sequence");
            if (combo > 0) test.assertTrue(!entry.equals(WindHandMotion.IDLE) && entry.equals(motion.poseAt(tick)),
                    "An immediate next swing blends from the preceding follow-through");
            var start = tip(motion, tick + WindHandMotion.CUT_FROM);
            var end = tip(motion, tick + WindHandMotion.CUT_TO);
            double direction = combo == 1 ? 1 : -1;
            test.assertTrue((end.x - start.x) * direction > 1, "Blade tip sweeps in the authored direction");
            test.assertTrue(combo == 2 ? Math.abs(end.y - start.y) < .15 : (end.y - start.y) * direction > .50,
                    "The two diagonals and low horizontal cut have distinct angles");
            var hit = tip(motion, tick + WindHandMotion.HIT);
            test.assertTrue(Math.abs(hit.x) < .33 && hit.y < -.27,
                    "Each visual strike crosses in front below the reticle");
            assertAttachment(test, motion, tick + WindHandMotion.HIT);
            double strike = tick + WindHandMotion.HIT + .17;
            var velocity = tipCenter(motion, strike + .04).subtract(tipCenter(motion, strike - .04));
            var weapon = WindHandRig.weapon(motion, strike, 0);
            var edge = weapon.transformDirection(new Vector3f(1, 0, 0)).normalize();
            var shaft = weapon.transformDirection(new Vector3f(0, 1, 0)).normalize();
            var projected = WindHandRig.vector(velocity);
            projected.sub(new Vector3f(shaft).mul(projected.dot(shaft))).normalize();
            test.assertTrue(edge.dot(projected) > .95f, "The actual silver edge leads each cut");
            test.assertTrue(materials(test, motion, tick + 1.5).containsAll(Set.of(0, WIND_HD_SWEEP_EDGE,
                    WIND_HD_FILAMENTS, combo == 1 ? WIND_HD_FLOW : WIND_HD_CUT)), "Every cut has the wind layers");
            test.assertTrue(WindHandVfx.geometry(motion, tick + 8, 0).isEmpty(), "Wind ribbon has dissipated on recovery");
        }
        motion.attack(100, 12);
        test.assertTrue(motion.combo() == 0, "A long pause resets the chain");
        double stun = 100 + WindHandMotion.HIT;
        var interruptedBlade = WindHandRig.weapon(motion, stun, 0);
        motion.interrupt(stun);
        test.assertTrue(interruptedBlade.equals(WindHandRig.weapon(motion, stun, 0), 1e-5f)
                && motion.combo() < 0 && WindHandVfx.geometry(motion, stun, 0).isEmpty(),
                "Stun stops the active cut and trail while preserving its grip, shaft and cutting edge");
        var recoveringBlade = WindHandRig.weapon(motion, stun + 1, 0);
        motion.attack(stun + 1, 12);
        test.assertTrue(recoveringBlade.equals(WindHandRig.weapon(motion, stun + 1, 0), 1e-5f) && motion.combo() == 0,
                "A new click starts at the visible recovery pose without waiting for the cosmetic settle");
        for (int hold : new int[]{WINDUP, DASH_START}) {
            motion.reset();
            motion.cue(6, hold, 0, REFRESH_LIFE, .85, Vec3.ZERO);
            var finalHold = motion.poseAt(REFRESH_LIFE - .001);
            test.assertTrue(finalHold.equals(motion.poseAt(REFRESH_LIFE))
                    && WindHandVfx.geometry(motion, REFRESH_LIFE, 0).isEmpty()
                    && motion.poseAt(REFRESH_LIFE + 4).equals(WindHandMotion.IDLE),
                    "A missing hold refresh withdraws the visible pose and ends local VFX without a dash finish");
            var returning = motion.poseAt(REFRESH_LIFE + 1);
            motion.cue(6, hold == WINDUP ? WINDUP : DASH_HOLD, REFRESH_LIFE + 1, REFRESH_LIFE, .9, Vec3.ZERO);
            test.assertTrue(returning.equals(motion.poseAt(REFRESH_LIFE + 1)), "A delayed refresh resumes from the visible pose");
        }

        motion.reset();
        motion.prepare(2, 0);
        motion.cue(2, DASH_START, 1, 7, 0, Vec3.ZERO);
        var thrust = motion.poseAt(4);
        motion.cue(2, DASH_HOLD, 4, 7, 0, Vec3.ZERO);
        test.assertTrue(thrust.equals(motion.poseAt(5)) && thrust.grip().z < -1.5 && thrust.shaft().z < -.95,
                "Short dash keeps its straight thrust through server refresh");
        test.assertTrue(materials(test, motion, 5).containsAll(Set.of(WIND_HD_NEEDLE, WIND_HD_FLOW)),
                "Short dash has a bright tip and two lanes");
        motion.cue(2, DASH_STOP, 6, 15, 0, Vec3.ZERO);
        test.assertTrue(motion.poseAt(7.2).grip().y < thrust.grip().y, "Actual collision/stop lowers the tip");
        test.assertTrue(motion.poseAt(15).equals(WindHandMotion.IDLE), "Short dash recovers fully");

        motion.cue(3, CAST, 16, 15, 0, new Vec3(.24, .08, 0));
        var mark = motion.poseAt(17);
        test.assertTrue(mark.point() > .99 && mark.free().x > -.10 && mark.shaft().y < 0,
                "Mark aims the two fingers and keeps the blade down");
        test.assertTrue(materials(test, motion, 17.5).contains(WIND_HD_FILAMENTS), "Mark sheds a short palm wisp");
        motion.cue(4, CAST, 26, 15, 0, Vec3.ZERO);
        test.assertTrue(motion.poseAt(27.25).palmUp() > .99 && tip(motion, 27.25).y > tip(motion, 26).y + .55,
                "Wall launches an upward cut and an open raised palm");
        test.assertTrue(materials(test, motion, 27.3).contains(WIND_HD_FLOW), "Wall carries upward wind");
        motion.cue(5, CAST, 36, 15, 0, Vec3.ZERO);
        test.assertTrue(tip(motion, 37.15).x < tip(motion, 36).x - .8, "The throw uses a single leftward sweep");
        test.assertTrue(motion.poseAt(46).equals(WindHandMotion.IDLE), "Projectile return has no second hand motion");

        motion.cue(6, WINDUP, 48, 7, 0, Vec3.ZERO);
        motion.cue(6, WINDUP, 50, 7, .4, Vec3.ZERO);
        motion.cue(6, WINDUP, 52, 7, .8, Vec3.ZERO);
        test.assertTrue(motion.chargeProgress(53) > .55 && motion.poseAt(53).grip().y < -.60,
                "Windup follows the actual confirmed progress");
        motion.cue(6, CANCEL, 54, 7, 0, Vec3.ZERO);
        test.assertTrue(motion.poseAt(58).equals(WindHandMotion.IDLE), "Canceled charge eases back to idle");
        motion.cue(6, WINDUP, 60, 7, .9, Vec3.ZERO);
        motion.cue(6, DASH_START, 62, 7, 0, Vec3.ZERO);
        test.assertTrue(motion.poseAt(64).grip().x > .50 && motion.poseAt(64).shaft().z < -.95,
                "The long dash keeps its weapon at the side instead of thrusting centrally");
        motion.cue(6, DASH_STOP, 65, 15, 0, Vec3.ZERO);
        test.assertTrue(tip(motion, 66.2).x > tip(motion, 65).x + .60, "Only the stop cue triggers the side finish");
        motion.cue(7, CAST, 75, 15, 0, Vec3.ZERO);
        var gathered = motion.poseAt(75);
        var spread = motion.poseAt(76.15);
        test.assertTrue(spread.grip().x - spread.free().x > gathered.grip().x - gathered.free().x + .5,
                "Domain opens both arms from a compact gather pose");
        test.assertTrue(materials(test, motion, 76.2).contains(WIND_HD_RING_FLECKS), "Domain includes dissolving wind grains");
        motion.reset();
        test.assertTrue(motion.poseAt(76.2).equals(WindHandMotion.IDLE)
                && WindHandVfx.geometry(motion, 76.2, 0).isEmpty(), "Clearing the owner removes every view effect");

        verifyModelsAndLod(test);
        verifyContactAndStaleFence(test);
        verifyFramerateAndMirroring(test);
        verifyFeatherPeelAndOffhand(test);
        verifyWave3MotionAndFeathers(test);
        verifyWave3VfxGeometry(test);
        verifyWave3ClientRoutePreview(test);
        System.out.println("[MYRIAD-WIND-HAND] PASS: three leading-edge cuts, palm/equip attachment, six cast gestures, wind layers, cancel/stop, LOD, hit-stop fence, 30/60/120fps mirror, feather split, Wave 3 Q/R-A/R-B motion, VFX & route preview");
    }

    private static void verifyModelsAndLod(GameTestHelper test) {
        for (String model : new String[]{
                "fengren", "fengren_core", "fengren_feather_0", "fengren_feather_1", "fengren_feather_2",
                "fengren_mid", "fengren_far",
                "sulan_garb_ponytail", "sulan_garb_bow", "sulan_garb_shoulder_l", "sulan_garb_shoulder_r", "sulan_garb_cape"}) {
            String path = "/assets/myriad/models/item/" + model + ".json";
            try (var in = WindHandChecks.class.getResourceAsStream(path)) {
                test.assertTrue(in != null, "Missing Sulan item/cosmetic model resource: " + path);
                String text = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                if (model.equals("fengren_core") || model.equals("fengren_mid") || model.equals("fengren_far")) {
                    test.assertTrue(text.contains("blade_lead_low") && text.contains("blade_spine_low"),
                            "Hollow spine negative-space ribs must survive LOD: " + model);
                }
            } catch (java.io.IOException e) {
                throw new AssertionError("Failed reading " + path, e);
            }
        }
    }

    private static void verifyContactAndStaleFence(GameTestHelper test) {
        var contact = new SulanBladeContact();
        contact.startBasic(10.0, 10.36, 13.5);
        // Whiff: no receipt -> zero time warp, zero vibration
        test.assertTrue(Math.abs(contact.animationTime(11.5) - 11.5) < 1e-9 && contact.impactAge(11.5) < 0,
                "Whiffing never triggers local hit-stop");
        // Confirmed receipt inside contact window -> bounded <= 75ms (1.5 ticks) warp
        contact.receiveBasic(11L, 11.2, false);
        double warped = contact.animationTime(11.8);
        test.assertTrue(warped < 11.8 && (11.8 - warped) <= 1.5 && contact.impactAge(11.8) >= 0,
                "Confirmed basic hit triggers bounded local hit-stop");
        // Start next swing and deliver a stale receipt from the superseded swing -> fenced out
        contact.startBasic(22.0, 22.36, 25.5);
        contact.receiveBasic(12L, 22.5, true);
        test.assertTrue(Math.abs(contact.animationTime(23.0) - 23.0) < 1e-9 && contact.impactAge(23.0) < 0,
                "Stale BASIC_CONTACT receipt from an earlier swing cannot trigger hit-stop on the next cut");
    }

    private static void verifyFramerateAndMirroring(GameTestHelper test) {
        var motion = new WindHandMotion();
        motion.attack(0, 12);
        for (double step : new double[]{20.0 / 30.0, 20.0 / 60.0, 20.0 / 120.0}) {
            for (double t = 0; t <= 12.0; t += step) {
                var right = WindHandRig.weapon(motion, t, 0);
                var left = HandedView.weapon(right, true);
                var rPos = right.getTranslation(new Vector3f());
                var lPos = left.getTranslation(new Vector3f());
                test.assertTrue(Float.isFinite(rPos.x) && Float.isFinite(lPos.x) && rPos.z < -0.055f && lPos.z < -0.055f,
                        "Weapon pose stays finite and in front of near clip across 30/60/120 FPS");
                test.assertTrue(Math.abs(lPos.x + rPos.x) < 1e-4f && Math.abs(lPos.y - rPos.y) < 1e-4f,
                        "Left-hand view mirrors X exactly once across the sagittal plane");
            }
        }
    }

    private static void verifyFeatherPeelAndOffhand(GameTestHelper test) {
        var motion = new WindHandMotion();
        var anchor = new Vector3f(-0.14f, 0.85f, 0f);
        var idlePos = SulanBladeDetails.featherTransform(0, motion, null, 0, true, 1.0f).transformPosition(new Vector3f(anchor));
        test.assertTrue(idlePos.distance(anchor) < 1e-5f, "Feathers nest flush in the blade at idle");
        var inspectFrame = new SulanMotion.Frame(SulanMotion.Cue.INSPECT, 10f, 1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 10f);
        float freeDist = SulanBladeDetails.featherTransform(0, motion, inspectFrame, 10, true, 1.0f)
                .transformPosition(new Vector3f(anchor)).distance(anchor);
        float offDist = SulanBladeDetails.featherTransform(0, motion, inspectFrame, 10, true, 0.55f)
                .transformPosition(new Vector3f(anchor)).distance(anchor);
        test.assertTrue(freeDist > 0.05f && offDist > 0.02f && offDist < freeDist,
                "Inspect peels feathers cleanly and narrows toss radius when holding an offhand item");
    }

    private static void verifyWave3MotionAndFeathers(GameTestHelper test) {
        var anchor = new Vector3f(-0.14f, 0.85f, 0f);
        var motion = new WindHandMotion();

        // Q 3-stage poses (1=压刃, 2=翻腕, 3=交翼) must have distinct poses & feather articulation
        WindHandMotion.Pose[] stagePoses = new WindHandMotion.Pose[3];
        Vector3f[] stageFeathers = new Vector3f[3];
        for (int stage = 1; stage <= 3; stage++) {
            motion.reset();
            motion.cue(2, DASH_START, 0, REFRESH_LIFE, 0, Vec3.ZERO, stage);
            stagePoses[stage - 1] = motion.poseAt(2.5);
            stageFeathers[stage - 1] = SulanBladeDetails.featherTransform(0, motion, null, 2.5, true, 1.0f)
                    .transformPosition(new Vector3f(anchor));
            // Verify finite pose & sagittal mirroring across 30/60/120 FPS
            for (double step : new double[]{20.0 / 30.0, 20.0 / 60.0, 20.0 / 120.0}) {
                var right = WindHandRig.weapon(motion, Math.min(2.5, step * 3), 0);
                var left = HandedView.weapon(right, true);
                var rPos = right.getTranslation(new Vector3f());
                var lPos = left.getTranslation(new Vector3f());
                test.assertTrue(Float.isFinite(rPos.x) && rPos.z < -0.055f && Math.abs(lPos.x + rPos.x) < 1e-4f,
                        "Q stage " + stage + " stays finite, in front of near clip, and mirrors X cleanly");
            }
            motion.cue(2, DASH_STOP, 3.0, RELEASE_LIFE, 0, Vec3.ZERO, stage);
            test.assertTrue(motion.poseAt(12.5).equals(WindHandMotion.IDLE),
                    "Q stage " + stage + " settles cleanly back to IDLE");
        }
        test.assertTrue(!stagePoses[0].equals(stagePoses[1]) && !stagePoses[1].equals(stagePoses[2])
                        && !stagePoses[0].equals(stagePoses[2]),
                "Q stages 1/2/3 (压刃/翻腕/交翼) produce three distinct hand poses");
        test.assertTrue(stageFeathers[0].distance(stageFeathers[1]) > 0.02f
                        && stageFeathers[1].distance(stageFeathers[2]) > 0.02f
                        && stageFeathers[0].distance(stageFeathers[2]) > 0.04f,
                "Q stages 1/2/3 produce three distinct feather plate articulations");

        // R-A windup fold-wings vs turn spread-wings vs stop settle
        motion.reset();
        motion.cue(6, WINDUP, 0, REFRESH_LIFE, 0.85, Vec3.ZERO);
        var foldPos = SulanBladeDetails.featherTransform(0, motion, null, 2.0, true, 1.0f).transformPosition(new Vector3f(anchor));
        motion.cue(6, DASH_START, 3.0, REFRESH_LIFE, 0, Vec3.ZERO);
        var spreadPos = SulanBladeDetails.featherTransform(0, motion, null, 5.0, true, 1.0f).transformPosition(new Vector3f(anchor));
        motion.cue(6, DASH_STOP, 6.0, RELEASE_LIFE, 0, Vec3.ZERO);
        var settlePos = SulanBladeDetails.featherTransform(0, motion, null, 7.0, true, 1.0f).transformPosition(new Vector3f(anchor));
        test.assertTrue(foldPos.distance(spreadPos) > 0.12f && spreadPos.distance(settlePos) > 0.01f,
                "R-A folds feathers inward on windup, spreads wide on dash, and eases on finish");

        // R-B open (stage=0 / radius<0.5) vs collapse (stage=1 / radius>=0.5)
        motion.reset();
        motion.cue(7, CAST, 0, RELEASE_LIFE, 0, Vec3.ZERO, 0);
        var openPose = motion.poseAt(1.5);
        var openFeather = SulanBladeDetails.featherTransform(0, motion, null, 1.5, true, 1.0f).transformPosition(new Vector3f(anchor));
        test.assertTrue(motion.poseAt(10.0).equals(WindHandMotion.IDLE), "R-B open settles cleanly to IDLE");

        motion.reset();
        motion.cue(7, CAST, 0, RELEASE_LIFE, 0, Vec3.ZERO, 1);
        var collapsePose = motion.poseAt(1.5);
        var collapseFeather = SulanBladeDetails.featherTransform(0, motion, null, 1.5, true, 1.0f).transformPosition(new Vector3f(anchor));
        test.assertTrue(!openPose.equals(collapsePose)
                        && (openPose.grip().x - openPose.free().x) > (collapsePose.grip().x - collapsePose.free().x) + 0.5,
                "R-B open widens arms outward while collapse pulls both hands cleanly inward");
        test.assertTrue(openFeather.distance(collapseFeather) > 0.04f,
                "R-B open and collapse drive distinct feather spin vs inward reassembly");
        test.assertTrue(motion.poseAt(10.0).equals(WindHandMotion.IDLE), "R-B collapse settles cleanly to IDLE");
    }

    private static void verifyWave3VfxGeometry(GameTestHelper test) {
        Vec3 origin = Vec3.ZERO;
        Vec3 forward = new Vec3(0, 0, 9);

        // 1. Q danger telegraph (CHARGE, variant=2, angle=359)
        var qWarn = new AbilityVfxPayload(1, -1, 4, 2, CHARGE, origin, forward, 1.5f, 359, 4, 100, false);
        test.assertTrue(qWarn.valid(), "Q danger corridor payload passes wire validation");
        var qWarnFull = WindVfxGeometry.build(qWarn, 1.5f, false);
        var qWarnLow = WindVfxGeometry.build(qWarn, 1.5f, true);
        test.assertTrue(!qWarnFull.isEmpty() && !qWarnLow.isEmpty() && qWarnLow.size() <= qWarnFull.size() && qWarnFull.size() <= 192,
                "Q danger corridor builds finite full & reduced geometry");

        // 2. R-A warning corridor (BEAM, 6, 359), eye warning ring (SEAL, 6, 359), normal vs final-eye burst (BURST, 6, 360 vs 361)
        var raBeam = new AbilityVfxPayload(1, -1, 4, 6, BEAM, origin, new Vec3(0, 0, 12), 1.4f, 359, 8, 100, false);
        var raSeal = new AbilityVfxPayload(1, -1, 4, 6, SEAL, origin, new Vec3(0, 0, 1), 3.5f, 359, 8, 100, false);
        var raNormal = new AbilityVfxPayload(1, -1, 4, 6, BURST, origin, new Vec3(0, 0, 1), 3.5f, 360, 11, 100, false);
        var raFinal = new AbilityVfxPayload(1, -1, 4, 6, BURST, origin, new Vec3(0, 0, 1), 3.5f, 361, 11, 100, false);
        test.assertTrue(raBeam.valid() && raSeal.valid() && raNormal.valid() && raFinal.valid(),
                "R-A warning and final-eye burst payloads pass wire validation");
        var raBeamMesh = AbilityVfxGeometry.build(raBeam, 2.0f, false);
        var raSealMesh = AbilityVfxGeometry.build(raSeal, 2.0f, false);
        var raNormalMesh = AbilityVfxGeometry.build(raNormal, 4.0f, false);
        var raFinalMesh = AbilityVfxGeometry.build(raFinal, 4.0f, false);
        test.assertTrue(!raBeamMesh.isEmpty() && !raSealMesh.isEmpty() && !raNormalMesh.isEmpty() && !raFinalMesh.isEmpty(),
                "R-A warning leg, eye ring, normal burst and final-eye twin wings are non-empty");
        test.assertTrue(!raNormalMesh.equals(raFinalMesh) && maxY(raFinalMesh) > maxY(raNormalMesh) + 0.6,
                "R-A planned final eye (angle=361) renders higher swept twin wings + upward feather dissipation than normal burst");

        // 3. R-B following domain phases (SEAL, 7, anchor=1, radius=7.0, angle=0/1/2) full & reduced
        var dom0 = new AbilityVfxPayload(1, 1, 4, 7, SEAL, origin, new Vec3(0, 0, 1), 7.0f, 0, 20, 100, false);
        var dom1 = new AbilityVfxPayload(1, 1, 4, 7, SEAL, origin, new Vec3(0, 0, 1), 7.0f, 1, 20, 100, false);
        var dom2 = new AbilityVfxPayload(1, 1, 4, 7, SEAL, origin, new Vec3(0, 0, 1), 7.0f, 2, 20, 100, false);
        var dom0Full = AbilityVfxGeometry.build(dom0, 4.0f, false);
        var dom1Full = AbilityVfxGeometry.build(dom1, 4.0f, false);
        var dom2Full = AbilityVfxGeometry.build(dom2, 4.0f, false);
        var dom0Low = AbilityVfxGeometry.build(dom0, 4.0f, true);
        var dom1Low = AbilityVfxGeometry.build(dom1, 4.0f, true);
        var dom2Low = AbilityVfxGeometry.build(dom2, 4.0f, true);
        test.assertTrue(!dom0Full.equals(dom1Full) && !dom1Full.equals(dom2Full),
                "R-B domain phases 0/1/2 produce distinct visual geometry");
        test.assertTrue(dom0Low.size() < dom0Full.size() && dom1Low.size() < dom1Full.size()
                        && dom1Low.size() > dom0Low.size() && dom2Low.size() == dom1Low.size(),
                "R-B reduced detail strips decorative clouds/leaves while preserving 7.0b, 4.5b and 5.5b pull boundaries");
        test.assertTrue(maxY(dom2Full) <= 0.45 && minHorizontalDist(dom2Full, origin) >= 4.0,
                "R-B domain keeps center and head-height sightline completely open/clear");

        // 4. R-B eye-recall inflow (BEAM & TRAIL, 7, angle=272)
        var recallBeam = new AbilityVfxPayload(1, -1, 4, 7, BEAM, new Vec3(8, 0.65, 0), new Vec3(0, 0.65, 0), 0.18f, 272, 8, 100, false);
        var recallMesh = AbilityVfxGeometry.build(recallBeam, 2.0f, false);
        test.assertTrue(!recallMesh.isEmpty() && recallMesh.size() <= 192, "R-B eye-recall inflow builds crisp filament ribbons");

        // 5. R-B collapse burst (BURST, 7, angle=360..363): vacuum hush phase + eyeCount stacked rings
        var hushMesh = AbilityVfxGeometry.build(
                new AbilityVfxPayload(1, -1, 4, 7, BURST, origin, new Vec3(0, 0, 1), 4.5f, 362, 12, 100, false), 0.5f, false);
        var collapse0 = AbilityVfxGeometry.build(
                new AbilityVfxPayload(1, -1, 4, 7, BURST, origin, new Vec3(0, 0, 1), 4.5f, 360, 12, 100, false), 4.5f, false);
        var collapse1 = AbilityVfxGeometry.build(
                new AbilityVfxPayload(1, -1, 4, 7, BURST, origin, new Vec3(0, 0, 1), 4.5f, 361, 12, 100, false), 4.5f, false);
        var collapse2 = AbilityVfxGeometry.build(
                new AbilityVfxPayload(1, -1, 4, 7, BURST, origin, new Vec3(0, 0, 1), 4.5f, 362, 12, 100, false), 4.5f, false);
        var collapse3 = AbilityVfxGeometry.build(
                new AbilityVfxPayload(1, -1, 4, 7, BURST, origin, new Vec3(0, 0, 1), 4.5f, 363, 12, 100, false), 4.5f, false);
        test.assertTrue(!hushMesh.isEmpty() && !hushMesh.equals(collapse2),
                "R-B collapse starts with a distinct visual inward vacuum-hush contraction");
        test.assertTrue(!collapse0.isEmpty() && collapse1.size() < collapse2.size() && collapse2.size() < collapse3.size()
                        && maxY(collapse3) > maxY(collapse1) + 0.6 && collapse3.size() <= 192,
                "R-B collapse scales cleanly from 0-eye swirl to 1..3 stacked expanding porcelain-feather rings");
    }

    private static void verifyWave3ClientRoutePreview(GameTestHelper test) {
        Vec3 origin = Vec3.ZERO;
        Vec3 aimZ = new Vec3(0, 0, 1);
        var eyeNearOffCone = new WindEyes.EyeRef(1, new Vec3(5, 0, 1), 10, 200);
        var eyeInCone = new WindEyes.EyeRef(2, new Vec3(1, 0, 12), 20, 200);
        var eyeThird = new WindEyes.EyeRef(3, new Vec3(4, 0, 16), 30, 200);
        var eyeBlocked = new WindEyes.EyeRef(4, new Vec3(0, 0, 6), 5, 200);
        ThousandWindDashSkill.LegPassable unblock = (a, b) -> b.distanceToSqr(eyeBlocked.pos()) > 0.01;
        var route = ThousandWindDashSkill.planRoute(
                origin, origin.add(0, 0.5, 0), aimZ,
                List.of(eyeNearOffCone, eyeInCone, eyeThird, eyeBlocked),
                0L, unblock, unblock);
        test.assertTrue(route.size() == 3 && route.get(0).id() == 2 && route.get(1).id() == 3 && route.get(2).id() == 1,
                "R-A shared route planner prioritizes unobstructed eye in 12-degree aim cone then chains nearest remaining eyes");
        var fallback = ThousandWindDashSkill.planRoute(
                origin, origin.add(0, 0.5, 0), new Vec3(0, 0, -1),
                List.of(eyeNearOffCone, eyeInCone),
                0L, (a, b) -> true, (a, b) -> true);
        test.assertTrue(fallback.size() == 2 && fallback.get(0).id() == 1 && fallback.get(1).id() == 2,
                "R-A shared route planner falls back to nearest unobstructed eye when aim cone is empty");
    }

    private static double maxY(List<AbilityVfxGeometry.Quad> quads) {
        double max = Double.NEGATIVE_INFINITY;
        for (var q : quads) {
            for (var v : new Vec3[]{q.a(), q.b(), q.c(), q.d()}) {
                max = Math.max(max, v.y);
            }
        }
        return max;
    }

    private static double minHorizontalDist(List<AbilityVfxGeometry.Quad> quads, Vec3 center) {
        double min = Double.POSITIVE_INFINITY;
        for (var q : quads) {
            for (var v : new Vec3[]{q.a(), q.b(), q.c(), q.d()}) {
                min = Math.min(min, Math.hypot(v.x - center.x, v.z - center.z));
            }
        }
        return min;
    }

    private static Set<Integer> materials(GameTestHelper test, WindHandMotion motion, double now) {
        var quads = WindHandVfx.geometry(motion, now, .17f);
        test.assertTrue(quads.size() <= AttackTrailMesh.MAX_QUADS, "Sulan obeys the first-person mesh budget");
        test.assertTrue(quads.equals(WindHandVfx.geometry(motion, now, .17f)), "Trail samples are independent of render history");
        var out = new HashSet<Integer>();
        for (var quad : quads) {
            out.add(quad.material());
            test.assertTrue(quad.a().z < -.055 && quad.b().z < -.055 && quad.c().z < -.055 && quad.d().z < -.055,
                    "Every wind layer stays in front of the clipping plane");
        }
        return out;
    }

    private static Vector3f tip(WindHandMotion motion, double now) {
        return WindHandRig.weapon(motion, now, 0).transformPosition(WindHandRig.vector(WindHandRig.TIP));
    }

    private static Vec3 tipCenter(WindHandMotion motion, double now) {
        return WindHandRig.tipCenter(motion.poseAt(now));
    }

    private static void assertAttachment(GameTestHelper test, WindHandMotion motion, double now) {
        var pose = motion.poseAt(now);
        for (boolean slim : new boolean[]{false, true}) {
            var weapon = WindHandRig.weapon(motion, now, .67f);
            var armPalm = WindHandRig.arm(pose, false, slim, .67f, weapon)
                    .transformPosition(new Vector3f(slim ? -.5f / 16 : -1f / 16, 8f / 16, 0));
            var bladeGrip = weapon.getTranslation(new Vector3f());
            test.assertTrue(armPalm.distance(bladeGrip) < 1e-5, "The model's grip follows the palm on both skin widths");
        }
    }
}
