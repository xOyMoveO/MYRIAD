package com.myriad.mixin.client;

import com.myriad.MyriadClient;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.scores.PlayerTeam;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EntityRenderer.class)
public abstract class MyriadNameTagMixin {
    @Inject(method="extractNameTags(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/client/renderer/entity/state/EntityRenderState;FDD)V",at=@At("HEAD"),cancellable=true)
    private void myriad$respectSight(Entity entity,EntityRenderState state,float partial,double nameRange,double scoreRange,CallbackInfo ci) {
        if(MyriadClient.hideNameTag(entity)){
            state.nameTag=null;state.scoreText=null;state.nameTagAttachment=null;ci.cancel();
        }
    }

    @Inject(method="extractNameTags(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/client/renderer/entity/state/EntityRenderState;FDD)V",at=@At("TAIL"))
    private void myriad$aiDisplayName(Entity entity,EntityRenderState state,float partial,double nameRange,double scoreRange,CallbackInfo ci) {
        if (state.nameTag != null && entity instanceof Player player) {
            var resolved = MyriadClient.playerCustomDisplayName(player);
            if (resolved != null) {
                state.nameTag = PlayerTeam.formatNameForTeam(player.getTeam(), resolved);
            }
        }
    }
}
