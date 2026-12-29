package com.myriad.client.gui;

import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.client.ClientAssertions;
import com.myriad.client.gui.polish.PolishSearch;
import com.myriad.client.gui.polish.PolishSlider;
import com.myriad.client.state.ClientPreferences;
import com.myriad.client.state.ClientPreferences.Option;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

/** Use the real client controls without switching screens or writing the installation's preferences. */
public final class SettingsInteractionChecks {
    private static final String UX = "myriad.settingsUx.";
    private static final String SETTINGS = "myriad.settings461.";
    private static final KeyEvent ENTER = new KeyEvent(InputConstants.KEY_RETURN, 0, 0);

    private SettingsInteractionChecks() {}

    public static void verify(ClientAssertions check) {
        try {
            Path dir = Files.createTempDirectory("myriad-settings-ui-");
            try {
                var prefs = new ClientPreferences(dir, 640, 360);
                var empty = new ClientOptionsScreen(null, prefs);
                empty.init(320, 240);
                try { check.assertTrue(!button(empty, UX + "clearPins").active, "No reset action for an empty pin list"); }
                finally { empty.removed(); }
                search(check, prefs);
                saves(check, prefs, dir.resolve("myriad-client.json"));
                var readOnly = new ClientOptionsScreen(null, new ClientPreferences(dir, 320, 240));
                readOnly.init(320, 240);
                try {
                    check.assertTrue(!button(readOnly, UX + "readOnly").active, "Unsupported formats cannot offer Apply");
                } finally { readOnly.removed(); }
            } finally {
                try (var files = Files.list(dir)) {
                    for (Path file : files.toList()) Files.delete(file);
                }
                Files.delete(dir);
            }
        } catch (IOException e) { throw new AssertionError(e); }
    }

    // CLIENT_STARTED can precede the first resource reload. Measure the actual localized glyphs.
    public static void narrow(ClientAssertions check) {
        var prefs = ClientPreferences.get();
        var screen = new ClientOptionsScreen(null, prefs);
        screen.init(320, 240);
        try {
            var font = Minecraft.getInstance().font;
            for (String id : List.of("skill_keys", "editor")) {
                var action = button(screen, UX + "action." + id);
                var title = button(screen, UX + "label." + id);
                check.assertTrue(action.active && !action.getMessage().getString().equals("›")
                                && font.width(action.getMessage()) <= action.getWidth() - 4,
                        "Entry has a legible action at 320 logical pixels " + id);
                check.assertTrue(title.getHeight() >= 20 && font.width(title.getMessage()) <= title.getWidth() - 20,
                        "Single-line entry labels retain the full hit area " + id);
            }

            check.assertTrue(!button(screen, SETTINGS + "apply").active, "No save action for a clean draft");
            check.assertTrue(!button(screen, UX + "clear").active, "Empty query has no clear action");
        } finally { screen.removed(); }
    }

