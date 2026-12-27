package com.myriad.mixin.client;

import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.astral.AstralButton;
import com.myriad.client.gui.astral.ReturnTargets;
import com.myriad.client.state.ClientPreferences.Option;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(DisconnectedScreen.class)
abstract class AstralRetryMixin extends Screen {
    @Shadow @Final private Screen parent;
    protected AstralRetryMixin(Component title) { super(title); }
    @Inject(method="init",at=@At("TAIL"))
    private void myriad$retry(CallbackInfo ci) {
        if(!Astral.title() || !Option.UI_LISTS.on() || !ReturnTargets.canRetry(parent)) return;
        addRenderableWidget(new AstralButton(6,6,76,18,Astral.text("retry"),true,()->ReturnTargets.retry(parent)));
    }
}
