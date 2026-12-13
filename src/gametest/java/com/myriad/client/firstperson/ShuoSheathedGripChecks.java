package com.myriad.client.firstperson;

import com.myriad.client.ClientAssertions;
import com.myriad.character.skills.shuo.ShuoWeaponState;
import com.myriad.client.firstperson.blade.ShuoHeldView;
import net.minecraft.client.model.ArmedModel;
import net.minecraft.client.model.geom.builders.*;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.resources.model.cuboid.*;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemDisplayContext;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Production closed-grip matrices and actual player arms; no gameplay or first-person pose changes. */
public final class ShuoSheathedGripChecks {
    @SuppressWarnings({"rawtypes","unchecked"})
    public static void verify(ClientAssertions h){
        ItemTransforms transforms;
        try(var in=ShuoSheathedGripChecks.class.getResourceAsStream("/assets/myriad/models/item/shuo_sword.json");
                var reader=new java.io.InputStreamReader(in,java.nio.charset.StandardCharsets.UTF_8)){
            transforms=CuboidModel.fromStream(reader).transforms();
        }catch(java.io.IOException failure){throw new IllegalStateException(failure);}
        int samples=0;
        for(boolean slim:new boolean[]{false,true})for(var main:HumanoidArm.values()){
            var model=new PlayerModel(LayerDefinition.create(PlayerModel.createMesh(CubeDeformation.NONE,slim),64,64).bakeRoot(),slim);
            var state=new AvatarRenderState();state.mainArm=main;
            for(int i=0;i<=120;i++){
                float phase=i/120f*(float)Math.TAU;
                var arm=main==HumanoidArm.RIGHT?model.rightArm:model.leftArm;
                arm.xRot=.65f*(float)Math.sin(phase);
                arm.zRot=.06f*(float)Math.cos(phase);
                var hip=ShuoHeldView.mount(main,i,i>50,i<90);
                var seated=ShuoHeldView.grip((ArmedModel)model,state,main,hip,0,transforms);
                var mouth=seated.transformPosition(new Vector3f(0,ShuoWeaponState.GRIP_TO_MOUTH,0));
                h.assertTrue(mouth.distance(hip.transformPosition(new Vector3f()))<1E-6,"Closed sword seats at the hip");
                h.assertTrue(hip.m30()*(main==HumanoidArm.RIGHT?1:-1)>.30f,"Scabbard mounts opposite the main hand");
                h.assertTrue(hip.transformDirection(new Vector3f(0,1,0)).z>.85f,"Tail points aft through run and jump");
                var blade=ShuoHeldView.grip((ArmedModel)model,state,main,hip,i/120f,transforms);
                h.assertTrue(blade.isFinite()&&blade.determinant()>0,"Extraction keeps proper face winding");
                samples++;
            }
        }
        System.out.println("[MYRIAD-SHUO-HIP] PASS: "+samples+" paired grip and hip samples, both arms and skin widths");
    }
}
