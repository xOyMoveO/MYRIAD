package com.myriad.client.gui.polish;

import static com.myriad.client.gui.polish.PolishDraw.*;

import com.myriad.client.gui.lobby.MenuMotion;
import com.myriad.client.gui.polish.PolishButton.State;
import com.myriad.client.gui.polish.PolishControls.Cue;
import java.util.function.Consumer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

/** Per-widget feedback. No timer, delayed callback or dependency on elapsed frames for activation. */
final class PolishFeedback {
    private final Consumer<Cue> sound;
    private final PolishMotion.Transition hover = new PolishMotion.Transition(PolishMotion.HOVER);
    private boolean inside, hasDetail;
    private long pressedAt, confirmedAt;
    private State state = State.READY;
    private Component detail = Component.empty();

    PolishFeedback(Consumer<Cue> sound) {
        this.sound = sound;
    }

    State state() { return state; }
    Component detail() { return detail; }
    boolean hasDetail() { return hasDetail; }

    void state(AbstractWidget widget, State next, Component reason, boolean announce) {
        boolean changed = state != next;
        state = next;
        detail = reason == null ? Component.empty() : reason;
        hasDetail = !detail.getString().isBlank();
        widget.active = next.enabled;
        widget.setTooltip(!hasDetail ? null : Tooltip.create(
                widget.getMessage().copy().append("\n").append(detail)));
        if (changed) {
            confirmedAt = announce && next == State.SUCCESS ? MenuMotion.nowMs() : 0;
            if (announce && next == State.SUCCESS) sound.accept(Cue.SUCCESS);
            if (announce && next == State.FAILED) sound.accept(Cue.FAILURE);
        }
    }

    void press(Cue cue) {
        pressedAt = MenuMotion.nowMs();
        sound.accept(cue);
    }

    int sink(long now, boolean reduced) {
        return PolishMotion.PRESS.progress(pressedAt, now, reduced) < 1 ? 1 : 0;
    }

    float highlight(AbstractWidget widget, long now, boolean reduced) {
        boolean hot = widget.isHovered();
        if (hot && !inside && widget.active) sound.accept(Cue.HOVER);
        inside = hot;
        return hover.sample(widget.active && (hot || widget.isFocused()), now, reduced);
    }

    int color(int normal) {
        return switch (state) {
            case READY -> normal;
            case LOADING, WAITING -> GOLD;
            case FAILED -> DANGER;
            case DISABLED, EXPIRED -> MUTED;
            case SUCCESS -> JADE;
        };
    }

    /** Distinct shapes supplement color. Waiting never fabricates a completion percentage. */
    void mark(GuiGraphicsExtractor g, int x, int y, int w, int h, long now, boolean reduced) {
        if (w < 14 || h < 12 || state == State.READY) return;
        int cx = x + 7, cy = y + h / 2;
        int c = color(TEXT);
        switch (state) {
            case LOADING, WAITING -> {
                int bright = Math.floorMod(now / 240, 3);
                for (int i = 0; i < 3; i++) {
                    int left = cx - 4 + i * 3;
                    g.fill(left, cy - 1, left + 2, cy + 1, reduced || bright == i ? c : 0xff897d66);
                }
            }
            case SUCCESS -> {
                g.pose().pushMatrix().translate(cx - 1, cy + 2).rotate(-(float) Math.PI / 4);
                g.fill(0, -4, 1, 0, c);
                g.fill(0, 0, 7, 1, c);
                g.pose().popMatrix();
                float t = PolishMotion.CONFIRM.progress(confirmedAt, now, reduced);
                if (t < 1) {
                    int p = x + 2 + Math.round((w - 4) * t);
                    g.fill(Math.max(x + 2, p - 5), y + 2, Math.min(x + w - 2, p + 5), y + h - 2, 0x3076f9e2);
                }
            }
            case FAILED -> {
                g.fill(cx, cy - 4, cx + 2, cy + 1, c);
                g.fill(cx, cy + 2, cx + 2, cy + 4, c);
            }
            case DISABLED -> g.fill(cx - 3, cy, cx + 3, cy + 1, c);
            case EXPIRED -> {
                g.pose().pushMatrix().translate(cx, cy).rotate((float) Math.PI / 4);
                g.fill(-4, 0, 4, 1, c);
                g.fill(0, -4, 1, 4, c);
                g.pose().popMatrix();
            }
            default -> {}
        }
    }

    void frame(GuiGraphicsExtractor g, AbstractWidget widget, int y, int h, float level) {
        int x = widget.getX(), w = widget.getWidth();
        if (w < 6 || h < 6) return;
        if (level > 0) {
            int a = Math.round(0x28 * level);
            g.fillGradient(x + 1, y + 1, x + w - 1, y + h - 1, a << 24 | 0x76f9e2, 0x0076f9e2);
        }
        if (state == State.FAILED) g.outline(x, y, w, h, DANGER);
        if (widget.isFocused()) {
            g.outline(x + 1, y + 1, w - 2, h - 2, INK);
            g.outline(x + 2, y + 2, w - 4, h - 4, TEXT);
        }
    }
}
