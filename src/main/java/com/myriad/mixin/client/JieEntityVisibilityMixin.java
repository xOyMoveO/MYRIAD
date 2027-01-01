package com.myriad.mixin.client;

import com.myriad.client.state.JieHearing;
import com.myriad.client.render.FogOfWarClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(EntityRenderDispatcher.class)
abstract class JieEntityVisibilityMixin {
    @Inject(method="shouldRender", at=@At("HEAD"), cancellable=true)
    private void myriad$hideOtherLayer(Entity entity, Frustum frustum, double x, double y, double z,
            float partialTick, CallbackInfoReturnable<Boolean> cir) {
        if (com.myriad.client.firstperson.ranged.KehengRapierPoseTracker.vanished(entity)) {
            cir.setReturnValue(false);
            return;
        }
        if (entity == Minecraft.getInstance().player) return;
        if (JieHearing.active() || (com.myriad.client.ClientDataHolder.buffTicks("jie_duel") > 0
                && !(entity instanceof net.minecraft.world.entity.player.Player))
                || FogOfWarClient.hiddenActor(entity)
                || entity instanceof net.minecraft.world.entity.Display.ItemDisplay shell && FogOfWarClient.hiddenShell(shell))
            cir.setReturnValue(false);
    }
}
