package com.myriad.mixin.client;

import com.myriad.client.gui.astral.AstralButton;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.SpriteIconButton;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Only opted-in actions change appearance. FriendsButton draws its badge after the centered icon. */
@Mixin({Button.Plain.class, SpriteIconButton.CenteredIcon.class})
abstract class AstralButtonMixin implements AstralButton.NativeStyle {
    @Unique private boolean myriad$styled;
    @Unique private String myriad$icon;

    @Override public void myriad$useAstralStyle(String icon) {
        myriad$styled = true;
        myriad$icon = icon;
    }

    @Inject(method="extractContents", at=@At("HEAD"), cancellable=true)
    private void myriad$contents(GuiGraphicsExtractor g, int mx, int my, float delta, CallbackInfo ci) {
        if (!myriad$styled) return;
        var action = (Button)(Object)this;
        boolean focus = action.isFocused() && Minecraft.getInstance().getLastInputType().isKeyboard();
        if (myriad$icon == null) {
            AstralButton.drawAction(g, action, action.getY(), false, false, focus);
        } else {
            int x=action.getX(), y=action.getY(), w=action.getWidth(), h=action.getHeight();
            AstralButton.toolFrame(g,x,y,w,h,action.active,action.isHovered(),false,focus);
            AstralButton.toolIcon(g,myriad$icon,x,y,w,h,action.active);
        }
        ci.cancel();
    }
}
