package com.myriad.client.firstperson.dagger;

import com.myriad.client.ClientAssertions;
import com.myriad.client.firstperson.dagger.CenduMotion.Cue;
import com.myriad.client.firstperson.dagger.CenduMotion.Frame;
import com.myriad.client.firstperson.dagger.CenduSpearPrototype.Move;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.world.entity.HumanoidArm;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Quantitative numerical gate for Cendu's upgraded FP sprint carry, sprint-to-action continuity,
 * real-time decaying 3-axis camera feedback, 12 px Z-Y-X waist-pivoted TP skeletal rig,
 * Wide/Slim dual-palm spear clearance, F5 inspect, and mantle/garb anti-clipping bounds.
 */
public final class CenduSpearMotionChecks {
    private static final float TAN_HALF_HUD_FOV = (float) Math.tan(Math.toRadians(35));

    private CenduSpearMotionChecks() {}

    public static void verify(ClientAssertions h) {
        verifyFirstPersonSprintAndTransitions(h);
        verifyCameraBoundsAndDecay(h);
        verifyThirdPersonRigWeldAndGrip(h);
        verifyGarbBounds(h);
        System.out.println("[MYRIAD-CENDU-SPEAR-MOTION] PASS: 30/60/120fps FP sprint/transitions, camera bounds, 12px waist weld, TP dual-palm grip & garb");
    }

    private static void verifyFirstPersonSprintAndTransitions(ClientAssertions h) {
        var proto = new CenduSpearPrototype();
        var rest = proto.item(0, false);

        // 1. Smooth sprint carry across 30/60/120 fps: finite, positive det, near-plane safe,
        // crosshair clear, and exact sagittal L/R mirror.
        for (int fps : new int[]{30, 60, 120}) {
            int steps = fps;
            for (int i = 0; i <= steps; i++) {
                float u = (float) i / steps;
                float sw = Math.min(1f, u * 2f);
                float phase = u * 12f;
                proto.stance(0f, 0f, 0f, 0f, 0f, 0f, sw, phase);
                double t = 10.0 + u * 20.0;
                Matrix4f r = proto.item(t, false);
                Matrix4f l = proto.item(t, true);
                h.assertTrue(r.isFinite() && l.isFinite() && r.determinant() > 0 && l.determinant() > 0,
                        "FP sprint matrix finite and positive det at fps=" + fps + " i=" + i);
                Vector3f tipR = CenduSpearPrototype.spearTip(r);
                Vector3f tipL = CenduSpearPrototype.spearTip(l);
                Vector3f pommelR = CenduSpearPrototype.spearPommel(r);
                h.assertTrue(tipR.z < -0.15f && pommelR.z < -0.15f,
                        "FP sprint near-plane safe tip.z=" + tipR.z + " pommel.z=" + pommelR.z);
                h.assertTrue(tipL.distance(-tipR.x, tipR.y, tipR.z) < 1e-4f,
                        "FP sprint sagittal mirror err=" + tipL.distance(-tipR.x, tipR.y, tipR.z));
                float hudX = tipR.x / (-2f * tipR.z * TAN_HALF_HUD_FOV);
                float hudY = tipR.y / (-2f * tipR.z * TAN_HALF_HUD_FOV);
                h.assertTrue(hudX > 0.03f || hudY < -0.04f,
                        "FP sprint keeps crosshair clear hud=(" + hudX + "," + hudY + ")");
            }
        }

        // 2. Sprint-to-attack & sprint-to-skill Hermite continuity (zero jump at entry tick).
        proto.stance(0f, 0f, 0f, 0f, 0f, 0f, 1.0f, 2.4f);
        Matrix4f beforeAttack = proto.item(100.0, false);
        h.assertTrue(!beforeAttack.equals(rest, 1e-2f), "Full sprint carry differs visibly from idle REST");
        proto.attack(100.0, 14.0, 100.0, false);
        h.assertTrue(proto.item(100.0, false).equals(beforeAttack, 1e-4f),
                "Sprint -> basic thrust entry is continuous without snap");
        proto.stance(0f, 0f, 0f, 0f, 0f, 0f, 0.0f, 0.0f);
        h.assertTrue(proto.item(proto.settledAt(), false).equals(rest, 1e-5f),
                "Sprint-entered thrust settles cleanly back to REST");

        proto.reset();
        proto.stance(0f, 0f, 0f, 0f, 0f, 0f, 1.0f, 3.8f);
        Matrix4f beforeSweep = proto.item(200.0, false);
        proto.startMove(Move.SWEEP, 6, 200.0, 200.0);
        h.assertTrue(proto.item(200.0, false).equals(beforeSweep, 1e-4f),
                "Sprint -> SWEEP entry is continuous without snap");
    }

