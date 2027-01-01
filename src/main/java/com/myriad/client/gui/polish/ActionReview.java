package com.myriad.client.gui.polish;

import com.myriad.client.audio.PanelAudio;
import com.myriad.client.gui.lobby.MenuMotion;
import com.myriad.client.gui.polish.PolishButton.Kind;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import static com.myriad.client.gui.polish.PolishDraw.*;

/** A separate focus scope. Escape, initial Enter and the second half of a double click are safe. */
public final class ActionReview extends PanelScreen {
    private final Screen parent;
    private final Component detail, action;
    private final Runnable accept;
    private final Object connection = minecraft.getConnection();
    private final Object world = minecraft.level;
    private final long opened = MenuMotion.nowMs();
    private int x, y, w, h;
    private PolishButton cancel;

    public ActionReview(Screen parent, Component title, Component detail, Component action, Runnable accept) {
        super(title, parent instanceof PanelAudio.Page page ? page.audioScene() : PanelAudio.Scene.LOBBY);
        this.parent = parent;
        this.detail = detail;
        this.action = action;
        this.accept = accept;
    }

    @Override public boolean isPauseScreen() { return parent.isPauseScreen(); }
    @Override protected void setInitialFocus() { setInitialFocus(cancel); }
    @Override public void onClose() {
        if (minecraft.gui.screen() == this) minecraft.gui.setScreen(parent);
    }
    @Override public boolean mouseClicked(MouseButtonEvent e, boolean twice) {
        return twice || super.mouseClicked(e, false);
    }

    @Override protected void buildPanel() {
        w = Math.min(366, width - 12);
        h = Math.min(height - 10, Math.max(100, 72 + font.split(detail, w - 24).size() * (font.lineHeight + 2)));
        x = (width - w) / 2;
        y = (height - h) / 2;
        int half = (w - 28) / 2;
        cancel = place("cancel", ui.button(x + 9, y + h - 30, half, 21, Component.translatable("gui.cancel"),
                Kind.SECONDARY, this::onClose));
        place("confirm", ui.button(x + w - half - 9, y + h - 30, half, 21, action, Kind.DANGER, () -> {
            if (minecraft.gui.screen() != this) return;
            if (connection != minecraft.getConnection() || world != minecraft.level) {
                minecraft.gui.setScreen(null);
                return;
            }
            onClose();
            if (minecraft.gui.screen() == parent) accept.run();
        }));
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float dt) {
        dialog(g, width, height, x, y, w, h, title, opened);
        wrapped(g, detail, x + 12, y + 30, w - 24, h - 64, TEXT);
        super.extractRenderState(g, mx, my, dt);
    }
}
