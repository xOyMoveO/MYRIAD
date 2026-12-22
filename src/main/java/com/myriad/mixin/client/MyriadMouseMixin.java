package com.myriad.mixin.client;

import com.myriad.MyriadClient;
import com.myriad.client.platform.KeyInput;
import com.myriad.client.platform.MouseInput;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.input.MouseButtonInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MouseHandler.class)
public abstract class MyriadMouseMixin {
    @Inject(method="onButton",at=@At("HEAD"),cancellable=true)
    private void myriad$placementClick(long window,MouseButtonInfo button,int action,CallbackInfo ci) {
        if(window!=Minecraft.getInstance().getWindow().handle()) return;
        MouseInput event=new MouseInput(button.button(),action);
        MyriadClient.onMouseButton(event);
        if(event.isCanceled())ci.cancel();
    }
    @Inject(method="onButton",at=@At("TAIL"))
    private void myriad$mouseBoundSkill(long window,MouseButtonInfo button,int action,CallbackInfo ci) {
        if(window==Minecraft.getInstance().getWindow().handle()) MyriadClient.onKeyInput(new KeyInput(action,button.button()));
    }
    @Inject(method="onScroll",at=@At("HEAD"),cancellable=true)
    private void myriad$rivetPreviewScroll(long handle,double xoffset,double yoffset,CallbackInfo ci) {
        Minecraft mc=Minecraft.getInstance();
        if(handle!=0L&&handle==mc.getWindow().handle()&&mc.gui.overlay()==null&&mc.gui.screen()==null) {
            double delta=yoffset!=0.0?yoffset:-xoffset;
            if(com.myriad.client.input.RivetInput.onScroll(mc,delta)) {
                ci.cancel();
                return;
            }
            if(com.myriad.client.state.TacticalBeltClient.locksHotbar()) {
                ci.cancel();
            }
        }
    }
}
