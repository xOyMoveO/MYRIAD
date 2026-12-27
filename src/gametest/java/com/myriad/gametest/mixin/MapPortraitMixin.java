package com.myriad.gametest.mixin;

import com.myriad.character.CharacterType;
import com.myriad.client.MapMotionCapture;
import com.myriad.client.overlay.CharacterPortrait;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(CharacterPortrait.class)
abstract class MapPortraitMixin {
    @Inject(method = "draw", at = @At("HEAD"))
    private static void myriadTest$pin(GuiGraphicsExtractor g, CharacterType role, int x, int y, int size, float alpha,
            CallbackInfoReturnable<Boolean> ci) {
        if (MapMotionCapture.ENABLED) MapMotionCapture.pin(g, role, x+size*.5f, y+size*.5f);
    }
}
