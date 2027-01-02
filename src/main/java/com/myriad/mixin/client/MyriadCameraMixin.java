package com.myriad.mixin.client;

import com.myriad.MyriadClient;
import com.myriad.client.state.MatchScene;
import com.myriad.client.state.RemotePilot;
import com.myriad.client.state.HanzeFrostView;
import com.myriad.client.state.ZhoutianChannelView;
import com.myriad.client.platform.CameraAngles;
import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Camera.class)
public abstract class MyriadCameraMixin {
    @Shadow protected abstract void setPosition(net.minecraft.world.phys.Vec3 position);

    @Shadow protected abstract void setRotation(float yaw, float pitch);
    @Shadow private boolean detached;

    @Shadow protected abstract void move(float forwards, float up, float right);
    @Shadow private float getMaxZoom(float distance) { throw new AssertionError(); }

    // Set roll before vanilla computes all three basis vectors, the cull matrix and the view.
    @ModifyArgs(method="setRotation", at=@At(value="INVOKE",
            target="Lorg/joml/Quaternionf;rotationYXZ(FFF)Lorg/joml/Quaternionf;"))
    private void myriad$localUp(Args args,float yaw,float pitch) {
        args.set(2,com.myriad.client.render.InversionView.update(yaw,pitch));
    }

    @Inject(method="alignWithEntity", at=@At("HEAD"), cancellable=true)
    private void myriad$remoteCamera(float partial, CallbackInfo ci) {
        if (!RemotePilot.active()) return;
        var mc = net.minecraft.client.Minecraft.getInstance();
        var type = mc.options.getCameraType();
        setPosition(RemotePilot.position(partial));
        float yaw = RemotePilot.yaw(), pitch = RemotePilot.pitch();
        if (type.isFirstPerson()) {
            setRotation(yaw, pitch);
        } else if (type.isMirrored()) {
            setRotation(yaw + 180, -pitch);
            move(-getMaxZoom(4), 0, 0);
        } else {
            // Orbit above the barrel so it cannot cover the reticle. Clip along the elevated ray,
            // then angle back toward the firing line at typical engagement range.
            float lift = Math.min(16, 90 - pitch);
            setRotation(yaw, pitch + lift);
            float distance = getMaxZoom(4);
            move(-distance, 0, 0);
            double angle = Math.toRadians(lift);
            setRotation(yaw, pitch + (float) Math.toDegrees(Math.atan2(distance * Math.sin(angle),
                    16 + distance * Math.cos(angle))));
        }
        // A fortress core can be inside the operator. Apply the vanilla self-cull at the
        // final clipped camera point. Do not move the firing origin or change anyone else's view.
        var camera = (Camera)(Object)this;
        var body = mc.player.getBoundingBox().move(mc.player.getPosition(partial).subtract(mc.player.position()));
        detached = com.myriad.character.skills.qinuo.OrbitPose.renderOperator(body,camera.position());
        ci.cancel();
    }

    @Inject(method="alignWithEntity",at=@At("TAIL"))
    private void myriad$orbitView(float partial,CallbackInfo ci) {
        if (MatchScene.cinematic()) {
            var camera = (Camera) (Object) this;
            var shot = MatchScene.camera(partial, camera.position(), camera.yRot(), camera.xRot());
            if (shot != null) {
                detached = shot.blend() > .08f;
                setPosition(shot.eye());
                setRotation(shot.yaw(), shot.pitch());
            }
        }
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
