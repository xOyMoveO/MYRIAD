package com.myriad.client.firstperson.heavy;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.myriad.character.skills.fenjue.FurnaceHeat;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.firstperson.AttackTrailRenderer;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.render.EnemyHealthBars;
import com.myriad.network.payload.EnemyHealthPayload;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.ArmedModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;

/** Only public, visible overhead samples may light another player's blade. */
public final class FlameHeldView {
    private FlameHeldView() {}

    static int remoteState(EnemyHealthPayload.Entry entry) {
        if (entry == null) return FurnaceHeat.STATE_NORMAL;
        if (entry.resource() == EnemyHealthPayload.Resource.OVERHEAT) return FurnaceHeat.STATE_OVERHEAT;
        if (entry.resource() != EnemyHealthPayload.Resource.HEAT) return FurnaceHeat.STATE_NORMAL;
        if (entry.has(EnemyHealthPayload.LOCKED_RED)) return FurnaceHeat.STATE_LOCKED_RED;
        return entry.percent() >= FurnaceHeat.RED_BLADE_THRESHOLD ? FurnaceHeat.STATE_RED_BLADE : FurnaceHeat.STATE_NORMAL;
    }

    public static boolean submit(ArmedModel<ArmedEntityRenderState> model, ArmedEntityRenderState state,
            ItemStack item, HumanoidArm arm, PoseStack stack, SubmitNodeCollector collector, int light) {
        if (arm != state.mainArm || !item.is(ModItems.LIEYANJIAN.get()) || !(state instanceof AvatarRenderState avatar)
                || avatar.isInvisible || avatar.isSpectator || !ClientDataHolder.modEnabled()) return false;
        var mc = Minecraft.getInstance();
        if (mc.level == null || !(mc.level.getEntity(avatar.id) instanceof AbstractClientPlayer actor)
                || !actor.isAlive()) return false;
        int heat = actor == mc.player ? ClientDataHolder.syncedCounter(FurnaceHeat.STATE_KEY)
                : remoteState(EnemyHealthBars.visible(actor));
        if (heat == FurnaceHeat.STATE_NORMAL) return false;

        // Same third-person grip as lieyanjian.json, shared by the item and its luminous edge.
        int sign = arm == HumanoidArm.RIGHT ? 1 : -1;
        stack.pushPose();
        try {
            model.translateToHand(state, arm, stack);
            stack.rotate(Axis.XP.rotationDegrees(-90));
            stack.rotate(Axis.YP.rotationDegrees(180));
            stack.translate(sign / 16f, 2f / 16, -10f / 16);
            var grip = new Matrix4f().translate(0, -1.327f / 16, 1.439f / 16)
                    .rotateX((float)Math.toRadians(-10)).rotateY((float)Math.toRadians(90));
            stack.mulPose(grip);
            ClientItemRenderer.submit(actor, item, ItemDisplayContext.NONE, stack, collector, light);
            AttackTrailRenderer.submit(stack, collector, FlameDaoHeat.mesh(new Matrix4f(), heat, state.ageInTicks));
        } finally {
            stack.popPose();
        }
        return true;
    }
}
