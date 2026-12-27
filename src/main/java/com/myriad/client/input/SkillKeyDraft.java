package com.myriad.client.input;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.InputConstants.Key;
import com.myriad.client.overlay.KeyHintOverlay;
import com.myriad.client.state.ClientPreferences;
import com.myriad.client.state.ClientPreferences.KeyGuide;
import java.io.IOException;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Options;
import net.minecraft.network.chat.Component;

/** A local edit session. Existing bindings are read-only, including ones changed while this screen was open. */
public final class SkillKeyDraft {
    private static final int[] ALTERNATES = { InputConstants.KEY_R, InputConstants.KEY_Y, InputConstants.KEY_U,
            InputConstants.KEY_K, InputConstants.KEY_M, InputConstants.KEY_N, InputConstants.KEY_I,
            InputConstants.KEY_COMMA, InputConstants.KEY_PERIOD, InputConstants.KEY_SEMICOLON };
    private final Options options;
    private final List<Key> original;
    private final Key[] draft;

    public SkillKeyDraft(Options options) {
        this.options = options;
        original = read();
        draft = original.toArray(Key[]::new);
        for (int i = 0; i < draft.length; i++) {
            if (!editable(i)) continue;
            suggest(i, KeyHintOverlay.skills().get(i).suggestion());
            for (int code : ALTERNATES) {
                if (!draft[i].equals(InputConstants.UNKNOWN)) break;
                suggest(i, code);
            }
        }
    }

    private static List<Key> read() {
        return KeyHintOverlay.skills().stream().map(s -> KeyMappingHelper.getBoundKeyOf(s.binding())).toList();
    }

    public Key current(int slot) { return original.get(slot); }
    public Key proposed(int slot) { return draft[slot]; }
    public boolean editable(int slot) { return current(slot).equals(InputConstants.UNKNOWN); }
    public void choose(int slot, Key key) { if (editable(slot)) draft[slot] = key; }

    private void suggest(int slot, int code) {
        choose(slot, InputConstants.Type.KEYBOARD.getOrCreate(code));
        if (conflict(slot) != null) choose(slot, InputConstants.UNKNOWN);
    }

    public Component conflict(int slot) {
        var key = draft[slot];
        if (key.equals(InputConstants.UNKNOWN)) return null;
        for (int i = 0; i < draft.length; i++) {
            if (slot != i && key.equals(draft[i])) return SkillKeyGuide.label("slot" + i);
        }
        for (var mapping : options.keyMappings) {
            if (mapping != binding(slot) && mapping.matches(key)) return Component.translatable(mapping.getName());
        }
        return null;
    }

    private static KeyMapping binding(int slot) { return KeyHintOverlay.skills().get(slot).binding(); }

    public boolean valid() {
        if (!original.equals(read())) return false;
        for (int i = 0; i < draft.length; i++) {
            if (editable(i) && conflict(i) != null) return false;
        }
        return true;
    }

    public boolean apply(ClientPreferences preferences, UUID profile) {
        if (!valid()) return false;
        Map<String, String> assigned = new HashMap<>();
        for (int i = 0; i < draft.length; i++) {
            if (editable(i) && !draft[i].equals(InputConstants.UNKNOWN)) {
                assigned.put(binding(i).getName(), draft[i].getName());
            }
        }
        var guide = preferences.keyGuide(profile);
        if (assigned.isEmpty()) return false;
        return save(List.of(draft), preferences, profile, new KeyGuide(true, guide.completed(), assigned));
    }

    public boolean undo(ClientPreferences preferences, UUID profile) {
        if (!original.equals(read())) return false;
        var guide = preferences.keyGuide(profile);
        var restored = new java.util.ArrayList<>(original);
        for (int i = 0; i < original.size(); i++) {
            if (current(i).getName().equals(guide.assigned().get(binding(i).getName()))) {
                restored.set(i, InputConstants.UNKNOWN);
            }
        }
        return save(restored, preferences, profile, new KeyGuide(true, guide.completed(), Map.of()));
    }

    private boolean save(List<Key> keys, ClientPreferences prefs, UUID profile, KeyGuide state) {
        // Vanilla Options.save() catches IO failures internally. Verify both the live registry and its saved lines.
        var file = options.getFile().toPath();
        byte[] backup;
        try { backup = Files.exists(file) ? Files.readAllBytes(file) : null; }
        catch (IOException error) { return false; }
        try {
            write(keys);
            options.save();
            var lines = Files.readAllLines(file);
            if (!keys.equals(read())) throw new IOException("Binding changed during save");
            for (int i = 0; i < keys.size(); i++) {
                if (!lines.contains("key_" + binding(i).getName() + ":" + binding(i).saveString()))
                    throw new IOException("Binding was not saved: " + binding(i).getName());
            }
            if (!prefs.saveKeyGuide(profile, state)) throw new IOException("Cannot persist undo record");
            return true;
        } catch (IOException | RuntimeException error) {
            write(original);
            try {
                if (backup == null) Files.deleteIfExists(file);
                else Files.write(file, backup);
            } catch (IOException rollback) { error.addSuppressed(rollback); }
            com.mojang.logging.LogUtils.getLogger().warn("Could not save skill keys", error);
            return false;
        }
    }

    private static void write(List<Key> keys) {
        for (int i = 0; i < keys.size(); i++) {
            var mapping = binding(i);
            if (!KeyMappingHelper.getBoundKeyOf(mapping).equals(keys.get(i))) mapping.setKey(keys.get(i));
        }
        KeyMapping.resetMapping();
    }
}
