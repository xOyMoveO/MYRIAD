package com.myriad.client.gui.polish;

import static com.myriad.client.gui.polish.PolishDraw.*;

import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.client.gui.lobby.MenuMotion;
import com.myriad.client.gui.polish.PolishButton.State;
import com.myriad.client.gui.polish.PolishControls.Cue;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.network.chat.Component;

/** Discrete settings slider. Keyboard increments are independent of screen width or GUI scale. */
public final class PolishSlider extends AbstractWidget {
    private final PolishFeedback visual;
    private final int min, max, step;
    private final IntFunction<Component> format;
    private final IntConsumer changed;
    private int valueWidth;

    public PolishSlider valueColumn(int pixels) {
        valueWidth = Math.max(valueWidth, pixels);
        return this;
    }
    private int value;
    private Component display;
    private boolean dragging;

    PolishSlider(int x, int y, int w, int h, Component label, int min, int max, int step, int initial,
                 IntFunction<Component> format, IntConsumer changed, Consumer<Cue> sound) {
        super(x, y, w, h, label);
        if (min >= max || step < 1 || ((long) max - min) % step != 0) {
            throw new IllegalArgumentException("Expected a positive, evenly stepped range");
        }
        this.min = min;
        this.max = max;
        this.step = step;
        this.format = format;
        this.changed = changed;
        this.visual = new PolishFeedback(sound);
        this.value = snap(initial);
        this.display = format.apply(value);
        var font = Minecraft.getInstance().font;
        valueWidth = Math.max(font.width(format.apply(min)), font.width(format.apply(max))) + 2 * GAP;
        updateHint();
    }

    private boolean inline;
    /** Omit the duplicate hover label when the panel already labels both the track and its value. */
    public PolishSlider inlineValue() {
        inline=true;
        if (!visual.hasDetail()) setTooltip(null);
        return this;
    }

    public int value() { return value; }

    public PolishSlider state(State state, Component reason) {
        visual.state(this, state, reason, false);
        if (!active) dragging = false;
        updateHint();
        return this;
    }

    private int snap(double n) {
        return (int) (min + step * Math.round((Math.clamp(n, min, max) - min) / step));
    }

    private int trackWidth() { return Math.max(1, width - valueWidth - 2 * GAP); }

    private void updateHint() {
        if (!inline && !visual.hasDetail()) setTooltip(Tooltip.create(message.copy().append(" ").append(display)));
    }

    private void change(double raw, boolean keyboard) {
        int next = snap(raw);
        if (!isActive() || next == value) return;
        value = next;
        display = format.apply(next);
        updateHint();
        if (keyboard) visual.press(Cue.SELECT);
        changed.accept(next);
    }

    private void pointer(double x) {
        double t = (x - getX() - GAP) / trackWidth();
        change(min + t * ((long) max - min), false);
    }

    @Override public void playDownSound(SoundManager sounds) {}

    @Override public void onClick(MouseButtonEvent event, boolean doubleClick) {
        if (!isActive() || width < valueWidth + 20 || event.x() > getX() + 2 * GAP + trackWidth()) return;
        dragging = true;
        visual.press(Cue.PRESS);
        pointer(event.x());
    }

    @Override protected void onDrag(MouseButtonEvent event, double dx, double dy) {
        if (dragging) pointer(event.x());
    }

    @Override public void onRelease(MouseButtonEvent event) { dragging = false; }

    @Override public void setFocused(boolean focused) {
        super.setFocused(focused);
        if (!focused) dragging = false;
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (!isActive()) return false;
        switch (event.key()) {
            case InputConstants.KEY_LEFT -> change((long) value - step, true);
            case InputConstants.KEY_RIGHT -> change((long) value + step, true);
            case InputConstants.KEY_HOME -> change(min, true);
            case InputConstants.KEY_END -> change(max, true);
            default -> { return false; }
        }
        return true;
    }

    @Override protected void updateWidgetNarration(NarrationElementOutput output) {
        output.add(NarratedElementType.TITLE, Component.translatable("gui.narrate.slider",
                message.copy().append(" ").append(display).append(" ").append(visual.detail())));
        if (active) output.add(NarratedElementType.USAGE, Component.translatable(isFocused()
                ? "narration.slider.usage.focused" : "narration.slider.usage.hovered"));
    }

    @Override protected void extractWidgetRenderState(GuiGraphicsExtractor g, int mx, int my, float dt) {
        int x = getX(), y = getY(), cy = y + height / 2;
        long now = MenuMotion.nowMs();
        boolean reduced = PolishMotion.reduced();
        float hot = visual.highlight(this, now, reduced);
        ButtonSkin.draw(g, ButtonSkin.Face.ROW,x,y,width,height,active,hot,false,dragging || visual.pressed(now),isFocused());
        double fraction = ((long) value - min) / (double) ((long) max - min);
        int track = trackWidth();
        if (width >= valueWidth + 20) {
            int left = x + GAP;
            int line = Math.clamp(height / 8, 2, 5);
            progress(g, left, cy - line / 2, track, line, fraction, active ? JADE : MUTED);
            diamond(g, left + extent(fraction, track), cy + visual.sink(now, reduced), active ? GOLD : MUTED, true);
        }
        int room = Math.min(width - 2 * GAP, valueWidth - GAP);
        var font = Minecraft.getInstance().font;
        var shown = fit(font, display, room);
        g.text(font, shown, x + width - GAP - font.width(shown), cy - 4, visual.color(GOLD), false);
        if (visual.state() != State.READY) visual.mark(g, x, y, width, height, now, reduced);
        handleCursor(g);
    }
}
