package com.myriad.client.gui.polish;

import static com.myriad.client.gui.polish.PolishDraw.*;

import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.lobby.MenuMotion;
import com.myriad.client.gui.polish.PolishButton.State;
import com.myriad.client.gui.polish.PolishControls.Cue;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** Native editing, clipboard, IME and selection. Only the border and trailing icon are custom. */
public final class PolishSearch extends EditBox {
    private final PolishFeedback visual;
    private boolean searchIcon = true;

    /** Use the same IME and focus treatment for ordinary text fields, without the search glyph. */
    public PolishSearch plain() {
        searchIcon = false;
        return this;
    }

    PolishSearch(int x, int y, int w, int h, Component hint, String initial,
                 Consumer<String> changed, Consumer<Cue> sound) {
        super(Minecraft.getInstance().font, x, y, w, h, hint);
        visual = new PolishFeedback(sound);
        setTextColor(TEXT);
        setTextColorUneditable(MUTED);
        setTextShadow(false);
        setHint(fit(Minecraft.getInstance().font, hint, getInnerWidth()).copy().withColor(MUTED));
        setMaxLength(256);
        setValue(initial);
        setResponder(changed);
    }

    public PolishSearch state(State state, Component reason) {
        visual.state(this, state, reason, false);
        setEditable(state.enabled);
        return this;
    }

    // 26.3 positions the caret using its internal default 4px border inset. Suppress just its sprite.
    @Override public boolean isBordered() { return false; }
    @Override public int getInnerWidth() { return Math.max(1, getWidth() - (searchIcon && getWidth() >= 44 ? 22 : 8)); }

    @Override public void onClick(MouseButtonEvent event, boolean doubleClick) {
        if (!isActive()) return;
        visual.press(Cue.PRESS);
        super.onClick(event, doubleClick);
    }

    @Override public void extractWidgetRenderState(GuiGraphicsExtractor g, int mx, int my, float dt) {
        int x = getX(), y = getY(), w = getWidth(), h = getHeight();
        long now = MenuMotion.nowMs();
        boolean reduced = PolishMotion.reduced();
        float hover = visual.highlight(this, now, reduced);
        ButtonSkin.draw(g, ButtonSkin.Face.FIELD,x,y,w,h,active,hover,false,visual.pressed(now),isFocused());
        if (searchIcon && w >= 44) {
            if (visual.state() != State.READY) {
                visual.mark(g, x + w - 17, y, 14, h, now, reduced);
            } else {
                int size = Math.min(10, h - 6);
                Astral.icon(g, "search", x + w - 14, y + (h - size) / 2 + visual.sink(now, reduced), size);
            }
        }
        super.extractWidgetRenderState(g, mx, my, dt);
    }
}
