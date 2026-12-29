package com.myriad.client.gui.polish;

import com.myriad.client.audio.PanelAudio;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.network.chat.Component;

/** Explicit opt-in. Widget instances belong to a single layout; focus belongs to the logical action. */
public abstract class PanelScreen extends Screen implements PanelAudio.Page {
    protected final PolishControls ui = new PolishControls(PanelScreen::sound);
    protected final PageArt art = new PageArt();
    private final Map<String, AbstractWidget> controls = new LinkedHashMap<>();
    private final PanelAudio.Scene scene;
    private String remembered, primary, activating;
    private String editing;
    private int caret;

    protected PanelScreen(Component title, PanelAudio.Scene scene) {
        super(title);
        this.scene = scene;
    }

    public static void sound(PolishControls.Cue cue) {
        PanelAudio.play(switch (cue) {
            case HOVER -> PanelAudio.Cue.HOVER;
            case PRESS -> PanelAudio.Cue.CLICK;
            case SELECT -> PanelAudio.Cue.TAB;
            case SUCCESS -> PanelAudio.Cue.CONFIRM;
            case FAILURE -> PanelAudio.Cue.ERROR;
        });
    }

    @Override public PanelAudio.Scene audioScene() { return scene; }
    @Override public boolean isPauseScreen() { return false; }

    protected final <W extends AbstractWidget> W place(String id, W widget) {
        if (id.isBlank() || controls.putIfAbsent(id, widget) != null)
            throw new IllegalArgumentException("Expected unique panel action: " + id);
        return addRenderableWidget(widget);
    }

    protected final void primary(String id) { primary = id; }

    private String idOf(GuiEventListener child) {
        if (child != null) for (var entry : controls.entrySet())
            if (entry.getValue() == child) return entry.getKey();
        return null;
    }

    protected final String focusedAction() { return idOf(getFocused()); }

    protected final boolean focusAction(String id) {
        var target = controls.get(id);
        if (target == null || !target.active || !target.visible) return false;
        setInitialFocus(target);
        return true;
    }

    private void remember() {
        var id = activating != null ? activating : focusedAction();
        if (id == null) return;
        remembered = id;
        editing = null;
        if (controls.get(id) instanceof EditBox field && field.isFocused()) {
            editing = field.getValue();
            caret = field.getCursorPosition();
        }
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return super.mouseClicked(event, twice);
        var target = getChildAt(event.x(), event.y()).orElse(null);
        activating = idOf(target);
        try {
            return super.mouseClicked(event, twice);
        } finally {
            activating = null;
        }
    }

    // Native dispatch focuses the clicked instance AFTER its callback. The callback may have
    // opened another screen or replaced the widget tree, which already restored a live focus.
    @Override public void setFocused(GuiEventListener child) {
        if (activating != null && child != null && !children().contains(child)) return;
        super.setFocused(child);
    }

    @Override public void clearFocus() {
        // Gui.setScreen clears focus before calling removed(), including on keyboard activation.
        remember();
        super.clearFocus();
    }

    @Override protected final void init() {
        controls.clear();
        primary = null;
        buildPanel();
    }

    protected abstract void buildPanel();

    @Override protected void setInitialFocus() {
        var target = controls.get(remembered);
        if (target == null || !target.active || !target.visible) target = controls.get(primary);
        if (target != null && target.active && target.visible
                && (remembered != null || minecraft.getLastInputType().isKeyboard())) {
            setInitialFocus(target);
            if (target == controls.get(remembered) && target instanceof EditBox field
                    && field.getValue().equals(editing)) field.moveCursorTo(caret, false);
        } else {
            super.setInitialFocus();
        }
    }

    @Override public void removed() {
        remember();
        art.close();
        super.removed();
    }
}
