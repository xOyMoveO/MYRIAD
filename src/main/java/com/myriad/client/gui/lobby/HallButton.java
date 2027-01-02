package com.myriad.client.gui.lobby;

import com.myriad.client.gui.polish.ButtonSkin;
import com.myriad.client.gui.polish.ButtonSkin.Face;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.polish.PolishMotion;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

/** Leave focus, navigation, narration and input to the native button. */
class HallButton extends Button {
    boolean selected;
    private long pressed;
    private boolean inside;
    private float hoverLevel;
    private long lastFrameMs;
    @Override public void playDownSound(net.minecraft.client.sounds.SoundManager sounds) {
        com.myriad.client.gui.astral.UiSounds.confirm.run();
    }

    HallButton(int x, int y, int width, int height, Component message, boolean selected, Runnable action) {
        super(x, y, width, height, message, button -> {
            ((HallButton) button).pressed = MenuMotion.nowMs();
            action.run();
        }, DEFAULT_NARRATION);
        this.selected = selected;
        if (Minecraft.getInstance().font.width(message) > width - 8) setTooltip(Tooltip.create(message));
    }

    protected final void backdrop(GuiGraphicsExtractor g, Face face, boolean chosen) {
        long now = MenuMotion.nowMs();
        float dt = lastFrameMs == 0L ? 0.016f : Math.clamp((now - lastFrameMs) / 1000f, 0.001f, 0.1f);
        lastFrameMs = now;
        boolean hot = active && isHoveredOrFocused();
        if (PolishMotion.reduced()) hoverLevel = hot ? 1f : 0f;
        else hoverLevel += ((hot ? 1f : 0f) - hoverLevel) * Math.min(1f, dt * 14f);
        ButtonSkin.draw(g,face,getX(),getY(),getWidth(),getHeight(),active,hoverLevel,chosen,
                pressed != 0 && now-pressed < 95,isFocused());
        if (active && isHovered() && !inside) com.myriad.client.gui.astral.UiSounds.hover.run();
        inside = isHovered();
    }

    @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float partial) {
        backdrop(g,ButtonSkin.fitFace(ButtonSkin.action(getMessage(),selected),
                getWidth(),getHeight(),Minecraft.getInstance().font.width(getMessage())),false);
        int y = getY();
        com.myriad.client.hud.TermHints.suppressBegin();
        try {
            Astral.label(g, Astral.body(getMessage()), getX() + getWidth() / 2, y + getHeight() / 2,
                    getWidth() - Math.min(getWidth() / 4, getHeight()), Math.max(1f, getHeight() / 18f),
                    !active ? Astral.MUTED : isHoveredOrFocused() || selected ? Astral.GOLD : Astral.WHITE);
        } finally {
            com.myriad.client.hud.TermHints.suppressEnd();
        }
    }
}
