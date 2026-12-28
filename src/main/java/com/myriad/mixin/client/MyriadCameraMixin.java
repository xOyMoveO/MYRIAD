package com.myriad.mixin.client;

import com.myriad.MyriadClient;
import com.myriad.client.state.MatchScene;
import com.myriad.client.state.HanzeFrostView;
import com.myriad.client.state.ZhoutianChannelView;
import com.myriad.client.platform.CameraAngles;
import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Camera.class)
public abstract class MyriadCameraMixin {
    @org.spongepowered.asm.mixin.Shadow protected abstract void setPosition(net.minecraft.world.phys.Vec3 position);

    @org.spongepowered.asm.mixin.Shadow protected abstract void setRotation(float yaw, float pitch);
    @org.spongepowered.asm.mixin.Shadow private boolean detached;

    @Inject(method="alignWithEntity",at=@At("TAIL"))
    private void myriad$orbitView(float partial,org.spongepowered.asm.mixin.injection.callback.CallbackInfo ci) {
        if (MatchScene.cinematic()) {
            var camera = (Camera) (Object) this;
            var shot = MatchScene.camera(partial, camera.position(), camera.yRot(), camera.xRot());
            if (shot != null) {
                detached = shot.blend() > .08f;
                setPosition(shot.eye());
                setRotation(shot.yaw(), shot.pitch());
            }
            return;
        }
        var eye=com.myriad.client.state.QinuoClient.eye();
        if (eye!=null) setPosition(eye);
    }

    // Pull back before the vanilla terrain clip, so a wall still stops the camera.
    @org.spongepowered.asm.mixin.injection.ModifyArg(method="alignWithEntity", at=@At(value="INVOKE",
            target="Lnet/minecraft/client/Camera;getMaxZoom(F)F"), index=0)
    private float myriad$armorDistance(float distance) {
        var mc = net.minecraft.client.Minecraft.getInstance();
        if (MatchScene.cinematic() || mc.player == null || mc.getCameraEntity() != mc.player) return distance;
        float scale = com.myriad.client.state.QinuoClient.scale(mc.player, mc.getDeltaTracker().getGameTimeDeltaPartialTick(false));
        return distance * (1 + .58f * (scale-1));
    }

    @ModifyArgs(method="alignWithEntity",at=@At(value="INVOKE",target="Lnet/minecraft/client/Camera;setRotation(FF)V"))
    private void myriad$channelCamera(Args args) {
        CameraAngles event=new CameraAngles(args.get(0),args.get(1));
        ZhoutianChannelView.onCamera(event);
        HanzeFrostView.onCamera(event);
        args.set(0,event.getYaw());args.set(1,event.getPitch());
    }
    @Inject(method="calculateFov",at=@At("RETURN"),cancellable=true)
    private void myriad$dashFov(float partial,CallbackInfoReturnable<Float> cir) {
        cir.setReturnValue(MatchScene.fov(MyriadClient.computeFov(cir.getReturnValue())));
    }
}
