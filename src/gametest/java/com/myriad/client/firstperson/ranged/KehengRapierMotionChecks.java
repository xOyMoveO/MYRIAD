package com.myriad.client.firstperson.ranged;

import com.myriad.client.ClientAssertions;
import com.myriad.client.firstperson.ranged.KehengRapierPoseTracker.Action;
import com.myriad.client.firstperson.ranged.KehengRapierPoseTracker.Snapshot;
import com.myriad.client.render.HeroGarbRenderer;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Pure-math quantitative gate for Keheng (时律·刻衡 / {@code hengke}) at 30/60/120 fps:
 * FP sprint low-carry &amp; sprint-to-lunge continuity, true-switch draw-equip suppression,
 * full-kit FP skill overlays &amp; sagittal mirroring, real-time camera bounds, exact 3D Z-Y-X
 * 12 px waist weld, Wide/Slim fist-centred rapier grip, F5 inspect escapement spin, and coat clearance.
 */
public final class KehengRapierMotionChecks {
    private KehengRapierMotionChecks() {}

    public static void verify(ClientAssertions h) {
        verifyFirstPersonSprintDrawAndSkills(h);
        verifyWatchAndCuts(h);
        verifyCameraBounds(h);
        verifyThirdPersonRigAndGrip(h);
        verifyGarbLinkage(h);
        System.out.println("[MYRIAD-KEHENG-RAPIER-MOTION] PASS: 30/60/120fps FP sprint/draw/skills, camera bounds, 12px waist weld, TP fencer grip & garb");
    }

    private static void verifyFirstPersonSprintDrawAndSkills(ClientAssertions h) {
        // 1. True-switch draw-equip envelope: zero when idle/active, monotonic smooth decay on real switch.
        h.assertTrue(KehengRapierPose.computeDrawEquip(20.0, Double.NEGATIVE_INFINITY, 0f, false) == 0f,
                "Idle without slot switch produces zero equip drop");
        float dStart = KehengRapierPose.computeDrawEquip(10.0, 10.0, 0.68f, false);
        float dMid = KehengRapierPose.computeDrawEquip(12.5, 10.0, 0.68f, false);
        float dEnd = KehengRapierPose.computeDrawEquip(16.0, 10.0, 0.68f, false);
        h.assertTrue(Math.abs(dStart - 0.68f) < 1e-4f && dMid > 0.10f && dMid < 0.60f && dEnd == 0f,
                "Draw equip eases monotonically on real slot switch (start=" + dStart + ", mid=" + dMid + ", end=" + dEnd + ")");
        h.assertTrue(KehengRapierPose.computeDrawEquip(11.0, 10.0, 0.68f, true) == 0f,
                "Active attack/skill immediately suppresses equip drop");

        // 2. 30/60/120 fps sprint low-carry + sprint-to-lunge transition continuity & sagittal mirroring.
        for (int fps : new int[]{30, 60, 120}) {
            double dt = 20.0 / fps;
            var controller = new KehengRapierPose.Controller();
            controller.attack(20.0, 12.0f);
            Vector3f prevTip = null;
            double sw = 0.0;
            for (double t = 14.0; t <= 32.0; t += dt) {
                boolean active = controller.isActive(t);
                double targetSw = active ? 0.0 : 1.0;
                double rate = active ? (1.0 / 4.5) : (1.0 / 3.5);
                if (sw < targetSw) sw = Math.min(targetSw, sw + rate * dt);
                else sw = Math.max(targetSw, sw - rate * dt);
                var snap = new Snapshot(t, active ? Action.BASIC_THRUST : Action.NONE,
                        active ? Math.clamp((t - 20.0) / 10.0, 0.0, 0.99) : -1.0,
                        Action.NONE, 1.0, 1.0, sw, (float) (t * 0.45), 0.9f, 0f, 0f, false, -1.0, 0.0, 1.0);
                var stab = controller.sample(t);
                var right = KehengRapierPose.sampleFirstPerson(false, stab, snap, sw, 0f, false);
                var left = KehengRapierPose.sampleFirstPerson(true, stab, snap, sw, 0f, false);
                h.assertTrue(right.item().determinant() > 0.1f && left.item().determinant() > 0.1f,
                        "Positive determinant on both hands at " + fps + "fps");

                Vector3f rTip = KehengRapierPose.tipPosition(right.item());
                Vector3f lTip = KehengRapierPose.tipPosition(left.item());
                h.assertTrue(Float.isFinite(rTip.x) && right.palm().z < -0.50f && rTip.z < -0.40f,
                        "Sprint/lunge palm and tip stay safely ahead of near-clip at " + fps + "fps");
                h.assertTrue(Math.abs(lTip.x + rTip.x) < 1e-4f
                                && Math.abs(lTip.y - rTip.y) < 1e-4f
                                && Math.abs(lTip.z - rTip.z) < 1e-4f,
                        "Sagittal left-hand mirror exact for sprint/lunge at " + fps + "fps");
                if (!active && sw > 0.95) {
                    h.assertTrue(right.palm().x > 0.62f && right.palm().y < -0.50f,
                            "FP sprint holds rapier low and clear on outer-right flank (palm=" + right.palm() + ")");
                }
                if (prevTip != null) {
                    float jump = prevTip.distance(rTip);
                    h.assertTrue(jump < 0.42f,
                            "Sprint-to-lunge transition remains continuous (jump=" + jump + " at t=" + t + ")");
                }
                prevTip = rTip;
            }
        }

        // 3. Full-kit FP skill overlays: finite, positive determinant, near-clip safe, exact left-hand mirror.
        for (Action act : Action.values()) {
            if (act == Action.NONE || act == Action.BASIC_THRUST) continue;
            for (double p : new double[]{0.05, 0.35, 0.65, 0.95}) {
                var snap = new Snapshot(80.0 + p * 10.0, act, p, Action.NONE, 1.0, 1.0,
                        0.0, 0f, 0f, 0f, 0f, act == Action.EB_WINDUP, -1.0, 0.0, 1.0);
                var right = KehengRapierPose.sampleFirstPerson(false, KehengRapierPose.REST, snap, 0.0, 0f, false);
                var left = KehengRapierPose.sampleFirstPerson(true, KehengRapierPose.REST, snap, 0.0, 0f, false);
                Vector3f rTip = KehengRapierPose.tipPosition(right.item());
                Vector3f lTip = KehengRapierPose.tipPosition(left.item());
                h.assertTrue(right.item().determinant() > 0.1f && left.item().determinant() > 0.1f,
                        "Positive determinant for FP skill " + act + " p=" + p);
                h.assertTrue(right.palm().z < -0.45f && rTip.z < -0.35f,
                        "FP skill " + act + " clears near-clip plane (palm.z=" + right.palm().z + ", tip.z=" + rTip.z + ")");
                h.assertTrue(Math.abs(lTip.x + rTip.x) < 1e-4f && Math.abs(lTip.y - rTip.y) < 1e-4f,
                        "FP skill " + act + " mirrors sagittally");
            }
        }
    }

