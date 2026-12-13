package com.myriad.client.firstperson.heavy;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.client.ClientDataHolder;
import com.myriad.client.platform.ClientItemRenderer;
import com.myriad.client.render.FogOfWarClient;
import com.myriad.registry.ModItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.ArmedModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.WeakHashMap;

/** Follow the skin model's own hand transforms, including slim-arm offsets. */
public final class RivetHeldView {
    private static final class Beat {
        float previous, lastStart = -100;
        int cut;
        float salutingUntil;
        float equipAt;
        boolean victory;
        Beat(LivingEntity actor) { equipAt=actor.tickCount; }
    }

    public static void salute(java.util.UUID killer) {
        var level = Minecraft.getInstance().level;
        if (level==null) return;
        var actor = level.getPlayerByUUID(killer);
        if (actor!=null && actor.getMainHandItem().is(ModItems.RIVET_HAMMER.get()))
            beats.computeIfAbsent(actor,Beat::new).salutingUntil = actor.tickCount+24;
    }
    private static final WeakHashMap<LivingEntity,Beat> beats = new WeakHashMap<>();

    public static void pose(HumanoidModel<?> model, HumanoidRenderState state, LivingEntity actor) {
        var beat = beats.computeIfAbsent(actor, Beat::new);
        float t = state.swingAnimation;
        if (t>0 && (beat.previous==0 || t<beat.previous-.5f)) {
            beat.salutingUntil = 0;
            beat.equipAt = -100;
            beat.cut = state.ageInTicks-beat.lastStart>Math.max(20,actor instanceof net.minecraft.world.entity.player.Player p
                    ? p.getCurrentItemAttackStrengthDelay()+12 : 32) ? 0 : (beat.cut+1)%3;
            beat.lastStart = state.ageInTicks;
        }
        beat.previous = t;
        float wave = (float)Math.sin(t*Math.PI);
        float arc = (float)Math.sin(2*t*Math.PI);
        float sweep = beat.cut==2 ? 0 : (beat.cut==0 ? 1 : -1)*arc;
        float lift = beat.cut==2 ? wave+.75f*arc : .4f*wave;
        var result = com.myriad.client.state.MatchResultsStore.latest();
        if (result == null) beat.victory = false;
        else if (!beat.victory && !result.winner().isEmpty() && result.entries().stream().anyMatch(e ->
                e.name().equals(actor.getName().getString()) && e.faction().equals(result.winner()) && e.character().equals("rivet"))) {
            beat.victory = true;
            beat.salutingUntil = actor.tickCount+60;
        }
        if (t==0) {
            float duration = beat.victory ? 60 : 24;
            float remaining = Math.clamp((beat.salutingUntil-state.ageInTicks)/duration,0,1);
            float equip = Math.clamp((state.ageInTicks-beat.equipAt)/28,0,1);
            lift += (beat.victory ? 1.65f : .95f)*(float)Math.sin(Math.PI*remaining);
            lift += .68f*(float)Math.sin(Math.PI*equip);
            if (ClientDataHolder.pickActive()) lift += .4f+.15f*(float)Math.sin(state.ageInTicks*.15);
        }
        float rest = actor.isSprinting() ? -.68f : -.96f+.035f*(float)Math.sin(state.ageInTicks*.12);
        boolean left = state.mainArm==HumanoidArm.LEFT;
        var main = left ? model.leftArm : model.rightArm;
        var other = left ? model.rightArm : model.leftArm;
        float sign = left ? -1 : 1;
        main.xRot = rest-lift;
        main.yRot = sign*(-.18f+.8f*sweep);
        main.zRot = -.09f*sign;
        if (actor.getOffhandItem().isEmpty()) {
            other.xRot = rest-.35f-lift;
            other.yRot = sign*(.27f+.8f*sweep);
            other.zRot = .1f*sign;
        }
    }

    private static Vector3f palm(ArmedModel<ArmedEntityRenderState> model, ArmedEntityRenderState state, HumanoidArm arm) {
        var local = new PoseStack();
        model.translateToHand(state,arm,local);
        return local.last().pose().transformPosition(new Vector3f(arm==HumanoidArm.RIGHT?-.0625f:.0625f,.625f,0));
    }

    private static ItemStack part(ItemStack item, String name) {
        var copy = new ItemStack(item.getItem());
        copy.set(DataComponents.ITEM_MODEL, Identifier.parse("myriad:rivet_"+name));
        return copy;
    }

    public static boolean held(ArmedModel<ArmedEntityRenderState> model, ArmedEntityRenderState state,
            ItemStack item, HumanoidArm arm, PoseStack stack, SubmitNodeCollector collector, int light) {
        var mc = Minecraft.getInstance();
        if (mc.level==null || mc.player==null || !ClientDataHolder.modEnabled() || arm!=state.mainArm
                || !item.is(ModItems.RIVET_HAMMER.get()) || !(state instanceof AvatarRenderState avatar)
                || !(mc.level.getEntity(avatar.id) instanceof LivingEntity actor)) return false;
        if (state.isInvisible || avatar.isSpectator || actor!=mc.player && !FogOfWarClient.shouldRenderPlayer(avatar.id)) return true;
        double distance = mc.player.distanceToSqr(actor);
        if (model instanceof HumanoidModel<?> human) {
            stack.pushPose();
            try {
                human.body.translateAndRotate(stack);
                stack.translate(0,.08f,.15f);
                stack.scale(-1,-1,1);
                stack.translate(.5f,.5f,.5f);
                ClientItemRenderer.submit(actor,part(item,"pack"),ItemDisplayContext.NONE,stack,collector,light);
            } finally { stack.popPose(); }
        }
        if (!actor.getOffhandItem().isEmpty()) return false;
        var grip = palm(model,state,arm);
        var axis = palm(model,state,arm.getOpposite()).sub(grip);
        if (axis.lengthSquared()<.001f) return false;
        var y = axis.normalize();
        var z = new Vector3f(0,0,1).cross(y);
        if (z.lengthSquared()<.001f) z.set(1,0,0).cross(y);
        z.normalize();
        var x = new Vector3f(y).cross(z);
        var basis = new Matrix4f().setColumn(0,new org.joml.Vector4f(x,0))
                .setColumn(1,new org.joml.Vector4f(y,0)).setColumn(2,new org.joml.Vector4f(z,0))
                .setTranslation(grip).scale(.88f).translate(.5f,.5f-5.5f/16,.5f);
        stack.pushPose();
        try {
            stack.mulPose(basis);
            ClientItemRenderer.submit(actor,distance>144 ? part(item,"hammer_lod") : item,
                    ItemDisplayContext.NONE,stack,collector,light);
        } finally { stack.popPose(); }
        return true;
    }
}
