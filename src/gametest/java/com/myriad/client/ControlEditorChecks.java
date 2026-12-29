package com.myriad.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.MyriadClient;
import com.myriad.client.gui.ClientOptionsScreen;
import com.myriad.client.gui.SkillKeyScreen;
import com.myriad.client.hud.HudEditSession;
import com.myriad.client.hud.HudLayoutConfig.Element;
import com.myriad.client.hud.HudPreview;
import com.myriad.client.hud.HudProfiles;
import com.myriad.client.input.BindingProfiles;
import com.myriad.client.input.SkillKeyDraft;
import com.myriad.client.state.ClientPreferences;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.contents.TranslatableContents;

/** Physical client only. All test layouts and slots live in a throwaway directory. */
public final class ControlEditorChecks {
    private ControlEditorChecks() {}

    public static void verify(ClientAssertions check) {
        try {
            var dir = Files.createTempDirectory("myriad-editor-checks-");
            try {
                keys(check, dir);
                preferences(check);
                hud(check, dir);
            } finally {
                try (var entries = Files.walk(dir)) {
                    for (var p : entries.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
                }
            }
        } catch (IOException exception) {
            throw new AssertionError(exception);
        }
    }

    private static void keys(ClientAssertions check, Path dir) throws IOException {
        var options = Minecraft.getInstance().options;
        var mappings = Arrays.asList(options.keyMappings);
        var original = mappings.stream().map(KeyMappingHelper::getBoundKeyOf).toList();
        var file = options.getFile().toPath();
        var backup = Files.exists(file) ? Files.readAllBytes(file) : null;
        var slots = new BindingProfiles(dir);
        try {
            var draft = SkillKeyDraft.editor(options);
            var before = draft.snapshot();
            for (var busy : List.of(options.keyHotbarSlots[0], options.keyAttack, options.keyUp, options.keyDebugModifier)) {
                var key = KeyMappingHelper.getBoundKeyOf(busy);
                draft.choose(0, key);
                check.assertTrue(!draft.valid() && draft.conflict(0) != null && !draft.applyEditor(slots),
                        "An occupied vanilla binding blocks application: " + busy.getName());
            }
            draft.revert();
            check.assertTrue(before.equals(draft.snapshot()) && !draft.changed(), "Cancel restores every draft binding");
            for (var preset : SkillKeyDraft.Preset.values()) {
                draft.preset(preset);
                check.assertTrue(draft.valid(), "Presets choose only available keys: " + preset);
            }
            var mouse = InputConstants.Type.MOUSE.getOrCreate(InputConstants.MOUSE_BUTTON_4);
            var other = InputConstants.Type.MOUSE.getOrCreate(InputConstants.MOUSE_BUTTON_5);
            draft.choose(0, mouse);
            draft.choose(1, other);
            var sample = draft.snapshot();
            for (int slot = 1; slot <= BindingProfiles.LIMIT; slot++) {
                slots.save(slot, sample);
                check.assertTrue(slots.load(slot, draft.actions()).equals(sample), "Portable side buttons " + slot);
            }
            boolean overflow = false;
            try { slots.save(11, sample); }
            catch (IllegalArgumentException expected) { overflow = true; }
            check.assertTrue(overflow, "Exactly ten personal slots");
            String header = "MYRIAD-KEYS-1 ";
            for (String code : List.of("say hello", header + "{\"key.attack\":\"key.keyboard.a\"}",
                    header + "{\"key.myriad.skill_q\":\"key.mouse.999\"}",
                    header + "{\"key.myriad.skill_q\":\"/say x\"}",
                    header + "{\"key.myriad.skill_q\":\"key.keyboard.r\",\"key.myriad.skill_q\":\"key.keyboard.g\"}",
                    header + "{\"key.myriad.skill_q\":true}", header + "{}" + " ".repeat(8192))) {
                boolean rejected = false;
                try { draft.preview(BindingProfiles.decode(code, draft.actions())); }
                catch (IOException expected) { rejected = true; }
                check.assertTrue(rejected && draft.snapshot().equals(sample), "Invalid preset rejected atomically");
            }
            check.assertTrue(original.equals(mappings.stream().map(KeyMappingHelper::getBoundKeyOf).toList()),
                    "Editing, copying and importing leave all registrations intact");
            draft.revert();
            var free = draft.recommend(0);
            check.assertTrue(free != null && draft.owners(free).isEmpty(), "Recommendation is genuinely available");
            draft.choose(0, free);
            check.assertTrue(draft.applyEditor(slots), "Apply one isolated binding");
            var rollback = SkillKeyDraft.editor(options);
            rollback.preview(slots.load(0, rollback.actions()));
            check.assertTrue(rollback.snapshot().equals(before), "Previous assignment preserved for review");
            for (int i = 0; i < mappings.size(); i++) {
                if (!mappings.get(i).getName().equals("key.myriad.skill_q")) {
                    check.assertTrue(original.get(i).equals(KeyMappingHelper.getBoundKeyOf(mappings.get(i))),
                            "No other mapping was replaced: " + mappings.get(i).getName());
                }
            }
            var lobbyKey = InputConstants.Type.KEYBOARD.getOrCreate(InputConstants.KEY_H);
            MyriadClient.KEY_LOBBY.setKey(lobbyKey);
            KeyMapping.resetMapping();
            var change = SkillKeyDraft.editor(options);
            int lobby = change.ownerSlot(lobbyKey);
            check.assertTrue(lobby >= 0 && change.owners(lobbyKey).size() == 1 && change.conflict(lobby) == null,
                    "F3 + H does not occupy the lobby shortcut H");
            var alternate = change.recommend(lobby);
            check.assertTrue(alternate != null, "Available alternate for lobby shortcut");
            change.choose(lobby, alternate);
            check.assertTrue(change.applyEditor(slots), "Rebind lobby to a free key");
            var restore = SkillKeyDraft.editor(options);
            restore.preview(slots.load(0, restore.actions()));
            check.assertTrue(restore.valid() && restore.applyEditor(slots) && MyriadClient.KEY_LOBBY.matches(lobbyKey),
                    "Restore the prior lobby shortcut even when F3 + H is registered");
        } finally {
            for (int i = 0; i < mappings.size(); i++) {
                var key = original.get(i);
                if (!key.equals(KeyMappingHelper.getBoundKeyOf(mappings.get(i)))) mappings.get(i).setKey(key);
            }
            KeyMapping.resetMapping();
            if (backup == null) Files.deleteIfExists(file);
            else Files.write(file, backup);
        }
    }

    private static Button button(SkillKeyScreen screen, String id) {
        for (var child : screen.children()) {
            if (child instanceof Button b && b.getMessage().getContents() instanceof TranslatableContents text
                    && text.getKey().equals("myriad.bindings." + id)) return b;
        }
        throw new AssertionError("Missing binding control " + id);
    }

    private static void preferences(ClientAssertions check) {
        var screen = new SkillKeyScreen(new ClientOptionsScreen(null), null);
        var enter = new KeyEvent(InputConstants.KEY_RETURN, 0, 0);
        screen.init(320, 240);
        try {
            button(screen, "suggest").onPress(enter);
            button(screen, "advanced").onPress(enter);
            check.assertTrue(!button(screen, "map_toggle").active, "A pending rebind cannot open a second settings draft");
            button(screen, "revert").onPress(enter);
            button(screen, "advanced").onPress(enter);
            check.assertTrue(button(screen, "map_toggle").active, "Settings shortcuts return after reverting keys");
        } finally { screen.removed(); }
    }

    private static void hud(ClientAssertions check, Path dir) throws IOException {
        var prefs = new ClientPreferences(dir, 640, 360);
        var original = prefs.snapshot();
        for (int width : new int[]{320, 640, 854, 1280}) {
            int height = width == 320 ? 240 : 360;
            var session = new HudEditSession(original);
            for (var scene : HudPreview.Scene.values()) {
                session.viewport(width, height, scene);
                for (var preset : HudProfiles.Preset.values()) {
                    session.restore(HudProfiles.preset(preset));
                    for (var e : Element.values()) {
                        var b = session.preview().box(e);
                        check.assertTrue(b.w() > 0 && b.h() > 0 && b.x() >= 0 && b.y() >= 0
                                && b.x() + b.w() <= width && b.y() + b.h() <= height,
                                "Synthetic bounds: " + width + " " + scene + " " + preset + " " + e);
                    }
                }
            }
            session.restore(original);
            session.select(Element.INFO, false);
            session.select(Element.TEAM, true);
            session.beginDrag(Element.INFO);
            session.drag(6, 4, false, false);
            session.drag(12, 10, false, false);
            session.finishDrag();
            var moved = session.snapshot();
            check.assertTrue(!moved.get(Element.INFO).equals(original.get(Element.INFO))
                    && !moved.get(Element.TEAM).equals(original.get(Element.TEAM)), "Move both selected items");
            session.step(false);
            check.assertTrue(session.snapshot().equals(original), "One undo restores one complete drag");
            session.step(true);
            check.assertTrue(session.snapshot().equals(moved), "Redo restores the full group");
            session.lock();
            session.scale(.05f);
            session.restore(HudProfiles.preset(HudProfiles.Preset.LARGE));
            check.assertTrue(session.state(Element.INFO).equals(moved.get(Element.INFO))
                    && session.state(Element.TEAM).equals(moved.get(Element.TEAM)), "Lock protects selected items");
            session.lock();
            session.select(Element.INFO, false);
            check.assertTrue(session.exact(20, 20, 100) && !session.exact(width, 20, 100), "Coordinate limits");
            var b = session.preview().box(Element.INFO);
            session.beginDrag(Element.INFO);
            session.drag(width / 2 - b.x() - b.w() / 2 - 1, 1, true, false);
            check.assertTrue(session.guideX() == width / 2, "Center line alignment");
            session.drag(3, 1, false, true);
            check.assertTrue(session.guideX() < 0 && session.guideY() < 0, "Temporary free drag bypasses all snapping");
            session.finishDrag();
            session.select(Element.WORLD_BARS, false);
            session.toggle();
            session.scale(.5f);
            check.assertTrue(session.state(Element.WORLD_BARS).scale() == 1 && !session.state(Element.WORLD_BARS).visible(),
                    "Projected bars change visibility only");
            check.assertTrue(prefs.snapshot().equals(original), "Cancelled simulation is detached");
        }
        var session = new HudEditSession(original);
        session.scale(.25f);
        var rollback = dir.resolve("previous.json");
        check.assertTrue(session.apply(prefs, rollback) && HudProfiles.load(rollback).equals(original)
                && new ClientPreferences(dir,640,360).snapshot().equals(session.snapshot()), "Apply persists and keeps backup");
        var blocked = dir.resolve("blocked");
        Files.writeString(blocked, "file");
        var retry = new HudEditSession(prefs.snapshot());
        retry.restore(HudProfiles.preset(HudProfiles.Preset.MINIMAL));
        check.assertTrue(!retry.apply(prefs, blocked.resolve("previous.json")) && retry.changed()
                && prefs.snapshot().equals(session.snapshot()), "Backup failure keeps both the draft and live preferences");
        var file = dir.resolve("myriad-client.json");
        var external = Files.readString(file) + "\n";
        Files.writeString(file, external);
        var previous = Files.readAllBytes(rollback);
        check.assertTrue(!retry.apply(prefs, rollback) && retry.changed() && prefs.snapshot().equals(session.snapshot())
                && Files.readString(file).equals(external) && Arrays.equals(Files.readAllBytes(rollback), previous),
                "External preferences change preserves the main file and the exact prior rollback bytes");
        var empty = dir.resolve("first-rollback.json");
        check.assertTrue(!retry.apply(prefs, empty) && Files.notExists(empty),
                "A failed initial apply cannot leave a new rollback file");
    }
}
