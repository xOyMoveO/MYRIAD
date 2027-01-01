package com.myriad.mixin.client;

import com.myriad.MyriadClient;
import com.myriad.client.input.ScriptedView;
import com.myriad.client.input.TacticalMapInput;
import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.client.platform.KeyInput;
import com.myriad.client.platform.MouseInput;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.util.SmoothDouble;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MouseHandler.class)
public abstract class MyriadMouseMixin {
    @Shadow private double accumulatedDX;
    @Shadow private double accumulatedDY;
    @Shadow private SmoothDouble smoothTurnX;
    @Shadow private SmoothDouble smoothTurnY;

    @org.spongepowered.asm.mixin.injection.ModifyArgs(method="turnPlayer",at=@At(value="INVOKE",
            target="Lnet/minecraft/client/player/LocalPlayer;turn(DD)V"))
    private void myriad$turnAlongSurface(org.spongepowered.asm.mixin.injection.invoke.arg.Args args) {
        float angle=com.myriad.client.render.InversionView.inputRoll();
        if (angle==0) return;
        double dx=args.get(0),dy=args.get(1);
        double c=Math.cos(angle),s=Math.sin(angle);
        args.set(0,dx*c+dy*s);
        args.set(1,dy*c-dx*s);
    }

    @Inject(method="onMove",at=@At("HEAD"),cancellable=true)
    private void myriad$wakeMouse(long handle,double x,double y,double dx,double dy,CallbackInfo ci) {
        var mc=Minecraft.getInstance();
        if (mc.getWindow()!=null && handle==mc.getWindow().handle() && !ScriptedView.locksTurn()
                && dx*dx+dy*dy>=9 && com.myriad.client.gui.lobby.RoomClient.input(0,1)) ci.cancel();
    }

    // Drain each event before the next click, even for a drag and release inside a single frame.
    @Inject(method="onMove", at=@At("RETURN"))
    private void myriad$moveMapPointer(long handle, double x, double y, double dx, double dy, CallbackInfo ci) {
        var mc = Minecraft.getInstance();
        if (mc.getWindow() == null || handle != mc.getWindow().handle()) return;
        if (!ScriptedView.locksTurn()) {
            if (mc.gui.screen() != null) return;
            if (com.myriad.client.gui.lobby.TwinWheel.move(mc, accumulatedDX, accumulatedDY)) {
                myriad$discardTurn();
                return;
            }
            if (!TacticalMapInput.isOpen()) return;
            TacticalMapInput.move(mc, accumulatedDX, accumulatedDY);
        }
        myriad$discardTurn();
    }

    private void myriad$discardTurn() {
        accumulatedDX = accumulatedDY = 0;
        smoothTurnX.reset();
        smoothTurnY.reset();
    }

    @Inject(method="turnPlayer",at=@At("HEAD"),cancellable=true)
    private void myriad$radialWheelCursor(double dt, CallbackInfo ci) {
        if (ScriptedView.locksTurn() || TacticalMapInput.isOpen() || com.myriad.client.gui.lobby.TwinWheel.isOpen()
                || com.myriad.client.gui.lobby.TacticalSupplyWheel.consumeMouseDelta(accumulatedDX, accumulatedDY)
                || com.myriad.client.gui.lobby.TeamSignalWheel.consumeMouseDelta(accumulatedDX, accumulatedDY)) {
            myriad$discardTurn();
            ci.cancel();
        }
    }
    @Inject(method="onButton",at=@At("HEAD"),cancellable=true)
    private void myriad$placementClick(long window,MouseButtonInfo button,int action,CallbackInfo ci) {
        if(window!=Minecraft.getInstance().getWindow().handle()) return;
        if (com.myriad.client.gui.lobby.RoomClient.input(-100-button.button(),action)) { ci.cancel(); return; }
        if (window == Minecraft.getInstance().getWindow().handle()
                && com.myriad.client.gui.choice.HubBinding.intercept(new KeyInput(action, button.button()))) {
            ci.cancel();
            return;
        }
        if (window == Minecraft.getInstance().getWindow().handle()
                && com.myriad.client.gui.lobby.RoomClient.shortcut(new KeyInput(action, button.button()))) {
            ci.cancel();
            return;
        }
        if (action == InputConstants.PRESS
                && Minecraft.getInstance().gui.overlay() instanceof net.minecraft.client.gui.screens.LoadingOverlay) {
            com.myriad.client.gui.astral.Opening.skipLoading(button.button());
        }
        if (TacticalMapInput.handle(InputConstants.Type.MOUSE.getOrCreate(button.button()), action)) {
            ci.cancel();
            return;
        }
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
        if (handle==mc.getWindow().handle() && com.myriad.client.gui.lobby.RoomClient.input(0,1)) { ci.cancel(); return; }
        if(handle!=0L&&handle==mc.getWindow().handle()&&mc.gui.overlay()==null&&mc.gui.screen()==null) {
            if (TacticalMapInput.isOpen()) {
                ci.cancel();
                return;
            }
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
