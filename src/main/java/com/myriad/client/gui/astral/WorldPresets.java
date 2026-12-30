package com.myriad.client.gui.astral;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.AlertScreen;
import net.minecraft.client.gui.screens.GenericMessageScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;

import static com.myriad.client.gui.astral.Astral.*;
import static com.myriad.client.gui.astral.WorldBrowser.tr;

/** Standard and custom worlds use vanilla generation. MYRIAD makes a fresh copy of the built-in map. */
final class WorldPresets extends Screen {
    private static final String[] MODES = {"normal", "myriad", "custom"};
    private static final int MYRIAD = 1;
    private final WorldBrowser browser;
    private int selected, unit, start, left, span, gap;
    private String seed = "";
    private String worldName = tr("default_name").getString();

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
        if (selected == MYRIAD) {
            int labelWidth = font.width(Component.translatable("selectWorld.enterName")) + gap * 2;
            var box = addRenderableWidget(new EditBox(font, left + gap + labelWidth, start + unit * 6 - gap,
                    span - 2 * gap - labelWidth, unit, Component.translatable("selectWorld.enterName")));
            box.setMaxLength(48);
            box.setValue(worldName);
            box.setHint(tr("default_name"));
            box.setResponder(value -> worldName = value);
        } else if (selected == 2) {
            var box = addRenderableWidget(new EditBox(font, left + gap, start + unit * 5, span - 2 * gap, unit, tr("seed")));
            box.setMaxLength(128);
            box.setValue(seed);
            box.setHint(tr("seed"));
            box.setResponder(v -> seed = v);
        }
        int bw = (span - gap) / 2;
        addRenderableWidget(new AstralButton(left, start + unit * 7, bw, unit, CommonComponents.GUI_BACK, false, this::onClose));
        addRenderableWidget(new AstralButton(left + bw + gap, start + unit * 7, bw, unit,
                tr(selected == MYRIAD ? "create_map" : "configure"), true, this::configure));
    }

    private void configure() {
        if (selected == MYRIAD) {
            createMap();
            return;
        }
        CreateWorldScreen.openFresh(minecraft, () -> minecraft.gui.setScreen(this));
        if (selected == 2 && !seed.isBlank() && minecraft.gui.screen() instanceof CreateWorldScreen form) {
            form.getUiState().setSeed(seed);
        }
    }

    private void createMap() {
        var loading = new GenericMessageScreen(tr("creating_map"));
        var saves = minecraft.getLevelSource().getBaseDir();
        String name = worldName.isBlank() ? tr("default_name").getString() : worldName.strip();
        minecraft.gui.setScreen(loading);
        CompletableFuture.supplyAsync(() -> {
            try {
                return BundledWorld.create(saves, name);
            } catch (IOException error) {
                throw new CompletionException(error);
            }
        }, Util.ioPool()).whenCompleteAsync((id, error) -> {
            if (minecraft.gui.screen() != loading) return;
            if (error != null) {
                LogUtils.getLogger().error("Cannot create bundled MYRIAD world", error);
                minecraft.gui.setScreen(new AlertScreen(() -> minecraft.gui.setScreen(this),
                        tr("create_failed"), tr("create_failed_help")));
                return;
            }
            minecraft.createWorldOpenFlows().openWorld(id, () -> minecraft.gui.setScreen(browser));
        }, minecraft);
    }

    @Override public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float dt) {
        scene(g, "title", width, height);
        g.fill(0, 0, width, height, 0xbd080f20);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float dt) {
        panel(g, left - 2 * gap, start - unit / 2, span + 4 * gap, 9 * unit);
        label(g, heading(getTitle()), width / 2, start + unit, span, Math.max(1.4F, unit * .09F), GOLD);
        float scale = Math.max(1f, Math.min(unit / 22f, (span - 2 * gap) / 260f));
        var lines = font.split(body(tr(MODES[selected] + "_help")), (int)((span - 2 * gap) / scale));
        int y = 0;
        g.pose().pushMatrix().translate(left + gap, start + unit * 3 + gap).scale(scale, scale);
        for (var line : lines) {
            g.text(font, line, 0, y, WHITE, false);
            y += 11;
        }
        g.pose().popMatrix();
        if (selected == MYRIAD) {
            g.text(font, Component.translatable("selectWorld.enterName"), left + gap,
                    start + unit * 6 - gap + (unit - font.lineHeight) / 2, GOLD, false);
        }
        super.extractRenderState(g, mx, my, dt);
    }
}
