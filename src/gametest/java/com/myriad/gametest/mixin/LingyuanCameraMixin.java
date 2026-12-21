package com.myriad.gametest.mixin;

import com.myriad.client.TrainingCamera;
import net.minecraft.client.Camera;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Keep the real local player as camera entity. Only the opt-in test shot moves. */
@Mixin(Camera.class)
abstract class LingyuanCameraMixin {
    @Shadow protected abstract void setPosition(Vec3 position);
    @Shadow protected abstract void setRotation(float yaw,float pitch);

    @Inject(method="alignWithEntity",at=@At("RETURN"))
    private void myriadTest$frameTrainingCast(float partial,CallbackInfo ci){
        var shot=TrainingCamera.view;
        if(shot!=null){
            setRotation(shot.yaw(),shot.pitch());
            setPosition(shot.eye());
        }
    }
}
