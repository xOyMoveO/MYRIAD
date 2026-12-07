package com.myriad.client;

import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;

/** Generated at 2x sub-voxel density via scripts/build_lane_minions.py; scaled 0.5x in MinionRenderer. */
public final class MinionModel extends EntityModel<MinionRenderState> {
    public MinionModel() {
        super(create());
    }

    private static ModelPart create() {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition kind0 = mesh.getRoot().addOrReplaceChild("kind0", CubeListBuilder.create(), PartPose.offset(0.0F, 24.0F, 0.0F));
        kind0.addOrReplaceChild("torso", CubeListBuilder.create().texOffs(0, 144).addBox(-9F, -36F, -5.5F, 18F, 16F, 11F), PartPose.ZERO);
        kind0.addOrReplaceChild("gorget", CubeListBuilder.create().texOffs(256, 0).addBox(-7F, -37F, -5F, 14F, 2F, 10F), PartPose.ZERO);
        kind0.addOrReplaceChild("chest_gem_main", CubeListBuilder.create().texOffs(384, 0).addBox(-2F, -32F, -7.2F, 4F, 8F, 2F), PartPose.ZERO);
        kind0.addOrReplaceChild("chest_gem_rot", CubeListBuilder.create().texOffs(384, 0).addBox(-2F, -2F, -1F, 4F, 4F, 2F), PartPose.offsetAndRotation(0F, -28F, -6.7F, -0F, -0F, -0.785F));
        kind0.addOrReplaceChild("chest_gem_top", CubeListBuilder.create().texOffs(384, 0).addBox(-1F, -32.36F, -7.2F, 2F, 2F, 2F, new CubeDeformation(-0.06F)), PartPose.ZERO);
        kind0.addOrReplaceChild("chest_gem_bot", CubeListBuilder.create().texOffs(384, 0).addBox(-1F, -25.64F, -7.2F, 2F, 2F, 2F, new CubeDeformation(-0.06F)), PartPose.ZERO);
        kind0.addOrReplaceChild("waist", CubeListBuilder.create().texOffs(128, 0).addBox(-7F, -20F, -4.5F, 14F, 4F, 9F), PartPose.ZERO);
        kind0.addOrReplaceChild("belt", CubeListBuilder.create().texOffs(256, 0).addBox(-8F, -20F, -5.5F, 16F, 2F, 11F, new CubeDeformation(0.06F)), PartPose.ZERO);
        kind0.addOrReplaceChild("belt_gem", CubeListBuilder.create().texOffs(384, 0).addBox(-1.5F, -1.5F, -1F, 3F, 3F, 2F), PartPose.offsetAndRotation(0F, -19F, -6.2F, -0F, -0F, -0.785F));
        kind0.addOrReplaceChild("tabard_1", CubeListBuilder.create().texOffs(0, 0).addBox(-4F, -18F, -6F, 8F, 6F, 2F), PartPose.ZERO);
        kind0.addOrReplaceChild("tabard_2", CubeListBuilder.create().texOffs(256, 0).addBox(-3F, -13F, -6.2F, 6F, 4F, 2F), PartPose.ZERO);
        kind0.addOrReplaceChild("tabard_3", CubeListBuilder.create().texOffs(0, 0).addBox(-2F, -10F, -6F, 4F, 3F, 2F), PartPose.ZERO);
        kind0.addOrReplaceChild("tabard_b", CubeListBuilder.create().texOffs(0, 0).addBox(-4F, -18F, 4.5F, 8F, 8F, 2F), PartPose.ZERO);
        kind0.addOrReplaceChild("head", CubeListBuilder.create().texOffs(0, 96).addBox(-6F, -48F, -6F, 12F, 12F, 12F), PartPose.ZERO);
        kind0.addOrReplaceChild("helm_top", CubeListBuilder.create().texOffs(0, 0).addBox(-5F, -48.5F, -5F, 10F, 1F, 10F), PartPose.ZERO);
        kind0.addOrReplaceChild("helm_crest", CubeListBuilder.create().texOffs(256, 0).addBox(-1.5F, -50F, -6.5F, 3F, 2F, 13F), PartPose.ZERO);
        PartDefinition k0_left_leg = kind0.addOrReplaceChild("left_leg", CubeListBuilder.create(), PartPose.offset(-4.5F, -16F, 0F));
        k0_left_leg.addOrReplaceChild("thigh_L", CubeListBuilder.create().texOffs(0, 0).addBox(-3.5F, -0F, -3.5F, 7F, 9F, 7F), PartPose.ZERO);
        k0_left_leg.addOrReplaceChild("knee_L", CubeListBuilder.create().texOffs(256, 0).addBox(-3.5F, 6.5F, -4.5F, 7F, 3F, 2F, new CubeDeformation(0.06F)), PartPose.ZERO);
        k0_left_leg.addOrReplaceChild("greave_L", CubeListBuilder.create().texOffs(0, 0).addBox(-4F, 8F, -4F, 8F, 6F, 8F), PartPose.ZERO);
        k0_left_leg.addOrReplaceChild("boot_L", CubeListBuilder.create().texOffs(0, 0).addBox(-4F, 12F, -5.5F, 8F, 4F, 10F, new CubeDeformation(-0.06F)), PartPose.ZERO);
        k0_left_leg.addOrReplaceChild("boot_trim_L", CubeListBuilder.create().texOffs(256, 0).addBox(-4F, 14F, -6F, 8F, 2F, 10F), PartPose.ZERO);
        PartDefinition k0_right_leg = kind0.addOrReplaceChild("right_leg", CubeListBuilder.create(), PartPose.offset(4.5F, -16F, 0F));
        k0_right_leg.addOrReplaceChild("thigh_R", CubeListBuilder.create().texOffs(0, 0).addBox(-3.5F, -0F, -3.5F, 7F, 9F, 7F), PartPose.ZERO);
        k0_right_leg.addOrReplaceChild("knee_R", CubeListBuilder.create().texOffs(256, 0).addBox(-3.5F, 6.5F, -4.5F, 7F, 3F, 2F, new CubeDeformation(0.06F)), PartPose.ZERO);
        k0_right_leg.addOrReplaceChild("greave_R", CubeListBuilder.create().texOffs(0, 0).addBox(-4F, 8F, -4F, 8F, 6F, 8F), PartPose.ZERO);
        k0_right_leg.addOrReplaceChild("boot_R", CubeListBuilder.create().texOffs(0, 0).addBox(-4F, 12F, -5.5F, 8F, 4F, 10F, new CubeDeformation(-0.06F)), PartPose.ZERO);
        k0_right_leg.addOrReplaceChild("boot_trim_R", CubeListBuilder.create().texOffs(256, 0).addBox(-4F, 14F, -6F, 8F, 2F, 10F), PartPose.ZERO);
        PartDefinition k0_left_arm = kind0.addOrReplaceChild("left_arm", CubeListBuilder.create(), PartPose.offset(-12.5F, -32F, 0F));
        k0_left_arm.addOrReplaceChild("pauld_L1", CubeListBuilder.create().texOffs(308, 96).addBox(-6F, -5F, -6.5F, 10F, 7F, 13F), PartPose.ZERO);
        k0_left_arm.addOrReplaceChild("pauld_L2", CubeListBuilder.create().texOffs(0, 0).addBox(-5F, -6.5F, -5.5F, 8F, 2F, 11F), PartPose.ZERO);
        k0_left_arm.addOrReplaceChild("pauld_L3", CubeListBuilder.create().texOffs(0, 0).addBox(-4F, -8F, -4.5F, 6F, 2F, 9F), PartPose.ZERO);
        k0_left_arm.addOrReplaceChild("pauld_Lrim", CubeListBuilder.create().texOffs(256, 0).addBox(-6.5F, 0.5F, -7F, 10F, 2F, 14F), PartPose.ZERO);
        k0_left_arm.addOrReplaceChild("arm_L", CubeListBuilder.create().texOffs(128, 0).addBox(-3.5F, 2F, -3.5F, 7F, 11F, 7F, new CubeDeformation(-0.06F)), PartPose.ZERO);
        k0_left_arm.addOrReplaceChild("cuff_L", CubeListBuilder.create().texOffs(256, 0).addBox(-4F, 9.5F, -4F, 8F, 2F, 8F), PartPose.ZERO);
        k0_left_arm.addOrReplaceChild("gaunt_L", CubeListBuilder.create().texOffs(0, 0).addBox(-4.5F, 11F, -4.5F, 9F, 6F, 9F), PartPose.ZERO);
        k0_left_arm.addOrReplaceChild("shield", CubeListBuilder.create().texOffs(220, 96).addBox(-7F, 6F, -9F, 3F, 16F, 14F), PartPose.ZERO);
        k0_left_arm.addOrReplaceChild("shield_cross_v", CubeListBuilder.create().texOffs(384, 0).addBox(-7.5F, 10F, -3.5F, 1F, 8F, 3F), PartPose.ZERO);
        k0_left_arm.addOrReplaceChild("shield_cross_h", CubeListBuilder.create().texOffs(384, 0).addBox(-7.5F, 12.5F, -6F, 1F, 3F, 8F, new CubeDeformation(-0.06F)), PartPose.ZERO);
        PartDefinition k0_right_arm = kind0.addOrReplaceChild("right_arm", CubeListBuilder.create(), PartPose.offset(12.5F, -32F, 0F));
        k0_right_arm.addOrReplaceChild("pauld_R1", CubeListBuilder.create().texOffs(308, 96).addBox(-4F, -5F, -6.5F, 10F, 7F, 13F), PartPose.ZERO);
        k0_right_arm.addOrReplaceChild("pauld_R2", CubeListBuilder.create().texOffs(0, 0).addBox(-3F, -6.5F, -5.5F, 8F, 2F, 11F), PartPose.ZERO);
        k0_right_arm.addOrReplaceChild("pauld_R3", CubeListBuilder.create().texOffs(0, 0).addBox(-2F, -8F, -4.5F, 6F, 2F, 9F), PartPose.ZERO);
        k0_right_arm.addOrReplaceChild("pauld_Rrim", CubeListBuilder.create().texOffs(256, 0).addBox(-3.5F, 0.5F, -7F, 10F, 2F, 14F), PartPose.ZERO);
        k0_right_arm.addOrReplaceChild("arm_R", CubeListBuilder.create().texOffs(128, 0).addBox(-3.5F, 2F, -3.5F, 7F, 11F, 7F, new CubeDeformation(-0.06F)), PartPose.ZERO);
        k0_right_arm.addOrReplaceChild("cuff_R", CubeListBuilder.create().texOffs(256, 0).addBox(-4F, 9.5F, -4F, 8F, 2F, 8F), PartPose.ZERO);
        k0_right_arm.addOrReplaceChild("gaunt_R", CubeListBuilder.create().texOffs(0, 0).addBox(-4.5F, 11F, -4.5F, 9F, 6F, 9F), PartPose.ZERO);
        k0_right_arm.addOrReplaceChild("hilt", CubeListBuilder.create().texOffs(256, 0).addBox(-1F, 13F, -8.5F, 2F, 3F, 8F), PartPose.ZERO);
        k0_right_arm.addOrReplaceChild("guard", CubeListBuilder.create().texOffs(256, 0).addBox(-2.5F, 11.5F, -9.5F, 5F, 6F, 2F), PartPose.ZERO);
        k0_right_arm.addOrReplaceChild("blade_spine", CubeListBuilder.create().texOffs(0, 0).addBox(-1F, 11F, -22.5F, 2F, 2F, 13F), PartPose.ZERO);
        k0_right_arm.addOrReplaceChild("blade_main", CubeListBuilder.create().texOffs(264, 96).addBox(-1F, 12F, -25F, 2F, 8F, 16F, new CubeDeformation(-0.06F)), PartPose.ZERO);
        k0_right_arm.addOrReplaceChild("blade_tip", CubeListBuilder.create().texOffs(384, 0).addBox(-0.5F, 13F, -27.5F, 1F, 6F, 3F), PartPose.ZERO);
        PartDefinition kind1 = mesh.getRoot().addOrReplaceChild("kind1", CubeListBuilder.create(), PartPose.offset(0.0F, 24.0F, 0.0F));
        kind1.addOrReplaceChild("torso", CubeListBuilder.create().texOffs(68, 144).addBox(-7F, -36F, -5F, 14F, 14F, 10F), PartPose.ZERO);
        kind1.addOrReplaceChild("waist", CubeListBuilder.create().texOffs(128, 0).addBox(-5.5F, -22F, -4F, 11F, 5F, 8F), PartPose.ZERO);
        kind1.addOrReplaceChild("belt", CubeListBuilder.create().texOffs(256, 0).addBox(-6.5F, -21F, -4.5F, 13F, 2F, 9F), PartPose.ZERO);
        kind1.addOrReplaceChild("belt_gem", CubeListBuilder.create().texOffs(384, 0).addBox(-1F, -21.5F, -5.7F, 2F, 3F, 1F), PartPose.ZERO);
        kind1.addOrReplaceChild("tunic_f1", CubeListBuilder.create().texOffs(0, 0).addBox(-3F, -19F, -5.2F, 6F, 7F, 2F), PartPose.ZERO);
        kind1.addOrReplaceChild("tunic_f2", CubeListBuilder.create().texOffs(256, 0).addBox(-2F, -13F, -5.4F, 4F, 4F, 2F), PartPose.ZERO);
        kind1.addOrReplaceChild("tunic_b", CubeListBuilder.create().texOffs(0, 0).addBox(-4F, -19F, 3.8F, 8F, 8F, 2F), PartPose.ZERO);
        kind1.addOrReplaceChild("tasset_L", CubeListBuilder.create().texOffs(0, 0).addBox(-7.5F, -19F, -3.5F, 2F, 6F, 7F), PartPose.ZERO);
        kind1.addOrReplaceChild("tasset_R", CubeListBuilder.create().texOffs(0, 0).addBox(5.5F, -19F, -3.5F, 2F, 6F, 7F), PartPose.ZERO);
        kind1.addOrReplaceChild("head", CubeListBuilder.create().texOffs(56, 96).addBox(-5F, -48F, -6F, 10F, 12F, 12F), PartPose.ZERO);
        kind1.addOrReplaceChild("hood_1", CubeListBuilder.create().texOffs(0, 0).addBox(-4.5F, -49F, -4.5F, 9F, 2F, 11F), PartPose.ZERO);
        kind1.addOrReplaceChild("hood_2", CubeListBuilder.create().texOffs(0, 0).addBox(-3.5F, -50.5F, -2.5F, 7F, 2F, 9F, new CubeDeformation(-0.06F)), PartPose.ZERO);
        kind1.addOrReplaceChild("hood_3", CubeListBuilder.create().texOffs(0, 0).addBox(-2.5F, -52F, -0.5F, 5F, 2F, 7F), PartPose.ZERO);
        kind1.addOrReplaceChild("hood_peak", CubeListBuilder.create().texOffs(0, 0).addBox(-1.5F, -53F, 2F, 3F, 2F, 5F), PartPose.ZERO);
        PartDefinition k1_halo = kind1.addOrReplaceChild("halo", CubeListBuilder.create(), PartPose.offset(0F, -43F, 8F));
        k1_halo.addOrReplaceChild("halo_o0", CubeListBuilder.create().texOffs(256, 0).addBox(-4.5F, -1F, -1F, 9F, 2F, 2F), PartPose.offsetAndRotation(10.5F, -0F, 0F, -0F, -0F, -1.571F));
        k1_halo.addOrReplaceChild("halo_i0", CubeListBuilder.create().texOffs(384, 0).addBox(-3.5F, -1F, -0.5F, 7F, 2F, 1F), PartPose.offsetAndRotation(8F, -0F, 0F, -0F, -0F, -1.571F));
        k1_halo.addOrReplaceChild("halo_n0", CubeListBuilder.create().texOffs(384, 0).addBox(10F, -1.5F, -1.4F, 3F, 3F, 2F), PartPose.ZERO);
        k1_halo.addOrReplaceChild("halo_o1", CubeListBuilder.create().texOffs(256, 0).addBox(-4.5F, -1F, -1F, 9F, 2F, 2F, new CubeDeformation(-0.06F)), PartPose.offsetAndRotation(7.5F, -7.5F, 0F, -0F, -0F, -2.356F));
        k1_halo.addOrReplaceChild("halo_i1", CubeListBuilder.create().texOffs(384, 0).addBox(-3.5F, -1F, -0.5F, 7F, 2F, 1F, new CubeDeformation(-0.06F)), PartPose.offsetAndRotation(5.5F, -5.5F, 0F, -0F, -0F, -2.356F));
        k1_halo.addOrReplaceChild("halo_s1", CubeListBuilder.create().texOffs(256, 0).addBox(-1.5F, -1F, -1F, 3F, 2F, 2F), PartPose.offsetAndRotation(6.5F, -6.5F, 0F, -0F, -0F, -0.785F));
        k1_halo.addOrReplaceChild("halo_o2", CubeListBuilder.create().texOffs(256, 0).addBox(-4.5F, -1F, -1F, 9F, 2F, 2F), PartPose.offsetAndRotation(0F, -10.5F, 0F, -0F, -0F, -3.142F));
        k1_halo.addOrReplaceChild("halo_i2", CubeListBuilder.create().texOffs(384, 0).addBox(-3.5F, -1F, -0.5F, 7F, 2F, 1F), PartPose.offsetAndRotation(0F, -8F, 0F, -0F, -0F, -3.142F));
        k1_halo.addOrReplaceChild("halo_n2", CubeListBuilder.create().texOffs(384, 0).addBox(-1.5F, -13F, -1.4F, 3F, 3F, 2F), PartPose.ZERO);
        k1_halo.addOrReplaceChild("halo_o3", CubeListBuilder.create().texOffs(256, 0).addBox(-4.5F, -1F, -1F, 9F, 2F, 2F, new CubeDeformation(-0.06F)), PartPose.offsetAndRotation(-7.5F, -7.5F, 0F, -0F, -0F, -3.927F));
        k1_halo.addOrReplaceChild("halo_i3", CubeListBuilder.create().texOffs(384, 0).addBox(-3.5F, -1F, -0.5F, 7F, 2F, 1F, new CubeDeformation(-0.06F)), PartPose.offsetAndRotation(-5.5F, -5.5F, 0F, -0F, -0F, -3.927F));
        k1_halo.addOrReplaceChild("halo_s3", CubeListBuilder.create().texOffs(256, 0).addBox(-1.5F, -1F, -1F, 3F, 2F, 2F), PartPose.offsetAndRotation(-6.5F, -6.5F, 0F, -0F, -0F, -2.356F));
        k1_halo.addOrReplaceChild("halo_o4", CubeListBuilder.create().texOffs(256, 0).addBox(-4.5F, -1F, -1F, 9F, 2F, 2F), PartPose.offsetAndRotation(-10.5F, -0F, 0F, -0F, -0F, -4.712F));
        k1_halo.addOrReplaceChild("halo_i4", CubeListBuilder.create().texOffs(384, 0).addBox(-3.5F, -1F, -0.5F, 7F, 2F, 1F), PartPose.offsetAndRotation(-8F, -0F, 0F, -0F, -0F, -4.712F));
        k1_halo.addOrReplaceChild("halo_n4", CubeListBuilder.create().texOffs(384, 0).addBox(-13F, -1.5F, -1.4F, 3F, 3F, 2F), PartPose.ZERO);
        k1_halo.addOrReplaceChild("halo_o5", CubeListBuilder.create().texOffs(256, 0).addBox(-4.5F, -1F, -1F, 9F, 2F, 2F, new CubeDeformation(-0.06F)), PartPose.offsetAndRotation(-7.5F, 7.5F, 0F, -0F, -0F, -5.498F));
        k1_halo.addOrReplaceChild("halo_i5", CubeListBuilder.create().texOffs(384, 0).addBox(-3.5F, -1F, -0.5F, 7F, 2F, 1F, new CubeDeformation(-0.06F)), PartPose.offsetAndRotation(-5.5F, 5.5F, 0F, -0F, -0F, -5.498F));
        k1_halo.addOrReplaceChild("halo_s5", CubeListBuilder.create().texOffs(256, 0).addBox(-1.5F, -1F, -1F, 3F, 2F, 2F), PartPose.offsetAndRotation(-6.5F, 6.5F, 0F, -0F, -0F, -3.927F));
        k1_halo.addOrReplaceChild("halo_o6", CubeListBuilder.create().texOffs(256, 0).addBox(-4.5F, -1F, -1F, 9F, 2F, 2F), PartPose.offsetAndRotation(0F, 10.5F, 0F, -0F, -0F, -6.283F));
        k1_halo.addOrReplaceChild("halo_i6", CubeListBuilder.create().texOffs(384, 0).addBox(-3.5F, -1F, -0.5F, 7F, 2F, 1F), PartPose.offsetAndRotation(0F, 8F, 0F, -0F, -0F, -6.283F));
        k1_halo.addOrReplaceChild("halo_n6", CubeListBuilder.create().texOffs(384, 0).addBox(-1.5F, 10F, -1.4F, 3F, 3F, 2F), PartPose.ZERO);
        k1_halo.addOrReplaceChild("halo_o7", CubeListBuilder.create().texOffs(256, 0).addBox(-4.5F, -1F, -1F, 9F, 2F, 2F, new CubeDeformation(-0.06F)), PartPose.offsetAndRotation(7.5F, 7.5F, 0F, -0F, -0F, -7.069F));
        k1_halo.addOrReplaceChild("halo_i7", CubeListBuilder.create().texOffs(384, 0).addBox(-3.5F, -1F, -0.5F, 7F, 2F, 1F, new CubeDeformation(-0.06F)), PartPose.offsetAndRotation(5.5F, 5.5F, 0F, -0F, -0F, -7.069F));
        k1_halo.addOrReplaceChild("halo_s7", CubeListBuilder.create().texOffs(256, 0).addBox(-1.5F, -1F, -1F, 3F, 2F, 2F), PartPose.offsetAndRotation(6.5F, 6.5F, 0F, -0F, -0F, -5.498F));
        PartDefinition k1_left_leg = kind1.addOrReplaceChild("left_leg", CubeListBuilder.create(), PartPose.offset(-3.5F, -18F, 0F));
        k1_left_leg.addOrReplaceChild("thigh_L", CubeListBuilder.create().texOffs(0, 0).addBox(-2.5F, -0F, -2.5F, 5F, 9F, 5F), PartPose.ZERO);
        k1_left_leg.addOrReplaceChild("knee_L", CubeListBuilder.create().texOffs(256, 0).addBox(-2.5F, 8F, -3.2F, 5F, 2F, 2F, new CubeDeformation(0.06F)), PartPose.ZERO);
        k1_left_leg.addOrReplaceChild("shin_L", CubeListBuilder.create().texOffs(128, 0).addBox(-2.5F, 9F, -2.5F, 5F, 7F, 5F), PartPose.ZERO);
        k1_left_leg.addOrReplaceChild("boot_L", CubeListBuilder.create().texOffs(0, 0).addBox(-3F, 15F, -4F, 6F, 3F, 8F), PartPose.ZERO);
        k1_left_leg.addOrReplaceChild("boot_trim_L", CubeListBuilder.create().texOffs(256, 0).addBox(-3F, 17F, -4.5F, 6F, 1F, 8F, new CubeDeformation(0.06F)), PartPose.ZERO);
        PartDefinition k1_right_leg = kind1.addOrReplaceChild("right_leg", CubeListBuilder.create(), PartPose.offset(3.5F, -18F, 0F));
        k1_right_leg.addOrReplaceChild("thigh_R", CubeListBuilder.create().texOffs(0, 0).addBox(-2.5F, -0F, -2.5F, 5F, 9F, 5F), PartPose.ZERO);
        k1_right_leg.addOrReplaceChild("knee_R", CubeListBuilder.create().texOffs(256, 0).addBox(-2.5F, 8F, -3.2F, 5F, 2F, 2F, new CubeDeformation(0.06F)), PartPose.ZERO);
        k1_right_leg.addOrReplaceChild("shin_R", CubeListBuilder.create().texOffs(128, 0).addBox(-2.5F, 9F, -2.5F, 5F, 7F, 5F), PartPose.ZERO);
        k1_right_leg.addOrReplaceChild("boot_R", CubeListBuilder.create().texOffs(0, 0).addBox(-3F, 15F, -4F, 6F, 3F, 8F), PartPose.ZERO);
        k1_right_leg.addOrReplaceChild("boot_trim_R", CubeListBuilder.create().texOffs(256, 0).addBox(-3F, 17F, -4.5F, 6F, 1F, 8F, new CubeDeformation(0.06F)), PartPose.ZERO);
        PartDefinition k1_left_arm = kind1.addOrReplaceChild("left_arm", CubeListBuilder.create(), PartPose.offset(-9.5F, -33F, 0F));
        k1_left_arm.addOrReplaceChild("sh_L1", CubeListBuilder.create().texOffs(0, 0).addBox(-4F, -3F, -4.5F, 7F, 4F, 9F, new CubeDeformation(-0.06F)), PartPose.ZERO);
        k1_left_arm.addOrReplaceChild("sh_L2", CubeListBuilder.create().texOffs(256, 0).addBox(-3F, -4.5F, -3.5F, 5F, 2F, 7F), PartPose.ZERO);
        k1_left_arm.addOrReplaceChild("arm_L", CubeListBuilder.create().texOffs(128, 0).addBox(-2.5F, 1F, -2.5F, 5F, 11F, 5F), PartPose.ZERO);
        k1_left_arm.addOrReplaceChild("bracer_L", CubeListBuilder.create().texOffs(0, 0).addBox(-3F, 10.5F, -3F, 6F, 5F, 6F), PartPose.ZERO);
        k1_left_arm.addOrReplaceChild("cuff_L", CubeListBuilder.create().texOffs(256, 0).addBox(-3F, 9.5F, -3F, 6F, 2F, 6F, new CubeDeformation(0.06F)), PartPose.ZERO);
        PartDefinition k1_right_arm = kind1.addOrReplaceChild("right_arm", CubeListBuilder.create(), PartPose.offset(9.5F, -33F, 0F));
        k1_right_arm.addOrReplaceChild("sh_R1", CubeListBuilder.create().texOffs(0, 0).addBox(-3F, -3F, -4.5F, 7F, 4F, 9F, new CubeDeformation(-0.06F)), PartPose.ZERO);
        k1_right_arm.addOrReplaceChild("sh_R2", CubeListBuilder.create().texOffs(256, 0).addBox(-2F, -4.5F, -3.5F, 5F, 2F, 7F), PartPose.ZERO);
        k1_right_arm.addOrReplaceChild("arm_R", CubeListBuilder.create().texOffs(128, 0).addBox(-2.5F, 1F, -2.5F, 5F, 11F, 5F), PartPose.ZERO);
        k1_right_arm.addOrReplaceChild("bracer_R", CubeListBuilder.create().texOffs(0, 0).addBox(-3F, 10.5F, -3F, 6F, 4F, 6F), PartPose.ZERO);
        k1_right_arm.addOrReplaceChild("xbow_stock", CubeListBuilder.create().texOffs(0, 0).addBox(-2F, 10F, -17F, 4F, 4F, 16F), PartPose.ZERO);
        k1_right_arm.addOrReplaceChild("xbow_rail", CubeListBuilder.create().texOffs(256, 0).addBox(-1F, 9F, -19F, 2F, 2F, 16F), PartPose.ZERO);
        k1_right_arm.addOrReplaceChild("xbow_limb_L", CubeListBuilder.create().texOffs(384, 0).addBox(-5.5F, -1F, -1.5F, 11F, 2F, 3F), PartPose.offsetAndRotation(-6.5F, 12F, -14.5F, -0F, -0.489F, -0F));
        k1_right_arm.addOrReplaceChild("xbow_limb_R", CubeListBuilder.create().texOffs(384, 0).addBox(-5.5F, -1F, -1.5F, 11F, 2F, 3F), PartPose.offsetAndRotation(6.5F, 12F, -14.5F, -0F, 0.489F, -0F));
        k1_right_arm.addOrReplaceChild("xbow_str_L", CubeListBuilder.create().texOffs(384, 0).addBox(-5F, -0.5F, -0.5F, 10F, 1F, 1F), PartPose.offsetAndRotation(-5F, 12F, -10.5F, -0F, 0.419F, -0F));
        k1_right_arm.addOrReplaceChild("xbow_str_R", CubeListBuilder.create().texOffs(384, 0).addBox(-5F, -0.5F, -0.5F, 10F, 1F, 1F), PartPose.offsetAndRotation(5F, 12F, -10.5F, -0F, -0.419F, -0F));
        k1_right_arm.addOrReplaceChild("xbow_bolt", CubeListBuilder.create().texOffs(384, 0).addBox(-1F, 10.5F, -23F, 2F, 2F, 7F, new CubeDeformation(-0.06F)), PartPose.ZERO);
        k1_right_arm.addOrReplaceChild("xbow_tip", CubeListBuilder.create().texOffs(384, 0).addBox(-1F, -1F, -1F, 2F, 2F, 2F), PartPose.offsetAndRotation(0F, 11.5F, -24F, -0F, -0.785F, -0F));
        PartDefinition kind2 = mesh.getRoot().addOrReplaceChild("kind2", CubeListBuilder.create(), PartPose.offset(0.0F, 24.0F, 0.0F));
        kind2.addOrReplaceChild("robe_up", CubeListBuilder.create().texOffs(124, 144).addBox(-7.5F, -24F, -5.5F, 15F, 10F, 11F), PartPose.ZERO);
        kind2.addOrReplaceChild("robe_lo", CubeListBuilder.create().texOffs(184, 144).addBox(-9F, -15F, -6.5F, 18F, 11F, 13F), PartPose.ZERO);
        kind2.addOrReplaceChild("robe_flare", CubeListBuilder.create().texOffs(0, 0).addBox(-10F, -5.5F, -7.5F, 20F, 4F, 15F), PartPose.ZERO);
        kind2.addOrReplaceChild("robe_hem", CubeListBuilder.create().texOffs(256, 0).addBox(-10.5F, -2F, -8F, 21F, 2F, 16F), PartPose.ZERO);
        kind2.addOrReplaceChild("torso", CubeListBuilder.create().texOffs(128, 0).addBox(-7F, -36F, -5F, 14F, 12F, 10F), PartPose.ZERO);
        kind2.addOrReplaceChild("belt", CubeListBuilder.create().texOffs(256, 0).addBox(-7.5F, -25F, -5.5F, 15F, 2F, 11F, new CubeDeformation(0.06F)), PartPose.ZERO);
        kind2.addOrReplaceChild("belt_gem", CubeListBuilder.create().texOffs(384, 0).addBox(-1.5F, -1.5F, -1F, 3F, 3F, 2F), PartPose.offsetAndRotation(0F, -24F, -6.2F, -0F, -0F, -0.785F));
        kind2.addOrReplaceChild("mantle_1", CubeListBuilder.create().texOffs(0, 0).addBox(-10F, -36F, -6.5F, 20F, 5F, 13F, new CubeDeformation(-0.06F)), PartPose.ZERO);
        kind2.addOrReplaceChild("mantle_trim", CubeListBuilder.create().texOffs(256, 0).addBox(-10.5F, -32F, -7F, 21F, 2F, 14F), PartPose.ZERO);
        kind2.addOrReplaceChild("mantle_v", CubeListBuilder.create().texOffs(256, 0).addBox(-5F, -32F, -7F, 10F, 4F, 2F, new CubeDeformation(-0.06F)), PartPose.ZERO);
        kind2.addOrReplaceChild("head", CubeListBuilder.create().texOffs(108, 96).addBox(-5F, -48F, -5F, 10F, 12F, 10F), PartPose.ZERO);
        kind2.addOrReplaceChild("crown_band", CubeListBuilder.create().texOffs(256, 0).addBox(-5.5F, -49F, -5.5F, 11F, 2F, 11F), PartPose.ZERO);
        kind2.addOrReplaceChild("crown_c", CubeListBuilder.create().texOffs(256, 0).addBox(-1.5F, -55F, -5.5F, 3F, 6F, 2F), PartPose.ZERO);
        kind2.addOrReplaceChild("crown_fl", CubeListBuilder.create().texOffs(256, 0).addBox(-5.5F, -54F, -5F, 2F, 5F, 2F), PartPose.ZERO);
        kind2.addOrReplaceChild("crown_fr", CubeListBuilder.create().texOffs(256, 0).addBox(3.5F, -54F, -5F, 2F, 5F, 2F), PartPose.ZERO);
        kind2.addOrReplaceChild("crown_bl", CubeListBuilder.create().texOffs(256, 0).addBox(-5F, -53F, 3F, 2F, 4F, 2F), PartPose.ZERO);
        kind2.addOrReplaceChild("crown_br", CubeListBuilder.create().texOffs(256, 0).addBox(3F, -53F, 3F, 2F, 4F, 2F), PartPose.ZERO);
        PartDefinition k2_left_leg = kind2.addOrReplaceChild("left_leg", CubeListBuilder.create(), PartPose.offset(-4F, -10F, 0F));
        k2_left_leg.addOrReplaceChild("foot_L", CubeListBuilder.create().texOffs(128, 0).addBox(-3F, -0F, -3.5F, 6F, 10F, 7F, new CubeDeformation(-0.06F)), PartPose.ZERO);
        PartDefinition k2_right_leg = kind2.addOrReplaceChild("right_leg", CubeListBuilder.create(), PartPose.offset(4F, -10F, 0F));
        k2_right_leg.addOrReplaceChild("foot_R", CubeListBuilder.create().texOffs(128, 0).addBox(-3F, -0F, -3.5F, 6F, 10F, 7F, new CubeDeformation(-0.06F)), PartPose.ZERO);
        PartDefinition k2_left_arm = kind2.addOrReplaceChild("left_arm", CubeListBuilder.create(), PartPose.offset(-11F, -31F, 0F));
        k2_left_arm.addOrReplaceChild("arm_L", CubeListBuilder.create().texOffs(0, 0).addBox(-2.5F, -0F, -2.5F, 5F, 10F, 5F), PartPose.ZERO);
        k2_left_arm.addOrReplaceChild("cuff_L", CubeListBuilder.create().texOffs(256, 0).addBox(-3F, 8.5F, -3F, 6F, 2F, 6F), PartPose.ZERO);
        k2_left_arm.addOrReplaceChild("palm_L", CubeListBuilder.create().texOffs(0, 0).addBox(-2.5F, 9F, -8.5F, 5F, 3F, 7F, new CubeDeformation(-0.06F)), PartPose.ZERO);
        k2_left_arm.addOrReplaceChild("palm_trim", CubeListBuilder.create().texOffs(256, 0).addBox(-2.5F, 11F, -9F, 5F, 1F, 7F), PartPose.ZERO);
        PartDefinition k2_orb = kind2.addOrReplaceChild("orb", CubeListBuilder.create(), PartPose.offset(-11.5F, -24.5F, -7.5F));
        k2_orb.addOrReplaceChild("orb_a", CubeListBuilder.create().texOffs(384, 0).addBox(-2F, -2F, -2F, 4F, 4F, 4F), PartPose.offsetAndRotation(0F, -0F, 0F, -0.611F, -0.785F, -0F));
        k2_orb.addOrReplaceChild("orb_b", CubeListBuilder.create().texOffs(384, 0).addBox(-1.5F, -2.5F, -1.5F, 3F, 5F, 3F), PartPose.offsetAndRotation(0F, -0F, 0F, -0F, -0.785F, -0F));
        PartDefinition k2_right_arm = kind2.addOrReplaceChild("right_arm", CubeListBuilder.create(), PartPose.offset(11F, -31F, 0F));
        k2_right_arm.addOrReplaceChild("arm_R", CubeListBuilder.create().texOffs(0, 0).addBox(-2.5F, -0F, -2.5F, 5F, 11F, 5F), PartPose.ZERO);
        k2_right_arm.addOrReplaceChild("cuff_R", CubeListBuilder.create().texOffs(256, 0).addBox(-3F, 9.5F, -3F, 6F, 2F, 6F), PartPose.ZERO);
        k2_right_arm.addOrReplaceChild("staff_pole", CubeListBuilder.create().texOffs(128, 0).addBox(3F, -18F, -6.5F, 2F, 48F, 2F), PartPose.ZERO);
        k2_right_arm.addOrReplaceChild("staff_foot", CubeListBuilder.create().texOffs(256, 0).addBox(2F, 28F, -7.5F, 4F, 3F, 4F), PartPose.ZERO);
        k2_right_arm.addOrReplaceChild("staff_grip", CubeListBuilder.create().texOffs(256, 0).addBox(2.5F, 8F, -7F, 3F, 5F, 3F), PartPose.ZERO);
        k2_right_arm.addOrReplaceChild("staff_neck", CubeListBuilder.create().texOffs(256, 0).addBox(2F, -19F, -7.5F, 4F, 3F, 4F), PartPose.ZERO);
        k2_right_arm.addOrReplaceChild("staff_gem_main", CubeListBuilder.create().texOffs(384, 0).addBox(2.5F, -27F, -7F, 3F, 6F, 3F), PartPose.ZERO);
        k2_right_arm.addOrReplaceChild("staff_gem_rot", CubeListBuilder.create().texOffs(384, 0).addBox(-1.5F, -1.5F, -1.5F, 3F, 3F, 3F), PartPose.offsetAndRotation(4F, -24F, -6F, -0F, -0F, -0.785F));
        k2_right_arm.addOrReplaceChild("staff_gem_top", CubeListBuilder.create().texOffs(384, 0).addBox(3.5F, -27.52F, -7F, 1F, 2F, 3F, new CubeDeformation(-0.06F)), PartPose.ZERO);
        k2_right_arm.addOrReplaceChild("staff_gem_bot", CubeListBuilder.create().texOffs(384, 0).addBox(3.5F, -22.48F, -7F, 1F, 2F, 3F, new CubeDeformation(-0.06F)), PartPose.ZERO);
        k2_right_arm.addOrReplaceChild("st_r1_0", CubeListBuilder.create().texOffs(256, 0).addBox(-2.5F, -0.5F, -0.5F, 5F, 1F, 1F), PartPose.offsetAndRotation(9F, -24F, -5.5F, -0F, -0F, -1.571F));
        k2_right_arm.addOrReplaceChild("st_r1_1", CubeListBuilder.create().texOffs(256, 0).addBox(-2.5F, -0.5F, -0.5F, 5F, 1F, 1F, new CubeDeformation(-0.06F)), PartPose.offsetAndRotation(7.5F, -27.5F, -5.5F, -0F, -0F, -2.356F));
        k2_right_arm.addOrReplaceChild("st_r1_2", CubeListBuilder.create().texOffs(256, 0).addBox(-2.5F, -0.5F, -0.5F, 5F, 1F, 1F), PartPose.offsetAndRotation(4F, -29F, -5.5F, -0F, -0F, -3.142F));
        k2_right_arm.addOrReplaceChild("st_r1_3", CubeListBuilder.create().texOffs(256, 0).addBox(-2.5F, -0.5F, -0.5F, 5F, 1F, 1F, new CubeDeformation(-0.06F)), PartPose.offsetAndRotation(0.5F, -27.5F, -5.5F, -0F, -0F, -3.927F));
        k2_right_arm.addOrReplaceChild("st_r1_4", CubeListBuilder.create().texOffs(256, 0).addBox(-2.5F, -0.5F, -0.5F, 5F, 1F, 1F), PartPose.offsetAndRotation(-1F, -24F, -5.5F, -0F, -0F, -4.712F));
        k2_right_arm.addOrReplaceChild("st_r1_5", CubeListBuilder.create().texOffs(256, 0).addBox(-2.5F, -0.5F, -0.5F, 5F, 1F, 1F, new CubeDeformation(-0.06F)), PartPose.offsetAndRotation(0.5F, -20.5F, -5.5F, -0F, -0F, -5.498F));
        k2_right_arm.addOrReplaceChild("st_r1_6", CubeListBuilder.create().texOffs(256, 0).addBox(-2.5F, -0.5F, -0.5F, 5F, 1F, 1F), PartPose.offsetAndRotation(4F, -19F, -5.5F, -0F, -0F, -6.283F));
        k2_right_arm.addOrReplaceChild("st_r1_7", CubeListBuilder.create().texOffs(256, 0).addBox(-2.5F, -0.5F, -0.5F, 5F, 1F, 1F, new CubeDeformation(-0.06F)), PartPose.offsetAndRotation(7.5F, -20.5F, -5.5F, -0F, -0F, -7.069F));
        k2_right_arm.addOrReplaceChild("st_r2_t", CubeListBuilder.create().texOffs(256, 0).addBox(3.5F, -29.7F, -10F, 1F, 1F, 9F), PartPose.ZERO);
        k2_right_arm.addOrReplaceChild("st_r2_b", CubeListBuilder.create().texOffs(256, 0).addBox(3.5F, -19.3F, -10F, 1F, 1F, 9F), PartPose.ZERO);
        k2_right_arm.addOrReplaceChild("st_r2_f", CubeListBuilder.create().texOffs(256, 0).addBox(-0.5F, -0.5F, -4.5F, 1F, 1F, 9F), PartPose.offsetAndRotation(4F, -24F, -10.7F, -1.571F, -0F, -0F));
        k2_right_arm.addOrReplaceChild("st_r2_k", CubeListBuilder.create().texOffs(256, 0).addBox(-0.5F, -0.5F, -4.5F, 1F, 1F, 9F), PartPose.offsetAndRotation(4F, -24F, -0.3F, -1.571F, -0F, -0F));
        return LayerDefinition.create(mesh, 512, 256).bakeRoot();
    }

