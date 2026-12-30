package com.myriad.client.firstperson.dagger;

import com.myriad.client.ClientAssertions;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.world.entity.HumanoidArm;
import org.joml.Matrix4f;

public final class CenduGripChecks {
    public static void verify(ClientAssertions checks) {
        float minRear = Float.POSITIVE_INFINITY, maxFront = Float.NEGATIVE_INFINITY;
        for (boolean slim : new boolean[]{true, false}) for (var main : HumanoidArm.values()) {
            var mesh = PlayerModel.createMesh(CubeDeformation.NONE, slim);
            var model = new PlayerModel(LayerDefinition.create(mesh, 64, 64).bakeRoot(), slim);
            var state = new AvatarRenderState();
            state.mainArm = main;
            state.ageScale = 1;
            for (var cue : CenduMotion.Cue.values()) for (int i = 0; i <= 120; i++) {
                float u = i / 120f;
                float age = u * (cue == CenduMotion.Cue.INSPECT ? (float) CenduSpearPrototype.INSPECT_DURATION : 14f);
                float w = Math.min(1, Math.min(4 * u, 3 * (1 - u)));
                float run = cue == CenduMotion.Cue.REST ? u : 1 - w;
                var frame = new CenduMotion.Frame(cue, age, w, run, 0, 0, 0, 0, 0, true, age, run, age);
                model.resetPose();
                CenduHeldView.pose(model, state, frame, true);
                var a = CenduHeldView.palm(model, state, main);
                var b = CenduHeldView.palm(model, state, main.getOpposite());
                var rig = CenduHeldView.sampleRig(frame, false);
                var grip = CenduHeldView.grip(a, b, main == HumanoidArm.LEFT, rig.slide(), rig.shaftSpin());
                var inverse = grip.invert(new Matrix4f());
                var rear = inverse.transformPosition(a);
                var front = inverse.transformPosition(b);
                // Check model pixels against the pommel cuff (-11.125) and neck (15.875), not the tip.
                float rearY = 8 + 16 * rear.y, frontY = 8 + 16 * front.y;
                minRear = Math.min(minRear, rearY);
                maxFront = Math.max(maxFront, frontY);
                checks.assertTrue(grip.isFinite() && grip.determinant() > 0
                                && Math.abs(rear.x) + Math.abs(rear.z) + Math.abs(front.x) + Math.abs(front.z) < 1e-5
                                && rearY >= -7.5f && frontY > rearY && frontY <= 11.501f,
                        "Shaft clearance " + main + " slim=" + slim + " " + cue + " frame=" + i
                                + " rearY=" + rearY + " frontY=" + frontY);
            }
        }
        System.out.println("[cendu-grip] minimum rear Y=" + minRear + " maximum front Y=" + maxFront);
    }
}
