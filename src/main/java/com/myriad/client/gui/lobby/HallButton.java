package com.myriad.client.gui.lobby;

import com.myriad.client.gui.astral.Astral;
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

    @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float partial) {
        long now = MenuMotion.nowMs();
        float dt = lastFrameMs == 0L ? 0.016f : Math.clamp((now - lastFrameMs) / 1000f, 0.001f, 0.1f);
        lastFrameMs = now;
        boolean hot = active && isHoveredOrFocused();
        if (MenuMotion.reducedMotion()) hoverLevel = hot ? 1f : 0f;
        else hoverLevel += ((hot ? 1f : 0f) - hoverLevel) * Math.min(1f, dt * 14f);
        boolean down = now - pressed < 110;
        int y = getY() + (down && !MenuMotion.reducedMotion() ? 1 : 0);
        Astral.button(g, getX(), y, getWidth(), getHeight(), active, isHovered(), selected, down, isFocused());
        MenuMotion.drawButtonFx(g, getX(), y, getWidth(), getHeight(), active, selected,
                selected ? Math.max(0.35f, hoverLevel) : hoverLevel, pressed);
        if (active && isHovered() && !inside) com.myriad.client.gui.astral.UiSounds.hover.run();
        inside = isHovered();
        Astral.label(g, Astral.body(getMessage()), getX() + getWidth() / 2, y + getHeight() / 2,
                getWidth() - Math.min(getWidth() / 4, getHeight()), Math.max(1f, getHeight() / 18f),
                !active ? Astral.MUTED : isHoveredOrFocused() || selected ? Astral.GOLD : Astral.WHITE);
    }
}