    private static void verifyWatchAndCuts(ClientAssertions h) {
        for (int fps : new int[]{30,60,120}) for (boolean reduced : new boolean[]{false,true}) {
            for (Action action : Action.values()) {
                var previous=new Vector3f();
                for(int frame=0; frame<16*fps/20; frame++) {
                    double tick=frame*20.0/fps;
                    var snap=new Snapshot(tick,action,tick/16,Action.NONE,1,1,0,0,0,0,0,false,-1,0,1);
                    var rig=KehengHeldView.sampleRig(snap,reduced);
                    var right=KehengRapierPose.watchFrame(1,snap,0,0,reduced);
                    var left=KehengRapierPose.watchFrame(-1,snap,0,0,reduced);
                    h.assertTrue(right.equals(KehengRapierPose.watchFrame(1,snap,0,0,reduced))
                            && right.determinant()>0 && left.determinant()>0 && Math.abs(right.m30()+left.m30())<1e-5
                            && right.m31()==left.m31() && right.m32()<-.5f && right.m30()<-.22f,
                            "Repeatable mirrored watch stays clear of reticle and camera");
                    var fp=KehengRapierPose.sampleFirstPerson(false,KehengRapierPose.REST,snap,0,0,reduced);
                    var tip=KehengRapierPose.tipPosition(fp.item());
                    h.assertTrue(tip.isFinite()&&tip.z<-.35f&&fp.palm().z<-.45f,"Full action near plane");
                    if (action==Action.EA_BOUNDARY && frame>0)
                        h.assertTrue(previous.distance(fp.palm())<.18f,"Continuous cuts and finishing draw at "+fps+" fps");
                    previous.set(fp.palm());
                    for (boolean slim : new boolean[]{false,true}) for (boolean leftMain : new boolean[]{false,true}) {
                        int side=leftMain?-1:1;
                        var arm=new Matrix4f().rotateZYX(side*rig.offZ(),side*rig.offY(),rig.offX());
                        var grip=arm.transformPosition(new Vector3f(side*(slim?.5f:1)/16f,9f/16f,0));
                        var dial=arm.mul(KehengHeldView.watchArmLocalMatrix(rig,leftMain,slim));
                        h.assertTrue(dial.determinant()>0 && Math.abs(dial.getTranslation(new Vector3f()).distance(grip)-.155f)<1e-5,
                                "Watch remains on off-hand knuckles for both arm widths");
                    }
                }
            }
        }
        for (int i=0;i<5;i++) {
            var pose=KehengRapierPose.cuts((i*2+.85)/16);
            h.assertTrue(pose.sweep()*(i%2==0?1:-1)>.85f && pose.finish()==0,"Five alternating short cuts");
        }
        h.assertTrue(KehengRapierPose.cuts(12.5/16).gather()==1&&KehengRapierPose.cuts(15.0/16).finish()==1,
                "The sixth cut releases after the draw");
    }

