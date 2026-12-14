package com.myriad.mixin.client;

import com.myriad.client.render.TrainingDummyRenderState;
import com.myriad.client.render.TrainingDummyRenderer;
import net.minecraft.client.model.npc.VillagerModel;
import net.minecraft.client.renderer.entity.AgeableMobRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.VillagerRenderer;
import net.minecraft.client.renderer.entity.state.VillagerRenderState;
import net.minecraft.world.entity.npc.villager.Villager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Extracts custom 3D training dummy render state for JiarenManager villagers. */
@Mixin(VillagerRenderer.class)
public abstract class TrainingDummyRendererMixin
        extends AgeableMobRenderer<Villager, VillagerRenderState, VillagerModel> {
    protected TrainingDummyRendererMixin(EntityRendererProvider.Context context,
            VillagerModel adultModel, VillagerModel babyModel, float shadowRadius) {
        super(context, adultModel, babyModel, shadowRadius);
    }

    @Inject(method = "extractRenderState(Lnet/minecraft/world/entity/npc/villager/Villager;Lnet/minecraft/client/renderer/entity/state/VillagerRenderState;F)V",
            at = @At("TAIL"))
    private void myriad$extractTrainingDummy(Villager entity, VillagerRenderState state,
            float partialTick, CallbackInfo ci) {
        if (state instanceof TrainingDummyRenderState dummy) {
            TrainingDummyRenderer.extract(entity, state, dummy, this.itemModelResolver, partialTick);
        }
    }
}
