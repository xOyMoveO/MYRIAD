package com.myriad.client.firstperson.hand;

import com.myriad.client.ClientAssertions;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.world.entity.HumanoidArm;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Physical-client third-person skeleton, torso-shoulder coupling, and held blade geometry checks for Sulan
 * (modeled after CenduGripChecks). Verifies wide/slim arms x left/right main hands across idle, run, stop,
 * 3-cut basic combo, PA/PB empowered attacks, and all 6 active skills.
 */
public final class SulanGripChecks {
    private static final float[] HEAD_MIN  = {-0.25f, -0.50f, -0.25f};
    private static final float[] HEAD_MAX  = { 0.25f,  0.08f,  0.25f};
    private static final float[] TORSO_MIN = {-0.23f,  0.05f, -0.12f};
    private static final float[] TORSO_MAX = { 0.23f,  0.72f,  0.12f};
    private static final float[] RLEG_MIN  = {-0.24f,  0.75f, -0.12f};
    private static final float[] RLEG_MAX  = { 0.00f,  1.48f,  0.12f};
    private static final float[] LLEG_MIN  = { 0.00f,  0.75f, -0.12f};
    private static final float[] LLEG_MAX  = { 0.24f,  1.48f,  0.12f};

    private SulanGripChecks() {}

    public static void verify(ClientAssertions checks) {
        for (boolean slim : new boolean[]{true, false}) {
            for (var main : HumanoidArm.values()) {
                int side = main == HumanoidArm.RIGHT ? 1 : -1;
                var mesh = PlayerModel.createMesh(CubeDeformation.NONE, slim);
                var model = new PlayerModel(LayerDefinition.create(mesh, 64, 64).bakeRoot(), slim);
                var state = new AvatarRenderState();
                state.mainArm = main;
                state.ageScale = 1.0f;

                // 1. Idle: low forward-right ~40 deg guard (refuses 90-deg horizontal poke), clear of ground & legs.
                var idleFrame = SulanMotion.Frame.sample(SulanMotion.Cue.REST, 0f, 0f, 0f, false, false);
                model.resetPose();
                SulanHeldView.pose(model, state, idleFrame, true);
                assertShoulderCoupling(checks, model, "idle " + main + " slim=" + slim);
                Matrix4f idleMat = SulanHeldView.bladeMatrix(model, state, idleFrame, main);
                checks.assertTrue(idleMat.isFinite() && idleMat.determinant() > 0f,
                        "Idle blade matrix finite with positive winding " + main + " slim=" + slim);
                Vector3f idleShaft = idleMat.transformDirection(new Vector3f(0, 1, 0)).normalize();
                Vector3f idleTip = idleMat.transformPosition(new Vector3f(0.17f, 1.499f, 0f));
                double downDeg = Math.toDegrees(Math.atan2(idleShaft.y, Math.hypot(idleShaft.x, idleShaft.z)));
                double outDeg = Math.toDegrees(Math.atan2(-side * idleShaft.x, -idleShaft.z));
                checks.assertTrue(downDeg >= 34.0 && downDeg <= 46.0,
                        "Idle blade points downward ~40 deg (refuses horizontal poke): " + downDeg + " " + main);
                checks.assertTrue(outDeg >= 18.0 && outDeg <= 42.0,
                        "Idle blade angles cleanly outward for 3-angle readability: " + outDeg + " " + main);
                checks.assertTrue(idleTip.y < 1.48f, "Idle tip clears floor cleanly: y=" + idleTip.y);
                assertNoSelfClipping(checks, idleMat, "idle " + main + " slim=" + slim);

                // 2. Run & stop cushion: blade sweeps back outside hip, zero leg clipping & zero floor clipping.
                for (float runSpeed : new float[]{0.5f, 1.0f}) {
                    var runFrame = SulanMotion.Frame.sample(SulanMotion.Cue.REST, 0f, runSpeed, 0f, false, false);
                    model.resetPose();
                    SulanHeldView.pose(model, state, runFrame, true);
                    assertShoulderCoupling(checks, model, "run " + runSpeed + " " + main);
                    Matrix4f runMat = SulanHeldView.bladeMatrix(model, state, runFrame, main);
                    Vector3f runTip = runMat.transformPosition(new Vector3f(0.17f, 1.499f, 0f));
                    assertNoSelfClipping(checks, runMat, "run " + runSpeed + " " + main);
                    if (runSpeed >= 0.99f) {
                        checks.assertTrue(runTip.z > 0.5f && (-side * runTip.x) > 0.5f && runTip.y < 1.48f,
                                "Sprint sweeps blade cleanly back outside hip without touching leg or floor: " + runTip);
                    }
                }

                var stopFrame = SulanMotion.Frame.sample(SulanMotion.Cue.REST, 0f, 0f, 0.8f, false, false);
                model.resetPose();
                SulanHeldView.pose(model, state, stopFrame, true);
                assertShoulderCoupling(checks, model, "stop " + main);
                assertNoSelfClipping(checks, SulanHeldView.bladeMatrix(model, state, stopFrame, main), "stop " + main);

                // 3. Directional basic-attack arcs (not symmetric raise-and-retract!).
                assertDirectionalArc(checks, model, state, main, SulanMotion.Cue.CUT1, side, true, true);
                assertDirectionalArc(checks, model, state, main, SulanMotion.Cue.CUT2, side, false, false);
                assertDirectionalArc(checks, model, state, main, SulanMotion.Cue.CUT3, side, true, true);
                // CUT3 must perform a visibly wider spin-sweep torso rotation than CUT1.
                model.resetPose();
                SulanHeldView.pose(model, state, SulanMotion.Frame.sample(SulanMotion.Cue.CUT3, 0.20f, 0f, 0f, false, false), true);
                float cut3WindYaw = model.body.yRot;
                model.resetPose();
                SulanHeldView.pose(model, state, SulanMotion.Frame.sample(SulanMotion.Cue.CUT3, 0.58f, 0f, 0f, false, false), true);
                float cut3EndYaw = model.body.yRot;
                checks.assertTrue(Math.abs(cut3EndYaw - cut3WindYaw) > 1.2f,
                        "CUT3 drives a full horizontal torso spin-sweep (" + main + "): dyaw=" + Math.abs(cut3EndYaw - cut3WindYaw));

                // 4. Full-phase sweep across every Cue: shoulder coupling, zero head/neck/torso/leg clipping, smooth return.
                for (var cue : SulanMotion.Cue.values()) {
                    boolean detached = cue == SulanMotion.Cue.BOOMERANG_HOLD;
                    for (int k = 0; k <= 16; k++) {
                        float u = k / 16f;
                        var frame = SulanMotion.Frame.sample(cue, u, 0f, 0f, detached, false);
                        model.resetPose();
                        SulanHeldView.pose(model, state, frame, true);
                        assertShoulderCoupling(checks, model, cue + " u=" + u + " " + main);
                        Matrix4f mat = SulanHeldView.bladeMatrix(model, state, frame, main);
                        checks.assertTrue(mat.isFinite() && mat.determinant() > 0f,
                                "Finite blade matrix with det > 0 for " + cue + " u=" + u);
                        assertNoSelfClipping(checks, mat, cue + " u=" + u + " " + main + " slim=" + slim);
                        if (k == 16 && cue != SulanMotion.Cue.BOOMERANG_HOLD) {
                            Vector3f endTip = mat.transformPosition(new Vector3f(0.17f, 1.499f, 0f));
                            checks.assertTrue(endTip.distance(idleTip) < 0.08f,
                                    "Action recovers smoothly back to idle (no hard 1-frame snap) for " + cue + ": dist=" + endTip.distance(idleTip));
                        }
                    }
                    if (detached) {
                        var holdFrame = SulanMotion.Frame.sample(cue, 0.5f, 0f, 0f, true, false);
                        checks.assertTrue(!SulanBladeDetails.featherVisible(0, null, holdFrame, 5.0, false)
                                        && !SulanBladeDetails.featherVisible(1, null, holdFrame, 5.0, false)
                                        && !SulanBladeDetails.featherVisible(2, null, holdFrame, 5.0, false),
                                "Boomerang in-flight third-person state renders ONLY celadon core (all 3 feathers hidden)");
                    }
                }
            }
        }
    }

