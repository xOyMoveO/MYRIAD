package com.myriad.client.gui;

import com.myriad.client.ClientDataHolder;
import com.myriad.client.gui.astral.Dropdown;
import com.myriad.client.gui.lobby.LobbyTheme;
import com.myriad.client.gui.lobby.MenuMotion;
import com.myriad.client.overlay.MatchTabOverlay;
import com.myriad.client.render.MapPalette;
import com.myriad.client.state.ClientPreferences.Filter;
import com.myriad.client.state.ClientPreferences.Option;
import com.myriad.client.state.ClientPreferences;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** A private draft. Closing the screen without Apply never edits the HUD or player filters. */
public final class MapOptionsScreen extends Screen {
    private final Screen parent;
    private final com.myriad.client.state.SettingsDraft settings;
    private final EnumMap<Option,Integer> draft = new EnumMap<>(Option.class);
    private final LinkedHashMap<UUID,Filter> people = new LinkedHashMap<>();
    private final String[] colors = new String[2];
    private final long openedAtMs = MenuMotion.nowMs();
    private int page, first, left, top, w, h;
    private static final List<Option> LAYERS = List.of(Option.MAP_FRAME, Option.MAP_OPACITY, Option.MAP_PORTRAITS,
            Option.MAP_ROTATE, Option.MAP_HEALTH, Option.MAP_ULT, Option.MAP_TIMERS, Option.MAP_LOW,
            Option.MAP_AI, Option.TEAM_SIGNALS);

    public MapOptionsScreen(Screen parent) {
        this(parent, null, 0);
    }

    MapOptionsScreen(Screen parent, com.myriad.client.state.SettingsDraft settings, int page) {
        super(label("title"));
        this.settings = settings;
        this.page = page;
        this.parent = parent;
        for (var o : Option.values()) if (o.page == 5 || LAYERS.contains(o)) draft.put(o, settings == null ? o.value() : settings.value(o));
        colors[0] = hex(draft.get(Option.MAP_ALLY));
        colors[1] = hex(draft.get(Option.MAP_ENEMY));
        people.putAll(settings == null ? ClientPreferences.get().filters() : settings.filters());
        var mc = net.minecraft.client.Minecraft.getInstance();
        var data = ClientDataHolder.get();
        if (data != null && mc.player != null) for (var p : MatchTabOverlay.players()) {
            if (p.faction() == data.factionId() && !mc.player.getUUID().equals(p.id()))
                people.putIfAbsent(p.id(), new Filter(p.name(), false, false));
        }
    }

    private static Component label(String key, Object... args) {
        return Component.translatable("myriad.map_options." + key, args);
    }
    private static String hex(int value) { return String.format(Locale.ROOT, "%06X", value); }

    private void button(Component name, int x, int y, int width, Runnable action) {
        addRenderableWidget(LobbyTheme.button(x, y, width, 18, name, b -> action.run()));
    }

