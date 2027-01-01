package com.myriad.mixin.client;

import com.myriad.client.ClientDataHolder;
import com.myriad.client.LobbyClient;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The renderer rebuilds this list on each update. No global shader or camera state survives exit. */
@Mixin(GameRenderer.class)
abstract class KehengTimeViewMixin {
    @Inject(method="update",at=@At("TAIL"))
    private void myriad$timeView(DeltaTracker delta,CallbackInfo ci){
        var mc=Minecraft.getInstance();
        if (mc.level!=null && mc.player!=null && mc.player.isAlive() && !mc.player.isSpectator()
                && mc.getCameraEntity()==mc.player && ClientDataHolder.modEnabled() && !LobbyClient.reducedMotion()
                && "keheng".equals(ClientDataHolder.characterId()) && ClientDataHolder.buffTicks("g1_keheng_field")>0) {
            ((GameRenderer)(Object)this).getRequestedPostEffects().add(Identifier.parse("myriad:independent_time"));
        }
    }
}
