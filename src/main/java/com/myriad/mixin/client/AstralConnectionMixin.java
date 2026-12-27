package com.myriad.mixin.client;

import com.myriad.client.gui.astral.ReturnTargets;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.TransferState;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ConnectScreen.class)
abstract class AstralConnectionMixin {
    @Inject(method="startConnecting",at=@At("HEAD"))
    private static void myriad$attempt(Screen parent,Minecraft mc,ServerAddress address,ServerData data,
                                       boolean quick,TransferState transfer,CallbackInfo ci) {
        ReturnTargets.attempt(parent,quick || transfer!=null?null:data);
    }
}