    @Override protected void init() {
        clearWidgets();
        w = Math.min(width - 16, 404);
        h = Math.min(height - 16, 256);
        left = (width - w) / 2;
        top = (height - h) / 2;
        int inner = w - 24;
        int x = left + 12;
        int third = (inner - 8) / 3;
        int tabY = top + 31;
        for (int i = 0; i < 3; i++) {
            int index = i;
            addRenderableWidget(LobbyTheme.tabButton(x + i * (third + 4), tabY, third, 20, label("page" + i),
                    i == page, b -> { page = index; first = 0; init(); }));
        }
        int y = tabY + 26, half = (inner - 4) / 2, bottom = top + h - 27;
        if (page == 0) {
            int gap = Math.clamp((bottom - 10 - y) / 5, 20, 26);
            for (int i = 0; i < LAYERS.size(); i++) {
                var option = LAYERS.get(i);
                int value = draft.get(option);
                var title = option == Option.MAP_AI ? label("ai" + value)
                        : label(option.name().toLowerCase(Locale.ROOT), option.max == 1
                            ? Component.translatable(value == 1 ? "options.on" : "options.off") : value);
                if (option == Option.MAP_OPACITY) {
                    addRenderableWidget(Dropdown.panelButton(x + i % 2 * (half + 4), y + i / 2 * gap, half, 18,
                            title, 4, (value - option.min) / 20, n -> label("map_opacity", option.min + n * 20),
                            n -> { draft.put(option, option.min + n * 20); init(); }));
                    continue;
                }
                button(title, x + i % 2 * (half + 4), y + i / 2 * gap, half, () -> {
                    int step = option == Option.MAP_PORTRAITS ? 25 : 1;
                    draft.put(option, value + step > option.max ? option.min : value + step);
                    init();
                });
            }
        } else if (page == 1) {
            int mode = draft.get(Option.MAP_PALETTE);
            addRenderableWidget(Dropdown.panelButton(x, y + 4, inner, 18, label("palette" + mode), 5, mode,
                    i -> label("palette" + i), i -> { draft.put(Option.MAP_PALETTE, i); init(); }));
            for (int i = 0; i < 2; i++) {
                int index = i;
                var field = addRenderableWidget(new EditBox(font, x + i * (half + 4), y + 44, half, 18, label("color" + i)));
                rgb[i] = field;
                field.setMaxLength(7);
                field.setValue(colors[i]);
                field.setEditable(mode == 4);
                if (mode != 4) field.setValue(hex(MapPalette.color(mode, index == 0, 0, 0) & 0xFFFFFF));
                field.setResponder(v -> colors[index] = v);
            }
        } else {
            int rows = Math.max(1, (bottom - 28 - y) / 22);
            var ids = new ArrayList<>(people.keySet());
            first = Math.clamp(first, 0, Math.max(0, ids.size() - rows));
            for (int i = first; i < Math.min(ids.size(), first + rows); i++) {
                UUID id = ids.get(i);
                Filter f = people.get(id);
                int row = y + 4 + (i - first) * 22;
                button(label(f.mute() ? "unmute" : "mute"), left + w - 138, row, 60,
                        () -> { people.put(id, new Filter(f.name(), !f.mute(), f.hide())); init(); });
                button(label(f.hide() ? "show" : "hide"), left + w - 74, row, 60,
                        () -> { people.put(id, new Filter(f.name(), f.mute(), !f.hide())); init(); });
            }
            if (ids.size() > rows) {
                button(Component.literal("▲"), x, bottom - 26, 42, () -> { first -= rows; init(); });
                button(Component.literal("▼"), x + 46, bottom - 26, 42, () -> { first += rows; init(); });
            }
        }
        addRenderableWidget(LobbyTheme.button(x, bottom, half, 19, Component.translatable("gui.cancel"), b -> onClose()));
        addRenderableWidget(LobbyTheme.primaryButton(x + half + 4, bottom, half, 19, settings == null ? Component.translatable("myriad.ui.apply_now") : Component.translatable("myriad.settings461.toDraft"), b -> {
            if (draft.get(Option.MAP_PALETTE) == 4 && !valid()) { page = 1; init(); setFocused(rgb[colors[0].matches("[a-fA-F0-9]{6}") ? 1 : 0]); return; }
            if (valid()) {
                draft.put(Option.MAP_ALLY, Integer.parseInt(colors[0], 16));
                draft.put(Option.MAP_ENEMY, Integer.parseInt(colors[1], 16));
            }
            if (settings == null) ClientPreferences.get().applyMap(draft, people);
            else settings.map(draft, people);
            onClose();
        }));
    }

    private final EditBox[] rgb = new EditBox[2];

    private int previewColor(int i) {
        if (colors[i].matches("[a-fA-F0-9]{6}")) return Integer.parseInt(colors[i], 16);
        return draft.get(i == 0 ? Option.MAP_ALLY : Option.MAP_ENEMY);
    }

    private boolean valid() { return colors[0].matches("[a-fA-F0-9]{6}") && colors[1].matches("[a-fA-F0-9]{6}"); }