    private static void verifyCameraBoundsAndDecay(ClientAssertions h) {
        CenduSpearCamera.reset();
        float[] r0 = CenduSpearCamera.sampleDecayed(-1.8f, 1.4f, 1.4f, 0.0, false, false);
        float[] l0 = CenduSpearCamera.sampleDecayed(-1.8f, 1.4f, 1.4f, 0.0, true, false);
        float mag0 = (float) Math.sqrt(r0[0] * r0[0] + r0[1] * r0[1] + r0[2] * r0[2]);
        h.assertTrue(mag0 <= CenduSpearCamera.MAX_ANGLE_DEG + 1e-4f,
                "Camera kick strictly capped <= 0.65 deg, got " + mag0);
        h.assertTrue(Math.abs(r0[0] - l0[0]) < 1e-5f
                        && Math.abs(r0[1] + l0[1]) < 1e-5f
                        && Math.abs(r0[2] + l0[2]) < 1e-5f,
                "Camera kick mirrors yaw/roll across sagittal plane");

        float[] rMid = CenduSpearCamera.sampleDecayed(-0.48f, 0.18f, 0.34f, 0.12, false, false);
        float[] rLate = CenduSpearCamera.sampleDecayed(-0.48f, 0.18f, 0.34f, 0.60, false, false);
        float magMid = (float) Math.sqrt(rMid[0] * rMid[0] + rMid[1] * rMid[1] + rMid[2] * rMid[2]);
        float magLate = (float) Math.sqrt(rLate[0] * rLate[0] + rLate[1] * rLate[1] + rLate[2] * rLate[2]);
        h.assertTrue(magLate < magMid && magLate < 0.01f,
                "Camera feedback decays monotonically in real seconds: mid=" + magMid + " late=" + magLate);

        float[] reduced = CenduSpearCamera.sampleDecayed(-0.48f, 0.18f, 0.34f, 0.0, false, true);
        float magRed = (float) Math.sqrt(reduced[0] * reduced[0] + reduced[1] * reduced[1] + reduced[2] * reduced[2]);
        h.assertTrue(magRed <= 0.25f * CenduSpearCamera.MAX_ANGLE_DEG + 1e-4f,
                "Reduced motion scales camera feedback down <= 25%: " + magRed);
    }