    private static void assertDirectionalArc(
            ClientAssertions checks, PlayerModel model, AvatarRenderState state, HumanoidArm main,
            SulanMotion.Cue cue, int side, boolean sweepAcrossToOpposite, boolean expectDownward) {
        Vector3f windTip = sampleTip(model, state, main, cue, 0.20f);
        Vector3f midTip  = sampleTip(model, state, main, cue, 0.38f);
        Vector3f endTip  = sampleTip(model, state, main, cue, 0.56f);
        // Right hand: -X is right side, +X is left side. Sweeping right->left increases (side * x).
        float dxTotal = side * (endTip.x - windTip.x);
        if (sweepAcrossToOpposite) {
            checks.assertTrue(dxTotal > 0.65f, cue + " sweeps strongly across body from main side to off side: dx=" + dxTotal);
        } else {
            checks.assertTrue(dxTotal < -0.65f, cue + " sweeps strongly back from off side to main side: dx=" + dxTotal);
        }
        // Verify non-symmetric progression (end differs markedly from windup, unlike old bell-curve raise-and-retract).
        checks.assertTrue(endTip.distance(windTip) > 1.2f && midTip.distance(windTip) > 0.7f,
                cue + " progresses along a real directional arc instead of retracing back: wind=" + windTip + " end=" + endTip);
        if (expectDownward) {
            checks.assertTrue(endTip.y > windTip.y + 0.5f, cue + " finishes lower than its windup: " + windTip.y + " -> " + endTip.y);
        } else {
            checks.assertTrue(endTip.y < windTip.y - 0.5f, cue + " rises cleanly upward: " + windTip.y + " -> " + endTip.y);
        }
    }

