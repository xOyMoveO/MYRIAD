package com.myriad.client.gui.polish;

import com.myriad.client.audio.PanelAudio;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Explicit opt-in. Widget instances belong to a single layout; focus belongs to the logical action. */
public abstract class PanelScreen extends Screen implements PanelAudio.Page {
    protected final PolishControls ui = new PolishControls(PanelScreen::sound);
    protected final PageArt art = new PageArt();
    private final Map<String, AbstractWidget> controls = new LinkedHashMap<>();
    private final PanelAudio.Scene scene;
    private String remembered, primary;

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

    private void remember() {
        var current = getFocused();
        if (current == null) return;
        for (var entry : controls.entrySet())
            if (entry.getValue() == current) remembered = entry.getKey();
    }

    @Override protected void rebuildWidgets() {
        remember();
        super.rebuildWidgets();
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
