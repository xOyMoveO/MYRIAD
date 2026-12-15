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
        for (boolean slim : new boolean[]{true,false}) for (var main : HumanoidArm.values()) {
            var mesh=PlayerModel.createMesh(CubeDeformation.NONE,slim);
            var model=new PlayerModel(LayerDefinition.create(mesh,64,64).bakeRoot(),slim);
            var state=new AvatarRenderState();
            state.mainArm=main;
            for (var cue : CenduMotion.Cue.values()) for (int i=0;i<=10;i++) {
                float w=i/10f;
                var frame=new CenduMotion.Frame(cue,i,w,w,w,0,0,0,0,true,i);
                model.resetPose();
                CenduHeldView.pose(model,state,frame,true);
                var a=CenduHeldView.palm(model,state,main);
                var b=CenduHeldView.palm(model,state,main.getOpposite());
                var grip=CenduHeldView.grip(a,b,main==HumanoidArm.LEFT,0);
                var inverse=grip.invert(new Matrix4f());
                var rear=inverse.transformPosition(a);
                var front=inverse.transformPosition(b);
                checks.assertTrue(grip.isFinite() && grip.determinant()>0 && Math.abs(rear.y+.29)<1e-5
                        && Math.abs(rear.x)+Math.abs(rear.z)+Math.abs(front.x)+Math.abs(front.z)<1e-5
                        && front.y>rear.y && front.y<1.47f,"Two palms on shaft "+main+" "+slim+" "+cue+" "+i);
            }
        }
    }
}