    private static Vector3f sampleTip(PlayerModel model, AvatarRenderState state, HumanoidArm main, SulanMotion.Cue cue, float u) {
        var frame = SulanMotion.Frame.sample(cue, u, 0f, 0f, false, false);
        model.resetPose();
        SulanHeldView.pose(model, state, frame, true);
        return SulanHeldView.bladeMatrix(model, state, frame, main).transformPosition(new Vector3f(0.17f, 1.499f, 0f));
    }

    private static void assertShoulderCoupling(ClientAssertions checks, PlayerModel model, String label) {
        Quaternionf bodyRot = new Quaternionf().rotationZYX(model.body.zRot, model.body.yRot, model.body.xRot);
        Vector3f expectedR = bodyRot.transform(new Vector3f(-5.0f, 2.0f, 0f)).add(model.body.x, model.body.y, model.body.z);
        Vector3f expectedL = bodyRot.transform(new Vector3f( 5.0f, 2.0f, 0f)).add(model.body.x, model.body.y, model.body.z);
        Vector3f actualR = new Vector3f(model.rightArm.x, model.rightArm.y, model.rightArm.z);
        Vector3f actualL = new Vector3f(model.leftArm.x, model.leftArm.y, model.leftArm.z);
        checks.assertTrue(actualR.distance(expectedR) < 1e-3f && actualL.distance(expectedL) < 1e-3f,
                "Both shoulder pivots remain coupled to torso rotation (" + label + ")");
    }

    private static void assertNoSelfClipping(ClientAssertions checks, Matrix4f bladeMat, String label) {
        Vector3f root = bladeMat.transformPosition(new Vector3f(0.05f, 0.14f, 0f));
        Vector3f tip = bladeMat.transformPosition(new Vector3f(0.17f, 1.499f, 0f));
        checks.assertTrue(!segmentIntersects(root, tip, HEAD_MIN, HEAD_MAX),
                "Blade clears head and neck envelope (" + label + ") root=" + root + " tip=" + tip);
        checks.assertTrue(!segmentIntersects(root, tip, TORSO_MIN, TORSO_MAX),
                "Blade clears torso envelope (" + label + ") root=" + root + " tip=" + tip);
        checks.assertTrue(!segmentIntersects(root, tip, RLEG_MIN, RLEG_MAX),
                "Blade clears right-leg envelope (" + label + ") root=" + root + " tip=" + tip);
        checks.assertTrue(!segmentIntersects(root, tip, LLEG_MIN, LLEG_MAX),
                "Blade clears left-leg envelope (" + label + ") root=" + root + " tip=" + tip);
    }

    private static boolean segmentIntersects(Vector3f a, Vector3f b, float[] min, float[] max) {
        for (int i = 0; i <= 16; i++) {
            float t = i / 16f;
            float x = a.x + (b.x - a.x) * t;
            float y = a.y + (b.y - a.y) * t;
            float z = a.z + (b.z - a.z) * t;
            if (x >= min[0] && x <= max[0] && y >= min[1] && y <= max[1] && z >= min[2] && z <= max[2]) {
                return true;
            }
        }
        return false;
    }
}
