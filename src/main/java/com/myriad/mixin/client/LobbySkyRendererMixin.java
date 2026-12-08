package com.myriad.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.myriad.client.render.LobbyNebulaSky;
import com.myriad.client.LobbyVisuals;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SkyRenderer;
import net.minecraft.client.renderer.state.level.SkyRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Replaces the End skybox pass with MYRIAD's deep-space nebula dome & cosmic stars ONLY in myriad:lobby. */
@Mixin(SkyRenderer.class)
public abstract class LobbySkyRendererMixin {
    @Shadow
    protected abstract void renderStars(RenderPass renderPass, float brightness, PoseStack poseStack);

    @Inject(method = "<init>", at = @At("TAIL"))
    private void myriad$preloadLobbyNebulaSky(CallbackInfo ci) {
        LobbyNebulaSky.preload();
    }

    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void myriad$captureLobbySkyState(ClientLevel level, float partialTick, Camera camera,
            SkyRenderState state, CallbackInfo ci) {
        if (LobbyVisuals.isInLobby(level)) {
            LobbyNebulaSky.preload();
            LobbyVisuals.setLastSkyPartialTick(partialTick);
            state.endFlashIntensity = 0.0F;
        }
    }

    @Inject(method = "renderEndSky", at = @At("HEAD"), cancellable = true)
    private void myriad$renderLobbyNebulaSky(RenderPass renderPass, CallbackInfo ci) {
        if (!LobbyVisuals.isInLobby()) {
            return;
        }
        float pt = LobbyVisuals.lastSkyPartialTick();
        LobbyNebulaSky.render(renderPass, pt);
        PoseStack starPose = new PoseStack();
        starPose.rotate(Axis.YP, LobbyVisuals.nebulaDriftRadians(pt) * 1.35F);
        starPose.rotate(Axis.XP, 0.35F);
        this.renderStars(renderPass, 0.95F, starPose);
        ci.cancel();
    }

    @Inject(method = "close", at = @At("TAIL"))
    private void myriad$closeLobbyNebulaSky(CallbackInfo ci) {
        LobbyNebulaSky.close();
    }
}
