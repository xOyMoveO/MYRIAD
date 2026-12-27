package com.myriad.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.astral.AstralButton;
import com.myriad.client.gui.astral.ReturnTargets;
import com.myriad.client.state.ClientPreferences.Option;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.CommonComponents;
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
    @ModifyExpressionValue(method="init",at=@At(value="INVOKE",
            target="Lnet/minecraft/client/gui/components/Button$Builder;build()Lnet/minecraft/client/gui/components/Button;"))
    private Button myriad$cancelButton(Button button) {
        return Astral.enabled() && Option.UI_LOADING.on() && CommonComponents.GUI_CANCEL.equals(button.getMessage())
                ? AstralButton.wrap(button) : button;
    }

    @Inject(method="startConnecting",at=@At("HEAD"))
    private static void myriad$attempt(Screen parent,Minecraft mc,ServerAddress address,ServerData data,
                                       boolean quick,TransferState transfer,CallbackInfo ci) {
        ReturnTargets.attempt(parent,quick || transfer!=null?null:data);
    }
}
