package com.myriad.mixin.client;

import com.myriad.MyriadClient;
import com.myriad.client.input.TacticalMapInput;
import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.client.platform.KeyInput;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardHandler.class)
public abstract class MyriadKeyboardMixin {
    @Inject(method="charTyped",at=@At("HEAD"),cancellable=true)
    private void myriad$wakeText(CallbackInfo ci) {
        if (com.myriad.client.gui.lobby.RoomClient.swallowText()) ci.cancel();
    }
    @Inject(method="keyPress",at=@At("HEAD"),cancellable=true)
    private void myriad$cancelRadialWheelOnEscape(long window,int action,KeyEvent event,CallbackInfo ci) {
        if (window==Minecraft.getInstance().getWindow().handle()
                && com.myriad.client.gui.lobby.RoomClient.input(event.key(),action)) { ci.cancel(); return; }
        if (window == Minecraft.getInstance().getWindow().handle()
                && com.myriad.client.gui.choice.HubBinding.intercept(new KeyInput(action, event))) {
            ci.cancel();
            return;
        }
        if (window == Minecraft.getInstance().getWindow().handle()
                && com.myriad.client.gui.lobby.RoomClient.shortcut(new KeyInput(action, event))) {
            ci.cancel();
            return;
        }
        if (window == Minecraft.getInstance().getWindow().handle()
                && action == com.mojang.blaze3d.platform.InputConstants.PRESS
                && Minecraft.getInstance().gui.overlay() instanceof net.minecraft.client.gui.screens.LoadingOverlay) {
            com.myriad.client.gui.astral.Opening.skipLoading();
        }
        if (window == Minecraft.getInstance().getWindow().handle()
                && TacticalMapInput.handle(InputConstants.getKey(event), action)) {
            ci.cancel();
            return;
        }
        if (window == Minecraft.getInstance().getWindow().handle()
                && action == com.mojang.blaze3d.platform.InputConstants.PRESS
                && event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE
                && (com.myriad.client.gui.lobby.TwinWheel.isOpen()
                || com.myriad.client.gui.lobby.TacticalSupplyWheel.isOpen()
                || com.myriad.client.gui.lobby.TeamSignalWheel.isOpen())) {
            com.myriad.client.state.TwinClient.cancel();
            com.myriad.client.gui.lobby.TacticalSupplyWheel.cancel();
            com.myriad.client.gui.lobby.TeamSignalWheel.cancel();
            ci.cancel();
        }
    }

    @Inject(method="keyPress",at=@At("TAIL"))
    private void myriad$skillKeys(long window,int action,KeyEvent event,CallbackInfo ci) {
        if(window==Minecraft.getInstance().getWindow().handle()) MyriadClient.onKeyInput(new KeyInput(action,event));
    }
}
