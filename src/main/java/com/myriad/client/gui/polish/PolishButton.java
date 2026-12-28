package com.myriad.client.gui.polish;

import static com.myriad.client.gui.polish.PolishDraw.*;

import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.lobby.MenuMotion;
import com.myriad.client.gui.polish.PolishControls.Cue;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;

/** Native tab order, mouse dispatch, selection keys and narration. Decoration has no hit targets. */
public final class PolishButton extends Button {
    public enum Kind { PRIMARY, SECONDARY, DANGER, ICON, TAB, ROW, TOGGLE, CARD, DROPDOWN }
    public enum State {
        READY(true), DISABLED(false), WAITING(false), LOADING(false), SUCCESS(true), FAILED(true), EXPIRED(false);

        public final boolean enabled;
        State(boolean enabled) { this.enabled = enabled; }
    }

    private final Kind kind;
    private final PolishFeedback visual;
    private final PolishMotion.Transition selection;
    private boolean selected, painted;
    private Component waiting;
    private String icon;
    private Component subtitle = Component.empty();
    private Identifier portrait;
    private ResourceManager resources;
    private boolean hasPortrait;

    PolishButton(int x, int y, int w, int h, Component label, Kind kind, Consumer<Cue> sound,
                 Consumer<PolishButton> action) {
        super(x, y, w, h, label, b -> action.accept((PolishButton) b), DEFAULT_NARRATION);
        this.kind = kind;
        this.visual = new PolishFeedback(sound);
        selection = new PolishMotion.Transition(kind == Kind.CARD ? PolishMotion.CARD : PolishMotion.TAB);
        updateHint();
    }

    PolishButton icon(String name) {
        icon = name != null && name.matches("[a-z0-9_./-]+") ? name : null;
        return this;
    }

    PolishButton card(Component secondLine, Identifier image) {
        subtitle = secondLine;
        portrait = image;
        updateHint();
        return this;
    }

    public boolean isSelected() { return selected; }

    public PolishButton selected(boolean value) {
        selected = value;
        return this;
    }

    public State state() { return visual.state(); }
    public Component detail() { return visual.detail(); }

    /** Apply an initial or restored snapshot silently. */
    public PolishButton state(State value, Component detail) {
        visual.state(this, value, detail, false);
        updateHint();
        return this;
    }

    /** Call only for a matching response. Repainting or restoring a snapshot must not replay cues. */
    public PolishButton feedback(State value, Component detail) {
        visual.state(this, value, detail, true);
        updateHint();
        return this;
    }

    /** Arm an asynchronous action. Acquire its lock before entering the caller's request handler. */
    public PolishButton waitFor(Component pending) {
        waiting = pending;
        return this;
    }

    @Override public void setMessage(Component message) {
        super.setMessage(message);
        updateHint();
    }

    private void updateHint() {
        if (visual == null || visual.hasDetail()) return;
        var font = Minecraft.getInstance().font;
        if (kind == Kind.CARD) {
            setTooltip(Tooltip.create(subtitle.getString().isBlank() ? message : message.copy().append("\n").append(subtitle)));
        } else {
            int reserve = switch (kind) {
                case TOGGLE -> 36;
                case ROW, DROPDOWN -> 22;
                default -> 12;
            };
            setTooltip(kind == Kind.ICON || font.width(message) > getWidth() - reserve ? Tooltip.create(message) : null);
        }
    }

    @Override protected MutableComponent createNarrationMessage() {
        var text = super.createNarrationMessage();
        if (kind == Kind.TOGGLE) text.append(" ").append(selected ? CommonComponents.OPTION_ON : CommonComponents.OPTION_OFF);
        if (kind == Kind.CARD) text.append(" ").append(subtitle);
        if (visual.hasDetail()) text.append(" ").append(detail());
        return text;
    }

    @Override public void playDownSound(SoundManager sounds) {
        // The accepted activation below is the only source of a press cue.
    }

    @Override public void onPress(InputWithModifiers input) {
        if (!isActive() || !state().enabled) return;
        if (waiting != null) state(State.WAITING, waiting);
        visual.press(switch (kind) {
            case TAB, ROW, TOGGLE, CARD -> Cue.SELECT;
            default -> Cue.PRESS;
        });
        super.onPress(input);
    }

