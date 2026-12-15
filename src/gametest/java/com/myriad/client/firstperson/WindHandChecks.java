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
import org.joml.Matrix4f;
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

        verifyIdleRunAndDomainFraming(test);
        verifyBasicAndEmpoweredCuts(test);
        verifyInterruptAndHoldWithdraw(test);
        verifySixSkillsInFrameAndBoomerangSplit(test);
        verifyModelsAndLod(test);
        verifyContactAndStaleFence(test);
        verifyFramerateAndMirroring(test);
        verifyFeatherPeelAndOffhand(test);
        verifyWave3MotionAndFeathers(test);
        verifyWave3VfxGeometry(test);
        verifyWave3ClientRoutePreview(test);
        System.out.println("[MYRIAD-WIND-HAND] PASS: framing/depth, no-stop-sink, 3-cut+PA/PB empowered arcs, in-frame W/Wall, boomerang detach/catch/dissipate, R-A final-eye vs stop, R-B float/collapse, 30/60/120fps mirror, hit-stop fence & VFX");
    }

    private static void verifyIdleRunAndDomainFraming(GameTestHelper test) {
        var motion = new WindHandMotion();
        var idle = motion.poseAt(0);
        Vec3 shaft = idle.shaft().normalize();
        double depthDeg = Math.toDegrees(Math.asin(-shaft.z));
        double tiltDeg = Math.toDegrees(Math.atan2(shaft.y, shaft.x));
        var idleTip = tip(motion, 0);
        test.assertTrue(depthDeg >= 30.0 && depthDeg <= 40.0,
                "Idle depth angle sits within 30..40 deg: " + depthDeg);
        test.assertTrue(tiltDeg >= 30.0 && tiltDeg <= 40.0,
                "Idle outward screen slant sits within 30..40 deg: " + tiltDeg);
        test.assertTrue(idleTip.y < 0.0f && idle.grip().x > 0.30 && idle.grip().y < -0.45 && idle.grip().z <= -0.80,
                "Idle sits lower-right with upper tip cleanly below horizon line: tip=" + idleTip + " grip=" + idle.grip());

        // Smooth run-to-stop deceleration must never dip abruptly off-screen.
        double prevY = motion.poseAt(0, 1.0, false).grip().y;
        double minY = prevY;
        for (int i = 1; i <= 20; i++) {
            double rb = 1.0 - i / 20.0;
            var p = motion.poseAt(i * 0.25, rb, false);
            test.assertTrue(Math.abs(p.grip().y - prevY) < 0.02,
                    "Stopping transition has no sudden vertical drop jump");
            minY = Math.min(minY, p.grip().y);
            prevY = p.grip().y;
        }
        test.assertTrue(minY >= idle.grip().y - 0.06,
                "Run/stop never sinks below idle baseline by more than 0.06: minY=" + minY);

        // Domain sustained float pose stays distinct from default idle while keeping tip below horizon.
        var domPose = motion.poseAt(5.0, 0.0, true);
        var domMat = WindHandRig.weapon(motion, 5.0, 0f, 0.0, true);
        var domTip = domMat.transformPosition(WindHandRig.vector(WindHandRig.TIP));
        test.assertTrue(domPose.grip().y > idle.grip().y + 0.04 && domTip.y < 0.02f,
                "Domain active hover gently lifts blade without crossing horizon line");
    }

    private static void verifyBasicAndEmpoweredCuts(GameTestHelper test) {
        var motion = new WindHandMotion();
        for (int combo = 0; combo < 3; combo++) {
            double tick = combo * 12;
            var entry = motion.poseAt(tick);
            motion.attack(tick, 12, 0);
            test.assertTrue(motion.combo() == combo, "Recovered clicks advance the three-cut sequence");
            if (combo > 0) {
                test.assertTrue(!entry.equals(WindHandMotion.IDLE) && entry.equals(motion.poseAt(tick)),
                        "An immediate next swing blends smoothly from the preceding follow-through");
            }
            var start = tip(motion, tick + WindHandMotion.CUT_FROM);
            var end = tip(motion, tick + WindHandMotion.CUT_TO);
            double direction = combo == 1 ? 1 : -1;
            test.assertTrue((end.x - start.x) * direction > 1.5,
                    "Blade tip sweeps across screen in authored direction for combo " + combo);
            if (combo < 2) {
                test.assertTrue((end.y - start.y) * direction > 0.90,
                        "Diagonal slash/rising cut have full vertical amplitude: combo=" + combo);
            } else {
                test.assertTrue((start.y - end.y) > 0.35,
                        "Third cut sweeps at a bold diagonal angle instead of lying flat on the hotbar");
            }
            var hit = tip(motion, tick + WindHandMotion.HIT);
            test.assertTrue(Math.abs(hit.x) < 0.35 && hit.y > -0.35 && hit.y < 0.15,
                    "Visual contact crosses cleanly in mid-lower view, not flat along the bottom edge: " + hit);
            assertAttachment(test, motion, tick + WindHandMotion.HIT);
            double strike = tick + WindHandMotion.HIT + .17;
            var velocity = tipCenter(motion, strike + .04).subtract(tipCenter(motion, strike - .04));
            var weapon = WindHandRig.weapon(motion, strike, 0);
            var edge = weapon.transformDirection(new Vector3f(1, 0, 0)).normalize();
            var shaft = weapon.transformDirection(new Vector3f(0, 1, 0)).normalize();
            var projected = WindHandRig.vector(velocity);
            projected.sub(new Vector3f(shaft).mul(projected.dot(shaft))).normalize();
            test.assertTrue(edge.dot(projected) > .94f, "The actual celadon edge leads each cut");
            test.assertTrue(materials(test, motion, tick + 1.5).containsAll(Set.of(0, WIND_HD_SWEEP_EDGE,
                    WIND_HD_FILAMENTS, combo == 1 ? WIND_HD_FLOW : WIND_HD_CUT)), "Every cut has the wind layers");
            test.assertTrue(WindHandVfx.geometry(motion, tick + 10, 0).isEmpty(), "Wind ribbon has dissipated on recovery");
        }

        // Empowered PA (lunge thrust) vs PB (heavy cleave) vs normal Cut 1 must be distinctly differentiated.
        motion.reset();
        motion.attack(0, 12, 0);
        var normalHit = motion.poseAt(WindHandMotion.HIT);
        motion.reset();
        motion.attack(0, 12, 1);
        var paHit = motion.poseAt(WindHandMotion.HIT);
        var paEnd = tip(motion, WindHandMotion.CUT_TO);
        test.assertTrue(paHit.grip().z < normalHit.grip().z - 0.16 && paEnd.y > 0.15f,
                "Empowered PA thrusts noticeably deeper forward then flicks upward");

        motion.reset();
        motion.attack(0, 12, 2);
        var pbStart = tip(motion, WindHandMotion.CUT_FROM);
        var pbEnd = tip(motion, WindHandMotion.CUT_TO);
        test.assertTrue((pbEnd.x - pbStart.x) > 2.0 && (pbEnd.y - pbStart.y) > 1.4,
                "Empowered PB delivers a wide rising-cross heavy slash distinct from normal Cut 1");
    }

    private static void verifyInterruptAndHoldWithdraw(GameTestHelper test) {
        var motion = new WindHandMotion();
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
                            && motion.poseAt(REFRESH_LIFE + 5).equals(WindHandMotion.IDLE),
                    "A missing hold refresh withdraws the visible pose and ends local VFX without a dash finish");
            var returning = motion.poseAt(REFRESH_LIFE + 1);
            motion.cue(6, hold == WINDUP ? WINDUP : DASH_HOLD, REFRESH_LIFE + 1, REFRESH_LIFE, .9, Vec3.ZERO);
            test.assertTrue(returning.equals(motion.poseAt(REFRESH_LIFE + 1)), "A delayed refresh resumes from the visible pose");
        }
    }

    private static void verifySixSkillsInFrameAndBoomerangSplit(GameTestHelper test) {
        var motion = new WindHandMotion();
        // Q: short dash thrust -> stop -> clean idle recovery
        motion.prepare(2, 0);
        motion.cue(2, DASH_START, 1, 7, 0, Vec3.ZERO);
        var thrust = motion.poseAt(4);
        motion.cue(2, DASH_HOLD, 4, 7, 0, Vec3.ZERO);
        test.assertTrue(thrust.equals(motion.poseAt(5)) && thrust.grip().z < -1.4 && thrust.shaft().z < -.95,
                "Short dash keeps its straight thrust through server refresh");
        test.assertTrue(materials(test, motion, 5).containsAll(Set.of(WIND_HD_NEEDLE, WIND_HD_FLOW)),
                "Short dash has a bright tip and two lanes");
        motion.cue(2, DASH_STOP, 6, 15, 0, Vec3.ZERO);
        test.assertTrue(motion.poseAt(7.8).grip().y < thrust.grip().y, "Dash stop buffers lower before rising back");
        test.assertTrue(motion.poseAt(16).equals(WindHandMotion.IDLE), "Short dash recovers cleanly to IDLE");

        // W: Spirit Wind Throw — blade core NEVER disappears off-screen; feathers peel sequentially then recondense.
        motion.reset();
        motion.cue(3, CAST, 10, 15, 0, new Vec3(.20, .06, 0));
        for (double dt = 0; dt <= 9.5; dt += 0.25) {
            var p = motion.poseAt(10 + dt);
            test.assertTrue(p.grip().x >= -0.10 && p.grip().x <= 0.65
                            && p.grip().y >= -0.65 && p.grip().y <= -0.20
                            && p.grip().z <= -0.80,
                    "W Throw keeps the celadon core visibly in-frame throughout: dt=" + dt + " grip=" + p.grip());
        }
        test.assertTrue(!SulanBladeDetails.featherVisible(0, motion, null, 13.0, true),
                "W Throw peels feather 0 off the core during the forward fling");
        test.assertTrue(SulanBladeDetails.featherVisible(0, motion, null, 18.0, true),
                "W Throw recondenses feather 0 back onto the spine before recovery completes");
        test.assertTrue(materials(test, motion, 12.6).contains(WIND_HD_FILAMENTS),
                "W Throw launches blade-tip wind streaks");

        // E-A: Wind Wall — wide low-left to right sweeping pull with core always in-frame.
        motion.reset();
        motion.cue(4, CAST, 20, 15, 0, Vec3.ZERO);
        for (double dt = 0; dt <= 10.5; dt += 0.25) {
            var p = motion.poseAt(20 + dt);
            test.assertTrue(p.grip().x >= -0.45 && p.grip().x <= 0.70
                            && p.grip().y >= -0.65 && p.grip().y <= -0.18
                            && p.grip().z <= -0.80,
                    "E-A Wall keeps the blade visibly in-frame throughout: dt=" + dt + " grip=" + p.grip());
        }
        var wallLeft = tip(motion, 21.4);
        var wallRight = tip(motion, 24.2);
        test.assertTrue(wallRight.x - wallLeft.x > 1.5,
                "E-A Wall sweeps broadly from left to right to pull up the wind screen");
        test.assertTrue(materials(test, motion, 23.0).contains(WIND_HD_FLOW), "Wall carries sweeping wind flow");

        // E-B: Returning Wind Blade — detach during flight, boost glow, distinct catch recoil vs dissipate shake!
        motion.reset();
        motion.cue(5, CAST, 30, 15, 0, Vec3.ZERO);
        test.assertTrue(tip(motion, 33.2).x < tip(motion, 31.1).x - 1.2, "Boomerang flings across left in an arc");
        motion.cue(5, BOOMERANG_HOLD, 32, REFRESH_LIFE, 0, Vec3.ZERO, 0);
        test.assertTrue(motion.boomerangDetached(34.0) && !SulanBladeDetails.featherVisible(0, motion, null, 34.0, true),
                "Boomerang flight keeps all feathers detached so only the celadon core stays in hand");
        // Mid-flight basic attack must NOT prematurely regrow feathers.
        motion.attack(35.0, 12, 0);
        test.assertTrue(motion.boomerangDetached(36.0) && !SulanBladeDetails.featherVisible(1, motion, null, 36.0, true),
                "Swinging while boomerang is in flight keeps the hand on the bare celadon core");
        motion.cue(5, BOOMERANG_HOLD, 38, REFRESH_LIFE, 0, Vec3.ZERO, 2);
        test.assertTrue(motion.boomerangBoosted(39.0) && materials(test, motion, 39.0).contains(WIND_HD_FLOW),
                "Borrowed-wind return illuminates the bare celadon core with boost airflow");
        // Branch A: Clean catch -> backward recoil impulse + ring flecks.
        motion.cue(5, BOOMERANG_CATCH, 40, RELEASE_LIFE, 0, Vec3.ZERO, 1);
        test.assertTrue(!motion.boomerangDetached(41.0) && SulanBladeDetails.featherVisible(0, motion, null, 41.0, true),
                "Catch reattaches feathers cleanly");
        var catchMeet = motion.poseAt(41.2);
        var catchRecoil = motion.poseAt(42.8);
        test.assertTrue(catchRecoil.grip().z - catchMeet.grip().z > 0.16,
                "Boomerang catch delivers a tangible catch-and-recoil impulse");
        test.assertTrue(materials(test, motion, 41.5).contains(WIND_HD_RING_FLECKS),
                "Boomerang catch flashes a crisp feather-snap ring");
        test.assertTrue(motion.poseAt(50.0).equals(WindHandMotion.IDLE), "Catch recovers cleanly to IDLE");

        // Branch B: Intercept/Dissipate -> light horizontal shake, NO catch recoil impulse, NO snap ring.
        motion.reset();
        motion.cue(5, CAST, 60, 15, 0, Vec3.ZERO);
        motion.cue(5, BOOMERANG_HOLD, 62, REFRESH_LIFE, 0, Vec3.ZERO, 1);
        motion.cue(5, BOOMERANG_DISSIPATE, 65, RELEASE_LIFE, 0, Vec3.ZERO, 1);
        var dissEarly = motion.poseAt(66.2);
        var dissMid = motion.poseAt(67.8);
        test.assertTrue(Math.abs(dissMid.grip().z - dissEarly.grip().z) < 0.08,
                "Boomerang dissipate never fakes a catch recoil impulse");
        test.assertTrue(!materials(test, motion, 66.5).contains(WIND_HD_RING_FLECKS),
                "Boomerang dissipate never flashes a fake catch snap ring");
        var anchor = new Vector3f(-0.14f, 0.85f, 0f);
        var catchFeather = SulanBladeDetails.featherTransform(0, motion, null, 66.0, true, 1.0f);
        test.assertTrue(catchFeather.getScale(new Vector3f()).x < 0.8f,
                "Dissipate recondenses feathers in place by scaling up instead of flying in from afar");
        test.assertTrue(motion.poseAt(75.0).equals(WindHandMotion.IDLE), "Dissipate recovers cleanly to IDLE");

        // R-A: windup -> dash -> planned final eye (stage=1) vs aborted stop (stage=0).
        motion.reset();
        motion.cue(6, WINDUP, 80, 7, 0, Vec3.ZERO);
        motion.cue(6, WINDUP, 82, 7, .4, Vec3.ZERO);
        motion.cue(6, WINDUP, 84, 7, .8, Vec3.ZERO);
        test.assertTrue(motion.chargeProgress(85) > .55, "R-A windup follows server charge progress");
        motion.cue(6, CANCEL, 86, 7, 0, Vec3.ZERO);
        test.assertTrue(motion.poseAt(91).equals(WindHandMotion.IDLE), "Canceled windup eases smoothly to IDLE");

        motion.cue(6, DASH_START, 100, 7, 0, Vec3.ZERO);
        motion.cue(6, DASH_STOP, 103, 15, 0, Vec3.ZERO, 1);
        var finalCutPose = motion.poseAt(104.8);
        test.assertTrue(!WindHandVfx.geometry(motion, 104.2, 0).isEmpty(),
                "R-A planned final-eye finish emits a crisp closing slash ribbon");

        motion.reset();
        motion.cue(6, DASH_START, 100, 7, 0, Vec3.ZERO);
        motion.cue(6, DASH_STOP, 103, 15, 0, Vec3.ZERO, 0);
        var abortStopPose = motion.poseAt(104.8);
        test.assertTrue(abortStopPose.grip().distanceTo(finalCutPose.grip()) > 0.35
                        && WindHandVfx.geometry(motion, 104.2, 0).isEmpty(),
                "R-A aborted stop cleanly withdraws without executing the planned final-eye flourish");

        // R-B: open -> collapse cleanly distinguishable and recovers to IDLE.
        motion.reset();
        motion.cue(7, CAST, 120, 15, 0, Vec3.ZERO, 0);
        var openPeak = motion.poseAt(123.6);
        test.assertTrue(materials(test, motion, 123.0).contains(WIND_HD_RING_FLECKS),
                "Domain open carries blade-anchored wind flecks");
        motion.cue(7, CAST, 132, 15, 0, Vec3.ZERO, 1);
        var collapsePeak = motion.poseAt(135.8);
        test.assertTrue(openPeak.grip().x > collapsePeak.grip().x + 0.30,
                "Domain open pushes outward while collapse draws cleanly inward");
        motion.reset();
        test.assertTrue(motion.poseAt(140).equals(WindHandMotion.IDLE)
                && WindHandVfx.geometry(motion, 140, 0).isEmpty(), "Clearing the owner removes every view effect");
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
        contact.startBasic(10.0, 10.44, 13.5);
        test.assertTrue(Math.abs(contact.animationTime(11.5) - 11.5) < 1e-9 && contact.impactAge(11.5) < 0,
                "Whiffing never triggers local hit-stop");
        contact.receiveBasic(11L, 11.2, false);
        double warped = contact.animationTime(11.8);
        test.assertTrue(warped < 11.8 && (11.8 - warped) <= 1.5 && contact.impactAge(11.8) >= 0,
                "Confirmed basic hit triggers bounded local hit-stop");
        contact.startBasic(22.0, 22.44, 25.5);
        contact.receiveBasic(12L, 22.5, true);
        test.assertTrue(Math.abs(contact.animationTime(23.0) - 23.0) < 1e-9 && contact.impactAge(23.0) < 0,
                "Stale BASIC_CONTACT receipt from an earlier swing cannot trigger hit-stop on the next cut");
    }

    private static void verifyFramerateAndMirroring(GameTestHelper test) {
        var motion = new WindHandMotion();
        for (int emp = 0; emp <= 2; emp++) {
            motion.reset();
            motion.attack(0, 12, emp);
            for (double step : new double[]{20.0 / 30.0, 20.0 / 60.0, 20.0 / 120.0}) {
                for (double t = 0; t <= 12.0; t += step) {
                    var right = WindHandRig.weapon(motion, t, 0);
                    var left = HandedView.weapon(right, true);
                    assertFiniteAndMirrored(test, right, left, "basic emp=" + emp + " t=" + t);
                }
            }
        }
        // Also verify all active skills at 30/60/120 FPS for finite poses, near-clip safety & sagittal mirroring.
        for (int ab : new int[]{3, 4, 5, 7}) {
            motion.reset();
            motion.cue(ab, CAST, 0, RELEASE_LIFE, 0, Vec3.ZERO, 0);
            for (double step : new double[]{20.0 / 30.0, 20.0 / 60.0, 20.0 / 120.0}) {
                for (double t = 0; t <= 10.5; t += step) {
                    var right = WindHandRig.weapon(motion, t, 0);
                    var left = HandedView.weapon(right, true);
                    assertFiniteAndMirrored(test, right, left, "skill " + ab + " t=" + t);
                }
            }
        }
    }

    private static void assertFiniteAndMirrored(GameTestHelper test, Matrix4f right, Matrix4f left, String label) {
        var rPos = right.getTranslation(new Vector3f());
        var lPos = left.getTranslation(new Vector3f());
        var rPommel = right.transformPosition(new Vector3f(0f, -0.43f, 0f));
        test.assertTrue(right.isFinite() && left.isFinite()
                        && rPos.z <= -0.25f && lPos.z <= -0.25f && rPommel.z <= -0.20f,
                "Weapon pose stays finite and safely clear of near clip (" + label + ")");
        test.assertTrue(Math.abs(lPos.x + rPos.x) < 1e-4f
                        && Math.abs(lPos.y - rPos.y) < 1e-4f
                        && Math.abs(lPos.z - rPos.z) < 1e-4f,
                "Left-hand view mirrors X exactly once across the sagittal plane (" + label + ")");
    }

    private static void verifyFeatherPeelAndOffhand(GameTestHelper test) {
        var motion = new WindHandMotion();
        var anchor = new Vector3f(-0.14f, 0.85f, 0f);
        var idlePos = SulanBladeDetails.featherTransform(0, motion, null, 0, true, 1.0f).transformPosition(new Vector3f(anchor));
        test.assertTrue(idlePos.distance(anchor) < 1e-5f, "Feathers nest flush in the blade at idle");
        var inspectFrame = SulanMotion.Frame.sample(SulanMotion.Cue.INSPECT, 0.30f, 0f, 0f, false, false);
        float freeDist = SulanBladeDetails.featherTransform(0, motion, inspectFrame, 10, true, 1.0f)
                .transformPosition(new Vector3f(anchor)).distance(anchor);
        float offDist = SulanBladeDetails.featherTransform(0, motion, inspectFrame, 10, true, 0.55f)
                .transformPosition(new Vector3f(anchor)).distance(anchor);
        test.assertTrue(freeDist > 0.05f && offDist > 0.02f && offDist < freeDist,
                "Inspect peels feathers cleanly and narrows toss radius when holding an offhand item");

        // Passive-ready slight feather spread must also respect offhand narrowing.
        var readyFrame = new SulanMotion.Frame(SulanMotion.Cue.REST, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f,
                0f, 0f, 10f, false, false, false, 1f, true, 1);
        float readyFree = SulanBladeDetails.featherTransform(0, motion, readyFrame, 10, true, 1.0f)
                .transformPosition(new Vector3f(anchor)).distance(anchor);
        float readyOff = SulanBladeDetails.featherTransform(0, motion, readyFrame, 10, true, 0.55f)
                .transformPosition(new Vector3f(anchor)).distance(anchor);
        test.assertTrue(readyFree > 0.02f && readyOff < readyFree,
                "Passive-ready feather spread is visible and narrows cleanly when offhand is occupied");
    }

    private static void verifyWave3MotionAndFeathers(GameTestHelper test) {
        var anchor = new Vector3f(-0.14f, 0.85f, 0f);
        var motion = new WindHandMotion();

        WindHandMotion.Pose[] stagePoses = new WindHandMotion.Pose[3];
        Vector3f[] stageFeathers = new Vector3f[3];
        for (int stage = 1; stage <= 3; stage++) {
            motion.reset();
            motion.cue(2, DASH_START, 0, REFRESH_LIFE, 0, Vec3.ZERO, stage);
            stagePoses[stage - 1] = motion.poseAt(2.5);
            stageFeathers[stage - 1] = SulanBladeDetails.featherTransform(0, motion, null, 2.5, true, 1.0f)
                    .transformPosition(new Vector3f(anchor));
            for (double step : new double[]{20.0 / 30.0, 20.0 / 60.0, 20.0 / 120.0}) {
                var right = WindHandRig.weapon(motion, Math.min(2.5, step * 3), 0);
                var left = HandedView.weapon(right, true);
                assertFiniteAndMirrored(test, right, left, "Q stage " + stage);
            }
            motion.cue(2, DASH_STOP, 3.0, RELEASE_LIFE, 0, Vec3.ZERO, stage);
            test.assertTrue(motion.poseAt(13.0).equals(WindHandMotion.IDLE),
                    "Q stage " + stage + " settles cleanly back to IDLE");
        }
        test.assertTrue(!stagePoses[0].equals(stagePoses[1]) && !stagePoses[1].equals(stagePoses[2])
                        && !stagePoses[0].equals(stagePoses[2]),
                "Q stages 1/2/3 produce three distinct hand poses");
        test.assertTrue(stageFeathers[0].distance(stageFeathers[1]) > 0.02f
                        && stageFeathers[1].distance(stageFeathers[2]) > 0.02f
                        && stageFeathers[0].distance(stageFeathers[2]) > 0.04f,
                "Q stages 1/2/3 produce three distinct feather plate articulations");

        motion.reset();
        motion.cue(6, WINDUP, 0, REFRESH_LIFE, 0.85, Vec3.ZERO);
        var foldPos = SulanBladeDetails.featherTransform(0, motion, null, 2.0, true, 1.0f).transformPosition(new Vector3f(anchor));
        motion.cue(6, DASH_START, 3.0, REFRESH_LIFE, 0, Vec3.ZERO);
        var spreadPos = SulanBladeDetails.featherTransform(0, motion, null, 5.0, true, 1.0f).transformPosition(new Vector3f(anchor));
        motion.cue(6, DASH_STOP, 6.0, RELEASE_LIFE, 0, Vec3.ZERO, 1);
        var settlePos = SulanBladeDetails.featherTransform(0, motion, null, 7.0, true, 1.0f).transformPosition(new Vector3f(anchor));
        test.assertTrue(foldPos.distance(spreadPos) > 0.12f && spreadPos.distance(settlePos) > 0.01f,
                "R-A folds feathers inward on windup, spreads wide on dash, and eases on finish");

        motion.reset();
        motion.cue(7, CAST, 0, RELEASE_LIFE, 0, Vec3.ZERO, 0);
        var openPose = motion.poseAt(3.6);
        var openFeather = SulanBladeDetails.featherTransform(0, motion, null, 2.2, true, 1.0f).transformPosition(new Vector3f(anchor));
        test.assertTrue(motion.poseAt(11.0).equals(WindHandMotion.IDLE), "R-B open settles cleanly to IDLE");

        motion.reset();
        motion.cue(7, CAST, 0, RELEASE_LIFE, 0, Vec3.ZERO, 1);
        var collapsePose = motion.poseAt(3.8);
        var collapseFeather = SulanBladeDetails.featherTransform(0, motion, null, 2.2, true, 1.0f).transformPosition(new Vector3f(anchor));
        test.assertTrue(!openPose.equals(collapsePose) && openPose.grip().x > collapsePose.grip().x + 0.30,
                "R-B open pushes blade outward while collapse pulls cleanly inward");
        test.assertTrue(openFeather.distance(collapseFeather) > 0.04f,
                "R-B open and collapse drive distinct feather spin vs inward reassembly");
        test.assertTrue(motion.poseAt(11.0).equals(WindHandMotion.IDLE), "R-B collapse settles cleanly to IDLE");
    }

    private static void verifyWave3VfxGeometry(GameTestHelper test) {
        Vec3 origin = Vec3.ZERO;
        Vec3 forward = new Vec3(0, 0, 9);

        var qWarn = new AbilityVfxPayload(1, -1, 4, 2, CHARGE, origin, forward, 1.5f, 359, 4, 100, false);
        test.assertTrue(qWarn.valid(), "Q danger corridor payload passes wire validation");
        var qWarnFull = WindVfxGeometry.build(qWarn, 1.5f, false);
        var qWarnLow = WindVfxGeometry.build(qWarn, 1.5f, true);
        test.assertTrue(!qWarnFull.isEmpty() && !qWarnLow.isEmpty() && qWarnLow.size() <= qWarnFull.size() && qWarnFull.size() <= 192,
                "Q danger corridor builds finite full & reduced geometry");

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

        var recallBeam = new AbilityVfxPayload(1, -1, 4, 7, BEAM, new Vec3(8, 0.65, 0), new Vec3(0, 0.65, 0), 0.18f, 272, 8, 100, false);
        var recallMesh = AbilityVfxGeometry.build(recallBeam, 2.0f, false);
        test.assertTrue(!recallMesh.isEmpty() && recallMesh.size() <= 192, "R-B eye-recall inflow builds crisp filament ribbons");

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
