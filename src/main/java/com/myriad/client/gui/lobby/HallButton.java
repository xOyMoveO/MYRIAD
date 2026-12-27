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
        Astral.button(g, getX(), getY(), getWidth(), getHeight(), active, isHovered(), selected,
                MenuMotion.nowMs() - pressed < 110, isFocused());
        if (active && isHovered() && !inside) com.myriad.client.gui.astral.UiSounds.hover.run();
        inside = isHovered();
        Astral.label(g, Astral.body(getMessage()), getX() + getWidth() / 2, getY() + getHeight() / 2,
                getWidth() - Math.min(getWidth() / 4, getHeight()), Math.max(1f, getHeight() / 18f),
                !active ? Astral.MUTED : isHoveredOrFocused() || selected ? Astral.GOLD : Astral.WHITE);
    }
}