    private static void verifyCameraBounds(ClientAssertions h) {
        float[] t0 = KehengRapierCamera.sampleDecayed(-0.90f, 0.70f, -0.60f, 0.0, false, false);
        float mag0 = (float) Math.sqrt(t0[0] * t0[0] + t0[1] * t0[1] + t0[2] * t0[2]);
        h.assertTrue(mag0 <= KehengRapierCamera.MAX_ANGLE_DEG + 1e-4f && KehengRapierCamera.MAX_ANGLE_DEG < 0.70f,
                "Camera kick magnitude capped <= 0.65 deg (got " + mag0 + ")");

        float[] tLater = KehengRapierCamera.sampleDecayed(-0.90f, 0.70f, -0.60f, 0.15, false, false);
        float magLater = (float) Math.sqrt(tLater[0] * tLater[0] + tLater[1] * tLater[1] + tLater[2] * tLater[2]);
        h.assertTrue(magLater < mag0 * 0.35f && magLater > 0f,
                "Camera feedback decays smoothly in wall-clock seconds");

        float[] left = KehengRapierCamera.sampleDecayed(-0.30f, 0.20f, -0.18f, 0.0, true, false);
        float[] right = KehengRapierCamera.sampleDecayed(-0.30f, 0.20f, -0.18f, 0.0, false, false);
        h.assertTrue(Math.abs(left[0] - right[0]) < 1e-5f
                        && Math.abs(left[1] + right[1]) < 1e-5f
                        && Math.abs(left[2] + right[2]) < 1e-5f,
                "Camera feedback mirrors yaw/roll cleanly on left main arm");

        float[] reduced = KehengRapierCamera.sampleDecayed(-0.30f, 0.20f, -0.18f, 0.0, false, true);
        h.assertTrue(Math.abs(reduced[0]) <= Math.abs(right[0]) * 0.26f,
                "Reduced motion damps camera kick to <= 25%");
    }

