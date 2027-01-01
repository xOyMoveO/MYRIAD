package com.myriad.client.gui.lobby;

import com.myriad.client.gui.polish.ButtonSkin;
import com.myriad.client.gui.polish.ButtonSkin.Face;
import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.astral.UiSounds;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

/** Compact return path from the archive and settings while a room seat is held. */
public final class QueueStrip extends Button {
    private Component shortText = Component.empty();

    public QueueStrip(int right, int y, int width, int height) {
        super(right - width, y, width, height, Component.empty(), button -> ((QueueStrip) button).expand(), DEFAULT_NARRATION);
        refresh();
    }

    private void expand() {
        if (visible && active && RoomClient.member()) RoomClient.show();
    }
    public void refresh() {
        visible=active=Minecraft.getInstance().player!=null && RoomClient.member();
        if (!visible) return;
        setMessage(RoomClient.summary());
        shortText=RoomClient.t("return");
        var prompt=RoomClient.prompt();
        var tip=getMessage().copy().withColor(Astral.GOLD);
        if (prompt!=null) tip.append("\n").append(RoomClient.promptText(prompt).copy().withColor(Astral.JADE));
        setTooltip(Tooltip.create(tip));
    }

    @Override public void playDownSound(net.minecraft.client.sounds.SoundManager sounds) { UiSounds.confirm.run(); }

    @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float dt) {
        int x = getX(), y = getY(), w = getWidth(), h = getHeight();
        boolean focus = isHoveredOrFocused();
        int tint = focus ? Astral.GOLD : Astral.accent();
        ButtonSkin.draw(g,Face.FIELD,x,y,w,h,active,focus,false,
                isHovered() && Minecraft.getInstance().mouseHandler.isLeftPressed(),isFocused());
        var full = Astral.body(getMessage());
        var shown = Minecraft.getInstance().font.width(full) <= w - 8 ? full : Astral.body(shortText);
        Astral.label(g, shown, x + w/2, y + h/2, w - 8, Math.max(1, h/18f), focus ? Astral.WHITE : tint);
    }
}
