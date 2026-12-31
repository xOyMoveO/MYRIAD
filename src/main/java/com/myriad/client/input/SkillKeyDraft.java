package com.myriad.client.input;

import com.mojang.blaze3d.platform.InputConstants.Key;
import com.mojang.blaze3d.platform.InputConstants;
import com.myriad.MyriadClient;
import com.myriad.client.overlay.KeyHintOverlay;
import com.myriad.client.state.ClientPreferences.KeyGuide;
import com.myriad.client.state.ClientPreferences;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Options;
import net.minecraft.network.chat.Component;

/** The automatic wizard fills empty slots only. The settings editor explicitly owns the listed MYRIAD mappings. */
public final class SkillKeyDraft {
    private static final int[] ALTERNATES = { InputConstants.KEY_R, InputConstants.KEY_Y, InputConstants.KEY_U,
            InputConstants.KEY_K, InputConstants.KEY_M, InputConstants.KEY_N, InputConstants.KEY_I,
            InputConstants.KEY_COMMA, InputConstants.KEY_PERIOD, InputConstants.KEY_SEMICOLON };
    public enum Preset { RECOMMENDED, SIDE, LEFT }
    private final Options options;
    private final boolean manual;
    private final List<KeyMapping> bindings;
    private final Set<String> actions;
    private final List<Key> original;
    private final Key[] draft;

    public SkillKeyDraft(Options options) {
        this(options, false);
    }

    public static SkillKeyDraft editor(Options options) { return new SkillKeyDraft(options, true); }

    private SkillKeyDraft(Options options, boolean manual) {
        this.options = options;
        this.manual = manual;
        var owned = new ArrayList<KeyMapping>();
        for (var skill : KeyHintOverlay.skills()) owned.add(skill.binding());
        // Object identity, not a translated name, category or prefix, defines what we may change.
        if (manual) owned.addAll(List.of(MyriadClient.KEY_SKILL_F, BattleControls.UPGRADE, MyriadClient.KEY_INFO,
                MyriadClient.KEY_LOBBY, MyriadClient.KEY_RECALL, MyriadClient.KEY_INSPECT, MyriadClient.KEY_SHOP,
                MyriadClient.KEY_SUPPLY_POTION, MyriadClient.KEY_SUPPLY_VISION, MyriadClient.KEY_SUPPLY_TRAP,
                MyriadClient.KEY_SIGNAL, MyriadClient.KEY_TACTICAL_MAP, BattleControls.MAP, MyriadClient.KEY_DEATH_RECAP,
                MyriadClient.KEY_AI_JOIN, MyriadClient.KEY_AI_DETAIL, MyriadClient.KEY_AI_IGNORE,
                MyriadClient.KEY_AI_FOCUS, MyriadClient.KEY_BATTLEFIELD, MyriadClient.KEY_PRACTICE));
        bindings = List.copyOf(owned);
        actions = Set.copyOf(bindings.stream().map(KeyMapping::getName).toList());
        original = read();
        draft = original.toArray(Key[]::new);
        if (manual) return;
        for (int i = 0; i < draft.length; i++) {
            if (!editable(i)) continue;
            suggest(i, KeyHintOverlay.skills().get(i).suggestion());
            for (int code : ALTERNATES) {
                if (!draft[i].equals(InputConstants.UNKNOWN)) break;
                suggest(i, code);
            }
        }
    }

    private List<Key> read() {
        return bindings.stream().map(KeyMappingHelper::getBoundKeyOf).toList();
    }

    public Set<String> actions() { return actions; }
    public int size() { return bindings.size(); }
    public Component name(int slot) { return Component.translatable(binding(slot).getName()); }
    public boolean changed(int slot) { return !current(slot).equals(proposed(slot)); }
    public boolean changed() { return !original.equals(Arrays.asList(draft)); }
    public void revert() { original.toArray(draft); }

    public Map<String,Key> snapshot() {
        var values = new LinkedHashMap<String, Key>();
        for (int i = 0; i < size(); i++) values.put(binding(i).getName(), draft[i]);
        return Map.copyOf(values);
    }

    public void preview(Map<String,Key> values) {
        if (!manual || !actions.containsAll(values.keySet()) || !values.values().stream().allMatch(BindingProfiles::supported))
            throw new IllegalArgumentException("Unknown binding");
        for (int i = 0; i < size(); i++) {
            var key = values.get(binding(i).getName());
            if (key != null) draft[i] = key;
        }
    }

    public Key recommend(int slot) {
        for (int code : ALTERNATES) {
            var key = InputConstants.Type.KEYBOARD.getOrCreate(code);
            if (owners(key).isEmpty()) return key;
        }
        for (int code = InputConstants.KEY_A; code <= InputConstants.KEY_Z; code++) {
            var key = InputConstants.Type.KEYBOARD.getOrCreate(code);
            if (owners(key).isEmpty()) return key;
        }
        return null;
    }