    private static void verifyThirdPersonRigAndGrip(ClientAssertions h) {
        // 1. Exact 3D Z-Y-X 12 px waist pivot weld across full kit + sprint + F5 inspect.
        for (Action act : Action.values()) {
            for (double p : new double[]{0.0, 0.25, 0.50, 0.75, 0.99}) {
                var snap = new Snapshot(100.0, act, act == Action.NONE ? -1.0 : p,
                        Action.NONE, 1.0, 1.0, act == Action.NONE ? 1.0 : 0.0,
                        12.0f, 0.85f, 0f, 0.3f, false, -1.0, 0.0, 1.0);
                var rig = KehengHeldView.sampleRig(snap, false);
                verifyWaistWeld(h, rig, "action=" + act + " p=" + p);
            }
        }

        // 2. Idle stance: fist-centred grip on Wide & Slim, positive determinant, forward-upward en-garde blade.
        var idleSnap = new Snapshot(20.0, Action.NONE, -1.0, Action.NONE, 1.0, 1.0,
                0.0, 0f, 0f, 0f, 0f, false, -1.0, 0.0, 1.0);
        var idleRig = KehengHeldView.sampleRig(idleSnap, false);
        for (boolean left : new boolean[]{false, true}) {
            for (boolean slim : new boolean[]{false, true}) {
                Matrix4f local = KehengHeldView.rapierArmLocalMatrix(idleRig, left, slim);
                h.assertTrue(local.determinant() > 0.1f,
                        "TP rapier matrix strictly positive determinant (left=" + left + ", slim=" + slim + ")");
                Vector3f grip = local.transformPosition(new Vector3f(0f, KehengRapierPose.GRIP_Y, 0f));
                float expectedX = (left ? 1f : -1f) * (slim ? 0.5f : 1.0f) / 16f;
                h.assertTrue(Math.abs(grip.x - expectedX) < 1e-4f,
                        "TP rapier leather grip centred in fist for left=" + left + " slim=" + slim);

                Matrix4f worldApprox = new Matrix4f().rotateX(idleRig.mainX()).mul(local);
                Vector3f bladeDir = worldApprox.transformDirection(new Vector3f(0f, 1f, 0f)).normalize();
                // PlayerModel space: -Y is UP, -Z is FORWARD. En-garde needle points forward & slightly upward.
                h.assertTrue(bladeDir.z < -0.80f && bladeDir.y < -0.15f,
                        "Idle TP rapier points forward-upward in en-garde stance (bladeDir=" + bladeDir + ")");
            }
        }

        // 3. Sprint stance: torso leans forward smoothly, arm abducts outward clear of legs, blade elevated above ground.
        var sprintSnap = new Snapshot(40.0, Action.NONE, -1.0, Action.NONE, 1.0, 1.0,
                1.0, 18.0f, 1.0f, 0f, 0f, false, -1.0, 0.0, 1.0);
        var sprintRig = KehengHeldView.sampleRig(sprintSnap, false);
        h.assertTrue(sprintRig.bodyPitch() > 0.09f && sprintRig.bodyPitch() < 0.15f && sprintRig.mainY() > 0.30f,
                "TP sprint leans torso forward and abducts main arm clear of legs");
        Matrix4f sprintWorld = new Matrix4f().rotateX(sprintRig.mainX())
                .mul(KehengHeldView.rapierArmLocalMatrix(sprintRig, false, false));
        Vector3f sprintBlade = sprintWorld.transformDirection(new Vector3f(0f, 1f, 0f)).normalize();
        h.assertTrue(sprintBlade.y < -0.15f && sprintBlade.z < -0.70f,
                "TP sprint keeps rapier blade elevated above floor & clear of legs (blade=" + sprintBlade + ")");

        // 4. R-B windup keeps right arm abducted outward (never crossing into torso) & blade locked forward.
        var rbWind = KehengHeldView.sampleRig(new Snapshot(50.0, Action.RB_WINDUP, 0.65, Action.NONE, 1.0, 1.0,
                0.0, 0f, 0f, 0f, 0f, false, -1.0, 0.0, 1.0), false);
        h.assertTrue(rbWind.mainY() > 0.12f,
                "R-B windup keeps main arm abducted clear of torso (mainY=" + rbWind.mainY() + ")");

        // 5. F5 third-person inspect steps escapement guard and performs full 360 salute spin.
        var inspStart = KehengHeldView.sampleRig(new Snapshot(10.0, Action.NONE, -1.0, Action.NONE, 1.0, 1.0,
                0.0, 0f, 0f, 0f, 0f, false, 0.02, 0.0, 1.0), false);
        var inspMid = KehengHeldView.sampleRig(new Snapshot(40.0, Action.NONE, -1.0, Action.NONE, 1.0, 1.0,
                0.0, 0f, 0f, 0f, 0f, false, 0.65, 0.0, 1.0), false);
        var inspEnd = KehengHeldView.sampleRig(new Snapshot(78.0, Action.NONE, -1.0, Action.NONE, 1.0, 1.0,
                0.0, 0f, 0f, 0f, 0f, false, 0.98, 0.0, 1.0), false);
        verifyWaistWeld(h, inspMid, "inspect mid");
        float baseSpin = inspStart.bladeSpin();
        h.assertTrue((inspMid.bladeSpin() - baseSpin) > 2.2f
                        && Math.abs((inspEnd.bladeSpin() - baseSpin) - (float) (Math.PI * 2.0)) < 0.08f,
                "F5 TP inspect executes escapement step + seamless 360-degree salute (start=" + baseSpin
                        + ", mid=" + inspMid.bladeSpin() + ", end=" + inspEnd.bladeSpin() + ")");
    }

    private static void verifyWaistWeld(ClientAssertions h, KehengHeldView.RigPose rig, String label) {
        Vector3f offset = KehengHeldView.waistOriginOffset(rig.bodyYaw(), rig.bodyPitch(), rig.bodyRoll(), 1.0f);
        Quaternionf rot = new Quaternionf().rotateZ(rig.bodyRoll()).rotateY(rig.bodyYaw()).rotateX(rig.bodyPitch());
        Vector3f bottom = rot.transform(new Vector3f(0f, 12.0f, 0f)).add(offset);
        h.assertTrue(bottom.distance(new Vector3f(0f, 12.0f, 0f)) < 1e-4f,
                "Exact 12px waist bottom weld holds for " + label + " (got " + bottom + ")");
    }

    private static void verifyGarbLinkage(ClientAssertions h) {
        for (float motion : new float[]{0f, 1f}) {
            for (float sprint : new float[]{0f, 0.5f, 1f}) {
                for (float t = 0f; t < 40f; t += 4f) {
                    float pitch = HeroGarbRenderer.computeKehengCoatPitch(sprint, 0.2f, 0f, 0f, 0.3f, 0.4f, 0.16f, t, motion);
                    h.assertTrue(pitch >= 0.08f && pitch <= 0.98f,
                            "Keheng rear coat hem stays strictly rearward >= 0.08 rad (got " + pitch + ")");
                }
            }
        }
    }
}
