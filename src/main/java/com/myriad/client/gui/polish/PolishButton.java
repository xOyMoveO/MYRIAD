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
    private ButtonSkin.Face face;
    private ButtonSkin.Mark mark;
    private boolean customFace, fitLabel;

    /** Opt in for short captions whose full wording is required for navigation. */
    public PolishButton fitLabel() {
        fitLabel = true;
        return this;
    }
    public PolishButton material(ButtonSkin.Face style) {
        face = style;
        customFace = true;
        return this;
    }

    public PolishButton emblem(ButtonSkin.Mark badge) {
        mark = badge;
        return this;
    }

    private void updateFace() {
        if (customFace) return;
        face = switch (kind) {
            case PRIMARY, SECONDARY -> ButtonSkin.action(getMessage(),kind == Kind.PRIMARY);
            case DANGER -> ButtonSkin.Face.DANGER;
            case TAB -> ButtonSkin.Face.TAB;
            case ROW -> ButtonSkin.Face.ROW;
            case CARD -> ButtonSkin.Face.CARD;
            case ICON -> ButtonSkin.Face.ICON;
            case DROPDOWN -> ButtonSkin.Face.FIELD;
            case TOGGLE -> ButtonSkin.Face.TOGGLE;
        };
    }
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
        updateFace();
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
        if (kind != null) updateFace();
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
        if (visual.hasDetail() && !getMessage().equals(detail())) text.append(" ").append(detail());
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

        var surface = state()==State.FAILED ? ButtonSkin.Face.DANGER :
                ButtonSkin.fitFace(face,w,h,Minecraft.getInstance().font.width(message));
        ButtonSkin.draw(g, surface,
                x,y,w,h,active,(kind == Kind.TAB || kind == Kind.ROW) && !selected ? 0 : hover,selected,visual.pressed(now),isFocused());
        if ((kind == Kind.TAB || kind == Kind.ROW) && active) {
            if (selected) g.fill(x + 2, y + 3, x + 4, y + h - 3, GOLD);
            else if (isHoveredOrFocused()) g.outline(x + 1, y + 1, w - 2, h - 2, JADE);
        }
        if (state() != State.READY) {
            int inset = Math.min(7, w / 12);
            visual.mark(g, x+inset, y, w-inset, h, now, reduced);
            var status = visual.hasDetail() ? detail() : message;
            if (w >= 28) {
                com.myriad.client.hud.TermHints.suppressBegin();
                try { centered(g, status, x + 13 + inset, cy, w - 18 - inset, color); }
                finally { com.myriad.client.hud.TermHints.suppressEnd(); }
            }
            return;
        }
        com.myriad.client.hud.TermHints.suppressBegin();
        try {
            if (fitLabel) {
                Astral.label(g, message, cx, cy - (kind == Kind.TAB ? 1 : 0), w - 5, 1, color);
                return;
            }
            switch (kind) {
                case ICON -> {
                    int size = Math.min(w, h) * 3 / 5;
                    if (icon != null && Astral.hasTexture("icons/" + icon)) {
                        Astral.icon(g, icon, cx - size / 2, cy - size / 2, size);
                        if (!active) g.fill(x + 2, y + 2, x + w - 2, y + h - 2, 0x9907162a);
                    } else {
                        centered(g, message, x + 3, cy, w - 6, color);
                    }
                }
                case TAB -> {
                    centered(g, message, x + 5, cy - 1, w - 10, color);
                }
                case ROW -> {
                    if (w > 16) diamond(g, x + 8, cy, selected ? JADE : MUTED, selected);
                    text(g, message, x + 15, cy - 4, w - 20, selected ? JADE : color);
                }
                case TOGGLE -> {
                    text(g, message, x + 6, cy - 4, w - 36, color);
                    if (w >= 32 && h >= 14) {
                        int left = x + w - 26;
                        ButtonSkin.draw(g, ButtonSkin.Face.COMPACT,left,cy-5,20,10,active,hover,false,false,false);
                        g.fill(left+3,cy-1,left+17,cy+1,selected ? JADE : MUTED);
                        int thumb = left + 4 + Math.round(12 * selectedLevel);
                        diamond(g, thumb, cy, active && selected ? GOLD : color, true);
                    }
                }
                case DROPDOWN -> {
                    text(g, message, x + 6, cy - 4, w - 20, color);
                    if (w > 18) for (int i = 0; i < 3; i++) {
                        g.fill(x + w - 11 + i, cy - 1 + i, x + w - 6 - i, cy + i, JADE);
                    }
                }
                case CARD -> drawCard(g, x, y, w, h, color);
                default -> ButtonSkin.caption(g, surface, mark, message,x,y,w,h,color);
            }
        } finally {
            com.myriad.client.hud.TermHints.suppressEnd();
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
