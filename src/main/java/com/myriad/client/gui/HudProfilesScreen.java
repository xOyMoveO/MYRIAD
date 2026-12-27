package com.myriad.client.gui;

import com.myriad.client.gui.lobby.LobbyTheme;
import com.myriad.client.gui.lobby.MenuMotion;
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
    private final long openedAtMs = MenuMotion.nowMs();
    private int left, top, w, h;
    private Component feedback;

    HudProfilesScreen(HudEditorScreen editor) {
        super(label("profiles"));
        this.editor = editor;
    }

    private static Component label(String key, Object... args) {
        return Component.translatable("myriad.options.layouts." + key, args);
    }
    private void add(Component title, int x, int y, int width, boolean primary, Runnable action) {
        addRenderableWidget(primary
                ? LobbyTheme.primaryButton(x, y, width, 18, title, b -> action.run())
                : LobbyTheme.button(x, y, width, 18, title, b -> action.run()));
    }

    @Override protected void init() {
        w = Math.min(376, width - 20);
        h = 204;
        left = (width - w) / 2;
        top = (height - h) / 2;
        int x = left + 12, inner = w - 24;
        int i = 0;
        for (var preset : HudProfiles.Preset.values()) {
            int pw = (inner - 9) / 4;
            add(label(preset.name().toLowerCase(Locale.ROOT)), x + i++ * (pw + 3), top + 32, pw, false,
                    () -> { editor.restoreLayout(HudProfiles.preset(preset)); onClose(); });
        }
        Path dir = minecraft.gameDirectory.toPath().resolve("config");
        int half = (inner - 4) / 2;
        for (int slot = 0; slot < 4; slot++) {
            int row = top + 58 + slot * 22;
            boolean portable = slot == 3;
            Path target = dir.resolve(portable ? "myriad-hud.json" : "myriad-hud-" + (slot + 1) + ".json");
            add(label(portable ? "export" : "save", slot + 1), x, row, half, false, () -> save(target));
            add(label(portable ? "import" : "load", slot + 1), x + half + 4, row, half, false, () -> load(target));
        }
        add(Component.translatable("gui.done"), left + (w - half) / 2, top + h - 27, half, true, this::onClose);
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
        LobbyTheme.beginFloating(g, openedAtMs, width, height);
        LobbyTheme.panel(g, false, left, top, w, h);
        LobbyTheme.header(g, font, left, top, w, getTitle(), null, 0);
        LobbyTheme.subpanel(g, left + 10, top + 54, w - 20, 94, false);
        LobbyTheme.divider(g, left + 10, top + h - 34, w - 20);
        g.centeredText(font, feedback == null ? Component.literal("config/myriad-hud.json") : feedback,
                width / 2, top + 153, feedback == null ? LobbyTheme.MUTED : LobbyTheme.JADE);
        super.extractRenderState(g, mx, my, dt);
        LobbyTheme.endFloating(g);
    }
}
