package com.myriad.client.gui;

import com.myriad.client.gui.polish.PageArt;
import com.myriad.client.gui.polish.PanelScreen;
import com.myriad.client.gui.polish.PolishButton.Kind;
import com.myriad.client.hud.HudProfiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.network.chat.Component;
import static com.myriad.client.gui.polish.PolishDraw.*;

/** Explicit slot exports use the editor draft. Selecting a preset is an undoable draft edit. */
final class HudProfilesScreen extends PanelScreen {
    private final HudEditorScreen editor;
    private int left, top, w, row;
    private Component feedback;
    private boolean error;

    HudProfilesScreen(HudEditorScreen editor) {
        super(label("profiles"), null);
        this.editor = editor;
    }
    private static Component label(String key, Object... args) {
        return Component.translatable("myriad.options.layouts." + key, args);
    }
    private void button(String id, Component title, int x, int y, int width, Runnable action) {
        place(id, ui.button(x, y, width, row - 3, title, Kind.SECONDARY, action));
    }

    @Override protected void buildPanel() {
        w = Math.min(510, width - 32);
        row = Math.clamp((height - 44) / 9, 17, 26);
        left = (width - w) / 2;
        top = (height - row * 9 - 24) / 2;
        int y = top + 24, cell = (w + 3) / 5;
        for (var preset : HudProfiles.Preset.values()) {
            int i = preset.ordinal();
            String id = preset.name().toLowerCase(Locale.ROOT);
            button(id, label(id), left + i % 5 * cell, y + i / 5 * row, cell - 3,
                    () -> { editor.restoreLayout(HudProfiles.preset(preset)); onClose(); });
        }
        button("previous", HudEditorScreen.t("previous"), left + 2 * cell, y + row, w - 2 * cell,
                () -> load(editor.backup()));
        Path dir = minecraft.gameDirectory.toPath().resolve("config");
        int half = (w - 4) / 2;
        for (int slot = 0; slot < 4; slot++) {
            int line = y + row * (slot + 3);
            boolean portable = slot == 3;
            Path target = dir.resolve(portable ? "myriad-hud.json" : "myriad-hud-" + (slot + 1) + ".json");
            button("save" + slot, label(portable ? "export" : "save", slot + 1), left, line, half, () -> save(target));
            button("load" + slot, label(portable ? "import" : "load", slot + 1), left + half + 4,
                    line, half, () -> load(target));
        }
        button("back", Component.translatable("gui.back"), left + (w - half) / 2, y + 8 * row, half, this::onClose);
        primary("classic");
    }

    private void save(Path target) {
        if (Files.exists(target)) minecraft.gui.setScreen(new ConfirmScreen(ok -> {
            if (ok) write(target);
            minecraft.gui.setScreen(this);
        }, label("overwrite"), Component.literal(target.getFileName().toString())));
        else write(target);
    }

    private void write(Path target) {
        try {
            HudProfiles.save(target, editor.draft());
            feedback = label("saved", target.getFileName().toString());
            error = false;
        } catch (IOException ex) { failed(target); }
    }

    private void failed(Path target) {
        feedback = label("error", target.getFileName().toString());
        error = true;
    }

    private void load(Path target) {
        try {
            editor.restoreLayout(HudProfiles.load(target));
            onClose();
        } catch (IOException ex) { failed(target); }
    }

    @Override public void onClose() { minecraft.gui.setScreen(editor); }
    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float dt) {
        art.draw(g, width, height, PageArt.Theme.SETTINGS);
        panel(g, left - 9, top - 6, w + 18, row * 9 + 36);
        text(g, title, left, top + 6, w, GOLD);
        text(g, HudEditorScreen.t("profile_hint"), left, top + 26 + row * 2, w, JADE);
        text(g, feedback == null ? Component.literal("config/myriad-hud.json") : feedback,
                left, top + 26 + row * 7, w, error ? DANGER : MUTED);
        super.extractRenderState(g, mx, my, dt);
    }
}
