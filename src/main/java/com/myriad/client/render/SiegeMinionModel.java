package com.myriad.client.render;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;

/** Generated at 2x sub-voxel density via tools/assets/models/build_lane_minions.py; scaled 0.5x in SiegeMinionRenderer. */
public final class SiegeMinionModel extends EntityModel<MinionRenderState> {
    public SiegeMinionModel() {
        super(create());
    }

    private static ModelPart create() {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition siege = mesh.getRoot().addOrReplaceChild("siege", CubeListBuilder.create(), PartPose.offset(0.0F, 24.0F, 0.0F));
        siege.addOrReplaceChild("torso", CubeListBuilder.create().texOffs(256, 144).addBox(-13F, -48F, -9F, 26F, 22F, 18F), PartPose.ZERO);
        siege.addOrReplaceChild("gorget", CubeListBuilder.create().texOffs(256, 0).addBox(-10F, -49F, -8F, 20F, 2F, 16F), PartPose.ZERO);
        siege.addOrReplaceChild("chest_gem_main", CubeListBuilder.create().texOffs(384, 0).addBox(-3F, -43F, -12F, 6F, 11F, 3F), PartPose.ZERO);
        siege.addOrReplaceChild("chest_gem_rot", CubeListBuilder.create().texOffs(384, 0).addBox(-3F, -3F, -1.5F, 6F, 6F, 3F), PartPose.offsetAndRotation(0F, -37.5F, -11F, -0F, -0F, -0.785F));
        siege.addOrReplaceChild("chest_gem_top", CubeListBuilder.create().texOffs(384, 0).addBox(-2F, -43.62F, -12F, 4F, 3F, 3F, new CubeDeformation(-0.06F)), PartPose.ZERO);
        siege.addOrReplaceChild("chest_gem_bot", CubeListBuilder.create().texOffs(384, 0).addBox(-2F, -34.38F, -12F, 4F, 3F, 3F, new CubeDeformation(-0.06F)), PartPose.ZERO);
        siege.addOrReplaceChild("collar_0", CubeListBuilder.create().texOffs(256, 0).addBox(-3F, -1F, -1F, 6F, 2F, 2F), PartPose.offsetAndRotation(6.5F, -37.5F, -9.8F, -0F, -0F, -1.571F));
        siege.addOrReplaceChild("collar_1", CubeListBuilder.create().texOffs(256, 0).addBox(-3F, -1F, -1F, 6F, 2F, 2F, new CubeDeformation(-0.06F)), PartPose.offsetAndRotation(4.5F, -42F, -9.8F, -0F, -0F, -2.356F));
        siege.addOrReplaceChild("collar_2", CubeListBuilder.create().texOffs(256, 0).addBox(-3F, -1F, -1F, 6F, 2F, 2F), PartPose.offsetAndRotation(0F, -44F, -9.8F, -0F, -0F, -3.142F));
        siege.addOrReplaceChild("collar_3", CubeListBuilder.create().texOffs(256, 0).addBox(-3F, -1F, -1F, 6F, 2F, 2F, new CubeDeformation(-0.06F)), PartPose.offsetAndRotation(-4.5F, -42F, -9.8F, -0F, -0F, -3.927F));
        siege.addOrReplaceChild("collar_4", CubeListBuilder.create().texOffs(256, 0).addBox(-3F, -1F, -1F, 6F, 2F, 2F), PartPose.offsetAndRotation(-6.5F, -37.5F, -9.8F, -0F, -0F, -4.712F));
        siege.addOrReplaceChild("collar_5", CubeListBuilder.create().texOffs(256, 0).addBox(-3F, -1F, -1F, 6F, 2F, 2F, new CubeDeformation(-0.06F)), PartPose.offsetAndRotation(-4.5F, -33F, -9.8F, -0F, -0F, -5.498F));
        siege.addOrReplaceChild("collar_6", CubeListBuilder.create().texOffs(256, 0).addBox(-3F, -1F, -1F, 6F, 2F, 2F), PartPose.offsetAndRotation(0F, -31F, -9.8F, -0F, -0F, -6.283F));
        siege.addOrReplaceChild("collar_7", CubeListBuilder.create().texOffs(256, 0).addBox(-3F, -1F, -1F, 6F, 2F, 2F, new CubeDeformation(-0.06F)), PartPose.offsetAndRotation(4.5F, -33F, -9.8F, -0F, -0F, -7.069F));
        siege.addOrReplaceChild("waist", CubeListBuilder.create().texOffs(128, 0).addBox(-11F, -26F, -7.5F, 22F, 6F, 15F), PartPose.ZERO);
        siege.addOrReplaceChild("belt", CubeListBuilder.create().texOffs(256, 0).addBox(-12F, -26F, -8.5F, 24F, 3F, 17F, new CubeDeformation(0.06F)), PartPose.ZERO);
        siege.addOrReplaceChild("belt_gem", CubeListBuilder.create().texOffs(384, 0).addBox(-2.5F, -2.5F, -1F, 5F, 5F, 2F), PartPose.offsetAndRotation(0F, -24.5F, -9.8F, -0F, -0F, -0.785F));
        siege.addOrReplaceChild("loin_1", CubeListBuilder.create().texOffs(0, 0).addBox(-5.5F, -23F, -9.2F, 11F, 10F, 2F), PartPose.ZERO);
        siege.addOrReplaceChild("loin_2", CubeListBuilder.create().texOffs(256, 0).addBox(-4F, -14F, -9.4F, 8F, 5F, 2F), PartPose.ZERO);
        siege.addOrReplaceChild("loin_3", CubeListBuilder.create().texOffs(0, 0).addBox(-2.5F, -10F, -9.2F, 5F, 3F, 2F), PartPose.ZERO);
        siege.addOrReplaceChild("head", CubeListBuilder.create().texOffs(156, 96).addBox(-7F, -61F, -7F, 14F, 13F, 14F), PartPose.ZERO);
        siege.addOrReplaceChild("helm_top", CubeListBuilder.create().texOffs(0, 0).addBox(-6F, -61.5F, -6F, 12F, 1F, 12F), PartPose.ZERO);
        siege.addOrReplaceChild("helm_crest", CubeListBuilder.create().texOffs(256, 0).addBox(-2F, -63F, -7.5F, 4F, 2F, 15F), PartPose.ZERO);
        PartDefinition s_left_leg = siege.addOrReplaceChild("left_leg", CubeListBuilder.create(), PartPose.offset(-7.5F, -20F, 0F));
        s_left_leg.addOrReplaceChild("thigh_L", CubeListBuilder.create().texOffs(0, 0).addBox(-5.5F, -0F, -5.5F, 11F, 11F, 11F), PartPose.ZERO);
        s_left_leg.addOrReplaceChild("knee_L", CubeListBuilder.create().texOffs(256, 0).addBox(-5.5F, 8F, -6.8F, 11F, 4F, 3F, new CubeDeformation(0.06F)), PartPose.ZERO);
        s_left_leg.addOrReplaceChild("greave_L", CubeListBuilder.create().texOffs(0, 0).addBox(-6F, 10F, -6F, 12F, 7F, 12F), PartPose.ZERO);
        s_left_leg.addOrReplaceChild("boot_L", CubeListBuilder.create().texOffs(0, 0).addBox(-6.5F, 15F, -8.5F, 13F, 5F, 15F), PartPose.ZERO);
        s_left_leg.addOrReplaceChild("boot_trim_L", CubeListBuilder.create().texOffs(256, 0).addBox(-6.5F, 18F, -9.2F, 13F, 2F, 15F, new CubeDeformation(0.06F)), PartPose.ZERO);
        PartDefinition s_right_leg = siege.addOrReplaceChild("right_leg", CubeListBuilder.create(), PartPose.offset(7.5F, -20F, 0F));
        s_right_leg.addOrReplaceChild("thigh_R", CubeListBuilder.create().texOffs(0, 0).addBox(-5.5F, -0F, -5.5F, 11F, 11F, 11F), PartPose.ZERO);
        s_right_leg.addOrReplaceChild("knee_R", CubeListBuilder.create().texOffs(256, 0).addBox(-5.5F, 8F, -6.8F, 11F, 4F, 3F, new CubeDeformation(0.06F)), PartPose.ZERO);
        s_right_leg.addOrReplaceChild("greave_R", CubeListBuilder.create().texOffs(0, 0).addBox(-6F, 10F, -6F, 12F, 7F, 12F), PartPose.ZERO);
        s_right_leg.addOrReplaceChild("boot_R", CubeListBuilder.create().texOffs(0, 0).addBox(-6.5F, 15F, -8.5F, 13F, 5F, 15F), PartPose.ZERO);
        s_right_leg.addOrReplaceChild("boot_trim_R", CubeListBuilder.create().texOffs(256, 0).addBox(-6.5F, 18F, -9.2F, 13F, 2F, 15F, new CubeDeformation(0.06F)), PartPose.ZERO);
        PartDefinition s_left_arm = siege.addOrReplaceChild("left_arm", CubeListBuilder.create(), PartPose.offset(-19F, -44F, 0F));
        s_left_arm.addOrReplaceChild("pauld_L1", CubeListBuilder.create().texOffs(364, 96).addBox(-7F, -6F, -9F, 13F, 9F, 18F), PartPose.ZERO);
        s_left_arm.addOrReplaceChild("pauld_L2", CubeListBuilder.create().texOffs(0, 0).addBox(-6F, -8.5F, -8F, 11F, 3F, 16F), PartPose.ZERO);
        s_left_arm.addOrReplaceChild("pauld_L3", CubeListBuilder.create().texOffs(0, 0).addBox(-5F, -10F, -7F, 9F, 2F, 14F), PartPose.ZERO);
        s_left_arm.addOrReplaceChild("pauld_Lrim", CubeListBuilder.create().texOffs(256, 0).addBox(-7.5F, 2F, -9.5F, 13F, 2F, 19F), PartPose.ZERO);
        s_left_arm.addOrReplaceChild("arm_L", CubeListBuilder.create().texOffs(128, 0).addBox(-4.5F, 3F, -5F, 9F, 16F, 10F), PartPose.ZERO);
        s_left_arm.addOrReplaceChild("cuff_L", CubeListBuilder.create().texOffs(256, 0).addBox(-5.5F, 14F, -6F, 11F, 3F, 12F), PartPose.ZERO);
        s_left_arm.addOrReplaceChild("fist_L", CubeListBuilder.create().texOffs(0, 0).addBox(-5.5F, 17F, -6F, 11F, 7F, 12F), PartPose.ZERO);
        s_left_arm.addOrReplaceChild("haft_L", CubeListBuilder.create().texOffs(256, 0).addBox(-2F, 21F, -14F, 4F, 4F, 12F), PartPose.ZERO);
        s_left_arm.addOrReplaceChild("hammer_L", CubeListBuilder.create().texOffs(352, 144).addBox(-7F, 20F, -21F, 14F, 16F, 18F), PartPose.ZERO);
        s_left_arm.addOrReplaceChild("hcap_top_L", CubeListBuilder.create().texOffs(384, 0).addBox(-5F, 18.5F, -19F, 10F, 2F, 14F), PartPose.ZERO);
        s_left_arm.addOrReplaceChild("hcap_bot_L", CubeListBuilder.create().texOffs(384, 0).addBox(-5.5F, 36F, -19.5F, 11F, 2F, 15F), PartPose.ZERO);
        s_left_arm.addOrReplaceChild("hband_L", CubeListBuilder.create().texOffs(256, 0).addBox(-7.5F, 26F, -21.5F, 15F, 3F, 19F), PartPose.ZERO);
        PartDefinition s_right_arm = siege.addOrReplaceChild("right_arm", CubeListBuilder.create(), PartPose.offset(19F, -44F, 0F));
        s_right_arm.addOrReplaceChild("pauld_R1", CubeListBuilder.create().texOffs(364, 96).addBox(-6F, -6F, -9F, 13F, 9F, 18F), PartPose.ZERO);
        s_right_arm.addOrReplaceChild("pauld_R2", CubeListBuilder.create().texOffs(0, 0).addBox(-5F, -8.5F, -8F, 11F, 3F, 16F), PartPose.ZERO);
        s_right_arm.addOrReplaceChild("pauld_R3", CubeListBuilder.create().texOffs(0, 0).addBox(-4F, -10F, -7F, 9F, 2F, 14F), PartPose.ZERO);
        s_right_arm.addOrReplaceChild("pauld_Rrim", CubeListBuilder.create().texOffs(256, 0).addBox(-5.5F, 2F, -9.5F, 13F, 2F, 19F), PartPose.ZERO);
        s_right_arm.addOrReplaceChild("arm_R", CubeListBuilder.create().texOffs(128, 0).addBox(-4.5F, 3F, -5F, 9F, 16F, 10F), PartPose.ZERO);
        s_right_arm.addOrReplaceChild("cuff_R", CubeListBuilder.create().texOffs(256, 0).addBox(-5.5F, 14F, -6F, 11F, 3F, 12F), PartPose.ZERO);
        s_right_arm.addOrReplaceChild("fist_R", CubeListBuilder.create().texOffs(0, 0).addBox(-5.5F, 17F, -6F, 11F, 7F, 12F), PartPose.ZERO);
        s_right_arm.addOrReplaceChild("haft_R", CubeListBuilder.create().texOffs(256, 0).addBox(-2F, 21F, -14F, 4F, 4F, 12F), PartPose.ZERO);
        s_right_arm.addOrReplaceChild("hammer_R", CubeListBuilder.create().texOffs(352, 144).addBox(-7F, 20F, -21F, 14F, 16F, 18F), PartPose.ZERO);
        s_right_arm.addOrReplaceChild("hcap_top_R", CubeListBuilder.create().texOffs(384, 0).addBox(-5F, 18.5F, -19F, 10F, 2F, 14F), PartPose.ZERO);
        s_right_arm.addOrReplaceChild("hcap_bot_R", CubeListBuilder.create().texOffs(384, 0).addBox(-5.5F, 36F, -19.5F, 11F, 2F, 15F), PartPose.ZERO);
        s_right_arm.addOrReplaceChild("hband_R", CubeListBuilder.create().texOffs(256, 0).addBox(-7.5F, 26F, -21.5F, 15F, 3F, 19F), PartPose.ZERO);
        return LayerDefinition.create(mesh, 512, 256).bakeRoot();
    }

