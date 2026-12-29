package com.myriad.client.gui;

import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.astral.AstralButton;
import com.myriad.client.gui.lobby.MenuMotion;
import com.myriad.client.gui.polish.ButtonSkin;
import com.myriad.client.gui.polish.ButtonSkin.Face;
import com.myriad.client.gui.polish.PolishMotion;
import com.myriad.network.NetworkSetup.MatchResultEntry;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.InputWithModifiers;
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
    Button action(int x, int y, int w, int h, Component label, Face face, Runnable callback) {
        return action(x, y, w, h, label, face, face == Face.PRIMARY, callback);
    }

    Button action(int x, int y, int w, int h, Component label, Face face, boolean selected, Runnable callback) {
        return addRenderableWidget(new AstralButton(x, y, w, h, label, selected, callback).material(face));
    }

    /** Custom result rows retain native narration and dispatch, including their original sounds. */
    abstract static class ReportButton extends Button {
        private long pressedAt;

        ReportButton(int x, int y, int w, int h, Component label, OnPress callback) {
            super(x, y, w, h, label, callback, DEFAULT_NARRATION);
        }

        @Override public void onPress(InputWithModifiers input) {
            pressedAt = MenuMotion.nowMs();
            super.onPress(input);
        }

        final boolean showingPress() { return active && pressedAt != 0 && PolishMotion.PRESS.progress(pressedAt) < 1; }

        final float hoverStrength(boolean hot) {
            return Math.clamp(MenuMotion.toggleProgress(PolishMotion.reduced() ? null : this, active && hot), 0f, 1f);
        }
    }

    Button textButton(int x, int y, int w, int h, Component label, Face face, boolean selected, Runnable callback) {
        class TextButton extends ReportButton {
            TextButton() { super(x, y, w, h, label, button -> callback.run()); }

            @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float tick) {
                boolean hot = active && isHoveredOrFocused();
                ButtonSkin.draw(g, face, x, y, w, h, active, hoverStrength(hot), selected, showingPress(), isFocused());
                fit(g, selected ? Astral.heading(getMessage()) : Astral.body(getMessage()),
                        x + 4, y + h/2, w - 8, !active ? Astral.MUTED : hot || selected ? Astral.GOLD : Astral.WHITE,
                        Math.clamp(h / 19f, .85f, 1.4f), true);
            }
        }
        return addRenderableWidget(new TextButton());
    }
}