    @Override
    public void setupAnim(MinionRenderState s) {
        super.setupAnim(s);
        for (int i = 0; i < 3; i++) {
            ModelPart body = root.getChild("kind" + i);
            body.visible = i == s.style % 3;
            if (!body.visible) continue;
            float walk = s.moving ? (float) Math.sin(s.ageInTicks * 0.55F) * 0.55F : 0.0F;
            body.getChild("left_leg").xRot = walk;
            body.getChild("right_leg").xRot = -walk;
            body.getChild("left_arm").xRot = -walk * 0.55F;
            body.getChild("right_arm").xRot = walk * 0.55F;
            if (s.moving) {
                body.y -= Math.abs((float) Math.sin(s.ageInTicks * 0.55F)) * 0.9F;
            }
            if (i == 1) {
                ModelPart halo = body.getChild("halo");
                halo.zRot = s.ageInTicks * 0.04F;
                halo.y += (float) Math.sin(s.ageInTicks * 0.14F) * 0.7F;
            } else if (i == 2) {
                ModelPart orb = body.getChild("orb");
                orb.y += (float) Math.sin(s.ageInTicks * 0.18F) * 0.9F;
                orb.yRot = s.ageInTicks * 0.08F;
            }
            if (s.attackTicks > 0) {
                float t = 1.0F - s.attackTicks / 10.0F;
                float swing = (float) Math.sin(Math.PI * t);
                body.getChild("right_arm").xRot = i == 0 ? -1.85F * swing : i == 1 ? -0.45F * swing : -1.35F * swing;
                if (i == 0) body.getChild("left_arm").xRot = -0.55F * swing;
                if (i == 1) body.getChild("right_arm").z += swing * 1.7F;
                body.z -= swing * 1.0F;
            }
        }
    }
}
