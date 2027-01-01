package com.myriad.client.state;

import static com.myriad.client.state.ClientPreferences.Option.*;

import com.myriad.client.hud.HudLayoutConfig.Element;
import com.myriad.client.state.ClientPreferences.Filter;
import com.myriad.client.state.ClientPreferences.Option;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** A settings visit. Previews read this overlay explicitly, never through the live HUD or server. */
public final class SettingsDraft {
    public enum Preset {
        ULTRA(3, 1, 100, 55, 3, 100),
        BALANCED(1, 1, 65, 35, 2, 100),
        COMPETITIVE(1, 0, 15, 0, 1, 30),
        LOW(0, 0, 0, 0, 0, 0);

        private final Map<Option, Integer> values;
        Preset(int quality, int background, int particles, int blur, int effects, int trails) {
            values = Map.of(UI_QUALITY, quality, UI_BACKGROUND, background, UI_PARTICLES, particles,
                    UI_BLUR, blur, EFFECTS, effects, OTHER_FX, trails);
        }
    }

    private final ClientPreferences saved;
    private final Map<Option,Integer> edits = new LinkedHashMap<>();
    private final Map<Option,Integer> beforeMute = new EnumMap<>(Option.class);
    private final Map<Element,Boolean> visibility = new EnumMap<>(Element.class);
    private final LinkedHashSet<String> pinned;
    private Map<UUID,Filter> filters;

    public SettingsDraft(ClientPreferences saved) {
        this.saved = saved;
        pinned = new LinkedHashSet<>(saved.pinned());
    }

    public int value(Option option) { return edits.getOrDefault(option, saved.value(option)); }
    public boolean on(Option option) { return value(option) != 0; }
    public boolean changed(Option option) { return edits.containsKey(option); }
    public boolean changed(Element element) { return visibility.containsKey(element); }
    public boolean visible(Element element) { return visibility.getOrDefault(element, saved.state(element).visible()); }
    public void visible(Element element, boolean show) {
        if (show != saved.state(element).visible()) visibility.put(element, show);
        else visibility.remove(element);
    }
    public void set(Option option, int value) {
        int clamped = Math.clamp(value, option.min, option.max);
        edits.remove(option);
        if (clamped != saved.value(option)) edits.put(option, clamped);
    }
    public void mute(Option channel) {
        if (on(channel)) {
            beforeMute.put(channel, value(channel));
            set(channel, 0);
        } else set(channel, beforeMute.getOrDefault(channel, channel.initial));
    }

    public List<Option> difference(Preset preset) {
        return preset.values.keySet().stream().sorted().filter(o -> preset.values.get(o) != value(o)).toList();
    }
    public int proposed(Preset preset, Option option) { return preset.values.getOrDefault(option, value(option)); }
    public void preview(Preset preset) {
        for (var key : difference(preset)) set(key, preset.values.get(key));
    }
    public Preset preset() {
        for (var entry : Preset.values()) if (difference(entry).isEmpty()) return entry;
        return null;
    }

    public boolean pinned(String id) { return pinned.contains(id); }
    public List<String> pins() { return List.copyOf(pinned); }
    public void pin(String id) { if (!pinned.remove(id)) pinned.add(id); }
    public void clearPins() { pinned.clear(); }
    public Map<UUID,Filter> filters() { return filters == null ? saved.filters() : filters; }
    public void map(Map<Option,Integer> options, Map<UUID,Filter> people) {
        options.forEach(this::set);
        var next = new LinkedHashMap<UUID,Filter>();
        people.forEach((id, choice) -> { if (choice.hide() || choice.mute()) next.put(id, choice); });
        filters = saved.filters().equals(next) ? null : Map.copyOf(next);
    }

    public int changeCount() {
        return edits.size() + visibility.size() + (filters == null ? 0 : 1) + (saved.pinned().equals(pins()) ? 0 : 1);
    }

    public boolean dirty() {
        return !edits.isEmpty() || !visibility.isEmpty() || filters != null || !saved.pinned().equals(pins());
    }
    public boolean apply() {
        var history = new ArrayList<>(saved.recent());
        edits.keySet().forEach(o -> recent(history, o.name()));
        visibility.keySet().forEach(e -> recent(history, "hud." + e.id()));
        if (filters != null) recent(history, "map_options");
        if (!saved.applyDraft(edits, pins(), history.stream().limit(8).toList(), filters, visibility)) return false;
        edits.clear();
        visibility.clear();
        filters = null;
        return true;
    }
    private static void recent(List<String> history, String id) {
        history.remove(id);
        history.addFirst(id);
    }
}