    @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float partial) {
        long now = MenuMotion.nowMs();
        boolean reduced = PolishMotion.reduced();
        float hover = visual.highlight(this, now, reduced);
        float selectedLevel = selection.sample(selected, now, reduced || !painted);
        painted = true;
        int sink = visual.sink(now, reduced);
        int x = getX(), y = getY() + sink, w = getWidth(), h = getHeight() - sink;
        if (w < 6 || h < 6) return;
        int cx = x + w / 2, cy = y + h / 2;
        int color = visual.color(!active ? MUTED : kind == Kind.DANGER ? DANGER : selected ? GOLD :
                kind == Kind.SECONDARY ? 0xffecd9b8 : TEXT);

        surface(g, x, y, w, h, selectedLevel);
        visual.frame(g, this, y, h, hover);
        if (state() != State.READY) {
            visual.mark(g, x, y, w, h, now, reduced);
            var status = visual.hasDetail() ? detail() : message;
            if (w >= 28) centered(g, status, x + 13, cy, w - 18, color);
            return;
        }
        switch (kind) {
            case ICON -> {
                int size = Math.min(w, h) * 2 / 3;
                if (icon != null && Astral.hasTexture("icons/" + icon)) {
                    Astral.icon(g, icon, cx - size / 2, cy - size / 2, size);
                    if (!active) g.fill(x + 2, y + 2, x + w - 2, y + h - 2, 0x9907162a);
                } else {
                    centered(g, message, x + 3, cy, w - 6, color);
                }
            }
            case TAB -> {
                centered(g, message, x + 5, cy - 1, w - 10, color);
                if (selected && w >= 12) {
                    int half = Math.max(3, Math.round((w - 8) * (.25f + selectedLevel * .25f)));
                    g.fill(cx - half, y + h - 3, cx + half, y + h - 2, GOLD);
                    diamond(g, cx, y + h - 3, GOLD, true);
                }
            }
            case ROW -> {
                if (w > 16) diamond(g, x + 8, cy, selected ? JADE : MUTED, selected);
                text(g, message, x + 15, cy - 4, w - 20, selected ? JADE : color);
            }
            case TOGGLE -> {
                text(g, message, x + 6, cy - 4, w - 36, color);
                if (w >= 32 && h >= 14) {
                    int left = x + w - 26;
                    g.fill(left, cy - 4, left + 20, cy + 4, selected ? 0xff126267 : 0xff30475b);
                    g.outline(left, cy - 4, 20, 8, selected ? JADE : MUTED);
                    int thumb = left + 4 + Math.round(12 * selectedLevel);
                    diamond(g, thumb, cy, color, true);
                }
            }
            case DROPDOWN -> {
                text(g, message, x + 6, cy - 4, w - 20, color);
                if (w > 18) for (int i = 0; i < 3; i++) {
                    g.fill(x + w - 11 + i, cy - 1 + i, x + w - 6 - i, cy + i, JADE);
                }
            }
            case CARD -> drawCard(g, x, y, w, h, color);
            default -> {
                centered(g, message, x + 6, cy, w - 12, color);
                if (kind == Kind.PRIMARY) {
                    int inset = Minecraft.getInstance().font.width(message) / 2 + 9;
                    if (inset + 6 <= w / 2) {
                        diamond(g, cx - inset, cy, GOLD, false);
                        diamond(g, cx + inset, cy, GOLD, false);
                    }
                }
            }
        }
    }

    private void surface(GuiGraphicsExtractor g, int x, int y, int w, int h, float selectedLevel) {
        if (kind == Kind.TAB || kind == Kind.ICON) {
            if (isHoveredOrFocused()) g.fill(x, y, x + w, y + h, 0x90142e46);
        } else if (kind == Kind.ROW || kind == Kind.TOGGLE) {
            if (selected || selectedLevel > 0) {
                int alpha = Math.round(0x84 * selectedLevel);
                horizontal(g, x, y, w, h, alpha << 24 | 0x11767d, (alpha / 3) << 24 | 0x14435b);
                if (selected) g.fill(x, y, x + 2, y + h, JADE);
            }
            g.fill(x, y + h - 1, x + w, y + h, RULE);
        } else if (kind == Kind.CARD) {
            panel(g, x, y, w, h);
            if (selected) {
                int length = Math.round((w - 6) * selectedLevel);
                g.fill(x + 3, y + h - 4, x + 3 + length, y + h - 3, JADE);
            }
        } else {
            boolean primary = kind == Kind.PRIMARY && active;
            boolean danger = kind == Kind.DANGER && active;
            int top = !active ? RAISED : primary ? 0xff08737d : danger ? 0xff653339 : 0xff1d364c;
            int base = !active ? PANEL : primary ? 0xff084b5b : danger ? 0xff332232 : 0xff0d1f32;
            g.fill(x, y, x + w, y + h, INK);
            g.fillGradient(x + 2, y + 2, x + w - 2, y + h - 2, top, base);
            if (primary) g.fillGradient(x + 2, y + h / 2, x + w - 2, y + h - 2, 0x00129998, 0x80129998);
            g.outline(x, y, w, h, !active ? RULE : danger ? DANGER : primary || selected ? GOLD : EDGE);
            if (selected) g.outline(x + 2, y + 2, w - 4, h - 4, GOLD);
        }
    }

    private void drawCard(GuiGraphicsExtractor g, int x, int y, int w, int h, int color) {
        var manager = Minecraft.getInstance().getResourceManager();
        if (resources != manager) {
            resources = manager;
            hasPortrait = portrait != null && manager.getResource(portrait).isPresent();
        }
        int size = Math.min(h - 10, w / 3);
        int left = x + PAD;
        if (hasPortrait && size >= 10) {
            int top = y + (h - size) / 2;
            g.blit(RenderPipelines.GUI_TEXTURED, portrait, left, top, 0, 0, size, size, size, size);
            g.outline(left - 1, top - 1, size + 2, size + 2, GOLD);
            left += size + PAD;
        }
        int room = x + w - PAD - left;
        boolean second = h >= 30 && !subtitle.getString().isBlank();
        text(g, message, left, y + h / 2 - (second ? 10 : 4), room, color);
        if (second) text(g, subtitle, left, y + h / 2 + 2, room, MUTED);
    }

    private static void centered(GuiGraphicsExtractor g, Component label, int x, int cy, int w, int color) {
        if (w < 1) return;
        var font = Minecraft.getInstance().font;
        var line = fit(font, label, w);
        g.text(font, line, x + (w - font.width(line)) / 2, cy - 4, color, false);
    }
}
