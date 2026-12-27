package com.myriad.client.gui;

import com.myriad.client.gui.astral.Astral;
import com.myriad.client.gui.lobby.LobbyTheme;
import com.myriad.client.hud.HudProfiles;
import com.myriad.client.state.ClientPreferences;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** A small native dialog, using fixed local paths. No clipboard or remote layout reads. */
final class HudProfilesScreen extends Screen {
    private final HudEditorScreen editor;
    private int left, top, w;
    private Component feedback;

    HudProfilesScreen(HudEditorScreen editor) {
        super(label("profiles"));
        this.editor = editor;
    }

    private static Component label(String key, Object... args) {
        return Component.translatable("myriad.options.layouts." + key, args);
    }
    private void add(Component title, int x, int y, int width, Runnable action) {
        addRenderableWidget(LobbyTheme.button(x, y, width, 16, title, b -> action.run()));
    }

    @Override protected void init() {
        w = Math.min(350, width - 20);
        left = (width - w) / 2;
        top = (height - 168) / 2;
        int i = 0;
        for (var preset : HudProfiles.Preset.values()) {
            add(label(preset.name().toLowerCase(Locale.ROOT)), left + i++ * w / 4, top + 20, w / 4 - 2,
                    () -> { editor.restoreLayout(HudProfiles.preset(preset)); onClose(); });
        }
        Path dir = minecraft.gameDirectory.toPath().resolve("config");
        for (int slot = 0; slot < 4; slot++) {
            int row = top + 41 + slot * 19;
            boolean portable = slot == 3;
            Path target = dir.resolve(portable ? "myriad-hud.json" : "myriad-hud-" + (slot + 1) + ".json");
            add(label(portable ? "export" : "save", slot + 1), left, row, w / 2 - 1, () -> save(target));
            add(label(portable ? "import" : "load", slot + 1), left + w / 2 + 1, row, w / 2 - 1, () -> load(target));
        }
        add(Component.translatable("gui.done"), left + w / 4, top + 148, w / 2, this::onClose);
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
            HudProfiles.save(target, ClientPreferences.get().snapshot());
            feedback = label("saved", target.getFileName());
        } catch (IOException ex) { feedback = label("error", target.getFileName()); }
    }

    private void load(Path target) {
        try {
            editor.restoreLayout(HudProfiles.load(target));
            onClose();
        } catch (IOException ex) { feedback = label("error", target.getFileName()); }
    }

    @Override public void onClose() { minecraft.gui.setScreen(editor); }
    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float dt) {
        Astral.panel(g, left - 6, top - 4, w + 12, 175);
        g.centeredText(font, getTitle(), width / 2, top + 6, Astral.GOLD);
        g.centeredText(font, feedback == null ? Component.literal("config/myriad-hud.json") : feedback,
                width / 2, top + 123, Astral.MUTED);
        super.extractRenderState(g, mx, my, dt);
    }
}
