package com.myriad.mixin.common;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.serialization.Codec;
import com.myriad.network.ServerPresence;
import net.minecraft.network.protocol.status.ClientboundStatusResponsePacket;
import net.minecraft.network.protocol.status.ServerStatus;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ClientboundStatusResponsePacket.class)
abstract class StatusResponseMixin {
    @ModifyExpressionValue(method = "<clinit>", at = @At(value = "FIELD",
            target = "Lnet/minecraft/network/protocol/status/ServerStatus;CODEC:Lcom/mojang/serialization/Codec;"))
    private static Codec<ServerStatus> myriad$extendStatus(Codec<ServerStatus> codec) {
        return codec.mapResult(new ServerPresence.Extension());
    }
}