    private static void search(ClientAssertions check, ClientPreferences prefs) {
        var screen = new ClientOptionsScreen(null, prefs);
        screen.init(640, 360);
        try {
            var field = field(screen);
            screen.setFocused(field);
            field.setValue("caera");
            field.moveCursorTo(2, false);
            field.insertText("m");
            screen.tick();
            check.assertTrue(field == field(screen) && field.isFocused() && field.getCursorPosition() == 3
                    && field.getValue().equals("camera"), "Filtering preserves mid-word cursor and keyboard focus");
            screen.keyPressed(ENTER);
            check.assertTrue(screen.getFocused() instanceof PolishSlider, "Enter moves directly to the matching slider");
            screen.keyPressed(new KeyEvent(InputConstants.KEY_LEFT, 0, 0));
            check.assertTrue(button(screen, UX + "applyDraft").active && prefs.value(Option.CAMERA) == 100,
                    "Keyboard edits stay in the draft");
            screen.onClose();
            check.assertTrue(field(screen).getValue().equals("camera"), "Back restores results and search term");
            var clear = button(screen, UX + "clear");
            var click = new MouseButtonEvent(clear.getX() + 4, clear.getY() + 4,
                    new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
            screen.mouseClicked(click, false);
            screen.mouseReleased(click);
            check.assertTrue(field(screen).isFocused() && field(screen).getValue().isEmpty()
                    && !button(screen, UX + "clear").active, "A pointer clear leaves the live search field focused");
            check.assertTrue(button(screen, UX + "action.editor").active, "Clear restores the previous category");
            field(screen).setValue("does-not-match-any-setting");
            screen.tick();
            check.assertTrue(screen.keyPressed(ENTER) && field(screen).isFocused() && !screen.modal(),
                    "Enter on an empty result does not leave settings or mutate the draft");
            screen.keyPressed(new KeyEvent(InputConstants.KEY_ESCAPE, 0, 0));
            check.assertTrue(field(screen).getValue().isEmpty() && field(screen).isFocused(),
                    "Escape clears an unsuccessful query and keeps keyboard input");
            button(screen, SETTINGS + "undo").onPress(ENTER);
            check.assertTrue(screen.modal() && button(screen, SETTINGS + "discard").active,
                    "Cancel cannot silently discard an edit");
            button(screen, SETTINGS + "stay").onPress(ENTER);
            check.assertTrue(!screen.modal() && button(screen, UX + "applyDraft").active,
                    "Keep editing restores the draft");
        } finally { screen.removed(); }
    }

    private static void saves(ClientAssertions check, ClientPreferences prefs, Path file) throws IOException {
        var screen = new ClientOptionsScreen(null, prefs);
        screen.init(640, 360);
        try {
            var field = field(screen);
            screen.setFocused(field);
            field.setValue("jtzd");
            screen.tick();
            screen.keyPressed(ENTER);
            var left = new KeyEvent(InputConstants.KEY_LEFT, 0, 0);
            screen.keyPressed(left);
            button(screen, UX + "revert").onPress(ENTER);
            check.assertTrue(!button(screen, SETTINGS + "apply").active && Files.notExists(file),
                    "Revert a single value before committing without writing the file");
            var slider = screen.children().stream().filter(PolishSlider.class::isInstance).map(PolishSlider.class::cast)
                    .filter(s -> s.getMessage().getString().equals(Component.translatable(
                            SETTINGS + "camera").getString())).findFirst().orElseThrow();
            slider.keyPressed(left);
            button(screen, UX + "applyDraft").onPress(ENTER);
            check.assertTrue(!button(screen, SETTINGS + "saved").active && prefs.value(Option.CAMERA) == 99,
                    "Only a successful write displays Applied and prevents repeats");
            var saved = Files.readString(file);
            var query = field(screen);
            screen.setFocused(query);
            query.setValue("camera");
            screen.tick();
            screen.keyPressed(ENTER);
            screen.keyPressed(left);
            check.assertTrue(button(screen, UX + "applyDraft").active && saved.equals(Files.readString(file)),
                    "A fresh edit immediately displaces the previous Applied status");
            Files.writeString(file, "{\"version\":999,\"options\":{}}");
            button(screen, UX + "applyDraft").onPress(ENTER);
            check.assertTrue(screen.modal() && prefs.value(Option.CAMERA) == 99, "Failure retains the last saved value");
            button(screen, SETTINGS + "close").onPress(ENTER);
            check.assertTrue(button(screen, SETTINGS + "retry").active && button(screen, UX + "revert").active,
                    "Failure keeps an editable draft with retry and revert");
        } finally { screen.removed(); }
    }

    private static PolishSearch field(ClientOptionsScreen screen) {
        return screen.children().stream().filter(PolishSearch.class::isInstance).map(PolishSearch.class::cast)
                .findFirst().orElseThrow();
    }

    private static Button button(ClientOptionsScreen screen, String key) {
        for (var child : screen.children()) {
            if (child instanceof Button button && button.visible
                    && button.getMessage().getContents() instanceof TranslatableContents t && key.equals(t.getKey()))
                return button;
        }
        throw new AssertionError("Missing settings control " + key);
    }
}