    private static void verifyThirdPersonRigWeldAndGrip(ClientAssertions h) {
        for (boolean slim : new boolean[]{false, true}) {
            for (HumanoidArm main : HumanoidArm.values()) {
                var mesh = PlayerModel.createMesh(CubeDeformation.NONE, slim);
                var model = new PlayerModel(LayerDefinition.create(mesh, 64, 64).bakeRoot(), slim);
                var state = new AvatarRenderState();
                state.mainArm = main;
                state.ageScale = 1.0f;

                // Test every Cue plus sprint carry and F5 inspect timeline.
                for (Cue cue : Cue.values()) {
                    float maxAge = cue == Cue.INSPECT ? (float) CenduSpearPrototype.INSPECT_DURATION : 12f;
                    for (int step = 0; step <= 8; step++) {
                        float u = step / 8f;
                        float age = u * maxAge;
                        float w = cue == Cue.REST ? 0f : (cue == Cue.INSPECT ? 1f : Math.min(1f, Math.min(u * 4f, (1f - u) * 3f)));
                        float sw = cue == Cue.REST ? u : 0f;
                        Frame frame = new Frame(cue, age, w, sw, 0f, 0f, 0f, 0f, 0f, true, age, sw, age * 0.7f);

                        model.resetPose();
                        float baseLX = model.leftArm.x, baseLY = model.leftArm.y, baseLZ = model.leftArm.z;
                        float baseRX = model.rightArm.x, baseRY = model.rightArm.y, baseRZ = model.rightArm.z;
                        CenduHeldView.pose(model, state, frame, true);

                        // 1. Exact 12 px Z-Y-X waist weld check: bottom of rotated torso must stay at (0, 12, 0).
                        Quaternionf torsoRot = new Quaternionf()
                                .rotateZ(model.body.zRot).rotateY(model.body.yRot).rotateX(model.body.xRot);
                        Vector3f waistBottom = torsoRot.transform(new Vector3f(0f, 12f, 0f))
                                .add(model.body.x, model.body.y, model.body.z);
                        h.assertTrue(waistBottom.distance(0f, 12f, 0f) < 1e-4f,
                                "12px waist bottom welded to pelvis for " + cue + " slim=" + slim + " got=" + waistBottom);

                        // 2. Rigid head & shoulder weld checks.
                        Vector3f bodyTop = new Vector3f(model.body.x, model.body.y, model.body.z);
                        h.assertTrue(bodyTop.distance(model.head.x, model.head.y, model.head.z) < 1e-4f,
                                "Head rigidly welded to torso top for " + cue);
                        Vector3f expL = torsoRot.transform(new Vector3f(baseLX, baseLY, baseLZ)).add(bodyTop);
                        Vector3f expR = torsoRot.transform(new Vector3f(baseRX, baseRY, baseRZ)).add(bodyTop);
                        h.assertTrue(expL.distance(model.leftArm.x, model.leftArm.y, model.leftArm.z) < 1e-4f
                                        && expR.distance(model.rightArm.x, model.rightArm.y, model.rightArm.z) < 1e-4f,
                                "Shoulders rigidly welded to torso sockets for " + cue);

                        // 3. Pelvis leg y-anchor stays flush at y=12 (no torso-leg gap).
                        h.assertTrue(Math.abs(model.leftLeg.y - 12f) < 1e-4f
                                        && Math.abs(model.rightLeg.y - 12f) < 1e-4f,
                                "Legs stay flush at y=12 for " + cue);

                        // 4. Dual-palm spear grip positive det, alignment, and non-clipping front palm clearance.
                        Vector3f rear = CenduHeldView.palm(model, state, main);
                        Vector3f front = CenduHeldView.palm(model, state, main.getOpposite());
                        var rig = CenduHeldView.sampleRig(frame, false);
                        Matrix4f mat = CenduHeldView.grip(rear, front, main == HumanoidArm.LEFT, rig.slide(), rig.shaftSpin());
                        h.assertTrue(mat.isFinite() && mat.determinant() > 0f,
                                "TP grip finite and positive det for " + cue + " main=" + main + " slim=" + slim);
                        if (cue == Cue.REST || cue == Cue.INSPECT) {
                            // Front palm must remain well forward of chest plane (z < -0.22 blocks).
                            h.assertTrue(front.z < -0.22f,
                                    "Front palm clears chest without clipping for " + cue + " z=" + front.z);
                        }
                    }
                }
            }
        }
    }

    private static void verifyGarbBounds(ClientAssertions h) {
        for (int i = 0; i <= 20; i++) {
            float u = i / 20f;
            Frame f = new Frame(Cue.REST, i, 0f, u, u * 0.5f, 0f, 0.2f * u, 0f, 0.5f * u, true, i * 1.3f, u, i * 0.6f);
            var garb = CenduHeldView.computeGarb(f, 0.28f * u, false);
            h.assertTrue(garb.cloakPitch() >= CenduHeldView.MIN_CLOAK_PITCH - 1e-5f,
                    "Cloak pitch always clears back >= 0.11 rad, got " + garb.cloakPitch());
            h.assertTrue(garb.cordPitch() <= CenduHeldView.MAX_CORD_PITCH + 1e-5f,
                    "Front cord pitch clears thighs <= -0.18 rad, got " + garb.cordPitch());
            h.assertTrue(Float.isFinite(garb.cloakRoll()) && Float.isFinite(garb.cordRoll())
                            && Math.abs(garb.cloakRoll()) <= 0.35f && Math.abs(garb.cordRoll()) <= 0.37f,
                    "Garb roll stays bounded and smooth");
        }
    }
}
