package com.myriad.client.gui.astral;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import static com.myriad.client.gui.astral.Astral.*;
import static com.myriad.client.gui.astral.WorldBrowser.tr;

/** A guided entry into the native creation form. No preset bypasses advanced settings or grants commands. */
final class WorldPresets extends Screen {
    private static final String[] MODES = {"normal", "myriad", "custom"};
    private final WorldBrowser browser;
    private int selected, unit, start, left, span, gap;
    private String seed = "";

    WorldPresets(WorldBrowser browser) {
        super(Component.translatable("selectWorld.create"));
        this.browser = browser;
    }

    @Override public void onClose() { minecraft.gui.setScreen(browser); }

    @Override protected void init() {
        unit = Math.clamp(height / 12, 16, 42);
        gap = Math.max(4, unit / 4);
        span = Math.min(width - 8 * gap, unit * 22);
        start = (height - 8 * unit) / 2;
        left = (width - span) / 2;
        int w = (span - gap * 2) / 3;
        for (int i = 0; i < MODES.length; i++) {
            int mode = i;
            addRenderableWidget(new AstralButton(left + (w + gap) * i, start + unit * 2, w, unit,
                    tr(MODES[i]), selected == i, () -> { selected = mode; rebuildWidgets(); }));
        }
        if (selected == 2) {
            var box = addRenderableWidget(new EditBox(font, left + gap, start + unit * 5, span - 2 * gap, unit, tr("seed")));
            box.setMaxLength(128);
            box.setValue(seed);
            box.setHint(tr("seed"));
            box.setResponder(v -> seed = v);
        }
        int bw = (span - gap) / 2;
        addRenderableWidget(new AstralButton(left, start + unit * 7, bw, unit, CommonComponents.GUI_BACK, false, this::onClose));
        addRenderableWidget(new AstralButton(left + bw + gap, start + unit * 7, bw, unit, tr("configure"), true, this::configure));
    }

    private void configure() {
        CreateWorldScreen.openFresh(minecraft, () -> minecraft.gui.setScreen(this));
        if (selected == 2 && !seed.isBlank() && minecraft.gui.screen() instanceof CreateWorldScreen form) {
            form.getUiState().setSeed(seed);
        }
    }

    @Override public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float dt) {
        scene(g, "title", width, height);
        g.fill(0, 0, width, height, 0xbd080f20);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float dt) {
        panel(g, left - 2 * gap, start - unit / 2, span + 4 * gap, 9 * unit);
        label(g, heading(getTitle()), width / 2, start + unit, span, Math.max(1.4F, unit * .09F), GOLD);
        float scale = Math.max(1f, unit / 22f);
        var lines = font.split(body(tr(MODES[selected] + "_help")), (int)((span - 2 * gap) / scale));
        int y = 0;
        g.pose().pushMatrix().translate(left + gap, start + unit * 3 + gap).scale(scale, scale);
        for (var line : lines) {
            g.text(font, line, 0, y, WHITE, false);
            y += 11;
        }
        g.pose().popMatrix();
        super.extractRenderState(g, mx, my, dt);
    }
}
