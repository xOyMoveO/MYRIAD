package com.myriad.mixin.client;

import com.myriad.client.gui.astral.ScreenDecorations;
import com.myriad.client.gui.lobby.LobbyTheme;
import com.myriad.client.gui.lobby.MenuMotion;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Skins vanilla sliders inside settings screens with the LobbyTheme jade-bronze track and thumb. */
@Mixin(AbstractSliderButton.class)
abstract class AstralSliderMixin extends AbstractWidget {
    @Shadow protected double value;
    @Unique private float myriad$hover;
    @Unique private long myriad$lastMs;

    protected AstralSliderMixin(int x, int y, int w, int h, Component message) {
        super(x, y, w, h, message);
    }

    @Inject(method = "extractWidgetRenderState", at = @At("HEAD"), cancellable = true)
    private void myriad$slider(GuiGraphicsExtractor g, int mx, int my, float delta, CallbackInfo ci) {
        if (!ScreenDecorations.isSettingsScreen(Minecraft.getInstance().gui.screen())) return;
        int sx = getX(), sy = getY(), sw = getWidth(), sh = getHeight();
        boolean hot = active && isHoveredOrFocused();
        long now = MenuMotion.nowMs();
        float dt = myriad$lastMs == 0L ? 0.016f : Math.clamp((now - myriad$lastMs) / 1000f, 0.001f, 0.1f);
        myriad$lastMs = now;
        if (MenuMotion.reducedMotion()) myriad$hover = hot ? 1f : 0f;
        else myriad$hover += ((hot ? 1f : 0f) - myriad$hover) * Math.min(1f, dt * 14f);

        LobbyTheme.subpanel(g, sx, sy, sw, sh, hot);
        int trackH = Math.min(10, Math.max(6, sh - 8));
        int trackY = sy + (sh - trackH) / 2;
        LobbyTheme.sliderTrack(g, sx + 3, trackY, Math.max(4, sw - 6), trackH, value);
        int thumbX = sx + 3 + (int) Math.round(value * Math.max(0, sw - 14));
        LobbyTheme.sliderThumb(g, thumbX, sy + (sh - 16) / 2, hot);
        if (myriad$hover > 0.03f) {
            int a = Math.round(myriad$hover * 0x70);
            g.fill(sx + 4, sy + 1, sx + sw - 4, sy + 2, (a << 24) | 0x00F3D492);
        }
        var font = Minecraft.getInstance().font;
        String line = font.plainSubstrByWidth(getMessage().getString(), Math.max(1, sw - 12));
        int lw = font.width(line);
        int lx = sx + (sw - lw) / 2;
        int ly = sy + (sh - 8) / 2;
        g.fill(lx - 3, ly - 1, lx + lw + 3, ly + 9, 0x8806121E);
        g.text(font, line, lx, ly, !active ? LobbyTheme.MUTED : hot ? LobbyTheme.GOLD : LobbyTheme.TEXT, true);
        handleCursor(g);
        ci.cancel();
    }
}