    public void preset(Preset preset) {
        if (!manual) throw new IllegalStateException("Manual binding required");
        Arrays.fill(draft, 0, 4, InputConstants.UNKNOWN);
        for (int i = 0; i < 4; i++) {
            var preferred = switch (preset) {
                case RECOMMENDED -> InputConstants.Type.KEYBOARD.getOrCreate(KeyHintOverlay.skills().get(i).suggestion());
                case SIDE -> i < 2 ? InputConstants.Type.MOUSE.getOrCreate(InputConstants.MOUSE_BUTTON_4 + i)
                        : InputConstants.Type.KEYBOARD.getOrCreate(i == 2 ? InputConstants.KEY_R : InputConstants.KEY_K);
                case LEFT -> InputConstants.Type.KEYBOARD.getOrCreate(InputConstants.KEY_NUMPAD1 + i);
            };
            Key free = owners(preferred).isEmpty() ? preferred : recommend(i);
            draft[i] = free != null ? free : current(i);
        }
    }

    public Key current(int slot) { return original.get(slot); }
    public Key proposed(int slot) { return draft[slot]; }
    public boolean editable(int slot) { return manual || current(slot).equals(InputConstants.UNKNOWN); }
    public void choose(int slot, Key key) { if (editable(slot)) draft[slot] = key; }

    private void suggest(int slot, int code) {
        choose(slot, InputConstants.Type.KEYBOARD.getOrCreate(code));
        if (conflict(slot) != null) choose(slot, InputConstants.UNKNOWN);
    }

    public List<Component> owners(Key key) { return owners(key, -1); }

    public int ownerSlot(Key key) {
        if (!key.equals(InputConstants.UNKNOWN)) {
            for (int i = 0; i < size(); i++) if (draft[i].equals(key)) return i;
        }
        return -1;
    }

    private List<Component> owners(Key key, int except) {
        if (key.equals(InputConstants.UNKNOWN)) return List.of();
        var owners = new ArrayList<Component>();
        for (int i = 0; i < draft.length; i++) {
            if (except != i && key.equals(draft[i])) owners.add(name(i));
        }
        // Only the second keys of vanilla debug chords are conditional. The modifier and overlay still own F3.
        var chords = Arrays.asList(options.debugKeys);
        for (var mapping : options.keyMappings) {
            if (mapping.matches(key) && !bindings.contains(mapping) && !chords.contains(mapping))
                owners.add(Component.translatable(mapping.getName()));
        }
        return owners;
    }

    public Component conflict(int slot) {
        var owners = owners(proposed(slot), slot);
        if (owners.isEmpty()) return null;
        var result = Component.empty();
        for (var owner : owners) {
            if (!result.getSiblings().isEmpty()) result.append(" · ");
            result.append(owner);
        }
        return result;
    }

    private KeyMapping binding(int slot) { return bindings.get(slot); }

    public boolean valid() {
        if (!original.equals(read())) return false;
        for (int i = 0; i < draft.length; i++) {
            if (changed(i) && (conflict(i) != null || manual && !BindingProfiles.supported(draft[i]))) return false;
        }
        return true;
    }

    /** Only changed keys are placed in the rollback record. Later unrelated rebinds survive a restore. */
    public boolean applyEditor(BindingProfiles profiles) {
        if (!manual || !changed() || !valid()) return false;
        var previous = new LinkedHashMap<String, Key>();
        for (int i = 0; i < size(); i++) if (changed(i)) previous.put(binding(i).getName(), current(i));
        return save(List.of(draft), () -> profiles.save(0, previous));
    }

    public boolean apply(ClientPreferences preferences, UUID profile) {
        if (manual || !valid()) return false;
        Map<String, String> assigned = new HashMap<>();
        for (int i = 0; i < draft.length; i++) {
            if (editable(i) && !draft[i].equals(InputConstants.UNKNOWN)) {
                assigned.put(binding(i).getName(), draft[i].getName());
            }
        }
        var guide = preferences.keyGuide(profile);
        if (assigned.isEmpty()) return false;
        return saveGuide(List.of(draft), preferences, profile, new KeyGuide(true, guide.completed(), assigned));
    }

    public boolean undo(ClientPreferences preferences, UUID profile) {
        if (!original.equals(read())) return false;
        var guide = preferences.keyGuide(profile);
        var restored = new java.util.ArrayList<>(original);
        for (int i = 0; i < KeyHintOverlay.skills().size(); i++) {
            if (current(i).getName().equals(guide.assigned().get(binding(i).getName()))) {
                restored.set(i, InputConstants.UNKNOWN);
            }
        }
        return saveGuide(restored, preferences, profile, new KeyGuide(true, guide.completed(), Map.of()));
    }

    private boolean saveGuide(List<Key> keys, ClientPreferences prefs, UUID profile, KeyGuide state) {
        return save(keys, () -> {
            if (!prefs.saveKeyGuide(profile, state)) throw new IOException("Cannot persist undo record");
        });
    }

    @FunctionalInterface private interface Backup { void store() throws IOException; }

    private boolean save(List<Key> keys, Backup backupRecord) {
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
            backupRecord.store();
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

    private void write(List<Key> keys) {
        for (int i = 0; i < keys.size(); i++) {
            var mapping = binding(i);
            if (!KeyMappingHelper.getBoundKeyOf(mapping).equals(keys.get(i))) mapping.setKey(keys.get(i));
        }
        KeyMapping.resetMapping();
    }
}
