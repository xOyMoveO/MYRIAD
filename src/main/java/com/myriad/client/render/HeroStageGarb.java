package com.myriad.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.character.CharacterType;
import com.myriad.client.LobbyClient;
import com.myriad.client.firstperson.blade.ShuoHeldView;
import com.myriad.client.gui.lobby.HeroStage;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.registry.ModItems;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import org.joml.Matrix4f;

/**
 * Renders each hero's complete 3D Blockbench garb, headgear, pauldrons, cloak/coat, back equipment,
 * and signature ornaments onto a detached {@link HeroStage} preview avatar (works offline & in-world).
 */
public final class HeroStageGarb {
    private HeroStageGarb() {}

    /** Returns true when this preview handled weapon submission itself (e.g. Huzuo dual opera blades). */
    public static boolean submit(Object parent, ArmedEntityRenderState state, HumanoidArm arm,
                                 PoseStack stack, SubmitNodeCollector out, int light) {
        if (!(parent instanceof PlayerModel model) || !(state instanceof AvatarRenderState avatar)
                || arm != state.mainArm) return false;
        CharacterType hero = HeroStage.previewHero(state);
        if (hero == null) return false;

        boolean slim = avatar.skin.model() == PlayerModelType.SLIM;
        float armOffset = slim ? 0.5f : 1.0f;
        float armWidth = slim ? 0.80f : 1.0f;
        boolean reduced = LobbyClient.reducedMotion();
        float t = reduced ? 0f : avatar.ageInTicks;
        float breath = reduced ? 0f : (float) Math.sin(t * 0.14f);
        float sway = reduced ? 0f : (float) Math.sin(t * 0.19f) * 0.055f;
        float bob = reduced ? 0f : (float) Math.sin(t * 0.16f) * 0.45f;

        switch (hero) {
            case CHIXIAO -> {
                var kit = kit(ModItems.CHIXIAO_BLADE.get(), "chixiao_garb_", stack, out, light);
                kit.part(model.head, "topknot", 0f, -7.75f, 0.5f, 0f, 0f, 0f, 1f, 1f);
                kit.part(model.body, "banner", 0f, 2.5f, 2.5f, 0.06f + sway * 0.5f, 0f, sway * 0.6f, 1f, 1f);
                kit.part(model.body, "tassets", 0f, 9.75f, 0f, 0.04f + sway * 0.3f, 0f, 0f, 1f, 1f);
                shoulders(kit, model, armOffset, armWidth);
            }
            case TIANXING -> {
                var kit = kit(ModItems.LEITINGJIAN.get(), "tianxing_garb_", stack, out, light);
                kit.part(model.head, "clasp", 0f, -6.75f, 4.25f, 0f, 0f, 0f, 1f, 1f);
                kit.part(model.head, "ponytail", 0f, -6.75f, 4.25f, 0.14f + sway * 0.8f, 0f, sway * 0.5f, 1f, 1f);
                kit.part(model.body, "ring", 0f, 3.0f + bob, 4.5f, 0f, 0f, reduced ? 0f : t * 0.04f, 1f, 1f);
                kit.part(model.body, "coat", 0f, 5.5f, 2.5f, 0.08f + sway * 0.6f, 0f, sway * 0.35f, 1f, 1f);
                shoulders(kit, model, armOffset, armWidth);
            }
            case LINGYUAN -> {
                var kit = kit(ModItems.LINGYUAN_SWORD.get(), "lingyuan_garb_", stack, out, light);
                kit.part(model.head, "hairknot", 0f, -7.25f, 0.5f, 0f, 0f, 0f, 1f, 1f);
                kit.part(model.body, "halo", 0f, 3.5f + bob, 3.5f, 0f, 0f, reduced ? 0f : t * 0.035f, 1f, 1f);
                for (int i = 0; i < 3; i++) {
                    double ang = (reduced ? 0.4 : t * 0.065) + i * (Math.PI * 2.0 / 3.0);
                    kit.part(model.body, "sword_orb", (float) Math.cos(ang) * 7.2f, 2.8f + (float) Math.sin(ang) * 2.4f,
                            4.8f, 0.12f, 0f, (float) ang * 0.25f, 0.82f, 0.82f);
                }
                kit.part(model.body, "robe", 0f, 6.0f, 2.5f, 0.08f + sway * 0.6f, 0f, sway * 0.4f, 1f, 1f);
                shoulders(kit, model, armOffset, armWidth);
            }
            case HANZE -> {
                var kit = kit(ModItems.SHUANGBING.get(), "hanze_garb_", stack, out, light);
                kit.part(model.head, "hair", 0f, -5.5f, 3.5f, 0.10f + sway * 0.6f, 0f, sway * 0.4f, 1f, 1f);
                kit.part(model.body, "collar", 0f, 0.5f, 0f, 0f, 0f, 0f, 1f, 1f);
                for (int side : new int[]{-1, 1}) {
                    kit.part(model.body, "crystal", side * 6.8f, 1.8f + bob * side, 3.8f,
                            0.12f, side * 0.2f, side * 0.18f + sway, 0.85f, 0.85f);
                }
                kit.part(model.body, "cloak", 0f, 2.0f, 2.5f, 0.09f + sway * 0.6f, 0f, sway * 0.35f, 1f, 1f);
                shoulders(kit, model, armOffset, armWidth);
            }
            case YUNSHENG -> {
                var kit = kit(ModItems.YUNSHENG_BELL.get(), "yunsheng_garb_", stack, out, light);
                kit.part(model.head, "hair", 0f, -7.75f, 0.75f, 0.06f + sway * 0.5f, 0f, sway * 0.3f, 1f, 1f);
                kit.part(model.body, "collar", 0f, 1.0f, 0f, 0.015f * breath, 0f, 0f, 1f, 1f);
                kit.part(model.body, "crane", -6.4f, 0.4f + bob, 3.2f, -0.10f, 0.35f, 0.12f + sway, 0.90f, 0.90f);
                kit.part(model.body, "sash", 0f, 9.5f, 2.25f, 0.08f + sway * 0.6f, 0f, sway * 0.4f, 1f, 1f);
                shoulders(kit, model, armOffset, armWidth);
            }
            case HUZUO -> {
                var kit = kit(ModItems.RED_THREAD.get(), "opera_zuo_", stack, out, light);
                var wep = kit(ModItems.RED_THREAD.get(), "", stack, out, light);
                kit.part(model.body, "coat", 0f, 6f, 0f, 0f, 0f, 0f, 1f, 1f);
                kit.part(model.head, "hair", 0f, -4f, 0f, 0f, 0f, 0f, 1f, 1f);
                kit.part(model.head, "mask", 0f, -4f, -4.92f, 0f, 0f, 0.15f, 1f, 1f);
                for (int sign : new int[]{-1, 1}) {
                    ModelPart bone = sign > 0 ? model.leftArm : model.rightArm;
                    kit.part(bone, "arm", sign, 4f, 0f, 0f, 0f, 0f, 1f, 1f);
                    kit.part(sign > 0 ? model.leftLeg : model.rightLeg, "leg", 0f, 6f, 0f, 0f, 0f, 0f, 1f, 1f);
                    kit.part(model.body, "ribbon", sign * 5.2f, 1f, 3.8f, -0.33f - sway, 0f, -sign * (0.93f + sway), 1f, 1f);
                    boolean main = (sign > 0) == (state.mainArm == HumanoidArm.LEFT);
                    if (main) wep.part(bone, "red_thread", sign, 9f, -2.4f, 0.34f, 0f, 0.83f * sign, 0.87f, 0.87f);
                }
                wep.part(model.body, "opera_wei_mask", 10f, 3f + bob * 1.4f, -1f, 0f, -0.2f, sway, 0.68f, 0.68f);
                return true;
            }
            case QINUO -> {
                var kit = kit(ModItems.ORBIT.get(), "qinuo_garb_", stack, out, light);
                kit.part(model.body, "jacket", 0f, 6f, 0f, 0f, 0f, 0f, 1f, 1f);
                kit.part(model.body, "spine", 0f, 6f, 3f, 0f, 0f, 0f, 1f, 1f);
                kit.part(model.leftArm, "terminal", 0.8f, 8f, 0f, 0f, 0f, 0f, 1f, 1f);
                kit.part(model.head, "hair", 0f, -4f, 0f, 0f, 0f, 0f, 1f, 1f);
                kit.part(model.head, "visor", 2f, -4f, -4.35f, sway * 0.5f, 0f, 0f, 1f, 1f);
                for (int side : new int[]{-1, 1}) {
                    ModelPart armBone = side > 0 ? model.leftArm : model.rightArm;
                    kit.part(side > 0 ? model.leftLeg : model.rightLeg, "trouser", side*.16f, 4f, 0f, 0f, 0f, 0f, 1f, 1f);
                    kit.part(armBone, "sleeve", side, 2.3f, 0f, 0f, 0f, 0f, 1f, 1f);
                    kit.part(side > 0 ? model.leftLeg : model.rightLeg, "boot", side*.16f, 9.9f, 0f, 0f, 0f, 0f, 1f, 1f);
                    kit.part(model.body, "wing", side * 4.2f, 3f, 4f, 0.22f + sway * 0.5f, 0f, side * (0.38f + sway * 0.5f), 1f, 1.12f);
                }
            }
            case YINZHE -> {
                var kit = kit(ModItems.QIANYA.get(), "yinzhe_garb_", stack, out, light);
                kit.part(model.body, "robe", 0f, 6f, 0f, 0f, 0f, 0f, 1.03f, 1.05f);
                kit.part(model.head, "crown", 0f, -4f, 0f, 0f, 0f, 0f, 1.01f, 1.01f);
                kit.part(model.head, "hair", 0f, 0.2f, 4.7f, 0.08f + sway, 0f, sway * 0.5f, 1.02f, 1.06f);
                kit.part(model.leftLeg, "skirt", 0.10f, 4.1f, 0f, 0.04f, 0f, -sway * 0.45f, 1.01f, 1.02f);
                kit.part(model.rightLeg, "skirt", -0.10f, 4.1f, 0f, 0.04f, 0f, sway * 0.45f, 1.01f, 1.02f);
                kit.part(model.leftArm, "sleeve", 1f, 1.65f, 0f, 0f, 0f, 0f, 1f, 1f);
                kit.part(model.rightArm, "sleeve", -1f, 1.65f, 0f, 0f, 0f, 0f, 1f, 1f);
                kit.part(model.body, "mother", 0f, 3.6f + bob, 3.55f, 0.06f, 0f, sway * 0.5f, 0.95f, 0.95f);
            }
            case JIE -> {
                var kit = kit(ModItems.QUEYUE.get(), "jie_garb_", stack, out, light);
                kit.part(model.head, "hair", 0f, -4f, 0f, 0f, 0f, 0f, 1f, 1f);
                kit.part(model.head, "tail", 0f, -5.2f, 5.2f, 0.12f + sway, 0f, sway * 0.6f, 1f, 1.25f);
                kit.part(model.body, "tunic", 0f, 6f, 0f, 0f, 0f, 0f, 1f, 1f);
                kit.part(model.leftArm, "sleeve", 0f, 4f, 0f, 0f, 0f, 0f, 1f, 1f);
                kit.part(model.rightArm, "sleeve", 0f, 4f, 0f, 0f, 0f, 0f, 1f, 1f);
                kit.part(model.rightArm, "straw", -0.4f, 0.8f, 0f, 0.04f, 0f, 0.08f, 1f, 1f);
                kit.part(model.leftLeg, "coat", 0f, 5f, 0f, 0.06f, 0f, -sway * 0.35f, 1f, 1f);
                kit.part(model.rightLeg, "coat", 0f, 5f, 0f, 0.06f, 0f, sway * 0.35f, 1f, 1f);
                for (int i = 0; i < 6; i++) {
                    double ang = (reduced ? 0.2 : t * 0.03) + i * (Math.PI / 3.0);
                    kit.part(model.body, "halo", (float) Math.cos(ang) * 7.8f, 2.2f + (float) Math.sin(ang) * 6.8f,
                            5.2f, 0f, 0f, (float) ang, 0.82f, 0.82f);
                }
            }
            case SHUO -> {
                var kit = kit(ModItems.SHUO_SWORD.get(), "shuo_garb_", stack, out, light);
                kit.part(model.head, "topknot", 0f, -7.25f, 2.75f, 0.08f + sway * 0.5f, 0f, sway * 0.4f, 1f, 1f);
                kit.part(model.body, "collar", 0f, 1.0f, 0f, 0.015f * breath, 0f, 0f, 1f, 1f);
                kit.part(model.body, "crest", 0.5f, 2.5f + bob * 0.5f, 4.75f, 0.06f, 0f, sway * 0.5f, 1f, 1f);
                kit.part(model.body, "haori", 0f, 9.5f, 2.25f, 0.08f + sway * 0.5f, 0f, sway * 0.3f, 1f, 1f);
                shoulders(kit, model, armOffset, armWidth);
                // Hip scabbard accompanying Shuo's blade
                stack.pushPose();
                try {
                    stack.mulPose(ShuoHeldView.mount(arm, t, false, true));
                    ClientItemRenderer.submit(null, ModItems.SHUO_SCABBARD.get().getDefaultInstance(),
                            ItemDisplayContext.NONE, stack, out, light);
                } finally {
                    stack.popPose();
                }
            }
            case RIVET -> {
                var kit = kit(ModItems.RIVET_HAMMER.get(), "rivet_garb_", stack, out, light);
                kit.part(model.head, "goggles", 0f, -6.75f, -4.0f, 0f, 0f, 0f, 1f, 1f);
                kit.part(model.body, "collar", 0f, 1.0f, 0f, 0f, 0f, 0f, 1f, 1f);
                kit.part(model.body, "pack", 0f, 2.5f, 2.5f, 0.04f, 0f, 0f, 1f, 1f);
                kit.part(model.body, "coil", 4.6f, 2.2f, 5.2f, 0.10f, 0.14f, reduced ? 0f : t * 0.06f, 0.90f, 0.90f);
                kit.part(model.body, "coil", -4.6f, 2.2f, 5.2f, 0.10f, -0.14f, reduced ? 0f : -t * 0.06f, 0.90f, 0.90f);
                shoulders(kit, model, armOffset, armWidth);
            }
            case YINGXIAO -> {
                var kit = kit(ModItems.YINGCI.get(), "yingxiao_garb_", stack, out, light);
                kit.part(model.head, "hood", 0f, -7.75f, 0f, 0f, 0f, 0f, 1f, 1f);
                kit.part(model.body, "collar", 0f, 1.0f, 0f, 0f, 0f, 0f, 1f, 1f);
                kit.part(model.body, "cloak", 0f, 2.0f, 2.5f, 0.10f + sway * 0.6f, 0f, sway * 0.35f, 1f, 1f);
                kit.part(model.body, "crest", 0f, 3.2f + bob * 0.4f, 4.75f, 0f, 0f, sway * 0.5f, 1f, 1f);
                shoulders(kit, model, armOffset, armWidth);
            }
            case QINGLUO -> {
                var kit = kit(ModItems.QINGLUO_STAFF.get(), "qingluo_garb_", stack, out, light);
                kit.part(model.head, "hair", 0f, -7.75f, 0.5f, 0.06f + sway * 0.5f, 0f, sway * 0.3f, 1f, 1f);
                kit.part(model.body, "collar", 0f, 1.0f, 0f, 0.015f * breath, 0f, 0f, 1f, 1f);
                kit.part(model.body, "bud", 5.8f, 1.5f + bob, 3.4f, 0.06f, 0f, sway, 0.90f, 0.90f);
                kit.part(model.body, "bud", -5.8f, 2.6f - bob, 3.4f, 0.06f, 0f, -sway, 0.85f, 0.85f);
                kit.part(model.body, "skirt", 0f, 9.5f, 2.25f, 0.07f + sway * 0.4f, 0f, sway * 0.3f, 1f, 1f);
                shoulders(kit, model, armOffset, armWidth);
            }
            case XUANCHEN -> {
                var kit = kit(ModItems.ZHENQI.get(), "xuanchen_garb_", stack, out, light);
                kit.part(model.head, "crown", 0f, -7.75f, 0.5f, 0.02f, 0f, 0f, 1f, 1f);
                kit.part(model.body, "collar", 0f, 1.0f, 0f, 0.015f * breath, 0f, 0f, 1f, 1f);
                for (int side : new int[]{-1, 1}) {
                    kit.part(model.body, "talisman", side * 6.4f, 2.2f + bob * side, 3.8f,
                            0.08f, side * 0.25f, side * 0.14f + sway, 0.88f, 0.88f);
                }
                kit.part(model.body, "robe", 0f, 9.5f, 2.25f, 0.08f + sway * 0.5f, 0f, sway * 0.35f, 1f, 1f);
                shoulders(kit, model, armOffset, armWidth);
            }
            case YIKE -> {
                var kit = kit(ModItems.HONG_LIE.get(), "yike_garb_", stack, out, light);
                kit.part(model.head, "optic", 0f, -6.75f, 0f, 0f, 0f, 0f, 1f, 1f);
                kit.part(model.body, "collar", 0f, 1.0f, 0f, 0f, 0f, 0f, 1f, 1f);
                kit.part(model.body, "fin", 3.0f, 1.0f, 3.5f, 0.08f + sway * 0.4f, 0.12f, 0.08f, 1f, 1f);
                kit.part(model.body, "prism", -6.2f, 1.4f + bob, 3.6f, 0.1f, reduced ? 0.3f : t * 0.05f, 0.1f, 0.90f, 0.90f);
                kit.part(model.body, "cape", 0f, 6.5f, 2.75f, 0.09f + sway * 0.5f, 0f, sway * 0.35f, 1f, 1f);
                shoulders(kit, model, armOffset, armWidth);
            }
            case LUOXIA -> {
                var kit = kit(ModItems.GUIXIA_BOW.get(), "luoxia_garb_", stack, out, light);
                kit.part(model.head, "hair", 0f, -7.25f, 0.5f, 0.08f + sway * 0.5f, 0f, sway * 0.35f, 1f, 1f);
                kit.part(model.body, "cowl", 0f, 1.0f, 0f, 0f, 0f, 0f, 1f, 1f);
                kit.part(model.body, "quiver", 0f, 2.5f, 3.0f, 0.04f, 0f, 0f, 1f, 1f);
                kit.part(model.body, "feather", 5.8f, 1.2f + bob, 3.6f, 0.10f, 0.25f, 0.16f + sway, 0.90f, 0.90f);
                kit.part(model.body, "cloak", 0f, 2.0f, 2.5f, 0.09f + sway * 0.6f, 0f, sway * 0.35f, 1f, 1f);
                shoulders(kit, model, armOffset, armWidth);
            }
            case KEHENG -> {
                var kit = kit(ModItems.HENGKE.get(), "keheng_garb_", stack, out, light);
                kit.part(model.head, "hair", 0f, -7.25f, 0.5f, 0.02f, 0f, 0f, 1f, 1f);
                kit.part(model.body, "collar", 0f, 1.0f, 0f, 0f, 0f, 0f, 1f, 1f);
                kit.part(model.body, "arc", 0f, 2.5f + bob * 0.6f, 4.75f, 0f, 0f, 0f, 1f, 1f);
                kit.part(model.body, "hand", 0f, 2.5f + bob * 0.6f, 5.25f, 0f, 0f, reduced ? 0.3f : t * 0.04f, 1f, 1f);
                kit.part(model.body, "coat", 0f, 9.25f, 2.25f, 0.08f + sway * 0.4f, 0f, sway * 0.3f, 1f, 1f);
                shoulders(kit, model, armOffset, armWidth);
            }
            case FENJUE -> {
                var kit = kit(ModItems.LIEYANJIAN.get(), "fenjue_garb_", stack, out, light);
                kit.part(model.head, "crown", 0f, -6.25f, 0f, 0f, 0f, 0f, 1f, 1f);
                kit.part(model.body, "furnace", 0f, 4.0f, 2.25f, 0f, 0f, 0f, 1f, 1f);
                kit.part(model.body, "cloak", 0f, 6.75f, 2.625f, 0.10f + sway * 0.6f, 0f, sway * 0.35f, 1f, 1f);
                shoulders(kit, model, armOffset, armWidth);
            }
            case SULAN -> {
                var kit = kit(ModItems.FENGREN.get(), "sulan_garb_", stack, out, light);
                kit.part(model.head, "bow", 0f, -6.5f, 4.25f, 0f, 0f, 0f, 1f, 1f);
                kit.part(model.head, "ponytail", 0f, -6.5f, 4.25f, 0.16f + sway * 0.8f, 0f, sway * 0.4f, 1f, 1f);
                kit.part(model.body, "cape", 0f, 0.5f, 2.5f, 0.11f + sway * 0.6f, 0f, sway * 0.35f, 1f, 1f);
                shoulders(kit, model, armOffset, armWidth);
            }
            case CENDU -> {
                var kit = kit(ModItems.LIANGCHAO_SPEAR.get(), "cendu_mantle_", stack, out, light);
                kit.part(model.body, "belt", 0f, 0f, 0f, 0f, 0f, 0f, 1f, 1f);
                kit.part(model.body, "cloak", 0f, 0f, 2.6f, 0.10f + sway * 0.6f, 0f, sway * 0.35f, 1f, 1f);
                kit.part(model.body, "cord", 2f, 10f, -3f, -0.16f, 0f, sway * 1.4f, 1f, 1f);
                kit.part(model.leftArm, "arm", armOffset, 0f, 0f, 0f, 0f, 0f, slim ? 0.81f : 1f, 1f);
                kit.part(model.rightArm, "arm", -armOffset, 0f, 0f, 0f, 0f, 0f, slim ? 0.81f : 1f, 1f);
                kit.part(model.leftLeg, "skirt", 0.12f, 0f, 0f, -0.05f, 0f, 0.04f, 1f, 1f);
                kit.part(model.rightLeg, "skirt", -0.12f, 0f, 0f, -0.05f, 0f, -0.04f, 1f, 1f);
            }
        }
        return false;
    }