    @Override
    public void setupAnim(MinionRenderState s) {
        super.setupAnim(s);
        ModelPart body = root.getChild("siege");
        float walk = s.moving ? (float) Math.sin(s.ageInTicks * 0.36F) * 0.42F : 0.0F;
        ModelPart leftArm = body.getChild("left_arm");
        ModelPart rightArm = body.getChild("right_arm");
        body.getChild("left_leg").xRot = walk;
        body.getChild("right_leg").xRot = -walk;
        leftArm.xRot = -walk * 0.30F;
        rightArm.xRot = walk * 0.30F;
        if (s.moving) {
            body.y -= Math.abs((float) Math.sin(s.ageInTicks * 0.36F)) * 1.5F;
        }
        if (s.attackTicks > 0) {
            float t = 1.0F - s.attackTicks / 10.0F;
            if (t < 0.22F) {
                // Fast wind-up: raise both war-hammers high without tipping torso over
                float u = t / 0.22F;
                float e = u * u * (3.0F - 2.0F * u);
                leftArm.xRot = -2.10F * e;
                rightArm.xRot = -2.10F * e;
                body.xRot = -0.04F * e;
                body.y -= 1.2F * e;
            } else if (t < 0.44F) {
                // Accelerated forward smash: lunge stride + arms reach forward to match 2.4-block range
                float u = (t - 0.22F) / 0.22F;
                float e = u * u;
                float armX = -2.10F + 1.28F * e;
                leftArm.xRot = armX;
                rightArm.xRot = armX;
                leftArm.z -= 6.0F * e;
                rightArm.z -= 6.0F * e;
                body.xRot = -0.04F + 0.11F * e;
                body.y += -1.2F + 2.4F * e;
                body.z -= 8.0F * e;
                body.getChild("left_leg").xRot = -0.25F * e;
                body.getChild("right_leg").xRot = 0.25F * e;
            } else {
                // Brief impact hold at forward reach then steady grounded recovery
                float u = Math.max(0.0F, (t - 0.58F) / 0.42F);
                float hold = 1.0F - u * u * (3.0F - 2.0F * u);
                leftArm.xRot = -0.82F * hold;
                rightArm.xRot = -0.82F * hold;
                leftArm.z -= 6.0F * hold;
                rightArm.z -= 6.0F * hold;
                body.xRot = 0.07F * hold;
                body.y += 1.2F * hold;
                body.z -= 8.0F * hold;
                body.getChild("left_leg").xRot = -0.25F * hold;
                body.getChild("right_leg").xRot = 0.25F * hold;
            }
        }
    }
}
