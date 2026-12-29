package com.myriad.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.myriad.MyriadClient;
import com.myriad.client.render.ClassicMonsterVisual;
import com.myriad.client.render.TrainingDummyRenderState;
import com.myriad.client.render.TrainingDummyRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntityRenderer.class)
public abstract class MyriadLivingRendererMixin<T extends LivingEntity, S extends LivingEntityRenderState>
        extends EntityRenderer<T, S> {
    protected MyriadLivingRendererMixin(EntityRendererProvider.Context context) {
        super(context);
    }

    @Inject(method="extractRenderState(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;F)V", at=@At("TAIL"))
    private void myriad$extractClassic(T entity, S state, float tick, CallbackInfo ci) {
        if (entity instanceof net.minecraft.client.player.AbstractClientPlayer player) {
            state.scale *= com.myriad.client.state.QinuoClient.scale(player, tick);
            if (com.myriad.client.render.FogOfWarClient.view().detected(player.getId())) {
                state.isInvisible = false;
                state.isInvisibleToPlayer = false;
            }
        }
        ClassicMonsterVisual.extract(entity, (ClassicMonsterVisual.Holder) state, net.minecraft.client.Minecraft.getInstance().getItemModelResolver(), tick);
    }

    @Inject(method="submit(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V",at=@At("HEAD"),cancellable=true)
    private void myriad$concealPlayer(LivingEntityRenderState state,PoseStack pose,
            SubmitNodeCollector collector,CameraRenderState camera,CallbackInfo ci) {
        if(MyriadClient.hideLiving(state)) {
            ci.cancel();
            return;
        }
        var classic = ((ClassicMonsterVisual.Holder) state).myriad$classicVisual(false);
        if (classic != null && classic.active()) {
            @SuppressWarnings("unchecked")
            S typedState = (S) state;
            super.submit(typedState, pose, collector, camera);
            classic.submit(state, pose, collector);
            ci.cancel();
            return;
        }
        if (state instanceof TrainingDummyRenderState dummy && dummy.myriad$isTrainingDummy()) {
            @SuppressWarnings("unchecked")
            S typedState = (S) state;
            super.submit(typedState, pose, collector, camera);
            TrainingDummyRenderer.submit(state, dummy, pose, collector, camera);
            ci.cancel();
        }
    }
}
