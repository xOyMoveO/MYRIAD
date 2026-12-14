package com.myriad.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myriad.Myriad;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.entity.state.VillagerRenderState;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Replaces vanilla Villager visuals for MYRIAD training dummies (JiarenManager) with custom
 * 3D Xianxia wooden/jade puppet item models while preserving hitbox, interaction, and name tags.
 */
public final class TrainingDummyRenderer {
    public enum Variant {
        NONE, ENEMY, FRIENDLY
    }

    /** 25.0 model units at scale 1.22 ~= 1.91 blocks, matching Villager hitbox height (1.95). */
    public static final float MODEL_SCALE = 1.22F;
    private static final Identifier ENEMY_MODEL = Identifier.fromNamespaceAndPath(Myriad.MODID, "training_dummy");
    private static final Identifier FRIENDLY_MODEL = Identifier.fromNamespaceAndPath(Myriad.MODID, "training_dummy_friendly");

    private static ItemStack enemyStack;
    private static ItemStack friendlyStack;

    private TrainingDummyRenderer() {}

    public static Variant classify(Villager entity) {
        if (entity == null) return Variant.NONE;
        Component custom = entity.getCustomName();
        if (custom == null) return Variant.NONE;
        if (custom.getContents() instanceof TranslatableContents translatable
                && "entity.myriad.jiaren".equals(translatable.getKey())) {
            return Variant.ENEMY;
        }
        if ("友方灵偶".equals(custom.getString())) {
            return Variant.FRIENDLY;
        }
        return Variant.NONE;
    }

    private static ItemStack stackFor(boolean friendly) {
        if (friendly) {
            if (friendlyStack == null) {
                friendlyStack = paperModel(FRIENDLY_MODEL);
            }
            return friendlyStack;
        }
        if (enemyStack == null) {
            enemyStack = paperModel(ENEMY_MODEL);
        }
        return enemyStack;
    }

    private static ItemStack paperModel(Identifier modelId) {
        ItemStack stack = new ItemStack(Items.PAPER);
        stack.set(DataComponents.ITEM_MODEL, modelId);
        return stack;
    }

    public static void extract(Villager entity, VillagerRenderState state, TrainingDummyRenderState dummy,
            ItemModelResolver resolver, float partialTick) {
        Variant variant = classify(entity);
        if (variant == Variant.NONE) {
            dummy.myriad$setTrainingDummy(false);
            dummy.myriad$setFriendlyDummy(false);
            return;
        }
        boolean friendly = variant == Variant.FRIENDLY;
        dummy.myriad$setTrainingDummy(true);
        dummy.myriad$setFriendlyDummy(friendly);
        dummy.myriad$setDummyYaw(entity.getYRot(partialTick));
        float hurt = entity.hurtTime > 0 ? Math.max(0.0F, entity.hurtTime - partialTick) : 0.0F;
        dummy.myriad$setDummyHurt(hurt);
        resolver.updateForNonLiving(dummy.myriad$dummyItem(), stackFor(friendly), ItemDisplayContext.FIXED, entity);
    }

    public static void submit(LivingEntityRenderState state, TrainingDummyRenderState dummy,
            PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        if (state.isInvisible) return;
        pose.pushPose();
        // Model faces +Z; entity yaw zero also faces +Z.
        pose.rotate(Axis.YP, -dummy.myriad$dummyYaw() * Mth.DEG_TO_RAD);
        float hurt = dummy.myriad$dummyHurt();
        if (hurt > 0.01F) {
            float progress = 1.0F - Mth.clamp(hurt / 10.0F, 0.0F, 1.0F);
            float damp = (float) Math.exp(-progress * 3.2F);
            float tiltDeg = -11.0F * Mth.sin(progress * Mth.PI * 2.5F) * damp;
            pose.rotate(Axis.XP, tiltDeg * Mth.DEG_TO_RAD);
        }
        float scale = MODEL_SCALE * state.scale;
        pose.scale(scale, scale, scale);
        // ItemDisplayContext.FIXED places model y=0 at -0.5; translate +0.5 so pedestal sits flush on ground.
        pose.translate(0.0F, 0.5F, 0.0F);
        int overlay = OverlayTexture.pack(0, hurt > 0.0F || state.hasRedOverlay);
        dummy.myriad$dummyItem().submit(pose, collector, state.lightCoords, overlay, state.outlineColor);
        pose.popPose();
    }
}
