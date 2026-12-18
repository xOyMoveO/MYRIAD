package com.myriad.client.firstperson.heavy;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myriad.character.skills.fenjue.FurnaceHeat;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.firstperson.AttackTrailRenderer;
import com.myriad.client.LobbyClient;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.render.EnemyHealthBars;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.client.state.ClientPreferences;
import com.myriad.network.payload.EnemyHealthPayload;
import com.myriad.registry.ModItems;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.ArmedModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/** Third-person Fenjue blade heat glow and toggleable symbolic iron-furnace cosmetics. */
public final class FlameHeldView {
    private FlameHeldView() {}

    static int remoteState(EnemyHealthPayload.Entry entry) {
        if (entry == null) return FurnaceHeat.STATE_NORMAL;
        if (entry.resource() == EnemyHealthPayload.Resource.OVERHEAT) return FurnaceHeat.STATE_OVERHEAT;
        if (entry.resource() != EnemyHealthPayload.Resource.HEAT) return FurnaceHeat.STATE_NORMAL;
        if (entry.has(EnemyHealthPayload.LOCKED_RED)) return FurnaceHeat.STATE_LOCKED_RED;
        return entry.percent() >= FurnaceHeat.RED_BLADE_THRESHOLD ? FurnaceHeat.STATE_RED_BLADE : FurnaceHeat.STATE_NORMAL;
    }

    public static boolean submit(Object parent, ArmedEntityRenderState state,
            ItemStack item, HumanoidArm arm, PoseStack stack, SubmitNodeCollector collector, int light) {
        if (arm != state.mainArm || !item.is(ModItems.LIEYANJIAN.get()) || !(state instanceof AvatarRenderState avatar)
                || avatar.isInvisible || avatar.isSpectator || !ClientDataHolder.modEnabled()) return false;
        var mc = Minecraft.getInstance();
        if (mc.level == null || !(mc.level.getEntity(avatar.id) instanceof AbstractClientPlayer actor)
                || !actor.isAlive()) return false;
        if (actor != mc.player && !FogOfWarClient.shouldRenderPlayer(avatar.id)) return false;

        int heat = actor == mc.player ? ClientDataHolder.syncedCounter(FurnaceHeat.STATE_KEY)
                : remoteState(EnemyHealthBars.visible(actor));

        double distance = mc.player == null ? 0.0 : mc.player.distanceTo(actor);
        if (parent instanceof PlayerModel playerModel && distance <= 32.0
                && ClientPreferences.Option.FENJUE_COSMETICS.on()) {
            submitCosmetics(playerModel, avatar, actor, heat, stack, collector, light);
        }

        if (heat == FurnaceHeat.STATE_NORMAL || !(parent instanceof ArmedModel<?> armedModel)) return false;

        // Same third-person grip as lieyanjian.json, shared by the item and its luminous edge.
        int sign = arm == HumanoidArm.RIGHT ? 1 : -1;
        stack.pushPose();
        try {
            @SuppressWarnings("unchecked")
            var model = (ArmedModel<ArmedEntityRenderState>) armedModel;
            model.translateToHand(state, arm, stack);
            stack.rotate(Axis.XP.rotationDegrees(-90));
            stack.rotate(Axis.YP.rotationDegrees(180));
            stack.translate(sign / 16f, 2f / 16, -10f / 16);
            var grip = new Matrix4f().translate(0, -1.327f / 16, 1.439f / 16)
                    .rotateX((float) Math.toRadians(-10)).rotateY((float) Math.toRadians(90));
            stack.mulPose(grip);
            ClientItemRenderer.submit(actor, item, ItemDisplayContext.NONE, stack, collector, light);
            AttackTrailRenderer.submit(stack, collector, FlameDaoHeat.mesh(new Matrix4f(), heat, state.ageInTicks));
        } finally {
            stack.popPose();
        }
        return true;
    }

    private static void submitCosmetics(
            PlayerModel model, AvatarRenderState avatar, AbstractClientPlayer actor, int heat,
            PoseStack stack, SubmitNodeCollector out, int light) {
        var kit = new GarbKit(actor, stack, out, light);
        boolean slim = actor.getSkin().model() == PlayerModelType.SLIM;
        boolean hasHelmet = !actor.getItemBySlot(EquipmentSlot.HEAD).isEmpty();
        boolean reduced = LobbyClient.reducedMotion();

        if (!hasHelmet) {
            kit.part(model.head, "crown", 0f, -6.25f, 0f, 0f, 0f, 1f);
        }

        kit.part(model.body, "furnace", 0f, 4.0f, 2.25f, 0f, 0f, 1f);
        if (heat != FurnaceHeat.STATE_NORMAL) {
            submitFurnaceGlow(model.body, heat, avatar.ageInTicks, reduced, stack, out);
        }

        float motion = reduced ? 0f : Math.clamp(avatar.walkAnimationSpeed, 0f, 1f);
        float cloakPitch = 0.08f + 0.44f * motion
                + (reduced ? 0f : 0.035f * (float) Math.sin(avatar.ageInTicks * 0.16f));
        float cloakRoll = reduced ? 0f : 0.04f * motion * (float) Math.sin(avatar.ageInTicks * 0.24f);
        kit.part(model.body, "cloak", 0f, 6.75f, 2.625f, cloakPitch, cloakRoll, 1f);

        float armOffset = slim ? 0.5f : 1.0f;
        float armWidth = slim ? 0.80f : 1.0f;
        kit.part(model.leftArm, "shoulder_l", armOffset, 1.0f, 0f, 0f, 0f, armWidth);
        kit.part(model.rightArm, "shoulder_r", -armOffset, 1.0f, 0f, 0f, 0f, armWidth);
    }

    private static void submitFurnaceGlow(
            ModelPart body, int heat, float ageTicks, boolean reduced,
            PoseStack stack, SubmitNodeCollector out) {
        var quads = FlameDaoHeat.furnaceGlowQuads(heat, ageTicks, reduced);
        if (quads.isEmpty()) return;
        stack.pushPose();
        try {
            body.translateAndRotate(stack);
            AttackTrailRenderer.submit(stack, out, quads);
        } finally {
            stack.popPose();
        }
    }

    private record GarbKit(AbstractClientPlayer p, PoseStack stack, SubmitNodeCollector out, int light) {
        void part(ModelPart bone, String name, float x, float y, float z, float pitch, float roll, float width) {
            var mesh = ModItems.LIEYANJIAN.get().getDefaultInstance();
            mesh.set(DataComponents.ITEM_MODEL, Identifier.fromNamespaceAndPath("myriad", "fenjue_garb_" + name));
            stack.pushPose();
            try {
                bone.translateAndRotate(stack);
                stack.translate(x / 16f, y / 16f, z / 16f);
                stack.mulPose(new Matrix4f().rotateZ(roll).rotateX(pitch).scale(width, -1f, -1f));
                ClientItemRenderer.submit(p, mesh, ItemDisplayContext.NONE, stack, out, light);
            } finally {
                stack.popPose();
            }
        }
    }
}