    @Override public void onClose() { minecraft.gui.setScreen(parent); }

    @Override public void extractRenderState(GuiGraphicsExtractor gui, int mx, int my, float dt) {
        LobbyTheme.beginFloating(gui, openedAtMs, width, height);
        LobbyTheme.panel(gui, false, left, top, w, h);
        Component badge = page == 2 ? Component.translatable("myriad.ui.multi") : page == 1 && draft.get(Option.MAP_PALETTE) == 4 ? label(valid() ? "hint" : "invalid") : null;
        LobbyTheme.header(gui, font, left, top, w, title, badge, valid() ? LobbyTheme.JADE : LobbyTheme.CRIMSON);
        LobbyTheme.divider(gui, left + 10, top + h - 33, w - 20);
        int inner = w - 24, x = left + 12, bodyY = top + 57, bodyH = h - 94;
        if (page == 1) {
            LobbyTheme.subpanel(gui, x - 2, bodyY, inner + 4, Math.max(24, bodyH), false);
            int mode = draft.get(Option.MAP_PALETTE);
            int half = (inner - 4) / 2;
            for (int i = 0; i < 2; i++) {
                int cx = x + i * (half + 4);
                gui.text(font, label("color" + i), cx, bodyY + 30, LobbyTheme.GOLD);
                int color = MapPalette.color(mode, i == 0, previewColor(0), previewColor(1));
                boolean bad = mode == 4 && !colors[i].matches("[a-fA-F0-9]{6}");
                rgb[i].setTextColor(bad ? 0xFFFF907C : LobbyTheme.JADE);
                if (bad) gui.outline(cx - 1, bodyY + 43, half + 2, 20, LobbyTheme.CRIMSON);
                int radius = Math.clamp((bodyH - 68) / 2, 9, 25);
                int center = cx + half / 2, middle = bodyY + 66 + radius;
                int portrait = (int)(radius * .62);
                com.myriad.client.overlay.CharacterPortrait.draw(gui, com.myriad.character.CharacterType.TIANXING,
                        center - portrait, middle - portrait, 2 * portrait, 1);
                for (int dy = -radius; dy <= radius; dy++) {
                    int edge = i == 0 ? (int)Math.round(Math.sqrt(radius * radius - dy * dy))
                            : Math.min(radius, radius * 3 / 2 - Math.abs(dy));
                    int stroke = i == 0 ? edge - (int)Math.sqrt(Math.max(0, (radius - 2)*(radius - 2) - dy*dy)) + 1
                            : Math.abs(dy) >= radius - 1 ? edge + 1 : 2;
                    gui.fill(center - edge, middle + dy, center - edge + stroke, middle + dy + 1, color);
                    gui.fill(center + edge - stroke + 1, middle + dy, center + edge + 1, middle + dy + 1, color);
                }
            }
        } else if (page == 2) {
            LobbyTheme.subpanel(gui, x - 2, bodyY, inner + 4, Math.max(24, bodyH), false);
            if (people.isEmpty()) gui.centeredText(font, label("empty"), width / 2, bodyY + 24, LobbyTheme.MUTED);
            int rows = Math.max(1, (top + h - 55 - bodyY) / 22);
            int i = 0;
            for (var entry : people.entrySet()) {
                int row = i++ - first;
                if (row < 0 || row >= rows) continue;
                int ry = bodyY + 4 + row * 22;
                LobbyTheme.subpanel(gui, x + 2, ry - 1, inner - 4, 20, my >= ry - 1 && my < ry + 19 && mx >= x && mx < x + inner);
                String line = entry.getValue().name() + " · " + entry.getKey().toString().substring(0, 4);
                gui.text(font, font.plainSubstrByWidth(line, inner - 144), x + 8, ry + 5, LobbyTheme.TEXT);
            }
        }
        super.extractRenderState(gui, mx, my, dt);
        LobbyTheme.endFloating(gui);
    }
}
