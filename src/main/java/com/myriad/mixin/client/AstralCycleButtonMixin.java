package com.myriad.mixin.client;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.myriad.client.gui.astral.ScreenDecorations;
import com.myriad.client.gui.lobby.LobbyTheme;
import com.myriad.client.gui.lobby.MenuMotion;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.CycleButton;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** Skins vanilla CycleButton surfaces inside settings screens to match LobbyTheme craft. */
@Mixin(CycleButton.class)
abstract class AstralCycleButtonMixin {
    @Unique private float myriad$hover;
    @Unique private long myriad$lastMs;

    @WrapWithCondition(method = "extractContents", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/CycleButton;extractDefaultSprite(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V"))
    private boolean myriad$cycleSurface(CycleButton<?> button, GuiGraphicsExtractor g) {
        if (!ScreenDecorations.isSettingsScreen(Minecraft.getInstance().gui.screen())) return true;
        boolean hot = button.active && button.isHoveredOrFocused();
        long now = MenuMotion.nowMs();
        float dt = myriad$lastMs == 0L ? 0.016f : Math.clamp((now - myriad$lastMs) / 1000f, 0.001f, 0.1f);
        myriad$lastMs = now;
        if (MenuMotion.reducedMotion()) myriad$hover = hot ? 1f : 0f;
        else myriad$hover += ((hot ? 1f : 0f) - myriad$hover) * Math.min(1f, dt * 14f);

        LobbyTheme.drawButtonSurface(g, button.getX(), button.getY(), button.getWidth(), button.getHeight(),
                button.active, hot, false);
        MenuMotion.drawButtonFx(g, button.getX(), button.getY(), button.getWidth(), button.getHeight(),
                button.active, false, myriad$hover, 0L);
        return false;
    }
}
