package com.myriad.mixin.client;

import com.myriad.client.gui.astral.AstralButton;
import com.myriad.client.gui.astral.ScreenDecorations;
import com.myriad.client.gui.lobby.LobbyTheme;
import com.myriad.client.gui.lobby.MenuMotion;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.SpriteIconButton;
import net.minecraft.network.chat.CommonComponents;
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
    @Unique private float myriad$hover;
    @Unique private long myriad$lastMs;

    @Override public void myriad$useAstralStyle(String icon) {
        myriad$styled = true;
        myriad$icon = icon;
    }

    @Inject(method="extractContents", at=@At("HEAD"), cancellable=true)
    private void myriad$contents(GuiGraphicsExtractor g, int mx, int my, float delta, CallbackInfo ci) {
        var action = (Button)(Object)this;
        boolean inSettings = !myriad$styled && action instanceof Button.Plain
                && ScreenDecorations.isSettingsScreen(Minecraft.getInstance().gui.screen());
        if (!myriad$styled && !inSettings) return;
        boolean focus = action.isFocused() && Minecraft.getInstance().getLastInputType().isKeyboard();
        if (inSettings) {
            boolean hot = action.active && action.isHoveredOrFocused();
            boolean primary = CommonComponents.GUI_DONE.equals(action.getMessage())
                    || "myriad.options.open".equals(action.getMessage().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents tr ? tr.getKey() : "");
            long now = MenuMotion.nowMs();
            float dt = myriad$lastMs == 0L ? 0.016f : Math.clamp((now - myriad$lastMs) / 1000f, 0.001f, 0.1f);
            myriad$lastMs = now;
            if (MenuMotion.reducedMotion()) myriad$hover = hot ? 1f : 0f;
            else myriad$hover += ((hot ? 1f : 0f) - myriad$hover) * Math.min(1f, dt * 14f);

            int x = action.getX(), y = action.getY(), w = action.getWidth(), h = action.getHeight();
            LobbyTheme.drawButtonSurface(g, x, y, w, h, action.active, hot, primary);
            MenuMotion.drawButtonFx(g, x, y, w, h, action.active, primary, myriad$hover, 0L);
            var font = Minecraft.getInstance().font;
            String line = font.plainSubstrByWidth(action.getMessage().getString(), Math.max(1, w - 12));
            int color = !action.active ? LobbyTheme.MUTED : hot ? LobbyTheme.GOLD : (primary ? 0xFFFAFAD2 : LobbyTheme.TEXT);
            g.text(font, line, x + (w - font.width(line)) / 2, y + (h - 8) / 2, color);
            ci.cancel();
            return;
        }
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