    /** True for heroes whose 3D garb already encloses torso and legs completely (no leather under-armor needed). */
    public static boolean hasFullBodyGarb(CharacterType hero) {
        return hero == CharacterType.HUZUO || hero == CharacterType.QINUO
                || hero == CharacterType.YINZHE || hero == CharacterType.JIE;
    }

    /** Primary & secondary outfit colors for tailored hero chest/leggings/boots armor in previews. */
    public static int[] outfitColors(CharacterType hero) {
        return switch (hero) {
            case TIANXING -> new int[]{0x243366, 0x1A254B, 0x181F3A};
            case HANZE -> new int[]{0x2E5378, 0x203A56, 0x1A2C42};
            case QINGLUO -> new int[]{0x386648, 0x284D38, 0x253B2C};
            case XUANCHEN -> new int[]{0x2C313A, 0x1E222A, 0x1A1D24};
            case FENJUE -> new int[]{0x4A2220, 0x2F1B1C, 0x261718};
            case YINGXIAO -> new int[]{0x2A2044, 0x1C1630, 0x161224};
            case SULAN -> new int[]{0x2F6C68, 0x255352, 0x213E40};
            case LINGYUAN -> new int[]{0x2E5D5B, 0x224648, 0x1C3438};
            case CHIXIAO -> new int[]{0x6D2322, 0x3D1C1E, 0x2B181A};
            case YUNSHENG -> new int[]{0x3E6860, 0x2F4E4B, 0x293F3E};
            case KEHENG -> new int[]{0x2A4754, 0x213542, 0x1C2833};
            case SHUO -> new int[]{0x22304C, 0x192338, 0x161D2C};
            case RIVET -> new int[]{0x484F5A, 0x343A44, 0x3F3326};
            case LUOXIA -> new int[]{0x683033, 0x452227, 0x2F1D21};
            case CENDU -> new int[]{0x264D63, 0x1D394A, 0x182B38};
            default -> new int[]{0x26344A, 0x1C2638, 0x171F2E};
        };
    }

