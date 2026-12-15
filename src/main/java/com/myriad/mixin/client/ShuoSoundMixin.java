package com.myriad.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.myriad.client.state.ClientPreferences.Option;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Adjust only the wielder's own entity-bound cues. Other clients retain the server mix. */
@Mixin(ClientPacketListener.class)
public abstract class ShuoSoundMixin {
    @ModifyExpressionValue(method="handleSoundEntityEvent", at=@At(value="INVOKE",
            target="Lnet/minecraft/network/protocol/game/ClientboundSoundEntityPacket;getVolume()F"))
    private float myriad$ownCue(float volume, ClientboundSoundEntityPacket packet) {
        var player=Minecraft.getInstance().player;
        if(player==null || player.getId()!=packet.getId())return volume;
        var key=packet.getSound().unwrapKey();
        if(key.isEmpty() || !key.get().identifier().toString().startsWith("myriad:shuo_"))return volume;
        return volume*Option.OWN_SKILLS.value()/100f;
    }
}
