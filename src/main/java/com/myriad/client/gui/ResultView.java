package com.myriad.client.gui;

import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.astral.AstralButton;
import com.myriad.network.NetworkSetup.MatchResultEntry;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import java.util.Locale;

/** Shared native focus, narration and text fitting for live and archived result screens. */
abstract class ResultView extends Screen {
    ResultView(String title) { super(tr(title)); }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void extractBackground(GuiGraphicsExtractor g, int x, int y, float tick) {}
    static Component tr(String key, Object... args) { return Component.translatable("screen.myriad.report." + key, args); }
    static String fmt(int n) { return n < 0 ? "—" : String.format(Locale.ROOT, "%,d", n); }
    static String clock(int t) { return String.format(Locale.ROOT, "%02d:%02d", t / 60, t % 60); }
    static String kda(MatchResultEntry r) { return r.kills() + " / " + r.deaths() + " / " + r.assists(); }
    static String hero(String id) {
        return id.isBlank() ? "—" : Component.translatable("character.myriad." + id).getString();
    }
    static String map(String arena) { return tr("arena." + arena).getString(); }
    static String honor(String key) { return tr("honor." + key).getString(); }

    void label(GuiGraphicsExtractor g, String text, int x, int cy, int w, int color) {
        fit(g, Astral.body(Component.literal(text)), x, cy, w, color, 1, false);
    }
    void center(GuiGraphicsExtractor g, String text, int x, int cy, int w, int color) {
        fit(g, Astral.body(Component.literal(text)), x, cy, w, color, 1, true);
    }
    void heading(GuiGraphicsExtractor g, String text, int x, int cy, int w, int color, float scale) {
        fit(g, Astral.heading(Component.literal(text)), x, cy, w, color, scale, false);
    }
    void fit(GuiGraphicsExtractor g, Component text, int x, int cy, int w, int color, float desired, boolean center) {
        if (w < 1) return;
        float scale = Math.max(.72f, Math.min(desired, (float)w / Math.max(1, font.width(text))));
        int cap = (int)(w / scale);
        if (font.width(text) > cap) text = Component.literal(font.plainSubstrByWidth(text.getString(), cap));
        float dx = center ? Math.max(0, (w - font.width(text)*scale) / 2f) : 0;
        g.pose().pushMatrix();
        g.pose().translate(x + dx, cy - 4.5f * scale);
        g.pose().scale(scale);
        g.text(font, text, 0, 0, color, false);
        g.pose().popMatrix();
    }
    Button action(int x, int y, int w, int h, Component label, boolean primary, Runnable callback) {
        return addRenderableWidget(new AstralButton(x, y, w, h, label, primary, callback));
    }
    Button tab(int x, int y, int w, int h, Component label, boolean selected, Runnable callback) {
        class ResultTab extends Button {
            private final long placed = com.myriad.client.gui.lobby.MenuMotion.nowMs();
            ResultTab() { super(x, y, w, h, label, button -> callback.run(), DEFAULT_NARRATION); }
            @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float tick) {
                boolean hot = active && isHoveredOrFocused();
                if (hot || selected) g.fill(x, y, x + w, y + h, selected ? 0x8c134553 : 0x60134759);
                if (isFocused()) g.outline(x, y, w, h, Astral.JADE);
                if (selected) {
                    float phase = com.myriad.client.gui.polish.PolishMotion.TAB.progress(placed);
                    int inset = Math.round((1-phase)*w*.40f);
                    g.fill(x+inset, y + h - 1, x + w-inset, y + h, Astral.GOLD);
                    g.fill(x + w/2 - 1, y + h - 2, x + w/2 + 2, y + h + 1, Astral.JADE);
                }
                fit(g, selected ? Astral.heading(getMessage()) : Astral.body(getMessage()),
                        x + 4, y + h/2, w - 8, !active ? Astral.MUTED : hot || selected ? Astral.GOLD : Astral.WHITE,
                        Math.clamp(h / 19f, .85f, 1.4f), true);
            }
        }
        return addRenderableWidget(new ResultTab());
    }
}