    private static void shoulders(Kit kit, PlayerModel model, float armOffset, float armWidth) {
        kit.part(model.leftArm, "shoulder_l", armOffset + 0.35f, 0.85f, 0f, 0f, 0f, 0f, armWidth * 1.12f, 1.10f);
        kit.part(model.rightArm, "shoulder_r", -armOffset - 0.35f, 0.85f, 0f, 0f, 0f, 0f, armWidth * 1.12f, 1.10f);
    }

    private static Kit kit(Item baseItem, String prefix, PoseStack stack, SubmitNodeCollector out, int light) {
        return new Kit(baseItem, prefix, stack, out, light);
    }

    private record Kit(Item baseItem, String prefix, PoseStack stack, SubmitNodeCollector out, int light) {
        void part(ModelPart bone, String name, float x, float y, float z,
                  float pitch, float yaw, float roll, float scaleX, float scaleYZ) {
            var mesh = baseItem.getDefaultInstance();
            mesh.set(DataComponents.ITEM_MODEL, Identifier.fromNamespaceAndPath("myriad", prefix + name));
            stack.pushPose();
            try {
                bone.translateAndRotate(stack);
                stack.translate(x / 16f, y / 16f, z / 16f);
                stack.mulPose(new Matrix4f()
                        .rotateY(yaw)
                        .rotateZ(roll)
                        .rotateX(pitch)
                        .scale(scaleX, -scaleYZ, -scaleYZ));
                ClientItemRenderer.submit(null, mesh, ItemDisplayContext.NONE, stack, out, light);
            } finally {
                stack.popPose();
            }
        }
    }
}
